package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.model.BitmapBlankDetector;
import com.shuatidazi.app.model.EncodedImage;
import com.shuatidazi.app.model.ModelCatalog;
import com.shuatidazi.app.model.ModelHealthTracker;
import com.shuatidazi.app.model.OcrClient;
import com.shuatidazi.app.model.OcrTextUtils;
import com.shuatidazi.app.model.PromptTemplates;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * OCR 与 AI 讲解路由调度中心：
 * - 路由候选构建集成 ModelHealthTracker 熔断降权（自动跳过冷却中的繁忙模型）；
 * - 底层传输、提示词模板、文本清洗与空白检测分别委托给 model/* 子模块。
 */
public class OcrRouter {
    public static final String PROVIDER_MODELSCOPE = ModelStore.PROVIDER_MODELSCOPE;
    public static final String PROVIDER_GOOGLE = ModelStore.PROVIDER_GOOGLE;
    public static final String PROVIDER_SILICONFLOW = ModelStore.PROVIDER_SILICONFLOW;
    public static final String PROVIDER_ZHIPU = ModelStore.PROVIDER_ZHIPU;
    public static final String PROVIDER_CUSTOM = ModelStore.PROVIDER_CUSTOM;

    public static final String ROUTE_AUTO = "auto";
    public static final String DEFAULT_GLM_OCR_URL = OcrTextUtils.DEFAULT_GLM_OCR_URL;

    public static final String KEY_SELECTED_ROUTE = "selected_ocr_route";
    public static final String KEY_CHAT_ROUTE = "selected_chat_route";
    public static final String KEY_MODELSCOPE_KEY = "modelscope_api_key";
    public static final String KEY_GOOGLE_KEY = "google_api_key";
    public static final String KEY_SILICONFLOW_KEY = "siliconflow_api_key";
    public static final String KEY_ZHIPU_KEY = "zhipu_api_key";
    public static final String KEY_CUSTOM_URL = "custom_openai_url";
    public static final String KEY_CUSTOM_MODEL = "custom_openai_model";
    public static final String KEY_CUSTOM_KEY = "custom_openai_key";

    // 旧版 v1.6 兼容 Key
    public static final String LEGACY_KEY_URL = "api_url";
    public static final String LEGACY_KEY_MODEL = "model_name";
    public static final String LEGACY_KEY_API_KEY = "api_key";

    public static final String NO_TEXT_SENTINEL = PromptTemplates.NO_TEXT_SENTINEL;

    public static final int EXPLAIN_MODE_GENERAL = PromptTemplates.EXPLAIN_MODE_GENERAL;
    public static final int EXPLAIN_MODE_VOCAB = PromptTemplates.EXPLAIN_MODE_VOCAB;
    public static final int EXPLAIN_MODE_SENTENCE = PromptTemplates.EXPLAIN_MODE_SENTENCE;

    public static final String KEY_EXPLAIN_ROLE = "ocr_explain_role_v1";
    public static final int EXPLAIN_ROLE_LANGUAGE = PromptTemplates.EXPLAIN_ROLE_LANGUAGE;
    public static final int EXPLAIN_ROLE_MEDICAL = PromptTemplates.EXPLAIN_ROLE_MEDICAL;
    public static final int EXPLAIN_ROLE_CIVIL = PromptTemplates.EXPLAIN_ROLE_CIVIL;

    public static final String[] EXPLAIN_ROLE_NAMES = PromptTemplates.EXPLAIN_ROLE_NAMES;
    public static final String[] EXPLAIN_ROLE_SHORTS = PromptTemplates.EXPLAIN_ROLE_SHORTS;

    public static class Route {
        public final String routeKey;
        public final String providerId;
        public final String providerName;
        public final String modelId;
        public final String displayLabel;
        public final String shortLabel;
        public final String baseUrl;
        public final boolean dedicatedOcr;
        public final String capability;
        public final boolean disableThinking;
        public final String thinkingStyle;
        public final int maxTokens;
        public final boolean autoFallbackEligible;
        public final boolean paid;
        public final boolean probeCandidate;

        public Route(ModelStore.ProviderConfig provider, ModelStore.ModelItem item) {
            this.routeKey = item.routeKey();
            this.providerId = provider.id;
            this.providerName = provider.name;
            this.modelId = item.modelId;
            this.displayLabel = provider.name + " · " + item.modelId
                    + ((item.note != null && !item.note.trim().isEmpty()) ? "（" + item.note.trim() + "）" : "");
            this.shortLabel = item.shortLabel;
            this.baseUrl = provider.baseUrl;
            this.capability = ModelCatalog.normalizeCapability(provider.id, item.modelId, item.dedicatedOcr, item.capability);
            this.dedicatedOcr = ModelStore.CAP_OCR.equals(this.capability);
            this.disableThinking = item.disableThinking;
            this.thinkingStyle = ModelCatalog.normalizeThinkingStyle(
                    provider.id, item.modelId, item.disableThinking, item.thinkingStyle);
            this.maxTokens = item.maxTokens > 0 ? item.maxTokens : ModelCatalog.inferMaxTokens(provider.id, item.modelId);
            this.autoFallbackEligible = item.autoFallback;
            this.paid = item.paid;
            this.probeCandidate = item.probeCandidate;
        }

        public boolean supportsVision() {
            return ModelStore.CAP_MULTIMODAL.equals(capability) || ModelStore.CAP_OCR.equals(capability);
        }

        public boolean supportsChat() {
            return ModelStore.CAP_MULTIMODAL.equals(capability) || ModelStore.CAP_TEXT.equals(capability);
        }

        public String capabilityLabel() {
            return ModelStore.getCapabilityLabel(capability);
        }
    }

    public static class Config {
        public String selectedRouteKey;
        public List<ModelStore.ProviderConfig> providers = new ArrayList<>();
        public List<ModelStore.ModelItem> models = new ArrayList<>();
        public String[] explainRolePrompts;

        public ModelStore.ProviderConfig getProvider(String providerId) {
            return ModelStore.findProvider(providers, providerId);
        }

        public String getApiKeyForProvider(String providerId) {
            ModelStore.ProviderConfig p = getProvider(providerId);
            return (p != null && p.apiKey != null) ? p.apiKey.trim() : "";
        }

        public boolean isProviderReady(ModelStore.ProviderConfig p) {
            if (p == null || p.apiKey == null || p.apiKey.trim().isEmpty()) return false;
            if (PROVIDER_CUSTOM.equals(p.id)) {
                return p.baseUrl != null && !p.baseUrl.trim().isEmpty();
            }
            return true;
        }

        public boolean hasAnyConfiguredProvider() {
            for (ModelStore.ProviderConfig p : providers) {
                if (isProviderReady(p)) return true;
            }
            return false;
        }
    }

    public static class ApiException extends Exception {
        public final int httpCode;
        public final String rawBody;
        public final boolean retryable;
        public final boolean authError;

        public ApiException(String message, boolean retryable, boolean authError) {
            this(message, 0, message == null ? "" : message, retryable, authError);
        }

        public ApiException(String message, int httpCode, String rawBody, boolean retryable, boolean authError) {
            super(message);
            this.httpCode = httpCode;
            this.rawBody = rawBody == null ? "" : rawBody;
            this.retryable = retryable;
            this.authError = authError;
        }
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    public interface StreamCallback {
        void onUpdate(String accumulatedText);
    }

    public static Config loadConfig(Context ctx) {
        ModelStore.ensureCatalogSynced(ctx);
        SharedPreferences sp = AppPrefs.get(ctx);
        Config cfg = new Config();
        cfg.providers = ModelStore.loadProviders(ctx);
        cfg.models = ModelStore.loadModels(ctx);
        cfg.explainRolePrompts = PromptStore.loadExplainRolePrompts(ctx);

        String savedRoute = sp.getString(KEY_SELECTED_ROUTE, ROUTE_AUTO).trim();
        if (savedRoute.isEmpty()) savedRoute = ROUTE_AUTO;
        cfg.selectedRouteKey = savedRoute;
        return cfg;
    }

    public static List<Route> getAllConfiguredRoutes(Config cfg) {
        List<Route> list = new ArrayList<>();
        if (cfg == null) return list;
        for (ModelStore.ModelItem item : cfg.models) {
            ModelStore.ProviderConfig p = cfg.getProvider(item.providerId);
            if (p != null) {
                list.add(new Route(p, item));
            }
        }
        return list;
    }

    public static List<Route> getRoutesForProvider(Config cfg, String providerId) {
        List<Route> list = new ArrayList<>();
        if (cfg == null || providerId == null) return list;
        ModelStore.ProviderConfig p = cfg.getProvider(providerId);
        if (p == null) return list;
        for (ModelStore.ModelItem item : cfg.models) {
            if (providerId.equalsIgnoreCase(item.providerId)) {
                list.add(new Route(p, item));
            }
        }
        return list;
    }

    public static Route findRouteByKey(String routeKey, Config cfg) {
        if (routeKey == null || cfg == null) return null;
        ModelStore.ModelItem item = ModelStore.findModelByRouteKey(cfg.models, routeKey);
        if (item == null) return null;
        ModelStore.ProviderConfig p = cfg.getProvider(item.providerId);
        return p != null ? new Route(p, item) : null;
    }

    /**
     * 构建本次 OCR 调用候选路由列表：
     * - 自动过滤掉「纯文本」模型，仅保留支持识图的多模态与专用 OCR 模型；
     * - 集成健康度熔断：冷却中或已检出不支持图的模型自动沉底，健康模型优先执行。
     */
    public static List<Route> buildCandidateRoutes(Config cfg, boolean autoFallback) {
        List<Route> raw = new ArrayList<>();
        if (cfg == null) return raw;
        String sel = cfg.selectedRouteKey == null ? ROUTE_AUTO : cfg.selectedRouteKey;

        if (!ROUTE_AUTO.equals(sel)) {
            Route primary = findRouteByKey(sel, cfg);
            ModelStore.ProviderConfig p = (primary != null) ? cfg.getProvider(primary.providerId) : null;
            if (primary == null || !cfg.isProviderReady(p)) {
                if (!autoFallback) {
                    return raw;
                }
            } else if (!primary.supportsVision()) {
                // 首选为纯文本模型：开启兜底时自动跳过，未开兜底时保留以给出明确提示
                if (!autoFallback) {
                    raw.add(primary);
                    return raw;
                }
            } else {
                raw.add(primary);
                if (!autoFallback || primary.paid) {
                    return raw;
                }
            }
        }

        for (ModelStore.ModelItem item : cfg.models) {
            if (!item.autoFallback || !item.supportsVision()) continue;
            ModelStore.ProviderConfig p = cfg.getProvider(item.providerId);
            if (!cfg.isProviderReady(p)) continue;
            Route r = new Route(p, item);
            if (!containsRoute(raw, r)) {
                raw.add(r);
            }
        }

        if (raw.size() <= 1) return raw;

        // 健康度熔断分桶：健康模型置前，处于短时冷却或已检出不支持图的模型沉底兜底
        List<Route> healthy = new ArrayList<>();
        List<Route> cooled = new ArrayList<>();
        for (Route r : raw) {
            if (ModelHealthTracker.isInCooldown(r.routeKey, r.providerId)
                    || ModelHealthTracker.isVisionUnsupported(r.routeKey)) {
                cooled.add(r);
            } else {
                healthy.add(r);
            }
        }
        List<Route> ordered = new ArrayList<>(raw.size());
        ordered.addAll(healthy);
        ordered.addAll(cooled);
        return ordered;
    }

    /**
     * 构建对话/译释场景的候选路由列表（支持多模态 + 纯文本，自动排除专用 OCR 模型）。
     * 当 requireVision 为 true（如聊天附带图片）时，仅返回多模态模型。
     */
    public static List<Route> buildChatCandidateRoutes(Config cfg, String preferredRouteKey, boolean requireVision) {
        List<Route> raw = new ArrayList<>();
        if (cfg == null) return raw;

        if (preferredRouteKey != null && !preferredRouteKey.trim().isEmpty()
                && !ROUTE_AUTO.equalsIgnoreCase(preferredRouteKey.trim())) {
            Route pref = findRouteByKey(preferredRouteKey.trim(), cfg);
            if (pref != null && cfg.isProviderReady(cfg.getProvider(pref.providerId))
                    && pref.supportsChat()
                    && (!requireVision || pref.supportsVision())) {
                raw.add(pref);
            }
        }

        for (ModelStore.ModelItem item : cfg.models) {
            if (!item.supportsChat()) continue;
            if (requireVision && !item.supportsVision()) continue;
            ModelStore.ProviderConfig p = cfg.getProvider(item.providerId);
            if (!cfg.isProviderReady(p)) continue;
            Route r = new Route(p, item);
            if (!containsRoute(raw, r)) {
                raw.add(r);
            }
        }

        if (raw.size() <= 1) return raw;

        List<Route> healthy = new ArrayList<>();
        List<Route> cooled = new ArrayList<>();
        for (Route r : raw) {
            if (ModelHealthTracker.isInCooldown(r.routeKey, r.providerId)
                    || ModelHealthTracker.isSevereBadge(r.routeKey)) {
                cooled.add(r);
            } else {
                healthy.add(r);
            }
        }
        List<Route> ordered = new ArrayList<>(raw.size());
        ordered.addAll(healthy);
        ordered.addAll(cooled);
        return ordered;
    }

    /** 为「译/释」挑选最合适的可用通用模型（支持多模态与纯文本，避开专用 OCR 及正在冷却的模型）。 */
    public static Route findHealthyGeneralRoute(Config cfg, String excludeRouteKey) {
        if (cfg == null) return null;
        List<Route> cands = buildChatCandidateRoutes(cfg, cfg.selectedRouteKey, false);
        for (Route r : cands) {
            if (excludeRouteKey != null && r.routeKey.equalsIgnoreCase(excludeRouteKey)) continue;
            return r;
        }
        return null;
    }

    public static String loadChatRoute(Context ctx) {
        if (ctx == null) return ROUTE_AUTO;
        String r = AppPrefs.get(ctx).getString(KEY_CHAT_ROUTE, ROUTE_AUTO);
        return (r == null || r.trim().isEmpty()) ? ROUTE_AUTO : r.trim();
    }

    public static void saveChatRoute(Context ctx, String routeKey) {
        if (ctx == null) return;
        String v = (routeKey == null || routeKey.trim().isEmpty()) ? ROUTE_AUTO : routeKey.trim();
        AppPrefs.get(ctx).edit().putString(KEY_CHAT_ROUTE, v).apply();
        LocalDataStore.saveAsync(ctx);
    }

    /** 为「手动重识失败后一键切备用」挑选下一个健康的候选模型。 */
    public static Route findNextHealthyOcrRoute(Config cfg, String excludeRouteKey) {
        if (cfg == null) return null;
        List<Route> cands = buildCandidateRoutes(cfg, true);
        for (Route r : cands) {
            if (excludeRouteKey != null && r.routeKey.equalsIgnoreCase(excludeRouteKey)) continue;
            return r;
        }
        return null;
    }

    private static boolean containsRoute(List<Route> list, Route target) {
        for (Route r : list) {
            if (r.routeKey.equalsIgnoreCase(target.routeKey)) return true;
        }
        return false;
    }

    public static String formatTitleTag(Route r) {
        return r.providerName + " · " + r.modelId;
    }

    public static String callRoute(
            EncodedImage image,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {
        return callRoute(image, route, cfg, activeConnRef, cancelCheck, true);
    }

    public static String callRoute(
            EncodedImage image,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            boolean retryTransientOnce) throws Exception {

        if (cancelCheck != null && cancelCheck.isCancelled()) {
            throw new ApiException("已取消", 0, "", false, false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("未配置「" + route.providerName + "」API Key", 401, "", false, true);
        }

        if (PROVIDER_ZHIPU.equals(route.providerId) && "glm-ocr".equalsIgnoreCase(route.modelId)) {
            return OcrClient.callGlmOcrApi(
                    image, OcrTextUtils.resolveGlmOcrUrl(route.baseUrl), route, apiKey, activeConnRef, cancelCheck);
        }

        String endpoint = OcrTextUtils.normalizeChatCompletionsUrl(route.baseUrl);
        return OcrClient.callChatCompletionsOcr(
                image, endpoint, route, apiKey, activeConnRef, cancelCheck, retryTransientOnce);
    }

    public static int loadExplainRole(Context ctx) {
        if (ctx == null) return EXPLAIN_ROLE_LANGUAGE;
        int r = AppPrefs.get(ctx).getInt(KEY_EXPLAIN_ROLE, EXPLAIN_ROLE_LANGUAGE);
        return (r >= 0 && r < EXPLAIN_ROLE_NAMES.length) ? r : EXPLAIN_ROLE_LANGUAGE;
    }

    public static void saveExplainRole(Context ctx, int role) {
        if (ctx == null) return;
        int clamped = (role >= 0 && role < EXPLAIN_ROLE_NAMES.length) ? role : EXPLAIN_ROLE_LANGUAGE;
        AppPrefs.get(ctx).edit().putInt(KEY_EXPLAIN_ROLE, clamped).apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static String getExplainRoleName(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_NAMES.length) ? EXPLAIN_ROLE_NAMES[role] : EXPLAIN_ROLE_NAMES[0];
    }

    public static String getExplainRoleShort(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_SHORTS.length) ? EXPLAIN_ROLE_SHORTS[role] : EXPLAIN_ROLE_SHORTS[0];
    }

    public static String getExplainRoleName(Context ctx, int role) {
        return PromptStore.getExplainRole(ctx, role).name;
    }

    public static String getExplainRoleShort(Context ctx, int role) {
        return PromptStore.getExplainRole(ctx, role).shortLabel;
    }

    public static String getExplainRoleDesc(Context ctx, int role) {
        return PromptStore.getExplainRole(ctx, role).desc;
    }

    public static String explainText(
            String text,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {
        return explainTextStream(text, EXPLAIN_MODE_GENERAL, EXPLAIN_ROLE_LANGUAGE, route, cfg, activeConnRef, cancelCheck, null);
    }

    public static String explainTextStream(
            String text,
            int mode,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamCallback callback) throws Exception {
        return explainTextStream(text, mode, EXPLAIN_ROLE_LANGUAGE, route, cfg, activeConnRef, cancelCheck, callback);
    }

    public static String explainTextStream(
            String text,
            int mode,
            int role,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamCallback callback) throws Exception {

        if (!route.supportsChat() || (PROVIDER_ZHIPU.equals(route.providerId) && "glm-ocr".equalsIgnoreCase(route.modelId))) {
            throw new ApiException("「" + route.modelId + "」是专用 OCR 模型，不支持翻译讲解，请切换为多模态或纯文本模型", false, false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("未配置「" + route.providerName + "」API Key", 401, "", false, true);
        }
        String customTemplate = (mode == EXPLAIN_MODE_GENERAL
                && cfg != null && cfg.explainRolePrompts != null
                && role >= 0 && role < cfg.explainRolePrompts.length)
                ? cfg.explainRolePrompts[role]
                : null;
        String endpoint = OcrTextUtils.normalizeChatCompletionsUrl(route.baseUrl);
        return OcrClient.callChatCompletionsExplainStream(
                text, mode, role, customTemplate, endpoint, route, apiKey, activeConnRef, cancelCheck, callback);
    }

    /** AI 速问多轮流式对话入口。 */
    public static String chatStream(
            List<OcrClient.ChatTurn> turns,
            String systemPrompt,
            boolean fastMode,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamCallback callback) throws Exception {

        if (route == null) {
            throw new ApiException("请先选择一个可用的对话模型", false, false);
        }
        if (!route.supportsChat()) {
            throw new ApiException("「" + route.shortLabel + "」是专用 OCR 模型，不支持聊天对话，请换用多模态或纯文本模型", false, false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("未配置「" + route.providerName + "」API Key", 401, "", false, true);
        }
        String endpoint = OcrTextUtils.normalizeChatCompletionsUrl(route.baseUrl);
        return OcrClient.callChatCompletionsConversationStream(
                turns, systemPrompt, fastMode, endpoint, route, apiKey, activeConnRef, cancelCheck, callback);
    }

    /** 单模型精确测活与诊断（返回真实状态码、耗时与错误分类）。 */
    public static OcrClient.ProbeResult probeSingleModel(
            Route route,
            Config cfg,
            EncodedImage optionalVisionImage) {
        if (route == null || cfg == null) {
            return new OcrClient.ProbeResult(false, 0, 0, "配置无效", "未找到对应模型配置", "", "", false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return new OcrClient.ProbeResult(false, 401, 0, "未配置 Key",
                    "请先在「文字识别设置」中填写「" + route.providerName + "」的 API Key", "", "", false);
        }
        String url = (route.baseUrl == null || route.baseUrl.trim().isEmpty())
                ? ModelStore.getDefaultBaseUrl(route.providerId) : route.baseUrl.trim();
        if (url.isEmpty()) {
            return new OcrClient.ProbeResult(false, 0, 0, "缺少地址",
                    "请先填写「" + route.providerName + "」的接口地址 (Base URL)", "", "", false);
        }
        String endpoint = OcrTextUtils.normalizeChatCompletionsUrl(url);
        return OcrClient.probeModelDetailed(endpoint, route, apiKey, optionalVisionImage);
    }

    /** 测试渠道 API Key 与连通性（优先按目录 probeCandidate 选测速模型，无任何硬编码模型名）。 */
    public static String testProviderConnection(
            String providerId,
            String baseUrl,
            String apiKey,
            String preferredModelId,
            Config cfg) throws Exception {

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("请先填写 API Key", 401, "", false, true);
        }
        String url = (baseUrl == null || baseUrl.trim().isEmpty())
                ? ModelStore.getDefaultBaseUrl(providerId)
                : baseUrl.trim();
        if (url == null || url.isEmpty()) {
            throw new ApiException("请先填写接口地址 (Base URL)", false, false);
        }

        ModelHealthTracker.clearProviderHealth(providerId);
        ModelStore.ProviderConfig tempProv = new ModelStore.ProviderConfig(
                providerId, ModelStore.getDefaultProviderName(providerId), url, apiKey.trim());

        List<Route> testCandidates = new ArrayList<>();
        if (preferredModelId != null && !preferredModelId.trim().isEmpty()) {
            String pm = preferredModelId.trim();
            ModelStore.ModelItem found = cfg != null
                    ? ModelStore.findModelByRouteKey(cfg.models, providerId + ":" + pm) : null;
            ModelStore.ModelItem item = found != null ? found : new ModelStore.ModelItem(
                    providerId, pm, pm, "", false, false, true, false);
            testCandidates.add(new Route(tempProv, item));
        }

        if (cfg != null) {
            // 1. 优先 probeCandidate = true 的高可用模型
            for (ModelStore.ModelItem m : cfg.models) {
                if (providerId.equalsIgnoreCase(m.providerId) && m.probeCandidate && !m.dedicatedOcr) {
                    Route r = new Route(tempProv, m);
                    if (!containsRoute(testCandidates, r)) testCandidates.add(r);
                }
            }
            // 2. 其余非专用 OCR 模型
            for (ModelStore.ModelItem m : cfg.models) {
                if (providerId.equalsIgnoreCase(m.providerId) && !m.dedicatedOcr) {
                    Route r = new Route(tempProv, m);
                    if (!containsRoute(testCandidates, r)) testCandidates.add(r);
                }
            }
            // 3. 专用 OCR 模型
            for (ModelStore.ModelItem m : cfg.models) {
                if (providerId.equalsIgnoreCase(m.providerId)) {
                    Route r = new Route(tempProv, m);
                    if (!containsRoute(testCandidates, r)) testCandidates.add(r);
                }
            }
        }

        long t0 = System.currentTimeMillis();
        if (testCandidates.isEmpty()) {
            List<String> list = fetchModelsList(url, apiKey.trim());
            long ms = System.currentTimeMillis() - t0;
            return "连接成功（" + ms + "ms，拉取到 " + list.size() + " 个模型）";
        }

        String endpoint = OcrTextUtils.normalizeChatCompletionsUrl(url);
        Exception lastErr = null;
        int maxTries = Math.min(3, testCandidates.size());

        for (int i = 0; i < maxTries; i++) {
            Route candidate = testCandidates.get(i);
            try {
                long ms = OcrClient.probeModelChat(endpoint, candidate, apiKey.trim());
                return "连接正常 · " + ms + "ms（模型 " + candidate.modelId + "）";
            } catch (ApiException ae) {
                if (ae.authError) throw ae;
                if (ae.retryable && i < maxTries - 1) {
                    lastErr = ae;
                    continue;
                }
                if (ae.httpCode == 400) {
                    try {
                        List<String> list = fetchModelsList(url, apiKey.trim());
                        return "鉴权通过 · " + (System.currentTimeMillis() - t0) + "ms（可用模型 " + list.size() + " 个）";
                    } catch (Exception ignored) {
                    }
                }
                lastErr = ae;
                if (i == maxTries - 1) throw ae;
            }
        }
        throw (lastErr != null) ? lastErr : new ApiException("连接测试失败", false, false);
    }

    public static List<String> fetchModelsList(String baseUrl, String apiKey) throws Exception {
        return OcrClient.fetchModelsList(baseUrl, apiKey);
    }

    public static String cleanExplainDisplay(String raw) {
        return OcrTextUtils.cleanExplainDisplay(raw);
    }

    public static String mergeLineBreaks(String raw) {
        return OcrTextUtils.mergeLineBreaks(raw);
    }

    public static String normalizeModelsUrl(String rawUrl) {
        return OcrTextUtils.normalizeModelsUrl(rawUrl);
    }

    public static boolean isLikelyBlankBitmap(Bitmap bmp) {
        return BitmapBlankDetector.isLikelyBlankBitmap(bmp);
    }

    public static boolean isExplicitNoTextResponse(String rawText) {
        return OcrTextUtils.isExplicitNoTextResponse(rawText);
    }

    public static String cleanOcrResult(String rawText) {
        return OcrTextUtils.cleanOcrResult(rawText);
    }
}
