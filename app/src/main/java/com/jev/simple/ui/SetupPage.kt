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

/** 开始页：键盘启用状态、v1.2.0 极速流式三大场景用法、隐私边界。 */
object SetupPage {

    fun build(activity: MainActivity): View {
        val ctx: Context = activity
        val out = ArrayList<View>()

        out += Ui.label(ctx, "双版回信键盘", 22f, R.color.text_primary, bold = true)
        out += Ui.label(
            ctx,
            "支持中文 / 英文 / 匈牙利语（Magyar）三语实时流式回复，适用于 WhatsApp、Viber、微信、短信（Messages）等所有聊天应用。\n" +
                "切出键盘自动识别新复制的消息或草稿，流式先出【⚡ 简略版】、随后补齐【📄 全面版】与【😄 幽默版】（可在「偏好」中随时开关），需要核对外语时点「查中文」即可。",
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
        steps.addView(Ui.label(ctx, "极速流式使用方式（中 / 英 / 匈三语）", 14f, R.color.text_primary, bold = true))
        steps.addView(Ui.space(ctx, 6))
        steps.addView(
            Ui.label(
                ctx,
                "准备工作：开启上方系统输入法，并在「模型」页填入 API Key（使用 Gemini 推荐模型填 gemini-3.5-flash-lite）。\n\n" +
                    "① 复制即自动流式生成：\n" +
                    "在 WhatsApp、Viber、微信或短信里长按对方消息 →「复制」→ 切到本键盘即自动开始流式生成（无需再点按钮），约 1 秒内「⚡ 简略版」先弹出即可点选，下面继续补齐「📄 全面版」。\n\n" +
                    "② 按需「查中文」与结果页一键重生成：\n" +
                    "遇到英文或匈牙利语拿不准时，点卡片右上角「查中文」或顶部「译对方」即可看中文对照；结果页上方可直接切换意图（同意/婉拒/追问）与语言（同对方/中文/EN/HU）立刻重出。\n\n" +
                    "③ 修改文稿或自己写草稿润色：\n" +
                    "点「填入并编辑」自动把纯净正文填进输入框并切回你的常规打字键盘修改；或点「AI 微调」快捷改语气与中/英/匈互译；也可先自己打字再用「润色我写的内容」。",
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
                "· 无自建中转服务器：仅在你切出并触发生成/润色/翻译时，通过 HTTPS 直连你自己在「模型」页配置的模型接口\n" +
                    "· 密码框/敏感输入框绝不读取、绝不自动触发；日常打字键盘状态永不监听\n" +
                    "· 零敏感权限：不申请无障碍、不申请录屏、不读取通讯录与聊天数据库\n" +
                    "· 发送永远由你手动点击确认，插件绝不会擅自发出任何消息",
                12f,
                R.color.text_secondary,
            ),
        )
        out += privacy

        return Ui.page(ctx, out)
    }
}
