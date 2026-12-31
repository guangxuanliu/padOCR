package com.shuatidazi.app;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Android 原生状态栏下拉快捷磁贴：纯触屏/电容笔一步触发区域截屏，无需外接键盘或常驻悬浮球。
 */
public class ScreenshotTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile != null) {
            boolean ready = ShortcutAccessibilityService.isRunning();
            if (!ready) A11yWatchdog.checkSoon(this);
            tile.setState(ready ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.setLabel("区域截屏");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle(ready ? "点击框选" : "需开启无障碍");
            }
            tile.updateTile();
        }
    }

    @Override
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    public void onClick() {
        super.onClick();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        intent.putExtra(MainActivity.EXTRA_TRIGGER_AREA_SCREENSHOT, true);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this,
                    2026,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            //noinspection deprecation
            startActivityAndCollapse(intent);
        }
    }
}
