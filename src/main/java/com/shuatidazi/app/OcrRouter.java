package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

public class OcrRouter {
    public static final String PROVIDER_MODELSCOPE = ModelStore.PROVIDER_MODELSCOPE;
    public static final String PROVIDER_GOOGLE = ModelStore.PROVIDER_GOOGLE;
    public static final String PROVIDER_SILICONFLOW = ModelStore.PROVIDER_SILICONFLOW;
    public static final String PROVIDER_ZHIPU = ModelStore.PROVIDER_ZHIPU;
    public static final String PROVIDER_CUSTOM = ModelStore.PROVIDER_CUSTOM;

    public static final String ROUTE_AUTO = "auto";

    public static final String DEFAULT_GLM_OCR_URL = "https://open.bigmodel.cn/api/paas/v4/layout_parsing";

    public static final String KEY_SELECTED_ROUTE = "selected_ocr_route";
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

    public static final String NO_TEXT_SENTINEL = "[[NO_TEXT]]";

    private static final String PROMPT_GENERAL_FAITHFUL =
            "你是一个严格的 OCR 文字提取引擎。请忠实提取图片中清晰可见的全部文字内容，严格按照原图排版、标点、换行、表格（Markdown）和公式（LaTeX）原样输出。\n"
            + "严格遵守以下规则：\n"
            + "1. 只输出图片中真实存在的文字，绝不要改写、猜测、编造或补充任何不存在的内容。\n"
            + "2. 不要输出任何解释、开场白、图片描述或客套话。\n"
            + "3. 如果图片中没有任何可辨认的文字（例如纯色背景、空白画面、纯风景/图标等），请只输出 " + NO_TEXT_SENTINEL + "，不要输出其他任何字符。";

    private static final String PROMPT_DEDICATED_OCR =
            "提取图片中的全部文字和表格，使用 Markdown 格式输出，公式用 LaTeX 表示。仅输出图片中真实存在的文字；若图片中没有任何文字，请留空或仅输出 " + NO_TEXT_SENTINEL + "，不要描述图片。";

    private static final Pattern NO_TEXT_REFUSAL_ZH = Pattern.compile(
            "^(?:抱歉|很抱歉|对不起|提示|说明)?[，,：:。\\s]*(?:这?张?|该|此|当前)?(?:图[片像]|画面|背景|截图)?[中里内]?"
            + "(?:仅?展示的?是?|显示|为|看起来是|只有|是)?[^？?\\n]{0,45}?"
            + "(?:没有任何|没有发现|没有检测到|未检测到|未发现|不包含|不含|不存在|无任何|没有可识别的?|没有可辨认的?|没有)[^？?\\n]{0,16}?"
            + "(?:文字|文本|字符|字迹|内容)[^？?\\n]{0,30}$");

    private static final Pattern NO_TEXT_REFUSAL_EN = Pattern.compile(
            "(?i)^(?:sorry|apologies|note)?[,:.\\s]*(?:(?:this|the)\\s+(?:image|picture|screenshot|photo)\\s+"
            + "(?:shows|is|contains|appears to be|displays)?\\s*[^?\\n]{0,60}?)?"
            + "(?:there\\s+(?:is|are)\\s+)?(?:no\\s+|does\\s+not\\s+contain\\s+(?:any\\s+)?|contains?\\s+no\\s+)"
            + "(?:visible\\s+|readable\\s+|recognizable\\s+|detectable\\s+)?(?:text|words|characters|letters|writing)[^?\\n]{0,40}$");

    public static class Route {
        public final String routeKey;
        public final String providerId;
        public final String providerName;
        public final String modelId;
        public final String displayLabel;
        public final String shortLabel;
        public final String baseUrl;
        public final boolean dedicatedOcr;
        public final boolean disableThinking;
        public final boolean autoFallbackEligible;
        public final boolean paid;

        Route(ModelStore.ProviderConfig provider, ModelStore.ModelItem item) {
            this.routeKey = item.routeKey();
            this.providerId = provider.id;
            this.providerName = provider.name;
            this.modelId = item.modelId;
            this.displayLabel = provider.name + " · " + item.modelId
                    + ((item.note != null && !item.note.trim().isEmpty()) ? "（" + item.note.trim() + "）" : "");
            this.shortLabel = item.shortLabel;
            this.baseUrl = provider.baseUrl;
            this.dedicatedOcr = item.dedicatedOcr;
            this.disableThinking = item.disableThinking;
            this.autoFallbackEligible = item.autoFallback;
            this.paid = item.paid;
        }
    }

    public static class Config {
        public String selectedRouteKey;
        public List<ModelStore.ProviderConfig> providers = new ArrayList<>();
        public List<ModelStore.ModelItem> models = new ArrayList<>();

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
        public final boolean retryable;
        public final boolean authError;

        public ApiException(String message, boolean retryable, boolean authError) {
            super(message);
            this.retryable = retryable;
            this.authError = authError;
        }
    }

    public interface CancelCheck {
        boolean isCancelled();
    }

    public static Config loadConfig(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        Config cfg = new Config();
        cfg.providers = ModelStore.loadProviders(ctx);
        cfg.models = ModelStore.loadModels(ctx);

        String savedRoute = sp.getString(KEY_SELECTED_ROUTE, "").trim();
        if (savedRoute.isEmpty()
                || (PROVIDER_ZHIPU + ":glm-ocr").equalsIgnoreCase(savedRoute)
                || (PROVIDER_SILICONFLOW + ":THUDM/GLM-4.1V-9B-Thinking").equalsIgnoreCase(savedRoute)) {
            savedRoute = ROUTE_AUTO;
        } else if ((PROVIDER_MODELSCOPE + ":Qwen/Qwen3-VL-235B-A22B-Instruct").equalsIgnoreCase(savedRoute)) {
            savedRoute = PROVIDER_MODELSCOPE + ":Qwen/Qwen4-35B-A3B";
        } else if ((PROVIDER_MODELSCOPE + ":Qwen/Qwen3-VL-8B-Instruct").equalsIgnoreCase(savedRoute)) {
            savedRoute = PROVIDER_MODELSCOPE + ":Qwen/Qwen3.5-35B-A3B";
        } else if ((PROVIDER_MODELSCOPE + ":Qwen/Qwen2.5-VL-72B-Instruct").equalsIgnoreCase(savedRoute)) {
            savedRoute = PROVIDER_MODELSCOPE + ":Qwen/Qwen3.8-Flash-Next";
        }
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

    public static List<Route> buildCandidateRoutes(Config cfg, boolean autoFallback) {
        List<Route> candidates = new ArrayList<>();
        String sel = cfg.selectedRouteKey == null ? ROUTE_AUTO : cfg.selectedRouteKey;

        if (!ROUTE_AUTO.equals(sel)) {
            Route primary = findRouteByKey(sel, cfg);
            ModelStore.ProviderConfig p = (primary != null) ? cfg.getProvider(primary.providerId) : null;
            if (primary == null || !cfg.isProviderReady(p)) {
                if (!autoFallback) {
                    return candidates;
                }
            } else {
                candidates.add(primary);
                if (!autoFallback || primary.paid) {
                    return candidates;
                }
            }
        }

        for (ModelStore.ModelItem item : cfg.models) {
            if (!item.autoFallback) continue;
            ModelStore.ProviderConfig p = cfg.getProvider(item.providerId);
            if (!cfg.isProviderReady(p)) continue;
            Route r = new Route(p, item);
            if (!containsRoute(candidates, r)) {
                candidates.add(r);
            }
        }
        return candidates;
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
            MainActivity.EncodedImage image,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {

        if (cancelCheck != null && cancelCheck.isCancelled()) {
            throw new ApiException("已取消", false, false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("未配置「" + route.providerName + "」API Key", false, true);
        }

        if (PROVIDER_ZHIPU.equals(route.providerId) && "glm-ocr".equalsIgnoreCase(route.modelId)) {
            return callGlmOcrApi(image, resolveGlmOcrUrl(route.baseUrl), apiKey, activeConnRef, cancelCheck);
        }

        String endpoint = normalizeChatCompletionsUrl(route.baseUrl);
        return callChatCompletionsApi(image, endpoint, route, apiKey, activeConnRef, cancelCheck);
    }

    public static final int EXPLAIN_MODE_GENERAL = 0;
    public static final int EXPLAIN_MODE_VOCAB = 1;
    public static final int EXPLAIN_MODE_SENTENCE = 2;

    public static final String KEY_EXPLAIN_ROLE = "ocr_explain_role_v1";
    public static final int EXPLAIN_ROLE_LANGUAGE = 0;
    public static final int EXPLAIN_ROLE_MEDICAL = 1;
    public static final int EXPLAIN_ROLE_CIVIL = 2;

    public static final String[] EXPLAIN_ROLE_NAMES = {"语言老师", "医考辅学", "考公行测"};
    public static final String[] EXPLAIN_ROLE_SHORTS = {"语言", "医考", "考公"};

    public static int loadExplainRole(Context ctx) {
        if (ctx == null) return EXPLAIN_ROLE_LANGUAGE;
        int r = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_EXPLAIN_ROLE, EXPLAIN_ROLE_LANGUAGE);
        return (r >= 0 && r < EXPLAIN_ROLE_NAMES.length) ? r : EXPLAIN_ROLE_LANGUAGE;
    }

    public static void saveExplainRole(Context ctx, int role) {
        if (ctx == null) return;
        int clamped = (role >= 0 && role < EXPLAIN_ROLE_NAMES.length) ? role : EXPLAIN_ROLE_LANGUAGE;
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_EXPLAIN_ROLE, clamped)
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static String getExplainRoleName(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_NAMES.length) ? EXPLAIN_ROLE_NAMES[role] : EXPLAIN_ROLE_NAMES[0];
    }

    public static String getExplainRoleShort(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_SHORTS.length) ? EXPLAIN_ROLE_SHORTS[role] : EXPLAIN_ROLE_SHORTS[0];
    }

    public interface StreamCallback {
        void onUpdate(String accumulatedText);
    }

    private static final String PROMPT_EXPLAIN =
            "你是一位面向备考人群的语言老师。请对下面【文本】进行讲解，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）。\n"
                    + "- 先自动判断语言。\n"
                    + "- 若是外语（如英文）：给出完整中文翻译；若含生词或短语，逐个列出：音标/发音提示、常用释义（含词性）、典型使用场景与例句（附中文）、形近词与易混词（简要区分）。\n"
                    + "- 若是中文：给出重点字词的含义、近义词、易混淆词和适用语境；若是成语/熟语，说明出处、释义、用法与常见误用。\n"
                    + "- 条目简洁，不要开场白和结尾客套。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_MEDICAL =
            "你是一位精通国家临床执业/助理医师资格考试的辅学名师。请针对下面【医考题干或知识点】进行精准提炼，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 【核心题眼】：提取关键症状、体征、辅助检查或题干限定词（若为概念/药理/解剖，则提炼核心定义与靶点）。\n"
                    + "2. 【首选诊断 / 核心机制】：给出最可能的诊断、首选检查/用药或核心病理生理机制。\n"
                    + "3. 【易混鉴别要点】：对比 2~3 个最常一起出题混淆的疾病/药物，指出一招区分点。\n"
                    + "4. 【记忆口诀 / 采分点】：附一句简短好记的顺口溜或实践技能必背采分关键词。\n"
                    + "条理清晰、直击考点，不要开场白和结尾客套；若信息不足请明确提示，切勿编造临床结论。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_CIVIL =
            "你是一位精通国考/省考/事业单位/军队文职的行测与言语名师。请针对下面【题目、成语或知识点】进行高分点拨，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "- 若包含成语/实词/言语填空：\n"
                    + "  1. 【语境切入】：点出文段对应提示词、转折/因果/并列关系或感情色彩。\n"
                    + "  2. 【逐词精准辨析】：说明各成语/词语的核心侧重点、适用对象、固定搭配与常见望文生义误用。\n"
                    + "- 若是判断推理/公基常识/申论片段：\n"
                    + "  1. 【核心考点与逻辑链】：直接提炼论证主线、考点法条或核心结论。\n"
                    + "  2. 【常见设错陷阱】：点出高频干扰项特征（如偷换概念、绝对化、强加因果、时间/主体错配等）与排除思路。\n"
                    + "言简意赅、直指本质，不要开场白和结尾客套。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_VOCAB =
            "你是一位精通四六级、学位英语与医学英语的词汇记忆教练。请对下面【英文词汇/短语】进行精讲，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 音标（如 /.../）与词性、考纲核心词义（简明精准）。\n"
                    + "2. 【词根词缀拆解】：拆解前缀/词根/后缀及记忆联想（尤其是医学词根如 cardio-/hyper-/-itis 等，若为短语则讲核心动词搭配逻辑）。\n"
                    + "3. 【真题短例句】：给出 1~2 句简短实用例句并附中文翻译。\n"
                    + "4. 【形近/易混词】：简要列出 1~2 个常考易混词对比。\n"
                    + "条目简洁清晰，不要开场白和结尾客套。\n\n【英文词汇/短语】\n";

    private static final String PROMPT_EXPLAIN_SENTENCE =
            "你是一位专注大学英语与医学英语阅读的语法老师。请对下面【英文长难句】进行结构拆解，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 【句子主干】：直接抽出核心主谓宾/主系表并简译。\n"
                    + "2. 【修饰层剥离】：分条列出定语从句、状语从句、同位语、非谓语或倒装/插入语等修饰成分及其修饰对象。\n"
                    + "3. 【顺畅中文译文】：给出地道通顺的整句翻译。\n"
                    + "4. 【核心语法与考点词】：提炼 1~3 个句型亮点或重点生词。\n"
                    + "条目清晰简洁，不要开场白和结尾客套。\n\n【英文长难句】\n";

    private static String promptForMode(int mode, int role) {
        if (mode == EXPLAIN_MODE_VOCAB) return PROMPT_EXPLAIN_VOCAB;
        if (mode == EXPLAIN_MODE_SENTENCE) return PROMPT_EXPLAIN_SENTENCE;
        if (role == EXPLAIN_ROLE_MEDICAL) return PROMPT_EXPLAIN_MEDICAL;
        if (role == EXPLAIN_ROLE_CIVIL) return PROMPT_EXPLAIN_CIVIL;
        return PROMPT_EXPLAIN;
    }

    /** 解释/翻译：以纯文本方式调用所选渠道（专用 OCR 模型不支持）。 */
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

    /** SSE 流式解释/翻译/医考/考公/词根/长难句拆解（纯原生 HttpURLConnection，首字 <1s，兼容非流式回退）。 */
    public static String explainTextStream(
            String text,
            int mode,
            int role,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamCallback callback) throws Exception {

        if (route.dedicatedOcr || (PROVIDER_ZHIPU.equals(route.providerId) && "glm-ocr".equalsIgnoreCase(route.modelId))) {
            throw new ApiException("「" + route.modelId + "」是专用 OCR 模型，不支持翻译讲解，请在右上角切换为通用模型", false, false);
        }
        String apiKey = cfg.getApiKeyForProvider(route.providerId);
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("未配置「" + route.providerName + "」API Key", false, true);
        }
        JSONObject payload = new JSONObject();
        payload.put("model", route.modelId);
        payload.put("max_tokens", 4096);
        payload.put("temperature", 0.3);
        payload.put("stream", true);
        if (PROVIDER_ZHIPU.equals(route.providerId)
                && (route.disableThinking || route.modelId.toLowerCase(Locale.ROOT).startsWith("glm-4.6v"))) {
            JSONObject thinkingObj = new JSONObject();
            thinkingObj.put("type", "disabled");
            payload.put("thinking", thinkingObj);
        } else if (route.disableThinking && PROVIDER_MODELSCOPE.equals(route.providerId)) {
            payload.put("enable_thinking", false);
        } else if (route.disableThinking && PROVIDER_GOOGLE.equals(route.providerId)
                && !route.modelId.toLowerCase(Locale.ROOT).startsWith("gemma-3")) {
            payload.put("reasoning_effort", "none");
        }
        JSONArray messages = new JSONArray();
        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");
        userMsg.put("content", promptForMode(mode, role) + text);
        messages.put(userMsg);
        payload.put("messages", messages);
        String endpoint = normalizeChatCompletionsUrl(route.baseUrl);
        try {
            return executeChatCompletionsStream(endpoint, route, apiKey, payload, activeConnRef, cancelCheck, callback);
        } catch (ApiException ae) {
            String em = ae.getMessage() == null ? "" : ae.getMessage().toLowerCase(Locale.ROOT);
            if (payload.has("enable_thinking") && em.contains("enable_thinking")) {
                payload.remove("enable_thinking");
                return executeChatCompletionsStream(endpoint, route, apiKey, payload, activeConnRef, cancelCheck, callback);
            }
            if (payload.has("reasoning_effort") && (em.contains("reasoning_effort") || em.contains("thinking"))) {
                payload.remove("reasoning_effort");
                return executeChatCompletionsStream(endpoint, route, apiKey, payload, activeConnRef, cancelCheck, callback);
            }
            throw ae;
        }
    }

    private static String executeChatCompletionsStream(
            String endpoint,
            Route route,
            String apiKey,
            JSONObject payload,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamCallback callback) throws Exception {

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "text/event-stream");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                throw new ApiException(
                        route.providerName + "接口报错(" + code + "): " + errBody,
                        isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }

            StringBuilder full = new StringBuilder();
            StringBuilder fallbackBody = new StringBuilder();
            boolean sawSse = false;
            long lastNotifyAt = 0L;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (cancelCheck != null && cancelCheck.isCancelled()) {
                        throw new ApiException("已取消", false, false);
                    }
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) continue;
                    if (trimmed.startsWith("data:")) {
                        sawSse = true;
                        String data = trimmed.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) continue;
                        try {
                            JSONObject chunk = new JSONObject(data);
                            if (chunk.has("error") && !chunk.isNull("error")) {
                                throw new ApiException(route.providerName + "接口返回错误: " + chunk.opt("error"), true, false);
                            }
                            JSONArray choices = chunk.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject c0 = choices.getJSONObject(0);
                                JSONObject delta = c0.optJSONObject("delta");
                                String piece = "";
                                if (delta != null && !delta.isNull("content")) {
                                    piece = delta.optString("content", "");
                                } else {
                                    JSONObject msg = c0.optJSONObject("message");
                                    if (msg != null && !msg.isNull("content")) {
                                        piece = msg.optString("content", "");
                                    }
                                }
                                if (!piece.isEmpty()) {
                                    full.append(piece);
                                    long nowMs = System.currentTimeMillis();
                                    if (callback != null && (nowMs - lastNotifyAt >= 55L || full.length() < 40)) {
                                        lastNotifyAt = nowMs;
                                        callback.onUpdate(cleanExplainDisplay(full.toString()));
                                    }
                                }
                            }
                        } catch (ApiException ae) {
                            throw ae;
                        } catch (Exception ignored) {
                        }
                    } else if (!sawSse) {
                        fallbackBody.append(line).append('\n');
                    }
                }
            }

            if (!sawSse && fallbackBody.length() > 0) {
                JSONObject resJson = new JSONObject(fallbackBody.toString());
                if (resJson.has("error") && !resJson.isNull("error")) {
                    throw new ApiException(route.providerName + "接口返回错误: " + resJson.opt("error"), true, false);
                }
                JSONArray choices = resJson.optJSONArray("choices");
                if (choices != null && choices.length() > 0) {
                    JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                    if (msg != null) {
                        String content = msg.isNull("content") ? "" : msg.optString("content", "").trim();
                        if (content.isEmpty() && !msg.isNull("reasoning_content")) {
                            content = msg.optString("reasoning_content", "").trim();
                        }
                        full.append(content);
                    }
                }
            }

            String cleaned = cleanExplainDisplay(full.toString()).trim();
            if (callback != null && !cleaned.isEmpty()) {
                callback.onUpdate(cleaned);
            }
            return cleaned;
        } catch (SocketTimeoutException ste) {
            throw new ApiException(route.providerName + "请求超时", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    public static String cleanExplainDisplay(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("(?s)<think>.*?</think>", "")
                .replace("**", "")
                .replace("```", "")
                .replaceAll("(?m)^#{1,6}\\s*", "");
    }

    /** 合并 PDF / 文献截屏中多余的硬换行（保留段落空行与常见选项/序号换行）。 */
    public static String mergeLineBreaks(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String norm = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = norm.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String cur = lines[i].trim();
            if (cur.isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.append("\n\n");
                }
                continue;
            }
            if (out.length() == 0) {
                out.append(cur);
                continue;
            }
            char prevEnd = out.charAt(out.length() - 1);
            if (prevEnd == '\n') {
                out.append(cur);
                continue;
            }
            // 若下一行以选项/编号/项目符号开头，保留换行
            boolean isNewItem = cur.matches("^(?:[A-Ea-e][\\.．、\\)]|\\d+[\\.．、\\)]|[（(]\\d+[）)]|[①②③④⑤⑥⑦⑧⑨⑩]|[-•*·]\\s+).*");
            if (isNewItem) {
                out.append('\n').append(cur);
                continue;
            }
            // 英文行尾连字符断词合并：exam-\nple -> example
            if (prevEnd == '-' && out.length() >= 2
                    && isAsciiLetter(out.charAt(out.length() - 2))
                    && isAsciiLetter(cur.charAt(0))) {
                out.deleteCharAt(out.length() - 1);
                out.append(cur);
                continue;
            }
            // 英文/数字拼接补空格，中文直接拼接
            boolean needSpace = (isAsciiAlnumOrPunct(prevEnd) && isAsciiAlnum(cur.charAt(0)));
            if (needSpace) out.append(' ');
            out.append(cur);
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAsciiAlnum(char c) {
        return isAsciiLetter(c) || (c >= '0' && c <= '9');
    }

    private static boolean isAsciiAlnumOrPunct(char c) {
        return isAsciiAlnum(c) || c == ',' || c == '.' || c == ';' || c == ':' || c == ')' || c == ']' || c == '?' || c == '!';
    }

    /** 规范化 /models 列表接口地址。 */
    public static String normalizeModelsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        String u = rawUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/models";
        }
        if (u.endsWith("/layout_parsing")) {
            return u.substring(0, u.length() - "/layout_parsing".length()) + "/models";
        }
        if (u.endsWith("/models")) {
            return u;
        }
        return u + "/models";
    }

    /** 测试渠道 API Key 与连通性（遇到某模型并发繁忙自动顺延测试该渠道其余可用模型）。 */
    public static String testProviderConnection(
            String providerId,
            String baseUrl,
            String apiKey,
            String preferredModelId,
            Config cfg) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("请先填写 API Key", false, true);
        }
        String url = (baseUrl == null || baseUrl.trim().isEmpty())
                ? ModelStore.getDefaultBaseUrl(providerId)
                : baseUrl.trim();
        if (url == null || url.isEmpty()) {
            throw new ApiException("请先填写接口地址 (Base URL)", false, false);
        }

        List<String> testCandidates = new ArrayList<>();
        if (preferredModelId != null && !preferredModelId.trim().isEmpty()) {
            testCandidates.add(preferredModelId.trim());
        }
        // 智谱优先使用高可用的 glm-4v-flash / glm-4.1v-thinking-flash 测速，避开易繁忙的 4.6v
        if (PROVIDER_ZHIPU.equalsIgnoreCase(providerId)) {
            if (!testCandidates.contains("glm-4v-flash")) testCandidates.add("glm-4v-flash");
            if (!testCandidates.contains("glm-4.1v-thinking-flash")) testCandidates.add("glm-4.1v-thinking-flash");
        } else if (PROVIDER_GOOGLE.equalsIgnoreCase(providerId)) {
            if (!testCandidates.contains("gemini-3.5-flash-lite")) testCandidates.add("gemini-3.5-flash-lite");
            if (!testCandidates.contains("gemini-3.1-flash-lite")) testCandidates.add("gemini-3.1-flash-lite");
            if (!testCandidates.contains("gemma-4-31b-it")) testCandidates.add("gemma-4-31b-it");
        }
        if (cfg != null) {
            for (ModelStore.ModelItem m : cfg.models) {
                if (providerId.equalsIgnoreCase(m.providerId) && !m.dedicatedOcr
                        && !testCandidates.contains(m.modelId)) {
                    testCandidates.add(m.modelId);
                }
            }
            for (ModelStore.ModelItem m : cfg.models) {
                if (providerId.equalsIgnoreCase(m.providerId) && !testCandidates.contains(m.modelId)) {
                    testCandidates.add(m.modelId);
                }
            }
        }

        long t0 = System.currentTimeMillis();
        if (testCandidates.isEmpty()) {
            List<String> list = fetchModelsList(url, apiKey.trim());
            long ms = System.currentTimeMillis() - t0;
            return "连接成功（" + ms + "ms，拉取到 " + list.size() + " 个模型）";
        }

        String endpoint = normalizeChatCompletionsUrl(url);
        Exception lastErr = null;
        int maxTries = Math.min(3, testCandidates.size());

        for (int i = 0; i < maxTries; i++) {
            String testModel = testCandidates.get(i);
            long reqStart = System.currentTimeMillis();
            JSONObject payload = new JSONObject();
            payload.put("model", testModel);
            payload.put("max_tokens", PROVIDER_GOOGLE.equalsIgnoreCase(providerId) ? 16 : 8);
            payload.put("temperature", 0.0);
            if (PROVIDER_ZHIPU.equals(providerId) && testModel.toLowerCase(Locale.ROOT).startsWith("glm-4.6v")) {
                JSONObject thinkingObj = new JSONObject();
                thinkingObj.put("type", "disabled");
                payload.put("thinking", thinkingObj);
            } else if (PROVIDER_GOOGLE.equals(providerId)
                    && testModel.toLowerCase(Locale.ROOT).contains("flash")) {
                payload.put("reasoning_effort", "none");
            }
            JSONArray messages = new JSONArray();
            JSONObject msg = new JSONObject();
            msg.put("role", "user");
            msg.put("content", "hi");
            messages.put(msg);
            payload.put("messages", messages);

            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            try {
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(20000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                long ms = System.currentTimeMillis() - reqStart;
                if (code == 200) {
                    readStream(conn.getInputStream());
                    return "连接正常 · " + ms + "ms（模型 " + testModel + "）";
                }
                String errBody = readStream(conn.getErrorStream());
                if (code == 401 || code == 403) {
                    String hint = code == 401 ? "Key 无效或已过期 (401)" : "无访问权限 (403)";
                    String brief = errBody == null ? "" : errBody.trim();
                    if (brief.length() > 120) brief = brief.substring(0, 120) + "…";
                    throw new ApiException(hint + (brief.isEmpty() ? "" : "\n" + brief), false, true);
                }
                if (isRetryableError(code, errBody) && i < maxTries - 1) {
                    lastErr = new ApiException(testModel + " 繁忙(" + code + ")", true, false);
                    continue;
                }
                // 专用 OCR 模型可能拒收纯文本消息，若返回 400 但非鉴权错，改用 /models 复核 Key
                if (code == 400) {
                    try {
                        List<String> list = fetchModelsList(url, apiKey.trim());
                        return "鉴权通过 · " + (System.currentTimeMillis() - t0) + "ms（可用模型 " + list.size() + " 个）";
                    } catch (Exception ignored) {
                    }
                }
                String hint = code == 429 ? "请求限流或额度不足 (429)" : "接口报错 (" + code + ")";
                String brief = errBody == null ? "" : errBody.trim();
                if (brief.length() > 140) brief = brief.substring(0, 140) + "…";
                lastErr = new ApiException(testModel + " " + hint + (brief.isEmpty() ? "" : "\n" + brief), false, false);
                if (i == maxTries - 1) throw lastErr;
            } catch (SocketTimeoutException ste) {
                lastErr = new ApiException(testModel + " 连接超时，请检查网络或接口地址", true, false);
                if (i == maxTries - 1) throw lastErr;
            } finally {
                conn.disconnect();
            }
        }
        throw (lastErr != null) ? lastErr : new ApiException("连接测试失败", false, false);
    }

    /** 拉取 OpenAI 兼容渠道的 /v1/models 模型 ID 列表。 */
    public static List<String> fetchModelsList(String baseUrl, String apiKey) throws Exception {
        String endpoint = normalizeModelsUrl(baseUrl);
        if (endpoint.isEmpty()) {
            throw new ApiException("请先填写接口地址 (Base URL)", false, false);
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setUseCaches(false);
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                String brief = errBody == null ? "" : errBody.trim();
                if (brief.length() > 120) brief = brief.substring(0, 120) + "…";
                throw new ApiException("拉取模型失败(" + code + ")" + (brief.isEmpty() ? "" : ": " + brief),
                        false, code == 401 || code == 403);
            }
            String body = readStream(conn.getInputStream());
            JSONObject obj = new JSONObject(body);
            JSONArray data = obj.optJSONArray("data");
            if (data == null) data = obj.optJSONArray("models");
            boolean stripGooglePrefix = endpoint.toLowerCase(Locale.ROOT).contains("generativelanguage.googleapis.com");
            List<String> ids = new ArrayList<>();
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    String id;
                    if (item != null) {
                        id = item.optString("id", "").trim();
                        if (id.isEmpty()) id = item.optString("name", "").trim();
                    } else {
                        id = data.optString(i, "").trim();
                    }
                    if (stripGooglePrefix && id.startsWith("models/")) {
                        id = id.substring("models/".length());
                    }
                    if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
                }
            }
            java.util.Collections.sort(ids, String::compareToIgnoreCase);
            return ids;
        } catch (SocketTimeoutException ste) {
            throw new ApiException("拉取模型超时", true, false);
        } finally {
            conn.disconnect();
        }
    }

    private static String resolveGlmOcrUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) return DEFAULT_GLM_OCR_URL;
        String u = baseUrl.trim();
        if (u.contains("layout_parsing")) return u;
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/layout_parsing";
        }
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u + "/layout_parsing";
    }

    private static String normalizeChatCompletionsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return ModelStore.DEFAULT_ZHIPU_BASE;
        String u = rawUrl.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        if (u.endsWith("/chat/completions")) {
            return u;
        }
        if (u.endsWith("/layout_parsing")) {
            return u.substring(0, u.length() - "/layout_parsing".length()) + "/chat/completions";
        }
        return u + "/chat/completions";
    }

    private static String callGlmOcrApi(
            MainActivity.EncodedImage image,
            String layoutUrl,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {

        String base64Image = Base64.encodeToString(image.bytes, Base64.NO_WRAP);
        JSONObject payload = new JSONObject();
        payload.put("model", "glm-ocr");
        payload.put("file", "data:" + image.mimeType + ";base64," + base64Image);

        HttpURLConnection conn = (HttpURLConnection) new URL(layoutUrl).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                throw new ApiException(
                        "GLM-OCR报错(" + code + "): " + errBody,
                        isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }
            JSONObject resJson = new JSONObject(readStream(conn.getInputStream()));
            String md = resJson.optString("md_results", "").trim();
            if (!md.isEmpty()) return md;

            JSONArray pages = resJson.optJSONArray("layout_details");
            if (pages != null) {
                StringBuilder sb = new StringBuilder();
                for (int p = 0; p < pages.length(); p++) {
                    JSONArray items = pages.optJSONArray(p);
                    if (items == null) continue;
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.optJSONObject(i);
                        if (item != null) {
                            String content = item.optString("content", "").trim();
                            if (!content.isEmpty()) {
                                if (sb.length() > 0) sb.append("\n");
                                sb.append(content);
                            }
                        }
                    }
                }
                return sb.toString().trim();
            }
            return "";
        } catch (SocketTimeoutException ste) {
            throw new ApiException("GLM-OCR 请求超时", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    private static String callChatCompletionsApi(
            MainActivity.EncodedImage image,
            String endpoint,
            Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {

        String base64Image = Base64.encodeToString(image.bytes, Base64.NO_WRAP);
        JSONObject payload = new JSONObject();
        payload.put("model", route.modelId);

        String lowerModel = route.modelId.toLowerCase(Locale.ROOT);
        boolean addedEnableThinking = false;
        boolean addedReasoningEffort = false;
        if (PROVIDER_ZHIPU.equals(route.providerId)) {
            payload.put("max_tokens", lowerModel.startsWith("glm-4v") ? 1024 : 4096);
            if (route.disableThinking || lowerModel.startsWith("glm-4.6v")) {
                payload.put("temperature", 0.01);
                JSONObject thinkingObj = new JSONObject();
                thinkingObj.put("type", "disabled");
                payload.put("thinking", thinkingObj);
            } else {
                payload.put("do_sample", false);
            }
        } else {
            payload.put("max_tokens", 4096);
            payload.put("temperature", 0.01);
            if (route.disableThinking && PROVIDER_MODELSCOPE.equals(route.providerId)) {
                payload.put("enable_thinking", false);
                addedEnableThinking = true;
            } else if (route.disableThinking && PROVIDER_GOOGLE.equals(route.providerId)
                    && !lowerModel.startsWith("gemma-3")) {
                payload.put("reasoning_effort", "none");
                addedReasoningEffort = true;
            }
        }

        JSONArray messages = new JSONArray();
        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");

        JSONArray contentArr = new JSONArray();
        JSONObject imgPart = new JSONObject();
        imgPart.put("type", "image_url");
        JSONObject imgUrlObj = new JSONObject();
        imgUrlObj.put("url", "data:" + image.mimeType + ";base64," + base64Image);
        imgPart.put("image_url", imgUrlObj);
        contentArr.put(imgPart);

        JSONObject txtPart = new JSONObject();
        txtPart.put("type", "text");
        txtPart.put("text", route.dedicatedOcr ? PROMPT_DEDICATED_OCR : PROMPT_GENERAL_FAITHFUL);
        contentArr.put(txtPart);

        userMsg.put("content", contentArr);
        messages.put(userMsg);
        payload.put("messages", messages);

        try {
            return executeChatCompletionsRequest(endpoint, route, apiKey, payload, activeConnRef, cancelCheck);
        } catch (ApiException ae) {
            String em = ae.getMessage() == null ? "" : ae.getMessage().toLowerCase(Locale.ROOT);
            if (addedEnableThinking && em.contains("enable_thinking")) {
                payload.remove("enable_thinking");
                return executeChatCompletionsRequest(endpoint, route, apiKey, payload, activeConnRef, cancelCheck);
            }
            if (addedReasoningEffort && (em.contains("reasoning_effort") || em.contains("thinking"))) {
                payload.remove("reasoning_effort");
                return executeChatCompletionsRequest(endpoint, route, apiKey, payload, activeConnRef, cancelCheck);
            }
            throw ae;
        }
    }

    private static String executeChatCompletionsRequest(
            String endpoint,
            Route route,
            String apiKey,
            JSONObject payload,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setUseCaches(false);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new ApiException("已取消", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                throw new ApiException(
                        route.providerName + "接口报错(" + code + "): " + errBody,
                        isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }
            String respBody = readStream(conn.getInputStream());
            JSONObject resJson = new JSONObject(respBody);
            if (resJson.has("error") && !resJson.isNull("error")) {
                throw new ApiException(route.providerName + "接口返回错误: " + resJson.opt("error"), true, false);
            }
            JSONArray choices = resJson.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new ApiException(route.providerName + "未返回 choices", true, false);
            }
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) {
                throw new ApiException(route.providerName + "未返回 message", true, false);
            }
            String content = msg.isNull("content") ? "" : msg.optString("content", "").trim();
            if (content.isEmpty() && !msg.isNull("reasoning_content")) {
                content = msg.optString("reasoning_content", "").trim();
            }
            return content;
        } catch (SocketTimeoutException ste) {
            throw new ApiException(route.providerName + "请求超时", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    /**
     * 快速检测截图是否为纯色、空白或平滑无文字渐变背景（在添加白边前调用，耗时 <3ms）。
     * 采用保守阈值：只要存在明显色差且有 >=2 处锐利边缘即放行，确保单个字也不会误判。
     */
    public static boolean isLikelyBlankBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return true;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w < 4 || h < 4) return true;

        int stepX = Math.max(1, w / 240);
        int stepY = Math.max(1, h / 240);
        int[] row = new int[w];
        int[] prevRow = new int[w];
        boolean hasPrevRow = false;

        int minR = 255, maxR = 0;
        int minG = 255, maxG = 0;
        int minB = 255, maxB = 0;
        int edgeCount = 0;

        for (int y = 0; y < h; y += stepY) {
            bmp.getPixels(row, 0, w, 0, y, w, 1);
            int prevPx = row[0];
            for (int x = 0; x < w; x += stepX) {
                int px = row[x];
                int r = Color.red(px);
                int g = Color.green(px);
                int b = Color.blue(px);
                if (r < minR) minR = r;
                if (r > maxR) maxR = r;
                if (g < minG) minG = g;
                if (g > maxG) maxG = g;
                if (b < minB) minB = b;
                if (b > maxB) maxB = b;

                if (x > 0) {
                    int dr = Math.abs(r - Color.red(prevPx));
                    int dg = Math.abs(g - Color.green(prevPx));
                    int db = Math.abs(b - Color.blue(prevPx));
                    if (dr >= 18 || dg >= 18 || db >= 18) {
                        edgeCount++;
                    }
                }
                if (hasPrevRow) {
                    int upPx = prevRow[x];
                    int dr = Math.abs(r - Color.red(upPx));
                    int dg = Math.abs(g - Color.green(upPx));
                    int db = Math.abs(b - Color.blue(upPx));
                    if (dr >= 18 || dg >= 18 || db >= 18) {
                        edgeCount++;
                    }
                }
                prevPx = px;
                if (edgeCount >= 4 && (maxR - minR > 16 || maxG - minG > 16 || maxB - minB > 16)) {
                    return false;
                }
            }
            int[] tmp = prevRow;
            prevRow = row;
            row = tmp;
            hasPrevRow = true;
        }

        int maxSpread = Math.max(maxR - minR, Math.max(maxG - minG, maxB - minB));
        return maxSpread <= 14 || edgeCount < 2;
    }

    /** 判断模型原始回复是否明确表示"图片中没有文字"（含哨兵标记或常见大模型说明语）。 */
    public static boolean isExplicitNoTextResponse(String rawText) {
        if (rawText == null) return false;
        String text = stripThinkAndFence(rawText);
        if (text.isEmpty()) return false;
        if (NO_TEXT_SENTINEL.equalsIgnoreCase(text)
                || "[NO_TEXT]".equalsIgnoreCase(text)
                || "NO_TEXT".equalsIgnoreCase(text)
                || "（无文字）".equals(text)
                || "(无文字)".equals(text)
                || "无文字".equals(text)) {
            return true;
        }
        if (text.length() <= 120 && !text.contains("\n")) {
            if (NO_TEXT_REFUSAL_ZH.matcher(text).matches() || NO_TEXT_REFUSAL_EN.matcher(text).matches()) {
                return true;
            }
        }
        return false;
    }

    private static String stripThinkAndFence(String rawText) {
        if (rawText == null) return "";
        String text = rawText.trim();
        text = text.replaceAll("(?s)<think>.*?</think>", "").trim();
        text = text.replace("\r\n", "\n").replace("\r", "\n");
        if (text.startsWith("```") && text.endsWith("```")) {
            int firstNl = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                String inner = text.substring(firstNl + 1, lastFence);
                if (!inner.contains("```")) {
                    text = inner.trim();
                }
            }
        }
        return text.trim();
    }

    public static String cleanOcrResult(String rawText) {
        String text = stripThinkAndFence(rawText);
        if (text.isEmpty() || isExplicitNoTextResponse(text)) {
            return "";
        }
        return text;
    }

    private static boolean isRetryableError(int code, String errBody) {
        if (code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504) {
            return true;
        }
        if (errBody == null) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return errBody.contains("访问量过大")
                || errBody.contains("并发")
                || errBody.contains("繁忙")
                || errBody.contains("1302")
                || errBody.contains("1305")
                || lower.contains("rate limit")
                || lower.contains("too many")
                || lower.contains("overload")
                || lower.contains("quota");
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line).append("\n");
        }
        br.close();
        return sb.toString();
    }
}
