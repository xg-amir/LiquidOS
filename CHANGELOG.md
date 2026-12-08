# Changelog

## 0.9.1 — Build fixes
- Fixed two Kotlin compile errors: `EditText.singleLine` (not a Kotlin property; now `setSingleLine(true)`) and the app-drawer swipe handler call that omitted the required `onUp` argument.
- Fixed the slider dialog value label, which was white text on a light dialog.
- Added launcher icon (adaptive) and resources; the manifest had no icon.
- Workflow: runs on every push and pull request (the old path filter skipped builds), adds concurrency, timeout, `--stacktrace` and a failure report upload.
- gradle.properties: larger heap, parallel/caching, non-transitive R classes.
- Repository layout: project files sit at the repository root (no extra `LiquidOSLauncher/` folder).

## 0.9.0 — Detailed customization and quick panel
- Reorganized appearance controls into clearly labeled glass, wallpaper, home, motion, performance, and advanced settings.
- Added live SeekBar controls with Apply and Default actions for glass opacity, dock opacity, wallpaper blur, wallpaper dim, icon size, icon corner radius, and clock size.
- Added six glass tint choices and adjustable four- or five-column home grids.
- Added a Quick panel with shortcuts to Android connectivity, display, sound, battery, app-management, and system settings.
- Kept Shizuku permission handling and the explicit, harmless root identity check from v0.8.0.
- Updated documentation to distinguish settings shortcuts from direct system toggles.
- Source only; Android build and Redmi 13 device validation are still required.

## 0.6.0
- Added a customization menu for glass material, transparency, tint, reflections, and edge highlights.
- Added icon size and label visibility settings.
- Added wallpaper blur control on Android 12 and newer.
- Added custom photo wallpaper selection through Android's document picker.
- Added a Root/Shizuku information panel that clearly explains privileged access is not yet integrated or required.
- Improved wallpaper rendering as a dedicated background layer.


## 0.5.0
- Added native Android home-screen widget hosting with the system widget picker.
- Supports up to two home widgets, including provider configuration flows and long-press removal.
- Added seven built-in gradient wallpaper themes plus a shortcut to Android's wallpaper picker.
- Home grid adapts its row count and icon spacing when widgets are added.
- Added quick home-screen actions for Widgets and Wallpaper.

## 0.4.0
- Redmi 13-oriented home grid spacing and fixed icon positions.
- Drag-and-drop app reordering and persistent dock pins.
- Refined glass icon material.


## 0.7.0 — Smooth glass and performance
- Reworked glass surfaces with layered specular reflections, soft lower shading, and double edge highlights.
- Wallpaper blur defaults to Medium and uses Android 12+ hardware RenderEffect on the wallpaper layer only.
- Added Performance mode and independent Motion effects toggle.
- Custom wallpapers now decode near display resolution instead of loading oversized originals into memory.
- Enabled hardware acceleration explicitly.
- Visual direction: modern HyperOS-inspired glass styling; not an exact HyperOS implementation.


## 0.8.0 — Root / Shizuku permission integration
- Added the official Shizuku / Sui API and provider.
- Added runtime Shizuku permission request and live binder/identity status.
- Added an explicit root identity test using only `su -c id`; no arbitrary shell-command UI.
- Root and Shizuku remain optional; no elevated action is performed automatically.
- Build and device testing are still required.
