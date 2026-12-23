// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.root

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import io.bk.nekodive.engine.EngineImageCodec
import io.bk.nekodive.engine.PrivilegedCapture
import org.json.JSONObject
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.reflect.Method
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.system.exitProcess

object RootDaemonServer {

    const val SOCKET_NAME = "nekodive_root_daemon_v1"

    private const val INJECT_MODE_WAIT_FOR_FINISH = 2
    private const val INJECT_MODE_ASYNC = 0

    private data class ActiveDrag(
        val dragId: String,
        val downTime: Long,
        var lastX: Float,
        var lastY: Float,
    )

    private val running = AtomicBoolean(true)
    private val dragLock = Any()

    @Volatile
    private var activeDrag: ActiveDrag? = null

    @Volatile
    private var cachedInputManager: Any? = null

    @Volatile
    private var cachedInjectMethod: Method? = null

    @Volatile
    private var inputReflectionFailed = false

    @Volatile
    private var cachedDisplayIdSetter: Method? = null

    private val virtualDisplayLock = Any()
    private var virtualDisplay: VirtualDisplay? = null
    private var virtualImageReader: ImageReader? = null
    private var virtualDisplayId: Int = Display.INVALID_DISPLAY
    private var virtualWidth: Int = 0
    private var virtualHeight: Int = 0
    private var lastVirtualBitmap: Bitmap? = null

    private val packageRegex = Regex("^[a-zA-Z0-9_.]+$")

    @JvmStatic
    fun main(args: Array<String>) {
        var socketName = SOCKET_NAME
        var allowedUid = -1

        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--socket" -> if (i + 1 < args.size) {
                    socketName = args[++i]
                }
                "--allowed-uid" -> if (i + 1 < args.size) {
                    allowedUid = args[++i].toIntOrNull() ?: -1
                }
            }
            i++
        }

        try {
            HiddenApiBypass.addHiddenApiExemptions("")
        } catch (_: Throwable) {
            // HiddenApiBypass may fail on non-standard runtimes; shell fallbacks remain active.
        }

        val serverSocket = try {
            LocalServerSocket(socketName)
        } catch (t: Throwable) {
            System.err.println("nekodive-root-daemon: failed to bind $socketName: ${t.message}")
            exitProcess(1)
        }

        try {
            while (running.get()) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                if (!isPeerAllowed(client, allowedUid)) {
                    try {
                        client.close()
                    } catch (_: Throwable) {
                    }
                    continue
                }
                handleClient(client, serverSocket)
            }
        } finally {
            releaseActiveDrag()
            releaseVirtualDisplay()
            try {
                serverSocket.close()
            } catch (_: Throwable) {
            }
        }
        exitProcess(0)
    }

    private fun isPeerAllowed(socket: LocalSocket, allowedUid: Int): Boolean {
        return try {
            val uid = socket.peerCredentials.uid
            uid == 0 || uid == 2000 || (allowedUid > 0 && uid == allowedUid)
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleClient(client: LocalSocket, serverSocket: LocalServerSocket) {
        try {
            val reader = BufferedReader(InputStreamReader(client.inputStream, Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.outputStream, Charsets.UTF_8))
            while (running.get()) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val response = dispatchRpc(line, serverSocket)
                writer.write(response.toString())
                writer.newLine()
                writer.flush()
                if (!running.get()) break
            }
        } catch (_: Throwable) {
            // Client disconnected or timed out.
        } finally {
            releaseActiveDrag()
            try {
                client.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun dispatchRpc(rawLine: String, serverSocket: LocalServerSocket): JSONObject {
        val request = try {
            JSONObject(rawLine)
        } catch (t: Throwable) {
            return errorResponse(0L, "invalid_json: ${t.message}")
        }

        val id = request.optLong("id", 0L)
        val method = request.optString("method", "")
        val params = request.optJSONObject("params") ?: JSONObject()

        return try {
            when (method) {
                "ping" -> okResponse(
                    id,
                    JSONObject()
                        .put("pong", true)
                        .put("uid", Process.myUid())
                        .put("pid", Process.myPid())
                        .put("sdk", Build.VERSION.SDK_INT),
                )

                "capture_jpeg" -> handleCaptureJpeg(id, params)
                "tap" -> handleTap(id, params)
                "swipe" -> handleSwipe(id, params)
                "drag_start" -> handleDragStart(id, params)
                "drag_move" -> handleDragMove(id, params)
                "drag_end" -> handleDragEnd(id, params)
                "press_key" -> handlePressKey(id, params)
                "input_text" -> handleInputText(id, params)
                "launch_package" -> handleLaunchPackage(id, params)
                "get_top_component" -> handleGetTopComponent(id)
                "grant_self_permissions" -> handleGrantSelfPermissions(id, params)
                "create_virtual_display" -> handleCreateVirtualDisplay(id, params)
                "release_virtual_display" -> {
                    val released = releaseVirtualDisplay()
                    okResponse(id, JSONObject().put("released", released))
                }
                "end_turn" -> {
                    val released = releaseActiveDrag()
                    okResponse(id, JSONObject().put("releasedDrag", released))
                }
                "shutdown" -> {
                    releaseActiveDrag()
                    releaseVirtualDisplay()
                    running.set(false)
                    try {
                        serverSocket.close()
                    } catch (_: Throwable) {
                    }
                    okResponse(id, JSONObject().put("shuttingDown", true))
                }
                else -> errorResponse(id, "unknown_method:$method")
            }
        } catch (t: Throwable) {
            errorResponse(id, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun handleCaptureJpeg(id: Long, params: JSONObject): JSONObject {
        val maxLongEdge = params.optInt("maxLongEdge", 1280)
        val quality = params.optInt("quality", 78)
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)

        val captured = if (displayId != Display.DEFAULT_DISPLAY && displayId == virtualDisplayId) {
            captureVirtualBitmap() ?: PrivilegedCapture.captureDisplayBitmap(displayId)
        } else {
            PrivilegedCapture.captureDisplayBitmap(displayId)
        } ?: return errorResponse(id, "capture_failed")

        val frame = try {
            EngineImageCodec.encodeBitmapToJpeg(captured.bitmap, maxLongEdge, quality)
        } finally {
            captured.bitmap.recycle()
        }

        val b64 = Base64.encodeToString(frame.jpegBytes, Base64.NO_WRAP)
        return okResponse(
            id,
            JSONObject()
                .put("jpegBase64", b64)
                .put("imageWidth", frame.imageWidth)
                .put("imageHeight", frame.imageHeight)
                .put("physicalWidth", frame.physicalWidth)
                .put("physicalHeight", frame.physicalHeight)
                .put("displayId", displayId)
                .put("method", captured.method),
        )
    }

    private fun handleTap(id: Long, params: JSONObject): JSONObject {
        val x = params.optDouble("x", -1.0).toFloat()
        val y = params.optDouble("y", -1.0).toFloat()
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)
        if (x < 0f || y < 0f) return errorResponse(id, "invalid_coordinates")

        val injected = injectTapMotion(x, y, displayId)
        if (injected) {
            return okResponse(id, JSONObject().put("method", "input_manager"))
        }
        val cmd = buildList {
            add("input")
            if (displayId != Display.DEFAULT_DISPLAY) {
                add("-d")
                add(displayId.toString())
            }
            add("tap")
            add(x.roundToInt().toString())
            add(y.roundToInt().toString())
        }
        val (code, out) = runCommand(cmd, 8_000L)
        return if (code == 0) {
            okResponse(id, JSONObject().put("method", "shell"))
        } else {
            errorResponse(id, "tap_failed:$out")
        }
    }

    private fun handleSwipe(id: Long, params: JSONObject): JSONObject {
        val x1 = params.optDouble("x1", -1.0).toFloat()
        val y1 = params.optDouble("y1", -1.0).toFloat()
        val x2 = params.optDouble("x2", -1.0).toFloat()
        val y2 = params.optDouble("y2", -1.0).toFloat()
        val durationMs = params.optLong("durationMs", 320L).coerceIn(40L, 10_000L)
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)
        if (x1 < 0f || y1 < 0f || x2 < 0f || y2 < 0f) return errorResponse(id, "invalid_coordinates")

        if (injectSwipeMotion(x1, y1, x2, y2, durationMs, displayId)) {
            return okResponse(id, JSONObject().put("method", "input_manager"))
        }
        val cmd = buildList {
            add("input")
            if (displayId != Display.DEFAULT_DISPLAY) {
                add("-d")
                add(displayId.toString())
            }
            add("swipe")
            add(x1.roundToInt().toString())
            add(y1.roundToInt().toString())
            add(x2.roundToInt().toString())
            add(y2.roundToInt().toString())
            add(durationMs.toString())
        }
        val (code, out) = runCommand(cmd, durationMs + 8_000L)
        return if (code == 0) {
            okResponse(id, JSONObject().put("method", "shell"))
        } else {
            errorResponse(id, "swipe_failed:$out")
        }
    }

    private fun handleDragStart(id: Long, params: JSONObject): JSONObject {
        val x = params.optDouble("x", -1.0).toFloat()
        val y = params.optDouble("y", -1.0).toFloat()
        if (x < 0f || y < 0f) return errorResponse(id, "invalid_coordinates")
        val dragId = params.optString("drag_id", "").ifBlank { UUID.randomUUID().toString() }

        synchronized(dragLock) {
            releaseActiveDragLocked()
            val downTime = SystemClock.uptimeMillis()
            val ok = injectTouchEvent(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, INJECT_MODE_WAIT_FOR_FINISH)
            if (!ok) return errorResponse(id, "drag_start_inject_failed")
            activeDrag = ActiveDrag(dragId = dragId, downTime = downTime, lastX = x, lastY = y)
        }
        return okResponse(id, JSONObject().put("drag_id", dragId))
    }

    private fun handleDragMove(id: Long, params: JSONObject): JSONObject {
        val dragId = params.optString("drag_id", "")
        val x = params.optDouble("x", -1.0).toFloat()
        val y = params.optDouble("y", -1.0).toFloat()
        if (x < 0f || y < 0f) return errorResponse(id, "invalid_coordinates")

        synchronized(dragLock) {
            val current = activeDrag
            if (current == null || (dragId.isNotEmpty() && current.dragId != dragId)) {
                return errorResponse(id, "no_matching_active_drag")
            }
            val now = SystemClock.uptimeMillis()
            val ok = injectTouchEvent(current.downTime, now, MotionEvent.ACTION_MOVE, x, y, INJECT_MODE_ASYNC)
            if (!ok) return errorResponse(id, "drag_move_inject_failed")
            current.lastX = x
            current.lastY = y
            return okResponse(id, JSONObject().put("drag_id", current.dragId))
        }
    }

    private fun handleDragEnd(id: Long, params: JSONObject): JSONObject {
        val dragId = params.optString("drag_id", "")
        val cancel = params.optBoolean("cancel", false)

        synchronized(dragLock) {
            val current = activeDrag
            if (current == null || (dragId.isNotEmpty() && current.dragId != dragId)) {
                return okResponse(id, JSONObject().put("released", false))
            }
            val x = if (params.has("x")) params.optDouble("x", current.lastX.toDouble()).toFloat() else current.lastX
            val y = if (params.has("y")) params.optDouble("y", current.lastY.toDouble()).toFloat() else current.lastY
            val action = if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
            val now = SystemClock.uptimeMillis()
            injectTouchEvent(current.downTime, now, action, x, y, INJECT_MODE_WAIT_FOR_FINISH)
            activeDrag = null
            return okResponse(id, JSONObject().put("drag_id", current.dragId).put("released", true))
        }
    }

    private fun handlePressKey(id: Long, params: JSONObject): JSONObject {
        val keyCode = params.optInt("keyCode", -1)
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)
        if (keyCode <= 0) return errorResponse(id, "invalid_keycode")

        if (injectKeyPress(keyCode, displayId)) {
            return okResponse(id, JSONObject().put("method", "input_manager"))
        }
        val cmd = buildList {
            add("input")
            if (displayId != Display.DEFAULT_DISPLAY) {
                add("-d")
                add(displayId.toString())
            }
            add("keyevent")
            add(keyCode.toString())
        }
        val (code, out) = runCommand(cmd, 8_000L)
        return if (code == 0) {
            okResponse(id, JSONObject().put("method", "shell"))
        } else {
            errorResponse(id, "press_key_failed:$out")
        }
    }

    private fun handleInputText(id: Long, params: JSONObject): JSONObject {
        val text = params.optString("text", "")
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)
        if (text.isEmpty()) return okResponse(id, JSONObject().put("injected", true))
        if (text.any { it.code < 32 || it.code > 126 }) {
            return errorResponse(id, "non_ascii_requires_accessibility")
        }
        val encoded = text.replace(" ", "%s")
        val cmd = buildList {
            add("input")
            if (displayId != Display.DEFAULT_DISPLAY) {
                add("-d")
                add(displayId.toString())
            }
            add("text")
            add(encoded)
        }
        val (code, out) = runCommand(cmd, 8_000L)
        return if (code == 0) {
            okResponse(id, JSONObject().put("injected", true))
        } else {
            errorResponse(id, "input_text_failed:$out")
        }
    }

    private fun handleLaunchPackage(id: Long, params: JSONObject): JSONObject {
        val pkg = params.optString("package", params.optString("pkg", "")).trim()
        val displayId = params.optInt("displayId", Display.DEFAULT_DISPLAY)
        if (pkg.isEmpty() || !packageRegex.matches(pkg)) {
            return errorResponse(id, "invalid_package")
        }
        val resolved = runCommand(
            listOf("cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", pkg),
            6_000L,
        )
        if (resolved.first == 0) {
            val component = resolved.second.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.contains('/') && !it.startsWith("priority=") }
            if (!component.isNullOrBlank()) {
                val startCmd = buildList {
                    add("am")
                    add("start")
                    if (displayId != Display.DEFAULT_DISPLAY) {
                        add("--display")
                        add(displayId.toString())
                    }
                    add("-n")
                    add(component)
                    add("--activity-clear-top")
                }
                val started = runCommand(startCmd, 8_000L)
                if (started.first == 0 && !started.second.contains("Error:", ignoreCase = true)) {
                    return okResponse(id, JSONObject().put("component", component).put("displayId", displayId))
                }
            }
        }
        val monkey = runCommand(
            listOf("monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1"),
            8_000L,
        )
        return if (monkey.first == 0) {
            okResponse(id, JSONObject().put("method", "monkey"))
        } else {
            errorResponse(id, "launch_failed:${monkey.second}")
        }
    }

    private fun handleGetTopComponent(id: Long): JSONObject {
        val actOut = runCommand(listOf("dumpsys", "activity", "activities"), 6_000L)
        val fromAct = if (actOut.first == 0) PrivilegedCapture.parseTopComponent(actOut.second) else null
        val component = fromAct ?: run {
            val winOut = runCommand(listOf("dumpsys", "window", "displays"), 6_000L)
            if (winOut.first == 0) PrivilegedCapture.parseTopComponent(winOut.second) else null
        }
        return okResponse(id, JSONObject().put("component", component ?: JSONObject.NULL))
    }

    private fun handleGrantSelfPermissions(id: Long, params: JSONObject): JSONObject {
        val pkg = params.optString("package", "").trim()
        val a11yComponent = params.optString("accessibilityComponent", "").trim()

        var a11yOk = false
        if (a11yComponent.contains('/')) {
            val existingRaw = runCommand(
                listOf("settings", "get", "secure", "enabled_accessibility_services"),
                5_000L,
            ).second.trim()
            val services = existingRaw
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                ?.split(':')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toMutableList()
                ?: mutableListOf()
            val normalizedTarget = normalizeComponent(a11yComponent)
            if (services.none { normalizeComponent(it) == normalizedTarget }) {
                services.add(a11yComponent)
            }
            val putList = runCommand(
                listOf("settings", "put", "secure", "enabled_accessibility_services", services.joinToString(":")),
                5_000L,
            )
            val putEnabled = runCommand(
                listOf("settings", "put", "secure", "accessibility_enabled", "1"),
                5_000L,
            )
            a11yOk = putList.first == 0 && putEnabled.first == 0
        }

        var overlayOk = false
        if (pkg.isNotEmpty() && packageRegex.matches(pkg)) {
            overlayOk = runCommand(
                listOf("appops", "set", pkg, "SYSTEM_ALERT_WINDOW", "allow"),
                5_000L,
            ).first == 0
            // Best-effort notification grant; ignore failure on ROMs restricting pm grant.
            runCommand(listOf("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS"), 5_000L)
        }

        return okResponse(
            id,
            JSONObject()
                .put("accessibilityEnabled", a11yOk)
                .put("overlayGranted", overlayOk),
        )
    }

    private fun releaseActiveDrag(): Boolean {
        synchronized(dragLock) {
            return releaseActiveDragLocked()
        }
    }

    private fun releaseActiveDragLocked(): Boolean {
        val current = activeDrag ?: return false
        activeDrag = null
        val now = SystemClock.uptimeMillis()
        injectTouchEvent(current.downTime, now, MotionEvent.ACTION_CANCEL, current.lastX, current.lastY, INJECT_MODE_WAIT_FOR_FINISH)
        return true
    }

    private fun handleCreateVirtualDisplay(id: Long, params: JSONObject): JSONObject {
        val reqW = params.optInt("width", 1080).coerceIn(320, 4096)
        val reqH = params.optInt("height", 1920).coerceIn(320, 4096)
        val reqDpi = params.optInt("densityDpi", 420).coerceIn(120, 640)

        synchronized(virtualDisplayLock) {
            val existing = virtualDisplay
            if (existing != null && virtualDisplayId > 0 && virtualWidth == reqW && virtualHeight == reqH) {
                return okResponse(
                    id,
                    JSONObject()
                        .put("displayId", virtualDisplayId)
                        .put("width", virtualWidth)
                        .put("height", virtualHeight)
                        .put("densityDpi", reqDpi),
                )
            }
            releaseVirtualDisplayLocked()

            val reader = ImageReader.newInstance(reqW, reqH, PixelFormat.RGBA_8888, 2)
            val created = try {
                createSystemVirtualDisplay("NekoDive-Virtual", reqW, reqH, reqDpi, reader.surface)
            } catch (t: Throwable) {
                reader.close()
                return errorResponse(id, "virtual_display_failed:${t.javaClass.simpleName}:${t.message}")
            }
            if (created == null) {
                reader.close()
                return errorResponse(id, "virtual_display_returned_null")
            }
            val displayId = created.display?.displayId ?: Display.INVALID_DISPLAY
            if (displayId <= 0) {
                created.release()
                reader.close()
                return errorResponse(id, "invalid_virtual_display_id:$displayId")
            }
            virtualDisplay = created
            virtualImageReader = reader
            virtualDisplayId = displayId
            virtualWidth = reqW
            virtualHeight = reqH
            return okResponse(
                id,
                JSONObject()
                    .put("displayId", displayId)
                    .put("width", reqW)
                    .put("height", reqH)
                    .put("densityDpi", reqDpi),
            )
        }
    }

    private fun createSystemVirtualDisplay(
        name: String,
        width: Int,
        height: Int,
        densityDpi: Int,
        surface: android.view.Surface,
    ): VirtualDisplay? {
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH or
            VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT or
            VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL or
            VIRTUAL_DISPLAY_FLAG_TRUSTED or
            VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP

        val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
        val dmg = dmgClass.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
            ?: return null
        val vdcClass = Class.forName("android.hardware.display.VirtualDisplayConfig")
        val builderClass = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
        val builder = builderClass.getDeclaredConstructor(
            String::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }.newInstance(name, width, height, densityDpi)
        builderClass.getMethod("setFlags", Int::class.javaPrimitiveType).invoke(builder, flags)
        builderClass.getMethod("setSurface", android.view.Surface::class.java).invoke(builder, surface)
        val config = builderClass.getMethod("build").invoke(builder)

        // Obtain a system Context lazily only when creating a virtual display in the root daemon.
        val context = resolveDaemonContext()
        val methods = dmgClass.declaredMethods.filter { it.name == "createVirtualDisplay" }
        for (m in methods) {
            val pt = m.parameterTypes
            if (pt.size == 5 && pt[0] == android.content.Context::class.java && pt[2] == vdcClass) {
                m.isAccessible = true
                return m.invoke(dmg, context, null, config, null, null) as? VirtualDisplay
            }
            if (pt.size == 4 && pt[0] == android.content.Context::class.java && pt[1] == vdcClass) {
                m.isAccessible = true
                return m.invoke(dmg, context, config, null, null) as? VirtualDisplay
            }
        }
        val dm = context?.getSystemService(DisplayManager::class.java)
        return dm?.createVirtualDisplay(name, width, height, densityDpi, surface, flags)
    }

    private fun resolveDaemonContext(): android.content.Context? {
        return try {
            val atClass = Class.forName("android.app.ActivityThread")
            val current = atClass.getDeclaredMethod("currentActivityThread")
                .apply { isAccessible = true }
                .invoke(null)
            val thread = current ?: run {
                if (android.os.Looper.getMainLooper() == null) {
                    @Suppress("DEPRECATION")
                    android.os.Looper.prepareMainLooper()
                }
                atClass.getDeclaredMethod("systemMain")
                    .apply { isAccessible = true }
                    .invoke(null)
            }
            atClass.getDeclaredMethod("getSystemContext")
                .apply { isAccessible = true }
                .invoke(thread) as? android.content.Context
        } catch (_: Throwable) {
            null
        }
    }

    private fun captureVirtualBitmap(): io.bk.nekodive.engine.PrivilegedBitmapResult? {
        synchronized(virtualDisplayLock) {
            val reader = virtualImageReader ?: return null
            val image = try {
                reader.acquireLatestImage()
            } catch (_: Throwable) {
                null
            }
            if (image != null) {
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * image.width
                    val padded = Bitmap.createBitmap(
                        image.width + rowPadding / pixelStride,
                        image.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    padded.copyPixelsFromBuffer(buffer)
                    val cropped = if (padded.width != image.width) {
                        Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also {
                            padded.recycle()
                        }
                    } else {
                        padded
                    }
                    lastVirtualBitmap?.recycle()
                    lastVirtualBitmap = cropped.copy(Bitmap.Config.ARGB_8888, false)
                    return io.bk.nekodive.engine.PrivilegedBitmapResult(cropped, "virtual_image_reader")
                } catch (_: Throwable) {
                    // Fall through to cached frame or screencap fallback.
                } finally {
                    image.close()
                }
            }
            val cached = lastVirtualBitmap
            if (cached != null && !cached.isRecycled) {
                return io.bk.nekodive.engine.PrivilegedBitmapResult(
                    cached.copy(Bitmap.Config.ARGB_8888, false),
                    "virtual_image_cached",
                )
            }
            return null
        }
    }

    private fun releaseVirtualDisplay(): Boolean {
        synchronized(virtualDisplayLock) {
            return releaseVirtualDisplayLocked()
        }
    }

    private fun releaseVirtualDisplayLocked(): Boolean {
        val had = virtualDisplay != null || virtualImageReader != null
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        try {
            virtualImageReader?.close()
        } catch (_: Throwable) {
        }
        lastVirtualBitmap?.recycle()
        lastVirtualBitmap = null
        virtualDisplay = null
        virtualImageReader = null
        virtualDisplayId = Display.INVALID_DISPLAY
        virtualWidth = 0
        virtualHeight = 0
        return had
    }

    private fun injectTapMotion(x: Float, y: Float, displayId: Int): Boolean {
        val downTime = SystemClock.uptimeMillis()
        if (!injectTouchEvent(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, INJECT_MODE_WAIT_FOR_FINISH, displayId)) {
            return false
        }
        SystemClock.sleep(32L)
        val upTime = SystemClock.uptimeMillis()
        return injectTouchEvent(downTime, upTime, MotionEvent.ACTION_UP, x, y, INJECT_MODE_WAIT_FOR_FINISH, displayId)
    }

    private fun injectSwipeMotion(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        displayId: Int,
    ): Boolean {
        val downTime = SystemClock.uptimeMillis()
        if (!injectTouchEvent(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1, INJECT_MODE_WAIT_FOR_FINISH, displayId)) {
            return false
        }
        val steps = max(4, (durationMs / 16L).toInt()).coerceAtMost(90)
        val stepDelay = (durationMs / steps).coerceAtLeast(1L)
        for (step in 1 until steps) {
            SystemClock.sleep(stepDelay)
            val fraction = step.toFloat() / steps.toFloat()
            val cx = x1 + (x2 - x1) * fraction
            val cy = y1 + (y2 - y1) * fraction
            if (!injectTouchEvent(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, cx, cy, INJECT_MODE_ASYNC, displayId)) {
                injectTouchEvent(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, cx, cy, INJECT_MODE_WAIT_FOR_FINISH, displayId)
                return false
            }
        }
        SystemClock.sleep(stepDelay)
        return injectTouchEvent(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2, y2, INJECT_MODE_WAIT_FOR_FINISH, displayId)
    }

    private fun injectTouchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
        mode: Int,
        displayId: Int = Display.DEFAULT_DISPLAY,
    ): Boolean {
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        applyDisplayId(event, displayId)
        return try {
            injectInputEvent(event, mode)
        } finally {
            event.recycle()
        }
    }

    private fun injectKeyPress(keyCode: Int, displayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(
            now,
            now,
            KeyEvent.ACTION_DOWN,
            keyCode,
            0,
            0,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            0,
            InputDevice.SOURCE_KEYBOARD,
        )
        applyDisplayId(down, displayId)
        if (!injectInputEvent(down, INJECT_MODE_WAIT_FOR_FINISH)) return false
        val upTime = SystemClock.uptimeMillis()
        val up = KeyEvent(
            now,
            upTime,
            KeyEvent.ACTION_UP,
            keyCode,
            0,
            0,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            0,
            InputDevice.SOURCE_KEYBOARD,
        )
        applyDisplayId(up, displayId)
        return injectInputEvent(up, INJECT_MODE_WAIT_FOR_FINISH)
    }

    private fun applyDisplayId(event: InputEvent, displayId: Int) {
        if (displayId == Display.DEFAULT_DISPLAY) return
        try {
            val setter = cachedDisplayIdSetter ?: InputEvent::class.java.getMethod(
                "setDisplayId",
                Int::class.javaPrimitiveType,
            ).also { cachedDisplayIdSetter = it }
            setter.invoke(event, displayId)
        } catch (_: Throwable) {
            // Fall back silently if setDisplayId is unavailable on this runtime.
        }
    }

    private const val VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH = 1 shl 6
    private const val VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    private const val VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    private const val VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 shl 10
    private const val VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP = 1 shl 11

    private fun injectInputEvent(event: InputEvent, mode: Int): Boolean {
        if (inputReflectionFailed) return false
        val (manager, method) = resolveInputInjector() ?: run {
            inputReflectionFailed = true
            return false
        }
        return try {
            method.invoke(manager, event, mode) as? Boolean ?: false
        } catch (_: Throwable) {
            inputReflectionFailed = true
            false
        }
    }

    private fun resolveInputInjector(): Pair<Any, Method>? {
        val existingMgr = cachedInputManager
        val existingMethod = cachedInjectMethod
        if (existingMgr != null && existingMethod != null) {
            return existingMgr to existingMethod
        }

        // Android 14-17 moved getInstance()/injectInputEvent() to InputManagerGlobal; API 33 uses InputManager.
        val candidates = listOf(
            "android.hardware.input.InputManagerGlobal",
            "android.hardware.input.InputManager",
        )
        for (className in candidates) {
            try {
                val clazz = Class.forName(className)
                val getInstance = clazz.getDeclaredMethod("getInstance").apply { isAccessible = true }
                val instance = getInstance.invoke(null) ?: continue
                val inject = clazz.getDeclaredMethod(
                    "injectInputEvent",
                    InputEvent::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true }
                cachedInputManager = instance
                cachedInjectMethod = inject
                return instance to inject
            } catch (_: Throwable) {
                // Try next class candidate.
            }
        }
        return null
    }

    private fun runCommand(argv: List<String>, timeoutMs: Long): Pair<Int, String> {
        val process = try {
            ProcessBuilder(argv).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            return -1 to (t.message ?: "spawn failed")
        }
        val out = ByteArrayOutputStream(4096)
        val reader = Thread {
            try {
                process.inputStream.use { input ->
                    val buf = ByteArray(4096)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (out.size() < 256 * 1024) {
                            out.write(buf, 0, n)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        return try {
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(250L)
                return -1 to "timeout"
            }
            reader.join(500L)
            process.exitValue() to out.toString(Charsets.UTF_8.name())
        } catch (t: Throwable) {
            process.destroyForcibly()
            -1 to (t.message ?: "exec error")
        }
    }

    private fun normalizeComponent(raw: String): String {
        val slash = raw.indexOf('/')
        if (slash <= 0 || slash == raw.lastIndex) return raw
        val pkg = raw.substring(0, slash)
        val cls = raw.substring(slash + 1)
        val fullCls = if (cls.startsWith(".")) "$pkg$cls" else cls
        return "$pkg/$fullCls"
    }

    private fun okResponse(id: Long, result: JSONObject): JSONObject =
        JSONObject().put("id", id).put("ok", true).put("result", result)

    private fun errorResponse(id: Long, error: String): JSONObject =
        JSONObject().put("id", id).put("ok", false).put("error", error)
}
