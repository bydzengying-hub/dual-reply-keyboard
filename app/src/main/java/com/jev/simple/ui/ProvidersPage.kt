package com.jev.simple.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.jev.simple.R
import com.jev.simple.core.APIKind
import com.jev.simple.core.JevConfig
import com.jev.simple.core.JevDraft
import com.jev.simple.core.JevError
import com.jev.simple.core.JevErrors
import com.jev.simple.core.JevStore
import com.jev.simple.core.PROVIDER_PRESETS
import kotlinx.coroutines.launch

/** 模型页：通用 OpenAI / Anthropic 兼容接口配置 + 极速思考优化开关。 */
object ProvidersPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        val cfg = JevStore.loadConfig()
        val out = ArrayList<View>()
        var suppressSync = false

        out += Ui.label(ctx, "模型接口配置", 20f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "使用你自己的 API Key 直连模型服务商。若使用 Google Gemini，强烈推荐模型填写 gemini-3.5-flash-lite（速度最快）。",
            12f,
            R.color.text_secondary,
        )

        val baseEdit = Ui.edit(ctx, "接口地址（Base URL）", cfg.genBase)
        val keyEdit = Ui.edit(ctx, "API Key（必填）", cfg.genKey)
        val modelEdit = Ui.edit(ctx, "模型名称（Model）", cfg.genModel)
        val extraEdit = Ui.edit(ctx, "额外请求参数 JSON（可选，一般留空）", cfg.genExtraJSON, mono = true)

        val statusLine = Ui.label(ctx, statusText(cfg), 12f, R.color.text_secondary)

        fun refreshStatus() {
            statusLine.setTextColor(Ui.color(ctx, R.color.text_secondary))
            statusLine.text = statusText(JevStore.loadConfig())
        }

        val kindNames = APIKind.entries.map { it.label }
        val kindSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, kindNames).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(APIKind.entries.indexOf(cfg.genKind).coerceAtLeast(0))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 44))
        }
        var kindInitialized = false
        kindSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!kindInitialized) {
                    kindInitialized = true
                    return
                }
                if (suppressSync) return
                val pickedKind = APIKind.entries[position]
                save { it.copy(genKind = pickedKind) }
                refreshStatus()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val presetNames = PROVIDER_PRESETS.map { it.name }
        val initialPresetIndex = PROVIDER_PRESETS.indexOfFirst {
            it.base.isNotEmpty() && it.base == cfg.genBase && it.kind == cfg.genKind
        }.let { if (it >= 0) it else PROVIDER_PRESETS.indexOfFirst { p -> p.id == "custom" }.coerceAtLeast(0) }

        val presetSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, presetNames).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(initialPresetIndex)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 44))
        }
        var presetInitialized = false
        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!presetInitialized) {
                    presetInitialized = true
                    return
                }
                val p = PROVIDER_PRESETS[position]
                keyEdit.hint = p.keyHint
                if (p.id == "custom" || p.base.isEmpty()) return

                suppressSync = true
                try {
                    kindSpinner.setSelection(APIKind.entries.indexOf(p.kind).coerceAtLeast(0))
                    baseEdit.setText(p.base)
                    modelEdit.setText(p.model)
                    extraEdit.setText(p.defaultExtraJSON)
                    save {
                        it.copy(
                            genKind = p.kind,
                            genBase = p.base,
                            genModel = p.model,
                            genExtraJSON = p.defaultExtraJSON,
                        )
                    }
                } finally {
                    suppressSync = false
                }
                refreshStatus()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        bind(baseEdit) { v ->
            if (!suppressSync) {
                save { it.copy(genBase = v.trim()) }
                refreshStatus()
            }
        }
        bind(keyEdit) { v ->
            if (!suppressSync) {
                save { it.copy(genKey = v.trim()) }
                refreshStatus()
            }
        }
        bind(modelEdit) { v ->
            if (!suppressSync) {
                save { it.copy(genModel = v.trim()) }
                refreshStatus()
            }
        }
        bind(extraEdit) { v ->
            if (!suppressSync) {
                save { it.copy(genExtraJSON = v.trim()) }
            }
        }

        val formCard = Ui.card(ctx)
        formCard.addView(Ui.label(ctx, "快速选择服务商预设", 13f, R.color.text_primary, bold = true))
        formCard.addView(presetSpinner)
        formCard.addView(Ui.space(ctx, 6))
        formCard.addView(Ui.label(ctx, "接口协议", 13f, R.color.text_primary, bold = true))
        formCard.addView(kindSpinner)
        formCard.addView(Ui.space(ctx, 6))
        formCard.addView(Ui.label(ctx, "接口地址（Base URL）", 12f, R.color.text_secondary))
        formCard.addView(Ui.space(ctx, 2))
        formCard.addView(baseEdit)
        formCard.addView(Ui.space(ctx, 6))
        formCard.addView(Ui.label(ctx, "API Key", 12f, R.color.text_secondary))
        formCard.addView(Ui.space(ctx, 2))
        formCard.addView(keyEdit)
        formCard.addView(Ui.space(ctx, 6))
        formCard.addView(Ui.label(ctx, "模型名称", 12f, R.color.text_secondary))
        formCard.addView(Ui.space(ctx, 2))
        formCard.addView(modelEdit)
        formCard.addView(Ui.space(ctx, 6))
        formCard.addView(Ui.label(ctx, "额外字段 JSON（可选，例如通义 Qwen3 需关思考填 {\"enable_thinking\": false}）", 11f, R.color.text_secondary))
        formCard.addView(Ui.space(ctx, 2))
        formCard.addView(extraEdit)
        out += formCard

        // 极速模式开关
        val fastCard = Ui.card(ctx)
        val fastToggle = Ui.button(
            ctx,
            if (cfg.fastMode) "已开启" else "已关闭",
            primary = cfg.fastMode,
            sizeSp = 13f,
        )
        fastToggle.setOnClickListener {
            val next = !JevStore.loadConfig().fastMode
            save { it.copy(fastMode = next) }
            fastToggle.text = if (next) "已开启" else "已关闭"
            Ui.styleButton(ctx, fastToggle, next)
        }
        fastCard.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(ctx, "极速模式（自动降低 Gemini 思考耗时）", 13f, R.color.text_primary, bold = true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(fastToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 36)))
            },
        )
        fastCard.addView(Ui.space(ctx, 4))
        fastCard.addView(
            Ui.label(
                ctx,
                "开启后会自动为 gemini-3.5-flash / 3.6 / 3.8 注入 reasoning_effort: \"low\" 压低延迟；若模型填 gemini-3.5-flash-lite 则保留其原生最快的 minimal 思考档。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += fastCard

        out += testButton(activity, statusLine)
        out += statusLine

        out += Ui.label(
            ctx,
            "推荐提速模型：Google gemini-3.5-flash-lite（原生极速）、Groq llama-3.3-70b-versatile（亚秒级）、gpt-4o-mini、deepseek-chat。",
            11f,
            R.color.text_secondary,
        )

        return Ui.page(ctx, out)
    }

    private fun statusText(cfg: JevConfig): String {
        val g = cfg.generation
        return "当前：${g.kind.id} · ${g.model.ifEmpty { "未填模型" }} · Key ${JevStore.masked(g.key)}"
    }

    private fun save(apply: (JevConfig) -> JevConfig) {
        JevStore.saveConfig(apply(JevStore.loadConfig()))
    }

    private fun bind(edit: EditText, onValue: (String) -> Unit) {
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = onValue(s?.toString().orEmpty())
        })
    }

    private fun testButton(activity: MainActivity, statusLine: TextView): View {
        val ctx: Context = activity
        val btn = Ui.button(ctx, "测试连接", primary = true, sizeSp = 15f)
        btn.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 46))
        btn.setOnClickListener {
            btn.isEnabled = false
            btn.text = "连接测试中…"
            statusLine.setTextColor(Ui.color(ctx, R.color.text_secondary))
            statusLine.text = "正在向配置接口发送测试请求…"
            val start = System.currentTimeMillis()
            activity.lifecycleScope.launch {
                val result = try {
                    val c = JevStore.loadConfig()
                    val draft = JevDraft(c)
                    if (!draft.isConfigured) {
                        throw JevErrors.missingKey("请先填写 API Key、接口地址和模型名称")
                    }
                    val text = draft.call("Reply OK", maxTokens = 64).trim()
                    val sec = (System.currentTimeMillis() - start) / 1000.0
                    "✅ 连接成功（%.1fs）：${text.take(40)}".format(sec)
                } catch (e: JevError) {
                    "❌ ${e.message}"
                } catch (e: Exception) {
                    "❌ ${e.message ?: e.toString()}"
                }
                statusLine.text = result
                statusLine.setTextColor(
                    Ui.color(ctx, if (result.startsWith("✅")) R.color.risk_low else R.color.risk_max),
                )
                btn.isEnabled = true
                btn.text = "测试连接"
            }
        }
        return btn
    }
}
