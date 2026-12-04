package com.jev.simple.core

/**
 * 纯 Kotlin 维护「意图要点输入框」的状态与对方消息绑定生命周期：
 *   - 同一条对方消息下修改语气 / 语言 / 意图或点击「换一版」时，保留当前输入的要点；
 *   - 当剪贴板出现新的对方消息（且当前要点曾绑定到旧消息）时，自动清空旧要点；
 *   - 在尚未复制对方消息前预先输入的要点（boundClipboard 为空串），遇到首次复制来的消息时不误清，
 *     同时可显式更新绑定关系；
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
