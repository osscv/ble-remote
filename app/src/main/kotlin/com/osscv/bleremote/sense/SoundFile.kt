package com.osscv.bleremote.sense

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.WorkerThread
import com.osscv.bleremote.core.LoudnessCurve
import com.osscv.bleremote.core.tr
import java.io.IOException
import java.nio.ByteOrder

/** Reads the sound of a video or audio file, as loudness over time. Nothing is copied or sent. */
object SoundFile {

    class NoSound : IOException()

    /**
     * Blocking; much faster than playing. [onProgress] gets 0..1; [cancelled] is asked often.
     * Throws [NoSound] when the file has no sound track, or an IOException if it cannot be read.
     */
    @WorkerThread
    fun loudness(context: Context, uri: Uri, onProgress: (Float) -> Unit, cancelled: () -> Boolean): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val index = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw NoSound()
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs > MAX_US) throw IOException(tr("The file is longer than four hours"))
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            return decode(extractor, codec, format, durationUs, onProgress, cancelled)
        } catch (e: IllegalStateException) { // Includes MediaCodec.CodecException.
            throw IOException(tr("This phone cannot read the sound of that file"), e)
        } catch (e: IllegalArgumentException) {
            throw IOException(tr("This phone cannot read that file"), e)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    private fun decode(
        extractor: MediaExtractor,
        codec: MediaCodec,
        input: MediaFormat,
        durationUs: Long,
        onProgress: (Float) -> Unit,
        cancelled: () -> Boolean,
    ): FloatArray {
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var float = false
        var curve: LoudnessCurve? = null
        val info = MediaCodec.BufferInfo()
        var samples = ShortArray(0)
        var fed = false
        var lastPercent = -1
        while (true) {
            if (cancelled()) throw IOException(tr("Cancelled"))
            if (!fed) {
                val i = codec.dequeueInputBuffer(TIMEOUT_US)
                if (i >= 0) {
                    val size = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            } else if (o >= 0) {
                val buffer = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                buffer.position(info.offset).limit(info.offset + info.size)
                val count = info.size / if (float) 4 else 2
                if (samples.size < count) samples = ShortArray(count)
                if (float) {
                    val values = buffer.asFloatBuffer()
                    for (i in 0 until count) samples[i] = (values.get(i).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
                } else {
                    buffer.asShortBuffer().get(samples, 0, count)
                }
                codec.releaseOutputBuffer(o, false)
                (curve ?: LoudnessCurve(rate, channels).also { curve = it }).add(samples, count)
                if (durationUs > 0) {
                    val percent = (info.presentationTimeUs * 100 / durationUs).toInt()
                    if (percent != lastPercent) onProgress((percent / 100f).coerceIn(0f, 1f))
                    lastPercent = percent
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        return curve?.finish() ?: throw NoSound()
    }

    private const val TIMEOUT_US = 10_000L
    private const val MAX_US = 4L * 3_600 * 1_000_000
}
