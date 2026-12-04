package com.jev.simple.ime

import java.lang.ref.WeakReference

/**
 * 进程内主线程协同桥：连接 [JevImeService] 与轻量悬浮框 [HintInputActivity]。
 *
 * 注意：Android 上处于同一个 App 进程中的 InputMethodService 与 Activity 共享内存，
 * 通过弱引用与超时标记，可避免弹窗切输入法时误触发剪贴板重算或泄漏 Activity。
 */
object HintBridge {
    private const val DEFAULT_SWITCH_TIMEOUT_MS = 5_000L
    private const val DEFAULT_VOICE_TIMEOUT_MS = 10_000L

    @Volatile
    var isHintActivityVisible: Boolean = false

    @Volatile
    var hintSubmitListener: ((String) -> Unit)? = null

    private var switchToRegularAtMs: Long = 0L
    private var startVoiceAfterPermAtMs: Long = 0L
    private var waitingReturnToIme: Boolean = false
    private var activeHintActivity: WeakReference<HintInputActivity>? = null

    fun markSwitchToRegularKeyboard() {
        switchToRegularAtMs = System.currentTimeMillis()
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

    fun submitHintFromPopup(hintText: String, activity: HintInputActivity) {
        waitingReturnToIme = true
        activeHintActivity = WeakReference(activity)
        hintSubmitListener?.invoke(hintText)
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
            waitingReturnToIme = false
        }
    }
}
