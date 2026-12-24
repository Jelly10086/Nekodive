// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.kit.layout

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.R
import io.bk.nekodive.data.ConversationRecord
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.theme.LocalResolvedDarkMode
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConversationSidebar(
    conversations: List<ConversationRecord>,
    activeConversationId: String?,
    onCollapseSidebar: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onOpenConversationMenu: (ConversationRecord, GlassPopupAnchor) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current
    val searchState = rememberTextFieldState("")
    val searchQuery = searchState.text.toString()
    var showArchived by remember { mutableStateOf(false) }

    val archivedCount = remember(conversations) { conversations.count(ConversationRecord::isArchived) }
    val normalizedQuery = remember(searchQuery) { searchQuery.trim() }
    val filteredConversations = remember(conversations, showArchived, normalizedQuery) {
        conversations
            .filter { it.isArchived == showArchived }
            .filter { record ->
                normalizedQuery.isEmpty() ||
                    record.title.contains(normalizedQuery, ignoreCase = true) ||
                    record.messages.any { it.text.contains(normalizedQuery, ignoreCase = true) }
            }
    }

    val panelBg = if (isDark) Color(0xFF141418) else Color(0xFFF6F6F8)
    val searchBg = if (isDark) Color(0xFF222228) else Color.White

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(panelBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        // Top header: app icon + brand title + flat sidebar collapse button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.ic_neocat_brand),
                contentDescription = "Nekodive",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            Text(
                text = "Nekodive",
                color = scheme.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCollapseSidebar),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NekoIcons.PanelLeft,
                    contentDescription = stringResource(R.string.wb_sidebar_collapse),
                    tint = scheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Flat new conversation row above the conversation list
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onNewConversation)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = NekoIcons.SquarePen,
                contentDescription = null,
                tint = scheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.wb_sidebar_new_chat),
                color = scheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(10.dp))

        // Section header with archive switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(
                    if (showArchived) R.string.wb_sidebar_section_archived else R.string.wb_sidebar_section_chats,
                ),
                color = scheme.onSurfaceVariantActions,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (showArchived || archivedCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (showArchived) scheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                        )
                        .clickable { showArchived = !showArchived }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = if (showArchived) {
                            stringResource(R.string.wb_sidebar_back_to_chats)
                        } else {
                            stringResource(R.string.wb_sidebar_archived_count, archivedCount)
                        },
                        color = if (showArchived) scheme.primary else scheme.onSurfaceVariantSummary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Conversation list or empty state
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (filteredConversations.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isDark) Color(0xFF23232A) else Color(0xFFECECEF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (showArchived) NekoIcons.Folder else NekoIcons.FileText,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariantActions,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = when {
                            normalizedQuery.isNotEmpty() -> stringResource(R.string.wb_sidebar_empty_search_title)
                            showArchived -> stringResource(R.string.wb_sidebar_empty_archived_title)
                            else -> stringResource(R.string.wb_sidebar_empty_title)
                        },
                        color = scheme.onSurface,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = when {
                            normalizedQuery.isNotEmpty() -> stringResource(R.string.wb_sidebar_empty_search_hint)
                            showArchived -> stringResource(R.string.wb_sidebar_empty_archived_hint)
                            else -> stringResource(R.string.wb_sidebar_empty_hint)
                        },
                        color = scheme.onSurfaceVariantSummary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(
                        items = filteredConversations,
                        key = { it.id },
                    ) { record ->
                        ConversationRow(
                            record = record,
                            selected = record.id == activeConversationId,
                            onClick = { onSelectConversation(record.id) },
                            onOpenMenu = { anchor -> onOpenConversationMenu(record, anchor) },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Bottom bar: search pill + settings icon
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(searchBg)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = rememberSymbolPainter(MiuixIcons.Symbol.Search),
                    contentDescription = null,
                    tint = scheme.onSurfaceVariantActions,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = stringResource(R.string.wb_sidebar_search_placeholder),
                            color = scheme.onSurfaceVariantActions,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        state = searchState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = TextStyle(
                            color = scheme.onSurface,
                            fontSize = 13.5.sp,
                        ),
                        cursorBrush = SolidColor(scheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = NekoIcons.X,
                        contentDescription = stringResource(R.string.wb_common_clear),
                        tint = scheme.onSurfaceVariantActions,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { searchState.clearText() },
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(searchBg)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NekoIcons.Settings,
                    contentDescription = stringResource(R.string.wb_sidebar_settings),
                    tint = scheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ConversationRow(
    record: ConversationRecord,
    selected: Boolean,
    onClick: () -> Unit,
    onOpenMenu: (GlassPopupAnchor) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current
    val rowBg = when {
        selected && isDark -> Color(0xFF282830)
        selected -> Color.White
        else -> Color.Transparent
    }
    val timeLabel = remember(record.updatedAt) { formatSidebarTime(record.updatedAt) }
    val menuAnchor = rememberGlassPopupAnchor()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.title,
                color = scheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = timeLabel,
                color = scheme.onSurfaceVariantActions,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .glassPopupAnchor(anchor = menuAnchor, cornerRadius = 15.dp)
                .clip(CircleShape)
                .clickable { onOpenMenu(menuAnchor) }
                .glassPopupAnchorContent(menuAnchor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = rememberSymbolPainter(MiuixIcons.Symbol.More),
                contentDescription = stringResource(R.string.wb_sidebar_more_actions),
                tint = scheme.onSurfaceVariantActions,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun formatSidebarTime(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
