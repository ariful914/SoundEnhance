package com.arif.soundenhance

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

class BoostDial(context: Context) : View(context) {
    var change: (Int) -> Unit = {}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bounds = RectF()
    private var gradient: Shader? = null
    private var limit = 5
    private var fraction = 0f
    private var target = -1f
    private var transition: ValueAnimator? = null
    private var tickPositions = FloatArray(0)
    private val waveLines = FloatArray(17 * 4)
    // Precompute each bar's phase so an entire frame needs just one sine/cosine pair.
    private val barSin = FloatArray(17) { sin((it - 8) * 1.16f) }
    private val barCos = FloatArray(17) { cos((it - 8) * 1.16f) }
    private var waveVisible = false
    private val pulse = object : Runnable {
        override fun run() {
            if (!active || !playing || !waveVisible || !ValueAnimator.areAnimatorsEnabled()) return
            invalidate()
            postDelayed(this, 33L)
        }
    }
    var playing = false
        set(value) {
            if (field == value) return
            field = value
            animateWave()
        }
    var active = false
        set(value) {
            if (field == value) return
            field = value
            animateWave()
        }

    fun setLevel(db: Int, max: Int) {
        if (limit != max) {
            limit = max
            if (!bounds.isEmpty) updateTicks()
        }
        val end = db.toFloat() / max
        if (target == end) {
            invalidate()
            return
        }
        transition?.cancel()
        target = end
        transition = ValueAnimator.ofFloat(fraction, end).apply {
            duration = 150
            addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun animateWave() {
        removeCallbacks(pulse)
        if (active && playing && waveVisible) post(pulse)
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        waveVisible = isVisible
        animateWave()
    }

    override fun onDetachedFromWindow() {
        waveVisible = false
        removeCallbacks(pulse)
        transition?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = min(w, h) * .43f
        bounds.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r)
        if (bounds.isEmpty) return
        gradient = LinearGradient(
            bounds.left, 0f, bounds.right, 0f,
            0xff52e5ff.toInt(), 0xff9283ff.toInt(), Shader.TileMode.CLAMP,
        )
        for (index in barSin.indices) {
            val x = bounds.centerX() + (index - 8) * r * .077f
            waveLines[index * 4] = x
            waveLines[index * 4 + 2] = x
        }
        updateTicks()
    }

    private fun updateTicks() {
        val r = bounds.width() / 2
        val centerX = bounds.centerX()
        val centerY = bounds.centerY()
        tickPositions = FloatArray((limit + 1) * 2)
        for (tick in 0..limit) {
            val angle = Math.toRadians(135.0 + tick * 270.0 / limit)
            val offset = tick * 2
            tickPositions[offset] = centerX + r * 1.12f * cos(angle).toFloat()
            tickPositions[offset + 1] = centerY + r * 1.12f * sin(angle).toFloat()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val r = bounds.width() / 2
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * .072f
        paint.color = 0xff303c56.toInt()
        canvas.drawArc(bounds,135f,270f,false,paint)
        paint.shader = gradient
        canvas.drawArc(bounds,135f,270f*fraction,false,paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = 0xff8191ae.toInt()
        for (i in 0..limit) {
            val offset = i * 2
            canvas.drawCircle(tickPositions[offset], tickPositions[offset + 1], r * .016f, paint)
        }
        val a = Math.toRadians(135.0 + fraction * 270.0)
        paint.color = Color.WHITE
        canvas.drawCircle(cx+r*cos(a).toFloat(),cy+r*sin(a).toFloat(),r*.082f,paint)
        paint.strokeWidth = r*.041f
        paint.shader = if (active) gradient else null
        paint.color = 0xff65718b.toInt()
        val phase = if (active && playing && ValueAnimator.areAnimatorsEnabled()) {
            (android.os.SystemClock.uptimeMillis() % 1900L) * (6.283185f / 1900f)
        } else 0f
        val phaseSin = sin(phase)
        val phaseCos = cos(phase)
        val y = cy + r * .69f
        for (i in barSin.indices) {
            val wave = abs(phaseSin * barCos[i] + phaseCos * barSin[i])
            val h = r * (.024f + (.11f - .011f * abs(i - 8)) * wave)
            waveLines[i * 4 + 1] = y - h
            waveLines[i * 4 + 3] = y + h
        }
        canvas.drawLines(waveLines, paint)
        paint.shader = null
    }

    // The standard seek bar provides the same adjustment for keyboard and TalkBack.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x - bounds.centerX()
        val y = event.y - bounds.centerY()
        val angle = (Math.toDegrees(atan2(y, x).toDouble()) + 225) % 360
        val distance = hypot(x, y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (distance !in bounds.width() * .35f..bounds.width() * .6f || angle > 270) return false
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
            }
            MotionEvent.ACTION_MOVE -> Unit
            else -> return true
        }
        if (distance >= bounds.width() * .35f && angle <= 270) {
            change((angle * limit / 270).roundToInt())
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
