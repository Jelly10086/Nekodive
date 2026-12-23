// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.root

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import io.bk.nekodive.engine.CapturedFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicLong

class RootDaemonBackend(context: Context) {

    private val appContext = context.applicationContext
    private val rpcMutex = Mutex()
    private val requestId = AtomicLong(1L)

    @Volatile
    private var socket: LocalSocket? = null

    @Volatile
    private var reader: BufferedReader? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var currentSoTimeoutMs: Int = -1

    @Volatile
    private var activeDragId: String? = null

    val isAlive: Boolean
        get() = isConnectedLocked()

    suspend fun ensureConnected(allowSpawn: Boolean = true): Boolean {
        if (isConnectedLocked()) return true
        return rpcMutex.withLock {
            ensureConnectedLocked(allowSpawn)
        }
    }

    suspend fun ping(allowSpawn: Boolean = false): Boolean {
        val resp = callRpc(
            method = "ping",
            params = null,
            timeoutMs = TIMEOUT_PING_MS,
            allowSpawn = allowSpawn,
        )
        return resp?.optBoolean("pong", false) == true
    }

    suspend fun captureScreenJpeg(
        maxLongEdge: Int = DEFAULT_MAX_LONG_EDGE,
        quality: Int = DEFAULT_JPEG_QUALITY,
        displayId: Int = 0,
    ): CapturedFrame? = withContext(Dispatchers.IO) {
        val params = JSONObject()
            .put("maxLongEdge", maxLongEdge)
            .put("quality", quality)
            .put("displayId", displayId)
        val res = callRpcOnCurrentDispatcher(
            method = "capture_jpeg",
            params = params,
            timeoutMs = TIMEOUT_CAPTURE_MS,
            allowSpawn = true,
        ) ?: return@withContext null

        val b64 = res.optString("jpegBase64", "")
        if (b64.isEmpty()) return@withContext null
        val bytes = try {
            Base64.decode(b64, Base64.NO_WRAP)
        } catch (_: Throwable) {
            return@withContext null
        }
        CapturedFrame(
            jpegBytes = bytes,
            imageWidth = res.optInt("imageWidth", 0),
            imageHeight = res.optInt("imageHeight", 0),
            physicalWidth = res.optInt("physicalWidth", 0),
            physicalHeight = res.optInt("physicalHeight", 0),
        )
    }

    suspend fun tap(x: Int, y: Int, displayId: Int = 0): Boolean {
        val params = JSONObject().put("x", x).put("y", y).put("displayId", displayId)
        return callRpc("tap", params, TIMEOUT_INPUT_MS, allowSpawn = true) != null
    }

    suspend fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long = 320L,
        displayId: Int = 0,
    ): Boolean {
        val params = JSONObject()
            .put("x1", x1)
            .put("y1", y1)
            .put("x2", x2)
            .put("y2", y2)
            .put("durationMs", durationMs)
            .put("displayId", displayId)
        return callRpc(
            method = "swipe",
            params = params,
            timeoutMs = durationMs.coerceAtLeast(100L) + TIMEOUT_INPUT_MS,
            allowSpawn = true,
        ) != null
    }

    suspend fun dragStart(x: Int, y: Int, dragId: String? = null): String? {
        val params = JSONObject().put("x", x).put("y", y)
        if (!dragId.isNullOrBlank()) {
            params.put("drag_id", dragId)
        }
        val res = callRpc("drag_start", params, TIMEOUT_INPUT_MS, allowSpawn = true)
        if (res == null) {
            cleanupDanglingDrag()
            return null
        }
        val assigned = res.optString("drag_id", "").takeIf { it.isNotEmpty() }
        activeDragId = assigned
        return assigned
    }

    suspend fun dragMove(dragId: String, x: Int, y: Int): Boolean {
        val params = JSONObject()
            .put("drag_id", dragId)
            .put("x", x)
            .put("y", y)
        val ok = callRpc("drag_move", params, TIMEOUT_INPUT_MS, allowSpawn = false) != null
        if (!ok) {
            cleanupDanglingDrag()
        }
        return ok
    }

    suspend fun dragEnd(
        dragId: String,
        x: Int? = null,
        y: Int? = null,
        cancel: Boolean = false,
    ): Boolean {
        val params = JSONObject()
            .put("drag_id", dragId)
            .put("cancel", cancel)
        if (x != null) params.put("x", x)
        if (y != null) params.put("y", y)
        val ok = callRpc("drag_end", params, TIMEOUT_INPUT_MS, allowSpawn = false) != null
        if (activeDragId == dragId || ok) {
            activeDragId = null
        } else {
            cleanupDanglingDrag()
        }
        return ok
    }

    suspend fun pressKey(keyCode: Int, displayId: Int = 0): Boolean {
        val params = JSONObject().put("keyCode", keyCode).put("displayId", displayId)
        return callRpc("press_key", params, TIMEOUT_INPUT_MS, allowSpawn = true) != null
    }

    suspend fun inputText(text: String, displayId: Int = 0): Boolean {
        val params = JSONObject().put("text", text).put("displayId", displayId)
        return callRpc("input_text", params, TIMEOUT_INPUT_MS, allowSpawn = true) != null
    }

    suspend fun launchPackage(packageName: String, displayId: Int = 0): Boolean {
        val params = JSONObject().put("package", packageName).put("displayId", displayId)
        return callRpc("launch_package", params, TIMEOUT_CAPTURE_MS, allowSpawn = true) != null
    }

    suspend fun createVirtualDisplay(width: Int, height: Int, densityDpi: Int): Int? {
        val params = JSONObject()
            .put("width", width)
            .put("height", height)
            .put("densityDpi", densityDpi)
        val res = callRpc("create_virtual_display", params, TIMEOUT_CAPTURE_MS, allowSpawn = true) ?: return null
        return res.optInt("displayId", -1).takeIf { it > 0 }
    }

    suspend fun releaseVirtualDisplay(): Boolean {
        if (!isAlive) return true
        return callRpc("release_virtual_display", null, TIMEOUT_PING_MS, allowSpawn = false) != null
    }

    suspend fun getTopComponent(): String? {
        val res = callRpc("get_top_component", null, TIMEOUT_INPUT_MS, allowSpawn = false) ?: return null
        return if (res.isNull("component")) null else res.optString("component", "").takeIf { it.isNotBlank() }
    }

    suspend fun grantSelfPermissions(accessibilityComponent: String): Boolean {
        val params = JSONObject()
            .put("package", appContext.packageName)
            .put("accessibilityComponent", accessibilityComponent)
        val res = callRpc("grant_self_permissions", params, TIMEOUT_CAPTURE_MS, allowSpawn = true) ?: return false
        return res.optBoolean("accessibilityEnabled", false) || res.optBoolean("overlayGranted", false)
    }

    suspend fun endTurn(): Boolean {
        activeDragId = null
        if (!isAlive) return true
        return callRpc("end_turn", null, TIMEOUT_INPUT_MS, allowSpawn = false) != null
    }

    suspend fun shutdown() {
        activeDragId = null
        try {
            callRpc("shutdown", null, TIMEOUT_PING_MS, allowSpawn = false)
        } finally {
            rpcMutex.withLock {
                disconnectLocked()
            }
        }
    }

    fun close() {
        activeDragId = null
        disconnectLocked()
    }

    private suspend fun cleanupDanglingDrag() {
        if (activeDragId != null) {
            activeDragId = null
            callRpc("end_turn", null, TIMEOUT_PING_MS, allowSpawn = false)
        }
    }

    private suspend fun callRpc(
        method: String,
        params: JSONObject?,
        timeoutMs: Long,
        allowSpawn: Boolean,
    ): JSONObject? = withContext(Dispatchers.IO) {
        callRpcOnCurrentDispatcher(method, params, timeoutMs, allowSpawn)
    }

    private suspend fun callRpcOnCurrentDispatcher(
        method: String,
        params: JSONObject?,
        timeoutMs: Long,
        allowSpawn: Boolean,
    ): JSONObject? = rpcMutex.withLock {
        if (!ensureConnectedLocked(allowSpawn)) return@withLock null
        val firstTry = executeRpcLocked(method, params, timeoutMs)
        if (firstTry != null) return@withLock firstTry

        // Retry once after reconnect if the daemon socket was closed between calls.
        if (socket == null && ensureConnectedLocked(allowSpawn)) {
            return@withLock executeRpcLocked(method, params, timeoutMs)
        }
        null
    }

    private suspend fun executeRpcLocked(
        method: String,
        params: JSONObject?,
        timeoutMs: Long,
    ): JSONObject? {
        val sock = socket ?: return null
        val out = writer ?: return null
        val inp = reader ?: return null
        val id = requestId.getAndIncrement()

        val paramsJson = params?.toString() ?: "{}"
        val payload = "{\"id\":$id,\"method\":\"$method\",\"params\":$paramsJson}"

        val effectiveTimeout = timeoutMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return withTimeoutOrNull(timeoutMs) {
            try {
                if (currentSoTimeoutMs != effectiveTimeout) {
                    sock.soTimeout = effectiveTimeout
                    currentSoTimeoutMs = effectiveTimeout
                }
                out.write(payload)
                out.newLine()
                out.flush()

                val responseLine = inp.readLine() ?: run {
                    disconnectLocked()
                    return@withTimeoutOrNull null
                }
                val resp = JSONObject(responseLine)
                if (resp.optLong("id", -1L) != id) {
                    disconnectLocked()
                    return@withTimeoutOrNull null
                }
                if (!resp.optBoolean("ok", false)) {
                    return@withTimeoutOrNull null
                }
                resp.optJSONObject("result") ?: JSONObject()
            } catch (_: Throwable) {
                disconnectLocked()
                null
            }
        } ?: run {
            disconnectLocked()
            null
        }
    }

    private fun isConnectedLocked(): Boolean {
        return socket?.isConnected == true && reader != null && writer != null
    }

    private suspend fun ensureConnectedLocked(allowSpawn: Boolean): Boolean {
        if (isConnectedLocked()) {
            return true
        }
        disconnectLocked()

        if (tryConnectSocketLocked()) {
            return true
        }
        if (!allowSpawn) return false

        if (!spawnDaemonProcess()) return false

        val startMs = SystemClock.elapsedRealtime()
        val deadline = startMs + DAEMON_START_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val elapsed = SystemClock.elapsedRealtime() - startMs
            val pollDelay = when {
                elapsed < 400L -> SPAWN_POLL_FAST_MS
                elapsed < 1_200L -> SPAWN_POLL_MEDIUM_MS
                else -> SPAWN_POLL_SLOW_MS
            }
            delay(pollDelay)
            if (tryConnectSocketLocked()) {
                return true
            }
        }
        return false
    }

    private fun tryConnectSocketLocked(): Boolean {
        val candidate = LocalSocket()
        return try {
            candidate.connect(
                LocalSocketAddress(RootDaemonServer.SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT),
            )
            val initialTimeout = TIMEOUT_INPUT_MS.toInt()
            candidate.soTimeout = initialTimeout
            socket = candidate
            currentSoTimeoutMs = initialTimeout
            reader = BufferedReader(
                InputStreamReader(candidate.inputStream, Charsets.UTF_8),
                READ_BUFFER_SIZE,
            )
            writer = BufferedWriter(
                OutputStreamWriter(candidate.outputStream, Charsets.UTF_8),
                WRITE_BUFFER_SIZE,
            )
            true
        } catch (_: Throwable) {
            try {
                candidate.close()
            } catch (_: Throwable) {
            }
            false
        }
    }

    private suspend fun spawnDaemonProcess(): Boolean = withContext(Dispatchers.IO) {
        val apkPath = appContext.applicationInfo.sourceDir
        if (apkPath.isNullOrBlank()) return@withContext false
        val escapedApk = apkPath.replace("'", "'\\''")
        val myUid = Process.myUid()
        val cmd = "CLASSPATH='$escapedApk' nohup app_process / ${RootDaemonServer::class.java.name} " +
            "--allowed-uid $myUid >/dev/null 2>&1 &"
        val (exitCode, _) = RootDetector.runSuCommand(cmd, timeoutMs = 5_000L)
        exitCode == 0
    }

    private fun disconnectLocked() {
        try {
            reader?.close()
        } catch (_: Throwable) {
        }
        try {
            writer?.close()
        } catch (_: Throwable) {
        }
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        reader = null
        writer = null
        socket = null
        currentSoTimeoutMs = -1
    }

    companion object {
        private const val DEFAULT_MAX_LONG_EDGE = 960
        private const val DEFAULT_JPEG_QUALITY = 65
        private const val TIMEOUT_CAPTURE_MS = 15_000L
        private const val TIMEOUT_INPUT_MS = 10_000L
        private const val TIMEOUT_PING_MS = 3_000L
        private const val DAEMON_START_TIMEOUT_MS = 4_000L
        private const val SPAWN_POLL_FAST_MS = 40L
        private const val SPAWN_POLL_MEDIUM_MS = 60L
        private const val SPAWN_POLL_SLOW_MS = 100L
        private const val READ_BUFFER_SIZE = 64 * 1024
        private const val WRITE_BUFFER_SIZE = 4 * 1024
    }
}
