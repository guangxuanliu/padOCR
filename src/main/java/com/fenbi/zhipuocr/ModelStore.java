package com.fenbi.zhipuocr;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class ModelStore {
    public static final String PROVIDER_MODELSCOPE = "modelscope";
    public static final String PROVIDER_SILICONFLOW = "siliconflow";
    public static final String PROVIDER_ZHIPU = "zhipu";
    public static final String PROVIDER_CUSTOM = "custom";

    public static final String DEFAULT_MODELSCOPE_BASE = "https://api-inference.modelscope.cn/v1";
    public static final String DEFAULT_SILICONFLOW_BASE = "https://api.siliconflow.cn/v1";
    public static final String DEFAULT_ZHIPU_BASE = "https://open.bigmodel.cn/api/paas/v4/chat/completions";

    private static final String KEY_PROVIDERS_JSON = "ocr_providers_v1";
    private static final String KEY_MODELS_JSON = "ocr_models_v1";
    private static final String KEY_MIGRATED_V19 = "migrated_model_preset_v19";
    private static final String KEY_MIGRATED_V20 = "migrated_model_preset_v20";

    public static class ProviderConfig {
        public String id;
        public String name;
        public String baseUrl;
        public String apiKey;

        public ProviderConfig(String id, String name, String baseUrl, String apiKey) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.baseUrl = baseUrl == null ? "" : baseUrl;
            this.apiKey = apiKey == null ? "" : apiKey;
        }

        public ProviderConfig copy() {
            return new ProviderConfig(id, name, baseUrl, apiKey);
        }
    }

    public static class ModelItem {
        public String providerId;
        public String modelId;
        public String shortLabel;
        public String note;
        public boolean dedicatedOcr;
        public boolean disableThinking;
        public boolean autoFallback;
        public boolean paid;

        public ModelItem(String providerId, String modelId, String shortLabel, String note,
                         boolean dedicatedOcr, boolean disableThinking, boolean autoFallback, boolean paid) {
            this.providerId = providerId == null ? "" : providerId;
            this.modelId = modelId == null ? "" : modelId;
            this.shortLabel = (shortLabel == null || shortLabel.trim().isEmpty()) ? modelId : shortLabel.trim();
            this.note = note == null ? "" : note;
            this.dedicatedOcr = dedicatedOcr;
            this.disableThinking = disableThinking;
            this.autoFallback = autoFallback;
            this.paid = paid;
        }

        public String routeKey() {
            return providerId + ":" + modelId;
        }

        public ModelItem copy() {
            return new ModelItem(providerId, modelId, shortLabel, note,
                    dedicatedOcr, disableThinking, autoFallback, paid);
        }
    }

    public static class ParsedImport {
        public String selectedRoute;
        public final List<ProviderConfig> providers = new ArrayList<>();
        public final List<ModelItem> models = new ArrayList<>();
    }

    public static List<ProviderConfig> getDefaultProviders() {
        List<ProviderConfig> list = new ArrayList<>();
        list.add(new ProviderConfig(PROVIDER_MODELSCOPE, "魔搭", DEFAULT_MODELSCOPE_BASE, ""));
        list.add(new ProviderConfig(PROVIDER_ZHIPU, "智谱", DEFAULT_ZHIPU_BASE, ""));
        list.add(new ProviderConfig(PROVIDER_CUSTOM, "自定义", "", ""));
        list.add(new ProviderConfig(PROVIDER_SILICONFLOW, "硅基", DEFAULT_SILICONFLOW_BASE, ""));
        return list;
    }

    public static List<ModelItem> getDefaultModels() {
        List<ModelItem> list = new ArrayList<>();
        // 1. 魔搭社区 (ModelScope)
        list.add(new ModelItem(PROVIDER_MODELSCOPE, "Qwen/Qwen4-35B-A3B",
                "Qwen4-35B", "主力首选·极速多模态", false, true, true, false));
        list.add(new ModelItem(PROVIDER_MODELSCOPE, "Qwen/Qwen3.5-35B-A3B",
                "Qwen3.5-35B", "稳定主力·官方默认", false, true, true, false));
        list.add(new ModelItem(PROVIDER_MODELSCOPE, "Qwen/Qwen3.8-Flash-Next",
                "Qwen3.8-Flash", "进阶·长题干/复杂排版", false, true, true, false));
        list.add(new ModelItem(PROVIDER_MODELSCOPE, "Qwen/Qwen3.5-122B-A10B",
                "Qwen3.5-122B", "疑难重识·超大杯", false, true, false, false));

        // 2. 智谱开放平台 (BigModel)
        list.add(new ModelItem(PROVIDER_ZHIPU, "glm-4.6v-flash",
                "glm-4.6v-flash", "免费兜底·关思考更稳", false, true, true, false));
        list.add(new ModelItem(PROVIDER_ZHIPU, "glm-4.1v-thinking-flash",
                "glm-4.1v-flash", "免费备选", false, false, true, false));
        list.add(new ModelItem(PROVIDER_ZHIPU, "glm-4v-flash",
                "glm-4v-flash", "免费极速", false, false, true, false));

        // 3. 硅基流动 (SiliconFlow) - 排在最后兜底
        list.add(new ModelItem(PROVIDER_SILICONFLOW, "PaddlePaddle/PaddleOCR-VL-1.5",
                "PaddleOCR-VL", "专用OCR·表格/公式强", true, false, true, false));
        list.add(new ModelItem(PROVIDER_SILICONFLOW, "deepseek-ai/DeepSeek-OCR",
                "DeepSeek-OCR", "专用OCR备选", true, false, true, false));
        return list;
    }

    public static List<ProviderConfig> loadProviders(Context ctx) {
        ensureMigratedV19(ctx);
        ensureMigratedV20(ctx);
        return loadProvidersRaw(ctx);
    }

    private static List<ProviderConfig> loadProvidersRaw(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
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
                    result.add(new ProviderConfig(id, name, baseUrl, apiKey));
                }
            } catch (Exception ignored) {
            }
        }

        for (ProviderConfig def : getDefaultProviders()) {
            if (findProvider(result, def.id) == null) {
                result.add(def);
            }
        }

        // 兼容迁移旧版单字段存储的 Key
        migrateProviderKey(result, PROVIDER_MODELSCOPE, sp.getString(OcrRouter.KEY_MODELSCOPE_KEY, ""));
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
            saveProviders(ctx, result);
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
        JSONArray arr = new JSONArray();
        SharedPreferences.Editor ed = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).edit();
        for (ProviderConfig p : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("id", p.id);
                obj.put("name", p.name);
                obj.put("baseUrl", p.baseUrl == null ? "" : p.baseUrl.trim());
                obj.put("apiKey", p.apiKey == null ? "" : p.apiKey.trim());
                arr.put(obj);
            } catch (Exception ignored) {
            }
            if (PROVIDER_MODELSCOPE.equals(p.id)) {
                ed.putString(OcrRouter.KEY_MODELSCOPE_KEY, p.apiKey == null ? "" : p.apiKey.trim());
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

    public static List<ModelItem> loadModels(Context ctx) {
        ensureMigratedV19(ctx);
        ensureMigratedV20(ctx);
        return loadModelsRaw(ctx);
    }

    private static List<ModelItem> loadModelsRaw(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        if (!sp.contains(KEY_MODELS_JSON)) {
            List<ModelItem> defaults = getDefaultModels();
            String customModel = sp.getString(OcrRouter.KEY_CUSTOM_MODEL, "").trim();
            if (!customModel.isEmpty()) {
                defaults.add(new ModelItem(PROVIDER_CUSTOM, customModel, customModel,
                        "自定义模型", false, false, true, false));
            }
            saveModels(ctx, defaults);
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
                    result.add(new ModelItem(pid, mid, shortLabel, note,
                            dedicatedOcr, disableThinking, autoFallback, paid));
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    public static void saveModels(Context ctx, List<ModelItem> list) {
        JSONArray arr = new JSONArray();
        for (ModelItem m : list) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("providerId", m.providerId);
                obj.put("modelId", m.modelId);
                obj.put("shortLabel", m.shortLabel);
                obj.put("note", m.note == null ? "" : m.note);
                obj.put("dedicatedOcr", m.dedicatedOcr);
                obj.put("disableThinking", m.disableThinking);
                obj.put("autoFallback", m.autoFallback);
                obj.put("paid", m.paid);
                arr.put(obj);
            } catch (Exception ignored) {
            }
        }
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MODELS_JSON, arr.toString())
                .apply();
    }

    private static boolean isDeprecatedOrPaidPreset(ModelItem m) {
        if (m == null) return true;
        if (PROVIDER_ZHIPU.equalsIgnoreCase(m.providerId) && "glm-ocr".equalsIgnoreCase(m.modelId)) {
            return true;
        }
        if (PROVIDER_MODELSCOPE.equalsIgnoreCase(m.providerId)) {
            return "OpenGVLab/InternVL3_5-241B-A28B".equalsIgnoreCase(m.modelId)
                    || "PaddlePaddle/ERNIE-4.5-VL-28B-A3B-PT".equalsIgnoreCase(m.modelId)
                    || "deepseek-ai/DeepSeek-V4.1-Flash".equalsIgnoreCase(m.modelId)
                    || "moonshotai/Kimi-K3.1-Pro".equalsIgnoreCase(m.modelId);
        }
        return false;
    }

    private static synchronized void ensureMigratedV19(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_MIGRATED_V19, false)) return;
        sp.edit().putBoolean(KEY_MIGRATED_V19, true).apply();

        List<ProviderConfig> provs = loadProvidersRaw(ctx);
        ProviderConfig sf = findProvider(provs, PROVIDER_SILICONFLOW);
        if (sf != null) {
            provs.remove(sf);
            provs.add(sf);
            saveProviders(ctx, provs);
        }

        List<ModelItem> curModels = loadModelsRaw(ctx);
        List<ModelItem> cleaned = new ArrayList<>();
        for (ModelItem m : curModels) {
            if (!isDeprecatedOrPaidPreset(m)) {
                cleaned.add(m);
            }
        }
        sortModelsByProviderOrder(cleaned, provs);
        saveModels(ctx, cleaned);

        String sel = sp.getString(OcrRouter.KEY_SELECTED_ROUTE, "").trim();
        if ((PROVIDER_ZHIPU + ":glm-ocr").equalsIgnoreCase(sel)
                || (PROVIDER_MODELSCOPE + ":OpenGVLab/InternVL3_5-241B-A28B").equalsIgnoreCase(sel)
                || (PROVIDER_MODELSCOPE + ":PaddlePaddle/ERNIE-4.5-VL-28B-A3B-PT").equalsIgnoreCase(sel)
                || (PROVIDER_MODELSCOPE + ":deepseek-ai/DeepSeek-V4.1-Flash").equalsIgnoreCase(sel)
                || (PROVIDER_MODELSCOPE + ":moonshotai/Kimi-K3.1-Pro").equalsIgnoreCase(sel)) {
            sp.edit().putString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO).apply();
        }
    }

    private static synchronized void ensureMigratedV20(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_MIGRATED_V20, false)) return;
        sp.edit().putBoolean(KEY_MIGRATED_V20, true).apply();

        List<ModelItem> curModels = loadModelsRaw(ctx);
        List<ModelItem> cleaned = new ArrayList<>();
        boolean changed = false;
        for (ModelItem m : curModels) {
            if (PROVIDER_SILICONFLOW.equalsIgnoreCase(m.providerId)
                    && "THUDM/GLM-4.1V-9B-Thinking".equalsIgnoreCase(m.modelId)) {
                changed = true;
            } else {
                cleaned.add(m);
            }
        }
        if (changed) {
            saveModels(ctx, cleaned);
        }

        String sel = sp.getString(OcrRouter.KEY_SELECTED_ROUTE, "").trim();
        if ((PROVIDER_SILICONFLOW + ":THUDM/GLM-4.1V-9B-Thinking").equalsIgnoreCase(sel)) {
            sp.edit().putString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO).apply();
        }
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
        if (PROVIDER_SILICONFLOW.equals(id)) return "硅基";
        if (PROVIDER_ZHIPU.equals(id)) return "智谱";
        if (PROVIDER_CUSTOM.equals(id)) return "自定义";
        return id;
    }

    public static String getDefaultBaseUrl(String id) {
        if (PROVIDER_MODELSCOPE.equals(id)) return DEFAULT_MODELSCOPE_BASE;
        if (PROVIDER_SILICONFLOW.equals(id)) return DEFAULT_SILICONFLOW_BASE;
        if (PROVIDER_ZHIPU.equals(id)) return DEFAULT_ZHIPU_BASE;
        return "";
    }

    public static String exportConfigJson(Context ctx) {
        List<ProviderConfig> providers = loadProviders(ctx);
        List<ModelItem> models = loadModels(ctx);
        String selectedRoute = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .getString(OcrRouter.KEY_SELECTED_ROUTE, OcrRouter.ROUTE_AUTO);
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("selectedRoute", selectedRoute);

            JSONArray pArr = new JSONArray();
            for (ProviderConfig p : providers) {
                JSONObject obj = new JSONObject();
                obj.put("id", p.id);
                obj.put("name", p.name);
                obj.put("baseUrl", p.baseUrl);
                obj.put("apiKey", p.apiKey);
                pArr.put(obj);
            }
            root.put("providers", pArr);

            JSONArray mArr = new JSONArray();
            for (ModelItem m : models) {
                JSONObject obj = new JSONObject();
                obj.put("providerId", m.providerId);
                obj.put("modelId", m.modelId);
                obj.put("shortLabel", m.shortLabel);
                obj.put("note", m.note);
                obj.put("dedicatedOcr", m.dedicatedOcr);
                obj.put("disableThinking", m.disableThinking);
                obj.put("autoFallback", m.autoFallback);
                obj.put("paid", m.paid);
                mArr.put(obj);
            }
            root.put("models", mArr);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    public static ParsedImport parseConfigJson(String raw) throws Exception {
        if (raw == null || raw.trim().isEmpty()) {
            throw new Exception("JSON 内容为空");
        }
        JSONObject root = new JSONObject(raw.trim());
        ParsedImport parsed = new ParsedImport();
        parsed.selectedRoute = root.optString("selectedRoute", OcrRouter.ROUTE_AUTO).trim();

        JSONArray pArr = root.optJSONArray("providers");
        if (pArr != null) {
            for (int i = 0; i < pArr.length(); i++) {
                JSONObject obj = pArr.optJSONObject(i);
                if (obj == null) continue;
                String id = obj.optString("id", "").trim();
                if (id.isEmpty()) continue;
                String name = obj.optString("name", getDefaultProviderName(id));
                String baseUrl = obj.optString("baseUrl", getDefaultBaseUrl(id)).trim();
                String apiKey = obj.optString("apiKey", "").trim();
                parsed.providers.add(new ProviderConfig(id, name, baseUrl, apiKey));
            }
        }

        JSONArray mArr = root.optJSONArray("models");
        if (mArr != null) {
            for (int i = 0; i < mArr.length(); i++) {
                JSONObject obj = mArr.optJSONObject(i);
                if (obj == null) continue;
                String pid = obj.optString("providerId", "").trim();
                String mid = obj.optString("modelId", "").trim();
                if (pid.isEmpty() || mid.isEmpty()) continue;
                parsed.models.add(new ModelItem(
                        pid, mid,
                        obj.optString("shortLabel", mid),
                        obj.optString("note", ""),
                        obj.optBoolean("dedicatedOcr", false),
                        obj.optBoolean("disableThinking", false),
                        obj.optBoolean("autoFallback", true),
                        obj.optBoolean("paid", false)));
            }
        }

        if (parsed.providers.isEmpty() && parsed.models.isEmpty()) {
            throw new Exception("未找到有效的渠道或模型配置");
        }
        return parsed;
    }

    public static void applyImportOverwrite(Context ctx, ParsedImport parsed) {
        if (!parsed.providers.isEmpty()) {
            List<ProviderConfig> list = new ArrayList<>();
            for (ProviderConfig p : parsed.providers) list.add(p.copy());
            for (ProviderConfig def : getDefaultProviders()) {
                if (findProvider(list, def.id) == null) list.add(def);
            }
            saveProviders(ctx, list);
        }
        if (!parsed.models.isEmpty()) {
            List<ModelItem> mList = new ArrayList<>();
            for (ModelItem m : parsed.models) mList.add(m.copy());
            saveModels(ctx, mList);
        }
        if (parsed.selectedRoute != null && !parsed.selectedRoute.isEmpty()) {
            ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(OcrRouter.KEY_SELECTED_ROUTE, parsed.selectedRoute)
                    .apply();
        }
    }

    public static void applyImportMerge(Context ctx, ParsedImport parsed) {
        List<ProviderConfig> currentProviders = loadProviders(ctx);
        for (ProviderConfig inP : parsed.providers) {
            ProviderConfig cur = findProvider(currentProviders, inP.id);
            if (cur == null) {
                currentProviders.add(inP.copy());
            } else {
                if (cur.apiKey.isEmpty() && !inP.apiKey.isEmpty()) {
                    cur.apiKey = inP.apiKey;
                }
                if (cur.baseUrl.isEmpty() && !inP.baseUrl.isEmpty()) {
                    cur.baseUrl = inP.baseUrl;
                }
            }
        }
        saveProviders(ctx, currentProviders);

        if (!parsed.models.isEmpty()) {
            List<ModelItem> currentModels = loadModels(ctx);
            for (ModelItem inM : parsed.models) {
                if (findModelByRouteKey(currentModels, inM.routeKey()) == null) {
                    currentModels.add(inM.copy());
                }
            }
            saveModels(ctx, currentModels);
        }
    }
}
