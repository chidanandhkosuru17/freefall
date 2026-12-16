package com.example.agent

import android.util.Log
import com.example.model.McpServerState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class McpLocalServer(
    private val onRunTaskFromMcp: (String) -> Unit,
    private val onEmergencyStopFromMcp: (String) -> Unit,
    private val onSetDryRunFromMcp: (Boolean) -> Unit,
    private val onReadScreenState: () -> JSONObject
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private val _state = MutableStateFlow(McpServerState())
    val state: StateFlow<McpServerState> = _state.asStateFlow()

    fun start(port: Int, allowLan: Boolean, token: String) {
        stop()
        val host = if (allowLan) "0.0.0.0" else "127.0.0.1"
        acceptJob = scope.launch {
            try {
                val bindAddr = InetAddress.getByName(host)
                val ss = ServerSocket(port, 16, bindAddr)
                serverSocket = ss
                _state.value = McpServerState(
                    isRunning = true,
                    bindHost = host,
                    port = port,
                    token = token,
                    allowLan = allowLan,
                    recentEvents = listOf("MCP server listening on $host:$port")
                )
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handleClient(client, token) }
                }
            } catch (e: Exception) {
                if (serverSocket != null) {
                    Log.e(TAG, "MCP server error", e)
                    _state.update {
                        it.copy(isRunning = false, lastError = e.localizedMessage ?: "Socket bind failed")
                    }
                }
            }
        }
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        _state.update { it.copy(isRunning = false) }
    }

    private fun handleClient(socket: Socket, expectedToken: String) {
        socket.use { s ->
            s.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val out = s.getOutputStream()

            val requestLine = reader.readLine() ?: return
            val headers = mutableMapOf<String, String>()
            var line: String?
            while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                val idx = line!!.indexOf(':')
                if (idx > 0) {
                    headers[line!!.substring(0, idx).trim().lowercase()] = line!!.substring(idx + 1).trim()
                }
            }

            val auth = headers["authorization"].orEmpty()
            if (expectedToken.isNotBlank() && auth != "Bearer $expectedToken") {
                writeHttpResponse(out, 401, JSONObject().put("error", "Unauthorized bearer token").toString())
                appendEvent("Rejected unauthorized MCP request")
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyChars = CharArray(contentLength)
            var totalRead = 0
            while (totalRead < contentLength) {
                val n = reader.read(bodyChars, totalRead, contentLength - totalRead)
                if (n <= 0) break
                totalRead += n
            }
            val body = String(bodyChars, 0, totalRead)

            if (requestLine.startsWith("GET ")) {
                val statusPayload = JSONObject()
                    .put("name", "freefall-android-mcp")
                    .put("version", "1.0.0")
                    .put("status", "ready")
                writeHttpResponse(out, 200, statusPayload.toString())
                return
            }

            val rpcResp = processJsonRpc(body)
            writeHttpResponse(out, 200, rpcResp.toString())
        }
    }

    private fun processJsonRpc(rawBody: String): JSONObject {
        return try {
            val req = JSONObject(rawBody)
            val id = req.opt("id")
            val method = req.optString("method")
            val params = req.optJSONObject("params") ?: JSONObject()

            val result = when (method) {
                "initialize" -> JSONObject()
                    .put("protocolVersion", "2024-11-05")
                    .put("serverInfo", JSONObject().put("name", "freefall-android").put("version", "1.0.0"))
                    .put("capabilities", JSONObject().put("tools", JSONObject()))

                "tools/list" -> JSONObject().put(
                    "tools",
                    JSONArray().apply {
                        put(toolSchema("run_task", "Execute a natural-language UI task through Freefall's Safety Gate", "goal"))
                        put(toolSchema("get_screen_state", "Read active foreground package and Accessibility UI tree", null))
                        put(toolSchema("emergency_stop", "Immediately halt active Freefall execution", null))
                        put(toolSchema("set_dry_run", "Toggle Dry-Run sandbox mode on/off", "enabled"))
                    }
                )

                "tools/call" -> {
                    val toolName = params.optString("name")
                    val args = params.optJSONObject("arguments") ?: JSONObject()
                    appendEvent("MCP call: $toolName")
                    when (toolName) {
                        "run_task" -> {
                            val goal = args.optString("goal")
                            if (goal.isBlank()) throw IllegalArgumentException("Missing 'goal'")
                            onRunTaskFromMcp(goal)
                            mcpTextResult("Dispatched Freefall task: $goal")
                        }
                        "get_screen_state" -> {
                            mcpTextResult(onReadScreenState().toString(2))
                        }
                        "emergency_stop" -> {
                            onEmergencyStopFromMcp("MCP Emergency Stop")
                            mcpTextResult("Freefall halted immediately.")
                        }
                        "set_dry_run" -> {
                            val enabled = args.optBoolean("enabled", true)
                            onSetDryRunFromMcp(enabled)
                            mcpTextResult("Dry-Run mode set to $enabled")
                        }
                        else -> throw IllegalArgumentException("Unknown MCP tool: $toolName")
                    }
                }

                else -> throw IllegalArgumentException("Unsupported RPC method: $method")
            }

            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id ?: JSONObject.NULL)
                .put("result", result)
        } catch (e: Exception) {
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", JSONObject.NULL)
                .put(
                    "error",
                    JSONObject()
                        .put("code", -32602)
                        .put("message", e.localizedMessage ?: "Invalid MCP request")
                )
        }
    }

    private fun toolSchema(name: String, desc: String, requiredProp: String?): JSONObject {
        val props = JSONObject()
        val reqArr = JSONArray()
        if (requiredProp == "goal") {
            props.put("goal", JSONObject().put("type", "string"))
            reqArr.put("goal")
        } else if (requiredProp == "enabled") {
            props.put("enabled", JSONObject().put("type", "boolean"))
            reqArr.put("enabled")
        }
        return JSONObject()
            .put("name", name)
            .put("description", desc)
            .put(
                "inputSchema",
                JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                    .put("required", reqArr)
            )
    }

    private fun mcpTextResult(text: String): JSONObject {
        return JSONObject().put(
            "content",
            JSONArray().put(JSONObject().put("type", "text").put("text", text))
        )
    }

    private fun writeHttpResponse(out: OutputStream, statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val statusText = if (statusCode == 200) "OK" else "Unauthorized"
        val headers = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun appendEvent(msg: String) {
        _state.update { current ->
            current.copy(recentEvents = (listOf(msg) + current.recentEvents).take(12))
        }
    }

    companion object {
        private const val TAG = "McpLocalServer"
    }
}
