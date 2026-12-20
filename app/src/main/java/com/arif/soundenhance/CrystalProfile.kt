package com.arif.soundenhance

internal enum class CrystalProfile(val gains: List<Float>) {
    // Nominal centers in Hz: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k.
    SPEAKER(listOf(-6f, -3f, 1f, -1.5f, -0.5f, 0f, 1f, 1f, 0.5f, 0f)),
    HEADPHONES(listOf(0.5f, 1.5f, 2f, -1f, -0.5f, 0f, 1f, 1.5f, 0.5f, 1f));

    private val headroom = gains.max()

    // Ease bass demand on the phone above +2 dB. Retain the 125 Hz kick
    // while keeping deep bass from driving the full-band limiter as hard.
    fun bandGain(index: Int, boostMb: Int, mediaVolume: Float = 0.5f): Float {
        // The volume index is a proxy for playback level, not a measurement of SPL.
        val quiet = ((0.4f - mediaVolume) / 0.4f).coerceIn(0f, 1f)
        val loud = ((mediaVolume - 0.7f) / 0.3f).coerceIn(0f, 1f)
        val base = gains[index] + when (index) {
            1 -> if (this == SPEAKER) -loud else 0.5f * quiet
            2 -> if (this == SPEAKER) -0.5f * loud else 0f
            5 -> if (this == SPEAKER) 0.5f * quiet else 0f
            6 -> if (this == HEADPHONES) 0.5f * quiet else 0f
            7, 8 -> -0.5f * loud
            else -> 0f
        }
        if (this != SPEAKER || boostMb <= 200) return base
        val amount = (boostMb - 200).coerceAtMost(300) / 300f
        return when (index) {
            0 -> base - 3f * amount
            1 -> base - 2f * amount
            else -> base
        }
    }

    // Reserve headroom for the highest EQ band before adding user gain.
    fun inputGain(boostMb: Int): Float = boostMb / 100f - headroom

    companion object {
        // DynamicsProcessing uses band boundaries. Split octaves at their geometric mean.
        val upperHz = listOf(44f, 88f, 177f, 354f, 707f, 1414f, 2828f, 5657f, 11314f, 20000f)
    }
}

// Owned by the audio worker. A new effect or output must receive every band.
internal class AppliedBands {
    @PublishedApi internal val gains = FloatArray(CrystalProfile.upperHz.size) { Float.NaN }

    inline fun update(
        profile: CrystalProfile,
        gainMb: Int,
        volume: Float,
        initializing: Boolean,
        send: (Int, Float) -> Unit,
    ) {
        for (index in profile.gains.indices) {
            val gain = profile.bandGain(index, gainMb, volume)
            if (!initializing && gain == gains[index]) continue
            send(index, gain)
            gains[index] = gain
        }
    }
}
