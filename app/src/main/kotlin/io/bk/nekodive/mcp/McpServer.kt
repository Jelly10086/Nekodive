// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.mcp

import android.content.Context
import android.util.Base64
import io.bk.nekodive.BuildConfig
import io.bk.nekodive.data.DisplayTarget
import io.bk.nekodive.data.LogLevel
import io.bk.nekodive.data.McpSettings
import io.bk.nekodive.data.TaskLogRepository
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.engine.PermissionHealthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.UUID

data class McpServerStatus(
    val running: Boolean = false,
    val port: Int = 8765,
    val error: String? = null,
)

class McpServer(
    private val context: Context,
    private val executionRouter: ExecutionRouter,
    private val permissionHealthRepository: PermissionHealthRepository,
    private val taskLogRepository: TaskLogRepository,
    private val tokenProvider: () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    private val _status = MutableStateFlow(McpServerStatus())
    val status: StateFlow<McpServerStatus> = _status.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var activePort: Int? = null

    fun syncConfig(config: McpSettings) {
        val targetPort = config.port.coerceIn(1024, 65535)
        if (!config.enabled) {
            stop()
            _status.value = McpServerStatus(running = false, port = targetPort, error = null)
            return
        }
        synchronized(lock) {
            if (serverSocket != null && activePort == targetPort) {
                return
            }
        }
        start(targetPort)
    }

    fun start(port: Int) {
        val targetPort = port.coerceIn(1024, 65535)
        stop()
        val socket = try {
            ServerSocket(targetPort, 16, InetAddress.getByName(LOOPBACK_HOST)).apply {
                reuseAddress = true
            }
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            _status.value = McpServerStatus(running = false, port = targetPort, error = msg)
            taskLogRepository.log(LogLevel.Error, TAG, "MCP start failed on $targetPort: $msg")
            return
        }
        synchronized(lock) {
            serverSocket = socket
            activePort = targetPort
        }
        _status.value = McpServerStatus(running = true, port = targetPort, error = null)
        taskLogRepository.log(LogLevel.Info, TAG, "MCP server listening on http://$LOOPBACK_HOST:$targetPort/mcp")

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    if (socket.isClosed) break
                    continue
                }
                launch {
                    client.use { handleClient(it) }
                }
            }
        }
    }

    fun stop() {
        val prevSocket: ServerSocket?
        val prevJob: Job?
        val prevPort: Int?
        synchronized(lock) {
            prevSocket = serverSocket
            prevJob = acceptJob
            prevPort = activePort
            serverSocket = null
            acceptJob = null
            activePort = null
        }
        prevJob?.cancel()
        if (prevSocket != null) {
            try {
                prevSocket.close()
            } catch (_: IOException) {
                // Socket already closed.
            }
            taskLogRepository.log(LogLevel.Info, TAG, "MCP server stopped (port=$prevPort)")
        }
        _status.value = _status.value.copy(running = false)
    }

    private suspend fun handleClient(socket: Socket) {
        socket.soTimeout = READ_TIMEOUT_MS
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readAsciiLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) {
            writeJsonResponse(socket, "400 Bad Request", errorJson(null, -32600, "Invalid request line"))
            return
        }
        val method = parts[0]
        val path = parts[1].substringBefore('?')

        val headers = LinkedHashMap<String, String>()
        var headerCount = 0
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            headerCount++
            if (headerCount > MAX_HEADER_COUNT) {
                writeJsonResponse(socket, "431 Request Header Fields Too Large", errorJson(null, -32600, "Too many headers"))
                return
            }
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        if (method == "GET" && path == HEALTH_PATH) {
            val body = buildJsonObject {
                put("status", "ok")
                put("name", "NekoDive")
                put("version", BuildConfig.VERSION_NAME)
            }.toString()
            writeRawResponse(socket, "200 OK", "application/json; charset=utf-8", body.toByteArray(Charsets.UTF_8))
            return
        }

        if (path != MCP_PATH) {
            writeJsonResponse(socket, "404 Not Found", errorJson(null, -32601, "Not found"))
            return
        }

        if (!isAuthorized(headers["authorization"])) {
            writeRawResponse(
                socket = socket,
                status = "401 Unauthorized",
                contentType = "application/json; charset=utf-8",
                body = errorJson(null, -32001, "Unauthorized").toByteArray(Charsets.UTF_8),
                extraHeaders = listOf("WWW-Authenticate: Bearer"),
            )
            return
        }

        when (method) {
            "DELETE" -> {
                writeRawResponse(socket, "200 OK", "application/json; charset=utf-8", "{}".toByteArray(Charsets.UTF_8))
            }

            "POST" -> {
                val bodyBytes = readRequestBody(input, headers) ?: run {
                    writeJsonResponse(socket, "400 Bad Request", errorJson(null, -32700, "Invalid or oversized body"))
                    return
                }
                val rawBody = bodyBytes.toString(Charsets.UTF_8).trim()
                if (rawBody.isEmpty()) {
                    writeJsonResponse(socket, "400 Bad Request", errorJson(null, -32700, "Empty body"))
                    return
                }
                handleMcpPost(socket, rawBody, headers["mcp-session-id"])
            }

            else -> {
                writeRawResponse(
                    socket = socket,
                    status = "405 Method Not Allowed",
                    contentType = "application/json; charset=utf-8",
                    body = errorJson(null, -32600, "Method not allowed").toByteArray(Charsets.UTF_8),
                    extraHeaders = listOf("Allow: POST, DELETE"),
                )
            }
        }
    }

    private suspend fun handleMcpPost(
        socket: Socket,
        rawBody: String,
        incomingSessionId: String?,
    ) {
        val requestObj = try {
            json.parseToJsonElement(rawBody).jsonObject
        } catch (_: Throwable) {
            writeJsonResponse(socket, "400 Bad Request", errorJson(null, -32700, "Parse error"))
            return
        }

        val idElement = requestObj["id"]
        val rpcMethod = requestObj["method"]?.jsonPrimitive?.content.orEmpty()
        val params = (requestObj["params"] as? JsonObject) ?: JsonObject(emptyMap())

        if (idElement == null || idElement is JsonNull) {
            writeRawResponse(socket, "202 Accepted", "text/plain; charset=utf-8", ByteArray(0))
            return
        }

        val sessionId = incomingSessionId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val extraHeaders = if (rpcMethod == "initialize") {
            listOf("Mcp-Session-Id: $sessionId")
        } else {
            emptyList()
        }

        val responseJson = when (rpcMethod) {
            "initialize" -> resultJson(
                idElement,
                buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "capabilities",
                        buildJsonObject {
                            put("tools", buildJsonObject {})
                        },
                    )
                    put(
                        "serverInfo",
                        buildJsonObject {
                            put("name", "NekoDive")
                            put("version", BuildConfig.VERSION_NAME)
                        },
                    )
                },
            )

            "ping" -> resultJson(idElement, buildJsonObject {})
            "tools/list" -> resultJson(idElement, buildToolsList())
            "tools/call" -> handleToolCall(idElement, params)
            else -> errorJson(idElement, -32601, "Method not found: $rpcMethod")
        }

        writeRawResponse(
            socket = socket,
            status = "200 OK",
            contentType = "application/json; charset=utf-8",
            body = responseJson.toByteArray(Charsets.UTF_8),
            extraHeaders = extraHeaders,
        )
    }

    private fun buildToolsList(): JsonObject = buildJsonObject {
        put(
            "tools",
            buildJsonArray {
                add(toolSchema("permission_status", "Query device permissions and execution backend status.", emptyMap()))
                add(
                    toolSchema(
                        "screen_observe",
                        "Capture the current screen observation (dimensions, top package, UI tree, optional JPEG screenshot).",
                        mapOf(
                            "include_screenshot" to propSchema("boolean", "Whether to include a base64 JPEG screenshot (default true)."),
                            "max_long_edge" to propSchema("integer", "Maximum long edge in pixels (default 1280)."),
                            "jpeg_quality" to propSchema("integer", "JPEG quality 1-100 (default 78)."),
                        ),
                    ),
                )
                add(
                    toolSchema(
                        "tap",
                        "Tap screen coordinates.",
                        mapOf(
                            "x" to propSchema("number", "X coordinate."),
                            "y" to propSchema("number", "Y coordinate."),
                            "screenshot_id" to propSchema("string", "Optional screenshot_id from screen_observe."),
                        ),
                        required = listOf("x", "y"),
                    ),
                )
                add(
                    toolSchema(
                        "swipe",
                        "Swipe from (x1, y1) to (x2, y2).",
                        mapOf(
                            "x1" to propSchema("number", "Start X coordinate."),
                            "y1" to propSchema("number", "Start Y coordinate."),
                            "x2" to propSchema("number", "End X coordinate."),
                            "y2" to propSchema("number", "End Y coordinate."),
                            "duration_ms" to propSchema("integer", "Duration in milliseconds (default 320)."),
                        ),
                        required = listOf("x1", "y1", "x2", "y2"),
                    ),
                )
                add(
                    toolSchema(
                        "type_text",
                        "Type text into the focused field.",
                        mapOf("text" to propSchema("string", "Text to type.")),
                        required = listOf("text"),
                    ),
                )
                add(
                    toolSchema(
                        "press_key",
                        "Press a navigation or system key (BACK, HOME, RECENTS, ENTER, etc. or keycode).",
                        mapOf("key" to propSchema("string", "Key name or Android keycode.")),
                        required = listOf("key"),
                    ),
                )
                add(
                    toolSchema(
                        "launch_app",
                        "Launch an installed app by package name.",
                        mapOf("package" to propSchema("string", "Android package name.")),
                        required = listOf("package"),
                    ),
                )
                add(
                    toolSchema(
                        "set_display_target",
                        "Switch execution display target between main screen and virtual display.",
                        mapOf("target" to propSchema("string", "Either 'main' or 'virtual'.")),
                        required = listOf("target"),
                    ),
                )
            },
        )
    }

    private suspend fun handleToolCall(id: JsonElement, params: JsonObject): String {
        val name = params["name"]?.jsonPrimitive?.content.orEmpty()
        val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())

        return try {
            val content = when (name) {
                "permission_status" -> {
                    val state = permissionHealthRepository.refresh(context)
                    val summary = buildJsonObject {
                        put("accessibilityEnabled", state.accessibilityEnabled)
                        put("shizukuRunning", state.shizukuRunning)
                        put("shizukuGranted", state.shizukuGranted)
                        put("shizukuBound", state.shizukuBound)
                        put("overlayGranted", state.overlayGranted)
                        put("notificationGranted", state.notificationGranted)
                        put("microphoneGranted", state.microphoneGranted)
                        put("rootAvailable", state.rootAvailable)
                        put("rootDaemonAlive", state.rootDaemonAlive)
                        put("activeTier", state.activeTier.name)
                        put("virtualDisplaySupported", state.virtualDisplaySupported)
                        put("activeDisplayId", executionRouter.activeDisplayId)
                    }
                    textContent(summary.toString())
                }

                "screen_observe" -> {
                    val includeScreenshot = args["include_screenshot"]?.jsonPrimitive?.booleanOrNull ?: true
                    val maxLongEdge = (args["max_long_edge"]?.jsonPrimitive?.intOrNull ?: 1280).coerceIn(320, 2560)
                    val quality = (args["jpeg_quality"]?.jsonPrimitive?.intOrNull ?: 78).coerceIn(20, 95)
                    val obs = executionRouter.observe(
                        includeScreenshot = includeScreenshot,
                        useUiTreeDiff = false,
                        maxLongEdge = maxLongEdge,
                        jpegQuality = quality,
                    )
                    val meta = buildJsonObject {
                        put("screenshotId", obs.screenshotId)
                        put("imageWidth", obs.imageWidth)
                        put("imageHeight", obs.imageHeight)
                        put("physicalWidth", obs.physicalWidth)
                        put("physicalHeight", obs.physicalHeight)
                        put("topPackage", obs.topPackage)
                        put("backend", obs.backendUsed.name)
                        put("captureLatencyMs", obs.captureLatencyMs)
                        put("elementCount", obs.elements.size)
                        put("uiTree", obs.uiTreeText)
                    }
                    buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", meta.toString()) })
                        val jpeg = obs.jpegBytes
                        if (includeScreenshot && jpeg != null && jpeg.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put("mimeType", "image/jpeg")
                                    put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                                },
                            )
                        }
                    }
                }

                "tap" -> {
                    val x = args["x"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing x"))
                    val y = args["y"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing y"))
                    val screenshotId = args["screenshot_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    val ok = executionRouter.tap(x, y, screenshotId)
                    textContent(buildJsonObject { put("ok", ok) }.toString())
                }

                "swipe" -> {
                    val x1 = args["x1"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing x1"))
                    val y1 = args["y1"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing y1"))
                    val x2 = args["x2"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing x2"))
                    val y2 = args["y2"]?.jsonPrimitive?.doubleOrNull?.toFloat()
                        ?: return resultJson(id, toolError("Missing y2"))
                    val duration = args["duration_ms"]?.jsonPrimitive?.longOrNull ?: 320L
                    val ok = executionRouter.swipe(x1, y1, x2, y2, duration)
                    textContent(buildJsonObject { put("ok", ok) }.toString())
                }

                "type_text" -> {
                    val text = args["text"]?.jsonPrimitive?.content
                        ?: return resultJson(id, toolError("Missing text"))
                    val ok = executionRouter.typeText(text)
                    textContent(buildJsonObject { put("ok", ok) }.toString())
                }

                "press_key" -> {
                    val key = args["key"]?.jsonPrimitive?.content
                        ?: return resultJson(id, toolError("Missing key"))
                    val ok = executionRouter.pressKey(key)
                    textContent(buildJsonObject { put("ok", ok) }.toString())
                }

                "launch_app" -> {
                    val pkg = args["package"]?.jsonPrimitive?.content
                        ?: return resultJson(id, toolError("Missing package"))
                    val ok = executionRouter.launchApp(pkg)
                    textContent(buildJsonObject { put("ok", ok) }.toString())
                }

                "set_display_target" -> {
                    val target = args["target"]?.jsonPrimitive?.content?.lowercase().orEmpty()
                    when (target) {
                        "main" -> {
                            executionRouter.displayTarget = DisplayTarget.MainScreen
                            executionRouter.releaseVirtualDisplay()
                            textContent(
                                buildJsonObject {
                                    put("target", "main")
                                    put("activeDisplayId", executionRouter.activeDisplayId)
                                }.toString(),
                            )
                        }

                        "virtual" -> {
                            executionRouter.displayTarget = DisplayTarget.VirtualDisplay
                            val displayId = executionRouter.ensureVirtualDisplay()
                            textContent(
                                buildJsonObject {
                                    put("target", "virtual")
                                    put("ok", displayId != null)
                                    put("activeDisplayId", executionRouter.activeDisplayId)
                                }.toString(),
                            )
                        }

                        else -> return resultJson(id, toolError("Invalid target: $target (use 'main' or 'virtual')"))
                    }
                }

                else -> return errorJson(id, -32602, "Unknown tool: $name")
            }

            resultJson(
                id,
                buildJsonObject {
                    put("content", content)
                    put("isError", false)
                },
            )
        } catch (t: Throwable) {
            resultJson(id, toolError(t.message ?: t.javaClass.simpleName))
        }
    }

    private fun isAuthorized(authHeader: String?): Boolean {
        val expected = tokenProvider().trim()
        if (expected.isEmpty()) return false
        val value = authHeader?.trim() ?: return false
        if (!value.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = value.substring(7).trim()
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun readRequestBody(input: BufferedInputStream, headers: Map<String, String>): ByteArray? {
        val transferEncoding = headers["transfer-encoding"]?.lowercase().orEmpty()
        if (transferEncoding.contains("chunked")) {
            return readChunkedBody(input)
        }
        val lengthStr = headers["content-length"] ?: return ByteArray(0)
        val length = lengthStr.toIntOrNull() ?: return null
        if (length < 0 || length > MAX_BODY_BYTES) return null
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read <= 0) return null
            offset += read
        }
        return out
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input)?.substringBefore(';')?.trim() ?: return null
            val chunkSize = sizeLine.toIntOrNull(16) ?: return null
            if (chunkSize < 0 || out.size() + chunkSize > MAX_BODY_BYTES) return null
            if (chunkSize == 0) {
                readAsciiLine(input)
                return out.toByteArray()
            }
            val buf = ByteArray(chunkSize)
            var offset = 0
            while (offset < chunkSize) {
                val read = input.read(buf, offset, chunkSize - offset)
                if (read <= 0) return null
                offset += read
            }
            out.write(buf)
            readAsciiLine(input)
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            }
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes[bytes.lastIndex] == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, end, Charsets.ISO_8859_1)
            }
            buf.write(b)
            if (buf.size() > MAX_LINE_BYTES) return null
        }
    }

    private fun writeJsonResponse(socket: Socket, status: String, jsonBody: String) {
        writeRawResponse(socket, status, "application/json; charset=utf-8", jsonBody.toByteArray(Charsets.UTF_8))
    }

    private fun writeRawResponse(
        socket: Socket,
        status: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList(),
    ) {
        val headerBuilder = StringBuilder()
            .append("HTTP/1.1 ").append(status).append("\r\n")
            .append("Content-Type: ").append(contentType).append("\r\n")
            .append("Content-Length: ").append(body.size).append("\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("Connection: close\r\n")
        extraHeaders.forEach { headerBuilder.append(it).append("\r\n") }
        headerBuilder.append("\r\n")
        try {
            socket.getOutputStream().apply {
                write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
                if (body.isNotEmpty()) write(body)
                flush()
            }
        } catch (_: IOException) {
            // Client disconnected before response completed.
        }
    }

    private fun toolSchema(
        name: String,
        description: String,
        properties: Map<String, JsonObject>,
        required: List<String> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put(
            "inputSchema",
            buildJsonObject {
                put("type", "object")
                put("properties", JsonObject(properties))
                if (required.isNotEmpty()) {
                    put("required", JsonArray(required.map(::JsonPrimitive)))
                }
            },
        )
    }

    private fun propSchema(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun textContent(text: String): JsonArray = buildJsonArray {
        add(buildJsonObject { put("type", "text"); put("text", text) })
    }

    private fun toolError(message: String): JsonObject = buildJsonObject {
        put("content", textContent(message))
        put("isError", true)
    }

    private fun resultJson(id: JsonElement, result: JsonObject): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }.toString()

    private fun errorJson(id: JsonElement?, code: Int, message: String): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id ?: JsonNull)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }.toString()

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val MCP_PATH = "/mcp"
        private const val HEALTH_PATH = "/health"
        private const val PROTOCOL_VERSION = "2025-03-26"
        private const val TAG = "McpServer"
        private const val READ_TIMEOUT_MS = 10_000
        private const val MAX_BODY_BYTES = 1 * 1024 * 1024
        private const val MAX_LINE_BYTES = 16 * 1024
        private const val MAX_HEADER_COUNT = 64
    }
}
