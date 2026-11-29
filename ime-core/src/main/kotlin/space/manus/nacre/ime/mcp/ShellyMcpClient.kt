package space.manus.nacre.ime.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/**
 * The complete phase-1 capability surface. Adding an operation requires a code review here;
 * arbitrary MCP tool names and arbitrary arguments are deliberately not accepted.
 */
enum class ShellyReadOperation(val toolName: String, val label: String) {
    DEVICE_STATUS("device_status", "Shelly / 端末の状態"),
    LIST_REPOS("list_repos", "Shelly の repo 一覧"),
}

sealed interface ShellyQueryResult {
    data class Success(val text: String) : ShellyQueryResult
    data class Failure(val message: String) : ShellyQueryResult
}

/** A small, one-shot Streamable HTTP client. It owns no thread, pool, timer, or live socket. */
class ShellyMcpClient(
    private val config: ShellyMcpConfig,
) {
    private val transport: Transport = HttpUrlTransport()
    suspend fun query(operation: ShellyReadOperation): ShellyQueryResult {
        val endpoint = config.endpoint
        val token = config.readToken()
        if (endpoint.isBlank() || token == null) {
            token?.fill('\u0000')
            return ShellyQueryResult.Failure("設定で接続先とトークンを保存してください")
        }
        if (!isAllowedEndpoint(endpoint)) {
            token.fill('\u0000')
            return ShellyQueryResult.Failure("接続先は HTTPS、または端末内の HTTP MCP URL を指定してください")
        }

        return try {
            val authorization = "Bearer ${String(token)}"
            val init = rpc(
                endpoint,
                authorization,
                null,
                "initialize",
                JSONObject()
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", "Nacre Bridge").put("version", "1")),
            )
            val session = init.sessionId
            if (session != null) {
                notify(endpoint, authorization, session, "notifications/initialized")
            }
            val response = rpc(
                endpoint,
                authorization,
                session,
                "tools/call",
                JSONObject().put("name", operation.toolName).put("arguments", JSONObject()),
            )
            parseToolText(response.body)
        } catch (e: TransportException) {
            ShellyQueryResult.Failure(e.safeMessage)
        } catch (_: Exception) {
            ShellyQueryResult.Failure("Shelly への照会に失敗しました")
        } finally {
            token.fill('\u0000')
            transport.close()
        }
    }

    private fun rpc(
        endpoint: String,
        authorization: String,
        sessionId: String?,
        method: String,
        params: JSONObject,
    ): TransportResponse {
        val id = IDS.incrementAndGet()
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
            .toString()
        val response = transport.post(endpoint, authorization, sessionId, body)
        val json = decodeJsonOrSse(response.body)
        val error = json.optJSONObject("error")
        if (error != null) throw TransportException("Shelly: ${error.optString("message", "MCP error").take(160)}")
        return response.copy(body = json.toString())
    }

    private fun notify(endpoint: String, authorization: String, sessionId: String, method: String) {
        val body = JSONObject().put("jsonrpc", "2.0").put("method", method).toString()
        transport.post(endpoint, authorization, sessionId, body)
    }

    companion object {
        private const val PROTOCOL_VERSION = "2025-06-18"
        private val IDS = AtomicLong(0)

        internal fun isAllowedEndpoint(value: String): Boolean = try {
            val url = URL(value)
            url.host.isNotBlank() && (url.protocol == "https" || (
                url.protocol == "http" && (url.host == "127.0.0.1" || url.host == "localhost")
            ))
        } catch (_: Exception) { false }

        internal fun parseToolText(jsonText: String): ShellyQueryResult {
            val root = JSONObject(jsonText)
            val result = root.optJSONObject("result")
                ?: return ShellyQueryResult.Failure("Shelly から空の応答が返りました")
            if (result.optBoolean("isError", false)) {
                return ShellyQueryResult.Failure(contentText(result).ifBlank { "Shelly が照会を拒否しました" })
            }
            val text = contentText(result)
            return if (text.isBlank()) ShellyQueryResult.Failure("Shelly から空の応答が返りました")
            else ShellyQueryResult.Success(text.take(MAX_DISPLAY_CHARS))
        }

        private fun contentText(result: JSONObject): String {
            val content = result.optJSONArray("content") ?: JSONArray()
            val parts = ArrayList<String>(content.length())
            for (i in 0 until content.length()) {
                val item = content.optJSONObject(i) ?: continue
                if (item.optString("type") == "text") parts += item.optString("text")
            }
            return parts.joinToString("\n").trim()
        }

        private fun decodeJsonOrSse(body: String): JSONObject {
            val trimmed = body.trim()
            if (trimmed.startsWith("{")) return JSONObject(trimmed)
            val data = trimmed.lineSequence().firstOrNull { it.startsWith("data:") }
                ?.removePrefix("data:")?.trim()
                ?: throw TransportException("Shelly から解釈できない応答が返りました")
            return JSONObject(data)
        }

        private const val MAX_DISPLAY_CHARS = 16_384
    }
}

internal data class TransportResponse(val body: String, val sessionId: String? = null)

internal interface Transport {
    fun post(endpoint: String, authorization: String, sessionId: String?, body: String): TransportResponse
    fun close() = Unit
}

internal class TransportException(val safeMessage: String) : Exception(safeMessage)

internal class HttpUrlTransport : Transport {
    @Volatile private var active: HttpURLConnection? = null

    override fun post(
        endpoint: String,
        authorization: String,
        sessionId: String?,
        body: String,
    ): TransportResponse {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).also { active = it }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.toByteArray(Charsets.UTF_8).size)
            connection.setRequestProperty("Authorization", authorization)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json, text/event-stream")
            connection.setRequestProperty("MCP-Protocol-Version", "2025-06-18")
            sessionId?.let { connection.setRequestProperty("Mcp-Session-Id", it) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) throw TransportException("Shelly の応答が大きすぎます")
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }.orEmpty()
            if (code !in 200..299) {
                val message = when (code) {
                    401, 403 -> "Shelly の認証に失敗しました"
                    404 -> "Shelly MCP の接続先が見つかりません"
                    else -> "Shelly への接続に失敗しました (HTTP $code)"
                }
                throw TransportException(message)
            }
            return TransportResponse(response, connection.getHeaderField("Mcp-Session-Id"))
        } catch (e: TransportException) {
            throw e
        } catch (_: java.net.SocketTimeoutException) {
            throw TransportException("Shelly への接続がタイムアウトしました")
        } catch (_: java.net.ConnectException) {
            throw TransportException("Shelly が起動していないか、接続できません")
        } catch (_: Exception) {
            throw TransportException("Shelly へ接続できません")
        } finally {
            connection.disconnect()
            active = null
        }
    }

    override fun close() {
        active?.disconnect()
        active = null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 2_000
        private const val READ_TIMEOUT_MS = 4_000
        private const val MAX_RESPONSE_BYTES = 64 * 1024
    }
}
