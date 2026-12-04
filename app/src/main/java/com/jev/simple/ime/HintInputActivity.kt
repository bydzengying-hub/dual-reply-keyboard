package com.jev.simple.ime

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.jev.simple.R
import com.jev.simple.ui.Ui

/**
 * 轻量透明悬浮窗：
 *   1. 输入模式（默认）：在半透明浮层内提供 EditText，自动切换并呼出系统常规拼音/英/匈键盘；
 *      点「确定并生成」后立刻触发后台 SSE 生成，并弹出系统输入法列表供用户点选切回「双版回信键盘」。
 *   2. 权限模式（EXTRA_REQUEST_VOICE_PERMISSION）：仅向系统申请 RECORD_AUDIO 权限，用完即退出。
 */
class HintInputActivity : AppCompatActivity() {

    private var editText: EditText? = null
    private var editorContentView: LinearLayout? = null
    private var returnPromptView: LinearLayout? = null
    private var isPermissionMode = false
    private var submittedState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

        isPermissionMode = false
        submittedState = false
        val initialHint = intent.getStringExtra(EXTRA_INITIAL_HINT).orEmpty()
        val contextPreview = intent.getStringExtra(EXTRA_CONTEXT_PREVIEW).orEmpty().trim()
        buildUi(initialHint, contextPreview)
    }

    override fun onResume() {
        super.onResume()
        if (isPermissionMode) return
        HintBridge.isHintActivityVisible = true
        if (!submittedState) {
            val input = editText ?: return
            HintBridge.markSwitchToRegularKeyboard()
            input.post {
                input.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isPermissionMode) {
            HintBridge.isHintActivityVisible = false
        }
    }

    override fun onDestroy() {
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

    private fun buildUi(initialHint: String, contextPreview: String) {
        val rootFrame = FrameLayout(this).apply {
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
            isFocusable = true
        }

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
            setPadding(Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6))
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
            setPadding(Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6))
            setOnClickListener { input.setText("") }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.75f)
        }
        val cancelBtn = Ui.button(this, "取消", false, 12f).apply {
            setPadding(Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6))
            setOnClickListener { finish() }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.75f)
        }
        val submitBtn = Ui.button(this, "确定并生成", true, 13f).apply {
            setPadding(Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6),
                Ui.dp(this@HintInputActivity, 8), Ui.dp(this@HintInputActivity, 6))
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

        // ---- 提交后等待切回态 ----
        val returnCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(
                Ui.label(
                    this@HintInputActivity,
                    "✅ 已提交要点，正在后台流式生成…",
                    14f,
                    R.color.risk_low,
                    bold = true,
                ),
            )
            addView(Ui.space(this@HintInputActivity, 6))
            addView(
                Ui.label(
                    this@HintInputActivity,
                    "请在弹出的输入法列表中点选「双版回信键盘」，即可回到聊天界面查看「⚡ 简略版」与「📄 全面版」。",
                    12f,
                    R.color.text_secondary,
                ),
            )
            addView(Ui.space(this@HintInputActivity, 10))
            val pickerBtn = Ui.button(this@HintInputActivity, "弹出键盘列表", true, 13f).apply {
                setOnClickListener { showImePicker() }
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 1.2f)
            }
            val closeBtn = Ui.button(this@HintInputActivity, "直接关闭", false, 13f).apply {
                setOnClickListener { finish() }
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(this@HintInputActivity, 36), 0.9f)
            }
            addView(
                LinearLayout(this@HintInputActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(pickerBtn)
                    addView(Ui.space(this@HintInputActivity, 8, horizontal = true))
                    addView(closeBtn)
                },
            )
        }
        returnPromptView = returnCol
        card.addView(returnCol)

        val cardLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            val m = Ui.dp(this@HintInputActivity, 12)
            setMargins(m, m, m, Ui.dp(this@HintInputActivity, 16))
        }
        rootFrame.addView(card, cardLp)
        setContentView(rootFrame)
    }

    private fun submitHint() {
        val text = editText?.text?.toString().orEmpty().trim()
        submittedState = true
        HintBridge.isHintActivityVisible = false
        HintBridge.submitHintFromPopup(text, this)

        editorContentView?.visibility = View.GONE
        returnPromptView?.visibility = View.VISIBLE

        val target = editText ?: window.decorView
        target.postDelayed({ showImePicker() }, 80L)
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
