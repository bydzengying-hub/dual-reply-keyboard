package com.jev.simple.core

import org.json.JSONArray
import org.json.JSONObject

// MARK: - 生成层：OpenAI / Anthropic 兼容客户端

class JevDraft(private val cfg: JevConfig) {

    val isConfigured: Boolean
        get() {
            val g = cfg.generation
            return g.key.isNotEmpty() && g.base.isNotEmpty() && g.model.isNotEmpty()
        }

    suspend fun generateDualReply(
        incomingMessage: String,
        userDraftHint: String?,
        style: ReplyStyle,
        intent: ReplyIntent,
        language: ReplyLanguage,
    ): DualDraft {
        val prompt = buildDualReplyPrompt(
            incomingMessage = incomingMessage,
            userDraftHint = userDraftHint,
            style = style,
            intent = intent,
            language = language,
            cfg = cfg,
        )
        val raw = call(prompt)
        return DualReplyParser.parseDualDraft(raw)
    }

    suspend fun polishUserDraft(
        userDraft: String,
        style: ReplyStyle,
        language: ReplyLanguage,
    ): DualDraft {
        val prompt = buildPolishDraftPrompt(
            userDraft = userDraft,
            style = style,
            language = language,
            cfg = cfg,
        )
        val raw = call(prompt)
        return DualReplyParser.parseDualDraft(raw)
    }

    suspend fun refineSingleDraft(
        originalIncoming: String?,
        currentDraft: String,
        action: RefineAction,
    ): RefinedDraft {
        val prompt = buildRefinePrompt(
            originalIncoming = originalIncoming,
            currentDraft = currentDraft,
            action = action,
            cfg = cfg,
        )
        val raw = call(prompt)
        return DualReplyParser.parseRefinedDraft(raw)
    }

    suspend fun call(prompt: String): String {
        val g = cfg.generation
        if (g.key.isEmpty()) throw JevErrors.missingKey("请先在「模型」页填写 API Key")
        if (g.base.isEmpty()) throw JevErrors.config("接口地址不能为空")
        if (g.model.isEmpty()) throw JevErrors.config("模型名称不能为空")

        val url = chatURL(g.base, g.kind)
        val body: JSONObject
        val headers = HashMap<String, String>()

        when (g.kind) {
            APIKind.OPENAI -> {
                body = JSONObject().apply {
                    put("model", g.model)
                    put("messages", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    }))
                    put("max_tokens", MAX_TOKENS)
                    put("temperature", TEMPERATURE)
                    put("stream", false)
                }
                headers["Authorization"] = "Bearer ${g.key}"
            }

            APIKind.ANTHROPIC -> {
                body = JSONObject().apply {
                    put("model", g.model)
                    put("max_tokens", MAX_TOKENS)
                    put("temperature", TEMPERATURE)
                    put("messages", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    }))
                }
                headers["x-api-key"] = g.key
                headers["anthropic-version"] = "2023-06-01"
            }
        }

        // 额外字段（例如某些国产/兼容端点需显式关闭思考模式）。非法 JSON 直接忽略，避免阻断请求。
        val extra = g.extraJSON.trim()
        if (extra.isNotEmpty()) {
            runCatching { JSONObject(extra) }.getOrNull()?.let { obj ->
                for (k in obj.keys()) body.put(k, obj.opt(k))
            }
        }

        val data = JevHTTP.postJSON(body, url = url, headers = headers, budget = 40.0, stage = "生成回复")
        return extractText(data, g.kind, g.model)
    }

    companion object {
        private const val TEMPERATURE = 0.7
        private const val MAX_TOKENS = 1500

        private val VERSION_SEG = Regex("^v\\d+$")

        fun chatURL(rawBase: String, kind: APIKind): String {
            val b = rawBase.trim().replace(Regex("/+$"), "")
            val last = b.split("/").lastOrNull()?.lowercase() ?: return b
            return when (kind) {
                APIKind.OPENAI -> if (last == "completions") b else "${b}/chat/completions"
                APIKind.ANTHROPIC -> when {
                    last == "messages" -> b
                    VERSION_SEG.matches(last) -> "${b}/messages"
                    else -> "${b}/v1/messages"
                }
            }
        }

        /** 两种响应形状的正文抽取 + 思考型模型占满额度检测。 */
        fun extractText(data: JSONObject, kind: APIKind, model: String): String = when (kind) {
            APIKind.OPENAI -> {
                val choices = data.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")
                val text = msg?.optString("content", "").orEmpty()
                if (text.isNotBlank()) {
                    text
                } else {
                    val reasoning = when {
                        msg?.has("reasoning_content") == true -> msg.optString("reasoning_content")
                        msg?.has("reasoning") == true -> msg.optString("reasoning")
                        else -> ""
                    }
                    if (reasoning.isNotEmpty()) {
                        throw JevErrors.thinkingOnly(
                            "「${model}」是思考型模型，推理过程耗尽了输出额度；" +
                                "请换用非思考模型（如 gpt-4o-mini、deepseek-chat、gemini-2.5-flash）"
                        )
                    }
                    throw JevErrors.emptyReply()
                }
            }

            APIKind.ANTHROPIC -> {
                val content = data.optJSONArray("content") ?: throw JevErrors.emptyReply()
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val t = content.optJSONObject(i)?.optString("text") ?: continue
                    sb.append(t)
                }
                if (sb.isEmpty()) throw JevErrors.emptyReply()
                sb.toString()
            }
        }
    }
}
