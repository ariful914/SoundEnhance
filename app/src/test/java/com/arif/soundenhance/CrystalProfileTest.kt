package com.arif.soundenhance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrystalProfileTest {
    @Test fun eachCenterFallsInsideItsOwnBand() {
        val centers = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        centers.forEachIndexed { index, hz ->
            assertEquals(index, CrystalProfile.upperHz.indexOfFirst { it >= hz })
        }
        CrystalProfile.entries.forEach { assertEquals(centers.size, it.gains.size) }
    }

    @Test fun zeroBoostKeepsToneShapingAndReservesHeadroom() {
        for (profile in CrystalProfile.entries) {
            assertTrue(profile.gains.distinct().size > 1)
            for (boost in 0..7) {
                val peak = profile.gains.max() + profile.inputGain(boost * 100)
                assertEquals(boost - 1f, peak, 0.001f)
            }
        }
        assertEquals(-2f, CrystalProfile.SPEAKER.inputGain(0), 0f)
        assertEquals(-3f, CrystalProfile.HEADPHONES.inputGain(0), 0f)
    }

    @Test fun kickAndVoiceStandOutWithoutAccentingSibilance() {
        for (route in AudioRoute.entries) {
            for (mb in 0..route.maxDb * 100 step 50) {
                for (step in 0..100) {
                    fun band(i: Int) = route.bandGain(i, mb, step / 100f)
                    assertTrue(band(2) > band(1))
                    assertTrue(band(2) - band(3) >= 2f)
                    assertTrue(band(6) - band(4) >= 1f)
                    assertTrue(band(6) > band(8))
                }
            }
        }
    }

    @Test fun trebleStaysSmoothAndWithinGainBudgetAcrossRoutes() {
        for (route in AudioRoute.entries) {
            val profile = route.profile
            for (mb in 0..route.maxDb * 100 step 50) {
                var previousEdge = 0f
                var previousSibilance = 0f
                for (step in 0..100) {
                    val volume = step / 100f
                    val edge = profile.bandGain(7, mb, volume)
                    val sibilance = profile.bandGain(8, mb, volume)
                    assertTrue(edge in -2f..previousEdge)
                    assertTrue(sibilance in -2f..previousSibilance)
                    assertEquals(0f, profile.bandGain(9, mb, volume), 0f)
                    previousEdge = edge
                    previousSibilance = sibilance
                    for (index in profile.gains.indices) {
                        val total = route.bandGain(index, mb, volume) + profile.inputGain(mb)
                        assertTrue(total <= mb / 100f - 1f + 0.001f)
                    }
                }
            }
        }
    }

    @Test fun defaultSpeakerBoostRestoresMidrangeWithoutAddingBass() {
        val speaker = AudioRoute.SPEAKER
        val input = speaker.profile.inputGain(100)
        for (volume in listOf(0f, 0.2f, 0.4f, 0.5f, 1f)) {
            assertEquals(0f, input + speaker.bandGain(5, 100, volume), 0.001f)
            for (index in 0..2) {
                assertEquals(speaker.profile.bandGain(index, 100, volume),
                    speaker.bandGain(index, 100, volume), 0f)
            }
            val lift = speaker.bandGain(6, 100, volume)
            assertTrue(lift in 0.5f..1f)
            for (index in 3..9) {
                assertEquals(speaker.profile.bandGain(index, 100, volume) + lift,
                    speaker.bandGain(index, 100, volume), 0.001f)
            }
        }
        assertEquals(0f, input + speaker.bandGain(6, 100, 0.5f), 0.001f)
    }

    @Test fun otherOutputsKeepTheirOriginalEqIncludingUnknown() {
        for (route in AudioRoute.entries.filter { it != AudioRoute.SPEAKER }) {
            for (volume in listOf(0.1f, 0.5f, 1f)) {
                for (index in route.profile.gains.indices) {
                    assertEquals(route.profile.bandGain(index, 500, volume),
                        route.bandGain(index, 500, volume), 0f)
                }
            }
        }
    }

    @Test fun speakerTrimOnlyReducesTheFourLowestBandsAboveTwoDb() {
        val speaker = AudioRoute.SPEAKER
        for (volume in listOf(0f, 0.2f, 0.5f, 0.85f, 1f)) {
            val fullTrim = listOf(3f, 2f, 1f, 1f)
            for (index in speaker.profile.gains.indices) {
                val initial = speaker.bandGain(index, 0, volume)
                for (mb in 0..500 step 50) {
                    val trim = fullTrim.getOrElse(index) { 0f } * (mb - 200).coerceAtLeast(0) / 300f
                    assertEquals(initial - trim, speaker.bandGain(index, mb, volume), 0.001f)
                }
            }
        }
    }

    @Test fun baseProfileOnlyTrimsTheTwoDeepestBassBands() {
        val speaker = CrystalProfile.SPEAKER
        for (index in speaker.gains.indices) {
            val base = speaker.gains[index]
            var previous = base
            for (mb in 0..500 step 50) {
                val gain = speaker.bandGain(index, mb)
                if (mb <= 200 || index >= 2) assertEquals(base, gain, 0f)
                assertTrue(previous - gain in 0f..0.501f)
                previous = gain
            }
        }
        assertEquals(-9f, speaker.bandGain(0, 500), 0f)
        assertEquals(-5f, speaker.bandGain(1, 500), 0f)
    }

    @Test fun headphonesKeepTheirFullCurveAtEveryBoost() {
        val profile = CrystalProfile.HEADPHONES
        for (mb in 0..700 step 50) {
            profile.gains.forEachIndexed { i, gain ->
                assertEquals(gain, profile.bandGain(i, mb), 0f)
            }
        }
    }

    @Test fun volumeChangesStayWithinHeadroomAndPreserveMidVolume() {
        for (profile in CrystalProfile.entries) {
            for (index in profile.gains.indices) {
                val normal = profile.bandGain(index, 0, 0.5f)
                assertEquals(profile.gains[index], normal, 0f)
                for (step in 0..100) {
                    val gain = profile.bandGain(index, 0, step / 100f)
                    assertTrue(gain + profile.inputGain(0) <= 0f)
                }
            }
            val presence = if (profile == CrystalProfile.SPEAKER) 5 else 6
            assertTrue(profile.bandGain(presence, 0, 0.1f) > profile.gains[presence])
            assertTrue(profile.bandGain(7, 0, 1f) < profile.gains[7])
        }
        assertEquals(-6f, CrystalProfile.SPEAKER.bandGain(1, 500, 1f), 0.001f)
    }
}
