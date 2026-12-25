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
    fun streamDraftParser_incrementalAndPartialMarkerGuard() {
        // 1) 流式刚出简略版前缀
        val s1 = StreamDraftParser.parse("===BRIEF===\nSzia! Igen", finished = false)
        assertEquals("Szia! Igen", s1.brief)
        assertEquals("", s1.comprehensive)
        assertFalse(s1.briefDone)
        assertFalse(s1.comprehensiveDone)

        // 2) 尾部正在输出 ===FULL=== 半截标记，绝不能泄漏到界面
        val s2 = StreamDraftParser.parse("===BRIEF===\n好的，没问题\n===FU", finished = false)
        assertEquals("好的，没问题", s2.brief)
        assertEquals("", s2.comprehensive)
        assertFalse(s2.briefDone)

        val s2b = StreamDraftParser.parse("===BRIEF===\n好的，没问题\n=", finished = false)
        assertEquals("好的，没问题", s2b.brief)

        // 3) FULL 标记完整出现后，briefDone 为 true，comprehensive 实时追加
        val s3 = StreamDraftParser.parse("===BRIEF===\n好的，没问题\n===FULL===\n没问题，我明天", finished = false)
        assertEquals("好的，没问题", s3.brief)
        assertEquals("没问题，我明天", s3.comprehensive)
        assertTrue(s3.briefDone)
        assertFalse(s3.comprehensiveDone)

        // 4) 流式结束（含多行全面版）
        val s4 = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题\n===FULL===\n没问题，我明天上午发你。\n\n如果有调整我提前跟你说。",
            finished = true,
        )
        assertEquals("好的，没问题", s4.brief)
        assertTrue(s4.comprehensive.contains("\n\n"))
        assertTrue(s4.briefDone)
        assertTrue(s4.comprehensiveDone)

        // 5) 兜底：模型未按标记输出而返回 JSON
        val s5 = StreamDraftParser.parse("""{"brief":"收到","comprehensive":"好的收到，我下午两点前发您。"}""", finished = true)
        assertEquals("收到", s5.brief)
        assertEquals("好的收到，我下午两点前发您。", s5.comprehensive)
        assertTrue(s5.briefDone)
        assertTrue(s5.comprehensiveDone)
    }

    @Test
    fun resolveExtraParams_geminiFastModeRules() {
        val base = "https://generativelanguage.googleapis.com/v1beta/openai"

        // gemini-3.5-flash -> 注入 low
        val p35 = JevDraft.resolveExtraParams(
            GenCredentials(APIKind.OPENAI, base, "k", "gemini-3.5-flash", ""),
            fastMode = true,
        )
        assertEquals("low", p35.optString("reasoning_effort"))

        // gemini-3.5-flash-lite -> 不注入（保留原生更快的 minimal）
        val p35Lite = JevDraft.resolveExtraParams(
            GenCredentials(APIKind.OPENAI, base, "k", "gemini-3.5-flash-lite", ""),
            fastMode = true,
        )
        assertFalse(p35Lite.has("reasoning_effort"))

        // gemini-2.5-flash -> 注入 none
        val p25 = JevDraft.resolveExtraParams(
            GenCredentials(APIKind.OPENAI, base, "k", "gemini-2.5-flash", ""),
            fastMode = true,
        )
        assertEquals("none", p25.optString("reasoning_effort"))

        // 用户显式填写了 extraJSON 时不覆盖
        val pCustom = JevDraft.resolveExtraParams(
            GenCredentials(APIKind.OPENAI, base, "k", "gemini-3.5-flash", """{"reasoning_effort":"high"}"""),
            fastMode = true,
        )
        assertEquals("high", pCustom.optString("reasoning_effort"))

        // fastMode 关闭时不注入
        val pOff = JevDraft.resolveExtraParams(
            GenCredentials(APIKind.OPENAI, base, "k", "gemini-3.5-flash", ""),
            fastMode = false,
        )
        assertFalse(pOff.has("reasoning_effort"))
    }

    @Test
    fun extractStreamDelta_openaiAndAnthropic() {
        val oaChunk = JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("delta", JSONObject().put("content", "Szia!"))),
        )
        assertEquals("Szia!" to false, JevDraft.extractStreamDelta(oaChunk, APIKind.OPENAI))

        val oaReason = JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("delta", JSONObject().put("reasoning_content", "thinking..."))),
        )
        assertEquals("" to true, JevDraft.extractStreamDelta(oaReason, APIKind.OPENAI))

        val antChunk = JSONObject()
            .put("type", "content_block_delta")
            .put("delta", JSONObject().put("type", "text_delta").put("text", "Hello"))
        assertEquals("Hello" to false, JevDraft.extractStreamDelta(antChunk, APIKind.ANTHROPIC))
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
    fun promptBuilders_streamAndTranslateAndPreviewFlags() {
        val cfg = JevConfig(userProfile = "在布达佩斯工作")
        val streamPrompt = buildStreamDualReplyPrompt(
            incomingMessage = "Mikor ér rá egyeztetni?",
            userDraftHint = "明天下午三点",
            style = ReplyStyle.FORMAL,
            intent = ReplyIntent.AGREE,
            language = ReplyLanguage.HU,
            cfg = cfg,
        )
        assertTrue(streamPrompt.contains("Mikor ér rá egyeztetni?"))
        assertTrue(streamPrompt.contains("明天下午三点"))
        assertTrue(streamPrompt.contains(STREAM_BRIEF_MARKER))
        assertTrue(streamPrompt.contains(STREAM_FULL_MARKER))

        val transPrompt = buildTranslateToZhPrompt("Holnap délután 3 órakor jó?")
        assertTrue(transPrompt.contains("Holnap délután 3 órakor jó?"))
        assertTrue(transPrompt.contains("简体中文"))

        val cfgPreviewOn = cfg.copy(showChinesePreview = true)
        val jsonPrompt = buildDualReplyPrompt(
            incomingMessage = "Mikor ér rá?",
            userDraftHint = null,
            style = ReplyStyle.NATURAL,
            intent = ReplyIntent.AUTO,
            language = ReplyLanguage.HU,
            cfg = cfgPreviewOn,
        )
        assertTrue(jsonPrompt.contains("\"incoming_zh\""))
        assertTrue(jsonPrompt.contains("\"brief_zh\""))

        // v1.1.0 -> v1.2.0 升级迁移：旧 JSON 无 fastMode 字段时，自动迁移为 showChinesePreview=false
        val v11Json = JSONObject().put("genKey", "AIzaTest").put("showChinesePreview", true)
        val migrated = JevConfig.fromJson(v11Json)
        assertEquals("AIzaTest", migrated.genKey)
        assertFalse(migrated.showChinesePreview)
        assertTrue(migrated.fastMode)
        assertTrue(migrated.autoGenerateOnNewClipboard)

        // v1.2.0 保存后再读回，保留用户的 showChinesePreview 选择
        val roundTrip = JevConfig.fromJson(cfgPreviewOn.toJson())
        assertTrue(roundTrip.showChinesePreview)
    }

    @Test
    fun intentHintState_lifecycleAndAutoClear() {
        val state = IntentHintState()
        assertEquals("", state.hint)

        // 1) 绑定消息 A 后，重复观察相同消息 A 应保留要点
        state.setHint("  周四没空，改周五下午3点  ", "Hey, free on Thursday?")
        assertEquals("周四没空，改周五下午3点", state.hint)
        assertFalse(state.onClipboardObserved("Hey, free on Thursday?"))
        assertEquals("周四没空，改周五下午3点", state.hint)

        // 2) 观察到新消息 B 时自动清空旧要点
        assertTrue(state.onClipboardObserved("Are we still on for lunch?"))
        assertEquals("", state.hint)
        assertEquals(null, state.boundClipboard)

        // 3) 复制前预先输入要点（boundClipboard 为空串），首次观察到消息时不误清
        state.setHint("先婉拒，周末再约", "")
        assertFalse(state.onClipboardObserved("Can we meet tonight?"))
        assertEquals("先婉拒，周末再约", state.hint)

        // 4) resolveEffectiveHint：显式要点优先；清空后忽略 lastInsertedText，保留手写草稿
        assertEquals(
            "先婉拒，周末再约",
            state.resolveEffectiveHint(chatFieldDraft = "Sure!", lastInsertedText = null),
        )
        state.clear()
        assertEquals(
            null,
            state.resolveEffectiveHint(chatFieldDraft = "Sure!", lastInsertedText = "Sure!"),
        )
        assertEquals(
            "明天下午可以",
            state.resolveEffectiveHint(chatFieldDraft = "  明天下午可以 ", lastInsertedText = "Sure!"),
        )
    }

    @Test
    fun voiceLanguage_andPolishPromptHints() {
        assertEquals(VoiceLanguage.ZH, VoiceLanguage.fromId(null))
        assertEquals(VoiceLanguage.ZH, VoiceLanguage.fromId("unknown-id"))
        assertEquals(VoiceLanguage.EN, VoiceLanguage.fromId("en-US"))
        assertEquals(VoiceLanguage.HU, VoiceLanguage.fromId("hu-HU"))
        assertEquals(VoiceLanguage.SYSTEM, VoiceLanguage.fromId("system"))
        assertEquals(null, VoiceLanguage.SYSTEM.localeTag)

        // 从无 voiceLanguage 的旧配置读取时，默认回落至 ZH
        val legacyJson = JSONObject().put("fastMode", true).put("genKey", "AIzaLegacy")
        val legacyCfg = JevConfig.fromJson(legacyJson)
        assertEquals(VoiceLanguage.ZH, legacyCfg.voiceLanguage)

        // 新配置持久化往返保留 voiceLanguage
        val huCfg = JevConfig(voiceLanguage = VoiceLanguage.HU)
        val restoredHu = JevConfig.fromJson(huCfg.toJson())
        assertEquals(VoiceLanguage.HU, restoredHu.voiceLanguage)

        // 润色 prompt 带与不带额外意图要点
        val streamWithHint = buildStreamPolishPrompt(
            userDraft = "I am busy tomorrow",
            style = ReplyStyle.WARM,
            language = ReplyLanguage.EN,
            cfg = huCfg,
            userDraftHint = "改成周五上午10点",
        )
        assertTrue(streamWithHint.contains("I am busy tomorrow"))
        assertTrue(streamWithHint.contains("改成周五上午10点"))

        val streamNoHint = buildStreamPolishPrompt(
            userDraft = "I am busy tomorrow",
            style = ReplyStyle.WARM,
            language = ReplyLanguage.EN,
            cfg = huCfg,
        )
        assertFalse(streamNoHint.contains("额外修改要求"))

        val jsonWithHint = buildPolishDraftPrompt(
            userDraft = "Holnap nem érek rá",
            style = ReplyStyle.FORMAL,
            language = ReplyLanguage.HU,
            cfg = huCfg,
            userDraftHint = "改约下周一",
        )
        assertTrue(jsonWithHint.contains("Holnap nem érek rá"))
        assertTrue(jsonWithHint.contains("改约下周一"))
    }

    @Test
    fun pendingHintSession_roundTripAndRestoreAcrossRecreate() {
        val original = PendingHintSession(
            hint = "  周四没空，改周五下午3点  ",
            sourceAction = PendingHintSession.ACTION_CLIPBOARD,
            sourceText = "Hey! Are you free Thursday afternoon?",
            intentId = ReplyIntent.DECLINE.id,
            styleId = ReplyStyle.WARM.id,
            languageId = ReplyLanguage.EN.id,
            pendingGenerate = true,
            updatedAtMs = 1764850000000L,
        )
        val restoredSession = PendingHintSession.fromJson(original.toJson())
        assertEquals("周四没空，改周五下午3点", restoredSession.hint)
        assertEquals(PendingHintSession.ACTION_CLIPBOARD, restoredSession.sourceAction)
        assertEquals("Hey! Are you free Thursday afternoon?", restoredSession.sourceText)
        assertEquals(ReplyIntent.DECLINE.id, restoredSession.intentId)
        assertEquals(ReplyStyle.WARM.id, restoredSession.styleId)
        assertEquals(ReplyLanguage.EN.id, restoredSession.languageId)
        assertTrue(restoredSession.pendingGenerate)
        assertEquals(1764850000000L, restoredSession.updatedAtMs)

        // 模拟 JevImeService 销毁重建后恢复 IntentHintState
        val recreatedState = IntentHintState()
        recreatedState.restoreFrom(restoredSession)
        assertEquals("周四没空，改周五下午3点", recreatedState.hint)

        // 观察到同一条对方消息时不清空
        assertFalse(recreatedState.onClipboardObserved("Hey! Are you free Thursday afternoon?"))
        assertEquals("周四没空，改周五下午3点", recreatedState.hint)

        // 复制新的对方消息时自动清空旧要点
        assertTrue(recreatedState.onClipboardObserved("Another brand new message"))
        assertEquals("", recreatedState.hint)

        // 验证 POLISH 模式序列化（含 null style/language 不会误变字符串 "null"）
        val polishSession = PendingHintSession(
            hint = "语气客气一点",
            sourceAction = PendingHintSession.ACTION_POLISH,
            sourceText = "I cannot attend tomorrow.",
            intentId = ReplyIntent.AUTO.id,
            styleId = null,
            languageId = null,
            pendingGenerate = false,
        )
        val restoredPolish = PendingHintSession.fromJson(polishSession.toJson())
        assertEquals(PendingHintSession.ACTION_POLISH, restoredPolish.sourceAction)
        assertEquals(null, restoredPolish.styleId)
        assertEquals(null, restoredPolish.languageId)
        val polishState = IntentHintState()
        polishState.restoreFrom(restoredPolish)
        assertEquals("语气客气一点", polishState.hint)
        assertFalse(polishState.onClipboardObserved("Some random clipboard text"))
        assertEquals("语气客气一点", polishState.hint)
    }

    @Test
    fun autoTriggerPlanner_coversAllFourCombinations() {
        // 1a) 仅输入框有文字 + 剪贴板为空 → 直接以输入框文字生成
        assertEquals(
            AutoTriggerDecision.InputFieldOnly("周四没空，改周五下午3点"),
            AutoTriggerPlanner.decide(
                fieldText = "  周四没空，改周五下午3点  ",
                clipboard = "",
                lastInsertedText = null,
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = null,
                explicitHint = null,
                autoGenerateEnabled = true,
            ),
        )

        // 1b) 仅输入框有新文字 + 剪贴板是旧内容 → 不受旧剪贴板串台，直接以输入框文字生成
        assertEquals(
            AutoTriggerDecision.InputFieldOnly("明天再联系"),
            AutoTriggerPlanner.decide(
                fieldText = "明天再联系",
                clipboard = "old message from 20 mins ago",
                lastInsertedText = null,
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = "old message from 20 mins ago",
                explicitHint = "以前留下的旧要点",
                autoGenerateEnabled = true,
            ),
        )

        // 2) 新剪贴板消息 + 新输入框文字 → 合并为对方新消息 + 你的要点
        assertEquals(
            AutoTriggerDecision.ClipboardWithHint("Are you free tomorrow?", "下午3点有空"),
            AutoTriggerPlanner.decide(
                fieldText = "下午3点有空",
                clipboard = "Are you free tomorrow?",
                lastInsertedText = null,
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = "older clip",
                explicitHint = null,
                autoGenerateEnabled = true,
            ),
        )

        // 3) 仅新剪贴板消息 + 输入框为空 → 基于新剪贴板生成（沿用已有显式要点）
        assertEquals(
            AutoTriggerDecision.ClipboardWithHint("New incoming msg", "保持委婉"),
            AutoTriggerPlanner.decide(
                fieldText = "",
                clipboard = "New incoming msg",
                lastInsertedText = null,
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = null,
                explicitHint = "保持委婉",
                autoGenerateEnabled = true,
            ),
        )

        // 4a) 输入框与剪贴板均等于刚填入的正文 → 不重复触发
        assertEquals(
            AutoTriggerDecision.None,
            AutoTriggerPlanner.decide(
                fieldText = "Sure, Friday at 3 PM works!",
                clipboard = "Sure, Friday at 3 PM works!",
                lastInsertedText = "Sure, Friday at 3 PM works!",
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = null,
                explicitHint = null,
                autoGenerateEnabled = true,
            ),
        )

        // 4b) 已自动触发过的同一段输入框文字 + 同剪贴板 → 不重复触发
        assertEquals(
            AutoTriggerDecision.None,
            AutoTriggerPlanner.decide(
                fieldText = "周四没空",
                clipboard = "old clip",
                lastInsertedText = null,
                lastAutoTriggeredField = "周四没空",
                lastAutoTriggeredClipboard = "old clip",
                explicitHint = "周四没空",
                autoGenerateEnabled = true,
            ),
        )

        // 4c) 自动生成开关关闭 → None
        assertEquals(
            AutoTriggerDecision.None,
            AutoTriggerPlanner.decide(
                fieldText = "周四没空",
                clipboard = "New message",
                lastInsertedText = null,
                lastAutoTriggeredField = null,
                lastAutoTriggeredClipboard = null,
                explicitHint = null,
                autoGenerateEnabled = false,
            ),
        )
    }

    @Test
    fun backspaceAccel_normalEmojiAndFastWordDelete() {
        assertEquals(0, BackspaceAccel.computeDeleteCount("", tick = 0))
        assertEquals(BackspaceAccel.NORMAL_INTERVAL_MS, BackspaceAccel.intervalMs(0))
        assertEquals(BackspaceAccel.NORMAL_INTERVAL_MS, BackspaceAccel.intervalMs(13))
        assertEquals(BackspaceAccel.FAST_INTERVAL_MS, BackspaceAccel.intervalMs(14))

        // 短按 / 前期连删：常规字符删 1，emoji UTF-16 代理对完整删 2
        assertEquals(1, BackspaceAccel.computeDeleteCount("hello", tick = 0))
        assertEquals(2, BackspaceAccel.computeDeleteCount("hi😊", tick = 0))
        assertEquals(2, BackspaceAccel.computeDeleteCount("hi😊", tick = 10))

        // 加速后（tick >= 14）：有词界时按词界删除、包含尾随空格；超长无词界按 3 char 快删
        assertEquals(5, BackspaceAccel.computeDeleteCount("hello world", tick = 14)) // 命中空格后删 "world"
        assertEquals(6, BackspaceAccel.computeDeleteCount("hello world ", tick = 15)) // 越过尾随空格后删 "world "
        assertEquals(3, BackspaceAccel.computeDeleteCount("superlongword", tick = 16)) // 无词界按 3 字快删

        // 加速后：中文无空格标点退回 3 字，有标点词界按词界删，代理对不断裂
        assertEquals(3, BackspaceAccel.computeDeleteCount("今天下午三点开会", tick = 14))
        assertEquals(4, BackspaceAccel.computeDeleteCount("明天见，周四开会", tick = 14)) // 命中中文逗号后删 "周四开会"
        assertEquals(1, BackspaceAccel.computeDeleteCount("今天见。", tick = 14))
        assertEquals(2, BackspaceAccel.computeDeleteCount("hi 😊", tick = 15)) // 命中空格后完整删 "😊"
        assertEquals(3, BackspaceAccel.computeDeleteCount("abc😊", tick = 15)) // 删 "c😊" (1 + 2 = 3 char)
        // 精准检验切点落在代理对中间："x😊yz" (len=5: 0='x',1=high,2=low,3='y',4='z')，删 3 会落在 index=2 (low surrogate) → 自动扩到 4 完整删 "😊yz"
        assertEquals(4, BackspaceAccel.computeDeleteCount("x😊yz", tick = 15))
    }

    @Test
    fun polishPrompt_autoLanguageAndDeduplicatesIdenticalHint() {
        val cfg = JevConfig()
        val streamAuto = buildStreamPolishPrompt(
            userDraft = "周四没空，改周五下午3点",
            style = ReplyStyle.NATURAL,
            language = ReplyLanguage.AUTO,
            cfg = cfg,
            userDraftHint = "周四没空，改周五下午3点",
        )
        assertTrue(streamAuto.contains("周四没空，改周五下午3点"))
        assertTrue(streamAuto.contains("若草稿中明确指定了某种目标语言"))
        assertFalse(streamAuto.contains("严格使用与对方来信相同的语言"))
        assertFalse(streamAuto.contains("额外修改要求"))

        val jsonWithDifferentHint = buildPolishDraftPrompt(
            userDraft = "周四没空",
            style = ReplyStyle.FORMAL,
            language = ReplyLanguage.AUTO,
            cfg = cfg,
            userDraftHint = "请语气客气点并用英文输出",
        )
        assertTrue(jsonWithDifferentHint.contains("请语气客气点并用英文输出"))
        assertTrue(jsonWithDifferentHint.contains("额外修改要求"))
        assertTrue(jsonWithDifferentHint.contains("若草稿中明确指定了某种目标语言"))
    }

    @Test
    fun streamDraftParser_threeSectionsAndPartialHumorMarkerGuard() {
        // 1) 全面版流式输出中，尾部出现 ===HUMOR=== 或 【幽默 的半截标记时绝不能泄漏到全面版
        val p1 = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题！\n===FULL===\n收到，我周四上午发你。\n===HU",
            finished = false,
        )
        assertEquals("好的，没问题！", p1.brief)
        assertEquals("收到，我周四上午发你。", p1.comprehensive)
        assertEquals("", p1.humor)
        assertTrue(p1.briefDone)
        assertFalse(p1.comprehensiveDone)
        assertFalse(p1.humorDone)

        val p2 = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题！\n===FULL===\n收到，我周四上午发你。\n=",
            finished = false,
        )
        assertEquals("收到，我周四上午发你。", p2.comprehensive)
        assertEquals("", p2.humor)

        val p3 = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题！\n===FULL===\n收到，我周四上午发你。\n【幽默",
            finished = false,
        )
        assertEquals("收到，我周四上午发你。", p3.comprehensive)
        assertEquals("", p3.humor)

        // 2) HUMOR 标记完整出现后，comprehensiveDone=true，humor 实时流式追加
        val sMid = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题！\n===FULL===\n收到，我周四上午发你。\n===HUMOR===\n放心，我的键盘已经",
            finished = false,
        )
        assertEquals("好的，没问题！", sMid.brief)
        assertEquals("收到，我周四上午发你。", sMid.comprehensive)
        assertEquals("放心，我的键盘已经", sMid.humor)
        assertTrue(sMid.briefDone)
        assertTrue(sMid.comprehensiveDone)
        assertFalse(sMid.humorDone)

        // 3) 流式完成三段齐全
        val sDone = StreamDraftParser.parse(
            "===BRIEF===\n好的，没问题！\n===FULL===\n收到，我周四上午发你。\n===HUMOR===\n放心，我的咖啡和键盘都已经进入战斗状态了，周四见！",
            finished = true,
        )
        assertEquals("放心，我的咖啡和键盘都已经进入战斗状态了，周四见！", sDone.humor)
        assertTrue(sDone.humorDone)

        // 4) 结束时 JSON 3 字段兜底
        val sJson = StreamDraftParser.parse(
            """{"brief":"Ok!","comprehensive":"Sure, sounds great.","humor":"Deal—I'll bring my best thinking cap!"}""",
            finished = true,
        )
        assertEquals("Ok!", sJson.brief)
        assertEquals("Sure, sounds great.", sJson.comprehensive)
        assertEquals("Deal—I'll bring my best thinking cap!", sJson.humor)
        assertTrue(sJson.humorDone)

        // 5) 模型仅返回 2 段时保持向后兼容
        val sTwo = StreamDraftParser.parse("===BRIEF===\n好\n===FULL===\n没问题，明天发你。", finished = true)
        assertEquals("好", sTwo.brief)
        assertEquals("没问题，明天发你。", sTwo.comprehensive)
        assertEquals("", sTwo.humor)
        assertTrue(sTwo.humorDone)
    }

    @Test
    fun parseDualDraft_withHumorAndChinesePreviewAndLabeledFallback() {
        val rawJson = """
            {
              "incoming_zh": "对方问明天能否开会。",
              "brief": "Sure, tomorrow at 3 PM works!",
              "brief_zh": "好的，明天下午3点可以！",
              "comprehensive": "Sounds good, let's meet tomorrow at 3 PM to go over the plan.",
              "comprehensive_zh": "没问题，我们明天下午3点过一下方案。",
              "humor": "Count me in—my calendar finally has a meeting I'm excited about!",
              "humor_zh": "算我一个——我的日程表终于迎来了一个让人期待的会！"
            }
        """.trimIndent()
        val parsed = DualReplyParser.parseDualDraft(rawJson)
        assertEquals("Count me in—my calendar finally has a meeting I'm excited about!", parsed.humor)
        assertEquals("算我一个——我的日程表终于迎来了一个让人期待的会！", parsed.humorZh)

        // 译文与原文相同时去重 & 支持别名 key
        val dupAndAlt = DualReplyParser.parseDualDraft(
            """{"brief":"好","comprehensive":"好的收到","witty":"稳了，包在我身上！","humor_zh":"稳了，包在我身上！"}""",
        )
        assertEquals("稳了，包在我身上！", dupAndAlt.humor)
        assertEquals("", dupAndAlt.humorZh)

        // 中文三段纯文本兜底
        val zhSections = """
            简略版：周四有点忙，改周五吧。
            全面版：不好意思周四排满了，我们改到周五下午三点聊可以吗？
            幽默版：周四我的日程表已经挤成早高峰地铁啦，周五下午三点咱们宽松碰头怎么样？
        """.trimIndent()
        val zhParsed = DualReplyParser.parseDualDraft(zhSections)
        assertEquals("周四有点忙，改周五吧。", zhParsed.brief)
        assertTrue(zhParsed.comprehensive.contains("周五下午三点"))
        assertTrue(zhParsed.humor.contains("早高峰地铁"))

        // 英文三段纯文本兜底
        val enSections = """
            Brief: Friday works better for me.
            Comprehensive: Thursday is packed on my side, so could we move to Friday at 3 PM?
            Humor: My Thursday calendar is playing Tetris—how about Friday at 3 PM instead?
        """.trimIndent()
        val enParsed = DualReplyParser.parseDualDraft(enSections)
        assertTrue(enParsed.humor.contains("Tetris"))

        // 单条清洗剥离幽默版前缀
        assertEquals("哈哈没问题！", DualReplyParser.cleanSingleText("幽默版：「哈哈没问题！」"))
    }

    @Test
    fun promptBuilders_humorToggleAndGuidanceAndMoreHumorousRefine() {
        val customRule = "带点温暖自嘲，但保持专业"
        val cfgOn = JevConfig(enableHumorReply = true, humorGuidance = customRule)
        val cfgOff = JevConfig(enableHumorReply = false, humorGuidance = customRule)

        val streamOn = buildStreamDualReplyPrompt("Hi", "明天聊", ReplyStyle.NATURAL, ReplyIntent.AGREE, ReplyLanguage.ZH, cfgOn)
        assertTrue(streamOn.contains(STREAM_HUMOR_MARKER))
        assertTrue(streamOn.contains(customRule))
        assertTrue(streamOn.contains("三段格式"))

        val streamOff = buildStreamDualReplyPrompt("Hi", "明天聊", ReplyStyle.NATURAL, ReplyIntent.AGREE, ReplyLanguage.ZH, cfgOff)
        assertFalse(streamOff.contains(STREAM_HUMOR_MARKER))
        assertFalse(streamOff.contains(customRule))
        assertTrue(streamOff.contains("两段格式"))

        val polishStreamOn = buildStreamPolishPrompt("明天聊", ReplyStyle.NATURAL, ReplyLanguage.AUTO, cfgOn)
        assertTrue(polishStreamOn.contains(STREAM_HUMOR_MARKER))
        val polishStreamOff = buildStreamPolishPrompt("明天聊", ReplyStyle.NATURAL, ReplyLanguage.AUTO, cfgOff)
        assertFalse(polishStreamOff.contains(STREAM_HUMOR_MARKER))

        val jsonOnZh = buildDualReplyPrompt("Hi", null, ReplyStyle.NATURAL, ReplyIntent.AUTO, ReplyLanguage.EN, cfgOn.copy(showChinesePreview = true))
        assertTrue(jsonOnZh.contains("\"humor\""))
        assertTrue(jsonOnZh.contains("\"humor_zh\""))

        val jsonOff = buildDualReplyPrompt("Hi", null, ReplyStyle.NATURAL, ReplyIntent.AUTO, ReplyLanguage.EN, cfgOff)
        assertFalse(jsonOff.contains("\"humor\""))

        val polishJsonOn = buildPolishDraftPrompt("tomorrow works", ReplyStyle.CASUAL, ReplyLanguage.EN, cfgOn)
        assertTrue(polishJsonOn.contains("\"humor\""))
        val polishJsonOff = buildPolishDraftPrompt("tomorrow works", ReplyStyle.CASUAL, ReplyLanguage.EN, cfgOff)
        assertFalse(polishJsonOff.contains("\"humor\""))

        assertEquals("more_humorous", RefineAction.MORE_HUMOROUS.id)
        assertEquals("更幽默", RefineAction.MORE_HUMOROUS.label)
        val refinePrompt = buildRefinePrompt("Hi", "Ok tomorrow", RefineAction.MORE_HUMOROUS, cfgOn)
        assertTrue(refinePrompt.contains("更幽默"))

        // 旧配置缺失 enableHumorReply 时默认开启；显式关闭后持久化保留
        val legacyCfg = JevConfig.fromJson(JSONObject().put("fastMode", true))
        assertTrue(legacyCfg.enableHumorReply)
        assertEquals(DEFAULT_HUMOR_GUIDANCE, legacyCfg.humorGuidance)

        val restoredOff = JevConfig.fromJson(cfgOff.toJson())
        assertFalse(restoredOff.enableHumorReply)
        assertEquals(customRule, restoredOff.humorGuidance)
    }
}
