package com.shuatidazi.app.model;

import android.util.Base64;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;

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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 纯原生 HttpURLConnection / SSE 客户端：
 * - 统一协议参数适配（按 route.thinkingStyle 注入，不再写死模型名）；
 * - 遇到 400 INVALID_ARGUMENT / 思考参数不兼容时自动剥离并记忆，立即自愈重试；
 * - 遇到 503 高峰繁忙（如 Gemma 4 31B 瞬时拥堵）支持单次短退避重试并写入熔断器。
 */
public final class OcrClient {
    private static final long TRANSIENT_503_BACKOFF_MS = 650L;

    /** 单轮对话消息（供 AI 速问多轮聊天使用，支持纯文本或图文混合）。 */
    public static final class ChatTurn {
        public final String role;
        public final String text;
        public final EncodedImage image;

        public ChatTurn(String role, String text) {
            this(role, text, null);
        }

        public ChatTurn(String role, String text, EncodedImage image) {
            this.role = role == null ? "user" : role;
            this.text = text == null ? "" : text;
            this.image = image;
        }
    }

    /** 单模型测活诊断结果。 */
    public static final class ProbeResult {
        public final boolean success;
        public final int httpCode;
        public final long latencyMs;
        public final String category;
        public final String friendlyMessage;
        public final String replyPreview;
        public final String rawDetail;
        public final boolean testedVision;

        public ProbeResult(
                boolean success,
                int httpCode,
                long latencyMs,
                String category,
                String friendlyMessage,
                String replyPreview,
                String rawDetail,
                boolean testedVision) {
            this.success = success;
            this.httpCode = httpCode;
            this.latencyMs = latencyMs;
            this.category = category == null ? "" : category;
            this.friendlyMessage = friendlyMessage == null ? "" : friendlyMessage;
            this.replyPreview = replyPreview == null ? "" : replyPreview;
            this.rawDetail = rawDetail == null ? "" : rawDetail;
            this.testedVision = testedVision;
        }
    }

    private OcrClient() {}

    /**
     * 按模型协议标签注入思考控制参数，返回实际注入的 JSON 字段名（未注入则返回 null）。
     */
    public static String applyThinkingParams(JSONObject payload, OcrRouter.Route route) throws Exception {
        if (payload == null || route == null || !route.disableThinking) return null;
        if (ModelHealthTracker.isThinkingParamUnsupported(route.routeKey)) return null;

        String style = ModelCatalog.normalizeThinkingStyle(
                route.providerId, route.modelId, route.disableThinking, route.thinkingStyle);

        if (ModelCatalog.THINKING_ENABLE_FALSE.equals(style)) {
            payload.put("enable_thinking", false);
            return "enable_thinking";
        }
        if (ModelCatalog.THINKING_REASONING_LOW.equals(style)) {
            payload.put("reasoning_effort", "low");
            return "reasoning_effort";
        }
        if (ModelCatalog.THINKING_REASONING_NONE.equals(style)) {
            payload.put("reasoning_effort", "none");
            return "reasoning_effort";
        }
        if (ModelCatalog.THINKING_ZHIPU_DISABLED.equals(style)) {
            JSONObject thinkingObj = new JSONObject();
            thinkingObj.put("type", "disabled");
            payload.put("thinking", thinkingObj);
            return "thinking";
        }
        return null;
    }

    public static String callChatCompletionsOcr(
            EncodedImage image,
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            boolean retryTransientOnce) throws Exception {

        if (!route.supportsVision()) {
            throw new OcrRouter.ApiException(
                    "模型 " + route.modelId + " 标记为纯文本模型，不支持图片输入（OCR）。"
                            + "请在模型管理中切换为「多模态」或改用视觉模型进行截屏识图，纯文本模型可用于「AI 速问」和「译/释」。",
                    400, "", false, false);
        }

        String base64Image = Base64.encodeToString(image.bytes, Base64.NO_WRAP);
        JSONObject payload = new JSONObject();
        payload.put("model", route.modelId);
        payload.put("max_tokens", route.maxTokens > 0 ? route.maxTokens : 4096);

        String injectedThinkingKey = applyThinkingParams(payload, route);
        if (ModelStore.PROVIDER_ZHIPU.equals(route.providerId) && injectedThinkingKey == null) {
            payload.put("do_sample", false);
        } else {
            payload.put("temperature", 0.01);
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
        txtPart.put("text", PromptTemplates.promptForOcr(route.dedicatedOcr));
        contentArr.put(txtPart);

        userMsg.put("content", contentArr);
        messages.put(userMsg);
        payload.put("messages", messages);

        return executeWithSelfHealing(
                endpoint, route, apiKey, payload, injectedThinkingKey,
                activeConnRef, cancelCheck, retryTransientOnce, null, false, true);
    }

    public static String callChatCompletionsExplainStream(
            String text,
            int mode,
            int role,
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            OcrRouter.StreamCallback callback) throws Exception {
        return callChatCompletionsExplainStream(
                text, mode, role, null, endpoint, route, apiKey, activeConnRef, cancelCheck, callback);
    }

    public static String callChatCompletionsExplainStream(
            String text,
            int mode,
            int role,
            String customTemplate,
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            OcrRouter.StreamCallback callback) throws Exception {

        JSONObject payload = new JSONObject();
        payload.put("model", route.modelId);
        payload.put("max_tokens", Math.max(2048, route.maxTokens > 0 ? route.maxTokens : 4096));
        payload.put("temperature", 0.3);
        payload.put("stream", true);

        String injectedThinkingKey = applyThinkingParams(payload, route);

        String template = (mode == PromptTemplates.EXPLAIN_MODE_GENERAL
                && customTemplate != null && !customTemplate.trim().isEmpty())
                ? customTemplate
                : PromptTemplates.promptForExplain(mode, role);

        JSONArray messages = new JSONArray();
        JSONObject userMsg = new JSONObject();
        userMsg.put("role", "user");
        userMsg.put("content", PromptTemplates.formatExplainUserContent(template, text));
        messages.put(userMsg);
        payload.put("messages", messages);

        return executeWithSelfHealing(
                endpoint, route, apiKey, payload, injectedThinkingKey,
                activeConnRef, cancelCheck, true, callback, true, false);
    }

    /** 多轮流式对话接口（供 AI 速问使用，支持图文、快答/深思切换、连续 user 消息自动合并、自愈与健康度记录）。 */
    public static String callChatCompletionsConversationStream(
            List<ChatTurn> turns,
            String systemPrompt,
            boolean fastMode,
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            OcrRouter.StreamCallback callback) throws Exception {

        boolean hasImage = false;
        if (turns != null) {
            for (ChatTurn t : turns) {
                if (t != null && t.image != null && t.image.bytes != null && t.image.bytes.length > 0) {
                    hasImage = true;
                    break;
                }
            }
        }
        if (hasImage && !route.supportsVision()) {
            throw new OcrRouter.ApiException(
                    "模型「" + route.shortLabel + "」是纯文本模型，不支持附带图片提问，请切换为多模态模型或移除图片。",
                    400, "", false, false);
        }

        JSONObject payload = new JSONObject();
        payload.put("model", route.modelId);
        payload.put("max_tokens", Math.max(2048, route.maxTokens > 0 ? route.maxTokens : 4096));
        payload.put("temperature", 0.4);
        payload.put("stream", true);

        String injectedThinkingKey = fastMode ? applyThinkingParams(payload, route) : null;

        JSONArray messages = new JSONArray();
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", systemPrompt.trim());
            messages.put(sysMsg);
        }
        if (turns != null) {
            JSONObject prevUserObj = null;
            for (ChatTurn t : turns) {
                if (t == null) continue;
                boolean turnHasImg = t.image != null && t.image.bytes != null && t.image.bytes.length > 0;
                if (t.text.trim().isEmpty() && !turnHasImg) continue;
                if ("user".equals(t.role) && prevUserObj != null && !turnHasImg) {
                    // 合并相邻 user 消息（例如从 OCR 原文直达后追加具体问题），兼容 DeepSeek R1 等严格交替协议
                    Object prevContent = prevUserObj.opt("content");
                    if (prevContent instanceof String) {
                        prevUserObj.put("content", ((String) prevContent) + "\n\n" + t.text);
                        continue;
                    } else if (prevContent instanceof JSONArray) {
                        JSONArray arr = (JSONArray) prevContent;
                        boolean appended = false;
                        for (int k = arr.length() - 1; k >= 0; k--) {
                            JSONObject part = arr.optJSONObject(k);
                            if (part != null && "text".equals(part.optString("type"))) {
                                part.put("text", part.optString("text", "") + "\n\n" + t.text);
                                appended = true;
                                break;
                            }
                        }
                        if (!appended) {
                            JSONObject txtPart = new JSONObject();
                            txtPart.put("type", "text");
                            txtPart.put("text", t.text);
                            arr.put(txtPart);
                        }
                        continue;
                    }
                }
                JSONObject mObj = new JSONObject();
                mObj.put("role", t.role);
                if (turnHasImg && "user".equals(t.role)) {
                    JSONArray contentArr = new JSONArray();
                    JSONObject imgPart = new JSONObject();
                    imgPart.put("type", "image_url");
                    JSONObject imgUrlObj = new JSONObject();
                    String b64 = Base64.encodeToString(t.image.bytes, Base64.NO_WRAP);
                    imgUrlObj.put("url", "data:" + t.image.mimeType + ";base64," + b64);
                    imgPart.put("image_url", imgUrlObj);
                    contentArr.put(imgPart);

                    JSONObject txtPart = new JSONObject();
                    txtPart.put("type", "text");
                    txtPart.put("text", t.text.trim().isEmpty() ? "请帮我看看这张图" : t.text);
                    contentArr.put(txtPart);
                    mObj.put("content", contentArr);
                } else {
                    mObj.put("content", t.text);
                }
                messages.put(mObj);
                prevUserObj = "user".equals(t.role) ? mObj : null;
            }
        }
        payload.put("messages", messages);

        return executeWithSelfHealing(
                endpoint, route, apiKey, payload, injectedThinkingKey,
                activeConnRef, cancelCheck, true, callback, true, hasImage);
    }

    private static String executeWithSelfHealing(
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            JSONObject payload,
            String injectedThinkingKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            boolean retryTransientOnce,
            OcrRouter.StreamCallback callback,
            boolean streaming,
            boolean visionRequest) throws Exception {

        boolean retriedStripThinking = false;
        boolean retriedTransient503 = false;

        while (true) {
            long t0 = System.currentTimeMillis();
            try {
                String res = streaming
                        ? executeChatCompletionsStream(endpoint, route, apiKey, payload, activeConnRef, cancelCheck, callback)
                        : executeChatCompletionsRequest(endpoint, route, apiKey, payload, activeConnRef, cancelCheck);
                long latency = System.currentTimeMillis() - t0;
                if (visionRequest) {
                    ModelHealthTracker.recordVisionSuccess(route.routeKey, route.providerId, latency);
                } else {
                    ModelHealthTracker.recordSuccess(route.routeKey, route.providerId, latency);
                }
                return res;
            } catch (OcrRouter.ApiException ae) {
                if (cancelCheck != null && cancelCheck.isCancelled()) {
                    throw ae;
                }
                // 1. 400 INVALID_ARGUMENT / 思考参数不兼容：剥离该参数并永久记忆，立即自愈重试
                if (!retriedStripThinking
                        && injectedThinkingKey != null
                        && payload.has(injectedThinkingKey)
                        && OcrTextUtils.isThinkingParamRejectedError(ae.httpCode, ae.rawBody)) {
                    retriedStripThinking = true;
                    payload.remove(injectedThinkingKey);
                    ModelHealthTracker.markThinkingParamUnsupported(route.routeKey);
                    continue;
                }
                // 2. 503 高峰繁忙瞬时拥堵（如 Gemma 4 31B）：单次短退避重试
                if (retryTransientOnce
                        && !retriedTransient503
                        && OcrTextUtils.isTransientHighDemandError(ae.httpCode, ae.rawBody)) {
                    retriedTransient503 = true;
                    if (sleepCancellable(TRANSIENT_503_BACKOFF_MS, cancelCheck)) {
                        throw new OcrRouter.ApiException("已取消", 0, "", false, false);
                    }
                    continue;
                }
                // 3. 写入健康度熔断器
                ModelHealthTracker.recordFailure(
                        route.routeKey, route.providerId, ae.httpCode, ae.retryable, ae.authError, ae.rawBody);
                throw ae;
            }
        }
    }

    public static String callGlmOcrApi(
            EncodedImage image,
            String layoutUrl,
            OcrRouter.Route route,
            String apiKey,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck) throws Exception {

        String base64Image = Base64.encodeToString(image.bytes, Base64.NO_WRAP);
        JSONObject payload = new JSONObject();
        payload.put("model", "glm-ocr");
        payload.put("file", "data:" + image.mimeType + ";base64," + base64Image);

        HttpURLConnection conn = (HttpURLConnection) new URL(layoutUrl).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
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
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                boolean retryable = OcrTextUtils.isRetryableError(code, errBody);
                boolean authErr = (code == 401 || code == 403);
                ModelHealthTracker.recordFailure(route.routeKey, route.providerId, code, retryable, authErr, errBody);
                throw new OcrRouter.ApiException(
                        OcrTextUtils.formatFriendlyApiError(route.providerName, route.shortLabel, code, errBody),
                        code, errBody, retryable, authErr);
            }
            JSONObject resJson = new JSONObject(readStream(conn.getInputStream()));
            ModelHealthTracker.recordSuccess(route.routeKey, route.providerId);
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
            ModelHealthTracker.recordFailure(route.routeKey, route.providerId, 0, true, false, "timeout");
            throw new OcrRouter.ApiException("GLM-OCR 请求超时", 0, "timeout", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    private static String executeChatCompletionsRequest(
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            JSONObject payload,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck) throws Exception {

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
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
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                throw new OcrRouter.ApiException(
                        OcrTextUtils.formatFriendlyApiError(route.providerName, route.shortLabel, code, errBody),
                        code,
                        errBody,
                        OcrTextUtils.isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }
            String respBody = readStream(conn.getInputStream());
            JSONObject resJson = new JSONObject(respBody);
            if (resJson.has("error") && !resJson.isNull("error")) {
                String errStr = String.valueOf(resJson.opt("error"));
                throw new OcrRouter.ApiException(
                        route.providerName + "接口返回错误: " + errStr, 200, errStr, true, false);
            }
            JSONArray choices = resJson.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new OcrRouter.ApiException(route.providerName + "未返回 choices", 200, respBody, true, false);
            }
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) {
                throw new OcrRouter.ApiException(route.providerName + "未返回 message", 200, respBody, true, false);
            }
            String content = msg.isNull("content") ? "" : msg.optString("content", "").trim();
            if (content.isEmpty() && !msg.isNull("reasoning_content")) {
                content = msg.optString("reasoning_content", "").trim();
            }
            return content;
        } catch (SocketTimeoutException ste) {
            throw new OcrRouter.ApiException(route.providerName + " · " + route.shortLabel + " 请求超时", 0, "timeout", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    private static String executeChatCompletionsStream(
            String endpoint,
            OcrRouter.Route route,
            String apiKey,
            JSONObject payload,
            AtomicReference<HttpURLConnection> activeConnRef,
            OcrRouter.CancelCheck cancelCheck,
            OcrRouter.StreamCallback callback) throws Exception {

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        activeConnRef.set(conn);
        try {
            if (cancelCheck != null && cancelCheck.isCancelled()) {
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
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
                throw new OcrRouter.ApiException("已取消", 0, "", false, false);
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                String errBody = readStream(conn.getErrorStream());
                throw new OcrRouter.ApiException(
                        OcrTextUtils.formatFriendlyApiError(route.providerName, route.shortLabel, code, errBody),
                        code,
                        errBody,
                        OcrTextUtils.isRetryableError(code, errBody),
                        code == 401 || code == 403);
            }

            StringBuilder full = new StringBuilder();
            StringBuilder reasoning = new StringBuilder();
            StringBuilder fallbackBody = new StringBuilder();
            boolean sawSse = false;
            long lastNotifyAt = 0L;

            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (cancelCheck != null && cancelCheck.isCancelled()) {
                        throw new OcrRouter.ApiException("已取消", 0, "", false, false);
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
                                String errStr = String.valueOf(chunk.opt("error"));
                                throw new OcrRouter.ApiException(
                                        route.providerName + "接口返回错误: " + errStr, 200, errStr, true, false);
                            }
                            JSONArray choices = chunk.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject c0 = choices.getJSONObject(0);
                                JSONObject delta = c0.optJSONObject("delta");
                                String piece = "";
                                String reasoningPiece = "";
                                if (delta != null) {
                                    if (!delta.isNull("content")) {
                                        piece = delta.optString("content", "");
                                    }
                                    if (!delta.isNull("reasoning_content")) {
                                        reasoningPiece = delta.optString("reasoning_content", "");
                                    }
                                } else {
                                    JSONObject msg = c0.optJSONObject("message");
                                    if (msg != null) {
                                        if (!msg.isNull("content")) {
                                            piece = msg.optString("content", "");
                                        }
                                        if (!msg.isNull("reasoning_content")) {
                                            reasoningPiece = msg.optString("reasoning_content", "");
                                        }
                                    }
                                }
                                if (!piece.isEmpty()) {
                                    full.append(piece);
                                }
                                if (!reasoningPiece.isEmpty()) {
                                    reasoning.append(reasoningPiece);
                                }
                                if (!piece.isEmpty() || !reasoningPiece.isEmpty()) {
                                    long nowMs = System.currentTimeMillis();
                                    if (callback != null && (nowMs - lastNotifyAt >= 55L || (full.length() > 0 && full.length() < 40))) {
                                        String preview = OcrTextUtils.formatStreamingDisplay(full.toString(), reasoning.length());
                                        if (!preview.isEmpty()) {
                                            lastNotifyAt = nowMs;
                                            callback.onUpdate(preview);
                                        }
                                    }
                                }
                            }
                        } catch (OcrRouter.ApiException ae) {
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
                    String errStr = String.valueOf(resJson.opt("error"));
                    throw new OcrRouter.ApiException(
                            route.providerName + "接口返回错误: " + errStr, 200, errStr, true, false);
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

            String cleaned = OcrTextUtils.cleanExplainDisplay(full.toString()).trim();
            if (cleaned.isEmpty() && reasoning.length() > 0) {
                cleaned = OcrTextUtils.cleanExplainDisplay(reasoning.toString()).trim();
            }
            if (callback != null && !cleaned.isEmpty()) {
                callback.onUpdate(cleaned);
            }
            return cleaned;
        } catch (SocketTimeoutException ste) {
            throw new OcrRouter.ApiException(route.providerName + " · " + route.shortLabel + " 请求超时", 0, "timeout", true, false);
        } finally {
            activeConnRef.compareAndSet(conn, null);
            conn.disconnect();
        }
    }

    /** 拉取 OpenAI 兼容渠道的 /v1/models 模型 ID 列表（视觉/多模态推荐排前面）。 */
    public static List<String> fetchModelsList(String baseUrl, String apiKey) throws Exception {
        String endpoint = OcrTextUtils.normalizeModelsUrl(baseUrl);
        if (endpoint.isEmpty()) {
            throw new OcrRouter.ApiException("请先填写接口地址 (Base URL)", 0, "", false, false);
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
                throw new OcrRouter.ApiException(
                        "拉取模型失败(" + code + ")" + (brief.isEmpty() ? "" : ": " + brief),
                        code, errBody, false, code == 401 || code == 403);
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
                        rememberRemoteInfo(endpoint, id, item);
                    } else {
                        id = data.optString(i, "").trim();
                    }
                    if (stripGooglePrefix && id.startsWith("models/")) {
                        id = id.substring("models/".length());
                    }
                    if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
                }
            }
            Collections.sort(ids, (a, b) -> {
                boolean va = ModelPricing.isVision(endpoint, a);
                boolean vb = ModelPricing.isVision(endpoint, b);
                if (va != vb) return va ? -1 : 1;
                return a.compareToIgnoreCase(b);
            });
            return ids;
        } catch (SocketTimeoutException ste) {
            throw new OcrRouter.ApiException("拉取模型超时", 0, "timeout", true, false);
        } finally {
            conn.disconnect();
        }
    }

    /** 解析接口附带的价格 / 输入模态信息（OpenRouter 提供 pricing 与 architecture.input_modalities）。 */
    private static void rememberRemoteInfo(String endpoint, String id, JSONObject item) {
        Boolean free = null;
        JSONObject pricing = item.optJSONObject("pricing");
        if (pricing != null && pricing.has("prompt") && pricing.has("completion")) {
            try {
                double p = Double.parseDouble(pricing.optString("prompt", "x"));
                double c = Double.parseDouble(pricing.optString("completion", "x"));
                free = (p == 0d && c == 0d);
            } catch (NumberFormatException ignored) {
            }
        }
        Boolean vision = null;
        JSONObject arch = item.optJSONObject("architecture");
        JSONArray modal = arch == null ? null : arch.optJSONArray("input_modalities");
        if (modal != null) {
            vision = false;
            for (int k = 0; k < modal.length(); k++) {
                if ("image".equalsIgnoreCase(modal.optString(k))) vision = true;
            }
        }
        ModelPricing.remember(endpoint, id, free, vision);
    }

    /** 发送极简文本探针验证渠道与模型连通性（自动剥离不兼容的思考参数）。 */
    public static long probeModelChat(
            String endpoint,
            OcrRouter.Route probeRoute,
            String apiKey) throws Exception {

        long reqStart = System.currentTimeMillis();
        JSONObject payload = new JSONObject();
        payload.put("model", probeRoute.modelId);
        payload.put("max_tokens", ModelStore.PROVIDER_GOOGLE.equalsIgnoreCase(probeRoute.providerId) ? 16 : 8);
        payload.put("temperature", 0.0);
        String injectedThinkingKey = applyThinkingParams(payload, probeRoute);

        JSONArray messages = new JSONArray();
        JSONObject msg = new JSONObject();
        msg.put("role", "user");
        msg.put("content", "hi");
        messages.put(msg);
        payload.put("messages", messages);

        boolean strippedThinking = false;
        while (true) {
            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            try {
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(20000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                conn.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                long ms = System.currentTimeMillis() - reqStart;
                if (code == 200) {
                    readStream(conn.getInputStream());
                    ModelHealthTracker.recordSuccess(probeRoute.routeKey, probeRoute.providerId, ms);
                    return ms;
                }
                String errBody = readStream(conn.getErrorStream());
                if (!strippedThinking
                        && injectedThinkingKey != null
                        && payload.has(injectedThinkingKey)
                        && OcrTextUtils.isThinkingParamRejectedError(code, errBody)) {
                    strippedThinking = true;
                    payload.remove(injectedThinkingKey);
                    ModelHealthTracker.markThinkingParamUnsupported(probeRoute.routeKey);
                    continue;
                }
                throw new OcrRouter.ApiException(
                        OcrTextUtils.formatFriendlyApiError(probeRoute.providerName, probeRoute.modelId, code, errBody),
                        code,
                        errBody,
                        OcrTextUtils.isRetryableError(code, errBody),
                        code == 401 || code == 403);
            } catch (SocketTimeoutException ste) {
                throw new OcrRouter.ApiException(probeRoute.modelId + " 连接超时，请检查网络或接口地址", 0, "timeout", true, false);
            } finally {
                conn.disconnect();
            }
        }
    }

    /**
     * 单模型详细诊断探针（支持纯文本或带测试图验证识图能力）：
     * 直接返回真实 HTTP 状态码、耗时、回复预览与错误分类，并同步更新 ModelHealthTracker。
     */
    public static ProbeResult probeModelDetailed(
            String endpoint,
            OcrRouter.Route probeRoute,
            String apiKey,
            EncodedImage optionalVisionImage) {

        boolean testVision = optionalVisionImage != null
                && optionalVisionImage.bytes != null
                && optionalVisionImage.bytes.length > 0;
        long reqStart = System.currentTimeMillis();
        try {
            JSONObject payload = new JSONObject();
            payload.put("model", probeRoute.modelId);
            payload.put("max_tokens", ModelStore.PROVIDER_GOOGLE.equalsIgnoreCase(probeRoute.providerId) ? 32 : 24);
            payload.put("temperature", 0.0);
            String injectedThinkingKey = applyThinkingParams(payload, probeRoute);

            JSONArray messages = new JSONArray();
            JSONObject msg = new JSONObject();
            msg.put("role", "user");
            if (testVision) {
                JSONArray contentArr = new JSONArray();
                JSONObject imgPart = new JSONObject();
                imgPart.put("type", "image_url");
                JSONObject imgUrlObj = new JSONObject();
                String b64 = Base64.encodeToString(optionalVisionImage.bytes, Base64.NO_WRAP);
                imgUrlObj.put("url", "data:" + optionalVisionImage.mimeType + ";base64," + b64);
                imgPart.put("image_url", imgUrlObj);
                contentArr.put(imgPart);

                JSONObject txtPart = new JSONObject();
                txtPart.put("type", "text");
                txtPart.put("text", "请只回复图中的文字或回复OK");
                contentArr.put(txtPart);
                msg.put("content", contentArr);
            } else {
                msg.put("content", "请只回复OK");
            }
            messages.put(msg);
            payload.put("messages", messages);

            boolean strippedThinking = false;
            while (true) {
                HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
                try {
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(12000);
                    conn.setReadTimeout(25000);
                    conn.setUseCaches(false);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                    conn.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                    }
                    int code = conn.getResponseCode();
                    long ms = System.currentTimeMillis() - reqStart;
                    if (code == 200) {
                        String respBody = readStream(conn.getInputStream());
                        String preview = extractReplyPreview(respBody);
                        if (testVision) {
                            ModelHealthTracker.recordVisionSuccess(probeRoute.routeKey, probeRoute.providerId, ms);
                        } else {
                            ModelHealthTracker.recordSuccess(probeRoute.routeKey, probeRoute.providerId, ms);
                        }
                        String tip = testVision ? "识图与对话均正常" : "文本对话正常";
                        return new ProbeResult(true, 200, ms, "正常可用", tip, preview, "", testVision);
                    }
                    String errBody = readStream(conn.getErrorStream());
                    if (!strippedThinking
                            && injectedThinkingKey != null
                            && payload.has(injectedThinkingKey)
                            && OcrTextUtils.isThinkingParamRejectedError(code, errBody)) {
                        strippedThinking = true;
                        payload.remove(injectedThinkingKey);
                        ModelHealthTracker.markThinkingParamUnsupported(probeRoute.routeKey);
                        continue;
                    }
                    boolean retryable = OcrTextUtils.isRetryableError(code, errBody);
                    boolean authErr = (code == 401 || code == 403);
                    ModelHealthTracker.recordFailure(
                            probeRoute.routeKey, probeRoute.providerId, code, retryable, authErr, errBody);
                    String category = classifyProbeErrorCategory(code, errBody);
                    String friendly = OcrTextUtils.formatFriendlyApiError(
                            probeRoute.providerName, probeRoute.shortLabel, code, errBody);
                    String raw = errBody == null ? "" : errBody.trim().replaceAll("\\s+", " ");
                    if (raw.length() > 300) raw = raw.substring(0, 300) + "…";
                    return new ProbeResult(false, code, ms, category, friendly, "", raw, testVision);
                } finally {
                    conn.disconnect();
                }
            }
        } catch (SocketTimeoutException ste) {
            long ms = System.currentTimeMillis() - reqStart;
            ModelHealthTracker.recordFailure(probeRoute.routeKey, probeRoute.providerId, 0, true, false, "timeout");
            return new ProbeResult(false, 0, ms, "请求超时",
                    "连接超时，可能是服务端排队拥堵或当前网络受限", "", "SocketTimeoutException", testVision);
        } catch (Exception ex) {
            long ms = System.currentTimeMillis() - reqStart;
            String m = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            return new ProbeResult(false, 0, ms, "请求异常", m, "", m, testVision);
        }
    }

    private static String extractReplyPreview(String respBody) {
        if (respBody == null || respBody.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(respBody);
            JSONArray choices = obj.optJSONArray("choices");
            if (choices != null && choices.length() > 0) {
                JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                if (msg != null) {
                    String content = msg.isNull("content") ? "" : msg.optString("content", "").trim();
                    if (content.isEmpty() && !msg.isNull("reasoning_content")) {
                        content = msg.optString("reasoning_content", "").trim();
                    }
                    content = OcrTextUtils.cleanExplainDisplay(content).replaceAll("\\s+", " ").trim();
                    if (content.length() > 60) content = content.substring(0, 60) + "…";
                    return content;
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String classifyProbeErrorCategory(int code, String errBody) {
        if (code == 401 || code == 403) return "鉴权/权限失败";
        if (OcrTextUtils.isNoProviderError(errBody)) return "无推理服务 (no provider)";
        if (OcrTextUtils.isModelNotFoundError(code, errBody)) return "模型不存在或已下线";
        if (OcrTextUtils.isVisionUnsupportedError(code, errBody)) return "不支持图片输入";
        if (code == 429) return "限流/额度暂满 (429)";
        if (OcrTextUtils.isTransientHighDemandError(code, errBody)) return "高峰繁忙/拥堵";
        if (code == 400) return "请求参数不兼容 (400)";
        return "接口错误 (" + code + ")";
    }

    private static boolean sleepCancellable(long totalMs, OcrRouter.CancelCheck cancelCheck) {
        long end = System.currentTimeMillis() + totalMs;
        while (System.currentTimeMillis() < end) {
            if (cancelCheck != null && cancelCheck.isCancelled()) return true;
            try {
                Thread.sleep(Math.min(100L, Math.max(10L, end - System.currentTimeMillis())));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return true;
            }
        }
        return cancelCheck != null && cancelCheck.isCancelled();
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
