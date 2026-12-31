package com.shuatidazi.app.ui;

import com.shuatidazi.app.model.OcrTextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 轻量级 Markdown + 数学公式解析器（零 Android UI 依赖，可直接进行 JVM 单测）：
 * - 块级支持：围栏代码块（含流式未闭合）、块级公式 $$...$$ / \[...\]、ATX 标题、分割线、引用/Obsidian Callout、无序/有序列表；
 * - 行内支持：行内代码、`***`/`**`/`__`/`*`/`~~` 强调（防止 3 * 4 * 5 误伤）、`\(...\)` / `$...$`（保护 $500 美元金额）与裸 LaTeX 命令；
 * - 公式渲染：常见符号映射、Unicode/Span 上下标、简单顶层 `\frac` 输出线性文本的同时附带 `STACKED_FRACTION` 供原生上下分式 Span 绘制。
 */
public final class MarkdownMathParser {
    public enum SpanKind {
        HEADING_1,
        HEADING_2,
        HEADING_3,
        BOLD,
        ITALIC,
        STRIKETHROUGH,
        INLINE_CODE,
        CODE_BLOCK,
        BLOCKQUOTE,
        BULLET_MARKER,
        ORDERED_MARKER,
        LIST_INDENT,
        HORIZONTAL_RULE,
        MATH_INLINE,
        MATH_BLOCK,
        SUPERSCRIPT,
        SUBSCRIPT,
        STACKED_FRACTION
    }

    public static final class SpanSpec {
        public final SpanKind kind;
        public final int start;
        public final int end;
        public final int indentLevel;
        public final String numerator;
        public final String denominator;

        public SpanSpec(SpanKind kind, int start, int end) {
            this(kind, start, end, 0, null, null);
        }

        public SpanSpec(SpanKind kind, int start, int end, int indentLevel) {
            this(kind, start, end, indentLevel, null, null);
        }

        public SpanSpec(SpanKind kind, int start, int end, String numerator, String denominator) {
            this(kind, start, end, 0, numerator, denominator);
        }

        private SpanSpec(SpanKind kind, int start, int end, int indentLevel, String numerator, String denominator) {
            this.kind = kind;
            this.start = start;
            this.end = end;
            this.indentLevel = indentLevel;
            this.numerator = numerator;
            this.denominator = denominator;
        }
    }

    public static final class ParsedDoc {
        public final String displayText;
        public final List<SpanSpec> spans;

        public ParsedDoc(String displayText, List<SpanSpec> spans) {
            this.displayText = displayText == null ? "" : displayText;
            this.spans = spans == null ? Collections.emptyList() : spans;
        }
    }

    private static final Map<String, String> LATEX_SYMBOLS = new HashMap<>();
    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern HR_PATTERN = Pattern.compile("^\\s*(?:---+|___+|\\*\\*\\*+)\\s*$");
    private static final Pattern BLOCKQUOTE_PATTERN = Pattern.compile("^\\s*>\\s?(.*)$");
    private static final Pattern CALLOUT_PATTERN = Pattern.compile("^\\[!([A-Za-z]+)\\][+-]?\\s*(.*)$");
    private static final Pattern BULLET_PATTERN = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
    private static final Pattern ORDERED_PATTERN = Pattern.compile("^(\\s*)(\\d+[.、)])\\s+(.*)$");
    private static final Pattern BARE_LATEX_START = Pattern.compile(
            "^\\\\(?:dfrac|tfrac|cfrac|frac|sqrt|times|div|cdot|pm|mp|leqslant|geqslant|leq|geq|le|ge|"
                    + "neq|ne|approx|equiv|propto|infty|angle|perp|parallel|triangle|because|therefore|"
                    + "in|notin|subset|subseteq|cup|cap|emptyset|forall|exists|"
                    + "rightarrow|to|leftarrow|Rightarrow|Leftrightarrow|leftrightarrow|uparrow|downarrow|"
                    + "alpha|beta|gamma|delta|Delta|epsilon|varepsilon|mu|pi|rho|sigma|Sigma|lambda|theta|phi|omega|Omega|"
                    + "sum|prod|int|text|mathrm|mathbf|mathit|textbf|operatorname|boxed|overline|underline|sin|cos|tan|log|ln)(?![A-Za-z])");

    private static final String[] FRAC_COMMANDS = {"\\dfrac", "\\tfrac", "\\cfrac", "\\frac"};
    private static final String SUPERSCRIPT_SRC = "0123456789+-=()n";
    private static final String SUPERSCRIPT_DST = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ";
    private static final String SUBSCRIPT_SRC = "0123456789+-=()n";
    private static final String SUBSCRIPT_DST = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₙ";

    static {
        String[][] kv = {
                {"times", "×"}, {"div", "÷"}, {"cdot", "·"}, {"pm", "±"}, {"mp", "∓"},
                {"leqslant", "≤"}, {"geqslant", "≥"}, {"leq", "≤"}, {"geq", "≥"},
                {"le", "≤"}, {"ge", "≥"}, {"neq", "≠"}, {"ne", "≠"}, {"approx", "≈"},
                {"equiv", "≡"}, {"sim", "~"}, {"propto", "∝"},
                {"infty", "∞"}, {"circ", "°"}, {"degree", "°"}, {"%", "%"}, {"$", "$"},
                {"angle", "∠"}, {"perp", "⊥"}, {"parallel", "∥"}, {"triangle", "△"},
                {"because", "∵"}, {"therefore", "∴"},
                {"in", "∈"}, {"notin", "∉"}, {"subset", "⊂"}, {"subseteq", "⊆"},
                {"cup", "∪"}, {"cap", "∩"}, {"emptyset", "∅"}, {"forall", "∀"}, {"exists", "∃"},
                {"rightarrow", "→"}, {"to", "→"}, {"leftarrow", "←"}, {"Rightarrow", "⇒"},
                {"Leftrightarrow", "⇔"}, {"leftrightarrow", "↔"}, {"uparrow", "↑"}, {"downarrow", "↓"},
                {"alpha", "α"}, {"beta", "β"}, {"gamma", "γ"}, {"delta", "δ"}, {"Delta", "Δ"},
                {"epsilon", "ε"}, {"varepsilon", "ε"}, {"rho", "ρ"}, {"phi", "φ"},
                {"mu", "μ"}, {"pi", "π"}, {"sigma", "σ"}, {"Sigma", "Σ"}, {"lambda", "λ"},
                {"theta", "θ"}, {"omega", "ω"}, {"Omega", "Ω"}, {"sum", "Σ"}, {"prod", "∏"}, {"int", "∫"},
                {"sin", "sin"}, {"cos", "cos"}, {"tan", "tan"}, {"log", "log"}, {"ln", "ln"},
                {"ldots", "…"}, {"cdots", "…"}, {"dots", "…"},
                {"quad", " "}, {"qquad", " "}, {"enspace", " "}, {"thinspace", " "},
                {",", " "}, {";", " "}, {"!", ""}, {" ", " "},
                {"left", ""}, {"right", ""}, {"bigl", ""}, {"bigr", ""},
                {"Bigl", ""}, {"Bigr", ""}, {"big", ""}, {"Big", ""},
                {"biggl", ""}, {"biggr", ""}, {"Biggl", ""}, {"Biggr", ""},
                {"bigg", ""}, {"Bigg", ""}, {"displaystyle", ""},
                {"textstyle", ""}, {"scriptstyle", ""}, {"scriptscriptstyle", ""},
                {"limits", ""}, {"nolimits", ""}, {"hline", ""}, {"midrule", ""}
        };
        for (String[] e : kv) {
            LATEX_SYMBOLS.put(e[0], e[1]);
        }
    }

    private MarkdownMathParser() {}

    /** 解析 Markdown 与数学公式为展示文本 + Span 清单。 */
    public static ParsedDoc parse(String rawText) {
        String clean = OcrTextUtils.stripThinkOnly(rawText);
        if (clean.isEmpty()) {
            return new ParsedDoc("", Collections.emptyList());
        }
        String norm = clean.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = norm.split("\n", -1);

        StringBuilder out = new StringBuilder(norm.length());
        List<SpanSpec> spans = new ArrayList<>();

        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            // 1. 围栏代码块 ```...```（支持流式输出时未闭合尾部）
            if (trimmed.startsWith("```")) {
                appendLineBreakIfNeeded(out);
                int blockStart = out.length();
                i++;
                StringBuilder code = new StringBuilder();
                while (i < lines.length && !lines[i].trim().startsWith("```")) {
                    if (code.length() > 0) code.append('\n');
                    code.append(lines[i]);
                    i++;
                }
                if (i < lines.length && lines[i].trim().startsWith("```")) {
                    i++;
                }
                out.append(code);
                int blockEnd = out.length();
                if (blockEnd > blockStart) {
                    spans.add(new SpanSpec(SpanKind.CODE_BLOCK, blockStart, blockEnd));
                }
                continue;
            }

            // 2. 块级数学公式 $$...$$
            if (trimmed.startsWith("$$")) {
                String mathBody;
                if (trimmed.length() >= 4 && trimmed.endsWith("$$")) {
                    mathBody = trimmed.substring(2, trimmed.length() - 2).trim();
                    i++;
                } else {
                    StringBuilder mb = new StringBuilder();
                    String firstRest = trimmed.substring(2).trim();
                    if (!firstRest.isEmpty()) mb.append(firstRest);
                    i++;
                    while (i < lines.length) {
                        String cur = lines[i];
                        int closeIdx = cur.indexOf("$$");
                        if (closeIdx >= 0) {
                            String before = cur.substring(0, closeIdx).trim();
                            if (!before.isEmpty()) {
                                if (mb.length() > 0) mb.append('\n');
                                mb.append(before);
                            }
                            i++;
                            break;
                        }
                        if (mb.length() > 0) mb.append('\n');
                        mb.append(cur);
                        i++;
                    }
                    mathBody = mb.toString().trim();
                }
                appendLineBreakIfNeeded(out);
                int mStart = out.length();
                appendMath(out, spans, mathBody, 0);
                int mEnd = out.length();
                if (mEnd > mStart) {
                    spans.add(new SpanSpec(SpanKind.MATH_BLOCK, mStart, mEnd));
                }
                continue;
            }

            // 3. 块级数学公式 \[...\]
            if (trimmed.startsWith("\\[")) {
                String mathBody;
                if (trimmed.length() >= 4 && trimmed.endsWith("\\]")) {
                    mathBody = trimmed.substring(2, trimmed.length() - 2).trim();
                    i++;
                } else {
                    StringBuilder mb = new StringBuilder();
                    String firstRest = trimmed.substring(2).trim();
                    if (!firstRest.isEmpty()) mb.append(firstRest);
                    i++;
                    while (i < lines.length) {
                        String cur = lines[i];
                        int closeIdx = cur.indexOf("\\]");
                        if (closeIdx >= 0) {
                            String before = cur.substring(0, closeIdx).trim();
                            if (!before.isEmpty()) {
                                if (mb.length() > 0) mb.append('\n');
                                mb.append(before);
                            }
                            i++;
                            break;
                        }
                        if (mb.length() > 0) mb.append('\n');
                        mb.append(cur);
                        i++;
                    }
                    mathBody = mb.toString().trim();
                }
                appendLineBreakIfNeeded(out);
                int mStart = out.length();
                appendMath(out, spans, mathBody, 0);
                int mEnd = out.length();
                if (mEnd > mStart) {
                    spans.add(new SpanSpec(SpanKind.MATH_BLOCK, mStart, mEnd));
                }
                continue;
            }

            appendLineBreakIfNeeded(out);

            // 4. 空行
            if (trimmed.isEmpty()) {
                i++;
                continue;
            }

            // 5. 分割线
            if (HR_PATTERN.matcher(line).matches()) {
                int s = out.length();
                out.append("────────────");
                spans.add(new SpanSpec(SpanKind.HORIZONTAL_RULE, s, out.length()));
                i++;
                continue;
            }

            // 6. ATX 标题
            Matcher hm = HEADING_PATTERN.matcher(line);
            if (hm.matches()) {
                int level = hm.group(1).length();
                String body = hm.group(2).trim();
                int s = out.length();
                parseInline(out, spans, body);
                int e = out.length();
                if (e > s) {
                    SpanKind hk = level == 1 ? SpanKind.HEADING_1
                            : (level == 2 ? SpanKind.HEADING_2 : SpanKind.HEADING_3);
                    spans.add(new SpanSpec(hk, s, e));
                }
                i++;
                continue;
            }

            // 7. 引用块 / Obsidian Callout
            Matcher bm = BLOCKQUOTE_PATTERN.matcher(line);
            if (bm.matches()) {
                String body = bm.group(1);
                int s = out.length();
                Matcher cm = CALLOUT_PATTERN.matcher(body.trim());
                if (cm.matches()) {
                    String tag = cm.group(1).toLowerCase(Locale.ROOT);
                    String rest = cm.group(2).trim();
                    String badge = formatCalloutBadge(tag);
                    int bs = out.length();
                    out.append(badge);
                    spans.add(new SpanSpec(SpanKind.BOLD, bs, out.length()));
                    if (!rest.isEmpty()) {
                        out.append(' ');
                        parseInline(out, spans, rest);
                    }
                } else {
                    parseInline(out, spans, body);
                }
                int e = out.length();
                if (e > s) {
                    spans.add(new SpanSpec(SpanKind.BLOCKQUOTE, s, e));
                }
                i++;
                continue;
            }

            // 8. 无序列表
            Matcher ulm = BULLET_PATTERN.matcher(line);
            if (ulm.matches()) {
                int indent = computeIndentLevel(ulm.group(1));
                String body = ulm.group(2);
                int s = out.length();
                out.append("• ");
                spans.add(new SpanSpec(SpanKind.BULLET_MARKER, s, out.length(), indent));
                parseInline(out, spans, body);
                int e = out.length();
                if (e > s) {
                    spans.add(new SpanSpec(SpanKind.LIST_INDENT, s, e, indent));
                }
                i++;
                continue;
            }

            // 9. 有序列表
            Matcher olm = ORDERED_PATTERN.matcher(line);
            if (olm.matches()) {
                int indent = computeIndentLevel(olm.group(1));
                String marker = olm.group(2) + " ";
                String body = olm.group(3);
                int s = out.length();
                out.append(marker);
                spans.add(new SpanSpec(SpanKind.ORDERED_MARKER, s, out.length(), indent));
                parseInline(out, spans, body);
                int e = out.length();
                if (e > s) {
                    spans.add(new SpanSpec(SpanKind.LIST_INDENT, s, e, indent));
                }
                i++;
                continue;
            }

            // 10. 普通段落行
            parseInline(out, spans, line);
            i++;
        }

        // 移除末尾多余空行
        int endLen = out.length();
        while (endLen > 0 && out.charAt(endLen - 1) == '\n') {
            endLen--;
        }
        String finalText = out.substring(0, endLen);
        List<SpanSpec> trimmedSpans = new ArrayList<>(spans.size());
        for (SpanSpec sp : spans) {
            int s = Math.min(sp.start, endLen);
            int e = Math.min(sp.end, endLen);
            if (e > s) {
                if (sp.kind == SpanKind.STACKED_FRACTION) {
                    trimmedSpans.add(new SpanSpec(sp.kind, s, e, sp.numerator, sp.denominator));
                } else {
                    trimmedSpans.add(new SpanSpec(sp.kind, s, e, sp.indentLevel));
                }
            }
        }
        return new ParsedDoc(finalText, trimmedSpans);
    }

    /** 将 Markdown + LaTeX 转为干净无歧义纯文本（供一键复制到剪贴板/笔记使用）。 */
    public static String toPlainText(String rawText) {
        String clean = OcrTextUtils.stripThinkOnly(rawText);
        if (clean.isEmpty()) return "";
        String norm = clean.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = norm.split("\n", -1);
        StringBuilder out = new StringBuilder(norm.length());
        boolean inCode = false;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCode = !inCode;
                continue;
            }
            if (i > 0 && out.length() > 0) out.append('\n');
            if (inCode) {
                out.append(line);
                continue;
            }
            if (HR_PATTERN.matcher(line).matches()) {
                out.append("────────────");
                continue;
            }
            Matcher hm = HEADING_PATTERN.matcher(line);
            if (hm.matches()) {
                out.append(stripInlineMarkdownPreservingMath(hm.group(2).trim()));
                continue;
            }
            Matcher bm = BLOCKQUOTE_PATTERN.matcher(line);
            if (bm.matches()) {
                String body = bm.group(1);
                Matcher cm = CALLOUT_PATTERN.matcher(body.trim());
                if (cm.matches()) {
                    out.append(formatCalloutBadge(cm.group(1).toLowerCase(Locale.ROOT)));
                    String rest = cm.group(2).trim();
                    if (!rest.isEmpty()) {
                        out.append(' ').append(stripInlineMarkdownPreservingMath(rest));
                    }
                } else {
                    out.append(stripInlineMarkdownPreservingMath(body));
                }
                continue;
            }
            Matcher ulm = BULLET_PATTERN.matcher(line);
            if (ulm.matches()) {
                out.append(ulm.group(1)).append("• ").append(stripInlineMarkdownPreservingMath(ulm.group(2)));
                continue;
            }
            out.append(stripInlineMarkdownPreservingMath(line));
        }

        // 先保留代码块内容，再对整篇做无损 LaTeX → 纯文本转换（自动保护 $500 等金额）
        return OcrTextUtils.latexToPlain(out.toString()).replaceAll("\n{3,}", "\n\n").trim();
    }

    private static String stripInlineMarkdownPreservingMath(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder out = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '`') {
                int close = s.indexOf('`', i + 1);
                if (close > i + 1) {
                    out.append(s, i + 1, close);
                    i = close + 1;
                    continue;
                }
            }
            if (c == '*' && i + 2 < n && s.charAt(i + 1) == '*' && s.charAt(i + 2) == '*') {
                int close = s.indexOf("***", i + 3);
                if (close > i + 3) {
                    out.append(stripInlineMarkdownPreservingMath(s.substring(i + 3, close)));
                    i = close + 3;
                    continue;
                }
            }
            if (c == '*' && i + 1 < n && s.charAt(i + 1) == '*') {
                int close = s.indexOf("**", i + 2);
                if (close > i + 2) {
                    out.append(stripInlineMarkdownPreservingMath(s.substring(i + 2, close)));
                    i = close + 2;
                    continue;
                }
            }
            if (c == '_' && i + 1 < n && s.charAt(i + 1) == '_') {
                int close = s.indexOf("__", i + 2);
                if (close > i + 2 && isWordBoundary(s, i - 1) && isWordBoundary(s, close + 2)) {
                    out.append(stripInlineMarkdownPreservingMath(s.substring(i + 2, close)));
                    i = close + 2;
                    continue;
                }
            }
            if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
                int close = s.indexOf("~~", i + 2);
                if (close > i + 2) {
                    out.append(stripInlineMarkdownPreservingMath(s.substring(i + 2, close)));
                    i = close + 2;
                    continue;
                }
            }
            if (c == '*' && i + 1 < n && !Character.isWhitespace(s.charAt(i + 1))) {
                int close = findClosingSingleAsterisk(s, i + 1);
                if (close > i + 1) {
                    out.append(stripInlineMarkdownPreservingMath(s.substring(i + 1, close)));
                    i = close + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static void appendLineBreakIfNeeded(StringBuilder out) {
        if (out.length() > 0) {
            // 第一行前不加换行；后续行统一加单个 '\n'
            out.append('\n');
        }
    }

    private static int computeIndentLevel(String leadingSpaces) {
        if (leadingSpaces == null || leadingSpaces.isEmpty()) return 0;
        int cols = 0;
        for (int i = 0; i < leadingSpaces.length(); i++) {
            cols += leadingSpaces.charAt(i) == '\t' ? 4 : 1;
        }
        return Math.min(4, cols / 2);
    }

    private static String formatCalloutBadge(String tag) {
        if ("question".equals(tag)) return "❓ 题目";
        if ("tip".equals(tag) || "hint".equals(tag)) return "💡 解析";
        if ("warning".equals(tag) || "caution".equals(tag)) return "⚠️ 易错";
        if ("success".equals(tag) || "check".equals(tag)) return "✅ 结论";
        return "📌 提示";
    }

    private static void parseInline(StringBuilder out, List<SpanSpec> spans, String s) {
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);

            // 1. 行内代码 `...`（原样保留，不解析 LaTeX 或星号）
            if (c == '`') {
                int close = s.indexOf('`', i + 1);
                if (close > i + 1) {
                    int st = out.length();
                    out.append(s, i + 1, close);
                    spans.add(new SpanSpec(SpanKind.INLINE_CODE, st, out.length()));
                    i = close + 1;
                    continue;
                }
            }

            // 2. 转义美元符号 \$ -> $
            if (c == '\\' && i + 1 < n && s.charAt(i + 1) == '$') {
                out.append('$');
                i += 2;
                continue;
            }

            // 3. 行内数学 \(...\)
            if (c == '\\' && i + 1 < n && s.charAt(i + 1) == '(') {
                int close = s.indexOf("\\)", i + 2);
                if (close > i + 2) {
                    int st = out.length();
                    appendMath(out, spans, s.substring(i + 2, close), 0);
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.MATH_INLINE, st, out.length()));
                    }
                    i = close + 2;
                    continue;
                }
            }

            // 4. 行内/块数学 $$...$$ 或 $...$（严格保护美元金额 $500）
            if (c == '$' && !isEscaped(s, i)) {
                if (i + 1 < n && s.charAt(i + 1) == '$') {
                    int close = s.indexOf("$$", i + 2);
                    if (close > i + 2) {
                        int st = out.length();
                        appendMath(out, spans, s.substring(i + 2, close), 0);
                        if (out.length() > st) {
                            spans.add(new SpanSpec(SpanKind.MATH_INLINE, st, out.length()));
                        }
                        i = close + 2;
                        continue;
                    }
                } else if (i + 1 < n && !Character.isWhitespace(s.charAt(i + 1))) {
                    int close = findClosingDollar(s, i + 1);
                    if (close > i + 1) {
                        String inner = s.substring(i + 1, close);
                        if (isValidInlineDollarMath(s, i, close, inner)) {
                            int st = out.length();
                            appendMath(out, spans, inner, 0);
                            if (out.length() > st) {
                                spans.add(new SpanSpec(SpanKind.MATH_INLINE, st, out.length()));
                            }
                            i = close + 1;
                            continue;
                        }
                    }
                }
            }

            // 5. 裸露在 $ 外的明确 LaTeX 命令（如 \frac{1}{2}、\sqrt{2}、\times、\le）
            if (c == '\\') {
                Matcher bm = BARE_LATEX_START.matcher(s.substring(i));
                if (bm.find()) {
                    int consumed = consumeOneBareLatexCommand(s, i, out, spans);
                    if (consumed > 0) {
                        i += consumed;
                        continue;
                    }
                }
            }

            // 6. 粗斜体 ***...***
            if (c == '*' && i + 2 < n && s.charAt(i + 1) == '*' && s.charAt(i + 2) == '*') {
                int close = s.indexOf("***", i + 3);
                if (close > i + 3) {
                    int st = out.length();
                    parseInline(out, spans, s.substring(i + 3, close));
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.BOLD, st, out.length()));
                        spans.add(new SpanSpec(SpanKind.ITALIC, st, out.length()));
                    }
                    i = close + 3;
                    continue;
                }
            }

            // 7. 粗体 **...**
            if (c == '*' && i + 1 < n && s.charAt(i + 1) == '*') {
                int close = s.indexOf("**", i + 2);
                if (close > i + 2) {
                    int st = out.length();
                    parseInline(out, spans, s.substring(i + 2, close));
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.BOLD, st, out.length()));
                    }
                    i = close + 2;
                    continue;
                }
            }

            // 8. 粗体 __...__（仅单词边界，避免 foo_bar__baz 误伤）
            if (c == '_' && i + 1 < n && s.charAt(i + 1) == '_' && isWordBoundary(s, i - 1)) {
                int close = s.indexOf("__", i + 2);
                if (close > i + 2 && isWordBoundary(s, close + 2)) {
                    int st = out.length();
                    parseInline(out, spans, s.substring(i + 2, close));
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.BOLD, st, out.length()));
                    }
                    i = close + 2;
                    continue;
                }
            }

            // 9. 删除线 ~~...~~
            if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
                int close = s.indexOf("~~", i + 2);
                if (close > i + 2) {
                    int st = out.length();
                    parseInline(out, spans, s.substring(i + 2, close));
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.STRIKETHROUGH, st, out.length()));
                    }
                    i = close + 2;
                    continue;
                }
            }

            // 10. 斜体 *...*（严防 3 * 4 * 5 乘法表达式误判）
            if (c == '*' && i + 1 < n && !Character.isWhitespace(s.charAt(i + 1))) {
                int close = findClosingSingleAsterisk(s, i + 1);
                if (close > i + 1) {
                    int st = out.length();
                    parseInline(out, spans, s.substring(i + 1, close));
                    if (out.length() > st) {
                        spans.add(new SpanSpec(SpanKind.ITALIC, st, out.length()));
                    }
                    i = close + 1;
                    continue;
                }
            }

            out.append(c);
            i++;
        }
    }

    private static int findClosingSingleAsterisk(String s, int from) {
        int n = s.length();
        for (int k = from; k < n; k++) {
            if (s.charAt(k) == '*' && !isEscaped(s, k)) {
                if (k > from && !Character.isWhitespace(s.charAt(k - 1))) {
                    // 跳过 ** 粗体边界
                    if (k + 1 < n && s.charAt(k + 1) == '*') {
                        k++;
                        continue;
                    }
                    return k;
                }
            }
        }
        return -1;
    }

    private static int findClosingDollar(String s, int from) {
        int n = s.length();
        for (int k = from; k < n; k++) {
            char ch = s.charAt(k);
            if (ch == '\n' || ch == '\r') return -1;
            if (ch == '$' && !isEscaped(s, k)) {
                return k;
            }
        }
        return -1;
    }

    private static boolean isValidInlineDollarMath(String s, int openIdx, int closeIdx, String inner) {
        if (inner.isEmpty() || Character.isWhitespace(inner.charAt(inner.length() - 1))) {
            return false;
        }
        if (closeIdx + 1 < s.length() && Character.isDigit(s.charAt(closeIdx + 1))) {
            return false;
        }
        // 以数字开头时必须含明显数学信号，防止 "$500 in Q1 and $1,200" 误判为公式
        if (Character.isDigit(inner.charAt(0))) {
            for (int i = 0; i < inner.length(); i++) {
                char ch = inner.charAt(i);
                if ("\\=^_<>±×÷".indexOf(ch) >= 0) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    private static int consumeOneBareLatexCommand(String s, int startIdx, StringBuilder out, List<SpanSpec> spans) {
        String sub = s.substring(startIdx);
        for (String cmd : FRAC_COMMANDS) {
            if (sub.startsWith(cmd) && (sub.length() == cmd.length() || !isAsciiLetter(sub.charAt(cmd.length())))) {
                int[] pos = new int[]{startIdx + cmd.length()};
                String num = readLatexGroup(s, pos, true);
                if (num != null) {
                    String den = readLatexGroup(s, pos, true);
                    if (den != null) {
                        appendFraction(out, spans, num, den, 0);
                        return pos[0] - startIdx;
                    }
                }
                return 0;
            }
        }
        if (sub.startsWith("\\sqrt") && (sub.length() == 5 || !isAsciiLetter(sub.charAt(5)))) {
            int[] pos = new int[]{startIdx + 5};
            String rootIdx = null;
            skipSpaces(s, pos);
            if (pos[0] < s.length() && s.charAt(pos[0]) == '[') {
                int close = s.indexOf(']', pos[0] + 1);
                if (close > pos[0]) {
                    rootIdx = s.substring(pos[0] + 1, close).trim();
                    pos[0] = close + 1;
                }
            }
            String inner = readLatexGroup(s, pos, true);
            if (inner != null) {
                appendSqrt(out, spans, rootIdx, inner, 0);
                return pos[0] - startIdx;
            }
            return 0;
        }
        int end = startIdx + 1;
        while (end < s.length() && isAsciiLetter(s.charAt(end))) end++;
        String name = s.substring(startIdx + 1, end);
        if (isTextWrapperCmd(name)) {
            int[] pos = new int[]{end};
            String inner = readLatexGroup(s, pos, false);
            if (inner != null) {
                int st = out.length();
                appendMath(out, spans, inner, 1);
                if ("mathbf".equals(name) || "textbf".equals(name) || "boldsymbol".equals(name)) {
                    if (out.length() > st) spans.add(new SpanSpec(SpanKind.BOLD, st, out.length()));
                }
                return pos[0] - startIdx;
            }
        }
        String mapped = LATEX_SYMBOLS.get(name);
        if (mapped != null) {
            out.append(mapped);
            return end - startIdx;
        }
        return 0;
    }

    private static void appendMath(StringBuilder out, List<SpanSpec> spans, String mathRaw, int fracDepth) {
        if (mathRaw == null || mathRaw.isEmpty()) return;
        String s = mathRaw.replaceAll("\\\\(?:left|right|big[lr]?|Big[lr]?|bigg[lr]?|Bigg[lr]?)\\s*\\.", "");
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < n) {
                String rem = s.substring(i);
                boolean matchedFrac = false;
                for (String cmd : FRAC_COMMANDS) {
                    if (rem.startsWith(cmd) && (rem.length() == cmd.length() || !isAsciiLetter(rem.charAt(cmd.length())))) {
                        int[] pos = new int[]{i + cmd.length()};
                        String num = readLatexGroup(s, pos, true);
                        String den = (num != null) ? readLatexGroup(s, pos, true) : null;
                        if (num != null && den != null) {
                            appendFraction(out, spans, num, den, fracDepth);
                            i = pos[0];
                            matchedFrac = true;
                            break;
                        }
                    }
                }
                if (matchedFrac) continue;

                if (rem.startsWith("\\sqrt") && (rem.length() == 5 || !isAsciiLetter(rem.charAt(5)))) {
                    int[] pos = new int[]{i + 5};
                    String rootIdx = null;
                    skipSpaces(s, pos);
                    if (pos[0] < n && s.charAt(pos[0]) == '[') {
                        int close = s.indexOf(']', pos[0] + 1);
                        if (close > pos[0]) {
                            rootIdx = s.substring(pos[0] + 1, close).trim();
                            pos[0] = close + 1;
                        }
                    }
                    String inner = readLatexGroup(s, pos, true);
                    if (inner != null) {
                        appendSqrt(out, spans, rootIdx, inner, fracDepth);
                        i = pos[0];
                        continue;
                    }
                }

                char next = s.charAt(i + 1);
                if (!isAsciiLetter(next)) {
                    String key = String.valueOf(next);
                    String mapped = LATEX_SYMBOLS.get(key);
                    out.append(mapped != null ? mapped : key);
                    i += 2;
                    continue;
                }

                int end = i + 1;
                while (end < n && isAsciiLetter(s.charAt(end))) end++;
                String name = s.substring(i + 1, end);

                if (isTextWrapperCmd(name)) {
                    int[] pos = new int[]{end};
                    String inner = readLatexGroup(s, pos, false);
                    if (inner != null) {
                        int st = out.length();
                        if ("text".equals(name) || "textrm".equals(name) || "textsf".equals(name) || "texttt".equals(name)) {
                            out.append(inner);
                        } else {
                            appendMath(out, spans, inner, fracDepth + 1);
                        }
                        if ("mathbf".equals(name) || "textbf".equals(name) || "boldsymbol".equals(name)) {
                            if (out.length() > st) {
                                spans.add(new SpanSpec(SpanKind.BOLD, st, out.length()));
                            }
                        }
                        i = pos[0];
                        continue;
                    }
                }
                String mapped = LATEX_SYMBOLS.get(name);
                out.append(mapped != null ? mapped : name);
                i = end;
                continue;
            }

            if ((c == '^' || c == '_') && i + 1 < n) {
                int[] pos = new int[]{i + 1};
                String scriptRaw = readScriptGroup(s, pos);
                if (scriptRaw != null && !scriptRaw.isEmpty()) {
                    boolean isSup = (c == '^');
                    String rendered = renderMathToPlainString(scriptRaw);
                    String unicode = toUnicodeScript(rendered, isSup);
                    if (unicode != null) {
                        out.append(unicode);
                    } else {
                        int st = out.length();
                        out.append(rendered);
                        if (out.length() > st) {
                            spans.add(new SpanSpec(isSup ? SpanKind.SUPERSCRIPT : SpanKind.SUBSCRIPT, st, out.length()));
                        }
                    }
                    i = pos[0];
                    continue;
                }
            }

            if (c == '{' || c == '}') {
                i++;
                continue;
            }
            out.append(c);
            i++;
        }
    }

    private static void appendFraction(StringBuilder out, List<SpanSpec> spans,
                                       String numRaw, String denRaw, int fracDepth) {
        String numPlain = renderMathToPlainString(numRaw).trim();
        String denPlain = renderMathToPlainString(denRaw).trim();
        String numWrap = needsParenInLinearFrac(numPlain) ? "(" + numPlain + ")" : numPlain;
        String denWrap = needsParenInLinearFrac(denPlain) ? "(" + denPlain + ")" : denPlain;
        String linear = numWrap + "/" + denWrap;

        int st = out.length();
        out.append(linear);
        int ed = out.length();

        boolean canStack = fracDepth == 0
                && !numPlain.isEmpty() && !denPlain.isEmpty()
                && numPlain.length() <= 28 && denPlain.length() <= 28
                && numPlain.indexOf('\n') < 0 && denPlain.indexOf('\n') < 0;
        if (canStack) {
            spans.add(new SpanSpec(SpanKind.STACKED_FRACTION, st, ed, numPlain, denPlain));
        }
    }

    private static void appendSqrt(StringBuilder out, List<SpanSpec> spans,
                                   String rootIdx, String innerRaw, int fracDepth) {
        if (rootIdx != null && !rootIdx.isEmpty()) {
            String idxPlain = renderMathToPlainString(rootIdx);
            String supIdx = toUnicodeScript(idxPlain, true);
            if (supIdx != null) {
                out.append(supIdx);
            } else {
                int st = out.length();
                out.append(idxPlain);
                spans.add(new SpanSpec(SpanKind.SUPERSCRIPT, st, out.length()));
            }
        }
        out.append("√(");
        appendMath(out, spans, innerRaw, fracDepth + 1);
        out.append(')');
    }

    private static String renderMathToPlainString(String raw) {
        StringBuilder tmp = new StringBuilder();
        List<SpanSpec> ignored = new ArrayList<>();
        appendMath(tmp, ignored, raw, 1);
        return tmp.toString();
    }

    private static boolean needsParenInLinearFrac(String s) {
        if (s.length() <= 1) return false;
        if (s.startsWith("(") && s.endsWith(")")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '+' || c == '-' || c == '−' || c == ' ' || c == '/') {
                return true;
            }
        }
        return false;
    }

    private static String toUnicodeScript(String text, boolean superscript) {
        String src = superscript ? SUPERSCRIPT_SRC : SUBSCRIPT_SRC;
        String dst = superscript ? SUPERSCRIPT_DST : SUBSCRIPT_DST;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            int idx = src.indexOf(text.charAt(i));
            if (idx < 0) return null;
            sb.append(dst.charAt(idx));
        }
        return sb.toString();
    }

    private static boolean isTextWrapperCmd(String name) {
        return "text".equals(name) || "mathrm".equals(name) || "mathbf".equals(name)
                || "mathit".equals(name) || "textbf".equals(name) || "textrm".equals(name)
                || "textsf".equals(name) || "texttt".equals(name) || "operatorname".equals(name)
                || "boldsymbol".equals(name) || "boxed".equals(name)
                || "overline".equals(name) || "underline".equals(name);
    }

    private static void skipSpaces(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) {
            pos[0]++;
        }
    }

    private static String readLatexGroup(String s, int[] pos, boolean allowSingleChar) {
        skipSpaces(s, pos);
        int i = pos[0];
        if (i >= s.length()) return null;
        if (s.charAt(i) == '{') {
            int depth = 0;
            for (int k = i; k < s.length(); k++) {
                char c = s.charAt(k);
                if (c == '{' && !isEscaped(s, k)) {
                    depth++;
                } else if (c == '}' && !isEscaped(s, k)) {
                    depth--;
                    if (depth == 0) {
                        pos[0] = k + 1;
                        return s.substring(i + 1, k);
                    }
                }
            }
            return null;
        }
        if (allowSingleChar) {
            pos[0] = i + 1;
            return String.valueOf(s.charAt(i));
        }
        return null;
    }

    private static String readScriptGroup(String s, int[] pos) {
        int i = pos[0];
        if (i >= s.length()) return null;
        if (s.charAt(i) == '{') {
            return readLatexGroup(s, pos, false);
        }
        pos[0] = i + 1;
        return String.valueOf(s.charAt(i));
    }

    private static boolean isWordBoundary(String s, int idx) {
        if (idx < 0 || idx >= s.length()) return true;
        char c = s.charAt(idx);
        return !isAsciiLetter(c) && !(c >= '0' && c <= '9') && c != '_';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isEscaped(String s, int idx) {
        int slashes = 0;
        for (int k = idx - 1; k >= 0 && s.charAt(k) == '\\'; k--) {
            slashes++;
        }
        return (slashes & 1) == 1;
    }
}
