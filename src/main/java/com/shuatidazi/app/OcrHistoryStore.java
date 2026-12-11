package com.shuatidazi.app;

import java.util.ArrayList;
import java.util.List;

/**
 * 核对浮窗「最近识别历史」（纯内存保留最近 10 条，零磁盘负担、误关浮窗可秒级回看）。
 */
public final class OcrHistoryStore {
    public static final int MAX_HISTORY = 10;

    public static final class Entry {
        public final long timestampMs;
        public String text;
        public String modelShortLabel;
        public String routeKey;

        Entry(long timestampMs, String text, String modelShortLabel, String routeKey) {
            this.timestampMs = timestampMs;
            this.text = text == null ? "" : text;
            this.modelShortLabel = (modelShortLabel == null || modelShortLabel.isEmpty()) ? "历史记录" : modelShortLabel;
            this.routeKey = routeKey == null ? "" : routeKey;
        }
    }

    private static final List<Entry> history = new ArrayList<>();

    private OcrHistoryStore() {}

    /** 记录一条新的识别结果（与最新一条完全相同则仅更新模型/时间，避免重复刷屏）。 */
    public static synchronized void record(String text, String modelShortLabel, String routeKey) {
        if (text == null) return;
        String clean = text.trim();
        if (clean.isEmpty()) return;
        if (!history.isEmpty() && clean.equals(history.get(0).text)) {
            Entry top = history.get(0);
            if (modelShortLabel != null && !modelShortLabel.isEmpty()) top.modelShortLabel = modelShortLabel;
            if (routeKey != null && !routeKey.isEmpty()) top.routeKey = routeKey;
            return;
        }
        history.add(0, new Entry(System.currentTimeMillis(), clean, modelShortLabel, routeKey));
        while (history.size() > MAX_HISTORY) {
            history.remove(history.size() - 1);
        }
    }

    /** 同步更新最新一条记录（例如用户在核对浮窗内切换模型重识或合并换行后）。 */
    public static synchronized void updateLatest(String text, String modelShortLabel, String routeKey) {
        if (text == null || text.trim().isEmpty()) return;
        if (history.isEmpty()) {
            record(text, modelShortLabel, routeKey);
            return;
        }
        Entry top = history.get(0);
        top.text = text.trim();
        if (modelShortLabel != null && !modelShortLabel.isEmpty()) top.modelShortLabel = modelShortLabel;
        if (routeKey != null && !routeKey.isEmpty()) top.routeKey = routeKey;
    }

    public static synchronized List<Entry> getAll() {
        return new ArrayList<>(history);
    }

    public static synchronized Entry getLatest() {
        return history.isEmpty() ? null : history.get(0);
    }

    public static synchronized int count() {
        return history.size();
    }

    public static synchronized void clear() {
        history.clear();
    }

    public static String formatTimeAgo(long ts) {
        long diffSec = Math.max(0L, (System.currentTimeMillis() - ts) / 1000L);
        if (diffSec < 60) return "刚刚";
        long min = diffSec / 60;
        if (min < 60) return min + "分钟前";
        long hour = min / 60;
        return hour + "小时前";
    }
}
