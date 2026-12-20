package com.shuatidazi.app.clipboard;

import com.shuatidazi.app.model.OcrTextUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 剪贴板/选中文本清洗引擎（无 Android 依赖，便于本地单元测试）。
 *
 * 重点解决：
 * 1. Google AI Studio 等网页 KaTeX / MathJax 复制时产生的加粗标题等富文本样式、以及公式/数字重复两次的问题；
 * 2. Obsidian 阅读 PDF 复制时末尾自带的 [[xxx.pdf#page=...]] 来源链接与整段 "> " 引用前缀；
 * 3. 右键仅拿到纯文本（无 HTML）时的重复公式与断行代码围栏兜底恢复。
 */
public final class ClipboardTextCleaner {
    private ClipboardTextCleaner() {}

    // Obsidian PDF 来源标注（Wikilink 与 Markdown Link 两种格式）
    private static final Pattern OBSIDIAN_PDF_WIKILINK_LINE =
            Pattern.compile("(?i)^\\s*\\[\\[[^\\]]*\\.pdf#[^\\]]*\\]\\]\\s*$");
    private static final Pattern OBSIDIAN_PDF_MDLINK_LINE =
            Pattern.compile("(?i)^\\s*\\[[^\\]]*\\]\\([^\\)]*\\.pdf#[^\\)]*\\)\\s*$");
    private static final Pattern OBSIDIAN_PDF_TRAILING_INLINE =
            Pattern.compile("(?i)(?:\\s+(?:\\[\\[[^\\]]*\\.pdf#[^\\]]*\\]\\]|\\[[^\\]]*\\]\\([^\\)]*\\.pdf#[^\\)]*\\)))+\\s*$");

    // Google AI Studio 粘贴到 Markdown 后常见的破损公式代码围栏：
    // 例 1：反过来也一样：从\n\n```\n00\n```\n\n开始
    private static final Pattern BROKEN_INLINE_MATH_FENCE =
            Pattern.compile("([^\\n])\\n{1,2}[ \\t]*```[ \\t]*\\n[ \\t]*([^\\n`]{1,120})\\n[ \\t]*```[ \\t]*\\n{1,2}([^\\n])");
    // 例 2：- ```\n    0+1=1=120+1=1=12\n    ```
    private static final Pattern BROKEN_BULLET_MATH_FENCE =
            Pattern.compile("(?m)^([ \\t]*(?:[-*•]|\\d+\\.)[ \\t]+)```[ \\t]*\\n[ \\t]*([^\\n`]{1,160})\\n[ \\t]*```[ \\t]*$");
    // 例 3：独立单行公式围栏 ```\n0+1=1=120+1=1=12\n```
    private static final Pattern BROKEN_STANDALONE_MATH_FENCE =
            Pattern.compile("(?m)^[ \\t]*```[ \\t]*\\n[ \\t]*([^\\n`]{1,160})\\n[ \\t]*```[ \\t]*$");

    private static final Pattern ANNOTATION_TEX =
            Pattern.compile("(?is)<annotation\\b[^>]*encoding\\s*=\\s*[\"']application/x-tex[\"'][^>]*>(.*?)</annotation>");
    private static final Pattern ANNOTATION_ANY =
            Pattern.compile("(?is)<annotation\\b[^>]*>(.*?)</annotation>");
    private static final Pattern DATA_LATEX_ATTR =
            Pattern.compile("(?is)\\bdata-(?:latex|tex|math)\\s*=\\s*\"([^\"]+)\"|\\bdata-(?:latex|tex|math)\\s*=\\s*'([^']+)'");

    private static final Pattern HTML_ENTITY =
            Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);");

    private static final Pattern MATH_OP_PATTERN =
            Pattern.compile("[+\\-−=×÷/^√<>≤≥±≈≠%]");
    private static final Pattern BULLET_PREFIX =
            Pattern.compile("^([ \\t]*(?:[-*•·]|\\d+[.、)])[ \\t]+)(.+)$");

    private static final String SUP_TO_ASCII_SRC = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₙ";
    private static final String SUP_TO_ASCII_DST = "0123456789+-=()n0123456789+-=()n";

    /**
     * 综合清洗剪贴板内容：优先在存在 KaTeX/MathJax HTML 时精准解析公式源码，
     * 否则使用纯文本路径并剥离富文本/Obsidian PDF 来源/重复公式。
     */
    public static String clean(String plainText, String htmlText) {
        String plain = plainText == null ? "" : plainText;
        String html = htmlText == null ? "" : htmlText;

        if (!html.isEmpty() && (containsMathHtml(html) || plain.trim().isEmpty())) {
            String fromHtml = extractPlainTextFromHtml(html);
            if (!fromHtml.trim().isEmpty()) {
                return cleanPlainText(fromHtml);
            }
        }
        return cleanPlainText(plain);
    }

    /** 仅有纯文本时的清洗入口（如右键 ACTION_PROCESS_TEXT 或无 HTML 剪贴板）。 */
    public static String cleanPlainText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = normalizeBaseChars(raw);
        s = stripObsidianPdfCitation(s);
        s = repairBrokenMarkdownMathFences(s);
        s = deduplicatePlainMathLines(s);
        return tidyWhitespace(s);
    }

    public static boolean containsMathHtml(String html) {
        if (html == null || html.isEmpty()) return false;
        String low = html.toLowerCase(Locale.ROOT);
        return low.contains("katex")
                || low.contains("application/x-tex")
                || low.contains("<math")
                || low.contains("mjx-container")
                || low.contains("mjx-assistive-mml")
                || low.contains("data-latex=")
                || low.contains("math/tex");
    }

    // ---------------- HTML → 干净纯文本（含 KaTeX / MathJax 公式无损提取） ----------------

    static String extractPlainTextFromHtml(String rawHtml) {
        if (rawHtml == null || rawHtml.isEmpty()) return "";
        String s = rawHtml;
        // 去掉注释（含 StartFragment / EndFragment）
        s = s.replaceAll("(?s)<!--.*?-->", "");
        // 去掉 head / style / 非公式 script
        s = s.replaceAll("(?is)<head\\b[^>]*>.*?</head>", "");
        s = s.replaceAll("(?is)<style\\b[^>]*>.*?</style>", "");
        s = replaceMathTexScripts(s);
        s = s.replaceAll("(?is)<script\\b[^>]*>.*?</script>", "");
        s = s.replaceAll("(?is)<noscript\\b[^>]*>.*?</noscript>", "");

        // 1. MathJax 容器（优先提取 TeX，否则移除辅助朗读层）
        s = replaceBalancedElement(s, "mjx-container", null, ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "mjx-assistive-mml", null, inner -> "");

        // 2. Google AI Studio / KaTeX 容器（先匹配外层自定义标签与 katex-display，再匹配 katex）
        s = replaceBalancedElement(s, "ms-katex", null, ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "span", "katex-display", ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "div", "katex-display", ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "span", "katex", ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "div", "katex", ClipboardTextCleaner::renderMathElement);
        // 若仅选中了 katex-mathml 片段或独立 <math> 标签
        s = replaceBalancedElement(s, "span", "katex-mathml", ClipboardTextCleaner::renderMathElement);
        s = replaceBalancedElement(s, "math", null, ClipboardTextCleaner::renderMathElement);

        // 3. 将剩余 HTML 结构化转为自然纯文本（去加粗/标题/颜色，保留段落与列表）
        return htmlStructureToPlain(s);
    }

    private static String replaceMathTexScripts(String html) {
        Pattern p = Pattern.compile("(?is)<script\\b[^>]*type\\s*=\\s*[\"']math/tex[^\"']*[\"'][^>]*>(.*?)</script>");
        Matcher m = p.matcher(html);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tex = unescapeHtml(m.group(1)).trim();
            String plain = OcrTextUtils.latexMathToPlain(tex);
            m.appendReplacement(sb, Matcher.quoteReplacement(plain));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String renderMathElement(String fullElement) {
        if (fullElement == null || fullElement.isEmpty()) return "";
        // 优先 1：<annotation encoding="application/x-tex">...</annotation>
        Matcher m = ANNOTATION_TEX.matcher(fullElement);
        if (m.find()) {
            String tex = unescapeHtml(m.group(1)).trim();
            if (!tex.isEmpty()) {
                return OcrTextUtils.latexMathToPlain(tex);
            }
        }
        // 优先 2：任意 <annotation>...</annotation>
        m = ANNOTATION_ANY.matcher(fullElement);
        if (m.find()) {
            String tex = unescapeHtml(m.group(1)).trim();
            if (!tex.isEmpty()) {
                return OcrTextUtils.latexMathToPlain(tex);
            }
        }
        // 优先 3：data-latex / data-tex 属性
        m = DATA_LATEX_ATTR.matcher(fullElement);
        if (m.find()) {
            String tex = m.group(1) != null ? m.group(1) : m.group(2);
            tex = unescapeHtml(tex).trim();
            if (!tex.isEmpty()) {
                return OcrTextUtils.latexMathToPlain(tex);
            }
        }
        // 兜底：若存在 katex-mathml 与 katex-html 并存但缺 annotation，删掉 katex-mathml 仅保留可见层
        String stripped = replaceBalancedElement(fullElement, "span", "katex-mathml", x -> "");
        stripped = replaceBalancedElement(stripped, "math", null, x -> "");
        if (stripped.trim().isEmpty()) {
            stripped = fullElement;
        }
        String text = unescapeHtml(stripped.replaceAll("(?s)<[^>]+>", "")).replaceAll("\\s+", " ").trim();
        return deduplicateMathToken(text, false);
    }

    private interface ElementReplacer {
        String replace(String fullElement);
    }

    /**
     * 基于栈深度的平衡 HTML 标签替换（解决 <span class="katex"> 内多层嵌套 <span> 导致正则截断的问题）。
     */
    private static String replaceBalancedElement(
            String html,
            String tagName,
            String requiredClassToken,
            ElementReplacer replacer) {
        if (html == null || html.isEmpty()) return "";
        String lower = html.toLowerCase(Locale.ROOT);
        String openNeedle = "<" + tagName.toLowerCase(Locale.ROOT);
        String closeNeedle = "</" + tagName.toLowerCase(Locale.ROOT);
        if (!lower.contains(openNeedle)) return html;

        StringBuilder out = new StringBuilder(html.length());
        int pos = 0;
        int len = html.length();

        while (pos < len) {
            int start = indexOfTagOpen(lower, openNeedle, pos);
            if (start < 0) {
                out.append(html, pos, len);
                break;
            }
            int tagEnd = findTagCloseBracket(html, start);
            if (tagEnd < 0) {
                out.append(html, pos, len);
                break;
            }
            String openTag = html.substring(start, tagEnd + 1);
            boolean classMatches = (requiredClassToken == null) || hasHtmlClass(openTag, requiredClassToken);
            if (!classMatches) {
                out.append(html, pos, tagEnd + 1);
                pos = tagEnd + 1;
                continue;
            }

            // 自闭合标签直接替换
            if (openTag.endsWith("/>")) {
                out.append(html, pos, start);
                out.append(replacer.replace(openTag));
                pos = tagEnd + 1;
                continue;
            }

            // 扫描平衡闭合标签
            int depth = 1;
            int scan = tagEnd + 1;
            int matchEnd = -1;
            while (scan < len && depth > 0) {
                int nextOpen = indexOfTagOpen(lower, openNeedle, scan);
                int nextClose = indexOfTagClose(lower, closeNeedle, scan);
                if (nextClose < 0) {
                    break;
                }
                if (nextOpen >= 0 && nextOpen < nextClose) {
                    int nestedEnd = findTagCloseBracket(html, nextOpen);
                    if (nestedEnd < 0) break;
                    if (!html.substring(nextOpen, nestedEnd + 1).endsWith("/>")) {
                        depth++;
                    }
                    scan = nestedEnd + 1;
                } else {
                    int closeEnd = findTagCloseBracket(html, nextClose);
                    if (closeEnd < 0) break;
                    depth--;
                    scan = closeEnd + 1;
                    if (depth == 0) {
                        matchEnd = scan;
                    }
                }
            }

            if (matchEnd > start) {
                out.append(html, pos, start);
                out.append(replacer.replace(html.substring(start, matchEnd)));
                pos = matchEnd;
            } else {
                // 未闭合保护：跳过当前起始标签继续
                out.append(html, pos, tagEnd + 1);
                pos = tagEnd + 1;
            }
        }
        return out.toString();
    }

    private static int indexOfTagOpen(String lowerHtml, String openNeedle, int from) {
        int nLen = openNeedle.length();
        int idx = lowerHtml.indexOf(openNeedle, from);
        while (idx >= 0) {
            int after = idx + nLen;
            if (after >= lowerHtml.length()) return -1;
            char c = lowerHtml.charAt(after);
            if (c == '>' || c == '/' || Character.isWhitespace(c)) {
                return idx;
            }
            idx = lowerHtml.indexOf(openNeedle, idx + 1);
        }
        return -1;
    }

    private static int indexOfTagClose(String lowerHtml, String closeNeedle, int from) {
        int nLen = closeNeedle.length();
        int idx = lowerHtml.indexOf(closeNeedle, from);
        while (idx >= 0) {
            int after = idx + nLen;
            if (after >= lowerHtml.length()) return -1;
            char c = lowerHtml.charAt(after);
            if (c == '>' || Character.isWhitespace(c)) {
                return idx;
            }
            idx = lowerHtml.indexOf(closeNeedle, idx + 1);
        }
        return -1;
    }

    private static int findTagCloseBracket(String html, int start) {
        char quote = 0;
        for (int i = start; i < html.length(); i++) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else {
                if (c == '"' || c == '\'') quote = c;
                else if (c == '>') return i;
            }
        }
        return -1;
    }

    private static boolean hasHtmlClass(String openTag, String targetClass) {
        Matcher m = Pattern.compile("(?is)\\bclass\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").matcher(openTag);
        if (!m.find()) return false;
        String val = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
        if (val == null) return false;
        String[] tokens = val.trim().split("\\s+");
        for (String t : tokens) {
            if (targetClass.equalsIgnoreCase(t)) return true;
        }
        return false;
    }

    /** 将不含公式噪音的 HTML 结构转为简洁纯文本。 */
    private static String htmlStructureToPlain(String html) {
        StringBuilder out = new StringBuilder(html.length());
        Deque<Integer> listStack = new ArrayDeque<>(); // 0 = ul, >=1 = ol 下一个序号
        int preDepth = 0;
        int len = html.length();
        int i = 0;

        while (i < len) {
            char c = html.charAt(i);
            if (c == '<') {
                int end = findTagCloseBracket(html, i);
                if (end < 0) {
                    out.append(c);
                    i++;
                    continue;
                }
                String rawTag = html.substring(i + 1, end).trim();
                boolean isClose = rawTag.startsWith("/");
                if (isClose) rawTag = rawTag.substring(1).trim();
                String tagName = extractTagName(rawTag);

                switch (tagName) {
                    case "br":
                        out.append('\n');
                        break;
                    case "pre":
                        if (!isClose) {
                            ensureNewline(out, 1);
                            preDepth++;
                        } else {
                            if (preDepth > 0) preDepth--;
                            ensureNewline(out, 2);
                        }
                        break;
                    case "ul":
                        if (!isClose) {
                            ensureNewline(out, 1);
                            listStack.push(0);
                        } else {
                            if (!listStack.isEmpty()) listStack.pop();
                            ensureNewline(out, 2);
                        }
                        break;
                    case "ol":
                        if (!isClose) {
                            ensureNewline(out, 1);
                            listStack.push(1);
                        } else {
                            if (!listStack.isEmpty()) listStack.pop();
                            ensureNewline(out, 2);
                        }
                        break;
                    case "li":
                        if (!isClose) {
                            ensureNewline(out, 1);
                            if (!listStack.isEmpty() && listStack.peek() >= 1) {
                                int num = listStack.pop();
                                listStack.push(num + 1);
                                out.append(num).append(". ");
                            } else {
                                out.append("• ");
                            }
                        } else {
                            ensureNewline(out, 1);
                        }
                        break;
                    case "p":
                    case "h1":
                    case "h2":
                    case "h3":
                    case "h4":
                    case "h5":
                    case "h6":
                    case "blockquote":
                        if (!isClose) {
                            // 列表项内部的 <p> 不额外加空行
                            if (listStack.isEmpty()) {
                                ensureNewline(out, out.length() == 0 ? 0 : 2);
                            }
                        } else {
                            ensureNewline(out, listStack.isEmpty() ? 2 : 1);
                        }
                        break;
                    case "div":
                    case "section":
                    case "article":
                    case "tr":
                        if (isClose) {
                            trimTrailingTabs(out);
                            ensureNewline(out, 1);
                        } else if (out.length() > 0 && out.charAt(out.length() - 1) != '\n'
                                && !endsWithBulletPrefix(out)) {
                            ensureNewline(out, 1);
                        }
                        break;
                    case "td":
                    case "th":
                        if (isClose) {
                            out.append('\t');
                        }
                        break;
                    case "hr":
                        ensureNewline(out, 2);
                        break;
                    default:
                        // 内联标签（strong/b/em/i/span/code/a 等）直接忽略标签本身，保留行内流
                        break;
                }
                i = end + 1;
            } else {
                int nextTag = html.indexOf('<', i);
                if (nextTag < 0) nextTag = len;
                String chunk = unescapeHtml(html.substring(i, nextTag));
                if (preDepth > 0) {
                    out.append(chunk);
                } else {
                    appendCollapsedHtmlText(out, chunk);
                }
                i = nextTag;
            }
        }
        return out.toString();
    }

    private static String extractTagName(String rawTag) {
        int end = 0;
        while (end < rawTag.length()) {
            char c = rawTag.charAt(end);
            if (Character.isWhitespace(c) || c == '/') break;
            end++;
        }
        return rawTag.substring(0, end).toLowerCase(Locale.ROOT);
    }

    private static void ensureNewline(StringBuilder sb, int count) {
        if (count <= 0 || sb.length() == 0) return;
        // 去掉行尾多余空格
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
            sb.deleteCharAt(sb.length() - 1);
        }
        int existing = 0;
        for (int k = sb.length() - 1; k >= 0 && sb.charAt(k) == '\n'; k--) {
            existing++;
        }
        for (int k = existing; k < count; k++) {
            sb.append('\n');
        }
    }

    private static void trimTrailingTabs(StringBuilder sb) {
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\t') {
            sb.deleteCharAt(sb.length() - 1);
        }
    }

    private static boolean endsWithBulletPrefix(StringBuilder sb) {
        int len = sb.length();
        if (len >= 2 && sb.charAt(len - 2) == '•' && sb.charAt(len - 1) == ' ') return true;
        int lineStart = sb.lastIndexOf("\n") + 1;
        String tail = sb.substring(lineStart);
        return tail.matches("\\d+\\. ");
    }

    private static void appendCollapsedHtmlText(StringBuilder out, String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        boolean prevSpace = out.length() == 0
                || out.charAt(out.length() - 1) == '\n'
                || out.charAt(out.length() - 1) == ' '
                || out.charAt(out.length() - 1) == '\t';
        for (int i = 0; i < chunk.length(); i++) {
            char c = chunk.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t' || c == ' ') {
                if (!prevSpace) {
                    out.append(' ');
                    prevSpace = true;
                }
            } else {
                out.append(c);
                prevSpace = false;
            }
        }
    }

    static String unescapeHtml(String s) {
        if (s == null || s.indexOf('&') < 0) return s == null ? "" : s;
        Matcher m = HTML_ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String ent = m.group(1);
            String rep = decodeEntity(ent);
            if (rep != null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(rep));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String decodeEntity(String ent) {
        if (ent.startsWith("#x") || ent.startsWith("#X")) {
            try {
                int cp = Integer.parseInt(ent.substring(2), 16);
                return new String(Character.toChars(cp));
            } catch (Exception ignored) {
                return null;
            }
        }
        if (ent.startsWith("#")) {
            try {
                int cp = Integer.parseInt(ent.substring(1), 10);
                return new String(Character.toChars(cp));
            } catch (Exception ignored) {
                return null;
            }
        }
        switch (ent) {
            case "nbsp": return " ";
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            case "times": return "×";
            case "divide": return "÷";
            case "minus": return "-";
            case "plusmn": return "±";
            case "le": return "≤";
            case "ge": return "≥";
            case "ne": return "≠";
            case "approx": return "≈";
            case "middot": return "·";
            case "hellip": return "…";
            case "mdash": return "—";
            case "ndash": return "–";
            case "rarr": return "→";
            case "larr": return "←";
            case "deg": return "°";
            case "sup2": return "²";
            case "sup3": return "³";
            default: return null;
        }
    }

    // ---------------- Obsidian PDF 来源清理 ----------------

    private static String stripObsidianPdfCitation(String text) {
        String[] rawLines = text.split("\n", -1);
        List<String> kept = new ArrayList<>(rawLines.length);
        boolean removedCitation = false;

        for (String line : rawLines) {
            if (OBSIDIAN_PDF_WIKILINK_LINE.matcher(line).matches()
                    || OBSIDIAN_PDF_MDLINK_LINE.matcher(line).matches()) {
                removedCitation = true;
                continue;
            }
            kept.add(line);
        }

        String joined = String.join("\n", kept);
        Matcher inlineTrailing = OBSIDIAN_PDF_TRAILING_INLINE.matcher(joined);
        if (inlineTrailing.find()) {
            removedCitation = true;
            joined = inlineTrailing.replaceAll("");
        }

        if (!removedCitation) {
            return text;
        }

        // 若剥离 Obsidian PDF 来源后，剩余所有非空行均为 Obsidian 自动加的 "> " 引用前缀，则一并去除
        String[] remain = joined.split("\n", -1);
        boolean hasNonEmpty = false;
        boolean allBlockquoted = true;
        for (String line : remain) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            hasNonEmpty = true;
            if (!trimmed.startsWith(">")) {
                allBlockquoted = false;
                break;
            }
        }
        if (hasNonEmpty && allBlockquoted) {
            StringBuilder sb = new StringBuilder(joined.length());
            for (int i = 0; i < remain.length; i++) {
                if (i > 0) sb.append('\n');
                String line = remain[i];
                if (line.trim().isEmpty()) {
                    sb.append("");
                } else {
                    sb.append(line.replaceFirst("^\\s*>\\s?", ""));
                }
            }
            joined = sb.toString();
        }
        return joined;
    }

    // ---------------- 纯文本兜底：破损公式围栏与重复公式恢复 ----------------

    private static String repairBrokenMarkdownMathFences(String text) {
        if (!text.contains("```")) return text;
        String s = text;

        // 1. 列表项内嵌单行围栏：- ```\n  0+1=1=120+1=1=12\n  ```
        Matcher bm = BROKEN_BULLET_MATH_FENCE.matcher(s);
        StringBuffer bsb = new StringBuffer();
        while (bm.find()) {
            String prefix = bm.group(1);
            String body = bm.group(2).trim();
            if (looksLikeMathOrShortNum(body)) {
                String cleanBody = deduplicateMathToken(body, true);
                String bullet = prefix.trim().matches("\\d+\\.") ? prefix.trim() + " " : "• ";
                bm.appendReplacement(bsb, Matcher.quoteReplacement(bullet + cleanBody));
            }
        }
        bm.appendTail(bsb);
        s = bsb.toString();

        // 2. 行内被炸成独立单行围栏的公式/数字：从\n\n```\n00\n```\n\n开始 → 从 0 开始
        for (int guard = 0; guard < 20; guard++) {
            Matcher im = BROKEN_INLINE_MATH_FENCE.matcher(s);
            StringBuffer isb = new StringBuffer();
            boolean changed = false;
            while (im.find()) {
                String beforeChar = im.group(1);
                String body = im.group(2).trim();
                String afterChar = im.group(3);
                if (looksLikeMathOrShortNum(body) && !isMarkdownBlockStarter(beforeChar) && !isMarkdownBlockStarter(afterChar)) {
                    String cleanBody = deduplicateMathToken(body, true);
                    im.appendReplacement(isb, Matcher.quoteReplacement(beforeChar + " " + cleanBody + " " + afterChar));
                    changed = true;
                }
            }
            im.appendTail(isb);
            s = isb.toString();
            if (!changed) break;
        }

        // 3. 独立单行重复公式围栏
        Matcher sm = BROKEN_STANDALONE_MATH_FENCE.matcher(s);
        StringBuffer ssb = new StringBuffer();
        while (sm.find()) {
            String body = sm.group(1).trim();
            if (looksLikeMathOrShortNum(body)) {
                String deduped = deduplicateMathToken(body, true);
                if (!deduped.equals(body)) {
                    sm.appendReplacement(ssb, Matcher.quoteReplacement(deduped));
                }
            }
        }
        sm.appendTail(ssb);
        return ssb.toString();
    }

    private static boolean isMarkdownBlockStarter(String singleChar) {
        return "-".equals(singleChar) || "*".equals(singleChar) || "#".equals(singleChar) || ">".equals(singleChar);
    }

    private static boolean looksLikeMathOrShortNum(String body) {
        if (body == null || body.isEmpty() || body.length() > 120) return false;
        if (body.matches("[0-9.,%]+")) return true;
        return MATH_OP_PATTERN.matcher(body).find() || body.contains("\\");
    }

    private static String deduplicatePlainMathLines(String text) {
        String[] lines = text.split("\n", -1);
        List<String> out = new ArrayList<>(lines.length);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();

            // 相邻两行重复公式（Chrome 纯文本选区有时会把 KaTeX 拆成两行：LaTeX + 可视文本）
            if (i + 1 < lines.length && !trimmed.isEmpty()) {
                String nextTrimmed = lines[i + 1].trim();
                String mergedPair = tryMergeDuplicateMathPair(trimmed, nextTrimmed);
                if (mergedPair != null) {
                    out.add(mergedPair);
                    i++;
                    continue;
                }
            }

            // 单行列表项或独立公式行去重
            Matcher bm = BULLET_PREFIX.matcher(line);
            if (bm.matches()) {
                String prefix = bm.group(1);
                String content = bm.group(2).trim();
                String cleaned = deduplicateMathToken(content, false);
                out.add(prefix + cleaned);
            } else {
                String cleaned = deduplicateMathToken(trimmed, false);
                out.add(cleaned.equals(trimmed) ? line : cleaned);
            }
        }
        return String.join("\n", out);
    }

    /**
     * 尝试去重单个公式片段：
     * 1. LaTeX + 可视文本紧挨拼接（如 "0+1=1=1^20+1=1=12" → "0+1=1=1²"）；
     * 2. 含数学运算符的完全双倍重复（如 "0+1=1=120+1=1=12" → "0+1=1=12"）；
     * 3. 仅在明确来自公式围栏（allowShortDigits=true）时对纯数字双倍（如 "00" → "0"）去重，避免误伤正文 "100"/"2020"。
     */
    static String deduplicateMathToken(String token, boolean allowShortDigits) {
        if (token == null || token.isEmpty()) return "";
        String t = token.trim();
        if (t.length() < 2) return t;

        // 1. 若前半含 LaTeX 标记，检查前后两半语义是否等价
        if (t.indexOf('^') >= 0 || t.indexOf('\\') >= 0 || t.indexOf('_') >= 0) {
            for (int split = 2; split < t.length() - 1; split++) {
                String left = t.substring(0, split).trim();
                String right = t.substring(split).trim();
                if (left.isEmpty() || right.isEmpty()) continue;
                if (left.indexOf('^') < 0 && left.indexOf('\\') < 0 && left.indexOf('_') < 0) continue;
                String leftPlain = OcrTextUtils.latexMathToPlain(left);
                if (flattenMathForCompare(leftPlain).equals(flattenMathForCompare(right))) {
                    return leftPlain;
                }
            }
        }

        // 2. 精确对称双倍重复 XX
        if (t.length() % 2 == 0) {
            int half = t.length() / 2;
            String first = t.substring(0, half);
            String second = t.substring(half);
            if (first.equals(second)) {
                boolean hasMathOp = MATH_OP_PATTERN.matcher(first).find();
                if (hasMathOp && first.length() >= 2) {
                    return (first.indexOf('\\') >= 0 || first.indexOf('^') >= 0)
                            ? OcrTextUtils.latexMathToPlain(first)
                            : first;
                }
                if (allowShortDigits && first.matches("[0-9A-Za-z.]+")) {
                    return first;
                }
            }
        }

        // 3. 单个带空格的精确双倍重复 "X X"（含数学运算符）
        int len = t.length();
        if (len >= 5 && len % 2 == 1 && t.charAt(len / 2) == ' ') {
            String first = t.substring(0, len / 2);
            String second = t.substring(len / 2 + 1);
            if (first.equals(second) && MATH_OP_PATTERN.matcher(first).find()) {
                return (first.indexOf('\\') >= 0 || first.indexOf('^') >= 0)
                        ? OcrTextUtils.latexMathToPlain(first)
                        : first;
            }
        }

        return t;
    }

    private static String tryMergeDuplicateMathPair(String first, String second) {
        if (first.isEmpty() || second.isEmpty()) return null;
        if (first.length() > 140 || second.length() > 140) return null;
        // 情况 A：第一行是 LaTeX，第二行是渲染结果
        if (first.indexOf('\\') >= 0 || first.indexOf('^') >= 0 || first.indexOf('_') >= 0) {
            String firstPlain = OcrTextUtils.latexMathToPlain(first);
            String fFlat = flattenMathForCompare(firstPlain);
            if (!fFlat.isEmpty() && fFlat.equals(flattenMathForCompare(second))) {
                return firstPlain;
            }
        }
        // 情况 B：两行完全相同的数学公式
        if (first.equals(second) && MATH_OP_PATTERN.matcher(first).find()) {
            return first;
        }
        return null;
    }

    private static String flattenMathForCompare(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (c == '−') c = '-';
            int k = SUP_TO_ASCII_SRC.indexOf(c);
            if (k >= 0) c = SUP_TO_ASCII_DST.charAt(k);
            sb.append(c);
        }
        return sb.toString();
    }

    private static String normalizeBaseChars(String raw) {
        return raw.replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace('\u00A0', ' ')
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\uFEFF", "")
                .replace("\u00AD", "");
    }

    private static String tidyWhitespace(String text) {
        if (text == null || text.isEmpty()) return "";
        String[] lines = text.split("\n", -1);
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            // 仅裁剪行尾空白，保留代码缩进
            String line = lines[i].replaceFirst("[ \\t]+$", "");
            sb.append(line);
        }
        String res = sb.toString();
        // 紧邻的列表项之间压缩多余空行（• a\n\n• b → • a\n• b）
        res = res.replaceAll("(?m)(^• [^\\n]+)\\n{2,}(?=• )", "$1\n");
        res = res.replaceAll("\n{3,}", "\n\n");
        return res.trim();
    }
}
