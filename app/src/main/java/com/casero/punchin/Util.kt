package com.casero.punchin

import android.content.Context
import android.media.AudioManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Array de shorts que crece. */
class ShortBuf(initial: Int = 1 shl 16) {
    var a = ShortArray(maxOf(16, initial))
    var n = 0
    fun ensure(extra: Int) {
        if (n + extra > a.size) {
            var cap = a.size
            while (n + extra > cap) cap = cap * 2
            a = a.copyOf(cap)
        }
    }
    fun add(src: ShortArray, off: Int, len: Int) {
        ensure(len)
        System.arraycopy(src, off, a, n, len)
        n += len
    }
    fun add(v: Short) { ensure(1); a[n++] = v }
    fun toArray(): ShortArray = a.copyOf(n)
}

object Pcm {
    fun write(file: File, data: ShortArray) {
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).channel.use { ch ->
            val chunk = 1 shl 18
            val bb = ByteBuffer.allocateDirect(chunk * 2).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < data.size) {
                val n = minOf(chunk, data.size - i)
                bb.clear()
                bb.asShortBuffer().put(data, i, n)
                bb.limit(n * 2)
                while (bb.hasRemaining()) ch.write(bb)
                i += n
            }
            ch.force(false)
        }
        tmp.renameTo(file)
    }

    fun read(file: File, expected: Int): ShortArray {
        val out = ShortArray(expected)
        if (!file.exists()) return out
        FileInputStream(file).channel.use { ch ->
            val chunk = 1 shl 18
            val bb = ByteBuffer.allocateDirect(chunk * 2).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < expected) {
                bb.clear()
                val want = minOf(chunk, expected - i) * 2
                bb.limit(want)
                while (bb.hasRemaining()) { if (ch.read(bb) < 0) break }
                bb.flip()
                val n = bb.remaining() / 2
                if (n == 0) break
                bb.asShortBuffer().get(out, i, n)
                i += n
            }
        }
        return out
    }
}

fun fmtTime(frames: Long, rate: Int, tenths: Boolean = true): String {
    val totalMs = frames * 1000 / rate
    val m = totalMs / 60000
    val s = (totalMs / 1000) % 60
    return if (tenths) String.format(Locale.US, "%d:%02d.%d", m, s, (totalMs / 100) % 10)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun nativeSampleRate(ctx: Context): Int {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 22050..96000 } ?: 48000
}

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** Desde Android 15 la app dibuja bajo las barras del sistema: aplicamos sus márgenes como padding. */
fun android.view.View.padForSystemBars(extraDp: Float = 8f) {
    val extra = context.dp(extraDp)
    setOnApplyWindowInsetsListener { v, insets ->
        val b = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
        v.setPadding(b.left + extra, b.top + extra / 2, b.right + extra, b.bottom + extra)
        insets
    }
    requestApplyInsets()
}
