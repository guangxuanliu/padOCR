package com.shuatidazi.app.redact;

import android.graphics.Color;

/**
 * 图片处理工具常量与调色板定义。
 */
public final class RedactTools {
    public static final int TOOL_NONE = -1;
    public static final int TOOL_RECT = 0;
    public static final int TOOL_BRUSH = 1;
    public static final int TOOL_TEXT = 2;
    public static final int TOOL_STAMP = 3;
    public static final int TOOL_CROP = 4;
    public static final int TOOL_ARROW = 5;
    public static final int TOOL_STEP = 6;
    public static final int TOOL_MOSAIC = 7;
    public static final int TOOL_HIGHLIGHT = 8;

    public static final int[] HIGHLIGHT_COLORS = {
            Color.parseColor("#FACC15"),
            Color.parseColor("#4ADE80"),
            Color.parseColor("#F472B6"),
            Color.parseColor("#38BDF8"),
            Color.parseColor("#FB923C")
    };

    public static final int[] BRUSH_COLORS = {
            Color.WHITE,
            Color.parseColor("#111827"),
            Color.parseColor("#EF4444"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#FACC15")
    };
    public static final String[] BRUSH_SIZE_LABELS = {"细", "中", "粗", "特粗"};

    public static final int[] TEXT_COLORS = {
            Color.parseColor("#EF4444"),
            Color.parseColor("#111827"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#F59E0B"),
            Color.WHITE
    };
    public static final String[] TEXT_SIZE_LABELS = {"小", "中", "大", "特大"};
    public static final String[] ARROW_SIZE_LABELS = {"细", "中", "粗", "特粗"};
    public static final int[] STEP_COLORS = {
            Color.parseColor("#EF4444"),
            Color.parseColor("#2563EB"),
            Color.parseColor("#16A34A"),
            Color.parseColor("#F59E0B"),
            Color.parseColor("#111827")
    };
    public static final String[] STEP_SIZE_LABELS = {"小", "中", "大"};
    public static final String[] MOSAIC_SIZE_LABELS = {"细", "中", "粗"};

    private RedactTools() {}
}
