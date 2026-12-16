package com.example.diytvos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.LruCache
import kotlin.math.cos
import kotlin.math.sin

/** SF Symbols–style line glyphs for Control Center, drawn in code (no image assets). */
internal object Glyphs {
    private val CACHE = LruCache<String, Bitmap>(160)

    fun clearCache() {
        synchronized(CACHE) {
            CACHE.evictAll()
        }
    }

    fun get(name: String, size: Int, color: Int): Bitmap {
        val s = if (size <= 0) 1 else size
        val key = "$name:$s:$color"
        synchronized(CACHE) {
            val cached = CACHE.get(key)
            if (cached != null && !cached.isRecycled) {
                return cached
            }
        }
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = s * 0.085f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val m = s / 2f
        val r = RectF()
        val path = Path()

        when (name) {
            "power" -> {
                r.set(s * 0.18f, s * 0.2f, s * 0.82f, s * 0.84f)
                c.drawArc(r, -60f, 300f, false, p)
                c.drawLine(m, s * 0.1f, m, s * 0.48f, p)
            }

            "wifi" -> {
                for (idx in 0 until 3) {
                    val rad = s * (0.16f + 0.15f * idx)
                    r.set(m - rad, s * 0.78f - rad, m + rad, s * 0.78f + rad)
                    c.drawArc(r, -135f, 90f, false, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.78f, s * 0.06f, p)
            }

            "ethernet" -> {
                p.strokeWidth = s * 0.075f
                c.drawLine(m, s * 0.36f, m, s * 0.5f, p)
                c.drawLine(s * 0.27f, s * 0.5f, s * 0.73f, s * 0.5f, p)
                c.drawLine(s * 0.27f, s * 0.5f, s * 0.27f, s * 0.62f, p)
                c.drawLine(s * 0.73f, s * 0.5f, s * 0.73f, s * 0.62f, p)
                p.style = Paint.Style.FILL
                r.set(m - s * 0.12f, s * 0.14f, m + s * 0.12f, s * 0.36f)
                c.drawRoundRect(r, s * 0.04f, s * 0.04f, p)
                r.set(s * 0.15f, s * 0.62f, s * 0.39f, s * 0.84f)
                c.drawRoundRect(r, s * 0.04f, s * 0.04f, p)
                r.set(s * 0.61f, s * 0.62f, s * 0.85f, s * 0.84f)
                c.drawRoundRect(r, s * 0.04f, s * 0.04f, p)
            }

            "moon" -> {
                p.style = Paint.Style.FILL
                path.addCircle(m, m, s * 0.34f, Path.Direction.CW)
                val cut = Path()
                cut.addCircle(m + s * 0.2f, m - s * 0.14f, s * 0.3f, Path.Direction.CW)
                path.op(cut, Path.Op.DIFFERENCE)
                c.drawPath(path, p)
            }

            "audio" -> {
                for (idx in 0 until 2) {
                    val rad = s * (0.2f + 0.16f * idx)
                    r.set(m - rad, s * 0.5f - rad, m + rad, s * 0.5f + rad)
                    c.drawArc(r, 140f, 260f, false, p)
                }
                p.style = Paint.Style.FILL
                path.moveTo(m, s * 0.52f)
                path.lineTo(m + s * 0.2f, s * 0.86f)
                path.lineTo(m - s * 0.2f, s * 0.86f)
                path.close()
                c.drawPath(path, p)
            }

            "timer" -> {
                c.drawCircle(m, m, s * 0.34f, p)
                c.drawLine(m, m, m - s * 0.12f, m - s * 0.14f, p)
                c.drawLine(m, s * 0.16f, m, s * 0.24f, p)
            }

            "gamepad" -> {
                r.set(s * 0.08f, s * 0.3f, s * 0.92f, s * 0.74f)
                p.style = Paint.Style.FILL
                c.drawRoundRect(r, s * 0.2f, s * 0.2f, p)
                p.color = -0x1000000
                p.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.06f
                c.drawLine(s * 0.24f, m + s * 0.02f, s * 0.38f, m + s * 0.02f, p)
                c.drawLine(s * 0.31f, m - s * 0.05f, s * 0.31f, m + s * 0.09f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(s * 0.66f, m - s * 0.03f, s * 0.035f, p)
                c.drawCircle(s * 0.74f, m + s * 0.06f, s * 0.035f, p)
                p.xfermode = null
            }

            "accessibility" -> {
                c.drawCircle(m, m, s * 0.38f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.3f, s * 0.05f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.06f
                c.drawLine(s * 0.32f, s * 0.42f, s * 0.68f, s * 0.42f, p)
                c.drawLine(m, s * 0.42f, m, s * 0.58f, p)
                c.drawLine(m, s * 0.58f, s * 0.4f, s * 0.74f, p)
                c.drawLine(m, s * 0.58f, s * 0.6f, s * 0.74f, p)
            }

            "gear" -> {
                p.style = Paint.Style.FILL
                val teeth = 12
                val radius = s * 0.3f
                val toothWidth = radius * 0.30f
                val toothHeight = radius * 0.30f
                for (idx in 0 until teeth) {
                    c.save()
                    c.rotate(idx * 360f / teeth, m, m)
                    r.set(
                        m - toothWidth / 2f,
                        m - radius - toothHeight * 0.55f,
                        m + toothWidth / 2f,
                        m - radius + toothHeight
                    )
                    c.drawRoundRect(r, toothWidth * 0.25f, toothWidth * 0.25f, p)
                    c.restore()
                }
                c.drawCircle(m, m, radius, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = radius * 0.08f
                c.drawCircle(m, m, radius * 0.62f, p)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
                c.drawCircle(m, m, s * 0.13f, hole)
            }

            "input" -> {
                r.set(s * 0.3f, s * 0.2f, s * 0.88f, s * 0.8f)
                path.moveTo(s * 0.3f, s * 0.36f)
                path.lineTo(s * 0.3f, s * 0.28f)
                path.quadTo(s * 0.3f, s * 0.2f, s * 0.38f, s * 0.2f)
                path.lineTo(s * 0.8f, s * 0.2f)
                path.quadTo(s * 0.88f, s * 0.2f, s * 0.88f, s * 0.28f)
                path.lineTo(s * 0.88f, s * 0.72f)
                path.quadTo(s * 0.88f, s * 0.8f, s * 0.8f, s * 0.8f)
                path.lineTo(s * 0.38f, s * 0.8f)
                path.quadTo(s * 0.3f, s * 0.8f, s * 0.3f, s * 0.72f)
                path.lineTo(s * 0.3f, s * 0.64f)
                c.drawPath(path, p)
                c.drawLine(s * 0.1f, m, s * 0.6f, m, p)
                c.drawLine(s * 0.47f, s * 0.37f, s * 0.6f, m, p)
                c.drawLine(s * 0.47f, s * 0.63f, s * 0.6f, m, p)
            }

            "antenna" -> {
                c.drawLine(m, s * 0.42f, m, s * 0.86f, p)
                c.drawLine(s * 0.36f, s * 0.86f, s * 0.64f, s * 0.86f, p)
                for (idx in 0 until 2) {
                    val rad = s * (0.14f + 0.14f * idx)
                    r.set(m - rad, s * 0.36f - rad, m + rad, s * 0.36f + rad)
                    c.drawArc(r, -150f, 120f, false, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.36f, s * 0.06f, p)
            }

            "house" -> {
                path.moveTo(s * 0.16f, s * 0.48f)
                path.lineTo(m, s * 0.16f)
                path.lineTo(s * 0.84f, s * 0.48f)
                c.drawPath(path, p)
                r.set(s * 0.26f, s * 0.42f, s * 0.74f, s * 0.84f)
                c.drawRoundRect(r, s * 0.04f, s * 0.04f, p)
                c.drawLine(m, s * 0.84f, m, s * 0.64f, p)
            }

            "shield" -> {
                path.moveTo(m, s * 0.12f)
                path.lineTo(s * 0.8f, s * 0.26f)
                path.cubicTo(s * 0.8f, s * 0.58f, s * 0.68f, s * 0.78f, m, s * 0.9f)
                path.cubicTo(s * 0.32f, s * 0.78f, s * 0.2f, s * 0.58f, s * 0.2f, s * 0.26f)
                path.close()
                c.drawPath(path, p)
                c.drawLine(s * 0.38f, s * 0.5f, s * 0.47f, s * 0.6f, p)
                c.drawLine(s * 0.47f, s * 0.6f, s * 0.64f, s * 0.4f, p)
            }

            "shelf" -> {
                r.set(s * 0.12f, s * 0.2f, s * 0.88f, s * 0.58f)
                c.drawRoundRect(r, s * 0.06f, s * 0.06f, p)
                p.style = Paint.Style.FILL
                for (idx in 0 until 3) {
                    r.set(
                        s * (0.12f + idx * 0.27f),
                        s * 0.68f,
                        s * (0.34f + idx * 0.27f),
                        s * 0.82f
                    )
                    c.drawRoundRect(r, s * 0.03f, s * 0.03f, p)
                }
            }

            "hdmi" -> {
                path.moveTo(s * 0.12f, s * 0.34f)
                path.lineTo(s * 0.88f, s * 0.34f)
                path.lineTo(s * 0.88f, s * 0.52f)
                path.lineTo(s * 0.76f, s * 0.66f)
                path.lineTo(s * 0.24f, s * 0.66f)
                path.lineTo(s * 0.12f, s * 0.52f)
                path.close()
                c.drawPath(path, p)
                p.strokeWidth = s * 0.06f
                c.drawLine(s * 0.3f, s * 0.47f, s * 0.7f, s * 0.47f, p)
            }

            "av" -> {
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                for (idx in 0 until 3) {
                    val x = s * (0.22f + idx * 0.28f)
                    c.drawCircle(x, m, s * 0.11f, p)
                    c.drawCircle(x, m, s * 0.035f, dot)
                }
            }

            "component" -> {
                val at = arrayOf(
                    floatArrayOf(0.5f, 0.3f),
                    floatArrayOf(0.3f, 0.66f),
                    floatArrayOf(0.7f, 0.66f)
                )
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                for (q in at) {
                    c.drawCircle(s * q[0], s * q[1], s * 0.12f, p)
                    c.drawCircle(s * q[0], s * q[1], s * 0.035f, dot)
                }
            }

            "svideo" -> {
                c.drawCircle(m, m, s * 0.32f, p)
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                val pins = arrayOf(
                    floatArrayOf(0.38f, 0.42f),
                    floatArrayOf(0.62f, 0.42f),
                    floatArrayOf(0.36f, 0.6f),
                    floatArrayOf(0.64f, 0.6f)
                )
                for (q in pins) c.drawCircle(s * q[0], s * q[1], s * 0.04f, dot)
                r.set(s * 0.45f, s * 0.68f, s * 0.55f, s * 0.76f)
                c.drawRect(r, dot)
            }

            "vga" -> {
                path.moveTo(s * 0.1f, s * 0.3f)
                path.lineTo(s * 0.9f, s * 0.3f)
                path.lineTo(s * 0.8f, s * 0.7f)
                path.lineTo(s * 0.2f, s * 0.7f)
                path.close()
                c.drawPath(path, p)
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                for (row in 0 until 2) {
                    for (col in 0 until (5 - row)) {
                        c.drawCircle(
                            s * (0.3f + row * 0.05f + col * 0.1f),
                            s * (0.44f + row * 0.13f),
                            s * 0.025f,
                            dot
                        )
                    }
                }
            }

            "displayport" -> {
                path.moveTo(s * 0.12f, s * 0.32f)
                path.lineTo(s * 0.88f, s * 0.32f)
                path.lineTo(s * 0.88f, s * 0.68f)
                path.lineTo(s * 0.26f, s * 0.68f)
                path.lineTo(s * 0.12f, s * 0.54f)
                path.close()
                c.drawPath(path, p)
                p.strokeWidth = s * 0.06f
                c.drawLine(s * 0.32f, s * 0.5f, s * 0.72f, s * 0.5f, p)
            }

            "scart" -> {
                path.moveTo(s * 0.08f, s * 0.34f)
                path.lineTo(s * 0.92f, s * 0.34f)
                path.lineTo(s * 0.92f, s * 0.66f)
                path.lineTo(s * 0.2f, s * 0.66f)
                path.lineTo(s * 0.08f, s * 0.5f)
                path.close()
                c.drawPath(path, p)
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                for (idx in 0 until 6) {
                    c.drawCircle(s * (0.28f + idx * 0.11f), m, s * 0.025f, dot)
                }
            }

            "usb" -> {
                c.drawLine(m, s * 0.86f, m, s * 0.18f, p)
                val fill = Paint(p).apply { style = Paint.Style.FILL }
                path.moveTo(m, s * 0.1f)
                path.lineTo(m - s * 0.08f, s * 0.22f)
                path.lineTo(m + s * 0.08f, s * 0.22f)
                path.close()
                c.drawPath(path, fill)
                c.drawCircle(m, s * 0.86f, s * 0.07f, fill)
                c.drawLine(m, s * 0.64f, s * 0.28f, s * 0.48f, p)
                c.drawLine(s * 0.28f, s * 0.48f, s * 0.28f, s * 0.38f, p)
                c.drawCircle(s * 0.28f, s * 0.33f, s * 0.055f, fill)
                c.drawLine(m, s * 0.54f, s * 0.72f, s * 0.4f, p)
                c.drawLine(s * 0.72f, s * 0.4f, s * 0.72f, s * 0.32f, p)
                r.set(s * 0.66f, s * 0.22f, s * 0.78f, s * 0.32f)
                c.drawRect(r, fill)
            }

            "memory" -> {
                r.set(s * 0.22f, s * 0.28f, s * 0.78f, s * 0.72f)
                c.drawRoundRect(r, s * 0.06f, s * 0.06f, p)
                for (idx in 0 until 4) {
                    val x = s * (0.3f + idx * 0.13f)
                    c.drawLine(x, s * 0.16f, x, s * 0.28f, p)
                    c.drawLine(x, s * 0.72f, x, s * 0.84f, p)
                }
                val dot = Paint(p).apply { style = Paint.Style.FILL }
                r.set(s * 0.36f, s * 0.42f, s * 0.5f, s * 0.58f)
                c.drawRect(r, dot)
            }

            "refresh" -> {
                r.set(s * 0.2f, s * 0.2f, s * 0.8f, s * 0.8f)
                c.drawArc(r, -60f, 300f, false, p)
                val ax = m + s * 0.3f * cos(Math.toRadians(-60.0)).toFloat()
                val ay = m + s * 0.3f * sin(Math.toRadians(-60.0)).toFloat()
                path.moveTo(ax - s * 0.16f, ay - s * 0.04f)
                path.lineTo(ax, ay)
                path.lineTo(ax - s * 0.02f, ay + s * 0.16f)
                c.drawPath(path, p)
            }

            "search" -> {
                c.drawCircle(s * 0.44f, s * 0.44f, s * 0.24f, p)
                c.drawLine(s * 0.62f, s * 0.62f, s * 0.82f, s * 0.82f, p)
            }

            "mic" -> {
                r.set(s * 0.37f, s * 0.14f, s * 0.63f, s * 0.56f)
                c.drawRoundRect(r, s * 0.13f, s * 0.13f, p)
                r.set(s * 0.25f, s * 0.30f, s * 0.75f, s * 0.70f)
                c.drawArc(r, 0f, 180f, false, p)
                c.drawLine(m, s * 0.70f, m, s * 0.86f, p)
                c.drawLine(s * 0.38f, s * 0.86f, s * 0.62f, s * 0.86f, p)
            }

            "present" -> {
                r.set(s * 0.1f, s * 0.2f, s * 0.9f, s * 0.74f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.36f, s * 0.86f, s * 0.64f, s * 0.86f, p)
                p.style = Paint.Style.FILL
                path.moveTo(s * 0.43f, s * 0.35f)
                path.lineTo(s * 0.62f, s * 0.47f)
                path.lineTo(s * 0.43f, s * 0.59f)
                path.close()
                c.drawPath(path, p)
            }

            "controls" -> {
                p.strokeWidth = s * 0.07f
                r.set(s * 0.14f, s * 0.2f, s * 0.86f, s * 0.44f)
                c.drawRoundRect(r, s * 0.12f, s * 0.12f, p)
                c.drawCircle(s * 0.66f, s * 0.32f, s * 0.05f, p)
                p.style = Paint.Style.FILL
                r.set(s * 0.14f, s * 0.56f, s * 0.86f, s * 0.8f)
                c.drawRoundRect(r, s * 0.12f, s * 0.12f, p)
                val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
                c.drawCircle(s * 0.34f, s * 0.68f, s * 0.07f, knob)
            }

            "scene" -> {
                r.set(s * 0.12f, s * 0.18f, s * 0.88f, s * 0.82f)
                c.drawRoundRect(r, s * 0.1f, s * 0.1f, p)
                c.drawCircle(s * 0.34f, s * 0.38f, s * 0.07f, p)
                path.moveTo(s * 0.16f, s * 0.78f)
                path.lineTo(s * 0.42f, s * 0.50f)
                path.lineTo(s * 0.58f, s * 0.66f)
                path.lineTo(s * 0.72f, s * 0.46f)
                path.lineTo(s * 0.86f, s * 0.78f)
                c.drawPath(path, p)
            }

            "globe" -> {
                c.drawCircle(m, m, s * 0.36f, p)
                c.drawLine(s * 0.14f, m, s * 0.86f, m, p)
                r.set(s * 0.32f, s * 0.14f, s * 0.68f, s * 0.86f)
                c.drawOval(r, p)
            }

            "more" -> {
                p.style = Paint.Style.FILL
                c.drawCircle(s * 0.25f, m, s * 0.08f, p)
                c.drawCircle(m, m, s * 0.08f, p)
                c.drawCircle(s * 0.75f, m, s * 0.08f, p)
            }

            "check_on" -> {
                p.style = Paint.Style.FILL
                p.color = -0xcf2ea8
                c.drawCircle(m, m, s * 0.42f, p)
                p.style = Paint.Style.STROKE
                p.color = -0x1
                p.strokeWidth = s * 0.10f
                path.moveTo(s * 0.30f, s * 0.52f)
                path.lineTo(s * 0.44f, s * 0.66f)
                path.lineTo(s * 0.70f, s * 0.36f)
                c.drawPath(path, p)
            }

            "check_off" -> {
                p.style = Paint.Style.STROKE
                p.color = 0x6BFFFFFF
                p.strokeWidth = s * 0.08f
                c.drawCircle(m, m, s * 0.38f, p)
            }

            "check_off_dark" -> {
                p.style = Paint.Style.STROKE
                p.color = 0x52000000
                p.strokeWidth = s * 0.08f
                c.drawCircle(m, m, s * 0.38f, p)
            }

            "check" -> {
                p.strokeWidth = s * 0.10f
                path.moveTo(s * 0.21f, s * 0.52f)
                path.lineTo(s * 0.40f, s * 0.71f)
                path.lineTo(s * 0.79f, s * 0.31f)
                c.drawPath(path, p)
            }

            "updown" -> {
                p.strokeWidth = s * 0.09f
                path.moveTo(s * 0.33f, s * 0.40f)
                path.lineTo(m, s * 0.23f)
                path.lineTo(s * 0.67f, s * 0.40f)
                path.moveTo(s * 0.33f, s * 0.60f)
                path.lineTo(m, s * 0.77f)
                path.lineTo(s * 0.67f, s * 0.60f)
                c.drawPath(path, p)
            }

            "chevron" -> {
                p.strokeWidth = s * 0.09f
                path.moveTo(s * 0.40f, s * 0.25f)
                path.lineTo(s * 0.65f, m)
                path.lineTo(s * 0.40f, s * 0.75f)
                c.drawPath(path, p)
            }

            "pin" -> {
                p.strokeWidth = s * 0.075f
                path.moveTo(m, s * 0.88f)
                path.cubicTo(s * 0.23f, s * 0.63f, s * 0.23f, s * 0.44f, s * 0.23f, s * 0.42f)
                r.set(s * 0.23f, s * 0.15f, s * 0.77f, s * 0.69f)
                path.arcTo(r, 180f, 180f, false)
                path.cubicTo(s * 0.77f, s * 0.44f, s * 0.77f, s * 0.63f, m, s * 0.88f)
                path.close()
                c.drawPath(path, p)
                c.drawCircle(m, s * 0.42f, s * 0.10f, p)
            }

            "cloud" -> {
                p.strokeWidth = s * 0.075f
                path.moveTo(s * 0.30f, s * 0.76f)
                path.lineTo(s * 0.72f, s * 0.76f)
                r.set(s * 0.56f, s * 0.46f, s * 0.86f, s * 0.76f)
                path.arcTo(r, 90f, -180f, false)
                r.set(s * 0.32f, s * 0.24f, s * 0.74f, s * 0.66f)
                path.arcTo(r, 15f, -185f, false)
                r.set(s * 0.14f, s * 0.44f, s * 0.46f, s * 0.76f)
                path.arcTo(r, 270f, -180f, false)
                path.close()
                c.drawPath(path, p)
            }

            "apps" -> {
                p.strokeWidth = s * 0.075f
                r.set(s * 0.15f, s * 0.15f, s * 0.44f, s * 0.44f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                r.set(s * 0.56f, s * 0.15f, s * 0.85f, s * 0.44f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                r.set(s * 0.15f, s * 0.56f, s * 0.44f, s * 0.85f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
                r.set(s * 0.56f, s * 0.56f, s * 0.85f, s * 0.85f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, p)
            }

            "person" -> {
                p.strokeWidth = s * 0.075f
                c.drawCircle(m, s * 0.35f, s * 0.16f, p)
                r.set(s * 0.19f, s * 0.58f, s * 0.81f, s * 1.12f)
                c.drawArc(r, 195f, 150f, false, p)
            }

            "bolt" -> {
                p.strokeWidth = s * 0.075f
                path.moveTo(s * 0.54f, s * 0.12f)
                path.lineTo(s * 0.23f, s * 0.55f)
                path.lineTo(s * 0.47f, s * 0.55f)
                path.lineTo(s * 0.44f, s * 0.88f)
                path.lineTo(s * 0.77f, s * 0.44f)
                path.lineTo(s * 0.52f, s * 0.44f)
                path.close()
                c.drawPath(path, p)
            }

            "info" -> {
                p.strokeWidth = s * 0.075f
                c.drawCircle(m, m, s * 0.36f, p)
                c.drawLine(m, s * 0.46f, m, s * 0.69f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.32f, s * 0.045f, p)
            }

            "update" -> {
                p.strokeWidth = s * 0.075f
                c.drawCircle(m, m, s * 0.36f, p)
                c.drawLine(m, s * 0.30f, m, s * 0.66f, p)
                path.moveTo(s * 0.36f, s * 0.52f)
                path.lineTo(m, s * 0.68f)
                path.lineTo(s * 0.64f, s * 0.52f)
                c.drawPath(path, p)
            }

            "sliders" -> {
                p.strokeWidth = s * 0.075f
                c.drawLine(s * 0.16f, s * 0.30f, s * 0.54f, s * 0.30f, p)
                c.drawLine(s * 0.72f, s * 0.30f, s * 0.84f, s * 0.30f, p)
                c.drawCircle(s * 0.63f, s * 0.30f, s * 0.085f, p)
                c.drawLine(s * 0.16f, s * 0.70f, s * 0.28f, s * 0.70f, p)
                c.drawLine(s * 0.46f, s * 0.70f, s * 0.84f, s * 0.70f, p)
                c.drawCircle(s * 0.37f, s * 0.70f, s * 0.085f, p)
            }

            "bluetooth" -> {
                p.strokeWidth = s * 0.08f
                path.moveTo(s * 0.30f, s * 0.32f)
                path.lineTo(s * 0.70f, s * 0.68f)
                path.lineTo(m, s * 0.86f)
                path.lineTo(m, s * 0.14f)
                path.lineTo(s * 0.70f, s * 0.32f)
                path.lineTo(s * 0.30f, s * 0.68f)
                c.drawPath(path, p)
            }

            "ambient" -> {
                p.style = Paint.Style.FILL
                val sx = s * 0.44f
                val sy = s * 0.52f
                val sr = s * 0.30f
                path.moveTo(sx, sy - sr)
                path.quadTo(sx, sy, sx + sr, sy)
                path.quadTo(sx, sy, sx, sy + sr)
                path.quadTo(sx, sy, sx - sr, sy)
                path.quadTo(sx, sy, sx, sy - sr)
                path.close()
                c.drawPath(path, p)

                val star2 = Path()
                val sx2 = s * 0.74f
                val sy2 = s * 0.26f
                val sr2 = s * 0.14f
                star2.moveTo(sx2, sy2 - sr2)
                star2.quadTo(sx2, sy2, sx2 + sr2, sy2)
                star2.quadTo(sx2, sy2, sx2, sy2 + sr2)
                star2.quadTo(sx2, sy2, sx2 - sr2, sy2)
                star2.quadTo(sx2, sy2, sx2, sy2 - sr2)
                star2.close()
                c.drawPath(star2, p)
            }

            "remote" -> {
                p.strokeWidth = s * 0.075f
                r.set(s * 0.28f, s * 0.10f, s * 0.72f, s * 0.90f)
                c.drawRoundRect(r, s * 0.14f, s * 0.14f, p)
                c.drawCircle(m, s * 0.42f, s * 0.12f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.22f, s * 0.04f, p)
                c.drawCircle(s * 0.41f, s * 0.66f, s * 0.035f, p)
                c.drawCircle(s * 0.59f, s * 0.66f, s * 0.035f, p)
                c.drawCircle(s * 0.41f, s * 0.77f, s * 0.035f, p)
                c.drawCircle(s * 0.59f, s * 0.77f, s * 0.035f, p)
            }

            "trash" -> {
                p.style = Paint.Style.FILL
                val u = s / 24f
                r.set(6f * u, 7f * u, 18f * u, 21f * u)
                c.drawRoundRect(r, 2f * u, 2f * u, p)
                c.drawRect(6f * u, 7f * u, 18f * u, 10f * u, p)
                path.moveTo(19f * u, 4f * u)
                path.lineTo(15.5f * u, 4f * u)
                path.lineTo(14.5f * u, 3f * u)
                path.lineTo(9.5f * u, 3f * u)
                path.lineTo(8.5f * u, 4f * u)
                path.lineTo(5f * u, 4f * u)
                path.lineTo(5f * u, 6f * u)
                path.lineTo(19f * u, 6f * u)
                path.close()
                c.drawPath(path, p)
            }

            "recents" -> {
                p.style = Paint.Style.FILL
                val u = s / 24f
                r.set(3f * u, 5f * u, 7f * u, 19f * u)
                c.drawRoundRect(r, 1.2f * u, 1.2f * u, p)
                r.set(9f * u, 3f * u, 15f * u, 21f * u)
                c.drawRoundRect(r, 1.5f * u, 1.5f * u, p)
                r.set(17f * u, 5f * u, 21f * u, 19f * u)
                c.drawRoundRect(r, 1.2f * u, 1.2f * u, p)
            }

            else -> {}
        }

        synchronized(CACHE) {
            CACHE.put(key, b)
        }
        return b
    }
}