package com.shuatidazi.app;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 文字识别设置页：渠道/模型选择、API Key、自定义渠道、识别行为开关。离开页面自动保存。 */
public class OcrSettingsActivity extends Activity {
    private SharedPreferences sp;
    private final List<String> routeKeys = new ArrayList<>();
    private final List<String> routeLabels = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private Spinner spModel;
    private EditText etMsKey, etSfKey, etZpKey, etCustomUrl, etCustomModel, etCustomKey;
    private CheckBox cbAutoFallback, cbVerify;
    private boolean bound = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MainActivity.installCrashHandler(this);
        setResult(RESULT_OK);
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        OcrRouter.Config initCfg = OcrRouter.loadConfig(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(UiKit.BG_PAGE));
        root.addView(UiKit.topBar(this, "🔍 文字识别设置"));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = UiKit.dp(this, 14);
        body.setPadding(pad, pad, pad, pad);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 卡片 1：首选渠道
        LinearLayout c1 = UiKit.card(this);
        c1.addView(UiKit.text(this, "首选识别渠道 / 模型", 14.5f, UiKit.TEXT_MAIN, true));
        c1.addView(UiKit.text(this, "未配置 Key 的平台会自动跳过", 12, UiKit.TEXT_SUB, false));
        spModel = new Spinner(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, routeLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spModel.setAdapter(adapter);
        c1.addView(spModel);

        Button btnManageModels = UiKit.button(this, "🤖 模型与渠道管理（排序 / 增删 / 渠道配置）", UiKit.BLUE, "#FFFFFF");
        btnManageModels.setTextSize(13.5f);
        LinearLayout.LayoutParams mmLp = UiKit.matchWrap(this, 8);
        mmLp.height = UiKit.dp(this, 42);
        btnManageModels.setOnClickListener(v -> {
            saveAll();
            startActivity(new Intent(this, ModelManagerActivity.class));
        });
        c1.addView(btnManageModels, mmLp);

        cbAutoFallback = new CheckBox(this);
        cbAutoFallback.setText("遇限流/报错自动按优先级切换备用渠道与模型重试");
        cbAutoFallback.setChecked(sp.getBoolean(MainActivity.KEY_AUTO_FALLBACK, true));
        c1.addView(cbAutoFallback, UiKit.matchWrap(this, 8));

        cbVerify = new CheckBox(this);
        cbVerify.setText("识别后弹出可拖动/缩放核对浮窗 (推荐)");
        cbVerify.setChecked(sp.getBoolean(MainActivity.KEY_SHOW_VERIFY, true));
        c1.addView(cbVerify);
        body.addView(c1, UiKit.matchWrap(this, 0));

        // 卡片 2：免费平台 Key
        LinearLayout c2 = UiKit.card(this);
        c2.addView(UiKit.text(this, "免费视觉平台 API Key", 14.5f, UiKit.TEXT_MAIN, true));
        c2.addView(UiKit.text(this, "留空则自动跳过该平台", 12, UiKit.TEXT_SUB, false));
        etMsKey = keyField(c2, "魔搭社区 (ModelScope) 访问令牌", "ms-...（需在 modelscope.cn 绑定阿里云并完成个人实名）");
        etSfKey = keyField(c2, "硅基流动 (SiliconFlow) API Key", "sk-...（cloud.siliconflow.cn 实名后解锁全部免费模型）");
        etZpKey = keyField(c2, "智谱开放平台 (BigModel) API Key", "粘贴 open.bigmodel.cn 获取的 API Key");
        body.addView(c2, UiKit.matchWrap(this, 12));

        // 卡片 3：自定义渠道（可折叠）
        ModelStore.ProviderConfig initCustom = initCfg.getProvider(ModelStore.PROVIDER_CUSTOM);
        boolean hasCustomInit = (initCustom != null && (!initCustom.baseUrl.isEmpty() || !initCustom.apiKey.isEmpty()))
                || initCfg.selectedRouteKey.startsWith(OcrRouter.PROVIDER_CUSTOM + ":");
        LinearLayout c3 = UiKit.card(this);
        final TextView toggle = UiKit.text(this, "", 14.5f, "#1D4ED8", true);
        c3.addView(toggle);
        final LinearLayout customBox = new LinearLayout(this);
        customBox.setOrientation(LinearLayout.VERTICAL);
        customBox.setVisibility(hasCustomInit ? View.VISIBLE : View.GONE);
        etCustomUrl = plainField(customBox, "Base URL 或完整地址，如 https://api.example.com/v1");
        etCustomModel = plainField(customBox, "模型 ID（可在「模型与渠道管理」中添加更多）");
        etCustomKey = plainField(customBox, "自定义渠道 API Key");
        c3.addView(customBox);
        final String toggleTitle = "自定义 OpenAI 兼容渠道（可选，如 Gemini 代理）";
        toggle.setText((hasCustomInit ? "▼ " : "▶ ") + toggleTitle);
        toggle.setOnClickListener(v -> {
            boolean show = customBox.getVisibility() != View.VISIBLE;
            customBox.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText((show ? "▼ " : "▶ ") + toggleTitle);
        });
        body.addView(c3, UiKit.matchWrap(this, 12));

        setContentView(root);
        MainActivity.showLastCrashIfAny(this);
    }

    private EditText keyField(LinearLayout parent, String label, String hint) {
        TextView tv = UiKit.text(this, label, 13, "#334155", false);
        tv.setPadding(0, UiKit.dp(this, 10), 0, 0);
        parent.addView(tv);
        return plainField(parent, hint);
    }

    private EditText plainField(LinearLayout parent, String hint) {
        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setHint(hint);
        parent.addView(et);
        return et;
    }

    @Override
    protected void onResume() {
        super.onResume();
        bindUi();
        bound = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bound) saveAll();
    }

    /** 从存储读取最新配置并刷新界面（从模型管理页返回时也会走这里）。 */
    private void bindUi() {
        OcrRouter.Config fresh = OcrRouter.loadConfig(this);
        routeKeys.clear();
        routeLabels.clear();
        routeKeys.add(OcrRouter.ROUTE_AUTO);
        routeLabels.add("自动按优先级调度（按「模型与渠道管理」顺序）");
        for (OcrRouter.Route r : OcrRouter.getAllConfiguredRoutes(fresh)) {
            routeKeys.add(r.routeKey);
            routeLabels.add(r.displayLabel);
        }
        adapter.notifyDataSetChanged();

        int selIdx = 0;
        for (int i = 0; i < routeKeys.size(); i++) {
            if (routeKeys.get(i).equalsIgnoreCase(fresh.selectedRouteKey)) {
                selIdx = i;
                break;
            }
        }
        spModel.setSelection(selIdx);

        etMsKey.setText(fresh.getApiKeyForProvider(ModelStore.PROVIDER_MODELSCOPE));
        etSfKey.setText(fresh.getApiKeyForProvider(ModelStore.PROVIDER_SILICONFLOW));
        etZpKey.setText(fresh.getApiKeyForProvider(ModelStore.PROVIDER_ZHIPU));
        ModelStore.ProviderConfig cu = fresh.getProvider(ModelStore.PROVIDER_CUSTOM);
        etCustomUrl.setText(cu != null ? cu.baseUrl : "");
        etCustomKey.setText(cu != null ? cu.apiKey : "");
        List<OcrRouter.Route> customRoutes = OcrRouter.getRoutesForProvider(fresh, ModelStore.PROVIDER_CUSTOM);
        etCustomModel.setText(!customRoutes.isEmpty()
                ? customRoutes.get(0).modelId
                : sp.getString(OcrRouter.KEY_CUSTOM_MODEL, ""));
    }

    private void saveAll() {
        List<ModelStore.ProviderConfig> list = ModelStore.loadProviders(this);
        ModelStore.ProviderConfig ms = ModelStore.findProvider(list, ModelStore.PROVIDER_MODELSCOPE);
        ModelStore.ProviderConfig sf = ModelStore.findProvider(list, ModelStore.PROVIDER_SILICONFLOW);
        ModelStore.ProviderConfig zp = ModelStore.findProvider(list, ModelStore.PROVIDER_ZHIPU);
        ModelStore.ProviderConfig cu = ModelStore.findProvider(list, ModelStore.PROVIDER_CUSTOM);
        if (ms != null) ms.apiKey = etMsKey.getText().toString().trim();
        if (sf != null) sf.apiKey = etSfKey.getText().toString().trim();
        if (zp != null) zp.apiKey = etZpKey.getText().toString().trim();
        if (cu != null) {
            cu.baseUrl = etCustomUrl.getText().toString().trim();
            cu.apiKey = etCustomKey.getText().toString().trim();
        }
        ModelStore.saveProviders(this, list);

        String cm = etCustomModel.getText().toString().trim();
        if (!cm.isEmpty()) {
            sp.edit().putString(OcrRouter.KEY_CUSTOM_MODEL, cm).apply();
            List<ModelStore.ModelItem> models = ModelStore.loadModels(this);
            String rKey = ModelStore.PROVIDER_CUSTOM + ":" + cm;
            if (ModelStore.findModelByRouteKey(models, rKey) == null) {
                models.add(new ModelStore.ModelItem(
                        ModelStore.PROVIDER_CUSTOM, cm, cm, "自定义模型",
                        false, false, true, false));
                ModelStore.saveModels(this, models);
            }
        }

        int pos = spModel.getSelectedItemPosition();
        String selKey = (pos >= 0 && pos < routeKeys.size()) ? routeKeys.get(pos) : OcrRouter.ROUTE_AUTO;
        sp.edit()
                .putString(OcrRouter.KEY_SELECTED_ROUTE, selKey)
                .putBoolean(MainActivity.KEY_SHOW_VERIFY, cbVerify.isChecked())
                .putBoolean(MainActivity.KEY_AUTO_FALLBACK, cbAutoFallback.isChecked())
                .apply();
        LocalDataStore.saveAsync(this);
    }
}
