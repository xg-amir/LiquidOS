package com.liquidos.launcher

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.app.WallpaperManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private var drawerOpen = false
    private var editMode = false
    private var dragging = false
    private var animateNext = true
    private var skipNextResume = false
    private var iconStyle = 0
    private var backdrop: Backdrop? = null
    private var overlay: View? = null
    private var folderTitle: EditText? = null
    private var folderTitleId: String? = null
    private var pager: PagerScroll? = null
    private var dots: PageDots? = null
    private var currentPage = 0
    private var pageCount = 1
    private var pageStarts = IntArray(0)
    private var pageSizes = IntArray(0)
    private var downX = 0f
    private var downY = 0f
    private val apps = mutableListOf<LaunchApp>()
    private val dockPackages = linkedSetOf<String>()
    private val items = mutableListOf<String>()
    private val hidden = linkedSetOf<String>()
    private val jiggles = mutableListOf<ObjectAnimator>()
    private val edgeHandler = Handler(Looper.getMainLooper())
    private var wallpaperKey: String? = null
    private var wallpaperDrawable: Drawable? = null
    private var backdropBitmap: Bitmap? = null
    private var backdropKey: String? = null
    private var appsSignature = ""
    private var needsRebuild = false
    private var pendingWidgetId = -1
    private var homeGridW = 0
    private val spring = SpringInterpolator()
    private var customizeOpen = false
    private var sheetAnimate = false
    private var sheetScroll = 0
    private var askedDefault = false
    private var maxRefresh = 60f
    private var autoLevel = 0
    private var jankFrames = 0
    private var countedFrames = 0
    private var quietUntil = 0L
    private val hoverHandler = Handler(Looper.getMainLooper())
    private class WItem(val id: Int, val size: Int)
    private class WRow(val items: List<WItem>, val h: Int)
    private var appliedMode = -1
    private var hintSession: android.os.PerformanceHintManager.Session? = null
    private var frameListener: android.view.Window.OnFrameMetricsAvailableListener? = null
    private val prefs get() = getPreferences(MODE_PRIVATE)
    private val pickWidgetRequest = 4101
    private val bindWidgetRequest = 4102
    private val configureWidgetRequest = 4103
    private val shizukuPermissionRequest = 7401
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == shizukuPermissionRequest) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            runOnUiThread {
                Toast.makeText(this, if (granted) "Shizuku permission granted" else "Shizuku permission denied", Toast.LENGTH_LONG).show()
                showPrivilegeInfo()
            }
        }
    }
    private lateinit var widgetHost: AppWidgetHost
    private lateinit var widgetManager: AppWidgetManager
    private var widgetContainer: LinearLayout? = null
    private val widgetIds = mutableListOf<Int>()

    private data class LaunchApp(val label: String, val packageName: String, val icon: Drawable, val category: Int)
    private class Act(val label: String, val destructive: Boolean = false, val run: () -> Unit)
    private class Folder(val id: String, val name: String, val pkgs: List<String>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        window.setBackgroundDrawable(null)
        applyRefreshRate()
        widgetManager = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(this, HOST_ID)
        widgetIds.addAll(prefs.getString(KEY_WIDGETS, "").orEmpty()
            .split(",").mapNotNull { it.toIntOrNull() })
        unit = computeUnit()
        autoLevel = prefs.getInt(KEY_AUTO_LEVEL, 0)
        loadApps()
        skipNextResume = true
        showHome()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home button while we are already the launcher: close things and glide back to the first page.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            dragging = false
            if (drawerOpen || editMode) {
                editMode = false
                drawerOpen = false
                currentPage = 0
                needsRebuild = true
            } else {
                if (overlay != null) dismissOverlay()
                pager?.goTo(0)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (::widgetHost.isInitialized) try { widgetHost.startListening() } catch (_: Exception) { }
    }

    override fun onPause() {
        stopPerfHints()
        super.onPause()
    }

    override fun onStop() {
        stopJiggle()
        if (::widgetHost.isInitialized) try { widgetHost.stopListening() } catch (_: Exception) { }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        applyRefreshRate()
        startPerfHints()
        if (skipNextResume) { skipNextResume = false; return }
        if (::root.isInitialized) {
            // Only rebuild when something actually changed; rebuilding on every return caused the stutter.
            val changed = loadApps(false)
            if (!drawerOpen && (changed || needsRebuild)) {
                needsRebuild = false
                showHome()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customizeOpen -> closeCustomize()
            overlay != null -> dismissOverlay()
            drawerOpen -> showHome()
            editMode -> { editMode = false; showHome() }
            else -> pager?.let { if (currentPage != 0) it.goTo(0) }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; dragging = false }
            MotionEvent.ACTION_UP -> {
                val dy = ev.rawY - downY
                val dx = ev.rawX - downX
                // Swipe down on the home screen opens Search, as on iOS.
                if (!editMode && !dragging && !customizeOpen && overlay == null && !drawerOpen && currentPage < pageCount - 1 &&
                    dy > pt(110) && dy > abs(dx) * 2f && downY < resources.displayMetrics.heightPixels * 0.65f) {
                    showDrawer()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }


    // ------------------------------------------------------------------ speed

    /** Asks the system for the panel's highest refresh rate at the current resolution (90/120 Hz). */
    private fun applyRefreshRate() {
        try {
            @Suppress("DEPRECATION")
            val display = windowManager.defaultDisplay
            val cur = display.mode
            val lp = window.attributes
            if (!prefs.getBoolean(KEY_MAX_FPS, true)) {
                if (appliedMode != -1) {
                    lp.preferredDisplayModeId = 0
                    lp.preferredRefreshRate = 0f
                    window.attributes = lp
                    appliedMode = -1
                }
                return
            }
            val best = display.supportedModes
                .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            maxRefresh = best.refreshRate
            if (best.modeId != appliedMode) {
                lp.preferredDisplayModeId = best.modeId
                lp.preferredRefreshRate = best.refreshRate
                window.attributes = lp
                appliedMode = best.modeId
            }
            try {
                // Android 15+: tell the compositor this window wants a high frame rate.
                View::class.java.getMethod("setRequestedFrameRate", Float::class.javaPrimitiveType)
                    .invoke(window.decorView, best.refreshRate)
            } catch (_: Throwable) { }
        } catch (_: Exception) { }
    }

    /** 0 = full liquid glass, 1 = no refraction shader, 2 = flat glass and default icons. */
    private fun qualityLevel(): Int = when (prefs.getInt(KEY_QUALITY, 0)) { 1 -> 0; 2 -> 2; else -> autoLevel }

    /**
     * Watches real frame times. It feeds Android's CPU performance-hint service (Android 12+) and, in Auto quality,
     * steps the glass quality down if the phone keeps missing frames, so a slow GPU never ends up at 20 fps.
     */
    private fun startPerfHints() {
        if (frameListener != null) return
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31 && prefs.getBoolean(KEY_MAX_FPS, true)) {
                val pm = getSystemService(android.os.PerformanceHintManager::class.java)
                hintSession = pm?.createHintSession(intArrayOf(android.os.Process.myTid()), (1_000_000_000L / maxRefresh).toLong())
            }
            val l = android.view.Window.OnFrameMetricsAvailableListener { _, fm, _ -> onFrame(fm) }
            window.addOnFrameMetricsAvailableListener(l, edgeHandler)
            frameListener = l
        } catch (_: Throwable) { }
    }

    private fun onFrame(fm: android.view.FrameMetrics) {
        val total = fm.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
        try { hintSession?.reportActualWorkDuration(total) } catch (_: Throwable) { }
        if (prefs.getInt(KEY_QUALITY, 0) != 0 || autoLevel >= 2) return
        if (android.os.SystemClock.uptimeMillis() < quietUntil || fm.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
        countedFrames++
        if (total > 26_000_000L) jankFrames++
        if (countedFrames >= 90) {
            val degrade = jankFrames >= 45
            countedFrames = 0
            jankFrames = 0
            if (degrade) {
                autoLevel++
                prefs.edit().putInt(KEY_AUTO_LEVEL, autoLevel).apply()
                Toast.makeText(this, "Lowering glass quality for smoother motion", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }
    }

    private fun stopPerfHints() {
        frameListener?.let { try { window.removeOnFrameMetricsAvailableListener(it) } catch (_: Throwable) { } }
        frameListener = null
        try { hintSession?.close() } catch (_: Throwable) { }
        hintSession = null
    }

    // ------------------------------------------------------------------ default launcher

    private fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
    }

    /** Uses Android's official Home role request (Android 10+), or the Default apps screen on older versions. */
    private fun requestDefaultLauncher() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val rm = getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) {
                    if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)) {
                        Toast.makeText(this, "LiquidOS is already your home app", Toast.LENGTH_SHORT).show()
                    } else {
                        startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 4201)
                    }
                    return
                }
            }
            startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) { }
            Toast.makeText(this, "Open Settings → Apps → Default apps → Home app", Toast.LENGTH_LONG).show()
        }
    }

    private fun maybeAskDefault() {
        if (askedDefault || isDefaultHome() || prefs.getInt(KEY_ASKED_DEFAULT, 0) >= 3) return
        askedDefault = true
        prefs.edit().putInt(KEY_ASKED_DEFAULT, prefs.getInt(KEY_ASKED_DEFAULT, 0) + 1).apply()
        edgeHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Make LiquidOS your home app?")
                    .setMessage("Set it as the default launcher so the Home button opens it.")
                    .setPositiveButton("Set as default") { _, _ -> requestDefaultLauncher() }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }, 1200)
    }

    // ------------------------------------------------------------------ customize sheet

    private fun openCustomize() {
        customizeOpen = true
        sheetAnimate = true
        sheetScroll = 0
        editMode = false
        refresh()
    }

    private fun closeCustomize() {
        customizeOpen = false
        refresh()
    }

    private fun sheetLabel(text: String) = TextView(this).apply {
        this.text = text.uppercase()
        px(11f)
        letterSpacing = 0.08f
        setTextColor(Color.argb(170, 255, 255, 255))
        setPadding(0, pt(16f), 0, pt(6f))
    }

    private fun chipRow(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { i, label ->
            val on = i == selected
            row.addView(TextView(this).apply {
                text = label
                px(13f)
                gravity = Gravity.CENTER
                setTextColor(if (on) Color.rgb(20, 24, 40) else Color.WHITE)
                setPadding(pt(14f), 0, pt(14f), 0)
                background = GradientDrawable().apply {
                    cornerRadius = pt(17f).toFloat()
                    setColor(if (on) Color.argb(235, 255, 255, 255) else Color.argb(50, 255, 255, 255))
                }
                setOnClickListener { onPick(i) }
            }, LinearLayout.LayoutParams(-2, pt(34f)).apply { rightMargin = pt(8f) })
        }
        scroll.addView(row)
        return scroll
    }

    private fun sliderRow(label: String, key: String, lo: Int, hi: Int, def: Int, suffix: String): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, pt(4f), 0, pt(2f)) }
        val value = prefs.getInt(key, def).coerceIn(lo, hi)
        val head = TextView(this).apply { text = "$label  $value$suffix"; px(14f); setTextColor(Color.WHITE) }
        val bar = SeekBar(this)
        bar.max = hi - lo
        bar.progress = value - lo
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        bar.thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { head.text = "$label  ${p + lo}$suffix" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                prefs.edit().putInt(key, (s?.progress ?: 0) + lo).apply()
                refresh()
            }
        })
        box.addView(head)
        box.addView(bar)
        return box
    }

    private fun toggleRow(label: String, key: String, def: Boolean): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, pt(6f), 0, pt(6f)) }
        row.addView(TextView(this).apply { text = label; px(14f); setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(android.widget.Switch(this).apply {
            isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply(); refresh() }
        })
        return row
    }

    private fun actionRow(label: String, onClick: () -> Unit): View = TextView(this).apply {
        text = label
        px(14f)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(pt(16f), 0, pt(16f), 0)
        background = GradientDrawable().apply { cornerRadius = pt(14f).toFloat(); setColor(Color.argb(46, 255, 255, 255)) }
        layoutParams = LinearLayout.LayoutParams(-1, pt(44f)).apply { topMargin = pt(8f) }
        setOnClickListener { onClick() }
    }

    private fun resetAppearance() {
        prefs.edit().remove(KEY_LIQUID).remove(KEY_MATERIAL).remove(KEY_GLASS_ALPHA).remove(KEY_TINT)
            .remove(KEY_REFLECTIONS).remove(KEY_EDGES).remove(KEY_ICON_SIZE).remove(KEY_LABELS)
            .remove(KEY_WALLPAPER_BLUR).remove(KEY_PERFORMANCE).remove(KEY_MOTION).remove(KEY_DOCK_ALPHA)
            .remove(KEY_WALLPAPER_DIM).remove(KEY_COLUMNS).remove(KEY_ICON_STYLE).remove(KEY_MAX_FPS)
            .remove(KEY_QUALITY).remove(KEY_AUTO_LEVEL).remove(KEY_CLOCK_WIDGET).apply()
        autoLevel = 0
        refresh()
    }

    private fun pickPhoto() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(pick, wallpaperRequest) } catch (_: Exception) {
            Toast.makeText(this, "Photo picker unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    /** One bottom sheet with every common option. Changes apply live behind it. */
    private fun addCustomizeSheet() {
        val (_, screenH) = screenSize()
        val sheetH = (screenH * 0.62f).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pt(20f), pt(2f), pt(20f), pt(24f))
        }
        fun pick(key: String, v: Int) { prefs.edit().putInt(key, v).apply(); refresh() }
        body.addView(sheetLabel("Liquid Glass"))
        body.addView(sliderRow("Clear  ↔  Tinted", KEY_LIQUID, 0, 100, 45, "%"))
        body.addView(chipRow(listOf("Liquid", "Frost", "Clear", "Classic"), prefs.getInt(KEY_MATERIAL, 0)) { pick(KEY_MATERIAL, it) })
        body.addView(sheetLabel("Tint"))
        body.addView(chipRow(listOf("Ice", "Silver", "Violet", "Rose", "Mint", "Warm"), prefs.getInt(KEY_TINT, 0)) { pick(KEY_TINT, it) })
        body.addView(sheetLabel("Icons"))
        body.addView(chipRow(listOf("Default", "Clear glass", "Dark"), prefs.getInt(KEY_ICON_STYLE, 0)) { pick(KEY_ICON_STYLE, it) })
        body.addView(chipRow(listOf("4 columns", "5 columns"), prefs.getInt(KEY_COLUMNS, 4).coerceIn(4, 5) - 4) { pick(KEY_COLUMNS, it + 4) })
        body.addView(sliderRow("Icon size", KEY_ICON_SIZE, 44, 70, 60, ""))
        body.addView(toggleRow("Icon labels", KEY_LABELS, true))
        body.addView(sheetLabel("Wallpaper"))
        val custom = prefs.getString(KEY_CUSTOM_WALLPAPER, null) != null
        val preset = if (custom) 7 else prefs.getInt(KEY_WALLPAPER, -1)
        body.addView(chipRow(listOf("Aurora", "Ocean", "Violet", "Sunset", "Midnight", "Emerald", "Rose", "Photo…"), preset) {
            if (it == 7) pickPhoto() else {
                prefs.edit().putInt(KEY_WALLPAPER, it).remove(KEY_CUSTOM_WALLPAPER).apply()
                refresh()
            }
        })
        body.addView(sliderRow("Blur", KEY_WALLPAPER_BLUR, 0, 24, 6, ""))
        body.addView(sliderRow("Dim", KEY_WALLPAPER_DIM, 0, 60, 14, "%"))
        body.addView(sheetLabel("Home clock"))
        body.addView(chipRow(listOf("Off", "Small", "Medium"), prefs.getInt(KEY_CLOCK_WIDGET, 2)) { pick(KEY_CLOCK_WIDGET, it) })
        body.addView(sheetLabel("Speed"))
        body.addView(chipRow(listOf("Auto quality", "High", "Low"), prefs.getInt(KEY_QUALITY, 0)) {
            if (it == 0) { autoLevel = 0; prefs.edit().putInt(KEY_AUTO_LEVEL, 0).apply() }
            pick(KEY_QUALITY, it)
        })
        body.addView(toggleRow("Max refresh rate (90 / 120 Hz)", KEY_MAX_FPS, true))
        body.addView(toggleRow("Liquid glass shader", KEY_REFLECTIONS, true))
        body.addView(toggleRow("Animations", KEY_MOTION, true))
        body.addView(toggleRow("Performance mode (lightest)", KEY_PERFORMANCE, false))
        body.addView(sheetLabel("Launcher"))
        body.addView(actionRow(if (isDefaultHome()) "LiquidOS is your home app ✓" else "Set as default home app") { requestDefaultLauncher() })
        body.addView(actionRow("Add widget") { customizeOpen = false; pickWidget() })
        body.addView(actionRow("Root / Shizuku") { showPrivilegeInfo() })
        body.addView(actionRow("Reset appearance") { resetAppearance() })

        val header = FrameLayout(this)
        header.addView(TextView(this).apply {
            text = "Customize"
            px(17f)
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = pt(20f) })
        header.addView(TextView(this).apply {
            text = "Done"
            px(14f)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(20, 24, 40))
            background = GradientDrawable().apply { cornerRadius = pt(16f).toFloat(); setColor(Color.argb(235, 255, 255, 255)) }
            setOnClickListener { closeCustomize() }
        }, FrameLayout.LayoutParams(pt(66f), pt(32f), Gravity.CENTER_VERTICAL or Gravity.END).apply { rightMargin = pt(16f) })

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassSurface(0.5f, pt(34f).toFloat(), null, false, 0.5f)
            isClickable = true
        }
        sheet.addView(header, LinearLayout.LayoutParams(-1, pt(56f)))
        val sheetScrollView = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
            setOnScrollChangeListener { _, _, y, _, _ -> sheetScroll = y }
            post { scrollTo(0, sheetScroll) }
        }
        sheet.addView(sheetScrollView, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(sheet, FrameLayout.LayoutParams(-1, sheetH, Gravity.BOTTOM).apply {
            setMargins(pt(8f), 0, pt(8f), safeBottom() + pt(6f))
        })
        if (sheetAnimate) {
            sheetAnimate = false
            sheet.translationY = sheetH.toFloat()
            sheet.animate().translationY(0f).setDuration(480).setInterpolator(spring).start()
        }
    }

    // ------------------------------------------------------------------ data

    private fun isFolder(s: String) = s.startsWith("F|")
    private fun parseFolder(s: String): Folder {
        val p = s.split("|")
        return Folder(p[1], p[2], p.getOrElse(3) { "" }.split(",").filter { it.isNotBlank() })
    }
    private fun folderString(id: String, name: String, pkgs: List<String>) =
        "F|$id|${name.replace("|", " ").replace("\n", " ")}|${pkgs.joinToString(",")}"
    private fun keyOf(s: String) = if (isFolder(s)) "F|" + s.split("|")[1] else s
    private fun indexOfKey(key: String) = items.indexOfFirst { keyOf(it) == key }
    private fun appOf(pkg: String) = apps.firstOrNull { it.packageName == pkg }

    private fun saveItems() {
        prefs.edit().putString(KEY_HOME_ITEMS, items.joinToString("\n"))
            .putString(KEY_HIDDEN, hidden.joinToString("\n")).apply()
    }

    private fun saveDock() {
        prefs.edit().putString(KEY_DOCK, dockPackages.joinToString("\n")).apply()
    }

    private fun refresh() {
        edgeHandler.post { animateNext = false; applyRefreshRate(); showHome() }
    }

    private fun defaultDock(): List<String> {
        val installed = apps.map { it.packageName }.toSet()
        val intents = listOf(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        )
        val out = linkedSetOf<String>()
        for (i in intents) {
            val pkg = try {
                packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            } catch (_: Exception) { null }
            if (pkg != null && pkg in installed) out.add(pkg)
        }
        for (a in apps) {
            if (out.size >= 4) break
            out.add(a.packageName)
        }
        return out.take(4)
    }

    private fun loadApps(force: Boolean = true): Boolean {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(query, PackageManager.MATCH_ALL)
        val signature = matches.map { it.activityInfo.packageName }.sorted().joinToString(",")
        if (!force && signature == appsSignature && apps.isNotEmpty()) return false
        appsSignature = signature
        IconCache.clear()
        apps.clear()
        apps.addAll(matches.mapNotNull { info ->
            val pkg = info.activityInfo.packageName
            if (pkg == packageName) null else LaunchApp(
                info.loadLabel(packageManager)?.toString() ?: pkg, pkg, info.loadIcon(packageManager),
                info.activityInfo.applicationInfo.category
            )
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() })

        val installed = apps.map { it.packageName }.toSet()
        hidden.clear()
        hidden.addAll(prefs.getString(KEY_HIDDEN, "").orEmpty().split("\n").filter { it.isNotBlank() })

        dockPackages.clear()
        if (prefs.contains(KEY_DOCK)) {
            dockPackages.addAll(prefs.getString(KEY_DOCK, "").orEmpty().split("\n").filter { it in installed }.take(4))
        } else {
            dockPackages.addAll(defaultDock())
            saveDock()
        }

        // Migrates the 0.9 "home_order" list the first time.
        val stored = prefs.getString(KEY_HOME_ITEMS, null) ?: prefs.getString(KEY_HOME_ORDER, "").orEmpty()
        items.clear()
        val seen = hashSetOf<String>()
        for (line in stored.split("\n")) {
            if (line.isBlank()) continue
            if (isFolder(line)) {
                val f = parseFolder(line)
                val pk = f.pkgs.filter { it in installed && it !in dockPackages && seen.add(it) }
                if (pk.size >= 2) items.add(folderString(f.id, f.name, pk)) else items.addAll(pk)
            } else if (line in installed && line !in dockPackages && seen.add(line)) {
                items.add(line)
            }
        }
        for (a in apps) {
            if (a.packageName !in seen && a.packageName !in dockPackages && a.packageName !in hidden) {
                items.add(a.packageName)
                seen.add(a.packageName)
            }
        }
        saveItems()
        return true
    }

    private fun isOnHome(pkg: String): Boolean =
        pkg in dockPackages || items.any { if (isFolder(it)) pkg in parseFolder(it).pkgs else it == pkg }

    /** [merge] = a deliberate hover (or drop on a folder's centre); otherwise the icon is inserted before/after [target]. */
    private fun dropOnItem(from: String, target: String, merge: Boolean, before: Boolean) {
        dragging = false
        val fi = indexOfKey(from)
        val ti = indexOfKey(target)
        if (fi < 0 || ti < 0 || fi == ti) return
        val fromItem = items[fi]
        val targetItem = items[ti]
        if (merge && !isFolder(fromItem)) {
            if (isFolder(targetItem)) {
                val f = parseFolder(targetItem)
                items[ti] = folderString(f.id, f.name, f.pkgs + fromItem)
            } else {
                items[ti] = folderString(System.currentTimeMillis().toString(36), "Folder", listOf(targetItem, fromItem))
            }
            items.removeAt(fi)
        } else {
            val moved = items.removeAt(fi)
            var at = indexOfKey(target)
            if (!before) at++
            items.add(at.coerceIn(0, items.size), moved)
        }
        saveItems()
        refresh()
    }

    private fun dropOnPage(from: String, page: Int) {
        dragging = false
        val f = indexOfKey(from)
        if (f < 0 || page !in pageStarts.indices) return
        val start = pageStarts[page]
        val count = pageSizes[page]
        val moved = items.removeAt(f)
        val startAfter = if (f < start) start - 1 else start
        val countAfter = if (f >= start && f < start + count) count - 1 else count
        items.add((startAfter + countAfter).coerceIn(0, items.size), moved)
        saveItems()
        refresh()
    }

    private fun removeFromScreen(pkg: String, ctx: Int) {
        if (ctx == CTX_DOCK) { dockPackages.remove(pkg); saveDock() } else items.remove(pkg)
        hidden.add(pkg)
        saveItems()
        refresh()
    }

    private fun addToHome(pkg: String) {
        hidden.remove(pkg)
        if (!isOnHome(pkg)) items.add(pkg)
        saveItems()
        Toast.makeText(this, "Added to Home Screen", Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun dissolveFolder(id: String) {
        val i = indexOfKey("F|$id")
        if (i < 0) return
        val f = parseFolder(items[i])
        items.removeAt(i)
        items.addAll(i, f.pkgs)
        saveItems()
        dismissOverlay()
        refresh()
    }

    private fun removeFromFolder(folderId: String, pkg: String) {
        val i = indexOfKey("F|$folderId")
        if (i < 0) return
        val f = parseFolder(items[i])
        val rest = f.pkgs - pkg
        if (rest.size >= 2) {
            items[i] = folderString(f.id, f.name, rest)
        } else {
            items.removeAt(i)
            items.addAll(i, rest)
        }
        items.add(pkg)
        saveItems()
        dismissOverlay()
        refresh()
    }

    private fun renameFolder(id: String, name: String) {
        val i = indexOfKey("F|$id")
        if (i < 0) return
        val f = parseFolder(items[i])
        if (f.name == name) return
        items[i] = folderString(f.id, name, f.pkgs)
        saveItems()
        refresh()
    }

    private fun categoryName(app: LaunchApp): String = when (app.category) {
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> "Entertainment"
        ApplicationInfo.CATEGORY_IMAGE -> "Creativity"
        ApplicationInfo.CATEGORY_MAPS -> "Travel"
        ApplicationInfo.CATEGORY_NEWS -> "Information & Reading"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
        else -> "Utilities"
    }

    // ------------------------------------------------------------------ glass + wallpaper

    private fun wallpaperKeyNow() = "${prefs.getString(KEY_CUSTOM_WALLPAPER, "")}|${prefs.getInt(KEY_WALLPAPER, -1)}"

    private fun currentWallpaper(): Drawable {
        val key = wallpaperKeyNow()
        val cached = wallpaperDrawable
        if (cached != null && key == wallpaperKey) return cached
        val d = decodeWallpaper()
        wallpaperDrawable = d
        wallpaperKey = key
        return d
    }

    /** The wallpaper as shown on screen (already blurred), cached. The glass samples this same bitmap. */
    private fun wallpaperBitmap(w: Int, h: Int): Bitmap {
        val blur = if (prefs.getBoolean(KEY_PERFORMANCE, false)) 0 else prefs.getInt(KEY_WALLPAPER_BLUR, 6)
        val dim = prefs.getInt(KEY_WALLPAPER_DIM, 14)
        val key = "${wallpaperKeyNow()}|$blur|$dim|$w|$h"
        val cached = backdropBitmap
        if (cached != null && key == backdropKey) return cached
        val src = currentWallpaper()
        val bmp = if (blur > 0) GlassKit.renderBlurred(src, w, h, 3, maxOf(1, blur / 3), 3)
            else GlassKit.renderBlurred(src, w, h, 1, 0, 0)
        val shade = android.graphics.Paint()
        shade.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, bmp.height.toFloat(),
            intArrayOf(Color.argb(40, 5, 8, 22), Color.argb(dim * 255 / 100, 5, 8, 22), Color.argb(96, 4, 6, 18)),
            floatArrayOf(0f, 0.5f, 1f), android.graphics.Shader.TileMode.CLAMP
        )
        android.graphics.Canvas(bmp).drawRect(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat(), shade)
        backdropBitmap = bmp
        backdropKey = key
        return bmp
    }

    private fun addWallpaperBackground(target: FrameLayout) {
        val (w, h) = screenSize()
        val bmp = wallpaperBitmap(w, h)
        val image = ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_XY
            contentDescription = "Launcher wallpaper"
        }
        target.addView(image, FrameLayout.LayoutParams(-1, -1))
        backdrop = Backdrop(bmp, target)
    }

    private fun glassSurface(defaultOpacity: Float, radius: Float, opacityKey: String? = null, squircle: Boolean = false, forceAlpha: Float? = null): Drawable {
        val material = prefs.getInt(KEY_MATERIAL, 0)
        val materialAlpha = when (material) { 1 -> 0.42f; 2 -> 0.12f; else -> defaultOpacity }
        val selectedAlpha = if (opacityKey != null) prefs.getInt(opacityKey, (defaultOpacity * 100).toInt())
            else prefs.getInt(KEY_GLASS_ALPHA, (materialAlpha * 100).toInt())
        val alpha = forceAlpha ?: (selectedAlpha.coerceIn(5, 60) / 100f)
        val tint = when (prefs.getInt(KEY_TINT, 0)) {
            1 -> intArrayOf(242, 246, 255)
            2 -> intArrayOf(218, 204, 255)
            3 -> intArrayOf(255, 216, 235)
            4 -> intArrayOf(204, 255, 239)
            5 -> intArrayOf(255, 246, 230)
            else -> intArrayOf(220, 237, 255)
        }
        val perf = prefs.getBoolean(KEY_PERFORMANCE, false)
        val level = qualityLevel()
        return GlassDrawable(
            if (level >= 2) null else backdrop, radius, squircle, prefs.getInt(KEY_LIQUID, 45) / 100f, tint, alpha,
            prefs.getBoolean(KEY_REFLECTIONS, true) && !perf && level < 1, prefs.getBoolean(KEY_EDGES, true),
            resources.displayMetrics.density
        )
    }

    private fun iconSizePx(): Int {
        val cols = prefs.getInt(KEY_COLUMNS, 4).coerceIn(4, 5)
        val wanted = pt(60f) * prefs.getInt(KEY_ICON_SIZE, 60).coerceIn(44, 70) / 60
        return wanted.coerceAtMost(pt(360f / cols) - pt(10f))
    }

    // ---- iOS-point metrics: one reference screen (390 x 844 pt) scaled to the real display.
    private var unit = 1f
    private var insetTop = 0
    private var insetBottom = 0

    private fun pt(v: Float): Int = (v * unit + 0.5f).toInt()
    private fun pt(v: Int): Int = pt(v.toFloat())
    private fun TextView.px(sizePt: Float) { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, sizePt * unit) }

    private fun screenSize(): Pair<Int, Int> {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.currentWindowMetrics.bounds
            return Pair(b.width(), b.height())
        }
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    /** Pixels per iOS point. The smaller axis wins, so the whole layout always fits. */
    private fun computeUnit(): Float {
        val (w, h) = screenSize()
        return minOf(w / 390f, h / 844f).coerceAtLeast(0.5f)
    }

    private fun safeTop() = if (insetTop > 0) insetTop else statusBarHeight()
    private fun safeBottom() = if (insetBottom > 0) insetBottom else navBarHeight()

    @Suppress("DEPRECATION")
    private fun onInsets(insets: android.view.WindowInsets, rebuild: Boolean) {
        // System bars only: the keyboard must never count, or opening it would rebuild the screen.
        val t: Int
        val b: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
            )
            t = bars.top
            b = bars.bottom
        } else {
            t = maxOf(insets.stableInsetTop, insets.displayCutout?.safeInsetTop ?: 0)
            b = insets.stableInsetBottom
        }
        if (t != insetTop || b != insetBottom) {
            insetTop = t
            insetBottom = b
            if (rebuild && !drawerOpen && !editMode && !dragging && overlay == null) refresh()
        }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else pt(28)
    }

    private fun navBarHeight(): Int = try {
        val modeId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
        val mode = if (modeId > 0) resources.getInteger(modeId) else 0
        if (mode == 2) pt(14) else {
            val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (id > 0) resources.getDimensionPixelSize(id) else pt(24)
        }
    } catch (_: Exception) { pt(24) }

    private fun hideKeyboard(v: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    // ------------------------------------------------------------------ home screen

    private fun showHome() {
        quietUntil = android.os.SystemClock.uptimeMillis() + 2500
        if (editMode) customizeOpen = false
        stopJiggle()
        dismissOverlayQuiet()
        drawerOpen = false
        iconStyle = prefs.getInt(KEY_ICON_STYLE, 0).let { if (qualityLevel() >= 2 && it == 1) 0 else it }
        unit = computeUnit()
        root = FrameLayout(this)
        addWallpaperBackground(root)
        root.setOnApplyWindowInsetsListener { _, insets -> onInsets(insets, true); insets }

        // Everything below is laid out in iOS points (reference screen 390 x 844) and scaled by [unit],
        // so every phone, size and density gets the same proportions and the same grid positions.
        val (screenW, screenH) = screenSize()
        val topInset = safeTop()
        val bottomInset = safeBottom()
        val cols = prefs.getInt(KEY_COLUMNS, 4).coerceIn(4, 5)
        val cellW = pt(360f / cols)
        val gridW = cellW * cols
        val sidePad = (screenW - gridW) / 2
        val iconPx = iconSizePx()
        val rowPitch = pt(97f)
        homeGridW = gridW
        val dockH = pt(94f)
        val dockBottom = maxOf(bottomInset, pt(21f))
        val dotsH = pt(18f)
        val pillH = pt(32f)
        val gridTop = topInset + pt(24f)
        val bottomStack = dotsH + pillH + pt(12f) + dockH + dockBottom
        val pagerH = screenH - gridTop - bottomStack
        val widgetRows = widgetRows(pagerH - rowPitch)
        val widgetsH = widgetRows.sumOf { it.h + pt(18f) }
        val rowsFull = (pagerH / rowPitch).coerceIn(1, 6)
        val rows0 = ((pagerH - widgetsH) / rowPitch).coerceIn(1, rowsFull)
        val cap0 = cols * rows0
        val capN = cols * rowsFull

        val starts = mutableListOf<Int>()
        val sizes = mutableListOf<Int>()
        var idx = 0
        do {
            val cap = if (starts.isEmpty()) cap0 else capN
            val take = minOf(cap, items.size - idx)
            starts.add(idx); sizes.add(take); idx += take
        } while (idx < items.size)
        if (editMode && sizes.last() > 0) { starts.add(items.size); sizes.add(0) }
        pageStarts = starts.toIntArray()
        pageSizes = sizes.toIntArray()
        pageCount = starts.size + 1
        currentPage = currentPage.coerceIn(0, pageCount - 1)

        val pageDots = PageDots(this).apply { count = pageCount; position = currentPage.toFloat() }
        dots = pageDots
        val ps = PagerScroll(this) { pos -> pageDots.position = pos; currentPage = Math.round(pos) }
        ps.pageWidth = screenW
        pager = ps
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (p in starts.indices) row.addView(buildHomePage(p, cols, rowPitch, widgetsH, widgetRows, cellW, sidePad), LinearLayout.LayoutParams(screenW, -1))
        row.addView(buildLibraryPage(screenW, gridW), LinearLayout.LayoutParams(screenW, -1))
        ps.addView(row, ViewGroup.LayoutParams(-2, -1))
        ps.post { ps.scrollTo(currentPage * screenW, 0) }

        val searchPill = TextView(this).apply {
            text = "Search"
            px(14f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            compoundDrawablePadding = pt(6f)
            val mag = resources.getDrawable(android.R.drawable.ic_menu_search, theme).mutate()
            mag.setTint(Color.WHITE)
            mag.setBounds(0, 0, pt(15f), pt(15f))
            setCompoundDrawables(mag, null, null, null)
            setPadding(pt(24f), 0, pt(26f), 0)
            background = glassSurface(0.20f, pt(16f).toFloat())
            setOnClickListener { showDrawer() }
            setOnLongClickListener { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); openCustomize(); true }
        }

        val dockMargin = pt(8f)
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            // Padding makes the dock icons sit exactly under the home-screen grid columns.
            setPadding((sidePad - dockMargin).coerceAtLeast(0), 0, (sidePad - dockMargin).coerceAtLeast(0), 0)
            background = glassSurface(0.36f, pt(38f).toFloat(), KEY_DOCK_ALPHA)
        }
        dockPackages.mapNotNull { appOf(it) }.forEach { app ->
            dock.addView(appCell(app, true, CTX_DOCK), LinearLayout.LayoutParams(0, -2, 1f))
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dock.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        searchPill.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        content.addView(ps, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = gridTop })
        content.addView(pageDots, LinearLayout.LayoutParams(-1, dotsH))
        content.addView(searchPill, LinearLayout.LayoutParams(-2, pillH).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = pt(12f)
        })
        content.addView(dock, LinearLayout.LayoutParams(-1, dockH).apply { setMargins(dockMargin, 0, dockMargin, dockBottom) })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        if (editMode) addEditBar()
        if (customizeOpen) addCustomizeSheet()
        setContentView(root)
        if (animateNext && !editMode && !customizeOpen) animateIn(content)
        animateNext = true
        maybeAskDefault()
    }

    private fun buildHomePage(page: Int, cols: Int, rowH: Int, widgetsH: Int, shown: List<WRow>, cellW: Int, sidePad: Int): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            setPadding(sidePad, 0, sidePad, 0)
            isLongClickable = true
            setOnLongClickListener {
                if (!editMode) {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    editMode = true
                    showHome()
                }
                true
            }
        }
        if (editMode) container.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DROP -> {
                    (event.localState as? String)?.let { dropOnPage(it, page) }
                    true
                }
                else -> true
            }
        }
        if (page == 0 && shown.isNotEmpty()) {
            val wc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP or Gravity.START; clipChildren = false }
            widgetContainer = wc
            renderHomeWidgets(shown)
            container.addView(wc, LinearLayout.LayoutParams(-1, widgetsH).apply { leftMargin = pt(15f) })
        } else if (page == 0) {
            widgetContainer = null
        }
        val grid = GridLayout(this).apply { columnCount = cols; clipChildren = false }
        val start = pageStarts[page]
        for (i in 0 until pageSizes[page]) {
            val item = items[start + i]
            val cell = if (isFolder(item)) folderCell(item) else appOf(item)?.let { appCell(it, false, CTX_HOME) } ?: View(this)
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = cellW
                height = rowH
                columnSpec = GridLayout.spec(i % cols)
                rowSpec = GridLayout.spec(i / cols)
            })
        }
        container.addView(grid, LinearLayout.LayoutParams(-1, -2))
        return container
    }

    private fun buildLibraryPage(screenW: Int, gridW: Int): View {
        val density = resources.displayMetrics.density
        val side = (screenW - gridW) / 2
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, 0, side, 0)
        }
        page.addView(TextView(this).apply {
            text = "App Library"
            px(15f)
            setTextColor(Color.argb(220, 255, 255, 255))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pt(16), 0, pt(16), 0)
            background = glassSurface(0.22f, pt(22).toFloat())
            setOnClickListener { showDrawer() }
        }, LinearLayout.LayoutParams(-1, pt(44)).apply { bottomMargin = pt(14) })
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val grid = GridLayout(this).apply { columnCount = 2 }
        val gap = pt(14f)
        val tileSize = (gridW - gap) / 2
        val groups = apps.groupBy { categoryName(it) }
        val order = listOf("Social", "Entertainment", "Productivity", "Utilities", "Creativity", "Games", "Travel", "Information & Reading")
        val names = order.filter { it in groups } + groups.keys.filter { it !in order }
        names.forEachIndexed { i, name ->
            val list = groups.getValue(name).sortedBy { it.label.lowercase() }
            val first = if (list.size <= 4) list else list.take(3)
            val rest = if (list.size <= 4) emptyList() else list.drop(3)
            val tile = LibraryTile(
                this,
                first.map { IconDrawable(it.icon, iconStyle, backdrop, density, it.packageName) },
                rest.take(4).map { IconDrawable(it.icon, 0, null, density, it.packageName) },
                glassSurface(0.22f, pt(26).toFloat(), null, false)
            ) { v, slot ->
                if (slot in first.indices) openApp(first[slot], v)
                else showFolderOverlay(name, list.map { it.packageName }, null, v)
            }
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cell.addView(tile, LinearLayout.LayoutParams(tileSize, tileSize))
            cell.addView(TextView(this).apply {
                text = name
                px(12f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 1
                setShadowLayer(3f, 0f, 1f, Color.argb(120, 0, 0, 0))
            }, LinearLayout.LayoutParams(tileSize, pt(26)))
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = tileSize
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                setMargins(0, 0, if (i % 2 == 0) gap else 0, pt(8))
            })
        }
        scroll.addView(grid)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        return page
    }

    // ------------------------------------------------------------------ cells

    private fun appCell(app: LaunchApp, dock: Boolean, ctx: Int = CTX_LIBRARY, folderId: String? = null): View {
        val iconPx = iconSizePx()
        val iconView = View(this).apply {
            background = IconDrawable(app.icon, iconStyle, backdrop, resources.displayMetrics.density, app.packageName)
            contentDescription = app.label
        }
        val showLabel = !dock && prefs.getBoolean(KEY_LABELS, true)
        val editable = editMode && (ctx == CTX_HOME || ctx == CTX_DOCK)
        return buildCell(
            iconView, if (showLabel) app.label else null, iconPx, editable,
            if (ctx == CTX_HOME) app.packageName else null,
            { openApp(app, iconView) },
            { appMenu(app, iconView, ctx, folderId) },
            if (editable) ({ removeFromScreen(app.packageName, ctx) }) else null
        )
    }

    private fun folderCell(raw: String): View {
        val f = parseFolder(raw)
        val density = resources.displayMetrics.density
        val minis = f.pkgs.take(9).mapNotNull { appOf(it) }.map { IconDrawable(it.icon, 0, null, density, it.packageName) }
        val preview = FolderPreview(this, minis, glassSurface(0.22f, 0f, null, true))
        preview.contentDescription = f.name
        return buildCell(
            preview, if (prefs.getBoolean(KEY_LABELS, true)) f.name else null, iconSizePx(), editMode, "F|" + f.id,
            { showFolderOverlay(f.name, f.pkgs, f.id, preview) },
            {
                showMenu(preview, listOf(
                    Act("Rename") { showFolderOverlay(f.name, f.pkgs, f.id, preview) },
                    Act("Edit Home Screen") { editMode = true; showHome() },
                    Act("Delete Folder", true) { dissolveFolder(f.id) }
                ))
            },
            if (editMode) ({ dissolveFolder(f.id) }) else null
        )
    }

    private fun buildCell(
        iconView: View, label: String?, iconPx: Int, editable: Boolean, dragKey: String?,
        onClick: () -> Unit, onMenu: () -> Unit, onRemove: (() -> Unit)?
    ): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            clipChildren = false
            setPadding(0, 0, 0, 0)
        }
        val frame = FrameLayout(this).apply { clipChildren = false }
        frame.addView(iconView, FrameLayout.LayoutParams(-1, -1))
        if (editable && onRemove != null) {
            val badge = TextView(this).apply {
                text = "\u2212"
                px(15f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(240, 112, 112, 120)) }
                setOnClickListener { onRemove() }
            }
            frame.addView(badge, FrameLayout.LayoutParams(pt(22), pt(22), Gravity.TOP or Gravity.START).apply { setMargins(-pt(4), -pt(4), 0, 0) })
        }
        cell.addView(frame, LinearLayout.LayoutParams(iconPx, iconPx))
        if (label != null) {
            cell.addView(TextView(this).apply {
                text = label
                px(11f)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setShadowLayer(3f, 0f, 1f, Color.argb(130, 0, 0, 0))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pt(5) })
        }
        cell.setOnClickListener { if (!editMode) onClick() }
        if (editable && dragKey != null) {
            attachDrag(cell, dragKey)
        } else {
            cell.setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onMenu()
                true
            }
            cell.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(110)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(380).setInterpolator(spring).start()
                }
                false
            }
        }
        if (editable) startJiggle(cell)
        return cell
    }

    private fun attachDrag(cell: View, key: String) {
        var sx = 0f
        var sy = 0f
        cell.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> if (!dragging && hypot(e.rawX - sx, e.rawY - sy) > pt(9)) {
                    dragging = true
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    v.startDragAndDrop(ClipData.newPlainText("item", key), View.DragShadowBuilder(v), key, 0)
                }
            }
            false
        }
        var armed = false
        var lastSide = 0
        val arm = Runnable {
            armed = true
            cell.translationX = 0f
            cell.animate().scaleX(1.16f).scaleY(1.16f).setDuration(180).setInterpolator(spring).start()
            cell.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        fun reset() {
            hoverHandler.removeCallbacks(arm)
            armed = false
            lastSide = 0
            cell.animate().scaleX(1f).scaleY(1f).translationX(0f).setDuration(200).setInterpolator(spring).start()
        }
        val targetIsFolder = isFolder(key)
        cell.setOnDragListener { target, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> {
                    armed = false
                    if (!targetIsFolder) hoverHandler.postDelayed(arm, 650)
                    true
                }
                DragEvent.ACTION_DRAG_LOCATION -> {
                    // Until a deliberate hover, show where the icon will land: this cell slides aside.
                    if (!armed) {
                        val before = event.x < target.width / 2f
                        val side = if (before) 1 else -1
                        if (side != lastSide) {
                            lastSide = side
                            target.animate().translationX(side * pt(10f).toFloat()).setDuration(120).start()
                        }
                    }
                    true
                }
                DragEvent.ACTION_DRAG_EXITED -> { reset(); true }
                DragEvent.ACTION_DROP -> {
                    val from = event.localState as? String
                    val wasArmed = armed
                    val before = event.x < target.width / 2f
                    val centre = event.x > target.width * 0.25f && event.x < target.width * 0.75f
                    reset()
                    if (from != null && from != key) dropOnItem(from, key, wasArmed || (targetIsFolder && centre), before)
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    reset()
                    dragging = false
                    edgeHandler.removeCallbacksAndMessages(null)
                    true
                }
                else -> true
            }
        }
    }

    private fun startJiggle(v: View) {
        if (prefs.getBoolean(KEY_PERFORMANCE, false)) return
        val flip = if (Math.random() < 0.5) 1f else -1f
        val a = ObjectAnimator.ofFloat(v, View.ROTATION, -1.0f * flip, 1.0f * flip).apply {
            duration = 165L + (Math.random() * 45).toLong()
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            startDelay = (Math.random() * 160).toLong()
        }
        a.start()
        jiggles.add(a)
    }

    private fun stopJiggle() {
        jiggles.forEach { it.cancel() }
        jiggles.clear()
    }

    // ------------------------------------------------------------------ edit mode

    private fun addEditBar() {
        val top = safeTop() + pt(6f)
        val plus = TextView(this).apply {
            text = "+"
            px(22f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = glassSurface(0.30f, pt(18).toFloat())
            setOnClickListener {
                showMenu(it, listOf(
                    Act("Customize") { openCustomize() },
                    Act("Add Widget") { pickWidget() },
                    Act("Wallpaper") { showWallpaperPicker() },
                    Act("Set as default home app") { requestDefaultLauncher() },
                    Act("More settings") { showSettings() },
                    Act("Quick Settings Shortcuts") { showQuickPanel() },
                    Act("Root / Shizuku") { showPrivilegeInfo() }
                ))
            }
        }
        val done = TextView(this).apply {
            text = "Done"
            px(14f)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = glassSurface(0.30f, pt(18).toFloat())
            setOnClickListener { editMode = false; showHome() }
        }
        root.addView(plus, FrameLayout.LayoutParams(pt(36), pt(36), Gravity.TOP or Gravity.START).apply {
            topMargin = top; leftMargin = pt(16)
        })
        root.addView(done, FrameLayout.LayoutParams(pt(64), pt(36), Gravity.TOP or Gravity.END).apply {
            topMargin = top; rightMargin = pt(16)
        })
        root.addView(edgeFlipper(true), FrameLayout.LayoutParams(pt(24), -1, Gravity.START))
        root.addView(edgeFlipper(false), FrameLayout.LayoutParams(pt(24), -1, Gravity.END))
    }

    /** Invisible strips at the screen edges: hold an icon on one to flip pages while dragging. */
    private fun edgeFlipper(left: Boolean): View = View(this).apply {
        setOnDragListener { _, e ->
            when (e.action) {
                DragEvent.ACTION_DRAG_ENTERED -> flipEdge(left)
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED, DragEvent.ACTION_DROP ->
                    edgeHandler.removeCallbacksAndMessages(null)
            }
            true
        }
    }

    private fun flipEdge(left: Boolean) {
        edgeHandler.removeCallbacksAndMessages(null)
        edgeHandler.postDelayed({
            val p = pager
            if (p != null) {
                p.goTo((currentPage + if (left) -1 else 1).coerceIn(0, pageCount - 1))
                flipEdge(left)
            }
        }, 650)
    }

    // ------------------------------------------------------------------ overlays

    private fun dismissOverlayQuiet() {
        overlay = null
        folderTitle = null
        folderTitleId = null
    }

    private fun dismissOverlay() {
        val v = overlay ?: return
        val id = folderTitleId
        val name = folderTitle?.text?.toString()?.trim()
        hideKeyboard(v)
        dismissOverlayQuiet()
        root.removeView(v)
        if (id != null && !name.isNullOrBlank()) renameFolder(id, name)
    }

    private fun showMenu(anchor: View?, entries: List<Act>) {
        dismissOverlay()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(70, 0, 0, 0))
            setOnClickListener { dismissOverlay() }
        }
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassSurface(0.34f, pt(18).toFloat())
            setPadding(0, pt(4), 0, pt(4))
            isClickable = true
        }
        entries.forEachIndexed { i, act ->
            menu.addView(TextView(this).apply {
                text = act.label
                px(16f)
                setTextColor(if (act.destructive) Color.rgb(255, 105, 97) else Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pt(18), 0, pt(18), 0)
                setOnClickListener { dismissOverlay(); act.run() }
            }, LinearLayout.LayoutParams(-1, pt(46)))
            if (i < entries.lastIndex) {
                menu.addView(View(this).apply { setBackgroundColor(Color.argb(40, 255, 255, 255)) }, LinearLayout.LayoutParams(-1, 1))
            }
        }
        val w = pt(236)
        val lp = FrameLayout.LayoutParams(w, -2)
        val dm = resources.displayMetrics
        if (anchor != null) {
            val loc = IntArray(2)
            anchor.getLocationInWindow(loc)
            val estH = entries.size * pt(46) + pt(8)
            val x = (loc[0] + anchor.width / 2 - w / 2).coerceIn(pt(12), dm.widthPixels - w - pt(12))
            var y = loc[1] + anchor.height + pt(8)
            if (y + estH > dm.heightPixels - pt(24)) y = loc[1] - estH - pt(8)
            lp.leftMargin = x
            lp.topMargin = y.coerceAtLeast(pt(24))
        } else {
            lp.gravity = Gravity.CENTER
        }
        scrim.addView(menu, lp)
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        overlay = scrim
        menu.alpha = 0f
        menu.scaleX = 0.9f
        menu.scaleY = 0.9f
        menu.pivotY = 0f
        menu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(360).setInterpolator(spring).start()
    }

    private fun showFolderOverlay(title: String, pkgs: List<String>, folderId: String?, anchor: View? = null) {
        dismissOverlay()
        val screenW = resources.displayMetrics.widthPixels
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(100, 0, 0, 0))
            setOnClickListener { dismissOverlay() }
        }
        val panelW = minOf(screenW - pt(44), pt(340))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassSurface(0.30f, pt(36).toFloat())
            setPadding(pt(16), pt(14), pt(16), pt(18))
            isClickable = true
            isFocusableInTouchMode = true
        }
        val titleView = EditText(this).apply {
            setText(title)
            px(22f)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = null
            setSingleLine(true)
            isEnabled = folderId != null
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { v, _, _ -> v.clearFocus(); hideKeyboard(v); true }
        }
        panel.addView(titleView, LinearLayout.LayoutParams(-1, pt(48)))
        val cellW = (panelW - pt(32)) / 3
        val list = pkgs.mapNotNull { appOf(it) }
        val grid = GridLayout(this).apply { columnCount = 3 }
        list.forEach { app ->
            grid.addView(appCell(app, false, if (folderId != null) CTX_FOLDER else CTX_LIBRARY, folderId),
                GridLayout.LayoutParams().apply { width = cellW; height = pt(100) })
        }
        val gridH = minOf(((list.size + 2) / 3) * pt(100), pt(360))
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, gridH))
        scrim.addView(panel, FrameLayout.LayoutParams(panelW, -2, Gravity.CENTER))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        overlay = scrim
        folderTitle = if (folderId != null) titleView else null
        folderTitleId = folderId
        panel.requestFocus()
        panel.alpha = 0f
        panel.scaleX = if (anchor != null) 0.3f else 0.85f
        panel.scaleY = panel.scaleX
        panel.post {
            if (anchor != null) {
                val al = IntArray(2)
                val pl = IntArray(2)
                anchor.getLocationInWindow(al)
                panel.getLocationInWindow(pl)
                panel.pivotX = (al[0] + anchor.width / 2 - pl[0]).toFloat()
                panel.pivotY = (al[1] + anchor.height / 2 - pl[1]).toFloat()
            }
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(460).setInterpolator(spring).start()
        }
    }

    private fun appMenu(app: LaunchApp, anchor: View, ctx: Int, folderId: String?) {
        val list = mutableListOf<Act>()
        if (ctx == CTX_HOME || ctx == CTX_DOCK) list += Act("Edit Home Screen") { editMode = true; showHome() }
        if (ctx == CTX_LIBRARY && !isOnHome(app.packageName)) list += Act("Add to Home Screen") { addToHome(app.packageName) }
        if (ctx == CTX_FOLDER && folderId != null) list += Act("Remove from Folder") { removeFromFolder(folderId, app.packageName) }
        if (ctx == CTX_DOCK) list += Act("Remove from Dock") {
            dockPackages.remove(app.packageName); items.add(app.packageName); saveDock(); saveItems(); refresh()
        }
        if (ctx == CTX_HOME && dockPackages.size < 4) list += Act("Add to Dock") {
            items.remove(app.packageName); dockPackages.add(app.packageName); saveDock(); saveItems(); refresh()
        }
        list += Act("App Info") { openAppInfo(app.packageName) }
        if (ctx == CTX_HOME) list += Act("Remove from Home Screen", true) { removeFromScreen(app.packageName, CTX_HOME) }
        list += Act("Uninstall", true) {
            try { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))) } catch (_: Exception) { }
        }
        showMenu(anchor, list)
    }

    private fun openAppInfo(pkg: String) {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        } catch (_: Exception) { }
    }

    private fun openApp(app: LaunchApp, from: View?) {
        val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "Cannot launch ${app.label}", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val options = if (from != null && !prefs.getBoolean(KEY_PERFORMANCE, false))
                ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height).toBundle() else null
            drawerOpen = false
            startActivity(launchIntent, options)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------------ search

    private fun showDrawer() {
        stopJiggle()
        dismissOverlayQuiet()
        drawerOpen = true
        editMode = false
        customizeOpen = false
        quietUntil = android.os.SystemClock.uptimeMillis() + 2500
        unit = computeUnit()
        root = FrameLayout(this)
        addWallpaperBackground(root)
        root.setOnApplyWindowInsetsListener { _, insets -> onInsets(insets, false); insets }
        root.addView(View(this).apply { setBackgroundColor(Color.argb(150, 5, 8, 22)) }, FrameLayout.LayoutParams(-1, -1))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pt(16f), safeTop() + pt(14f), pt(16f), safeBottom() + pt(8f))
        }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val search = EditText(this).apply {
            hint = "Search"
            setHintTextColor(Color.argb(170, 255, 255, 255))
            setTextColor(Color.WHITE)
            px(16f)
            setSingleLine(true)
            setPadding(pt(18), 0, pt(18), 0)
            background = glassSurface(0.26f, pt(22).toFloat())
        }
        topRow.addView(search, LinearLayout.LayoutParams(0, pt(44), 1f))
        topRow.addView(TextView(this).apply {
            text = "Cancel"
            px(15f)
            setTextColor(Color.WHITE)
            setPadding(pt(14), pt(10), pt(4), pt(10))
            setOnClickListener { hideKeyboard(search); showHome() }
        }, LinearLayout.LayoutParams(-2, -2))
        content.addView(topRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pt(14) })
        val grid = GridLayout(this).apply { columnCount = 4 }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        scroll.addView(grid)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val cellW = (resources.displayMetrics.widthPixels - pt(32)) / 4
        fun fill(q: String) {
            grid.removeAllViews()
            apps.filter { it.label.contains(q, ignoreCase = true) }.forEach { app ->
                grid.addView(appCell(app, false, CTX_LIBRARY), GridLayout.LayoutParams().apply { width = cellW; height = pt(100) })
            }
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { fill(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        fill("")
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        animateIn(content)
        search.post {
            search.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(search, 0)
        }
    }

    // ------------------------------------------------------------------ settings

    private fun showSettings() {
        val options = arrayOf(
            "GLASS · Liquid Glass (Clear ↔ Tinted)", "GLASS · Material preset", "GLASS · Tint colour",
            "GLASS · Transparency", "GLASS · Reflections & lens rim", "GLASS · Edge highlights",
            "GLASS · Dock transparency", "WALLPAPER · Blur strength", "WALLPAPER · Dim overlay",
            "WALLPAPER · Choose image", "HOME · Grid columns", "HOME · Icon style",
            "HOME · Icon size", "HOME · Icon labels", "MOTION · Animations",
            "PERFORMANCE · Performance mode", "ADVANCED · Root / Shizuku", "Reset all appearance settings"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("LiquidOS · Customization")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showSlider("Liquid Glass  (0 = Clear, 100 = Tinted)", KEY_LIQUID, 0, 100, 45, "", true)
                    1 -> chooseSetting("Glass material", arrayOf("Liquid Glass", "Soft Frost", "Clear Glass", "Classic"), KEY_MATERIAL, 0, intArrayOf(0, 1, 2, 3))
                    2 -> chooseSetting("Glass tint", arrayOf("Ice blue", "Silver", "Violet", "Rose", "Mint", "Warm white"), KEY_TINT, 0, intArrayOf(0, 1, 2, 3, 4, 5))
                    3 -> showSlider("Glass transparency", KEY_GLASS_ALPHA, 5, 60, 26, "%", true)
                    4 -> toggleSetting("Reflections & lens rim", KEY_REFLECTIONS, true)
                    5 -> toggleSetting("Edge highlights", KEY_EDGES, true)
                    6 -> showSlider("Dock transparency", KEY_DOCK_ALPHA, 5, 60, 36, "%", true)
                    7 -> showSlider("Wallpaper blur", KEY_WALLPAPER_BLUR, 0, 24, 6, "", true)
                    8 -> showSlider("Wallpaper dim", KEY_WALLPAPER_DIM, 0, 60, 14, "%", true)
                    9 -> showWallpaperPicker()
                    10 -> chooseSetting("Grid columns", arrayOf("4 columns", "5 columns"), KEY_COLUMNS, 4, intArrayOf(4, 5))
                    11 -> chooseSetting("Icon style", arrayOf("Default", "Clear glass", "Dark"), KEY_ICON_STYLE, 0, intArrayOf(0, 1, 2))
                    12 -> showSlider("Icon size", KEY_ICON_SIZE, 44, 70, 60, " dp", true)
                    13 -> toggleSetting("Icon labels", KEY_LABELS, true)
                    14 -> toggleSetting("Animations", KEY_MOTION, true)
                    15 -> toggleSetting("Performance mode", KEY_PERFORMANCE, false)
                    16 -> showPrivilegeInfo()
                    17 -> {
                        prefs.edit().remove(KEY_LIQUID).remove(KEY_MATERIAL).remove(KEY_GLASS_ALPHA).remove(KEY_TINT)
                            .remove(KEY_REFLECTIONS).remove(KEY_EDGES).remove(KEY_ICON_SIZE).remove(KEY_LABELS)
                            .remove(KEY_WALLPAPER_BLUR).remove(KEY_PERFORMANCE).remove(KEY_MOTION).remove(KEY_DOCK_ALPHA)
                            .remove(KEY_WALLPAPER_DIM).remove(KEY_COLUMNS).remove(KEY_ICON_STYLE).apply()
                        showHome()
                    }
                }
            }.setNegativeButton("Close", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) ?: -1
        if (requestCode == wallpaperRequest && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    getPreferences(MODE_PRIVATE).edit().putString(KEY_CUSTOM_WALLPAPER, uri.toString())
                        .putInt(KEY_WALLPAPER, -2).apply()
                    showHome()
                } catch (_: Exception) {
                    Toast.makeText(this, "Could not use that image", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        val wid = if (id != -1) id else pendingWidgetId
        when (requestCode) {
            bindWidgetRequest -> {
                if (resultCode == RESULT_OK && wid != -1) {
                    val info = widgetManager.getAppWidgetInfo(wid)
                    if (info != null) finishWidgetSetup(wid, info) else widgetHost.deleteAppWidgetId(wid)
                } else if (wid != -1) {
                    widgetHost.deleteAppWidgetId(wid)
                }
            }
            configureWidgetRequest -> {
                if (resultCode == RESULT_OK && wid != -1) {
                    saveWidget(wid)
                    showHome()
                } else if (wid != -1) {
                    widgetHost.deleteAppWidgetId(wid)
                }
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    private fun actionChip(label: String, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 12f
        letterSpacing = 0.02f
        setTextColor(Color.WHITE)
        background = glassSurface(0.24f, dp(18).toFloat())
        setOnClickListener { action() }
    }

    private fun appLabelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    /** Own widget picker: the system picker (ACTION_APPWIDGET_PICK) is missing on many Xiaomi/HyperOS builds. */
    private fun pickWidget() {
        val pm = packageManager
        val providers = try {
            widgetManager.installedProviders.filter {
                (it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) == 0
            }
        } catch (_: Exception) { emptyList() }
        if (providers.isEmpty()) {
            Toast.makeText(this, "No widgets are available on this device", Toast.LENGTH_SHORT).show()
            return
        }
        val d = resources.displayMetrics.density
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4)) }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Add Widget")
            .setView(ScrollView(this).apply { addView(list) })
            .setNegativeButton("Cancel", null)
            .create()
        providers.sortedWith(compareBy({ appLabelOf(it.provider.packageName).lowercase() }, { it.loadLabel(pm).toString().lowercase() }))
            .forEach { info ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    isClickable = true
                    setOnClickListener { dialog.dismiss(); startBind(info) }
                }
                val preview = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    try { setImageDrawable(info.loadPreviewImage(this@MainActivity, 0) ?: info.loadIcon(this@MainActivity, 0)) } catch (_: Exception) { }
                }
                row.addView(preview, LinearLayout.LayoutParams(dp(72), dp(56)))
                val cellsW = ((info.minWidth / d + 30f) / 70f).toInt().coerceAtLeast(1)
                val cellsH = ((info.minHeight / d + 30f) / 70f).toInt().coerceAtLeast(1)
                val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(TextView(this).apply { text = info.loadLabel(pm); textSize = 15f; setSingleLine(true) })
                texts.addView(TextView(this).apply {
                    text = "${appLabelOf(info.provider.packageName)} · ${cellsW}×${cellsH}"
                    textSize = 12f
                    alpha = 0.65f
                    setSingleLine(true)
                })
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
                list.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        dialog.show()
    }

    private fun startBind(info: AppWidgetProviderInfo) {
        val id = widgetHost.allocateAppWidgetId()
        pendingWidgetId = id
        if (widgetManager.bindAppWidgetIdIfAllowed(id, info.provider)) {
            finishWidgetSetup(id, info)
        } else {
            val bind = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            }
            try { startActivityForResult(bind, bindWidgetRequest) }
            catch (_: Exception) {
                widgetHost.deleteAppWidgetId(id)
                pendingWidgetId = -1
                Toast.makeText(this, "This device blocked adding that widget", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun finishWidgetSetup(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure != null) {
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, configureWidgetRequest, null)
            } catch (_: Exception) {
                saveWidget(id)
                showHome()
            }
        } else {
            saveWidget(id)
            showHome()
        }
    }

    // ---- widgets: iOS sizes. Small 2x2 (155 pt), Medium 4x2 (330 x 155 pt), Large 4x4 (330 x 345 pt).
    // Odd Android shapes (1x2, 3x2 ...) are snapped to the nearest of these instead of being stretched.

    private fun widgetInnerW() = homeGridW - pt(30f)

    private fun widgetDims(size: Int): Pair<Int, Int> {
        val inner = widgetInnerW()
        val small = (inner - pt(20f)) / 2
        return when (size) {
            0 -> Pair(small, small)
            1 -> Pair(inner, small)
            else -> Pair(inner, pt(345f))
        }
    }

    private fun savedWidgetSize(id: Int): Int? = prefs.getString(KEY_WIDGET_SIZES, "").orEmpty().split(",")
        .mapNotNull { e -> val p = e.split(":"); if (p.size == 2 && p[0].toIntOrNull() == id) p[1].toIntOrNull() else null }
        .firstOrNull()

    private fun setWidgetSize(id: Int, size: Int) {
        val rest = prefs.getString(KEY_WIDGET_SIZES, "").orEmpty().split(",").filter { it.isNotBlank() && !it.startsWith("$id:") }
        prefs.edit().putString(KEY_WIDGET_SIZES, (rest + "$id:$size").joinToString(",")).apply()
        refresh()
    }

    /** Default size from the widget's own minimum size (in launcher cells). */
    private fun defaultWidgetSize(info: AppWidgetProviderInfo): Int {
        val d = resources.displayMetrics.density
        val cw = ((info.minWidth / d + 30f) / 70f).toInt().coerceAtLeast(1)
        val ch = ((info.minHeight / d + 30f) / 70f).toInt().coerceAtLeast(1)
        return when {
            ch >= 3 -> 2
            cw >= 3 -> 1
            else -> 0
        }
    }

    private fun widgetRows(maxH: Int): List<WRow> {
        val all = mutableListOf<WItem>()
        val clock = prefs.getInt(KEY_CLOCK_WIDGET, 2)
        if (clock > 0) all.add(WItem(-1, clock - 1))
        for (id in widgetIds) {
            val info = widgetManager.getAppWidgetInfo(id) ?: continue
            all.add(WItem(id, savedWidgetSize(id) ?: defaultWidgetSize(info)))
        }
        val gap = pt(18f)
        val rows = mutableListOf<WRow>()
        var total = 0
        var i = 0
        while (i < all.size) {
            val first = all[i]
            val pair = first.size == 0 && i + 1 < all.size && all[i + 1].size == 0
            val row = if (pair) WRow(listOf(first, all[i + 1]), widgetDims(0).second) else WRow(listOf(first), widgetDims(first.size).second)
            if (total + row.h + gap > maxH) break
            rows.add(row)
            total += row.h + gap
            i += if (pair) 2 else 1
        }
        return rows
    }

    private fun roundOutline(v: View) {
        val radius = pt(22f).toFloat()
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        v.clipToOutline = true
    }

    /** Built-in clock and date card, shown by default at the top of the first page. */
    private fun clockCard(size: Int): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(pt(20f), pt(8f), pt(20f), pt(8f))
            background = glassSurface(0.16f, pt(22f).toFloat())
        }
        card.addView(android.widget.TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            setTextColor(Color.WHITE)
            px(if (size == 0) 46f else 66f)
            includeFontPadding = false
            typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
        })
        card.addView(android.widget.TextClock(this).apply {
            format12Hour = "EEEE, MMM d"
            format24Hour = "EEEE, MMM d"
            setTextColor(Color.argb(215, 255, 255, 255))
            px(if (size == 0) 13f else 16f)
            includeFontPadding = false
        })
        roundOutline(card)
        card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        card.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showMenu(it, listOf(
                Act(if (size == 0) "Small  ✓" else "Small") { prefs.edit().putInt(KEY_CLOCK_WIDGET, 1).apply(); refresh() },
                Act(if (size == 1) "Medium  ✓" else "Medium") { prefs.edit().putInt(KEY_CLOCK_WIDGET, 2).apply(); refresh() },
                Act("Hide clock", true) { prefs.edit().putInt(KEY_CLOCK_WIDGET, 0).apply(); refresh() }
            ))
            true
        }
        return card
    }

    private fun saveWidget(id: Int) {
        if (id !in widgetIds) {
            if (widgetIds.size >= 6) widgetHost.deleteAppWidgetId(widgetIds.removeAt(0))
            widgetIds.add(id)
        }
        getPreferences(MODE_PRIVATE).edit().putString(KEY_WIDGETS, widgetIds.joinToString(",")).apply()
    }

    private fun removeWidget(id: Int, deleteId: Boolean = true) {
        widgetIds.remove(id)
        if (deleteId) widgetHost.deleteAppWidgetId(id)
        getPreferences(MODE_PRIVATE).edit().putString(KEY_WIDGETS, widgetIds.joinToString(",")).apply()
        showHome()
    }

    private fun renderHomeWidgets(rows: List<WRow>) {
        val container = widgetContainer ?: return
        container.removeAllViews()
        val gap = pt(18f)
        val d = resources.displayMetrics.density
        rows.forEach { row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
            row.items.forEachIndexed { index, item ->
                val (w, h) = widgetDims(item.size)
                val view: View = if (item.id == -1) {
                    clockCard(item.size)
                } else {
                    val info = widgetManager.getAppWidgetInfo(item.id)
                    try {
                        val hostView: AppWidgetHostView = widgetHost.createView(this, item.id, info)
                        val wDp = (w / d).toInt()
                        val hDp = (h / d).toInt()
                        hostView.updateAppWidgetSize(Bundle(), wDp, hDp, wDp, hDp)
                        hostView.setPadding(0, 0, 0, 0)
                        hostView.background = glassSurface(0.16f, pt(22f).toFloat())
                        roundOutline(hostView)
                        hostView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        hostView.setOnLongClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            fun label(n: String, sz: Int) = if (item.size == sz) "$n  ✓" else n
                            showMenu(it, listOf(
                                Act(label("Small", 0)) { setWidgetSize(item.id, 0) },
                                Act(label("Medium", 1)) { setWidgetSize(item.id, 1) },
                                Act(label("Large", 2)) { setWidgetSize(item.id, 2) },
                                Act("Remove widget", true) { removeWidget(item.id) }
                            ))
                            true
                        }
                        hostView
                    } catch (_: Exception) {
                        actionChip("Widget unavailable · tap to remove") { removeWidget(item.id) }
                    }
                }
                line.addView(view, LinearLayout.LayoutParams(w, h).apply { if (index > 0) leftMargin = pt(20f) })
            }
            container.addView(line, LinearLayout.LayoutParams(-2, row.h).apply { bottomMargin = gap })
        }
    }

    private fun showWallpaperPicker() {
        val names = arrayOf("Aurora", "Ocean", "Violet glass", "Sunset", "Midnight", "Emerald", "Rose", "Choose photo…", "Use system wallpaper")
        android.app.AlertDialog.Builder(this)
            .setTitle("Choose wallpaper")
            .setItems(names) { _, which ->
                if (which == 7) {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    }
                    try { startActivityForResult(pick, wallpaperRequest) } catch (_: Exception) {
                        Toast.makeText(this, "Photo picker unavailable", Toast.LENGTH_SHORT).show()
                    }
                } else if (which == names.lastIndex) {
                    getPreferences(MODE_PRIVATE).edit().putInt(KEY_WALLPAPER, -1).remove(KEY_CUSTOM_WALLPAPER).apply()
                    try { startActivity(Intent(Intent.ACTION_SET_WALLPAPER)) } catch (_: Exception) { }
                    showHome()
                } else {
                    getPreferences(MODE_PRIVATE).edit().putInt(KEY_WALLPAPER, which).remove(KEY_CUSTOM_WALLPAPER).apply()
                    showHome()
                }
            }.show()
    }

    private fun showSlider(title: String, key: String, min: Int, max: Int, defaultValue: Int, suffix: String, refresh: Boolean) {
        val prefs = getPreferences(MODE_PRIVATE)
        val initial = prefs.getInt(key, defaultValue).coerceIn(min, max)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(4))
        }
        val valueLabel = TextView(this).apply {
            text = "$initial$suffix"
            textSize = 17f
            gravity = Gravity.CENTER
            // Dialogs use the light Material theme, so white text would be invisible here.
            setTextColor(Color.rgb(32, 33, 36))
        }
        val slider = SeekBar(this).apply {
            this.max = max - min
            progress = initial - min
        }
        slider.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                valueLabel.text = "${progress + min}$suffix"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        layout.addView(valueLabel)
        layout.addView(slider)
        android.app.AlertDialog.Builder(this).setTitle(title).setView(layout)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Default") { _, _ -> prefs.edit().putInt(key, defaultValue).apply(); if (refresh) showHome() }
            .setPositiveButton("Apply") { _, _ -> prefs.edit().putInt(key, slider.progress + min).apply(); if (refresh) showHome() }
            .show()
    }

    private fun showQuickPanel() {
        val labels = arrayOf("Wi-Fi & network", "Bluetooth", "Display & brightness", "Sound & vibration", "Battery", "Installed apps", "System settings", "Root / Shizuku access")
        val intents = arrayOf(
            android.provider.Settings.ACTION_WIFI_SETTINGS,
            android.provider.Settings.ACTION_BLUETOOTH_SETTINGS,
            android.provider.Settings.ACTION_DISPLAY_SETTINGS,
            android.provider.Settings.ACTION_SOUND_SETTINGS,
            android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS,
            android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS
        )
        android.app.AlertDialog.Builder(this).setTitle("LiquidOS · Quick panel")
            .setItems(labels) { _, which ->
                if (which == 7) showPrivilegeInfo()
                else try { startActivity(Intent(intents[which])) }
                catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
            }.show()
    }

    private fun chooseSetting(title: String, labels: Array<String>, key: String, selectedDefault: Int, values: IntArray) {
        val selected = getPreferences(MODE_PRIVATE).getInt(key, selectedDefault)
        android.app.AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels, values.indexOf(selected).let { if (it < 0) selectedDefault else it }) { dialog, which ->
                getPreferences(MODE_PRIVATE).edit().putInt(key, values[which]).apply()
                dialog.dismiss(); showHome()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun toggleSetting(title: String, key: String, defaultValue: Boolean) {
        val prefs = getPreferences(MODE_PRIVATE)
        val enabled = !prefs.getBoolean(key, defaultValue)
        prefs.edit().putBoolean(key, enabled).apply()
        Toast.makeText(this, "$title ${if (enabled) "enabled" else "disabled"}", Toast.LENGTH_SHORT).show()
        showHome()
    }

    private fun showPrivilegeInfo() {
        val shizukuState = try {
            when {
                !Shizuku.pingBinder() -> "Not running / binder unavailable"
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Running · permission not granted"
                Shizuku.getUid() == 0 -> "Authorized · ROOT identity"
                Shizuku.getUid() == 2000 -> "Authorized · ADB shell identity"
                else -> "Authorized · UID ${Shizuku.getUid()}"
            }
        } catch (_: Exception) { "Unavailable · install/start Shizuku" }

        val message = "SHIZUKU / SUI\n$shizukuState\n\nROOT\nRoot access is checked separately. Tap Test root to trigger your installed root manager's own approval prompt. LiquidOS only runs the harmless identity check (id); it does not execute arbitrary commands.\n\nPermission is optional. The launcher, widgets, wallpaper and glass customization work without elevated access. Granting Shizuku does not automatically grant root: ADB shell and root have different privileges."
        val builder = android.app.AlertDialog.Builder(this)
            .setTitle("Advanced access")
            .setMessage(message)
            .setPositiveButton("Request Shizuku") { _, _ -> requestShizukuPermission() }
            .setNegativeButton("Test root") { _, _ -> testRootAccess() }
            .setNeutralButton("Open Shizuku") { _, _ -> openShizuku() }
        builder.show()
    }

    private fun requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "Start Shizuku or Sui first", Toast.LENGTH_LONG).show()
                openShizuku()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku permission is already granted", Toast.LENGTH_SHORT).show()
                showPrivilegeInfo()
                return
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Shizuku permission")
                    .setMessage("LiquidOS needs your approval before it can use Shizuku-backed features. You can deny this and continue using the normal launcher.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Request") { _, _ -> Shizuku.requestPermission(shizukuPermissionRequest) }
                    .show()
            } else {
                Shizuku.requestPermission(shizukuPermissionRequest)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Shizuku unavailable: ${e.message ?: "start the service first"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openShizuku() {
        try {
            val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (launch != null) startActivity(launch)
            else Toast.makeText(this, "Shizuku app is not installed", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open Shizuku", Toast.LENGTH_SHORT).show()
        }
    }

    private fun testRootAccess() {
        Toast.makeText(this, "Checking root… approve only if your root manager asks", Toast.LENGTH_LONG).show()
        Thread {
            val result = try {
                val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                val finished = process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    "Root check timed out. No system changes were made."
                } else {
                    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
                    val exit = process.exitValue()
                    if (exit == 0 && output.contains("uid=0")) "Root available: $output"
                    else "Root not granted: ${output.ifBlank { "su returned exit code $exit" }}"
                }
            } catch (e: Exception) {
                "Root unavailable: ${e.message ?: "su not found or denied"}"
            }
            runOnUiThread {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Root access test")
                    .setMessage(result + "\n\nThis test only checks the effective identity; it does not change system settings.")
                    .setPositiveButton("OK", null).show()
            }
        }.start()
    }

    private fun decodeWallpaper(): Drawable {
        val prefs = getPreferences(MODE_PRIVATE)
        val customUri = prefs.getString(KEY_CUSTOM_WALLPAPER, null)
        if (customUri != null) {
            try {
                val uri = Uri.parse(customUri)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri).use { stream -> BitmapFactory.decodeStream(stream, null, bounds) }
                val targetW = resources.displayMetrics.widthPixels.coerceAtLeast(1)
                val targetH = resources.displayMetrics.heightPixels.coerceAtLeast(1)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1); inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
                contentResolver.openInputStream(uri).use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream, null, options)
                    if (bitmap != null) return BitmapDrawable(resources, bitmap).apply { setFilterBitmap(true) }
                }
            } catch (_: Exception) { }
        }
        val preset = prefs.getInt(KEY_WALLPAPER, -1)
        if (preset >= 0) {
            val palettes = arrayOf(
                intArrayOf(Color.rgb(9, 27, 67), Color.rgb(25, 115, 130), Color.rgb(109, 76, 160)),
                intArrayOf(Color.rgb(2, 35, 75), Color.rgb(0, 125, 160), Color.rgb(4, 12, 35)),
                intArrayOf(Color.rgb(45, 20, 89), Color.rgb(119, 67, 160), Color.rgb(13, 20, 56)),
                intArrayOf(Color.rgb(255, 130, 91), Color.rgb(135, 65, 130), Color.rgb(28, 27, 73)),
                intArrayOf(Color.rgb(30, 42, 75), Color.rgb(11, 17, 40), Color.rgb(2, 5, 18)),
                intArrayOf(Color.rgb(7, 72, 66), Color.rgb(30, 130, 112), Color.rgb(8, 24, 43)),
                intArrayOf(Color.rgb(117, 42, 91), Color.rgb(194, 91, 125), Color.rgb(35, 25, 67))
            )
            val colors = palettes[preset.coerceIn(0, palettes.lastIndex)]
            return android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, colors
            ).apply { gradientType = android.graphics.drawable.GradientDrawable.LINEAR_GRADIENT }
        }
        return try {
            WallpaperManager.getInstance(this).drawable ?: fallbackWallpaper()
        } catch (_: Exception) { fallbackWallpaper() }
    }

    private fun fallbackWallpaper(): Drawable = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(49, 69, 112), Color.rgb(9, 13, 30))
    )

    private fun animateIn(view: View) {
        val prefs = getPreferences(MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MOTION, true) || prefs.getBoolean(KEY_PERFORMANCE, false)) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            return
        }
        view.alpha = 0f
        view.scaleX = 0.965f
        view.scaleY = 0.965f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(420L).setInterpolator(spring).start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val CTX_HOME = 0
        private const val CTX_DOCK = 1
        private const val CTX_FOLDER = 2
        private const val CTX_LIBRARY = 3
        private const val KEY_LIQUID = "liquid_intensity"
        private const val KEY_ICON_STYLE = "icon_style"
        private const val KEY_HOME_ITEMS = "home_items"
        private const val KEY_HIDDEN = "hidden_packages"
        private const val KEY_HOME_ORDER = "home_order"
        private const val KEY_DOCK = "dock_packages"
        private const val KEY_WIDGETS = "home_widget_ids"
        private const val KEY_WALLPAPER = "wallpaper_preset"
        private const val KEY_CUSTOM_WALLPAPER = "custom_wallpaper_uri"
        private const val KEY_MATERIAL = "glass_material"
        private const val KEY_GLASS_ALPHA = "glass_alpha"
        private const val KEY_TINT = "glass_tint"
        private const val KEY_REFLECTIONS = "glass_reflections"
        private const val KEY_EDGES = "glass_edges"
        private const val KEY_ICON_SIZE = "icon_size"
        private const val KEY_LABELS = "icon_labels"
        private const val KEY_WALLPAPER_BLUR = "wallpaper_blur"
        private const val KEY_PERFORMANCE = "performance_mode"
        private const val KEY_MOTION = "motion_effects"
        private const val KEY_DOCK_ALPHA = "dock_alpha"
        private const val KEY_WALLPAPER_DIM = "wallpaper_dim"
        private const val KEY_COLUMNS = "home_columns"
        private const val KEY_MAX_FPS = "max_refresh_rate"
        private const val KEY_QUALITY = "quality_mode"
        private const val KEY_AUTO_LEVEL = "auto_quality_level"
        private const val KEY_CLOCK_WIDGET = "builtin_clock"
        private const val KEY_WIDGET_SIZES = "widget_sizes"
        private const val KEY_ASKED_DEFAULT = "asked_default_home"
        private const val HOST_ID = 0x4C51
        private const val wallpaperRequest = 4104
    }
}
