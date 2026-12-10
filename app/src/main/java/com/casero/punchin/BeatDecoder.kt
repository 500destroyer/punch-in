package com.casero.punchin

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Decodifica MP3/M4A/OGG/WAV... a PCM 16 bit estéreo a la frecuencia pedida. */
object BeatDecoder {
    const val MAX_SECONDS = 12 * 60

    fun decode(ctx: Context, uri: Uri, targetRate: Int, progress: (Float) -> Unit): ShortArray {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var trackIdx = -1
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("audio/")) { trackIdx = i; break }
        }
        if (trackIdx < 0) { ex.release(); throw IllegalArgumentException("El archivo no tiene audio") }
        ex.selectTrack(trackIdx)
        val inFmt = ex.getTrackFormat(trackIdx)
        val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
        val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
        if (durUs > MAX_SECONDS * 1_000_000L) { ex.release(); throw IllegalArgumentException("El beat es demasiado largo (máx. 12 min)") }

        var srcRate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmEnc = AudioFormat.ENCODING_PCM_16BIT

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inFmt, null, null, 0)
        codec.start()
        val est = if (durUs > 0) ((durUs / 1e6) * srcRate * channels * 1.05).toInt() else 1 shl 22
        val buf = ShortBuf(est)
        val info = MediaCodec.BufferInfo()
        var inEos = false
        var outEos = false
        var tmp = ShortArray(0)
        var ftmp = FloatArray(0)
        try {
            while (!outEos) {
                if (!inEos) {
                    val ii = codec.dequeueInputBuffer(5000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inEos = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            if (durUs > 0) progress((ex.sampleTime.toFloat() / durUs).coerceIn(0f, 1f) * 0.9f)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 5000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcmEnc = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    ob.position(info.offset); ob.limit(info.offset + info.size)
                    ob.order(ByteOrder.nativeOrder())
                    if (pcmEnc == AudioFormat.ENCODING_PCM_FLOAT) {
                        val fb = ob.asFloatBuffer()
                        val n = fb.remaining()
                        if (ftmp.size < n) ftmp = FloatArray(n)
                        fb.get(ftmp, 0, n)
                        buf.ensure(n)
                        for (k in 0 until n) buf.a[buf.n++] = (ftmp[k].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                    } else {
                        val sb = ob.asShortBuffer()
                        val n = sb.remaining()
                        if (tmp.size < n) tmp = ShortArray(n)
                        sb.get(tmp, 0, n)
                        buf.add(tmp, 0, n)
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                    if (buf.n / maxOf(1, channels) > MAX_SECONDS.toLong() * srcRate) outEos = true
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            ex.release()
        }
        if (buf.n == 0) throw IllegalArgumentException("No se pudo decodificar el audio")

        // a estéreo
        val frames = buf.n / channels
        val stereo = ShortArray(frames * 2)
        val a = buf.a
        when (channels) {
            1 -> for (i in 0 until frames) { stereo[2 * i] = a[i]; stereo[2 * i + 1] = a[i] }
            else -> for (i in 0 until frames) { stereo[2 * i] = a[i * channels]; stereo[2 * i + 1] = a[i * channels + 1] }
        }
        progress(0.95f)
        return if (srcRate == targetRate) stereo else resample(stereo, srcRate, targetRate)
    }

    /** Remuestreo lineal (calidad suficiente para bocetos). */
    fun resample(src: ShortArray, from: Int, to: Int): ShortArray {
        val inFrames = src.size / 2
        val outFrames = (inFrames.toLong() * to / from).toInt()
        val out = ShortArray(outFrames * 2)
        val step = from.toDouble() / to
        for (j in 0 until outFrames) {
            val pos = j * step
            val i = pos.toInt()
            val f = (pos - i).toFloat()
            val i2 = minOf(i + 1, inFrames - 1)
            out[2 * j] = (src[2 * i] * (1 - f) + src[2 * i2] * f).toInt().toShort()
            out[2 * j + 1] = (src[2 * i + 1] * (1 - f) + src[2 * i2 + 1] * f).toInt().toShort()
        }
        return out
    }
}
