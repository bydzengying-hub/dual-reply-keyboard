package com.jev.simple.core

// MARK: - 双版回信 Prompt 工程与解析（中 / 英 / 匈三语）

data class DualDraft(
    val brief: String,
    val comprehensive: String,
    val briefZh: String = "",
    val comprehensiveZh: String = "",
    val incomingZh: String = "",
)

data class RefinedDraft(
    val text: String,
    val zhPreview: String = "",
)

fun buildDualReplyPrompt(
    incomingMessage: String,
    userDraftHint: String?,
    style: ReplyStyle,
    intent: ReplyIntent,
    language: ReplyLanguage,
    cfg: JevConfig,
): String {
    val profileBlock = cfg.userProfile.trim().let {
        if (it.isNotEmpty()) "\n我的身份/个人背景与习惯：\n$it\n" else ""
    }
    val hintBlock = userDraftHint?.trim()?.takeIf { it.isNotEmpty() }?.let {
        "\n我目前想表达的要点/草稿（务必据此作答）：\n「$it」\n"
    } ?: ""

    val briefRule = cfg.briefGuidance.trim().ifEmpty { DEFAULT_BRIEF_GUIDANCE }
    val compRule = cfg.comprehensiveGuidance.trim().ifEmpty { DEFAULT_COMPREHENSIVE_GUIDANCE }

    val schemaRule = if (cfg.showChinesePreview) {
        """1. 只输出一个合法的 JSON 对象，格式固定为：
{"incoming_zh": "...", "brief": "...", "brief_zh": "...", "comprehensive": "...", "comprehensive_zh": "..."}
   - incoming_zh：用 1 句简练中文概括对方来信核心意思（若对方原文已经是中文，则填空字符串 ""）。
   - brief / comprehensive：目标语言的真实可发送回复正文。
   - brief_zh / comprehensive_zh：对应两版回复的准确中文译文，方便用户核对（若回复本身是中文，则填空字符串 ""）。"""
    } else {
        """1. 只输出一个合法的 JSON 对象，格式固定为：
{"brief": "...", "comprehensive": "..."}"""
    }

    return """你是一个支持中文、英文、匈牙利语（Magyar）三语的手机聊天回复助手，适用于 WhatsApp、Viber、微信、短信（Messages）等日常与工作即时通讯场景。
对方发来以下消息（可能包含多条或上下文引用）：
「${incomingMessage.trim()}」
$hintBlock$profileBlock
请根据以下要求，生成【简略版】和【全面版】两版可直接发送的回复文稿：
- 语言要求：${language.promptRule}
- 语气风格：${style.label} —— ${style.promptRule}
- 回复态度/意图：${intent.label} —— ${intent.promptRule}
- 简略版要求（brief）：$briefRule
- 全面版要求（comprehensive）：$compRule

输出规范（必须严格遵守）：
$schemaRule
2. 不要输出 Markdown 代码块（不要 ```json），不要输出任何解释、开场白或额外字段。
3. brief 和 comprehensive 均须是可以直接复制/填入聊天框发送的自然纯文本：不要使用 Markdown 标题/加粗星号，不要带「我：」「回复：」「简略版：」等前缀。
4. 全面版如需分段表达，请在 JSON 字符串中使用 \n 换行，确保结构清晰易读。"""
}

fun buildPolishDraftPrompt(
    userDraft: String,
    style: ReplyStyle,
    language: ReplyLanguage,
    cfg: JevConfig,
): String {
    val profileBlock = cfg.userProfile.trim().let {
        if (it.isNotEmpty()) "\n我的身份/个人背景与习惯：\n$it\n" else ""
    }
    val briefRule = cfg.briefGuidance.trim().ifEmpty { DEFAULT_BRIEF_GUIDANCE }
    val compRule = cfg.comprehensiveGuidance.trim().ifEmpty { DEFAULT_COMPREHENSIVE_GUIDANCE }

    val schemaRule = if (cfg.showChinesePreview) {
        """1. 只输出一个合法的 JSON 对象，格式固定为：
{"brief": "...", "brief_zh": "...", "comprehensive": "...", "comprehensive_zh": "..."}
   - brief / comprehensive：按目标语言改写后的两版可发送回复正文。
   - brief_zh / comprehensive_zh：对应两版回复的准确中文译文供核对（若回复本身是中文，则填空字符串 ""）。"""
    } else {
        """1. 只输出一个合法的 JSON 对象，格式固定为：
{"brief": "...", "comprehensive": "..."}"""
    }

    return """你是一个支持中文、英文、匈牙利语（Magyar）三语的手机聊天回复润色与改写助手，适用于 WhatsApp、Viber、微信、短信（Messages）等聊天场景。
下面是我在聊天输入框里自己写的一段草稿/大意，请帮我保留原本意思，改写并输出【简略版】和【全面版】两版更好发出去的文稿：
「${userDraft.trim()}」
$profileBlock
请遵守以下要求：
- 语言要求：${language.promptRule}
- 语气风格：${style.label} —— ${style.promptRule}
- 简略版要求（brief）：在保留核心意思的前提下更精炼自然 —— $briefRule
- 全面版要求（comprehensive）：在保留原意的基础上补充完整、润色得体 —— $compRule

输出规范（必须严格遵守）：
$schemaRule
2. 不要输出 Markdown 代码块（不要 ```json），不要输出任何解释或额外字段。
3. brief 和 comprehensive 均须是可直接发出的纯文本，不要 Markdown 加粗符号，不要带前缀标签。
4. 全面版如需分段，请在 JSON 字符串中使用 \n 换行。"""
}

fun buildRefinePrompt(
    originalIncoming: String?,
    currentDraft: String,
    action: RefineAction,
    cfg: JevConfig,
): String {
    val incomingBlock = originalIncoming?.trim()?.takeIf { it.isNotEmpty() }?.let {
        "对方原消息参考：\n「$it」\n\n"
    } ?: ""
    val profileBlock = cfg.userProfile.trim().let {
        if (it.isNotEmpty()) "我的身份/个人习惯参考：$it\n\n" else ""
    }

    val outputSpec = if (cfg.showChinesePreview && action != RefineAction.TO_ZH) {
        """输出规范（必须严格遵守）：
- 只输出一个合法 JSON 对象：{"text": "...", "zh": "..."}
- text：修改后的最终回复正文，可直接发送（不要加任何前缀、外层引号或 Markdown 加粗）。
- zh：text 的自然中文译文供用户核对；若 text 本身是中文，则 zh 填空字符串 ""。
- 不要输出 Markdown 代码块或任何解释。"""
    } else {
        """输出规范：
- 只输出修改后的最终回复正文，可直接发送。
- 不要加「修改后：」「回复：」等前缀，不要加外层引号，不要使用 Markdown 标题或加粗符号，不要解释修改原因。"""
    }

    return """你是一个支持中文、英文、匈牙利语（Magyar）的手机聊天回复修改助手。请对下面这版回复文稿进行调整：

${incomingBlock}${profileBlock}当前文稿：
「${currentDraft.trim()}」

修改要求（${action.label}）：
${action.instruction}

$outputSpec"""
}

// MARK: - 输出解析与清洗

object DualReplyParser {

    private val briefKeys = listOf("brief", "short", "concise", "简略版", "简略")
    private val compKeys = listOf("comprehensive", "detailed", "full", "全面版", "全面")
    private val briefZhKeys = listOf("brief_zh", "briefZh", "short_zh")
    private val compZhKeys = listOf("comprehensive_zh", "comprehensiveZh", "detailed_zh", "full_zh")
    private val incomingZhKeys = listOf("incoming_zh", "incomingZh", "source_zh")

    private val refinedTextKeys = listOf("text", "reply", "draft", "content")
    private val refinedZhKeys = listOf("zh", "text_zh", "translation", "zh_preview")

    private val quotePairs: List<Pair<Char, Char>> = listOf(
        '"' to '"', '\'' to '\'', '“' to '”', '‘' to '’', '「' to '」', '『' to '』',
    )

    private val sectionHeaderRegex = Regex(
        pattern = """(?m)^[ \t]*(?:[*_#>\-\s]*)(?:【|\[)?(简略版|简略回复|简略|Brief(?:\s+Version|\s+Reply)?|Short(?:\s+Version|\s+Reply)?|全面版|全面回复|完整版|详细版|全面|Comprehensive(?:\s+Version|\s+Reply)?|Detailed(?:\s+Version|\s+Reply)?|Full(?:\s+Version|\s+Reply)?)(?:】|\])?(?:[*_\s]*)[:：][ \t]*""",
        option = RegexOption.IGNORE_CASE,
    )

    private val singleReplyPrefixRegex = Regex(
        pattern = """^[ \t]*(?:[*_#\s]*)(?:修改后|调整后|润色后|回复内容|回复|简略版|全面版|Reply|Refined|Draft)(?:[*_\s]*)[:：][ \t]*""",
        option = RegexOption.IGNORE_CASE,
    )

    fun parseDualDraft(raw: String): DualDraft {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw JevErrors.emptyReply()

        // 1) 首选 JSON 解析
        val jsonObj = runCatching { JevHTTP.parseJSONObject(trimmed) }.getOrNull()
        if (jsonObj != null) {
            val brief = firstNonEmpty(jsonObj, briefKeys)?.let { cleanBody(it) }.orEmpty()
            val comp = firstNonEmpty(jsonObj, compKeys)?.let { cleanBody(it) }.orEmpty()
            if (brief.isNotEmpty() && comp.isNotEmpty()) {
                val rawBriefZh = firstNonEmpty(jsonObj, briefZhKeys)?.let { cleanBody(it) }.orEmpty()
                val rawCompZh = firstNonEmpty(jsonObj, compZhKeys)?.let { cleanBody(it) }.orEmpty()
                val incomingZh = firstNonEmpty(jsonObj, incomingZhKeys)?.let { cleanBody(it) }.orEmpty()
                return DualDraft(
                    brief = brief,
                    comprehensive = comp,
                    briefZh = if (rawBriefZh == brief) "" else rawBriefZh,
                    comprehensiveZh = if (rawCompZh == comp) "" else rawCompZh,
                    incomingZh = incomingZh,
                )
            }
        }

        // 2) 兜底：模型未严格输出 JSON，而是用了分段标题（如「简略版：...\n全面版：...」）
        val fallback = parseLabeledSections(trimmed)
        if (fallback != null) {
            return fallback
        }

        throw JevErrors.badJSON(trimmed.take(200))
    }

    fun parseRefinedDraft(raw: String): RefinedDraft {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw JevErrors.emptyReply()

        val jsonObj = runCatching { JevHTTP.parseJSONObject(trimmed) }.getOrNull()
        if (jsonObj != null) {
            val text = firstNonEmpty(jsonObj, refinedTextKeys)?.let { cleanBody(it) }.orEmpty()
            if (text.isNotEmpty()) {
                val rawZh = firstNonEmpty(jsonObj, refinedZhKeys)?.let { cleanBody(it) }.orEmpty()
                return RefinedDraft(
                    text = text,
                    zhPreview = if (rawZh == text) "" else rawZh,
                )
            }
        }

        return RefinedDraft(text = cleanSingleText(trimmed), zhPreview = "")
    }

    fun cleanSingleText(raw: String): String {
        var s = stripCodeFences(raw.trim())
        s = singleReplyPrefixRegex.replace(s, "").trim()
        s = stripOuterQuotes(s)
        s = s.trim()
        if (s.isEmpty()) throw JevErrors.emptyReply()
        return s
    }

    private fun firstNonEmpty(obj: org.json.JSONObject, keys: List<String>): String? {
        for (k in keys) {
            if (obj.has(k)) {
                val v = obj.optString(k, "").trim()
                if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) {
                    return v
                }
            }
        }
        return null
    }

    private fun parseLabeledSections(raw: String): DualDraft? {
        val text = stripCodeFences(raw)
        val matches = sectionHeaderRegex.findAll(text).toList()
        if (matches.size < 2) return null

        var brief = ""
        var comp = ""
        for (i in matches.indices) {
            val m = matches[i]
            val label = m.groupValues[1].lowercase()
            val contentStart = m.range.last + 1
            val contentEnd = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
            if (contentStart > contentEnd) continue
            val body = cleanBody(text.substring(contentStart, contentEnd))
            if (body.isEmpty()) continue

            val isBrief = label.startsWith("简") || label.startsWith("brief") || label.startsWith("short")
            val isComp = label.startsWith("全") || label.startsWith("完") || label.startsWith("详") ||
                label.startsWith("comprehensive") || label.startsWith("detailed") || label.startsWith("full")

            if (isBrief && brief.isEmpty()) brief = body
            else if (isComp && comp.isEmpty()) comp = body
        }

        return if (brief.isNotEmpty() && comp.isNotEmpty()) {
            DualDraft(brief = brief, comprehensive = comp)
        } else {
            null
        }
    }

    private fun stripCodeFences(input: String): String {
        return input
            .replace(Regex("^```[a-zA-Z0-9_-]*\\s*"), "")
            .replace(Regex("\\s*```$"), "")
            .trim()
    }

    private fun cleanBody(raw: String): String {
        val normalized = raw
            .replace("\r\n", "\n")
            .trim()
        return stripOuterQuotes(normalized).trim()
    }

    private fun stripOuterQuotes(s: String): String {
        var t = s.trim()
        var changed = true
        while (changed) {
            changed = false
            for ((open, close) in quotePairs) {
                if (t.length >= 2 && t.first() == open && t.last() == close) {
                    t = t.substring(1, t.length - 1).trim()
                    changed = true
                    break
                }
            }
        }
        return t
    }
}
