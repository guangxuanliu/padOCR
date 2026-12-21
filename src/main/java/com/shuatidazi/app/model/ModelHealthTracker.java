package com.shuatidazi.app.model;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型与渠道健康度熔断器（Circuit Breaker）：
 * 1. 对连续 503/429/超时/高峰繁忙的模型实施短时指数冷却（90s -> 180s -> 300s），自动调度优先跳过；
 * 2. 对 401/403 鉴权失败的渠道实施渠道级冷却（保存新 Key 后立即清空）；
 * 3. 精细区分「无推理服务 (no provider)」「疑已下线 (404 / model_not_found)」「不支持识图」并保留最近一次真实报错详情供诊断；
 * 4. 记忆因 400 INVALID_ARGUMENT 拒收思考参数的模型，后续请求直接跳过该参数，避免重复报错。
 */
public final class ModelHealthTracker {
    private static final long COOLDOWN_STEP_1_MS = 90_000L;
    private static final long COOLDOWN_STEP_2_MS = 180_000L;
    private static final long COOLDOWN_MAX_MS = 300_000L;
    private static final long AUTH_COOLDOWN_MS = 180_000L;

    public interface Clock {
        long nowMs();
    }

    private static volatile Clock clock = System::currentTimeMillis;

    public static final class RouteHealth {
        public volatile int consecutiveFailures;
        public volatile long cooldownUntilMs;
        public volatile boolean noProvider;
        public volatile boolean suspectedDeprecated;
        public volatile boolean visionUnsupported;
        public volatile boolean thinkingParamUnsupported;
        public volatile int lastHttpCode;
        public volatile String lastErrorBrief = "";
        public volatile String lastRawError = "";
        public volatile long lastFailureAtMs;
        public volatile long lastSuccessAtMs;
        public volatile long lastLatencyMs;
    }

    private static final Map<String, RouteHealth> routeMap = new ConcurrentHashMap<>();
    private static final Map<String, Long> providerAuthCooldown = new ConcurrentHashMap<>();

    private ModelHealthTracker() {}

    public static void setClockForTest(Clock customClock) {
        clock = customClock != null ? customClock : System::currentTimeMillis;
    }

    private static String normKey(String key) {
        return key == null ? "" : key.trim().toLowerCase(Locale.ROOT);
    }

    private static String trimRawError(String errBody) {
        if (errBody == null) return "";
        String clean = errBody.trim().replaceAll("\\s+", " ");
        if (clean.length() > 260) {
            return clean.substring(0, 260) + "…";
        }
        return clean;
    }

    private static RouteHealth getOrCreate(String routeKey) {
        String k = normKey(routeKey);
        RouteHealth h = routeMap.get(k);
        if (h == null) {
            RouteHealth created = new RouteHealth();
            RouteHealth existing = routeMap.putIfAbsent(k, created);
            h = existing != null ? existing : created;
        }
        return h;
    }

    public static void recordSuccess(String routeKey, String providerId) {
        recordSuccess(routeKey, providerId, -1L);
    }

    public static void recordSuccess(String routeKey, String providerId, long latencyMs) {
        long now = clock.nowMs();
        if (routeKey != null && !routeKey.isEmpty()) {
            RouteHealth h = getOrCreate(routeKey);
            h.consecutiveFailures = 0;
            h.cooldownUntilMs = 0L;
            h.noProvider = false;
            h.suspectedDeprecated = false;
            h.lastHttpCode = 200;
            h.lastErrorBrief = "";
            h.lastRawError = "";
            h.lastSuccessAtMs = now;
            if (latencyMs >= 0L) {
                h.lastLatencyMs = latencyMs;
            }
        }
        if (providerId != null && !providerId.isEmpty()) {
            providerAuthCooldown.remove(normKey(providerId));
        }
    }

    public static void recordVisionSuccess(String routeKey, String providerId, long latencyMs) {
        recordSuccess(routeKey, providerId, latencyMs);
        if (routeKey != null && !routeKey.isEmpty()) {
            RouteHealth h = routeMap.get(normKey(routeKey));
            if (h != null) h.visionUnsupported = false;
        }
    }

    public static void recordFailure(
            String routeKey,
            String providerId,
            int httpCode,
            boolean retryable,
            boolean authError,
            String errBody) {
        long now = clock.nowMs();
        if (authError && providerId != null && !providerId.isEmpty()) {
            providerAuthCooldown.put(normKey(providerId), now + AUTH_COOLDOWN_MS);
            if (routeKey != null && !routeKey.isEmpty()) {
                RouteHealth h = getOrCreate(routeKey);
                h.lastHttpCode = httpCode;
                h.lastFailureAtMs = now;
                h.lastErrorBrief = httpCode == 401 ? "API Key 无效或过期(401)" : "无访问权限(403)";
                h.lastRawError = trimRawError(errBody);
            }
            return;
        }
        if (routeKey == null || routeKey.isEmpty()) return;
        RouteHealth h = getOrCreate(routeKey);
        h.lastHttpCode = httpCode;
        h.lastFailureAtMs = now;
        h.lastRawError = trimRawError(errBody);

        if (OcrTextUtils.isNoProviderError(errBody)) {
            h.noProvider = true;
            h.suspectedDeprecated = false;
            h.consecutiveFailures = Math.max(h.consecutiveFailures + 1, 3);
            h.cooldownUntilMs = now + COOLDOWN_MAX_MS;
            h.lastErrorBrief = "当前无可用推理服务 (no provider)";
            return;
        }
        if (OcrTextUtils.isModelNotFoundError(httpCode, errBody)) {
            h.suspectedDeprecated = true;
            h.noProvider = false;
            h.consecutiveFailures = Math.max(h.consecutiveFailures + 1, 3);
            h.cooldownUntilMs = now + COOLDOWN_MAX_MS;
            h.lastErrorBrief = "模型不存在或可能已下线 (" + httpCode + ")";
            return;
        }
        if (OcrTextUtils.isVisionUnsupportedError(httpCode, errBody)) {
            h.visionUnsupported = true;
            h.noProvider = false;
            h.suspectedDeprecated = false;
            h.lastErrorBrief = "该模型不支持图片输入";
            return;
        }
        if (retryable) {
            // 能返回 429/503/超时说明模型节点本身存在，只是繁忙或限流
            h.noProvider = false;
            h.suspectedDeprecated = false;
            int fails = h.consecutiveFailures + 1;
            h.consecutiveFailures = fails;
            long dur = fails == 1 ? COOLDOWN_STEP_1_MS
                    : (fails == 2 ? COOLDOWN_STEP_2_MS : COOLDOWN_MAX_MS);
            h.cooldownUntilMs = now + dur;
            if (httpCode == 503) {
                h.lastErrorBrief = "高峰繁忙(503)";
            } else if (httpCode == 429) {
                h.lastErrorBrief = "限流或额度暂满(429)";
            } else if (httpCode == 0) {
                h.lastErrorBrief = "请求超时";
            } else {
                h.lastErrorBrief = "服务繁忙(" + httpCode + ")";
            }
            return;
        }
        h.lastErrorBrief = httpCode > 0 ? ("接口报错(" + httpCode + ")") : "请求失败";
    }

    public static RouteHealth getRouteHealth(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return null;
        return routeMap.get(normKey(routeKey));
    }

    public static boolean isInCooldown(String routeKey, String providerId) {
        return getCooldownRemainingMs(routeKey, providerId) > 0L;
    }

    public static long getCooldownRemainingMs(String routeKey, String providerId) {
        long now = clock.nowMs();
        long rem = 0L;
        if (providerId != null && !providerId.isEmpty()) {
            Long until = providerAuthCooldown.get(normKey(providerId));
            if (until != null && until > now) {
                rem = Math.max(rem, until - now);
            }
        }
        if (routeKey != null && !routeKey.isEmpty()) {
            RouteHealth h = routeMap.get(normKey(routeKey));
            if (h != null && h.cooldownUntilMs > now) {
                rem = Math.max(rem, h.cooldownUntilMs - now);
            }
        }
        return rem;
    }

    public static int getCooldownRemainingSec(String routeKey, String providerId) {
        long ms = getCooldownRemainingMs(routeKey, providerId);
        return ms <= 0L ? 0 : (int) ((ms + 999L) / 1000L);
    }

    public static boolean isNoProvider(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return false;
        RouteHealth h = routeMap.get(normKey(routeKey));
        return h != null && h.noProvider;
    }

    public static boolean isSuspectedDeprecated(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return false;
        RouteHealth h = routeMap.get(normKey(routeKey));
        return h != null && h.suspectedDeprecated;
    }

    public static boolean isVisionUnsupported(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return false;
        RouteHealth h = routeMap.get(normKey(routeKey));
        return h != null && h.visionUnsupported;
    }

    public static boolean isSevereBadge(String routeKey) {
        return isNoProvider(routeKey) || isSuspectedDeprecated(routeKey);
    }

    public static void markThinkingParamUnsupported(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return;
        getOrCreate(routeKey).thinkingParamUnsupported = true;
    }

    public static boolean isThinkingParamUnsupported(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return false;
        RouteHealth h = routeMap.get(normKey(routeKey));
        return h != null && h.thinkingParamUnsupported;
    }

    public static String getStatusBadge(String routeKey, String providerId) {
        if (isNoProvider(routeKey)) return "无推理";
        if (isSuspectedDeprecated(routeKey)) return "疑下线";
        if (isVisionUnsupported(routeKey)) return "不支持图";
        int sec = getCooldownRemainingSec(routeKey, providerId);
        if (sec > 0) return "冷却" + sec + "s";
        return "";
    }

    public static void clearRouteHealth(String routeKey) {
        if (routeKey == null || routeKey.isEmpty()) return;
        routeMap.remove(normKey(routeKey));
    }

    public static void clearProviderHealth(String providerId) {
        if (providerId == null || providerId.isEmpty()) return;
        String pid = normKey(providerId);
        providerAuthCooldown.remove(pid);
        String prefix = pid + ":";
        for (Map.Entry<String, RouteHealth> e : routeMap.entrySet()) {
            if (e.getKey().startsWith(prefix)) {
                RouteHealth h = e.getValue();
                h.consecutiveFailures = 0;
                h.cooldownUntilMs = 0L;
                h.noProvider = false;
                h.suspectedDeprecated = false;
                h.visionUnsupported = false;
                h.lastErrorBrief = "";
                h.lastRawError = "";
            }
        }
    }

    public static void clearAll() {
        routeMap.clear();
        providerAuthCooldown.clear();
    }
}
