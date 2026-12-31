package com.arif.soundenhance

internal const val LIMITER_THRESHOLD_DB = -1f

internal enum class CrystalProfile(val gains: List<Float>) {
    // Nominal centers in Hz: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k.
    // Separate the 125 Hz kick from low-mid buildup. Keep vocal presence
    // below the peak budget and taper the upper bands to soften sibilance.
    SPEAKER(listOf(-6f, -3f, 1f, -2.5f, -1.25f, 0f, 0f, -0.5f, -1f, 0f)),
    HDMI(listOf(-2f, 0.5f, 2f, -1.5f, -0.75f, 0.75f, 1.5f, 0f, -0.75f, 0f)),
    HEADPHONES(listOf(0f, 1.25f, 2f, -1.5f, -0.75f, 0.5f, 1.5f, -0.25f, -0.75f, 0f));

    // At zero boost, align the strongest nominal band with the -1 dB limiter threshold.
    private val headroom = gains.max() - LIMITER_THRESHOLD_DB

    // Ease bass demand on small speakers above +2 dB. Retain the 125 Hz kick
    // while keeping deep bass from driving the full-band limiter as hard.
    fun bandGain(index: Int, boostMb: Int, mediaVolume: Float = 0.5f): Float {
        // The volume index is a proxy for playback level, not a measurement of SPL.
        val quiet = quietAmount(mediaVolume)
        val loud = ((mediaVolume - 0.7f) / 0.3f).coerceIn(0f, 1f)
        val base = gains[index] + when (index) {
            1 -> if (this == SPEAKER) -loud else 0.5f * quiet
            2 -> if (this == SPEAKER) -0.5f * loud else 0f
            5 -> if (this == SPEAKER) 0.5f * quiet else 0f
            6 -> if (this == SPEAKER) 0f else 0.5f * quiet
            7, 8 -> -1f * loud
            else -> 0f
        }
        if (this != SPEAKER || boostMb <= 200) return base
        val amount = speakerTrimAmount(boostMb)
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

private fun quietAmount(mediaVolume: Float) = ((0.4f - mediaVolume) / 0.4f).coerceIn(0f, 1f)

// Reach full trim at the speaker's +5 dB limit, keeping the kick and low mids in step.
private fun speakerTrimAmount(boostMb: Int) = (boostMb - 200).coerceIn(0, 300) / 300f

// Only a confirmed speaker gets the extra midrange lift and 125/250 Hz trim.
internal fun AudioRoute.bandGain(index: Int, boostMb: Int, mediaVolume: Float): Float {
    val gain = profile.bandGain(index, boostMb, mediaVolume)
    if (this != AudioRoute.SPEAKER || index < 2) return gain

    val lift = if (index >= 3) 1f - 0.5f * quietAmount(mediaVolume) else 0f
    val trim = if (index <= 3) speakerTrimAmount(boostMb) else 0f
    return gain + lift - trim
}

// Owned by the audio worker. A new effect or output must receive every band.
internal class AppliedBands {
    @PublishedApi internal val gains = FloatArray(CrystalProfile.upperHz.size) { Float.NaN }

    inline fun update(
        route: AudioRoute,
        gainMb: Int,
        volume: Float,
        initializing: Boolean,
        send: (Int, Float) -> Unit,
    ) {
        for (index in route.profile.gains.indices) {
            val gain = route.bandGain(index, gainMb, volume)
            if (!initializing && gain == gains[index]) continue
            send(index, gain)
            gains[index] = gain
        }
    }
}
