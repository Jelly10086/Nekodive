// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.shizuku

import android.content.Context
import androidx.annotation.Keep
import io.bk.nekodive.engine.EngineImageCodec
import io.bk.nekodive.engine.PrivilegedCapture
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

class ShizukuUserService : IShizukuAgentService.Stub {

    @Keep
    constructor() : super() {
        exemptHiddenApisOnce()
    }

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super() {
        exemptHiddenApisOnce()
    }

    override fun ping(): Boolean = true

    override fun captureScreenJpeg(maxLongEdge: Int, quality: Int): ByteArray? {
        val captured = PrivilegedCapture.captureDisplayBitmap() ?: return null
        return try {
            EngineImageCodec.encodeBitmapToJpeg(
                source = captured.bitmap,
                maxLongEdge = maxLongEdge,
                quality = quality,
                maxBytes = MAX_BINDER_JPEG_BYTES,
            ).jpegBytes
        } finally {
            captured.bitmap.recycle()
        }
    }

    override fun tap(x: Int, y: Int): Boolean {
        return runCommand(listOf("input", "tap", x.toString(), y.toString()), 8_000L).first == 0
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        val dur = durationMs.coerceIn(1L, 10_000L)
        return runCommand(
            listOf("input", "swipe", x1.toString(), y1.toString(), x2.toString(), y2.toString(), dur.toString()),
            dur + 8_000L,
        ).first == 0
    }

    override fun pressKey(keyCode: Int): Boolean {
        return runCommand(listOf("input", "keyevent", keyCode.toString()), 8_000L).first == 0
    }

    override fun inputText(text: String?): Boolean {
        if (text.isNullOrEmpty()) return true
        // Android's `input text` shell utility only handles printable ASCII reliably.
        if (text.any { it.code < 32 || it.code > 126 }) return false
        val encoded = text.replace(" ", "%s")
        return runCommand(listOf("input", "text", encoded), 8_000L).first == 0
    }

    override fun launchPackage(pkg: String?): Boolean {
        val target = pkg?.trim().orEmpty()
        if (target.isEmpty() || !PACKAGE_REGEX.matches(target)) return false

        val resolved = runCommand(
            listOf("cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", target),
            6_000L,
        )
        if (resolved.first == 0) {
            val component = resolved.second.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.contains('/') && !it.startsWith("priority=") }
            if (!component.isNullOrBlank()) {
                val started = runCommand(
                    listOf("am", "start", "-n", component, "--activity-clear-top"),
                    8_000L,
                )
                if (started.first == 0 && !started.second.contains("Error:", ignoreCase = true)) {
                    return true
                }
            }
        }

        val monkey = runCommand(
            listOf("monkey", "-p", target, "-c", "android.intent.category.LAUNCHER", "1"),
            8_000L,
        )
        return monkey.first == 0
    }

    override fun getTopComponent(): String? {
        val actOut = runCommand(listOf("dumpsys", "activity", "activities"), 6_000L)
        if (actOut.first == 0) {
            PrivilegedCapture.parseTopComponent(actOut.second)?.let { return it }
        }
        val winOut = runCommand(listOf("dumpsys", "window", "displays"), 6_000L)
        if (winOut.first == 0) {
            PrivilegedCapture.parseTopComponent(winOut.second)?.let { return it }
        }
        return null
    }

    override fun enableAccessibility(componentName: String?): Boolean {
        val target = componentName?.trim().orEmpty()
        if (target.isEmpty() || !target.contains('/')) return false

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

        val normalizedTarget = normalizeComponent(target)
        val alreadyPresent = services.any { normalizeComponent(it) == normalizedTarget }
        if (!alreadyPresent) {
            services.add(target)
        }

        val putServices = runCommand(
            listOf("settings", "put", "secure", "enabled_accessibility_services", services.joinToString(":")),
            5_000L,
        )
        val putEnabled = runCommand(
            listOf("settings", "put", "secure", "accessibility_enabled", "1"),
            5_000L,
        )
        return putServices.first == 0 && putEnabled.first == 0
    }

    override fun destroy() {
        exitProcess(0)
    }

    private fun runCommand(argv: List<String>, timeoutMs: Long): Pair<Int, String> {
        val process = try {
            ProcessBuilder(argv).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            return -1 to (t.message ?: "spawn failed")
        }
        return try {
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
                    // Process stream closed.
                }
            }
            reader.start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(300L)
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

    companion object {
        private const val MAX_BINDER_JPEG_BYTES = 480 * 1024
        private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9_.]+$")

        @Volatile
        private var hiddenApiExempted = false

        private fun exemptHiddenApisOnce() {
            if (hiddenApiExempted) return
            hiddenApiExempted = true
            try {
                HiddenApiBypass.addHiddenApiExemptions("")
            } catch (_: Throwable) {
                // Hidden API bypass is best-effort inside Shizuku shell process.
            }
        }
    }
}
