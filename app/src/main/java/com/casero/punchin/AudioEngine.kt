package com.casero.punchin

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import kotlin.math.abs

/**
 * Motor de audio: reproduce beat+voces con AudioTrack de baja latencia y graba con AudioRecord.
 * La alineación voz/beat no depende de la latencia: se calcula con las marcas de tiempo
 * de hardware de ambos streams (AudioTrack.getTimestamp / AudioRecord.getTimestamp).
 */
class AudioEngine(private val s: Session) {
    interface Listener {
        fun onPlaybackEnded()
        fun onTakeCommitted(t: Track, from: Int, to: Int)
    }

    var listener: Listener? = null
    var inputDevice: AudioDeviceInfo? = null
    /** Corrección manual en ms (+ = mueve la voz más tarde). */
    var manualOffsetMs = 0

    @Volatile var playing = false; private set
    @Volatile var recording = false; private set
    @Volatile var inputLevel = 0f; private set
    @Volatile var punchIn = 0; private set
    var cursor = 0

    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var playThread: Thread? = null
    @Volatile private var playStart = 0
    @Volatile private var playTs: LongArray? = null  // [framePos, nanoTime]
    @Volatile private var recSkipTrack = -1
    @Volatile private var recSkipFrom = Int.MAX_VALUE

    private var rec: AudioRecord? = null
    private var recThread: Thread? = null
    @Volatile private var recRun = false
    private var recBuf = ShortBuf(1 shl 20)
    @Volatile private var recTs: LongArray? = null
    private var recTrack: Track? = null
    private var posAtRecStart = 0
    var lastOffsetInfo = ""; private set

    /** Frame del beat que se está oyendo ahora. */
    fun position(): Int {
        val t = track
        if (!playing || t == null) return cursor
        val head = t.playbackHeadPosition.toLong() and 0xffffffffL
        return (playStart + head).toInt().coerceIn(0, s.lengthFrames)
    }

    fun play(from: Int) {
        if (playing) return
        val rate = s.sampleRate
        playStart = from.coerceIn(0, s.lengthFrames)
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuf * 2)
            .build()
        track = t
        playTs = null
        playing = true
        val th = Thread({ playLoop(t) }, "play")
        playThread = th
        th.start()
    }

    private fun playLoop(t: AudioTrack) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = 256
        val buf = ShortArray(chunk * 2)
        var pos = playStart
        val ts = AudioTimestamp()
        var written = 0L
        // pre-llenar antes de play() para arrancar limpio
        s.mix(pos, chunk, buf, recSkipTrack, recSkipFrom)
        t.write(buf, 0, buf.size); pos += chunk; written += chunk
        t.play()
        while (playing && pos < s.lengthFrames) {
            val n = minOf(chunk, s.lengthFrames - pos)
            s.mix(pos, n, buf, recSkipTrack, recSkipFrom)
            val w = t.write(buf, 0, n * 2)
            if (w < 0) break
            pos += n; written += n
            if (t.getTimestamp(ts) && ts.framePosition > 0) playTs = longArrayOf(ts.framePosition, ts.nanoTime)
        }
        if (playing) {
            // esperar a que suene lo último y avisar
            val limit = System.currentTimeMillis() + 2000
            while (playing && (t.playbackHeadPosition.toLong() and 0xffffffffL) < written && System.currentTimeMillis() < limit) {
                Thread.sleep(10)
            }
            if (playing) main.post { listener?.onPlaybackEnded() }
        }
    }

    /** Empieza a grabar sobre la pista [t] desde el frame [from] del beat (debe estar sonando o a punto). */
    @SuppressLint("MissingPermission")
    fun startRecording(t: Track, from: Int) {
        if (recording) return
        val rate = s.sampleRate
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_PERFORMANCE)
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(minBuf * 4, rate / 5 * 2))
            .build()
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            throw IllegalStateException("No se pudo abrir el micrófono")
        }
        inputDevice?.let { r.setPreferredDevice(it) }
        rec = r
        recTrack = t
        punchIn = from
        posAtRecStart = position()
        recBuf = ShortBuf(rate * 60)
        recTs = null
        recSkipTrack = t.id
        recSkipFrom = from
        recRun = true
        recording = true
        r.startRecording()
        val th = Thread({ recLoop(r) }, "rec")
        recThread = th
        th.start()
    }

    private fun recLoop(r: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = 240
        val buf = ShortArray(chunk)
        val ts = AudioTimestamp()
        var peak = 0
        var cnt = 0
        while (recRun) {
            val n = r.read(buf, 0, chunk)
            if (n <= 0) { if (n < 0) break else continue }
            recBuf.add(buf, 0, n)
            for (i in 0 until n) { val v = abs(buf[i].toInt()); if (v > peak) peak = v }
            if (++cnt % 8 == 0) { inputLevel = peak / 32768f; peak = 0 }
            if (r.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && ts.framePosition > 0)
                recTs = longArrayOf(ts.framePosition, ts.nanoTime)
        }
    }

    /** Termina la toma (punch-out) y la escribe en la pista. La reproducción sigue si estaba sonando. */
    fun stopRecording() {
        if (!recording) return
        val endHeard = position()
        recRun = false
        try { rec?.stop() } catch (_: Exception) {}
        recThread?.join(1000)
        rec?.release(); rec = null
        recording = false
        inputLevel = 0f
        val t = recTrack ?: return
        val pts = playTs
        val rts = recTs
        val rate = s.sampleRate
        // offset: frame del beat que sonaba cuando se capturó la muestra 0 de la grabación
        var offset: Long
        var ok = false
        if (pts != null && rts != null) {
            ok = true
            offset = playStart + pts[0] - rts[0] + ((rts[1] - pts[1]) * rate / 1_000_000_000L)
            lastOffsetInfo = "sync hw"
        } else offset = 0
        if (!ok || abs(offset - posAtRecStart) > rate) {
            offset = posAtRecStart.toLong() - rate / 20 // estimación de respaldo
            lastOffsetInfo = "sync estimada"
        }
        offset += manualOffsetMs.toLong() * rate / 1000
        recSkipTrack = -1
        recSkipFrom = Int.MAX_VALUE
        commit(t, punchIn, minOf(endHeard, s.lengthFrames), offset)
    }

    private fun commit(t: Track, from: Int, to: Int, offset: Long) {
        if (to <= from) return
        val data = recBuf.a
        val n = recBuf.n
        val old = t.data.copyOfRange(from, to)
        s.undo.add(Take(t.id, from, old))
        while (s.undo.size > 8) s.undo.removeAt(0)
        val fade = minOf(s.sampleRate / 200, (to - from) / 2) // 5 ms de fundido en los bordes
        for (f in from until to) {
            val idx = f - offset
            if (idx < 0 || idx >= n) continue
            var v = data[idx.toInt()].toFloat()
            val k = f - from
            val kEnd = to - 1 - f
            if (k < fade) { val a = k.toFloat() / fade; v = v * a + t.data[f] * (1 - a) }
            else if (kEnd < fade) { val a = kEnd.toFloat() / fade; v = v * a + t.data[f] * (1 - a) }
            t.data[f] = v.toInt().coerceIn(-32768, 32767).toShort()
        }
        t.computePeaks(from, to)
        listener?.onTakeCommitted(t, from, to)
    }

    fun stop() {
        if (recording) stopRecording()
        if (!playing) return
        cursor = position()
        playing = false
        val t = track
        try { t?.pause(); t?.flush() } catch (_: Exception) {}
        playThread?.join(1000)
        t?.release()
        track = null
    }

    fun undo(): Take? {
        val take = s.undo.removeLastOrNull() ?: return null
        val t = s.tracks.firstOrNull { it.id == take.trackId } ?: return null
        System.arraycopy(take.old, 0, t.data, take.from, take.old.size)
        t.computePeaks(take.from, take.from + take.old.size)
        return take
    }

    fun release() {
        stop()
    }
}
