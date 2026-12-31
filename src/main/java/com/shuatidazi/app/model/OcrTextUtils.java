package com.shuatidazi.app.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 纯 Java OCR 文本清洗、URL 规范化与错误分类工具（无 Android 依赖，便于本地单元测试）。
 */
public final class OcrTextUtils {
    public static final String DEFAULT_GLM_OCR_URL = "https://open.bigmodel.cn/api/paas/v4/layout_parsing";
    public static final String DEFAULT_ZHIPU_BASE = "https://open.bigmodel.cn/api/paas/v4/chat/completions";

    private static final Pattern NO_TEXT_REFUSAL_ZH = Pattern.compile(
            "^(?:抱歉|很抱歉|对不起|提示|说明)?[，,：:。\\s]*(?:这?张?|该|此|当前)?(?:图[片像]|画面|背景|截图)?[中里内]?"
                    + "(?:仅?展示的?是?|显示|为|看起来是|只有|是)?[^？?\\n]{0,45}?"
                    + "(?:没有任何|没有发现|没有检测到|未检测到|未发现|不包含|不含|不存在|无任何|没有可识别的?|没有可辨认的?|没有)[^？?\\n]{0,16}?"
                    + "(?:文字|文本|字符|字迹|内容)[^？?\\n]{0,30}$");

    private static final Pattern NO_TEXT_REFUSAL_EN = Pattern.compile(
            "(?i)^(?:sorry|apologies|note)?[,:.\\s]*(?:(?:this|the)\\s+(?:image|picture|screenshot|photo)\\s+"
                    + "(?:shows|is|contains|appears to be|displays)?\\s*[^?\\n]{0,60}?)?"
                    + "(?:there\\s+(?:is|are)\\s+)?(?:no\\s+|does\\s+not\\s+contain\\s+(?:any\\s+)?|contains?\\s+no\\s+)"
                    + "(?:visible\\s+|readable\\s+|recognizable\\s+|detectable\\s+)?(?:text|words|characters|letters|writing)[^?\\n]{0,40}$");

    private OcrTextUtils() {}

    public static String cleanExplainDisplay(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?is)<think>.*?</think>\\s*", "");
        int unclosedIdx = s.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (unclosedIdx >= 0) {
            s = s.substring(0, unclosedIdx);
        }
        return s.replace("**", "")
                .replace("```", "")
                .replaceAll("(?m)^#{1,6}\\s*", "");
    }

    /** 仅剥离已闭合与未闭合的 &lt;think&gt; 推理块，完整保留 Markdown 与 LaTeX 源码供富文本渲染器使用。 */
    public static String stripThinkOnly(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw.replaceAll("(?is)<think>.*?</think>\\s*", "");
        int unclosedIdx = s.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (unclosedIdx >= 0) {
            s = s.substring(0, unclosedIdx);
        }
        return s;
    }

    /** 流式输出展示：隐藏已闭合与未闭合的 <think> 块，并在仅收到推理内容时显示字数进度。 */
    public static String formatStreamingDisplay(String rawContent, int reasoningChars) {
        String s = rawContent == null ? "" : rawContent.replaceAll("(?is)<think>.*?</think>\\s*", "");
        int thinkLen = Math.max(0, reasoningChars);
        int unclosedIdx = s.toLowerCase(Locale.ROOT).indexOf("<think>");
        if (unclosedIdx >= 0) {
            thinkLen += Math.max(0, s.length() - (unclosedIdx + 7));
            s = s.substring(0, unclosedIdx);
        }
        String cleaned = cleanExplainDisplay(s).trim();
        if (!cleaned.isEmpty()) {
            return cleaned;
        }
        if (thinkLen > 0) {
            return "🧠 深度思考中（已推理 " + thinkLen + " 字）...";
        }
        return "";
    }

    /** 合并 PDF / 文献截屏中多余的硬换行（保留段落空行与常见选项/序号换行）。 */
    public static String mergeLineBreaks(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String norm = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = norm.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String cur = lines[i].trim();
            if (cur.isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.append("\n\n");
                }
                continue;
            }
            if (out.length() == 0) {
                out.append(cur);
                continue;
            }
            char prevEnd = out.charAt(out.length() - 1);
            if (prevEnd == '\n') {
                out.append(cur);
                continue;
            }
            boolean isNewItem = cur.matches("^(?:[A-Ea-e][\\.．、\\)]|\\d+[\\.．、\\)]|[（(]\\d+[）)]|[①②③④⑤⑥⑦⑧⑨⑩]|[-•*·]\\s+).*");
            if (isNewItem) {
                out.append('\n').append(cur);
                continue;
            }
            if (prevEnd == '-' && out.length() >= 2
                    && isAsciiLetter(out.charAt(out.length() - 2))
                    && isAsciiLetter(cur.charAt(0))) {
                out.deleteCharAt(out.length() - 1);
                out.append(cur);
                continue;
            }
            boolean needSpace = (isAsciiAlnumOrPunct(prevEnd) && isAsciiAlnum(cur.charAt(0)));
            if (needSpace) out.append(' ');
            out.append(cur);
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isAsciiAlnum(char c) {
        return isAsciiLetter(c) || (c >= '0' && c <= '9');
    }

    private static boolean isAsciiAlnumOrPunct(char c) {
        return isAsciiAlnum(c) || c == ',' || c == '.' || c == ';' || c == ':' || c == ')' || c == ']' || c == '?' || c == '!';
    }

    public static String normalizeModelsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return "";
        String u = rawUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/models";
        }
        if (u.endsWith("/layout_parsing")) {
            return u.substring(0, u.length() - "/layout_parsing".length()) + "/models";
        }
        if (u.endsWith("/models")) {
            return u;
        }
        return u + "/models";
    }

    public static String normalizeChatCompletionsUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return DEFAULT_ZHIPU_BASE;
        String u = rawUrl.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        if (u.endsWith("/chat/completions")) {
            return u;
        }
        if (u.endsWith("/layout_parsing")) {
            return u.substring(0, u.length() - "/layout_parsing".length()) + "/chat/completions";
        }
        return u + "/chat/completions";
    }

    public static String resolveGlmOcrUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) return DEFAULT_GLM_OCR_URL;
        String u = baseUrl.trim();
        if (u.contains("layout_parsing")) return u;
        if (u.endsWith("/chat/completions")) {
            return u.substring(0, u.length() - "/chat/completions".length()) + "/layout_parsing";
        }
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u + "/layout_parsing";
    }

    public static boolean isExplicitNoTextResponse(String rawText) {
        if (rawText == null) return false;
        String text = stripThinkAndFence(rawText);
        if (text.isEmpty()) return false;
        if (PromptTemplates.NO_TEXT_SENTINEL.equalsIgnoreCase(text)
                || "[NO_TEXT]".equalsIgnoreCase(text)
                || "NO_TEXT".equalsIgnoreCase(text)
                || "（无文字）".equals(text)
                || "(无文字)".equals(text)
                || "无文字".equals(text)) {
            return true;
        }
        if (text.length() <= 120 && !text.contains("\n")) {
            if (NO_TEXT_REFUSAL_ZH.matcher(text).matches() || NO_TEXT_REFUSAL_EN.matcher(text).matches()) {
                return true;
            }
        }
        return false;
    }

    public static String stripThinkAndFence(String rawText) {
        if (rawText == null) return "";
        String text = rawText.trim();
        text = text.replaceAll("(?s)<think>.*?</think>", "").trim();
        text = text.replace("\r\n", "\n").replace("\r", "\n");
        if (text.startsWith("```") && text.endsWith("```")) {
            int firstNl = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                String inner = text.substring(firstNl + 1, lastFence);
                if (!inner.contains("```")) {
                    text = inner.trim();
                }
            }
        }
        return text.trim();
    }

    public static String cleanOcrResult(String rawText) {
        String text = stripThinkAndFence(rawText);
        if (text.isEmpty() || isExplicitNoTextResponse(text)) {
            return "";
        }
        return normalizePlainSquareRoots(convertStackedTextFractions(latexToPlain(text)));
    }

    // ---------------- LaTeX → 可读纯文本（分数、根号、上下标等） ----------------

    private static final java.util.Map<String, String> LATEX_SYMBOLS = new java.util.HashMap<>();
    private static final Pattern LATEX_CMD = Pattern.compile("\\\\([A-Za-z]+|.)");
    private static final Pattern PLAIN_UNWRAPPED_SQRT = Pattern.compile("√([0-9A-Za-z]+(?:\\.[0-9]+)?)(?![(/])");
    private static final Pattern ARRAY_FRAC_PATTERN = Pattern.compile(
            "\\\\begin\\{array\\}\\{[clr|]+\\}\\s*(.+?)\\s*\\\\\\\\\\s*(?:\\\\(?:hline|midrule)\\s*)+(.+?)\\s*\\\\end\\{array\\}",
            Pattern.DOTALL);
    private static final Pattern STACKED_BAR_LINE = Pattern.compile(
            "^\\s*(.*?)([─━—―‒–_＿‾-]{3,})(.*?)\\s*$");
    private static final Pattern BARE_BAR_LINE = Pattern.compile(
            "^\\s*[─━—―‒–_＿‾-]{3,}\\s*$");
    private static final Pattern FORMULA_LIKE = Pattern.compile(
            "[0-9A-Za-z+−\\-×÷*/=^()√]");
    private static final String[] FRAC_COMMANDS = {"\\dfrac", "\\tfrac", "\\cfrac", "\\frac"};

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
                {"mu", "μ"}, {"pi", "π"}, {"sigma", "σ"}, {"Sigma", "Σ"}, {"lambda", "λ"},
                {"theta", "θ"}, {"omega", "ω"}, {"Omega", "Ω"}, {"sum", "Σ"},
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
        for (String[] e : kv) LATEX_SYMBOLS.put(e[0], e[1]);
    }

    private static final String SUPERSCRIPT_SRC = "0123456789+-=()n";
    private static final String SUPERSCRIPT_DST = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ";
    private static final String SUBSCRIPT_SRC = "0123456789+-=()n";
    private static final String SUBSCRIPT_DST = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₙ";
    private static final char DOLLAR_PLACEHOLDER = '\uFFF0';

    /**
     * 将模型输出中的常见 LaTeX（分数、根号、上下标等）转为无歧义纯文本，如 \frac{\sqrt{2}}{3} → √(2)/3。
     * 不含 LaTeX 标记的普通文本（以及美元金额 $500 等）原样保留。
     */
    public static String latexToPlain(String text) {
        if (text == null || text.isEmpty()) return "";
        boolean hasBackslash = text.indexOf('\\') >= 0;
        boolean hasDollar = text.indexOf('$') >= 0;
        if (!hasBackslash && !hasDollar) return text;
        if (!hasBackslash) {
            return convertDollarMathSpansOnly(text);
        }
        String protectedText = protectLiteralDollars(text);
        return latexMathToPlain(protectedText).replace(String.valueOf(DOLLAR_PLACEHOLDER), "$");
    }

    private static String convertDollarMathSpansOnly(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        int i = 0;
        while (i < n) {
            if (text.charAt(i) == '$' && !isEscaped(text, i)) {
                if (i + 1 < n && text.charAt(i + 1) == '$') {
                    int close = text.indexOf("$$", i + 2);
                    if (close > i + 2) {
                        out.append(latexMathToPlain(text.substring(i + 2, close)));
                        i = close + 2;
                        continue;
                    }
                } else if (i + 1 < n && !Character.isWhitespace(text.charAt(i + 1))) {
                    int close = findLineDollarClose(text, i + 1);
                    if (close > i + 1 && !Character.isWhitespace(text.charAt(close - 1))
                            && (close + 1 >= n || !Character.isDigit(text.charAt(close + 1)))) {
                        String inner = text.substring(i + 1, close);
                        if (hasMathOperator(inner)) {
                            out.append(latexMathToPlain(inner));
                            i = close + 1;
                            continue;
                        }
                    }
                }
            }
            out.append(text.charAt(i));
            i++;
        }
        return out.toString();
    }

    private static String protectLiteralDollars(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < n && text.charAt(i + 1) == '$' && !isEscaped(text, i)) {
                out.append(DOLLAR_PLACEHOLDER);
                i += 2;
                continue;
            }
            if (c == '$' && !(i + 1 < n && text.charAt(i + 1) == '$')
                    && !(i > 0 && text.charAt(i - 1) == '$')) {
                if (i + 1 < n && Character.isDigit(text.charAt(i + 1))) {
                    int close = findLineDollarClose(text, i + 1);
                    boolean validMath = close > i + 1
                            && !Character.isWhitespace(text.charAt(close - 1))
                            && (close + 1 >= n || !Character.isDigit(text.charAt(close + 1)))
                            && hasStrongMathSignal(text.substring(i + 1, close));
                    if (!validMath) {
                        out.append(DOLLAR_PLACEHOLDER);
                        i++;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static int findLineDollarClose(String s, int fromIdx) {
        int n = s.length();
        for (int k = fromIdx; k < n; k++) {
            char ch = s.charAt(k);
            if (ch == '\n' || ch == '\r') return -1;
            if (ch == '$' && !isEscaped(s, k)) return k;
        }
        return -1;
    }

    private static boolean hasMathOperator(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("^_=<>±×÷+-*/".indexOf(c) >= 0) return true;
        }
        return false;
    }

    private static boolean hasStrongMathSignal(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ("\\=^_<>±×÷".indexOf(c) >= 0) return true;
        }
        return false;
    }

    /**
     * 无条件将单段 LaTeX 数学源码（如 KaTeX annotation 中的 "0 + 1 = 1 = 1^2"）转为可读纯文本。
     */
    public static String latexMathToPlain(String text) {
        if (text == null || text.isEmpty()) return "";
        String s = text;
        // 去掉数学环境定界符及隐形定界符（\left. \right.）
        s = s.replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", "");
        s = s.replace("$$", "").replace("$", "");
        s = s.replaceAll("\\\\(?:left|right|big[lr]?|Big[lr]?|bigg[lr]?|Bigg[lr]?)\\s*\\.", "");
        s = s.replaceAll("\\\\(?:hspace|vspace)\\*?\\s*\\{[^{}]*\\}", " ");
        s = s.replaceAll("\\\\phantom\\s*\\{[^{}]*\\}", "");
        // \text{..} / \mathrm{..} / \boxed{..} / \overline{..} 等反复剥壳（支持轻量嵌套）
        for (int i = 0; i < 6; i++) {
            String next = s.replaceAll(
                    "\\\\(?:text|mathrm|mathbf|mathit|textbf|textrm|textit|textsf|texttt|operatorname|boldsymbol|boxed|underline|overline|mathbb|mathcal|mathfrak|mathsf|mathtt|mbox|hbox|rm|bf|it|color\\s*\\{[^{}]*\\})\\s*\\{([^{}]*)\\}",
                    "$1");
            if (next.equals(s)) break;
            s = next;
        }
        // 先将 array / \over 形式的分数规范化为 \frac{..}{..}
        s = replaceArrayFractions(s);
        s = replaceOverFractions(s);
        // 再处理根号与分数（两者内部互相递归），保证 \frac{\sqrt{2}}{3} → √(2)/3 且 \sqrt{\frac{2}{3}} → √(2/3)
        s = replaceSqrtAndFractions(s);
        // 符号；未知命令仅去掉反斜杠保留命令名
        java.util.regex.Matcher cm = LATEX_CMD.matcher(s);
        StringBuffer cb = new StringBuffer();
        while (cm.find()) {
            String name = cm.group(1);
            String r = LATEX_SYMBOLS.get(name);
            if (r == null) r = name;
            cm.appendReplacement(cb, java.util.regex.Matcher.quoteReplacement(r));
        }
        cm.appendTail(cb);
        s = cb.toString();
        // 上标与下标
        s = replaceSuperscripts(s);
        s = replaceSubscripts(s);
        return s.replaceAll(" {2,}", " ").trim();
    }

    /** 将 2 行单列分数矩阵 \begin{array}{c} NUM \\ \hline DEN \end{array} 转为 \frac{NUM}{DEN}。 */
    private static String replaceArrayFractions(String src) {
        if (src == null || !src.contains("\\begin{array}")) return src == null ? "" : src;
        java.util.regex.Matcher m = ARRAY_FRAC_PATTERN.matcher(src);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String num = m.group(1).trim();
            String den = m.group(2).trim();
            if (!num.isEmpty() && !den.isEmpty()
                    && num.indexOf('&') < 0 && den.indexOf('&') < 0
                    && !num.contains("\\\\") && !den.contains("\\\\")) {
                String rep = "\\frac{" + num + "}{" + den + "}";
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
            } else {
                m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 将 TeX \over 分数（{a+b \over c+d} 或单行未加花括号的 a+b \over c+d）规范化为 \frac{..}{..}。 */
    private static String replaceOverFractions(String src) {
        if (src == null || !src.contains("\\over")) return src == null ? "" : src;
        String s = src;
        for (int guard = 0; guard < 16; guard++) {
            int overIdx = findStandaloneOver(s, 0);
            if (overIdx < 0) break;

            // 先尝试查找包裹该 \over 的最近一对未转义 { ... }
            int openBrace = -1;
            int depth = 0;
            for (int i = overIdx - 1; i >= 0; i--) {
                char c = s.charAt(i);
                if (c == '}' && !isEscaped(s, i)) {
                    depth++;
                } else if (c == '{' && !isEscaped(s, i)) {
                    if (depth == 0) {
                        openBrace = i;
                        break;
                    }
                    depth--;
                }
            }
            int closeBrace = -1;
            if (openBrace >= 0) {
                depth = 0;
                for (int i = overIdx + 5; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c == '{' && !isEscaped(s, i)) {
                        depth++;
                    } else if (c == '}' && !isEscaped(s, i)) {
                        if (depth == 0) {
                            closeBrace = i;
                            break;
                        }
                        depth--;
                    }
                }
            }

            if (openBrace >= 0 && closeBrace > overIdx + 5) {
                String num = s.substring(openBrace + 1, overIdx).trim();
                String den = s.substring(overIdx + 5, closeBrace).trim();
                if (!num.isEmpty() && !den.isEmpty()) {
                    s = s.substring(0, openBrace) + "\\frac{" + num + "}{" + den + "}" + s.substring(closeBrace + 1);
                    continue;
                }
            }

            // 未加花括号的单行 \over：按最近的 = / 换行 / 标点边界切分
            int left = overIdx;
            while (left > 0) {
                char c = s.charAt(left - 1);
                if (c == '=' || c == '\n' || c == ';' || c == '；' || c == ',' || c == '，' || c == '。') break;
                left--;
            }
            int right = overIdx + 5;
            while (right < s.length()) {
                char c = s.charAt(right);
                if (c == '=' || c == '\n' || c == ';' || c == '；' || c == ',' || c == '，' || c == '。') break;
                right++;
            }
            String num = s.substring(left, overIdx).trim();
            String den = s.substring(overIdx + 5, right).trim();
            if (!num.isEmpty() && !den.isEmpty()) {
                s = s.substring(0, left) + (left > 0 ? " " : "") + "\\frac{" + num + "}{" + den + "}" + s.substring(right);
            } else {
                break;
            }
        }
        return s;
    }

    private static int findStandaloneOver(String s, int fromIndex) {
        int idx = fromIndex;
        while (idx < s.length()) {
            int pos = s.indexOf("\\over", idx);
            if (pos < 0) return -1;
            int after = pos + 5;
            if (after >= s.length() || !isAsciiLetter(s.charAt(after))) {
                return pos;
            }
            idx = after;
        }
        return -1;
    }

    /**
     * 恢复被识别成 3 行纯文本上下结构的分数：
     * 第 i-1 行为分子、第 i 行为横线（可带前置 "增长率 =" 与后置 "× 100%"）、第 i+1 行为分母。
     * 严格排除 Markdown 表格、标题、引用、列表、句末标点与独立分割线。
     */
    public static String convertStackedTextFractions(String text) {
        if (text == null || text.isEmpty() || text.indexOf('\n') < 0) {
            return text == null ? "" : text;
        }
        String[] lines = text.split("\n", -1);
        if (lines.length < 3) return text;

        java.util.List<String> out = new java.util.ArrayList<>(lines.length);
        boolean prevConsumedAsDenom = false;
        for (int i = 0; i < lines.length; i++) {
            String cur = lines[i];
            if (i > 0 && i + 1 < lines.length && !prevConsumedAsDenom) {
                java.util.regex.Matcher m = STACKED_BAR_LINE.matcher(cur);
                if (m.matches()) {
                    String prefix = m.group(1).trim();
                    String bar = m.group(2);
                    String suffix = m.group(3).trim();
                    if (isUniformBar(bar)
                            && isValidPrefixForBar(prefix)
                            && isValidSuffixForBar(suffix)) {
                        String num = lines[i - 1].trim();
                        String den = lines[i + 1].trim();
                        boolean asciiBar = (bar.charAt(0) == '-');
                        if (isValidStackedSide(num) && isValidStackedSide(den)
                                && (!asciiBar || (FORMULA_LIKE.matcher(num).find() && FORMULA_LIKE.matcher(den).find()))) {
                            String nn = isSimpleFractionOperand(num) ? num : "(" + num + ")";
                            String dd = isSimpleFractionOperand(den) ? den : "(" + den + ")";
                            String combined = (prefix.isEmpty() ? "" : prefix + " ")
                                    + nn + "/" + dd
                                    + (suffix.isEmpty() ? "" : " " + suffix);
                            out.set(out.size() - 1, combined);
                            i++; // 跳过已合并的分母行
                            prevConsumedAsDenom = true;
                            continue;
                        }
                    }
                }
            }
            out.add(cur);
            prevConsumedAsDenom = false;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(out.get(i));
        }
        return sb.toString();
    }

    private static boolean isUniformBar(String bar) {
        if (bar == null || bar.length() < 3) return false;
        char first = bar.charAt(0);
        for (int i = 1; i < bar.length(); i++) {
            if (bar.charAt(i) != first) return false;
        }
        return true;
    }

    private static boolean isValidPrefixForBar(String prefix) {
        if (prefix.isEmpty()) return true;
        if (prefix.indexOf('|') >= 0) return false;
        char last = prefix.charAt(prefix.length() - 1);
        return "=≈≠<>≤≥+-×÷*/·:：(（[【".indexOf(last) >= 0;
    }

    private static boolean isValidSuffixForBar(String suffix) {
        if (suffix.isEmpty()) return true;
        if (suffix.indexOf('|') >= 0) return false;
        char first = suffix.charAt(0);
        return "=≈≠<>≤≥+-×÷*/·%％)）]】,，。；;、".indexOf(first) >= 0;
    }

    private static boolean isValidStackedSide(String s) {
        if (s == null || s.isEmpty() || s.length() > 120) return false;
        if (s.indexOf('|') >= 0) return false;
        if (BARE_BAR_LINE.matcher(s).matches()) return false;
        if (s.startsWith("#") || s.startsWith(">") || s.startsWith("- ")
                || s.startsWith("* ") || s.startsWith("• ") || s.startsWith("· ")) {
            return false;
        }
        char last = s.charAt(s.length() - 1);
        return "。！？；：!?;:".indexOf(last) < 0;
    }

    /** 对明确不含歧义的独立纯文本根号（如 √2 + √3）补齐括号为 √(2) + √(3)；紧接 '(' 或 '/' 时不动。 */
    public static String normalizePlainSquareRoots(String text) {
        if (text == null || text.isEmpty() || text.indexOf('√') < 0) return text == null ? "" : text;
        return PLAIN_UNWRAPPED_SQRT.matcher(text).replaceAll("√($1)");
    }

    private static String replaceSqrtAndFractions(String src) {
        String s = src;
        for (int guard = 0; guard < 12; guard++) {
            String prev = s;
            s = replaceSqrt(s);
            s = replaceFractions(s);
            if (s.equals(prev)) break;
        }
        return s;
    }

    private static String replaceFractions(String src) {
        String s = src;
        int cursor = 0;
        for (int guard = 0; guard < 50; guard++) {
            int[] found = indexOfFracCommand(s, cursor);
            if (found == null) break;
            int idx = found[0];
            int cmdLen = found[1];
            int[] num = readLatexArg(s, idx + cmdLen);
            if (num == null) {
                cursor = idx + cmdLen;
                continue;
            }
            int[] den = readLatexArg(s, num[2]);
            if (den == null) {
                cursor = idx + cmdLen;
                continue;
            }
            String n = s.substring(num[0], num[1]).replaceAll("\\s*\\n\\s*", " ").trim();
            String d = s.substring(den[0], den[1]).replaceAll("\\s*\\n\\s*", " ").trim();
            // 若分子分母里还有嵌套 \sqrt / \frac，先递归处理
            n = replaceSqrtAndFractions(n);
            d = replaceSqrtAndFractions(d);
            boolean prevIsDigit = idx > 0 && Character.isDigit(s.charAt(idx - 1));
            String frac;
            if (prevIsDigit && isPlainInt(n) && isPlainInt(d)) {
                frac = "又" + n + "/" + d; // 带分数：1\frac{1}{2} → 1又1/2
            } else {
                String nn = isSimpleFractionOperand(n) ? n : "(" + n + ")";
                String dd = isSimpleFractionOperand(d) ? d : "(" + d + ")";
                frac = nn + "/" + dd;
                if (idx > 0) {
                    char p = s.charAt(idx - 1);
                    if (isAsciiAlnum(p) || p == ')') frac = "(" + frac + ")";
                }
            }
            s = s.substring(0, idx) + frac + s.substring(den[2]);
            cursor = idx + frac.length();
        }
        return s;
    }

    /** 返回 {命令起始下标, 命令长度}，确保命令后不紧跟英文字母。 */
    private static int[] indexOfFracCommand(String s, int fromIndex) {
        int bestIdx = -1;
        int bestLen = 0;
        for (String cmd : FRAC_COMMANDS) {
            int search = Math.max(0, fromIndex);
            while (search < s.length()) {
                int i = s.indexOf(cmd, search);
                if (i < 0) break;
                int after = i + cmd.length();
                if (after >= s.length() || !isAsciiLetter(s.charAt(after))) {
                    if (bestIdx < 0 || i < bestIdx) {
                        bestIdx = i;
                        bestLen = cmd.length();
                    }
                    break;
                }
                search = after;
            }
        }
        return bestIdx >= 0 ? new int[]{bestIdx, bestLen} : null;
    }

    /** 读取 LaTeX 参数，返回 {内容起始, 内容结束, 参数后下标}；支持花括号组、单命令及简写单字符（如 \frac12）。 */
    private static int[] readLatexArg(String s, int start) {
        int p = start;
        while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++;
        if (p >= s.length()) return null;
        if (s.charAt(p) == '{' && !isEscaped(s, p)) {
            int[] g = readBraceGroup(s, p);
            if (g == null) return null;
            return new int[]{g[0] + 1, g[1] - 1, g[1]};
        }
        if (s.charAt(p) == '\\') {
            int q = p + 1;
            if (q < s.length() && isAsciiLetter(s.charAt(q))) {
                while (q < s.length() && isAsciiLetter(s.charAt(q))) q++;
            } else if (q < s.length()) {
                q++;
            }
            return new int[]{p, q, q};
        }
        return new int[]{p, p + 1, p + 1};
    }

    private static boolean isEscaped(String s, int idx) {
        int bs = 0;
        for (int i = idx - 1; i >= 0 && s.charAt(i) == '\\'; i--) bs++;
        return (bs & 1) == 1;
    }

    /** 返回 {左括号下标, 右括号之后下标}，跳过转义花括号；括号不匹配返回 null。 */
    private static int[] readBraceGroup(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' && !isEscaped(s, i)) depth++;
            else if (c == '}' && !isEscaped(s, i)) {
                depth--;
                if (depth == 0) return new int[]{open, i + 1};
            }
        }
        return null;
    }

    private static boolean isPlainInt(String t) {
        return !t.isEmpty() && t.matches("\\d+");
    }

    private static boolean isSimpleToken(String t) {
        return !t.isEmpty() && t.matches("[\\p{L}\\p{N}_.·%°]+");
    }

    /**
     * 判断分数分子/分母是否自带清晰边界（单 token、已有一对匹配外括号、或单个完整根号如 √(2)/³√(a+b)），
     * 避免产生冗余双括号同时保证 √(a)/b 与 √(a/b) 绝不混淆。
     */
    private static boolean isSimpleFractionOperand(String t) {
        if (t == null || t.isEmpty()) return false;
        if (isSimpleToken(t)) return true;
        if (hasMatchingOuterParens(t)) return true;
        int rootIdx = t.indexOf('√');
        if (rootIdx >= 0 && rootIdx + 1 < t.length() && t.charAt(rootIdx + 1) == '(') {
            String prefix = t.substring(0, rootIdx);
            boolean validPrefix = prefix.isEmpty() || isSuperscriptOnly(prefix);
            if (validPrefix && hasMatchingOuterParens(t.substring(rootIdx + 1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMatchingOuterParens(String s) {
        if (s == null || s.length() < 2 || s.charAt(0) != '(' || s.charAt(s.length() - 1) != ')') {
            return false;
        }
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0 && i < s.length() - 1) return false;
            }
        }
        return depth == 0;
    }

    private static boolean isSuperscriptOnly(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (SUPERSCRIPT_DST.indexOf(s.charAt(i)) < 0) return false;
        }
        return !s.isEmpty();
    }

    private static String toMappedScript(String body, String src, String dst) {
        if (body == null || body.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            int k = src.indexOf(body.charAt(i));
            if (k < 0) return null;
            sb.append(dst.charAt(k));
        }
        return sb.toString();
    }

    private static String replaceSqrt(String src) {
        String s = src;
        for (int guard = 0; guard < 50; guard++) {
            int idx = s.indexOf("\\sqrt");
            if (idx < 0) break;
            int p = idx + 5;
            String rootPrefix = "";
            while (p < s.length() && s.charAt(p) == ' ') p++;
            if (p < s.length() && s.charAt(p) == '[') { // \sqrt[n]{x} 形式：转为 ³√(x) / ⁿ√(x)
                int close = s.indexOf(']', p);
                if (close < 0) break;
                String deg = s.substring(p + 1, close).trim();
                if (!deg.isEmpty() && !"2".equals(deg)) {
                    String sup = toMappedScript(deg, SUPERSCRIPT_SRC, SUPERSCRIPT_DST);
                    rootPrefix = (sup != null) ? sup : ("(" + deg + ")次");
                }
                p = close + 1;
                while (p < s.length() && s.charAt(p) == ' ') p++;
            }
            String inner;
            int endPos;
            if (p < s.length() && s.charAt(p) == '{') {
                int[] g = readBraceGroup(s, p);
                if (g == null) break;
                inner = s.substring(g[0] + 1, g[1] - 1).trim();
                endPos = g[1];
            } else if (p < s.length() && Character.isLetterOrDigit(s.charAt(p))) {
                // 兼容省略花括号的 \sqrt 2 / \sqrt x
                int q = p + 1;
                if (Character.isDigit(s.charAt(p))) {
                    while (q < s.length() && (Character.isDigit(s.charAt(q)) || s.charAt(q) == '.')) q++;
                }
                inner = s.substring(p, q);
                endPos = q;
            } else {
                break;
            }
            inner = replaceSqrtAndFractions(inner);
            while (hasMatchingOuterParens(inner)) {
                inner = inner.substring(1, inner.length() - 1).trim();
            }
            String rep = rootPrefix + "√(" + inner + ")";
            s = s.substring(0, idx) + rep + s.substring(endPos);
        }
        return s;
    }

    private static String replaceSuperscripts(String src) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\^\\{([^{}]*)\\}|\\^([0-9nA-Za-z])").matcher(src);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String body = m.group(1) != null ? m.group(1).trim() : m.group(2);
            String sup = toMappedScript(body, SUPERSCRIPT_SRC, SUPERSCRIPT_DST);
            String rep = (sup != null) ? sup : "^" + (body.length() == 1 ? body : "(" + body + ")");
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceSubscripts(String src) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("_\\{([^{}]*)\\}|_([0-9n])").matcher(src);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String body = m.group(1) != null ? m.group(1).trim() : m.group(2);
            String sub = toMappedScript(body, SUBSCRIPT_SRC, SUBSCRIPT_DST);
            String rep = (sub != null) ? sub : m.group(0);
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static boolean isRetryableError(int code, String errBody) {
        if (code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504) {
            return true;
        }
        if (errBody == null) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return errBody.contains("访问量过大")
                || errBody.contains("并发")
                || errBody.contains("繁忙")
                || errBody.contains("1302")
                || errBody.contains("1305")
                || lower.contains("rate limit")
                || lower.contains("too many")
                || lower.contains("overload")
                || lower.contains("high demand")
                || lower.contains("unavailable")
                || lower.contains("try again later")
                || lower.contains("quota");
    }

    public static boolean isTransientHighDemandError(int code, String errBody) {
        if (code == 503) return true;
        if (errBody == null) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return lower.contains("high demand")
                || lower.contains("unavailable")
                || lower.contains("overload")
                || lower.contains("try again later")
                || errBody.contains("繁忙")
                || errBody.contains("访问量过大");
    }

    /** 魔搭等渠道：模型在列表里能拉到，但当前没有可用的推理服务（"has no provider supported"）。 */
    public static boolean isNoProviderError(String errBody) {
        if (errBody == null) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return lower.contains("no provider");
    }

    public static boolean isModelNotFoundError(int code, String errBody) {
        if (code == 404) return true;
        if (errBody == null) return false;
        if (isNoProviderError(errBody)) return true;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return lower.contains("model_not_found")
                || lower.contains("model not found")
                || (lower.contains("not found") && lower.contains("model"))
                || lower.contains("does not exist")
                || lower.contains("deprecated");
    }

    /** 判断 400/422 报错是否为纯文本模型拒收图片输入。 */
    public static boolean isVisionUnsupportedError(int code, String errBody) {
        if (code != 400 && code != 422 && code != 500) return false;
        if (errBody == null) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return lower.contains("does not support image")
                || lower.contains("not support image")
                || lower.contains("image input") && (lower.contains("not support") || lower.contains("unsupported"))
                || lower.contains("image_url") && (lower.contains("not support") || lower.contains("unsupported") || lower.contains("invalid"))
                || lower.contains("multimodal") && (lower.contains("not support") || lower.contains("unsupported"))
                || lower.contains("vision") && (lower.contains("not support") || lower.contains("unsupported"))
                || lower.contains("cannot process image")
                || lower.contains("not a multimodal")
                || errBody.contains("不支持图片")
                || errBody.contains("不支持图像")
                || errBody.contains("不支持多模态");
    }

    /**
     * 判断 400 报错是否可能由可选思考参数（enable_thinking / reasoning_effort / thinking）引起。
     * 注意：Google OpenAI 兼容接口拒绝 reasoning_effort 时常只返回泛化的 "Request contains an invalid argument" (INVALID_ARGUMENT)。
     */
    public static boolean isThinkingParamRejectedError(int code, String errBody) {
        if (code != 400 && code != 422) return false;
        if (errBody == null) return false;
        if (isVisionUnsupportedError(code, errBody)) return false;
        String lower = errBody.toLowerCase(Locale.ROOT);
        return lower.contains("enable_thinking")
                || lower.contains("reasoning_effort")
                || lower.contains("thinking")
                || lower.contains("invalid_argument")
                || lower.contains("invalid argument")
                || lower.contains("unsupported")
                || lower.contains("unknown field")
                || lower.contains("unrecognized");
    }

    public static String formatFriendlyApiError(String providerName, String modelLabel, int code, String rawBody) {
        String brief = rawBody == null ? "" : rawBody.trim().replaceAll("\\s+", " ");
        if (brief.length() > 160) brief = brief.substring(0, 160) + "…";
        String target = (modelLabel != null && !modelLabel.isEmpty())
                ? (providerName + " · " + modelLabel)
                : providerName;
        if (code == 401) {
            return target + " API Key 无效或已过期 (401)";
        }
        if (code == 403) {
            return target + " 无访问权限或地区受限 (403)";
        }
        if (isNoProviderError(rawBody)) {
            return target + " 该模型当前没有可用的推理服务 (no provider)，可能仅有模型页但未开放 API，请换用其他模型";
        }
        if (isModelNotFoundError(code, rawBody)) {
            return target + " 模型不存在或已下线 (" + code + ")，请在模型管理中同步/替换";
        }
        if (isVisionUnsupportedError(code, rawBody)) {
            return target + " 不支持图片输入，请在模型管理中将其能力改为「纯文本」";
        }
        if (isTransientHighDemandError(code, rawBody)) {
            return target + " 当前高峰繁忙 (" + code + ")，属服务端临时拥堵，已进入短时冷却，请切换其他模型或稍后重试";
        }
        if (code == 429) {
            return target + " 请求限流或免费额度暂满 (429)，已进入短时冷却";
        }
        if (code == 400) {
            return target + " 参数不兼容 (400)" + (brief.isEmpty() ? "" : ": " + brief);
        }
        return target + " 接口报错(" + code + ")" + (brief.isEmpty() ? "" : ": " + brief);
    }

    /** 根据模型 ID 判断是否可能是视觉/多模态/OCR 模型（用于批量拉取 /v1/models 时置顶推荐）。 */
    public static boolean isLikelyVisionModelId(String modelId) {
        if (modelId == null) return false;
        String low = modelId.toLowerCase(Locale.ROOT);
        if (low.contains("gpt-oss")) return false;
        return low.contains("vl")
                || low.contains("vision")
                || low.contains("ocr")
                || low.contains("gemini")
                || low.contains("gemma-3")
                || low.contains("gemma-4")
                || low.contains("glm-4v")
                || low.contains("glm-4.1v")
                || low.contains("glm-4.5v")
                || low.contains("glm-4.6v")
                || low.contains("gpt-4o")
                || low.contains("gpt-4.1")
                || low.contains("gpt-5")
                || low.contains("claude-3")
                || low.contains("claude-4")
                || low.contains("qwen3.5")
                || low.contains("qwen3.8")
                || low.contains("qwen4")
                || low.contains("llama-4-scout")
                || low.contains("llama-4-maverick")
                || low.contains("pixtral")
                || low.contains("llava")
                || low.contains("minicpm-v")
                || low.contains("omni");
    }

    /** 自动为模型 ID 生成简洁短名。 */
    public static String deriveShortLabel(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) return "";
        String id = modelId.trim();
        int slash = id.lastIndexOf('/');
        String base = (slash >= 0 && slash < id.length() - 1) ? id.substring(slash + 1) : id;
        if (base.length() > 24) {
            base = base.substring(0, 24);
        }
        return base;
    }
}
