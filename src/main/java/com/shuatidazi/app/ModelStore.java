package com.shuatidazi.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.shuatidazi.app.core.AppPrefs;
import com.shuatidazi.app.model.ModelCatalog;
import com.shuatidazi.app.model.ModelHealthTracker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 渠道与模型持久化存储（由 assets/model_catalog.json 声明式目录驱动，支持远端清单热更新）。
 */
public class ModelStore {
    public static final String PROVIDER_MODELSCOPE = "modelscope";
    public static final String PROVIDER_GOOGLE = "google";
    public static final String PROVIDER_SILICONFLOW = "siliconflow";
    public static final String PROVIDER_ZHIPU = "zhipu";
    public static final String PROVIDER_GROQ = "groq";
    public static final String PROVIDER_OPENROUTER = "openrouter";
    public static final String PROVIDER_CUSTOM = "custom";

    /** 模型能力分类：多模态（识图+对话）、纯文本（仅对话）、专用 OCR（仅识图）。 */
    public static final String CAP_MULTIMODAL = "multimodal";
    public static final String CAP_TEXT = "text";
    public static final String CAP_OCR = "ocr";

    public static final String DEFAULT_MODELSCOPE_BASE = "https://api-inference.modelscope.cn/v1";
    public static final String DEFAULT_GOOGLE_BASE = "https://generativelanguage.googleapis.com/v1beta/openai";
    public static final String DEFAULT_SILICONFLOW_BASE = "https://api.siliconflow.cn/v1";
    public static final String DEFAULT_ZHIPU_BASE = "https://open.bigmodel.cn/api/paas/v4/chat/completions";
    public static final String DEFAULT_GROQ_BASE = "https://api.groq.com/openai/v1";
    public static final String DEFAULT_OPENROUTER_BASE = "https://openrouter.ai/api/v1";

    private static final String KEY_PROVIDERS_JSON = "ocr_providers_v1";
    private static final String KEY_MODELS_JSON = "ocr_models_v1";
    public static final String KEY_CATALOG_VERSION = "ocr_catalog_version_v1";
    private static final String KEY_REMOTE_CATALOG_URL = "ocr_remote_catalog_url_v1";

    public static class ProviderConfig {
        public String id;
        public String name;
        public String baseUrl;
        public String apiKey;
        public String colorHex;
        public String hint;
        public String defaultThinkingStyle;

        public ProviderConfig(String id, String name, String baseUrl, String apiKey) {
            this(id, name, baseUrl, apiKey, getProviderColorHex(id), getProviderHint(id),
                    ModelCatalog.inferThinkingStyle(id, "", true));
        }

        public ProviderConfig(String id, String name, String baseUrl, String apiKey,
                              String colorHex, String hint, String defaultThinkingStyle) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.baseUrl = baseUrl == null ? "" : baseUrl;
            this.apiKey = apiKey == null ? "" : apiKey;
            this.colorHex = (colorHex == null || colorHex.trim().isEmpty()) ? getProviderColorHex(this.id) : colorHex.trim();
            this.hint = (hint == null || hint.trim().isEmpty()) ? getProviderHint(this.id) : hint.trim();
            this.defaultThinkingStyle = (defaultThinkingStyle == null || defaultThinkingStyle.trim().isEmpty())
                    ? ModelCatalog.THINKING_NONE : defaultThinkingStyle.trim();
        }

        public ProviderConfig copy() {
            return new ProviderConfig(id, name, baseUrl, apiKey, colorHex, hint, defaultThinkingStyle);
        }
    }

    public static class ModelItem {
        public String providerId;
        public String modelId;
        public String shortLabel;
        public String note;
        public boolean dedicatedOcr;
        public String capability;
        public boolean disableThinking;
        public boolean autoFallback;
        public boolean paid;
        public String thinkingStyle;
        public int maxTokens;
        public boolean probeCandidate;

        public ModelItem(String providerId, String modelId, String shortLabel, String note,
                         boolean dedicatedOcr, boolean disableThinking, boolean autoFallback, boolean paid) {
            this(providerId, modelId, shortLabel, note, dedicatedOcr, disableThinking, autoFallback, paid,
                    ModelCatalog.inferThinkingStyle(providerId, modelId, disableThinking),
                    ModelCatalog.inferMaxTokens(providerId, modelId),
                    false,
                    null);
        }

        public ModelItem(String providerId, String modelId, String shortLabel, String note,
                         boolean dedicatedOcr, boolean disableThinking, boolean autoFallback, boolean paid,
                         String thinkingStyle, int maxTokens, boolean probeCandidate) {
            this(providerId, modelId, shortLabel, note, dedicatedOcr, disableThinking, autoFallback, paid,
                    thinkingStyle, maxTokens, probeCandidate, null);
        }

        public ModelItem(String providerId, String modelId, String shortLabel, String note,
                         boolean dedicatedOcr, boolean disableThinking, boolean autoFallback, boolean paid,
                         String thinkingStyle, int maxTokens, boolean probeCandidate, String capability) {
            this.providerId = providerId == null ? "" : providerId;
            this.modelId = modelId == null ? "" : modelId;
            this.shortLabel = (shortLabel == null || shortLabel.trim().isEmpty()) ? this.modelId : shortLabel.trim();
            this.note = note == null ? "" : note;
            this.capability = ModelCatalog.normalizeCapability(this.providerId, this.modelId, dedicatedOcr, capability);
            this.dedicatedOcr = CAP_OCR.equals(this.capability);
            this.disableThinking = disableThinking;
            this.autoFallback = autoFallback;
            this.paid = paid;
            this.thinkingStyle = ModelCatalog.normalizeThinkingStyle(
                    this.providerId, this.modelId, disableThinking, thinkingStyle);
            this.maxTokens = maxTokens > 0 ? maxTokens : ModelCatalog.inferMaxTokens(this.providerId, this.modelId);
            this.probeCandidate = probeCandidate;
        }

        public boolean supportsVision() {
            return CAP_MULTIMODAL.equals(capability) || CAP_OCR.equals(capability);
        }

        public boolean supportsChat() {
            return CAP_MULTIMODAL.equals(capability) || CAP_TEXT.equals(capability);
        }

        public String capabilityLabel() {
            return getCapabilityLabel(capability);
        }

        public String routeKey() {
            return providerId + ":" + modelId;
        }

        public ModelItem copy() {
            return new ModelItem(providerId, modelId, shortLabel, note,
                    dedicatedOcr, disableThinking, autoFallback, paid,
                    thinkingStyle, maxTokens, probeCandidate, capability);
        }
    }

    public static String getCapabilityLabel(String cap) {
        if (CAP_TEXT.equals(cap)) return "纯文本";
        if (CAP_OCR.equals(cap)) return "专用OCR";
        return "多模态";
    }

    public static List<ProviderConfig> getDefaultProviders() {
        return getDefaultProviders(null);
    }

    public static List<ProviderConfig> getDefaultProviders(Context ctx) {
        List<ProviderConfig> copy = new ArrayList<>();
        for (ProviderConfig p : ModelCatalog.loadBundled(ctx).providers) {
            copy.add(p.copy());
        }
        return copy;
    }

    public static List<ModelItem> getDefaultModels() {
        return getDefaultModels(null);
    }

    public static List<ModelItem> getDefaultModels(Context ctx) {
        List<ModelItem> copy = new ArrayList<>();
        for (ModelItem m : ModelCatalog.loadBundled(ctx).models) {
            copy.add(m.copy());
        }
        return copy;
    }

    public static int getCatalogVersion(Context ctx) {
        return AppPrefs.get(ctx).getInt(KEY_CATALOG_VERSION, 0);
    }

    public static void setCatalogVersion(Context ctx, int version) {
        AppPrefs.get(ctx).edit().putInt(KEY_CATALOG_VERSION, version).apply();
    }

    public static String getRemoteCatalogUrl(Context ctx) {
        String saved = AppPrefs.get(ctx).getString(KEY_REMOTE_CATALOG_URL, "").trim();
        if (!saved.isEmpty()) return saved;
        return ModelCatalog.loadBundled(ctx).remoteCatalogUrl;
    }

    public static void saveRemoteCatalogUrl(Context ctx, String url) {
        AppPrefs.get(ctx).edit()
                .putString(KEY_REMOTE_CATALOG_URL, url == null ? "" : url.trim())
                .apply();
        LocalDataStore.saveAsync(ctx);
    }

    public static List<ProviderConfig> loadProviders(Context ctx) {
        ensureCatalogSynced(ctx);
        return loadProvidersRaw(ctx);
    }

    public static List<ModelItem> loadModels(Context ctx) {
        ensureCatalogSynced(ctx);
        return loadModelsRaw(ctx);
    }

    /** 声明式目录自动同步（按 catalogVersion 幂等执行，替代 V19~V25 六个硬编码迁移函数）。 */
    public static synchronized void ensureCatalogSynced(Context ctx) {
        if (ctx == null) return;
        ModelCatalog bundled = ModelCatalog.loadBundled(ctx);
        SharedPreferences sp = AppPrefs.get(ctx);
        int appliedVersion = sp.getInt(KEY_CATALOG_VERSION, 0);
        if (appliedVersion >= bundled.catalogVersion && sp.contains(KEY_MODELS_JSON) && sp.contains(KEY_PROVIDERS_JSON)) {
            return;
        }
        applyCatalogInternal(ctx, bundled, false);
    }

    /** 手动或远端拉取新目录后触发同步（保留用户 Key、自定义模型与顺序）。 */
    public static synchronized boolean syncWithCatalog(Context ctx, ModelCatalog catalog, boolean resetToDefaultOrder) {
        if (ctx == null || catalog == null) return false;
        return applyCatalogInternal(ctx, catalog, resetToDefaultOrder);
    }

    private static boolean applyCatalogInternal(Context ctx, ModelCatalog catalog, boolean resetToDefaultOrder) {
        SharedPreferences sp = AppPrefs.get(ctx);
        List<ProviderConfig> curProviders = loadProvidersRaw(ctx);
        List<ModelItem> curModels = loadModelsRaw(ctx);
        String curSelected = sp.getString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO);

        ModelCatalog.SyncResult res = ModelCatalog.applyMigration(catalog, curProviders, curModels, curSelected);
        if (resetToDefaultOrder) {
            sortModelsByProviderOrder(res.models, res.providers);
        }

        saveProvidersNoBackup(ctx, res.providers);
        saveModelsNoBackup(ctx, res.models);
        sp.edit()
                .putString(OcrRouter.KEY_SELECTED_ROUTE, res.selectedRoute)
                .putInt(KEY_CATALOG_VERSION, catalog.catalogVersion)
                .apply();
        LocalDataStore.saveAsync(ctx);
        return res.changed;
    }

    private static List<ProviderConfig> loadProvidersRaw(Context ctx) {
        SharedPreferences sp = AppPrefs.get(ctx);
        List<ProviderConfig> result = new ArrayList<>();
        String json = sp.getString(KEY_PROVIDERS_JSON, "");
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String id = obj.optString("id", "").trim();
                    if (id.isEmpty() || findProvider(result, id) != null) continue;
                    String name = obj.optString("name", getDefaultProviderName(id));
                    String baseUrl = obj.optString("baseUrl", getDefaultBaseUrl(id)).trim();
                    String apiKey = obj.optString("apiKey", "").trim();
                    String colorHex = obj.optString("colorHex", getProviderColorHex(id));
                    String hint = obj.optString("hint", getProviderHint(id));
                    String defThink = obj.optString("defaultThinkingStyle", ModelCatalog.inferThinkingStyle(id, "", true));
                    result.add(new ProviderConfig(id, name, baseUrl, apiKey, colorHex, hint, defThink));
                }
            } catch (Exception ignored) {
            }
        }

        for (ProviderConfig def : getDefaultProviders(ctx)) {
            if (findProvider(result, def.id) == null) {
                result.add(def);
            }
        }

        // 兼容迁移旧版单字段存储的 Key
        migrateProviderKey(result, PROVIDER_MODELSCOPE, sp.getString(OcrRouter.KEY_MODELSCOPE_KEY, ""));
        migrateProviderKey(result, PROVIDER_GOOGLE, sp.getString(OcrRouter.KEY_GOOGLE_KEY, ""));
        migrateProviderKey(result, PROVIDER_SILICONFLOW, sp.getString(OcrRouter.KEY_SILICONFLOW_KEY, ""));
        String zpKey = sp.getString(OcrRouter.KEY_ZHIPU_KEY, "").trim();
        if (zpKey.isEmpty()) zpKey = sp.getString(OcrRouter.LEGACY_KEY_API_KEY, "").trim();
        migrateProviderKey(result, PROVIDER_ZHIPU, zpKey);

        ProviderConfig custom = findProvider(result, PROVIDER_CUSTOM);
        if (custom != null) {
            if (custom.baseUrl.isEmpty()) {
                String cUrl = sp.getString(OcrRouter.KEY_CUSTOM_URL, "").trim();
                if (cUrl.isEmpty()) {
                    String lUrl = sp.getString(OcrRouter.LEGACY_KEY_URL, "").trim();
                    if (!lUrl.isEmpty() && !lUrl.contains("bigmodel.cn")) cUrl = lUrl;
                }
                custom.baseUrl = cUrl;
            }
            if (custom.apiKey.isEmpty()) {
                String cKey = sp.getString(OcrRouter.KEY_CUSTOM_KEY, "").trim();
                if (cKey.isEmpty()) {
                    String lUrl = sp.getString(OcrRouter.LEGACY_KEY_URL, "").trim();
                    if (!lUrl.isEmpty() && !lUrl.contains("bigmodel.cn")) {
                        cKey = sp.getString(OcrRouter.LEGACY_KEY_API_KEY, "").trim();
                    }
                }
                custom.apiKey = cKey;
            }
        }

        if (!sp.contains(KEY_PROVIDERS_JSON)) {
            saveProvidersNoBackup(ctx, result);
        }
        return result;
    }

    private static void migrateProviderKey(List<ProviderConfig> list, String providerId, String legacyVal) {
        if (legacyVal == null || legacyVal.trim().isEmpty()) return;
        ProviderConfig p = findProvider(list, providerId);
        if (p != null && p.apiKey.isEmpty()) {
            p.apiKey = legacyVal.trim();
        }
    }

    public static void saveProviders(Context ctx, List<ProviderConfig> list) {
        saveProvidersNoBackup(ctx, list);
        if (list != null) {
            for (ProviderConfig p : list) {
                ModelHealthTracker.clearProviderHealth(p.id);
            }
        }
        LocalDataStore.saveAsync(ctx);
    }

    private static void saveProvidersNoBackup(Context ctx, List<ProviderConfig> list) {
        JSONArray arr = new JSONArray();
        SharedPreferences.Editor ed = AppPrefs.get(ctx).edit();
        for (ProviderConfig p : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("id", p.id);
                obj.put("name", p.name);
                obj.put("baseUrl", p.baseUrl == null ? "" : p.baseUrl.trim());
                obj.put("apiKey", p.apiKey == null ? "" : p.apiKey.trim());
                obj.put("colorHex", p.colorHex == null ? "" : p.colorHex.trim());
                obj.put("hint", p.hint == null ? "" : p.hint.trim());
                obj.put("defaultThinkingStyle", p.defaultThinkingStyle == null ? "" : p.defaultThinkingStyle.trim());
                arr.put(obj);
            } catch (Exception ignored) {
            }
            if (PROVIDER_MODELSCOPE.equals(p.id)) {
                ed.putString(OcrRouter.KEY_MODELSCOPE_KEY, p.apiKey == null ? "" : p.apiKey.trim());
            } else if (PROVIDER_GOOGLE.equals(p.id)) {
                ed.putString(OcrRouter.KEY_GOOGLE_KEY, p.apiKey == null ? "" : p.apiKey.trim());
            } else if (PROVIDER_SILICONFLOW.equals(p.id)) {
                ed.putString(OcrRouter.KEY_SILICONFLOW_KEY, p.apiKey == null ? "" : p.apiKey.trim());
            } else if (PROVIDER_ZHIPU.equals(p.id)) {
                String zk = p.apiKey == null ? "" : p.apiKey.trim();
                ed.putString(OcrRouter.KEY_ZHIPU_KEY, zk);
                ed.putString(OcrRouter.LEGACY_KEY_API_KEY, zk);
            } else if (PROVIDER_CUSTOM.equals(p.id)) {
                ed.putString(OcrRouter.KEY_CUSTOM_URL, p.baseUrl == null ? "" : p.baseUrl.trim());
                ed.putString(OcrRouter.KEY_CUSTOM_KEY, p.apiKey == null ? "" : p.apiKey.trim());
            }
        }
        ed.putString(KEY_PROVIDERS_JSON, arr.toString()).apply();
    }

    private static List<ModelItem> loadModelsRaw(Context ctx) {
        SharedPreferences sp = AppPrefs.get(ctx);
        if (!sp.contains(KEY_MODELS_JSON)) {
            List<ModelItem> defaults = getDefaultModels(ctx);
            String customModel = sp.getString(OcrRouter.KEY_CUSTOM_MODEL, "").trim();
            if (!customModel.isEmpty()) {
                defaults.add(new ModelItem(PROVIDER_CUSTOM, customModel, customModel,
                        "自定义模型", false, false, true, false));
            }
            saveModelsNoBackup(ctx, defaults);
            return defaults;
        }

        List<ModelItem> result = new ArrayList<>();
        String json = sp.getString(KEY_MODELS_JSON, "[]");
        if (json != null && !json.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String pid = obj.optString("providerId", "").trim();
                    String mid = obj.optString("modelId", "").trim();
                    if (pid.isEmpty() || mid.isEmpty()) continue;
                    String shortLabel = obj.optString("shortLabel", mid);
                    String note = obj.optString("note", "");
                    boolean dedicatedOcr = obj.optBoolean("dedicatedOcr", false);
                    boolean disableThinking = obj.optBoolean("disableThinking", false);
                    boolean autoFallback = obj.optBoolean("autoFallback", true);
                    boolean paid = obj.optBoolean("paid", false);
                    String thinkingStyle = obj.optString("thinkingStyle", "");
                    int maxTokens = obj.optInt("maxTokens", 0);
                    boolean probeCandidate = obj.optBoolean("probeCandidate", false);
                    String capability = obj.optString("capability", "");
                    result.add(new ModelItem(pid, mid, shortLabel, note,
                            dedicatedOcr, disableThinking, autoFallback, paid,
                            thinkingStyle, maxTokens, probeCandidate, capability));
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    public static void saveModels(Context ctx, List<ModelItem> list) {
        saveModelsNoBackup(ctx, list);
        LocalDataStore.saveAsync(ctx);
    }

    private static void saveModelsNoBackup(Context ctx, List<ModelItem> list) {
        JSONArray arr = new JSONArray();
        for (ModelItem m : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("providerId", m.providerId);
                obj.put("modelId", m.modelId);
                obj.put("shortLabel", m.shortLabel);
                obj.put("note", m.note == null ? "" : m.note);
                obj.put("dedicatedOcr", m.dedicatedOcr);
                obj.put("capability", m.capability == null ? CAP_MULTIMODAL : m.capability);
                obj.put("disableThinking", m.disableThinking);
                obj.put("autoFallback", m.autoFallback);
                obj.put("paid", m.paid);
                obj.put("thinkingStyle", m.thinkingStyle == null ? ModelCatalog.THINKING_NONE : m.thinkingStyle);
                obj.put("maxTokens", m.maxTokens);
                obj.put("probeCandidate", m.probeCandidate);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        AppPrefs.get(ctx)
                .edit()
                .putString(KEY_MODELS_JSON, arr.toString())
                .apply();
    }

    public static void sortModelsByProviderOrder(List<ModelItem> models, List<ProviderConfig> providers) {
        List<ModelItem> sorted = new ArrayList<>();
        for (ProviderConfig p : providers) {
            for (ModelItem m : models) {
                if (p.id.equals(m.providerId)) {
                    sorted.add(m);
                }
            }
        }
        for (ModelItem m : models) {
            if (!sorted.contains(m)) {
                sorted.add(m);
            }
        }
        models.clear();
        models.addAll(sorted);
    }

    public static ProviderConfig findProvider(List<ProviderConfig> providers, String id) {
        if (providers == null || id == null) return null;
        for (ProviderConfig p : providers) {
            if (id.equalsIgnoreCase(p.id)) return p;
        }
        return null;
    }

    public static ModelItem findModelByRouteKey(List<ModelItem> models, String routeKey) {
        if (models == null || routeKey == null) return null;
        for (ModelItem m : models) {
            if (m.routeKey().equalsIgnoreCase(routeKey)) return m;
        }
        return null;
    }

    public static String getDefaultProviderName(String id) {
        if (PROVIDER_MODELSCOPE.equals(id)) return "魔搭";
        if (PROVIDER_GOOGLE.equals(id)) return "Google";
        if (PROVIDER_SILICONFLOW.equals(id)) return "硅基";
        if (PROVIDER_ZHIPU.equals(id)) return "智谱";
        if (PROVIDER_GROQ.equals(id)) return "Groq";
        if (PROVIDER_OPENROUTER.equals(id)) return "OpenRouter";
        if (PROVIDER_CUSTOM.equals(id)) return "自定义";
        return id;
    }

    public static String getDefaultBaseUrl(String id) {
        if (PROVIDER_MODELSCOPE.equals(id)) return DEFAULT_MODELSCOPE_BASE;
        if (PROVIDER_GOOGLE.equals(id)) return DEFAULT_GOOGLE_BASE;
        if (PROVIDER_SILICONFLOW.equals(id)) return DEFAULT_SILICONFLOW_BASE;
        if (PROVIDER_ZHIPU.equals(id)) return DEFAULT_ZHIPU_BASE;
        if (PROVIDER_GROQ.equals(id)) return DEFAULT_GROQ_BASE;
        if (PROVIDER_OPENROUTER.equals(id)) return DEFAULT_OPENROUTER_BASE;
        return "";
    }

    public static String getProviderColorHex(String id) {
        if (PROVIDER_MODELSCOPE.equals(id)) return "#2563EB";
        if (PROVIDER_GOOGLE.equals(id)) return "#16A34A";
        if (PROVIDER_SILICONFLOW.equals(id)) return "#0D9488";
        if (PROVIDER_ZHIPU.equals(id)) return "#4F46E5";
        if (PROVIDER_GROQ.equals(id)) return "#EA580C";
        if (PROVIDER_OPENROUTER.equals(id)) return "#7C3AED";
        return "#64748B";
    }

    public static String getProviderHint(String id) {
        if (PROVIDER_MODELSCOPE.equals(id)) return "modelscope.cn 免费（实名后可用）";
        if (PROVIDER_GOOGLE.equals(id)) return "aistudio.google.com 免费获取 Gemini API Key";
        if (PROVIDER_SILICONFLOW.equals(id)) return "cloud.siliconflow.cn 免费 OCR 模型";
        if (PROVIDER_ZHIPU.equals(id)) return "open.bigmodel.cn 免费视觉模型";
        if (PROVIDER_GROQ.equals(id)) return "console.groq.com 免费层（有速率限制）";
        if (PROVIDER_OPENROUTER.equals(id)) return "openrouter.ai · 模型名带 :free 为免费";
        return "自定义 OpenAI 兼容接口（支持一键拉取模型列表）";
    }
}
