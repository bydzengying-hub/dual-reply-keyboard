package com.jev.simple.ime

import android.content.Context
import com.jev.simple.core.DualReplyResult
import com.jev.simple.core.GenerationSource
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
import com.jev.simple.core.PendingHintSession
import com.jev.simple.core.ReplyIntent
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * 进程级主线程协同桥 + 后台流式生成宿主：连接 [JevImeService] 与轻量悬浮框 [HintInputActivity]。
 *
 * 关键设计：
 *   1. Android 从「双版回信键盘」切去常规拼音/外语键盘时会销毁 [JevImeService] 实例，因此要点内容、
 *      来源消息、生成偏好与后台 SSE 任务全部由进程级 [HintBridge] + [JevStore] 托管，
 *      不会因 [JevImeService.onDestroy] 而丢失。
 *   2. 点击「确定并生成」瞬间立刻清零「切去常规键盘」标记，彻底避免 5 秒内切回被反向踢回常规键盘。
 */
object HintBridge {
    private const val DEFAULT_SWITCH_TIMEOUT_MS = 5_000L
    private const val DEFAULT_VOICE_TIMEOUT_MS = 10_000L
    private const val MAX_SESSION_AGE_MS = 30L * 60L * 1000L

    private val bgScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var bgJob: Job? = null

    @Volatile
    var isHintActivityVisible: Boolean = false

    @Volatile
    var popupPreviewListener: ((DualReplyResult) -> Unit)? = null

    @Volatile
    var imeResultListener: ((Long, DualReplyResult) -> Unit)? = null

    @Volatile
    var latestSession: PendingHintSession? = null
        private set

    @Volatile
    var latestBgResult: DualReplyResult? = null
        private set

    @Volatile
    var latestBgSessionSeq: Long = 0L
        private set

    @Volatile
    var lastInsertedText: String? = null

    @Volatile
    var lastAutoTriggeredField: String? = null

    @Volatile
    var lastAutoTriggeredClipboard: String? = null

    private var switchToRegularAtMs: Long = 0L
    private var startVoiceAfterPermAtMs: Long = 0L
    private var waitingReturnToIme: Boolean = false
    private var activeHintActivity: WeakReference<HintInputActivity>? = null

    fun markSwitchToRegularKeyboard() {
        switchToRegularAtMs = System.currentTimeMillis()
    }

    fun clearSwitchToRegularKeyboard() {
        switchToRegularAtMs = 0L
    }

    fun consumeSwitchToRegularKeyboard(maxAgeMs: Long = DEFAULT_SWITCH_TIMEOUT_MS): Boolean {
        val t = switchToRegularAtMs
        switchToRegularAtMs = 0L
        if (t == 0L) return false
        return (System.currentTimeMillis() - t) in 0..maxAgeMs
    }

    fun markStartVoiceAfterPermission() {
        startVoiceAfterPermAtMs = System.currentTimeMillis()
    }

    fun consumeStartVoiceAfterPermission(maxAgeMs: Long = DEFAULT_VOICE_TIMEOUT_MS): Boolean {
        val t = startVoiceAfterPermAtMs
        startVoiceAfterPermAtMs = 0L
        if (t == 0L) return false
        return (System.currentTimeMillis() - t) in 0..maxAgeMs
    }

    fun attachHintActivity(activity: HintInputActivity) {
        activeHintActivity = WeakReference(activity)
    }

    fun prepareLaunchContext(context: Context, session: PendingHintSession) {
        JevStore.init(context)
        val normalized = session.copy(
            hint = session.hint.trim(),
            pendingGenerate = false,
            updatedAtMs = System.currentTimeMillis(),
        )
        latestSession = normalized
        JevStore.savePendingHintSession(normalized)
        waitingReturnToIme = false
        markSwitchToRegularKeyboard()
    }

    fun submitHintFromPopup(context: Context, hintText: String, activity: HintInputActivity) {
        JevStore.init(context)
        clearSwitchToRegularKeyboard()
        waitingReturnToIme = true
        activeHintActivity = WeakReference(activity)

        val base = latestSession ?: JevStore.loadPendingHintSession() ?: PendingHintSession()
        val cleanedHint = hintText.trim()
        val now = System.currentTimeMillis()
        val updated = base.copy(
            hint = cleanedHint,
            pendingGenerate = true,
            updatedAtMs = now,
        )
        latestSession = updated
        JevStore.savePendingHintSession(updated)

        startBackgroundGeneration(updated)
    }

    private fun startBackgroundGeneration(session: PendingHintSession) {
        latestBgSessionSeq += 1
        val seq = latestBgSessionSeq
        bgJob?.cancel()

        val sourceText = session.sourceText.trim()
        val hintOrNull = session.hint.trim().ifEmpty { null }
        if (sourceText.isEmpty()) {
            val cleared = session.copy(pendingGenerate = false, updatedAtMs = System.currentTimeMillis())
            latestSession = cleared
            JevStore.savePendingHintSession(cleared)
            latestBgResult = null
            return
        }

        val cfg = JevStore.loadConfig()
        val pipeline = JevPipeline(cfg)
        val style = session.styleId?.let { ReplyStyle.fromId(it) } ?: cfg.defaultStyle
        val intent = ReplyIntent.fromId(session.intentId)
        val language = session.languageId?.let { ReplyLanguage.fromId(it) } ?: cfg.defaultLanguage
        val isPolish = session.sourceAction == PendingHintSession.ACTION_POLISH

        val initialSrc = when {
            isPolish -> GenerationSource.USER_DRAFT
            hintOrNull != null -> GenerationSource.CLIPBOARD_WITH_HINT
            else -> GenerationSource.CLIPBOARD
        }
        val initialResult = DualReplyResult(
            source = initialSrc,
            sourceText = sourceText,
            userHint = hintOrNull,
            streaming = true,
            briefReady = false,
            humorEnabled = cfg.enableHumorReply,
        )
        latestBgResult = initialResult
        popupPreviewListener?.invoke(initialResult)
        imeResultListener?.invoke(seq, initialResult)

        bgJob = bgScope.launch {
            try {
                val res = if (isPolish) {
                    pipeline.polishDraft(
                        userDraft = sourceText,
                        style = style,
                        language = language,
                        userHint = hintOrNull,
                        onUpdate = { partial ->
                            withContext(Dispatchers.Main) {
                                if (seq != latestBgSessionSeq) return@withContext
                                latestBgResult = partial
                                popupPreviewListener?.invoke(partial)
                                imeResultListener?.invoke(seq, partial)
                            }
                        },
                    )
                } else {
                    pipeline.generateFromClipboard(
                        incomingMessage = sourceText,
                        userHint = hintOrNull,
                        style = style,
                        intent = intent,
                        language = language,
                        onUpdate = { partial ->
                            withContext(Dispatchers.Main) {
                                if (seq != latestBgSessionSeq) return@withContext
                                latestBgResult = partial
                                popupPreviewListener?.invoke(partial)
                                imeResultListener?.invoke(seq, partial)
                            }
                        },
                    )
                }
                if (seq != latestBgSessionSeq) return@launch
                latestBgResult = res
                val doneSession = (latestSession ?: session).copy(
                    pendingGenerate = false,
                    updatedAtMs = System.currentTimeMillis(),
                )
                latestSession = doneSession
                JevStore.savePendingHintSession(doneSession)
                popupPreviewListener?.invoke(res)
                imeResultListener?.invoke(seq, res)
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun getOrRestoreSession(context: Context): PendingHintSession? {
        JevStore.init(context)
        val candidate = latestSession ?: JevStore.loadPendingHintSession() ?: return null
        if (candidate.updatedAtMs > 0L && (System.currentTimeMillis() - candidate.updatedAtMs) > MAX_SESSION_AGE_MS) {
            latestSession = null
            JevStore.clearPendingHintSession()
            return null
        }
        if (latestSession == null) {
            latestSession = candidate
        }
        return candidate
    }

    fun markPendingGenerateConsumed(context: Context) {
        JevStore.init(context)
        val cur = latestSession ?: JevStore.loadPendingHintSession() ?: return
        if (!cur.pendingGenerate) return
        val updated = cur.copy(pendingGenerate = false)
        latestSession = updated
        JevStore.savePendingHintSession(updated)
    }

    fun updatePersistedHint(context: Context, session: PendingHintSession?) {
        JevStore.init(context)
        bgJob?.cancel()
        latestBgResult = null
        if (session == null) {
            latestSession = null
            JevStore.clearPendingHintSession()
        } else {
            val normalized = session.copy(
                hint = session.hint.trim(),
                pendingGenerate = false,
                updatedAtMs = System.currentTimeMillis(),
            )
            latestSession = normalized
            JevStore.savePendingHintSession(normalized)
        }
    }

    fun recordLocalSession(context: Context, session: PendingHintSession) {
        updatePersistedHint(context, session)
    }

    fun consumeWaitingReturnToIme(): Boolean {
        val pending = waitingReturnToIme
        waitingReturnToIme = false
        return pending
    }

    fun finishHintActivity() {
        val act = activeHintActivity?.get()
        activeHintActivity = null
        isHintActivityVisible = false
        waitingReturnToIme = false
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            act.finish()
        }
    }

    fun onHintActivityDestroyed(activity: HintInputActivity) {
        if (activeHintActivity?.get() === activity) {
            activeHintActivity = null
            isHintActivityVisible = false
        }
    }
}
