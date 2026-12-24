// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.kit.components

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.R
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.motion.NekoMotion
import io.bk.nekodive.ui.kit.theme.NekoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

enum class AgentCapsuleState {
    Working,
    Listening,
    Idle,
    Takeover,
}

@Composable
fun AgentStatusCapsule(
    state: AgentCapsuleState,
    label: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCapsuleClick: (() -> Unit)? = null,
    isEditing: Boolean = false,
    onTextClick: (() -> Unit)? = null,
    onSubmitText: ((String) -> Unit)? = null,
    onCancelEdit: (() -> Unit)? = null,
) {
    val colors = NekoTheme.colors
    val scheme = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    val draftState = rememberTextFieldState("")
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(isEditing) {
        if (isEditing) {
            draftState.clearText()
            delay(60L)
            runCatching { focusRequester.requestFocus() }.onFailure { }
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    val startPadding = when {
        isEditing -> 14.dp
        state == AgentCapsuleState.Working || state == AgentCapsuleState.Idle -> 10.dp
        else -> 15.dp
    }

    fun submitDraft() {
        val text = draftState.text.toString().trim()
        if (text.isNotEmpty()) {
            draftState.clearText()
            onSubmitText?.invoke(text)
        } else {
            onCancelEdit?.invoke()
        }
    }

    val matchedSlashCommand = if (isEditing) {
        matchCapsuleSlashCommand(draftState.text.toString())
    } else {
        null
    }
    var displayedSlashCommand by remember { mutableStateOf<CapsuleSlashCommand?>(null) }
    if (matchedSlashCommand != null) {
        displayedSlashCommand = matchedSlashCommand
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .height(if (isEditing) 44.dp else 40.dp)
            .clip(CircleShape)
            .background(colors.capsuleBackground)
            .then(
                if (isEditing) {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                } else {
                    Modifier
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                val downTime = System.currentTimeMillis()
                                scope.launch { scale.animateTo(0.95f, NekoMotion.PressDownFloat) }
                                waitForUpOrCancellation()
                                val holdMs = (70L - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                                scope.launch {
                                    if (holdMs > 0L) delay(holdMs)
                                    scale.animateTo(1f, NekoMotion.PressReleaseFloat)
                                }
                            }
                        }
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onCapsuleClick?.invoke() ?: onActionClick() },
                        )
                },
            )
            .padding(start = startPadding, end = if (isEditing) 6.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isEditing) {
            Box(
                modifier = Modifier
                    .width(208.dp)
                    .padding(end = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (draftState.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.wb_capsule_input_placeholder),
                        color = Color(0x88FFFFFF),
                        fontSize = 13.5.sp,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    state = draftState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = 13.5.sp,
                    ),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    onKeyboardAction = KeyboardActionHandler { submitDraft() },
                    modifier = Modifier
                        .width(208.dp)
                        .focusRequester(focusRequester),
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable { onCancelEdit?.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NekoIcons.X,
                    contentDescription = stringResource(R.string.wb_common_cancel),
                    tint = Color(0xB3FFFFFF),
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (draftState.text.isNotBlank()) scheme.primary else Color(0x2EFFFFFF))
                    .clickable { submitDraft() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NekoIcons.Send,
                    contentDescription = stringResource(R.string.wb_common_send),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
            return@Row
        }

        when (state) {
            AgentCapsuleState.Working -> {
                AgentCursorIndicator(size = 26.dp, animated = true, tint = Color.White)
                Spacer(Modifier.width(6.dp))
            }

            AgentCapsuleState.Idle -> {
                AgentCursorIndicator(size = 26.dp, animated = false, tint = Color.White, alpha = 0.6f)
                Spacer(Modifier.width(6.dp))
            }

            AgentCapsuleState.Listening -> {
                CapsuleVoiceBars()
                Spacer(Modifier.width(10.dp))
            }

            AgentCapsuleState.Takeover -> {
                Icon(
                    imageVector = NekoIcons.CircleAlert,
                    contentDescription = null,
                    tint = colors.capsuleWarm,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(10.dp))
            }
        }

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (onTextClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onTextClick,
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 2.dp, vertical = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (state == AgentCapsuleState.Working) {
                NekoShimmerText(
                    text = label,
                    baseColor = Color(0x73F4F4F6),
                    highlightColor = Color.White,
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
                    modifier = Modifier.widthIn(max = 210.dp),
                )
            } else {
                Text(
                    text = label,
                    color = colors.capsuleText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 210.dp),
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        CapsuleActionButton(
            state = state,
            onClick = onActionClick,
        )
    }

    // Expands downward inside the top-anchored WRAP_CONTENT overlay window so the input row never jumps.
    AnimatedVisibility(
        visible = matchedSlashCommand != null,
        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(tween(140)),
        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
    ) {
        val command = displayedSlashCommand ?: return@AnimatedVisibility
        Row(
            modifier = Modifier
                .padding(top = 6.dp)
                .width(292.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.capsuleBackground)
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                .clickable {
                    val completed = "${command.command} "
                    draftState.edit {
                        replace(0, length, completed)
                        placeCursorAtEnd()
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NekoIcons.Sparkles,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = command.command,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = stringResource(command.descriptionRes),
                color = Color(0xB3FFFFFF),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
    }
}

private data class CapsuleSlashCommand(
    val command: String,
    @param:StringRes val descriptionRes: Int,
)

private val CapsuleSlashCommands = listOf(
    CapsuleSlashCommand(
        command = "/compact",
        descriptionRes = R.string.wb_slash_compact_description,
    ),
)

private fun matchCapsuleSlashCommand(input: String): CapsuleSlashCommand? {
    val raw = input.trimStart()
    val token = if (raw.startsWith('\uFF0F')) "/${raw.substring(1)}" else raw
    if (!token.startsWith('/') || token.any { it.isWhitespace() }) return null
    return CapsuleSlashCommands.firstOrNull { it.command.startsWith(token, ignoreCase = true) }
}

@Composable
private fun CapsuleVoiceBars() {
    val heights = listOf(7.dp, 15.dp, 11.dp, 7.dp)
    val delays = listOf(0, 180, 360, 540)
    val transition = rememberInfiniteTransition(label = "voiceBars")

    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(16.dp),
    ) {
        heights.forEachIndexed { idx, maxH ->
            val scaleY by transition.animateFloat(
                initialValue = 0.55f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 600, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                    initialStartOffset = StartOffset(delays[idx]),
                ),
                label = "bar$idx",
            )
            val barH: Dp = maxH * scaleY
            Box(
                modifier = Modifier
                    .width(2.2.dp)
                    .height(barH)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.85f + 0.15f * scaleY)),
            )
        }
    }
}

@Composable
private fun CapsuleActionButton(
    state: AgentCapsuleState,
    onClick: () -> Unit,
) {
    val colors = NekoTheme.colors
    val scope = rememberCoroutineScope()
    val btnScale = remember { Animatable(1f) }
    val bgColor = when (state) {
        AgentCapsuleState.Working, AgentCapsuleState.Listening -> colors.capsuleStopBg
        AgentCapsuleState.Idle -> colors.capsuleWarm.copy(alpha = 0.20f)
        AgentCapsuleState.Takeover -> colors.capsuleWarm
    }

    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()
                    scope.launch { btnScale.animateTo(0.86f, NekoMotion.PressDownFloat) }
                    waitForUpOrCancellation()
                    val holdMs = (65L - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                    scope.launch {
                        if (holdMs > 0L) delay(holdMs)
                        btnScale.animateTo(1f, NekoMotion.PressReleaseFloat)
                    }
                }
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = btnScale.value
                    scaleY = btnScale.value
                }
                .size(26.dp)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center,
        ) {
        when (state) {
            AgentCapsuleState.Working, AgentCapsuleState.Listening -> {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(colors.capsuleStopFg),
                )
            }

            AgentCapsuleState.Idle -> {
                Icon(
                    imageVector = NekoIcons.PlayTriangle,
                    contentDescription = stringResource(R.string.wb_capsule_start),
                    tint = colors.capsuleWarm,
                    modifier = Modifier
                        .padding(start = 1.dp)
                        .size(21.dp),
                )
            }

            AgentCapsuleState.Takeover -> {
                Icon(
                    imageVector = NekoIcons.Hand,
                    contentDescription = stringResource(R.string.wb_capsule_takeover),
                    tint = colors.capsuleWarmInk,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
}
