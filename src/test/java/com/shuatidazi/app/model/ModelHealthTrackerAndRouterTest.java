package com.shuatidazi.app.model;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ModelHealthTrackerAndRouterTest {
    private AtomicLong fakeNow;

    @Before
    public void setUp() {
        fakeNow = new AtomicLong(1_000_000L);
        ModelHealthTracker.clearAll();
        ModelHealthTracker.setClockForTest(fakeNow::get);
    }

    @After
    public void tearDown() {
        ModelHealthTracker.clearAll();
        ModelHealthTracker.setClockForTest(null);
    }

    @Test
    public void testCircuitBreakerDemotesCooled503RouteAndRecoversAfterCooldown() {
        OcrRouter.Config cfg = new OcrRouter.Config();
        cfg.selectedRouteKey = OcrRouter.ROUTE_AUTO;
        cfg.providers.add(new ModelStore.ProviderConfig("google", "Google", ModelStore.DEFAULT_GOOGLE_BASE, "gk"));
        cfg.models.add(new ModelStore.ModelItem("google", "gemma-4-31b-it", "Gemma 4 31B", "", false, true, true, false));
        cfg.models.add(new ModelStore.ModelItem("google", "gemini-3.5-flash-lite", "Gemini 3.5 Lite", "", false, true, true, false));

        List<OcrRouter.Route> before = OcrRouter.buildCandidateRoutes(cfg, true);
        assertEquals("google:gemma-4-31b-it", before.get(0).routeKey);

        // 模拟 Gemma 4 31B 报 503 高峰繁忙
        ModelHealthTracker.recordFailure("google:gemma-4-31b-it", "google", 503, true, false, "high demand");
        assertTrue(ModelHealthTracker.isInCooldown("google:gemma-4-31b-it", "google"));

        List<OcrRouter.Route> duringCooldown = OcrRouter.buildCandidateRoutes(cfg, true);
        assertEquals("google:gemini-3.5-flash-lite", duringCooldown.get(0).routeKey);
        assertEquals("google:gemma-4-31b-it", duringCooldown.get(1).routeKey);

        // 90s 冷却结束后自动恢复原优先级
        fakeNow.addAndGet(95_000L);
        assertFalse(ModelHealthTracker.isInCooldown("google:gemma-4-31b-it", "google"));
        List<OcrRouter.Route> afterCooldown = OcrRouter.buildCandidateRoutes(cfg, true);
        assertEquals("google:gemma-4-31b-it", afterCooldown.get(0).routeKey);
    }

    @Test
    public void testThinkingParamRejectionIsRemembered() {
        assertFalse(ModelHealthTracker.isThinkingParamUnsupported("google:gemini-3.5-flash-lite"));
        ModelHealthTracker.markThinkingParamUnsupported("google:gemini-3.5-flash-lite");
        assertTrue(ModelHealthTracker.isThinkingParamUnsupported("google:gemini-3.5-flash-lite"));
    }

    @Test
    public void testHealthTrackerDistinguishesNoProviderDeprecatedBusyAndVisionUnsupported() {
        String rk = "modelscope:Qwen/Qwen3.5-35B-A3B";
        ModelHealthTracker.recordFailure(rk, "modelscope", 400, false, false,
                "{\"error\":{\"message\":\"Model id : Qwen/Qwen3.5-35B-A3B, has no provider supported\"}}");
        assertTrue(ModelHealthTracker.isNoProvider(rk));
        assertFalse(ModelHealthTracker.isSuspectedDeprecated(rk));
        assertEquals("无推理", ModelHealthTracker.getStatusBadge(rk, "modelscope"));
        assertEquals(400, ModelHealthTracker.getRouteHealth(rk).lastHttpCode);
        assertTrue(ModelHealthTracker.getRouteHealth(rk).lastRawError.contains("no provider"));

        // 如果后来返回 503，说明节点存在只是繁忙，应自动清除「无推理」改为冷却
        ModelHealthTracker.recordFailure(rk, "modelscope", 503, true, false, "high demand");
        assertFalse(ModelHealthTracker.isNoProvider(rk));
        assertFalse(ModelHealthTracker.isSuspectedDeprecated(rk));
        assertTrue(ModelHealthTracker.getStatusBadge(rk, "modelscope").startsWith("冷却"));

        // 如果返回 404，标为「疑下线」
        ModelHealthTracker.recordFailure(rk, "modelscope", 404, false, false, "model_not_found");
        assertTrue(ModelHealthTracker.isSuspectedDeprecated(rk));
        assertEquals("疑下线", ModelHealthTracker.getStatusBadge(rk, "modelscope"));

        // 成功后清空异常并记录延迟
        ModelHealthTracker.recordSuccess(rk, "modelscope", 420L);
        assertFalse(ModelHealthTracker.isSuspectedDeprecated(rk));
        assertEquals("", ModelHealthTracker.getStatusBadge(rk, "modelscope"));
        assertEquals(420L, ModelHealthTracker.getRouteHealth(rk).lastLatencyMs);

        // 不支持图片错误标记「不支持图」
        String textRk = "custom:deepseek-chat";
        ModelHealthTracker.recordFailure(textRk, "custom", 400, false, false,
                "This model does not support image input");
        assertTrue(ModelHealthTracker.isVisionUnsupported(textRk));
        assertEquals("不支持图", ModelHealthTracker.getStatusBadge(textRk, "custom"));

        ModelHealthTracker.clearRouteHealth(textRk);
        assertFalse(ModelHealthTracker.isVisionUnsupported(textRk));
    }

    @Test
    public void testCapabilityRoutingSplitsOcrAndChatProperly() {
        OcrRouter.Config cfg = new OcrRouter.Config();
        cfg.selectedRouteKey = OcrRouter.ROUTE_AUTO;
        cfg.providers.add(new ModelStore.ProviderConfig("custom", "自定义", "https://api.example.com/v1", "k1"));
        cfg.models.add(new ModelStore.ModelItem("custom", "deepseek-v3", "DeepSeek V3", "",
                false, false, true, false, ModelCatalog.THINKING_NONE, 4096, false, ModelStore.CAP_TEXT));
        cfg.models.add(new ModelStore.ModelItem("custom", "qwen4-vl", "Qwen4 VL", "",
                false, true, true, false, ModelCatalog.THINKING_NONE, 4096, false, ModelStore.CAP_MULTIMODAL));
        cfg.models.add(new ModelStore.ModelItem("custom", "paddle-ocr", "PaddleOCR", "",
                true, false, true, false, ModelCatalog.THINKING_NONE, 4096, false, ModelStore.CAP_OCR));

        // 1. OCR 路由仅包含多模态 + 专用 OCR，自动排除纯文本
        List<OcrRouter.Route> ocrRoutes = OcrRouter.buildCandidateRoutes(cfg, true);
        assertEquals(2, ocrRoutes.size());
        assertEquals("custom:qwen4-vl", ocrRoutes.get(0).routeKey);
        assertEquals("custom:paddle-ocr", ocrRoutes.get(1).routeKey);

        // 2. 纯文本对话路由包含纯文本 + 多模态，自动排除专用 OCR
        List<OcrRouter.Route> chatRoutes = OcrRouter.buildChatCandidateRoutes(cfg, null, false);
        assertEquals(2, chatRoutes.size());
        assertEquals("custom:deepseek-v3", chatRoutes.get(0).routeKey);
        assertEquals("custom:qwen4-vl", chatRoutes.get(1).routeKey);

        // 3. 附带图片对话路由仅保留多模态
        List<OcrRouter.Route> visionChatRoutes = OcrRouter.buildChatCandidateRoutes(cfg, "custom:deepseek-v3", true);
        assertEquals(1, visionChatRoutes.size());
        assertEquals("custom:qwen4-vl", visionChatRoutes.get(0).routeKey);
    }
}
