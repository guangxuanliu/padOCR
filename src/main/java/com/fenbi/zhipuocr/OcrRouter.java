package com.fenbi.zhipuocr;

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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

public class OcrRouter {
    public static final String PROVIDER_MODELSCOPE = "modelscope";
    public static final String PROVIDER_SILICONFLOW = "siliconflow";
    public static final String PROVIDER_ZHIPU = "zhipu";
    public static final String PROVIDER_CUSTOM = "custom";

    public static final String ROUTE_AUTO = "auto";

    public static final String DEFAULT_MODELSCOPE_BASE = "https://api-inference.modelscope.cn/v1";
    public static final String DEFAULT_SILICONFLOW_BASE = "https://api.siliconflow.cn/v1";
    public static final String DEFAULT_ZHIPU_URL = "https://open.bigmodel.cn/api/paas/v4/chat/completions";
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

    private static final String PROMPT_GENERAL_FAITHFUL =
            "请忠实提取图片中的全部文字内容，严格按照原图内容、排版、标点、换行、表格（可用 Markdown）和公式（可用 LaTeX）原样输出，不要自行改写、猜测、补充或省略任何内容，不要输出开场白或额外说明。";

    private static final String PROMPT_DEDICATED_OCR =
            "提取图片中的全部文字和表格，使用 Markdown 格式输出，公式用 LaTeX 表示";

    public static class Route {
        public final String routeKey;
        public final String providerId;
        public final String providerName;
        public final String modelId;
        public final String displayLabel;
        public final String shortLabel;
        public final String defaultBaseUrl;
        public final boolean dedicatedOcr;
        public final boolean autoFallbackEligible;
        public final boolean paid;

        Route(String providerId, String providerName, String modelId, String displayLabel,
              String shortLabel, String defaultBaseUrl, boolean dedicatedOcr,
              boolean autoFallbackEligible, boolean paid) {
            this.routeKey = providerId + ":" + modelId;
            this.providerId = providerId;
            this.providerName = providerName;
            this.modelId = modelId;
            this.displayLabel = displayLabel;
            this.shortLabel = shortLabel;
            this.defaultBaseUrl = defaultBaseUrl;
            this.dedicatedOcr = dedicatedOcr;
            this.autoFallbackEligible = autoFallbackEligible;
            this.paid = paid;
        }
    }

    public static class Config {
        public String selectedRouteKey;
        public String modelscopeKey;
        public String siliconflowKey;
        public String zhipuKey;
        public String customUrl;
        public String customModel;
        public String customKey;

        public String getApiKeyForProvider(String providerId) {
            if (PROVIDER_MODELSCOPE.equals(providerId)) return modelscopeKey;
            if (PROVIDER_SILICONFLOW.equals(providerId)) return siliconflowKey;
            if (PROVIDER_ZHIPU.equals(providerId)) return zhipuKey;
            if (PROVIDER_CUSTOM.equals(providerId)) return customKey;
            return "";
        }

        public boolean hasAnyConfiguredProvider() {
            return !modelscopeKey.isEmpty()
                    || !siliconflowKey.isEmpty()
                    || !zhipuKey.isEmpty()
                    || isCustomReady();
        }

        public boolean isCustomReady() {
            return !customUrl.isEmpty() && !customKey.isEmpty() && !customModel.isEmpty();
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

    private static final List<Route> PRESET_ROUTES = new ArrayList<>();

    static {
        // 1. 魔搭社区 (ModelScope) - 综合主力（每日2000次免费，单模型500次/天）
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "Qwen/Qwen4-35B-A3B",
                "魔搭 · Qwen4-35B-A3B（主力首选·极速多模态）",
                "魔搭Qwen4",
                DEFAULT_MODELSCOPE_BASE, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "Qwen/Qwen3.5-35B-A3B",
                "魔搭 · Qwen3.5-35B-A3B（稳定主力·官方默认）",
                "魔搭3.5-35B",
                DEFAULT_MODELSCOPE_BASE, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "Qwen/Qwen3.8-Flash-Next",
                "魔搭 · Qwen3.8-Flash-Next（进阶·长题干/复杂排版）",
                "魔搭3.8Flash",
                DEFAULT_MODELSCOPE_BASE, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "OpenGVLab/InternVL3_5-241B-A28B",
                "魔搭 · InternVL3.5-241B（纯视觉·默认无思考）",
                "魔搭InternVL",
                DEFAULT_MODELSCOPE_BASE, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "PaddlePaddle/ERNIE-4.5-VL-28B-A3B-PT",
                "魔搭 · ERNIE-4.5-VL-28B（百度文心·错峰兜底）",
                "魔搭文心VL",
                DEFAULT_MODELSCOPE_BASE, false, true, false));
        // 魔搭疑难重识大杯（不参与常规自动兜底，可在设置或「换模型」栏手动选用）
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "deepseek-ai/DeepSeek-V4.1-Flash",
                "魔搭 · DeepSeek-V4.1-Flash（疑难重识·552B多模态）",
                "魔搭DS4.1",
                DEFAULT_MODELSCOPE_BASE, false, false, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "Qwen/Qwen3.5-122B-A10B",
                "魔搭 · Qwen3.5-122B-A10B（疑难重识·超大杯）",
                "魔搭3.5-122B",
                DEFAULT_MODELSCOPE_BASE, false, false, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_MODELSCOPE, "魔搭",
                "moonshotai/Kimi-K3.1-Pro",
                "魔搭 · Kimi-K3.1-Pro（疑难重识·3T图表文档）",
                "魔搭Kimi3.1",
                DEFAULT_MODELSCOPE_BASE, false, false, false));

        // 2. 硅基流动 (SiliconFlow) - 表格/公式特化（严禁带 Pro/ 前缀）
        PRESET_ROUTES.add(new Route(
                PROVIDER_SILICONFLOW, "硅基",
                "PaddlePaddle/PaddleOCR-VL-1.5",
                "硅基 · PaddleOCR-VL-1.5（专用OCR·表格/公式天花板）",
                "硅基Paddle",
                DEFAULT_SILICONFLOW_BASE, true, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_SILICONFLOW, "硅基",
                "deepseek-ai/DeepSeek-OCR",
                "硅基 · DeepSeek-OCR（专用OCR备选）",
                "硅基DS-OCR",
                DEFAULT_SILICONFLOW_BASE, true, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_SILICONFLOW, "硅基",
                "THUDM/GLM-4.1V-9B-Thinking",
                "硅基 · GLM-4.1V-9B-Thinking（通用视觉免费）",
                "硅基4.1V",
                DEFAULT_SILICONFLOW_BASE, false, true, false));

        // 3. 智谱开放平台 (BigModel) - 不限次数永久免费兜底
        PRESET_ROUTES.add(new Route(
                PROVIDER_ZHIPU, "智谱",
                "glm-4.6v-flash",
                "智谱 · glm-4.6v-flash（免费兜底·关思考更稳）",
                "智谱4.6v",
                DEFAULT_ZHIPU_URL, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_ZHIPU, "智谱",
                "glm-4.1v-thinking-flash",
                "智谱 · glm-4.1v-thinking-flash（免费备选）",
                "智谱4.1v",
                DEFAULT_ZHIPU_URL, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_ZHIPU, "智谱",
                "glm-4v-flash",
                "智谱 · glm-4v-flash（免费极速）",
                "智谱4v",
                DEFAULT_ZHIPU_URL, false, true, false));
        PRESET_ROUTES.add(new Route(
                PROVIDER_ZHIPU, "智谱",
                "glm-ocr",
                "智谱 · glm-ocr（专用OCR·付费按量不自动兜底）",
                "智谱OCR(付)",
                DEFAULT_ZHIPU_URL, true, false, true));
    }

    public static List<Route> getPresetRoutes() {
        return PRESET_ROUTES;
    }

    public static Config loadConfig(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        Config cfg = new Config();
        cfg.modelscopeKey = sp.getString(KEY_MODELSCOPE_KEY, "").trim();
        cfg.siliconflowKey = sp.getString(KEY_SILICONFLOW_KEY, "").trim();

        String legacyKey = sp.getString(LEGACY_KEY_API_KEY, "").trim();
        cfg.zhipuKey = sp.getString(KEY_ZHIPU_KEY, "").trim();
        if (cfg.zhipuKey.isEmpty() && !legacyKey.isEmpty()) {
            cfg.zhipuKey = legacyKey;
        }

        cfg.customUrl = sp.getString(KEY_CUSTOM_URL, "").trim();
        cfg.customModel = sp.getString(KEY_CUSTOM_MODEL, "").trim();
        cfg.customKey = sp.getString(KEY_CUSTOM_KEY, "").trim();

        // 兼容旧版：如果之前手动填入过非智谱第三方 OpenAI URL，自动迁移到自定义渠道
        String legacyUrl = sp.getString(LEGACY_KEY_URL, "").trim();
        String legacyModel = sp.getString(LEGACY_KEY_MODEL, "").trim();
        if (cfg.customUrl.isEmpty()
                && !legacyUrl.isEmpty()
                && !legacyUrl.contains("bigmodel.cn")) {
            cfg.customUrl = legacyUrl;
            cfg.customModel = legacyModel;
            cfg.customKey = legacyKey;
        }

        String savedRoute = sp.getString(KEY_SELECTED_ROUTE, "").trim();
        if (savedRoute.isEmpty()) {
            if ("glm-ocr".equalsIgnoreCase(legacyModel)) {
                savedRoute = PROVIDER_ZHIPU + ":glm-ocr";
            } else {
                savedRoute = ROUTE_AUTO;
            }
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

    public static Route findRouteByKey(String routeKey, Config cfg) {
        if (routeKey == null) return null;
        for (Route r : PRESET_ROUTES) {
            if (r.routeKey.equalsIgnoreCase(routeKey)) {
                return r;
            }
        }
        if (routeKey.startsWith(PROVIDER_CUSTOM + ":") && cfg != null && cfg.isCustomReady()) {
            return buildCustomRoute(cfg);
        }
        return null;
    }

    public static Route buildCustomRoute(Config cfg) {
        String model = (cfg.customModel == null || cfg.customModel.isEmpty()) ? "custom-model" : cfg.customModel;
        return new Route(
                PROVIDER_CUSTOM, "自定义", model,
                "自定义 OpenAI 兼容渠道 (" + model + ")",
                "自定义",
                cfg.customUrl, false, true, false);
    }

    public static List<Route> buildCandidateRoutes(Config cfg, boolean autoFallback) {
        List<Route> candidates = new ArrayList<>();
        String sel = cfg.selectedRouteKey == null ? ROUTE_AUTO : cfg.selectedRouteKey;

        if (!ROUTE_AUTO.equals(sel)) {
            Route primary = findRouteByKey(sel, cfg);
            if (primary == null || cfg.getApiKeyForProvider(primary.providerId).isEmpty()) {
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

        for (Route r : PRESET_ROUTES) {
            if (!r.autoFallbackEligible) continue;
            if (cfg.getApiKeyForProvider(r.providerId).isEmpty()) continue;
            if (!containsRoute(candidates, r)) {
                candidates.add(r);
            }
        }

        if (cfg.isCustomReady()) {
            Route custom = buildCustomRoute(cfg);
            if (!containsRoute(candidates, custom)) {
                candidates.add(custom);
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
            return callGlmOcrApi(image, DEFAULT_GLM_OCR_URL, apiKey, activeConnRef, cancelCheck);
        }

        String endpoint = normalizeChatCompletionsUrl(route.defaultBaseUrl);
        return callChatCompletionsApi(image, endpoint, route, apiKey, activeConnRef, cancelCheck);
    }

    private static String normalizeChatCompletionsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return DEFAULT_ZHIPU_URL;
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
            if (lowerModel.startsWith("glm-4.6v")) {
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
            if (PROVIDER_MODELSCOPE.equals(route.providerId) && shouldDisableThinkingOnModelScope(lowerModel)) {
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

    private static boolean shouldDisableThinkingOnModelScope(String lowerModel) {
        return lowerModel.startsWith("qwen/qwen4")
                || lowerModel.startsWith("qwen/qwen3.5")
                || lowerModel.startsWith("qwen/qwen3.8")
                || lowerModel.startsWith("paddlepaddle/ernie-4.5-vl");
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
