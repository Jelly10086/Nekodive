// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0
package io.bk.nekodive.engine.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import io.bk.nekodive.BuildConfig
import io.bk.nekodive.engine.CapturedFrame
import io.bk.nekodive.engine.EngineImageCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

class ShizukuBackend(context: Context) {

    private val appContext = context.applicationContext
    private val bindMutex = Mutex()

    @Volatile
    private var service: IShizukuAgentService? = null

    @Volatile
    private var pendingBind: CompletableDeferred<IShizukuAgentService?>? = null

    @Volatile
    private var listenersRegistered = false

    @Volatile
    var onStateChanged: (() -> Unit)? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, ShizukuUserService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("shizuku_agent")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (isPermissionGranted() && !isBound) {
            triggerAsyncBind()
        }
        onStateChanged?.invoke()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        clearServiceBinding()
        onStateChanged?.invoke()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            triggerAsyncBind()
        }
        onStateChanged?.invoke()
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val stub = if (binder != null && binder.pingBinder()) {
                IShizukuAgentService.Stub.asInterface(binder)
            } else {
                null
            }
            service = stub
            pendingBind?.complete(stub)
            pendingBind = null
            onStateChanged?.invoke()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            clearServiceBinding()
            onStateChanged?.invoke()
        }
    }

    init {
        registerListeners()
    }

    val isBound: Boolean
        get() {
            val current = service ?: return false
            return try {
                current.asBinder().isBinderAlive && current.asBinder().pingBinder()
            } catch (_: Throwable) {
                clearServiceBinding()
                false
            }
        }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun isPermissionGranted(): Boolean {
        return try {
            if (!Shizuku.pingBinder()) return false
            if (Shizuku.isPreV11()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermission(requestCode: Int = DEFAULT_REQUEST_CODE): Boolean {
        return try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                triggerAsyncBind()
                return true
            }
            Shizuku.requestPermission(requestCode)
            true
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun ensureBound(timeoutMs: Long = 5_000L): IShizukuAgentService? {
        service?.let { existing ->
            if (try { existing.asBinder().isBinderAlive && existing.asBinder().pingBinder() } catch (_: Throwable) { false }) {
                return existing
            }
            clearServiceBinding()
        }
        if (!isPermissionGranted()) return null

        val deferred = bindMutex.withLock {
            service?.let { existing ->
                if (try { existing.asBinder().isBinderAlive } catch (_: Throwable) { false }) {
                    return existing
                }
            }
            val current = pendingBind
            if (current != null && !current.isCompleted) {
                current
            } else {
                val created = CompletableDeferred<IShizukuAgentService?>()
                pendingBind = created
                try {
                    Shizuku.bindUserService(userServiceArgs, serviceConnection)
                } catch (_: Throwable) {
                    created.complete(null)
                    pendingBind = null
                }
                created
            }
        }
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    suspend fun ping(): Boolean = withService(3_000L) { it.ping() } ?: false

    suspend fun captureScreenJpeg(
        maxLongEdge: Int = 1280,
        quality: Int = 78,
    ): CapturedFrame? = withService(15_000L) { svc ->
        val bytes = svc.captureScreenJpeg(maxLongEdge, quality) ?: return@withService null
        if (bytes.isEmpty()) return@withService null
        val (imgW, imgH) = EngineImageCodec.decodeJpegBounds(bytes)
        val phys = EngineImageCodec.physicalDisplaySize(appContext)
        CapturedFrame(
            jpegBytes = bytes,
            imageWidth = imgW.takeIf { it > 0 } ?: phys.x,
            imageHeight = imgH.takeIf { it > 0 } ?: phys.y,
            physicalWidth = phys.x,
            physicalHeight = phys.y,
        )
    }

    suspend fun tap(x: Int, y: Int): Boolean =
        withService(10_000L) { it.tap(x, y) } ?: false

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 320L): Boolean =
        withService(durationMs.coerceAtLeast(100L) + 10_000L) {
            it.swipe(x1, y1, x2, y2, durationMs)
        } ?: false

    suspend fun pressKey(keyCode: Int): Boolean =
        withService(10_000L) { it.pressKey(keyCode) } ?: false

    suspend fun inputText(text: String): Boolean =
        withService(10_000L) { it.inputText(text) } ?: false

    suspend fun launchPackage(packageName: String): Boolean =
        withService(15_000L) { it.launchPackage(packageName) } ?: false

    suspend fun getTopComponent(): String? =
        withService(6_000L) { it.topComponent }

    suspend fun enableAccessibility(componentName: String): Boolean =
        withService(15_000L) { it.enableAccessibility(componentName) } ?: false

    fun unbind() {
        try {
            if (isShizukuRunning()) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
            }
        } catch (_: Throwable) {
            // Shizuku binder may already be dead.
        } finally {
            clearServiceBinding()
        }
    }

    fun close() {
        unbind()
        if (listenersRegistered) {
            listenersRegistered = false
            try {
                Shizuku.removeBinderReceivedListener(binderReceivedListener)
                Shizuku.removeBinderDeadListener(binderDeadListener)
                Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            } catch (_: Throwable) {
                // Ignore listener cleanup errors during teardown.
            }
        }
    }

    private suspend fun <T> withService(
        timeoutMs: Long,
        block: (IShizukuAgentService) -> T,
    ): T? = withContext(Dispatchers.IO) {
        val svc = ensureBound() ?: return@withContext null
        withTimeoutOrNull(timeoutMs) {
            try {
                block(svc)
            } catch (_: Throwable) {
                clearServiceBinding()
                null
            }
        }
    }

    private fun registerListeners() {
        if (listenersRegistered) return
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        } catch (_: Throwable) {
            // Shizuku provider may not be initialized in isolated test environments.
        }
    }

    private fun triggerAsyncBind() {
        if (isBound) return
        try {
            if (pendingBind == null || pendingBind?.isCompleted == true) {
                pendingBind = CompletableDeferred()
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
            }
        } catch (_: Throwable) {
            pendingBind?.complete(null)
            pendingBind = null
        }
    }

    private fun clearServiceBinding() {
        service = null
        pendingBind?.complete(null)
        pendingBind = null
    }

    companion object {
        const val DEFAULT_REQUEST_CODE = 10042
    }
}
