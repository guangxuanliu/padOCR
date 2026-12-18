package com.shuatidazi.app.model;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型「免费 / 付费」标识：
 * 1. 优先使用接口返回的权威数据（目前仅 OpenRouter 的 /models 带 pricing 与 input_modalities）；
 * 2. 其次按 ID 后缀 `:free` 判断；
 * 3. 再次按渠道规则给出「提示性」判断（Groq / 魔搭 / Google / 智谱）；
 * 4. 其余返回 UNKNOWN，由用户自行确认。结果仅供参考，以官方计费为准。
 */
public final class ModelPricing {
    public static final int UNKNOWN = 0;
    public static final int FREE = 1;
    public static final int PAID = 2;

    private static final class Info {
        Boolean free;
        Boolean vision;
    }

    private static final Map<String, Info> REMOTE = new ConcurrentHashMap<>();

    private ModelPricing() {}

    private static String host(String url) {
        if (url == null) return "";
        String u = url.trim().toLowerCase(Locale.ROOT);
        int s = u.indexOf("://");
        if (s >= 0) u = u.substring(s + 3);
        int e = u.indexOf('/');
        return e >= 0 ? u.substring(0, e) : u;
    }

    private static String key(String url, String modelId) {
        return host(url) + "|" + (modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT));
    }

    /** 记录接口返回的权威信息（任一参数可为 null 表示接口未提供）。 */
    public static void remember(String url, String modelId, Boolean free, Boolean vision) {
        if (modelId == null || modelId.isEmpty()) return;
        if (free == null && vision == null) return;
        Info i = new Info();
        i.free = free;
        i.vision = vision;
        REMOTE.put(key(url, modelId), i);
    }

    public static boolean isVision(String url, String modelId) {
        Info i = REMOTE.get(key(url, modelId));
        if (i != null && i.vision != null) return i.vision;
        return OcrTextUtils.isLikelyVisionModelId(modelId);
    }

    public static int classify(String baseUrl, String modelId) {
        if (modelId == null) return UNKNOWN;
        String id = modelId.trim().toLowerCase(Locale.ROOT);
        Info i = REMOTE.get(key(baseUrl, modelId));
        if (i != null && i.free != null) return i.free ? FREE : PAID;
        if (id.endsWith(":free")) return FREE;

        String h = host(baseUrl);
        if (h.contains("groq.com")) return FREE; // 免费层（有速率限制）
        if (h.contains("modelscope.cn")) return FREE; // 每日免费额度
        if (h.contains("generativelanguage.googleapis.com")) {
            // Gemma 与 Flash 系列有免费层；Pro 系列通常无免费层
            // Pro 系列免费政策常变，不武断标「付费」，交由用户到官网确认
            return (id.contains("gemma") || id.contains("flash")) ? FREE : UNKNOWN;
        }
        if (h.contains("bigmodel.cn")) {
            return (id.contains("flash") && !id.contains("flashx")) ? FREE : PAID;
        }
        return UNKNOWN;
    }

    /**
     * 各渠道「免费模型」官方页面。仅收录能确定的链接；没有可靠链接的渠道返回 null（界面不显示）。
     */
    public static String freeListUrl(String baseUrl) {
        String h = host(baseUrl);
        if (h.contains("modelscope.cn")) {
            return "https://modelscope.cn/models?filter=inference_type&page=1&tabKey=task&tasks=image-text-to-text&type=multi-modal";
        }
        if (h.contains("openrouter.ai")) return "https://openrouter.ai/models?max_price=0";
        if (h.contains("bigmodel.cn")) return "https://open.bigmodel.cn/pricing";
        if (h.contains("generativelanguage.googleapis.com")) return "https://ai.google.dev/gemini-api/docs/pricing";
        if (h.contains("groq.com")) return "https://console.groq.com/docs/rate-limits";
        return null;
    }

    public static String label(int cls) {
        if (cls == FREE) return "免费";
        if (cls == PAID) return "付费";
        return "未知";
    }
}
