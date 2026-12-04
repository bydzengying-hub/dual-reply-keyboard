package com.jev.simple.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.jev.simple.R
import com.jev.simple.core.DEFAULT_BRIEF_GUIDANCE
import com.jev.simple.core.DEFAULT_COMPREHENSIVE_GUIDANCE
import com.jev.simple.core.JevConfig
import com.jev.simple.core.JevStore
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle

/** 偏好页：默认语气、默认语言（中/英/匈）、中文对照预览开关、文稿要求、个人背景、自动切回开关。 */
object PreferencesPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        var cfg = JevStore.loadConfig()
        val out = ArrayList<View>()

        out += Ui.label(ctx, "生成偏好", 20f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "设置两版文稿的默认风格、语言（中 / 英 / 匈牙利语）与对照预览。修改立即保存，输入法下次生成即生效。",
            12f,
            R.color.text_secondary,
        )

        // 默认语气风格 (2x2)
        val styleCard = Ui.card(ctx)
        styleCard.addView(Ui.label(ctx, "默认回复语气", 14f, R.color.text_primary, bold = true))
        styleCard.addView(Ui.space(ctx, 8))
        val styleButtons = ArrayList<Pair<ReplyStyle, TextView>>()
        val styleRow1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val styleRow2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        ReplyStyle.entries.forEachIndexed { idx, st ->
            val btn = Ui.button(ctx, st.label, primary = cfg.defaultStyle == st, sizeSp = 13f).apply {
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
                setOnClickListener {
                    cfg = JevStore.loadConfig().copy(defaultStyle = st)
                    JevStore.saveConfig(cfg)
                    styleButtons.forEach { (item, view) -> Ui.styleButton(ctx, view, item == st) }
                }
            }
            styleButtons += st to btn
            val targetRow = if (idx < 2) styleRow1 else styleRow2
            if (targetRow.childCount > 0) targetRow.addView(Ui.space(ctx, 8, horizontal = true))
            targetRow.addView(btn)
        }
        styleCard.addView(styleRow1)
        styleCard.addView(Ui.space(ctx, 8))
        styleCard.addView(styleRow2)
        out += styleCard

        // 默认回复语言 (2x2: 同对方 / 中文 / English / 匈牙利语)
        val langCard = Ui.card(ctx)
        langCard.addView(Ui.label(ctx, "默认回复语言（支持中 / 英 / 匈）", 14f, R.color.text_primary, bold = true))
        langCard.addView(Ui.space(ctx, 8))
        val langButtons = ArrayList<Pair<ReplyLanguage, TextView>>()
        val langRow1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val langRow2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        ReplyLanguage.entries.forEachIndexed { idx, lang ->
            val btn = Ui.button(ctx, lang.label, primary = cfg.defaultLanguage == lang, sizeSp = 12f).apply {
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6))
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
                setOnClickListener {
                    cfg = JevStore.loadConfig().copy(defaultLanguage = lang)
                    JevStore.saveConfig(cfg)
                    langButtons.forEach { (item, view) -> Ui.styleButton(ctx, view, item == lang) }
                }
            }
            langButtons += lang to btn
            val targetRow = if (idx < 2) langRow1 else langRow2
            if (targetRow.childCount > 0) targetRow.addView(Ui.space(ctx, 8, horizontal = true))
            targetRow.addView(btn)
        }
        langCard.addView(langRow1)
        langCard.addView(Ui.space(ctx, 8))
        langCard.addView(langRow2)
        out += langCard

        // 外语回复附带中文对照预览开关
        val previewCard = Ui.card(ctx)
        val previewToggleBtn = Ui.button(
            ctx,
            toggleLabel(cfg.showChinesePreview),
            primary = cfg.showChinesePreview,
            sizeSp = 13f,
        )
        previewToggleBtn.setOnClickListener {
            val next = !JevStore.loadConfig().showChinesePreview
            save { it.copy(showChinesePreview = next) }
            previewToggleBtn.text = toggleLabel(next)
            Ui.styleButton(ctx, previewToggleBtn, next)
        }
        previewCard.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(
                        ctx,
                        "外语回复附带中文对照预览",
                        13f,
                        R.color.text_primary,
                        bold = true,
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(
                    previewToggleBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 36)),
                )
            },
        )
        previewCard.addView(Ui.space(ctx, 4))
        previewCard.addView(
            Ui.label(
                ctx,
                "开启后，生成英文或匈牙利语回复时会在卡片下方显示简短中文译文方便核对；点击填入或复制时仍只插入纯净外语正文。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += previewCard

        // 简略版 / 全面版要求
        val guidanceCard = Ui.card(ctx)
        guidanceCard.addView(Ui.label(ctx, "两版文稿生成要求", 14f, R.color.text_primary, bold = true))
        guidanceCard.addView(Ui.space(ctx, 6))

        guidanceCard.addView(Ui.label(ctx, "⚡ 简略版要求", 12f, R.color.brief_badge, bold = true))
        guidanceCard.addView(Ui.space(ctx, 4))
        val briefEdit = Ui.edit(ctx, DEFAULT_BRIEF_GUIDANCE, cfg.briefGuidance, multiline = true).apply {
            minLines = 2
        }
        guidanceCard.addView(briefEdit)
        guidanceCard.addView(Ui.space(ctx, 8))

        guidanceCard.addView(Ui.label(ctx, "📄 全面版要求", 12f, R.color.full_badge, bold = true))
        guidanceCard.addView(Ui.space(ctx, 4))
        val compEdit = Ui.edit(ctx, DEFAULT_COMPREHENSIVE_GUIDANCE, cfg.comprehensiveGuidance, multiline = true).apply {
            minLines = 2
        }
        guidanceCard.addView(compEdit)
        guidanceCard.addView(Ui.space(ctx, 8))

        var suppressWatch = false
        bindText(briefEdit) { v ->
            if (!suppressWatch) save { it.copy(briefGuidance = v.ifBlank { DEFAULT_BRIEF_GUIDANCE }) }
        }
        bindText(compEdit) { v ->
            if (!suppressWatch) save { it.copy(comprehensiveGuidance = v.ifBlank { DEFAULT_COMPREHENSIVE_GUIDANCE }) }
        }

        val resetBtn = Ui.button(ctx, "恢复默认要求", false, 13f).apply {
            setOnClickListener {
                suppressWatch = true
                try {
                    briefEdit.setText(DEFAULT_BRIEF_GUIDANCE)
                    compEdit.setText(DEFAULT_COMPREHENSIVE_GUIDANCE)
                    save {
                        it.copy(
                            briefGuidance = DEFAULT_BRIEF_GUIDANCE,
                            comprehensiveGuidance = DEFAULT_COMPREHENSIVE_GUIDANCE,
                        )
                    }
                } finally {
                    suppressWatch = false
                }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 38))
        }
        guidanceCard.addView(resetBtn)
        out += guidanceCard

        // 个人背景 / 常用偏好
        val profileCard = Ui.card(ctx)
        profileCard.addView(Ui.label(ctx, "个人背景 / 常用回复偏好（可选）", 14f, R.color.text_primary, bold = true))
        profileCard.addView(Ui.space(ctx, 4))
        profileCard.addView(
            Ui.label(
                ctx,
                "例如：我在布达佩斯做外贸/生活，对客户和长辈用匈语敬称 Ön；或：尽量避免过多表情符号。",
                11f,
                R.color.text_secondary,
            ),
        )
        profileCard.addView(Ui.space(ctx, 6))
        val profileEdit = Ui.edit(ctx, "可选：填写你的职业、称呼习惯或避讳事项", cfg.userProfile, multiline = true).apply {
            minLines = 3
        }
        bindText(profileEdit) { v ->
            save { it.copy(userProfile = v) }
        }
        profileCard.addView(profileEdit)
        out += profileCard

        // 填入并编辑自动切回开关
        val switchCard = Ui.card(ctx)
        val toggleBtn = Ui.button(ctx, toggleLabel(cfg.autoSwitchOnEdit), primary = cfg.autoSwitchOnEdit, sizeSp = 13f)
        toggleBtn.setOnClickListener {
            val next = !JevStore.loadConfig().autoSwitchOnEdit
            save { it.copy(autoSwitchOnEdit = next) }
            toggleBtn.text = toggleLabel(next)
            Ui.styleButton(ctx, toggleBtn, next)
        }
        switchCard.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(
                        ctx,
                        "点「填入并编辑」后自动切回常规打字键盘",
                        13f,
                        R.color.text_primary,
                        bold = true,
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(
                    toggleBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 36)),
                )
            },
        )
        switchCard.addView(Ui.space(ctx, 4))
        switchCard.addView(
            Ui.label(
                ctx,
                "开启后，选中文稿点「填入并编辑」会立即回到你原来的拼音/英文/匈语打字键盘，方便直接修改再发。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += switchCard

        return Ui.page(ctx, out)
    }

    private fun toggleLabel(enabled: Boolean): String = if (enabled) "已开启" else "已关闭"

    private fun save(apply: (JevConfig) -> JevConfig) {
        JevStore.saveConfig(apply(JevStore.loadConfig()))
    }

    private fun bindText(edit: android.widget.EditText, onChange: (String) -> Unit) {
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = onChange(s?.toString().orEmpty())
        })
    }
}
