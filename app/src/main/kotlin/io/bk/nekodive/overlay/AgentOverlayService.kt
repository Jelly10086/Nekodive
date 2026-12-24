// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import io.bk.nekodive.NekoDiveApp
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.ui.kit.components.AgentReplyWindow
import io.bk.nekodive.ui.kit.components.AgentStatusCapsule
import io.bk.nekodive.ui.kit.theme.AppearanceSettings
import io.bk.nekodive.ui.kit.theme.NekoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class AgentOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var previewRunner: PreviewExecutionRunner

    private var capsuleHost: OverlayComposeHost? = null
    private var replyHost: OverlayComposeHost? = null
    private var pointerHost: OverlayComposeHost? = null

    private var capsuleView: ComposeView? = null
    private var replyView: ComposeView? = null
    private var pointerView: ComposeView? = null

    private var capsuleParams: WindowManager.LayoutParams? = null
    private var replyParams: WindowManager.LayoutParams? = null
    private var pointerParams: WindowManager.LayoutParams? = null

    private var capsuleHeightPx = 0
    private var capsuleDragging = false
    private var capsuleEditing by mutableStateOf(false)
    private var replyUserDragged = false
    private var replyHideJob: Job? = null
    private var pointerHideJob: Job? = null
    private var windowsAttached = false
    private var stateObserversStarted = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        previewRunner = PreviewExecutionRunner(this, serviceScope)
        createNotificationChannel()
        startAsForeground()
        OverlayStateBus.setServiceRunning(true)

        if (Settings.canDrawOverlays(this)) {
            attachWindows()
            observeOverlayState()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            previewRunner.cancel(keepCapsuleVisible = false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            OverlayStateBus.setPreviewRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!windowsAttached) {
            attachWindows()
            observeOverlayState()
        }

        when (action) {
            ACTION_START, ACTION_SHOW -> {
                val current = OverlayStateBus.state.value
                OverlayStateBus.updateCapsule(
                    state = current.capsuleState,
                    label = current.capsuleLabel,
                    visible = true,
                )
            }

            ACTION_HIDE -> {
                previewRunner.cancel(keepCapsuleVisible = false)
            }

            ACTION_PREVIEW -> {
                val bounds = windowManager.currentWindowMetrics.bounds
                previewRunner.start(screenWidth = bounds.width(), screenHeight = bounds.height())
            }
        }

        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!windowsAttached) return
        clampCapsuleToScreen()
        if (!replyUserDragged) {
            syncReplyAnchorToCapsule()
        } else {
            clampReplyToScreen()
        }
    }

    override fun onDestroy() {
        previewRunner.cancel(keepCapsuleVisible = false)
        replyHideJob?.cancel()
        pointerHideJob?.cancel()
        detachWindows()
        serviceScope.cancel()
        OverlayStateBus.setServiceRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun attachWindows() {
        if (windowsAttached) return
        val initialState = OverlayStateBus.state.value
        val density = resources.displayMetrics.density
        capsuleHeightPx = (DEFAULT_CAPSULE_HEIGHT_DP * density).roundToInt()

        val cParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = initialState.savedCapsuleOffsetX
            y = if (initialState.savedCapsuleOffsetY >= 0) {
                initialState.savedCapsuleOffsetY
            } else {
                defaultCapsuleY()
            }
        }
        capsuleParams = cParams

        val rParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = cParams.x
            y = anchoredReplyY(cParams.y)
        }
        replyParams = rParams

        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        pointerParams = pParams

        // Add pointer first so capsule and reply stay interactive and readable above the halo.
        val pHost = OverlayComposeHost().also { pointerHost = it }
        val pView = pHost.createComposeView(this) {
            val state by OverlayStateBus.state.collectAsState()
            OverlayPointerCanvas(
                pointerState = state.pointerState,
                orangeGlowEnabled = state.orangeGlowEnabled,
            )
        }.apply {
            visibility = if (initialState.pointerState.visible) View.VISIBLE else View.GONE
        }
        pointerView = pView

        val rHost = OverlayComposeHost().also { replyHost = it }
        val rView = rHost.createComposeView(this) {
            val state by OverlayStateBus.state.collectAsState()
            val showReply = state.replyVisible && state.replyWindowEnabled
            NekoTheme(appearance = AppearanceSettings()) {
                Box(
                    modifier = Modifier.pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { replyUserDragged = true },
                        ) { change, dragAmount ->
                            change.consume()
                            val params = replyParams ?: return@detectDragGestures
                            val view = replyView ?: return@detectDragGestures
                            val screen = windowManager.currentWindowMetrics.bounds
                            val maxOffsetX = (screen.width() / 2f - 40f * density).roundToInt()
                            params.x = (params.x + dragAmount.x.roundToInt()).coerceIn(-maxOffsetX, maxOffsetX)
                            params.y = (params.y + dragAmount.y.roundToInt())
                                .coerceIn(0, (screen.height() - view.height.coerceAtLeast(48)).coerceAtLeast(0))
                            safeUpdateLayout(view, params)
                        }
                    },
                ) {
                    AgentReplyWindow(
                        visible = showReply,
                        text = state.replyText,
                        isStreaming = state.replyStreaming,
                        draggable = false,
                    )
                }
            }
        }.apply {
            visibility = if (initialState.replyVisible && initialState.replyWindowEnabled) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
        replyView = rView

        val cHost = OverlayComposeHost().also { capsuleHost = it }
        val cView = cHost.createComposeView(this) {
            val state by OverlayStateBus.state.collectAsState()
            NekoTheme(appearance = AppearanceSettings()) {
                Box(
                    modifier = Modifier
                        .onSizeChanged { size ->
                            if (size.height > 0 && size.height != capsuleHeightPx) {
                                capsuleHeightPx = size.height
                                if (!replyUserDragged) {
                                    syncReplyAnchorToCapsule()
                                }
                            }
                        }
                        .pointerInput(capsuleEditing) {
                            if (capsuleEditing) return@pointerInput
                            detectDragGestures(
                                onDragStart = { capsuleDragging = true },
                                onDragEnd = {
                                    capsuleDragging = false
                                    val params = capsuleParams ?: return@detectDragGestures
                                    OverlayStateBus.setSavedCapsulePosition(params.x, params.y)
                                    OverlayStateBus.onCapsulePositionSaved?.invoke(params.x, params.y)
                                },
                                onDragCancel = { capsuleDragging = false },
                            ) { change, dragAmount ->
                                change.consume()
                                val params = capsuleParams ?: return@detectDragGestures
                                val view = capsuleView ?: return@detectDragGestures
                                val screen = windowManager.currentWindowMetrics.bounds
                                val halfMargin = (view.width / 2f).roundToInt()
                                val maxOffsetX = (screen.width() / 2 - halfMargin).coerceAtLeast(0)
                                params.x = (params.x + dragAmount.x.roundToInt()).coerceIn(-maxOffsetX, maxOffsetX)
                                params.y = (params.y + dragAmount.y.roundToInt())
                                    .coerceIn(0, (screen.height() - capsuleHeightPx).coerceAtLeast(0))
                                safeUpdateLayout(view, params)
                                if (!replyUserDragged) {
                                    syncReplyAnchorToCapsule()
                                }
                            }
                        },
                ) {
                    AgentStatusCapsule(
                        state = state.capsuleState,
                        label = state.capsuleLabel.ifEmpty {
                            AppLocaleManager.string(this@AgentOverlayService, R.string.rt_status_idle)
                        },
                        isEditing = capsuleEditing,
                        onTextClick = { updateCapsuleEditing(true) },
                        onSubmitText = { text ->
                            updateCapsuleEditing(false)
                            OverlayStateBus.onCapsuleSubmitText?.invoke(text)
                        },
                        onCancelEdit = { updateCapsuleEditing(false) },
                        onActionClick = {
                            if (OverlayStateBus.state.value.previewRunning) {
                                previewRunner.cancel()
                            } else {
                                OverlayStateBus.onCapsuleAction?.invoke()
                            }
                        },
                        onCapsuleClick = { OverlayStateBus.onCapsuleTap?.invoke() },
                    )
                }
            }
        }.apply {
            visibility = if (initialState.capsuleVisible) View.VISIBLE else View.GONE
        }
        capsuleView = cView

        windowManager.addView(pView, pParams)
        windowManager.addView(rView, rParams)
        windowManager.addView(cView, cParams)
        windowsAttached = true
        applyKeepScreenOn(NekoDiveApp.from(this).keepScreenOnActive.value)
    }

    private fun observeOverlayState() {
        if (stateObserversStarted) return
        stateObserversStarted = true

        serviceScope.launch {
            NekoDiveApp.from(this@AgentOverlayService).keepScreenOnActive.collect { enabled ->
                applyKeepScreenOn(enabled)
            }
        }

        serviceScope.launch {
            AppLocaleManager.languageFlow.drop(1).collect {
                createNotificationChannel()
                startAsForeground()
                if (windowsAttached) {
                    detachWindows()
                    if (Settings.canDrawOverlays(this@AgentOverlayService)) {
                        attachWindows()
                    }
                }
            }
        }
        serviceScope.launch {
            OverlayStateBus.state
                .map { it.capsuleVisible }
                .distinctUntilChanged()
                .collect { visible ->
                    if (!visible) updateCapsuleEditing(false)
                    capsuleView?.visibility = if (visible) View.VISIBLE else View.GONE
                }
        }

        serviceScope.launch {
            OverlayStateBus.state
                .map { it.savedCapsuleOffsetX to it.savedCapsuleOffsetY }
                .distinctUntilChanged()
                .collect { (savedX, savedY) ->
                    if (capsuleDragging) return@collect
                    val params = capsuleParams ?: return@collect
                    val view = capsuleView ?: return@collect
                    val targetY = if (savedY >= 0) savedY else defaultCapsuleY()
                    if (params.x != savedX || params.y != targetY) {
                        params.x = savedX
                        params.y = targetY
                        clampCapsuleToScreen()
                        safeUpdateLayout(view, params)
                        if (!replyUserDragged) {
                            syncReplyAnchorToCapsule()
                        }
                    }
                }
        }

        serviceScope.launch {
            OverlayStateBus.state
                .map { it.replyVisible && it.replyWindowEnabled }
                .distinctUntilChanged()
                .collect { showReply ->
                    val view = replyView ?: return@collect
                    replyHideJob?.cancel()
                    if (showReply) {
                        if (!replyUserDragged) {
                            syncReplyAnchorToCapsule()
                        }
                        view.visibility = View.VISIBLE
                    } else {
                        replyHideJob = serviceScope.launch {
                            delay(EXIT_ANIM_SETTLE_MS)
                            view.visibility = View.GONE
                            replyUserDragged = false
                        }
                    }
                }
        }

        serviceScope.launch {
            OverlayStateBus.state
                .map { it.pointerState.visible }
                .distinctUntilChanged()
                .collect { visible ->
                    val view = pointerView ?: return@collect
                    pointerHideJob?.cancel()
                    if (visible) {
                        view.visibility = View.VISIBLE
                    } else {
                        pointerHideJob = serviceScope.launch {
                            delay(EXIT_ANIM_SETTLE_MS)
                            view.visibility = View.GONE
                        }
                    }
                }
        }
    }

    private fun applyKeepScreenOn(enabled: Boolean) {
        capsuleView?.keepScreenOn = enabled
        replyView?.keepScreenOn = enabled
        val params = capsuleParams ?: return
        val view = capsuleView ?: return
        val updatedFlags = if (enabled) {
            params.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        }
        if (updatedFlags != params.flags) {
            params.flags = updatedFlags
            safeUpdateLayout(view, params)
        }
    }

    private fun detachWindows() {
        if (!windowsAttached) return
        windowsAttached = false

        applyKeepScreenOn(false)
        capsuleView?.let { safeRemoveView(it) }
        replyView?.let { safeRemoveView(it) }
        pointerView?.let { safeRemoveView(it) }

        capsuleHost?.onDestroy()
        replyHost?.onDestroy()
        pointerHost?.onDestroy()

        capsuleView = null
        replyView = null
        pointerView = null
        capsuleHost = null
        replyHost = null
        pointerHost = null
        capsuleParams = null
        replyParams = null
        pointerParams = null
    }

    private fun syncReplyAnchorToCapsule() {
        val cParams = capsuleParams ?: return
        val rParams = replyParams ?: return
        val rView = replyView ?: return
        rParams.x = cParams.x
        rParams.y = anchoredReplyY(cParams.y)
        clampReplyToScreen()
        safeUpdateLayout(rView, rParams)
    }

    private fun clampCapsuleToScreen() {
        val params = capsuleParams ?: return
        val view = capsuleView ?: return
        val screen = windowManager.currentWindowMetrics.bounds
        val halfWidth = if (view.width > 0) view.width / 2 else 0
        val maxOffsetX = (screen.width() / 2 - halfWidth).coerceAtLeast(0)
        params.x = params.x.coerceIn(-maxOffsetX, maxOffsetX)
        params.y = params.y.coerceIn(0, (screen.height() - capsuleHeightPx).coerceAtLeast(0))
        safeUpdateLayout(view, params)
    }

    private fun clampReplyToScreen() {
        val params = replyParams ?: return
        val view = replyView ?: return
        val screen = windowManager.currentWindowMetrics.bounds
        val density = resources.displayMetrics.density
        val maxOffsetX = (screen.width() / 2f - 40f * density).roundToInt().coerceAtLeast(0)
        params.x = params.x.coerceIn(-maxOffsetX, maxOffsetX)
        params.y = params.y.coerceIn(0, (screen.height() - view.height.coerceAtLeast(48)).coerceAtLeast(0))
        safeUpdateLayout(view, params)
    }

    private fun anchoredReplyY(capsuleY: Int): Int {
        val gapPx = (REPLY_ANCHOR_GAP_DP * resources.displayMetrics.density).roundToInt()
        val maxBottom = (windowManager.currentWindowMetrics.bounds.height() - gapPx).coerceAtLeast(0)
        return (capsuleY + capsuleHeightPx + gapPx).coerceAtMost(maxBottom)
    }

    private fun defaultCapsuleY(): Int {
        val density = resources.displayMetrics.density
        val insetTop = windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            .top
        val statusBarTop = if (insetTop > 0) {
            insetTop
        } else {
            (DEFAULT_STATUS_BAR_FALLBACK_DP * density).roundToInt()
        }
        return statusBarTop + (DEFAULT_CAPSULE_TOP_OFFSET_DP * density).roundToInt()
    }

    private fun updateCapsuleEditing(editing: Boolean) {
        if (capsuleEditing == editing) return
        capsuleEditing = editing
        val params = capsuleParams ?: return
        val view = capsuleView ?: return
        if (editing) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            safeUpdateLayout(view, params)
            view.requestFocus()
        } else {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            safeUpdateLayout(view, params)
        }
    }

    private fun safeUpdateLayout(view: View, params: WindowManager.LayoutParams) {
        if (!view.isAttachedToWindow) return
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: IllegalArgumentException) {
            // Window may have been detached concurrently during teardown.
        }
    }

    private fun safeRemoveView(view: View) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.removeView(view)
            }
        } catch (_: IllegalArgumentException) {
            // Already removed by WindowManager.
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            AppLocaleManager.string(this, R.string.rt_overlay_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            description = AppLocaleManager.string(this@AgentOverlayService, R.string.rt_overlay_notif_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(AppLocaleManager.string(this, R.string.rt_overlay_notif_title))
            .setContentText(AppLocaleManager.string(this, R.string.rt_overlay_notif_text))
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "nekodive_overlay"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "io.bk.nekodive.overlay.START"
        const val ACTION_STOP = "io.bk.nekodive.overlay.STOP"
        const val ACTION_SHOW = "io.bk.nekodive.overlay.SHOW"
        const val ACTION_HIDE = "io.bk.nekodive.overlay.HIDE"
        const val ACTION_PREVIEW = "io.bk.nekodive.overlay.PREVIEW"

        private const val DEFAULT_STATUS_BAR_FALLBACK_DP = 28f
        private const val DEFAULT_CAPSULE_TOP_OFFSET_DP = 14f
        private const val DEFAULT_CAPSULE_HEIGHT_DP = 40f
        private const val REPLY_ANCHOR_GAP_DP = 12f
        private const val EXIT_ANIM_SETTLE_MS = 260L

        fun startOverlay(context: Context) {
            sendAction(context, ACTION_START)
        }

        fun showOverlay(context: Context) {
            sendAction(context, ACTION_SHOW)
        }

        fun hideOverlay(context: Context) {
            sendAction(context, ACTION_HIDE)
        }

        fun stopOverlay(context: Context) {
            context.stopService(Intent(context, AgentOverlayService::class.java))
        }

        fun startPreview(context: Context) {
            sendAction(context, ACTION_PREVIEW)
        }

        private fun sendAction(context: Context, action: String) {
            val intent = Intent(context, AgentOverlayService::class.java).apply {
                this.action = action
            }
            try {
                context.startForegroundService(intent)
            } catch (error: IllegalStateException) {
                android.util.Log.w("AgentOverlayService", "Failed to start foreground overlay service ($action)", error)
            }
        }
    }
}
