package com.jev.simple.core

import kotlinx.coroutines.CancellationException

// MARK: - 单步双版生成管线（含中文对照预览）

enum class GenerationSource(val label: String) {
    CLIPBOARD("基于对方消息"),
    CLIPBOARD_WITH_HINT("基于对方消息 + 你的要点"),
    USER_DRAFT("润色你的草稿"),
}

data class DualReplyResult(
    val source: GenerationSource,
    val sourceText: String,
    val userHint: String? = null,
    val brief: String = "",
    val comprehensive: String = "",
    val briefZh: String = "",
    val comprehensiveZh: String = "",
    val incomingZh: String = "",
    val elapsedSec: Double = 0.0,
    val fatalError: String? = null,
)

data class RefineResult(
    val text: String = "",
    val zhPreview: String = "",
    val error: String? = null,
)

class JevPipeline(private val cfg: JevConfig) {
    private val draft = JevDraft(cfg)

    val isConfigured: Boolean get() = draft.isConfigured

    suspend fun generateFromClipboard(
        incomingMessage: String,
        userHint: String?,
        style: ReplyStyle,
        intent: ReplyIntent,
        language: ReplyLanguage,
    ): DualReplyResult {
        val start = System.currentTimeMillis()
        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        val msg = incomingMessage.trim()
        val hint = userHint?.trim()?.takeIf { it.isNotEmpty() }
        val source = if (hint != null) GenerationSource.CLIPBOARD_WITH_HINT else GenerationSource.CLIPBOARD

        if (msg.isEmpty()) {
            return DualReplyResult(
                source = source,
                sourceText = "",
                userHint = hint,
                fatalError = "剪贴板是空的：请先在聊天软件里长按对方消息点「复制」，再回来生成回复。",
            )
        }
        if (!draft.isConfigured) {
            return DualReplyResult(
                source = source,
                sourceText = msg,
                userHint = hint,
                fatalError = "请先打开「双版回信」App →「模型」页填写 API Key。",
            )
        }

        return try {
            val dual = draft.generateDualReply(
                incomingMessage = msg,
                userDraftHint = hint,
                style = style,
                intent = intent,
                language = language,
            )
            DualReplyResult(
                source = source,
                sourceText = msg,
                userHint = hint,
                brief = dual.brief,
                comprehensive = dual.comprehensive,
                briefZh = dual.briefZh,
                comprehensiveZh = dual.comprehensiveZh,
                incomingZh = dual.incomingZh,
                elapsedSec = elapsed(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DualReplyResult(
                source = source,
                sourceText = msg,
                userHint = hint,
                elapsedSec = elapsed(),
                fatalError = e.message ?: "生成失败，请检查网络与模型配置。",
            )
        }
    }

    suspend fun polishDraft(
        userDraft: String,
        style: ReplyStyle,
        language: ReplyLanguage,
    ): DualReplyResult {
        val start = System.currentTimeMillis()
        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        val text = userDraft.trim()
        if (text.isEmpty()) {
            return DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = "",
                fatalError = "当前输入框里没有文字：请先用打字键盘输入你的想法或草稿，再点「润色我写的内容」。",
            )
        }
        if (!draft.isConfigured) {
            return DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = text,
                fatalError = "请先打开「双版回信」App →「模型」页填写 API Key。",
            )
        }

        return try {
            val dual = draft.polishUserDraft(
                userDraft = text,
                style = style,
                language = language,
            )
            DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = text,
                brief = dual.brief,
                comprehensive = dual.comprehensive,
                briefZh = dual.briefZh,
                comprehensiveZh = dual.comprehensiveZh,
                elapsedSec = elapsed(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = text,
                elapsedSec = elapsed(),
                fatalError = e.message ?: "润色失败，请检查网络与模型配置。",
            )
        }
    }

    suspend fun refineDraft(
        originalIncoming: String?,
        currentDraft: String,
        action: RefineAction,
    ): RefineResult {
        val text = currentDraft.trim()
        if (text.isEmpty()) return RefineResult(error = "文稿为空，无法微调")
        if (!draft.isConfigured) {
            return RefineResult(error = "请先打开「双版回信」App →「模型」页填写 API Key。")
        }

        return try {
            val refined = draft.refineSingleDraft(
                originalIncoming = originalIncoming,
                currentDraft = text,
                action = action,
            )
            RefineResult(text = refined.text, zhPreview = refined.zhPreview)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RefineResult(error = e.message ?: "微调失败，请重试")
        }
    }
}
