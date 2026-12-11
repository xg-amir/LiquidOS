# Changelog

## 1.2.0 — Performance, widgets, drag and drop
- Performance: app icons are rendered once into a bitmap cache and drawn as textures instead of being re-composited every frame; the glass shader does about half the work per pixel (analytic edge normal, 3 texture reads instead of 7); the dock, Search pill, clock and widgets are cached as GPU layers; pages are cached as GPU textures while swiping.
- Auto quality: the launcher watches real frame times and, if a phone keeps missing frames, steps the glass quality down by itself (no refraction shader, then flat glass). Customize → Speed → Auto quality / High / Low overrides it.
- Default home-screen clock and date card (Off, Small or Medium in Customize).
- Widgets snap to three clean iOS sizes: Small (2x2), Medium (4x2) and Large (4x4). Odd Android shapes such as 1x2 or 3x2 are no longer stretched; 3x3 and 4x4 widgets become Large, 2x2 and smaller become Small. Two small widgets sit side by side. Long-press a widget to change its size or remove it.
- Dragging icons: dropping on an occupied spot now inserts the icon before or after it (the target slides aside to show where it will land). A folder is only created or filled after you hold over an icon for about half a second (it grows to show it is armed), or when you drop on the middle of an existing folder.
- Up to six widgets can be stored (previously two).

## 1.1.0 — Speed, Customize sheet, official default launcher
- Speed: requests the display's highest refresh rate (90/120 Hz where the panel supports it) through both the display-mode and refresh-rate hints, plus the Android 15 frame-rate request; reports frame times to Android's performance hint service (Android 12+) so the CPU can raise clocks when frames run long; pages are drawn from GPU textures while they scroll; the dim layer is baked into the wallpaper bitmap (one less full-screen layer) and the window background is removed.
- New Customize sheet (edit mode "+" → Customize, or long-press the Search pill): Liquid Glass slider, glass style, tint, icon style/size/columns, labels, wallpaper presets and photo, blur and dim, speed toggles, default-launcher button and reset, all with live preview behind the sheet.
- Official default launcher: uses Android's Home role request (Android 10+) or the Default apps screen on older versions, with a one-time prompt (up to three launches) when LiquidOS is not the home app.
- Glass and wallpaper now match exactly because both use the same cached bitmap.

## 1.0.4 — Liquid glass, smoother motion, widget fix
- Liquid Glass is now a real refraction shader on Android 13+ (AGSL): the background bends at the glass edge with chromatic dispersion, a specular rim and a soft sheen, instead of a frosted blur. Older Android versions use an improved non-shader fallback. Validated with Skia's shader compiler.
- Continuous (iOS-style) corners on the dock, menus, widgets and every glass panel instead of plain circular arcs.
- Motion: spring physics for page snapping, overlays, folder open from the icon, press feedback and screen entry; the display's highest refresh rate is requested.
- Smoothness: the wallpaper is blurred once into a cached bitmap instead of a live full-screen GPU blur, and returning from an app no longer rebuilds the home screen unless something changed.
- Edit mode: the jiggle is slower and gentler, and layout inset changes can no longer rebuild the screen while editing or dragging.
- Widgets: own widget picker (the system picker is missing on many Xiaomi/HyperOS phones), the widget ID is kept through bind and configure steps so widgets are actually saved, iOS widget sizes (small, medium, large) and rounded corners.
- Default wallpaper blur is lower (6) so the glass has something to refract.

## 1.0.3 — Launcher detection fix
- Fixed the manifest so Android recognises the app as a Home app: removed the invalid `android.intent.category.MAIN` category that stopped the HOME filter from ever matching.
- Added a LAUNCHER entry so the app has its own icon and can be opened from another launcher.

## 1.0.2 — Bug fixes
- Opening the keyboard (for example to rename a folder) no longer rebuilds the home screen and closes the folder: layout insets now ignore the keyboard.
- Swiping down to scroll back up in the App Library no longer opens Search by accident.
- Launching an app from Search now returns you to the home screen instead of leaving Search open.
- Home widgets are told their real size, so they render correctly instead of at a default size.
- Workflow: builds on every push and pull request on any branch, prepares/licenses the Android SDK, lint-checked with actionlint.

## 1.0.1 — iOS-accurate positioning on every display
- The whole layout is now defined in iOS points on a 390 x 844 reference screen and scaled to the real display, so icon size, grid spacing, dock, Search pill and page dots keep the same proportions on every phone, resolution and DPI.
- Grid: 4 columns of 90 pt cells (60 pt icons, 30 pt gaps), 97 pt row pitch, up to 6 rows. Rows are top-anchored just under the status bar or camera cut-out; spare height on taller phones stays empty, as on iOS.
- Dock icons sit exactly under the grid columns; the App Library and Search tiles use the same side margins.
- Real safe areas (status bar, display cut-out, gesture bar or 3-button bar) are read from the system and the home screen re-lays itself out if they change.
- Text uses fixed point-based sizes, so system font-size settings no longer shift the layout.
- Shorter screens (for example 16:9) automatically shrink the whole layout so nothing overflows.

## 1.0.0 — iOS 27 Liquid Glass look
- iOS-style squircle icons (superellipse mask, adaptive icons filled edge to edge) with Default, Clear glass and Dark icon styles.
- Liquid Glass material for the dock, Search pill, folders, widgets, menus and App Library: glass is drawn from a blurred copy of the wallpaper aligned to its screen position, with a tint veil, soft top reflection, a magnified lens rim (edge refraction approximation) and a specular edge. Like iOS 27, there are no motion-reactive highlights.
- New Clear ↔ Tinted "Liquid Glass" slider, modelled on the iOS 27 control.
- Multi-page home screen with swipe paging and page dots, a Search pill, and a floating glass dock (defaults to your Phone, Messages, Browser and Camera apps).
- App Library page (last page) that groups apps into category tiles.
- Folders: drop an icon onto the centre of another icon; tap to open, rename in the folder title.
- Edit mode: long-press an icon for a context menu or long-press empty space for jiggle mode, with remove badges, drag to reorder, edge-hold to flip pages, and a Done button. The "+" button adds widgets, changes wallpaper and opens settings.
- Swipe down on the home screen for Search. Apps open with a zoom animation from the icon.
- Orientation locked to portrait; added the uninstall permission used by the context menu.
- The old header clock and chip row were removed; settings live behind edit mode ("+").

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
