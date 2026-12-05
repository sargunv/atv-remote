package dev.sargunv.atvremote.data

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Captures 16 kHz mono PCM from the Android microphone and encodes raw 20 ms (`320`-sample) Opus
 * packets via Android's built-in `audio/opus` `MediaCodec`, matching Apple `RPSiriSession`'s
 * `kAudioFormatOpus` stream (`16000 Hz`, 1 ch, `320` frames/packet) for Companion `_siA`.
 */
class SiriVoiceStreamer {
  @SuppressLint("MissingPermission")
  suspend fun stream(
    onPacket: (opusBytes: ByteArray, gain: Float) -> Unit,
    onMaxDurationReached: () -> Unit = {},
  ) =
    withContext(Dispatchers.IO) {
      val minBuf =
        AudioRecord.getMinBufferSize(
          SAMPLE_RATE_HZ,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
        )
      if (minBuf <= 0) {
        Log.w(TAG, "AudioRecord unsupported for 16 kHz mono PCM (minBuf=$minBuf)")
        return@withContext
      }

      val bufferSize = maxOf(minBuf * 2, FRAME_BYTES * 8)
      val recorder =
        AudioRecord(
          MediaRecorder.AudioSource.VOICE_RECOGNITION,
          SAMPLE_RATE_HZ,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
          bufferSize,
        )
      if (recorder.state != AudioRecord.STATE_INITIALIZED) {
        recorder.release()
        Log.w(TAG, "AudioRecord failed to initialize")
        return@withContext
      }

      var codec: MediaCodec? = null
      try {
        val format =
          MediaFormat.createAudioFormat(
              MediaFormat.MIMETYPE_AUDIO_OPUS,
              SAMPLE_RATE_HZ,
              CHANNEL_COUNT,
            )
            .apply {
              setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE_BPS)
              setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES * 2)
            }
        codec =
          MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
          }

        recorder.startRecording()

        val pcmShorts = ShortArray(FRAME_SAMPLES)
        val pcmBytes = ByteArray(FRAME_BYTES)
        val shortBuffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val bufferInfo = MediaCodec.BufferInfo()
        val pendingGains = ArrayDeque<Float>()
        var presentationTimeUs = 0L
        var framesCaptured = 0

        while (currentCoroutineContext().isActive && framesCaptured < MAX_FRAMES) {
          val read = readFullFrame(recorder, pcmShorts)
          if (read <= 0) break

          val gain = computeLinearRms(pcmShorts, read)
          shortBuffer.clear()
          shortBuffer.put(pcmShorts, 0, read)
          val byteCount = read * 2

          val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
          if (inIdx >= 0) {
            val inBuf = codec.getInputBuffer(inIdx)
            if (inBuf != null) {
              inBuf.clear()
              inBuf.put(pcmBytes, 0, byteCount)
              codec.queueInputBuffer(inIdx, 0, byteCount, presentationTimeUs, 0)
              pendingGains.addLast(gain)
              presentationTimeUs += FRAME_DURATION_US
              framesCaptured++
            }
          }

          drainEncodedPackets(codec, bufferInfo, pendingGains, onPacket)
        }

        if (framesCaptured >= MAX_FRAMES) {
          onMaxDurationReached()
        }
      } catch (ex: CancellationException) {
        throw ex
      } catch (ex: Exception) {
        Log.w(TAG, "Siri voice streaming error", ex)
      } finally {
        // Release everything even if one step fails, such as stop() on a recorder that never
        // started.
        quietly { recorder.stop() }
        quietly { recorder.release() }
        quietly { codec?.stop() }
        quietly { codec?.release() }
      }
    }

  private fun readFullFrame(recorder: AudioRecord, dest: ShortArray): Int {
    var total = 0
    while (total < dest.size) {
      val n = recorder.read(dest, total, dest.size - total)
      if (n <= 0) return if (total > 0) total else n
      total += n
    }
    return total
  }

  private fun drainEncodedPackets(
    codec: MediaCodec,
    info: MediaCodec.BufferInfo,
    pendingGains: ArrayDeque<Float>,
    onPacket: (ByteArray, Float) -> Unit,
  ) {
    while (true) {
      val outIdx = codec.dequeueOutputBuffer(info, 0L)
      if (outIdx < 0) break
      try {
        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        if (!isConfig && info.size > 0) {
          val outBuf = codec.getOutputBuffer(outIdx)
          if (outBuf != null) {
            outBuf.position(info.offset)
            outBuf.limit(info.offset + info.size)
            val packet = ByteArray(info.size)
            outBuf.get(packet)
            val gain = pendingGains.removeFirstOrNull() ?: 0f
            onPacket(packet, gain)
          }
        }
      } finally {
        codec.releaseOutputBuffer(outIdx, false)
      }
    }
  }

  companion object {
    private const val TAG = "SiriVoiceStreamer"
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNEL_COUNT = 1
    const val FRAME_SAMPLES =
      320 // 20 ms at 16 kHz (matches RPSiriSession mFramesPerPacket = 0x140)
    const val FRAME_BYTES = FRAME_SAMPLES * 2
    const val FRAME_DURATION_US = 20_000L
    const val BIT_RATE_BPS = 32_000
    private const val CODEC_TIMEOUT_US = 10_000L
    private const val MAX_FRAMES = 1_500 // 30 seconds safety cap

    internal fun computeLinearRms(samples: ShortArray, count: Int = samples.size): Float {
      if (count <= 0) return 0f
      var sumSq = 0.0
      for (i in 0 until count) {
        val normalized = samples[i] / 32768.0
        sumSq += normalized * normalized
      }
      return sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
    }
  }
}

private inline fun quietly(block: () -> Unit) {
  try {
    block()
  } catch (_: Exception) {}
}
