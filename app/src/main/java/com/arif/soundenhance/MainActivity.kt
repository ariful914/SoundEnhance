package com.arif.soundenhance

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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
    private val prefs by lazy { getSharedPreferences(PREFERENCES, MODE_PRIVATE) }
    private lateinit var audioManager: AudioManager
    private lateinit var outputText: TextView
    private lateinit var boostSwitch: TextView
    private lateinit var levelText: TextView
    private lateinit var seekBar: SeekBar
    private val presetViews = mutableMapOf<Int, TextView>()
    private val handler = Handler(Looper.getMainLooper())
    private val pushToService = Runnable { if (boostEnabled()) startBoostService() }

    private val accent = Color.rgb(119, 137, 255)
    private val textPrimary = Color.rgb(244, 246, 255)
    private val textSecondary = Color.rgb(167, 176, 205)
    private val cardColor = Color.rgb(25, 31, 54)
    private val bg = Color.rgb(13, 16, 31)
    private val chip = Color.rgb(37, 43, 67)
    private val off = Color.rgb(61, 69, 96)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, "Notifications are off: the boost notification may be hidden.", Toast.LENGTH_LONG).show()
            }
        }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = updateOutputStatus()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = updateOutputStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // androidx.activity 1.8+
        super.onCreate(savedInstanceState)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        migrateToDecibels()

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(dp(20) + bars.left, dp(12) + bars.top, dp(20) + bars.right, dp(12) + bars.bottom)
            insets
        }

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Brand row
        val brandRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = rounded(Color.rgb(31, 39, 70), 18)
            setPadding(dp(7), dp(7), dp(7), dp(7))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        brandRow.addView(logo, LinearLayout.LayoutParams(dp(52), dp(52)))
        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
        }
        brandText.addView(label("SOUND ENHANCE", 12, accent, true))
        brandText.addView(label("Volume control", 15, textSecondary, false).apply { setPadding(0, dp(3), 0, 0) })
        brandRow.addView(brandText, LinearLayout.LayoutParams(0, -2, 1f))
        brandRow.addView(label("UP TO +$MAX_BOOST_DB dB", 11, textPrimary, true).apply {
            background = rounded(Color.rgb(37, 45, 76), 30)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        content.addView(brandRow)
        content.addView(space(22))

        // Hero
        val hero = card().apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heroCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroCopy.addView(label("A little more power.", 25, textPrimary, true))
        heroCopy.addView(label("Louder playback with a gentle clarity lift.", 14, textSecondary, false).apply {
            setPadding(0, dp(7), 0, 0)
        })
        hero.addView(heroCopy, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(label("♫", 38, accent, true).apply { gravity = Gravity.CENTER })
        content.addView(hero)
        content.addView(space(16))

        // Level card
        val levelCard = card()
        val levelHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        levelHeader.addView(label("BOOST LEVEL", 12, textSecondary, true), LinearLayout.LayoutParams(0, -2, 1f))
        levelText = label("", 28, textPrimary, true)
        levelHeader.addView(levelText)
        levelCard.addView(levelHeader)

        seekBar = SeekBar(this).apply {
            max = MAX_BOOST_DB
            progress = currentBoostDb()
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(textPrimary)
            progressBackgroundTintList = ColorStateList.valueOf(off)
            contentDescription = "Boost level in decibels"
        }
        levelCard.addView(seekBar, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) })

        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        PRESETS_DB.forEachIndexed { index, value ->
            val preset = label("+$value dB", 13, textSecondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(9), dp(14), dp(9))
                isClickable = true
                isFocusable = true
                setOnClickListener { setBoostDb(value) }
            }
            presetViews[value] = preset
            presetRow.addView(preset, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) leftMargin = dp(8)
            })
        }
        levelCard.addView(presetRow)
        content.addView(levelCard)
        content.addView(space(16))

        // Output card
        val outputCard = card().apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        outputCard.addView(label("♫", 22, accent, true).apply {
            gravity = Gravity.CENTER
            background = rounded(chip, 14)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val outputCopy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        outputCopy.addView(label("AUDIO OUTPUT", 11, textSecondary, true))
        outputText = label("", 15, textPrimary, true).apply { setPadding(0, dp(4), 0, 0) }
        outputCopy.addView(outputText)
        outputCard.addView(outputCopy)
        content.addView(outputCard)
        content.addView(space(16))

        // Toggle card
        val toggleCard = card().apply { orientation = LinearLayout.HORIZONTAL }
        val toggleCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toggleCopy.addView(label("Keep boost on", 16, textPrimary, true))
        toggleCopy.addView(label("Runs in the background", 12, textSecondary, false).apply { setPadding(0, dp(4), 0, 0) })
        toggleCard.addView(toggleCopy, LinearLayout.LayoutParams(0, -2, 1f))
        boostSwitch = label("", 12, textPrimary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(17), dp(10), dp(17), dp(10))
            isClickable = true
            isFocusable = true
        }
        toggleCard.addView(boostSwitch)
        content.addView(toggleCard)
        content.addView(space(12))
        content.addView(label(
            "Boost is applied per output (the speaker is capped lower to avoid distortion). " +
                    "Availability depends on your device's audio effects. Loud playback can damage hearing.",
            12, textSecondary, false
        ).apply { setPadding(dp(4), 0, dp(4), 0) })

        setContentView(root)
        updateLevelDisplay(currentBoostDb())
        updateBoostToggle(boostEnabled())
        updateOutputStatus()

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateLevelDisplay(progress)
                if (fromUser) saveAndPush(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        boostSwitch.setOnClickListener {
            val enabled = !boostEnabled()
            prefs.edit { putBoolean(KEY_ENABLED, enabled) }
            updateBoostToggle(enabled)
            if (enabled) startBoostService() else stopService(Intent(this, VolumeBoostService::class.java))
        }
        if (boostEnabled()) startBoostService()
    }

    override fun onStart() {
        super.onStart()
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        updateOutputStatus()
    }

    override fun onResume() {
        super.onResume()
        // The notification's "Turn off" action changes prefs while the UI is not visible.
        updateBoostToggle(boostEnabled())
        seekBar.progress = currentBoostDb()
    }

    override fun onStop() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        handler.removeCallbacks(pushToService)
        super.onStop()
    }

    private fun setBoostDb(db: Int) {
        val safe = db.coerceIn(0, MAX_BOOST_DB)
        seekBar.progress = safe
        updateLevelDisplay(safe)
        saveAndPush(safe)
    }

    /** Persist immediately, push to the service at most once per 150 ms burst. */
    private fun saveAndPush(db: Int) {
        prefs.edit { putInt(KEY_BOOST_DB, db) }
        handler.removeCallbacks(pushToService)
        handler.postDelayed(pushToService, 150)
    }

    private fun startBoostService() {
        val intent = Intent(this, VolumeBoostService::class.java)
            .putExtra(EXTRA_BOOST_MILLIBELS, currentBoostDb() * 100)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun boostEnabled() = prefs.getBoolean(KEY_ENABLED, true)

    private fun currentBoostDb() =
        prefs.getInt(KEY_BOOST_DB, DEFAULT_BOOST_DB).coerceIn(0, MAX_BOOST_DB)

    /** Old builds stored 0..10 "percent" where 10 == +8 dB. Convert once. */
    private fun migrateToDecibels() {
        if (prefs.contains(KEY_BOOST_DB) || !prefs.contains(KEY_BOOST_PERCENT_OLD)) return
        val oldPercent = prefs.getInt(KEY_BOOST_PERCENT_OLD, 0).coerceIn(0, 10)
        prefs.edit {
            putInt(
                KEY_BOOST_DB,
                (oldPercent * 8 / 10f).roundToInt().coerceAtMost(MAX_BOOST_DB)
            ) // old scale topped out at +8 dB
                .remove(KEY_BOOST_PERCENT_OLD)
                .remove("boost_limit_20_migrated")
        }
    }

    private fun updateBoostToggle(enabled: Boolean) {
        boostSwitch.text = if (enabled) "ON" else "OFF"
        boostSwitch.background = rounded(if (enabled) accent else off, 30)
        boostSwitch.isSelected = enabled
        boostSwitch.contentDescription = if (enabled) "Keep volume boost on" else "Keep volume boost off"
    }

    @SuppressLint("SetTextI18n")
    private fun updateLevelDisplay(db: Int) {
        levelText.text = "+$db dB"
        presetViews.forEach { (presetDb, view) ->
            val selected = presetDb == db
            view.background = rounded(if (selected) accent else chip, 30)
            view.setTextColor(if (selected) textPrimary else textSecondary)
        }
    }

    private fun updateOutputStatus() {
        outputText.text = when (AudioRoute.current(audioManager)) {
            AudioRoute.SPEAKER -> "Phone speaker"
            AudioRoute.BLUETOOTH -> "Bluetooth connected"
            AudioRoute.WIRED -> "Wired headphones"
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(cardColor, 22)
        setPadding(dp(18), dp(17), dp(18), dp(17))
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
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
        const val EXTRA_BOOST_MILLIBELS = "boost_millibels"
        const val MAX_BOOST_DB = 7
        const val DEFAULT_BOOST_DB = 1
        private val PRESETS_DB = listOf(3, 5, 7)
        private const val KEY_BOOST_PERCENT_OLD = "boost_percent"
    }
}
