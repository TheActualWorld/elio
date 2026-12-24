package dev.world.miniaimp.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time Media3 PCM AudioProcessor providing exact desktop Elio DSP parity:
 * - 20-band Peaking Biquad Equalizer (31 Hz .. 22 kHz, Q=2.4) + Preamp (-15..+15 dB)
 * - Bass Boost low-shelf (95 Hz, up to +14 dB)
 * - Stereo Enhancer (M/S width), Voice Remover (M/S side-only), Stereo Balance
 * - Auto-Normalize smooth RMS AGC + Soft Limiter (ASC-style 5ms/350ms ceiling @ 0.98)
 * - Live 32-band log-spaced Hann FFT spectrum analyzer (38 Hz .. 15.5 kHz)
 */
@UnstableApi
object ElioDspProcessor : BaseAudioProcessor() {

    private val _fftBands = MutableStateFlow(FloatArray(32))
    val fftBands: StateFlow<FloatArray> = _fftBands.asStateFlow()

    @Volatile var eqEnabled: Boolean = false
    @Volatile var eqPreampDb: Float = 0f
    @Volatile var eqBands: FloatArray = FloatArray(20)
    @Volatile var bassPercent: Float = 0f
    @Volatile var stereoEnhancerPercent: Float = 0f
    @Volatile var voiceRemover: Boolean = false
    @Volatile var balance: Float = 0f
    @Volatile var autoNormalize: Boolean = false
    @Volatile var softLimiter: Boolean = true
    @Volatile var liveFftEnabled: Boolean = true

    @Volatile private var coeffsDirty: Boolean = true

    // Biquad states: 20 EQ bands + 1 Bass shelf, 2 channels max (L=0, R=1)
    private val b0 = DoubleArray(21)
    private val b1 = DoubleArray(21)
    private val b2 = DoubleArray(21)
    private val a1 = DoubleArray(21)
    private val a2 = DoubleArray(21)
    private val activeFilter = BooleanArray(21)

    private val z1L = DoubleArray(21)
    private val z2L = DoubleArray(21)
    private val z1R = DoubleArray(21)
    private val z2R = DoubleArray(21)

    private var limiterGain: Double = 1.0
    private var autoNormGain: Double = 1.0
    private var rmsEnergy: Double = 0.1

    // FFT ring buffer (1024 samples)
    private const val FFT_N = 1024
    private val fftRing = FloatArray(FFT_N)
    private var fftWritePos = 0
    private var samplesSinceFft = 0
    private val fftRe = DoubleArray(FFT_N)
    private val fftIm = DoubleArray(FFT_N)
    private val hannWindow = DoubleArray(FFT_N) { i ->
        0.5 * (1.0 - cos(2.0 * PI * i / (FFT_N - 1)))
    }
    private val smoothedSpectrum = FloatArray(32)

    fun updateParams(
        eqEnabled: Boolean,
        preampDb: Float,
        bands: List<Float>,
        bassPercent: Float,
        stereoEnhancerPercent: Float,
        voiceRemover: Boolean,
        balance: Float,
        autoNormalize: Boolean,
        softLimiter: Boolean,
    ) {
        this.eqEnabled = eqEnabled
        this.eqPreampDb = preampDb.coerceIn(-15f, 15f)
        val arr = FloatArray(20)
        for (i in 0 until 20) arr[i] = (bands.getOrNull(i) ?: 0f).coerceIn(-15f, 15f)
        this.eqBands = arr
        this.bassPercent = bassPercent.coerceIn(0f, 100f)
        this.stereoEnhancerPercent = stereoEnhancerPercent.coerceIn(0f, 100f)
        this.voiceRemover = voiceRemover
        this.balance = balance.coerceIn(-100f, 100f)
        this.autoNormalize = autoNormalize
        this.softLimiter = softLimiter
        this.coeffsDirty = true
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioFormat.NOT_SET
        }
        coeffsDirty = true
        return inputAudioFormat
    }

    override fun isActive(): Boolean {
        return inputAudioFormat != AudioFormat.NOT_SET
    }

    private fun recomputeCoefficients(sampleRate: Int) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val maxFreq = sr * 0.46
        val bands = eqBands
        val eqOn = eqEnabled

        for (i in 0 until 20) {
            val gainDb = if (eqOn) bands[i].toDouble() else 0.0
            val freq = ElioAudioEffects.EQ_FREQS[i].toDouble()
            if (!eqOn || abs(gainDb) < 0.05 || freq >= maxFreq) {
                activeFilter[i] = false
                continue
            }
            activeFilter[i] = true
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * 2.4) // Q = 2.4 matching desktop mpv_engine
            val a0 = 1.0 + alpha / a
            b0[i] = (1.0 + alpha * a) / a0
            b1[i] = (-2.0 * cosW0) / a0
            b2[i] = (1.0 - alpha * a) / a0
            a1[i] = (-2.0 * cosW0) / a0
            a2[i] = (1.0 - alpha / a) / a0
        }

        // Index 20: Low-shelf Bass Boost at 95 Hz
        val bassDb = (bassPercent / 100.0) * 14.0
        if (bassDb < 0.05) {
            activeFilter[20] = false
        } else {
            activeFilter[20] = true
            val a = 10.0.pow(bassDb / 40.0)
            val w0 = 2.0 * PI * 95.0 / sr
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val s = 0.75
            val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0[20] = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1[20] = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            b2[20] = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1[20] = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            a2[20] = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }
        coeffsDirty = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val fmt = inputAudioFormat
        val channels = fmt.channelCount
        val sr = fmt.sampleRate.coerceAtLeast(8000)
        val isFloat = fmt.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = channels * bytesPerSample
        val frameCount = remaining / frameBytes
        if (frameCount <= 0) return

        if (coeffsDirty) recomputeCoefficients(sr)

        val outBuf = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        outBuf.order(ByteOrder.LITTLE_ENDIAN)

        val preampGain = if (eqEnabled && abs(eqPreampDb) > 0.05f) {
            10.0.pow(eqPreampDb / 20.0)
        } else {
            1.0
        }
        val stereoM = 1.0 + (stereoEnhancerPercent / 100.0) * 2.2
        val bal = (balance / 100.0).coerceIn(-1.0, 1.0)
        val leftBalGain = if (bal > 0.0) 1.0 - bal else 1.0
        val rightBalGain = if (bal < 0.0) 1.0 + bal else 1.0

        // Limiter attack/release coeffs (5ms attack, 350ms release matching desktop alimiter asc=1)
        val attCoeff = 1.0 - kotlin.math.exp(-1.0 / (0.005 * sr))
        val relCoeff = 1.0 - kotlin.math.exp(-1.0 / (0.350 * sr))
        val normCoeff = 1.0 - kotlin.math.exp(-1.0 / (0.200 * sr))
        val limitCeil = 0.98

        val anyBiquad = activeFilter.any { it }
        val doStereo = channels == 2 && (voiceRemover || stereoEnhancerPercent > 0.5f || abs(balance) > 0.5f)
        val doNorm = autoNormalize
        val doLimit = softLimiter

        for (f in 0 until frameCount) {
            var l: Double
            var r: Double
            if (isFloat) {
                l = inputBuffer.float.toDouble()
                r = if (channels >= 2) inputBuffer.float.toDouble() else l
                for (c in 2 until channels) inputBuffer.float
            } else {
                l = inputBuffer.short.toDouble() / 32768.0
                r = if (channels >= 2) inputBuffer.short.toDouble() / 32768.0 else l
                for (c in 2 until channels) inputBuffer.short
            }

            // 1. Preamp
            if (preampGain != 1.0) {
                l *= preampGain
                r *= preampGain
            }

            // 2. 20-Band Biquad EQ + Bass Low-Shelf
            if (anyBiquad) {
                for (i in 0..20) {
                    if (!activeFilter[i]) continue
                    val yL = b0[i] * l + z1L[i]
                    z1L[i] = b1[i] * l - a1[i] * yL + z2L[i]
                    z2L[i] = b2[i] * l - a2[i] * yL
                    l = yL

                    if (channels >= 2) {
                        val yR = b0[i] * r + z1R[i]
                        z1R[i] = b1[i] * r - a1[i] * yR + z2R[i]
                        z2R[i] = b2[i] * r - a2[i] * yR
                        r = yR
                    } else {
                        r = l
                    }
                }
            }

            // 3. Stereo FX (Voice Remover / Stereo Enhancer / Balance)
            if (doStereo) {
                if (voiceRemover) {
                    val side = (l - r) * 0.5
                    l = side
                    r = -side
                }
                if (stereoEnhancerPercent > 0.5f) {
                    val mid = 0.5 * (l + r)
                    val side = 0.5 * (l - r) * stereoM
                    l = mid + side
                    r = mid - side
                }
                if (abs(balance) > 0.5f) {
                    l *= leftBalGain
                    r *= rightBalGain
                }
            }

            // 4. Auto-Normalize smooth RMS AGC
            if (doNorm) {
                val sq = 0.5 * (l * l + r * r)
                rmsEnergy += normCoeff * (sq - rmsEnergy)
                val rms = sqrt(max(rmsEnergy, 1e-6))
                val targetGain = (0.28 / rms).coerceIn(0.35, 3.5)
                autoNormGain += normCoeff * (targetGain - autoNormGain)
                l *= autoNormGain
                r *= autoNormGain
            }

            // 5. Transparent Smooth Soft Limiter (prevents clipping & 50ms pumping)
            if (doLimit) {
                val peak = max(abs(l), abs(r))
                val needed = if (peak > limitCeil) limitCeil / peak else 1.0
                limiterGain += if (needed < limiterGain) {
                    attCoeff * (needed - limiterGain)
                } else {
                    relCoeff * (needed - limiterGain)
                }
                l *= limiterGain
                r *= limiterGain
            }

            // Hard safety clamp at [-1, 1]
            val outL = l.coerceIn(-1.0, 1.0)
            val outR = r.coerceIn(-1.0, 1.0)

            // Feed live FFT ring buffer
            if (liveFftEnabled) {
                val mono = (0.5 * (outL + outR)).toFloat()
                fftRing[fftWritePos] = mono
                fftWritePos = (fftWritePos + 1) and (FFT_N - 1)
                samplesSinceFft++
                if (samplesSinceFft >= sr / 30) {
                    samplesSinceFft = 0
                    computeSpectrum(sr)
                }
            }

            if (isFloat) {
                outBuf.putFloat(outL.toFloat())
                if (channels >= 2) outBuf.putFloat(outR.toFloat())
                for (c in 2 until channels) outBuf.putFloat(outL.toFloat())
            } else {
                outBuf.putShort((outL * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                if (channels >= 2) outBuf.putShort((outR * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
                for (c in 2 until channels) outBuf.putShort((outL * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        outBuf.flip()
    }

    private fun computeSpectrum(sampleRate: Int) {
        var idx = fftWritePos
        for (i in 0 until FFT_N) {
            fftRe[i] = fftRing[idx].toDouble() * hannWindow[i]
            fftIm[i] = 0.0
            idx = (idx + 1) and (FFT_N - 1)
        }
        // In-place radix-2 Cooley-Tukey FFT
        var j = 0
        for (i in 1 until FFT_N) {
            var bit = FFT_N shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = fftRe[i]; fftRe[i] = fftRe[j]; fftRe[j] = tr
                val ti = fftIm[i]; fftIm[i] = fftIm[j]; fftIm[j] = ti
            }
        }
        var len = 2
        while (len <= FFT_N) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang)
            val wLenIm = sin(ang)
            var i = 0
            while (i < FFT_N) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until len / 2) {
                    val uRe = fftRe[i + k]
                    val uIm = fftIm[i + k]
                    val vRe = fftRe[i + k + len / 2] * wRe - fftIm[i + k + len / 2] * wIm
                    val vIm = fftRe[i + k + len / 2] * wIm + fftIm[i + k + len / 2] * wRe
                    fftRe[i + k] = uRe + vRe
                    fftIm[i + k] = uIm + vIm
                    fftRe[i + k + len / 2] = uRe - vRe
                    fftIm[i + k + len / 2] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }

        // Map 32 log-spaced bands (38 Hz .. 15.5 kHz) matching desktop audio_fft.py
        val minLog = ln(38.0)
        val maxLog = ln(min(15500.0, sampleRate * 0.45))
        val binHz = sampleRate.toDouble() / FFT_N
        val out = FloatArray(32)
        for (b in 0 until 32) {
            val fLo = kotlin.math.exp(minLog + (maxLog - minLog) * b / 32.0)
            val fHi = kotlin.math.exp(minLog + (maxLog - minLog) * (b + 1) / 32.0)
            val kLo = (fLo / binHz).toInt().coerceIn(1, FFT_N / 2 - 1)
            val kHi = max(kLo, (fHi / binHz).toInt().coerceIn(1, FFT_N / 2 - 1))
            var sumSq = 0.0
            for (k in kLo..kHi) {
                sumSq += fftRe[k] * fftRe[k] + fftIm[k] * fftIm[k]
            }
            val mag = sqrt(sumSq / (kHi - kLo + 1)) / (FFT_N * 0.25)
            val tilt = 1.0 + (b / 31.0) * 1.4
            val db = 20.0 * kotlin.math.log10(max(mag * tilt, 1e-5))
            val norm = ((db + 48.0) / 52.0).toFloat().coerceIn(0f, 1f)
            val prev = smoothedSpectrum[b]
            val sm = if (norm > prev) prev + 0.65f * (norm - prev) else prev + 0.24f * (norm - prev)
            smoothedSpectrum[b] = sm
            out[b] = sm
        }
        _fftBands.value = out
    }

    override fun onFlush() {
        z1L.fill(0.0); z2L.fill(0.0)
        z1R.fill(0.0); z2R.fill(0.0)
        limiterGain = 1.0
        autoNormGain = 1.0
        rmsEnergy = 0.1
    }

    override fun onReset() {
        onFlush()
        fftRing.fill(0f)
        smoothedSpectrum.fill(0f)
        _fftBands.value = FloatArray(32)
    }
}
