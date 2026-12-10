package com.casero.punchin

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Vista de ondas: beat arriba, voces debajo. Toca para mover el cursor, arrastra para desplazar, pellizca para zoom. */
class WaveformView(ctx: Context) : View(ctx) {
    var session: Session? = null
    var engine: AudioEngine? = null
    var onSeek: ((Int) -> Unit)? = null
    var zoom = 1f
        set(v) { field = v.coerceIn(1f, 400f); invalidate() }

    private val beatPaint = Paint().apply { color = Color.parseColor("#5AA9FF"); strokeWidth = 1f }
    private val vocalPaint = Paint().apply { color = Color.parseColor("#FFB547"); strokeWidth = 1f }
    private val mutedPaint = Paint().apply { color = Color.parseColor("#55555E"); strokeWidth = 1f }
    private val lanePaint = Paint().apply { color = Color.parseColor("#1E1E24") }
    private val armedLanePaint = Paint().apply { color = Color.parseColor("#2A1C20") }
    private val headPaint = Paint().apply { color = Color.WHITE; strokeWidth = 3f }
    private val recPaint = Paint().apply { color = Color.parseColor("#55FF3B47") }
    private val punchPaint = Paint().apply { color = Color.parseColor("#FF3B47"); strokeWidth = 3f }
    private val textPaint = Paint().apply { color = Color.parseColor("#8A8A94"); textSize = 11f * ctx.resources.displayMetrics.scaledDensity; isAntiAlias = true }
    private val tickPaint = Paint().apply { color = Color.parseColor("#33FFFFFF"); strokeWidth = 1f }
    private var pts = FloatArray(0)

    private fun framesPerPx(): Float {
        val s = session ?: return 1f
        return max(1f, s.lengthFrames / zoom / max(1, width))
    }

    private fun viewStart(cursor: Int): Float {
        val s = session ?: return 0f
        val fpp = framesPerPx()
        val visible = fpp * width
        if (visible >= s.lengthFrames) return 0f
        return (cursor - width / 3f * fpp).coerceIn(0f, s.lengthFrames - visible)
    }

    private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom *= d.scaleFactor; return true }
    })

    private val gestDet = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val eng = engine ?: return false
            val f = (viewStart(eng.position()) + e.x * framesPerPx()).toInt()
            onSeek?.invoke(f)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val eng = engine ?: return false
            if (eng.playing) return false
            onSeek?.invoke((eng.cursor + dx * framesPerPx()).toInt())
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDet.onTouchEvent(event)
        if (!scaleDet.isInProgress) gestDet.onTouchEvent(event)
        return true
    }

    override fun onDraw(c: Canvas) {
        val s = session ?: return
        val eng = engine ?: return
        val w = width; val h = height
        if (w == 0 || h == 0) return
        if (pts.size < w * 4) pts = FloatArray(w * 4)
        val cur = eng.position()
        val fpp = framesPerPx()
        val vs = viewStart(cur)
        val rulerH = textPaint.textSize + 6f
        val beatH = (h - rulerH) * 0.34f
        val n = s.tracks.size
        val laneH = (h - rulerH - beatH) / max(1, n)

        // regla de tiempo
        val secPerPx = fpp / s.sampleRate
        var step = 1
        for (cand in intArrayOf(1, 2, 5, 10, 15, 30, 60)) { step = cand; if (cand / secPerPx > 70) break }
        var sec = ((vs / s.sampleRate).toInt() / step) * step
        while (true) {
            val x = (sec.toFloat() * s.sampleRate - vs) / fpp
            if (x > w) break
            if (x >= 0) {
                c.drawLine(x, 0f, x, h.toFloat(), tickPaint)
                c.drawText(fmtTime(sec.toLong() * s.sampleRate, s.sampleRate, false), x + 4, textPaint.textSize, textPaint)
            }
            sec += step
        }

        drawLane(c, s.beatPeaks, vs, fpp, rulerH, beatH, beatPaint, null)
        for ((i, t) in s.tracks.withIndex()) {
            val top = rulerH + beatH + i * laneH
            c.drawRect(0f, top + 1, w.toFloat(), top + laneH - 1, if (t.id == s.armedId) armedLanePaint else lanePaint)
            drawLane(c, t.peaks, vs, fpp, top, laneH, if (t.muted) mutedPaint else vocalPaint, t.name)
        }

        if (eng.recording) {
            val x0 = max(0f, (eng.punchIn - vs) / fpp)
            val x1 = (cur - vs) / fpp
            val idx = s.tracks.indexOfFirst { it.id == s.armedId }
            if (idx >= 0) {
                val top = rulerH + beatH + idx * laneH
                c.drawRect(x0, top, x1, top + laneH, recPaint)
            }
            c.drawLine(x0, rulerH, x0, h.toFloat(), punchPaint)
        }
        val hx = (cur - vs) / fpp
        c.drawLine(hx, 0f, hx, h.toFloat(), headPaint)
        if (eng.playing) postInvalidateOnAnimation()
    }

    private fun drawLane(c: Canvas, peaks: ShortArray, vs: Float, fpp: Float, top: Float, hgt: Float, p: Paint, label: String?) {
        val mid = top + hgt / 2
        val amp = hgt / 2 * 0.92f
        var k = 0
        for (x in 0 until width) {
            val f0 = vs + x * fpp
            val b0 = (f0 / Session.BLOCK).toInt()
            val b1 = max(b0 + 1, ((f0 + fpp) / Session.BLOCK).toInt())
            if (b0 >= peaks.size) break
            var m = 0
            for (b in b0 until min(b1, peaks.size)) { val v = peaks[b].toInt(); if (v > m) m = v }
            val y = max(0.5f, m / 32768f * amp)
            pts[k++] = x.toFloat(); pts[k++] = mid - y; pts[k++] = x.toFloat(); pts[k++] = mid + y
        }
        c.drawLines(pts, 0, k, p)
        if (label != null) c.drawText(label, 8f, top + textPaint.textSize + 4, textPaint)
    }
}
