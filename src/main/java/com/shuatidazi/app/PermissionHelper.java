package com.shuatidazi.app;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

/** 权限状态检测与跳转的统一入口（悬浮窗 / 无障碍 / 本地存储）。 */
public final class PermissionHelper {
    private PermissionHelper() {}

    public static final int REQ_LEGACY_STORAGE = 4001;
    private static final String WRITE_SECURE = "android.permission.WRITE_SECURE_SETTINGS";

    public static boolean isOverlayGranted(Context ctx) {
        return Settings.canDrawOverlays(ctx);
    }

    /** 是否已具备跨卸载持久化的本地存储权限。 */
    public static boolean isStorageGranted(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    public static void requestStoragePermission(Activity act) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + act.getPackageName()));
                act.startActivity(intent);
            } catch (Exception e) {
                try {
                    act.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception ex) {
                    Toast.makeText(act, "请在 系统设置 - 应用 中手动开启「所有文件访问权限」", Toast.LENGTH_LONG).show();
                }
            }
        } else {
            act.requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQ_LEGACY_STORAGE);
        }
    }

    private static String serviceId(Context ctx) {
        return new ComponentName(ctx, ShortcutAccessibilityService.class).flattenToString();
    }

    /** 无障碍服务是否已开启（运行中，或已写入系统「已启用」列表）。 */
    public static boolean isA11yEnabled(Context ctx) {
        if (ShortcutAccessibilityService.isRunning()) return true;
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String id = serviceId(ctx);
            for (String s : enabled.split(":")) {
                if (s.equalsIgnoreCase(id)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 是否已通过 ADB 授予 WRITE_SECURE_SETTINGS（授予后可在应用内一键开启无障碍）。 */
    public static boolean canSelfEnable(Context ctx) {
        return ctx.checkSelfPermission(WRITE_SECURE) == PackageManager.PERMISSION_GRANTED;
    }

    public static String adbGrantCommand(Context ctx) {
        return "adb shell pm grant " + ctx.getPackageName() + " " + WRITE_SECURE;
    }

    /** 在已获得 WRITE_SECURE_SETTINGS 时，直接把本服务写入系统无障碍列表。 */
    public static boolean selfEnableA11y(Context ctx) {
        try {
            String id = serviceId(ctx);
            String cur = Settings.Secure.getString(
                    ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null) cur = "";
            boolean has = false;
            for (String s : cur.split(":")) {
                if (s.equalsIgnoreCase(id)) has = true;
            }
            String next = has ? cur : (cur.isEmpty() ? id : cur + ":" + id);
            Settings.Secure.putString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next);
            Settings.Secure.putInt(ctx.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 覆盖安装后系统列表已开启但服务未绑定时，通过间隔 200ms 开关一次触发系统立即重连（需 WRITE_SECURE_SETTINGS）。 */
    public static boolean restartA11yService(Context ctx) {
        if (!canSelfEnable(ctx)) return false;
        try {
            final Context app = ctx.getApplicationContext();
            final String id = serviceId(app);
            String cur = Settings.Secure.getString(
                    app.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null) cur = "";
            StringBuilder without = new StringBuilder();
            for (String s : cur.split(":")) {
                if (s == null || s.isEmpty() || s.equalsIgnoreCase(id)) continue;
                if (without.length() > 0) without.append(":");
                without.append(s);
            }
            final String withoutStr = without.toString();
            final String restored = withoutStr.isEmpty() ? id : withoutStr + ":" + id;
            Settings.Secure.putString(app.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, withoutStr);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    Settings.Secure.putString(app.getContentResolver(),
                            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, restored);
                    Settings.Secure.putInt(app.getContentResolver(),
                            Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                } catch (Throwable ignored) {
                }
            }, 200L);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 申请加入电池优化白名单；失败则退回到系统电池优化设置列表。 */
    public static void requestIgnoreBatteryOptimizations(Context ctx) {
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + ctx.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Exception e) {
            try {
                Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
            } catch (Exception e2) {
                openAppInfo(ctx);
            }
        }
    }

    public static void openOverlaySettings(Context ctx) {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(ctx, "请在 系统设置 - 应用 中手动开启悬浮窗权限", Toast.LENGTH_LONG).show();
        }
    }

    public static void openAccessibilitySettings(Context ctx) {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(ctx, "请手动前往 系统设置 - 无障碍", Toast.LENGTH_LONG).show();
        }
    }

    public static void openAppInfo(Context ctx) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + ctx.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(ctx, "请手动前往 系统设置 - 应用 - 刷题搭子", Toast.LENGTH_LONG).show();
        }
    }
}
