package com.arif.soundenhance

import android.Manifest
import android.net.Uri
import android.app.NotificationManager
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.widget.SwitchCompat
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt
import androidx.core.content.edit


class MainActivity : AppCompatActivity() {
    private val isTv by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    private val prefs by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    private lateinit var audioManager: AudioManager
    private lateinit var outputText: TextView
    private lateinit var boostSwitch: SwitchCompat
    private lateinit var usbSwitch: SwitchCompat
    private lateinit var usbHint: TextView
    private lateinit var levelCaption: TextView
    private lateinit var dial: BoostDial
    private lateinit var icon: ImageView
    private lateinit var maximum: TextView
    private lateinit var originalButton: TextView
    private lateinit var enhancedButton: TextView
    private lateinit var badge: TextView
    private lateinit var levelText: TextView
    private lateinit var seekBar: SeekBar
    private val presetViews = mutableMapOf<Int, TextView>()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var route: AudioRoute
    private var displayedRoute: AudioRoute? = null
    private var displayedDb = -1
    private lateinit var statusText: TextView

    private val accent = Color.rgb(82, 229, 255)
    private val textPrimary = Color.rgb(245, 247, 255)
    private val textSecondary = Color.rgb(165, 180, 205)
    private val cardColor = Color.rgb(20, 28, 45)
    private val bg = Color.rgb(9, 13, 24)
    private val chip = Color.rgb(37, 49, 73)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) restoreEnhancement()
            if (!granted && Build.VERSION.SDK_INT >= 33 &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                AlertDialog.Builder(this)
                    .setMessage("Enhancement works without notifications. Enable notifications in Settings for quick boost controls.")
                    .setPositiveButton("Settings") { _, _ ->
                        val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                        if (settings.resolveActivity(packageManager) != null) startActivity(settings)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = updateOutputStatus()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = updateOutputStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        migrateToDecibels()
        val firstEnable = !prefs.contains(KEY_ENABLED)
        if (firstEnable) {
            prefs.edit {
                putBoolean(KEY_ENABLED, true)
                putBoolean(VolumeBoostService.KEY_ORIGINAL, false)
            }
        }
        route = AudioRoute.current(audioManager)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val horizontal = dp(if (isTv) 48 else 20)
            val vertical = dp(if (isTv) 27 else 12)
            view.setPadding(horizontal + bars.left, vertical + bars.top, horizontal + bars.right, vertical + bars.bottom)
            insets
        }

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (!isTv) setPadding(0, 0, 0, dp(16))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun weight() = LinearLayout.LayoutParams(0, -2, 1f)
        val header = row()
        header.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_pulse)
                setColorFilter(accent)
            },
            dp(32),
            dp(32),
        )
        header.addView(
            label(getString(R.string.app_name), 23, textPrimary, bold = true).apply {
                setPadding(dp(10), 0, 0, 0)
                maxLines = 1
                setAutoSizeTextTypeUniformWithConfiguration(14, 23, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            },
            weight(),
        )
        badge = label("", 12, accent, bold = true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        header.addView(badge)
        header.addView(AppUpdater(this, accent, chip, bg).button,
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        root.addView(header, 0)
        content.addView(space(if (isTv) 10 else 18))
        val cards = LinearLayout(this).apply {
            orientation = if (isTv) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        content.addView(cards, -1, -2)

        val panel = card()
        panel.gravity = Gravity.CENTER_HORIZONTAL
        if (!isTv) {
            panel.addView(label(getString(R.string.tagline), 15, textSecondary, false))
            panel.addView(space(8))
        }
        val meter = FrameLayout(this)
        dial = BoostDial(this).apply {
            change = { if (it != seekBar.progress) setBoostDb(it) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        meter.addView(dial, -1, -1)
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        levelText = label("", if (isTv) 32 else 42, textPrimary, true)
        center.addView(levelText)
        levelCaption = label("BOOST", 11, accent, true).apply { letterSpacing = .2f }
        center.addView(levelCaption)
        meter.addView(center, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        panel.addView(meter, -1, dp(if (isTv) 174 else 246))
        seekBar = SeekBar(this).apply {
            max = route.maxDb
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(textPrimary)
            progressBackgroundTintList = ColorStateList.valueOf(chip)
            contentDescription = "Boost level in decibels"
        }
        panel.addView(seekBar, -1, dp(48))
        val scale = row()
        scale.addView(label("0 dB", 12, textSecondary, false), weight())
        maximum = label("", 12, textSecondary, false)
        scale.addView(maximum)
        panel.addView(scale, -1, -2)
        panel.addView(space(14))
        val presets = row()
        PRESETS_DB.forEach { db ->
            val button = label(getString(R.string.boost_max_db, db), 14, textPrimary, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                isFocusable = true
                setOnClickListener { setBoostDb(db) }
            }
            presetViews[db] = button
            presets.addView(button, weight().apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        panel.addView(presets, -1, -2)
        if (isTv) {
            cards.addView(panel, weight().apply { marginEnd = dp(20) })
        } else {
            cards.addView(panel)
            cards.addView(space(14))
        }
        val controls = card()
        val output = row()
        icon = ImageView(this).apply {
            background = rounded(chip, 14)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setColorFilter(accent)
        }
        output.addView(icon, dp(44), dp(44))
        val copy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        outputText = label("", 16, textPrimary, true)
        statusText = label("", 13, textSecondary, false)
        copy.addView(outputText)
        copy.addView(statusText)
        output.addView(copy, weight())
        controls.addView(output)
        controls.addView(space(16))
        controls.addView(View(this).apply { setBackgroundColor(chip) }, -1, dp(1))
        controls.addView(space(8))
        fun audioSwitch(title: String) = SwitchCompat(this).apply {
            text = title
            textSize = if (isTv) 19f else 16f
            setTextColor(textPrimary)
            minHeight = dp(48)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(accent, textSecondary))
            trackTintList = ColorStateList(states, intArrayOf(0xff27667a.toInt(), chip))
        }
        boostSwitch = audioSwitch(getString(R.string.sound_enhancement))
        controls.addView(boostSwitch, -1, -2)
        val compare = row()
        fun mode(title: String, action: String) = label(title, 14, textPrimary, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            isFocusable = true
            setOnClickListener {
                if (!isSelected) startBoostService(action)
            }
            compare.addView(this, weight().apply { setMargins(dp(3), dp(6), dp(3), 0) })
        }
        originalButton = mode("Original", VolumeBoostService.ACTION_ORIGINAL)
        enhancedButton = mode("Enhanced", VolumeBoostService.ACTION_ENHANCED)
        controls.addView(compare, -1, -2)
        controls.addView(space(14))
        controls.addView(View(this).apply { setBackgroundColor(chip) }, -1, dp(1))
        usbSwitch = audioSwitch("Auto bypass on USB").apply {
            isChecked = prefs.getBoolean(VolumeBoostService.KEY_USB_BYPASS, false)
            setOnClickListener {
                val bypass = isChecked
                prefs.edit { putBoolean(VolumeBoostService.KEY_USB_BYPASS, bypass) }
                if (boostEnabled()) startBoostService()
                updateOutputStatus()
            }
        }
        controls.addView(usbSwitch, -1, -2)
        usbHint = label("", 13, textSecondary, false)
        controls.addView(usbHint, -1, -2)
        if (isTv) {
            controls.addView(space(24))
            controls.addView(label(getString(R.string.tv_remote_hint), 16, textSecondary, false))
            cards.addView(controls, weight().apply { height = LinearLayout.LayoutParams.MATCH_PARENT })
            addRemoteFocus(root)
            seekBar.id = View.generateViewId()
            boostSwitch.id = View.generateViewId()
            boostSwitch.nextFocusLeftId = seekBar.id
            presetViews.values.forEach {
                it.id = View.generateViewId()
                it.nextFocusUpId = seekBar.id
            }
            seekBar.nextFocusDownId = presetViews.values.first().id
        } else {
            controls.addView(label("Background battery settings", 14, accent, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setOnClickListener { showBatteryHelp() }
            }, -1, -2)
            cards.addView(controls)
        }
        content.addView(space(14))
        content.addView(label("Each output remembers its boost. Loud playback can damage hearing.",
            12, textSecondary, false).apply { gravity = Gravity.CENTER })
        setContentView(root)
        updateOutputStatus(route)
        if (isTv) seekBar.requestFocus()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateLevelDisplay(progress)
                if (fromUser) saveBoost(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        boostSwitch.setOnClickListener {
            val enabled = !boostEnabled()
            prefs.edit {
                putBoolean(KEY_ENABLED, enabled)
                if (enabled) putBoolean(VolumeBoostService.KEY_ORIGINAL, false)
            }
            updateBoostToggle(enabled)
            updateOutputStatus()
            if (enabled) {
                startBoostService()
                if (boostEnabled()) requestNotificationControls()
            } else {
                stopService(Intent(this, VolumeBoostService::class.java))
            }
        }
        VolumeBoostService.status.observe(this) { status ->
            if (status != null && status.route == route) updateOutputStatus(route)
            else updateOutputStatus()
        }
        VolumeBoostService.playbackActive.observe(this) { dial.playing = it }
        if (firstEnable) requestNotificationControls()
    }

    override fun onStart() {
        super.onStart()
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
    }

    override fun onResume() {
        super.onResume()
        restoreEnhancement()
        // The notification's "Turn off" action changes prefs while the UI is not visible.
        updateOutputStatus()
    }

    override fun onStop() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        super.onStop()
    }

    private fun setBoostDb(db: Int) {
        val safe = db.coerceIn(0, route.maxDb)
        seekBar.progress = safe
        saveBoost(safe)
    }

    private fun saveBoost(db: Int) {
        prefs.edit { putInt(route.key, route.limit(db)) }
    }

    private fun startBoostService(action: String? = null) {
        try {
            ContextCompat.startForegroundService(this, Intent(this, VolumeBoostService::class.java).setAction(action))
        } catch (failure: RuntimeException) {
            if (failure !is SecurityException && failure !is IllegalStateException) throw failure
            // Keep the user selection so the next resume can retry.
            updateOutputStatus()
            Toast.makeText(this, "Unable to start audio enhancement.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showBatteryHelp() {
        AlertDialog.Builder(this)
            .setTitle("Keep enhancement running")
            .setMessage("If audio effects stop overnight, allow background usage and choose Unrestricted if available. Check your phone's sleep mode exceptions too. This may increase battery use.")
            .setPositiveButton("Open settings") { _, _ ->
                val uri = Uri.fromParts("package", packageName, null)
                val actions = listOf(
                    "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL",
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                )
                for (action in actions) {
                    try {
                        startActivity(Intent(action, uri))
                        return@setPositiveButton
                    } catch (_: android.content.ActivityNotFoundException) {
                        continue
                    } catch (_: SecurityException) {
                        continue
                    }
                }
                Toast.makeText(this, "Open Settings > Apps > PureWave > Battery", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun restoreEnhancement() {
        if (!boostEnabled()) return
        if (VolumeBoostService.status.value == null) {
            startBoostService()
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled() &&
            manager.activeNotifications.none { it.id == VolumeBoostService.NOTIFICATION_ID }
        ) {
            startBoostService(VolumeBoostService.ACTION_REFRESH_NOTIFICATION)
        }
    }

    private fun requestNotificationControls() {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) return
        if (shouldShowRequestPermissionRationale(permission)) {
            AlertDialog.Builder(this)
                .setMessage("Allow notifications to adjust boost or turn off enhancement without opening PureWave.")
                .setPositiveButton("Continue") { _, _ -> notificationPermission.launch(permission) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else if (!prefs.getBoolean("notification_requested", false)) {
            prefs.edit { putBoolean("notification_requested", true) }
            notificationPermission.launch(permission)
        }
    }

    private fun boostEnabled() = prefs.getBoolean(KEY_ENABLED, false)

    private fun currentBoostDb() = route.savedDb(prefs)

    /** Old builds stored 0..10 "percent" where 10 == +8 dB. Convert once. */
    private fun migrateToDecibels() {
        if (prefs.contains(KEY_BOOST_DB) || !prefs.contains(KEY_BOOST_PERCENT_OLD)) return
        val oldPercent = prefs.getInt(KEY_BOOST_PERCENT_OLD, 0).coerceIn(0, 10)
        prefs.edit {
            putInt(
                KEY_BOOST_DB,
                ((oldPercent * 8) / 10f).roundToInt().coerceAtMost(MAX_BOOST_DB)
            ) // old scale topped out at +8 dB
                .remove(KEY_BOOST_PERCENT_OLD)
                .remove("boost_limit_20_migrated")
        }
    }

    private fun updateBoostToggle(enabled: Boolean) {
        boostSwitch.isChecked = enabled
    }

    private fun updateLevelDisplay(db: Int) {
        if (displayedDb == db && displayedRoute == route) return
        displayedDb = db
        dial.setLevel(db, route.maxDb)
        levelText.text = getString(R.string.boost_max_db, db)
        presetViews.forEach { (presetDb, view) ->
            val selected = presetDb == db
            if (view.background != null && view.isSelected == selected) return@forEach
            view.isSelected = selected
            view.background = rounded(if (selected) accent else chip, 30)
            view.setTextColor(if (selected) bg else textPrimary)
        }
    }

    private fun updateOutputStatus(output: AudioRoute = AudioRoute.current(audioManager)) {
        if (displayedRoute != output) {
            route = output
            displayedDb = -1
            displayedRoute = output
            maximum.text = getString(R.string.boost_max_db, route.maxDb)
            icon.setImageResource(when (route) {
                AudioRoute.UNKNOWN -> R.drawable.ic_pulse
                AudioRoute.SPEAKER -> R.drawable.ic_speaker
                AudioRoute.WIRED, AudioRoute.HDMI -> R.drawable.ic_wired
                AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth
            })
            outputText.text = route.label
            seekBar.max = route.maxDb
            presetViews.forEach { (db, view) ->
                view.visibility = if (db <= route.maxDb) View.VISIBLE else View.GONE
                if (isTv) view.nextFocusRightId = if (db == route.maxDb) boostSwitch.id else View.NO_ID
            }
        }
        val db = currentBoostDb()
        if (seekBar.progress != db) seekBar.progress = db
        updateLevelDisplay(db)
        val enabled = boostEnabled()
        updateBoostToggle(enabled)
        val engine = VolumeBoostService.status.value
        val running = enabled && engine?.route == route && engine.active
        val original = enabled && engine?.route == route && engine.original
        val usbActive = original && engine.usbBypass
        val modesEnabled = enabled && !usbActive
        levelCaption.text = if (original) "SAVED" else "BOOST"
        usbHint.text = when {
            usbActive -> engine.usbNote
            !enabled -> "PureWave effects are off. This setting applies when enhancement is on."
            Build.VERSION.SDK_INT < 33 -> "Bypass EQ and boost on all outputs while USB audio is connected."
            usbSwitch.isChecked -> "Waiting for USB audio. Your music app controls bit-perfect playback."
            else -> "Bypass EQ and boost for USB audio. Your music app controls bit-perfect playback."
        }
        fun style(button: TextView, selected: Boolean) {
            if (button.background != null && button.isEnabled == modesEnabled && button.isSelected == selected) return
            button.isEnabled = modesEnabled
            button.isSelected = selected
            button.background = rounded(if (selected) accent else chip, 18)
            button.setTextColor(if (selected) bg else textSecondary)
            button.alpha = if (modesEnabled || selected) 1f else 0.5f
        }
        style(originalButton, original)
        style(enhancedButton, running)
        dial.active = running
        badge.text = when {
            !enabled -> "Off"
            usbActive -> "USB bypass"
            original -> "Original"
            running -> "●  Active"
            engine == null || engine.route != route -> "Starting"
            else -> "Unavailable"
        }
        badge.setTextColor(if (running) 0xff48e5a1.toInt() else textSecondary)
        badge.background = rounded(if (running) 0xff10332f.toInt() else chip, 24)
        statusText.text = when {
            !enabled -> "Effects off"
            usbActive -> "USB bypass • EQ and boost off"
            original -> "Bypassed • Boost setting saved"
            engine == null -> "Waiting for audio service…"
            engine.route != route -> "Switching output…"
            else -> engine.message
        }
    }

    private fun addRemoteFocus(view: View) {
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) addRemoteFocus(view.getChildAt(i))
        }
        if (!view.isClickable && view !is SeekBar) return
        view.isFocusable = true
        view.defaultFocusHighlightEnabled = false
        view.foreground = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rounded(Color.TRANSPARENT, 16).apply {
                setStroke(dp(3), Color.WHITE)
            })
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(cardColor, 24).apply {
            colors = intArrayOf(0xff19253c.toInt(), cardColor)
            setStroke(dp(1), 0xff293750.toInt())
        }
        setPadding(dp(18), dp(17), dp(18), dp(17))
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = if (isTv && size in 12..16) (size + 3).toFloat() else size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun space(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        const val PREFERENCES = "volume_boost_preferences"
        const val KEY_ENABLED = "boost_enabled"
        const val KEY_BOOST_DB = "boost_db"
        const val MAX_BOOST_DB = 7
        const val DEFAULT_BOOST_DB = 1
        private val PRESETS_DB = listOf(1, 3, 5, 7)
        private const val KEY_BOOST_PERCENT_OLD = "boost_percent"
    }
}
