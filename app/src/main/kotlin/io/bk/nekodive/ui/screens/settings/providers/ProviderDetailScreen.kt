// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings.providers

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.bk.nekodive.R
import io.bk.nekodive.data.AppSettings
import io.bk.nekodive.data.SettingsRepository
import io.bk.nekodive.data.provider.ProviderAuthMode
import io.bk.nekodive.data.provider.ProviderSetting
import io.bk.nekodive.data.provider.availableAccountMode
import io.bk.nekodive.model.ModelClient
import io.bk.nekodive.model.auth.OAuthEndpoints
import io.bk.nekodive.model.provider.ProviderUrls
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.glass.NekoGlassPopupHost
import io.bk.nekodive.ui.kit.glass.captureNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.currentNekoGlassOverlayBackdrop
import io.bk.nekodive.ui.kit.glass.rememberDemandNekoBackdrop
import io.bk.nekodive.ui.kit.glass.rememberNekoGlassBackdrop
import io.bk.nekodive.ui.kit.layout.NekoAdaptiveTopAppBar
import io.bk.nekodive.ui.kit.layout.NekoTopBarBackButton
import io.bk.nekodive.ui.kit.layout.WidePageContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.utils.springAnimateToPage

/**
 * Provider detail screen with Config and Models tabs. When [providerId] is `null`, opens the creation flow with only the Config tab.
 */
@Composable
fun ProviderDetailScreen(
    providerId: String?,
    settings: AppSettings,
    settingsRepository: SettingsRepository,
    modelClient: ModelClient,
    onOpenModelEditor: (providerId: String, modelEntryId: String?) -> Unit,
    onProviderCreated: (String) -> Unit,
    onBack: () -> Unit,
) {
    val existing = providerId?.let { id -> settings.providers.firstOrNull { it.id == id } }
    if (providerId != null && existing == null) {
        LaunchedEffect(providerId) { onBack() }
        return
    }
    val context = LocalContext.current
    val provider = existing ?: remember { ProviderConfigDraft.blank() }
    val isNew = existing == null
    val detailTabs = listOf(
        stringResource(R.string.st_prov_tab_config),
        stringResource(R.string.st_prov_tab_models),
    )
    val scope = rememberCoroutineScope()
    val surfaceColor = MiuixTheme.colorScheme.surface
    val pageBackdrop = rememberNekoGlassBackdrop(surfaceColor)
    val sceneBackdrop = rememberDemandNekoBackdrop(surfaceColor)
    val overlayBackdrop = currentNekoGlassOverlayBackdrop(sceneBackdrop) ?: sceneBackdrop
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { if (isNew) 1 else detailTabs.size })
    val configListState = rememberLazyListState()
    val modelsListState = rememberLazyListState()
    val configScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val modelsScrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val activeListState = if (pagerState.currentPage == 0) configListState else modelsListState
    val activeScrollBehavior = if (pagerState.currentPage == 0) configScrollBehavior else modelsScrollBehavior
    val isContentScrolled by remember(activeListState) { derivedStateOf { activeListState.canScrollBackward } }
    val isTopBarGlassActive by remember(activeListState, activeScrollBehavior) {
        derivedStateOf {
            activeListState.canScrollBackward ||
                activeScrollBehavior.state.contentOffset < -1f ||
                activeScrollBehavior.state.overscrollOffset < -1f
        }
    }
    var dialogHost by remember { mutableStateOf<(@Composable (Backdrop) -> Unit)?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .then(sceneBackdrop.captureModifier()),
            containerColor = surfaceColor,
            popupHost = { NekoGlassPopupHost() },
            topBar = {
                NekoAdaptiveTopAppBar(
                    title = if (isNew) stringResource(R.string.st_prov_new_title) else provider.displayName(context),
                    backdrop = if (isTopBarGlassActive) pageBackdrop else null,
                    scrollBehavior = activeScrollBehavior,
                    isContentScrolled = isContentScrolled,
                    navigationIcon = { NekoTopBarBackButton(onClick = onBack) },
                    bottomContent = {
                        if (!isNew) {
                            GlassSegmentedTabRow(
                                tabs = detailTabs,
                                selectedIndex = pagerState.targetPage,
                                onSelect = { index -> scope.launch { pagerState.springAnimateToPage(index) } },
                                backdrop = pageBackdrop,
                                surfaceAlpha = if (isTopBarGlassActive) 1f else 0f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = GlassTopAppBarDefaults.HorizontalPadding)
                                    .padding(top = 6.dp, bottom = 12.dp),
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            WidePageContent { sidePadding ->
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = false,
                    beyondViewportPageCount = 1,
                    modifier = Modifier
                        .fillMaxSize()
                        .captureNekoGlassBackdrop(if (isTopBarGlassActive) pageBackdrop else null),
                ) { page ->
                    val topPadding = innerPadding.calculateTopPadding() + 8.dp
                    if (page == 0) {
                        ProviderConfigTab(
                            provider = provider,
                            isNew = isNew,
                            settingsRepository = settingsRepository,
                            modelClient = modelClient,
                            listState = configListState,
                            scrollBehavior = configScrollBehavior,
                            sidePadding = sidePadding,
                            topPadding = topPadding,
                            onCreated = onProviderCreated,
                            onDeleted = onBack,
                            onShowDialog = { dialogHost = it },
                        )
                    } else {
                        ProviderModelsTab(
                            provider = provider,
                            selectedModelId = settings.selectedModelId.takeIf { settings.selectedProviderId == provider.id },
                            settingsRepository = settingsRepository,
                            modelClient = modelClient,
                            listState = modelsListState,
                            scrollBehavior = modelsScrollBehavior,
                            sidePadding = sidePadding,
                            topPadding = topPadding,
                            pageBackdrop = overlayBackdrop,
                            onOpenModelEditor = { modelId -> onOpenModelEditor(provider.id, modelId) },
                            onShowDialog = { dialogHost = it },
                        )
                    }
                }
            }
        }
        dialogHost?.invoke(overlayBackdrop)
    }
}

@Composable
internal fun ProviderLazyColumn(
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    sidePadding: Dp,
    topPadding: Dp,
    modifier: Modifier = Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .scrollEndHaptic()
            .overScrollVertical(onOffsetChanged = { scrollBehavior.state.overscrollOffset = it })
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = PaddingValues(start = sidePadding, top = topPadding, end = sidePadding),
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

@Composable
private fun ProviderConfigTab(
    provider: ProviderSetting,
    isNew: Boolean,
    settingsRepository: SettingsRepository,
    modelClient: ModelClient,
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    sidePadding: Dp,
    topPadding: Dp,
    onCreated: (String) -> Unit,
    onDeleted: () -> Unit,
    onShowDialog: ((@Composable (Backdrop) -> Unit)?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentials = modelClient.credentials
    var draft by remember(provider.id) {
        mutableStateOf(ProviderConfigDraft.from(provider, if (isNew) "" else credentials.apiKey(provider.id)))
    }
    var headersExpanded by remember(provider.id) { mutableStateOf(provider.customHeaders.isNotEmpty()) }
    var bodyExpanded by remember(provider.id) { mutableStateOf(provider.customBody.isNotEmpty()) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var testStatus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var working by remember { mutableStateOf(false) }
    var apiKeyVisible by remember(provider.id) { mutableStateOf(false) }
    var browserError by remember { mutableStateOf<String?>(null) }

    val loginController = remember(provider.id) {
        ProviderLoginController(
            context = context,
            providerId = provider.id,
            scope = scope,
            settingsRepository = settingsRepository,
            modelClient = modelClient,
            onPrompt = { prompt -> browserError = openExternalLink(context, prompt.authorizationUrl) },
        )
    }
    val loginState by loginController.state.collectAsState()
    LaunchedEffect(loginController, draft.authMode) { loginController.load(draft.authMode) }

    val busy = working || loginState.isBusy
    val accountMode = if (isNew) null else provider.availableAccountMode()
    val protocolOptions = remember(provider.id, isNew) { provider.allowedProtocols(isNew) }

    fun buildProvider(): ProviderSetting = draft.toProvider(provider)

    fun persistApiKey(id: String) {
        if (!draft.isAccount) credentials.setApiKey(id, draft.apiKey)
    }

    val onSave: () -> Unit = save@{
        draft.validate(context)?.let {
            status = context.getString(R.string.st_failed_with_reason, it) to true
            return@save
        }
        val built = buildProvider()
        if (isNew) {
            val created = settingsRepository.addProvider(built)
            persistApiKey(created.id)
            status = context.getString(R.string.st_prov_created) to false
            onCreated(created.id)
        } else {
            settingsRepository.updateProvider(built)
            persistApiKey(built.id)
            if (built.isEnabled) settingsRepository.selectProvider(built.id)
            status = context.getString(
                if (built.isEnabled) R.string.st_saved else R.string.st_prov_saved_disabled,
            ) to false
        }
    }

    val onTest: () -> Unit = test@{
        draft.validate(context)?.let {
            testStatus = context.getString(R.string.st_failed_with_reason, it) to true
            return@test
        }
        scope.launch {
            working = true
            testStatus = context.getString(R.string.st_prov_testing) to false
            try {
                val target = buildProvider()
                // The draft API key is used only for this test and does not overwrite the saved key.
                val apiKey = draft.apiKey.trim().takeUnless { target.authMode.isAccount }
                testStatus = modelClient.testConnection(target, apiKey) to false
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                testStatus = context.getString(
                    R.string.st_failed_with_reason,
                    error.message ?: error.javaClass.simpleName,
                ) to true
            } finally {
                working = false
            }
        }
    }

    ProviderLazyColumn(listState, scrollBehavior, sidePadding, topPadding) {
        item(key = "connection_fields") {
            ProviderSection(title = stringResource(R.string.st_prov_section_connection)) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ProviderTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = stringResource(R.string.st_prov_field_name),
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!draft.isAccount) {
                        ConnectionFields(
                            draft = draft,
                            enabled = !busy,
                            apiKeyVisible = apiKeyVisible,
                            onToggleApiKey = { apiKeyVisible = !apiKeyVisible },
                            onDraftChange = { draft = it },
                        )
                    }
                }
            }
        }

        item(key = "protocol_auth") {
            ProviderSection(title = stringResource(R.string.st_prov_section_protocol_auth)) {
                if (!draft.isAccount) {
                    GlassDropdownPreference(
                        title = stringResource(R.string.st_prov_protocol),
                        summary = draft.protocol.localizedSummary(context),
                        items = protocolOptions.map { it.displayName },
                        selectedIndex = protocolOptions.indexOf(draft.protocol).coerceAtLeast(0),
                        backdrop = currentNekoGlassOverlayBackdrop(),
                        enabled = !busy,
                        onSelectedIndexChange = { index ->
                            protocolOptions.getOrNull(index)?.let { next ->
                                draft = draft.withProtocol(next, provider.id.takeIf { provider.isBuiltIn })
                            }
                        },
                    )
                }
                if (accountMode != null) {
                    GlassDropdownPreference(
                        title = stringResource(R.string.st_prov_auth_mode),
                        items = listOf(
                            stringResource(R.string.st_prov_auth_api_key),
                            stringResource(R.string.st_prov_auth_account),
                        ),
                        selectedIndex = if (draft.isAccount) 1 else 0,
                        backdrop = currentNekoGlassOverlayBackdrop(),
                        enabled = !busy,
                        onSelectedIndexChange = { index ->
                            draft = draft.withAuthMode(if (index == 0) ProviderAuthMode.API_KEY else accountMode, provider)
                        },
                    )
                }
                if (draft.isAccount) {
                    ProviderAccountControls(
                        state = loginState,
                        enabled = !working,
                        browserError = browserError,
                        onOpenBrowser = {
                            loginState.prompt?.let { browserError = openExternalLink(context, it.authorizationUrl) }
                        },
                        onManageUsage = { browserError = openExternalLink(context, OAuthEndpoints.CODEX_USAGE_URL) },
                        onLogin = {
                            draft.validate(context)?.let { message ->
                                status = context.getString(R.string.st_failed_with_reason, message) to true
                                return@ProviderAccountControls
                            }
                            loginController.login(buildProvider())
                        },
                        onDisconnect = loginController::disconnect,
                        onCancel = loginController::cancel,
                    )
                }
                BasicComponent(
                    title = stringResource(R.string.st_prov_test_connection),
                    summary = testStatus?.first,
                    enabled = !busy,
                    onClick = onTest,
                )
            }
        }

        item(key = "headers") {
            ProviderHeadersEditor(
                headers = draft.headers,
                expanded = headersExpanded,
                enabled = !busy,
                onExpandedChange = { headersExpanded = it },
                onHeadersChange = { draft = draft.copy(headers = it) },
            )
        }

        item(key = "custom_body") {
            ProviderCustomBodyEditor(
                json = draft.customBodyJson,
                expanded = bodyExpanded,
                enabled = !busy,
                onExpandedChange = { bodyExpanded = it },
                onJsonChange = { draft = draft.copy(customBodyJson = it) },
            )
        }

        item(key = "preferences") {
            ProviderSection(title = stringResource(R.string.st_prov_section_status)) {
                SwitchPreference(
                    title = stringResource(R.string.st_enable),
                    checked = draft.isEnabled,
                    enabled = !busy,
                    onCheckedChange = { draft = draft.copy(isEnabled = it) },
                )
            }
            SmallTitle(text = stringResource(R.string.st_prov_section_system_prompt))
            ProviderTextField(
                value = draft.systemPrompt,
                onValueChange = { draft = draft.copy(systemPrompt = it) },
                label = stringResource(R.string.st_prov_system_prompt_hint),
                minLines = 4,
                maxLines = 10,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            )
        }

        item(key = "actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TextButton(
                    text = stringResource(if (isNew) R.string.st_create else R.string.st_save),
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = onSave,
                )
                if (!isNew) {
                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(
                        text = stringResource(
                            if (provider.isBuiltIn) R.string.st_prov_reset_defaults else R.string.st_prov_remove_title,
                        ),
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                        onClick = {
                            onShowDialog { backdrop ->
                                var show by remember { mutableStateOf(true) }
                                GlassDialog(
                                    show = show,
                                    backdrop = backdrop,
                                    title = stringResource(
                                        if (provider.isBuiltIn) R.string.st_prov_reset_defaults else R.string.st_prov_remove_title,
                                    ),
                                    summary = if (provider.isBuiltIn) {
                                        stringResource(R.string.st_prov_reset_summary, provider.displayName(context))
                                    } else {
                                        stringResource(R.string.st_prov_remove_summary, provider.displayName(context))
                                    },
                                    onDismissRequest = { show = false },
                                    onDismissFinished = { onShowDialog(null) },
                                ) {
                                    NekoGlassDialogActions(
                                        cancelText = stringResource(R.string.st_cancel),
                                        confirmText = stringResource(
                                            if (provider.isBuiltIn) R.string.st_restore else R.string.st_remove,
                                        ),
                                        destructive = true,
                                        onCancel = { show = false },
                                        onConfirm = {
                                            show = false
                                            if (provider.isBuiltIn) {
                                                settingsRepository.resetBuiltIn(provider.id)?.let { reset ->
                                                    draft = ProviderConfigDraft.from(reset, credentials.apiKey(reset.id))
                                                }
                                                status = context.getString(R.string.st_prov_reset_done) to false
                                            } else {
                                                settingsRepository.deleteProvider(provider.id)
                                                credentials.forget(provider.id)
                                                onDeleted()
                                            }
                                        },
                                    )
                                }
                            }
                        },
                    )
                }
                status?.let { (message, isError) ->
                    StatusMessage(
                        message = message,
                        isError = isError,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionFields(
    draft: ProviderConfigDraft,
    enabled: Boolean,
    apiKeyVisible: Boolean,
    onToggleApiKey: () -> Unit,
    onDraftChange: (ProviderConfigDraft) -> Unit,
) {
    val preview = ProviderUrls.previewInferenceUrl(
        protocol = draft.protocol,
        baseUrl = draft.baseUrl,
        vertexProject = draft.vertexProject,
        vertexLocation = draft.vertexLocation,
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ProviderTextField(
                value = draft.baseUrl,
                onValueChange = { onDraftChange(draft.copy(baseUrl = it)) },
                label = "Base URL",
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = if (preview != null) {
                    "POST $preview"
                } else {
                    stringResource(R.string.st_prov_example_base_url, draft.protocol.placeholderBaseUrl)
                },
                style = MiuixTheme.textStyles.footnote2.copy(fontFamily = if (preview != null) FontFamily.Monospace else null),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        ProviderTextField(
            value = draft.apiKey,
            onValueChange = { onDraftChange(draft.copy(apiKey = it)) },
            label = stringResource(R.string.st_prov_auth_api_key),
            enabled = enabled,
            masked = !apiKeyVisible,
            trailingIcon = {
                IconButton(
                    onClick = onToggleApiKey,
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Icon(
                        painter = rememberSymbolPainter(if (apiKeyVisible) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide),
                        contentDescription = stringResource(if (apiKeyVisible) R.string.st_hide else R.string.st_show),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (draft.protocol.isVertexAi) {
            ProviderTextField(
                value = draft.vertexProject,
                onValueChange = { onDraftChange(draft.copy(vertexProject = it)) },
                label = "Project ID",
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
            ProviderTextField(
                value = draft.vertexLocation,
                onValueChange = { onDraftChange(draft.copy(vertexLocation = it)) },
                label = "Location",
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ProviderAccountControls(
    state: LoginUiState,
    enabled: Boolean,
    browserError: String?,
    onOpenBrowser: () -> Unit,
    onManageUsage: () -> Unit,
    onLogin: () -> Unit,
    onDisconnect: () -> Unit,
    onCancel: () -> Unit,
) {
    val account = state.account
    val prompt = state.prompt
    val loggedIn = account != null && !account.needsReauthentication
    val brand = if (state.authMode == ProviderAuthMode.XAI_GROK) "Grok" else "ChatGPT"
    val title = account?.email ?: account?.displayName ?: stringResource(R.string.st_prov_account_title, brand)
    val summary = browserError ?: state.message ?: stringResource(
        when (state.phase) {
            LoginPhase.Loading -> R.string.st_prov_account_loading
            LoginPhase.Authorizing -> if (prompt == null) R.string.st_prov_account_preparing else R.string.st_prov_account_complete_in_browser
            LoginPhase.SyncingModels -> R.string.st_prov_account_syncing_models
            LoginPhase.Disconnecting -> R.string.st_prov_account_signing_out
            LoginPhase.Idle -> when {
                account == null -> if (state.authMode == ProviderAuthMode.XAI_GROK) {
                    R.string.st_prov_account_sign_in_device_code
                } else {
                    R.string.st_prov_account_sign_in_browser
                }
                account.needsReauthentication -> R.string.st_prov_account_expired
                !account.planEnabled -> R.string.st_prov_account_no_plan
                else -> R.string.st_prov_account_signed_in
            }
        },
    )
    BasicComponent(title = title, summary = summary)
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        prompt?.userCode?.let { code ->
            SelectionContainer {
                Text(
                    text = code,
                    style = MiuixTheme.textStyles.headline1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.isBusy) {
                if (prompt != null) {
                    TextButton(
                        text = stringResource(R.string.st_prov_account_open_browser),
                        onClick = onOpenBrowser,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.phase == LoginPhase.Authorizing || state.phase == LoginPhase.SyncingModels) {
                    TextButton(
                        text = stringResource(R.string.st_cancel),
                        onClick = onCancel,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                if (!loggedIn || !account.planEnabled) {
                    TextButton(
                        text = if (loggedIn) {
                            stringResource(R.string.st_prov_account_reauthorize)
                        } else {
                            stringResource(R.string.st_prov_account_sign_in_with, brand)
                        },
                        enabled = enabled,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = onLogin,
                        modifier = Modifier.weight(1f),
                    )
                } else if (state.authMode == ProviderAuthMode.OPENAI_CHATGPT) {
                    TextButton(
                        text = stringResource(R.string.st_prov_account_manage_usage),
                        enabled = enabled,
                        onClick = onManageUsage,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (loggedIn) {
                    TextButton(
                        text = stringResource(R.string.st_prov_account_sign_out),
                        enabled = enabled,
                        onClick = onDisconnect,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

internal fun openExternalLink(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    null
} catch (_: ActivityNotFoundException) {
    context.getString(R.string.st_prov_error_no_browser)
} catch (_: SecurityException) {
    context.getString(R.string.st_prov_error_cannot_open_browser)
}
