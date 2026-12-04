package com.jev.simple.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext
import kotlin.math.min
import kotlin.math.pow

class JevError(message: String) : Exception(message)

object JevErrors {
    fun config(m: String) = JevError("配置问题：${m}")
    fun missingKey(n: String) = JevError("缺少密钥：${n}")
    fun http(code: Int, m: String) = JevError("HTTP ${code}：${m}")
    fun badJSON(m: String) = JevError("返回格式无法解析：${m}")
    fun emptyReply() = JevError("模型返回了空内容")

    /** 思考型模型把 max_tokens 耗尽、正文为空时给出明确提示。 */
    fun thinkingOnly(m: String) = JevError(m)
    fun timeout(stage: String, sec: Double) =
        JevError("${stage} 超时（${sec.toInt()} 秒内未返回）")
    fun cancelled() = JevError("已取消")
}

// MARK: - 带总预算的 HTTP POST 与 SSE 流式客户端

/**
 * 每次请求受总时长预算约束，避免读超时与重试相乘造成长时间卡顿。
 * 使用系统原生 HttpURLConnection，不引入第三方网络依赖以保持输入法进程轻量。
 */
object JevHTTP {

    suspend fun postJSON(
        body: JSONObject,
        url: String,
        headers: Map<String, String>,
        budget: Double,
        stage: String,
        retries: Int = 1,
    ): JSONObject = withContext(Dispatchers.IO) {
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        val start = System.currentTimeMillis()
        var lastErr: Exception? = null

        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        for (attempt in 0..retries) {
            val remaining = budget - elapsed()
            if (remaining <= 2) throw lastErr ?: JevErrors.timeout(stage, budget)
            coroutineContext.ensureActive()

            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    val ms = (remaining * 1000).toInt().coerceIn(1000, 60_000)
                    connectTimeout = ms
                    readTimeout = ms
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    for ((k, v) in headers) setRequestProperty(k, v)
                }
                val code: Int
                val text: String
                try {
                    conn.outputStream.use { it.write(payload) }
                    code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                } finally {
                    conn.disconnect()
                }

                if (code == 200) {
                    val obj = runCatching { JSONObject(text) }.getOrNull()
                    if (obj != null) return@withContext obj
                }
                if ((code == 429 || code in 500..599) && attempt < retries) {
                    lastErr = JevErrors.http(code, text.take(200))
                    val left = budget - elapsed()
                    if (left > 4) delay((min(2.0.pow(attempt), left - 2) * 1000).toLong())
                    continue
                }
                throw JevErrors.http(code, text.take(300))
            } catch (e: JevError) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                lastErr = e
                if (attempt < retries) {
                    val left = budget - elapsed()
                    if (left > 4) delay((min(2.0, left - 2) * 1000).toLong())
                    continue
                }
            }
        }
        if (elapsed() >= budget - 2) throw JevErrors.timeout(stage, budget)
        throw lastErr ?: JevErrors.http(0, "重试耗尽")
    }

    /**
     * SSE 流式 POST：逐行读取 `data:` 事件，支持无感降级到整包 JSON（若代理忽略 stream=true）。
     */
    suspend fun postStream(
        body: JSONObject,
        url: String,
        headers: Map<String, String>,
        budget: Double,
        stage: String,
        retries: Int = 1,
        onEvent: suspend (JSONObject) -> Unit,
        onFullJson: suspend (JSONObject) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val payload = body.toString().toByteArray(Charsets.UTF_8)
        val start = System.currentTimeMillis()
        var lastErr: Exception? = null

        fun elapsed() = (System.currentTimeMillis() - start) / 1000.0

        for (attempt in 0..retries) {
            val remaining = budget - elapsed()
            if (remaining <= 2) throw lastErr ?: JevErrors.timeout(stage, budget)
            coroutineContext.ensureActive()

            var emittedAny = false
            var conn: HttpURLConnection? = null
            val cancelHandle = coroutineContext[Job]?.invokeOnCompletion {
                runCatching { conn?.disconnect() }
            }
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    val ms = (remaining * 1000).toInt().coerceIn(1000, 60_000)
                    connectTimeout = ms
                    readTimeout = ms
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                    setRequestProperty("Cache-Control", "no-cache")
                    for ((k, v) in headers) setRequestProperty(k, v)
                }

                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errText = conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                    if ((code == 429 || code in 500..599) && attempt < retries) {
                        lastErr = JevErrors.http(code, errText.take(200))
                        val left = budget - elapsed()
                        if (left > 4) delay((min(2.0.pow(attempt), left - 2) * 1000).toLong())
                        continue
                    }
                    throw JevErrors.http(code, errText.take(300))
                }

                val ctype = conn.contentType.orEmpty().lowercase()
                if (ctype.contains("application/json")) {
                    val fullText = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                    val obj = runCatching { JSONObject(fullText) }.getOrNull()
                        ?: throw JevErrors.badJSON(fullText.take(200))
                    onFullJson(obj)
                    return@withContext
                }

                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        coroutineContext.ensureActive()
                        if (elapsed() >= budget) throw JevErrors.timeout(stage, budget)
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                        if (!trimmed.startsWith("data:")) continue
                        val dataStr = trimmed.removePrefix("data:").trim()
                        if (dataStr == "[DONE]") break
                        val obj = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                        emittedAny = true
                        onEvent(obj)
                    }
                }
                return@withContext
            } catch (e: JevError) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                lastErr = e
                if (!emittedAny && attempt < retries) {
                    val left = budget - elapsed()
                    if (left > 4) delay((min(2.0, left - 2) * 1000).toLong())
                    continue
                }
                throw e
            } finally {
                cancelHandle?.dispose()
                runCatching { conn?.disconnect() }
            }
        }
        if (elapsed() >= budget - 2) throw JevErrors.timeout(stage, budget)
        throw lastErr ?: JevErrors.http(0, "重试耗尽")
    }

    /** 容错解析：剥掉 markdown 围栏与前后杂字，取第一个 { 到最后一个 }。 */
    fun parseJSONObject(content: String): JSONObject {
        var s = content.trim()
        s = s.replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()
        val a = s.indexOf('{')
        val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) throw JevErrors.badJSON(content.take(200))
        return runCatching { JSONObject(s.substring(a, b + 1)) }
            .getOrElse { throw JevErrors.badJSON(content.take(200)) }
    }
}
