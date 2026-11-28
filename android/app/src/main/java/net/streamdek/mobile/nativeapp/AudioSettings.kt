package net.streamdek.mobile.nativeapp

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class AudioEnhancement(
  val enabled: Boolean = false,
  val preset: Int = 0,
  val boostDb: Float = 0.0f,
  val dialogue: Boolean = false,
  val normalize: Boolean = false,
  val bands: List<Float> = List(5) { 0.0f },
) {
  companion object {
    val frequencies: List<Int> = listOf(100, 300, 1000, 3000, 10000)

    fun preset(index: Int): AudioEnhancement = when (index) {
      1 -> AudioEnhancement(enabled = true, preset = 1, boostDb = 0.0f, dialogue = true, normalize = true)
      2 -> AudioEnhancement(enabled = true, preset = 2, boostDb = 0.0f, dialogue = false, normalize = false, bands = listOf(4.0f, 2.0f, 0.0f, 0.0f, 0.0f))
      3 -> AudioEnhancement(enabled = true, preset = 3, boostDb = 0.0f, dialogue = false, normalize = false, bands = listOf(1.0f, 0.0f, 1.0f, 1.0f, 0.0f))
      4 -> AudioEnhancement(enabled = true, preset = 4, boostDb = 0.0f, dialogue = true, normalize = true)
      else -> AudioEnhancement(enabled = true, preset = 0, boostDb = 0.0f, dialogue = false, normalize = false)
    }
  }

  fun effectiveBands(): List<Float> {
    val normalized = sanitize()
    return normalized.bands.mapIndexed { index, gain ->
      val adjusted = gain + if (dialogue && index == 3) 3.0f else 0.0f
      adjusted.coerceIn(-6.0f, 6.0f)
    }
  }

  fun sanitize(): AudioEnhancement {
    val safeBoost = if (boostDb.isNaN() || boostDb.isInfinite()) 0.0f else boostDb.coerceIn(0.0f, 6.0f)
    val safePreset = preset.coerceIn(0, 5)
    val safeBands = (0 until 5).map { index ->
      val v = bands.getOrNull(index) ?: 0.0f
      if (v.isNaN() || v.isInfinite()) 0.0f else v.coerceIn(-6.0f, 6.0f)
    }
    return copy(preset = safePreset, boostDb = safeBoost, bands = safeBands)
  }
}

internal class BiquadFilter(frequency: Double, sampleRate: Double, gainDb: Double) {
  private val a: Double = 10.0.pow(gainDb / 40.0)
  private val w0: Double = (min(frequency, 0.45 * sampleRate) * 2.0 * Math.PI) / sampleRate
  private val alpha: Double = kotlin.math.sin(w0) / 2.0
  private val b0: Double
  private val b1: Double
  private val b2: Double
  private val a1: Double
  private val a2: Double

  private var x1: Double = 0.0
  private var x2: Double = 0.0

  init {
    val a0 = (alpha / a) + 1.0
    b0 = ((alpha * a) + 1.0) / a0
    b1 = (-2.0 * kotlin.math.cos(w0)) / a0
    b2 = (1.0 - (alpha * a)) / a0
    a1 = b1
    a2 = (1.0 - (alpha / a)) / a0
  }

  fun process(input: Double): Double {
    val output = (b0 * input) + x1
    x1 = (b1 * input) - (a1 * output) + x2
    x2 = (b2 * input) - (a2 * output)
    return output
  }
}

@OptIn(UnstableApi::class)
class AudioEnhancerProcessor : BaseAudioProcessor() {
  @Volatile private var rawEnabled: Boolean = false
  @Volatile private var pcmSupported: Boolean = false
  @Volatile private var isConfigured: Boolean = false
  private var lastConfig: AudioEnhancement? = null
  private var envelopePeak: Double = 0.0
  @Volatile private var currentConfig: AudioEnhancement = AudioEnhancement()
  private var filters: Array<Array<BiquadFilter>> = emptyArray()
  private var currentGain: Double = 1.0
  private var sanitizedConfig: AudioEnhancement = AudioEnhancement()
  private var linearGain: Double = 1.0
  private val channelSamples: DoubleArray = DoubleArray(8)

  fun setConfig(config: AudioEnhancement) {
    currentConfig = config
  }

  fun isRawEnabled(): Boolean = rawEnabled

  fun isPcmSupported(): Boolean = pcmSupported

  fun isProcessorEnabled(): Boolean = pcmSupported

  fun setPcmSupported(supported: Boolean) {
    pcmSupported = supported
  }

  fun setRawEnabled(enabled: Boolean) {
    rawEnabled = enabled
  }

  override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
    val valid = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 1..8
    isConfigured = valid
    return if (valid) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    if (!inputBuffer.hasRemaining()) return
    val outputBuffer = replaceOutputBuffer(inputBuffer.remaining())
    val config = currentConfig
    if (!config.enabled) {
      outputBuffer.put(inputBuffer)
      outputBuffer.flip()
      return
    }

    val channels = inputAudioFormat.channelCount
    val sampleRate = inputAudioFormat.sampleRate
    if (config != lastConfig) {
      val sanitized = config.sanitize()
      sanitizedConfig = sanitized
      val effectiveGains = sanitized.effectiveBands()
      val newFilters = Array(channels) {
        val list = mutableListOf<BiquadFilter>()
        effectiveGains.forEachIndexed { i, gain ->
          if (gain != 0.0f) {
            val freq = AudioEnhancement.frequencies[i].toDouble()
            list.add(BiquadFilter(freq, sampleRate.toDouble(), gain.toDouble()))
          }
        }
        list.toTypedArray()
      }
      filters = newFilters
      linearGain = 10.0.pow(sanitized.boostDb.toDouble() / 20.0)
      lastConfig = config
    }

    val activeConfig = sanitizedConfig
    val decay = exp(-1.0 / (sampleRate.toDouble() * 0.15))
    while (inputBuffer.remaining() >= channels * 2) {
      var maxSample = 0.0
      for (ch in 0 until channels) {
        var sample = inputBuffer.short.toDouble() / 32768.0
        val chFilters = filters.getOrNull(ch) ?: emptyArray()
        for (filter in chFilters) {
          sample = filter.process(sample)
        }
        val boosted = sample * linearGain
        channelSamples[ch] = boosted
        maxSample = max(maxSample, kotlin.math.abs(boosted))
      }

      envelopePeak = max(maxSample, envelopePeak * decay)
      val threshold = if (activeConfig.preset == 4) 0.2 else 0.35
      val compGain = if (activeConfig.normalize) {
        if (envelopePeak > threshold) {
          val ratio = if (activeConfig.preset == 4) 6.0 else 3.0
          (threshold + ((envelopePeak - threshold) / ratio)) / envelopePeak
        } else 1.0
      } else 1.0

      val limiterGain = min(compGain, if (maxSample > 0.97) 0.97 / maxSample else 1.0)
      if (limiterGain >= currentGain) {
        currentGain += (limiterGain - currentGain) * (1.0 - decay)
      } else {
        currentGain = limiterGain
      }

      for (ch in 0 until channels) {
        val outVal = (channelSamples[ch] * currentGain * 32767.0).roundToInt().coerceIn(-32767, 32767).toShort()
        outputBuffer.putShort(outVal)
      }
    }
    outputBuffer.flip()
  }

  override fun onFlush() {
    lastConfig = null
    currentGain = 1.0
    envelopePeak = 0.0
  }

  override fun onReset() {
    isConfigured = false
    filters = emptyArray()
    lastConfig = null
  }
}

object LouderPlaybackAudio {
  val defaultBoost: AudioEnhancement = AudioEnhancement(
    enabled = true,
    preset = 0,
    boostDb = 3.0f,
    dialogue = false,
    normalize = false,
    bands = listOf(0.0f, 0.5f, 0.0f, 1.0f, 0.0f)
  )

  fun effective(manual: AudioEnhancement, louderPlaybackEnabled: Boolean): AudioEnhancement {
    return if (manual.enabled || !louderPlaybackEnabled) manual else defaultBoost
  }
}

class AudioSettings(context: Context) {
  private val prefs: SharedPreferences =
    context.applicationContext.getSharedPreferences("streamdek_native_app_settings", Context.MODE_PRIVATE)

  fun isLouderPlaybackEnabled(): Boolean = prefs.getBoolean("louder_playback", true)

  fun setLouderPlaybackEnabled(value: Boolean) {
    prefs.edit().putBoolean("louder_playback", value).apply()
  }

  fun getEnhancerConfig(): AudioEnhancement {
    val enabled = prefs.getBoolean("enhancer.enabled", false)
    val preset = prefs.getInt("enhancer.preset", 0)
    val boost = prefs.getFloat("enhancer.boost", 0.0f)
    val dialogue = prefs.getBoolean("enhancer.dialogue", false)
    val normalize = prefs.getBoolean("enhancer.normalize", false)
    val bands = (0 until 5).map { prefs.getFloat("enhancer.band.$it", 0.0f) }
    return AudioEnhancement(enabled, preset, boost, dialogue, normalize, bands).sanitize()
  }

  fun saveEnhancerConfig(config: AudioEnhancement) {
    val safe = config.sanitize()
    val editor = prefs.edit()
      .putBoolean("enhancer.enabled", safe.enabled)
      .putInt("enhancer.preset", safe.preset)
      .putFloat("enhancer.boost", safe.boostDb)
      .putBoolean("enhancer.dialogue", safe.dialogue)
      .putBoolean("enhancer.normalize", safe.normalize)
    safe.bands.forEachIndexed { i, band -> editor.putFloat("enhancer.band.$i", band) }
    editor.apply()
  }
}
