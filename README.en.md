# Galaxy Camera Tools

[日本語](README.md) · [English](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Galaxy Camera Tools is an experimental Vector module that extends Samsung Camera, Samsung Capture, Camera Assistant, and Expert RAW. You can switch each feature on or off independently. Settings stay in sync between the Galaxy Camera Tools app and Camera Assistant.

Latest signed release APKs are available from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).

## Requirements

You need a 64-bit ARM (`arm64-v8a`) Galaxy device, Android 15 (API 35) or later, a supported root environment, and Vector with libxposed API 102 support. The app targets Android 17 (API 37).

- **Android 15 / One UI 7 and Android 16 / One UI 8** support startup optimization and access to the stock shutter sound control on compatible Samsung Camera builds. You can also suppress forced sounds when Samsung Capture records the camera screen or takes a screenshot of it.
- **Android 17 / One UI 9** also supports photo and video enhancements, Expert RAW, Camera Assistant, the Quick Panel torch, and additional Camera2 lenses in third-party apps.

## Features

| Feature | Behavior |
| --- | --- |
| Samsung Camera startup optimization | Skip unnecessary broadcast receiver registrations at startup |
| Shutter sound | Show the stock Shutter sound switch in Samsung Camera settings and remove forced playback on supported builds. On Android 15–17, also suppress forced sounds when Samsung Capture (`com.samsung.android.app.smartcapture`) records the camera screen or takes a screenshot of it |
| Photo preview | Keep requesting 60 fps while zooming in supported Photo previews, including during mild heat warnings. Return to stock rates at higher temperatures |
| Lighter photo preview | Lower the preview resolution for supported rear-camera photos while preserving saved photo resolution |
| Show active lens | Identify the physical lens in use at the top of the preview with a label that matches the stock camera UI. The label works in portrait and switches to a shorter format in landscape |
| Samsung Camera lens switching | Zoom smoothly in the live preview in Photo and Video modes, including Super Steady and horizon lock |
| Never use 3x telephoto lens | Requires the HAL companion module for KernelSU, APatch, or Magisk. The app supports installation and automatic updates. At 3×, the camera uses a crop from the wide lens. The 5× lens remains available. With the switch off, HAL behavior is 100% stock |
| Macro mode | Adds a native Macro mode to Samsung Camera (requires HAL companion v0.2.45 or later). Starts on the 0.6× ultrawide lens, keeps laser autofocus active, and zooms up to 15× exclusively on the ultrawide lens with 0.6 / 1 / 2 / 3 / 5 / 10 / 15× shortcuts |
| 120 fps in normal video | Add supported rear-camera FHD and UHD recording options to normal Video mode |
| Ultrawide light | Use the stock flash and video light with the rear ultrawide lens |
| Focus lock during flash | Hold the pre-flash focus position and restore autofocus after capture or cancellation |
| Quick Panel torch | Control the torch while using the rear camera in photo or normal video mode |
| Expert RAW lens switching | Fade into the new lens preview while zooming in or out |
| Camera2 in third-party apps | Select additional rear lenses in supported camera apps |

## Installation and use

1. Install the signed release APK from [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) or [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases).
2. Enable Galaxy Camera Tools in Vector and select the targets in the table below for the features you want.
3. Force-stop and reopen the affected apps after installation or an APK update. If you selected SystemUI, reload it after first enabling the module and after updates. You can use [Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload) for this.
4. Enable the features you want in Galaxy Camera Tools or Camera Assistant. All camera feature switches are off on a fresh install.

| Features | Vector scope |
| --- | --- |
| Startup optimization, shutter sound, photo, video, active lens display, 3× lens skipping, Macro mode, ultrawide light, focus lock | Samsung Camera |
| Suppress forced sounds for screen recordings and screenshots of the camera preview | Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Additional settings in Camera Assistant | Camera Assistant |
| RAW lens transitions | Expert RAW |
| Quick Panel torch | Samsung Camera and SystemUI |
| Additional lenses in third-party apps | Add each camera app you intend to use |

### Use 3× telephoto skip and Macro mode

Settings appear when Camera2 reports wide and approximately 3× telephoto lenses on the same rear camera. Macro also requires an ultrawide lens. Installation and startup check both CamX libraries (SAT and MCX). Current patches target four cameras with two telephoto lenses. Unsupported HALs keep stock behavior.

1. At the top of the **Camera** tab in Galaxy Camera Tools, find the **HAL companion module** card, tap **Install companion** (or **Update**), and grant root access. You can also install the standalone ZIP through KernelSU, APatch, or Magisk.
2. Perform a **normal device restart** after the first installation and after each companion update. Once the module is active, it also supports soft reboots.
3. When the card shows **Active**, turn on **Never use 3x telephoto lens** or **Macro mode** and reopen Samsung Camera.

When you open Galaxy Camera Tools, it automatically updates the installed companion if the bundled version is newer. Macro mode (ultrawide-only, 15× zoom, laser AF) requires updating to companion v0.2.45 or later followed by a normal restart.

### Settings and themes

On Android 17, the app has four tabs — **Camera**, **Expert RAW**, **Camera2**, and **Status & info**. Android 15 and 16 show only Camera and Status & info.

The app uses Material 3 light and dark themes throughout. On supported devices, **Material You** is on by default under Status & info and applies dynamic colors based on your wallpaper. The app uses the standard blue theme when the switch is off or the device does not support dynamic colors.

### Feature settings

- **Shutter sound** is controlled in Samsung Camera settings. First enable “Unlock shutter sound setting” on the Camera tab, then turn “Shutter sound” on or off in Samsung Camera.
- **Lens switching** can be adjusted independently on the Camera and Expert RAW tabs using “Smooth lens switching”.
- Samsung Camera adjusts zoom along a logarithmic curve in sync with the display. If you tap another lens mid-transition, the zoom continues from the current magnification toward the new lens.
- Lens switching works even with **60 fps photo preview** off. When upgrading from a version that combined these settings, Samsung Camera’s lens switching option inherits the old 60 fps setting once.
- **Additional Camera2 lenses** require camera permission. Grant it to the target app and reopen the app. If the choices do not appear the first time, reopen it again. Close and reopen the active camera after changing settings. Apps without a lens selector cannot select these lenses.

### First unlock after boot

Features that need settings or saved analysis results initialize when you first unlock the device after boot. Locking the screen again does not repeat initialization. The system signals the unlock event, so no polling or new resident service is needed. Existing screen-off power saving and security behavior is preserved.

## Supported languages

The app supports all 10 languages below. On Android 13 and later, you can also set the app language independently of the system language via Android’s per-app language settings (**Settings → Apps → Galaxy Camera Tools → Language**).

- English (`en`)
- Japanese (`ja`)
- Korean (`ko`)
- Simplified Chinese (`zh-CN`)
- Traditional Chinese (`zh-TW`)
- Russian (`ru`)
- Portuguese (Brazil) (`pt-BR`)
- Indonesian (`id`)
- Turkish (`tr`)
- Spanish (`es`)

## Compatibility after updates

After updating a target app, open Galaxy Camera Tools first and let it finish preparing, then reopen the target app. No other OneUI Mods app is required.

The module uses DexKit 2.3.1 to match classes, methods, and fields dynamically without a fixed list of firmware build numbers. It checks startup optimization and shutter sound controls independently. If analysis fails or cannot identify a unique match, the affected feature stays inactive. Compatibility with every OS or app update is not guaranteed.

Galaxy Camera Tools groups analysis results by generation based on version and update information for the OS, module, and target app. It saves results in the app’s internal storage and caches them in memory at runtime to avoid repeating analysis when nothing has changed.

## Limitations and checks before use

- 120 fps covers supported rear-camera FHD/UHD 16:9 configurations. It is not added to 8K, HD, front-camera, or unusual-aspect-ratio modes. Saved video with audio has been checked, but long-recording limits and heat depend on the stock camera and device.
- 60 fps photo preview is limited to supported image sizes. Front-camera use and rear-lens transitions can still run at 30 fps. Darkness, temperature, and camera processing also affect the actual rate. Samsung’s thermal protections remain enabled.
- **Lighter photo preview** lowers the preview resolution of supported rear normal-photo modes. Display detail decreases while saved photo resolution stays the same. Reopen the camera to apply it.
- Flash focus lock holds the position from before illumination. Refocus before shooting if the subject moves. Normal autofocus is preserved.
- Quick Panel torch support targets rear photo and normal-video modes. A torch enabled through this feature is switched off when leaving the camera. Stock temperature and battery protections remain intact.
- Additional lenses in third-party apps target standard Camera2 capture paths. Main, 3×, and 5× previews and JPEG capture from additional telephoto lenses have been checked. This does not establish support for every app, RAW capture, special sessions, or high-resolution/high-fps combinations. The module does not create unsupported resolutions or rates. Camera permission is still required.
- Stabilization/horizon-lock resolutions and recording rates remain stock. Adding an animation does not enable unsupported shooting conditions.
- If an Expert RAW preview cannot be obtained, the module falls back to normal lens switching rather than waiting indefinitely.

Before an important shoot, make a short test recording to check the video, audio, and features you need.

## Disabling and recovery

To disable a feature, turn off its switch and reopen the target app. To stop the entire module, disable it in Vector and reload the target processes.

Crash protection (CrashGuard) suspends changes to an app after three confirmed crashes within two minutes following module operations. To avoid false positives, it ignores normal process restarts and “Application Not Responding” (ANR) events in the background.

Protection resets automatically when the module or target app version changes. To retry manually, resolve the cause, go to **Status & info**, tap **Reset crash protection**, then force-stop and reopen the target app.

## Development and licenses

The release APK includes only `arm64-v8a` and the 10 languages listed above, uses R8 to shrink code and resources, excludes unnecessary metadata, and is distributed with V2/V3 signing. These optimizations reduce APK size and DEX memory usage in target apps. The module immediately detaches from helper processes outside its scope.

See the [developer guide](docs/development.md) and [build environment](docs/build-environment.md) for build instructions, design, and validation. Report problems in [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) with your device model, OS and target app versions, and steps to reproduce.

The app uses the [MIT License](LICENSE). Under Status & info, select **Open-source licenses** to see the app’s MIT License and open-source library licenses in separate sections of one full-screen view. You can search for libraries and copy license text. Samsung app binaries, images, and code are not bundled.

[OneUI Mods app catalog](https://github.com/OneUI-Mods)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
