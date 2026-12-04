package com.jev.simple.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import com.jev.simple.R
import com.jev.simple.core.JevPipeline
import com.jev.simple.core.JevStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 开始页：键盘启用状态、中/英/匈三语三大场景用法、隐私边界。 */
object SetupPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        val out = ArrayList<View>()

        out += Ui.label(ctx, "双版回信键盘", 22f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "支持中文 / 英文 / 匈牙利语（Magyar）三语回复与互译，适用于 WhatsApp、Viber、微信、短信（Messages）等所有聊天应用。\n" +
                "根据对方消息一键生成【简略版 + 全面版】2 份回复文稿，外语回复附带中文对照核对，填入聊天框只插入纯净外语正文。",
            13f,
            R.color.text_secondary,
        )

        // 状态卡
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val installed = imm.enabledInputMethodList.any { it.packageName == ctx.packageName }
        val configured = JevPipeline(JevStore.loadConfig()).isConfigured
        val status = JevStore.loadImeStatus()
        val lastSeen = status?.let {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it.lastSeen))
        } ?: "尚未在聊天中切出过本键盘"

        val card = Ui.card(ctx)
        card.addView(Ui.label(ctx, "插件状态", 14f, R.color.text_primary, bold = true))
        card.addView(Ui.space(ctx, 6))
        card.addView(
            Ui.label(
                ctx,
                if (installed) "✅ 已在系统输入法中启用「双版回信键盘」" else "⚠️ 尚未在系统设置中启用「双版回信键盘」",
                13f,
                if (installed) R.color.risk_low else R.color.warn,
            ),
        )
        card.addView(Ui.space(ctx, 4))
        card.addView(
            Ui.label(
                ctx,
                if (configured) "✅ 模型接口已配置（${JevStore.loadConfig().genModel}）" else "⚠️ 尚未填写 API Key（请到「模型」页配置）",
                13f,
                if (configured) R.color.risk_low else R.color.warn,
            ),
        )
        card.addView(Ui.space(ctx, 4))
        card.addView(Ui.label(ctx, "最近使用：$lastSeen", 12f, R.color.text_secondary))
        out += card

        val enableBtn = Ui.button(ctx, "打开系统输入法设置", primary = true, sizeSp = 14f).apply {
            setOnClickListener {
                runCatching { activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 46))
        }
        val pickBtn = Ui.button(ctx, "切换到双版回信键盘", primary = false, sizeSp = 14f).apply {
            setOnClickListener { imm.showInputMethodPicker() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 46))
        }
        out += enableBtn
        out += pickBtn

        val steps = Ui.card(ctx)
        steps.addView(Ui.label(ctx, "在聊天软件中使用（中 / 英 / 匈三语）", 14f, R.color.text_primary, bold = true))
        steps.addView(Ui.space(ctx, 6))
        steps.addView(
            Ui.label(
                ctx,
                "准备工作：点击上方「打开系统输入法设置」开启「双版回信键盘」，并在「模型」页填入你的 API Key。\n\n" +
                    "① 直接选用【简略版 / 全面版】（外语带中文对照）：\n" +
                    "在 WhatsApp、Viber、微信或短信中长按对方消息 →「复制」→ 切到本键盘并选语言（同对方 / 中文 / EN / HU）→ 点「生成 2 版回复」→ 对照中文译文核对后点「仅填入」或「填入并编辑」（填入时仅插纯净回复正文）。\n\n" +
                    "② 在文稿基础上修改：\n" +
                    "点「填入并编辑」会自动切回常用打字键盘继续修改；或点「AI 微调」一键改得更委婉、更正式、更简短/详细，或直接「译中文 / 译英文 / 译匈语」。\n\n" +
                    "③ 中文草稿直出外语 / 润色：\n" +
                    "用常规键盘打几字中文大意（如“明天下午三点可以”），切回本面板选 EN 或 HU 点「润色我写的内容」即可得到地道外语的简略版与全面版。",
                13f,
                R.color.text_primary,
            ),
        )
        out += steps

        val privacy = Ui.card(ctx)
        privacy.addView(Ui.label(ctx, "隐私与安全边界", 14f, R.color.text_primary, bold = true))
        privacy.addView(Ui.space(ctx, 6))
        privacy.addView(
            Ui.label(
                ctx,
                "· 无自建中转服务器：仅在你主动点击生成/润色/微调时，通过加密 HTTPS 直连你自己在「模型」页配置的模型接口\n" +
                    "· API Key 与配置仅存储在手机本地 App 私有空间，主应用与输入法共享\n" +
                    "· 零敏感权限：不申请无障碍、不申请录屏、不读取通讯录与聊天数据库，永不监听日常打字\n" +
                    "· 发送永远由你手动点击确认，插件绝不会擅自发出任何消息",
                12f,
                R.color.text_secondary,
            ),
        )
        out += privacy

        return Ui.page(ctx, out)
    }
}
