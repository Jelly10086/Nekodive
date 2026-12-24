// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.bk.nekodive.R
import io.bk.nekodive.data.LogExporter
import io.bk.nekodive.data.LogLevel
import io.bk.nekodive.data.RuntimeLogEntry
import io.bk.nekodive.data.TaskSessionLog
import io.bk.nekodive.data.TaskSessionStatus
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.ui.kit.glass.LocalNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.glass.rememberNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.rememberSymbolVector
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.layout.MaxPageContentWidth
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import io.bk.nekodive.ui.kit.layout.NekoTopBarActionButton
import io.bk.nekodive.ui.kit.theme.LocalAppearanceSettings
import io.bk.nekodive.ui.kit.theme.LocalResolvedDarkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LogsMenu {
    None,
    Filter,
    Actions,
}

private enum class SessionStatusFilter(@StringRes val labelRes: Int) {
    All(R.string.wb_logs_filter_all),
    Running(R.string.wb_status_running),
    Completed(R.string.wb_status_completed),
    Failed(R.string.wb_status_failed),
    Cancelled(R.string.wb_status_cancelled),
}

private data class LevelBadgeColors(
    val bg: Color,
    val fg: Color,
    val softBg: Color,
    val softFg: Color,
)

@Composable
private fun levelColors(level: LogLevel): LevelBadgeColors {
    val isDark = LocalResolvedDarkMode.current
    return when (level) {
        LogLevel.Info -> LevelBadgeColors(
            bg = Color(0xFF2196F3),
            fg = Color.White,
            softBg = if (isDark) Color(0x332196F3) else Color(0x1F2196F3),
            softFg = if (isDark) Color(0xFF90CAF9) else Color(0xFF1565C0),
        )

        LogLevel.Warn -> LevelBadgeColors(
            bg = Color(0xFFF5A623),
            fg = Color.White,
            softBg = if (isDark) Color(0x33F5A623) else Color(0x26F5A623),
            softFg = if (isDark) Color(0xFFFFD180) else Color(0xFF9E5A00),
        )

        LogLevel.Error -> LevelBadgeColors(
            bg = Color(0xFFEF4444),
            fg = Color.White,
            softBg = if (isDark) Color(0x33EF4444) else Color(0x22EF4444),
            softFg = if (isDark) Color(0xFFFF8A80) else Color(0xFFC62828),
        )

        LogLevel.Debug -> LevelBadgeColors(
            bg = Color(0xFF64748B),
            fg = Color.White,
            softBg = if (isDark) Color(0x3364748B) else Color(0x1F64748B),
            softFg = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569),
        )
    }
}

@Composable
private fun sessionStatusColors(status: TaskSessionStatus): LevelBadgeColors = when (status) {
    TaskSessionStatus.Running -> levelColors(LogLevel.Info)
    TaskSessionStatus.WaitingTakeover,
    TaskSessionStatus.WaitingConfirmation,
    -> levelColors(LogLevel.Warn)
    TaskSessionStatus.Completed -> {
        val isDark = LocalResolvedDarkMode.current
        LevelBadgeColors(
            bg = Color(0xFF22C55E),
            fg = Color.White,
            softBg = if (isDark) Color(0x3322C55E) else Color(0x1F22C55E),
            softFg = if (isDark) Color(0xFF86EFAC) else Color(0xFF15803D),
        )
    }
    TaskSessionStatus.Failed -> levelColors(LogLevel.Error)
    TaskSessionStatus.Cancelled -> levelColors(LogLevel.Debug)
}

@Composable
fun LogsScreen(
    sessions: List<TaskSessionLog>,
    runtimeLogs: List<RuntimeLogEntry>,
    onRerunPrompt: (String) -> Unit,
    onClearSessions: () -> Unit,
    onClearRuntimeLogs: () -> Unit,
    onBackToWorkbench: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MiuixTheme.colorScheme
    val isDark = LocalResolvedDarkMode.current

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedLevel by remember { mutableStateOf<LogLevel?>(null) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var selectedSessionFilter by remember { mutableStateOf(SessionStatusFilter.All) }
    var expandedSessionId by remember { mutableStateOf<String?>(null) }
    var selectedEntry by remember { mutableStateOf<RuntimeLogEntry?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var activeMenu by remember { mutableStateOf(LogsMenu.None) }
    val filterAnchor = rememberGlassPopupAnchor()
    val actionsAnchor = rememberGlassPopupAnchor()

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                LogExporter.exportZipToUri(context, uri, sessions, runtimeLogs)
            }
            Toast.makeText(
                context,
                AppLocaleManager.string(
                    context,
                    if (ok) R.string.wb_logs_export_success else R.string.wb_logs_export_failed,
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val shareLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        scope.launch(Dispatchers.IO) {
            LogExporter.cleanShareCache(context)
        }
    }

    fun copyText(label: String, text: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(
            context,
            AppLocaleManager.string(context, R.string.wb_logs_copied),
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun shareZip() {
        Toast.makeText(
            context,
            AppLocaleManager.string(context, R.string.wb_logs_share_preparing),
            Toast.LENGTH_SHORT,
        ).show()
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                LogExporter.createShareZipFile(context, sessions, runtimeLogs)
            }
            if (file == null || !file.exists()) {
                Toast.makeText(
                    context,
                    AppLocaleManager.string(context, R.string.wb_logs_share_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            try {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Nekodive Logs")
                    clipData = ClipData.newRawUri("nekodive_logs", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(
                    sendIntent,
                    AppLocaleManager.string(context, R.string.wb_logs_action_share),
                ).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                shareLauncher.launch(chooser)
            } catch (_: Throwable) {
                withContext(Dispatchers.IO) { LogExporter.cleanShareCache(context) }
                Toast.makeText(
                    context,
                    AppLocaleManager.string(context, R.string.wb_logs_share_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    val availableTags = remember(runtimeLogs) {
        runtimeLogs.map { it.tag }.distinct().sorted()
    }
    val effectiveTag = selectedTag?.takeIf { it in availableTags }
    val normalizedQuery = searchQuery.trim()
    val hasActiveFilter = if (selectedTab == 0) {
        selectedSessionFilter != SessionStatusFilter.All
    } else {
        selectedLevel != null || effectiveTag != null
    }

    val reversedRuntimeLogs = remember(runtimeLogs) { runtimeLogs.asReversed() }
    val filteredRuntimeLogs = remember(reversedRuntimeLogs, selectedLevel, effectiveTag, normalizedQuery) {
        reversedRuntimeLogs.filter { entry ->
            (selectedLevel == null || entry.level == selectedLevel) &&
                (effectiveTag == null || entry.tag == effectiveTag) &&
                (
                    normalizedQuery.isEmpty() ||
                        entry.message.contains(normalizedQuery, ignoreCase = true) ||
                        entry.tag.contains(normalizedQuery, ignoreCase = true)
                    )
        }
    }

    val filteredSessions = remember(sessions, selectedSessionFilter, normalizedQuery) {
        sessions.filter { session ->
            val matchStatus = when (selectedSessionFilter) {
                SessionStatusFilter.All -> true
                SessionStatusFilter.Running -> session.status == TaskSessionStatus.Running ||
                    session.status == TaskSessionStatus.WaitingTakeover ||
                    session.status == TaskSessionStatus.WaitingConfirmation
                SessionStatusFilter.Completed -> session.status == TaskSessionStatus.Completed
                SessionStatusFilter.Failed -> session.status == TaskSessionStatus.Failed
                SessionStatusFilter.Cancelled -> session.status == TaskSessionStatus.Cancelled
            }
            val matchQuery = normalizedQuery.isEmpty() ||
                session.prompt.contains(normalizedQuery, ignoreCase = true) ||
                session.modelLabel.contains(normalizedQuery, ignoreCase = true) ||
                session.finalReply.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
                session.steps.any { it.summary.contains(normalizedQuery, ignoreCase = true) }
            matchStatus && matchQuery
        }
    }

    val hasAnyLogs = sessions.isNotEmpty() || runtimeLogs.isNotEmpty()
    val canClearCurrent = if (selectedTab == 0) sessions.isNotEmpty() else runtimeLogs.isNotEmpty()
    val highlightBg = if (isDark) Color(0x66FFB74D) else Color(0x66FFE082)
    val highlightFg = if (isDark) Color(0xFFFFFFFF) else Color(0xFF1A1A1A)

    val logTabs = listOf(
        stringResource(R.string.wb_logs_tab_tasks),
        stringResource(R.string.wb_logs_tab_runtime),
    )

    NekoScaffoldPage(
        title = stringResource(R.string.wb_logs_title),
        onBack = onBackToWorkbench,
        leadingTitle = onBackToWorkbench == null,
        actions = {
            NekoTopBarActionButton(
                icon = MiuixIcons.Symbol.Search,
                contentDescription = stringResource(R.string.wb_logs_search),
                tint = if (searchVisible || normalizedQuery.isNotEmpty()) scheme.primary else scheme.onSurface,
                onClick = {
                    searchVisible = !searchVisible
                    if (!searchVisible) searchQuery = ""
                },
            )
            NekoTopBarActionButton(
                icon = MiuixIcons.Symbol.Filter,
                contentDescription = stringResource(R.string.wb_logs_filter),
                tint = if (hasActiveFilter) scheme.primary else scheme.onSurface,
                modifier = Modifier.glassPopupAnchor(
                    anchor = filterAnchor,
                    cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
                    floating = true,
                ),
                iconModifier = Modifier.glassPopupAnchorContent(filterAnchor),
                onClick = {
                    activeMenu = if (activeMenu == LogsMenu.Filter) LogsMenu.None else LogsMenu.Filter
                },
            )
            NekoTopBarActionButton(
                icon = MiuixIcons.Symbol.More,
                contentDescription = stringResource(R.string.wb_logs_more),
                modifier = Modifier.glassPopupAnchor(
                    anchor = actionsAnchor,
                    cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
                    floating = true,
                ),
                iconModifier = Modifier.glassPopupAnchorContent(actionsAnchor),
                onClick = {
                    activeMenu = if (activeMenu == LogsMenu.Actions) LogsMenu.None else LogsMenu.Actions
                },
            )
        },
        topBarBottomContent = { backdrop ->
            val fallbackBackdrop = rememberNekoGlassBackdrop(scheme.surface)
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                GlassSegmentedTabRow(
                    tabs = logTabs,
                    selectedIndex = selectedTab,
                    onSelect = { index ->
                        selectedTab = index
                        activeMenu = LogsMenu.None
                    },
                    backdrop = backdrop ?: fallbackBackdrop,
                    modifier = Modifier
                        .widthIn(max = MaxPageContentWidth)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(top = 4.dp, bottom = 10.dp),
                )

                AnimatedVisibility(
                    visible = searchVisible,
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                ) {
                    InputField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        onSearch = {},
                        expanded = false,
                        onExpandedChange = {},
                        label = stringResource(R.string.wb_logs_search_placeholder),
                        modifier = Modifier
                            .widthIn(max = MaxPageContentWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 10.dp),
                    )
                }
            }
        },
        overlay = { backdrop ->
            GlassTransformPopup(
                show = activeMenu == LogsMenu.Filter,
                onDismissRequest = { activeMenu = LogsMenu.None },
                anchor = filterAnchor,
                backdrop = backdrop,
                horizontalAlignment = Alignment.End,
                sizing = GlassPopupSizing(minWidth = 220.dp, maxWidth = 280.dp, maxHeight = 520.dp),
                anchorContent = {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.Filter),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = if (hasActiveFilter) scheme.primary else scheme.onSurface,
                    )
                },
            ) {
                // Single Column wrapper avoids the popup's 8-child intrinsic height cap.
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (selectedTab == 1) {
                        PopupSectionLabel(stringResource(R.string.wb_logs_filter_level))
                        GlassPopupItem(
                            text = stringResource(R.string.wb_logs_filter_all),
                            selected = selectedLevel == null,
                            onClick = {
                                selectedLevel = null
                                activeMenu = LogsMenu.None
                            },
                        )
                        listOf(LogLevel.Error, LogLevel.Warn, LogLevel.Info, LogLevel.Debug).forEach { level ->
                            GlassPopupItem(
                                text = LogExporter.levelDisplayName(level),
                                selected = selectedLevel == level,
                                onClick = {
                                    selectedLevel = level
                                    activeMenu = LogsMenu.None
                                },
                            )
                        }
                        if (availableTags.isNotEmpty()) {
                            PopupHairline()
                            PopupSectionLabel(stringResource(R.string.wb_logs_filter_tag))
                            GlassPopupItem(
                                text = stringResource(R.string.wb_logs_filter_all_tags),
                                selected = effectiveTag == null,
                                onClick = {
                                    selectedTag = null
                                    activeMenu = LogsMenu.None
                                },
                            )
                            availableTags.forEach { tag ->
                                GlassPopupItem(
                                    text = tag,
                                    selected = effectiveTag == tag,
                                    onClick = {
                                        selectedTag = tag
                                        activeMenu = LogsMenu.None
                                    },
                                )
                            }
                        }
                    } else {
                        PopupSectionLabel(stringResource(R.string.wb_logs_filter_status))
                        SessionStatusFilter.entries.forEach { filter ->
                            GlassPopupItem(
                                text = stringResource(filter.labelRes),
                                selected = selectedSessionFilter == filter,
                                onClick = {
                                    selectedSessionFilter = filter
                                    activeMenu = LogsMenu.None
                                },
                            )
                        }
                    }
                }
            }

            GlassTransformPopup(
                show = activeMenu == LogsMenu.Actions,
                onDismissRequest = { activeMenu = LogsMenu.None },
                anchor = actionsAnchor,
                backdrop = backdrop,
                horizontalAlignment = Alignment.End,
                sizing = GlassPopupSizing(minWidth = 216.dp, maxWidth = 270.dp),
                anchorContent = {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.More),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = scheme.onSurface,
                    )
                },
            ) {
                GlassPopupItem(
                    text = stringResource(R.string.wb_logs_action_export_zip),
                    icon = rememberSymbolVector(MiuixIcons.Symbol.Download),
                    enabled = hasAnyLogs,
                    onClick = {
                        activeMenu = LogsMenu.None
                        exportLauncher.launch(LogExporter.generateZipFileName())
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_logs_action_share),
                    icon = rememberSymbolVector(MiuixIcons.Symbol.Share),
                    enabled = hasAnyLogs,
                    onClick = {
                        activeMenu = LogsMenu.None
                        shareZip()
                    },
                )
                GlassPopupItem(
                    text = stringResource(R.string.wb_logs_action_copy_view),
                    icon = rememberSymbolVector(MiuixIcons.Symbol.Copy),
                    enabled = if (selectedTab == 0) filteredSessions.isNotEmpty() else filteredRuntimeLogs.isNotEmpty(),
                    onClick = {
                        activeMenu = LogsMenu.None
                        val content = if (selectedTab == 0) {
                            LogExporter.formatAllSessions(filteredSessions)
                        } else {
                            LogExporter.formatAllRuntimeLogs(filteredRuntimeLogs.asReversed())
                        }
                        copyText("Nekodive Logs", content)
                    },
                )
                PopupHairline()
                GlassPopupItem(
                    text = stringResource(R.string.wb_common_clear),
                    icon = rememberSymbolVector(MiuixIcons.Symbol.Delete),
                    enabled = canClearCurrent,
                    contentColor = scheme.error,
                    onClick = {
                        activeMenu = LogsMenu.None
                        showClearDialog = true
                    },
                )
            }

            GlassDialog(
                show = showClearDialog,
                backdrop = backdrop,
                title = stringResource(
                    if (selectedTab == 0) R.string.wb_logs_clear_tasks_title else R.string.wb_logs_clear_runtime_title,
                ),
                summary = stringResource(
                    if (selectedTab == 0) R.string.wb_logs_clear_tasks_summary else R.string.wb_logs_clear_runtime_summary,
                ),
                onDismissRequest = { showClearDialog = false },
            ) {
                NekoGlassDialogActions(
                    confirmText = stringResource(R.string.wb_common_clear),
                    destructive = true,
                    onCancel = { showClearDialog = false },
                    onConfirm = {
                        if (selectedTab == 0) {
                            onClearSessions()
                            selectedSessionFilter = SessionStatusFilter.All
                        } else {
                            onClearRuntimeLogs()
                            selectedLevel = null
                            selectedTag = null
                        }
                        showClearDialog = false
                    },
                )
            }

            val sheetBackdrop = LocalNekoGlassBackdrop.current ?: backdrop
            LogDetailSheet(
                entry = selectedEntry,
                backdrop = sheetBackdrop,
                onDismiss = { selectedEntry = null },
                onCopy = { entry ->
                    copyText("Log Entry", LogExporter.formatEntryForCopy(entry))
                },
            )
        },
    ) {
        if (selectedTab == 0) {
            if (filteredSessions.isEmpty()) {
                item(key = "empty_sessions") {
                    EmptyLogsCard(
                        title = stringResource(
                            if (sessions.isEmpty()) R.string.wb_logs_empty_tasks_title else R.string.wb_logs_empty_tasks_match_title,
                        ),
                        subtitle = stringResource(
                            if (sessions.isEmpty()) R.string.wb_logs_empty_tasks_subtitle else R.string.wb_logs_empty_match_subtitle,
                        ),
                    )
                }
            } else {
                items(
                    items = filteredSessions,
                    key = { it.id },
                ) { session ->
                    val expanded = expandedSessionId == session.id
                    TaskSessionCard(
                        session = session,
                        keyword = normalizedQuery,
                        highlightBg = highlightBg,
                        highlightFg = highlightFg,
                        expanded = expanded,
                        onToggleExpand = {
                            expandedSessionId = if (expanded) null else session.id
                        },
                        onCopy = {
                            copyText("Task Session", LogExporter.formatSessionForCopy(session))
                        },
                        onRerun = { onRerunPrompt(session.prompt) },
                    )
                }
            }
        } else {
            if (filteredRuntimeLogs.isEmpty()) {
                item(key = "empty_runtime") {
                    EmptyLogsCard(
                        title = stringResource(
                            if (runtimeLogs.isEmpty()) R.string.wb_logs_empty_runtime_title else R.string.wb_logs_empty_runtime_match_title,
                        ),
                        subtitle = stringResource(
                            if (runtimeLogs.isEmpty()) R.string.wb_logs_empty_runtime_subtitle else R.string.wb_logs_empty_match_subtitle,
                        ),
                    )
                }
            } else {
                items(
                    items = filteredRuntimeLogs,
                    key = { it.id },
                ) { entry ->
                    RuntimeLogCard(
                        entry = entry,
                        keyword = normalizedQuery,
                        highlightBg = highlightBg,
                        highlightFg = highlightFg,
                        onClick = { selectedEntry = entry },
                    )
                }
            }
        }
    }
}

@Composable
private fun RuntimeLogCard(
    entry: RuntimeLogEntry,
    keyword: String,
    highlightBg: Color,
    highlightFg: Color,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val colors = levelColors(entry.level)
    val timeText = remember(entry.timestamp) { LogExporter.formatCompactDateTime(entry.timestamp) }
    val pidSuffix = remember(entry.uidPid) {
        val parts = entry.uidPid.split(':')
        if (parts.size >= 2) " (${parts[0]}:${parts[1]})" else ""
    }
    val tagText = remember(entry.tag, pidSuffix, keyword, highlightBg, highlightFg) {
        highlightKeyword("${entry.tag}$pidSuffix", keyword, highlightBg, highlightFg)
    }
    val msgText = remember(entry.message, keyword, highlightBg, highlightFg) {
        highlightKeyword(entry.message, keyword, highlightBg, highlightFg)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 16.dp, height = 16.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.bg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = LogExporter.levelShortCode(entry.level),
                    color = colors.fg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(
                text = tagText,
                color = scheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = timeText,
                color = scheme.onSurfaceVariantActions,
                fontSize = 11.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
        Text(
            text = if (entry.uidPid.isNotBlank()) "io.bk.nekodive  (${entry.uidPid})" else "io.bk.nekodive",
            color = scheme.onSurfaceVariantActions,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            text = msgText,
            color = if (entry.level == LogLevel.Error) colors.softFg else scheme.onSurface,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp),
        )
    }
}

@Composable
private fun TaskSessionCard(
    session: TaskSessionLog,
    keyword: String,
    highlightBg: Color,
    highlightFg: Color,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit,
    onRerun: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val colors = sessionStatusColors(session.status)
    val timeText = remember(session.startedAt) { formatSessionTime(session.startedAt) }
    val durationText = remember(session.startedAt, session.finishedAt) {
        session.finishedAt?.let { end ->
            val sec = ((end - session.startedAt).coerceAtLeast(0L) / 1000L)
            if (sec < 60L) "${sec}s" else "${sec / 60}m ${sec % 60}s"
        }
    }
    val stepsText = if (session.steps.size == 1) {
        stringResource(R.string.wb_logs_step_single)
    } else {
        stringResource(R.string.wb_logs_step_plural, session.steps.size)
    }
    val metaText = buildString {
        append(session.modelLabel)
        append("  ")
        append(stepsText)
        if (durationText != null) {
            append("  ")
            append(durationText)
        }
    }
    val promptText = remember(session.prompt, keyword, highlightBg, highlightFg) {
        highlightKeyword(session.prompt, keyword, highlightBg, highlightFg)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        onClick = onToggleExpand,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.bg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = sessionStatusLabel(session.status),
                    color = colors.fg,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Text(
                text = promptText,
                color = scheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = timeText,
                color = scheme.onSurfaceVariantActions,
                fontSize = 11.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Icon(
                imageVector = NekoIcons.ChevronDown,
                contentDescription = stringResource(if (expanded) R.string.wb_common_collapse else R.string.wb_common_expand),
                tint = scheme.onSurfaceVariantActions,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }

        Text(
            text = metaText,
            color = scheme.onSurfaceVariantActions,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                session.steps.forEach { step ->
                    val stepColor = if (step.success) {
                        sessionStatusColors(TaskSessionStatus.Completed).bg
                    } else {
                        levelColors(LogLevel.Error).bg
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (step.success) "✓" else "✕",
                            color = stepColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "#${step.stepIndex} ${step.summary}",
                                    color = scheme.onSurface,
                                    fontSize = 12.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                step.tier?.takeIf { it.isNotBlank() }?.let { tier ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(scheme.surface)
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = tier,
                                            color = scheme.onSurfaceVariantActions,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                            }
                            step.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                Text(
                                    text = detail,
                                    color = scheme.onSurfaceSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }

                session.finalReply?.takeIf { it.isNotBlank() }?.let { reply ->
                    SelectionContainer {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(scheme.surface)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = reply,
                                color = scheme.onSurface,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(
                        text = stringResource(R.string.wb_common_copy),
                        minWidth = 0.dp,
                        minHeight = 32.dp,
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        onClick = onCopy,
                    )
                    TextButton(
                        text = stringResource(R.string.wb_logs_rerun),
                        minWidth = 0.dp,
                        minHeight = 32.dp,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        onClick = onRerun,
                    )
                }
            }
        }
    }
}

@Composable
private fun LogDetailSheet(
    entry: RuntimeLogEntry?,
    backdrop: Backdrop,
    onDismiss: () -> Unit,
    onCopy: (RuntimeLogEntry) -> Unit,
) {
    var shown by remember { mutableStateOf(entry) }
    if (entry != null) shown = entry
    val progressiveBlur = isRuntimeShaderSupported() && LocalAppearanceSettings.current.progressiveBlurEnabled

    GlassBottomSheet(
        show = entry != null,
        backdrop = backdrop,
        progressiveBlur = progressiveBlur,
        title = stringResource(R.string.wb_logs_detail_title),
        insideMargin = DpSize(16.dp, 0.dp),
        onDismissRequest = onDismiss,
        onDismissFinished = { if (entry == null) shown = null },
    ) { contentPadding ->
        shown?.let { item ->
            val scheme = MiuixTheme.colorScheme
            val isDark = LocalResolvedDarkMode.current
            val insetBg = if (isDark) scheme.surfaceContainerHighest else Color(0xFFF3F4F6)
            val colors = levelColors(item.level)
            val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.65f).dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .padding(
                        top = contentPadding.calculateTopPadding() + 4.dp,
                        bottom = contentPadding.calculateBottomPadding() + 16.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.bg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = LogExporter.levelDisplayName(item.level),
                            color = colors.fg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(insetBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = item.tag,
                            color = scheme.onSurface,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                DetailMetaRow(label = stringResource(R.string.wb_logs_detail_time), value = LogExporter.formatTimestamp(item.timestamp))
                if (item.uidPid.isNotBlank()) {
                    DetailMetaRow(label = stringResource(R.string.wb_logs_detail_process), value = item.uidPid)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(12.dp))
                        .background(insetBg)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = item.message,
                            color = if (item.level == LogLevel.Error) colors.softFg else scheme.onSurface,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }

                TextButton(
                    text = stringResource(R.string.wb_common_copy),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = { onCopy(item) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DetailMetaRow(
    label: String,
    value: String,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = scheme.onSurfaceSecondary,
            fontSize = 12.sp,
        )
        Text(
            text = value,
            color = scheme.onSurface,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun EmptyLogsCard(
    title: String,
    subtitle: String,
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 20.dp, vertical = 32.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = NekoIcons.FileText,
                contentDescription = null,
                tint = scheme.onSurfaceVariantActions,
                modifier = Modifier.size(26.dp),
            )
            Text(
                text = title,
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                color = scheme.onSurfaceSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PopupSectionLabel(text: String) {
    Text(
        text = text,
        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(
            horizontal = GlassPopupDefaults.ItemPaddingHorizontal,
            vertical = 6.dp,
        ),
    )
}

@Composable
private fun PopupHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                vertical = GlassPopupDefaults.DividerPaddingVertical,
            )
            .height(GlassPopupDefaults.DividerThickness)
            .background(MiuixTheme.colorScheme.dividerLine),
    )
}

private fun highlightKeyword(
    text: String,
    keyword: String,
    highlightBg: Color,
    highlightFg: Color,
): AnnotatedString {
    if (keyword.isEmpty()) return AnnotatedString(text)
    val lowerText = text.lowercase(Locale.ROOT)
    val lowerKey = keyword.lowercase(Locale.ROOT)
    return buildAnnotatedString {
        append(text)
        var start = 0
        while (start < lowerText.length) {
            val idx = lowerText.indexOf(lowerKey, start)
            if (idx < 0) break
            addStyle(
                style = SpanStyle(background = highlightBg, color = highlightFg, fontWeight = FontWeight.SemiBold),
                start = idx,
                end = idx + lowerKey.length,
            )
            start = idx + lowerKey.length
        }
    }
}

@Composable
private fun sessionStatusLabel(status: TaskSessionStatus): String = stringResource(
    when (status) {
        TaskSessionStatus.Running -> R.string.wb_status_running
        TaskSessionStatus.WaitingTakeover -> R.string.wb_status_waiting_takeover
        TaskSessionStatus.WaitingConfirmation -> R.string.wb_status_waiting_confirmation
        TaskSessionStatus.Completed -> R.string.wb_status_completed
        TaskSessionStatus.Failed -> R.string.wb_status_failed
        TaskSessionStatus.Cancelled -> R.string.wb_status_cancelled
    },
)

private fun formatSessionTime(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
