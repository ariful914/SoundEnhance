package com.arif.soundenhance

import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

enum class AudioRoute(val label: String, val maxDb: Int) {
    SPEAKER("Built-in speaker", 5),
    HDMI("HDMI audio", 5),
    BLUETOOTH("Bluetooth audio", 7),
    WIRED("Wired / USB audio", 7),
    UNKNOWN("Unconfirmed output", 5);

    val key get() = "boost_db_$name"

    internal val profile get() = when (this) {
        SPEAKER, UNKNOWN -> CrystalProfile.SPEAKER
        HDMI -> CrystalProfile.HDMI
        BLUETOOTH, WIRED -> CrystalProfile.HEADPHONES
    }

    internal fun limit(db: Int) = db.coerceIn(0, maxDb)

    fun savedDb(prefs: SharedPreferences): Int {
        val previous = prefs.getInt(MainActivity.KEY_BOOST_DB, MainActivity.DEFAULT_BOOST_DB)
        return limit(prefs.getInt(key, previous))
    }

    companion object {
        private val media by lazy {
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        }
        private val bt = buildSet {
            add(AudioDeviceInfo.TYPE_HEARING_AID)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            if (Build.VERSION.SDK_INT >= 33) add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
        // Device types are integer constants. Older versions simply never report eARC.
        @android.annotation.SuppressLint("InlinedApi")
        private val hdmi = setOf(
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI_EARC,
        )
        private val usb = setOf(
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        private val wired = usb + setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        )

        fun current(am: AudioManager): AudioRoute = detect(am).route

        internal fun detect(am: AudioManager): MediaOutput {
            if (Build.VERSION.SDK_INT >= 33) {
                val routed = runCatching { am.getAudioDevicesForAttributes(media) }.getOrNull()
                if (!routed.isNullOrEmpty()) {
                    return MediaOutput(
                        classify(routed.map { it.type }),
                        routed.firstOrNull { it.type in usb }?.id,
                    )
                }
            }
            // A connection alone can trigger opt-in bypass, but must never raise the boost limit.
            val connected = runCatching {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
            }.getOrDefault(emptyList())
            val route = classifyConnected(connected.map { it.type })
            return MediaOutput(route, connected.firstOrNull { it.type in usb }?.id, connectionOnly = true)
        }

        // Some TVs list a telephony transmit port alongside the actual media output.
        // A connected headset alone still cannot establish a higher safe boost limit.
        internal fun classifyConnected(types: List<Int>): AudioRoute {
            var result: AudioRoute? = null
            for (type in types) {
                val candidate = when (type) {
                    AudioDeviceInfo.TYPE_TELEPHONY -> continue
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> SPEAKER
                    in hdmi -> HDMI
                    else -> return UNKNOWN
                }
                if (result != null && result != candidate) return UNKNOWN
                result = candidate
            }
            return result ?: UNKNOWN
        }

        internal fun classify(types: List<Int>): AudioRoute {
            return when {
                types.isEmpty() -> UNKNOWN
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in types -> SPEAKER
                types.all { it in hdmi } -> HDMI
                types.all { it in wired } -> WIRED
                types.all { it in bt } -> BLUETOOTH
                else -> UNKNOWN
            }
        }
    }
}

// Move at most half a decibel per tick, even if a drag reverses direction.
internal fun nextGainMb(current: Int, target: Int) =
    current + (target - current).coerceIn(-50, 50)

internal data class MediaOutput(
    val route: AudioRoute,
    val usbId: Int?,
    val connectionOnly: Boolean = false,
)

internal data class EngineStatus(
    val route: AudioRoute,
    val message: String,
    val active: Boolean,
    val original: Boolean,
    val usbBypass: Boolean,
    val usbNote: String?,
)

// LoudnessEnhancer has no configurable Crystal EQ limiter.
internal fun fallbackGainMb(requestedMb: Int) = requestedMb.coerceIn(0, 300)
