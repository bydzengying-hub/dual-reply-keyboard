package com.jev.simple.core

import org.json.JSONObject

/**
 * 跨输入法切换周期持久化的「意图要点 + 生成上下文」会话快照。
 *
 * 解决 Android 在切去系统常规拼音/外语键盘期间销毁 [com.jev.simple.ime.JevImeService] 实例、
 * 导致切回后内存中的要点文字与生成触发状态丢失的问题。
 */
data class PendingHintSession(
    val hint: String = "",
    val sourceAction: String = ACTION_CLIPBOARD,
    val sourceText: String = "",
    val intentId: String = ReplyIntent.AUTO.id,
    val styleId: String? = null,
    val languageId: String? = null,
    val pendingGenerate: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("hint", hint)
        put("sourceAction", sourceAction)
        put("sourceText", sourceText)
        put("intentId", intentId)
        if (!styleId.isNullOrBlank()) put("styleId", styleId)
        if (!languageId.isNullOrBlank()) put("languageId", languageId)
        put("pendingGenerate", pendingGenerate)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        const val ACTION_CLIPBOARD = "clipboard"
        const val ACTION_POLISH = "polish"

        fun fromJson(o: JSONObject): PendingHintSession {
            val rawAction = o.optString("sourceAction", ACTION_CLIPBOARD)
            val action = if (rawAction == ACTION_POLISH) ACTION_POLISH else ACTION_CLIPBOARD
            val style = if (o.has("styleId") && !o.isNull("styleId")) {
                o.optString("styleId", "").ifBlank { null }
            } else {
                null
            }
            val lang = if (o.has("languageId") && !o.isNull("languageId")) {
                o.optString("languageId", "").ifBlank { null }
            } else {
                null
            }
            return PendingHintSession(
                hint = o.optString("hint", "").trim(),
                sourceAction = action,
                sourceText = o.optString("sourceText", ""),
                intentId = o.optString("intentId", ReplyIntent.AUTO.id).ifBlank { ReplyIntent.AUTO.id },
                styleId = style,
                languageId = lang,
                pendingGenerate = o.optBoolean("pendingGenerate", false),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
        }
    }
}

/**
 * 纯 Kotlin 维护「意图要点输入框」的状态与对方消息绑定生命周期：
 *   - 同一条对方消息下修改语气 / 语言 / 意图或点击「换一版」时，保留当前输入的要点；
 *   - 当剪贴板出现新的对方消息（且当前要点曾绑定到旧消息）时，自动清空旧要点；
 *   - 在尚未复制对方消息前预先输入的要点（boundClipboard 为空串），遇到首次复制来的消息时不误清，
 *     同时可显式更新绑定关系；
 *   - 支持从持久化 [PendingHintSession] 无损恢复，切回同条对方消息时不误清；
 *   - 生成时优先使用用户显式填写的要点，否则回退读取聊天输入框里用户自写的草稿（排除上次插入的正文）。
 */
class IntentHintState {
    var hint: String = ""
        private set

    var boundClipboard: String? = null
        private set

    fun setHint(rawText: String, currentClipboard: String) {
        val cleaned = rawText.trim()
        hint = cleaned
        boundClipboard = if (cleaned.isNotEmpty()) currentClipboard.trim() else null
    }

    fun restoreFrom(session: PendingHintSession) {
        val cleaned = session.hint.trim()
        hint = cleaned
        boundClipboard = if (cleaned.isNotEmpty()) {
            if (session.sourceAction == PendingHintSession.ACTION_CLIPBOARD) {
                session.sourceText.trim()
            } else {
                ""
            }
        } else {
            null
        }
    }

    fun clear() {
        hint = ""
        boundClipboard = null
    }

    fun onClipboardObserved(clipboard: String): Boolean {
        val observed = clipboard.trim()
        val bound = boundClipboard
        if (observed.isNotEmpty() && !bound.isNullOrEmpty() && observed != bound) {
            clear()
            return true
        }
        return false
    }

    fun resolveEffectiveHint(chatFieldDraft: String?, lastInsertedText: String?): String? {
        val explicit = hint.trim()
        if (explicit.isNotEmpty()) return explicit

        val draft = chatFieldDraft?.trim().orEmpty()
        if (draft.isEmpty()) return null

        val last = lastInsertedText?.trim()
        if (last != null && draft == last) return null
        return draft
    }
}
