package com.casero.punchin

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

class Track(val id: Int, var name: String, val data: ShortArray) {
    @Volatile var volume = 1f
    @Volatile var muted = false
    lateinit var peaks: ShortArray

    fun computePeaks(fromFrame: Int = 0, toFrame: Int = data.size) {
        if (!::peaks.isInitialized) peaks = ShortArray((data.size + Session.BLOCK - 1) / Session.BLOCK)
        val b0 = fromFrame / Session.BLOCK
        val b1 = minOf(peaks.size, (toFrame + Session.BLOCK - 1) / Session.BLOCK)
        for (b in b0 until b1) {
            var m = 0
            val s = b * Session.BLOCK
            val e = minOf(data.size, s + Session.BLOCK)
            for (i in s until e) { val v = abs(data[i].toInt()); if (v > m) m = v }
            peaks[b] = minOf(m, 32767).toShort()
        }
    }

    fun hasAudio(): Boolean = peaks.any { it > 64 }
}

class Take(val trackId: Int, val from: Int, val old: ShortArray)

/** Una sesión = un beat + varias pistas de voz mono, todas de la misma longitud. */
class Session private constructor(val dir: File) {
    var name = "Sesión"
    var sampleRate = 48000
    var lengthFrames = 0
    var created = System.currentTimeMillis()
    lateinit var beat: ShortArray          // estéreo intercalado
    lateinit var beatPeaks: ShortArray
    @Volatile var beatVolume = 1f
    val tracks = ArrayList<Track>()
    var armedId = -1
    var nextTrackId = 1
    val undo = ArrayList<Take>()

    val armed: Track? get() = tracks.firstOrNull { it.id == armedId }

    fun computeBeatPeaks() {
        beatPeaks = ShortArray((lengthFrames + BLOCK - 1) / BLOCK)
        for (b in beatPeaks.indices) {
            var m = 0
            val s = b * BLOCK
            val e = minOf(lengthFrames, s + BLOCK)
            for (i in s until e) {
                val l = abs(beat[2 * i].toInt()); val r = abs(beat[2 * i + 1].toInt())
                if (l > m) m = l
                if (r > m) m = r
            }
            beatPeaks[b] = minOf(m, 32767).toShort()
        }
    }

    fun addTrack(): Track {
        val id = nextTrackId++
        val t = Track(id, "Voz $id", ShortArray(lengthFrames))
        t.computePeaks()
        tracks.add(t)
        armedId = id
        saveMeta()
        return t
    }

    fun removeTrack(t: Track) {
        tracks.remove(t)
        undo.removeAll { it.trackId == t.id }
        File(dir, "track_${t.id}.pcm").delete()
        if (armedId == t.id) armedId = tracks.firstOrNull()?.id ?: -1
        saveMeta()
    }

    /**
     * Mezcla [frames] frames empezando en [start] a [out] (estéreo intercalado).
     * La pista [skipTrack] se silencia desde [skipFrom] (para no oír la toma vieja mientras se graba encima).
     */
    fun mix(start: Int, frames: Int, out: ShortArray, skipTrack: Int = -1, skipFrom: Int = Int.MAX_VALUE) {
        val bv = beatVolume
        val active = tracks.filter { !it.muted && it.volume > 0f }
        for (i in 0 until frames) {
            val f = start + i
            if (f >= lengthFrames || f < 0) { out[2 * i] = 0; out[2 * i + 1] = 0; continue }
            var l = beat[2 * f] * bv
            var r = beat[2 * f + 1] * bv
            for (t in active) {
                if (t.id == skipTrack && f >= skipFrom) continue
                val v = t.data[f] * t.volume
                l += v; r += v
            }
            out[2 * i] = clip(l)
            out[2 * i + 1] = clip(r)
        }
    }

    private fun clip(v: Float): Short {
        val i = v.toInt()
        return (if (i > 32767) 32767 else if (i < -32768) -32768 else i).toShort()
    }

    // ---------- persistencia ----------

    fun saveMeta() {
        val o = JSONObject()
        o.put("name", name); o.put("sampleRate", sampleRate); o.put("lengthFrames", lengthFrames)
        o.put("created", created); o.put("beatVolume", beatVolume.toDouble())
        o.put("armedId", armedId); o.put("nextTrackId", nextTrackId)
        val arr = JSONArray()
        for (t in tracks) arr.put(JSONObject().put("id", t.id).put("name", t.name)
            .put("volume", t.volume.toDouble()).put("muted", t.muted))
        o.put("tracks", arr)
        val tmp = File(dir, "meta.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(File(dir, "meta.json"))
    }

    fun saveTrack(t: Track) = Pcm.write(File(dir, "track_${t.id}.pcm"), t.data)

    companion object {
        const val BLOCK = 256
        const val MAX_TRACKS = 6

        fun root(base: File) = File(base, "sessions").apply { mkdirs() }

        fun create(base: File, name: String, rate: Int, beat: ShortArray): Session {
            val dir = File(root(base), System.currentTimeMillis().toString())
            dir.mkdirs()
            val s = Session(dir)
            s.name = name; s.sampleRate = rate; s.lengthFrames = beat.size / 2; s.beat = beat
            Pcm.write(File(dir, "beat.pcm"), beat)
            s.computeBeatPeaks()
            s.addTrack()
            return s
        }

        /** Solo lee meta (para la lista). */
        fun readMeta(dir: File): JSONObject? = try {
            JSONObject(File(dir, "meta.json").readText())
        } catch (e: Exception) { null }

        fun load(dir: File): Session {
            val o = JSONObject(File(dir, "meta.json").readText())
            val s = Session(dir)
            s.name = o.optString("name", "Sesión")
            s.sampleRate = o.getInt("sampleRate")
            s.lengthFrames = o.getInt("lengthFrames")
            s.created = o.optLong("created", dir.lastModified())
            s.beatVolume = o.optDouble("beatVolume", 1.0).toFloat()
            s.armedId = o.optInt("armedId", -1)
            s.nextTrackId = o.optInt("nextTrackId", 1)
            s.beat = Pcm.read(File(dir, "beat.pcm"), s.lengthFrames * 2)
            s.computeBeatPeaks()
            val arr = o.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val to = arr.getJSONObject(i)
                val id = to.getInt("id")
                val t = Track(id, to.optString("name", "Voz $id"), Pcm.read(File(dir, "track_$id.pcm"), s.lengthFrames))
                t.volume = to.optDouble("volume", 1.0).toFloat()
                t.muted = to.optBoolean("muted", false)
                t.computePeaks()
                s.tracks.add(t)
            }
            if (s.tracks.isEmpty()) s.addTrack()
            if (s.armed == null) s.armedId = s.tracks.first().id
            return s
        }
    }
}
