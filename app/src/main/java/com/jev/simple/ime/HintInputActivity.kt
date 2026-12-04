package com.jev.simple.ime

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jev.simple.R
import com.jev.simple.core.DualReplyResult
import com.jev.simple.core.JevStore
import com.jev.simple.ui.Ui

/**
 * 轻量透明悬浮窗：
 *   1. 输入模式（默认）：在屏幕中上方停靠的半透明浮层内提供 EditText，自动切换并呼出系统常规拼音/英/匈键盘；
 *      通过 WindowInsetsCompat.Type.ime() + 可视区域双保险适配键盘高度，确保输入卡片绝不被软键盘遮挡；
 *      点「确定并生成」后立刻持久化要点、在后台 SSE 生成，并先保持获焦上下文稳定拉起系统输入法列表，
 *      供用户点选「双版回信键盘」后自动关窗并返回确认回复与发送。
 *   2. 权限模式（EXTRA_REQUEST_VOICE_PERMISSION）：仅向系统申请 RECORD_AUDIO 权限，用完即退出。
 */
class HintInputActivity : AppCompatActivity() {

    private var rootFrame: FrameLayout? = null
    private var cardView: LinearLayout? = null
    private var editText: EditText? = null
    private var editorContentView: LinearLayout? = null
    private var returnPromptView: LinearLayout? = null
    private var submittedHintSummaryView: TextView? = null
    private var livePreviewView: TextView? = null
    private var isPermissionMode = false
    private var submittedState = false
    private var lastInsets: WindowInsetsCompat? = null
    private var globalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null

    private val refocusRunnable = Runnable {
        if (!submittedState && !isPermissionMode && !isFinishing && !isDestroyed) {
            focusInputAndShowKeyboard()
        }
    }

    private val switchCardRunnable = Runnable {
        if (!isPermissionMode && !isFinishing && !isDestroyed && submittedState) {
            editorContentView?.visibility = View.GONE
            returnPromptView?.visibility = View.VISIBLE
        }
    }

    private val previewListener: (DualReplyResult) -> Unit = { res ->
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                updateLivePreview(res)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JevStore.init(this)
        HintBridge.attachHintActivity(this)

        isPermissionMode = intent.getBooleanExtra(EXTRA_REQUEST_VOICE_PERMISSION, false)
        if (isPermissionMode) {
            setContentView(FrameLayout(this).apply { setBackgroundColor(Color.TRANSPARENT) })
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                REQ_AUDIO_PERMISSION,
            )
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )

        val initialHint = intent.getStringExtra(EXTRA_INITIAL_HINT).orEmpty()
        val contextPreview = intent.getStringExtra(EXTRA_CONTEXT_PREVIEW).orEmpty().trim()
        buildUi(initialHint, contextPreview)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        JevStore.init(this)
        HintBridge.attachHintActivity(this)

        if (intent.getBooleanExtra(EXTRA_REQUEST_VOICE_PERMISSION, false)) {
            isPermissionMode = true
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                REQ_AUDIO_PERMISSION,
            )
            return
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        isPermissionMode = false
        submittedState = false
        window.decorView.removeCallbacks(switchCardRunnable)
        val initialHint = intent.getStringExtra(EXTRA_INITIAL_HINT).orEmpty()
        val contextPreview = intent.getStringExtra(EXTRA_CONTEXT_PREVIEW).orEmpty().trim()
        buildUi(initialHint, contextPreview)
    }

    override fun onResume() {
        super.onResume()
        if (isPermissionMode) return
        HintBridge.isHintActivityVisible = true
        if (!submittedState) {
            editText?.post { focusInputAndShowKeyboard() }
            editText?.removeCallbacks(refocusRunnable)
            editText?.postDelayed(refocusRunnable, 250L)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isPermissionMode && !submittedState) {
            editText?.post { focusInputAndShowKeyboard() }
        }
    }

    override fun onPause() {
        editText?.removeCallbacks(refocusRunnable)
        super.onPause()
        if (!isPermissionMode) {
            HintBridge.isHintActivityVisible = false
        }
    }

    override fun onDestroy() {
        editText?.removeCallbacks(refocusRunnable)
        window?.decorView?.removeCallbacks(switchCardRunnable)
        if (HintBridge.popupPreviewListener === previewListener) {
            HintBridge.popupPreviewListener = null
        }
        detachGlobalLayoutListener()
        HintBridge.onHintActivityDestroyed(this)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO_PERMISSION) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                HintBridge.markStartVoiceAfterPermission()
                Toast.makeText(this, "麦克风已授权，正在开始语音输入…", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "未授予麦克风权限，可点击输入框打字补充要点", Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }

    private fun focusInputAndShowKeyboard() {
        if (isPermissionMode || submittedState || isFinishing || isDestroyed) return
        val input = editText ?: return
        if (!input.hasFocus()) {
            input.requestFocus()
            val len = input.text?.length ?: 0
            if (input.selectionStart < 0 || input.selectionEnd < 0) {
                input.setSelection(len)
            }
        }
        runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
        runCatching {
            WindowInsetsControllerCompat(window, input).show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun buildUi(initialHint: String, contextPreview: String) {
        detachGlobalLayoutListener()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }
        rootFrame = root

        val stage = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                if (!submittedState) finish()
            }
        }

        val card = Ui.card(this).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 14),
                Ui.dp(this@HintInputActivity, 12),
                Ui.dp(this@HintInputActivity, 14),
                Ui.dp(this@HintInputActivity, 12),
            )
            isClickable = true
            isFocusable = false
        }
        cardView = card

        // ---- 正常输入界面 ----
        val editorCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editorContentView = editorCol

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                Ui.label(this@HintInputActivity, "补充意图要点", 15f, R.color.text_primary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                Ui.button(this@HintInputActivity, "✕", false, 13f).apply {
                    setPadding(
                        Ui.dp(this@HintInputActivity, 10),
                        Ui.dp(this@HintInputActivity, 4),
                        Ui.dp(this@HintInputActivity, 10),
                        Ui.dp(this@HintInputActivity, 4),
                    )
                    setOnClickListener { finish() }
                },
            )
        }
        editorCol.addView(headerRow)

        if (contextPreview.isNotEmpty()) {
            val single = contextPreview.replace('\n', ' ')
            val clipped = if (single.length > 36) single.take(36) + "…" else single
            editorCol.addView(Ui.space(this, 4))
            editorCol.addView(
                Ui.label(this, "对方消息：「$clipped」", 11f, R.color.text_secondary, lines = 1),
            )
        }

        editorCol.addView(Ui.space(this, 8))

        val input = EditText(this).apply {
            hint = "写下你想表达的要点（如：周四没空，改周五下午3点）"
            setText(initialHint)
            setSelection(initialHint.length)
            textSize = 14f
            isFocusable = true
            isFocusableInTouchMode = true
            isEnabled = true
            setTextColor(Ui.color(this@HintInputActivity, R.color.text_primary))
            setHintTextColor(Ui.color(this@HintInputActivity, R.color.text_secondary))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setHorizontallyScrolling(false)
            maxLines = 3
            minLines = 2
            imeOptions = EditorInfo.IME_ACTION_DONE
            gravity = Gravity.TOP or Gravity.START
            setPadding(
                Ui.dp(this@HintInputActivity, 10),
                Ui.dp(this@HintInputActivity, 10),
                Ui.dp(this@HintInputActivity, 10),
                Ui.dp(this@HintInputActivity, 10),
            )
            background = Ui.rounded(
                fill = Ui.color(this@HintInputActivity, R.color.btn_bg),
                radiusPx = Ui.dp(this@HintInputActivity, 10),
                stroke = Ui.color(this@HintInputActivity, R.color.card_border),
                strokePx = Ui.dp(this@HintInputActivity, 1),
            )
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    submitHint()
                    true
                } else {
                    false
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        editText = input
        editorCol.addView(input)

        editorCol.addView(Ui.space(this, 10))

        val pasteBtn = Ui.button(this, "粘贴", false, 12f).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
            )
            setOnClickListener {
                val clip = readClipboardOnce()
                if (clip.isEmpty()) {
                    Toast.makeText(this@HintInputActivity, "剪贴板没有可粘贴文本", Toast.LENGTH_SHORT).show()
                } else {
                    val cur = input.text?.toString().orEmpty()
                    val next = if (cur.isBlank()) clip else "$cur $clip"
                    input.setText(next)
                    input.setSelection(next.length)
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.75f)
        }
        val clearBtn = Ui.button(this, "清空", false, 12f).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
            )
            setOnClickListener { input.setText("") }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.75f)
        }
        val cancelBtn = Ui.button(this, "取消", false, 12f).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
            )
            setOnClickListener { finish() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.75f)
        }
        val submitBtn = Ui.button(this, "确定并生成", true, 13f).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 6),
            )
            setOnClickListener { submitHint() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 1.35f)
        }
        editorCol.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(pasteBtn)
                addView(Ui.space(this@HintInputActivity, 6, horizontal = true))
                addView(clearBtn)
                addView(Ui.space(this@HintInputActivity, 6, horizontal = true))
                addView(cancelBtn)
                addView(Ui.space(this@HintInputActivity, 6, horizontal = true))
                addView(submitBtn)
            },
        )
        card.addView(editorCol)

        // ---- 提交后等待切回态（实时预览简略版 + 无误触关闭按钮） ----
        val returnHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                Ui.label(
                    this@HintInputActivity,
                    "✅ 要点已保存 · 后台正在生成回复",
                    14f,
                    R.color.risk_low,
                    bold = true,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                Ui.button(this@HintInputActivity, "✕", false, 12f).apply {
                    setPadding(
                        Ui.dp(this@HintInputActivity, 9),
                        Ui.dp(this@HintInputActivity, 3),
                        Ui.dp(this@HintInputActivity, 9),
                        Ui.dp(this@HintInputActivity, 3),
                    )
                    setOnClickListener { finish() }
                },
            )
        }

        val summaryView = Ui.label(this, "", 12f, R.color.text_primary, lines = 2)
        submittedHintSummaryView = summaryView

        val previewView = Ui.label(this, "⏳ 正在流式生成简略版…", 12f, R.color.text_secondary, lines = 4).apply {
            setPadding(
                Ui.dp(this@HintInputActivity, 10),
                Ui.dp(this@HintInputActivity, 8),
                Ui.dp(this@HintInputActivity, 10),
                Ui.dp(this@HintInputActivity, 8),
            )
            background = Ui.rounded(
                fill = Ui.color(this@HintInputActivity, R.color.btn_bg),
                radiusPx = Ui.dp(this@HintInputActivity, 10),
                stroke = Ui.color(this@HintInputActivity, R.color.card_border),
                strokePx = Ui.dp(this@HintInputActivity, 1),
            )
        }
        livePreviewView = previewView

        val returnCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(returnHeader)
            addView(Ui.space(this@HintInputActivity, 6))
            addView(summaryView)
            addView(Ui.space(this@HintInputActivity, 6))
            addView(previewView)
            addView(Ui.space(this@HintInputActivity, 8))
            addView(
                Ui.label(
                    this@HintInputActivity,
                    "请在输入法列表中点选「双版回信键盘」，即可自动关闭本窗并返回查看完整回复与发送。",
                    11f,
                    R.color.text_secondary,
                ),
            )
            addView(Ui.space(this@HintInputActivity, 10))
            addView(
                Ui.button(this@HintInputActivity, "切回「双版回信键盘」（选择回复并发送）", true, 13f).apply {
                    setOnClickListener { showImePicker() }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Ui.dp(this@HintInputActivity, 38),
                    )
                },
            )
        }
        returnPromptView = returnCol
        card.addView(returnCol)

        val cardLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply {
            val side = Ui.dp(this@HintInputActivity, 12)
            setMargins(side, Ui.dp(this@HintInputActivity, 36), side, Ui.dp(this@HintInputActivity, 12))
        }
        stage.addView(card, cardLp)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                stage,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            lastInsets = insets
            applyInsetsLayout(insets)
            WindowInsetsCompat.CONSUMED
        }

        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val curInsets = lastInsets ?: ViewCompat.getRootWindowInsets(window.decorView)
            applyInsetsLayout(curInsets)
        }
        globalLayoutListener = listener
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener(listener)

        ViewCompat.requestApplyInsets(root)
        input.post { focusInputAndShowKeyboard() }
    }

    private fun applyInsetsLayout(insets: WindowInsetsCompat?) {
        val root = rootFrame ?: return
        val card = cardView ?: return
        val decor = window.decorView

        val sysBars = insets?.getInsets(WindowInsetsCompat.Type.systemBars())
        val ime = insets?.getInsets(WindowInsetsCompat.Type.ime())

        val rect = Rect()
        decor.getWindowVisibleDisplayFrame(rect)
        val decorHeight = if (decor.height > 0) decor.height else resources.displayMetrics.heightPixels
        val visibleDiff = (decorHeight - rect.bottom).coerceAtLeast(0)
        val visibleFrameImeBottom = if (visibleDiff > Ui.dp(this, 100)) visibleDiff else 0

        val leftPad = sysBars?.left ?: 0
        val rightPad = sysBars?.right ?: 0
        val topPad = maxOf(
            sysBars?.top ?: 0,
            rect.top.coerceAtLeast(0).takeIf { (sysBars?.top ?: 0) == 0 && it < Ui.dp(this, 80) } ?: 0,
        )
        val bottomPad = maxOf(sysBars?.bottom ?: 0, ime?.bottom ?: 0, visibleFrameImeBottom)

        if (root.paddingLeft != leftPad ||
            root.paddingTop != topPad ||
            root.paddingRight != rightPad ||
            root.paddingBottom != bottomPad
        ) {
            root.setPadding(leftPad, topPad, rightPad, bottomPad)
        }

        val availH = (decorHeight - topPad - bottomPad).coerceAtLeast(0)
        val desiredTopMargin = if (availH > 0 && availH < Ui.dp(this, 340)) {
            Ui.dp(this, 12)
        } else {
            Ui.dp(this, 36)
        }
        val lp = card.layoutParams as? FrameLayout.LayoutParams
        if (lp != null && lp.topMargin != desiredTopMargin) {
            lp.topMargin = desiredTopMargin
            card.layoutParams = lp
        }
    }

    private fun detachGlobalLayoutListener() {
        val listener = globalLayoutListener ?: return
        globalLayoutListener = null
        val vto = window?.decorView?.viewTreeObserver
        if (vto != null && vto.isAlive) {
            vto.removeOnGlobalLayoutListener(listener)
        }
    }

    private fun submitHint() {
        val text = editText?.text?.toString().orEmpty().trim()
        submittedState = true
        editText?.removeCallbacks(refocusRunnable)
        HintBridge.isHintActivityVisible = false
        HintBridge.popupPreviewListener = previewListener
        HintBridge.submitHintFromPopup(this, text, this)

        submittedHintSummaryView?.text = if (text.isNotEmpty()) {
            "已输入要点：「$text」"
        } else {
            "已清空要点：将按无附加要点重新生成"
        }
        HintBridge.latestBgResult?.let { updateLivePreview(it) }

        // 先在 editText 仍可见且持焦点的上下文下弹出系统输入法选择列表，再延迟切到等待卡
        window.decorView.post { showImePicker() }
        window.decorView.removeCallbacks(switchCardRunnable)
        window.decorView.postDelayed(switchCardRunnable, 120L)
    }

    private fun updateLivePreview(res: DualReplyResult) {
        val view = livePreviewView ?: return
        when {
            res.fatalError != null -> {
                view.text = "⚠️ 生成提示：${res.fatalError}"
                view.setTextColor(Ui.color(this, R.color.risk_max))
            }
            res.brief.isNotBlank() -> {
                val statusTag = if (res.streaming && !res.briefReady) "⚡ 简略版流式生成中：" else "⚡ 简略版已就绪："
                view.text = "$statusTag${res.brief}"
                view.setTextColor(Ui.color(this, R.color.text_primary))
            }
            else -> {
                view.text = "⏳ 正在按新要点流式生成简略版…"
                view.setTextColor(Ui.color(this, R.color.text_secondary))
            }
        }
    }

    private fun showImePicker() {
        runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
    }

    private fun readClipboardOnce(): String = runCatching {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) "" else clip.getItemAt(0).coerceToText(this).toString()
    }.getOrDefault("").trim()

    companion object {
        const val EXTRA_INITIAL_HINT = "extra_initial_hint"
        const val EXTRA_CONTEXT_PREVIEW = "extra_context_preview"
        const val EXTRA_REQUEST_VOICE_PERMISSION = "extra_request_voice_permission"
        private const val REQ_AUDIO_PERMISSION = 3101
    }
}
