# LiquidOS Launcher

An Android launcher styled after iOS 27 and its Liquid Glass design language.

## What you get
- Squircle icons, a floating glass dock, a Search pill and page dots
- Multiple home screen pages, folders, jiggle-mode editing with drag and drop
- An App Library page that groups every app into category tiles
- A Clear ↔ Tinted Liquid Glass slider plus material, tint, blur and icon-style options
- Home screen widgets, custom wallpaper, optional Shizuku / root information screen

## How it is used
- **Swipe left/right** to change pages. The last page is the App Library.
- **Swipe down** on the home screen, or tap **Search**, to find any app.
- **Long-press an icon** for its menu. **Long-press empty space** to edit the home screen.
- In edit mode: drag icons to reorder, drop one onto another to make a folder, tap **+** for widgets, wallpaper and settings, tap **Done** to finish.

## Customizing
Long-press the **Search** pill, or tap **+** in edit mode and choose **Customize**. One sheet holds the glass, icon, wallpaper and speed options, and changes show live behind it.

## Speed
The launcher asks Android for the panel's highest refresh rate and sends frame-time hints to the CPU governor. The phone still has the final say: if the system refresh rate is set to Standard/60 Hz, or the panel is 90 Hz, that is the maximum you will get.

## Layout
Positions follow iOS: a 390 x 844 pt reference screen scaled to your display, 4 x 6 grid of 60 pt icons, dock under the grid columns. Safe areas are detected automatically. The numbers are my best reconstruction of Apple's layout, not official values, so expect to be a few points off.

## Honest notes
- This is an approximation, not Apple's renderer. The glass samples a blurred copy of your wallpaper, so it looks frosted over the wallpaper but does not refract other windows.
- No Apple icons, fonts or artwork are used.

## Build
Open in Android Studio, or run `gradle assembleDebug` with Gradle 8.11.1+ and JDK 17. No Gradle wrapper is committed; the GitHub Actions workflow installs Gradle 8.11.1 itself and uploads the debug APK as the `LiquidOS-Launcher-debug-apk` artifact.
Set it as your default launcher from Android's Home app settings.
