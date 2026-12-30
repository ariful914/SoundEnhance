package com.arif.soundenhance

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.database.ContentObserver
import android.provider.Settings
import android.media.AudioPlaybackConfiguration
import android.os.HandlerThread
import android.util.Log
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.edit

class VolumeBoostService : Service() {
    private lateinit var audioManager: AudioManager
    private var enhancer: LoudnessEnhancer? = null
    private var dynamics: DynamicsProcessing? = null
    private val prefs by lazy { getSharedPreferences(MainActivity.PREFERENCES, MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val handler = Handler(audioThread.looper)
    private var foreground = false
    private var lastSubmitted: EngineStatus? = null
    private var latestNotification: Notification? = null
    private val showLatest = Runnable {
        if (foreground) latestNotification?.let {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, it)
        }
    }
    private var mediaOutput: MediaOutput? = null
    private val route get() = mediaOutput?.route
    private var usbBypass = false
    private var usbNote: String? = null
    private var appliedMb = 0
    private var targetMb = 0
    private var fallback = false
    private var original = false
    private var volume = 0.5f
    private val appliedBands = AppliedBands()
    private var playing = false

    private fun updatePlayback() {
        val active = audioManager.isMusicActive
        if (active != playing) {
            playing = active
            livePlayback.postValue(active)
        }
    }

    private fun mediaVolume(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return if (max > 0) audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max else 0.5f
    }

    private val volumeChange = Runnable {
        if (started && !original && !fallback) {
            val current = mediaVolume()
            if (current != volume) {
                volume = current
                if (!ramping) ramp.run()
            }
        }
    }
    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (!started || !playing || original || fallback) return
            handler.removeCallbacks(volumeChange)
            handler.postDelayed(volumeChange, 120)
        }
    }

    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            if (started) {
                handler.removeCallbacks(monitor)
                handler.postDelayed(monitor, 250)
            }
        }
    }

    private val applySavedGain = Runnable {
        val output = route ?: return@Runnable
        if (!started || original) return@Runnable
        val requested = output.savedDb(prefs) * 100
        targetMb = if (fallback) fallbackGainMb(requested) else requested
        if (!ramping && appliedMb != targetMb) ramp.run()
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("boost_db_") == true) {
            handler.removeCallbacks(applySavedGain)
            handler.post(applySavedGain)
        }
    }

    // Output selection can change without a device being plugged in or removed.
    private val monitor = object : Runnable {
        override fun run() {
            if (!started) return
            updatePlayback()
            val current = AudioRoute.detect(audioManager)
            val changed = current != mediaOutput
            if (changed) refresh(current)
            if (!playing) return
            if (original || changed) {
                handler.postDelayed(this, 4000L)
                return
            }
            val effect = if (fallback) enhancer else dynamics
            val healthy = runCatching {
                effect?.let { it.hasControl() && it.enabled } == true
            }
                .getOrDefault(defaultValue = false)
            if (!healthy && !ramping) {
                releaseEffects()
                appliedMb = 0
                refresh(current)
            } else volumeChange.run()
            handler.postDelayed(this, if (dynamics == null && enhancer == null) 30000L else 4000L)
        }
    }
    private var ramping = false
    private var configuredRoute: AudioRoute? = null
    private var started = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (started) checkRoute() }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { if (started) checkRoute() }
    }

    private fun checkRoute() {
        val current = AudioRoute.detect(audioManager)
        if (current != mediaOutput) refresh(current)
        handler.removeCallbacks(monitor)
        handler.postDelayed(monitor, 500)
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        audioManager.registerAudioPlaybackCallback(playback, handler)
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        prefs.registerOnSharedPreferenceChangeListener(settingsListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        val action = intent?.action
        if (action == ACTION_STOP) {
            manager.notify(PAUSED_ID, buildNotification("Enhancement off", paused = true))
            prefs.edit { putBoolean(MainActivity.KEY_ENABLED, false) }
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_ENABLE) prefs.edit { putBoolean(MainActivity.KEY_ENABLED, true) }
        if (!prefs.getBoolean(MainActivity.KEY_ENABLED, false)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        if (foreground && action == ACTION_REFRESH_NOTIFICATION) {
            main.removeCallbacks(showLatest)
            showLatest.run()
            return START_STICKY
        }
        if (!foreground) manager.cancel(PAUSED_ID)
        when (action) {
            ACTION_ORIGINAL -> prefs.edit { putBoolean(KEY_ORIGINAL, true) }
            ACTION_ENHANCED, ACTION_ENABLE -> prefs.edit { putBoolean(KEY_ORIGINAL, false) }
        }
        if (!foreground) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification("Starting audio effects…"))
                foreground = true
            } catch (failure: RuntimeException) {
                if (failure !is SecurityException && failure !is IllegalStateException) throw failure
                Log.w("VolumeBoostService", "Foreground start denied", failure)
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
        }
        handler.post {
            val currentOutput = AudioRoute.detect(audioManager)
            val output = currentOutput.route
            val bypass = shouldBypass(currentOutput)
            if (!started || original != bypass) updatePlayback()
            started = true
            if (!bypass && (action == ACTION_DOWN || action == ACTION_UP)) {
                val delta = if (action == ACTION_UP) 1 else -1
                val saved = output.savedDb(prefs)
                val current = if (fallback && route == output) fallbackGainMb(saved * 100) / 100 else saved
                prefs.edit { putInt(output.key, output.limit(current + delta)) }
                if (mediaOutput == currentOutput && (enhancer != null || dynamics != null)) return@post
            }
            handler.removeCallbacks(monitor)
            handler.postDelayed(monitor, 4000)
            if (action == null && mediaOutput == currentOutput && !original && !bypass &&
                (dynamics != null || enhancer != null)
            ) {
                applySavedGain.run()
            } else {
                refresh(currentOutput)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        foreground = false
        main.removeCallbacksAndMessages(null)
        audioManager.unregisterAudioPlaybackCallback(playback)
        contentResolver.unregisterContentObserver(volumeObserver)
        prefs.unregisterOnSharedPreferenceChangeListener(settingsListener)
        liveStatus.value = null
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        handler.removeCallbacksAndMessages(null)
        handler.post {
            started = false
            if (playing) livePlayback.postValue(false)
            handler.removeCallbacksAndMessages(null)
            releaseEffects()
        }
        super.onDestroy()
    }

    private fun releaseEffects() {
        runCatching { enhancer?.enabled = false }
        runCatching { enhancer?.release() }
        enhancer = null
        runCatching { dynamics?.enabled = false }
        runCatching { dynamics?.release() }
        dynamics = null
        configuredRoute = null
        fallback = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun autoBypass(output: MediaOutput) =
        output.usbId != null && prefs.getBoolean(KEY_USB_BYPASS, false)

    private fun shouldBypass(output: MediaOutput) =
        autoBypass(output) || prefs.getBoolean(KEY_ORIGINAL, false)

    private fun usbCapability(output: MediaOutput): String {
        if (output.connectionOnly) return "USB connected. PureWave effects are off for all outputs because the active route is unknown."
        if (Build.VERSION.SDK_INT < 34) return "Bit-perfect USB requires support in your music app and device."
        val supported = runCatching {
            val device = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.id == output.usbId } ?: return@runCatching null
            audioManager.getSupportedMixerAttributes(device).any {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            }
        }.getOrNull()
        return when (supported) {
            true -> "Bit-perfect USB supported. Enable it in your music app."
            false -> "Android reports no bit-perfect mode for this USB output."
            null -> "Bit-perfect USB support could not be determined."
        }
    }

    private fun refresh(current: MediaOutput) {
        handler.removeCallbacks(ramp)
        val output = current.route
        val changed = route != output
        mediaOutput = current
        usbBypass = autoBypass(current)
        original = usbBypass || prefs.getBoolean(KEY_ORIGINAL, false)
        usbNote = null
        if (original) {
            ramping = false
            releaseEffects()
            appliedMb = 0
            if (usbBypass) usbNote = usbCapability(current)
            publish(output, if (usbBypass) "USB bypass • EQ and boost off" else "Original • PureWave bypassed")
            return
        }
        volume = mediaVolume()
        if (changed) {
            appliedMb = 0
            fallback = false
        }
        val requested = output.savedDb(prefs) * 100
        targetMb = if (fallback) fallbackGainMb(requested) else requested
        ramp.run()
    }

    private val ramp = object : Runnable {
        override fun run() {
            val output = route ?: return
            ramping = false
            var next = nextGainMb(appliedMb, targetMb)
            if ((!fallback || next == 0) && configureDynamics(next, output)) {
                fallback = false
            } else if (configureLoudnessEnhancer(fallbackGainMb(next))) {
                next = fallbackGainMb(next)
                targetMb = fallbackGainMb(targetMb)
                fallback = true
            } else {
                releaseEffects()
                appliedMb = 0
                publish(output, "Audio effects unavailable")
                return
            }
            appliedMb = next
            if (next != targetMb) {
                ramping = true
                handler.postDelayed(this, 16)
                return
            }
            val boost = "+${next / 100} dB"
            val message = if (fallback) {
                "Boost only $boost • +3 dB limit • EQ unavailable"
            } else {
                val input = output.profile.inputGain(next).toInt()
                val sign = if (input > 0) "+" else ""
                "Crystal EQ • Boost $boost • Input $sign$input dB"
            }
            publish(output, message)
        }
    }

    private fun publish(output: AudioRoute, message: String) {
        val status = EngineStatus(output, message, dynamics != null || enhancer != null, original, usbBypass, usbNote)
        if (lastSubmitted == status) return
        lastSubmitted = status
        val notification = buildNotification(message, output)
        main.post {
            if (!foreground) return@post
            liveStatus.value = status
            val first = latestNotification == null
            latestNotification = notification
            // Keep UI updates immediate and post the final gain after rapid adjustments.
            if (first) showLatest.run() else {
                main.removeCallbacks(showLatest)
                main.postDelayed(showLatest, 300L)
            }
        }
    }

    private fun configureLoudnessEnhancer(gainMb: Int): Boolean = runCatching {
        runCatching { dynamics?.enabled = false }
        val effect = enhancer ?: LoudnessEnhancer(0).also { enhancer = it }
        check(effect.hasControl())
        effect.setTargetGain(gainMb)
        if (!effect.enabled) effect.enabled = true
        effect.enabled
    }.onFailure { Log.w("PureWave", "Boost unavailable", it) }.getOrDefault(false)

    private fun configureDynamics(gainMb: Int, route: AudioRoute): Boolean {
        val profile = route.profile
        return runCatching {
            val dp = dynamics ?: DynamicsProcessing(
                0,
                0,
                DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true,
                    profile.gains.size,
                    false,
                    0,
                    false,
                    0,
                    true,
                ).apply {
                    setLimiterAllChannelsTo(
                        DynamicsProcessing.Limiter(
                            true,
                            true,
                            0,
                            1f,
                            80f,
                            20f,
                            LIMITER_THRESHOLD_DB,
                            0f,
                        ),
                    )
                }.build()
            ).also { dynamics = it }

            val initializing = configuredRoute != route
            if (initializing) {
                check(dp.hasControl())
                dp.enabled = false
            }
            // Only send changed bands across the audio service boundary.
            appliedBands.update(route, gainMb, volume, initializing) { index, gain ->
                dp.setPreEqBandAllChannelsTo(
                    index,
                    DynamicsProcessing.EqBand(
                        true,
                        CrystalProfile.upperHz[index],
                        gain,
                    ),
                )
            }
            if (initializing || gainMb != appliedMb) {
                dp.setInputGainAllChannelsTo(profile.inputGain(gainMb))
            }
            if (initializing || gainMb == targetMb) {
                runCatching { enhancer?.enabled = false }
                runCatching { enhancer?.release() }
                enhancer = null
                if (!dp.enabled) dp.enabled = true
                check(dp.hasControl() && dp.enabled)
                configuredRoute = route
            }
            true
        }.getOrElse {
            Log.w("PureWave", "Crystal EQ unavailable on $route", it)
            configuredRoute = null
            runCatching { dynamics?.enabled = false }
            runCatching { dynamics?.release() }
            dynamics = null
            false
        }
    }

    private fun buildNotification(status: String, output: AudioRoute? = null, paused: Boolean = false): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun command(action: String): PendingIntent {
            val intent = Intent(this, VolumeBoostService::class.java).setAction(action)
            return if (action == ACTION_ENABLE) {
                PendingIntent.getForegroundService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            } else PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
        val available = output != null && (dynamics != null || enhancer != null)
        val title = when {
            !available -> status
            fallback -> "Boost only • EQ unavailable"
            else -> "Crystal EQ • Active"
        }
        val detail = output?.let {
            if (available) "${it.label}  •  +${appliedMb / 100} dB" else it.label
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pulse)
            .setColor(0xff52e5ff.toInt())
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                if (available) "${output.label}\n$status" else detail
            ))
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(!paused)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .apply {
                if (paused) {
                    addAction(0, "Turn on", command(ACTION_ENABLE))
                } else {
                    if (output != null && original && !usbBypass) addAction(0, "Enhanced", command(ACTION_ENHANCED))
                    if (available && appliedMb > 0) addAction(0, "−1 dB", command(ACTION_DOWN))
                    addAction(0, "Turn off", command(ACTION_STOP))
                    if (available && appliedMb < (if (fallback) fallbackGainMb(output.maxDb * 100) else output.maxDb * 100)) {
                        addAction(0, "+1 dB", command(ACTION_UP))
                    }
                }
            }
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.engine_name), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        // Serialize teardown and initialization even across rapid service restarts.
        private val audioThread by lazy { HandlerThread("PureWaveAudio").apply { start() } }
        internal const val ACTION_REFRESH_NOTIFICATION = "com.arif.soundenhance.action.REFRESH_NOTIFICATION"
        internal const val KEY_ORIGINAL = "original_mode"
        internal const val KEY_USB_BYPASS = "usb_auto_bypass"
        private const val CHANNEL_ID = "volume_boost"
        internal const val NOTIFICATION_ID = 10
        private val livePlayback = MutableLiveData(false)
        internal val playbackActive: LiveData<Boolean> get() = livePlayback
        private val liveStatus = MutableLiveData<EngineStatus?>()
        internal val status: LiveData<EngineStatus?> get() = liveStatus
        private const val PAUSED_ID = 11
        private const val ACTION_ENABLE = "com.arif.soundenhance.action.ENABLE"
        private const val ACTION_DOWN = "com.arif.soundenhance.action.DOWN"
        private const val ACTION_UP = "com.arif.soundenhance.action.UP"
        const val ACTION_ORIGINAL = "com.arif.soundenhance.action.ORIGINAL"
        const val ACTION_ENHANCED = "com.arif.soundenhance.action.ENHANCED"
        private const val ACTION_STOP = "com.arif.soundenhance.action.STOP_BOOST"
    }
}
