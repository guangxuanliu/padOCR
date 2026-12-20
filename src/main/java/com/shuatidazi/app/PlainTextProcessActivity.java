package com.shuatidazi.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import com.shuatidazi.app.clipboard.ClipboardTextCleaner;
import com.shuatidazi.app.core.CrashReporter;
import com.shuatidazi.app.core.UiUtils;

/**
 * 系统选中文本/鼠标右键菜单「复制纯文本」入口（ACTION_PROCESS_TEXT）。
 * 透明无界面：清洗选中文本中的重复公式与 Obsidian PDF 来源标注后写入纯文本剪贴板并立刻退出。
 */
public class PlainTextProcessActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashReporter.install(this);

        Intent intent = getIntent();
        CharSequence raw = (intent != null) ? intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) : null;
        if (raw == null || raw.length() == 0) {
            Toast.makeText(this, "未选中可复制的文字", Toast.LENGTH_SHORT).show();
        } else {
            String cleaned = ClipboardTextCleaner.cleanPlainText(raw.toString());
            if (cleaned.isEmpty()) {
                Toast.makeText(this, "未选中有效文字", Toast.LENGTH_SHORT).show();
            } else {
                UiUtils.copyText(this, cleaned, "已复制纯文本");
            }
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
