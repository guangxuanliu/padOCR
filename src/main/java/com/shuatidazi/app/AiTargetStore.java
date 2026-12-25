package com.shuatidazi.app;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.content.SharedPreferences;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 快捷跳转 AI 目标配置：
 * 支持 Google AI Studio (PWA/网页)、Gemini App、DeepSeek App、千问 App、
 * 以及从已安装应用列表任意选择（含 Chrome/Edge PWA）或自定义网址。
 */
public final class AiTargetStore {
    private static final String KEY_ID = "ai_target_id_v1";
    private static final String KEY_LABEL = "ai_target_label_v1";
    private static final String KEY_PKG = "ai_target_pkg_v1";
    private static final String KEY_URL = "ai_target_url_v1";
    private static final String KEY_CUSTOM_LIST = "ai_target_custom_list_v1";
    static final int MAX_CUSTOM_TARGETS = 12;

    public static final String ID_AI_STUDIO = "ai_studio";
    public static final String ID_GEMINI = "gemini";
    public static final String ID_DEEPSEEK = "deepseek";
    public static final String ID_QIANWEN = "qianwen";
    public static final String ID_CUSTOM_APP = "custom_app";
    public static final String ID_CUSTOM_URL = "custom_url";

    public static final class Target {
        public final String id;
        public final String label;
        public final String packageName;
        public final String url;

        public Target(String id, String label, String packageName, String url) {
            this.id = id == null ? ID_AI_STUDIO : id;
            this.label = (label == null || label.trim().isEmpty()) ? "AI Studio" : label.trim();
            this.packageName = packageName == null ? "" : packageName.trim();
            this.url = url == null ? "" : url.trim();
        }
    }

    public static final Target[] PRESETS = {
            new Target(ID_AI_STUDIO, "AI Studio", "", MainActivity.AI_STUDIO_URL),
            new Target(ID_GEMINI, "Gemini", "com.google.android.apps.bard", "https://gemini.google.com/app"),
            new Target(ID_DEEPSEEK, "DeepSeek", "com.deepseek.chat", "https://chat.deepseek.com/"),
            new Target(ID_QIANWEN, "千问", "com.aliyun.tongyi", "https://tongyi.aliyun.com/qianwen/")
    };

    private AiTargetStore() {}

    public static boolean isPresetId(String id) {
        return ID_AI_STUDIO.equals(id)
                || ID_GEMINI.equals(id)
                || ID_DEEPSEEK.equals(id)
                || ID_QIANWEN.equals(id);
    }

    public static boolean sameTarget(Target a, Target b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (isPresetId(a.id) && isPresetId(b.id)) {
            return a.id.equals(b.id);
        }
        if (isPresetId(a.id) != isPresetId(b.id)) {
            return false;
        }
        if (!a.packageName.isEmpty() || !b.packageName.isEmpty()) {
            return !a.packageName.isEmpty() && a.packageName.equalsIgnoreCase(b.packageName);
        }
        if (!a.url.isEmpty() || !b.url.isEmpty()) {
            return !a.url.isEmpty() && a.url.equalsIgnoreCase(b.url);
        }
        return a.id.equals(b.id) && a.label.equalsIgnoreCase(b.label);
    }

    public static String formatChipLabel(Target t) {
        String raw = (t == null || t.label == null || t.label.trim().isEmpty()) ? "AI Studio" : t.label.trim();
        String shortLbl = raw.length() > 9 ? raw.substring(0, 8) + "…" : raw;
        return shortLbl + " ▾";
    }

    public static String formatDockLabel(Target t) {
        String raw = (t == null || t.label == null || t.label.trim().isEmpty()) ? "AI Studio" : t.label.trim();
        String shortLbl = raw.length() > 9 ? raw.substring(0, 8) + "…" : raw;
        return shortLbl + "▾";
    }

    static List<Target> upsertCustomTargetList(List<Target> existing, Target candidate) {
        List<Target> out = new ArrayList<>();
        if (candidate != null && !isPresetId(candidate.id)) {
            out.add(candidate);
        }
        if (existing != null) {
            for (Target item : existing) {
                if (item == null || isPresetId(item.id)) continue;
                if (candidate != null && sameTarget(item, candidate)) continue;
                boolean dup = false;
                for (Target kept : out) {
                    if (sameTarget(kept, item)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    out.add(item);
                }
                if (out.size() >= MAX_CUSTOM_TARGETS) break;
            }
        }
        if (out.size() > MAX_CUSTOM_TARGETS) {
            return new ArrayList<>(out.subList(0, MAX_CUSTOM_TARGETS));
        }
        return out;
    }

    static List<Target> mergeSelectableTargets(Target current, List<Target> customList) {
        List<Target> out = new ArrayList<>();
        Collections.addAll(out, PRESETS);
        if (customList != null) {
            for (Target item : customList) {
                if (item == null || isPresetId(item.id)) continue;
                boolean dup = false;
                for (Target existing : out) {
                    if (sameTarget(existing, item)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    out.add(item);
                }
            }
        }
        if (current != null && !isPresetId(current.id)) {
            boolean dup = false;
            for (Target existing : out) {
                if (sameTarget(existing, current)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                out.add(current);
            }
        }
        return out;
    }

    static String serializeCustomTargetsJson(List<Target> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (Target t : list) {
                if (t == null || isPresetId(t.id)) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", t.id);
                    o.put("label", t.label);
                    o.put("pkg", t.packageName);
                    o.put("url", t.url);
                    arr.put(o);
                } catch (Throwable ignored) {
                }
            }
        }
        return arr.toString();
    }

    static List<Target> parseCustomTargetsJson(String json) {
        List<Target> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "").trim();
                if (id.isEmpty() || isPresetId(id)) continue;
                String label = o.optString("label", "").trim();
                String pkg = o.optString("pkg", "").trim();
                String url = o.optString("url", "").trim();
                if (pkg.isEmpty() && url.isEmpty()) continue;
                Target t = new Target(id, label, pkg, url);
                boolean dup = false;
                for (Target existing : out) {
                    if (sameTarget(existing, t)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    out.add(t);
                }
                if (out.size() >= MAX_CUSTOM_TARGETS) break;
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static Target load(Context ctx) {
        if (ctx == null) return PRESETS[0];
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String id = sp.getString(KEY_ID, ID_AI_STUDIO);
        String label = sp.getString(KEY_LABEL, "AI Studio");
        String pkg = sp.getString(KEY_PKG, "");
        String url = sp.getString(KEY_URL, MainActivity.AI_STUDIO_URL);
        return new Target(id, label, pkg, url);
    }

    public static List<Target> loadCustomTargets(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        return parseCustomTargetsJson(sp.getString(KEY_CUSTOM_LIST, "[]"));
    }

    public static void saveCustomTargets(Context ctx, List<Target> targets) {
        if (ctx == null) return;
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CUSTOM_LIST, serializeCustomTargetsJson(targets))
                .apply();
    }

    public static void removeCustomTarget(Context ctx, Target target) {
        if (ctx == null || target == null || isPresetId(target.id)) return;
        List<Target> currentList = loadCustomTargets(ctx);
        List<Target> filtered = new ArrayList<>();
        for (Target item : currentList) {
            if (!sameTarget(item, target)) {
                filtered.add(item);
            }
        }
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit()
                .putString(KEY_CUSTOM_LIST, serializeCustomTargetsJson(filtered));
        if (sameTarget(load(ctx), target)) {
            Target fallback = PRESETS[0];
            ed.putString(KEY_ID, fallback.id)
                    .putString(KEY_LABEL, fallback.label)
                    .putString(KEY_PKG, fallback.packageName)
                    .putString(KEY_URL, fallback.url);
        }
        ed.apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static List<Target> getSelectableTargets(Context ctx) {
        if (ctx == null) return mergeSelectableTargets(PRESETS[0], null);
        return mergeSelectableTargets(load(ctx), loadCustomTargets(ctx));
    }

    public static void save(Context ctx, Target target) {
        if (ctx == null || target == null) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ID, target.id)
                .putString(KEY_LABEL, target.label)
                .putString(KEY_PKG, target.packageName)
                .putString(KEY_URL, target.url);
        if (!isPresetId(target.id)) {
            List<Target> updated = upsertCustomTargetList(loadCustomTargets(ctx), target);
            ed.putString(KEY_CUSTOM_LIST, serializeCustomTargetsJson(updated));
        }
        ed.apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static String describe(Target t) {
        if (t == null) return "AI Studio";
        if (ID_AI_STUDIO.equals(t.id)) return "Google AI Studio（优先唤起 PWA / 网页）";
        if (ID_GEMINI.equals(t.id)) return "Gemini App（未安装时打开网页）";
        if (ID_DEEPSEEK.equals(t.id)) return "DeepSeek App（未安装时打开网页）";
        if (ID_QIANWEN.equals(t.id)) return "千问 App（未安装时打开网页）";
        if (!t.packageName.isEmpty()) return t.label + "（应用：" + t.packageName + "）";
        return t.label + "（" + t.url + "）";
    }

    /**
     * 启动指定 AI 目标并优先通过 ACTION_SEND 将文字直达目标 App（如 Gemini/DeepSeek/千问/豆包等原生 App），
     * 省去手动粘贴；若目标为 PWA/WebAPK 或不支持文字分享接收，则平滑回退到桌面级热切启动（不闪 LOGO）。
     */
    public static boolean launchWithText(Context ctx, Target target, String text, String fallbackTip) {
        if (ctx == null || target == null) return false;
        if (text != null && !text.trim().isEmpty()) {
            PackageManager pm = ctx.getPackageManager();
            String pkg = resolveTargetPackage(pm, target);
            if (pkg != null && !isWebApkPackage(pkg) && tryDirectShareText(ctx, pm, pkg, text)) {
                showTip(ctx, "已直达发送到 " + target.label);
                return true;
            }
        }
        return launch(ctx, target, fallbackTip);
    }

    /**
     * 启动指定 AI 目标并优先通过 ACTION_SEND 将图片直达目标 App（如 Gemini/DeepSeek/千问/豆包等原生 App），
     * 省去手动粘贴；若目标为 PWA/WebAPK 或不支持图片分享接收，则平滑回退到桌面级热切启动（不闪 LOGO）。
     */
    public static boolean launchWithImage(Context ctx, Target target, Uri imageUri, String fallbackTip) {
        if (ctx == null || target == null) return false;
        if (imageUri != null) {
            PackageManager pm = ctx.getPackageManager();
            String pkg = resolveTargetPackage(pm, target);
            if (pkg != null && !isWebApkPackage(pkg) && tryDirectShareImage(ctx, pm, pkg, imageUri)) {
                showTip(ctx, "已直达发送图片到 " + target.label);
                return true;
            }
        }
        return launch(ctx, target, fallbackTip);
    }

    /** 启动指定 AI 目标（优先精确包名 → 模糊匹配已安装 PWA/App → 网页 URL 兜底）。 */
    public static boolean launch(Context ctx, Target target, String copiedTip) {
        if (ctx == null || target == null) return false;
        PackageManager pm = ctx.getPackageManager();

        // 1 & 2. 精确包名或模糊匹配已安装 PWA/App，以与系统桌面图标完全一致的 Intent 唤起
        String resolvedPkg = resolveTargetPackage(pm, target);
        if (resolvedPkg != null && tryLaunchPackage(ctx, pm, resolvedPkg)) {
            showTip(ctx, copiedTip != null ? copiedTip : ("已复制，去 " + target.label + " 粘贴即可"));
            return true;
        }

        // 3. 回退通过 URL 打开（Chrome/Edge 已安装 PWA 时系统会自动拉起 PWA 窗口）
        if (!target.url.isEmpty()) {
            try {
                String u = target.url.trim();
                if (!u.startsWith("http://") && !u.startsWith("https://")) {
                    u = "https://" + u;
                }
                Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(webIntent);
                showTip(ctx, copiedTip != null ? copiedTip : ("已复制，去 " + target.label + " 粘贴即可"));
                return true;
            } catch (Throwable ignored) {
            }
        }

        Toast.makeText(ctx, "未找到已安装的「" + target.label + "」，请检查快捷目标设置", Toast.LENGTH_LONG).show();
        return false;
    }

    private static String resolveTargetPackage(PackageManager pm, Target target) {
        if (pm == null || target == null) return null;
        if (!target.packageName.isEmpty() && buildDesktopLaunchIntent(pm, target.packageName) != null) {
            return target.packageName;
        }
        return findMatchingLauncherPackage(pm, target);
    }

    static boolean isWebApkPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return pkg.toLowerCase(Locale.ROOT).contains("webapk");
    }

    private static boolean tryDirectShareText(Context ctx, PackageManager pm, String pkg, String text) {
        if (ctx == null || pm == null || pkg == null || pkg.isEmpty() || text == null || text.trim().isEmpty()) {
            return false;
        }
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, text);
            send.setPackage(pkg);
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            List<ActivityInfo> receivers = findExportedShareReceivers(pm, send);
            if (receivers.isEmpty()) return false;
            if (receivers.size() == 1) {
                ActivityInfo ai = receivers.get(0);
                send.setComponent(new ComponentName(ai.packageName, ai.name));
            }
            ctx.startActivity(send);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryDirectShareImage(Context ctx, PackageManager pm, String pkg, Uri imageUri) {
        if (ctx == null || pm == null || pkg == null || pkg.isEmpty() || imageUri == null) {
            return false;
        }
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, imageUri);
            send.setClipData(ClipData.newUri(ctx.getContentResolver(), "ShuatiBuddy", imageUri));
            send.setPackage(pkg);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);

            List<ActivityInfo> receivers = findExportedShareReceivers(pm, send);
            if (receivers.isEmpty()) return false;
            if (receivers.size() == 1) {
                ActivityInfo ai = receivers.get(0);
                send.setComponent(new ComponentName(ai.packageName, ai.name));
            }
            try {
                ctx.grantUriPermission(pkg, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {
            }
            ctx.startActivity(send);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static List<ActivityInfo> findExportedShareReceivers(PackageManager pm, Intent sendIntent) {
        List<ActivityInfo> out = new ArrayList<>();
        if (pm == null || sendIntent == null) return out;
        try {
            List<ResolveInfo> ris = pm.queryIntentActivities(sendIntent, 0);
            if (ris == null) return out;
            for (ResolveInfo ri : ris) {
                if (ri == null || ri.activityInfo == null) continue;
                ActivityInfo ai = ri.activityInfo;
                if (!ai.exported) continue;
                if (ai.permission != null && !ai.permission.isEmpty()) continue;
                out.add(ai);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static boolean tryLaunchPackage(Context ctx, PackageManager pm, String pkg) {
        if (pm == null || pkg == null || pkg.isEmpty()) return false;
        try {
            Intent launch = buildDesktopLaunchIntent(pm, pkg);
            if (launch != null) {
                ctx.startActivity(launch);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 构造与系统桌面图标完全一致的启动 Intent：
     * PackageManager.getLaunchIntentForPackage() 会残留 mPackage=pkg 且缺少 FLAG_ACTIVITY_RESET_TASK_IF_NEEDED，
     * 导致 Android 用 Intent.filterEquals() 比对后台已有任务（桌面启动时 mPackage=null）失败，
     * 进而重新创建根 Activity（对 Chrome WebAPK/PWA 即重弹 Splash Screen LOGO 并卡顿数秒）。
     * 此处仅设置 ACTION_MAIN + CATEGORY_LAUNCHER + Component（mPackage 保持 null）+ 桌面标准 Flag，
     * 使已有后台任务直接秒切回原会话、不闪 LOGO。
     */
    static Intent buildDesktopLaunchIntent(PackageManager pm, String pkg) {
        if (pm == null || pkg == null || pkg.isEmpty()) return null;
        try {
            ComponentName comp = null;
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LAUNCHER);
            query.setPackage(pkg);
            List<ResolveInfo> ris = pm.queryIntentActivities(query, 0);
            if (ris != null && !ris.isEmpty() && ris.get(0) != null && ris.get(0).activityInfo != null) {
                ActivityInfo ai = ris.get(0).activityInfo;
                comp = new ComponentName(ai.packageName, ai.name);
            }
            if (comp == null) {
                Intent fallback = pm.getLaunchIntentForPackage(pkg);
                if (fallback == null) return null;
                comp = fallback.getComponent();
                if (comp == null) {
                    fallback.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    return fallback;
                }
            }
            Intent desktopIntent = new Intent(Intent.ACTION_MAIN);
            desktopIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            desktopIntent.setComponent(comp);
            desktopIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            return desktopIntent;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String findMatchingLauncherPackage(PackageManager pm, Target target) {
        if (pm == null || target == null) return null;
        String[] keywords;
        if (ID_AI_STUDIO.equals(target.id)) {
            keywords = new String[]{"ai studio", "aistudio"};
        } else if (ID_GEMINI.equals(target.id)) {
            keywords = new String[]{"gemini"};
        } else if (ID_DEEPSEEK.equals(target.id)) {
            keywords = new String[]{"deepseek"};
        } else if (ID_QIANWEN.equals(target.id)) {
            keywords = new String[]{"千问", "通义", "qianwen", "tongyi"};
        } else {
            return null;
        }
        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            if (apps == null) return null;
            for (ResolveInfo ri : apps) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null) continue;
                CharSequence lblCs = ri.loadLabel(pm);
                String lbl = lblCs == null ? "" : lblCs.toString().toLowerCase(Locale.ROOT);
                String lowPkg = pkg.toLowerCase(Locale.ROOT);
                // AI Studio 优先匹配 WebAPK / PWA（防止误匹配普通浏览器）
                if (ID_AI_STUDIO.equals(target.id)) {
                    for (String kw : keywords) {
                        if (lbl.contains(kw)) return pkg;
                    }
                    continue;
                }
                for (String kw : keywords) {
                    if (lbl.contains(kw) || lowPkg.contains(kw)) {
                        return pkg;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 列出设备上所有可启动应用（含已安装到桌面的 PWA WebAPK），供用户自由挑选。 */
    public static final class InstalledApp {
        public final String label;
        public final String packageName;

        public InstalledApp(String label, String packageName) {
            this.label = label;
            this.packageName = packageName;
        }
    }

    public static List<InstalledApp> listLauncherApps(Context ctx) {
        List<InstalledApp> result = new ArrayList<>();
        if (ctx == null) return result;
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(mainIntent, 0);
            if (apps == null) return result;
            String selfPkg = ctx.getPackageName();
            List<String> seen = new ArrayList<>();
            for (ResolveInfo ri : apps) {
                if (ri == null || ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(selfPkg) || seen.contains(pkg)) continue;
                seen.add(pkg);
                CharSequence cs = ri.loadLabel(pm);
                String lbl = (cs == null || cs.toString().trim().isEmpty()) ? pkg : cs.toString().trim();
                result.add(new InstalledApp(lbl, pkg));
            }
            Collections.sort(result, (a, b) -> {
                boolean aiA = isLikelyAiApp(a);
                boolean aiB = isLikelyAiApp(b);
                if (aiA != aiB) return aiA ? -1 : 1;
                return a.label.compareToIgnoreCase(b.label);
            });
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static boolean isLikelyAiApp(InstalledApp app) {
        String s = (app.label + " " + app.packageName).toLowerCase(Locale.ROOT);
        return s.contains("gemini") || s.contains("deepseek") || s.contains("ai studio")
                || s.contains("千问") || s.contains("通义") || s.contains("豆包")
                || s.contains("kimi") || s.contains("chatgpt") || s.contains("claude")
                || s.contains("webapk");
    }

    private static void showTip(Context ctx, String msg) {
        if (msg != null && !msg.isEmpty()) {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
        }
    }
}
