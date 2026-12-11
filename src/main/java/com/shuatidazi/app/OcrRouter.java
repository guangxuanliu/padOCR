package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;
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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public class OcrRouter {
    public static final String PROVIDER_MODELSCOPE = ModelStore.PROVIDER_MODELSCOPE;
    public static final String PROVIDER_SILICONFLOW = ModelStore.PROVIDER_SILICONFLOW;
    public static final String PROVIDER_ZHIPU = ModelStore.PROVIDER_ZHIPU;
    public static final String PROVIDER_CUSTOM = ModelStore.PROVIDER_CUSTOM;

    public static final String ROUTE_AUTO = "auto";

    public static final String DEFAULT_GLM_OCR_URL = "https://open.bigmodel.cn/api/paas/v4/layout_parsing";

    public static final String KEY_SELECTED_ROUTE = "selected_ocr_route";
    public static final String KEY_MODELSCOPE_KEY = "modelscope_api_key";
    public static final String KEY_SILICONFLOW_KEY = "siliconflow_api_key";
    public static final String KEY_ZHIPU_KEY = "zhipu_api_key";
    public static final String KEY_CUSTOM_URL = "custom_openai_url";
    public static final String KEY_CUSTOM_MODEL = "custom_openai_model";
    public static final String KEY_CUSTOM_KEY = "custom_openai_key";

    // 旧版 v1.6 兼容 Key
    public static final String LEGACY_KEY_URL = "api_url";
    public static final String LEGACY_KEY_MODEL = "model_name";
    public static final String LEGACY_KEY_API_KEY = "api_key";

    // 解析讲解模式
    public static final int EXPLAIN_GENERAL = 0;
    public static final int EXPLAIN_EN_VOCAB = 1;
    public static final int EXPLAIN_EN_SENTENCE = 2;

    private static final String PROMPT_GENERAL_FAITHFUL =
            "请忠实提取图片中的全部文字内容，严格按照原图内容、排版、标点、换行、表格（可用 Markdown）和公式（可用 LaTeX）原样输出，不要自行改写、猜测、补充或省略任何内容，不要输出开场白或额外说明。";

    private static final String PROMPT_DEDICATED_OCR =
            "提取图片中的全部文字和表格，使用 Markdown 格式输出，公式用 LaTeX 表示";

    private static final String PROMPT_EXPLAIN =
            "你是一位面向备考人群的语言老师。请对下面【文本】进行讲解，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）。\n"
                    + "- 先自动判断语言。\n"
                    + "- 若是外语（如英文）：给出完整中文翻译；若含生词或短语，逐个列出：音标/发音提示、常用释义（含词性）、典型使用场景与例句（附中文）、形近词与易混词（简要区分）。\n"
                    + "- 若是中文：给出重点字词的含义、近义词、易混淆词和适用语境；若是成语/熟语，说明出处、释义、用法与常见误用。\n"
                    + "- 条目简洁，不要开场白和结尾客套。\n\n【文本】\n";

    private static final String PROMPT_EN_VOCAB =
            "你是一位精通四六级、学位英语与医学英语的词汇记忆名师。请对下面【英文词汇/短语】进行精讲，使用简体中文纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 音标与核心释义：首行直接给出国际音标（如 /.../）以及考纲最核心词性与中文词义；\n"
                    + "2. 词根词缀拆解助记：拆解词根、前缀、后缀（若属医学/学术词汇如 cardio-、hyper-、-itis 等请重点点明词根含义），或给出谐音/联想高效记忆法；\n"
                    + "3. 真题级短例句：给 1~2 句贴近考试的精炼例句并附中文翻译；\n"
                    + "4. 派生与易混词：简要列出常见派生词或形近易混词区分。\n"
                    + "直奔主题，不要任何开场白。\n\n【英文词汇/短语】\n";

    private static final String PROMPT_EN_SENTENCE =
            "你是一位英语长难句语法拆解老师。请对下面【英文句子/段落】进行结构化拆解，使用简体中文纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "【句子主干】一眼抓出主谓宾 / 主系表核心主干（英文主干 + 对应直译）；\n"
                    + "【修饰层剥离】逐层拆解定语从句、状语从句、同位语从句、非谓语动词短语或插入语分别修饰谁；\n"
                    + "【顺畅译文】给出自然地道的完整中文翻译；\n"
                    + "【核心考点】点出句中 1~3 个关键语法点或高频考纲短语。\n"
                    + "条理清晰，不要任何开场白。\n\n【英文句子/段落】\n";

    public interface StreamListener {
        void onPartialText(String fullTextSoFar);
    }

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

    private static String promptForExplainMode(int mode) {
        if (mode == EXPLAIN_EN_VOCAB) return PROMPT_EN_VOCAB;
        if (mode == EXPLAIN_EN_SENTENCE) return PROMPT_EN_SENTENCE;
        return PROMPT_EXPLAIN;
    }

    public static String stripExplainMarkdown(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?s)<think>.*?</think>", "");
        // 若思考块尚未闭合（流式生成途中），暂时隐藏 <think> 之后的部分
        int openThink = s.indexOf("<think>");
        if (openThink >= 0) {
            s = s.substring(0, openThink);
        }
        s = s.replace("**", "").replace("```", "").replaceAll("(?m)^#{1,6}\\s*", "");
        return s.trim();
    }

    /** 流式 SSE 解释/翻译/词根/长难句拆解（首字秒出，兼容非流式回退）。 */
    public static String explainTextStream(
            String text,
            int explainMode,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck,
            StreamListener listener) throws Exception {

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
        if (PROVIDER_ZHIPU.equals(route.providerId)) {
            JSONObject thinkingObj = new JSONObject();
            thinkingObj.put("type", "disabled");
            payload.put("thinking", thinkingObj);
        } else if (route.disableThinking && PROVIDER_MODELSCOPE.equals(route.providerId)) {
            payload.put("enable_thinking", false);
        }

        JSONArray messages = new JSONArray();
        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");
        userMsg.put("content", promptForExplainMode(explainMode) + text);
        messages.put(userMsg);
        payload.put("messages", messages);

        String endpoint = normalizeChatCompletionsUrl(route.baseUrl);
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
                if (code == 400 && payload.has("enable_thinking")
                        && errBody.toLowerCase(Locale.ROOT).contains("enable_thinking")) {
                    conn.disconnect();
                    payload.remove("enable_thinking");
                    payload.put("stream", false);
                    String syncOut = stripExplainMarkdown(
                            executeChatCompletionsRequest(endpoint, route, apiKey, payload, activeConnRef, cancelCheck));
                    if (listener != null) listener.onPartialText(syncOut);
                    return syncOut;
                }
                throw new ApiException(
                        route.providerName + "接口报错(" + code + "): " + errBody,
                        isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }

            StringBuilder sseAcc = new StringBuilder();
            StringBuilder nonSseRaw = new StringBuilder();
            boolean sawSseLine = false;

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
                        sawSseLine = true;
                        String data = trimmed.substring(5).trim();
                        if ("[DONE]".equals(data)) {
                            break;
                        }
                        try {
                            JSONObject chunk = new JSONObject(data);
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
                                    sseAcc.append(piece);
                                    if (listener != null) {
                                        String cleaned = stripExplainMarkdown(sseAcc.toString());
                                        if (!cleaned.isEmpty()) {
                                            listener.onPartialText(cleaned);
                                        }
                                    }
                                }
                            }
                        } catch (Exception ignored) {
                        }
                    } else if (!sawSseLine) {
                        nonSseRaw.append(line).append("\n");
                    }
                }
            }

            if (!sawSseLine && nonSseRaw.length() > 0) {
                JSONObject resJson = new JSONObject(nonSseRaw.toString());
                JSONArray choices = resJson.optJSONArray("choices");
                if (choices != null && choices.length() > 0) {
                    JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                    if (msg != null) {
                        String content = msg.isNull("content") ? "" : msg.optString("content", "");
                        String cleaned = stripExplainMarkdown(content);
                        if (listener != null && !cleaned.isEmpty()) {
                            listener.onPartialText(cleaned);
                        }
                        return cleaned;
                    }
                }
            }

            String finalClean = stripExplainMarkdown(sseAcc.toString());
            if (listener != null && !finalClean.isEmpty()) {
                listener.onPartialText(finalClean);
            }
            return finalClean;
        } catch (SocketTimeoutException ste) {
            throw new ApiException(route.providerName + "请求超时", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    /** 保留同步版本以兼容调用。 */
    public static String explainText(
            String text,
            Route route,
            Config cfg,
            AtomicReference<HttpURLConnection> activeConnRef,
            CancelCheck cancelCheck) throws Exception {
        return explainTextStream(text, EXPLAIN_GENERAL, route, cfg, activeConnRef, cancelCheck, null);
    }

    // ---------------- 渠道连接测试 & 一键拉取 /v1/models ----------------

    private static String normalizeModelsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        String u = rawUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/chat/completions")) {
            u = u.substring(0, u.length() - "/chat/completions".length());
        } else if (u.endsWith("/layout_parsing")) {
            u = u.substring(0, u.length() - "/layout_parsing".length());
        } else if (u.endsWith("/models")) {
            return u;
        }
        return u + "/models";
    }

    /** 拉取 OpenAI 兼容接口的 `/v1/models` 模型 ID 列表。 */
    public static List<String> fetchProviderModels(String baseUrl, String apiKey) throws Exception {
        String modelsUrl = normalizeModelsUrl(baseUrl);
        if (modelsUrl.isEmpty()) {
            throw new Exception("请先填写接口地址 (Base URL)");
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("请先填写 API Key");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(modelsUrl).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code != 200) {
                String err = readStream(conn.getErrorStream());
                if (err.length() > 160) err = err.substring(0, 160) + "...";
                throw new Exception("拉取失败 (HTTP " + code + ")：" + (err.isEmpty() ? "请检查地址与 Key" : err.trim()));
            }
            String body = readStream(conn.getInputStream());
            JSONObject json = new JSONObject(body);
            JSONArray arr = json.optJSONArray("data");
            if (arr == null) arr = json.optJSONArray("models");
            if (arr == null) {
                throw new Exception("接口未返回标准 data 模型数组");
            }
            Set<String> ids = new LinkedHashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                Object elem = arr.opt(i);
                if (elem instanceof JSONObject) {
                    JSONObject o = (JSONObject) elem;
                    String id = o.optString("id", "").trim();
                    if (id.isEmpty()) id = o.optString("name", "").trim();
                    if (!id.isEmpty()) ids.add(id);
                } else if (elem instanceof String) {
                    String id = ((String) elem).trim();
                    if (!id.isEmpty()) ids.add(id);
                }
            }
            List<String> list = new ArrayList<>(ids);
            Collections.sort(list, String.CASE_INSENSITIVE_ORDER);
            if (list.isEmpty()) {
                throw new Exception("接口返回的模型列表为空");
            }
            return list;
        } finally {
            conn.disconnect();
        }
    }

    /** 发一条极简请求验证 API Key 有效性、网络连通性与额度状态。 */
    public static String testProviderConnection(String providerId, String baseUrl, String apiKey, String sampleModelId)
            throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new Exception("请先输入 API Key");
        }
        String cleanUrl = (baseUrl == null || baseUrl.trim().isEmpty())
                ? ModelStore.getDefaultBaseUrl(providerId)
                : baseUrl.trim();
        if (cleanUrl.isEmpty()) {
            throw new Exception("请先输入接口地址 (Base URL)");
        }

        long t0 = System.currentTimeMillis();
        String testModel = (sampleModelId == null) ? "" : sampleModelId.trim();
        if (testModel.isEmpty() && PROVIDER_ZHIPU.equals(providerId)) {
            testModel = "glm-4v-flash";
        }

        // 1. 若有代表性通用模型，优先发 1-token chat 请求验证 Key 与额度（可同时测出 401 和 429 欠费/限流）
        if (!testModel.isEmpty()) {
            String chatUrl = normalizeChatCompletionsUrl(cleanUrl);
            HttpURLConnection conn = (HttpURLConnection) new URL(chatUrl).openConnection();
            try {
                JSONObject payload = new JSONObject();
                payload.put("model", testModel);
                payload.put("max_tokens", 6);
                JSONArray msgs = new JSONArray();
                JSONObject m = new JSONObject();
                m.put("role", "user");
                m.put("content", "hi");
                msgs.put(m);
                payload.put("messages", msgs);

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
                long cost = System.currentTimeMillis() - t0;
                if (code == 200) {
                    return "✅ 连接正常 · Key 与额度有效 (" + cost + "ms · " + testModel + ")";
                }
                String err = readStream(conn.getErrorStream()).trim();
                if (code == 401 || code == 403) {
                    throw new Exception("认证失败 (" + code + ")：API Key 无效或无权限");
                }
                if (code == 429) {
                    throw new Exception("额度/并发受限 (429)：" + truncateErr(err));
                }
                // 若是纯视觉/OCR模型拒绝纯文本(400)，继续回退尝试 GET /models 验证鉴权
                if (code != 400 && code != 404) {
                    throw new Exception("接口返回 HTTP " + code + "：" + truncateErr(err));
                }
            } finally {
                conn.disconnect();
            }
        }

        // 2. 回退通过 GET /v1/models 验证鉴权与连通性
        List<String> models = fetchProviderModels(cleanUrl, apiKey.trim());
        long cost = System.currentTimeMillis() - t0;
        return "✅ 鉴权通过 (" + cost + "ms · 检测到 " + models.size() + " 个可用模型)";
    }

    private static String truncateErr(String err) {
        if (err == null || err.isEmpty()) return "未知错误";
        return err.length() > 120 ? (err.substring(0, 120) + "...") : err;
    }

    // ---------------- 底层 OCR 请求方法 ----------------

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
            if (addedEnableThinking
                    && ae.getMessage() != null
                    && ae.getMessage().toLowerCase(Locale.ROOT).contains("enable_thinking")) {
                payload.remove("enable_thinking");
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

    public static String cleanOcrResult(String rawText) {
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
