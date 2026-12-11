package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地持久化存储（卸载重装后仍可自动恢复）。
 *
 * 将常用语、文字识别渠道/模型与 API Key、久坐提醒设置、倒数日、快捷开关
 * 统一保存在公共文档目录：Documents/Shuatidazi/shuatidazi_data.json。
 */
public final class LocalDataStore {
    private LocalDataStore() {}

    private static final String DIR_NAME = "Shuatidazi";
    private static final String FILE_NAME = "shuatidazi_data.json";
    private static final String KEY_SYNCED = "local_store_synced_v1";

    private static final ExecutorService IO_EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean restoring = false;

    /** 返回公共文档目录下的持久化文件路径。 */
    public static File getBackupFile() {
        File docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS);
        return new File(new File(docs, DIR_NAME), FILE_NAME);
    }

    public static String getDisplayPath() {
        return "Documents/" + DIR_NAME + "/" + FILE_NAME;
    }

    public static boolean hasBackupFile(Context ctx) {
        if (!PermissionHelper.isStorageGranted(ctx)) return false;
        File f = getBackupFile();
        return f.exists() && f.isFile() && f.length() > 2;
    }

    /**
     * 首次获得存储权限或应用启动时调用：
     * - 若本机尚未初始化同步且本地已有备份文件，则自动恢复全部数据并返回 true；
     * - 若本地尚无备份文件，则将当前数据写入本地建立备份。
     */
    public static synchronized boolean syncOnStartup(Context ctx) {
        if (ctx == null) return false;
        Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return false;

        SharedPreferences sp = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        boolean synced = sp.getBoolean(KEY_SYNCED, false);
        File file = getBackupFile();

        if (!synced) {
            if (file.exists() && file.isFile() && file.length() > 2) {
                boolean ok = restoreFromDisk(app, file);
                if (ok) {
                    sp.edit().putBoolean(KEY_SYNCED, true).apply();
                    return true;
                }
            } else {
                sp.edit().putBoolean(KEY_SYNCED, true).apply();
                saveSync(app);
            }
        } else if (!file.exists()) {
            // 用户可能手动删掉了备份文件，重新补写一份
            saveAsync(app);
        }
        return false;
    }

    /** 异步保存全部配置到本地文件（防抖/单线程顺序写入，避免阻塞界面）。 */
    public static void saveAsync(Context ctx) {
        if (ctx == null || restoring) return;
        final Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return;
        IO_EXEC.execute(() -> saveSync(app));
    }

    /** 同步写出全部数据到公共文档目录（原子替换，防止写一半损坏）。 */
    public static synchronized boolean saveSync(Context ctx) {
        if (ctx == null || restoring) return false;
        Context app = ctx.getApplicationContext();
        if (!PermissionHelper.isStorageGranted(app)) return false;
        try {
            File target = getBackupFile();
            File dir = target.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            String json = buildSnapshotJson(app);
            File tmp = new File(dir, FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Throwable ignored) {
                }
            }
            if (target.exists() && !target.delete()) {
                // 某些文件系统不支持先删，直接覆盖
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }
                tmp.delete();
            } else if (!tmp.renameTo(target)) {
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    fos.write(json.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }
                tmp.delete();
            }
            app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_SYNCED, true).apply();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String buildSnapshotJson(Context ctx) throws Exception {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("updatedAt", System.currentTimeMillis());

        // 1. 常用语
        List<PhraseStore.Phrase> phrases = PhraseStore.load(ctx);
        JSONArray phraseArr = new JSONArray();
        for (PhraseStore.Phrase p : phrases) {
            JSONObject o = new JSONObject();
            o.put("title", p.title == null ? "" : p.title);
            o.put("content", p.content == null ? "" : p.content);
            phraseArr.put(o);
        }
        root.put("phrases", phraseArr);

        // 2. 文字识别：渠道、模型、路由、AI 角色、快捷跳转 AI 与行为开关
        JSONObject ocr = new JSONObject();
        ocr.put("selectedRoute", sp.getString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO));
        ocr.put("autoFallback", sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true));
        ocr.put("showVerify", sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true));
        ocr.put("customModel", sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
        ocr.put("explainRole", OcrRouter.loadExplainRole(ctx));

        AiTargetStore.Target aiTarget = AiTargetStore.load(ctx);
        JSONObject aiObj = new JSONObject();
        aiObj.put("id", aiTarget.id);
        aiObj.put("label", aiTarget.label);
        aiObj.put("pkg", aiTarget.packageName);
        aiObj.put("url", aiTarget.url);
        ocr.put("aiTarget", aiObj);

        JSONArray pArr = new JSONArray();
        for (ModelStore.ProviderConfig p : ModelStore.loadProviders(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", p.id);
            o.put("name", p.name);
            o.put("baseUrl", p.baseUrl);
            o.put("apiKey", p.apiKey);
            pArr.put(o);
        }
        ocr.put("providers", pArr);

        JSONArray mArr = new JSONArray();
        for (ModelStore.ModelItem m : ModelStore.loadModels(ctx)) {
            JSONObject o = new JSONObject();
            o.put("providerId", m.providerId);
            o.put("modelId", m.modelId);
            o.put("shortLabel", m.shortLabel);
            o.put("note", m.note == null ? "" : m.note);
            o.put("dedicatedOcr", m.dedicatedOcr);
            o.put("disableThinking", m.disableThinking);
            o.put("autoFallback", m.autoFallback);
            o.put("paid", m.paid);
            mArr.put(o);
        }
        ocr.put("models", mArr);
        root.put("ocr", ocr);

        // 3. 久坐提醒
        HealthReminder.Config hc = HealthReminder.loadConfig(ctx);
        JSONObject health = new JSONObject();
        health.put("enabled", hc.enabled);
        health.put("focusMin", hc.focusMin);
        health.put("warnMin", hc.warnMin);
        health.put("restMin", hc.restMin);
        health.put("idleMin", hc.idleMin);
        health.put("snoozeMin", hc.snoozeMin);
        health.put("snoozeMax", hc.snoozeMax);
        health.put("dockLink", hc.dockLink);
        health.put("postureAlt", hc.postureAlt);
        health.put("eyeCare20", hc.eyeCare20);
        health.put("restEndSound", hc.restEndSound);
        health.put("dailyGoalMin", hc.dailyGoalMin);
        health.put("stretch", hc.stretch == null ? "" : hc.stretch);
        root.put("health", health);

        // 3.5 按天专注统计历史
        TreeMap<String, HealthReminder.DayStat> focusHistory = HealthReminder.loadFocusHistoryMap(ctx);
        JSONObject histObj = new JSONObject();
        for (Map.Entry<String, HealthReminder.DayStat> entry : focusHistory.entrySet()) {
            HealthReminder.DayStat st = entry.getValue();
            if (st == null || (st.focusMs <= 0L && st.rounds <= 0)) continue;
            JSONObject dayObj = new JSONObject();
            dayObj.put("ms", st.focusMs);
            dayObj.put("r", st.rounds);
            histObj.put(entry.getKey(), dayObj);
        }
        root.put("focusHistory", histObj);

        // 3.6 模块掐表器预设
        JSONArray mtArr = new JSONArray();
        for (ModuleTimerManager.ModulePreset mp : ModuleTimerManager.loadPresets(ctx)) {
            JSONObject o = new JSONObject();
            o.put("n", mp.name);
            o.put("m", mp.minutes);
            mtArr.put(o);
        }
        root.put("moduleTimers", mtArr);

        // 4. 倒数日
        JSONArray cdArr = new JSONArray();
        for (CountdownStore.Event e : CountdownStore.load(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", e.id);
            o.put("name", e.name);
            o.put("y", e.year);
            o.put("m", e.month);
            o.put("d", e.day);
            o.put("star", e.starred);
            if (e.hasStartDate()) {
                o.put("sy", e.startYear);
                o.put("sm", e.startMonth);
                o.put("sd", e.startDay);
            }
            cdArr.put(o);
        }
        root.put("countdowns", cdArr);

        // 4.5 生词速记本
        JSONArray vocabArr = new JSONArray();
        for (VocabStore.Entry ve : VocabStore.load(ctx)) {
            JSONObject o = new JSONObject();
            o.put("id", ve.id);
            o.put("w", ve.word);
            o.put("ph", ve.phonetic);
            o.put("m", ve.meaning);
            o.put("ok", ve.mastered);
            o.put("t", ve.createdAt);
            vocabArr.put(o);
        }
        root.put("vocab", vocabArr);

        // 5. 快捷功能开关
        JSONObject prefs = new JSONObject();
        prefs.put("enableAltA", sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
        prefs.put("enablePhraseDock", sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
        root.put("prefs", prefs);

        return root.toString(2);
    }

    private static boolean restoreFromDisk(Context ctx, File file) {
        restoring = true;
        try {
            String raw;
            try (FileInputStream fis = new FileInputStream(file)) {
                byte[] buf = new byte[(int) file.length()];
                int off = 0;
                while (off < buf.length) {
                    int n = fis.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                raw = new String(buf, 0, off, StandardCharsets.UTF_8);
            }
            if (raw.trim().isEmpty()) return false;
            JSONObject root = new JSONObject(raw);
            SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);

            // 1. 常用语
            JSONArray phraseArr = root.optJSONArray("phrases");
            if (phraseArr != null) {
                List<PhraseStore.Phrase> list = new ArrayList<>();
                for (int i = 0; i < phraseArr.length(); i++) {
                    JSONObject o = phraseArr.optJSONObject(i);
                    if (o == null) continue;
                    String t = o.optString("title", "").trim();
                    String c = o.optString("content", "");
                    if (!c.trim().isEmpty()) {
                        list.add(new PhraseStore.Phrase(t, c));
                    }
                }
                PhraseStore.save(ctx, list);
            }

            // 2. 文字识别配置
            JSONObject ocr = root.optJSONObject("ocr");
            if (ocr != null) {
                JSONArray pArr = ocr.optJSONArray("providers");
                if (pArr != null && pArr.length() > 0) {
                    List<ModelStore.ProviderConfig> providers = new ArrayList<>();
                    for (int i = 0; i < pArr.length(); i++) {
                        JSONObject o = pArr.optJSONObject(i);
                        if (o == null) continue;
                        String id = o.optString("id", "").trim();
                        if (id.isEmpty()) continue;
                        providers.add(new ModelStore.ProviderConfig(
                                id,
                                o.optString("name", ModelStore.getDefaultProviderName(id)),
                                o.optString("baseUrl", ModelStore.getDefaultBaseUrl(id)).trim(),
                                o.optString("apiKey", "").trim()));
                    }
                    for (ModelStore.ProviderConfig def : ModelStore.getDefaultProviders()) {
                        if (ModelStore.findProvider(providers, def.id) == null) {
                            providers.add(def);
                        }
                    }
                    ModelStore.saveProviders(ctx, providers);
                }

                JSONArray mArr = ocr.optJSONArray("models");
                if (mArr != null && mArr.length() > 0) {
                    List<ModelStore.ModelItem> models = new ArrayList<>();
                    for (int i = 0; i < mArr.length(); i++) {
                        JSONObject o = mArr.optJSONObject(i);
                        if (o == null) continue;
                        String pid = o.optString("providerId", "").trim();
                        String mid = o.optString("modelId", "").trim();
                        if (pid.isEmpty() || mid.isEmpty()) continue;
                        models.add(new ModelStore.ModelItem(
                                pid, mid,
                                o.optString("shortLabel", mid),
                                o.optString("note", ""),
                                o.optBoolean("dedicatedOcr", false),
                                o.optBoolean("disableThinking", false),
                                o.optBoolean("autoFallback", true),
                                o.optBoolean("paid", false)));
                    }
                    ModelStore.saveModels(ctx, models);
                }

                sp.edit()
                        .putString(OcrRouter.KEY_SELECTED_ROUTE,
                                ocr.optString("selectedRoute", OcrRouter.ROUTE_AUTO))
                        .putBoolean(MainActivity.KEY_AUTO_FALLBACK,
                                ocr.optBoolean("autoFallback", true))
                        .putBoolean(MainActivity.KEY_SHOW_VERIFY,
                                ocr.optBoolean("showVerify", true))
                        .putString(OcrRouter.KEY_CUSTOM_MODEL,
                                ocr.optString("customModel", ""))
                        .putInt(OcrRouter.KEY_EXPLAIN_ROLE,
                                ocr.optInt("explainRole", OcrRouter.EXPLAIN_ROLE_LANGUAGE))
                        .apply();

                JSONObject aiObj = ocr.optJSONObject("aiTarget");
                if (aiObj != null) {
                    AiTargetStore.save(ctx, new AiTargetStore.Target(
                            aiObj.optString("id", AiTargetStore.ID_AI_STUDIO),
                            aiObj.optString("label", "AI Studio"),
                            aiObj.optString("pkg", ""),
                            aiObj.optString("url", MainActivity.AI_STUDIO_URL)));
                }
            }

            // 3. 久坐提醒
            JSONObject health = root.optJSONObject("health");
            if (health != null) {
                HealthReminder.Config d = HealthReminder.defaultConfig();
                HealthReminder.Config hc = new HealthReminder.Config();
                hc.enabled = health.optBoolean("enabled", d.enabled);
                hc.focusMin = Math.max(1, health.optInt("focusMin", d.focusMin));
                hc.warnMin = Math.max(0, health.optInt("warnMin", d.warnMin));
                hc.restMin = Math.max(1, health.optInt("restMin", d.restMin));
                hc.idleMin = Math.max(0, health.optInt("idleMin", d.idleMin));
                hc.snoozeMin = Math.max(1, health.optInt("snoozeMin", d.snoozeMin));
                hc.snoozeMax = Math.max(0, health.optInt("snoozeMax", d.snoozeMax));
                hc.dockLink = health.optBoolean("dockLink", d.dockLink);
                hc.postureAlt = health.optBoolean("postureAlt", d.postureAlt);
                hc.eyeCare20 = health.optBoolean("eyeCare20", d.eyeCare20);
                hc.restEndSound = health.optBoolean("restEndSound", d.restEndSound);
                hc.dailyGoalMin = Math.max(0, health.optInt("dailyGoalMin", d.dailyGoalMin));
                hc.stretch = health.optString("stretch", d.stretch);
                HealthReminder.saveConfig(ctx, hc);
            }

            // 3.5 按天专注统计历史
            JSONObject histObj = root.optJSONObject("focusHistory");
            if (histObj != null) {
                TreeMap<String, HealthReminder.DayStat> incoming = new TreeMap<>();
                Iterator<String> it = histObj.keys();
                while (it.hasNext()) {
                    String day = it.next();
                    if (day == null || day.length() != 10) continue;
                    JSONObject item = histObj.optJSONObject(day);
                    if (item == null) continue;
                    long ms = Math.max(0L, Math.min(24L * 3600000L, item.optLong("ms", 0L)));
                    int r = Math.max(0, item.optInt("r", 0));
                    if (ms > 0L || r > 0) {
                        incoming.put(day, new HealthReminder.DayStat(day, ms, r));
                    }
                }
                HealthReminder.mergeFocusHistory(ctx, incoming);
            }

            // 3.6 模块掐表器预设
            JSONArray mtArr = root.optJSONArray("moduleTimers");
            if (mtArr != null && mtArr.length() > 0) {
                List<ModuleTimerManager.ModulePreset> presets = new ArrayList<>();
                for (int i = 0; i < mtArr.length(); i++) {
                    JSONObject o = mtArr.optJSONObject(i);
                    if (o == null) continue;
                    String n = o.optString("n", "").trim();
                    int m = o.optInt("m", 0);
                    if (!n.isEmpty()) {
                        presets.add(new ModuleTimerManager.ModulePreset(n, m));
                    }
                }
                if (!presets.isEmpty()) {
                    ModuleTimerManager.savePresets(ctx, presets);
                }
            }

            // 4. 倒数日
            JSONArray cdArr = root.optJSONArray("countdowns");
            if (cdArr != null) {
                List<CountdownStore.Event> events = new ArrayList<>();
                for (int i = 0; i < cdArr.length(); i++) {
                    JSONObject o = cdArr.optJSONObject(i);
                    if (o == null) continue;
                    String name = o.optString("name", "").trim();
                    int y = o.optInt("y", 0);
                    int m = o.optInt("m", 0);
                    int d = o.optInt("d", 0);
                    if (!name.isEmpty() && y > 0 && m > 0 && d > 0) {
                        events.add(new CountdownStore.Event(
                                o.optLong("id", System.nanoTime() + i), name, y, m, d,
                                o.optBoolean("star", false),
                                o.optInt("sy", 0), o.optInt("sm", 0), o.optInt("sd", 0)));
                    }
                }
                CountdownStore.save(ctx, events);
            }

            // 4.5 生词速记本
            JSONArray vocabArr = root.optJSONArray("vocab");
            if (vocabArr != null) {
                List<VocabStore.Entry> vocabList = new ArrayList<>();
                for (int i = 0; i < vocabArr.length(); i++) {
                    JSONObject o = vocabArr.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("w", "").trim();
                    if (!w.isEmpty()) {
                        vocabList.add(new VocabStore.Entry(
                                o.optLong("id", System.nanoTime() + i),
                                w,
                                o.optString("ph", ""),
                                o.optString("m", ""),
                                o.optBoolean("ok", false),
                                o.optLong("t", System.currentTimeMillis())));
                    }
                }
                VocabStore.save(ctx, vocabList);
            }

            // 5. 快捷开关
            JSONObject prefs = root.optJSONObject("prefs");
            if (prefs != null) {
                sp.edit()
                        .putBoolean(MainActivity.KEY_ENABLE_ALT_A,
                                prefs.optBoolean("enableAltA", true))
                        .putBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK,
                                prefs.optBoolean("enablePhraseDock", true))
                        .apply();
            }

            PhraseDockManager.refreshIfVisible(ctx);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            restoring = false;
        }
    }
}
