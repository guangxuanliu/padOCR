package com.shuatidazi.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.content.SharedPreferences;
import android.widget.Toast;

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

    public static Target load(Context ctx) {
        if (ctx == null) return PRESETS[0];
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String id = sp.getString(KEY_ID, ID_AI_STUDIO);
        String label = sp.getString(KEY_LABEL, "AI Studio");
        String pkg = sp.getString(KEY_PKG, "");
        String url = sp.getString(KEY_URL, MainActivity.AI_STUDIO_URL);
        return new Target(id, label, pkg, url);
    }

    public static void save(Context ctx, Target target) {
        if (ctx == null || target == null) return;
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ID, target.id)
                .putString(KEY_LABEL, target.label)
                .putString(KEY_PKG, target.packageName)
                .putString(KEY_URL, target.url)
                .apply();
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

    /** 启动指定 AI 目标（优先精确包名 → 模糊匹配已安装 PWA/App → 网页 URL 兜底）。 */
    public static boolean launch(Context ctx, Target target, String copiedTip) {
        if (ctx == null || target == null) return false;
        PackageManager pm = ctx.getPackageManager();

        // 1. 若配置了明确包名，优先直接启动 App
        if (!target.packageName.isEmpty()) {
            if (tryLaunchPackage(ctx, pm, target.packageName)) {
                showTip(ctx, copiedTip != null ? copiedTip : ("已复制，去 " + target.label + " 粘贴即可"));
                return true;
            }
        }

        // 2. 针对常见 AI / PWA（如 Google AI Studio WebAPK、不同渠道包名的千问/DeepSeek/Gemini），按应用名模糊匹配一次
        String matchedPkg = findMatchingLauncherPackage(pm, target);
        if (matchedPkg != null && tryLaunchPackage(ctx, pm, matchedPkg)) {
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

    private static boolean tryLaunchPackage(Context ctx, PackageManager pm, String pkg) {
        if (pm == null || pkg == null || pkg.isEmpty()) return false;
        try {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(launch);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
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
