// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.kit.glass

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost

val LocalNekoGlassBackdrop = compositionLocalOf<Backdrop?> { null }

@Composable
fun currentNekoGlassOverlayBackdrop(fallback: Backdrop? = null): Backdrop? =
    LocalNekoGlassBackdrop.current ?: fallback

/**
 * On-demand backdrop proxy that attaches `layerBackdrop` capture only while an
 * overlay (popup, dialog, or bottom sheet) is actively open or sampling it.
 */
@Stable
class DemandNekoBackdrop(
    private val delegate: LayerBackdrop,
    @Volatile
    var fallbackColor: Color = Color.Transparent,
) : Backdrop {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var lastSampledNanos: Long = 0L

    @Volatile
    private var delegateAttached: Boolean = false

    var isActive by mutableStateOf(false)
        private set

    var retainCount by mutableIntStateOf(0)
        private set

    val isRetained: Boolean
        get() = retainCount > 0

    override val isCoordinatesDependent: Boolean
        get() = delegate.isCoordinatesDependent

    override val offsetResidualX: Float
        get() = delegate.offsetResidualX

    override val offsetResidualY: Float
        get() = delegate.offsetResidualY

    fun retain() {
        retainCount += 1
    }

    fun release() {
        retainCount = (retainCount - 1).coerceAtLeast(0)
    }

    fun setDelegateAttached(attached: Boolean) {
        delegateAttached = attached
    }

    fun refreshIdleState(nowNanos: Long = System.nanoTime()) {
        if (isActive && !isRetained && nowNanos - lastSampledNanos > IDLE_TIMEOUT_NANOS) {
            isActive = false
        }
    }

    fun captureModifier(forceActive: Boolean = false): Modifier {
        val active = (forceActive || isRetained || isActive) && isRuntimeShaderSupported()
        setDelegateAttached(active)
        return if (active) Modifier.layerBackdrop(delegate) else Modifier
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        lastSampledNanos = System.nanoTime()
        if (!isActive) {
            mainHandler.post {
                if (!isActive) isActive = true
            }
        }
        if (!delegateAttached) {
            if (fallbackColor.alpha > 0f) {
                drawRect(fallbackColor)
            }
            return
        }
        with(delegate) {
            drawBackdrop(density, coordinates, layerBlock, downscaleFactor)
        }
    }

    private companion object {
        const val IDLE_TIMEOUT_NANOS = 400_000_000L
    }
}

@Composable
fun rememberDemandNekoBackdrop(
    containerColor: Color = MiuixTheme.colorScheme.surface,
    forceActive: Boolean = false,
): DemandNekoBackdrop {
    val delegate = rememberLayerBackdrop(backgroundColor = containerColor)
    val demand = remember(delegate) { DemandNekoBackdrop(delegate, containerColor) }
    val keepActive = forceActive || demand.isRetained
    val active = (keepActive || demand.isActive) && isRuntimeShaderSupported()
    SideEffect {
        demand.fallbackColor = containerColor
        demand.setDelegateAttached(active)
    }
    LaunchedEffect(demand, demand.isActive, keepActive) {
        if (!demand.isActive || keepActive) return@LaunchedEffect
        while (demand.isActive) {
            delay(180L)
            demand.refreshIdleState()
        }
    }
    return demand
}

/**
 * Popup host wrapper that keeps the active [DemandNekoBackdrop] attached while any
 * Miuix popup, dropdown, or dialog is visible so stationary overlays keep live blur.
 */
@Composable
fun NekoGlassPopupHost(
    backdrop: Backdrop? = LocalNekoGlassBackdrop.current,
    onActiveChanged: ((Boolean) -> Unit)? = null,
) {
    var hasActivePopup by remember { mutableStateOf(false) }
    val demand = backdrop as? DemandNekoBackdrop
    DisposableEffect(demand, hasActivePopup) {
        onActiveChanged?.invoke(hasActivePopup)
        if (hasActivePopup && demand != null) {
            demand.retain()
            onDispose { demand.release() }
        } else {
            onDispose {}
        }
    }
    Box(
        modifier = Modifier.onSizeChanged { size ->
            hasActivePopup = size.width > 0 && size.height > 0
        },
    ) {
        MiuixPopupHost()
    }
}

@Composable
fun rememberSymbolVector(
    symbol: VariableSymbol,
    weight: Float = symbol.defaultWeight,
    defaultSize: Dp = 24.dp,
): ImageVector = remember(symbol, weight, defaultSize) {
    symbol.toImageVector(weight = weight, defaultSize = defaultSize)
}

@Composable
fun rememberNekoGlassBackdrop(
    containerColor: Color = MiuixTheme.colorScheme.surface,
): LayerBackdrop = rememberLayerBackdrop(backgroundColor = containerColor)

fun Modifier.captureNekoGlassBackdrop(backdrop: LayerBackdrop?): Modifier =
    if (backdrop == null || !isRuntimeShaderSupported()) this else layerBackdrop(backdrop)

@Composable
fun NekoGlassDialogActions(
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    cancelText: String = stringResource(R.string.wb_common_cancel),
    cancelEnabled: Boolean = true,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassDialogButton(
            onClick = onCancel,
            enabled = cancelEnabled,
            role = GlassDialogButtonRole.Normal,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = cancelText,
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        GlassDialogButton(
            onClick = onConfirm,
            enabled = confirmEnabled,
            role = if (destructive) GlassDialogButtonRole.Destructive else GlassDialogButtonRole.Primary,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = confirmText,
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
