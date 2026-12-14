package com.shuatidazi.app.core;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 全局 SharedPreferences 名称与常用 Key 统一收口。
 */
public final class AppPrefs {
    public static final String NAME = "zhipu_ocr_prefs";

    private AppPrefs() {}

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }
}
