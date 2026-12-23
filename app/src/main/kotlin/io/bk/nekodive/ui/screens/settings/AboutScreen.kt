// Copyright (C) 2026 The bkToolbox Project
// SPDX-License-Identifier: Apache-2.0

package io.bk.nekodive.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.bk.nekodive.BuildConfig
import io.bk.nekodive.R
import io.bk.nekodive.ui.kit.layout.NekoScaffoldPage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
        name = "Hitokoto",
        detail = "v1.hitokoto.cn",
        url = "https://hitokoto.cn",
    ),
)

@Composable
fun AboutScreen(
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scheme = MiuixTheme.colorScheme
    val versionSummary = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    val buildInfoCopyText = buildString {
        appendLine("NekoDive $versionSummary")
        appendLine("Package: ${BuildConfig.APPLICATION_ID}")
        appendLine("Build Type: ${BuildConfig.BUILD_TYPE}")
        append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }

    fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
        }
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
    }

    NekoScaffoldPage(
        title = "关于",
        onBack = onBack,
    ) {
        item(key = "about_hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_neocat_brand),
                    contentDescription = "NekoDive",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp)),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "NekoDive",
                    color = scheme.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = versionSummary,
                    color = scheme.onSurfaceVariantSummary,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(scheme.secondaryContainer)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }

        item(key = "about_author") {
            SmallTitle(text = "作者与组织")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = "Jelly10086",
                    summary = "github.com/Jelly10086",
                    onClick = { openUrl("https://github.com/Jelly10086") },
                )
                ArrowPreference(
                    title = "The bkToolbox Project",
                    summary = "github.com/bkToolbox",
                    onClick = { openUrl("https://github.com/bkToolbox") },
                )
            }
        }

        item(key = "about_repo") {
            SmallTitle(text = "项目")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                ArrowPreference(
                    title = "GitHub 仓库",
                    summary = "Jelly10086/NekoDive",
                    onClick = { openUrl("https://github.com/Jelly10086/NekoDive") },
                )
                ArrowPreference(
                    title = "Releases",
                    summary = "查看发布版本与校验信息",
                    onClick = { openUrl("https://github.com/Jelly10086/NekoDive/releases") },
                )
                ArrowPreference(
                    title = "开源协议",
                    summary = "Apache License 2.0",
                    onClick = { openUrl("https://www.apache.org/licenses/LICENSE-2.0") },
                )
            }
        }

        item(key = "about_build") {
            SmallTitle(text = "版本与构建信息")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                BasicComponent(
                    title = "版本号",
                    endActions = {
                        Text(
                            text = BuildConfig.VERSION_NAME,
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 14.sp,
                        )
                    },
                    onClick = { copyText("NekoDive Build", buildInfoCopyText) },
                )
                BasicComponent(
                    title = "构建号",
                    endActions = {
                        Text(
                            text = BuildConfig.VERSION_CODE.toString(),
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 14.sp,
                        )
                    },
                    onClick = { copyText("NekoDive Build", buildInfoCopyText) },
                )
                BasicComponent(
                    title = "包名",
                    endActions = {
                        Text(
                            text = BuildConfig.APPLICATION_ID,
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 14.sp,
                        )
                    },
                    onClick = { copyText("NekoDive Build", buildInfoCopyText) },
                )
                BasicComponent(
                    title = "构建类型",
                    endActions = {
                        Text(
                            text = BuildConfig.BUILD_TYPE,
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 14.sp,
                        )
                    },
                    onClick = { copyText("NekoDive Build", buildInfoCopyText) },
                )
                BasicComponent(
                    title = "系统版本",
                    endActions = {
                        Text(
                            text = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            color = scheme.onSurfaceVariantSummary,
                            fontSize = 14.sp,
                        )
                    },
                    onClick = { copyText("NekoDive Build", buildInfoCopyText) },
                )
            }
        }

        item(key = "about_credits") {
            SmallTitle(text = "致谢")
            Card(
                modifier = Modifier
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                OpenSourceCredits.forEach { credit ->
                    ArrowPreference(
                        title = credit.name,
                        summary = credit.detail,
                        onClick = { openUrl(credit.url) },
                    )
                }
            }
        }

        item(key = "about_footer") {
            Text(
                text = "Copyright (C) 2026 The bkToolbox Project",
                color = scheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 12.dp),
            )
        }
    }
}
