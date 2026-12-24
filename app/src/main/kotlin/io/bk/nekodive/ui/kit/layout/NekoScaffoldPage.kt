// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.kit.layout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.ui.kit.glass.NekoGlassPopupHost
import io.bk.nekodive.ui.kit.glass.captureNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.currentNekoGlassOverlayBackdrop
import io.bk.nekodive.ui.kit.glass.rememberDemandNekoBackdrop
import io.bk.nekodive.ui.kit.glass.rememberNekoGlassBackdrop
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun NekoScaffoldPage(
    title: String,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    topBarBottomContent: @Composable (Backdrop, Boolean) -> Unit = { _, _ -> },
    overlay: @Composable BoxScope.(Backdrop) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    scrollBehavior: ScrollBehavior = MiuixScrollBehavior(),
    compactTitle: Boolean = false,
    leadingTitle: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val surfaceColor = MiuixTheme.colorScheme.surface
    val pageBackdrop = rememberNekoGlassBackdrop(surfaceColor)
    val sceneBackdrop = rememberDemandNekoBackdrop(surfaceColor)
    val overlayBackdrop = currentNekoGlassOverlayBackdrop(sceneBackdrop) ?: sceneBackdrop
    val isContentScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }
    val useLeadingTitle = leadingTitle && onBack == null
    val expandable = !compactTitle && !useLeadingTitle && !rememberIsWideScreen()
    val scrollState = scrollBehavior.state
    val isTopBarGlassActive by remember(listState, scrollState) {
        derivedStateOf {
            listState.canScrollBackward ||
                scrollState.contentOffset < -1f ||
                scrollState.overscrollOffset < -1f
        }
    }
    val onOverscrollChanged: (Float) -> Unit = remember(scrollState) {
        { scrollState.overscrollOffset = it }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .then(sceneBackdrop.captureModifier()),
            containerColor = surfaceColor,
            popupHost = { NekoGlassPopupHost() },
            topBar = {
                NekoAdaptiveTopAppBar(
                    title = if (useLeadingTitle) "" else title,
                    backdrop = if (isTopBarGlassActive) pageBackdrop else null,
                    expandable = expandable,
                    scrollBehavior = scrollBehavior,
                    isContentScrolled = isContentScrolled,
                    navigationIcon = {
                        if (onBack != null) {
                            NekoTopBarBackButton(onClick = onBack)
                        } else if (useLeadingTitle) {
                            Text(
                                text = title,
                                color = MiuixTheme.colorScheme.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    },
                    actions = actions,
                    bottomContent = { topBarBottomContent(pageBackdrop, isTopBarGlassActive) },
                )
            },
        ) { innerPadding ->
            WidePageContent { sidePadding ->
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .captureNekoGlassBackdrop(if (isTopBarGlassActive) pageBackdrop else null)
                        .scrollEndHaptic()
                        .overScrollVertical(onOffsetChanged = onOverscrollChanged)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = PaddingValues(
                        start = sidePadding,
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        end = sidePadding,
                    ),
                ) {
                    content()
                    item(key = "bottom_spacer") {
                        Spacer(
                            modifier = Modifier
                                .height(24.dp)
                                .navigationBarsPadding(),
                        )
                    }
                }
            }
        }
        overlay(overlayBackdrop)
    }
}
