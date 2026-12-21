package com.shuatidazi.app.model;

import android.content.Context;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 声明式模型目录（从 assets/model_catalog.json 或远端 JSON 加载）：
 * 彻底取代 ModelStore 中层层叠加的 ensureMigratedV19~V25 硬编码迁移方法。
 */
public final class ModelCatalog {
    public static final String ASSET_PATH = "model_catalog.json";

    public static final String THINKING_NONE = "none";
    public static final String THINKING_ENABLE_FALSE = "enable_thinking_false";
    public static final String THINKING_REASONING_LOW = "reasoning_effort_low";
    public static final String THINKING_REASONING_NONE = "reasoning_effort_none";
    public static final String THINKING_ZHIPU_DISABLED = "zhipu_thinking_disabled";

    public final int catalogVersion;
    public final String remoteCatalogUrl;
    public final List<ModelStore.ProviderConfig> providers;
    public final List<ModelStore.ModelItem> models;
    public final Set<String> deprecatedRouteKeys;
    public final Map<String, String> routeReplacements;

    private static volatile ModelCatalog bundledCache;

    public ModelCatalog(
            int catalogVersion,
            String remoteCatalogUrl,
            List<ModelStore.ProviderConfig> providers,
            List<ModelStore.ModelItem> models,
            Set<String> deprecatedRouteKeys,
            Map<String, String> routeReplacements) {
        this.catalogVersion = catalogVersion;
        this.remoteCatalogUrl = remoteCatalogUrl == null ? "" : remoteCatalogUrl.trim();
        this.providers = providers;
        this.models = models;
        this.deprecatedRouteKeys = deprecatedRouteKeys;
        this.routeReplacements = routeReplacements;
    }

    public static final class SyncResult {
        public final List<ModelStore.ProviderConfig> providers;
        public final List<ModelStore.ModelItem> models;
        public final String selectedRoute;
        public final boolean changed;

        public SyncResult(
                List<ModelStore.ProviderConfig> providers,
                List<ModelStore.ModelItem> models,
                String selectedRoute,
                boolean changed) {
            this.providers = providers;
            this.models = models;
            this.selectedRoute = selectedRoute;
            this.changed = changed;
        }
    }

    /** 加载内置 assets/model_catalog.json（带内存缓存与兜底）。 */
    public static ModelCatalog loadBundled(Context ctx) {
        ModelCatalog cached = bundledCache;
        if (cached != null) return cached;
        if (ctx != null) {
            try (InputStream is = ctx.getApplicationContext().getAssets().open(ASSET_PATH)) {
                String raw = readUtf8(is);
                ModelCatalog parsed = parseJson(raw);
                if (!parsed.providers.isEmpty() && !parsed.models.isEmpty()) {
                    bundledCache = parsed;
                    return parsed;
                }
            } catch (Throwable ignored) {
            }
        }
        return buildFallbackCatalog();
    }

    /** 从远端 URL 拉取最新 model_catalog.json（零发版更新模型预设）。 */
    public static ModelCatalog fetchRemote(String url) throws Exception {
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("请先填写云端清单地址 (URL)");
        }
        String target = url.trim();
        if (!target.startsWith("http://") && !target.startsWith("https://")) {
            target = "https://" + target;
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(target).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new Exception("拉取云端清单失败 (HTTP " + code + ")");
            }
            String body = readUtf8(conn.getInputStream());
            ModelCatalog parsed = parseJson(body);
            if (parsed.models.isEmpty()) {
                throw new Exception("云端清单内容为空或格式无效");
            }
            return parsed;
        } finally {
            conn.disconnect();
        }
    }

    public static ModelCatalog parseJson(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        int version = root.optInt("catalogVersion", 1);
        String remoteUrl = root.optString("remoteCatalogUrl", "").trim();

        List<ModelStore.ProviderConfig> providers = new ArrayList<>();
        JSONArray pArr = root.optJSONArray("providers");
        if (pArr != null) {
            for (int i = 0; i < pArr.length(); i++) {
                JSONObject o = pArr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "").trim();
                if (id.isEmpty()) continue;
                providers.add(new ModelStore.ProviderConfig(
                        id,
                        o.optString("name", id),
                        o.optString("baseUrl", "").trim(),
                        "",
                        o.optString("colorHex", "#64748B").trim(),
                        o.optString("hint", "").trim(),
                        o.optString("defaultThinkingStyle", THINKING_NONE).trim()));
            }
        }

        List<ModelStore.ModelItem> models = new ArrayList<>();
        JSONArray mArr = root.optJSONArray("models");
        if (mArr != null) {
            for (int i = 0; i < mArr.length(); i++) {
                JSONObject o = mArr.optJSONObject(i);
                if (o == null) continue;
                String pid = o.optString("providerId", "").trim();
                String mid = o.optString("modelId", "").trim();
                if (pid.isEmpty() || mid.isEmpty()) continue;
                boolean disableThinking = o.optBoolean("disableThinking", false);
                String thinkingStyle = o.optString("thinkingStyle", "").trim();
                if (thinkingStyle.isEmpty()) {
                    thinkingStyle = inferThinkingStyle(pid, mid, disableThinking);
                }
                int maxTokens = o.optInt("maxTokens", inferMaxTokens(pid, mid));
                String capability = o.optString("capability", "").trim();
                models.add(new ModelStore.ModelItem(
                        pid,
                        mid,
                        o.optString("shortLabel", mid),
                        o.optString("note", ""),
                        o.optBoolean("dedicatedOcr", false),
                        disableThinking,
                        o.optBoolean("autoFallback", true),
                        o.optBoolean("paid", false),
                        thinkingStyle,
                        maxTokens,
                        o.optBoolean("probeCandidate", false),
                        capability));
            }
        }

        Set<String> deprecated = new HashSet<>();
        JSONArray depArr = root.optJSONArray("deprecatedRouteKeys");
        if (depArr != null) {
            for (int i = 0; i < depArr.length(); i++) {
                String rk = depArr.optString(i, "").trim().toLowerCase(Locale.ROOT);
                if (!rk.isEmpty()) deprecated.add(rk);
            }
        }

        Map<String, String> replacements = new HashMap<>();
        JSONObject repObj = root.optJSONObject("routeReplacements");
        if (repObj != null) {
            Iterator<String> it = repObj.keys();
            while (it.hasNext()) {
                String k = it.next();
                String v = repObj.optString(k, "").trim();
                if (k != null && !k.trim().isEmpty() && !v.isEmpty()) {
                    replacements.put(k.trim().toLowerCase(Locale.ROOT), v);
                }
            }
        }

        return new ModelCatalog(version, remoteUrl, providers, models, deprecated, replacements);
    }

    /**
     * 声明式幂等迁移：
     * - 保留用户已填写的 API Key、自定义 URL、渠道顺序、以及用户额外手动添加的模型；
     * - 移除 deprecatedRouteKeys 中的过时预设；
     * - 将已有预设模型的协议元数据（thinkingStyle / maxTokens / probeCandidate）升级为目录最新值；
     * - 补充目录新增的预设模型（按所属渠道聚簇插入）；
     * - 修正已失效的 selectedRoute。
     */
    public static SyncResult applyMigration(
            ModelCatalog catalog,
            List<ModelStore.ProviderConfig> currentProviders,
            List<ModelStore.ModelItem> currentModels,
            String selectedRoute) {

        boolean changed = false;

        // 1. 合并渠道（保留用户顺序、Key 与自定义 URL，补充缺失渠道与最新配色/提示文案）
        List<ModelStore.ProviderConfig> nextProviders = new ArrayList<>();
        if (currentProviders != null) {
            for (ModelStore.ProviderConfig p : currentProviders) {
                ModelStore.ProviderConfig cp = p.copy();
                ModelStore.ProviderConfig def = ModelStore.findProvider(catalog.providers, cp.id);
                if (def != null) {
                    if (cp.colorHex == null || cp.colorHex.isEmpty() || "#64748B".equals(cp.colorHex)) {
                        cp.colorHex = def.colorHex;
                    }
                    if (cp.hint == null || cp.hint.isEmpty()) {
                        cp.hint = def.hint;
                    }
                    if (cp.defaultThinkingStyle == null || cp.defaultThinkingStyle.isEmpty()) {
                        cp.defaultThinkingStyle = def.defaultThinkingStyle;
                    }
                }
                nextProviders.add(cp);
            }
        }
        for (ModelStore.ProviderConfig def : catalog.providers) {
            if (ModelStore.findProvider(nextProviders, def.id) == null) {
                nextProviders.add(def.copy());
                changed = true;
            }
        }

        // 2. 清理过时预设 + 升级已有模型的协议参数（如修复 Google reasoning_effort_none -> reasoning_effort_low）
        List<ModelStore.ModelItem> nextModels = new ArrayList<>();
        Set<String> presentKeys = new HashSet<>();
        if (currentModels != null) {
            for (ModelStore.ModelItem m : currentModels) {
                String rkLower = m.routeKey().toLowerCase(Locale.ROOT);
                if (catalog.deprecatedRouteKeys.contains(rkLower)) {
                    changed = true;
                    continue;
                }
                if (presentKeys.contains(rkLower)) {
                    changed = true;
                    continue;
                }
                ModelStore.ModelItem cp = m.copy();
                ModelStore.ModelItem def = ModelStore.findModelByRouteKey(catalog.models, cp.routeKey());
                if (def != null) {
                    if (!def.thinkingStyle.equals(cp.thinkingStyle)) {
                        cp.thinkingStyle = def.thinkingStyle;
                        changed = true;
                    }
                    if (cp.maxTokens <= 0 || cp.maxTokens != def.maxTokens) {
                        cp.maxTokens = def.maxTokens;
                        changed = true;
                    }
                    if (cp.probeCandidate != def.probeCandidate) {
                        cp.probeCandidate = def.probeCandidate;
                        changed = true;
                    }
                    if (cp.capability == null || cp.capability.isEmpty()) {
                        cp.capability = def.capability;
                        cp.dedicatedOcr = ModelStore.CAP_OCR.equals(cp.capability);
                        changed = true;
                    }
                } else {
                    String normalized = normalizeThinkingStyle(cp.providerId, cp.modelId, cp.disableThinking, cp.thinkingStyle);
                    if (!normalized.equals(cp.thinkingStyle)) {
                        cp.thinkingStyle = normalized;
                        changed = true;
                    }
                }
                nextModels.add(cp);
                presentKeys.add(rkLower);
            }
        }

        // 3. 补充目录中新增的预设模型（插入到同渠道最后一个模型之后）
        for (ModelStore.ModelItem def : catalog.models) {
            String rkLower = def.routeKey().toLowerCase(Locale.ROOT);
            if (presentKeys.contains(rkLower)) continue;
            int insertIdx = -1;
            for (int i = 0; i < nextModels.size(); i++) {
                if (def.providerId.equalsIgnoreCase(nextModels.get(i).providerId)) {
                    insertIdx = i + 1;
                }
            }
            if (insertIdx >= 0) {
                nextModels.add(insertIdx, def.copy());
            } else {
                nextModels.add(def.copy());
            }
            presentKeys.add(rkLower);
            changed = true;
        }

        // 4. 修正 selectedRoute
        String nextRoute = selectedRoute == null ? "" : selectedRoute.trim();
        if (nextRoute.isEmpty()) {
            nextRoute = OcrRouter.ROUTE_AUTO;
        } else if (!OcrRouter.ROUTE_AUTO.equals(nextRoute)) {
            String lowerSel = nextRoute.toLowerCase(Locale.ROOT);
            if (catalog.routeReplacements.containsKey(lowerSel)) {
                nextRoute = catalog.routeReplacements.get(lowerSel);
                changed = true;
            } else if (catalog.deprecatedRouteKeys.contains(lowerSel)) {
                nextRoute = OcrRouter.ROUTE_AUTO;
                changed = true;
            }
        }

        return new SyncResult(nextProviders, nextModels, nextRoute, changed);
    }

    /** 推断旧版数据或用户手填模型的安全思考参数模式（避免再向 Gemini 3/4 与 Gemma 4 发送无效的 reasoning_effort="none"）。 */
    public static String inferThinkingStyle(String providerId, String modelId, boolean disableThinking) {
        if (!disableThinking) return THINKING_NONE;
        String pid = providerId == null ? "" : providerId.trim().toLowerCase(Locale.ROOT);
        String mid = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
        if (ModelStore.PROVIDER_MODELSCOPE.equals(pid)) {
            return THINKING_ENABLE_FALSE;
        }
        if (ModelStore.PROVIDER_ZHIPU.equals(pid)) {
            return THINKING_ZHIPU_DISABLED;
        }
        if (ModelStore.PROVIDER_GOOGLE.equals(pid)) {
            if (mid.startsWith("gemma-3")) {
                return THINKING_NONE;
            }
            if (mid.startsWith("gemini-2.5")) {
                return THINKING_REASONING_NONE;
            }
            // Gemini 3.x / Gemini 4 / Gemma 4 均不支持 reasoning_effort="none"，使用 "low"
            return THINKING_REASONING_LOW;
        }
        return THINKING_NONE;
    }

    public static String normalizeThinkingStyle(String providerId, String modelId, boolean disableThinking, String existingStyle) {
        if (!disableThinking) return THINKING_NONE;
        String style = existingStyle == null ? "" : existingStyle.trim();
        String pid = providerId == null ? "" : providerId.trim().toLowerCase(Locale.ROOT);
        String mid = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
        // 自动修正历史遗留的对 Gemini 3/4 或 Gemma 4 错配的 reasoning_effort_none
        if (ModelStore.PROVIDER_GOOGLE.equals(pid)
                && THINKING_REASONING_NONE.equals(style)
                && !mid.startsWith("gemini-2.5")) {
            return THINKING_REASONING_LOW;
        }
        if (style.isEmpty() || THINKING_NONE.equals(style)) {
            return inferThinkingStyle(providerId, modelId, true);
        }
        return style;
    }

    public static int inferMaxTokens(String providerId, String modelId) {
        if (ModelStore.PROVIDER_ZHIPU.equalsIgnoreCase(providerId)
                && modelId != null
                && modelId.toLowerCase(Locale.ROOT).startsWith("glm-4v")) {
            return 1024;
        }
        return 4096;
    }

    /** 根据显式标签、dedicatedOcr 与模型 ID 归一化能力类型（multimodal / text / ocr）。 */
    public static String normalizeCapability(String providerId, String modelId, boolean dedicatedOcr, String explicitCap) {
        String exp = explicitCap == null ? "" : explicitCap.trim().toLowerCase(Locale.ROOT);
        if (ModelStore.CAP_OCR.equals(exp)) return ModelStore.CAP_OCR;
        if (ModelStore.CAP_TEXT.equals(exp)) return ModelStore.CAP_TEXT;
        if (ModelStore.CAP_MULTIMODAL.equals(exp)) return ModelStore.CAP_MULTIMODAL;
        if (dedicatedOcr) return ModelStore.CAP_OCR;
        return inferCapability("", modelId);
    }

    /** 推断新导入模型的能力类型（优先参考远程拉取时缓存的 input_modalities）。 */
    public static String inferCapability(String baseUrl, String modelId) {
        String low = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
        if (low.contains("ocr")) {
            return ModelStore.CAP_OCR;
        }
        if (ModelPricing.isVision(baseUrl, modelId)) {
            return ModelStore.CAP_MULTIMODAL;
        }
        return ModelStore.CAP_TEXT;
    }

    private static String readUtf8(InputStream is) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /** 极端情况下（如测试环境无 assets）的最小兜底目录。 */
    private static ModelCatalog buildFallbackCatalog() {
        List<ModelStore.ProviderConfig> provs = new ArrayList<>();
        provs.add(new ModelStore.ProviderConfig(ModelStore.PROVIDER_MODELSCOPE, "魔搭",
                ModelStore.DEFAULT_MODELSCOPE_BASE, "", "#2563EB", "modelscope.cn 免费（实名后可用）", THINKING_ENABLE_FALSE));
        provs.add(new ModelStore.ProviderConfig(ModelStore.PROVIDER_GOOGLE, "Google",
                ModelStore.DEFAULT_GOOGLE_BASE, "", "#16A34A", "aistudio.google.com 免费获取 Gemini API Key", THINKING_REASONING_LOW));
        provs.add(new ModelStore.ProviderConfig(ModelStore.PROVIDER_ZHIPU, "智谱",
                ModelStore.DEFAULT_ZHIPU_BASE, "", "#4F46E5", "open.bigmodel.cn 免费视觉模型", THINKING_ZHIPU_DISABLED));
        provs.add(new ModelStore.ProviderConfig(ModelStore.PROVIDER_CUSTOM, "自定义",
                "", "", "#64748B", "自定义 OpenAI 兼容接口（支持一键拉取模型列表）", THINKING_NONE));
        provs.add(new ModelStore.ProviderConfig(ModelStore.PROVIDER_SILICONFLOW, "硅基",
                ModelStore.DEFAULT_SILICONFLOW_BASE, "", "#0D9488", "cloud.siliconflow.cn 免费 OCR 模型", THINKING_NONE));

        List<ModelStore.ModelItem> mods = new ArrayList<>();
        mods.add(new ModelStore.ModelItem(ModelStore.PROVIDER_MODELSCOPE, "Qwen/Qwen4-35B-A3B",
                "Qwen4-35B", "主力首选·极速多模态", false, true, true, false, THINKING_ENABLE_FALSE, 4096, true));
        mods.add(new ModelStore.ModelItem(ModelStore.PROVIDER_GOOGLE, "gemini-3.5-flash-lite",
                "Gemini 3.5 Lite", "首选·免费高速视觉", false, true, true, false, THINKING_REASONING_LOW, 4096, true));
        mods.add(new ModelStore.ModelItem(ModelStore.PROVIDER_ZHIPU, "glm-4v-flash",
                "glm-4v-flash", "免费极速·高可用", false, false, true, false, THINKING_NONE, 1024, true));
        return new ModelCatalog(26, "", provs, mods, new HashSet<>(), new HashMap<>());
    }
}
