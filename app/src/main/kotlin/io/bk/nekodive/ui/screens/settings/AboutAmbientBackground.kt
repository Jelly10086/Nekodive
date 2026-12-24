// Copyright (C) 2026 Jelly10086
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.floor

private const val SHARED_MESH_HELPERS = """
vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.13);
    p3 += dot(p3, p3.yzx + 3.333);
    return fract((p3.x + p3.y) * p3.z);
}

float perlin(vec2 x) {
    vec2 i = floor(x);
    vec2 f = fract(x);
    float a = hash(i);
    float b = hash(i + vec2(1.0, 0.0));
    float c = hash(i + vec2(0.0, 1.0));
    float d = hash(i + vec2(1.0, 1.0));
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(a, b, u.x) + (c - a) * u.y * (1.0 - u.x) + (d - b) * u.x * u.y;
}

float gradientNoise(in vec2 uv) {
    return fract(52.9829189 * fract(dot(uv, vec2(0.06711056, 0.00583715))));
}

vec4 evalMesh(
    vec2 fragCoord,
    vec2 resolution,
    float animTime,
    vec4 bound,
    float translateY,
    vec3 points[4],
    vec4 colors[4],
    float noiseScale,
    float pointOffset,
    float pointRadiusMulti,
    float saturateOffset,
    float lightOffset,
    float alphaMulti
) {
    vec2 vUv = fragCoord / max(resolution, vec2(1.0));
    vUv.y = 1.0 - vUv.y;
    vec2 uv = vUv - vec2(0.0, translateY);
    uv = (uv - bound.xy) / max(bound.zw, vec2(0.001));

    vec4 color = vec4(0.0);
    float noiseValue = perlin(vUv * noiseScale + vec2(-animTime, -animTime));

    for (int i = 0; i < 4; i++) {
        vec4 pointColor = colors[i];
        pointColor.rgb *= pointColor.a;
        vec2 point = points[i].xy;
        float rad = points[i].z * pointRadiusMulti;
        point.x += sin(animTime + point.y) * pointOffset;
        point.y += cos(animTime + point.x) * pointOffset;
        float d = distance(uv, point);
        float pct = smoothstep(rad, 0.0, d);
        color.rgb = mix(color.rgb, pointColor.rgb, pct);
        color.a = mix(color.a, pointColor.a, pct);
    }

    float oppositeNoise = smoothstep(0.0, 1.0, noiseValue);
    color.rgb /= max(color.a, 0.0001);
    vec3 hsv = rgb2hsv(color.rgb);
    hsv.y = mix(hsv.y, 0.0, oppositeNoise * saturateOffset);
    color.rgb = hsv2rgb(hsv);
    color.rgb += oppositeNoise * lightOffset;
    color.a = clamp(color.a, 0.0, 1.0) * alphaMulti;
    color.rgb = clamp(color.rgb, 0.0, 1.0);
    return color;
}
"""

private const val BG_MESH_AGSL = """
uniform vec2 uResolution;
uniform float uAnimTime;
uniform vec4 uBound;
uniform float uTranslateY;
uniform vec3 uPoints[4];
uniform vec4 uColors[4];
uniform float uAlphaMulti;
uniform float uNoiseScale;
uniform float uPointOffset;
uniform float uPointRadiusMulti;
uniform float uSaturateOffset;
uniform float uLightOffset;

$SHARED_MESH_HELPERS

vec4 main(vec2 fragCoord) {
    vec4 color = evalMesh(
        fragCoord,
        uResolution,
        uAnimTime,
        uBound,
        uTranslateY,
        uPoints,
        uColors,
        uNoiseScale,
        uPointOffset,
        uPointRadiusMulti,
        uSaturateOffset,
        uLightOffset,
        uAlphaMulti
    );
    color += (10.0 / 255.0) * gradientNoise(fragCoord.xy) - (5.0 / 255.0);
    color = clamp(color, 0.0, 1.0);
    return vec4(color.rgb * color.a, color.a);
}
"""

private const val WORDMARK_BLEND_AGSL = """
uniform vec2 uResolution;
uniform vec2 uOffset;
uniform float uAnimTime;
uniform vec4 uBound;
uniform float uTranslateY;
uniform vec3 uPoints[4];
uniform vec4 uColors[4];
uniform float uAlphaMulti;
uniform float uNoiseScale;
uniform float uPointOffset;
uniform float uPointRadiusMulti;
uniform float uSaturateOffset;
uniform float uLightOffset;
uniform float uIsDark;

$SHARED_MESH_HELPERS

vec4 main(vec2 fragCoord) {
    vec4 bg = evalMesh(
        fragCoord + uOffset,
        uResolution,
        uAnimTime,
        uBound,
        uTranslateY,
        uPoints,
        uColors,
        uNoiseScale,
        uPointOffset,
        uPointRadiusMulti,
        uSaturateOffset,
        uLightOffset,
        uAlphaMulti
    );
    vec3 base = clamp(bg.rgb, 0.0, 1.0);
    vec3 hsv = rgb2hsv(base);
    if (uIsDark > 0.5) {
        // Luminous background-matched blend for dark surfaces.
        hsv.y = clamp(hsv.y * 0.42, 0.10, 0.34);
        hsv.z = max(hsv.z * 0.45 + 0.62, 0.88);
        vec3 col = mix(hsv2rgb(hsv), vec3(0.95, 0.96, 1.0), 0.32);
        return vec4(col, 1.0);
    } else {
        // Deep color-burn / multiply-style tint sampled directly under every glyph pixel.
        hsv.y = clamp(hsv.y * 2.15 + 0.36, 0.56, 0.82);
        hsv.z = clamp(hsv.z * 0.56, 0.44, 0.62);
        vec3 col = hsv2rgb(hsv);
        vec3 burned = vec3(1.0) - min(vec3(1.0), (vec3(1.0) - base) / max(vec3(0.45), vec3(1.0) - col));
        return vec4(mix(col, burned, 0.25), 1.0);
    }
}
"""

internal class AmbientEffectData(
    val uTranslateY: Float,
    val uPoints: FloatArray,
    val uAlphaMulti: Float,
    val uNoiseScale: Float,
    val uPointOffset: Float,
    val uPointRadiusMulti: Float,
    val uSaturateOffset: Float,
    val uLightOffset: Float,
    val colorInterpPeriod: Float,
    val gradientSpeedChange: Float,
    val gradientSpeedRest: Float,
    val gradientColors1: FloatArray,
    val gradientColors2: FloatArray,
    val gradientColors3: FloatArray,
)

private val PhoneLightData = AmbientEffectData(
    uTranslateY = 0.0f,
    uPoints = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
    uAlphaMulti = 1.0f,
    uNoiseScale = 1.5f,
    uPointOffset = 0.2f,
    uPointRadiusMulti = 1.0f,
    uSaturateOffset = 0.2f,
    uLightOffset = 0.1f,
    colorInterpPeriod = 5.0f,
    gradientSpeedChange = 1.6f,
    gradientSpeedRest = 1.05f,
    gradientColors1 = floatArrayOf(1.0f, 0.9f, 0.94f, 1.0f, 1.0f, 0.84f, 0.89f, 1.0f, 0.97f, 0.73f, 0.82f, 1.0f, 0.64f, 0.65f, 0.98f, 1.0f),
    gradientColors2 = floatArrayOf(0.58f, 0.74f, 1.0f, 1.0f, 1.0f, 0.9f, 0.93f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.97f, 0.77f, 0.84f, 1.0f),
    gradientColors3 = floatArrayOf(0.98f, 0.86f, 0.9f, 1.0f, 0.6f, 0.73f, 0.98f, 1.0f, 0.92f, 0.93f, 1.0f, 1.0f, 0.56f, 0.69f, 1.0f, 1.0f),
)

private val PadLightData = AmbientEffectData(
    uTranslateY = 0.0f,
    uPoints = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
    uAlphaMulti = 1.0f,
    uNoiseScale = 1.5f,
    uPointOffset = 0.2f,
    uPointRadiusMulti = 1.0f,
    uSaturateOffset = 0.2f,
    uLightOffset = 0.1f,
    colorInterpPeriod = 7.0f,
    gradientSpeedChange = 1.8f,
    gradientSpeedRest = 1.0f,
    gradientColors1 = floatArrayOf(0.99f, 0.77f, 0.86f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.72f, 0.74f, 1.0f, 1.0f, 0.98f, 0.76f, 0.8f, 1.0f),
    gradientColors2 = floatArrayOf(0.66f, 0.75f, 1.0f, 1.0f, 1.0f, 0.86f, 0.91f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.97f, 0.77f, 0.84f, 1.0f),
    gradientColors3 = floatArrayOf(0.97f, 0.79f, 0.85f, 1.0f, 0.65f, 0.68f, 0.98f, 1.0f, 0.66f, 0.77f, 1.0f, 1.0f, 0.72f, 0.73f, 0.98f, 1.0f),
)

private val PhoneDarkData = AmbientEffectData(
    uTranslateY = 0.0f,
    uPoints = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
    uAlphaMulti = 1.0f,
    uNoiseScale = 1.5f,
    uPointOffset = 0.4f,
    uPointRadiusMulti = 1.0f,
    uSaturateOffset = 0.17f,
    uLightOffset = 0.0f,
    colorInterpPeriod = 8.0f,
    gradientSpeedChange = 1.0f,
    gradientSpeedRest = 1.0f,
    gradientColors1 = floatArrayOf(0.2f, 0.06f, 0.88f, 0.4f, 0.3f, 0.14f, 0.55f, 0.5f, 0.0f, 0.64f, 0.96f, 0.5f, 0.11f, 0.16f, 0.83f, 0.4f),
    gradientColors2 = floatArrayOf(0.07f, 0.15f, 0.79f, 0.5f, 0.62f, 0.21f, 0.67f, 0.5f, 0.06f, 0.25f, 0.84f, 0.5f, 0.0f, 0.2f, 0.78f, 0.5f),
    gradientColors3 = floatArrayOf(0.58f, 0.3f, 0.74f, 0.4f, 0.27f, 0.18f, 0.6f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f, 0.12f, 0.16f, 0.7f, 0.6f),
)

private val PadDarkData = AmbientEffectData(
    uTranslateY = 0.0f,
    uPoints = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
    uAlphaMulti = 1.0f,
    uNoiseScale = 1.5f,
    uPointOffset = 0.2f,
    uPointRadiusMulti = 1.0f,
    uSaturateOffset = 0.0f,
    uLightOffset = 0.0f,
    colorInterpPeriod = 7.0f,
    gradientSpeedChange = 1.6f,
    gradientSpeedRest = 1.2f,
    gradientColors1 = floatArrayOf(0.66f, 0.26f, 0.62f, 0.4f, 0.06f, 0.25f, 0.84f, 0.5f, 0.0f, 0.64f, 0.96f, 0.5f, 0.14f, 0.18f, 0.55f, 0.5f),
    gradientColors2 = floatArrayOf(0.07f, 0.15f, 0.79f, 0.5f, 0.11f, 0.16f, 0.83f, 0.5f, 0.06f, 0.25f, 0.84f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f),
    gradientColors3 = floatArrayOf(0.58f, 0.3f, 0.74f, 0.5f, 0.11f, 0.16f, 0.83f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f, 0.27f, 0.18f, 0.6f, 0.6f),
)

@Stable
internal class AmbientAnimationState(
    val data: AmbientEffectData,
    val isDark: Boolean,
) {
    private val animTimeState = mutableFloatStateOf(0f)
    val uColors = data.gradientColors2.copyOf()
    private val startColorValue = data.gradientColors2.copyOf()
    private var endColorValue = data.gradientColors2
    private var prevT = 0f
    private var cycleCount = 0
    private var interpProgress = 1f
    private var speedTimeSinceChange = Float.MAX_VALUE
    var currentSpeed = data.gradientSpeedRest
        private set

    var animTime: Float
        get() = animTimeState.floatValue
        set(value) {
            animTimeState.floatValue = value
        }

    fun stepFrame(dt: Float, direction: Float) {
        // Advance speed boost synchronously for 0.3s on each transition, then ease back to rest.
        speedTimeSinceChange += dt
        val targetSpeed = if (speedTimeSinceChange < 0.3f) {
            data.gradientSpeedChange
        } else {
            data.gradientSpeedRest
        }
        val speedFactor = (dt * 6f).coerceIn(0f, 1f)
        currentSpeed += (targetSpeed - currentSpeed) * speedFactor

        var nextTime = animTime + dt * currentSpeed * direction
        if (direction > 0f && nextTime > 120f) nextTime = 120f
        if (direction < 0f && nextTime < 0f) nextTime = 0f
        animTime = nextTime

        val d = nextTime / data.colorInterpPeriod
        val halfStep = floor((d - floor(d)) * 2.0).toFloat()
        if (abs(prevT - halfStep) > 0.5f) {
            // Snapshot currently displayed colors so transitions never jump or flash.
            System.arraycopy(uColors, 0, startColorValue, 0, uColors.size)
            endColorValue = when (cycleCount % 4) {
                0 -> data.gradientColors1
                1 -> data.gradientColors2
                2 -> data.gradientColors3
                else -> data.gradientColors2
            }
            cycleCount += 1
            interpProgress = 0f
            speedTimeSinceChange = 0f
        }
        prevT = halfStep

        if (interpProgress < 1f) {
            interpProgress = (interpProgress + dt / 1.4f).coerceAtMost(1f)
            val eased = interpProgress * interpProgress * (3f - 2f * interpProgress)
            for (i in startColorValue.indices) {
                val s = startColorValue[i]
                uColors[i] = s + (endColorValue[i] - s) * eased
            }
        }
    }

    fun computeBound(containerSize: IntSize, heroHeightPx: Float): FloatArray {
        val w = containerSize.width.toFloat().coerceAtLeast(1f)
        val h = containerSize.height.toFloat().coerceAtLeast(1f)
        val heightNorm = (heroHeightPx / h).coerceIn(0.05f, 1f)
        return if (w <= heroHeightPx) {
            floatArrayOf(0f, 1f - heightNorm, 1f, heightNorm)
        } else {
            floatArrayOf(((w - heroHeightPx) * 0.5f) / w, 1f - heightNorm, heroHeightPx / w, heightNorm)
        }
    }

    fun applyCommonUniforms(shader: RuntimeShader, containerSize: IntSize, heroHeightPx: Float) {
        val w = containerSize.width.toFloat().coerceAtLeast(1f)
        val h = containerSize.height.toFloat().coerceAtLeast(1f)
        shader.setFloatUniform("uResolution", w, h)
        shader.setFloatUniform("uAnimTime", animTime)
        shader.setFloatUniform("uBound", computeBound(containerSize, heroHeightPx))
        shader.setFloatUniform("uTranslateY", data.uTranslateY)
        shader.setFloatUniform("uPoints", data.uPoints)
        shader.setFloatUniform("uColors", uColors)
        shader.setFloatUniform("uNoiseScale", data.uNoiseScale)
        shader.setFloatUniform("uPointOffset", data.uPointOffset)
        shader.setFloatUniform("uPointRadiusMulti", data.uPointRadiusMulti)
        shader.setFloatUniform("uSaturateOffset", data.uSaturateOffset)
        shader.setFloatUniform("uLightOffset", data.uLightOffset)
        shader.setFloatUniform("uAlphaMulti", data.uAlphaMulti)
    }

    fun approximateShadowColors(): Pair<Color, Color> {
        val c0 = Color(uColors[0], uColors[1], uColors[2], 1f)
        val c3 = Color(uColors[12], uColors[13], uColors[14], 1f)
        return c0 to c3
    }
}

@Composable
internal fun rememberAmbientAnimationState(
    isDark: Boolean,
    isTablet: Boolean,
): AmbientAnimationState {
    val data = when {
        isDark && isTablet -> PadDarkData
        isDark -> PhoneDarkData
        isTablet -> PadLightData
        else -> PhoneLightData
    }
    val state = remember(data, isDark) { AmbientAnimationState(data, isDark) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(state, lifecycleOwner) {
        var lastNanos = 0L
        var direction = 1f
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            lastNanos = 0L
            while (true) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) * 1e-9).toFloat().coerceIn(0f, 0.05f)
                        if (direction > 0f && state.animTime >= 120f) direction = -1f
                        if (direction < 0f && state.animTime <= 0f) direction = 1f
                        state.stepFrame(dt, direction)
                    }
                    lastNanos = nanos
                }
            }
        }
    }
    return state
}

@Composable
internal fun AboutAmbientBackground(
    state: AmbientAnimationState,
    surfaceColor: Color,
    containerSize: IntSize,
    heroHeightPx: Float,
    fadeAlpha: Float,
    modifier: Modifier = Modifier,
) {
    val shader = remember {
        runCatching { RuntimeShader(BG_MESH_AGSL) }.getOrNull()
    }
    if (shader == null) {
        val fallbackBrush = remember(state.isDark, surfaceColor) {
            if (state.isDark) {
                Brush.verticalGradient(
                    0f to Color(0xFF1A286B).copy(alpha = 0.78f),
                    0.34f to Color(0xFF3E1F63).copy(alpha = 0.42f),
                    0.72f to surfaceColor.copy(alpha = 0.92f),
                    1f to surfaceColor,
                )
            } else {
                Brush.verticalGradient(
                    0f to Color(0xFFBBD2FF),
                    0.36f to Color(0xFFF3DCEB).copy(alpha = 0.78f),
                    0.75f to surfaceColor.copy(alpha = 0.95f),
                    1f to surfaceColor,
                )
            }
        }
        Canvas(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer { alpha = fadeAlpha.coerceIn(0f, 1f) },
        ) {
            drawRect(brush = fallbackBrush)
        }
        return
    }

    // Read animTime to trigger RenderEffect update on every animation frame.
    @Suppress("UNUSED_VARIABLE")
    val frameTick = state.animTime

    AndroidView(
        factory = { ctx ->
            View(ctx).apply {
                setWillNotDraw(false)
                // Non-empty background ensures HWUI always dispatches the RenderEffect pass.
                setBackgroundColor(android.graphics.Color.BLACK)
            }
        },
        update = { view ->
            view.alpha = fadeAlpha.coerceIn(0f, 1f)
            val resolvedSize = when {
                view.width > 0 && view.height > 0 -> IntSize(view.width, view.height)
                containerSize.width > 0 && containerSize.height > 0 -> containerSize
                else -> return@AndroidView
            }
            state.applyCommonUniforms(shader, resolvedSize, heroHeightPx)
            view.setRenderEffect(RenderEffect.createShaderEffect(shader))
            view.invalidate()
        },
        onRelease = { view ->
            view.setRenderEffect(null)
        },
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
internal fun rememberWordmarkBrush(
    state: AmbientAnimationState,
    containerSize: IntSize,
    heroHeightPx: Float,
    textOffsetInContainer: Offset,
): Brush {
    val shader = remember {
        runCatching { RuntimeShader(WORDMARK_BLEND_AGSL) }.getOrNull()
    }
    // Read animTime so the text shader refreshes every frame in lockstep with the background.
    val frameTick = state.animTime

    if (shader == null || containerSize.width <= 0 || containerSize.height <= 0) {
        val (c0, c3) = state.approximateShadowColors()
        return Brush.linearGradient(
            if (state.isDark) listOf(Color.White, c0) else listOf(c0, c3),
        )
    }
    state.applyCommonUniforms(shader, containerSize, heroHeightPx)
    shader.setFloatUniform("uOffset", textOffsetInContainer.x, textOffsetInContainer.y)
    shader.setFloatUniform("uIsDark", if (state.isDark) 1f else 0f)
    // Return a fresh ShaderBrush keyed by frameTick so Compose Text never reuses a stale shader paint.
    return remember(shader, frameTick, textOffsetInContainer, containerSize, state.isDark) {
        ShaderBrush(shader)
    }
}

internal object NativeWordmarkBlend {
    private val setViewBlurModeMethod by lazy {
        runCatching {
            android.view.View::class.java.getMethod("setMiViewBlurMode", Int::class.javaPrimitiveType)
        }.getOrNull()
    }
    private val addBlendColorMethod by lazy {
        runCatching {
            android.view.View::class.java.getMethod(
                "addMiBackgroundBlendColor",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        }.getOrNull()
    }
    private val clearBlendColorMethod by lazy {
        runCatching {
            android.view.View::class.java.getMethod("clearMiBackgroundBlendColor")
        }.getOrNull()
    }
    private val setBgBlurModeMethod by lazy {
        runCatching {
            android.view.View::class.java.getMethod("setMiBackgroundBlurMode", Int::class.javaPrimitiveType)
        }.getOrNull()
    }
    private val setBgBlurRadiusMethod by lazy {
        runCatching {
            android.view.View::class.java.getMethod("setMiBackgroundBlurRadius", Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    val isSupported: Boolean
        get() = setViewBlurModeMethod != null &&
            addBlendColorMethod != null &&
            clearBlendColorMethod != null

    fun applyContainerBlur(view: android.view.View, radiusPx: Int) {
        try {
            setBgBlurModeMethod?.invoke(view, 1)
            setBgBlurRadiusMethod?.invoke(view, radiusPx)
            setViewBlurModeMethod?.invoke(view, 0)
        } catch (_: Throwable) {
        }
    }

    fun applyToText(view: android.view.View, isDark: Boolean): Boolean {
        val setMode = setViewBlurModeMethod ?: return false
        val addColor = addBlendColorMethod ?: return false
        val clear = clearBlendColorMethod ?: return false
        return try {
            clear.invoke(view)
            setMode.invoke(view, 3)
            val colors = if (isDark) {
                intArrayOf(0xE6A1A1A1.toInt(), 0x4DE6E6E6, 0xFF1AF500.toInt())
            } else {
                intArrayOf(0xCC4A4A4A.toInt(), 0xFF4F4F4F.toInt(), 0xFF1AF200.toInt())
            }
            val modes = intArrayOf(if (isDark) 18 else 19, 100, 106)
            for (i in colors.indices) {
                addColor.invoke(view, colors[i], modes[i])
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
