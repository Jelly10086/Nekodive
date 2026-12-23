// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.bk.nekodive.engine.accessibility.NekoDiveAccessibilityService
import io.bk.nekodive.engine.root.RootDaemonBackend
import io.bk.nekodive.engine.root.RootDetector
import io.bk.nekodive.engine.shizuku.ShizukuBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

class PermissionHealthRepository(
    private val injectedShizuku: ShizukuBackend? = null,
    private val injectedRootDaemon: RootDaemonBackend? = null,
) {
    private val _state = MutableStateFlow(PermissionHealthState())
    val state: StateFlow<PermissionHealthState> = _state.asStateFlow()

    @Volatile
    private var lastContext: Context? = null

    suspend fun refresh(context: Context): PermissionHealthState = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lastContext = appContext

        val shizuku = resolveShizuku(appContext)
        val rootDaemon = resolveRootDaemon(appContext)

        val accessibilityEnabled = NekoDiveAccessibilityService.isRunning
        val overlayGranted = Settings.canDrawOverlays(appContext)
        val notificationGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        val microphoneGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val shizukuRunning = shizuku.isShizukuRunning()
        val shizukuGranted = shizukuRunning && shizuku.isPermissionGranted()
        val shizukuBound = if (shizukuGranted) {
            shizuku.isBound || shizuku.ensureBound(timeoutMs = 2_500L) != null
        } else {
            false
        }

        val rootDaemonAlive = rootDaemon.ping(allowSpawn = false)
        val rootAvailable = rootDaemonAlive || RootDetector.isRootAvailable()

        val activeTier = when {
            rootDaemonAlive -> EngineTier.RootDaemon
            shizukuBound || shizukuGranted -> EngineTier.Shizuku
            accessibilityEnabled -> EngineTier.Accessibility
            else -> EngineTier.None
        }

        val displayManager = appContext.getSystemService(DisplayManager::class.java)
        val virtualDisplaySupported = displayManager != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (rootDaemonAlive || shizukuBound)

        val snapshot = PermissionHealthState(
            accessibilityEnabled = accessibilityEnabled,
            shizukuRunning = shizukuRunning,
            shizukuGranted = shizukuGranted,
            shizukuBound = shizukuBound,
            overlayGranted = overlayGranted,
            notificationGranted = notificationGranted,
            microphoneGranted = microphoneGranted,
            rootAvailable = rootAvailable,
            rootDaemonAlive = rootDaemonAlive,
            activeTier = activeTier,
            lastCaptureLatencyMs = EngineBackendRegistry.lastCaptureLatencyMs
                ?: _state.value.lastCaptureLatencyMs,
            virtualDisplaySupported = virtualDisplaySupported,
        )
        _state.value = snapshot
        snapshot
    }

    fun requestShizukuPermission(requestCode: Int = ShizukuBackend.DEFAULT_REQUEST_CODE): Boolean {
        val shizuku = injectedShizuku ?: lastContext?.let { EngineBackendRegistry.shizuku(it) }
        return if (shizuku != null) {
            shizuku.requestPermission(requestCode)
        } else {
            try {
                if (!rikka.shizuku.Shizuku.pingBinder() || rikka.shizuku.Shizuku.isPreV11()) {
                    false
                } else {
                    rikka.shizuku.Shizuku.requestPermission(requestCode)
                    true
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    suspend fun grantViaPrivileged(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lastContext = appContext

        val component = NekoDiveAccessibilityService.flattenedComponentName(appContext)
        val rootDaemon = resolveRootDaemon(appContext)
        val shizuku = resolveShizuku(appContext)

        var granted = false
        if (rootDaemon.ping(allowSpawn = false) || RootDetector.isRootAvailable()) {
            granted = rootDaemon.grantSelfPermissions(component)
        }
        if (!granted && shizuku.isPermissionGranted()) {
            granted = shizuku.enableAccessibility(component)
        }

        refresh(appContext)
        granted
    }

    suspend fun probeRootDaemon(context: Context): Long? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lastContext = appContext

        val rootDaemon = resolveRootDaemon(appContext)
        val startMs = SystemClock.elapsedRealtime()
        val ok = rootDaemon.ensureConnected(allowSpawn = true) && rootDaemon.ping(allowSpawn = false)
        val latencyMs = if (ok) {
            (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
        } else {
            null
        }
        refresh(appContext)
        latencyMs
    }

    fun recordCaptureLatency(latencyMs: Long) {
        EngineBackendRegistry.lastCaptureLatencyMs = latencyMs
        _state.update { it.copy(lastCaptureLatencyMs = latencyMs) }
    }

    private fun resolveShizuku(context: Context): ShizukuBackend =
        injectedShizuku ?: EngineBackendRegistry.shizuku(context)

    private fun resolveRootDaemon(context: Context): RootDaemonBackend =
        injectedRootDaemon ?: EngineBackendRegistry.rootDaemon(context)
}
