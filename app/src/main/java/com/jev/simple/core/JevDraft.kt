package com.jev.simple.core

import org.json.JSONArray
import org.json.JSONObject

// MARK: - 生成层：OpenAI / Anthropic 兼容客户端（支持 SSE 流式与 Gemini 思考优化）

class JevDraft(private val cfg: JevConfig) {

    val isConfigured: Boolean
        get() {
            val g = cfg.generation
            return g.key.isNotEmpty() && g.base.isNotEmpty() && g.model.isNotEmpty()
        }

    suspend fun streamDualReply(
        incomingMessage: String,
        userDraftHint: String?,
        style: ReplyStyle,
        intent: ReplyIntent,
        language: ReplyLanguage,
        onDelta: suspend (String) -> Unit,
    ): String {
        val prompt = buildStreamDualReplyPrompt(
            incomingMessage = incomingMessage,
            userDraftHint = userDraftHint,
            style = style,
            intent = intent,
            language = language,
            cfg = cfg,
        )
        val maxTokens = if (cfg.enableHumorReply) STREAM_MAX_TOKENS_WITH_HUMOR else STREAM_MAX_TOKENS
        return callStream(prompt, maxTokens = maxTokens, onDelta = onDelta)
    }

    suspend fun streamPolishDraft(
        userDraft: String,
        style: ReplyStyle,
        language: ReplyLanguage,
        userHint: String? = null,
        onDelta: suspend (String) -> Unit,
    ): String {
        val prompt = buildStreamPolishPrompt(
            userDraft = userDraft,
            style = style,
            language = language,
            cfg = cfg,
            userDraftHint = userHint,
        )
        val maxTokens = if (cfg.enableHumorReply) STREAM_MAX_TOKENS_WITH_HUMOR else STREAM_MAX_TOKENS
        return callStream(prompt, maxTokens = maxTokens, onDelta = onDelta)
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
        val maxTokens = if (cfg.enableHumorReply) MAX_TOKENS_WITH_HUMOR else MAX_TOKENS
        val raw = call(prompt, maxTokens = maxTokens)
        return DualReplyParser.parseDualDraft(raw)
    }

    suspend fun polishUserDraft(
        userDraft: String,
        style: ReplyStyle,
        language: ReplyLanguage,
        userHint: String? = null,
    ): DualDraft {
        val prompt = buildPolishDraftPrompt(
            userDraft = userDraft,
            style = style,
            language = language,
            cfg = cfg,
            userDraftHint = userHint,
        )
        val maxTokens = if (cfg.enableHumorReply) MAX_TOKENS_WITH_HUMOR else MAX_TOKENS
        val raw = call(prompt, maxTokens = maxTokens)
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
        val raw = call(prompt, maxTokens = REFINE_MAX_TOKENS)
        return DualReplyParser.parseRefinedDraft(raw)
    }

    suspend fun translateToZh(text: String): String {
        val prompt = buildTranslateToZhPrompt(text)
        val raw = call(prompt, maxTokens = TRANSLATE_MAX_TOKENS)
        return DualReplyParser.cleanSingleText(raw)
    }

    suspend fun call(prompt: String, maxTokens: Int = MAX_TOKENS): String {
        val g = validatedCredentials()
        val (url, body, headers) = buildRequest(g, prompt, maxTokens, stream = false)
        val data = JevHTTP.postJSON(body, url = url, headers = headers, budget = 40.0, stage = "生成回复")
        return extractText(data, g.kind, g.model)
    }

    suspend fun callStream(
        prompt: String,
        maxTokens: Int = STREAM_MAX_TOKENS,
        onDelta: suspend (String) -> Unit,
    ): String {
        val g = validatedCredentials()
        val (url, body, headers) = buildRequest(g, prompt, maxTokens, stream = true)
        val sb = StringBuilder()
        var sawReasoning = false

        JevHTTP.postStream(
            body = body,
            url = url,
            headers = headers,
            budget = 40.0,
            stage = "流式生成",
            onEvent = { event ->
                val (delta, hasReasoning) = extractStreamDelta(event, g.kind)
                if (hasReasoning) sawReasoning = true
                if (delta.isNotEmpty()) {
                    sb.append(delta)
                    onDelta(sb.toString())
                }
            },
            onFullJson = { json ->
                val text = extractText(json, g.kind, g.model)
                sb.clear()
                sb.append(text)
                onDelta(text)
            },
        )

        val result = sb.toString()
        if (result.isBlank()) {
            if (sawReasoning) {
                throw JevErrors.thinkingOnly(
                    "「${g.model}」推理过程占满了输出额度，正文为空；" +
                        "建议改用 gemini-3.5-flash-lite 或关闭思考"
                )
            }
            throw JevErrors.emptyReply()
        }
        return result
    }

    private fun validatedCredentials(): GenCredentials {
        val g = cfg.generation
        if (g.key.isEmpty()) throw JevErrors.missingKey("请先在「模型」页填写 API Key")
        if (g.base.isEmpty()) throw JevErrors.config("接口地址不能为空")
        if (g.model.isEmpty()) throw JevErrors.config("模型名称不能为空")
        return g
    }

    private fun buildRequest(
        g: GenCredentials,
        prompt: String,
        maxTokens: Int,
        stream: Boolean,
    ): Triple<String, JSONObject, HashMap<String, String>> {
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
                    put("max_tokens", maxTokens)
                    put("temperature", TEMPERATURE)
                    put("stream", stream)
                }
                headers["Authorization"] = "Bearer ${g.key}"
            }

            APIKind.ANTHROPIC -> {
                body = JSONObject().apply {
                    put("model", g.model)
                    put("max_tokens", maxTokens)
                    put("temperature", TEMPERATURE)
                    put("stream", stream)
                    put("messages", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("content", prompt)
                    }))
                }
                headers["x-api-key"] = g.key
                headers["anthropic-version"] = "2023-06-01"
            }
        }

        val extra = resolveExtraParams(g, cfg.fastMode)
        for (k in extra.keys()) {
            body.put(k, extra.opt(k))
        }

        return Triple(url, body, headers)
    }

    companion object {
        private const val TEMPERATURE = 0.7
        private const val MAX_TOKENS = 1500
        private const val MAX_TOKENS_WITH_HUMOR = 2100
        private const val STREAM_MAX_TOKENS = 750
        private const val STREAM_MAX_TOKENS_WITH_HUMOR = 1100
        private const val REFINE_MAX_TOKENS = 600
        private const val TRANSLATE_MAX_TOKENS = 420

        private val VERSION_SEG = Regex("^v\\d+$")
        private val THINKING_KEYS = setOf(
            "reasoning_effort",
            "thinking_budget",
            "thinking_config",
            "enable_thinking",
            "extra_body",
        )

        /**
         * 合并用户自定义额外字段，并在 fastMode 下自动为 Gemini 模型降低思考延迟。
         * 注意：gemini-3.*-flash-lite 原生默认即为更快的 minimal，不注入 low。
         */
        fun resolveExtraParams(g: GenCredentials, fastMode: Boolean): JSONObject {
            val out = JSONObject()
            val rawExtra = g.extraJSON.trim()
            if (rawExtra.isNotEmpty()) {
                runCatching { JSONObject(rawExtra) }.getOrNull()?.let { obj ->
                    for (k in obj.keys()) out.put(k, obj.opt(k))
                }
            }

            if (!fastMode || g.kind != APIKind.OPENAI) return out
            if (THINKING_KEYS.any { out.has(it) }) return out

            val m = g.model.lowercase()
            val b = g.base.lowercase()
            if (b.contains("googleapis.com") || m.startsWith("gemini-")) {
                when {
                    m.contains("gemini-2.5") && !m.contains("pro") -> {
                        out.put("reasoning_effort", "none")
                    }
                    m.contains("gemini-3") && !m.contains("flash-lite") -> {
                        out.put("reasoning_effort", "low")
                    }
                }
            }
            return out
        }

        fun extractStreamDelta(event: JSONObject, kind: APIKind): Pair<String, Boolean> = when (kind) {
            APIKind.OPENAI -> {
                val choice = event.optJSONArray("choices")?.optJSONObject(0)
                val delta = choice?.optJSONObject("delta")
                val content = delta?.optString("content", "").orEmpty().ifEmpty {
                    choice?.optJSONObject("message")?.optString("content", "").orEmpty()
                }
                val reasoning = delta?.optString("reasoning_content", "").orEmpty().ifEmpty {
                    delta?.optString("reasoning", "").orEmpty()
                }
                content to reasoning.isNotEmpty()
            }

            APIKind.ANTHROPIC -> {
                val type = event.optString("type", "")
                if (type == "content_block_delta") {
                    val delta = event.optJSONObject("delta")
                    val text = if (delta?.optString("type") == "text_delta" || delta?.has("text") == true) {
                        delta.optString("text", "")
                    } else {
                        ""
                    }
                    text to false
                } else {
                    "" to false
                }
            }
        }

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
                                "请换用 gemini-3.5-flash-lite、gpt-4o-mini 或 deepseek-chat"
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
