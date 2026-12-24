// Copyright (C) 2026 Jelly10086
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.PathParser as AndroidPathParser
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.BuildConfig
import io.bk.nekodive.R
import io.bk.nekodive.data.AppUpdateChecker
import io.bk.nekodive.data.ReleaseInfo
import io.bk.nekodive.data.UpdateCheckResult
import io.bk.nekodive.i18n.AppLocaleManager
import io.bk.nekodive.ui.kit.glass.LocalNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.NekoGlassDialogActions
import io.bk.nekodive.ui.kit.glass.captureNekoGlassBackdrop
import io.bk.nekodive.ui.kit.glass.rememberNekoGlassBackdrop
import io.bk.nekodive.ui.kit.icons.NekoIcons
import io.bk.nekodive.ui.kit.layout.LocalShowTopBarBackButton
import io.bk.nekodive.ui.kit.layout.WidePageContent
import io.bk.nekodive.ui.kit.theme.LocalResolvedDarkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.net.HttpURLConnection
import java.net.URL

private const val AUTHOR_AVATAR_URL = "https://github.com/Jelly10086.png?size=160"
private const val ABOUT_CARD_CORNER_DP = 16
private const val EASTER_EGG_TAP_COUNT = 5
private const val EASTER_EGG_TAP_TIMEOUT_MS = 2_500L

private object AuthorAvatarCache {
    @Volatile
    var bitmap: ImageBitmap? = null
}

private data class OpenSourceCredit(
    val name: String,
    val detail: String,
    val url: String,
)

private val OpenSourceCredits = listOf(
    OpenSourceCredit(
        name = "Miuix",
        detail = "YuKongA | Apache-2.0",
        url = "https://github.com/compose-miuix-ui/miuix",
    ),
    OpenSourceCredit(
        name = "AndroidX & Jetpack Compose",
        detail = "Google | Apache-2.0",
        url = "https://github.com/androidx/androidx",
    ),
    OpenSourceCredit(
        name = "Kotlin & Coroutines & Serialization",
        detail = "JetBrains | Apache-2.0",
        url = "https://github.com/JetBrains/kotlin",
    ),
    OpenSourceCredit(
        name = "OkHttp",
        detail = "Square | Apache-2.0",
        url = "https://github.com/square/okhttp",
    ),
    OpenSourceCredit(
        name = "Shizuku API",
        detail = "RikkaApps | Apache-2.0",
        url = "https://github.com/RikkaApps/Shizuku-API",
    ),
    OpenSourceCredit(
        name = "AndroidHiddenApiBypass",
        detail = "LSPosed | Apache-2.0",
        url = "https://github.com/LSPosed/AndroidHiddenApiBypass",
    ),
    OpenSourceCredit(
        name = "Stream WebRTC Android",
        detail = "GetStream | Apache-2.0",
        url = "https://github.com/GetStream/webrtc-android",
    ),
    OpenSourceCredit(
        name = "Lobe Icons",
        detail = "LobeHub | MIT",
        url = "https://github.com/lobehub/lobe-icons",
    ),
    OpenSourceCredit(
        name = "Tabler Icons",
        detail = "Paweł Kuna | MIT",
        url = "https://tabler.io/icons",
    ),
    OpenSourceCredit(
        name = "Neocat",
        detail = "Volpeon | CC BY-NC-SA 4.0",
        url = "https://volpeon.ink/emojis/neocat/",
    ),
    OpenSourceCredit(
        name = "Hitokoto",
        detail = "v1.hitokoto.cn",
        url = "https://hitokoto.cn",
    ),
)

@Composable
fun AboutScreen(
    easterEggEnabled: Boolean = false,
    onToggleEasterEgg: (() -> Boolean)? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isDark = LocalResolvedDarkMode.current
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    val ambientState = rememberAmbientAnimationState(isDark = isDark, isTablet = isTablet)
    val scope = rememberCoroutineScope()
    var showCreditsPage by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var logoTapCount by remember { mutableIntStateOf(0) }
    var lastLogoTapMs by remember { mutableLongStateOf(0L) }
    var activeToast by remember { mutableStateOf<Toast?>(null) }

    BackHandler(enabled = showCreditsPage) {
        showCreditsPage = false
    }

    fun handleLogoTap() {
        val now = SystemClock.elapsedRealtime()
        val nextCount = if (now - lastLogoTapMs <= EASTER_EGG_TAP_TIMEOUT_MS) {
            logoTapCount + 1
        } else {
            1
        }
        lastLogoTapMs = now
        if (nextCount >= EASTER_EGG_TAP_COUNT) {
            logoTapCount = 0
            lastLogoTapMs = 0L
            val nextEnabled = onToggleEasterEgg?.invoke() ?: !easterEggEnabled
            val messageRes = if (nextEnabled) {
                R.string.st_about_easter_egg_enabled
            } else {
                R.string.st_about_easter_egg_disabled
            }
            activeToast?.cancel()
            activeToast = Toast.makeText(
                context,
                AppLocaleManager.string(context, messageRes),
                Toast.LENGTH_SHORT,
            ).also(Toast::show)
        } else {
            logoTapCount = nextCount
        }
    }

    fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, context.getString(R.string.st_about_cannot_open_link), Toast.LENGTH_SHORT).show()
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(R.string.st_copied), Toast.LENGTH_SHORT).show()
    }

    fun checkForUpdates() {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        scope.launch {
            when (val result = AppUpdateChecker.checkLatest()) {
                is UpdateCheckResult.UpdateAvailable -> {
                    availableRelease = result.release
                }
                is UpdateCheckResult.UpToDate -> {
                    Toast.makeText(
                        context,
                        context.getString(R.string.st_about_up_to_date, result.latestTag),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                is UpdateCheckResult.Failed -> {
                    Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
                }
            }
            isCheckingUpdate = false
        }
    }

    AnimatedContent(
        targetState = showCreditsPage,
        transitionSpec = {
            if (targetState) {
                (slideInHorizontally(tween(240)) { it / 4 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(200)) { -it / 8 } + fadeOut(tween(160)))
            } else {
                (slideInHorizontally(tween(240)) { -it / 8 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(200)) { it / 4 } + fadeOut(tween(160)))
            }
        },
        label = "about_subpage",
    ) { inCredits ->
        if (inCredits) {
            AboutCreditsSubPage(
                ambientState = ambientState,
                onBack = { showCreditsPage = false },
                onOpenUrl = ::openUrl,
            )
        } else {
            AboutMainContent(
                ambientState = ambientState,
                onBack = onBack,
                onOpenCredits = { showCreditsPage = true },
                onOpenUrl = ::openUrl,
                onCopyBuildInfo = { text -> copyText("Nekodive Build", text) },
                onLogoTap = ::handleLogoTap,
                isCheckingUpdate = isCheckingUpdate,
                onCheckForUpdates = ::checkForUpdates,
            )
        }
    }

    val dialogBackdrop = LocalNekoGlassBackdrop.current
    val pendingRelease = availableRelease
    if (dialogBackdrop != null) {
        GlassDialog(
            show = pendingRelease != null,
            backdrop = dialogBackdrop,
            title = pendingRelease?.let { stringResource(R.string.st_about_new_version_title, it.tagName) }.orEmpty(),
            summary = "",
            onDismissRequest = { availableRelease = null },
        ) {
            val notes = pendingRelease?.notes.orEmpty()
            if (notes.isNotEmpty()) {
                Text(
                    text = notes,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 14.dp),
                )
            }
            NekoGlassDialogActions(
                cancelText = stringResource(R.string.st_about_later),
                confirmText = stringResource(R.string.st_about_download),
                onCancel = { availableRelease = null },
                onConfirm = {
                    val url = pendingRelease?.downloadUrl
                    availableRelease = null
                    if (!url.isNullOrBlank()) {
                        openUrl(url)
                    }
                },
            )
        }
    }
}

@Composable
private fun AboutMainContent(
    ambientState: AmbientAnimationState,
    onBack: (() -> Unit)?,
    onOpenCredits: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopyBuildInfo: (String) -> Unit,
    onLogoTap: () -> Unit,
    isCheckingUpdate: Boolean,
    onCheckForUpdates: () -> Unit,
) {
    val isDark = ambientState.isDark
    val scheme = MiuixTheme.colorScheme
    val surfaceColor = scheme.surface
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val authorAvatar = rememberAuthorAvatar()

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var containerRootPos by remember { mutableStateOf(Offset.Zero) }
    var logoSize by remember { mutableStateOf(IntSize.Zero) }
    var versionHeightPx by remember { mutableIntStateOf(0) }

    val versionBadge = "v${BuildConfig.VERSION_NAME}"
    val buildTypeLabel = BuildConfig.BUILD_TYPE.replaceFirstChar { it.uppercaseChar() }
    val versionLine = "${BuildConfig.VERSION_NAME}_${BuildConfig.BUILD_DATE}${BuildConfig.VERSION_CODE} | $buildTypeLabel"
    val buildInfoCopyText = buildString {
        appendLine("Nekodive v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Package: ${BuildConfig.APPLICATION_ID}")
        appendLine("Build Type: ${BuildConfig.BUILD_TYPE}")
        append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }

    val cardColor = remember(isDark) {
        if (isDark) Color(0x24FFFFFF) else Color.White
    }
    val cardBorderColor = remember(isDark) {
        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColor)
            .onGloballyPositioned { coords ->
                containerSize = coords.size
                containerRootPos = coords.positionInRoot()
            },
    ) {
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val heroHeight: Dp = remember(maxHeight) {
            (maxHeight * 0.44f).coerceIn(288.dp, 389.dp)
        }
        val heroHeightPx = with(density) { (heroHeight + statusBarTop).toPx() }.coerceAtLeast(1f)
        // Match actionBar (statusBarTop + 56.dp) + logo area height (389.dp) for shader uBound.
        val shaderBoundHeightPx = with(density) { (statusBarTop + 56.dp + 389.dp).toPx() }.coerceAtLeast(heroHeightPx)

        val scrollProgress by remember(listState, heroHeightPx) {
            derivedStateOf {
                val px = if (listState.firstVisibleItemIndex == 0) {
                    listState.firstVisibleItemScrollOffset.toFloat()
                } else {
                    heroHeightPx
                }
                (px / heroHeightPx).coerceIn(0f, 1f)
            }
        }

        val ambientFade = (1f - scrollProgress).coerceIn(0f, 1f)
        val topBarScrimAlpha = ((scrollProgress - 0.50f) / 0.25f).coerceIn(0f, 1f)
        val topBarTitleAlpha = ((scrollProgress - 0.64f) / 0.24f).coerceIn(0f, 1f)
        val aboutBackdrop = rememberNekoGlassBackdrop(surfaceColor)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .captureNekoGlassBackdrop(aboutBackdrop),
        ) {
            AboutAmbientBackground(
                state = ambientState,
                surfaceColor = surfaceColor,
                containerSize = containerSize,
                heroHeightPx = shaderBoundHeightPx,
                fadeAlpha = ambientFade,
            )

            AboutHeroHeader(
                heroHeight = heroHeight,
                heroHeightPx = shaderBoundHeightPx,
                containerSize = containerSize,
                containerRootPos = containerRootPos,
                versionLine = versionLine,
                scrollProgress = scrollProgress,
                ambientState = ambientState,
                primaryTextColor = scheme.onSurface,
                secondaryTextColor = scheme.onSurface.copy(alpha = if (isDark) 0.62f else 0.56f),
                onLogoSizeChanged = { logoSize = it },
                onVersionHeightChanged = { versionHeightPx = it },
            )

            WidePageContent { sidePadding ->
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical(),
                    contentPadding = PaddingValues(
                        start = sidePadding,
                        end = sidePadding,
                    ),
                ) {
                    item(key = "hero_spacer") {
                        // Align a transparent ripple-free tap target inside the scroll layer over the hero wordmark
                        // so taps register reliably without blocking vertical scrolling or altering hero visuals.
                        val tapWidth = with(density) {
                            if (logoSize.width > 0) logoSize.width.toDp() else 240.dp
                        }
                        val tapHeight = with(density) {
                            if (logoSize.height > 0) logoSize.height.toDp() else 64.dp
                        }
                        val versionSpacerHeight = with(density) {
                            if (versionHeightPx > 0) versionHeightPx.toDp() else 18.dp
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(heroHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .statusBarsPadding()
                                    .padding(top = 12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = tapWidth, height = tapHeight)
                                        .clickable(
                                            enabled = scrollProgress < 0.35f,
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = onLogoTap,
                                        ),
                                )
                                Spacer(modifier = Modifier.height(7.5.dp + versionSpacerHeight))
                            }
                        }
                    }

                    item(key = "build_info_card") {
                        AboutGlassCard(
                            cardColor = cardColor,
                            borderColor = cardBorderColor,
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { onCopyBuildInfo(buildInfoCopyText) },
                                ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 18.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Nekodive",
                                        color = scheme.onSurface,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.3).sp,
                                    )
                                    Text(
                                        text = versionBadge,
                                        color = scheme.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(scheme.primary.copy(alpha = if (isDark) 0.18f else 0.12f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                StackedInfoField(
                                    value = BuildConfig.BUILD_TYPE,
                                    label = stringResource(R.string.st_about_build_type),
                                    valueColor = scheme.onSurface,
                                    labelColor = scheme.onSurfaceVariantSummary,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                StackedInfoField(
                                    value = BuildConfig.APPLICATION_ID,
                                    label = stringResource(R.string.st_about_package_name),
                                    valueColor = scheme.onSurface,
                                    labelColor = scheme.onSurfaceVariantSummary,
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                StackedInfoField(
                                    value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                                    label = stringResource(R.string.st_about_android_version),
                                    valueColor = scheme.onSurface,
                                    labelColor = scheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }

                    item(key = "author_header") {
                        Text(
                            text = stringResource(R.string.st_about_developer),
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 28.dp, top = 4.dp, bottom = 8.dp),
                        )
                    }

                    item(key = "author_card") {
                        AboutGlassCard(
                            cardColor = cardColor,
                            borderColor = cardBorderColor,
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 14.dp),
                        ) {
                            ProfileLinkRow(
                                title = "Jelly10086",
                                subtitle = "@Jelly10086",
                                avatarBitmap = authorAvatar,
                                monogram = "J",
                                monogramBg = if (isDark) Color(0xFF334785) else Color(0xFFDDE7FF),
                                monogramTint = if (isDark) Color(0xFFDAE4FF) else Color(0xFF28489C),
                                titleColor = scheme.onSurface,
                                subtitleColor = scheme.onSurfaceVariantSummary,
                                chevronColor = scheme.onSurfaceVariantSummary,
                                onClick = { onOpenUrl("https://github.com/Jelly10086") },
                            )
                        }
                    }

                    item(key = "other_header") {
                        Text(
                            text = stringResource(R.string.st_about_other),
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(start = 28.dp, bottom = 8.dp),
                        )
                    }

                    item(key = "other_card") {
                        AboutGlassCard(
                            cardColor = cardColor,
                            borderColor = cardBorderColor,
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 20.dp),
                        ) {
                            LinkActionRow(
                                title = stringResource(R.string.st_about_check_updates),
                                summary = if (isCheckingUpdate) stringResource(R.string.st_about_checking_updates) else null,
                                titleColor = scheme.onSurface,
                                summaryColor = scheme.onSurfaceVariantSummary,
                                enabled = !isCheckingUpdate,
                                onClick = onCheckForUpdates,
                            )
                            LinkActionRow(
                                title = stringResource(R.string.st_about_repository),
                                summary = stringResource(R.string.st_about_repository_summary),
                                titleColor = scheme.onSurface,
                                summaryColor = scheme.onSurfaceVariantSummary,
                                onClick = { onOpenUrl("https://github.com/Jelly10086/Nekodive") },
                            )
                            LinkActionRow(
                                title = stringResource(R.string.st_about_releases),
                                summary = null,
                                titleColor = scheme.onSurface,
                                summaryColor = scheme.onSurfaceVariantSummary,
                                onClick = { onOpenUrl("https://github.com/Jelly10086/Nekodive/releases") },
                            )
                            LinkActionRow(
                                title = stringResource(R.string.st_about_acknowledgements),
                                summary = null,
                                titleColor = scheme.onSurface,
                                summaryColor = scheme.onSurfaceVariantSummary,
                                onClick = onOpenCredits,
                            )
                        }
                    }

                    item(key = "copyright_footer") {
                        Text(
                            text = "Copyright (C) 2026 Jelly10086",
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 28.dp)
                                .navigationBarsPadding(),
                        )
                    }
                }
            }
        }

        AboutFloatingTopBar(
            title = stringResource(R.string.st_item_about),
            surfaceColor = surfaceColor,
            scrimAlpha = topBarScrimAlpha,
            titleAlpha = topBarTitleAlpha,
            backdrop = aboutBackdrop,
            onBack = if (LocalShowTopBarBackButton.current) onBack else null,
        )
    }
}

@Composable
private fun AboutCreditsSubPage(
    ambientState: AmbientAnimationState,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val isDark = ambientState.isDark
    val scheme = MiuixTheme.colorScheme
    val surfaceColor = scheme.surface
    val listState = rememberLazyListState()
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val cardColor = remember(isDark) {
        if (isDark) Color(0x24FFFFFF) else Color.White
    }
    val cardBorderColor = remember(isDark) {
        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f)
    }

    val aboutBackdrop = rememberNekoGlassBackdrop(surfaceColor)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColor)
            .onGloballyPositioned { containerSize = it.size },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .captureNekoGlassBackdrop(aboutBackdrop),
        ) {
            AboutAmbientBackground(
                state = ambientState,
                surfaceColor = surfaceColor,
                containerSize = containerSize,
                heroHeightPx = 360f,
                fadeAlpha = 0.45f,
            )

            WidePageContent { sidePadding ->
                val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .scrollEndHaptic()
                        .overScrollVertical(),
                    contentPadding = PaddingValues(
                        start = sidePadding,
                        top = statusBarTop + 64.dp,
                        end = sidePadding,
                        bottom = navBarBottom + 28.dp,
                    ),
                ) {
                    item(key = "credits_intro") {
                        Text(
                            text = stringResource(R.string.st_about_credits_intro),
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier
                                .padding(horizontal = 24.dp)
                                .padding(bottom = 14.dp),
                        )
                    }

                    item(key = "credits_list_card") {
                        AboutGlassCard(
                            cardColor = cardColor,
                            borderColor = cardBorderColor,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        ) {
                            OpenSourceCredits.forEach { credit ->
                                LinkActionRow(
                                    title = credit.name,
                                    summary = credit.detail,
                                    titleColor = scheme.onSurface,
                                    summaryColor = scheme.onSurfaceVariantSummary,
                                    onClick = { onOpenUrl(credit.url) },
                                )
                            }
                        }
                    }
                }
            }
        }

        AboutFloatingTopBar(
            title = stringResource(R.string.st_about_acknowledgements),
            surfaceColor = surfaceColor,
            scrimAlpha = if (listState.canScrollBackward) 0.96f else 0f,
            titleAlpha = 1f,
            backdrop = aboutBackdrop,
            onBack = onBack,
        )
    }
}

@OptIn(ExperimentalTextApi::class)
@Composable
private fun AboutHeroHeader(
    heroHeight: Dp,
    heroHeightPx: Float,
    containerSize: IntSize,
    containerRootPos: Offset,
    versionLine: String,
    scrollProgress: Float,
    ambientState: AmbientAnimationState,
    primaryTextColor: Color,
    secondaryTextColor: Color,
    onLogoSizeChanged: (IntSize) -> Unit,
    onVersionHeightChanged: (Int) -> Unit,
) {
    val context = LocalContext.current
    val isDark = ambientState.isDark
    val density = LocalDensity.current
    var textOffsetInContainer by remember { mutableStateOf(Offset.Zero) }
    val pointerOutlineBitmap = remember { buildHollowPointerBitmap() }
    val outfitTypeface = remember(context) {
        runCatching {
            val base = context.resources.getFont(R.font.outfit)
            Typeface.create(base, 500, false)
        }.getOrElse {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }
    val outfitFontFamily = remember {
        FontFamily(
            Font(
                R.font.outfit,
                FontWeight.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(400)),
            ),
            Font(
                R.font.outfit,
                FontWeight.Medium,
                variationSettings = FontVariation.Settings(FontVariation.weight(500)),
            ),
        )
    }

    val versionFade = (1f - scrollProgress * 2.8f).coerceIn(0f, 1f)
    val versionScale = 1f - 0.1f * scrollProgress.coerceIn(0f, 1f)
    val logoCollapse = ((scrollProgress - 0.14f) / 0.40f).coerceIn(0f, 1f)
    val logoAlpha = 1f - logoCollapse
    val logoScale = 1f - 0.10f * logoCollapse
    val parallaxOffsetPx = with(density) { (36.dp * scrollProgress).toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(heroHeight),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 12.dp)
                .graphicsLayer {
                    translationY = -parallaxOffsetPx
                },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .onSizeChanged(onLogoSizeChanged)
                    .graphicsLayer {
                        alpha = logoAlpha
                        scaleX = logoScale
                        scaleY = logoScale
                    },
            ) {
                if (NativeWordmarkBlend.isSupported) {
                    val lastIsDarkHolder = remember { booleanArrayOf(isDark) }
                    AndroidView(
                        factory = { ctx ->
                            val dp = ctx.resources.displayMetrics.density
                            val blurRadius = (dp * 50f + 0.5f).toInt()
                            val iconPx = (dp * 34f + 0.5f).toInt()
                            // Match reference wordmark geometry pixel-for-pixel on Android font metrics.
                            val textSidePx = (dp * 25.2f + 0.5f).toInt()
                            val textTopPx = (dp * 8f + 0.5f).toInt()
                            val iconTopPx = (dp * 12.7f + 0.5f).toInt()
                            FrameLayout(ctx).apply {
                                clipChildren = false
                                clipToPadding = false
                                NativeWordmarkBlend.applyContainerBlur(this, blurRadius)
                                val iv = ImageView(ctx).apply {
                                    setImageBitmap(pointerOutlineBitmap)
                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                    NativeWordmarkBlend.applyToText(this, isDark)
                                }
                                val tv = TextView(ctx).apply {
                                    text = "Nekodive"
                                    setTextColor(android.graphics.Color.WHITE)
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
                                    typeface = outfitTypeface
                                    letterSpacing = -0.015f
                                    includeFontPadding = false
                                    contentDescription = "Nekodive"
                                    NativeWordmarkBlend.applyToText(this, isDark)
                                }
                                addView(
                                    tv,
                                    FrameLayout.LayoutParams(
                                        FrameLayout.LayoutParams.WRAP_CONTENT,
                                        FrameLayout.LayoutParams.WRAP_CONTENT,
                                    ).apply {
                                        marginStart = textSidePx
                                        marginEnd = textSidePx
                                        topMargin = textTopPx
                                    },
                                )
                                addView(
                                    iv,
                                    FrameLayout.LayoutParams(iconPx, iconPx).apply {
                                        gravity = Gravity.TOP or Gravity.END
                                        topMargin = iconTopPx
                                    },
                                )
                                tag = Pair(tv, iv)
                            }
                        },
                        update = { container ->
                            @Suppress("UNCHECKED_CAST")
                            val pair = container.tag as? Pair<TextView, ImageView> ?: return@AndroidView
                            if (lastIsDarkHolder[0] != isDark) {
                                lastIsDarkHolder[0] = isDark
                                NativeWordmarkBlend.applyToText(pair.first, isDark)
                                NativeWordmarkBlend.applyToText(pair.second, isDark)
                            }
                            pair.first.alpha = logoAlpha
                            pair.second.alpha = logoAlpha
                        },
                    )
                } else {
                    val wordmarkBrush = rememberWordmarkBrush(
                        state = ambientState,
                        containerSize = containerSize,
                        heroHeightPx = heroHeightPx,
                        textOffsetInContainer = textOffsetInContainer,
                    )
                    val (tintA, _) = ambientState.approximateShadowColors()
                    Box {
                        Text(
                            text = "Nekodive",
                            color = primaryTextColor,
                            style = TextStyle(
                                brush = wordmarkBrush,
                                fontFamily = outfitFontFamily,
                                fontSize = 44.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = (-0.5).sp,
                            ),
                            modifier = Modifier
                                .padding(horizontal = 25.2.dp)
                                .padding(top = 8.dp)
                                .onGloballyPositioned { coords ->
                                    textOffsetInContainer = coords.positionInRoot() - containerRootPos
                                },
                        )
                        Image(
                            bitmap = remember(pointerOutlineBitmap) { pointerOutlineBitmap.asImageBitmap() },
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            colorFilter = ColorFilter.tint(
                                if (isDark) Color.White.copy(alpha = 0.92f) else tintA.copy(alpha = 0.85f),
                                BlendMode.SrcIn,
                            ),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 12.7.dp)
                                .size(34.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(7.5.dp))

            Text(
                text = versionLine,
                color = secondaryTextColor,
                fontFamily = outfitFontFamily,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = 0.2.sp,
                modifier = Modifier
                    .onSizeChanged { onVersionHeightChanged(it.height) }
                    .graphicsLayer {
                        alpha = versionFade
                        scaleX = versionScale
                        scaleY = versionScale
                    },
            )
        }
    }
}

@Composable
private fun AboutFloatingTopBar(
    title: String,
    surfaceColor: Color,
    scrimAlpha: Float,
    titleAlpha: Float,
    backdrop: Backdrop? = null,
    onBack: (() -> Unit)?,
) {
    val isDark = LocalResolvedDarkMode.current
    val resolvedScrim = scrimAlpha.coerceIn(0f, 1f)
    val dividerColor = if (isDark) {
        Color.White.copy(alpha = 0.08f * resolvedScrim)
    } else {
        Color.Black.copy(alpha = 0.06f * resolvedScrim)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(surfaceColor.copy(alpha = resolvedScrim * 0.98f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 12.dp),
        ) {
            if (onBack != null) {
                GlassIconButton(
                    onClick = onBack,
                    backdrop = backdrop,
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Icon(
                        painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward),
                        contentDescription = stringResource(R.string.st_back),
                        modifier = Modifier.size(28.dp),
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
            Text(
                text = title,
                color = MiuixTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { alpha = titleAlpha.coerceIn(0f, 1f) },
            )
        }
        if (resolvedScrim > 0.02f) {
            HorizontalDivider(color = dividerColor)
        }
    }
}

@Composable
private fun AboutGlassCard(
    cardColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(ABOUT_CARD_CORNER_DP.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardColor)
            .border(width = 0.75.dp, color = borderColor, shape = shape),
    ) {
        content()
    }
}

@Composable
private fun StackedInfoField(
    value: String,
    label: String,
    valueColor: Color,
    labelColor: Color,
) {
    Column {
        Text(
            text = value,
            color = valueColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            lineHeight = 19.sp,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = labelColor,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun ProfileLinkRow(
    title: String,
    subtitle: String,
    avatarBitmap: ImageBitmap?,
    monogram: String,
    monogramBg: Color,
    monogramTint: Color,
    titleColor: Color,
    subtitleColor: Color,
    chevronColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(monogramBg),
        ) {
            if (avatarBitmap != null) {
                Image(
                    bitmap = avatarBitmap,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = monogram,
                    color = monogramTint,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = subtitle,
                color = subtitleColor,
                fontSize = 13.sp,
            )
        }
        Icon(
            imageVector = NekoIcons.ChevronDown,
            contentDescription = null,
            tint = chevronColor.copy(alpha = 0.7f),
            modifier = Modifier
                .size(18.dp)
                .rotate(-90f),
        )
    }
}

@Composable
private fun LinkActionRow(
    title: String,
    summary: String?,
    titleColor: Color,
    summaryColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = if (summary == null) 16.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            if (summary != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = summary,
                    color = summaryColor,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = NekoIcons.ChevronDown,
            contentDescription = null,
            tint = summaryColor.copy(alpha = 0.7f),
            modifier = Modifier
                .size(18.dp)
                .rotate(-90f),
        )
    }
}

@Composable
private fun rememberAuthorAvatar(): ImageBitmap? {
    var avatar by remember { mutableStateOf(AuthorAvatarCache.bitmap) }
    LaunchedEffect(Unit) {
        if (avatar != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            fetchAvatarBitmap(AUTHOR_AVATAR_URL)
        }
        if (loaded != null) {
            val imageBitmap = loaded.asImageBitmap()
            AuthorAvatarCache.bitmap = imageBitmap
            avatar = imageBitmap
        }
    }
    return avatar
}

private const val POINTER_OUTLINE_PATH =
    "M 24.06 23.15 C 24.50 22.71 25.11 22.31 25.65 22.01 " +
        "C 26.30 21.65 27.07 21.22 27.79 21.10 C 28.86 20.92 30.20 20.78 31.26 21.10 " +
        "L 55.29 29.37 C 55.65 29.50 56.04 29.70 56.36 29.92 C 56.88 30.27 57.51 30.68 57.92 31.15 " +
        "C 58.44 31.76 58.98 32.54 59.28 33.28 C 59.68 34.25 60.02 35.45 60.08 36.49 " +
        "C 60.13 37.25 59.88 38.15 59.65 38.89 C 59.42 39.60 59.10 40.43 58.65 41.02 " +
        "C 58.05 41.82 57.25 42.76 56.36 43.22 L 48.08 46.43 C 47.71 46.59 47.32 46.88 47.05 47.17 " +
        "C 46.79 47.46 46.54 47.86 46.42 48.23 L 44.40 55.71 C 44.16 56.44 43.70 57.23 43.23 57.84 " +
        "C 42.75 58.48 42.06 59.15 41.41 59.61 C 40.80 60.03 39.98 60.38 39.27 60.60 " +
        "C 38.53 60.83 37.64 60.99 36.87 61.00 C 36.27 61.01 35.58 60.83 35.00 60.68 " +
        "C 34.56 60.57 34.07 60.38 33.66 60.18 C 33.22 59.97 32.71 59.71 32.33 59.41 " +
        "C 31.86 59.05 31.40 58.55 31.00 58.11 C 30.72 57.79 30.41 57.41 30.20 57.04 " +
        "C 29.93 56.56 29.66 55.98 29.50 55.44 L 21.95 30.08 C 21.70 29.09 21.83 27.86 22.01 26.87 " +
        "C 22.14 26.16 22.57 25.39 22.93 24.74 C 23.22 24.19 23.62 23.58 24.06 23.15 Z"

private fun buildHollowPointerBitmap(): Bitmap {
    val size = 192
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val path = AndroidPathParser.createPathFromPathData(POINTER_OUTLINE_PATH)
    // Match 80x80 viewBox coordinate space from the tuner 1:1.
    val scale = size / 80f
    val matrix = AndroidMatrix().apply {
        postTranslate(-40f, -40f)
        postRotate(6f)
        postScale(scale, scale)
        postTranslate(size / 2f, size / 2f)
    }
    path.transform(matrix)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 7.8f * scale
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, paint)
    return bitmap
}

private fun fetchAvatarBitmap(url: String): Bitmap? {
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Nekodive/${BuildConfig.VERSION_NAME}")
        }
        if (conn.responseCode !in 200..299) return null
        conn.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (_: Throwable) {
        null
    } finally {
        conn?.disconnect()
    }
}
