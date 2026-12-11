package com.shuatidazi.app;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * 状态栏下拉控制中心快捷磁贴：纯触屏/手写笔模式下无需常驻悬浮球即可一步区域截屏。
 */
public class ScreenshotTileService extends TileService {
    public static final String EXTRA_TILE_SCREENSHOT = "from_qs_tile_screenshot";

    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(ShortcutAccessibilityService.isRunning()
                    ? Tile.STATE_ACTIVE
                    : Tile.STATE_INACTIVE);
            tile.setLabel("区域截屏");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(ShortcutAccessibilityService.isRunning() ? "刷题搭子" : "需开无障碍");
            }
            tile.updateTile();
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Override
    public void onClick() {
        super.onClick();
        Intent intent;
        if (!ShortcutAccessibilityService.isRunning()) {
            intent = new Intent(this, HomeActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Toast.makeText(this, "请先开启「刷题搭子」无障碍服务以使用区域截屏", Toast.LENGTH_LONG).show();
        } else {
            intent = new Intent(this, MainActivity.class);
            intent.putExtra(EXTRA_TILE_SCREENSHOT, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        }

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(
                        this,
                        2048,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (Throwable t) {
            try {
                startActivity(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Android 13+ 一键请求向系统下拉控制中心添加「区域截屏」磁贴。 */
    public static void requestAddTile(Context ctx) {
        if (ctx == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                StatusBarManager sbm = ctx.getSystemService(StatusBarManager.class);
                if (sbm != null) {
                    sbm.requestAddTileService(
                            new ComponentName(ctx, ScreenshotTileService.class),
                            "区域截屏",
                            Icon.createWithResource(ctx, R.drawable.ic_qs_screenshot),
                            ctx.getMainExecutor(),
                            result -> {
                                if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    Toast.makeText(ctx, "✅ 已将「区域截屏」添加到下拉控制中心", Toast.LENGTH_SHORT).show();
                                } else if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                    Toast.makeText(ctx, "下拉控制中心里已有「区域截屏」磁贴啦", Toast.LENGTH_SHORT).show();
                                } else {
                                    Toast.makeText(ctx, "可随时在下拉控制中心点编辑手动拖入「区域截屏」", Toast.LENGTH_LONG).show();
                                }
                            });
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(ctx, "请下拉状态栏控制中心 → 点击编辑图标 → 将「区域截屏」拖入面板", Toast.LENGTH_LONG).show();
    }
}
