package com.arif.soundenhance

import org.junit.Assert.assertEquals
import org.junit.Test
import android.media.AudioDeviceInfo

class AudioRouteTest {
    @Test fun separateSettingsRespectOutputLimits() {
        assertEquals(AudioRoute.entries.size, AudioRoute.entries.map { it.key }.distinct().size)
        assertEquals(5, AudioRoute.SPEAKER.limit(7))
        assertEquals(7, AudioRoute.WIRED.limit(10))
        assertEquals(7, AudioRoute.BLUETOOTH.limit(7))
        AudioRoute.entries.forEach {
            assertEquals(0, it.limit(-1))
            assertEquals(3, it.limit(3))
        }
    }

    @Test fun hdmiRecognizesTelevisionOutputsWithoutGuessingMixedRoutes() {
        val types = listOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_HDMI_EARC)
        for (type in types) {
            assertEquals(AudioRoute.HDMI, AudioRoute.classify(listOf(type)))
        }
        assertEquals(AudioRoute.UNKNOWN, AudioRoute.classify(types + AudioDeviceInfo.TYPE_USB_DEVICE))
        assertEquals(5, AudioRoute.HDMI.limit(7))
        assertEquals(CrystalProfile.HDMI, AudioRoute.HDMI.profile)
    }

    @Test fun legacyTvDisregardsTelephonyWithoutGuessingTheMediaRoute() {
        val telephony = AudioDeviceInfo.TYPE_TELEPHONY
        val speaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val hdmi = AudioDeviceInfo.TYPE_HDMI_ARC
        val usb = AudioDeviceInfo.TYPE_USB_HEADSET
        val bluetooth = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        fun connected(vararg types: Int) = AudioRoute.classifyConnected(types.toList())

        assertEquals(AudioRoute.SPEAKER, connected(speaker, telephony))
        assertEquals(AudioRoute.HDMI, connected(telephony, hdmi))
        assertEquals(AudioRoute.UNKNOWN, connected(telephony))
        assertEquals(AudioRoute.UNKNOWN, connected(speaker, hdmi, telephony))
        assertEquals(AudioRoute.UNKNOWN, connected(usb, telephony))
        assertEquals(AudioRoute.UNKNOWN, connected(bluetooth, speaker))
        assertEquals(AudioRoute.UNKNOWN, connected())
    }

    @Test fun ambiguousOutputsUseConservativeLimits() {
        val bluetooth = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        val usb = AudioDeviceInfo.TYPE_USB_HEADSET
        assertEquals(AudioRoute.BLUETOOTH, AudioRoute.classify(listOf(bluetooth)))
        assertEquals(AudioRoute.WIRED, AudioRoute.classify(listOf(usb)))
        assertEquals(AudioRoute.UNKNOWN, AudioRoute.classify(emptyList()))
        assertEquals(AudioRoute.UNKNOWN, AudioRoute.classify(listOf(bluetooth, usb)))
        assertEquals(AudioRoute.SPEAKER, AudioRoute.classify(listOf(bluetooth, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)))
        assertEquals(5, AudioRoute.UNKNOWN.limit(7))
        assertEquals(CrystalProfile.SPEAKER, AudioRoute.UNKNOWN.profile)
    }

    @Test fun fallbackPreservesRampStepsAndCapsBoost() {
        assertEquals(0, fallbackGainMb(-50))
        assertEquals(250, fallbackGainMb(250))
        assertEquals(300, fallbackGainMb(700))
    }

    @Test fun inputCompensationFollowsRoute() {
        assertEquals(3f, AudioRoute.SPEAKER.profile.inputGain(500), 0f)
        assertEquals(2f, AudioRoute.BLUETOOTH.profile.inputGain(500), 0f)
        assertEquals(2f, AudioRoute.WIRED.profile.inputGain(500), 0f)
    }

    @Test fun gainRampCanReverseAndStopWithoutOvershooting() {
        var gain = 0
        repeat(5) { gain = nextGainMb(gain, 700) }
        assertEquals(250, gain)
        gain = nextGainMb(gain, 100)
        assertEquals(200, gain)
        assertEquals(175, nextGainMb(gain, 175))
        repeat(4) { gain = nextGainMb(gain, 100) }
        assertEquals(100, gain)
    }
}
