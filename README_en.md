# Nekodive
<img align="right" src="assets/icon.png" width="156" alt="Nekodive logo">

**English** | [简体中文](./README.md)

Get the Skydive experience on Android.

<p>
  <a href="https://github.com/Jelly10086/Nekodive/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/badge-release-dark.svg" /><source media="(prefers-color-scheme: light)" srcset="assets/badge-release-light.svg" /><img src="assets/badge-release-light.svg" alt="Release v1.3" /></picture></a>&nbsp;
  <a href="https://www.android.com/"><img src="assets/badge-android.svg" alt="Android 13+" /></a>&nbsp;
  <a href="LICENSE"><img src="assets/badge-license.svg" alt="GPL-3.0" /></a>
</p>


## Usage

Download and install the latest APK from [Releases](https://github.com/Jelly10086/Nekodive/releases). **Android 13 (API 33)** or later is required.

On first launch, finish two steps in the app:

1. Open **Settings -> Permissions & Engine** and enable **Accessibility Service**, **[Shizuku](https://github.com/RikkaApps/Shizuku)**, or **Root** depending on your device (also grant overlay and microphone permissions if you use the floating capsule or voice input).
2. Open **Settings -> Model Providers**, add your API key or sign in with a supported account, and select a multimodal model.

Some heavily customized ROMs aggressively kill background apps, which can dismiss the floating overlay or drop the accessibility service. Enable auto-start and set battery usage to **Unrestricted** for Nekodive in system settings.

Development and testing currently focus on tablets and standard phones. Behavior can vary across devices and ROMs. Before opening an issue, check if a similar one already exists and attach the log archive exported from the in-app **Logs** screen when possible.

> [!TIP]
> **Execution Modes**
>
> **Accessibility**: Works without root and is the default choice for daily use.
>
> **Shizuku**: Runs input and screen capture via ADB privileges, which still works in interfaces that block accessibility clicks.
>
> **Root**: Runs through a persistent daemon and privileged capture interfaces, with support for isolated virtual-display execution.


## Built-in Model Providers

<details>
    <summary>Click to expand supported providers</summary>

| Provider | Default Protocol |
|:---|:---|
| OpenAI | OpenAI Responses (supports OAuth login) |
| Anthropic | Anthropic Messages |
| Gemini | Gemini GenerateContent / Vertex AI |
| xAI | OpenAI Responses |
| DeepSeek | Anthropic Messages / OpenAI |
| Alibaba Bailian | OpenAI Chat Completions / Anthropic |
| Volcengine Ark | OpenAI Responses |
| Zhipu AI | OpenAI Responses / Anthropic |
| Tencent Hunyuan | OpenAI Responses |
| Kimi | Anthropic Messages / OpenAI |
| MiniMax | Anthropic Messages / OpenAI |
| MiMo | OpenAI Chat Completions / Anthropic |
| StepFun | OpenAI Chat Completions |
| OpenRouter | OpenAI Chat Completions |
| SiliconFlow | OpenAI Chat Completions |

</details>

In addition to built-in presets, you can add any custom OpenAI-, Anthropic-, or Gemini-compatible endpoint, and configure a local MCP server or speech transcription endpoint.


## Building from Source

Requirements: **JDK 21**, **Android SDK 37.2**, **Build-Tools 37.0.0**.

```bash
git clone https://github.com/Jelly10086/Nekodive.git
cd Nekodive
./gradlew :app:assembleDebug
```

To build a minified and signed release APK, configure signing environment variables or a local `signing.properties` following `.github/workflows/release.yml`, then run `./gradlew :app:assembleRelease`.


## Credits

Nekodive uses parts or all of the following open-source projects. Thanks to their developers for their support (in no particular order).

- [Miuix by YuKongA](https://github.com/compose-miuix-ui/miuix)
- [AndroidX & Jetpack Compose by Google](https://github.com/androidx/androidx)
- [Kotlin by JetBrains](https://github.com/JetBrains/kotlin)
- [OkHttp by Square](https://github.com/square/okhttp)
- [Shizuku API by RikkaApps](https://github.com/RikkaApps/Shizuku-API)
- [AndroidHiddenApiBypass by LSPosed](https://github.com/LSPosed/AndroidHiddenApiBypass)
- [Stream WebRTC Android by GetStream](https://github.com/GetStream/webrtc-android)
- [Lobe Icons by LobeHub](https://github.com/lobehub/lobe-icons)
- [Tabler Icons by Paweł Kuna](https://tabler.io/icons)
- [Neocat by Volpeon](https://volpeon.ink/emojis/neocat/)
- [Outfit by Rodrigo Fuenzalida](https://github.com/Outfitio/Outfit-Fonts)
- [Hitokoto by hitokoto.cn](https://hitokoto.cn)


## License

This project is licensed under the [GNU General Public License v3.0](LICENSE). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party icon and asset notices.
