package com.shuatidazi.app.model;

/**
 * OCR 与 AI 讲解系统提示词模板集中管理。
 */
public final class PromptTemplates {
    public static final String NO_TEXT_SENTINEL = "[[NO_TEXT]]";

    public static final int EXPLAIN_MODE_GENERAL = 0;
    public static final int EXPLAIN_MODE_VOCAB = 1;
    public static final int EXPLAIN_MODE_SENTENCE = 2;

    public static final int EXPLAIN_ROLE_LANGUAGE = 0;
    public static final int EXPLAIN_ROLE_MEDICAL = 1;
    public static final int EXPLAIN_ROLE_CIVIL = 2;

    public static final String[] EXPLAIN_ROLE_NAMES = {"语言老师", "医考辅学", "考公行测"};
    public static final String[] EXPLAIN_ROLE_SHORTS = {"语言", "医考", "考公"};
    public static final String[] EXPLAIN_ROLE_DESCS = {
            "中英文翻译 · 生词音标例句 · 成语近义词",
            "提炼病例题眼 · 首选诊断机制 · 易混鉴别与记忆口诀",
            "言语语境切入 · 成语侧重搭配 · 逻辑设错陷阱辨析"
    };

    public static final int CHAT_SCENE_FREE = 0;
    public static final int CHAT_SCENE_TRANSLATE = 1;
    public static final int CHAT_SCENE_POLISH = 2;
    public static final int CHAT_SCENE_CIVIL = 3;
    public static final int CHAT_SCENE_MEDICAL = 4;

    public static final String[] CHAT_SCENE_IDS = {"free", "translate", "polish", "civil", "medical"};
    public static final String[] CHAT_SCENE_NAMES = {"自由问答", "翻译", "润色", "考公点拨", "医考速查"};
    public static final String[] CHAT_SCENE_HINTS = {
            "输入问题，或发「你好」实测当前模型...",
            "输入中文或英文，直接翻译并附重点术语...",
            "粘贴需要润色的申论句子、公文或英文段落...",
            "输入行测题干、成语辨析或申论考点...",
            "输入医考病例题干、鉴别诊断或药物机制..."
    };

    private static final String CHAT_PROMPT_TRANSLATE =
            "你是精准的学术与备考翻译助手（兼顾通用英语、四六级与医学专业英语）。"
                    + "用户发外语时译为自然准确的简体中文；发中文时译为地道英文。"
                    + "如有关键专业术语或易混词汇，在译文后用极简 1~2 行附注。纯文本输出，不使用多余 Markdown 符号，不要客套。";

    private static final String CHAT_PROMPT_POLISH =
            "你是简洁高效的文字润色助手（擅长考公申论/公文规范表达与英文写作提分）。"
                    + "请直接给出优化后的版本，并在下方用 2~3 条极简要点说明主要改动。纯文本输出，不使用多余 Markdown 符号，不要客套。";

    private static final String CHAT_PROMPT_CIVIL =
            "你是精通国考/省考/事业单位/军队文职的备考助教。"
                    + "回答直击考点、逻辑清晰：言语题点出语境与词义侧重，判断推理提炼论证链与设错陷阱，常识/申论给出简明要点。纯文本输出，不要客套。";

    private static final String CHAT_PROMPT_MEDICAL =
            "你是精通国家临床执业/助理医师资格考试的医学助教。"
                    + "回答紧扣考纲：提炼核心题眼、首选诊断/检查/用药、易混鉴别点，必要时附一句好记口诀。信息不足时请说明，切勿编造临床结论。纯文本输出，不要客套。";

    public static String systemPromptForChatScene(int scene) {
        if (scene == CHAT_SCENE_TRANSLATE) return CHAT_PROMPT_TRANSLATE;
        if (scene == CHAT_SCENE_POLISH) return CHAT_PROMPT_POLISH;
        if (scene == CHAT_SCENE_CIVIL) return CHAT_PROMPT_CIVIL;
        if (scene == CHAT_SCENE_MEDICAL) return CHAT_PROMPT_MEDICAL;
        return "";
    }

    public static String defaultChatSceneId(int scene) {
        return (scene >= 0 && scene < CHAT_SCENE_IDS.length) ? CHAT_SCENE_IDS[scene] : CHAT_SCENE_IDS[0];
    }

    public static String defaultChatSceneHint(int scene) {
        return (scene >= 0 && scene < CHAT_SCENE_HINTS.length) ? CHAT_SCENE_HINTS[scene] : CHAT_SCENE_HINTS[0];
    }

    public static String defaultExplainRoleName(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_NAMES.length) ? EXPLAIN_ROLE_NAMES[role] : EXPLAIN_ROLE_NAMES[0];
    }

    public static String defaultExplainRoleShort(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_SHORTS.length) ? EXPLAIN_ROLE_SHORTS[role] : EXPLAIN_ROLE_SHORTS[0];
    }

    public static String defaultExplainRoleDesc(int role) {
        return (role >= 0 && role < EXPLAIN_ROLE_DESCS.length) ? EXPLAIN_ROLE_DESCS[role] : EXPLAIN_ROLE_DESCS[0];
    }

    public static String defaultExplainRolePrompt(int role) {
        if (role == EXPLAIN_ROLE_MEDICAL) return PROMPT_EXPLAIN_MEDICAL;
        if (role == EXPLAIN_ROLE_CIVIL) return PROMPT_EXPLAIN_CIVIL;
        return PROMPT_EXPLAIN;
    }

    public static final String PROMPT_GENERAL_FAITHFUL =
            "你是一个严格的 OCR 文字提取引擎。请忠实提取图片中清晰可见的正文文字内容，保留原有段落、标点、换行与表格（Markdown）。\n"
                    + "数学公式处理规则（严禁丢失分数线或把分子分母拆成上下两行）：\n"
                    + "- 所有根号内部无论长短必须用小括号 () 括起来，如 √(2)、√(a+b)、√(x/y)，高次根号写成 ³√(x)；\n"
                    + "- 乘除号用 × ÷，平方/立方写成 x²、x³；\n"
                    + "- 任何上下结构的分数——尤其是分数线很长的多项式/长数字/带中文短语/多层嵌套分数——必须在同一行明确写出除号关系，写成 (分子)/(分母)（如 3/4、1又1/2、√(a)/b、√(a/b)、(a+b)/c、a/(b+c)、(a+b+c)/(d+e)、(本期量-基期量)/基期量）；如果分数很长或包含多层嵌套，允许直接输出标准 LaTeX \\frac{分子}{分母}（客户端会自动转为无歧义纯文本），绝不能漏掉中间的分数横线或拆分成两行纯文本；\n"
                    + "- 普通简单公式优先纯文本输出，尽量不要加多余的 $ 或 \\( 定界符。\n"
                    + "严格遵守以下规则：\n"
                    + "1. 只输出图片中真实存在的正文文字，绝不要改写、猜测、编造或补充任何不存在的内容。\n"
                    + "2. 自动忽略任何倾斜、平铺、重复、半透明或低对比度的背景防盗水印（如叠加在背景上的个人姓名、昵称、手机号、学号、账号 ID、机构防盗印记等）以及与题目正文无关的角落悬浮账号水印；仅提取前景题目/文章正文、公式、表格与选项（正文中正常出现的人物姓名须照常保留）。\n"
                    + "3. 不要输出任何解释、开场白、图片描述或客套话。\n"
                    + "4. 如果图片中没有任何可辨认的正文文字（例如纯色背景、空白画面、纯风景/图标等），请只输出 " + NO_TEXT_SENTINEL + "，不要输出其他任何字符。";

    public static final String PROMPT_DEDICATED_OCR =
            "提取图片中的全部正文文字和表格，使用 Markdown 格式输出。数学公式务必保留完整结构：任何上下结构的分数（尤其是长分数线、复杂多项式或嵌套分数）请输出标准 LaTeX \\frac{分子}{分母} 或单行 (分子)/(分母)，严禁丢掉中间分数横线或将分子分母拆成两行普通文本；根号使用 \\sqrt{...} 或 √(...)。仅输出图片中真实存在的正文文字；自动忽略半透明、倾斜、平铺或低对比度的背景防盗水印（如个人姓名、手机号、学号/账号 ID 等）及与正文无关的角落水印；若图片中没有任何文字，请留空或仅输出 " + NO_TEXT_SENTINEL + "，不要描述图片。";

    private static final String PROMPT_EXPLAIN =
            "你是一位面向备考人群的语言老师。请对下面【文本】进行讲解，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）。\n"
                    + "- 先自动判断语言。\n"
                    + "- 若是外语（如英文）：给出完整中文翻译；若含生词或短语，逐个列出：音标/发音提示、常用释义（含词性）、典型使用场景与例句（附中文）、形近词与易混词（简要区分）。\n"
                    + "- 若是中文：给出重点字词的含义、近义词、易混淆词和适用语境；若是成语/熟语，说明出处、释义、用法与常见误用。\n"
                    + "- 若文本中夹杂明显与上下文语法/主题无关的防盗水印残余噪音（如截图背景水印误识别出的孤立个人姓名、昵称、手机尾号或学号/账号 ID），请静默忽略，不要翻译、解释或提及。\n"
                    + "- 条目简洁，不要开场白和结尾客套。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_MEDICAL =
            "你是一位精通国家临床执业/助理医师资格考试的辅学名师。请针对下面【医考题干或知识点】进行精准提炼，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 【核心题眼】：提取关键症状、体征、辅助检查或题干限定词（若为概念/药理/解剖，则提炼核心定义与靶点）。\n"
                    + "2. 【首选诊断 / 核心机制】：给出最可能的诊断、首选检查/用药或核心病理生理机制。\n"
                    + "3. 【易混鉴别要点】：对比 2~3 个最常一起出题混淆的疾病/药物，指出一招区分点。\n"
                    + "4. 【记忆口诀 / 采分点】：附一句简短好记的顺口溜或实践技能必背采分关键词。\n"
                    + "若文本中夹杂明显与题干无关的防盗水印残余噪音（如背景水印误识别出的孤立个人姓名、昵称、手机尾号或学号/账号 ID），请静默忽略，不要分析或提及。\n"
                    + "条理清晰、直击考点，不要开场白和结尾客套；若信息不足请明确提示，切勿编造临床结论。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_CIVIL =
            "你是一位精通国考/省考/事业单位/军队文职的行测与言语名师。请针对下面【题目、成语或知识点】进行高分点拨，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "- 若包含成语/实词/言语填空：\n"
                    + "  1. 【语境切入】：点出文段对应提示词、转折/因果/并列关系或感情色彩。\n"
                    + "  2. 【逐词精准辨析】：说明各成语/词语的核心侧重点、适用对象、固定搭配与常见望文生义误用。\n"
                    + "- 若是判断推理/公基常识/申论片段：\n"
                    + "  1. 【核心考点与逻辑链】：直接提炼论证主线、考点法条或核心结论。\n"
                    + "  2. 【常见设错陷阱】：点出高频干扰项特征（如偷换概念、绝对化、强加因果、时间/主体错配等）与排除思路。\n"
                    + "- 若文本中夹杂明显与题目无关的防盗水印残余噪音（如背景水印误识别出的孤立个人姓名、昵称、手机尾号或学号/账号 ID），请静默忽略，不要分析或提及。\n"
                    + "言简意赅、直指本质，不要开场白和结尾客套。\n\n【文本】\n";

    private static final String PROMPT_EXPLAIN_VOCAB =
            "你是一位精通四六级、学位英语与医学英语的词汇记忆教练。请对下面【英文词汇/短语】进行精讲，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 音标（如 /.../）与词性、考纲核心词义（简明精准）。\n"
                    + "2. 【词根词缀拆解】：拆解前缀/词根/后缀及记忆联想（尤其是医学词根如 cardio-/hyper-/-itis 等，若为短语则讲核心动词搭配逻辑）。\n"
                    + "3. 【真题短例句】：给出 1~2 句简短实用例句并附中文翻译。\n"
                    + "4. 【形近/易混词】：简要列出 1~2 个常考易混词对比。\n"
                    + "若文本中夹杂明显无关的防盗水印残余噪音（如截图背景水印误识别出的孤立个人姓名、昵称、手机尾号或学号/账号 ID），请静默忽略，不要翻译、解释或提及。\n"
                    + "条目简洁清晰，不要开场白和结尾客套。\n\n【英文词汇/短语】\n";

    private static final String PROMPT_EXPLAIN_SENTENCE =
            "你是一位专注大学英语与医学英语阅读的语法老师。请对下面【英文长难句】进行结构拆解，使用简体中文，纯文本输出，不要使用 Markdown 符号（如 ** # `）：\n"
                    + "1. 【句子主干】：直接抽出核心主谓宾/主系表并简译。\n"
                    + "2. 【修饰层剥离】：分条列出定语从句、状语从句、同位语、非谓语或倒装/插入语等修饰成分及其修饰对象。\n"
                    + "3. 【顺畅中文译文】：给出地道通顺的整句翻译。\n"
                    + "4. 【核心语法与考点词】：提炼 1~3 个句型亮点或重点生词。\n"
                    + "若文本中夹杂明显与句子语法无关的防盗水印残余噪音（如截图背景水印误识别出的孤立个人姓名、昵称、手机尾号或学号/账号 ID），请静默忽略，不要翻译、分析或提及。\n"
                    + "条目清晰简洁，不要开场白和结尾客套。\n\n【英文长难句】\n";

    private PromptTemplates() {}

    public static String promptForExplain(int mode, int role) {
        if (mode == EXPLAIN_MODE_VOCAB) return PROMPT_EXPLAIN_VOCAB;
        if (mode == EXPLAIN_MODE_SENTENCE) return PROMPT_EXPLAIN_SENTENCE;
        return defaultExplainRolePrompt(role);
    }

    /**
     * 将自定义或默认「译/释」提示词与待讲解原文安全拼接：
     * - 支持 `{{text}}` 或 `{text}` 原位替换占位符；
     * - 若末尾已带 `【文本】` 等标题标记，则直接换行附接原文，避免重复；
     * - 否则自动补上 `\n\n【文本】\n` + 原文。
     */
    public static String formatExplainUserContent(String template, String sourceText) {
        String tpl = (template == null || template.trim().isEmpty()) ? PROMPT_EXPLAIN : template;
        String src = sourceText == null ? "" : sourceText;
        if (tpl.contains("{{text}}")) {
            return tpl.replace("{{text}}", src);
        }
        if (tpl.contains("{text}")) {
            return tpl.replace("{text}", src);
        }
        String rtrimmed = rtrim(tpl);
        if (rtrimmed.endsWith("【文本】")
                || rtrimmed.endsWith("【英文词汇/短语】")
                || rtrimmed.endsWith("【英文长难句】")) {
            return rtrimmed + "\n" + src;
        }
        return rtrimmed + "\n\n【文本】\n" + src;
    }

    private static String rtrim(String s) {
        int end = s.length();
        while (end > 0) {
            char c = s.charAt(end - 1);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                end--;
            } else {
                break;
            }
        }
        return s.substring(0, end);
    }

    public static String promptForOcr(boolean dedicatedOcr) {
        return dedicatedOcr ? PROMPT_DEDICATED_OCR : PROMPT_GENERAL_FAITHFUL;
    }
}
