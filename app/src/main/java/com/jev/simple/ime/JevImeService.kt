package com.jev.simple.ime

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.jev.simple.R
import com.jev.simple.core.AutoTriggerDecision
import com.jev.simple.core.AutoTriggerPlanner
import com.jev.simple.core.BackspaceAccel
import com.jev.simple.core.DualReplyResult
import com.jev.simple.core.GenerationSource
import com.jev.simple.core.ImeStatus
import com.jev.simple.core.IntentHintState
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
import com.jev.simple.core.PendingHintSession
import com.jev.simple.core.RefineAction
import com.jev.simple.core.ReplyIntent
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle
import com.jev.simple.ui.MainActivity
import com.jev.simple.ui.Ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 双版回信键盘 v1.5.0：适用于 WhatsApp、Viber、微信、短信等全部聊天 App。
 *
 * 核心体验：
 *   1. 单次 SSE 流式请求依次弹出 ⚡ 简略版 → 📄 全面版 → 😄 幽默版（幽默版可在「偏好」随时开关）。
 *   2. 输入框有文字即自动作为要点直接生成推荐回复（不依赖先复制对方消息）；同时复制了新消息时自动合并作答。
 *   3. 顶栏 ⌫ 删除键支持短按单删与长按高速加速连删（按词/按块快速清空）。
 *   4. 简略版正上方固定「意图要点输入框」：点输入框弹出轻量悬浮窗调常规键盘打字，要点与后台生成由进程级 HintBridge 托管；或点 🎤 直接语音说要点。
 *   5. 填入时自动整段替换输入框原草稿，结果页支持「结合剪贴板」按需引用剪贴板内容，填入永远只插纯净正文。
 */
class JevImeService : InputMethodService() {

    private enum class Mode { IDLE, LOADING, RESULT, REFINE, ERROR }

    private enum class LastAction { NONE, CLIPBOARD, POLISH, REFINE }

    private enum class DraftSlot(val badgeText: String, val badgeColorRes: Int) {
        BRIEF("⚡ 简略版", R.color.brief_badge),
        COMPREHENSIVE("📄 全面版", R.color.full_badge),
        HUMOR("😄 幽默版", R.color.humor_badge);

        fun textOf(res: DualReplyResult?): String = when (this) {
            BRIEF -> res?.brief.orEmpty()
            COMPREHENSIVE -> res?.comprehensive.orEmpty()
            HUMOR -> res?.humor.orEmpty()
        }

        fun zhOf(res: DualReplyResult?): String = when (this) {
            BRIEF -> res?.briefZh.orEmpty()
            COMPREHENSIVE -> res?.comprehensiveZh.orEmpty()
            HUMOR -> res?.humorZh.orEmpty()
        }
    }

    private var mode = Mode.IDLE
    private var lastAction = LastAction.NONE
    private var loadingText = "正在生成回复…"
    private var errorText = ""

    private var selectedIntent: ReplyIntent = ReplyIntent.AUTO
    private var selectedStyleOverride: ReplyStyle? = null
    private var selectedLanguageOverride: ReplyLanguage? = null

    private var currentResult: DualReplyResult? = null
    private var refiningSlot: DraftSlot = DraftSlot.BRIEF
    private var lastRefineAction: RefineAction? = null
    private var lastInsertedText: String? = null
    private var lastAutoTriggeredClipboard: String? = null
    private var requestSeq: Long = 0L

    private var lastClipboardReq: String = ""
    private var lastUserHintReq: String? = null
    private var lastPolishReq: String = ""

    private val hintState = IntentHintState()
    private var pendingShowSelfUntilMs: Long = 0L
    private var attachedBgSeq: Long = 0L
    private var lastSyncedSessionUpdatedAtMs: Long = 0L
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening: Boolean = false
    private var voicePartialText: String = ""

    private val backspaceHandler = Handler(Looper.getMainLooper())
    private var backspaceTick: Int = 0
    private var isBackspaceHeld: Boolean = false
    private val backspaceRepeatRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!isBackspaceHeld) return
            backspaceTick += 1
            val hasMore = performSmartBackspace(backspaceTick)
            if (hasMore && isBackspaceHeld) {
                backspaceHandler.postDelayed(this, BackspaceAccel.intervalMs(backspaceTick))
            } else {
                stopBackspaceRepeat()
            }
        }
    }

    private val bridgeListener: (Long, DualReplyResult) -> Unit = { seq, res ->
        handleBridgeBgResult(seq, res)
    }

    private var stageLabel: TextView? = null
    private var flashTarget: TextView? = null
    private var statusDot: View? = null
    private var job: Job? = null
    private var translateJob: Job? = null

    // 意图要点栏原地刷新句柄（待机页与结果页共用）
    private var hintBoxContainer: LinearLayout? = null
    private var hintTextView: TextView? = null
    private var hintClearBtn: TextView? = null
    private var hintVoiceBtn: TextView? = null

    // Result 视图原地刷新句柄（流式更新不重建 View，保证点按顺滑）
    private var resultMetaLabel: TextView? = null
    private var incomingZhLabel: TextView? = null
    private var translateIncomingBtn: TextView? = null
    private var briefBodyView: TextView? = null
    private var briefCountView: TextView? = null
    private var briefZhView: TextView? = null
    private var briefTranslateBtn: TextView? = null
    private var briefEditBtn: TextView? = null
    private var briefInsertBtn: TextView? = null
    private var briefRefineBtn: TextView? = null
    private var compBodyView: TextView? = null
    private var compCountView: TextView? = null
    private var compZhView: TextView? = null
    private var compTranslateBtn: TextView? = null
    private var compEditBtn: TextView? = null
    private var compInsertBtn: TextView? = null
    private var compRefineBtn: TextView? = null
    private var humorCardView: LinearLayout? = null
    private var humorBodyView: TextView? = null
    private var humorCountView: TextView? = null
    private var humorZhView: TextView? = null
    private var humorTranslateBtn: TextView? = null
    private var humorEditBtn: TextView? = null
    private var humorInsertBtn: TextView? = null
    private var humorRefineBtn: TextView? = null

    private lateinit var root: PanelLayout
    private lateinit var contentHost: LinearLayout
    private var topBar: LinearLayout? = null
    private var scrollView: ScrollView? = null
    private var fitBlocks: List<View> = emptyList()

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private class PanelLayout(ctx: Context) : LinearLayout(ctx) {
        var desiredHeightPx: Int = 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (desiredHeightPx > 0) {
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(desiredHeightPx, MeasureSpec.EXACTLY),
                )
            } else {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }

    // MARK: - 生命周期

    override fun onCreate() {
        super.onCreate()
        JevStore.init(this)
        lastInsertedText = HintBridge.lastInsertedText
        lastAutoTriggeredClipboard = HintBridge.lastAutoTriggeredClipboard
        HintBridge.imeResultListener = bridgeListener
        syncFromHintBridgeIfNeeded()
    }

    override fun onCreateInputView(): View {
        if (!::root.isInitialized) {
            root = PanelLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Ui.color(this@JevImeService, R.color.panel_bg))
                setPadding(
                    Ui.dp(this@JevImeService, 10),
                    Ui.dp(this@JevImeService, 8),
                    Ui.dp(this@JevImeService, 10),
                    Ui.dp(this@JevImeService, 8),
                )
            }
            runCatching {
                window?.window?.setBackgroundDrawable(
                    ColorDrawable(Ui.color(this, R.color.panel_bg)),
                )
            }

            val bar = buildTopBar()
            topBar = bar
            root.addView(
                bar,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            contentHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            root.addView(
                contentHost,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        render()
        return root
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        syncFromHintBridgeIfNeeded()
        if (HintBridge.consumeWaitingReturnToIme()) {
            HintBridge.clearSwitchToRegularKeyboard()
            HintBridge.finishHintActivity()
            pendingShowSelfUntilMs = System.currentTimeMillis() + 2_500L
            runCatching { requestShowSelf(0) }
        } else if (attribute?.packageName != packageName && System.currentTimeMillis() <= pendingShowSelfUntilMs) {
            pendingShowSelfUntilMs = 0L
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { requestShowSelf(0) }
            }, 80L)
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        JevStore.saveImeStatus(ImeStatus(System.currentTimeMillis()))
        lastInsertedText = HintBridge.lastInsertedText
        if (lastAutoTriggeredClipboard == null) {
            lastAutoTriggeredClipboard = HintBridge.lastAutoTriggeredClipboard
        }

        syncFromHintBridgeIfNeeded()

        // 1) 从悬浮输入框点击「确定并生成」选回本键盘：关闭悬浮窗并直接展示已恢复要点的结果页
        val justReturned = HintBridge.consumeWaitingReturnToIme()
        if (justReturned) {
            HintBridge.clearSwitchToRegularKeyboard()
            HintBridge.finishHintActivity()
            pendingShowSelfUntilMs = 0L
            render()
            return
        }

        // 2) 悬浮输入框刚打开并聚焦：自动切去用户的常规拼音/英/匈键盘
        if (info?.packageName == packageName && HintBridge.consumeSwitchToRegularKeyboard()) {
            switchToPreviousOrNextKeyboard()
            return
        }

        // 3) 悬浮窗仍在前台时不触发剪贴板或输入框自动生成
        if (info?.packageName == packageName && HintBridge.isHintActivityVisible) {
            return
        }

        // 4) 刚授予麦克风权限：切回后自动开麦识别
        if (HintBridge.consumeStartVoiceAfterPermission()) {
            root.post { startVoiceInput() }
            return
        }

        updateTopBarDot()
        prewarm()

        val clip = readClipboardText()
        val hintCleared = hintState.onClipboardObserved(clip)
        if (hintCleared) {
            lastUserHintReq = null
            HintBridge.updatePersistedHint(this, null)
        }

        val sensitive = isSensitiveField(info)
        val fieldText = if (sensitive) "" else readInputFieldText()
        val returningFromHint = System.currentTimeMillis() <= pendingShowSelfUntilMs
        val cfg = JevStore.loadConfig()
        if (!returningFromHint &&
            !sensitive &&
            JevPipeline(cfg).isConfigured &&
            mode != Mode.LOADING &&
            currentResult?.streaming != true
        ) {
            val decision = AutoTriggerPlanner.decide(
                fieldText = fieldText,
                clipboard = clip,
                lastInsertedText = lastInsertedText ?: HintBridge.lastInsertedText,
                lastAutoTriggeredField = HintBridge.lastAutoTriggeredField,
                lastAutoTriggeredClipboard = lastAutoTriggeredClipboard ?: HintBridge.lastAutoTriggeredClipboard,
                explicitHint = hintState.hint,
                autoGenerateEnabled = cfg.autoGenerateOnNewClipboard,
            )
            when (decision) {
                is AutoTriggerDecision.ClipboardWithHint -> {
                    lastAutoTriggeredClipboard = decision.clipboard
                    HintBridge.lastAutoTriggeredClipboard = decision.clipboard
                    val fTrim = fieldText.trim()
                    if (decision.hint != null && fTrim.isNotEmpty() && decision.hint == fTrim) {
                        HintBridge.lastAutoTriggeredField = fTrim
                        hintState.setHint(fTrim, decision.clipboard)
                    }
                    runClipboardGeneration(decision.clipboard, decision.hint)
                    return
                }
                is AutoTriggerDecision.InputFieldOnly -> {
                    HintBridge.lastAutoTriggeredField = decision.fieldText
                    hintState.setHint(decision.fieldText, "")
                    runPolishGeneration(decision.fieldText, null)
                    return
                }
                AutoTriggerDecision.None -> Unit
            }
        }

        when (mode) {
            Mode.IDLE -> render()
            Mode.RESULT -> {
                if (briefBodyView == null) {
                    render()
                } else {
                    currentResult?.let { updateResultViewsInPlace(it) }
                    updateIntentHintBarInPlace()
                    root.post { refit() }
                }
            }
            Mode.LOADING, Mode.ERROR -> render()
            Mode.REFINE -> updateIntentHintBarInPlace()
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopBackspaceRepeat()
        stopVoiceListening(cancelRecognizer = true)
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        stopBackspaceRepeat()
        if (HintBridge.imeResultListener === bridgeListener) {
            HintBridge.imeResultListener = null
        }
        stopVoiceListening(cancelRecognizer = true)
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        job?.cancel()
        translateJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun isSensitiveField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    private fun prewarm() {
        val g = JevStore.loadConfig().generation
        if (g.key.isEmpty() || g.base.isEmpty()) return
        val base = g.base.trimEnd('/')
        Thread {
            runCatching {
                val conn = (URL("${base}/models").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("Authorization", "Bearer ${g.key}")
                }
                try {
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            }
        }.start()
    }

    // MARK: - 顶栏

    private fun buildTopBar(): LinearLayout {
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(this@JevImeService, 8),
                Ui.dp(this@JevImeService, 8),
            )
        }
        statusDot = dot
        updateTopBarDot()

        val titleLabel = Ui.label(this, "双版回信", 13f, R.color.text_primary, bold = true)
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(dot)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(titleLabel)
        }

        val switchBtn = Ui.button(this, "⌨ 切回打字", false, 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
            setOnClickListener { switchToPreviousOrNextKeyboard() }
        }
        val backspace = Ui.button(this, "⌫", false, 13f).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
            setOnClickListener { }
            setupBackspaceTouchListener(this)
        }
        val settingsBtn = Ui.button(this, "⚙", false, 13f).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
            setOnClickListener { openSettings() }
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(switchBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this@JevImeService, 32)))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(backspace, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this@JevImeService, 32)))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(settingsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this@JevImeService, 32)))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupBackspaceTouchListener(btn: TextView) {
        btn.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.alpha = 0.65f
                    stopBackspaceRepeat()
                    isBackspaceHeld = true
                    backspaceTick = 0
                    val hasMore = performSmartBackspace(0)
                    if (hasMore) {
                        backspaceHandler.postDelayed(backspaceRepeatRunnable, BackspaceAccel.INITIAL_DELAY_MS)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.alpha = 1.0f
                    stopBackspaceRepeat()
                    v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1.0f
                    stopBackspaceRepeat()
                    true
                }
                else -> false
            }
        }
    }

    private fun stopBackspaceRepeat() {
        isBackspaceHeld = false
        backspaceTick = 0
        backspaceHandler.removeCallbacks(backspaceRepeatRunnable)
    }

    private fun updateTopBarDot() {
        val dot = statusDot ?: return
        val configured = JevPipeline(JevStore.loadConfig()).isConfigured
        dot.background = Ui.rounded(
            Ui.color(this, if (configured) R.color.risk_low else R.color.warn),
            radiusPx = Ui.dp(this, 4),
        )
    }

    // MARK: - 面板自适应高度

    private fun refit() {
        if (!::root.isInitialized || fitBlocks.isEmpty()) return
        val dm = resources.displayMetrics
        val contentWidth = dm.widthPixels - Ui.dp(this, 20)
        if (contentWidth <= 0) return

        topBar?.measure(
            View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )

        var fixed = 0
        var scrollNatural = 0
        for (b in fitBlocks) {
            b.measure(
                View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            if (b === scrollView) scrollNatural = b.measuredHeight else fixed += b.measuredHeight
        }

        val gaps = Ui.dp(this, 6) * fitBlocks.size
        val chrome = (topBar?.measuredHeight ?: Ui.dp(this, 36)) + Ui.dp(this, 16) + gaps
        val total = chrome + fixed + scrollNatural

        val minH = Ui.dp(this, 210)
        val maxH = (dm.heightPixels * 0.60).toInt()
        val target = total.coerceIn(minH, maxH)

        scrollView?.let { sv ->
            val overflow = (total - target).coerceAtLeast(0)
            val h = (scrollNatural - overflow).coerceAtLeast(Ui.dp(this, 64))
            val lp = sv.layoutParams
            if (lp != null && lp.height != h) {
                lp.height = h
                sv.layoutParams = lp
            }
        }

        if (root.desiredHeightPx != target) {
            root.desiredHeightPx = target
            root.requestLayout()
        }
    }

    // MARK: - 状态渲染

    private fun clearResultHandles() {
        hintBoxContainer = null
        hintTextView = null
        hintClearBtn = null
        hintVoiceBtn = null
        resultMetaLabel = null
        incomingZhLabel = null
        translateIncomingBtn = null
        briefBodyView = null
        briefCountView = null
        briefZhView = null
        briefTranslateBtn = null
        briefEditBtn = null
        briefInsertBtn = null
        briefRefineBtn = null
        compBodyView = null
        compCountView = null
        compZhView = null
        compTranslateBtn = null
        compEditBtn = null
        compInsertBtn = null
        compRefineBtn = null
        humorCardView = null
        humorBodyView = null
        humorCountView = null
        humorZhView = null
        humorTranslateBtn = null
        humorEditBtn = null
        humorInsertBtn = null
        humorRefineBtn = null
    }

    private fun render() {
        if (!::contentHost.isInitialized) return
        updateTopBarDot()
        contentHost.removeAllViews()
        scrollView = null
        stageLabel = null
        flashTarget = null
        clearResultHandles()

        val blocks: List<View> = when (mode) {
            Mode.IDLE -> buildIdle()
            Mode.LOADING -> buildLoading()
            Mode.RESULT -> buildResult()
            Mode.REFINE -> buildRefine()
            Mode.ERROR -> buildError()
        }
        contentHost.addView(
            Ui.stack(this, vertical = true, spacingDp = 6, children = blocks),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        fitBlocks = blocks
        root.post { refit() }
    }

    private fun setMode(m: Mode) {
        mode = m
        render()
    }

    private fun effectiveStyle(): ReplyStyle =
        selectedStyleOverride ?: JevStore.loadConfig().defaultStyle

    private fun effectiveLanguage(): ReplyLanguage =
        selectedLanguageOverride ?: JevStore.loadConfig().defaultLanguage

    // MARK: - 快捷芯片条（待机页与结果页复用）

    private fun buildIntentChipStrip(onPicked: () -> Unit): HorizontalScrollView {
        val intentBtns = ArrayList<Pair<ReplyIntent, TextView>>()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ReplyIntent.entries.forEachIndexed { idx, intent ->
            if (idx > 0) row.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(intent.label, selectedIntent == intent)
            btn.setOnClickListener {
                selectedIntent = intent
                intentBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == selectedIntent)
                }
                onPicked()
            }
            intentBtns += intent to btn
            row.addView(btn)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    private fun buildStyleLangChipStrip(onPicked: () -> Unit): HorizontalScrollView {
        val activeStyle = effectiveStyle()
        val activeLang = effectiveLanguage()
        val styleBtns = ArrayList<Pair<ReplyStyle, TextView>>()
        val langBtns = ArrayList<Pair<ReplyLanguage, TextView>>()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ReplyStyle.entries.forEachIndexed { idx, st ->
            if (idx > 0) row.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(st.shortLabel, activeStyle == st)
            btn.setOnClickListener {
                selectedStyleOverride = st
                styleBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == st)
                }
                onPicked()
            }
            styleBtns += st to btn
            row.addView(btn)
        }
        row.addView(Ui.space(this, 8, horizontal = true))
        row.addView(View(this).apply {
            setBackgroundColor(Ui.color(this@JevImeService, R.color.card_border))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@JevImeService, 1), Ui.dp(this@JevImeService, 18))
        })
        row.addView(Ui.space(this, 8, horizontal = true))
        ReplyLanguage.entries.forEachIndexed { idx, lang ->
            if (idx > 0) row.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(lang.shortLabel, activeLang == lang)
            btn.setOnClickListener {
                selectedLanguageOverride = lang
                langBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == lang)
                }
                onPicked()
            }
            langBtns += lang to btn
            row.addView(btn)
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    private fun buildCombinedQuickSwitchStrip(onPicked: () -> Unit): HorizontalScrollView {
        val activeStyle = effectiveStyle()
        val activeLang = effectiveLanguage()
        val intentBtns = ArrayList<Pair<ReplyIntent, TextView>>()
        val styleBtns = ArrayList<Pair<ReplyStyle, TextView>>()
        val langBtns = ArrayList<Pair<ReplyLanguage, TextView>>()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        ReplyIntent.entries.forEachIndexed { idx, intent ->
            if (idx > 0) row.addView(Ui.space(this, 5, horizontal = true))
            val btn = miniChipButton(intent.label, selectedIntent == intent)
            btn.setOnClickListener {
                selectedIntent = intent
                intentBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == selectedIntent)
                }
                onPicked()
            }
            intentBtns += intent to btn
            row.addView(btn)
        }

        row.addView(Ui.space(this, 7, horizontal = true))
        row.addView(View(this).apply {
            setBackgroundColor(Ui.color(this@JevImeService, R.color.card_border))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@JevImeService, 1), Ui.dp(this@JevImeService, 16))
        })
        row.addView(Ui.space(this, 7, horizontal = true))

        ReplyLanguage.entries.forEachIndexed { idx, lang ->
            if (idx > 0) row.addView(Ui.space(this, 5, horizontal = true))
            val btn = miniChipButton(lang.shortLabel, activeLang == lang)
            btn.setOnClickListener {
                selectedLanguageOverride = lang
                langBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == lang)
                }
                onPicked()
            }
            langBtns += lang to btn
            row.addView(btn)
        }

        row.addView(Ui.space(this, 7, horizontal = true))
        row.addView(View(this).apply {
            setBackgroundColor(Ui.color(this@JevImeService, R.color.card_border))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@JevImeService, 1), Ui.dp(this@JevImeService, 16))
        })
        row.addView(Ui.space(this, 7, horizontal = true))

        ReplyStyle.entries.forEachIndexed { idx, st ->
            if (idx > 0) row.addView(Ui.space(this, 5, horizontal = true))
            val btn = miniChipButton(st.shortLabel, activeStyle == st)
            btn.setOnClickListener {
                selectedStyleOverride = st
                styleBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == st)
                }
                onPicked()
            }
            styleBtns += st to btn
            row.addView(btn)
        }

        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    private fun chipButton(title: String, selected: Boolean): TextView =
        Ui.button(this, title, primary = selected, sizeSp = 12f).apply {
            setPadding(
                Ui.dp(this@JevImeService, 10),
                Ui.dp(this@JevImeService, 5),
                Ui.dp(this@JevImeService, 10),
                Ui.dp(this@JevImeService, 5),
            )
        }

    private fun miniChipButton(title: String, selected: Boolean): TextView =
        Ui.button(this, title, primary = selected, sizeSp = 11f).apply {
            setPadding(
                Ui.dp(this@JevImeService, 8),
                Ui.dp(this@JevImeService, 3),
                Ui.dp(this@JevImeService, 8),
                Ui.dp(this@JevImeService, 3),
            )
        }

    // MARK: - 意图要点输入框（固定显示在待机页生成按钮与结果页「⚡ 简略版」正上方）

    private fun buildIntentHintBar(): LinearLayout {
        val textView = Ui.label(this, "", 12f, R.color.text_secondary, lines = 1).apply {
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        hintTextView = textView

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                Ui.dp(this@JevImeService, 10),
                Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 10),
                Ui.dp(this@JevImeService, 6),
            )
            isClickable = true
            isFocusable = true
            addView(textView)
            setOnClickListener {
                if (isVoiceListening) {
                    stopVoiceListening(cancelRecognizer = true)
                }
                launchHintInputPopup()
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1f)
        }
        hintBoxContainer = box

        val clearBtn = Ui.button(this, "✕", false, 12f).apply {
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                hintState.clear()
                lastUserHintReq = null
                HintBridge.updatePersistedHint(this@JevImeService, null)
                updateIntentHintBarInPlace()
                flash("已清空要点 · 点「换一版」可按无要点重生成", R.color.text_secondary)
            }
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(this@JevImeService, 30),
                Ui.dp(this@JevImeService, 34),
            )
        }
        hintClearBtn = clearBtn

        val voiceBtn = Ui.button(this, "🎤", false, 14f).apply {
            setPadding(0, 0, 0, 0)
            setOnClickListener { toggleVoiceInput() }
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(this@JevImeService, 38),
                Ui.dp(this@JevImeService, 34),
            )
        }
        hintVoiceBtn = voiceBtn

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(box)
            addView(Ui.space(this@JevImeService, 5, horizontal = true))
            addView(clearBtn)
            addView(Ui.space(this@JevImeService, 5, horizontal = true))
            addView(voiceBtn)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 36),
            )
        }
        updateIntentHintBarInPlace()
        return bar
    }

    private fun updateIntentHintBarInPlace() {
        val box = hintBoxContainer
        val textView = hintTextView
        val clearBtn = hintClearBtn
        val voiceBtn = hintVoiceBtn

        val hasHint = hintState.hint.isNotEmpty()
        val highlighted = hasHint || isVoiceListening

        box?.background = Ui.rounded(
            fill = Ui.color(this, R.color.card),
            radiusPx = Ui.dp(this, 10),
            stroke = Ui.color(this, if (highlighted) R.color.brand else R.color.card_border),
            strokePx = Ui.dp(this, 1),
        )

        textView?.apply {
            when {
                isVoiceListening -> {
                    text = if (voicePartialText.isNotEmpty()) {
                        "🎙 正在听… $voicePartialText"
                    } else {
                        "🎙 正在听… 请直接说回复要点"
                    }
                    setTextColor(Ui.color(this@JevImeService, R.color.brand))
                }
                hasHint -> {
                    text = "要点：${hintState.hint}"
                    setTextColor(Ui.color(this@JevImeService, R.color.text_primary))
                }
                else -> {
                    text = "✏️ 意图要点（点此打字或点右侧语音…）"
                    setTextColor(Ui.color(this@JevImeService, R.color.text_secondary))
                }
            }
        }

        clearBtn?.visibility = if (hasHint && !isVoiceListening) View.VISIBLE else View.GONE
        voiceBtn?.let { vb ->
            vb.text = if (isVoiceListening) "⏹" else "🎤"
            Ui.styleButton(this, vb, primary = isVoiceListening)
        }
    }

    // MARK: - 待机视图

    private fun buildIdle(): List<View> {
        val cfg = JevStore.loadConfig()
        val out = ArrayList<View>()
        val clip = readClipboardText()
        if (hintState.onClipboardObserved(clip)) {
            lastUserHintReq = null
            HintBridge.updatePersistedHint(this, null)
        }
        val fieldText = readInputFieldText()

        val previewCard = Ui.card(this).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 8),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 8))
        }
        val previewTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val previewTitle = if (clip.isNotEmpty()) {
            val singleLine = clip.replace('\n', ' ')
            Ui.label(this, "对方消息：「${singleLine}」", 12f, R.color.text_primary, lines = 2)
        } else {
            Ui.label(this, "在 WhatsApp / Viber / 微信 / 短信 长按对方消息点「复制」，再点下方生成", 12f, R.color.text_secondary, lines = 2)
        }
        val refreshBtn = Ui.button(this, "刷新", false, 11f).apply {
            setPadding(Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4))
            setOnClickListener { render() }
        }
        previewTop.addView(previewTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        previewTop.addView(Ui.space(this, 6, horizontal = true))
        previewTop.addView(refreshBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        previewCard.addView(previewTop)

        if (hintState.hint.isEmpty() && fieldText.isNotEmpty() && fieldText != lastInsertedText) {
            val draftSnippet = fieldText.replace('\n', ' ').take(28)
            val suffix = if (fieldText.length > 28) "…" else ""
            previewCard.addView(Ui.space(this, 4))
            previewCard.addView(
                Ui.label(
                    this,
                    "已检测到输入框草稿「${draftSnippet}${suffix}」，生成回复时将作为你的要点",
                    11f,
                    R.color.brief_badge,
                    lines = 1,
                ),
            )
        }
        out += previewCard

        out += buildIntentChipStrip {}
        out += buildStyleLangChipStrip {}
        out += buildIntentHintBar()

        val genLabel = if (cfg.enableHumorReply) {
            "生成 3 版回复（简略 + 全面 + 幽默）"
        } else {
            "生成 2 版回复（简略 + 全面）"
        }
        out += Ui.button(this, genLabel, primary = true, sizeSp = 15f).apply {
            setOnClickListener { generateFromClipboard() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 44),
            )
        }

        val polishBtn = Ui.button(this, "润色我写的内容", primary = false, sizeSp = 13f).apply {
            setOnClickListener { polishInputDraft() }
        }
        val typeSelfBtn = Ui.button(this, "⌨ 自己打字", primary = false, sizeSp = 13f).apply {
            setOnClickListener { switchToPreviousOrNextKeyboard() }
        }
        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(polishBtn, LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 38), 1f))
            addView(Ui.space(this@JevImeService, 8, horizontal = true))
            addView(typeSelfBtn, LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 38), 1f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 38),
            )
        }

        if (!JevPipeline(cfg).isConfigured) {
            out += Ui.label(
                this,
                "⚠️ 未配置 API Key：点右上角 ⚙ 进入「模型」页填写后即可使用",
                12f,
                R.color.warn,
            ).apply {
                setOnClickListener { openSettings() }
            }
        }
        val idleHintTip = Ui.label(
            this,
            "点要点框可弹出常规键盘写补充要求，或直接按 🎤 语音说要点",
            10f,
            R.color.text_secondary,
        )
        flashTarget = idleHintTip
        out += idleHintTip
        return out
    }

    // MARK: - 加载视图（用于开启自动对照时的 JSON 请求）

    private fun buildLoading(): List<View> {
        val card = Ui.card(this)
        val spinner = ProgressBar(this).apply { isIndeterminate = true }
        stageLabel = Ui.label(this, loadingText, 14f, R.color.text_secondary)
        val hstack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(spinner, LinearLayout.LayoutParams(Ui.dp(this@JevImeService, 22), Ui.dp(this@JevImeService, 22)))
            addView(Ui.space(this@JevImeService, 10, horizontal = true))
            addView(stageLabel)
        }
        card.addView(
            hstack,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 68)),
        )
        card.addView(Ui.space(this, 8))
        card.addView(
            Ui.button(this, "取消", false, 13f).apply {
                setOnClickListener {
                    job?.cancel()
                    if (lastAction == LastAction.REFINE && currentResult != null) {
                        setMode(Mode.REFINE)
                    } else {
                        setMode(Mode.IDLE)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this@JevImeService, 36),
                )
            },
        )
        return listOf(card)
    }

    // MARK: - 双版结果视图（支持流式原地刷新 + 固定意图要点栏 + 快捷重生成 + 按需查中文）

    private fun buildResult(): List<View> {
        val res = currentResult ?: return listOf(Ui.label(this, "暂无生成结果", 13f, R.color.text_secondary))
        val out = ArrayList<View>()

        val quoted = res.sourceText.replace('\n', ' ').let {
            if (it.length > 18) it.take(18) + "…" else it
        }
        val metaLabel = Ui.label(this, formatResultMeta(res, quoted), 11f, R.color.text_secondary, lines = 1)
        resultMetaLabel = metaLabel

        val combineClipBtn = if (res.source == GenerationSource.USER_DRAFT && readClipboardText().isNotEmpty()) {
            Ui.button(this, "结合剪贴板", false, 11f).apply {
                setPadding(Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3),
                    Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3))
                setOnClickListener {
                    val clip = readClipboardText()
                    if (clip.isEmpty()) {
                        flash("剪贴板为空，当前按输入框要点继续", R.color.text_secondary)
                        return@setOnClickListener
                    }
                    val note = hintState.hint.ifEmpty { lastPolishReq }.trim()
                    if (note.isNotEmpty()) {
                        hintState.setHint(note, clip)
                    }
                    lastAutoTriggeredClipboard = clip
                    HintBridge.lastAutoTriggeredClipboard = clip
                    runClipboardGeneration(clip, note.ifEmpty { null })
                }
            }
        } else {
            null
        }

        val translateSrcBtn = Ui.button(this, "译对方", false, 11f).apply {
            setPadding(Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3),
                Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3))
            visibility = if (res.source == GenerationSource.USER_DRAFT) View.GONE else View.VISIBLE
            setOnClickListener { translateIncomingMessage() }
        }
        translateIncomingBtn = translateSrcBtn

        val regenBtn = Ui.button(this, "换一版", false, 11f).apply {
            setPadding(Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3),
                Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3))
            setOnClickListener { regenerateLast() }
        }
        val backBtn = Ui.button(this, "返回", false, 11f).apply {
            setPadding(Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3),
                Ui.dp(this@JevImeService, 7), Ui.dp(this@JevImeService, 3))
            setOnClickListener {
                job?.cancel()
                translateJob?.cancel()
                setMode(Mode.IDLE)
            }
        }

        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(metaLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (combineClipBtn != null) {
                addView(Ui.space(this@JevImeService, 4, horizontal = true))
                addView(combineClipBtn)
            }
            if (res.source != GenerationSource.USER_DRAFT) {
                addView(Ui.space(this@JevImeService, 4, horizontal = true))
                addView(translateSrcBtn)
            }
            addView(Ui.space(this@JevImeService, 4, horizontal = true))
            addView(regenBtn)
            addView(Ui.space(this@JevImeService, 4, horizontal = true))
            addView(backBtn)
        }

        // 结果页直接切换 意图 / 语言 / 语气（点一下直接流式重生成）
        if (res.source != GenerationSource.USER_DRAFT) {
            out += buildCombinedQuickSwitchStrip { regenerateLast() }
        } else {
            out += buildStyleLangChipStrip { regenerateLast() }
        }

        val inZh = Ui.label(this, "", 11f, R.color.text_secondary, lines = 3).apply {
            visibility = View.GONE
        }
        incomingZhLabel = inZh
        out += inZh

        // 固定在「⚡ 简略版」卡片正上方，滑看下方「📄 全面版」和「😄 幽默版」时依然随时可见可改
        out += buildIntentHintBar()

        val briefCard = buildDraftCard(DraftSlot.BRIEF)
        val compCard = buildDraftCard(DraftSlot.COMPREHENSIVE)
        val humorCard = buildDraftCard(DraftSlot.HUMOR)
        humorCardView = humorCard

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(
                Ui.stack(
                    this@JevImeService,
                    vertical = true,
                    spacingDp = 8,
                    children = listOf(briefCard, compCard, humorCard),
                ),
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 180),
            )
        }
        scrollView = scroll
        out += scroll

        val clearBtn = Ui.button(this, "清空输入", false, 12f).apply {
            setOnClickListener { clearInputField() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1f)
        }
        val sendBtn = Ui.button(this, "发送", true, 13f).apply {
            setOnClickListener { sendMessage() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1f)
        }
        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(clearBtn)
            addView(Ui.space(this@JevImeService, 8, horizontal = true))
            addView(sendBtn)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 34),
            )
        }

        val footer = Ui.label(
            this,
            "点「填入并编辑」可切回打字键盘修改 · 填入只插纯净回复正文",
            10f,
            R.color.text_secondary,
        )
        flashTarget = footer
        out += footer

        updateResultViewsInPlace(res)
        return out
    }

    private fun formatResultMeta(res: DualReplyResult, quoted: String): String {
        val prefix = if (res.source == GenerationSource.USER_DRAFT) {
            "输入框要点：「${quoted}」"
        } else {
            "「${quoted}」"
        }
        return if (res.streaming) {
            "$prefix · 流式生成中 %.1fs".format(res.elapsedSec)
        } else {
            "$prefix · %.1fs".format(res.elapsedSec)
        }
    }

    private fun buildDraftCard(slot: DraftSlot): LinearLayout {
        val card = Ui.card(this)
        val badgeText = slot.badgeText
        val badgeColor = Ui.color(this, slot.badgeColorRes)

        val countView = Ui.label(this, "", 11f, R.color.text_secondary)
        val translateBtn = Ui.button(this, "查中文", false, 11f).apply {
            setPadding(Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 3),
                Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 3))
            setOnClickListener { translateDraftCard(slot) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.badge(this@JevImeService, badgeText, badgeColor, 11f))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(countView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(translateBtn)
        }
        card.addView(header)
        card.addView(Ui.space(this, 6))

        val bodyView = Ui.label(this, "", 14f, R.color.text_primary)
        bodyView.setLineSpacing(Ui.dp(this, 2).toFloat(), 1.0f)
        card.addView(bodyView)

        val zhView = Ui.label(this, "", 12f, R.color.text_secondary).apply {
            visibility = View.GONE
        }
        card.addView(Ui.space(this, 4))
        card.addView(zhView)
        card.addView(Ui.space(this, 6))

        val editBtn = Ui.button(this, "填入并编辑", primary = true, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener {
                val text = slot.textOf(currentResult).trim()
                if (text.isNotEmpty()) insertAndEdit(text)
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1.2f)
        }
        val insertBtn = Ui.button(this, "仅填入", primary = false, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener {
                val text = slot.textOf(currentResult).trim()
                if (text.isNotEmpty()) insertOnly(text)
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 0.9f)
        }
        val refineBtn = Ui.button(this, "AI 微调", primary = false, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener {
                val text = slot.textOf(currentResult).trim()
                if (text.isNotEmpty()) {
                    job?.cancel()
                    refiningSlot = slot
                    setMode(Mode.REFINE)
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 0.9f)
        }

        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(editBtn)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(insertBtn)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(refineBtn)
        })

        when (slot) {
            DraftSlot.BRIEF -> {
                briefBodyView = bodyView
                briefCountView = countView
                briefZhView = zhView
                briefTranslateBtn = translateBtn
                briefEditBtn = editBtn
                briefInsertBtn = insertBtn
                briefRefineBtn = refineBtn
            }
            DraftSlot.COMPREHENSIVE -> {
                compBodyView = bodyView
                compCountView = countView
                compZhView = zhView
                compTranslateBtn = translateBtn
                compEditBtn = editBtn
                compInsertBtn = insertBtn
                compRefineBtn = refineBtn
            }
            DraftSlot.HUMOR -> {
                humorBodyView = bodyView
                humorCountView = countView
                humorZhView = zhView
                humorTranslateBtn = translateBtn
                humorEditBtn = editBtn
                humorInsertBtn = insertBtn
                humorRefineBtn = refineBtn
            }
        }
        return card
    }

    private fun updateResultViewsInPlace(res: DualReplyResult) {
        val quoted = res.sourceText.replace('\n', ' ').let {
            if (it.length > 18) it.take(18) + "…" else it
        }
        resultMetaLabel?.text = formatResultMeta(res, quoted)

        incomingZhLabel?.let { lbl ->
            if (res.incomingZh.isNotBlank()) {
                lbl.text = "对方大意：${res.incomingZh}"
                lbl.visibility = View.VISIBLE
            } else {
                lbl.visibility = View.GONE
            }
        }

        // 简略版卡
        val hasBrief = res.brief.isNotBlank()
        briefBodyView?.apply {
            text = if (hasBrief) res.brief else "正在流式生成简略版…"
            setTextColor(Ui.color(this@JevImeService, if (hasBrief) R.color.text_primary else R.color.text_secondary))
        }
        briefCountView?.text = if (hasBrief) {
            if (res.streaming && !res.briefReady) "${res.brief.length} 字 · 生成中" else "${res.brief.length} 字"
        } else {
            "加载中"
        }
        briefZhView?.let { zv ->
            if (res.briefZh.isNotBlank()) {
                zv.text = "中文对照：${res.briefZh}"
                zv.visibility = View.VISIBLE
            } else {
                zv.visibility = View.GONE
            }
        }
        val briefUsable = hasBrief && (!res.streaming || res.briefReady || res.brief.length >= 4)
        setActionEnabled(briefEditBtn, briefUsable)
        setActionEnabled(briefInsertBtn, briefUsable)
        setActionEnabled(briefRefineBtn, hasBrief && (!res.streaming || res.briefReady))
        setActionEnabled(briefTranslateBtn, hasBrief && (!res.streaming || res.briefReady))

        // 全面版卡
        val hasComp = res.comprehensive.isNotBlank()
        compBodyView?.apply {
            text = when {
                hasComp -> res.comprehensive
                res.streaming && hasBrief -> "简略版已出（可直接点上方填入），全面版正在流式生成…"
                res.streaming -> "等待简略版完成后继续生成…"
                else -> "（未返回全面版，可点「换一版」重试）"
            }
            setTextColor(Ui.color(this@JevImeService, if (hasComp) R.color.text_primary else R.color.text_secondary))
        }
        compCountView?.text = when {
            hasComp && res.streaming && !res.comprehensiveReady -> "${res.comprehensive.length} 字 · 生成中"
            hasComp -> "${res.comprehensive.length} 字"
            res.streaming -> "排队中"
            else -> "0 字"
        }
        compZhView?.let { zv ->
            if (res.comprehensiveZh.isNotBlank()) {
                zv.text = "中文对照：${res.comprehensiveZh}"
                zv.visibility = View.VISIBLE
            } else {
                zv.visibility = View.GONE
            }
        }
        val compReadyForTools = hasComp && (!res.streaming || res.comprehensiveReady)
        setActionEnabled(compEditBtn, hasComp)
        setActionEnabled(compInsertBtn, hasComp)
        setActionEnabled(compRefineBtn, compReadyForTools)
        setActionEnabled(compTranslateBtn, compReadyForTools)

        // 幽默版卡
        humorCardView?.visibility = if (res.humorEnabled) View.VISIBLE else View.GONE
        if (res.humorEnabled) {
            val hasHumor = res.humor.isNotBlank()
            humorBodyView?.apply {
                text = when {
                    hasHumor -> res.humor
                    res.streaming && hasComp -> "全面版已出，幽默版正在流式生成…"
                    res.streaming && hasBrief -> "简略版已出，紧随全面版生成幽默版…"
                    res.streaming -> "等待前两版完成后生成幽默版…"
                    else -> "（未返回幽默版，可点「换一版」重试）"
                }
                setTextColor(Ui.color(this@JevImeService, if (hasHumor) R.color.text_primary else R.color.text_secondary))
            }
            humorCountView?.text = when {
                hasHumor && res.streaming -> "${res.humor.length} 字 · 生成中"
                hasHumor -> "${res.humor.length} 字"
                res.streaming -> "排队中"
                else -> "0 字"
            }
            humorZhView?.let { zv ->
                if (res.humorZh.isNotBlank()) {
                    zv.text = "中文对照：${res.humorZh}"
                    zv.visibility = View.VISIBLE
                } else {
                    zv.visibility = View.GONE
                }
            }
            val humorUsable = hasHumor && !res.streaming
            setActionEnabled(humorEditBtn, hasHumor)
            setActionEnabled(humorInsertBtn, hasHumor)
            setActionEnabled(humorRefineBtn, humorUsable)
            setActionEnabled(humorTranslateBtn, humorUsable)
        }
    }

    private fun setActionEnabled(view: TextView?, enabled: Boolean) {
        view ?: return
        view.isEnabled = enabled
        view.alpha = if (enabled) 1.0f else 0.45f
    }

    // MARK: - 文稿微调视图

    private fun buildRefine(): List<View> {
        val res = currentResult ?: return listOf(Ui.label(this, "没有可微调的文稿", 13f, R.color.text_secondary))
        val text = refiningSlot.textOf(res)
        val zhPreview = refiningSlot.zhOf(res)
        val badgeTitle = "微调：${refiningSlot.badgeText}"
        val badgeColor = Ui.color(this, refiningSlot.badgeColorRes)
        val backLabel = if (res.humorEnabled) "返回三版" else "返回双版"
        val out = ArrayList<View>()

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.badge(this@JevImeService, badgeTitle, badgeColor, 11f))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(
                Ui.label(this@JevImeService, "${text.length} 字", 11f, R.color.text_secondary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(Ui.button(this@JevImeService, "查中文", false, 11f).apply {
                setPadding(Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4),
                    Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4))
                setOnClickListener { translateDraftCard(refiningSlot, refreshRefine = true) }
            })
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(Ui.button(this@JevImeService, backLabel, false, 11f).apply {
                setPadding(Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4),
                    Ui.dp(this@JevImeService, 8), Ui.dp(this@JevImeService, 4))
                setOnClickListener { setMode(Mode.RESULT) }
            })
        }
        out += topRow

        val bodyCard = Ui.card(this).apply {
            addView(Ui.label(this@JevImeService, text, 14f, R.color.text_primary))
            if (zhPreview.isNotBlank()) {
                addView(Ui.space(this@JevImeService, 4))
                addView(Ui.label(this@JevImeService, "中文对照：$zhPreview", 12f, R.color.text_secondary))
            }
        }
        val bodyScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(
                bodyCard,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 100),
            )
        }
        scrollView = bodyScroll
        out += bodyScroll

        val toneActions = listOf(
            RefineAction.SOFTER,
            RefineAction.MORE_HUMOROUS,
            RefineAction.MORE_FORMAL,
            RefineAction.SHORTER,
        )
        val transActions = listOf(
            RefineAction.MORE_DETAILED,
            RefineAction.TO_ZH,
            RefineAction.TO_EN,
            RefineAction.TO_HU,
        )
        for (group in listOf(toneActions, transActions)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Ui.dp(this@JevImeService, 34),
                )
            }
            group.forEachIndexed { idx, act ->
                if (idx > 0) row.addView(Ui.space(this, 6, horizontal = true))
                row.addView(Ui.button(this, act.label, false, 12f).apply {
                    setPadding(Ui.dp(this@JevImeService, 4), Ui.dp(this@JevImeService, 4),
                        Ui.dp(this@JevImeService, 4), Ui.dp(this@JevImeService, 4))
                    setOnClickListener { runRefine(act) }
                    layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1f)
                })
            }
            out += row
        }

        val editBtn = Ui.button(this, "填入并编辑", true, 13f).apply {
            setOnClickListener { insertAndEdit(text) }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 36), 1.2f)
        }
        val insertBtn = Ui.button(this, "仅填入", false, 13f).apply {
            setOnClickListener { insertOnly(text) }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 36), 0.9f)
        }
        val sendBtn = Ui.button(this, "发送", false, 13f).apply {
            setOnClickListener { sendMessage() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 36), 0.8f)
        }
        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(editBtn)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(insertBtn)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(sendBtn)
        }

        val footer = Ui.label(this, "点上方快捷按钮可继续在当前文稿上调整", 10f, R.color.text_secondary)
        flashTarget = footer
        out += footer
        return out
    }

    // MARK: - 错误视图

    private fun buildError(): List<View> {
        val card = Ui.card(this)
        val vcol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.label(this@JevImeService, "生成未能完成", 15f, R.color.risk_max, bold = true))
            addView(Ui.space(this@JevImeService, 6))
            addView(Ui.label(this@JevImeService, errorText, 13f, R.color.text_primary))
            addView(Ui.space(this@JevImeService, 8))
            addView(
                LinearLayout(this@JevImeService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(Ui.button(this@JevImeService, "重试", true, 13f).apply {
                        setOnClickListener { regenerateLast() }
                        layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 38), 1f)
                    })
                    addView(Ui.space(this@JevImeService, 8, horizontal = true))
                    addView(Ui.button(this@JevImeService, "返回", false, 13f).apply {
                        setOnClickListener {
                            if (lastAction == LastAction.REFINE && currentResult != null) {
                                setMode(Mode.REFINE)
                            } else {
                                setMode(Mode.IDLE)
                            }
                        }
                        layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 38), 1f)
                    })
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this@JevImeService, 38)),
            )
        }
        card.addView(
            vcol,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(
                card,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 140),
            )
        }
        scrollView = scroll
        return listOf(scroll)
    }

    // MARK: - 业务动作

    private fun readClipboardText(): String = runCatching {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) ""
        else clip.getItemAt(0).coerceToText(this).toString()
    }.getOrDefault("").trim()

    private fun readInputFieldText(): String {
        val ic = currentInputConnection ?: return ""
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        return (before + after).trim()
    }

    private fun currentContextClipboard(): String =
        lastClipboardReq.ifEmpty { readClipboardText() }

    private fun buildCurrentHintSession(hintOverride: String = hintState.hint): PendingHintSession {
        val isPolish = lastAction == LastAction.POLISH && lastPolishReq.isNotEmpty()
        val sourceText = if (isPolish) lastPolishReq else currentContextClipboard()
        return PendingHintSession(
            hint = hintOverride.trim(),
            sourceAction = if (isPolish) PendingHintSession.ACTION_POLISH else PendingHintSession.ACTION_CLIPBOARD,
            sourceText = sourceText,
            intentId = selectedIntent.id,
            styleId = selectedStyleOverride?.id,
            languageId = selectedLanguageOverride?.id,
            pendingGenerate = false,
        )
    }

    private fun syncFromHintBridgeIfNeeded() {
        val session = HintBridge.getOrRestoreSession(this) ?: return
        if (session.updatedAtMs != lastSyncedSessionUpdatedAtMs || hintState.hint != session.hint) {
            hintState.restoreFrom(session)
            lastSyncedSessionUpdatedAtMs = session.updatedAtMs
            lastUserHintReq = hintState.hint.ifEmpty { null }
        }
        selectedIntent = ReplyIntent.fromId(session.intentId)
        selectedStyleOverride = session.styleId?.let { ReplyStyle.fromId(it) }
        selectedLanguageOverride = session.languageId?.let { ReplyLanguage.fromId(it) }

        val bgRes = HintBridge.latestBgResult
        val bgSeq = HintBridge.latestBgSessionSeq
        val hasBridgeGeneration = (bgRes != null) || session.pendingGenerate

        if (session.sourceText.isNotBlank()) {
            if (session.sourceAction == PendingHintSession.ACTION_POLISH) {
                lastAction = LastAction.POLISH
                lastPolishReq = session.sourceText
            } else {
                lastAction = LastAction.CLIPBOARD
                lastClipboardReq = session.sourceText
                if (hasBridgeGeneration) {
                    lastAutoTriggeredClipboard = session.sourceText
                }
            }
        }

        if (bgRes != null && bgSeq > attachedBgSeq) {
            handleBridgeBgResult(bgSeq, bgRes)
            return
        }

        if (session.pendingGenerate && session.sourceText.isNotBlank()) {
            HintBridge.markPendingGenerateConsumed(this)
            val effectiveHint = hintState.hint.ifEmpty { null }
            if (session.sourceAction == PendingHintSession.ACTION_POLISH) {
                runPolishGeneration(session.sourceText, effectiveHint)
            } else {
                runClipboardGeneration(session.sourceText, effectiveHint)
            }
            return
        }

        if (::root.isInitialized) {
            updateIntentHintBarInPlace()
        }
    }

    private fun handleBridgeBgResult(seq: Long, res: DualReplyResult) {
        attachedBgSeq = seq
        job?.cancel()
        HintBridge.markPendingGenerateConsumed(this)
        applyBridgeResult(res)
    }

    private fun applyBridgeResult(res: DualReplyResult) {
        if (res.fatalError != null) {
            errorText = res.fatalError
            if (::contentHost.isInitialized) {
                setMode(Mode.ERROR)
            } else {
                mode = Mode.ERROR
            }
            return
        }

        val prev = currentResult
        val merged = if (prev != null && prev.sourceText == res.sourceText) {
            res.copy(incomingZh = res.incomingZh.ifBlank { prev.incomingZh })
        } else {
            res
        }
        currentResult = merged

        if (!::contentHost.isInitialized) {
            if (mode != Mode.REFINE) {
                mode = Mode.RESULT
            }
            return
        }

        if (mode == Mode.RESULT && briefBodyView != null) {
            updateResultViewsInPlace(merged)
            updateIntentHintBarInPlace()
            val shouldRefit = (prev == null) ||
                (prev.brief.isEmpty() && merged.brief.isNotEmpty()) ||
                (prev.briefReady != merged.briefReady) ||
                (prev.comprehensive.isEmpty() && merged.comprehensive.isNotEmpty()) ||
                (prev.comprehensiveReady != merged.comprehensiveReady) ||
                (prev.humor.isEmpty() && merged.humor.isNotEmpty()) ||
                (prev.streaming && !merged.streaming) ||
                (merged.humor.length - prev.humor.length >= 50) ||
                (merged.comprehensive.length - prev.comprehensive.length >= 60) ||
                (merged.brief.length - prev.brief.length >= 40)
            if (shouldRefit) {
                root.post { refit() }
            }
        } else if (mode != Mode.REFINE) {
            setMode(Mode.RESULT)
        }
    }

    private fun launchHintInputPopup() {
        val session = buildCurrentHintSession()
        HintBridge.prepareLaunchContext(this, session)
        runCatching {
            startActivity(
                Intent(this, HintInputActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(HintInputActivity.EXTRA_INITIAL_HINT, hintState.hint)
                    .putExtra(HintInputActivity.EXTRA_CONTEXT_PREVIEW, session.sourceText),
            )
        }
    }

    private fun triggerRegenerateForHint() {
        val currentHint = hintState.hint.ifEmpty { null }
        when {
            lastAction == LastAction.POLISH && lastPolishReq.isNotEmpty() -> {
                runPolishGeneration(lastPolishReq, currentHint)
            }
            lastClipboardReq.isNotEmpty() -> {
                runClipboardGeneration(lastClipboardReq, currentHint)
            }
            else -> {
                val clip = readClipboardText()
                if (clip.isNotEmpty()) {
                    lastAutoTriggeredClipboard = clip
                    runClipboardGeneration(clip, currentHint)
                } else {
                    if (mode != Mode.IDLE) {
                        setMode(Mode.IDLE)
                    } else {
                        updateIntentHintBarInPlace()
                    }
                    flash("要点已填入 · 复制对方消息后即可生成", R.color.brief_badge)
                }
            }
        }
    }

    private fun toggleVoiceInput() {
        if (isVoiceListening) {
            stopVoiceListening(cancelRecognizer = false)
        } else {
            startVoiceInput()
        }
    }

    private fun startVoiceInput() {
        val hasPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            runCatching {
                startActivity(
                    Intent(this, HintInputActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(HintInputActivity.EXTRA_REQUEST_VOICE_PERMISSION, true),
                )
            }
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            flash("当前设备未安装语音识别服务，请点输入框打字", R.color.warn)
            return
        }

        stopVoiceListening(cancelRecognizer = true)
        voicePartialText = ""
        isVoiceListening = true
        updateIntentHintBarInPlace()

        val recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(this)
        }.getOrElse {
            isVoiceListening = false
            updateIntentHintBarInPlace()
            flash("无法启动语音识别，请点输入框打字", R.color.warn)
            return
        }
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (isVoiceListening) {
                    updateIntentHintBarInPlace()
                }
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (isVoiceListening) {
                    voicePartialText = voicePartialText.ifEmpty { "识别中…" }
                    updateIntentHintBarInPlace()
                }
            }

            override fun onError(error: Int) {
                isVoiceListening = false
                voicePartialText = ""
                updateIntentHintBarInPlace()
                val msg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "麦克风采集失败，请重试或点框打字"
                    SpeechRecognizer.ERROR_NO_MATCH -> "未识别到清晰语音，请再试一次"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "说话超时，未检测到语音"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "语音识别网络超时，请重试"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "缺少麦克风权限，请授权后重试"
                    else -> "语音识别暂不可用（$error），可点输入框打字"
                }
                flash(msg, R.color.warn)
            }

            override fun onResults(results: Bundle?) {
                isVoiceListening = false
                voicePartialText = ""
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val recognized = list?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                if (recognized.isEmpty()) {
                    updateIntentHintBarInPlace()
                    flash("未识别到有效内容，请重试", R.color.warn)
                    return
                }
                hintState.setHint(recognized, currentContextClipboard())
                lastUserHintReq = hintState.hint.ifEmpty { null }
                HintBridge.updatePersistedHint(this@JevImeService, buildCurrentHintSession())
                updateIntentHintBarInPlace()
                triggerRegenerateForHint()
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isVoiceListening) return
                val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = list?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    voicePartialText = text
                    updateIntentHintBarInPlace()
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val localeTag = JevStore.loadConfig().voiceLanguage.localeTag
        val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            if (!localeTag.isNullOrBlank()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            }
        }
        runCatching {
            recognizer.startListening(recIntent)
        }.onFailure {
            isVoiceListening = false
            voicePartialText = ""
            updateIntentHintBarInPlace()
            flash("启动语音识别失败，请点输入框打字", R.color.warn)
        }
    }

    private fun stopVoiceListening(cancelRecognizer: Boolean) {
        val wasListening = isVoiceListening
        isVoiceListening = false
        voicePartialText = ""
        val rec = speechRecognizer
        if (rec != null) {
            runCatching {
                if (cancelRecognizer) rec.cancel() else rec.stopListening()
            }
            if (cancelRecognizer) {
                runCatching { rec.destroy() }
                speechRecognizer = null
            }
        }
        if (wasListening) {
            updateIntentHintBarInPlace()
        }
    }

    private fun generateFromClipboard() {
        val clip = readClipboardText()
        val fieldText = readInputFieldText()
        val insertedTrimmed = (lastInsertedText ?: HintBridge.lastInsertedText)?.trim()
        val usableField = fieldText.takeIf { it.isNotEmpty() && it != insertedTrimmed }.orEmpty()
        val prevClip = lastAutoTriggeredClipboard ?: HintBridge.lastAutoTriggeredClipboard

        if (usableField.isNotEmpty()) {
            val clipIsFresh = clip.isNotEmpty() && clip != prevClip && clip != insertedTrimmed
            if (clipIsFresh) {
                lastAutoTriggeredClipboard = clip
                HintBridge.lastAutoTriggeredClipboard = clip
                HintBridge.lastAutoTriggeredField = usableField
                val hint = hintState.hint.ifEmpty { usableField }
                hintState.setHint(hint, clip)
                runClipboardGeneration(clip, hint)
            } else {
                HintBridge.lastAutoTriggeredField = usableField
                hintState.setHint(usableField, "")
                runPolishGeneration(usableField, null)
            }
            return
        }

        if (clip.isEmpty()) {
            val explicitHint = hintState.hint.trim()
            if (explicitHint.isNotEmpty()) {
                HintBridge.lastAutoTriggeredField = explicitHint
                runPolishGeneration(explicitHint, null)
            } else {
                errorText = "剪贴板和输入框都是空的：可在聊天框直接写要点，或复制对方消息后再点生成。"
                lastAction = LastAction.CLIPBOARD
                lastClipboardReq = ""
                setMode(Mode.ERROR)
            }
            return
        }

        if (hintState.onClipboardObserved(clip)) {
            lastUserHintReq = null
            HintBridge.updatePersistedHint(this, null)
            updateIntentHintBarInPlace()
        }
        lastAutoTriggeredClipboard = clip
        HintBridge.lastAutoTriggeredClipboard = clip
        val hint = hintState.resolveEffectiveHint(null, insertedTrimmed)
        runClipboardGeneration(clip, hint)
    }

    private fun runClipboardGeneration(clip: String, hint: String?) {
        requestSeq += 1
        val reqId = requestSeq
        lastAction = LastAction.CLIPBOARD
        lastClipboardReq = clip
        lastAutoTriggeredClipboard = clip
        HintBridge.lastAutoTriggeredClipboard = clip
        lastUserHintReq = hint
        HintBridge.recordLocalSession(this, buildCurrentHintSession())

        val cfg = JevStore.loadConfig()
        val pipeline = JevPipeline(cfg)
        val style = effectiveStyle()
        val intent = selectedIntent
        val lang = effectiveLanguage()
        val src = if (hint.isNullOrBlank()) GenerationSource.CLIPBOARD else GenerationSource.CLIPBOARD_WITH_HINT

        job?.cancel()
        translateJob?.cancel()

        if (!cfg.showChinesePreview) {
            currentResult = DualReplyResult(
                source = src,
                sourceText = clip,
                userHint = hint,
                streaming = true,
                briefReady = false,
                humorEnabled = cfg.enableHumorReply,
            )
            setMode(Mode.RESULT)
        } else {
            loadingText = if (cfg.enableHumorReply) {
                "正在生成简略版、全面版与幽默版…"
            } else {
                "正在生成简略版与全面版…"
            }
            setMode(Mode.LOADING)
        }

        job = scope.launch {
            val res = pipeline.generateFromClipboard(
                incomingMessage = clip,
                userHint = hint,
                style = style,
                intent = intent,
                language = lang,
                onUpdate = { partial ->
                    withContext(Dispatchers.Main) {
                        if (reqId != requestSeq) return@withContext
                        applyStreamingUpdate(partial)
                    }
                },
            )
            if (reqId != requestSeq) return@launch
            if (res.fatalError != null) {
                errorText = res.fatalError
                setMode(Mode.ERROR)
            } else {
                val prev = currentResult
                val merged = if (prev != null && prev.sourceText == res.sourceText) {
                    res.copy(incomingZh = res.incomingZh.ifBlank { prev.incomingZh })
                } else {
                    res
                }
                currentResult = merged
                if (mode == Mode.RESULT) {
                    updateResultViewsInPlace(merged)
                    root.post { refit() }
                } else if (mode != Mode.REFINE) {
                    setMode(Mode.RESULT)
                }
            }
        }
    }

    private fun polishInputDraft() {
        val draft = readInputFieldText()
        if (draft.isEmpty()) {
            errorText = "当前输入框里没有文字。请先用打字键盘写一点要点或草稿，再点「润色我写的内容」。"
            lastAction = LastAction.POLISH
            lastPolishReq = ""
            setMode(Mode.ERROR)
            return
        }
        runPolishGeneration(draft, hintState.hint.ifEmpty { null })
    }

    private fun runPolishGeneration(draft: String, hint: String? = hintState.hint.ifEmpty { null }) {
        requestSeq += 1
        val reqId = requestSeq
        lastAction = LastAction.POLISH
        lastPolishReq = draft
        lastUserHintReq = hint
        HintBridge.recordLocalSession(this, buildCurrentHintSession())

        val cfg = JevStore.loadConfig()
        val pipeline = JevPipeline(cfg)
        val style = effectiveStyle()
        val lang = effectiveLanguage()

        job?.cancel()
        translateJob?.cancel()

        if (!cfg.showChinesePreview) {
            currentResult = DualReplyResult(
                source = GenerationSource.USER_DRAFT,
                sourceText = draft,
                userHint = hint,
                streaming = true,
                briefReady = false,
                humorEnabled = cfg.enableHumorReply,
            )
            setMode(Mode.RESULT)
        } else {
            loadingText = if (cfg.enableHumorReply) {
                "正在把你的草稿润色为简略、全面与幽默 3 版…"
            } else {
                "正在把你的草稿润色为简略与全面 2 版…"
            }
            setMode(Mode.LOADING)
        }

        job = scope.launch {
            val res = pipeline.polishDraft(
                userDraft = draft,
                style = style,
                language = lang,
                userHint = hint,
                onUpdate = { partial ->
                    withContext(Dispatchers.Main) {
                        if (reqId != requestSeq) return@withContext
                        applyStreamingUpdate(partial)
                    }
                },
            )
            if (reqId != requestSeq) return@launch
            if (res.fatalError != null) {
                errorText = res.fatalError
                setMode(Mode.ERROR)
            } else {
                currentResult = res
                if (mode == Mode.RESULT) {
                    updateResultViewsInPlace(res)
                    root.post { refit() }
                } else if (mode != Mode.REFINE) {
                    setMode(Mode.RESULT)
                }
            }
        }
    }

    private fun applyStreamingUpdate(partial: DualReplyResult) {
        val prev = currentResult
        val merged = if (prev != null && prev.sourceText == partial.sourceText) {
            partial.copy(incomingZh = prev.incomingZh)
        } else {
            partial
        }
        currentResult = merged
        if (mode == Mode.RESULT) {
            updateResultViewsInPlace(merged)
            val shouldRefit = (prev == null) ||
                (prev.brief.isEmpty() && merged.brief.isNotEmpty()) ||
                (prev.briefReady != merged.briefReady) ||
                (prev.comprehensive.isEmpty() && merged.comprehensive.isNotEmpty()) ||
                (prev.comprehensiveReady != merged.comprehensiveReady) ||
                (prev.humor.isEmpty() && merged.humor.isNotEmpty()) ||
                (merged.humor.length - prev.humor.length >= 50) ||
                (merged.comprehensive.length - prev.comprehensive.length >= 60) ||
                (merged.brief.length - prev.brief.length >= 40)
            if (shouldRefit) {
                root.post { refit() }
            }
        }
    }

    private fun translateIncomingMessage() {
        val res = currentResult ?: return
        if (res.sourceText.isBlank()) return
        val reqId = requestSeq

        incomingZhLabel?.apply {
            text = "正在翻译对方消息…"
            visibility = View.VISIBLE
        }
        setActionEnabled(translateIncomingBtn, false)
        root.post { refit() }

        translateJob?.cancel()
        translateJob = scope.launch {
            val tr = JevPipeline(JevStore.loadConfig()).translateToZh(res.sourceText)
            if (reqId != requestSeq) return@launch
            setActionEnabled(translateIncomingBtn, true)
            if (tr.error != null) {
                incomingZhLabel?.apply {
                    text = "翻译失败：${tr.error}"
                    visibility = View.VISIBLE
                }
            } else {
                currentResult = currentResult?.copy(incomingZh = tr.text)
                incomingZhLabel?.apply {
                    text = "对方大意：${tr.text}"
                    visibility = View.VISIBLE
                }
            }
            root.post { refit() }
        }
    }

    private fun zhViewOf(slot: DraftSlot): TextView? = when (slot) {
        DraftSlot.BRIEF -> briefZhView
        DraftSlot.COMPREHENSIVE -> compZhView
        DraftSlot.HUMOR -> humorZhView
    }

    private fun translateBtnOf(slot: DraftSlot): TextView? = when (slot) {
        DraftSlot.BRIEF -> briefTranslateBtn
        DraftSlot.COMPREHENSIVE -> compTranslateBtn
        DraftSlot.HUMOR -> humorTranslateBtn
    }

    private fun translateDraftCard(slot: DraftSlot, refreshRefine: Boolean = false) {
        val res = currentResult ?: return
        val draftText = slot.textOf(res).trim()
        if (draftText.isEmpty()) return
        val reqId = requestSeq

        if (!refreshRefine) {
            val targetView = zhViewOf(slot)
            val btn = translateBtnOf(slot)
            targetView?.apply {
                text = "正在翻译中文对照…"
                visibility = View.VISIBLE
            }
            setActionEnabled(btn, false)
            root.post { refit() }
        } else {
            flash("正在翻译中文对照…", R.color.text_secondary)
        }

        translateJob?.cancel()
        translateJob = scope.launch {
            val tr = JevPipeline(JevStore.loadConfig()).translateToZh(draftText)
            if (reqId != requestSeq) return@launch

            if (!refreshRefine) {
                setActionEnabled(translateBtnOf(slot), true)
            }
            if (tr.error != null) {
                if (refreshRefine) {
                    flash("翻译失败：${tr.error}", R.color.risk_max)
                } else {
                    zhViewOf(slot)?.apply {
                        text = "翻译失败：${tr.error}"
                        visibility = View.VISIBLE
                    }
                }
            } else {
                currentResult = when (slot) {
                    DraftSlot.BRIEF -> currentResult?.copy(briefZh = tr.text)
                    DraftSlot.COMPREHENSIVE -> currentResult?.copy(comprehensiveZh = tr.text)
                    DraftSlot.HUMOR -> currentResult?.copy(humorZh = tr.text)
                }
                if (refreshRefine && mode == Mode.REFINE) {
                    render()
                } else if (mode == Mode.RESULT) {
                    zhViewOf(slot)?.apply {
                        text = "中文对照：${tr.text}"
                        visibility = View.VISIBLE
                    }
                }
            }
            root.post { refit() }
        }
    }

    private fun runRefine(action: RefineAction) {
        val res = currentResult ?: return
        val slot = refiningSlot
        val currentText = slot.textOf(res)
        val incomingRef = if (res.source == GenerationSource.USER_DRAFT) null else res.sourceText

        lastAction = LastAction.REFINE
        lastRefineAction = action
        loadingText = "正在「${action.label}」…"
        setMode(Mode.LOADING)

        val pipeline = JevPipeline(JevStore.loadConfig())
        job?.cancel()
        job = scope.launch {
            val refined = pipeline.refineDraft(
                originalIncoming = incomingRef,
                currentDraft = currentText,
                action = action,
            )
            if (refined.error != null) {
                errorText = refined.error
                setMode(Mode.ERROR)
            } else {
                currentResult = when (slot) {
                    DraftSlot.BRIEF -> res.copy(brief = refined.text, briefZh = refined.zhPreview)
                    DraftSlot.COMPREHENSIVE -> res.copy(comprehensive = refined.text, comprehensiveZh = refined.zhPreview)
                    DraftSlot.HUMOR -> res.copy(humor = refined.text, humorZh = refined.zhPreview)
                }
                setMode(Mode.REFINE)
            }
        }
    }

    private fun regenerateLast() {
        when (lastAction) {
            LastAction.CLIPBOARD -> {
                if (lastClipboardReq.isNotEmpty()) {
                    val effectiveHint = hintState.resolveEffectiveHint(
                        chatFieldDraft = if (hintState.hint.isEmpty()) lastUserHintReq else null,
                        lastInsertedText = lastInsertedText,
                    )
                    runClipboardGeneration(lastClipboardReq, effectiveHint)
                } else {
                    generateFromClipboard()
                }
            }
            LastAction.POLISH -> {
                if (lastPolishReq.isNotEmpty()) {
                    runPolishGeneration(lastPolishReq, hintState.hint.ifEmpty { null })
                } else {
                    polishInputDraft()
                }
            }
            LastAction.REFINE -> {
                val act = lastRefineAction
                if (act != null && currentResult != null) {
                    runRefine(act)
                } else {
                    setMode(Mode.RESULT)
                }
            }
            LastAction.NONE -> setMode(Mode.IDLE)
        }
    }

    private fun insertOnly(text: String) {
        insertTextSmart(text)
        flash("已填入纯净正文 · 可直接修改或手动点发送", R.color.risk_low)
    }

    private fun insertAndEdit(text: String) {
        insertTextSmart(text)
        if (JevStore.loadConfig().autoSwitchOnEdit) {
            job?.cancel()
            translateJob?.cancel()
            switchToPreviousOrNextKeyboard()
        } else {
            flash("已填入纯净正文 · 点右上角「切回打字」即可编辑", R.color.risk_low)
        }
    }

    private fun insertTextSmart(newText: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        val fullField = before + after
        val trimmedField = fullField.trim()
        val bridgeInserted = HintBridge.lastInsertedText

        val shouldReplaceExisting = fullField.isNotEmpty() && (
            (lastInsertedText != null && fullField == lastInsertedText) ||
                (bridgeInserted != null && fullField == bridgeInserted) ||
                (currentResult?.source == GenerationSource.USER_DRAFT &&
                    trimmedField == currentResult?.sourceText?.trim()) ||
                (!currentResult?.userHint.isNullOrBlank() &&
                    trimmedField == currentResult?.userHint?.trim()) ||
                (!HintBridge.lastAutoTriggeredField.isNullOrBlank() &&
                    trimmedField == HintBridge.lastAutoTriggeredField?.trim())
            )

        ic.beginBatchEdit()
        try {
            if (shouldReplaceExisting) {
                ic.deleteSurroundingText(before.length, after.length)
            }
            ic.commitText(newText, 1)
        } finally {
            ic.endBatchEdit()
        }
        lastInsertedText = newText
        HintBridge.lastInsertedText = newText
    }

    private fun clearInputField() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        if (before.isEmpty() && after.isEmpty()) {
            flash("输入框已经是空的", R.color.text_secondary)
            return
        }
        ic.beginBatchEdit()
        try {
            ic.deleteSurroundingText(before.length, after.length)
        } finally {
            ic.endBatchEdit()
        }
        lastInsertedText = null
        HintBridge.lastInsertedText = null
        HintBridge.lastAutoTriggeredField = null
        flash("已清空输入框", R.color.text_secondary)
    }

    private fun sendMessage() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        if (before.isEmpty()) {
            flash("输入框为空：请先选择「填入并编辑」或「仅填入」", R.color.warn)
            return
        }
        val action = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
        root.postDelayed({
            val after = currentInputConnection?.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
            if (after.length < before.length) {
                lastInsertedText = null
                HintBridge.lastInsertedText = null
                HintBridge.lastAutoTriggeredField = null
                flash("已发送 ✓", R.color.risk_low)
            } else {
                flash("该应用不支持键盘直接发送，请点聊天框右侧的发送按钮", R.color.warn)
            }
        }, 600)
    }

    private fun flash(text: String, @androidx.annotation.ColorRes colorId: Int) {
        val target = flashTarget ?: return
        val base = target.text
        val baseColor = target.currentTextColor
        target.text = text
        target.setTextColor(Ui.color(this, colorId))
        root.postDelayed({
            target.text = base
            target.setTextColor(baseColor)
        }, 2500)
    }

    // MARK: - 系统输入法切换

    private fun switchToPreviousOrNextKeyboard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val switched = runCatching { switchToPreviousInputMethod() }.getOrDefault(false)
            if (!switched) {
                val nextSwitched = runCatching { switchToNextInputMethod(false) }.getOrDefault(false)
                if (!nextSwitched) {
                    (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
                }
            }
        } else {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
    }

    private fun performSmartBackspace(tick: Int): Boolean {
        val ic = currentInputConnection
        if (ic == null) {
            if (tick == 0) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return false
        }

        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
            return true
        }

        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        if (before.isEmpty()) {
            if (tick == 0) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return false
        }

        val count = BackspaceAccel.computeDeleteCount(before, tick)
        if (count <= 0) return false
        ic.deleteSurroundingText(count, 0)
        return before.length > count
    }

    private fun openSettings() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
