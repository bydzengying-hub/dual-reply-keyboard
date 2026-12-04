package com.jev.simple.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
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
import com.jev.simple.R
import com.jev.simple.core.DualReplyResult
import com.jev.simple.core.GenerationSource
import com.jev.simple.core.ImeStatus
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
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
import java.net.HttpURLConnection
import java.net.URL

/**
 * 双版回信键盘：适用于 WhatsApp、Viber、微信、短信等全部聊天 App。
 *
 * 三种工作流：
 *   1. 选择使用：复制对方消息 → 一键生成【简略版 + 全面版】→ 点「仅填入」直接发出。
 *   2. 文稿修改：点「填入并编辑」自动切回常规打字键盘增删改，或在面板内点「AI 微调」。
 *   3. 自己编辑：用常规键盘输入草稿后，切回本面板点「润色我写的内容」输出简略/全面两版。
 */
class JevImeService : InputMethodService() {

    private enum class Mode { IDLE, LOADING, RESULT, REFINE, ERROR }

    private enum class LastAction { NONE, CLIPBOARD, POLISH, REFINE }

    private var mode = Mode.IDLE
    private var lastAction = LastAction.NONE
    private var loadingText = "正在生成简略版与全面版…"
    private var errorText = ""

    private var selectedIntent: ReplyIntent = ReplyIntent.AUTO
    private var selectedStyleOverride: ReplyStyle? = null
    private var selectedLanguageOverride: ReplyLanguage? = null

    private var currentResult: DualReplyResult? = null
    private var refiningIsBrief: Boolean = true
    private var lastRefineAction: RefineAction? = null
    private var lastInsertedText: String? = null

    private var lastClipboardReq: String = ""
    private var lastUserHintReq: String? = null
    private var lastPolishReq: String = ""

    private var stageLabel: TextView? = null
    private var flashTarget: TextView? = null
    private var statusDot: View? = null
    private var job: Job? = null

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

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        JevStore.saveImeStatus(ImeStatus(System.currentTimeMillis()))
        if (!restarting) {
            lastInsertedText = null
        }
        updateTopBarDot()
        if (mode == Mode.IDLE) {
            render()
        }
        prewarm()
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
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
            setOnClickListener { backspace() }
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
        val maxH = (dm.heightPixels * 0.55).toInt()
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

    private fun render() {
        if (!::contentHost.isInitialized) return
        updateTopBarDot()
        contentHost.removeAllViews()
        scrollView = null
        stageLabel = null
        flashTarget = null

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

    // MARK: - 待机视图

    private fun buildIdle(): List<View> {
        val cfg = JevStore.loadConfig()
        val out = ArrayList<View>()
        val clip = readClipboardText()
        val fieldText = readInputFieldText()

        // 剪贴板预览卡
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

        if (fieldText.isNotEmpty() && fieldText != lastInsertedText) {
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

        // 第 1 行芯片：回复意图
        val intentBtns = ArrayList<Pair<ReplyIntent, TextView>>()
        val intentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ReplyIntent.entries.forEachIndexed { idx, intent ->
            if (idx > 0) intentRow.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(intent.label, selectedIntent == intent)
            btn.setOnClickListener {
                selectedIntent = intent
                intentBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == selectedIntent)
                }
            }
            intentBtns += intent to btn
            intentRow.addView(btn)
        }
        out += HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(intentRow)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        // 第 2 行芯片：风格 + 语言
        val activeStyle = effectiveStyle()
        val activeLang = effectiveLanguage()
        val styleBtns = ArrayList<Pair<ReplyStyle, TextView>>()
        val langBtns = ArrayList<Pair<ReplyLanguage, TextView>>()
        val styleLangRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        ReplyStyle.entries.forEachIndexed { idx, st ->
            if (idx > 0) styleLangRow.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(st.shortLabel, activeStyle == st)
            btn.setOnClickListener {
                selectedStyleOverride = st
                styleBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == st)
                }
            }
            styleBtns += st to btn
            styleLangRow.addView(btn)
        }
        styleLangRow.addView(Ui.space(this, 8, horizontal = true))
        styleLangRow.addView(View(this).apply {
            setBackgroundColor(Ui.color(this@JevImeService, R.color.card_border))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@JevImeService, 1), Ui.dp(this@JevImeService, 18))
        })
        styleLangRow.addView(Ui.space(this, 8, horizontal = true))
        ReplyLanguage.entries.forEachIndexed { idx, lang ->
            if (idx > 0) styleLangRow.addView(Ui.space(this, 6, horizontal = true))
            val btn = chipButton(lang.shortLabel, activeLang == lang)
            btn.setOnClickListener {
                selectedLanguageOverride = lang
                langBtns.forEach { (item, view) ->
                    Ui.styleButton(this@JevImeService, view, item == lang)
                }
            }
            langBtns += lang to btn
            styleLangRow.addView(btn)
        }
        out += HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(styleLangRow)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        // 主操作按钮：生成 2 版回复（简略 + 全面）
        out += Ui.button(this, "生成 2 版回复（简略 + 全面）", primary = true, sizeSp = 15f).apply {
            setOnClickListener { generateFromClipboard() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 44),
            )
        }

        // 次级操作行：润色我写的内容 + 自己打字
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
        return out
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

    // MARK: - 加载视图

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

    // MARK: - 双版结果视图

    private fun buildResult(): List<View> {
        val res = currentResult ?: return listOf(Ui.label(this, "暂无生成结果", 13f, R.color.text_secondary))
        val showPreview = JevStore.loadConfig().showChinesePreview
        val out = ArrayList<View>()

        // 顶部摘要栏：来源文案 + 耗时 + 换一版 + 返回
        val quoted = res.sourceText.replace('\n', ' ').let {
            if (it.length > 26) it.take(26) + "…" else it
        }
        val sourceLine = Ui.label(
            this,
            "${res.source.label}：「${quoted}」 · %.1fs".format(res.elapsedSec),
            11f,
            R.color.text_secondary,
            lines = 1,
        )
        val regenBtn = Ui.button(this, "换一版", false, 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
            setOnClickListener { regenerateLast() }
        }
        val backBtn = Ui.button(this, "返回", false, 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
            setOnClickListener { setMode(Mode.IDLE) }
        }
        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sourceLine, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(regenBtn)
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(backBtn)
        }

        if (showPreview && res.incomingZh.isNotBlank()) {
            out += Ui.label(
                this,
                "对方大意：${res.incomingZh}",
                11f,
                R.color.text_secondary,
                lines = 2,
            )
        }

        // 双版文稿滚动区
        val cards = listOf(
            draftCard(
                badgeText = "⚡ 简略版",
                badgeColorRes = R.color.brief_badge,
                body = res.brief,
                zhPreview = if (showPreview) res.briefZh else "",
                isBrief = true,
            ),
            draftCard(
                badgeText = "📄 全面版",
                badgeColorRes = R.color.full_badge,
                body = res.comprehensive,
                zhPreview = if (showPreview) res.comprehensiveZh else "",
                isBrief = false,
            ),
        )
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(
                Ui.stack(this@JevImeService, vertical = true, spacingDp = 8, children = cards),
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

        // 底部控制栏：清空输入 + 发送（仅用户手动触发）
        val clearBtn = Ui.button(this, "清空输入", false, 12f).apply {
            setOnClickListener { clearInputField() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 36), 1f)
        }
        val sendBtn = Ui.button(this, "发送", true, 13f).apply {
            setOnClickListener { sendMessage() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 36), 1f)
        }
        out += LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(clearBtn)
            addView(Ui.space(this@JevImeService, 8, horizontal = true))
            addView(sendBtn)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this@JevImeService, 36),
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
        return out
    }

    private fun draftCard(
        badgeText: String,
        @androidx.annotation.ColorRes badgeColorRes: Int,
        body: String,
        zhPreview: String,
        isBrief: Boolean,
    ): LinearLayout {
        val card = Ui.card(this)
        val badgeColor = Ui.color(this, badgeColorRes)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.badge(this@JevImeService, badgeText, badgeColor, 11f))
            addView(Ui.space(this@JevImeService, 6, horizontal = true))
            addView(
                Ui.label(this@JevImeService, "${body.length} 字", 11f, R.color.text_secondary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        card.addView(header)
        card.addView(Ui.space(this, 6))

        val bodyView = Ui.label(this, body, 14f, R.color.text_primary)
        bodyView.setLineSpacing(Ui.dp(this, 2).toFloat(), 1.0f)
        card.addView(bodyView)

        if (zhPreview.isNotBlank()) {
            card.addView(Ui.space(this, 4))
            card.addView(Ui.label(this, "中文对照：$zhPreview", 12f, R.color.text_secondary))
        }
        card.addView(Ui.space(this, 8))

        val editBtn = Ui.button(this, "填入并编辑", primary = true, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener { insertAndEdit(body) }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 1.2f)
        }
        val insertBtn = Ui.button(this, "仅填入", primary = false, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener { insertOnly(body) }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@JevImeService, 34), 0.9f)
        }
        val refineBtn = Ui.button(this, "AI 微调", primary = false, sizeSp = 12f).apply {
            setPadding(Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6),
                Ui.dp(this@JevImeService, 6), Ui.dp(this@JevImeService, 6))
            setOnClickListener {
                refiningIsBrief = isBrief
                setMode(Mode.REFINE)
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
        return card
    }

    // MARK: - 文稿微调视图

    private fun buildRefine(): List<View> {
        val res = currentResult ?: return listOf(Ui.label(this, "没有可微调的文稿", 13f, R.color.text_secondary))
        val showPreview = JevStore.loadConfig().showChinesePreview
        val text = if (refiningIsBrief) res.brief else res.comprehensive
        val zhPreview = if (refiningIsBrief) res.briefZh else res.comprehensiveZh
        val badgeTitle = if (refiningIsBrief) "微调：⚡ 简略版" else "微调：📄 全面版"
        val badgeColor = Ui.color(this, if (refiningIsBrief) R.color.brief_badge else R.color.full_badge)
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
            addView(Ui.button(this@JevImeService, "返回双版", false, 12f).apply {
                setPadding(Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4),
                    Ui.dp(this@JevImeService, 10), Ui.dp(this@JevImeService, 4))
                setOnClickListener { setMode(Mode.RESULT) }
            })
        }
        out += topRow

        // 正在微调的文稿预览（可滚动）
        val bodyCard = Ui.card(this).apply {
            addView(Ui.label(this@JevImeService, text, 14f, R.color.text_primary))
            if (showPreview && zhPreview.isNotBlank()) {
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

        // 两行微调按钮：第 1 行 4 个语气/篇幅按钮，第 2 行 3 个三语互译按钮
        val toneActions = listOf(
            RefineAction.SOFTER,
            RefineAction.MORE_FORMAL,
            RefineAction.SHORTER,
            RefineAction.MORE_DETAILED,
        )
        val transActions = listOf(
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

        // 底部填入/编辑操作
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

    private fun generateFromClipboard() {
        val clip = readClipboardText()
        if (clip.isEmpty()) {
            errorText = "剪贴板是空的。请先在 WhatsApp / Viber / 微信 / 短信里长按对方消息点「复制」，再回来点生成。"
            lastAction = LastAction.CLIPBOARD
            lastClipboardReq = ""
            setMode(Mode.ERROR)
            return
        }
        val fieldText = readInputFieldText()
        val hint = if (fieldText.isNotEmpty() && fieldText != lastInsertedText) fieldText else null
        runClipboardGeneration(clip, hint)
    }

    private fun runClipboardGeneration(clip: String, hint: String?) {
        lastAction = LastAction.CLIPBOARD
        lastClipboardReq = clip
        lastUserHintReq = hint
        loadingText = "正在生成简略版与全面版…"
        setMode(Mode.LOADING)

        val cfg = JevStore.loadConfig()
        val pipeline = JevPipeline(cfg)
        val style = effectiveStyle()
        val intent = selectedIntent
        val lang = effectiveLanguage()

        job?.cancel()
        job = scope.launch {
            val res = pipeline.generateFromClipboard(
                incomingMessage = clip,
                userHint = hint,
                style = style,
                intent = intent,
                language = lang,
            )
            if (res.fatalError != null) {
                errorText = res.fatalError
                setMode(Mode.ERROR)
            } else {
                currentResult = res
                setMode(Mode.RESULT)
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
        runPolishGeneration(draft)
    }

    private fun runPolishGeneration(draft: String) {
        lastAction = LastAction.POLISH
        lastPolishReq = draft
        loadingText = "正在把你的草稿润色为简略与全面 2 版…"
        setMode(Mode.LOADING)

        val cfg = JevStore.loadConfig()
        val pipeline = JevPipeline(cfg)
        val style = effectiveStyle()
        val lang = effectiveLanguage()

        job?.cancel()
        job = scope.launch {
            val res = pipeline.polishDraft(
                userDraft = draft,
                style = style,
                language = lang,
            )
            if (res.fatalError != null) {
                errorText = res.fatalError
                setMode(Mode.ERROR)
            } else {
                currentResult = res
                setMode(Mode.RESULT)
            }
        }
    }

    private fun runRefine(action: RefineAction) {
        val res = currentResult ?: return
        val currentText = if (refiningIsBrief) res.brief else res.comprehensive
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
                currentResult = if (refiningIsBrief) {
                    res.copy(brief = refined.text, briefZh = refined.zhPreview)
                } else {
                    res.copy(comprehensive = refined.text, comprehensiveZh = refined.zhPreview)
                }
                setMode(Mode.REFINE)
            }
        }
    }

    private fun regenerateLast() {
        when (lastAction) {
            LastAction.CLIPBOARD -> {
                if (lastClipboardReq.isNotEmpty()) {
                    runClipboardGeneration(lastClipboardReq, lastUserHintReq)
                } else {
                    generateFromClipboard()
                }
            }
            LastAction.POLISH -> {
                if (lastPolishReq.isNotEmpty()) {
                    runPolishGeneration(lastPolishReq)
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
        flash("已填入输入框 · 可切换另一版或手动点击发送", R.color.risk_low)
    }

    private fun insertAndEdit(text: String) {
        insertTextSmart(text)
        if (JevStore.loadConfig().autoSwitchOnEdit) {
            switchToPreviousOrNextKeyboard()
        } else {
            flash("已填入输入框 · 点右上角「切回打字」即可编辑", R.color.risk_low)
        }
    }

    private fun insertTextSmart(newText: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        val fullField = before + after

        val shouldReplaceExisting = fullField.isNotEmpty() && (
            (lastInsertedText != null && fullField == lastInsertedText) ||
                (currentResult?.source == GenerationSource.USER_DRAFT &&
                    fullField.trim() == currentResult?.sourceText?.trim())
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

    private fun backspace() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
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
