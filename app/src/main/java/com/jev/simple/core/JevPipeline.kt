package com.jev.simple.core

import kotlinx.coroutines.CancellationException

// MARK: - 双版生成管线（默认 SSE 单次流式秒出 + 可选自动中文对照 + 按需翻译）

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
    val humor: String = "",
    val briefZh: String = "",
    val comprehensiveZh: String = "",
    val humorZh: String = "",
    val incomingZh: String = "",
    val elapsedSec: Double = 0.0,
    val streaming: Boolean = false,
    val briefReady: Boolean = false,
    val comprehensiveReady: Boolean = false,
    val humorEnabled: Boolean = true,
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
        onUpdate: (suspend (DualReplyResult) -> Unit)? = null,
    ): DualReplyResult {
        val start = System.currentTimeMillis()
        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        val msg = incomingMessage.trim()
        val hint = userHint?.trim()?.takeIf { it.isNotEmpty() }
        val source = if (hint != null) GenerationSource.CLIPBOARD_WITH_HINT else GenerationSource.CLIPBOARD
        val humorEnabled = cfg.enableHumorReply

        if (msg.isEmpty()) {
            return DualReplyResult(
                source = source,
                sourceText = "",
                userHint = hint,
                humorEnabled = humorEnabled,
                fatalError = "剪贴板是空的：请先在聊天软件里长按对方消息点「复制」，再回来生成回复。",
            )
        }
        if (!draft.isConfigured) {
            return DualReplyResult(
                source = source,
                sourceText = msg,
                userHint = hint,
                humorEnabled = humorEnabled,
                fatalError = "请先打开「双版回信」App →「模型」页填写 API Key。",
            )
        }

        return try {
            if (!cfg.showChinesePreview) {
                var lastEmitMs = 0L
                var prevBriefDone = false
                var prevCompDone = false
                val finalRaw = draft.streamDualReply(
                    incomingMessage = msg,
                    userDraftHint = hint,
                    style = style,
                    intent = intent,
                    language = language,
                ) { accumulated ->
                    if (onUpdate == null) return@streamDualReply
                    val snap = StreamDraftParser.parse(accumulated, finished = false)
                    val now = System.currentTimeMillis()
                    val flippedDone = (!prevBriefDone && snap.briefDone) || (!prevCompDone && snap.comprehensiveDone)
                    if (flippedDone || now - lastEmitMs >= STREAM_THROTTLE_MS) {
                        prevBriefDone = snap.briefDone
                        prevCompDone = snap.comprehensiveDone
                        lastEmitMs = now
                        onUpdate(
                            DualReplyResult(
                                source = source,
                                sourceText = msg,
                                userHint = hint,
                                brief = snap.brief,
                                comprehensive = snap.comprehensive,
                                humor = if (humorEnabled) snap.humor else "",
                                elapsedSec = elapsed(),
                                streaming = true,
                                briefReady = snap.briefDone || snap.brief.isNotEmpty(),
                                comprehensiveReady = snap.comprehensiveDone || snap.comprehensive.isNotEmpty(),
                                humorEnabled = humorEnabled,
                            ),
                        )
                    }
                }
                val finalSnap = StreamDraftParser.parse(finalRaw, finished = true)
                if (finalSnap.brief.isBlank() && finalSnap.comprehensive.isBlank() && finalSnap.humor.isBlank()) {
                    throw JevErrors.emptyReply()
                }
                DualReplyResult(
                    source = source,
                    sourceText = msg,
                    userHint = hint,
                    brief = finalSnap.brief,
                    comprehensive = finalSnap.comprehensive,
                    humor = if (humorEnabled) finalSnap.humor else "",
                    elapsedSec = elapsed(),
                    streaming = false,
                    briefReady = true,
                    comprehensiveReady = true,
                    humorEnabled = humorEnabled,
                )
            } else {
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
                    humor = if (humorEnabled) dual.humor else "",
                    briefZh = dual.briefZh,
                    comprehensiveZh = dual.comprehensiveZh,
                    humorZh = if (humorEnabled) dual.humorZh else "",
                    incomingZh = dual.incomingZh,
                    elapsedSec = elapsed(),
                    streaming = false,
                    briefReady = true,
                    comprehensiveReady = true,
                    humorEnabled = humorEnabled,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DualReplyResult(
                source = source,
                sourceText = msg,
                userHint = hint,
                elapsedSec = elapsed(),
                humorEnabled = humorEnabled,
                fatalError = e.message ?: "生成失败，请检查网络与模型配置。",
            )
        }
    }

    suspend fun polishDraft(
        userDraft: String,
        style: ReplyStyle,
        language: ReplyLanguage,
        userHint: String? = null,
        onUpdate: (suspend (DualReplyResult) -> Unit)? = null,
    ): DualReplyResult {
        val start = System.currentTimeMillis()
        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        val text = userDraft.trim()
        val hint = userHint?.trim()?.takeIf { it.isNotEmpty() }
        val humorEnabled = cfg.enableHumorReply
        if (text.isEmpty()) {
            return DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = "",
                userHint = hint,
                humorEnabled = humorEnabled,
                fatalError = "当前输入框里没有文字：请先用打字键盘输入你的想法或草稿，再点「润色我写的内容」。",
            )
        }
        if (!draft.isConfigured) {
            return DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = text,
                userHint = hint,
                humorEnabled = humorEnabled,
                fatalError = "请先打开「双版回信」App →「模型」页填写 API Key。",
            )
        }

        return try {
            if (!cfg.showChinesePreview) {
                var lastEmitMs = 0L
                var prevBriefDone = false
                var prevCompDone = false
                val finalRaw = draft.streamPolishDraft(
                    userDraft = text,
                    style = style,
                    language = language,
                    userHint = hint,
                ) { accumulated ->
                    if (onUpdate == null) return@streamPolishDraft
                    val snap = StreamDraftParser.parse(accumulated, finished = false)
                    val now = System.currentTimeMillis()
                    val flippedDone = (!prevBriefDone && snap.briefDone) || (!prevCompDone && snap.comprehensiveDone)
                    if (flippedDone || now - lastEmitMs >= STREAM_THROTTLE_MS) {
                        prevBriefDone = snap.briefDone
                        prevCompDone = snap.comprehensiveDone
                        lastEmitMs = now
                        onUpdate(
                            DualReplyResult(
                                source = GenerationSource.USER_DRAFT,
                                sourceText = text,
                                userHint = hint,
                                brief = snap.brief,
                                comprehensive = snap.comprehensive,
                                humor = if (humorEnabled) snap.humor else "",
                                elapsedSec = elapsed(),
                                streaming = true,
                                briefReady = snap.briefDone || snap.brief.isNotEmpty(),
                                comprehensiveReady = snap.comprehensiveDone || snap.comprehensive.isNotEmpty(),
                                humorEnabled = humorEnabled,
                            ),
                        )
                    }
                }
                val finalSnap = StreamDraftParser.parse(finalRaw, finished = true)
                if (finalSnap.brief.isBlank() && finalSnap.comprehensive.isBlank() && finalSnap.humor.isBlank()) {
                    throw JevErrors.emptyReply()
                }
                DualReplyResult(
                    source = GenerationSource.USER_DRAFT,
                    sourceText = text,
                    userHint = hint,
                    brief = finalSnap.brief,
                    comprehensive = finalSnap.comprehensive,
                    humor = if (humorEnabled) finalSnap.humor else "",
                    elapsedSec = elapsed(),
                    streaming = false,
                    briefReady = true,
                    comprehensiveReady = true,
                    humorEnabled = humorEnabled,
                )
            } else {
                val dual = draft.polishUserDraft(
                    userDraft = text,
                    style = style,
                    language = language,
                    userHint = hint,
                )
                DualReplyResult(
                    source = GenerationSource.USER_DRAFT,
                    sourceText = text,
                    userHint = hint,
                    brief = dual.brief,
                    comprehensive = dual.comprehensive,
                    humor = if (humorEnabled) dual.humor else "",
                    briefZh = dual.briefZh,
                    comprehensiveZh = dual.comprehensiveZh,
                    humorZh = if (humorEnabled) dual.humorZh else "",
                    elapsedSec = elapsed(),
                    streaming = false,
                    briefReady = true,
                    comprehensiveReady = true,
                    humorEnabled = humorEnabled,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = text,
                userHint = hint,
                elapsedSec = elapsed(),
                humorEnabled = humorEnabled,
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

    suspend fun translateToZh(text: String): RefineResult {
        val clean = text.trim()
        if (clean.isEmpty()) return RefineResult(error = "没有可翻译的内容")
        if (!draft.isConfigured) {
            return RefineResult(error = "请先打开「双版回信」App →「模型」页填写 API Key。")
        }

        return try {
            RefineResult(text = draft.translateToZh(clean))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RefineResult(error = e.message ?: "翻译失败，请重试")
        }
    }

    companion object {
        private const val STREAM_THROTTLE_MS = 60L
    }
}
