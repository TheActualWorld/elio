package dev.world.miniaimp.audio

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Real-time Android AudioFX pipeline mirroring desktop Elio/AIMP Sound Effects:
 * 20-band Equalizer curve + Preamp + 24 AIMP presets + BassBoost + Virtualizer + Reverb.
 */
object ElioAudioEffects {
    val EQ_FREQS: IntArray = intArrayOf(
        31, 43, 63, 87, 125, 175, 250, 350, 500, 700,
        1000, 1400, 2000, 2800, 4000, 5600, 8000, 11200, 16000, 22000,
    )

    val EQ_LABELS: List<String> = listOf(
        "31", "43", "63", "87", "125", "175", "250", "350", "500", "700",
        "1.0k", "1.4k", "2.0k", "2.8k", "4.0k", "5.6k", "8.0k", "11.2k", "16k", "22k",
    )

    val REVERB_PRESETS: List<Pair<Int, String>> = listOf(
        PresetReverb.PRESET_NONE.toInt() to "None",
        PresetReverb.PRESET_SMALLROOM.toInt() to "Small Room",
        PresetReverb.PRESET_MEDIUMROOM.toInt() to "Medium Room",
        PresetReverb.PRESET_LARGEROOM.toInt() to "Large Room",
        PresetReverb.PRESET_MEDIUMHALL.toInt() to "Medium Hall",
        PresetReverb.PRESET_LARGEHALL.toInt() to "Large Hall",
        PresetReverb.PRESET_PLATE.toInt() to "Plate",
    )

    private fun interp10To20(v10: DoubleArray): List<Float> {
        val out = ArrayList<Float>(20)
        for (i in 0 until 10) {
            out += ((v10[i] * 10.0).roundToInt() / 10.0).toFloat()
            if (i < 9) {
                val mid = (v10[i] + v10[i + 1]) / 2.0
                out += ((mid * 10.0).roundToInt() / 10.0).toFloat()
            } else {
                out += ((v10[9] * 10.0).roundToInt() / 10.0).toFloat()
            }
        }
        return out
    }

    val DEFAULT_EQ_PRESETS: LinkedHashMap<String, Pair<Float, List<Float>>> = linkedMapOf(
        "Flat" to (0f to List(20) { 0f }),
        "Alternative" to (0f to interp10To20(doubleArrayOf(3.0, 2.0, 0.0, -1.5, -2.0, 0.5, 2.5, 3.5, 4.0, 3.0))),
        "Ballad" to (0f to interp10To20(doubleArrayOf(3.5, 2.5, 1.5, 0.0, -1.5, -1.0, 1.5, 2.5, 3.0, 2.0))),
        "Classic" to (0f to interp10To20(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -3.5, -3.5, -3.5, -5.0))),
        "Club" to (0f to interp10To20(doubleArrayOf(0.0, 0.0, 3.0, 4.0, 4.0, 4.0, 2.5, 0.0, 0.0, 0.0))),
        "Dance" to (-1f to interp10To20(doubleArrayOf(6.0, 4.5, 1.5, 0.0, 0.0, -3.5, -4.5, -4.5, 0.0, 0.0))),
        "Full Bass" to (-2f to interp10To20(doubleArrayOf(6.5, 6.5, 6.5, 4.0, 1.5, -2.5, -5.0, -6.0, -6.5, -6.5))),
        "Full Bass & Treble" to (-1.5f to interp10To20(doubleArrayOf(4.5, 3.5, 0.0, -4.5, -3.0, 1.0, 5.0, 6.5, 7.0, 7.0))),
        "Full Treble" to (-1.5f to interp10To20(doubleArrayOf(-6.0, -6.0, -6.0, -2.5, 1.5, 6.5, 9.0, 9.0, 9.0, 9.5))),
        "Headphones" to (2.5f to listOf(1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, -0.8f, -2.0f, -4.0f, -3.8f, -3.5f, -2.5f, -1.8f, -1.0f, 0.0f, 0.5f, 1.0f, 2.0f, 4.5f, 4.5f)),
        "Heavy Metal" to (-1f to interp10To20(doubleArrayOf(4.5, 2.5, 0.0, -2.5, -1.5, 1.5, 4.0, 5.5, 4.5, 2.5))),
        "Hip-Hop" to (-1f to interp10To20(doubleArrayOf(5.5, 4.5, 1.5, 3.0, -1.5, -1.5, 1.5, -1.0, 2.5, 3.5))),
        "Industrial" to (-0.5f to interp10To20(doubleArrayOf(3.5, 2.0, 0.0, -1.5, 2.0, 1.0, 2.5, 3.5, 4.0, 2.0))),
        "Jazz" to (0f to interp10To20(doubleArrayOf(4.0, 3.0, 1.5, 2.0, -1.5, -1.5, 0.0, 1.5, 3.0, 4.0))),
        "Large hall" to (0f to interp10To20(doubleArrayOf(6.5, 6.5, 3.5, 3.5, 0.0, -3.0, -3.0, -3.0, 0.0, 0.0))),
        "Live" to (0f to interp10To20(doubleArrayOf(-3.0, 0.0, 2.5, 3.5, 3.5, 3.5, 2.5, 2.0, 1.5, 1.5))),
        "Party" to (0f to interp10To20(doubleArrayOf(4.5, 4.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 4.5, 4.5))),
        "Pop" to (0f to interp10To20(doubleArrayOf(-1.5, 3.0, 4.5, 5.0, 3.5, -1.0, -1.5, -1.5, -1.0, -1.0))),
        "Reggae" to (0f to interp10To20(doubleArrayOf(0.0, 0.0, -0.5, -3.5, 0.0, 4.0, 4.0, 0.0, 0.0, 0.0))),
        "Rock" to (-0.5f to interp10To20(doubleArrayOf(5.0, 3.0, -3.5, -5.0, -2.0, 2.5, 5.5, 6.5, 6.5, 6.5))),
        "Ska" to (0f to interp10To20(doubleArrayOf(-1.5, -3.0, -2.5, -0.5, 2.5, 3.5, 5.5, 6.0, 6.5, 6.0))),
        "Soft" to (0f to interp10To20(doubleArrayOf(3.0, 1.0, -1.0, -1.5, -1.0, 2.5, 5.0, 6.0, 6.5, 7.0))),
        "Soft Rock" to (0f to interp10To20(doubleArrayOf(2.5, 2.5, 1.5, -0.5, -2.5, -3.5, -2.0, -0.5, 1.5, 5.5))),
        "Techno" to (-1f to interp10To20(doubleArrayOf(5.0, 3.5, 0.0, -3.5, -3.0, 0.0, 5.0, 6.0, 6.0, 5.5))),
    )

    private var currentSessionId: Int = 0
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var reverb: PresetReverb? = null

    private var lastEqEnabled: Boolean = false
    private var lastPreampDb: Float = 0f
    private var lastBands: List<Float> = List(20) { 0f }
    private var lastBassBoost: Int = 0
    private var lastVirtualizer: Int = 0
    private var lastReverbPreset: Int = 0

    @Synchronized
    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == currentSessionId) return
        releaseEffects()
        currentSessionId = audioSessionId
        runCatching { eq = Equalizer(0, audioSessionId) }
        runCatching { bass = BassBoost(0, audioSessionId) }
        runCatching { virt = Virtualizer(0, audioSessionId) }
        runCatching { loudness = LoudnessEnhancer(audioSessionId) }
        runCatching { reverb = PresetReverb(0, audioSessionId) }
        applyLocked()
    }

    @Synchronized
    fun apply(
        eqEnabled: Boolean,
        preampDb: Float,
        bands: List<Float>,
        bassBoost: Int,
        virtualizer: Int,
        reverbPreset: Int,
        stereoEnhancer: Int = virtualizer / 10,
        voiceRemover: Boolean = false,
        balance: Float = 0f,
        autoNormalize: Boolean = false,
        softLimiter: Boolean = true,
    ) {
        lastEqEnabled = eqEnabled
        lastPreampDb = preampDb
        lastBands = (bands + List(20) { 0f }).take(20)
        lastBassBoost = bassBoost.coerceIn(0, 1000)
        lastVirtualizer = virtualizer.coerceIn(0, 1000)
        lastReverbPreset = reverbPreset
        ElioDspProcessor.updateParams(
            eqEnabled = lastEqEnabled,
            preampDb = lastPreampDb,
            bands = lastBands,
            bassPercent = (lastBassBoost / 10f).coerceIn(0f, 100f),
            stereoEnhancerPercent = stereoEnhancer.toFloat().coerceIn(0f, 100f),
            voiceRemover = voiceRemover,
            balance = balance,
            autoNormalize = autoNormalize,
            softLimiter = softLimiter,
        )
        applyLocked()
    }

    private fun sample20BandAtHz(hz: Double, bands: List<Float>): Float {
        if (hz <= EQ_FREQS.first()) return bands[0]
        if (hz >= EQ_FREQS.last()) return bands[19]
        val logHz = ln(hz)
        for (i in 0 until 19) {
            val f0 = EQ_FREQS[i].toDouble()
            val f1 = EQ_FREQS[i + 1].toDouble()
            if (hz in f0..f1) {
                val t = ((logHz - ln(f0)) / (ln(f1) - ln(f0))).toFloat()
                return bands[i] + (bands[i + 1] - bands[i]) * t
            }
        }
        return 0f
    }

    private fun applyLocked() {
        // EQ, Preamp, BassBoost, Stereo Enhancer, Voice Remover, Balance, Auto-Normalize,
        // and Soft Limiter are all handled in 32-bit float PCM by ElioDspProcessor.
        // Disable hardware Equalizer/Loudness/BassBoost/Virtualizer to avoid double-processing.
        runCatching { eq?.enabled = false }
        runCatching { loudness?.enabled = false }
        runCatching { bass?.enabled = false }
        runCatching { virt?.enabled = false }

        reverb?.let { r ->
            runCatching {
                val on = lastReverbPreset > 0
                r.enabled = on
                if (on) {
                    r.preset = lastReverbPreset.toShort()
                }
            }
        }
    }

    @Synchronized
    fun release() {
        releaseEffects()
        currentSessionId = 0
    }

    private fun releaseEffects() {
        runCatching { eq?.release() }; eq = null
        runCatching { bass?.release() }; bass = null
        runCatching { virt?.release() }; virt = null
        runCatching { loudness?.release() }; loudness = null
        runCatching { reverb?.release() }; reverb = null
    }
}
