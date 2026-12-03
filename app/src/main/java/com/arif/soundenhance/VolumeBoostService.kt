package com.arif.soundenhance

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import android.provider.Settings
import androidx.core.content.edit

enum class AudioRoute {
    SPEAKER, BLUETOOTH, WIRED;

    companion object {
        fun current(am: AudioManager): AudioRoute {
            val types = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
            val bt = buildSet {
                add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
                if (Build.VERSION.SDK_INT >= 31) {
                    add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                    add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
                }
            }
            val wired = setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET
            )
            return when {
                types.any { it in wired } -> WIRED
                types.any { it in bt } -> BLUETOOTH
                else -> SPEAKER
            }
        }
    }
}

class VolumeBoostService : Service() {
    private lateinit var audioManager: AudioManager
    private var enhancer: LoudnessEnhancer? = null
    private var dynamics: DynamicsProcessing? = null
    private var requestedMb = 0
    private var effectStarted = false

    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (uri == null || uri == MUSIC_VOLUME_URI) applyProfile()
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = applyProfile()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = applyProfile()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        contentResolver.registerContentObserver(MUSIC_VOLUME_URI, false, volumeObserver)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences(MainActivity.PREFERENCES, MODE_PRIVATE)
                .edit { putBoolean(MainActivity.KEY_ENABLED, false) }
            stopSelf()
            return START_NOT_STICKY
        }

        val preferences = getSharedPreferences(MainActivity.PREFERENCES, MODE_PRIVATE)
        if (!preferences.getBoolean(MainActivity.KEY_ENABLED, true)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        requestedMb = intent?.getIntExtra(MainActivity.EXTRA_BOOST_MILLIBELS, -1)
            ?.takeIf { it >= 0 } ?: persistedGainMillibels()

        startForeground(NOTIFICATION_ID, buildNotification(0, false))
        applyProfile()
        return START_STICKY
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        contentResolver.unregisterContentObserver(volumeObserver)
        runCatching { enhancer?.enabled = false }
        runCatching { enhancer?.release() }
        enhancer = null
        runCatching { dynamics?.enabled = false }
        runCatching { dynamics?.release() }
        dynamics = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun applyProfile() {
        val route = AudioRoute.current(audioManager)
        val capMb = if (route == AudioRoute.SPEAKER) SPEAKER_CAP_MB else MainActivity.MAX_BOOST_DB * 100
        val gainMb = requestedMb.coerceIn(0, capMb)

        effectStarted = if (gainMb == 0) {
            disableEffects()
            true
        } else {
            configureDynamics(gainMb, route) || configureLoudnessEnhancer(gainMb)
        }

        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(gainMb, effectStarted))
    }

    private fun configureLoudnessEnhancer(gainMb: Int): Boolean = runCatching {
        runCatching { dynamics?.enabled = false }
        val effect = enhancer ?: LoudnessEnhancer(0).also { enhancer = it }
        effect.setTargetGain(gainMb)
        effect.enabled = true
        effect.enabled
    }.getOrDefault(false)

    private fun disableEffects() {
        runCatching { dynamics?.enabled = false }
        runCatching { enhancer?.enabled = false }
    }

    private fun configureDynamics(gainMb: Int, route: AudioRoute): Boolean {
        return runCatching {
            val dp = dynamics ?: run {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2, true, 3, false, 0, false, 0, true
                ).build()
                config.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 20f, -3f, 0f)
                )
                DynamicsProcessing(0, 0, config).also { dynamics = it }
            }
            val speakerProfile = route == AudioRoute.SPEAKER
            dp.setPreEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(true, 250f, 0f))
            dp.setPreEqBandAllChannelsTo(1, DynamicsProcessing.EqBand(true, 3_500f, if (speakerProfile) 1.5f else 0f))
            dp.setPreEqBandAllChannelsTo(2, DynamicsProcessing.EqBand(true, 18_000f, 0f))
            dp.setInputGainAllChannelsTo(gainMb / 100f)
            dp.enabled = true
            runCatching { enhancer?.enabled = false }
            dp.enabled
        }.getOrDefault(false)
    }

    private fun persistedGainMillibels(): Int =
        getSharedPreferences(MainActivity.PREFERENCES, MODE_PRIVATE)
            .getInt(MainActivity.KEY_BOOST_DB, MainActivity.DEFAULT_BOOST_DB) * 100

    private fun buildNotification(gainMillibels: Int = persistedGainMillibels(), effectAvailable: Boolean = true): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, VolumeBoostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("Volume boost is on")
            .setContentText(
                if (!effectAvailable) "Audio boost is unavailable on this device"
                else "Audio boost: +${gainMillibels / 100} dB"
            )
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Turn off", stop)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Volume boost", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private val MUSIC_VOLUME_URI: Uri = Settings.System.getUriFor("volume_music")
        private const val CHANNEL_ID = "volume_boost"
        private const val NOTIFICATION_ID = 10
        private const val SPEAKER_CAP_MB = 500
        private const val ACTION_STOP = "com.arif.soundenhance.action.STOP_BOOST"
    }
}
