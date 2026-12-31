package com.shuatidazi.app.model;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 纯 java.net.ServerSocket 本地回环测试（不依赖 com.sun.net.httpserver，兼容 android.jar bootclasspath）。
 */
public class OcrClientLoopbackTest {
    private static final class ResponseSpec {
        final int status;
        final String contentType;
        final String body;

        ResponseSpec(int status, String contentType, String body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body;
        }
    }

    private interface RequestHandler {
        ResponseSpec handle(String method, String path, String body);
    }

    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private Thread acceptThread;
    private String baseUrl;
    private volatile RequestHandler handler;

    @Before
    public void setUp() throws IOException {
        ModelHealthTracker.clearAll();
        serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        baseUrl = "http://127.0.0.1:" + serverSocket.getLocalPort() + "/v1";
        running = true;
        acceptThread = new Thread(this::serveLoop, "ocr-loopback");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    @After
    public void tearDown() throws IOException {
        ModelHealthTracker.clearAll();
        running = false;
        if (serverSocket != null) {
            serverSocket.close();
        }
        if (acceptThread != null) {
            try {
                acceptThread.join(500L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void serveLoop() {
        while (running) {
            try (Socket sock = serverSocket.accept()) {
                sock.setSoTimeout(3000);
                handleSocket(sock);
            } catch (IOException ignored) {
                if (!running) break;
            }
        }
    }

    private void handleSocket(Socket sock) throws IOException {
        InputStream in = sock.getInputStream();
        ByteArrayOutputStream headerBuf = new ByteArrayOutputStream();
        int prev3 = 0, prev2 = 0, prev1 = 0, cur;
        while ((cur = in.read()) != -1) {
            headerBuf.write(cur);
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && cur == '\n') break;
            prev3 = prev2;
            prev2 = prev1;
            prev1 = cur;
        }
        String headerStr = headerBuf.toString(StandardCharsets.ISO_8859_1);
        String[] lines = headerStr.split("\r\n");
        if (lines.length == 0) return;
        String[] reqLine = lines[0].split(" ");
        if (reqLine.length < 2) return;
        String method = reqLine[0];
        String path = reqLine[1];

        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(colon + 1).trim());
            }
        }

        int contentLength = 0;
        String cl = headers.get("content-length");
        if (cl != null) {
            try { contentLength = Integer.parseInt(cl); } catch (NumberFormatException ignored) {}
        }
        byte[] bodyBytes = new byte[contentLength];
        int off = 0;
        while (off < contentLength) {
            int n = in.read(bodyBytes, off, contentLength - off);
            if (n <= 0) break;
            off += n;
        }
        String body = new String(bodyBytes, 0, off, StandardCharsets.UTF_8);

        ResponseSpec resp = handler != null
                ? handler.handle(method, path, body)
                : new ResponseSpec(404, "text/plain", "not found");
        byte[] respBytes = resp.body.getBytes(StandardCharsets.UTF_8);
        String reason = resp.status == 200 ? "OK" : (resp.status == 400 ? "Bad Request" : (resp.status == 503 ? "Service Unavailable" : "Error"));
        String respHeaders = "HTTP/1.1 " + resp.status + " " + reason + "\r\n"
                + "Content-Type: " + resp.contentType + "\r\n"
                + "Content-Length: " + respBytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        OutputStream out = sock.getOutputStream();
        out.write(respHeaders.getBytes(StandardCharsets.ISO_8859_1));
        out.write(respBytes);
        out.flush();
    }

    private static OcrRouter.Route makeRoute(String providerId, String modelId, String thinkingStyle, boolean disableThinking) {
        ModelStore.ProviderConfig prov = new ModelStore.ProviderConfig(
                providerId, "测试渠道", "http://127.0.0.1/v1", "sk-test", "#2563EB", "", thinkingStyle);
        ModelStore.ModelItem item = new ModelStore.ModelItem(
                providerId, modelId, modelId, "", false, disableThinking, true, false,
                thinkingStyle, 1024, true, ModelStore.CAP_MULTIMODAL);
        return new OcrRouter.Route(prov, item);
    }

    @Test
    public void testSseStreamingPreservesMarkdownAndLatexAndTracksReasoning() throws Exception {
        handler = (method, path, body) -> {
            assertEquals("POST", method);
            assertEquals("/v1/chat/completions", path);
            String sse = ""
                    + "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"思考中\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\"**答案**：\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\"$\\\\frac{3}{4}$\"}}]}\n\n"
                    + "data: [DONE]\n\n";
            return new ResponseSpec(200, "text/event-stream; charset=utf-8", sse);
        };

        OcrRouter.Route route = makeRoute("custom", "test-stream", ModelCatalog.THINKING_NONE, false);
        List<String> updates = new ArrayList<>();
        String out = OcrClient.callChatCompletionsExplainStream(
                "题目", PromptTemplates.EXPLAIN_MODE_GENERAL, PromptTemplates.EXPLAIN_ROLE_CIVIL,
                baseUrl + "/chat/completions", route, "sk-test",
                new AtomicReference<>(), () -> false, updates::add);

        assertEquals("**答案**：$\\frac{3}{4}$", out);
        assertFalse(updates.isEmpty());
        assertEquals("**答案**：$\\frac{3}{4}$", updates.get(updates.size() - 1));
    }

    @Test
    public void testThinkingParam400SelfHealingRetriesWithoutParam() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        AtomicReference<String> secondBody = new AtomicReference<>("");
        handler = (method, path, body) -> {
            int c = calls.incrementAndGet();
            if (c == 1) {
                assertTrue(body.contains("enable_thinking"));
                return new ResponseSpec(400, "application/json",
                        "{\"error\":{\"code\":400,\"message\":\"Unknown field: enable_thinking\"}}");
            }
            secondBody.set(body);
            return new ResponseSpec(200, "application/json",
                    "{\"choices\":[{\"message\":{\"content\":\"自愈成功\"}}]}");
        };

        OcrRouter.Route route = makeRoute("modelscope", "test-heal", ModelCatalog.THINKING_ENABLE_FALSE, true);
        EncodedImage img = new EncodedImage("image/png", new byte[]{1, 2, 3, 4});
        String res = OcrClient.callChatCompletionsOcr(
                img, baseUrl + "/chat/completions", route, "sk-test",
                new AtomicReference<>(), () -> false, false);

        assertEquals("自愈成功", res);
        assertEquals(2, calls.get());
        assertFalse(secondBody.get().contains("enable_thinking"));
        assertTrue(ModelHealthTracker.isThinkingParamUnsupported(route.routeKey));
    }

    @Test
    public void testTransient503BackoffRetriesOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger(0);
        handler = (method, path, body) -> {
            int c = calls.incrementAndGet();
            if (c == 1) {
                return new ResponseSpec(503, "application/json",
                        "{\"error\":{\"code\":503,\"message\":\"This model is currently experiencing high demand.\"}}");
            }
            return new ResponseSpec(200, "application/json",
                    "{\"choices\":[{\"message\":{\"content\":\"重试成功\"}}]}");
        };

        OcrRouter.Route route = makeRoute("google", "gemma-test", ModelCatalog.THINKING_NONE, false);
        EncodedImage img = new EncodedImage("image/jpeg", new byte[]{9, 8, 7});
        String res = OcrClient.callChatCompletionsOcr(
                img, baseUrl + "/chat/completions", route, "sk-test",
                new AtomicReference<>(), () -> false, true);

        assertEquals("重试成功", res);
        assertEquals(2, calls.get());
    }

    @Test
    public void testFetchModelsListParsesAndSortsVisionFirst() throws Exception {
        handler = (method, path, body) -> {
            assertEquals("GET", method);
            assertEquals("/v1/models", path);
            String json = "{\"data\":["
                    + "{\"id\":\"z-text-only\",\"architecture\":{\"input_modalities\":[\"text\"]}},"
                    + "{\"id\":\"a-vision-model\",\"architecture\":{\"input_modalities\":[\"text\",\"image\"]}}"
                    + "]}";
            return new ResponseSpec(200, "application/json", json);
        };

        List<String> ids = OcrClient.fetchModelsList(baseUrl, "sk-test");
        assertEquals(2, ids.size());
        assertEquals("a-vision-model", ids.get(0));
        assertEquals("z-text-only", ids.get(1));
    }
}
