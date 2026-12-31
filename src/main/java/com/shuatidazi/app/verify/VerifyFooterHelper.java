package com.shuatidazi.app.verify;

/**
 * 核对浮窗底部操作栏三级自适应布局决策（纯 Java，便于 JVM 单测）。
 *
 * - Tier 0（常规宽度）：全部 5 个按钮带文字平铺，左侧显示完整字数与状态；
 * - Tier 1（中等紧凑宽度）：全部 5 个按钮依然平铺不折叠，仅将低频「分享」「复制」图标化，左侧字数精简；
 * - Tier 2（极端窄窗兜底）：隐藏左侧字数，仅将最低频「分享」收进 [⋯] 更多菜单，高频按钮绝不折叠。
 */
public final class VerifyFooterHelper {
    public static final int TIER_FULL = 0;
    public static final int TIER_COMPACT_ICONS = 1;
    public static final int TIER_OVERFLOW_SHARE = 2;

    private VerifyFooterHelper() {}

    public static int selectTier(
            int availPx,
            int fullButtonsWidthPx,
            int minFullCountWidthPx,
            int compactButtonsWidthPx,
            int minCompactCountWidthPx) {
        if (availPx >= fullButtonsWidthPx + Math.max(0, minFullCountWidthPx)) {
            return TIER_FULL;
        }
        if (availPx >= compactButtonsWidthPx + Math.max(0, minCompactCountWidthPx)) {
            return TIER_COMPACT_ICONS;
        }
        return TIER_OVERFLOW_SHARE;
    }

    public static String formatCountText(int charCount, String statusSuffix, int tier) {
        if (tier == TIER_OVERFLOW_SHARE) return "";
        if (tier == TIER_COMPACT_ICONS) return Math.max(0, charCount) + "字";
        String suffix = (statusSuffix == null || statusSuffix.isEmpty()) ? "已复制" : statusSuffix;
        return Math.max(0, charCount) + " 字 · " + suffix;
    }
}
