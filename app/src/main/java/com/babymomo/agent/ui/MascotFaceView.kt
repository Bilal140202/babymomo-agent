package com.babymomo.agent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * Custom Canvas view rendering the Babymomo mascot with independently
 * animated eyes (real blinking + subtle gaze), halo, ears, blushes, and :3 mouth.
 */
class MascotFaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var leftEyeOpenness: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var rightEyeOpenness: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var lookX: Float = 0f
        set(value) {
            field = value.coerceIn(-1f, 1f)
            invalidate()
        }

    var lookY: Float = 0f
        set(value) {
            field = value.coerceIn(-1f, 1f)
            invalidate()
        }

    var headTiltDeg: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#6750A4")
    }
    private val earOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7C4DFF")
    }
    private val earInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#80F5E4")
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFF")
        setShadowLayer(4f, 0f, 2f, Color.argb(40, 40, 20, 80))
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#A7F3FF")
        setShadowLayer(6f, 0f, 0f, Color.parseColor("#4DD0E1"))
    }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A172B")
    }
    private val closedEyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1A172B")
    }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64FFDA")
    }
    private val whiteDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9EB5")
    }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#2A2438")
    }

    private val tmpPath = Path()
    private val tmpRect = RectF()
    private var blinkAnimator: ValueAnimator? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun blinkOnce(durationMs: Long = 280L) {
        blinkAnimator?.cancel()
        blinkAnimator = ValueAnimator.ofFloat(1f, 0f, 1f).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                leftEyeOpenness = v
                rightEyeOpenness = v
            }
            start()
        }
    }

    fun winkOnce(durationMs: Long = 460L) {
        blinkAnimator?.cancel()
        leftEyeOpenness = 1f
        blinkAnimator = ValueAnimator.ofFloat(1f, 0f, 0f, 1f).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                rightEyeOpenness = anim.animatedValue as Float
            }
            start()
        }
    }

    fun animateLook(targetX: Float, targetY: Float = 0f, durationMs: Long = 220L) {
        val startX = lookX
        val startY = lookY
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                lookX = startX + (targetX - startX) * t
                lookY = startY + (targetY - startY) * t
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            Color.parseColor("#EADCF8"),
            Color.parseColor("#C5C6F5"),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f - 3f

        // Circular badge background
        canvas.drawCircle(cx, cy, r, bgPaint)
        borderPaint.strokeWidth = r * 0.07f
        canvas.drawCircle(cx, cy, r - borderPaint.strokeWidth / 2f, borderPaint)

        canvas.save()
        canvas.rotate(headTiltDeg, cx, cy)

        // Cyan AI halo above head
        haloPaint.strokeWidth = r * 0.07f
        tmpRect.set(cx - r * 0.24f, cy - r * 0.72f, cx + r * 0.24f, cy - r * 0.56f)
        canvas.drawOval(tmpRect, haloPaint)

        // Left & right cat-fox ears
        drawEar(canvas, cx, cy, r, isLeft = true)
        drawEar(canvas, cx, cy, r, isLeft = false)

        // White rounded head
        val headW = r * 1.24f
        val headH = r * 0.98f
        val headLeft = cx - headW / 2f
        val headTop = cy - r * 0.34f
        tmpRect.set(headLeft, headTop, headLeft + headW, headTop + headH)
        canvas.drawRoundRect(tmpRect, r * 0.48f, r * 0.46f, facePaint)

        // Cheek blushes
        val blushY = cy + r * 0.27f
        val blushOffsetX = r * 0.34f
        tmpRect.set(cx - blushOffsetX - r * 0.10f, blushY - r * 0.055f, cx - blushOffsetX + r * 0.10f, blushY + r * 0.055f)
        canvas.drawOval(tmpRect, blushPaint)
        tmpRect.set(cx + blushOffsetX - r * 0.10f, blushY - r * 0.055f, cx + blushOffsetX + r * 0.10f, blushY + r * 0.055f)
        canvas.drawOval(tmpRect, blushPaint)

        // Cute :3 mouth
        mouthPaint.strokeWidth = r * 0.065f
        val mouthY = cy + r * 0.28f
        val mw = r * 0.11f
        tmpPath.reset()
        tmpPath.moveTo(cx - mw * 1.8f, mouthY - mw * 0.25f)
        tmpPath.quadTo(cx - mw * 0.9f, mouthY + mw * 0.85f, cx, mouthY)
        tmpPath.quadTo(cx + mw * 0.9f, mouthY + mw * 0.85f, cx + mw * 1.8f, mouthY - mw * 0.25f)
        canvas.drawPath(tmpPath, mouthPaint)

        // Real animated eyes (each eye can blink or wink independently!)
        val eyeY = cy + r * 0.09f
        val eyeOffsetX = r * 0.26f
        val eyeRadius = r * 0.145f
        drawEye(canvas, cx - eyeOffsetX, eyeY, eyeRadius, leftEyeOpenness)
        drawEye(canvas, cx + eyeOffsetX, eyeY, eyeRadius, rightEyeOpenness)

        canvas.restore()
    }

    private fun drawEar(canvas: Canvas, cx: Float, cy: Float, r: Float, isLeft: Boolean) {
        val dir = if (isLeft) -1f else 1f
        // Outer purple ear
        tmpPath.reset()
        tmpPath.moveTo(cx + dir * r * 0.18f, cy - r * 0.22f)
        tmpPath.quadTo(cx + dir * r * 0.52f, cy - r * 0.66f, cx + dir * r * 0.60f, cy - r * 0.52f)
        tmpPath.quadTo(cx + dir * r * 0.66f, cy - r * 0.12f, cx + dir * r * 0.48f, cy + r * 0.04f)
        tmpPath.close()
        canvas.drawPath(tmpPath, earOuterPaint)

        // Inner mint-cyan ear
        tmpPath.reset()
        tmpPath.moveTo(cx + dir * r * 0.26f, cy - r * 0.20f)
        tmpPath.quadTo(cx + dir * r * 0.48f, cy - r * 0.52f, cx + dir * r * 0.53f, cy - r * 0.42f)
        tmpPath.quadTo(cx + dir * r * 0.55f, cy - r * 0.16f, cx + dir * r * 0.44f, cy - r * 0.05f)
        tmpPath.close()
        canvas.drawPath(tmpPath, earInnerPaint)
    }

    private fun drawEye(canvas: Canvas, ex: Float, ey: Float, er: Float, openness: Float) {
        if (openness <= 0.18f) {
            // Closed happy/blinking eye arc
            closedEyePaint.strokeWidth = er * 0.34f
            tmpPath.reset()
            tmpPath.moveTo(ex - er * 0.95f, ey + er * 0.1f)
            tmpPath.quadTo(ex, ey - er * 0.35f, ex + er * 0.95f, ey + er * 0.1f)
            canvas.drawPath(tmpPath, closedEyePaint)
            return
        }

        val curH = er * openness
        val gx = lookX * er * 0.22f
        val gy = lookY * er * 0.15f

        tmpRect.set(ex - er + gx, ey - curH + gy, ex + er + gx, ey + curH + gy)
        canvas.drawOval(tmpRect, eyePaint)

        if (openness > 0.55f) {
            // White highlight dot
            canvas.drawCircle(ex - er * 0.32f + gx, ey - curH * 0.35f + gy, er * 0.26f, whiteDotPaint)
            // Cyan star sparkle
            val sx = ex + er * 0.28f + gx
            val sy = ey + curH * 0.28f + gy
            val sr = er * 0.30f
            tmpPath.reset()
            tmpPath.moveTo(sx, sy - sr)
            tmpPath.lineTo(sx + sr * 0.32f, sy - sr * 0.32f)
            tmpPath.lineTo(sx + sr, sy)
            tmpPath.lineTo(sx + sr * 0.32f, sy + sr * 0.32f)
            tmpPath.lineTo(sx, sy + sr)
            tmpPath.lineTo(sx - sr * 0.32f, sy + sr * 0.32f)
            tmpPath.lineTo(sx - sr, sy)
            tmpPath.lineTo(sx - sr * 0.32f, sy - sr * 0.32f)
            tmpPath.close()
            canvas.drawPath(tmpPath, sparklePaint)
        }
    }
}
