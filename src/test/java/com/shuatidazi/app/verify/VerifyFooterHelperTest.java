package com.shuatidazi.app.verify;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VerifyFooterHelperTest {

    @Test
    public void selectTier_followsThreeTierThresholds() {
        int fullBtns = 420;
        int minFullCount = 72;
        int compactBtns = 330;
        int minCompactCount = 32;

        // 常规宽度：全部平铺且显示完整状态
        assertEquals(VerifyFooterHelper.TIER_FULL,
                VerifyFooterHelper.selectTier(600, fullBtns, minFullCount, compactBtns, minCompactCount));
        assertEquals(VerifyFooterHelper.TIER_FULL,
                VerifyFooterHelper.selectTier(492, fullBtns, minFullCount, compactBtns, minCompactCount));

        // 中等紧凑宽度：仍全部平铺，仅将分享/复制图标化
        assertEquals(VerifyFooterHelper.TIER_COMPACT_ICONS,
                VerifyFooterHelper.selectTier(491, fullBtns, minFullCount, compactBtns, minCompactCount));
        assertEquals(VerifyFooterHelper.TIER_COMPACT_ICONS,
                VerifyFooterHelper.selectTier(362, fullBtns, minFullCount, compactBtns, minCompactCount));

        // 极端窄窗兜底：隐藏字数并仅将分享收进 [⋯]
        assertEquals(VerifyFooterHelper.TIER_OVERFLOW_SHARE,
                VerifyFooterHelper.selectTier(361, fullBtns, minFullCount, compactBtns, minCompactCount));
        assertEquals(VerifyFooterHelper.TIER_OVERFLOW_SHARE,
                VerifyFooterHelper.selectTier(260, fullBtns, minFullCount, compactBtns, minCompactCount));
    }

    @Test
    public void formatCountText_adaptsToTier() {
        assertEquals("128 字 · 已复制",
                VerifyFooterHelper.formatCountText(128, "已复制", VerifyFooterHelper.TIER_FULL));
        assertEquals("128 字 · 已修改",
                VerifyFooterHelper.formatCountText(128, "已修改", VerifyFooterHelper.TIER_FULL));
        assertEquals("0 字 · 已复制",
                VerifyFooterHelper.formatCountText(-5, "", VerifyFooterHelper.TIER_FULL));
        assertEquals("128字",
                VerifyFooterHelper.formatCountText(128, "已修改", VerifyFooterHelper.TIER_COMPACT_ICONS));
        assertEquals("",
                VerifyFooterHelper.formatCountText(128, "已复制", VerifyFooterHelper.TIER_OVERFLOW_SHARE));
    }
}
