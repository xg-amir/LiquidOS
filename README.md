# LiquidOS Launcher

An Android launcher prototype with an iOS-inspired glass visual style. It is not iOS and does not replace Android system UI.

## Features
- Four-column home screen with saved drag-and-drop app positions.
- Glass/classic icon presentation and translucent dock.
- App drawer with search.
- Native Android AppWidgetHost integration: add/configure/remove up to two home widgets.
- Seven built-in gradient wallpaper themes, Android wallpaper picker, and custom photo wallpaper selection.
- Detailed appearance settings: four glass materials, glass opacity, six tints, reflections, edge highlights, independent dock opacity, wallpaper blur and dimming, icon size/corner radius, four/five-column grid, clock size, and label visibility.
- Performance mode disables expensive wallpaper blur and entrance animations; motion effects can also be disabled independently.
- Custom photo wallpapers are decoded at a screen-appropriate sample size to reduce memory use.
- Shizuku/Sui runtime permission request and status; explicit root identity test. No privileged actions are run automatically.
- Quick panel shortcuts to Android Wi-Fi, Bluetooth, display, sound, battery, app-management and system settings. These open Android settings pages; they do not silently toggle protected system controls.
- Battery percentage, configurable clock size, date, and app info/dock pin controls.
- GitHub Actions workflow to build a debug APK.

## Build
Open this project in Android Studio with JDK 17 and Android SDK 35, or run `gradle assembleDebug` with Gradle 8.11.1+ (required by AGP 8.9.x). No Gradle wrapper is committed; the GitHub Actions workflow installs Gradle 8.11.1 itself. The debug APK is uploaded as the `LiquidOS-Launcher-debug-apk` artifact on the workflow run.

## Notes
- Widget availability depends on which apps on the device publish Android widgets.
- Wallpaper themes are generated gradients, not downloaded photo packs. Android's wallpaper picker can set a photo or live wallpaper.
- Glass is a custom approximation inspired by modern Chinese Android glass UI styling; it is not a copy of HyperOS or Apple's rendering engine. Wallpaper blur affects the wallpaper layer on Android 12+; it is not true per-surface backdrop refraction. On Android 9–11, translucent gradients approximate the frosted look without GPU backdrop blur.
- For a smoother experience on Redmi 13, keep blur at Light or Medium if frame pacing drops. Performance mode turns wallpaper blur off.
- Root/Shizuku access is requested only after the user taps the relevant controls. The current privileged test is limited to checking identity; future privileged features must be individually explained and user-triggered.
- This source update has not been compiled on a physical Redmi 13. Test it before daily use.


## Root and Shizuku
LiquidOS now integrates the official Shizuku/Sui API. Open Settings → Root / Shizuku access to view binder and permission status, request permission, or open Shizuku. The root test runs only `su -c id` after you tap Test root; approve or deny in your root manager. It does not run arbitrary commands. Shizuku started in ADB mode has shell identity (UID 2000), while a root-backed server reports UID 0. They are not equivalent.

No privileged operations are performed automatically. Future root/Shizuku features must be individually explained, user-triggered, and tested on the target Android version.
