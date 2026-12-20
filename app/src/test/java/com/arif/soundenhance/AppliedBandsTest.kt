package com.arif.soundenhance

import org.junit.Assert.assertEquals
import org.junit.Test

class AppliedBandsTest {
    private val bands = AppliedBands()

    private fun changes(
        mb: Int,
        volume: Float = 0.5f,
        profile: CrystalProfile = CrystalProfile.SPEAKER,
        initializing: Boolean = false,
    ) = buildList {
        bands.update(profile, mb, volume, initializing) { index, gain ->
            assertEquals(profile.bandGain(index, mb, volume), gain, 0f)
            add(index)
        }
    }

    @Test fun speakerRampOnlyWritesChangedBassBands() {
        assertEquals(10, changes(0, initializing = true).size)
        assertEquals(emptyList<Int>(), changes(200))
        assertEquals(listOf(0, 1), changes(250))
        assertEquals(emptyList<Int>(), changes(250))
        assertEquals(listOf(0, 1), changes(200))
    }

    @Test fun volumeAndRouteChangesRefreshAffectedBands() {
        changes(100, initializing = true)
        assertEquals(listOf(1, 2, 7, 8), changes(100, volume = 1f))
        assertEquals(10, changes(100, profile = CrystalProfile.HEADPHONES, initializing = true).size)
        for (mb in 150..700 step 50) {
            assertEquals(emptyList<Int>(), changes(mb, profile = CrystalProfile.HEADPHONES))
        }
        assertEquals(10, changes(700, profile = CrystalProfile.HEADPHONES, initializing = true).size)
    }
}
