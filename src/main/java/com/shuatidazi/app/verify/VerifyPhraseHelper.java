package com.shuatidazi.app.verify;

import com.shuatidazi.app.PhraseStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 识别结果核对浮窗的常用语拼接、撤销、标签截断与搜索过滤纯 Java 辅助工具（便于 JVM 单元测试）。
 */
final class VerifyPhraseHelper {
    static final int MAX_INLINE_CHIPS = 8;
    static final int SEARCH_THRESHOLD = 6;
    static final int MAX_CHIP_LABEL_CHARS = 14;
    static final int MAX_UNDO_DEPTH = 10;

    static final class InsertResult {
        final String text;
        final int cursor;

        InsertResult(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }
    }

    private VerifyPhraseHelper() {}

    static String formatChipLabel(PhraseStore.Phrase phrase) {
        String raw = "";
        if (phrase != null) {
            String title = phrase.title == null ? "" : phrase.title.trim();
            if (!title.isEmpty()) {
                raw = collapseWhitespace(title);
            } else {
                raw = firstNonEmptyLine(phrase.content);
            }
        }
        if (raw.isEmpty()) {
            return "常用语";
        }
        return truncateCodePoints(raw, MAX_CHIP_LABEL_CHARS);
    }

    static String formatPopupTitle(PhraseStore.Phrase phrase) {
        if (phrase == null) return "常用语";
        String title = phrase.title == null ? "" : collapseWhitespace(phrase.title);
        if (!title.isEmpty()) return title;
        String firstLine = firstNonEmptyLine(phrase.content);
        return firstLine.isEmpty() ? "常用语" : firstLine;
    }

    static String formatContentPreview(PhraseStore.Phrase phrase) {
        if (phrase == null || phrase.content == null) return "";
        return collapseWhitespace(phrase.content);
    }

    static String appendPhrase(String baseText, String phraseContent) {
        String phrase = phraseContent == null ? "" : phraseContent.trim();
        String base = baseText == null ? "" : trimTrailingWhitespace(baseText);
        if (phrase.isEmpty()) return baseText == null ? "" : baseText;
        if (base.isEmpty()) return phrase;
        return base + "\n\n" + phrase;
    }

    static String prependPhrase(String baseText, String phraseContent) {
        String phrase = phraseContent == null ? "" : phraseContent.trim();
        String base = baseText == null ? "" : trimLeadingWhitespace(baseText);
        if (phrase.isEmpty()) return baseText == null ? "" : baseText;
        if (base.isEmpty()) return phrase;
        return phrase + "\n\n" + base;
    }

    static InsertResult insertPhraseAt(String baseText, int selStart, int selEnd, String phraseContent) {
        String base = baseText == null ? "" : baseText;
        String phrase = phraseContent == null ? "" : phraseContent.trim();
        if (phrase.isEmpty()) {
            int safeCursor = Math.max(0, Math.min(base.length(), Math.max(selStart, selEnd)));
            return new InsertResult(base, safeCursor);
        }

        int len = base.length();
        int a = (selStart < 0) ? len : Math.min(len, selStart);
        int b = (selEnd < 0) ? len : Math.min(len, selEnd);
        int start = Math.min(a, b);
        int end = Math.max(a, b);

        if (start == len && end == len) {
            String out = appendPhrase(base, phrase);
            return new InsertResult(out, out.length());
        }
        if (start == 0 && end == 0) {
            String out = prependPhrase(base, phrase);
            return new InsertResult(out, phrase.length());
        }

        String before = base.substring(0, start);
        String after = base.substring(end);
        String leftSep = (before.isEmpty() || before.endsWith("\n")) ? "" : "\n";
        String rightSep = (after.isEmpty() || after.startsWith("\n")) ? "" : "\n";
        String out = before + leftSep + phrase + rightSep + after;
        int cursor = before.length() + leftSep.length() + phrase.length();
        return new InsertResult(out, cursor);
    }

    /**
     * 精准撤销已作为独立段落拼接的常用语（全等、结尾、开头或中间段落）。
     * 若无法精确匹配（例如用户已手工编辑该段落），返回 null 以免误删用户内容。
     */
    static String removePhraseSegment(String currentText, String phraseContent) {
        if (currentText == null || phraseContent == null) return null;
        String phrase = phraseContent.trim();
        if (phrase.isEmpty()) return null;

        String trimmedRight = trimTrailingWhitespace(currentText);
        if (trimmedRight.equals(phrase)) {
            return "";
        }
        String suffix = "\n\n" + phrase;
        if (trimmedRight.endsWith(suffix)) {
            return trimmedRight.substring(0, trimmedRight.length() - suffix.length());
        }
        String prefix = phrase + "\n\n";
        if (currentText.startsWith(prefix)) {
            return currentText.substring(prefix.length());
        }
        String middle = "\n\n" + phrase + "\n\n";
        int idx = currentText.indexOf(middle);
        if (idx >= 0) {
            return currentText.substring(0, idx) + "\n\n" + currentText.substring(idx + middle.length());
        }
        return null;
    }

    static boolean containsPhraseSegment(String currentText, String phraseContent) {
        return removePhraseSegment(currentText, phraseContent) != null;
    }

    static List<PhraseStore.Phrase> filterPhrases(List<PhraseStore.Phrase> all, String query) {
        List<PhraseStore.Phrase> out = new ArrayList<>();
        if (all == null || all.isEmpty()) return out;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            out.addAll(all);
            return out;
        }
        for (PhraseStore.Phrase p : all) {
            if (p == null) continue;
            String title = p.title == null ? "" : p.title.toLowerCase(Locale.ROOT);
            String content = p.content == null ? "" : p.content.toLowerCase(Locale.ROOT);
            if (title.contains(q) || content.contains(q)) {
                out.add(p);
            }
        }
        return out;
    }

    private static String firstNonEmptyLine(String content) {
        if (content == null || content.isEmpty()) return "";
        String[] lines = content.split("\\r?\\n");
        for (String line : lines) {
            String cleaned = collapseWhitespace(line);
            if (!cleaned.isEmpty()) {
                return cleaned;
            }
        }
        return "";
    }

    private static String collapseWhitespace(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", " ").trim();
    }

    private static String trimTrailingWhitespace(String s) {
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return end == s.length() ? s : s.substring(0, end);
    }

    private static String trimLeadingWhitespace(String s) {
        int start = 0;
        int len = s.length();
        while (start < len && Character.isWhitespace(s.charAt(start))) {
            start++;
        }
        return start == 0 ? s : s.substring(start);
    }

    private static String truncateCodePoints(String s, int maxCodePoints) {
        if (s == null || maxCodePoints <= 0) return "";
        int count = s.codePointCount(0, s.length());
        if (count <= maxCodePoints) return s;
        int endIdx = s.offsetByCodePoints(0, maxCodePoints);
        return s.substring(0, endIdx) + "…";
    }
}
