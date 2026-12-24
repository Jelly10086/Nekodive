# Nekodive
<img align="right" src="assets/icon.png" width="156" alt="Nekodive logo">

[English](./README_en.md) | **简体中文**

在Android上获得Skydive的体验

<p>
  <a href="https://github.com/Jelly10086/Nekodive/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/badge-release-dark.svg" /><source media="(prefers-color-scheme: light)" srcset="assets/badge-release-light.svg" /><img src="assets/badge-release-light.svg" alt="Release v1.3" /></picture></a>&nbsp;
  <a href="https://www.android.com/"><img src="assets/badge-android.svg" alt="Android 13+" /></a>&nbsp;
  <a href="LICENSE"><img src="assets/badge-license.svg" alt="GPL-3.0" /></a>
</p>


## 使用说明

在 [Releases](https://github.com/Jelly10086/Nekodive/releases) 下载并安装最新版 APK，需要 **Android 13 (API 33)** 及以上系统。

首次打开后，先在应用内完成两项配置：

1. 在「设置 → 权限与引擎」里按设备条件启用 **无障碍服务**、**[Shizuku](https://github.com/RikkaApps/Shizuku)** 或 **Root** 权限（需要悬浮窗胶囊和语音控制时一并授予对应权限）。
2. 在「设置 → 模型提供商」里填写你自己的 API Key，或登录已支持的账号连接，然后选定要使用的多模态模型。

部分定制系统会主动回收后台进程，导致悬浮窗消失或无障碍服务掉线，建议在系统设置中为 Nekodive 开启自启动并将省电策略设为「无限制」。

目前主要在平板与常规直屏手机上测试，不同机型与系统存在差异，如遇异常欢迎提 Issue。反馈前请先看一下是否已有重复问题，尽量附上应用内「日志」页面导出的压缩包，方便定位。

> [!TIP]
> **执行模式说明**
>
> **无障碍模式**：免 Root 直接使用，日常选择。
>
> **Shizuku 模式**：通过 ADB 权限执行输入与截图，在部分屏蔽无障碍点击的界面下可以正常执行操作。
>
> **Root 模式**：通过常驻守护进程与特权截屏接口执行操作，支持虚拟屏隔离运行。


## 内置模型服务商

<details>
    <summary>点击展开折叠的服务商</summary>

| 服务商 | 默认协议 |
|:---|:---|
| OpenAI | OpenAI Responses（支持 OAuth 登录） |
| Anthropic | Anthropic Messages |
| Gemini | Gemini GenerateContent / Vertex AI |
| xAI | OpenAI Responses |
| DeepSeek | Anthropic Messages / OpenAI |
| 阿里百炼 | OpenAI Chat Completions / Anthropic |
| 火山方舟 | OpenAI Responses |
| 智谱 AI | OpenAI Responses / Anthropic |
| 腾讯混元 | OpenAI Responses |
| Kimi | Anthropic Messages / OpenAI |
| MiniMax | Anthropic Messages / OpenAI |
| MiMo | OpenAI Chat Completions / Anthropic |
| StepFun | OpenAI Chat Completions |
| OpenRouter | OpenAI Chat Completions |
| 硅基流动 | OpenAI Chat Completions |

</details>

除内置预设外，也支持手动添加任意兼容 OpenAI、Anthropic 或 Gemini 协议的自定义接口，并支持本地 MCP 服务与语音转写配置。


## 自行构建

环境要求：**JDK 21**、**Android SDK 37.2**、**Build-Tools 37.0.0**。

```bash
git clone https://github.com/Jelly10086/Nekodive.git
cd Nekodive
./gradlew :app:assembleDebug
```

如需构建正式混淆签名包，参考 `.github/workflows/release.yml` 配置签名环境变量或本地 `signing.properties` 后执行 `./gradlew :app:assembleRelease`。


## 致谢

Nekodive 使用了以下开源项目的部分或全部内容，感谢这些项目的开发者提供的支持（排名顺序不分先后）。

- [「Miuix」 by YuKongA](https://github.com/compose-miuix-ui/miuix)
- [「AndroidX & Jetpack Compose」 by Google](https://github.com/androidx/androidx)
- [「Kotlin」 by JetBrains](https://github.com/JetBrains/kotlin)
- [「OkHttp」 by Square](https://github.com/square/okhttp)
- [「Shizuku API」 by RikkaApps](https://github.com/RikkaApps/Shizuku-API)
- [「AndroidHiddenApiBypass」 by LSPosed](https://github.com/LSPosed/AndroidHiddenApiBypass)
- [「Stream WebRTC Android」 by GetStream](https://github.com/GetStream/webrtc-android)
- [「Lobe Icons」 by LobeHub](https://github.com/lobehub/lobe-icons)
- [「Tabler Icons」 by Paweł Kuna](https://tabler.io/icons)
- [「Neocat」 by Volpeon](https://volpeon.ink/emojis/neocat/)
- [「Outfit」 by Rodrigo Fuenzalida](https://github.com/Outfitio/Outfit-Fonts)
- [「Hitokoto」 by hitokoto.cn](https://hitokoto.cn)


## 许可证

本项目基于 [GNU General Public License v3.0](LICENSE) 协议开源。第三方图标与素材的许可声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
