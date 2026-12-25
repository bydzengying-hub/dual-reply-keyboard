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
import com.jev.simple.core.DEFAULT_HUMOR_GUIDANCE
import com.jev.simple.core.JevConfig
import com.jev.simple.core.JevStore
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle
import com.jev.simple.core.VoiceLanguage

/** 偏好页：自动生成开关、流式与对照模式、默认语气/语言（中/英/匈）、语音识别语言、文稿要求、个人背景。 */
object PreferencesPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        var cfg = JevStore.loadConfig()
        val out = ArrayList<View>()

        out += Ui.label(ctx, "生成偏好", 20f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "设置快捷触发、默认风格与语言（中 / 英 / 匈牙利语）。修改立即保存，输入法即时生效。",
            12f,
            R.color.text_secondary,
        )

        // 切键盘检测到新复制消息自动生成开关
        val autoGenCard = Ui.card(ctx)
        val autoGenBtn = Ui.button(
            ctx,
            toggleLabel(cfg.autoGenerateOnNewClipboard),
            primary = cfg.autoGenerateOnNewClipboard,
            sizeSp = 13f,
        )
        autoGenBtn.setOnClickListener {
            val next = !JevStore.loadConfig().autoGenerateOnNewClipboard
            save { it.copy(autoGenerateOnNewClipboard = next) }
            autoGenBtn.text = toggleLabel(next)
            Ui.styleButton(ctx, autoGenBtn, next)
        }
        autoGenCard.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(
                        ctx,
                        "切出键盘检测到新消息或输入框文字自动生成",
                        13f,
                        R.color.text_primary,
                        bold = true,
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(
                    autoGenBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 36)),
                )
            },
        )
        autoGenCard.addView(Ui.space(ctx, 4))
        autoGenCard.addView(
            Ui.label(
                ctx,
                "开启后，切出「双版回信键盘」时无论是复制了新对方消息，还是直接在聊天框写了要点文字，都会立即自动流式生成回复（已填入的正文与密码框绝不触发）。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += autoGenCard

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

        // 语音说要点识别语言 (2x2: 中文 / EN / HU / 跟随系统)
        val voiceCard = Ui.card(ctx)
        voiceCard.addView(Ui.label(ctx, "语音说要点识别语言（🎤）", 14f, R.color.text_primary, bold = true))
        voiceCard.addView(Ui.space(ctx, 4))
        voiceCard.addView(
            Ui.label(
                ctx,
                "面板里按 🎤 直说你的意图要点时，优先按所选语言识别（默认中文，支持中英混说）。",
                11f,
                R.color.text_secondary,
            ),
        )
        voiceCard.addView(Ui.space(ctx, 8))
        val voiceButtons = ArrayList<Pair<VoiceLanguage, TextView>>()
        val voiceRow1 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val voiceRow2 = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        VoiceLanguage.entries.forEachIndexed { idx, vl ->
            val btn = Ui.button(ctx, vl.label, primary = cfg.voiceLanguage == vl, sizeSp = 12f).apply {
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6))
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
                setOnClickListener {
                    cfg = JevStore.loadConfig().copy(voiceLanguage = vl)
                    JevStore.saveConfig(cfg)
                    voiceButtons.forEach { (item, view) -> Ui.styleButton(ctx, view, item == vl) }
                }
            }
            voiceButtons += vl to btn
            val targetRow = if (idx < 2) voiceRow1 else voiceRow2
            if (targetRow.childCount > 0) targetRow.addView(Ui.space(ctx, 8, horizontal = true))
            targetRow.addView(btn)
        }
        voiceCard.addView(voiceRow1)
        voiceCard.addView(Ui.space(ctx, 8))
        voiceCard.addView(voiceRow2)
        out += voiceCard

        // 每次自动附带中文对照（默认关闭以启用极速 SSE 流式）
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
                        "外语回复每次自动附带中文对照",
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
                "建议关闭（默认）：走单次 SSE 实时流式输出，速度翻倍且「简略版」秒出，随时点卡片上的「查中文 / 译对方」按需翻译即可。开启后每次生成会多等 3 段中文译文。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += previewCard

        // 开启/关闭「幽默版」第 3 张卡片（默认开启）
        val humorToggleCard = Ui.card(ctx)
        val humorToggleBtn = Ui.button(
            ctx,
            toggleLabel(cfg.enableHumorReply),
            primary = cfg.enableHumorReply,
            sizeSp = 13f,
        )
        humorToggleBtn.setOnClickListener {
            val next = !JevStore.loadConfig().enableHumorReply
            save { it.copy(enableHumorReply = next) }
            humorToggleBtn.text = toggleLabel(next)
            Ui.styleButton(ctx, humorToggleBtn, next)
        }
        humorToggleCard.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(
                        ctx,
                        "😄 开启「幽默版」第 3 张回复卡片",
                        13f,
                        R.color.text_primary,
                        bold = true,
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(
                    humorToggleBtn,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(ctx, 36)),
                )
            },
        )
        humorToggleCard.addView(Ui.space(ctx, 4))
        humorToggleCard.addView(
            Ui.label(
                ctx,
                "开启后（默认）每次流式输出 ⚡简略版、📄全面版 与 😄幽默版，以轻松善意的风趣语气拉近距离；正式严肃场合可随时关闭，仅输出前两版以进一步提速。",
                11f,
                R.color.text_secondary,
            ),
        )
        out += humorToggleCard

        // 各版文稿生成要求
        val guidanceCard = Ui.card(ctx)
        guidanceCard.addView(Ui.label(ctx, "各版文稿生成要求", 14f, R.color.text_primary, bold = true))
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

        guidanceCard.addView(Ui.label(ctx, "😄 幽默版要求", 12f, R.color.humor_badge, bold = true))
        guidanceCard.addView(Ui.space(ctx, 4))
        val humorEdit = Ui.edit(ctx, DEFAULT_HUMOR_GUIDANCE, cfg.humorGuidance, multiline = true).apply {
            minLines = 2
        }
        guidanceCard.addView(humorEdit)
        guidanceCard.addView(Ui.space(ctx, 8))

        var suppressWatch = false
        bindText(briefEdit) { v ->
            if (!suppressWatch) save { it.copy(briefGuidance = v.ifBlank { DEFAULT_BRIEF_GUIDANCE }) }
        }
        bindText(compEdit) { v ->
            if (!suppressWatch) save { it.copy(comprehensiveGuidance = v.ifBlank { DEFAULT_COMPREHENSIVE_GUIDANCE }) }
        }
        bindText(humorEdit) { v ->
            if (!suppressWatch) save { it.copy(humorGuidance = v.ifBlank { DEFAULT_HUMOR_GUIDANCE }) }
        }

        val resetBtn = Ui.button(ctx, "恢复默认要求", false, 13f).apply {
            setOnClickListener {
                suppressWatch = true
                try {
                    briefEdit.setText(DEFAULT_BRIEF_GUIDANCE)
                    compEdit.setText(DEFAULT_COMPREHENSIVE_GUIDANCE)
                    humorEdit.setText(DEFAULT_HUMOR_GUIDANCE)
                    save {
                        it.copy(
                            briefGuidance = DEFAULT_BRIEF_GUIDANCE,
                            comprehensiveGuidance = DEFAULT_COMPREHENSIVE_GUIDANCE,
                            humorGuidance = DEFAULT_HUMOR_GUIDANCE,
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
                "例如：我在布达佩斯工作生活，对客户用匈语敬称 Ön；或：尽量避免过多表情符号。",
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
