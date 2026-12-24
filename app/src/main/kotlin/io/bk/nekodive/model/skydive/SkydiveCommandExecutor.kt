// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import android.view.KeyEvent
import io.bk.nekodive.engine.ExecutionRouter
import io.bk.nekodive.overlay.OverlayStateBus
import kotlinx.coroutines.delay
import kotlin.math.hypot

internal class SkydiveCommandExecutor(
    private val executionRouter: ExecutionRouter,
    private val geometryProvider: () -> SkydiveGeometry,
) {
    private var cursorVideoX = 0f
    private var cursorVideoY = 0f
    private var cursorInitialized = false
    private var pointerHeld = false
    private var holdStartVideoX = 0f
    private var holdStartVideoY = 0f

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
                pointerHeld = false
                val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                cursorVideoX = tx
                cursorVideoY = ty
                val (px, py) = geom.videoToPhysical(tx, ty)
                val ok = if (command.button == "right") {
                    executionRouter.longPress(px, py, durationMs = DEFAULT_LONG_PRESS_MS)
                } else {
                    executionRouter.tap(px, py)
                }
                if (ok) Result.success("${command.button}_click (${px.toInt()}, ${py.toInt()})")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.LongPress -> {
                pointerHeld = false
                val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                cursorVideoX = tx
                cursorVideoY = ty
                val (px, py) = geom.videoToPhysical(tx, ty)
                val ms = (command.durationMs ?: DEFAULT_LONG_PRESS_MS).coerceIn(300L, 3_000L)
                val ok = executionRouter.longPress(px, py, durationMs = ms)
                if (ok) Result.success("long_press (${px.toInt()}, ${py.toInt()})")
                else Result.failure(IllegalStateException("input_failed"))
            }

            is SkydiveCommand.Drag -> {
                pointerHeld = false
                val startVx = command.startX?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                val startVy = command.startY?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                val tx = command.x?.resolve(startVx, geom.videoWidth.toFloat()) ?: startVx
                val ty = command.y?.resolve(startVy, geom.videoHeight.toFloat()) ?: startVy
                cursorVideoX = tx
                cursorVideoY = ty
                val (sx, sy) = geom.videoToPhysical(startVx, startVy)
                val (ex, ey) = geom.videoToPhysical(tx, ty)
                val distancePx = hypot((ex - sx).toDouble(), (ey - sy).toDouble())
                // Convert zero-distance or micro-distance drags into a crisp tap instead of a slow stationary swipe.
                if (distancePx < DRAG_TAP_THRESHOLD_PX) {
                    val ok = executionRouter.tap(ex, ey)
                    if (ok) Result.success("drag_tap (${ex.toInt()},${ey.toInt()})")
                    else Result.failure(IllegalStateException("input_failed"))
                } else {
                    val durationMs = command.durationMs?.coerceIn(MIN_DRAG_DURATION_MS, 1_500L)
                        ?: computeDragDurationMs(distancePx, maxOf(geom.physicalWidth, geom.physicalHeight))
                    val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = durationMs)
                    if (ok) Result.success("drag (${sx.toInt()},${sy.toInt()})->(${ex.toInt()},${ey.toInt()})")
                    else Result.failure(IllegalStateException("input_failed"))
                }
            }

            is SkydiveCommand.Hold -> {
                if (command.button != null || (command.key == null && (command.x != null || command.y != null))) {
                    val tx = command.x?.resolve(cursorVideoX, geom.videoWidth.toFloat()) ?: cursorVideoX
                    val ty = command.y?.resolve(cursorVideoY, geom.videoHeight.toFloat()) ?: cursorVideoY
                    cursorVideoX = tx
                    cursorVideoY = ty
                    holdStartVideoX = tx
                    holdStartVideoY = ty
                    pointerHeld = true
                }
                Result.success("noop")
            }

            is SkydiveCommand.Release -> {
                if (!pointerHeld || (command.button == null && command.key != null)) {
                    Result.success("noop")
                } else {
                    pointerHeld = false
                    val (sx, sy) = geom.videoToPhysical(holdStartVideoX, holdStartVideoY)
                    val (ex, ey) = geom.videoToPhysical(cursorVideoX, cursorVideoY)
                    val distancePx = hypot((ex - sx).toDouble(), (ey - sy).toDouble())
                    if (distancePx < DRAG_TAP_THRESHOLD_PX) {
                        val ok = executionRouter.tap(ex, ey)
                        if (ok) Result.success("release_tap (${ex.toInt()},${ey.toInt()})")
                        else Result.failure(IllegalStateException("input_failed"))
                    } else {
                        val durationMs = computeDragDurationMs(distancePx, maxOf(geom.physicalWidth, geom.physicalHeight))
                        val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = durationMs)
                        if (ok) Result.success("release_drag (${sx.toInt()},${sy.toInt()})->(${ex.toInt()},${ey.toInt()})")
                        else Result.failure(IllegalStateException("input_failed"))
                    }
                }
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
                val distancePx = hypot((ex - sx).toDouble(), (ey - sy).toDouble())
                if (distancePx < DRAG_TAP_THRESHOLD_PX) {
                    Result.success("scroll noop")
                } else {
                    val durationMs = computeScrollDurationMs(distancePx, maxOf(geom.physicalWidth, geom.physicalHeight))
                    val ok = executionRouter.swipe(sx, sy, ex, ey, durationMs = durationMs)
                    if (ok) Result.success("scroll dx=${dx.toInt()} dy=${dy.toInt()}")
                    else Result.failure(IllegalStateException("input_failed"))
                }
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
                val distancePx = hypot((ex - sx).toDouble(), (ey - sy).toDouble())
                if (distancePx < DRAG_TAP_THRESHOLD_PX) {
                    Result.success("fling noop")
                } else {
                    val ok = executionRouter.swipe(
                        sx,
                        sy,
                        ex,
                        ey,
                        durationMs = (command.durationMs ?: DEFAULT_FLING_DURATION_MS).coerceIn(60L, 1_200L),
                    )
                    if (ok) Result.success("fling dx=${dx.toInt()} dy=${dy.toInt()}")
                    else Result.failure(IllegalStateException("input_failed"))
                }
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
        val ok = executionRouter.launchApp(trimmed)
        return if (ok) Result.success("launch $trimmed") else Result.failure(IllegalStateException("app_not_found"))
    }

    private fun computeDragDurationMs(distancePx: Double, physicalLongEdge: Int): Long {
        val normalized = (distancePx / physicalLongEdge.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return (MIN_DRAG_DURATION_MS + (normalized * (MAX_DRAG_DURATION_MS - MIN_DRAG_DURATION_MS)).toLong())
            .coerceIn(MIN_DRAG_DURATION_MS, MAX_DRAG_DURATION_MS)
    }

    private fun computeScrollDurationMs(distancePx: Double, physicalLongEdge: Int): Long {
        val normalized = (distancePx / physicalLongEdge.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return (MIN_SCROLL_DURATION_MS + (normalized * (MAX_SCROLL_DURATION_MS - MIN_SCROLL_DURATION_MS)).toLong())
            .coerceIn(MIN_SCROLL_DURATION_MS, MAX_SCROLL_DURATION_MS)
    }

    private companion object {
        const val DRAG_TAP_THRESHOLD_PX = 16.0
        const val DEFAULT_LONG_PRESS_MS = 500L
        const val MIN_DRAG_DURATION_MS = 140L
        const val MAX_DRAG_DURATION_MS = 260L
        const val MIN_SCROLL_DURATION_MS = 150L
        const val MAX_SCROLL_DURATION_MS = 240L
        const val DEFAULT_FLING_DURATION_MS = 180L
    }
}
