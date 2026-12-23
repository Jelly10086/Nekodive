// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.model.skydive

import android.content.Context
import android.view.KeyEvent
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.overlay.OverlayStateBus
import kotlinx.coroutines.delay

internal class SkydiveCommandExecutor(
    private val context: Context,
    private val executionRouter: ExecutionRouter,
    private val geometryProvider: () -> SkydiveGeometry,
) {
    private var cursorVideoX = 0f
    private var cursorVideoY = 0f
    private var cursorInitialized = false

    suspend fun execute(command: SkydiveCommand): Result<String> {
        val geom = geometryProvider()
        if (!cursorInitialized) {
            cursorVideoX = geom.videoWidth / 2f
            cursorVideoY = geom.videoHeight / 2f
            cursorInitialized = true
        }
        return when (command) {
            is SkydiveCommand.Move -> {
                val nx = command.x.resolve(cursorVideoX, geom.videoWidth.toFloat())
                val ny = command.y.resolve(cursorVideoY, geom.videoHeight.toFloat())
                cursorVideoX = nx
                cursorVideoY = ny
                val (px, py) = geom.videoToPhysical(nx, ny)
                OverlayStateBus.showPointer(px, py, clickPulse = false)
                Result.success("move (${px.toInt()}, ${py.toInt()})")
            }

            is SkydiveCommand.Click -> {
                val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                cursorVideoX = tx
                cursorVideoY = ty
                val (px, py) = geom.videoToPhysical(tx, ty)
                val ok = if (command.button == "right") {
                    executionRouter.longPress(px, py, durationMs = 600L)
                } else {
                    executionRouter.tap(px, py)
                }
                if (ok) Result.success("${command.button}_click (${px.toInt()}, ${py.toInt()})")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.LongPress -> {
                val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                cursorVideoX = tx
                cursorVideoY = ty
                val (px, py) = geom.videoToPhysical(tx, ty)
                val ms = (command.durationMs ?: 600L).coerceIn(300L, 3_000L)
                val ok = executionRouter.longPress(px, py, durationMs = ms)
                if (ok) Result.success("long_press (${px.toInt()}, ${py.toInt()})")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.Drag -> {
                val (sx, sy) = geom.videoToPhysical(cursorVideoX, cursorVideoY)
                val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                cursorVideoX = tx
                cursorVideoY = ty
                val (ex, ey) = geom.videoToPhysical(tx, ty)
                val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = 360L)
                if (ok) Result.success("drag (${sx.toInt()},${sy.toInt()})->(${ex.toInt()},${ey.toInt()})")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.Scroll -> {
                val ax = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: (geom.videoWidth / 2f)
                val ay = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: (geom.videoHeight / 2f)
                val dx = command.dx?.resolveDelta() ?: 0f
                val dy = command.dy?.resolveDelta() ?: 0f
                val clampedDx = dx.coerceIn(-geom.videoWidth * 0.7f, geom.videoWidth * 0.7f)
                val clampedDy = dy.coerceIn(-geom.videoHeight * 0.7f, geom.videoHeight * 0.7f)
                val (sx, sy) = geom.videoToPhysical(ax, ay)
                val (ex, ey) = geom.videoToPhysical(
                    (ax - clampedDx).coerceIn(0f, geom.videoWidth.toFloat()),
                    (ay - clampedDy).coerceIn(0f, geom.videoHeight.toFloat()),
                )
                val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = 320L)
                if (ok) Result.success("scroll dx=${dx.toInt()} dy=${dy.toInt()}")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.Fling -> {
                val ax = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: (geom.videoWidth / 2f)
                val ay = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: (geom.videoHeight / 2f)
                val dx = command.dx?.resolveDelta() ?: 0f
                val dy = command.dy?.resolveDelta() ?: 0f
                val (sx, sy) = geom.videoToPhysical(ax, ay)
                val (ex, ey) = geom.videoToPhysical(
                    (ax + dx).coerceIn(0f, geom.videoWidth.toFloat()),
                    (ay + dy).coerceIn(0f, geom.videoHeight.toFloat()),
                )
                val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = (command.durationMs ?: 220L).coerceIn(80L, 1200L))
                if (ok) Result.success("fling dx=${dx.toInt()} dy=${dy.toInt()}")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.Sleep -> {
                delay(command.ms)
                Result.success("sleep ${command.ms}ms")
            }

            is SkydiveCommand.Text -> {
                if (command.text.isEmpty()) {
                    Result.success("text empty")
                } else {
                    val ok = executionRouter.typeText(command.text)
                    if (ok) Result.success("text (${command.text.length} chars)")
                    else Result.failure(IllegalStateException("text_input_failed"))
                }
            }

            is SkydiveCommand.Press -> executePress(command)
            is SkydiveCommand.Hotkey -> executeHotkey(command.name)
            is SkydiveCommand.Gesture -> executeGesture(command.name)
            is SkydiveCommand.LaunchApp -> executeLaunchApp(command.app)

            is SkydiveCommand.Hold,
            is SkydiveCommand.Release,
            SkydiveCommand.Wait,
            is SkydiveCommand.Label,
            is SkydiveCommand.NoOp,
            -> Result.success("noop")

            SkydiveCommand.Stop -> Result.success("stop")
            SkydiveCommand.Hangup -> Result.success("hangup")
            is SkydiveCommand.Invalid -> Result.failure(IllegalStateException(command.reason))
            is SkydiveCommand.Unknown -> Result.failure(IllegalStateException("unsupported_command"))
        }
    }

    private suspend fun executePress(command: SkydiveCommand.Press): Result<String> {
        val raw = command.key ?: command.name ?: command.character
        if (raw.isNullOrBlank()) return Result.failure(IllegalStateException("missing_key"))
        if (command.character != null && command.key == null && command.name == null && raw.length == 1) {
            val ok = executionRouter.typeText(raw)
            return if (ok) Result.success("char $raw") else Result.failure(IllegalStateException("text_input_failed"))
        }
        val keyCode = when (raw.trim().lowercase()) {
            "escape", "esc", "back" -> KeyEvent.KEYCODE_BACK
            "home" -> KeyEvent.KEYCODE_HOME
            "recents", "app_switch", "overview" -> KeyEvent.KEYCODE_APP_SWITCH
            "enter", "return" -> KeyEvent.KEYCODE_ENTER
            "backspace", "delete" -> KeyEvent.KEYCODE_DEL
            "tab" -> KeyEvent.KEYCODE_TAB
            "space" -> KeyEvent.KEYCODE_SPACE
            "up", "arrowup" -> KeyEvent.KEYCODE_DPAD_UP
            "down", "arrowdown" -> KeyEvent.KEYCODE_DPAD_DOWN
            "left", "arrowleft" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right", "arrowright" -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> ExecutionRouter.resolveKeyCode(raw)
        } ?: return Result.failure(IllegalStateException("unsupported_key"))
        val ok = executionRouter.pressKey(keyCode)
        return if (ok) Result.success("press $raw") else Result.failure(IllegalStateException("key_failed"))
    }

    private suspend fun executeHotkey(name: String): Result<String> {
        val keyCode = when (name) {
            "back" -> KeyEvent.KEYCODE_BACK
            "home" -> KeyEvent.KEYCODE_HOME
            "recents", "overview" -> KeyEvent.KEYCODE_APP_SWITCH
            "copy" -> KeyEvent.KEYCODE_COPY
            "paste" -> KeyEvent.KEYCODE_PASTE
            "cut" -> KeyEvent.KEYCODE_CUT
            "select_all" -> return Result.failure(IllegalStateException("unsupported_hotkey"))
            "undo", "redo" -> return Result.failure(IllegalStateException("unsupported_hotkey"))
            else -> return Result.failure(IllegalStateException("unsupported_hotkey"))
        }
        val ok = executionRouter.pressKey(keyCode)
        return if (ok) Result.success("hotkey $name") else Result.failure(IllegalStateException("hotkey_failed"))
    }

    private suspend fun executeGesture(name: String): Result<String> = when (name.trim().lowercase()) {
        "back" -> if (executionRouter.pressKey(KeyEvent.KEYCODE_BACK)) Result.success("gesture back")
        else Result.failure(IllegalStateException("gesture_failed"))
        "home" -> if (executionRouter.pressKey(KeyEvent.KEYCODE_HOME)) Result.success("gesture home")
        else Result.failure(IllegalStateException("gesture_failed"))
        "recents", "overview" -> if (executionRouter.pressKey(KeyEvent.KEYCODE_APP_SWITCH)) Result.success("gesture recents")
        else Result.failure(IllegalStateException("gesture_failed"))
        "notifications" -> if (executionRouter.pressKey(KeyEvent.KEYCODE_NOTIFICATION)) Result.success("gesture notifications")
        else Result.failure(IllegalStateException("gesture_failed"))
        "quick_settings" -> {
            val ok = io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService.instance
                ?.performGlobalActionByName("QUICK_SETTINGS")?.ok == true
            if (ok) Result.success("gesture quick_settings") else Result.failure(IllegalStateException("gesture_failed"))
        }
        "dismiss_notifications", "close_notifications" -> {
            val ok = io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService.instance
                ?.performGlobalActionByName("DISMISS_NOTIFICATION_SHADE")?.ok == true
            if (ok) Result.success("gesture dismiss_notifications") else Result.failure(IllegalStateException("gesture_failed"))
        }
        "screenshot", "take_screenshot" -> {
            val ok = io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService.instance
                ?.performGlobalActionByName("TAKE_SCREENSHOT")?.ok == true
            if (ok) Result.success("gesture screenshot") else Result.failure(IllegalStateException("gesture_failed"))
        }
        else -> Result.failure(IllegalStateException("unsupported_gesture"))
    }

    private suspend fun executeLaunchApp(rawApp: String): Result<String> {
        val trimmed = rawApp.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalStateException("empty_app"))
        val pkg = if (trimmed.contains('.') && context.packageManager.getLaunchIntentForPackage(trimmed) != null) {
            trimmed
        } else {
            resolvePackageByLabel(trimmed) ?: trimmed
        }
        val ok = executionRouter.launchApp(pkg)
        return if (ok) Result.success("launch $pkg") else Result.failure(IllegalStateException("app_not_found"))
    }

    private fun resolvePackageByLabel(query: String): String? {
        val pm = context.packageManager
        val apps = runCatching { pm.getInstalledApplications(0) }.getOrNull().orEmpty()
        val match = apps.firstOrNull { info ->
            pm.getApplicationLabel(info).toString().equals(query, ignoreCase = true)
        } ?: apps.firstOrNull { info ->
            pm.getApplicationLabel(info).toString().contains(query, ignoreCase = true)
        }
        return match?.packageName
    }
}
