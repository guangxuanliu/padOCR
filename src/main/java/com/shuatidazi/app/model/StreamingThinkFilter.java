package com.shuatidazi.app.model;

/**
 * 增量式 SSE 流式 &lt;think&gt; 过滤器（均摊 O(N) 复杂度，取代每帧全量正则 replaceAll）：
 * - 正确处理跨分片拆分的 &lt;think&gt; / &lt;/think&gt; 标签（不区分大小写）；
 * - 完整保留可见正文中的 Markdown（**加粗**、### 标题、代码块）与 LaTeX 公式（$...$、\frac{}{}）；
 * - 实时累计 &lt;think&gt; 与 reasoning_content 的推理字数用于流式进度提示。
 */
public final class StreamingThinkFilter {
    private static final String OPEN_TAG = "<think>";
    private static final String CLOSE_TAG = "</think>";

    private final StringBuilder visible = new StringBuilder();
    private final StringBuilder reasoning = new StringBuilder();
    private final StringBuilder pendingTag = new StringBuilder();
    private boolean insideThink = false;
    private int thinkContentChars = 0;

    public void appendContent(String delta) {
        if (delta == null || delta.isEmpty()) return;
        int len = delta.length();
        for (int i = 0; i < len; i++) {
            char ch = delta.charAt(i);
            processContentChar(ch);
        }
    }

    public void appendReasoning(String delta) {
        if (delta == null || delta.isEmpty()) return;
        reasoning.append(delta);
    }

    /** 结束输入流时冲刷缓冲区（仅保留未构成完整 &lt;think&gt; 标签的普通文本）。 */
    public void finish() {
        if (pendingTag.length() == 0) return;
        if (!insideThink) {
            visible.append(pendingTag);
        } else {
            thinkContentChars += pendingTag.length();
        }
        pendingTag.setLength(0);
    }

    public int getTotalReasoningChars() {
        return reasoning.length() + thinkContentChars;
    }

    public boolean hasVisibleContent() {
        for (int i = 0; i < visible.length(); i++) {
            if (!Character.isWhitespace(visible.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** 供 SSE 实时预览回调使用：优先展示可见正文（保留 Markdown/LaTeX），否则展示推理进度。 */
    public String formatCurrentPreview() {
        if (hasVisibleContent()) {
            return trimLeadingAndTrailingNewlines(visible.toString());
        }
        int totalThink = getTotalReasoningChars();
        if (totalThink > 0) {
            return "🧠 深度思考中（已推理 " + totalThink + " 字）...";
        }
        return "";
    }

    /** 返回最终可见正文（保留 Markdown 与 LaTeX 源码，供富文本渲染器展示）。 */
    public String getFinalVisibleText() {
        finish();
        return visible.toString().trim();
    }

    /** 当模型仅返回 reasoning_content 未返回正文时，返回剥离 think 标签后的兜底推理文本。 */
    public String getFallbackReasoningText() {
        if (reasoning.length() == 0) return "";
        return OcrTextUtils.stripThinkOnly(reasoning.toString()).trim();
    }

    private void processContentChar(char ch) {
        String target = insideThink ? CLOSE_TAG : OPEN_TAG;
        if (pendingTag.length() == 0) {
            if (ch == '<') {
                pendingTag.append(ch);
            } else if (insideThink) {
                thinkContentChars++;
            } else {
                visible.append(ch);
            }
            return;
        }

        pendingTag.append(ch);
        if (matchesPrefixIgnoreCase(target, pendingTag)) {
            if (pendingTag.length() == target.length()) {
                insideThink = !insideThink;
                pendingTag.setLength(0);
            }
            return;
        }

        // 当前缓冲不再匹配目标标签：冲刷第一个字符并重新判定剩余缓冲
        char first = pendingTag.charAt(0);
        String rest = pendingTag.substring(1);
        pendingTag.setLength(0);
        if (insideThink) {
            thinkContentChars++;
        } else {
            visible.append(first);
        }
        for (int i = 0; i < rest.length(); i++) {
            processContentChar(rest.charAt(i));
        }
    }

    private static boolean matchesPrefixIgnoreCase(String target, CharSequence buf) {
        if (buf.length() > target.length()) return false;
        for (int i = 0; i < buf.length(); i++) {
            if (Character.toLowerCase(buf.charAt(i)) != target.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static String trimLeadingAndTrailingNewlines(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && Character.isWhitespace(s.charAt(start))) start++;
        while (end > start && Character.isWhitespace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }
}
