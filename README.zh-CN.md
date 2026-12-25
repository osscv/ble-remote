<div align="center">

<img src="docs/icon.svg" width="88" alt="">

# BLE Remote

**简洁的 Android 低功耗蓝牙设备遥控器。**<br>
可以触摸、画线、说话来控制，可以让你自己的 AI 来主导，也可以和别人从任何地方一起玩。<br>
手机、平板、电视或任意浏览器都能用。没有账号，没有广告，没有跟踪。

[![最新版本](https://img.shields.io/badge/release-latest-6D45D6?style=flat-square)](https://github.com/osscv/ble-remote/releases/latest)
[![下载](https://img.shields.io/badge/download-APK-6D45D6?style=flat-square&logo=android&logoColor=white)](https://github.com/osscv/ble-remote/releases)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](docs/TECHNICAL.md)
[![AI：在手机上运行，或使用你自己的密钥](https://img.shields.io/badge/AI-on%20device%20%C2%B7%20your%20key-1F8A70?style=flat-square)](#ai)
[![许可：保留所有权利](https://img.shields.io/badge/license-all%20rights%20reserved-lightgrey?style=flat-square)](#许可)
[![LINUX DO](https://img.shields.io/badge/LINUX-DO-F5B301?style=flat-square)](https://linux.do/)

[English](README.md) · **简体中文**

[功能](#功能) · [AI](#ai) · [安装](#安装) · [快速上手](#快速上手) · [使用指南](docs/GUIDE.zh-CN.md) · [技术参考（英文）](docs/TECHNICAL.md) · [自己的服务器](server/README.md) · [隐私政策](app/src/main/assets/zh/PRIVACY.md) · [使用条款](app/src/main/assets/zh/TERMS.md) · [免责声明](app/src/main/assets/zh/DISCLAIMER.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/zh/screens-dark.png">
  <img src="docs/zh/screens-light.png" alt="应用的四个界面">
</picture>

</div>

> [!IMPORTANT]
> 这是一个业余爱好项目，出于乐趣而做，也是为了学习低功耗蓝牙的工作原理。它是非商业的，也不是为了绕过任何东西而开发的。仅限成年人使用，须征得同意，并遵守你所在地的法律和规定。下载或使用本应用，即表示你同意[使用条款](app/src/main/assets/zh/TERMS.md)和[免责声明](app/src/main/assets/zh/DISCLAIMER.md)：控制权和责任都在你，而不在开发者。

## 功能

**玩法**

| | |
|---|---|
| 🎛️ **九种模式** | 点一下启动，再点一下切换，每个界面上都有**停止**。名称和定时由你设置。 |
| ⏯️ **播放器** | 轻一点、暂停、强一点、延长时间或渐渐结束，波形随播放实时显示。 |
| ⭐ **收藏** | 给模式、场景或方案加上星标，它就会在首页等你。 |
| ✍️ **实时控制** | 滑动、画线、倾斜，跟随声音或你的步伐，或者用语音关键词。 |
| 🌊 **方案** | 19 个场景，还能不断生成新的；另有序列、渐变，以及你自己画的波形。 |
| 🎬 **视频和音乐** | 把文件的声音转换成强度，与播放同步。 |
| 🎡 **转盘** | 播放什么、多强、多久，都交给运气。也可以做自己的转盘。 |
| 🧭 **自动控制** | 六种风格，自己播放。其中一种会了解你的喜好。 |
| 🎮 **没有设备？** | 可以用手机自身的振动，或者玩三个小游戏。 |

**一起玩**

| | |
|---|---|
| 📶 **同一 Wi-Fi** | 对方扫码、输入配对码，就能在浏览器里接手控制。 |
| 🌍 **从任何地方** | 通过[你自己的小型服务器](server/README.md)，端到端加密，支持聊天和视频通话。 |
| 🔁 **单向或同步** | 由对方控制，或两台设备播放相同内容。 |
| 🙋 **轮流** | 多个人或 AI 角色排队，显示名字和剩余时间。 |
| 📤 **分享** | 把方案、波形、角色和对话以文件或代码的形式传给别人。 |

**计划与回顾**

| | |
|---|---|
| ⏰ **自动启动** | 闹钟，知道你什么时候忙的日程，或在有声响、步行时启动。 |
| 📊 **报告** | 训练日志、连续天数，按周、月、年查看，还有可以分享的报告卡。 |
| 🗺️ **地图** | 使用过的地方、带距离的步行、家和公司，都显示在来自 [OpenStreetMap](https://www.openstreetmap.org/about) 的真实街道上。记住使用位置默认关闭，直到你想开启。 |
| 🏷️ **地点和路线** | 自动分辨家、公司、咖啡馆、商场和公园，为你常走的路线起名，识别步行、跑步和骑行，并从每次更正中学习。还能看到室内、室外和途中各占多少、都在什么时候，以及在哪里感受最好。 |
| 🔎 **查找任何内容** | 一次搜索，就能找到所有功能、设置、场景和方案；也能按文字、设备、地点、时间、强度或感受查找使用记录。 |

**安全与隐私**

| | |
|---|---|
| 🛑 **自动防护** | 来电、会议或耳机拔下时停止，期间也不会启动。 |
| 🚨 **紧急关闭** | 按住“停止”：一切结束，其他人全部移出，应用关闭。 |
| 🌐 **两种语言** | 简体中文和英文：每个界面、跟它说话或打字，以及浏览器页面都支持。 |
| 🕶️ **低调模式** | 从最近任务中隐藏；如果你愿意，还能换个图标和名称。 |
| 🗂️ **你的数据** | 导出，在你的设备之间同步，或按天、按月、全部删除。 |

<div align="center">
<img src="docs/zh/more.png" alt="应用的更多界面">
<img src="docs/zh/wide.png" alt="电视上的应用，以及电脑浏览器中的控制页面">
</div>

## AI

可选，没有它一切也都能用。你可以向它提要求，让它主导一次引导，或者让它一起玩。

<div align="center">
<img src="docs/zh/ai.png" alt="助手制作方案，AI 引导布置任务，技能和规则，以及 AI 用量">
</div>

| | |
|---|---|
| 💬 **助手** | 根据你的话制作和修改方案，设置闹钟，查找功能，回答关于使用记录的问题。可以保留多个对话，随时接着聊。 |
| 🤖 **引导** | 主导一次使用：问你感受如何、周围有什么，布置手机能检查的任务，并随时调整。你可以点按、打字、说话、点头或摇头来回答。 |
| 🙂 **情绪** | 根据你的话语、声音和表情，猜测你是累了、无聊还是兴奋，并作出反应。猜错了就告诉它。 |
| 🎭 **角色** | 自带四个，也可以创建你自己的，定下名字、说话风格和描述。叫它的名字，它就会回应。 |
| 🎓 **技能** | 用 `SKILL.md` 文件或自己写的几行字，教它新东西。 |
| 📏 **规则** | “绝不超过 5，最多 20 分钟，先问我”：适用于所有地方、某个对话或某个角色。这三项由应用本身强制执行。 |
| 🧠 **记忆** | 记住喜好和习惯，也了解你以往的使用记录。全部内容你都能查看、修改或删除。 |
| 🙋 **一起参与** | AI 角色和其他人一起排队，轮到时用自己的风格来玩。 |
| 🛠️ **其他助手** | 任何支持 MCP 的 AI 也能控制本应用，但不会超出你设定的限制。 |
| 📈 **用量** | 每个回答下方都有 token 数、用时和速度，并按模型、用途和日期汇总。 |

**说出来或打字就行**

> “播放 20 分钟缓慢的波浪” · “轻一点” · “工作日 7:00 叫醒我” · “把模式 3 改名为脉冲” · “我喜欢缓慢的波浪” · “我这周怎么样？”

**选择在哪里运行**

| | 模型 | 须知 |
|---|---|---|
| 📱 **在手机上** | Qwen、Gemma、MiniCPM 和 DeepSeek，最小 343 MB。可以同时有多个，各自用在最擅长的地方 | 私密，下载后可离线使用 |
| 💻 **在你的电脑上** | Ollama、LM Studio、KoboldCpp 或 llama.cpp 中的任何模型 | 适合大型或专用模型，在你自己的网络中运行 |
| 🔑 **使用你自己的密钥** | OpenAI、Anthropic、Gemini、OpenRouter、Groq、DeepSeek、GLM、Qwen、Mistral、Kimi、xAI、Together AI，或任何兼容的服务器 | 费用由你直接付给该服务，你写的内容也会发送给它 |

AI 只负责提出建议。无论它怎么回答，你的最高强度、自动停止和“停止”始终优先。[各模型在我们自己测试中的表现](docs/GUIDE.zh-CN.md#ai-模型) · [AI 使用指南](docs/GUIDE.zh-CN.md#ai-引导)

## 安装

需要 Android 8.0 或更高版本。

| 设备 | 安装什么 |
|---|---|
| 手机或平板 | `ble-remote-…-debug.apk` |
| Android TV、电视盒子 | `ble-remote-…-tv-debug.apk`（部分盒子需要用手机版） |
| 电脑上的 Android 模拟器、x86 Chromebook | `ble-remote-…-pc-debug.apk` |
| Windows、Mac、Linux、iPhone、iPad | 无需安装：在手机上开启**一起玩**，然后在浏览器中打开它的地址 |

> [!TIP]
> 电视和模拟器往往无法直接控制设备。这时可以选择**控制另一台手机**，把它们当作大屏遥控器。[更多关于其他设备的说明](docs/GUIDE.zh-CN.md#电视平板和电脑)

1. 在手机上登录 GitHub，打开 [**Releases**](https://github.com/osscv/ble-remote/releases)。
2. 下载适合你设备的最新文件并打开。如果 Android 询问，请允许从浏览器安装应用。

新版本可以直接覆盖安装，设置会保留，**但 1.0.8 及更早的版本除外**：应用的内部名称已经更改，因此 1.0.9 会安装为一个单独的应用。请卸载旧的那个。

应用每次更改后，那里都会自动发布新版本。你也可以[自己构建](#构建)。

> [!NOTE]
> 已通过自动测试和每个界面的预览进行检查。连接设备和电视还没有在真实硬件上试过，如果有什么不能用，请[告诉我们](https://github.com/osscv/ble-remote/issues)。

## 快速上手

1. 打开应用，阅读条款，并允许**附近的设备**；如果想在通知中使用“停止”按钮，也请允许通知。
2. 点按顶部的设备卡片，选择你的设备类型：
   - **广播**：核对设备 ID，然后点按**立即检查**，看看它是否有响应。
   - **连接**：点按**搜索设备**，选择你的设备。
   - **这台手机**：什么都不用设置。
3. 点按**模式 1**。要结束时，点按**停止**。

首页上的**新手上路**会带你走完这些步骤，完成后就会消失。之后，用顶部的放大镜可以找到其他一切。

其他内容都在[**使用指南**](docs/GUIDE.zh-CN.md)中。

## 安全

- **停止就是彻底停止**。之后，任何仍在发送指令的来源（传感器、AI、访客、排队的下一位）都无法再次启动它，只有人可以。
- 除非你另行选择，模式会在 **15 分钟**后停止；每次使用还有**自动停止**（默认 1 小时）。
- 每个界面、通知、快捷开关、小组件和应用的锁定界面上都有“停止”。你也可以摇一摇手机，或设置用音量键、把手机屏幕朝下来停止。
- 你的最高强度始终有效，对 AI 和其他人也一样。

> [!WARNING]
> 本应用只是辅助，不是安全装置。广播设备从不回应，因此应用无法确认它已经停止。请让设备自身的开关始终伸手可及。

## 隐私

除非你自己把内容发送到别处，否则一切都留在你的手机上：没有账号，没有跟踪，也没有我们的服务器。街道地图和用于识别地点的数据来自 OpenStreetMap，它能看到所在区域，但看不到你的位置点。两者都可以关闭。什么会发送到哪里，用直白的话写在这里：[**隐私政策**](app/src/main/assets/zh/PRIVACY.md)。本应用不能承诺什么：[**免责声明**](app/src/main/assets/zh/DISCLAIMER.md) · [**使用条款**](app/src/main/assets/zh/TERMS.md)。

## 构建

```
./gradlew :core:test                # 378 个单元测试，每次发布前都会运行
./gradlew :app:testDebugUnitTest    # 在模拟手机上测试服务和界面
./gradlew assembleDebug             # 每种处理器一个 APK，位于 app/build/outputs/apk/debug/
node --test server/*.test.mjs       # 测试服务器和 MCP 桥接工具
```

需要 JDK 17 或更高版本，以及 Android SDK（platform 35）。内部工作原理见[**技术参考**](docs/TECHNICAL.md)。

## 许可

尚未选择任何许可证，因此保留所有权利。地图图片和数据：© [OpenStreetMap 贡献者](https://www.openstreetmap.org/copyright)。其他组成部分及其许可证见[技术参考](docs/TECHNICAL.md#third-party-parts)。
