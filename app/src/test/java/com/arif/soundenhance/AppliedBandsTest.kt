package com.arif.soundenhance

import org.junit.Assert.assertEquals
import org.junit.Test

class AppliedBandsTest {
    private val bands = AppliedBands()

    private fun changes(
        mb: Int,
        volume: Float = 0.5f,
        route: AudioRoute = AudioRoute.SPEAKER,
        initializing: Boolean = false,
    ) = buildList {
        bands.update(route, mb, volume, initializing) { index, gain ->
            assertEquals(route.bandGain(index, mb, volume), gain, 0f)
            add(index)
        }
    }

    @Test fun speakerRampOnlyWritesChangedBassBands() {
        assertEquals(10, changes(0, initializing = true).size)
        assertEquals(emptyList<Int>(), changes(200))
        val trimmedBands = listOf(0, 1, 2, 3)
        for (ramp in listOf(250..500 step 50, 450 downTo 200 step 50)) {
            for (mb in ramp) {
                assertEquals(trimmedBands, changes(mb))
                assertEquals(emptyList<Int>(), changes(mb))
            }
        }
        assertEquals(emptyList<Int>(), changes(150))
    }

    @Test fun speakerLiftRefreshesWhenEnteringQuietVolumeOrLosingRouteConfirmation() {
        changes(100, initializing = true)
        assertEquals(listOf(3, 4, 6, 7, 8, 9), changes(100, volume = 0.2f))
        assertEquals(emptyList<Int>(), changes(100, volume = 0.2f))
        assertEquals(10, changes(100, volume = 0.2f, route = AudioRoute.UNKNOWN, initializing = true).size)
    }

    @Test fun volumeAndRouteChangesRefreshAffectedBands() {
        changes(100, initializing = true)
        assertEquals(listOf(1, 2, 7, 8), changes(100, volume = 1f))
        assertEquals(10, changes(100, route = AudioRoute.WIRED, initializing = true).size)
        for (mb in 150..700 step 50) {
            assertEquals(emptyList<Int>(), changes(mb, route = AudioRoute.WIRED))
        }
        assertEquals(10, changes(700, route = AudioRoute.WIRED, initializing = true).size)
    }
}
