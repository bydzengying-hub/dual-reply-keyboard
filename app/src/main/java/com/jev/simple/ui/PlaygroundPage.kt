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
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
import com.jev.simple.core.ReplyIntent
import com.jev.simple.core.ReplyLanguage
import com.jev.simple.core.ReplyStyle
import kotlinx.coroutines.launch

/** 试一试页：验证中/英/匈三语双版生成、中文对照核对与文稿编辑。 */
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
            "粘贴一条中文、英文或匈牙利语消息，体验生成【简略版 + 全面版】（外语附中文对照）并可在下方修改或自写。",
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

        val runBtn = Ui.button(ctx, "生成 2 版回复（简略 + 全面）", primary = true, sizeSp = 15f).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 46))
        }
        runBtn.setOnClickListener {
            val msg = input.text.toString().trim()
            if (msg.isEmpty()) {
                status.text = "请先在上方输入或粘贴对方消息"
                return@setOnClickListener
            }
            runBtn.isEnabled = false
            runBtn.text = "正在生成…"
            status.text = "正在生成简略版与全面版…"
            resultHost.removeAllViews()

            val latestCfg = JevStore.loadConfig()
            val pipeline = JevPipeline(latestCfg)
            activity.lifecycleScope.launch {
                val res = pipeline.generateFromClipboard(
                    incomingMessage = msg,
                    userHint = hintInput.text.toString(),
                    style = chosenStyle,
                    intent = chosenIntent,
                    language = chosenLanguage,
                )
                renderResult(ctx, resultHost, res, latestCfg.showChinesePreview, editorInput, status)
                status.text = if (res.fatalError != null) "生成失败" else "完成 · 用时 %.1f 秒".format(res.elapsedSec)
                runBtn.isEnabled = true
                runBtn.text = "生成 2 版回复（简略 + 全面）"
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

    private fun renderResult(
        ctx: Context,
        host: LinearLayout,
        res: DualReplyResult,
        showPreview: Boolean,
        editorInput: EditText,
        statusLabel: TextView,
    ) {
        host.removeAllViews()
        val children = ArrayList<View>()

        val fatal = res.fatalError
        if (fatal != null) {
            val card = Ui.card(ctx)
            card.addView(Ui.label(ctx, "出错了", 15f, R.color.risk_max, bold = true))
            card.addView(Ui.space(ctx, 6))
            card.addView(Ui.label(ctx, fatal, 13f, R.color.text_primary))
            children += card
            host.addView(Ui.stack(ctx, vertical = true, spacingDp = 8, children = children))
            return
        }

        if (showPreview && res.incomingZh.isNotBlank()) {
            val summaryCard = Ui.card(ctx)
            summaryCard.addView(Ui.label(ctx, "对方大意：${res.incomingZh}", 12f, R.color.text_secondary))
            children += summaryCard
        }

        children += draftCard(
            ctx = ctx,
            badgeText = "⚡ 简略版",
            badgeColorRes = R.color.brief_badge,
            text = res.brief,
            zhPreview = if (showPreview) res.briefZh else "",
            editorInput = editorInput,
            statusLabel = statusLabel,
        )
        children += draftCard(
            ctx = ctx,
            badgeText = "📄 全面版",
            badgeColorRes = R.color.full_badge,
            text = res.comprehensive,
            zhPreview = if (showPreview) res.comprehensiveZh else "",
            editorInput = editorInput,
            statusLabel = statusLabel,
        )
        host.addView(Ui.stack(ctx, vertical = true, spacingDp = 8, children = children))
    }

    private fun draftCard(
        ctx: Context,
        badgeText: String,
        @androidx.annotation.ColorRes badgeColorRes: Int,
        text: String,
        zhPreview: String,
        editorInput: EditText,
        statusLabel: TextView,
    ): LinearLayout {
        val card = Ui.card(ctx)
        card.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Ui.badge(ctx, badgeText, Ui.color(ctx, badgeColorRes), 12f))
                addView(Ui.space(ctx, 8, horizontal = true))
                addView(Ui.label(ctx, "${text.length} 字", 11f, R.color.text_secondary))
            },
        )
        card.addView(Ui.space(ctx, 6))
        card.addView(Ui.label(ctx, text, 14f, R.color.text_primary))
        if (zhPreview.isNotBlank()) {
            card.addView(Ui.space(ctx, 4))
            card.addView(Ui.label(ctx, "中文对照：$zhPreview", 12f, R.color.text_secondary))
        }
        card.addView(Ui.space(ctx, 8))

        val loadBtn = Ui.button(ctx, "加载到下方编辑", true, 12f).apply {
            setOnClickListener {
                editorInput.setText(text)
                editorInput.setSelection(text.length)
                statusLabel.text = "已将「$badgeText」纯净正文加载到下方编辑区"
            }
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(ctx, 36), 1.1f)
        }
        val copyBtn = Ui.button(ctx, "复制这版", false, 12f).apply {
            setOnClickListener {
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
        return card
    }

    private fun copyToClipboard(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("reply", text))
    }
}
