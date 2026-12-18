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
        return raw.replaceAll("(?s)<think>.*?</think>", "")
                .replace("**", "")
                .replace("```", "")
                .replaceAll("(?m)^#{1,6}\\s*", "");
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
        return latexToPlain(text);
    }

    // ---------------- LaTeX → 可读纯文本（分数等） ----------------

    private static final java.util.Map<String, String> LATEX_SYMBOLS = new java.util.HashMap<>();
    private static final Pattern LATEX_CMD = Pattern.compile("\\\\([A-Za-z]+|.)");

    static {
        String[][] kv = {
                {"times", "×"}, {"div", "÷"}, {"cdot", "·"}, {"pm", "±"}, {"mp", "∓"},
                {"leqslant", "≤"}, {"geqslant", "≥"}, {"leq", "≤"}, {"geq", "≥"},
                {"le", "≤"}, {"ge", "≥"}, {"neq", "≠"}, {"ne", "≠"}, {"approx", "≈"},
                {"infty", "∞"}, {"circ", "°"}, {"degree", "°"}, {"%", "%"},
                {"rightarrow", "→"}, {"to", "→"}, {"leftarrow", "←"}, {"Rightarrow", "⇒"},
                {"Leftrightarrow", "⇔"}, {"leftrightarrow", "↔"}, {"uparrow", "↑"}, {"downarrow", "↓"},
                {"alpha", "α"}, {"beta", "β"}, {"gamma", "γ"}, {"delta", "δ"}, {"Delta", "Δ"},
                {"mu", "μ"}, {"pi", "π"}, {"sigma", "σ"}, {"Sigma", "Σ"}, {"lambda", "λ"},
                {"theta", "θ"}, {"omega", "ω"}, {"Omega", "Ω"}, {"sum", "Σ"},
                {"ldots", "…"}, {"cdots", "…"}, {"dots", "…"},
                {"quad", " "}, {"qquad", " "}, {",", " "}, {";", " "}, {"!", ""}, {" ", " "},
                {"left", ""}, {"right", ""}, {"displaystyle", ""}
        };
        for (String[] e : kv) LATEX_SYMBOLS.put(e[0], e[1]);
    }

    private static final String SUPERSCRIPT_SRC = "0123456789+-=()n";
    private static final String SUPERSCRIPT_DST = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿ";

    /**
     * 将模型输出中的常见 LaTeX（尤其是 \frac{a}{b}）转为可直接阅读的纯文本，如 \frac{3}{4} → 3/4。
     * 不含 LaTeX 标记的文本原样返回。
     */
    public static String latexToPlain(String text) {
        if (text == null || text.isEmpty()) return "";
        if (text.indexOf('\\') < 0 && text.indexOf('$') < 0) return text;
        String s = text;
        // 去掉数学环境定界符
        s = s.replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", "");
        s = s.replace("$$", "").replace("$", "");
        // \text{..} / \mathrm{..} 等直接取内容
        s = s.replaceAll("\\\\(?:text|mathrm|mathbf|mathit|textbf|operatorname|boldsymbol)\\s*\\{([^{}]*)\\}", "$1");
        // 分数（支持嵌套，由内向外反复替换）
        s = replaceFractions(s);
        // 根号
        s = replaceSqrt(s);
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
        // 上标
        s = replaceSuperscripts(s);
        return s;
    }

    private static String replaceFractions(String src) {
        String s = src;
        for (int guard = 0; guard < 50; guard++) {
            int idx = indexOfFracCommand(s);
            if (idx < 0) break;
            int cmdEnd = s.indexOf('{', idx);
            if (cmdEnd < 0) break;
            int[] num = readBraceGroup(s, cmdEnd);
            if (num == null) break;
            int denStart = num[1];
            while (denStart < s.length() && s.charAt(denStart) == ' ') denStart++;
            if (denStart >= s.length() || s.charAt(denStart) != '{') break;
            int[] den = readBraceGroup(s, denStart);
            if (den == null) break;
            String n = s.substring(num[0] + 1, num[1] - 1).trim();
            String d = s.substring(den[0] + 1, den[1] - 1).trim();
            // 若分子分母里还有嵌套 \frac，先递归处理
            n = replaceFractions(n);
            d = replaceFractions(d);
            boolean prevIsDigit = idx > 0 && Character.isDigit(s.charAt(idx - 1));
            String frac;
            if (prevIsDigit && isPlainInt(n) && isPlainInt(d)) {
                frac = "又" + n + "/" + d; // 带分数：1\frac{1}{2} → 1又1/2
            } else {
                String nn = isSimpleToken(n) ? n : "(" + n + ")";
                String dd = isSimpleToken(d) ? d : "(" + d + ")";
                frac = nn + "/" + dd;
                if (idx > 0) {
                    char p = s.charAt(idx - 1);
                    if (Character.isLetterOrDigit(p) || p == ')') frac = "(" + frac + ")";
                }
            }
            s = s.substring(0, idx) + frac + s.substring(den[1]);
        }
        return s;
    }

    private static int indexOfFracCommand(String s) {
        int best = -1;
        for (String cmd : new String[]{"\\dfrac", "\\tfrac", "\\frac"}) {
            int i = s.indexOf(cmd);
            if (i >= 0 && (best < 0 || i < best)) best = i;
        }
        return best;
    }

    /** 返回 {左括号下标, 右括号之后下标}，括号不匹配返回 null。 */
    private static int[] readBraceGroup(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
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
        return !t.isEmpty() && t.matches("[\\w.·%°]+") ;
    }

    private static String replaceSqrt(String src) {
        String s = src;
        for (int guard = 0; guard < 50; guard++) {
            int idx = s.indexOf("\\sqrt");
            if (idx < 0) break;
            int p = idx + 5;
            if (p < s.length() && s.charAt(p) == '[') { // \sqrt[n]{x} 形式：丢弃 n，退化为 √
                int close = s.indexOf(']', p);
                if (close < 0) break;
                p = close + 1;
            }
            if (p >= s.length() || s.charAt(p) != '{') break;
            int[] g = readBraceGroup(s, p);
            if (g == null) break;
            String inner = s.substring(g[0] + 1, g[1] - 1).trim();
            String rep = isSimpleToken(inner) ? "√" + inner : "√(" + inner + ")";
            s = s.substring(0, idx) + rep + s.substring(g[1]);
        }
        return s;
    }

    private static String replaceSuperscripts(String src) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\^\\{([^{}]*)\\}|\\^([0-9nA-Za-z])").matcher(src);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String body = m.group(1) != null ? m.group(1).trim() : m.group(2);
            StringBuilder sup = new StringBuilder();
            boolean ok = !body.isEmpty();
            for (int i = 0; ok && i < body.length(); i++) {
                int k = SUPERSCRIPT_SRC.indexOf(body.charAt(i));
                if (k < 0) ok = false;
                else sup.append(SUPERSCRIPT_DST.charAt(k));
            }
            String rep = ok ? sup.toString() : "^" + (body.length() == 1 ? body : "(" + body + ")");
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

    /**
     * 判断 400 报错是否可能由可选思考参数（enable_thinking / reasoning_effort / thinking）引起。
     * 注意：Google OpenAI 兼容接口拒绝 reasoning_effort 时常只返回泛化的 "Request contains an invalid argument" (INVALID_ARGUMENT)。
     */
    public static boolean isThinkingParamRejectedError(int code, String errBody) {
        if (code != 400 && code != 422) return false;
        if (errBody == null) return false;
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
