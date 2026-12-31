# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools 是一款实验性 Vector 模块，用于扩展三星相机、Samsung Capture、Camera Assistant 和 Expert RAW。各项功能均可独立开关，专用应用与 Camera Assistant 中的设置会自动同步。

最新的已签名正式版 APK 可通过 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) 获取。

## 系统要求

需要 64 位 ARM（`arm64-v8a`）Galaxy 设备、Android 15（API 35）或更高版本、受支持的 root 环境，以及支持 libxposed API 102 的 Vector。应用的目标 SDK 为 Android 17（API 37）。

- **Android 15 / One UI 7 与 Android 16 / One UI 8**：在兼容的原厂相机版本上支持启动优化以及快门声开关的显示与控制，同时可抑制 Samsung Capture 录屏或截取相机画面时的强制提示音。
- **Android 17 / One UI 9**：除上述功能外，还支持照片/视频增强、Expert RAW、Camera Assistant、快捷面板手电筒以及第三方应用的 Camera2 附加镜头等扩展功能。

## 主要功能

| 功能 | 说明 |
| --- | --- |
| 原厂相机启动优化 | 启动时跳过不必要的广播接收器注册 |
| 快门声控制 | 在原厂相机设置中显示“快门声”开关，并在支持的版本中解除强制播放；在 Android 15–17 中同时抑制 Samsung Capture（`com.samsung.android.app.smartcapture`）录制或截取相机画面时的强制音效 |
| 照片预览 60fps | 在支持的普通照片模式下变焦时仍请求 60fps；轻度温控提示下维持刷新率，高温时恢复原厂帧率 |
| 轻量化照片预览 | 降低支持的后置普通照片预览分辨率，同时保持保存照片的原始分辨率 |
| 显示当前使用镜头 | 在预览顶部以贴合原厂 UI 的样式显示实际使用的物理镜头；支持竖屏与横屏，横屏自动切换为简短格式 |
| 原厂相机平滑切换镜头 | 拍照与录像时随屏幕刷新率平滑缩放实时预览，支持超级防抖与水平锁定 |
| 始终不使用 3 倍长焦镜头 | 需配合 KernelSU / APatch / Magisk 的 HAL 伴侣模块（支持应用内安装与自动更新）。开启后 3 倍改由广角裁切，5 倍长焦仍正常可用；关闭时 HAL 行为保持 100% 原厂 |
| 微距模式 | 在原厂相机模式列表中新增“微距”模式（需 HAL 伴侣模块 v0.2.45 或更高版本）。锁定 0.6x 超广角镜头并保持激光对焦，支持最高 15x 变焦及 0.6 / 1 / 2 / 3 / 5 / 10 / 15x 快捷档位 |
| 普通视频 120fps | 向普通录像模式添加支持的后置 FHD / UHD 120fps 录制选项 |
| 超广角闪光灯/补光灯 | 后置超广角镜头同样可使用原厂闪光灯与录像补光灯 |
| 闪光期间锁定对焦 | 保留闪光前对焦位置，拍摄完成或取消后恢复自动对焦 |
| 快捷面板手电筒 | 使用后置摄像头拍照或普通录像期间也可操作手电筒 |
| Expert RAW 镜头切换 | 缩放视角的同时平滑淡入新镜头画面 |
| 第三方应用 Camera2 | 在支持的相机应用中选择后置附加镜头 |

## 安装与使用

1. 从 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) 安装已签名的正式版 APK。
2. 在 Vector 中启用 Galaxy Camera Tools，并按需勾选下表中的目标应用。
3. 安装或更新 APK 后，强行停止并重新打开目标应用。若勾选了 SystemUI，首次启用或更新后也需重载 SystemUI（可使用 [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload)）。
4. 在专用应用或 Camera Assistant 中开启所需功能。首次安装时，所有相机功能开关默认关闭。

| 使用的功能 | Vector 作用域 |
| --- | --- |
| 启动优化、快门声、照片/视频、使用镜头显示、跳过 3 倍长焦、微距模式、超广角补光灯、对焦锁定 | 三星相机 |
| 抑制相机画面录屏与截屏强制音效 | Samsung Capture（`com.samsung.android.app.smartcapture`） |
| Camera Assistant 附加设置 | Camera Assistant |
| RAW 镜头过渡 | Expert RAW |
| 快捷面板手电筒 | 三星相机与 SystemUI |
| 第三方应用附加镜头 | 单独勾选要使用的相机应用 |

### 启用跳过 3 倍长焦与微距模式

当 Camera2 在同一后置相机中检测到广角和约 3 倍长焦镜头时，才会显示相关设置。微距模式还需要超广角镜头。安装和启动时会验证 CamX 的 SAT 与 MCX 两个库。当前补丁适用于双长焦四摄配置。HAL 不兼容时保留原厂行为。

1. 在 Galaxy Camera Tools 的**相机**标签页顶部找到 **HAL 伴侣模块** 卡片，点击安装（或更新）并授予 root 权限；也可通过 KernelSU / APatch / Magisk 管理器刷入独立 ZIP。
2. 首次安装或每次更新伴侣模块后，请执行**正常重启**。模块生效后也支持软重启。
3. 当卡片显示已生效后，开启**始终不使用 3 倍长焦镜头**或**微距模式**，并重新打开三星相机。

打开 Galaxy Camera Tools 时，如已安装的伴侣模块旧于内置版本将自动更新。使用微距模式（锁定超广角、15x 变焦、激光对焦）需更新至 v0.2.45 或更高版本的伴侣模块并正常重启。

### 设置界面与主题

在 Android 17 上提供**相机**、**Expert RAW**、**Camera2**、**状态与信息**四个标签页；Android 15 与 16 仅显示相机与状态与信息。

全局采用 Material 3 浅色/深色主题。在支持的设备上，状态与信息中的 **Material You** 默认开启以跟随壁纸动态取色；关闭或不支持时使用标准蓝色主题。

### 各项功能说明

- **快门声**：先在相机标签页开启解除快门声区域限制/强制，再到原厂相机设置中开关快门声。
- **镜头切换**：可在相机与 Expert RAW 标签页分别设置平滑切换镜头。
- 原厂相机按屏幕刷新率沿对数曲线连续变焦；切换途中点击其他镜头会从当前倍率平滑衔接。
- 关闭**照片预览 60fps** 时仍可使用平滑切换镜头。
- **Camera2 附加镜头**需先授予目标应用相机权限并重新打开应用；若应用本身无镜头切换界面则无法选择。

### 开机后首次解锁

依赖设置或缓存分析结果的处理会在开机后首次解锁时初始化，通过系统事件触发，无需轮询或新增常驻服务，后续再次锁屏不会重复初始化。

## 支持语言

应用完整支持以下 10 种语言。在 Android 13 及以上系统中，还可通过系统内置的“应用语言”设置（设置 → 应用 → Galaxy Camera Tools → 语言）为本应用单独指定显示语言。

- 英语（`en`）
- 日语（`ja`）
- 韩语（`ko`）
- 简体中文（`zh-CN`）
- 繁体中文（`zh-TW`）
- 俄语（`ru`）
- 葡萄牙语（巴西）（`pt-BR`）
- 印度尼西亚语（`id`）
- 土耳其语（`tr`）
- 西班牙语（`es`）

## 更新后的兼容性检查

更新目标应用后，请先打开 Galaxy Camera Tools 完成准备，再重新打开目标应用，无需安装其他 OneUI Mods 应用。

模块不依赖固定固件版本号列表，而是使用 DexKit 2.3.1 动态匹配类、方法与字段。解析失败或无法唯一识别时会自动跳过对应功能。分析结果按 OS、模块及目标应用版本分代缓存在应用内部存储与内存中。

## 限制与使用前确认

- 120fps 仅适用于支持的后置 FHD/UHD 16:9 规格，不添加到 8K、HD、前置或特殊比例模式。
- 60fps 照片预览仅限支持的画面尺寸，暗光、温控、前置或切换镜头期间仍可能为 30fps；三星原厂温控保护保持启用。
- **轻量化照片预览**仅降低预览分辨率，不影响最终保存照片分辨率。
- 闪光对焦锁定保持闪光前焦点，如主体移动请重新对焦。
- 快捷面板手电筒面向后置拍照与普通录像，离开相机时自动关闭。
- 第三方应用附加镜头面向标准 Camera2 路径，不保证支持所有应用、RAW 或特殊会话。
- 重要拍摄前请先进行短片测试，确认画面、音频与所需功能正常。

## 停用与恢复

关闭对应开关并重新打开目标应用即可停用单个功能；如需完全停用模块，请在 Vector 中禁用并重载目标进程。

崩溃保护（CrashGuard）在模块操作后 2 分钟内检测到 3 次确认崩溃时，将自动暂停对该应用的修改（常规进程重启与后台 ANR 不计入）。模块或目标应用版本变更时会自动重置，也可在**状态与信息 → 重置崩溃保护**中手动重置。

## 开发者信息与许可证

正式版 APK 仅保留 `arm64-v8a` 与上述 10 种语言，采用 R8 压缩代码与资源、剔除冗余元数据并使用 V2/V3 签名，以降低 APK 体积和目标应用 DEX 内存占用。模块对作用域外的辅助进程会立即脱离。

构建、设计与验证详情请参阅[开发者指南](development.md)与[构建环境](build-environment.md)。提交问题时请在 [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) 附上设备型号、OS 与目标应用版本及复现步骤。

本项目采用 [MIT License](../LICENSE)。在**状态与信息 → 开源许可证**中可全屏检索并复制应用及第三方库许可证文本。本项目不包含任何三星应用的二进制、图片或代码。

[OneUI Mods 应用目录](https://github.com/OneUI-Mods)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
