package com.shuatidazi.app.backup;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.AiTargetStore;
import com.shuatidazi.app.ChatHistoryStore;
import com.shuatidazi.app.CountdownStore;
import com.shuatidazi.app.HealthReminder;
import com.shuatidazi.app.KeepAliveForegroundService;
import com.shuatidazi.app.MainActivity;
import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.ModuleTimerManager;
import com.shuatidazi.app.OcrRouter;
import com.shuatidazi.app.PhraseDockManager;
import com.shuatidazi.app.PhraseStore;
import com.shuatidazi.app.PromptStore;
import com.shuatidazi.app.ReviewCalendarStore;
import com.shuatidazi.app.VocabStore;
import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.redact.SaveNameStore;
import com.shuatidazi.app.review.EbbinghausCalendar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 内置备份分区清单（完整保持既有 JSON schema 与旧版备份向后兼容性）。
 */
public final class BuiltinBackupSections {
    private static final List<BackupSection> ALL_SECTIONS = Collections.unmodifiableList(Arrays.asList(
            new PhrasesSection(),
            new OcrAndModelsSection(),
            new HealthAndFocusSection(),
            new ModuleTimersSection(),
            new CountdownsSection(),
            new VocabSection(),
            new EbbinghausSection(),
            new SaveNamesSection(),
            new ChatSessionsSection(),
            new PromptsSection(),
            new QuickPrefsSection()
    ));

    private BuiltinBackupSections() {}

    public static List<BackupSection> all() {
        return ALL_SECTIONS;
    }

    /** 1. 常用语。 */
    private static final class PhrasesSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            List<PhraseStore.Phrase> phrases = PhraseStore.load(ctx);
            JSONArray phraseArr = new JSONArray();
            for (PhraseStore.Phrase p : phrases) {
                JSONObject o = new JSONObject();
                o.put("title", p.title == null ? "" : p.title);
                o.put("content", p.content == null ? "" : p.content);
                phraseArr.put(o);
            }
            root.put("phrases", phraseArr);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONArray phraseArr = root.optJSONArray("phrases");
            if (phraseArr == null) return;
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
    }

    /** 2. 文字识别：渠道、模型、路由、AI 角色、快捷跳转 AI 与行为开关。 */
    private static final class OcrAndModelsSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            SharedPreferences sp = AppPrefs.get(ctx);
            root.put("catalogVersion", ModelStore.getCatalogVersion(ctx));

            JSONObject ocr = new JSONObject();
            ocr.put("selectedRoute", sp.getString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO));
            ocr.put("selectedChatRoute", sp.getString(OcrRouter.KEY_CHAT_ROUTE, OcrRouter.ROUTE_AUTO));
            ocr.put("autoFallback", sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true));
            ocr.put("showVerify", sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true));
            ocr.put("customModel", sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
            ocr.put("explainRole", OcrRouter.loadExplainRole(ctx));
            ocr.put("remoteCatalogUrl", ModelStore.getRemoteCatalogUrl(ctx));

            AiTargetStore.Target aiTarget = AiTargetStore.load(ctx);
            JSONObject aiObj = new JSONObject();
            aiObj.put("id", aiTarget.id);
            aiObj.put("label", aiTarget.label);
            aiObj.put("pkg", aiTarget.packageName);
            aiObj.put("url", aiTarget.url);
            ocr.put("aiTarget", aiObj);

            JSONArray customAiArr = new JSONArray();
            for (AiTargetStore.Target ct : AiTargetStore.loadCustomTargets(ctx)) {
                JSONObject co = new JSONObject();
                co.put("id", ct.id);
                co.put("label", ct.label);
                co.put("pkg", ct.packageName);
                co.put("url", ct.url);
                customAiArr.put(co);
            }
            ocr.put("aiCustomTargets", customAiArr);

            JSONArray pArr = new JSONArray();
            for (ModelStore.ProviderConfig p : ModelStore.loadProviders(ctx)) {
                JSONObject o = new JSONObject();
                o.put("id", p.id);
                o.put("name", p.name);
                o.put("baseUrl", p.baseUrl);
                String storedKey = options.includeApiKeys
                        ? (options.encryptKeysForAutoDisk ? BackupCrypto.protectApiKeyForDisk(p.apiKey) : p.apiKey)
                        : "";
                o.put("apiKey", storedKey);
                o.put("colorHex", p.colorHex);
                o.put("hint", p.hint);
                o.put("defaultThinkingStyle", p.defaultThinkingStyle);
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
                o.put("capability", m.capability);
                o.put("disableThinking", m.disableThinking);
                o.put("autoFallback", m.autoFallback);
                o.put("paid", m.paid);
                o.put("thinkingStyle", m.thinkingStyle);
                o.put("maxTokens", m.maxTokens);
                o.put("probeCandidate", m.probeCandidate);
                mArr.put(o);
            }
            ocr.put("models", mArr);
            root.put("ocr", ocr);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONObject ocr = root.optJSONObject("ocr");
            if (ocr == null) return;
            SharedPreferences sp = AppPrefs.get(ctx);

            JSONArray pArr = ocr.optJSONArray("providers");
            if (pArr != null && pArr.length() > 0) {
                List<ModelStore.ProviderConfig> existingProvs = ModelStore.loadProviders(ctx);
                List<ModelStore.ProviderConfig> providers = new ArrayList<>();
                for (int i = 0; i < pArr.length(); i++) {
                    JSONObject o = pArr.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "").trim();
                    if (id.isEmpty()) continue;
                    String apiKey = BackupCrypto.unprotectApiKeyFromDisk(o.optString("apiKey", "").trim()).trim();
                    if (apiKey.isEmpty()) {
                        ModelStore.ProviderConfig old = ModelStore.findProvider(existingProvs, id);
                        if (old != null && !old.apiKey.isEmpty()) apiKey = old.apiKey;
                    }
                    providers.add(new ModelStore.ProviderConfig(
                            id,
                            o.optString("name", ModelStore.getDefaultProviderName(id)),
                            o.optString("baseUrl", ModelStore.getDefaultBaseUrl(id)).trim(),
                            apiKey,
                            o.optString("colorHex", ModelStore.getProviderColorHex(id)),
                            o.optString("hint", ModelStore.getProviderHint(id)),
                            o.optString("defaultThinkingStyle", "")));
                }
                for (ModelStore.ProviderConfig def : ModelStore.getDefaultProviders(ctx)) {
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
                            o.optBoolean("paid", false),
                            o.optString("thinkingStyle", ""),
                            o.optInt("maxTokens", 0),
                            o.optBoolean("probeCandidate", false),
                            o.optString("capability", "")));
                }
                ModelStore.saveModels(ctx, models);
            }

            int restoredCatalogVer = root.optInt("catalogVersion", 0);
            sp.edit()
                    .putInt(ModelStore.KEY_CATALOG_VERSION, restoredCatalogVer)
                    .putString(OcrRouter.KEY_SELECTED_ROUTE,
                            ocr.optString("selectedRoute", OcrRouter.ROUTE_AUTO))
                    .putString(OcrRouter.KEY_CHAT_ROUTE,
                            ocr.optString("selectedChatRoute", OcrRouter.ROUTE_AUTO))
                    .putBoolean(MainActivity.KEY_AUTO_FALLBACK,
                            ocr.optBoolean("autoFallback", true))
                    .putBoolean(MainActivity.KEY_SHOW_VERIFY,
                            ocr.optBoolean("showVerify", true))
                    .putString(OcrRouter.KEY_CUSTOM_MODEL,
                            ocr.optString("customModel", ""))
                    .putInt(OcrRouter.KEY_EXPLAIN_ROLE,
                            ocr.optInt("explainRole", OcrRouter.EXPLAIN_ROLE_LANGUAGE))
                    .apply();
            String rUrl = ocr.optString("remoteCatalogUrl", "").trim();
            if (!rUrl.isEmpty()) {
                ModelStore.saveRemoteCatalogUrl(ctx, rUrl);
            }
            // 恢复旧版备份后立即触发一次幂等目录升级，防止失效预设复活
            ModelStore.ensureCatalogSynced(ctx);

            JSONArray customAiArr = ocr.optJSONArray("aiCustomTargets");
            if (customAiArr != null) {
                List<AiTargetStore.Target> customTargets = new ArrayList<>();
                for (int i = 0; i < customAiArr.length(); i++) {
                    JSONObject co = customAiArr.optJSONObject(i);
                    if (co == null) continue;
                    String cid = co.optString("id", "").trim();
                    if (cid.isEmpty() || AiTargetStore.isPresetId(cid)) continue;
                    String clbl = co.optString("label", "").trim();
                    String cpkg = co.optString("pkg", "").trim();
                    String curl = co.optString("url", "").trim();
                    if (cpkg.isEmpty() && curl.isEmpty()) continue;
                    customTargets.add(new AiTargetStore.Target(cid, clbl, cpkg, curl));
                }
                AiTargetStore.saveCustomTargets(ctx, customTargets);
            }

            JSONObject aiObj = ocr.optJSONObject("aiTarget");
            if (aiObj != null) {
                AiTargetStore.save(ctx, new AiTargetStore.Target(
                        aiObj.optString("id", AiTargetStore.ID_AI_STUDIO),
                        aiObj.optString("label", "AI Studio"),
                        aiObj.optString("pkg", ""),
                        aiObj.optString("url", MainActivity.AI_STUDIO_URL)));
            }
        }
    }

    /** 3 & 3.5. 久坐提醒配置与按天专注统计历史。 */
    private static final class HealthAndFocusSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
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
            health.put("dimOnRest", hc.dimOnRest);
            health.put("dailyGoalMin", hc.dailyGoalMin);
            health.put("stretch", hc.stretch == null ? "" : hc.stretch);
            root.put("health", health);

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
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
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
                hc.dimOnRest = health.optBoolean("dimOnRest", d.dimOnRest);
                hc.dailyGoalMin = Math.max(0, health.optInt("dailyGoalMin", d.dailyGoalMin));
                hc.stretch = health.optString("stretch", d.stretch);
                HealthReminder.saveConfig(ctx, hc);
            }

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
        }
    }

    /** 3.6. 模块掐表器预设。 */
    private static final class ModuleTimersSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            JSONArray mtArr = new JSONArray();
            for (ModuleTimerManager.ModulePreset mp : ModuleTimerManager.loadPresets(ctx)) {
                JSONObject o = new JSONObject();
                o.put("n", mp.name);
                o.put("m", mp.minutes);
                mtArr.put(o);
            }
            root.put("moduleTimers", mtArr);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONArray mtArr = root.optJSONArray("moduleTimers");
            if (mtArr == null || mtArr.length() == 0) return;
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
    }

    /** 4. 倒数日。 */
    private static final class CountdownsSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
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
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONArray cdArr = root.optJSONArray("countdowns");
            if (cdArr == null) return;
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
    }

    /** 4.5. 生词速记本。 */
    private static final class VocabSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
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
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONArray vocabArr = root.optJSONArray("vocab");
            if (vocabArr == null) return;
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
    }

    /** 4.6. 艾宾浩斯复习日历（配置 + 可选日期备忘）。 */
    private static final class EbbinghausSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            ReviewCalendarStore.Config rc = ReviewCalendarStore.loadConfig(ctx);
            JSONObject ebObj = new JSONObject();
            JSONArray ebIntArr = new JSONArray();
            for (int v : rc.intervals) ebIntArr.put(v);
            ebObj.put("intervals", ebIntArr);
            ebObj.put("startDate", rc.startDateKey == null ? "" : rc.startDateKey);
            ebObj.put("showOnHome", rc.showOnHome);
            ebObj.put("dayCutoffHour", rc.dayCutoffHour);
            ebObj.put("notifyEnabled", rc.notifyEnabled);
            ebObj.put("notifyHour", rc.notifyHour);
            ebObj.put("notifyMinute", rc.notifyMinute);
            JSONObject memosObj = new JSONObject();
            for (Map.Entry<String, String> me : ReviewCalendarStore.loadMemos(ctx).entrySet()) {
                memosObj.put(me.getKey(), me.getValue());
            }
            ebObj.put("memos", memosObj);
            root.put("ebbinghaus", ebObj);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONObject ebObj = root.optJSONObject("ebbinghaus");
            if (ebObj == null) return;
            ReviewCalendarStore.Config rc = ReviewCalendarStore.defaultConfig();
            JSONArray intArr = ebObj.optJSONArray("intervals");
            if (intArr != null && intArr.length() > 0) {
                int[] tmp = new int[intArr.length()];
                for (int i = 0; i < intArr.length(); i++) {
                    tmp[i] = intArr.optInt(i, 0);
                }
                rc.intervals = tmp;
            }
            rc.startDateKey = ebObj.optString("startDate", "").trim();
            rc.showOnHome = ebObj.optBoolean("showOnHome", true);
            rc.dayCutoffHour = ebObj.optInt("dayCutoffHour", EbbinghausCalendar.DEFAULT_DAY_CUTOFF_HOUR);
            rc.notifyEnabled = ebObj.optBoolean("notifyEnabled", false);
            rc.notifyHour = ebObj.optInt("notifyHour", 8);
            rc.notifyMinute = ebObj.optInt("notifyMinute", 30);
            ReviewCalendarStore.saveConfigInternal(ctx, rc, false);

            JSONObject memosObj = ebObj.optJSONObject("memos");
            if (memosObj != null) {
                TreeMap<String, String> incomingMemos = new TreeMap<>();
                Iterator<String> mit = memosObj.keys();
                while (mit.hasNext()) {
                    String k = mit.next();
                    String v = memosObj.optString(k, "").trim();
                    if (!v.isEmpty()) incomingMemos.put(k, v);
                }
                ReviewCalendarStore.saveMemosInternal(ctx, incomingMemos, false);
            }
        }
    }

    /** 4.7. 命名保存常用名称与偏好。 */
    private static final class SaveNamesSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            JSONObject snObj = new JSONObject();
            JSONArray snArr = new JSONArray();
            for (String name : SaveNameStore.loadHistory(ctx)) {
                snArr.put(name);
            }
            snObj.put("history", snArr);
            snObj.put("appendTs", SaveNameStore.isAppendTimestamp(ctx));
            snObj.put("stampHeader", SaveNameStore.isStampHeader(ctx));
            root.put("saveNames", snObj);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONObject snObj = root.optJSONObject("saveNames");
            if (snObj == null) return;
            JSONArray snArr = snObj.optJSONArray("history");
            if (snArr != null) {
                List<String> names = new ArrayList<>();
                for (int i = 0; i < snArr.length(); i++) {
                    String n = snArr.optString(i, "").trim();
                    if (!n.isEmpty() && !names.contains(n)) names.add(n);
                }
                SaveNameStore.saveHistoryInternal(ctx, names, false);
            }
            SaveNameStore.setOptionsInternal(
                    ctx,
                    snObj.optBoolean("appendTs", true),
                    snObj.optBoolean("stampHeader", false),
                    false);
        }
    }

    /** 4.8. AI 速问最近对话记录。 */
    private static final class ChatSessionsSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            root.put("chatSessions", ChatHistoryStore.toJsonArray(ctx));
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONArray chatArr = root.optJSONArray("chatSessions");
            if (chatArr != null) {
                ChatHistoryStore.restoreFromJsonArray(ctx, chatArr);
            }
        }
    }

    /** 4.9. 自定义 AI 角色与提示词模板（兼容旧版无 prompts 字段的备份）。 */
    private static final class PromptsSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            root.put("prompts", PromptStore.toBackupJson(ctx));
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONObject promptsObj = root.optJSONObject("prompts");
            if (promptsObj != null) {
                PromptStore.restoreFromBackupJson(ctx, promptsObj, false);
            }
        }
    }

    /** 5. 快捷功能开关（恢复后同步悬浮球与前台守护服务）。 */
    private static final class QuickPrefsSection implements BackupSection {
        @Override
        public void exportTo(Context ctx, JSONObject root, BackupOptions options) throws Exception {
            SharedPreferences sp = AppPrefs.get(ctx);
            JSONObject prefs = new JSONObject();
            prefs.put("enableAltA", sp.getBoolean(MainActivity.KEY_ENABLE_ALT_A, true));
            prefs.put("enablePhraseDock", sp.getBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK, true));
            prefs.put("hideFromRecentsV2", sp.getBoolean(MainActivity.KEY_HIDE_FROM_RECENTS, false));
            prefs.put("keepAliveFgs", sp.getBoolean(MainActivity.KEY_KEEP_ALIVE_FGS, true));
            root.put("prefs", prefs);
        }

        @Override
        public void restoreFrom(Context ctx, JSONObject root) {
            JSONObject prefs = root.optJSONObject("prefs");
            if (prefs != null) {
                AppPrefs.get(ctx).edit()
                        .putBoolean(MainActivity.KEY_ENABLE_ALT_A,
                                prefs.optBoolean("enableAltA", true))
                        .putBoolean(MainActivity.KEY_ENABLE_PHRASE_DOCK,
                                prefs.optBoolean("enablePhraseDock", true))
                        .putBoolean(MainActivity.KEY_HIDE_FROM_RECENTS,
                                prefs.optBoolean("hideFromRecentsV2", false))
                        .putBoolean(MainActivity.KEY_KEEP_ALIVE_FGS,
                                prefs.optBoolean("keepAliveFgs", true))
                        .apply();
            }
            PhraseDockManager.refreshIfVisible(ctx);
            KeepAliveForegroundService.syncWithPreference(ctx);
        }
    }
}
