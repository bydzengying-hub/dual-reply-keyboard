package com.jev.simple.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.jev.simple.R
import com.jev.simple.core.DualReplyResult
import com.jev.simple.core.GenerationSource
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
import com.jev.simple.core.ReplyIntent
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 试一试页：验证 SSE 流式生成、按需查中文与文稿编辑。 */
object PlaygroundPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        val cfg = JevStore.loadConfig()
        var chosenStyle = cfg.defaultStyle
        var chosenIntent = ReplyIntent.AUTO
        var chosenLanguage = cfg.defaultLanguage

        val out = ArrayList<View>()

        out += Ui.label(ctx, "试一试", 20f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "粘贴一条中文、英文或匈牙利语消息，体验 SSE 流式秒出【简略版 → 全面版 → 幽默版】（可在「偏好」随时开关幽默版），支持按需「查中文 / 译对方」及下方编辑自写。",
            12f,
            R.color.text_secondary,
        )

        val input = Ui.edit(
            ctx,
            "粘贴或输入对方发来的消息…",
            "",
            multiline = true,
        ).apply { minLines = 3 }

        val hintInput = Ui.edit(
            ctx,
            "补充你的意图要点（可选，可用中文写，如：明天下午三点可以）",
            "",
        )

        // 三语一键示例按钮
        val cnSample = Ui.button(ctx, "中文微信", false, 12f).apply {
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6))
            setOnClickListener {
                input.setText("这周五下午能把下季度的方案初稿发我吗？下周一早上要和客户过一遍。")
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 1f)
        }
        val enSample = Ui.button(ctx, "英文 WA", false, 12f).apply {
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6))
            setOnClickListener {
                input.setText("Hey! Are you still free to catch up tomorrow afternoon around 3pm? We can also go over the updated timeline.")
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 1f)
        }
        val huSample = Ui.button(ctx, "匈语 Viber", false, 12f).apply {
            setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6), Ui.dp(ctx, 6))
            setOnClickListener {
                input.setText("Szia! Holnap délután 3 körül ráérsz egy rövid hívásra? Jó lenne átbeszélni a részleteket.")
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 1f)
        }
        out += LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cnSample)
            addView(Ui.space(ctx, 6, horizontal = true))
            addView(enSample)
            addView(Ui.space(ctx, 6, horizontal = true))
            addView(huSample)
        }
        out += input
        out += hintInput

        // 意图 / 风格 / 语言选择条
        out += chipRow(ctx, "意图", ReplyIntent.entries, chosenIntent, { it.label }) { chosenIntent = it }
        out += chipRow(ctx, "语气", ReplyStyle.entries, chosenStyle, { it.shortLabel }) { chosenStyle = it }
        out += chipRow(ctx, "语言", ReplyLanguage.entries, chosenLanguage, { it.shortLabel }) { chosenLanguage = it }

        val status = Ui.label(ctx, "", 12f, R.color.text_secondary)
        val resultHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // 底部文稿编辑与自写区
        val editorInput = Ui.edit(
            ctx,
            "点选上方任意一版「加载到下方编辑」，或直接在这里自己编写回复…",
            "",
            multiline = true,
        ).apply { minLines = 4 }
        val editorStatus = Ui.label(ctx, "", 11f, R.color.text_secondary)

        fun generateButtonLabel(enableHumor: Boolean): String =
            if (enableHumor) "生成 3 版回复（简略 + 全面 + 幽默）" else "生成 2 版回复（简略 + 全面）"

        val runBtn = Ui.button(ctx, generateButtonLabel(cfg.enableHumorReply), primary = true, sizeSp = 15f).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 46))
        }

        val holder = ResultViewHolder(activity, ctx, resultHost, editorInput, status)

        runBtn.setOnClickListener {
            val msg = input.text.toString().trim()
            if (msg.isEmpty()) {
                status.text = "请先在上方输入或粘贴对方消息"
                return@setOnClickListener
            }
            runBtn.isEnabled = false
            runBtn.text = "正在生成…"
            status.text = "正在连接并流式生成…"

            val latestCfg = JevStore.loadConfig()
            val pipeline = JevPipeline(latestCfg)
            if (!latestCfg.showChinesePreview) {
                holder.render(
                    DualReplyResult(
                        source = GenerationSource.CLIPBOARD,
                        sourceText = msg,
                        streaming = true,
                        humorEnabled = latestCfg.enableHumorReply,
                    ),
                )
            } else {
                resultHost.removeAllViews()
                holder.reset()
            }

            activity.lifecycleScope.launch {
                val res = pipeline.generateFromClipboard(
                    incomingMessage = msg,
                    userHint = hintInput.text.toString(),
                    style = chosenStyle,
                    intent = chosenIntent,
                    language = chosenLanguage,
                    onUpdate = { partial ->
                        withContext(Dispatchers.Main) {
                            holder.render(partial)
                            status.text = when {
                                partial.humorEnabled && partial.comprehensiveReady ->
                                    "📄 全面版已出 · 😄 幽默版流式补齐中 (%.1fs)".format(partial.elapsedSec)
                                partial.briefReady ->
                                    "⚡ 简略版已出 · 全面版流式补齐中 (%.1fs)".format(partial.elapsedSec)
                                else ->
                                    "正在流式生成简略版 (%.1fs)…".format(partial.elapsedSec)
                            }
                        }
                    },
                )
                holder.render(res)
                status.text = if (res.fatalError != null) "生成失败" else "完成 · 总耗时 %.1f 秒".format(res.elapsedSec)
                runBtn.isEnabled = true
                runBtn.text = generateButtonLabel(JevStore.loadConfig().enableHumorReply)
            }
        }
        out += runBtn
        out += status
        out += resultHost

        // 持久可见的编辑与自写区
        val editorCard = Ui.card(ctx)
        editorCard.addView(Ui.label(ctx, "文稿编辑 / 自写区", 14f, R.color.text_primary, bold = true))
        editorCard.addView(Ui.space(ctx, 6))
        editorCard.addView(editorInput)
        editorCard.addView(Ui.space(ctx, 8))

        val copyEditorBtn = Ui.button(ctx, "复制编辑内容", true, 13f).apply {
            setOnClickListener {
                val text = editorInput.text.toString().trim()
                if (text.isEmpty()) {
                    editorStatus.text = "编辑区为空"
                } else {
                    copyToClipboard(ctx, text)
                    editorStatus.text = "✅ 已复制到剪贴板，可直接去聊天软件粘贴发送"
                    editorStatus.setTextColor(Ui.color(ctx, R.color.risk_low))
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 1f)
        }
        val clearEditorBtn = Ui.button(ctx, "清空", false, 13f).apply {
            setOnClickListener {
                editorInput.setText("")
                editorStatus.text = ""
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 38), 0.5f)
        }
        editorCard.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(copyEditorBtn)
            addView(Ui.space(ctx, 8, horizontal = true))
            addView(clearEditorBtn)
        })
        editorCard.addView(Ui.space(ctx, 4))
        editorCard.addView(editorStatus)
        out += editorCard

        return Ui.page(ctx, out)
    }

    private enum class DraftSlot(val badgeText: String, val badgeColorRes: Int) {
        BRIEF("⚡ 简略版", R.color.brief_badge),
        COMPREHENSIVE("📄 全面版", R.color.full_badge),
        HUMOR("😄 幽默版", R.color.humor_badge),
    }

    private class CardViews(
        val card: LinearLayout,
        val body: TextView,
        val count: TextView,
        val zh: TextView,
        val loadBtn: TextView,
        val copyBtn: TextView,
        val transBtn: TextView,
    )

    private class ResultViewHolder(
        private val activity: MainActivity,
        private val ctx: Context,
        private val host: LinearLayout,
        private val editorInput: EditText,
        private val statusLabel: TextView,
    ) {
        private var built = false
        private var currentRes: DualReplyResult? = null
        private var incomingZhView: TextView? = null
        private var translateIncomingBtn: TextView? = null
        private var briefViews: CardViews? = null
        private var compViews: CardViews? = null
        private var humorViews: CardViews? = null

        fun reset() {
            built = false
            currentRes = null
        }

        fun render(res: DualReplyResult) {
            currentRes = res
            val fatal = res.fatalError
            if (fatal != null) {
                built = false
                host.removeAllViews()
                val card = Ui.card(ctx)
                card.addView(Ui.label(ctx, "出错了", 15f, R.color.risk_max, bold = true))
                card.addView(Ui.space(ctx, 6))
                card.addView(Ui.label(ctx, fatal, 13f, R.color.text_primary))
                host.addView(card)
                return
            }

            if (!built) {
                buildCards()
                built = true
            }
            updateInPlace(res)
        }

        private fun textOf(slot: DraftSlot, res: DualReplyResult?): String = when (slot) {
            DraftSlot.BRIEF -> res?.brief.orEmpty()
            DraftSlot.COMPREHENSIVE -> res?.comprehensive.orEmpty()
            DraftSlot.HUMOR -> res?.humor.orEmpty()
        }

        private fun buildCards() {
            host.removeAllViews()
            val children = ArrayList<View>()

            val srcCard = Ui.card(ctx)
            val srcHeader = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    Ui.label(ctx, "对方消息中文大意（按需翻译）", 12f, R.color.text_secondary),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
            }
            val transSrcBtn = Ui.button(ctx, "译对方", false, 11f).apply {
                setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 3), Ui.dp(ctx, 8), Ui.dp(ctx, 3))
                setOnClickListener {
                    val src = currentRes?.sourceText.orEmpty()
                    if (src.isBlank()) return@setOnClickListener
                    incomingZhView?.apply {
                        text = "正在翻译…"
                        visibility = View.VISIBLE
                    }
                    activity.lifecycleScope.launch {
                        val tr = JevPipeline(JevStore.loadConfig()).translateToZh(src)
                        incomingZhView?.apply {
                            text = if (tr.error != null) "翻译失败：${tr.error}" else "对方大意：${tr.text}"
                            visibility = View.VISIBLE
                        }
                    }
                }
            }
            translateIncomingBtn = transSrcBtn
            srcHeader.addView(transSrcBtn)
            srcCard.addView(srcHeader)

            val inZh = Ui.label(ctx, "", 12f, R.color.text_primary).apply { visibility = View.GONE }
            incomingZhView = inZh
            srcCard.addView(Ui.space(ctx, 4))
            srcCard.addView(inZh)
            children += srcCard

            briefViews = buildDraftCard(DraftSlot.BRIEF).also { children += it.card }
            compViews = buildDraftCard(DraftSlot.COMPREHENSIVE).also { children += it.card }
            humorViews = buildDraftCard(DraftSlot.HUMOR).also { children += it.card }
            host.addView(Ui.stack(ctx, vertical = true, spacingDp = 8, children = children))
        }

        private fun buildDraftCard(slot: DraftSlot): CardViews {
            val badgeText = slot.badgeText
            val badgeColorRes = slot.badgeColorRes

            val card = Ui.card(ctx)
            val countView = Ui.label(ctx, "", 11f, R.color.text_secondary)
            val zhView = Ui.label(ctx, "", 12f, R.color.text_secondary).apply { visibility = View.GONE }
            val transBtn = Ui.button(ctx, "查中文", false, 11f).apply {
                setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 3), Ui.dp(ctx, 8), Ui.dp(ctx, 3))
                setOnClickListener {
                    val bodyText = textOf(slot, currentRes).trim()
                    if (bodyText.isEmpty()) return@setOnClickListener
                    zhView.apply {
                        text = "正在翻译中文对照…"
                        visibility = View.VISIBLE
                    }
                    activity.lifecycleScope.launch {
                        val tr = JevPipeline(JevStore.loadConfig()).translateToZh(bodyText)
                        zhView.apply {
                            text = if (tr.error != null) "翻译失败：${tr.error}" else "中文对照：${tr.text}"
                            visibility = View.VISIBLE
                        }
                    }
                }
            }

            card.addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(Ui.badge(ctx, badgeText, Ui.color(ctx, badgeColorRes), 12f))
                    addView(Ui.space(ctx, 8, horizontal = true))
                    addView(countView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(transBtn)
                },
            )
            card.addView(Ui.space(ctx, 6))
            val bodyView = Ui.label(ctx, "", 14f, R.color.text_primary)
            card.addView(bodyView)
            card.addView(Ui.space(ctx, 4))
            card.addView(zhView)
            card.addView(Ui.space(ctx, 8))

            val loadBtn = Ui.button(ctx, "加载到下方编辑", true, 12f).apply {
                setOnClickListener {
                    val text = textOf(slot, currentRes).trim()
                    if (text.isEmpty()) return@setOnClickListener
                    editorInput.setText(text)
                    editorInput.setSelection(text.length)
                    statusLabel.text = "已将「$badgeText」纯净正文加载到下方编辑区"
                }
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 1.1f)
            }
            val copyBtn = Ui.button(ctx, "复制这版", false, 12f).apply {
                setOnClickListener {
                    val text = textOf(slot, currentRes).trim()
                    if (text.isEmpty()) return@setOnClickListener
                    copyToClipboard(ctx, text)
                    statusLabel.text = "✅ 已复制「$badgeText」纯净正文"
                }
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 0.9f)
            }
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(loadBtn)
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(copyBtn)
            })

            return CardViews(
                card = card,
                body = bodyView,
                count = countView,
                zh = zhView,
                loadBtn = loadBtn,
                copyBtn = copyBtn,
                transBtn = transBtn,
            )
        }

        private fun updateInPlace(res: DualReplyResult) {
            if (res.incomingZh.isNotBlank()) {
                incomingZhView?.apply {
                    text = "对方大意：${res.incomingZh}"
                    visibility = View.VISIBLE
                }
            }

            val hasBrief = res.brief.isNotBlank()
            briefViews?.let { v ->
                v.body.text = if (hasBrief) res.brief else "正在流式生成简略版…"
                v.count.text = if (hasBrief) "${res.brief.length} 字" else "生成中"
                if (res.briefZh.isNotBlank()) {
                    v.zh.text = "中文对照：${res.briefZh}"
                    v.zh.visibility = View.VISIBLE
                } else {
                    v.zh.visibility = View.GONE
                }
                v.loadBtn.isEnabled = hasBrief
                v.copyBtn.isEnabled = hasBrief
                v.transBtn.isEnabled = hasBrief
            }

            val hasComp = res.comprehensive.isNotBlank()
            compViews?.let { v ->
                v.body.text = when {
                    hasComp -> res.comprehensive
                    res.streaming && hasBrief -> "简略版已出，全面版正在流式生成…"
                    res.streaming -> "等待简略版完成后继续生成…"
                    else -> "（未返回全面版）"
                }
                v.count.text = if (hasComp) "${res.comprehensive.length} 字" else if (res.streaming) "排队中" else "0 字"
                if (res.comprehensiveZh.isNotBlank()) {
                    v.zh.text = "中文对照：${res.comprehensiveZh}"
                    v.zh.visibility = View.VISIBLE
                } else {
                    v.zh.visibility = View.GONE
                }
                v.loadBtn.isEnabled = hasComp
                v.copyBtn.isEnabled = hasComp
                v.transBtn.isEnabled = hasComp && (!res.streaming || res.comprehensiveReady)
            }

            humorViews?.let { v ->
                v.card.visibility = if (res.humorEnabled) View.VISIBLE else View.GONE
                if (res.humorEnabled) {
                    val hasHumor = res.humor.isNotBlank()
                    v.body.text = when {
                        hasHumor -> res.humor
                        res.streaming && hasComp -> "全面版已出，幽默版正在流式生成…"
                        res.streaming && hasBrief -> "简略版已出，紧随全面版生成幽默版…"
                        res.streaming -> "等待前两版完成后生成幽默版…"
                        else -> "（未返回幽默版）"
                    }
                    v.count.text = if (hasHumor) "${res.humor.length} 字" else if (res.streaming) "排队中" else "0 字"
                    if (res.humorZh.isNotBlank()) {
                        v.zh.text = "中文对照：${res.humorZh}"
                        v.zh.visibility = View.VISIBLE
                    } else {
                        v.zh.visibility = View.GONE
                    }
                    v.loadBtn.isEnabled = hasHumor
                    v.copyBtn.isEnabled = hasHumor
                    v.transBtn.isEnabled = hasHumor && !res.streaming
                }
            }

            translateIncomingBtn?.isEnabled = res.sourceText.isNotBlank()
        }
    }

    private fun <T> chipRow(
        ctx: Context,
        title: String,
        items: List<T>,
        initial: T,
        labelOf: (T) -> String,
        onSelect: (T) -> Unit,
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(Ui.label(ctx, "$title：", 12f, R.color.text_secondary))
        val buttons = ArrayList<Pair<T, TextView>>()
        items.forEachIndexed { idx, item ->
            if (idx > 0) row.addView(Ui.space(ctx, 6, horizontal = true))
            val btn = Ui.button(ctx, labelOf(item), primary = item == initial, sizeSp = 12f).apply {
                setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 5), Ui.dp(ctx, 10), Ui.dp(ctx, 5))
                setOnClickListener {
                    onSelect(item)
                    buttons.forEach { (itItem, view) -> Ui.styleButton(ctx, view, itItem == item) }
                }
            }
            buttons += item to btn
            row.addView(btn)
        }
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun copyToClipboard(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("reply", text))
    }
}
