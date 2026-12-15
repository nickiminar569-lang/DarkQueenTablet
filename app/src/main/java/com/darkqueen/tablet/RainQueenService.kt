package com.darkqueen.tablet

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.util.Calendar
import java.util.Random
import kotlin.math.*

class RainQueenService : WallpaperService() {
    override fun onCreateEngine(): Engine = RainEngine()

    inner class RainEngine : Engine() {
        private val N = 48
        private val handler = Handler(Looper.getMainLooper())
        private val days = arrayOf("SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY")
        private val months = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
        private val rnd = Random(7)
        private var w = 0
        private var h = 0
        private var art: Bitmap? = null
        private var visible = false
        private var lastDay = ""
        private var lastFrame = 0L
        private val t0 = System.currentTimeMillis()

        // Layout (queen draw rect)
        private var qTop = 0f
        private var qH = 0f
        private var qW = 0f

        // Fog blobs
        private val fogPaints = ArrayList<Paint>()
        private val fogDef = arrayOf(
            floatArrayOf(0.20f, 0.25f, 0.30f, 0.12f, 0.05f, 0.00f),
            floatArrayOf(0.80f, 0.20f, 0.35f, 0.10f, 0.04f, 1.30f),
            floatArrayOf(0.50f, 0.55f, 0.40f, 0.14f, 0.06f, 2.10f),
            floatArrayOf(0.15f, 0.75f, 0.33f, 0.10f, 0.05f, 3.40f),
            floatArrayOf(0.85f, 0.70f, 0.36f, 0.12f, 0.05f, 4.20f),
            floatArrayOf(0.55f, 0.10f, 0.30f, 0.15f, 0.04f, 5.00f)
        )

        // Particles
        private val DOTS = 70
        private val dotX = FloatArray(DOTS) { rnd.nextFloat() }
        private val dotY = FloatArray(DOTS) { rnd.nextFloat() }
        private val dotS = FloatArray(DOTS) { 0.004f + rnd.nextFloat() * 0.012f }
        private val dotR = FloatArray(DOTS) { 0.6f + rnd.nextFloat() * 1.6f }
        private val dotP = FloatArray(DOTS) { rnd.nextFloat() * 6.28f }

        private val RB = 70
        private val RF = 45
        private val rbX = FloatArray(RB) { rnd.nextFloat() * 1.3f - 0.15f }
        private val rbY = FloatArray(RB) { rnd.nextFloat() }
        private val rbS = FloatArray(RB) { 0.7f + rnd.nextFloat() * 0.6f }
        private val rbL = FloatArray(RB) { 0.03f + rnd.nextFloat() * 0.03f }
        private val rfX = FloatArray(RF) { rnd.nextFloat() * 1.3f - 0.15f }
        private val rfY = FloatArray(RF) { rnd.nextFloat() }
        private val rfS = FloatArray(RF) { 1.0f + rnd.nextFloat() * 0.8f }
        private val rfL = FloatArray(RF) { 0.04f + rnd.nextFloat() * 0.04f }
        private val rbLines = FloatArray(RB * 4)
        private val rfLines = FloatArray(RF * 4)

        // Audio
        private val bars = FloatArray(N)
        @Volatile private var target = FloatArray(N)
        @Volatile private var lastAudio = 0L
        private var barAlpha = 0f
        private var viz: Visualizer? = null

        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rainBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 55; strokeCap = Paint.Cap.ROUND }
        private val rainFront = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 85; strokeCap = Paint.Cap.ROUND }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; letterSpacing = 0.12f
            typeface = Typeface.createFromAsset(assets, "Anurati-Regular.otf")
            setShadowLayer(10f, 0f, 0f, 0x66000000)
        }
        private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; letterSpacing = 0.1f
            typeface = Typeface.createFromAsset(assets, "Quicksand-Bold.otf")
            setShadowLayer(6f, 0f, 0f, 0x66000000)
        }

        private val listener = object : Visualizer.OnDataCaptureListener {
            override fun onWaveFormDataCapture(v: Visualizer?, b: ByteArray?, r: Int) {}
            override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, r: Int) {
                if (fft == null) return
                val n = fft.size / 2
                val kmax = min(n - 1, 220)
                val out = FloatArray(N)
                var sum = 0f
                for (i in 0 until N) {
                    val lo = 1 + ((kmax - 1) * (i / N.toDouble()).pow(1.8)).toInt()
                    val nx = 1 + ((kmax - 1) * ((i + 1) / N.toDouble()).pow(1.8)).toInt()
                    val hi = max(lo + 1, nx)
                    var m = 0f
                    for (k in lo until min(hi, kmax + 1)) {
                        m = max(m, hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat()))
                    }
                    val vv = (ln(1f + m) / ln(71f)).coerceIn(0f, 1f).pow(1.3f)
                    out[i] = vv
                    sum += vv
                }
                target = out
                if (sum > 1f) lastAudio = System.currentTimeMillis()
            }
        }

        private val frame = object : Runnable {
            override fun run() {
                draw()
                if (visible) handler.postDelayed(this, 33)
            }
        }

        private fun startViz() {
            if (viz != null) return
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                val v = Visualizer(0)
                v.enabled = false
                v.captureSize = Visualizer.getCaptureSizeRange()[1]
                v.setDataCaptureListener(listener, Visualizer.getMaxCaptureRate(), false, true)
                v.enabled = true
                viz = v
            } catch (e: Throwable) {
                viz = null
            }
        }

        private fun stopViz() {
            try { viz?.enabled = false; viz?.release() } catch (e: Throwable) {}
            viz = null
        }

        private fun prepare() {
            if (w <= 0 || h <= 0) return
            val src = assets.open("queen_bw.webp").use { BitmapFactory.decodeStream(it) }
            val aspect = src.width.toFloat() / src.height
            val land = w >= h
            if (land) {
                qH = 1.105f * h
                qW = qH * aspect
                qTop = 0.052f * h
            } else {
                qW = 0.96f * w
                qH = qW / aspect
                qTop = h + 0.10f * qH - qH
            }
            art?.recycle()
            art = Bitmap.createScaledBitmap(src, qW.roundToInt(), qH.roundToInt(), true)
            if (art !== src) src.recycle()
            lastDay = ""
            fogPaints.clear()
            val big = max(w, h).toFloat()
            for (d in fogDef) {
                val r = big * d[2]
                fogPaints.add(Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(0f, 0f, r, 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                })
            }
            val sw = max(1.5f, h * 0.0016f)
            rainBack.strokeWidth = sw
            rainFront.strokeWidth = sw * 1.2f
        }

        private fun baseline(p: Paint, cy: Float): Float {
            val fm = p.fontMetrics
            return cy - (fm.ascent + fm.descent) / 2f
        }

        private fun draw() {
            if (w <= 0 || h <= 0) return
            val surface = surfaceHolder.surface
            if (!surface.isValid) return
            var c: Canvas? = null
            try {
                c = try { surface.lockHardwareCanvas() } catch (e: Throwable) { surface.lockCanvas(null) }
                if (c != null) render(c)
            } catch (e: Throwable) {
            } finally {
                try { if (c != null) surface.unlockCanvasAndPost(c) } catch (e: Throwable) {}
            }
        }

        private fun render(c: Canvas) {
            val now = System.currentTimeMillis()
            val t = (now - t0) / 1000f
            val dt = if (lastFrame == 0L) 0.033f else min(0.1f, (now - lastFrame) / 1000f)
            lastFrame = now
            val wf = w.toFloat()
            val hf = h.toFloat()

            c.drawColor(0xFF949494.toInt())

            // fog
            for (i in fogDef.indices) {
                val d = fogDef[i]
                val x = wf * (d[0] + d[3] * sin(t * 0.07f + d[5]))
                val y = hf * (d[1] + d[4] * cos(t * 0.05f + d[5]))
                c.save()
                c.translate(x, y)
                c.drawCircle(0f, 0f, max(wf, hf) * d[2], fogPaints[i])
                c.restore()
            }

            // dots
            for (i in 0 until DOTS) {
                dotY[i] -= dotS[i] * dt
                if (dotY[i] < -0.02f) { dotY[i] = 1.02f; dotX[i] = rnd.nextFloat() }
                val tw = 0.5f + 0.5f * sin(t * 1.3f + dotP[i])
                dotPaint.alpha = (40 + 110 * tw).toInt()
                c.drawCircle((dotX[i] + 0.01f * sin(t * 0.3f + dotP[i])) * wf, dotY[i] * hf, dotR[i] * (hf / 1440f), dotPaint)
            }

            // rain behind
            for (i in 0 until RB) {
                rbY[i] += rbS[i] * dt
                if (rbY[i] > 1.05f) { rbY[i] = -0.08f; rbX[i] = rnd.nextFloat() * 1.3f - 0.15f }
                val x = rbX[i] * wf
                val y = rbY[i] * hf
                val len = rbL[i] * hf
                rbLines[i * 4] = x; rbLines[i * 4 + 1] = y
                rbLines[i * 4 + 2] = x + len * 0.18f; rbLines[i * 4 + 3] = y + len
            }
            c.drawLines(rbLines, rainBack)

            // queen
            val a = art
            if (a != null) {
                val px = wf / 2f
                val py = qTop + qH * 0.85f
                val sway = 0.35f * sin(t * 2f * PI.toFloat() / 14f)
                c.save()
                c.rotate(sway, px, py)
                c.drawBitmap(a, (wf - qW) / 2f, qTop, bmpPaint)
                c.restore()
            }

            // text
            val cal = Calendar.getInstance()
            val day = days[cal.get(Calendar.DAY_OF_WEEK) - 1]
            if (day != lastDay) {
                lastDay = day
                dayPaint.textSize = 100f
                val m = dayPaint.measureText(day)
                dayPaint.textSize = 100f * min(0.543f * qH, 0.9f * wf) / m
                smallPaint.textSize = 0.026f * qH
            }
            val cx = wf / 2f
            val yDay = qTop + 0.726f * qH
            c.drawText(day, cx, baseline(dayPaint, yDay), dayPaint)
            c.drawText("%02d %s %d".format(cal.get(Calendar.DAY_OF_MONTH), months[cal.get(Calendar.MONTH)], cal.get(Calendar.YEAR)),
                cx, baseline(smallPaint, qTop + 0.783f * qH), smallPaint)
            c.drawText("%02d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)),
                cx, baseline(smallPaint, qTop + 0.811f * qH), smallPaint)

            // audio bars (only while music plays)
            val hasAudio = now - lastAudio < 600
            barAlpha += ((if (hasAudio) 1f else 0f) - barAlpha) * 0.08f
            val tg = target
            for (i in 0 until N) bars[i] += (tg[i] - bars[i]) * 0.35f
            if (barAlpha > 0.02f) {
                barPaint.alpha = (200 * barAlpha).toInt()
                val bw0 = min(0.543f * qH, 0.9f * wf)
                val bw = bw0 / N
                val left = cx - bw0 / 2f
                val cyb = qTop + 0.66f * qH
                val maxH = 0.05f * qH
                for (i in 0 until N) {
                    val hh = max(2f, bars[i] * maxH)
                    c.drawRect(left + i * bw + bw * 0.3f, cyb - hh / 2f, left + i * bw + bw * 0.7f, cyb + hh / 2f, barPaint)
                }
            }

            // rain in front
            for (i in 0 until RF) {
                rfY[i] += rfS[i] * dt
                if (rfY[i] > 1.05f) { rfY[i] = -0.1f; rfX[i] = rnd.nextFloat() * 1.3f - 0.15f }
                val x = rfX[i] * wf
                val y = rfY[i] * hf
                val len = rfL[i] * hf
                rfLines[i * 4] = x; rfLines[i * 4 + 1] = y
                rfLines[i * 4 + 2] = x + len * 0.18f; rfLines[i * 4 + 3] = y + len
            }
            c.drawLines(rfLines, rainFront)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            w = width; h = height
            prepare()
            if (visible) draw()
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            handler.removeCallbacks(frame)
            if (v) { lastFrame = 0L; startViz(); handler.post(frame) } else stopViz()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(frame)
            stopViz()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            handler.removeCallbacks(frame)
            stopViz()
            super.onDestroy()
        }
    }
}
