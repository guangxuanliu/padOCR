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
}
