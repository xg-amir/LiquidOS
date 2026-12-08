package com.liquidos.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.app.WallpaperManager
import android.content.Intent
import android.content.ClipData
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.graphics.BitmapFactory
import android.widget.SeekBar
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private var glassIcons = true
    private var drawerOpen = false
    private var startY = 0f
    private val apps = mutableListOf<LaunchApp>()
    private val dockPackages = linkedSetOf<String>()
    private val homeOrder = mutableListOf<String>()
    private lateinit var widgetHost: AppWidgetHost
    private lateinit var widgetManager: AppWidgetManager
    private var widgetContainer: LinearLayout? = null
    private val widgetIds = mutableListOf<Int>()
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

    private data class LaunchApp(val label: String, val packageName: String, val icon: Drawable)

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
        glassIcons = getPreferences(MODE_PRIVATE).getBoolean(KEY_GLASS, true)
        widgetManager = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(this, HOST_ID)
        widgetIds.addAll(getPreferences(MODE_PRIVATE).getString(KEY_WIDGETS, "").orEmpty()
            .split(",").mapNotNull { it.toIntOrNull() })
        loadApps()
        showHome()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        if (::widgetHost.isInitialized) try { widgetHost.startListening() } catch (_: Exception) { }
    }

    override fun onStop() {
        if (::widgetHost.isInitialized) try { widgetHost.stopListening() } catch (_: Exception) { }
        super.onStop()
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
        when (requestCode) {
            pickWidgetRequest -> {
                if (resultCode == RESULT_OK && id != -1) {
                    val info = widgetManager.getAppWidgetInfo(id)
                    if (info != null && widgetManager.bindAppWidgetIdIfAllowed(id, info.provider)) {
                        finishWidgetSetup(id, info)
                    } else if (info != null) {
                        val bind = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        }
                        startActivityForResult(bind, bindWidgetRequest)
                    } else if (id != -1) widgetHost.deleteAppWidgetId(id)
                }
            }
            bindWidgetRequest -> {
                if (resultCode == RESULT_OK && id != -1) {
                    widgetManager.getAppWidgetInfo(id)?.let { finishWidgetSetup(id, it) }
                } else if (id != -1) widgetHost.deleteAppWidgetId(id)
            }
            configureWidgetRequest -> {
                if (resultCode == RESULT_OK && id != -1) {
                    widgetManager.getAppWidgetInfo(id)?.let { saveWidget(id); showHome() }
                } else if (id != -1) removeWidget(id, false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) {
            loadApps()
            if (!drawerOpen) showHome()
        }
    }

    private fun loadApps() {
        apps.clear()
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val matches = packageManager.queryIntentActivities(query, PackageManager.MATCH_ALL)
        matches.mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            LaunchApp(
                info.loadLabel(packageManager)?.toString() ?: activityInfo.packageName,
                activityInfo.packageName,
                info.loadIcon(packageManager)
            )
        }.distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .forEach(apps::add)

        // Preserve user-assigned home positions even after the launcher is restarted.
        val savedOrder = getPreferences(MODE_PRIVATE).getString(KEY_HOME_ORDER, "").orEmpty()
            .split("\n").filter { it.isNotBlank() }
        homeOrder.clear()
        homeOrder.addAll(savedOrder.filter { pkg -> apps.any { it.packageName == pkg } })
        apps.forEach { if (it.packageName !in homeOrder) homeOrder.add(it.packageName) }
        getPreferences(MODE_PRIVATE).edit().putString(KEY_HOME_ORDER, homeOrder.joinToString("\n")).apply()

        val prefs = getPreferences(MODE_PRIVATE)
        if (prefs.contains(KEY_DOCK)) {
            dockPackages.clear()
            dockPackages.addAll(prefs.getString(KEY_DOCK, "").orEmpty()
                .split("\n").filter { pkg -> pkg.isNotBlank() && apps.any { it.packageName == pkg } }.take(4))
        } else {
            apps.take(4).forEach { dockPackages.add(it.packageName) }
            prefs.edit().putString(KEY_DOCK, dockPackages.joinToString("\n")).apply()
        }
    }

    private fun addWallpaperBackground(target: FrameLayout) {
        val image = ImageView(this).apply {
            setImageDrawable(currentWallpaper())
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Launcher wallpaper"
        }
        val blur = getPreferences(MODE_PRIVATE).getInt(KEY_WALLPAPER_BLUR, 14)
        val performanceMode = getPreferences(MODE_PRIVATE).getBoolean(KEY_PERFORMANCE, false)
        if (android.os.Build.VERSION.SDK_INT >= 31 && blur > 0 && !performanceMode) {
            // Blur only the wallpaper layer. Keeping icons/widgets outside this ImageView
            // avoids blurring text and interactive controls and lets Android use the GPU.
            image.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            image.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                blur.toFloat().coerceAtMost(24f), blur.toFloat().coerceAtMost(24f),
                android.graphics.Shader.TileMode.CLAMP
            ))
        }
        target.addView(image, FrameLayout.LayoutParams(-1, -1))
    }

    private fun showHome() {
        drawerOpen = false
        root = FrameLayout(this)
        addWallpaperBackground(root)
        root.addView(View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.argb((getPreferences(MODE_PRIVATE).getInt(KEY_WALLPAPER_DIM, 28)).coerceIn(0, 180), 9, 14, 34),
                    Color.argb((getPreferences(MODE_PRIVATE).getInt(KEY_WALLPAPER_DIM, 28) * 2).coerceIn(0, 210), 5, 8, 23))
            )
        }, FrameLayout.LayoutParams(-1, -1))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(19), dp(54), dp(19), dp(23))
        }
        root.addView(page, FrameLayout.LayoutParams(-1, -1))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clock = TextView(this).apply {
            text = java.text.SimpleDateFormat("h:mm", java.util.Locale.getDefault()).format(java.util.Date())
            textSize = getPreferences(MODE_PRIVATE).getInt(KEY_CLOCK_SIZE, 43).toFloat()
            letterSpacing = -0.045f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-light", 0)
            setShadowLayer(10f, 0f, 2f, Color.argb(90, 0, 0, 0))
        }
        header.addView(clock, LinearLayout.LayoutParams(0, -2, 1f))
        val batteryPct = getSystemService(android.os.BatteryManager::class.java)
            ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val batteryChip = TextView(this).apply {
            text = if (batteryPct in 0..100) "▰  $batteryPct%" else "LIQUID"
            textSize = 10f
            letterSpacing = 0.03f
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = glassSurface(0.20f, dp(20).toFloat())
        }
        header.addView(batteryChip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7) })

        val styleSwitch = TextView(this).apply {
            text = if (glassIcons) "GLASS  ◉" else "CLASSIC  ◯"
            textSize = 10f
            letterSpacing = 0.08f
            setTextColor(Color.WHITE)
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = glassSurface(0.27f, dp(24).toFloat())
            setOnClickListener { toggleIconStyle() }
        }
        header.addView(styleSwitch)
        page.addView(header)

        val date = TextView(this).apply {
            text = java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault()).format(java.util.Date())
            textSize = 13f
            setTextColor(Color.argb(230, 255, 255, 255))
            setPadding(0, dp(1), 0, dp(23))
            setShadowLayer(5f, 0f, 1f, Color.BLACK)
        }
        page.addView(date)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(9))
        }
        actions.addView(actionChip("Widgets") { pickWidget() }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(3) })
        actions.addView(actionChip("Wallpapers") { showWallpaperPicker() }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        actions.addView(actionChip("Settings") { showSettings() }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        actions.addView(actionChip("Quick") { showQuickPanel() }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(3) })
        page.addView(actions)

        val widgetsView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        widgetContainer = widgetsView
        renderHomeWidgets()
        val visibleWidgetCount = widgetIds.size.coerceAtMost(2)
        page.addView(widgetsView, LinearLayout.LayoutParams(-1, dp(visibleWidgetCount * 126)))

        // Keep the home grid balanced as widgets take up more vertical space.
        // Sorting is stable, so the same app stays in the same slot between launches.
        val homeColumns = getPreferences(MODE_PRIVATE).getInt(KEY_COLUMNS, 4).coerceIn(4, 5)
        val homeRows = when (visibleWidgetCount) { 0 -> 5; 1 -> 4; else -> 3 }
        val homeGrid = GridLayout(this).apply {
            columnCount = homeColumns
            rowCount = homeRows
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            setPadding(0, dp(2), 0, dp(2))
        }
        val homeApps = homeOrder.take(homeRows * homeColumns).mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
        val homeCellHeight = ((resources.configuration.screenHeightDp - 400 - visibleWidgetCount * 125) / homeRows).coerceIn(58, 96)
        homeApps.forEachIndexed { index, app ->
            val cell = appCell(app, false, reorder = true)
            homeGrid.addView(cell, GridLayout.LayoutParams().apply {
                width = 0
                height = dp(homeCellHeight)
                columnSpec = GridLayout.spec(index % homeColumns, 1f)
                rowSpec = GridLayout.spec(index / homeColumns)
                setMargins(0, 0, 0, dp(3))
            })
        }
        page.addView(homeGrid, LinearLayout.LayoutParams(-1, 0, 1f))

        val pageDots = TextView(this).apply {
            text = "●  ○  ○"
            textSize = 8f
            gravity = Gravity.CENTER
            setTextColor(Color.argb(205, 255, 255, 255))
            setPadding(0, dp(1), 0, dp(3))
        }
        page.addView(pageDots)

        val swipeHint = TextView(this).apply {
            text = "Swipe up"
            textSize = 10f
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setTextColor(Color.argb(190, 255, 255, 255))
            setPadding(0, dp(2), 0, dp(9))
        }
        page.addView(swipeHint)

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(8), dp(7), dp(8))
            background = glassSurface(0.36f, dp(34).toFloat(), KEY_DOCK_ALPHA)
            elevation = dp(14).toFloat()
        }
        val dockApps = dockPackages.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }.take(4)
        dockApps.forEach { app ->
            dock.addView(appCell(app, true), LinearLayout.LayoutParams(0, dp(65), 1f))
        }
        page.addView(dock, LinearLayout.LayoutParams(-1, dp(82)))
        attachSwipe(root, onUp = { showDrawer() })
        setContentView(root)
        animateIn(page)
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

    private fun pickWidget() {
        val id = widgetHost.allocateAppWidgetId()
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_PICK).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        try { startActivityForResult(intent, pickWidgetRequest) }
        catch (_: Exception) { widgetHost.deleteAppWidgetId(id); Toast.makeText(this, "No widget picker is available", Toast.LENGTH_SHORT).show() }
    }

    private fun finishWidgetSetup(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure != null) {
            val configure = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                component = info.configure
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            }
            try { startActivityForResult(configure, configureWidgetRequest) }
            catch (_: Exception) { saveWidget(id); showHome() }
        } else {
            saveWidget(id)
            showHome()
        }
    }

    private fun saveWidget(id: Int) {
        if (id !in widgetIds) {
            if (widgetIds.size >= 2) widgetHost.deleteAppWidgetId(widgetIds.removeAt(0))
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

    private fun renderHomeWidgets() {
        val container = widgetContainer ?: return
        container.removeAllViews()
        widgetIds.takeLast(2).forEach { id ->
            val info = widgetManager.getAppWidgetInfo(id)
            if (info == null) {
                widgetIds.remove(id)
                return@forEach
            }
            try {
                val hostView: AppWidgetHostView = widgetHost.createView(this, id, info)
                hostView.setAppWidget(id, info)
                hostView.setPadding(dp(4), dp(4), dp(4), dp(4))
                hostView.background = glassSurface(0.18f, dp(23).toFloat())
                hostView.setOnLongClickListener {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("Home widget")
                        .setMessage("Remove this widget from the home screen?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove") { _, _ -> removeWidget(id) }
                        .show()
                    true
                }
                container.addView(hostView, LinearLayout.LayoutParams(-1, dp(120)).apply { bottomMargin = dp(6) })
            } catch (_: Exception) {
                container.addView(actionChip("Widget unavailable · tap to remove") { removeWidget(id) },
                    LinearLayout.LayoutParams(-1, dp(48)))
            }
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

    private fun showSettings() {
        val options = arrayOf(
            "GLASS · Material preset", "GLASS · Transparency", "GLASS · Tint colour",
            "GLASS · Reflections", "GLASS · Edge highlights", "GLASS · Dock transparency",
            "WALLPAPER · Blur strength", "WALLPAPER · Dim overlay", "WALLPAPER · Choose image",
            "HOME · Grid columns", "HOME · Icon size", "HOME · Icon corner radius",
            "HOME · Icon labels", "HOME · Clock size", "MOTION · Animations",
            "PERFORMANCE · Performance mode", "ADVANCED · Root / Shizuku", "Reset all appearance settings"
        )
        android.app.AlertDialog.Builder(this)
            .setTitle("LiquidOS · Full customization")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val styles = arrayOf("Liquid Glass", "Soft Frost", "Clear Glass", "Classic")
                        android.app.AlertDialog.Builder(this).setTitle("Glass material")
                            .setSingleChoiceItems(styles, getPreferences(MODE_PRIVATE).getInt(KEY_MATERIAL, 0)) { dialog, choice ->
                                getPreferences(MODE_PRIVATE).edit().putInt(KEY_MATERIAL, choice).apply()
                                glassIcons = choice != 3
                                getPreferences(MODE_PRIVATE).edit().putBoolean(KEY_GLASS, glassIcons).apply()
                                dialog.dismiss(); showHome()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    1 -> showSlider("Glass transparency", KEY_GLASS_ALPHA, 5, 60, 26, "%", true)
                    2 -> {
                        val tints = arrayOf("Ice blue", "Silver", "Violet", "Rose", "Mint", "Warm white")
                        android.app.AlertDialog.Builder(this).setTitle("Glass tint")
                            .setSingleChoiceItems(tints, getPreferences(MODE_PRIVATE).getInt(KEY_TINT, 0)) { dialog, choice ->
                                getPreferences(MODE_PRIVATE).edit().putInt(KEY_TINT, choice).apply()
                                dialog.dismiss(); showHome()
                            }.setNegativeButton("Cancel", null).show()
                    }
                    3 -> toggleSetting("Reflections", KEY_REFLECTIONS, true)
                    4 -> toggleSetting("Edge highlights", KEY_EDGES, true)
                    5 -> showSlider("Dock transparency", KEY_DOCK_ALPHA, 5, 60, 36, "%", true)
                    6 -> showSlider("Wallpaper blur (Android 12+)", KEY_WALLPAPER_BLUR, 0, 24, 14, " px", true)
                    7 -> showSlider("Wallpaper dim", KEY_WALLPAPER_DIM, 0, 90, 28, "%", true)
                    8 -> showWallpaperPicker()
                    9 -> chooseSetting("Home grid columns", arrayOf("4 columns", "5 columns"), KEY_COLUMNS, 0, intArrayOf(4,5))
                    10 -> showSlider("Icon size", KEY_ICON_SIZE, 42, 72, 56, " dp", true)
                    11 -> showSlider("Icon corner radius", KEY_ICON_CORNER, 8, 28, 18, " dp", true)
                    12 -> toggleSetting("Icon labels", KEY_LABELS, true)
                    13 -> showSlider("Clock size", KEY_CLOCK_SIZE, 30, 56, 43, " sp", true)
                    14 -> toggleSetting("Motion effects", KEY_MOTION, true)
                    15 -> toggleSetting("Performance mode", KEY_PERFORMANCE, false)
                    16 -> showPrivilegeInfo()
                    17 -> {
                        getPreferences(MODE_PRIVATE).edit()
                            .remove(KEY_MATERIAL).remove(KEY_GLASS_ALPHA).remove(KEY_TINT)
                            .remove(KEY_REFLECTIONS).remove(KEY_EDGES).remove(KEY_ICON_SIZE)
                            .remove(KEY_ICON_CORNER).remove(KEY_LABELS).remove(KEY_WALLPAPER_BLUR)
                            .remove(KEY_WALLPAPER_DIM).remove(KEY_DOCK_ALPHA).remove(KEY_COLUMNS)
                            .remove(KEY_CLOCK_SIZE).remove(KEY_PERFORMANCE).remove(KEY_MOTION).apply()
                        glassIcons = true
                        getPreferences(MODE_PRIVATE).edit().putBoolean(KEY_GLASS, true).apply()
                        showHome()
                    }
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

    private fun appCell(app: LaunchApp, dock: Boolean, reorder: Boolean = false): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(2), dp(3), dp(2), dp(2))
        }
        val configuredIcon = getPreferences(MODE_PRIVATE).getInt(KEY_ICON_SIZE, 56)
        val iconSize = if (dock) dp((configuredIcon - 1).coerceIn(47, 66)) else dp(configuredIcon.coerceIn(47, 68))
        val iconShell = FrameLayout(this).apply {
            background = if (glassIcons) glassSurface(0.24f, dp(getPreferences(MODE_PRIVATE).getInt(KEY_ICON_CORNER, 18)).toFloat()) else roundedIconBackground()
            clipToOutline = true
            elevation = dp(4).toFloat()
        }
        val icon = ImageView(this).apply {
            setImageDrawable(app.icon)
            background = roundedIconBackground()
            clipToOutline = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            // Keep the drawable bounds identical in both themes; the theme changes only the material.
            setPadding(if (glassIcons) dp(3) else 0, if (glassIcons) dp(3) else 0,
                if (glassIcons) dp(3) else 0, if (glassIcons) dp(3) else 0)
            if (glassIcons) foreground = GlassHighlight(dp(18).toFloat())
            contentDescription = app.label
        }
        iconShell.addView(icon, FrameLayout.LayoutParams(-1, -1))
        cell.addView(iconShell, LinearLayout.LayoutParams(iconSize, iconSize))

        if (!dock && getPreferences(MODE_PRIVATE).getBoolean(KEY_LABELS, true)) {
            cell.addView(TextView(this).apply {
                text = app.label
                textSize = 10.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
                setShadowLayer(5f, 0f, 1.5f, Color.argb(190, 0, 0, 0))
                setPadding(dp(1), dp(5), dp(1), 0)
            }, LinearLayout.LayoutParams(-1, dp(19)))
        }

        cell.setOnClickListener { openApp(app) }
        cell.setOnLongClickListener {
            if (reorder && android.os.Build.VERSION.SDK_INT >= 24) {
                val clip = ClipData.newPlainText("launcher-app", app.packageName)
                val shadow = View.DragShadowBuilder(cell)
                @Suppress("DEPRECATION")
                cell.startDragAndDrop(clip, shadow, app.packageName, 0)
            } else {
                showAppOptions(app)
            }
            true
        }
        if (reorder) {
            cell.setOnDragListener { target, event ->
                when (event.action) {
                    android.view.DragEvent.ACTION_DRAG_STARTED -> true
                    android.view.DragEvent.ACTION_DRAG_ENTERED -> { target.alpha = 0.55f; true }
                    android.view.DragEvent.ACTION_DRAG_EXITED -> { target.alpha = 1f; true }
                    android.view.DragEvent.ACTION_DROP -> {
                        target.alpha = 1f
                        val from = event.localState as? String
                        if (from != null && from != app.packageName) {
                            val a = homeOrder.indexOf(from)
                            val b = homeOrder.indexOf(app.packageName)
                            if (a >= 0 && b >= 0) {
                                val moved = homeOrder.removeAt(a)
                                homeOrder.add(b, moved)
                                getPreferences(MODE_PRIVATE).edit()
                                    .putString(KEY_HOME_ORDER, homeOrder.joinToString("\n")).apply()
                                showHome()
                            }
                        }
                        true
                    }
                    android.view.DragEvent.ACTION_DRAG_ENDED -> { target.alpha = 1f; true }
                    else -> true
                }
            }
        }
        return cell
    }

    private fun roundedIconBackground(): Drawable = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        cornerRadius = dp(getPreferences(MODE_PRIVATE).getInt(KEY_ICON_CORNER, 18)).toFloat()
        setColor(Color.TRANSPARENT)
    }

    private fun showAppOptions(app: LaunchApp) {
        val pinned = app.packageName in dockPackages
        val options = arrayOf("Open app", "App info", if (pinned) "Remove from dock" else "Add to dock")
        android.app.AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openApp(app)
                    1 -> try {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:${app.packageName}")))
                    } catch (_: Exception) { }
                    2 -> {
                        if (pinned) dockPackages.remove(app.packageName)
                        else if (dockPackages.size < 4) dockPackages.add(app.packageName)
                        else Toast.makeText(this, "Dock is full. Remove an app first.", Toast.LENGTH_SHORT).show()
                        getPreferences(MODE_PRIVATE).edit()
                            .putString(KEY_DOCK, dockPackages.joinToString("\n")).apply()
                        showHome()
                    }
                }
            }.show()
    }

    private fun showDrawer() {
        drawerOpen = true
        root = FrameLayout(this)
        addWallpaperBackground(root)
        root.addView(View(this).apply {
            setBackgroundColor(Color.argb(145, 5, 8, 22))
        }, FrameLayout.LayoutParams(-1, -1))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(58), dp(20), dp(22))
        }
        content.addView(TextView(this).apply {
            text = "App Library"
            textSize = 31f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
        })

        val search = EditText(this).apply {
            hint = "Search apps"
            setHintTextColor(Color.argb(185, 255, 255, 255))
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            background = glassSurface(0.26f, dp(24).toFloat())
            setPadding(dp(17), dp(10), dp(17), dp(10))
        }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(18)
            bottomMargin = dp(12)
        })

        val scroll = ScrollView(this)
        val grid = GridLayout(this).apply {
            columnCount = 4
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        fun populate(filter: String) {
            grid.removeAllViews()
            apps.filter { it.label.contains(filter, true) }.forEach { app ->
                grid.addView(appCell(app, false), GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(91)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                })
            }
        }
        populate("")
        scroll.addView(grid)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                populate(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })

        content.addView(TextView(this).apply {
            text = "⌂   Home"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(15), 0, dp(8))
            setOnClickListener { showHome() }
        })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        attachSwipe(root, onDown = { showHome() })
        setContentView(root)
        animateIn(content)
    }

    private fun attachSwipe(view: View, onUp: (() -> Unit)? = null, onDown: (() -> Unit)? = null) {
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startY = event.rawY; true }
                MotionEvent.ACTION_UP -> {
                    val delta = startY - event.rawY
                    if (delta > dp(65)) onUp?.invoke()
                    else if (delta < -dp(65)) onDown?.invoke()
                    true
                }
                else -> true
            }
        }
    }

    private fun toggleIconStyle() {
        glassIcons = !glassIcons
        getPreferences(MODE_PRIVATE).edit().putBoolean(KEY_GLASS, glassIcons).apply()
        showHome()
    }

    private fun openApp(app: LaunchApp) {
        val launchIntent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (launchIntent == null) {
            Toast.makeText(this, "Cannot launch ${app.label}", Toast.LENGTH_SHORT).show()
            return
        }
        try { startActivity(launchIntent) } catch (_: Exception) {
            Toast.makeText(this, "Unable to open ${app.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun currentWallpaper(): Drawable {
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

    private fun glassSurface(defaultOpacity: Float, radius: Float, opacityKey: String? = null): Drawable {
        val prefs = getPreferences(MODE_PRIVATE)
        val material = prefs.getInt(KEY_MATERIAL, 0)
        val materialAlpha = when (material) { 1 -> 0.42f; 2 -> 0.12f; else -> defaultOpacity }
        val selectedAlpha = if (opacityKey != null) prefs.getInt(opacityKey, (defaultOpacity * 100).toInt())
            else prefs.getInt(KEY_GLASS_ALPHA, (materialAlpha * 100).toInt())
        val alpha = selectedAlpha.coerceIn(5, 60) / 100f
        val tint = when (prefs.getInt(KEY_TINT, 0)) {
            1 -> intArrayOf(242, 246, 255)
            2 -> intArrayOf(218, 204, 255)
            3 -> intArrayOf(255, 216, 235)
            4 -> intArrayOf(204, 255, 239)
            5 -> intArrayOf(255, 246, 230)
            else -> intArrayOf(220, 237, 255)
        }
        return GlassSurface(alpha, radius, tint, prefs.getBoolean(KEY_REFLECTIONS, true),
            prefs.getBoolean(KEY_EDGES, true))
    }

    private fun fallbackWallpaper(): Drawable = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(49, 69, 112), Color.rgb(9, 13, 30))
    )

    private fun animateIn(view: View) {
        val prefs = getPreferences(MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MOTION, true) || prefs.getBoolean(KEY_PERFORMANCE, false)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = dp(6).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(190L)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private class GlassSurface(
        private val opacity: Float,
        private val radius: Float,
        private val tint: IntArray,
        private val reflections: Boolean,
        private val edges: Boolean
    ) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f
            color = Color.argb(155, 255, 255, 255)
        }
        private val topGlow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lowerShade = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            val rect = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            val save = canvas.save()
            val path = android.graphics.Path().apply { addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW) }
            canvas.clipPath(path)

            // Translucent body with a gentle cool tint.
            fill.color = Color.argb((opacity * 255).toInt(), tint[0], tint[1], tint[2])
            canvas.drawRect(rect, fill)

            // Broad top reflection and a diagonal specular sheen create a glass-like surface.
            if (reflections) {
                topGlow.shader = android.graphics.LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    intArrayOf(Color.argb(112,255,255,255), Color.argb(26,255,255,255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.22f, 0.82f), android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, topGlow)
                topGlow.shader = android.graphics.LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(Color.argb(32,255,255,255), Color.TRANSPARENT, Color.argb(10,255,255,255)),
                    null, android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, topGlow)
                topGlow.shader = null
            }

            lowerShade.shader = android.graphics.LinearGradient(
                0f, rect.centerY(), 0f, rect.bottom,
                Color.TRANSPARENT, Color.argb(55, 5, 10, 24), android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, lowerShade)
            lowerShade.shader = null
            canvas.restoreToCount(save)

            if (edges) {
                edge.strokeWidth = 1.15f
                edge.color = Color.argb(168, 255, 255, 255)
                canvas.drawRoundRect(rect, radius, radius, edge)
                val inset = dpInset(1.5f)
                val inner = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
                edge.strokeWidth = 0.65f
                edge.color = Color.argb(58, 255, 255, 255)
                canvas.drawRoundRect(inner, (radius - inset).coerceAtLeast(0f), (radius - inset).coerceAtLeast(0f), edge)
            }
        }

        private fun dpInset(value: Float): Float = value

        override fun setAlpha(alpha: Int) { fill.alpha = alpha }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { fill.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    private class GlassHighlight(private val radius: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(canvas: Canvas) {
            val b = bounds
            val r = RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.0f
            paint.color = Color.argb(145, 255, 255, 255)
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.style = Paint.Style.FILL
            paint.shader = android.graphics.LinearGradient(
                0f, r.top, 0f, r.bottom * 0.45f,
                Color.argb(55, 255, 255, 255), Color.TRANSPARENT,
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.shader = null
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    companion object {
        private const val KEY_GLASS = "glass_icons"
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
        private const val KEY_ICON_CORNER = "icon_corner_radius"
        private const val KEY_COLUMNS = "home_columns"
        private const val KEY_CLOCK_SIZE = "clock_size"
        private const val HOST_ID = 0x4C51
        private const val wallpaperRequest = 4104
    }
}
