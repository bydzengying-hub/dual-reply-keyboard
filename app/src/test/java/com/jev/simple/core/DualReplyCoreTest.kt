package com.jev.simple.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualReplyCoreTest {

    @Test
    fun parseDualDraft_cleanJson() {
        val raw = """{"brief": "好的，周五下午发你初稿。", "comprehensive": "没问题，我这周把核心部分先整理完，周五下午三点前把下季度方案初稿发给你过目，方便你下周一早会直接对接客户。"}"""
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("好的，周五下午发你初稿。", res.brief)
        assertTrue(res.comprehensive.contains("周五下午三点前"))
    }

    @Test
    fun parseDualDraft_hungarianWithChinesePreview() {
        val raw = """
            {
              "incoming_zh": "对方问明天下午3点是否方便简短通话对接细节。",
              "brief": "Szia! Igen, holnap 15 órakor tökéletes.",
              "brief_zh": "你好！可以，明天15点很合适。",
              "comprehensive": "Szia! Igen, holnap délután 3 órakor szívesen egyeztetek telefonon.\n\nElőtte átnézem a részleteket, hogy gyorsan át tudjuk beszélni.",
              "comprehensive_zh": "你好！没问题，明天下午3点很乐意通话沟通。\n\n在此之前我会先过一遍细节，方便我们高效对接。"
            }
        """.trimIndent()
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("对方问明天下午3点是否方便简短通话对接细节。", res.incomingZh)
        assertEquals("Szia! Igen, holnap 15 órakor tökéletes.", res.brief)
        assertEquals("你好！可以，明天15点很合适。", res.briefZh)
        assertTrue(res.comprehensive.contains("\n\n"))
        assertTrue(res.comprehensiveZh.contains("高效对接"))
    }

    @Test
    fun parseDualDraft_deduplicatesIdenticalChinesePreview() {
        val raw = """
            {
              "incoming_zh": "",
              "brief": "好的，周五下午发你。",
              "brief_zh": "好的，周五下午发你。",
              "comprehensive": "没问题，我周五下午三点前发给你。",
              "comprehensive_zh": "没问题，我周五下午三点前发给你。"
            }
        """.trimIndent()
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("", res.incomingZh)
        assertEquals("", res.briefZh)
        assertEquals("", res.comprehensiveZh)
    }

    @Test
    fun parseDualDraft_fencedAndMultiline() {
        val raw = """
            ```json
            {
              "brief": "Sure, tomorrow at 3 PM works for me!",
              "comprehensive": "Sounds good, tomorrow at 3 PM works well on my end.\n\nI'll review the updated timeline beforehand so we can go through the key milestones directly."
            }
            ```
        """.trimIndent()
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("Sure, tomorrow at 3 PM works for me!", res.brief)
        assertTrue(res.comprehensive.contains("\n\n"))
        assertTrue(res.comprehensive.endsWith("directly."))
    }

    @Test
    fun parseDualDraft_alternativeJsonKeys() {
        val raw = """{"short": "收到，马上看。", "detailed": "好的收到，我现在先处理手头这一项，半小时内看完后第一时间给你详细反馈。"}"""
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("收到，马上看。", res.brief)
        assertTrue(res.comprehensive.contains("详细反馈"))
    }

    @Test
    fun parseDualDraft_chinesePlainTextFallback() {
        val raw = """
            简略版：不好意思，今天下午排满了，改明天上午十点可以吗？
            全面版：实在不好意思，今天下午有几个连续会议暂时抽不开身。
            如果你方便的话，我们可以约明天上午 10:00 对齐一下方案细节，这样时间也更充裕。
        """.trimIndent()
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("不好意思，今天下午排满了，改明天上午十点可以吗？", res.brief)
        assertTrue(res.comprehensive.contains("今天下午有几个连续会议"))
        assertTrue(res.comprehensive.contains("明天上午 10:00"))
    }

    @Test
    fun parseDualDraft_englishPlainTextFallback() {
        val raw = """
            Brief: Thanks for reaching out! Let's sync tomorrow at 2pm.
            Comprehensive: Thanks for sharing the update.
            I'd love to walk through the details together—how does tomorrow at 2:00 PM sound for a quick call?
        """.trimIndent()
        val res = DualReplyParser.parseDualDraft(raw)
        assertEquals("Thanks for reaching out! Let's sync tomorrow at 2pm.", res.brief)
        assertTrue(res.comprehensive.contains("2:00 PM"))
    }

    @Test(expected = JevError::class)
    fun parseDualDraft_emptyThrows() {
        DualReplyParser.parseDualDraft("   ")
    }

    @Test(expected = JevError::class)
    fun parseDualDraft_missingComprehensiveThrows() {
        DualReplyParser.parseDualDraft("""{"brief": "好的"}""")
    }

    @Test
    fun parseRefinedDraft_jsonAndPlainTextFallback() {
        val jsonRaw = """{"text": "Elnézést, sajnos ma nem érek rá, de holnap délelőtt 10-kor megfelelne Önnek?", "zh": "抱歉今天没空，明天上午10点方便吗？"}"""
        val parsed = DualReplyParser.parseRefinedDraft(jsonRaw)
        assertEquals("Elnézést, sajnos ma nem érek rá, de holnap délelőtt 10-kor megfelelne Önnek?", parsed.text)
        assertEquals("抱歉今天没空，明天上午10点方便吗？", parsed.zhPreview)

        val plainRaw = "回复：「好的，我明天发您。」"
        val parsedPlain = DualReplyParser.parseRefinedDraft(plainRaw)
        assertEquals("好的，我明天发您。", parsedPlain.text)
        assertEquals("", parsedPlain.zhPreview)
    }

    @Test
    fun cleanSingleText_stripsFencePrefixQuotes() {
        val raw = "```\n回复：「好的没问题，明天上午十点我准时发您。」\n```"
        assertEquals("好的没问题，明天上午十点我准时发您。", DualReplyParser.cleanSingleText(raw))

        val enRaw = "Reply: \"Sure thing, I will send it over shortly.\""
        assertEquals("Sure thing, I will send it over shortly.", DualReplyParser.cleanSingleText(enRaw))
    }

    @Test
    fun chatURL_handlesAllVariants() {
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            JevDraft.chatURL("https://api.openai.com/v1", APIKind.OPENAI),
        )
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            JevDraft.chatURL("https://api.deepseek.com/", APIKind.OPENAI),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            JevDraft.chatURL("https://generativelanguage.googleapis.com/v1beta/openai", APIKind.OPENAI),
        )
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            JevDraft.chatURL("https://api.openai.com/v1/chat/completions", APIKind.OPENAI),
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            JevDraft.chatURL("https://api.anthropic.com", APIKind.ANTHROPIC),
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            JevDraft.chatURL("https://api.anthropic.com/v1", APIKind.ANTHROPIC),
        )
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            JevDraft.chatURL("https://api.anthropic.com/v1/messages", APIKind.ANTHROPIC),
        )
    }

    @Test
    fun extractText_openaiAndAnthropicAndReasoning() {
        val openaiJson = JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject().put(
                    "message",
                    JSONObject().put("content", """{"brief":"ok","comprehensive":"sure"}"""),
                ),
            ),
        )
        assertEquals(
            """{"brief":"ok","comprehensive":"sure"}""",
            JevDraft.extractText(openaiJson, APIKind.OPENAI, "gpt-4o-mini"),
        )

        val anthropicJson = JSONObject().put(
            "content",
            JSONArray().put(JSONObject().put("text", "Hello world")),
        )
        assertEquals(
            "Hello world",
            JevDraft.extractText(anthropicJson, APIKind.ANTHROPIC, "claude-3-5-haiku-latest"),
        )

        val reasoningOnlyJson = JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject().put(
                    "message",
                    JSONObject()
                        .put("content", "")
                        .put("reasoning_content", "long chain of thought..."),
                ),
            ),
        )
        var caught = false
        try {
            JevDraft.extractText(reasoningOnlyJson, APIKind.OPENAI, "deepseek-reasoner")
        } catch (e: JevError) {
            caught = e.message?.contains("思考型模型") == true
        }
        assertTrue(caught)
    }

    @Test
    fun promptBuilders_trilingualHungarianAndPreviewFlags() {
        val cfgPreviewOn = JevConfig(userProfile = "在布达佩斯工作", showChinesePreview = true)
        val promptHu = buildDualReplyPrompt(
            incomingMessage = "Mikor ér rá egyeztetni?",
            userDraftHint = "明天下午三点",
            style = ReplyStyle.FORMAL,
            intent = ReplyIntent.AGREE,
            language = ReplyLanguage.HU,
            cfg = cfgPreviewOn,
        )
        assertTrue(promptHu.contains("Mikor ér rá egyeztetni?"))
        assertTrue(promptHu.contains("明天下午三点"))
        assertTrue(promptHu.contains("Hungarian"))
        assertTrue(promptHu.contains("magázódás"))
        assertTrue(promptHu.contains("\"incoming_zh\""))
        assertTrue(promptHu.contains("\"brief_zh\""))

        val cfgPreviewOff = cfgPreviewOn.copy(showChinesePreview = false)
        val promptNoPreview = buildDualReplyPrompt(
            incomingMessage = "Mikor ér rá?",
            userDraftHint = null,
            style = ReplyStyle.NATURAL,
            intent = ReplyIntent.AUTO,
            language = ReplyLanguage.HU,
            cfg = cfgPreviewOff,
        )
        assertFalse(promptNoPreview.contains("\"brief_zh\""))
        assertTrue(promptNoPreview.contains("{\"brief\": \"...\", \"comprehensive\": \"...\"}"))

        val refineHuPrompt = buildRefinePrompt(
            originalIncoming = "Szia, mikor találkozunk?",
            currentDraft = "Holnap 3-kor jó?",
            action = RefineAction.TO_HU,
            cfg = cfgPreviewOn,
        )
        assertTrue(refineHuPrompt.contains(RefineAction.TO_HU.label))
        assertTrue(refineHuPrompt.contains("Hungarian"))
        assertTrue(refineHuPrompt.contains("{\"text\": \"...\", \"zh\": \"...\"}"))
    }
}
