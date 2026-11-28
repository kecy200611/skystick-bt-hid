package com.skystick.hid.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Locking HOTAS Throttle Quadrant Slider (0% IDLE -> 50% MIL -> 80% AB GATE -> 100% MAX).
 * Retains thrust percentage when finger is lifted, with tactile detent clicks.
 */
class ThrottleSliderView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onThrottleChanged: ((Float) -> Unit)? = null
    var hapticHelper: HapticHelper? = null

    var throttle: Float = 0f
        private set

    private var lastDetentZone: Int = 0 // 0=idle, 1=low, 2=50%, 3=mid, 4=80%AB, 5=high, 6=100%

    private val trackRect = RectF()
    private val fillRect = RectF()
    private val knobRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111923")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A3B4C")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#546E7A")
        strokeWidth = 2f
    }
    private val abGatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF9100")
        strokeWidth = 3.5f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#263545")
        style = Paint.Style.FILL
    }
    private val knobStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CFD8DC")
        textSize = 24f
        isFakeBoldText = true
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#78909C")
        textSize = 19f
    }

    fun setThrottleValue(value: Float, notify: Boolean = true) {
        val clamped = value.coerceIn(0f, 1f)
        throttle = clamped
        lastDetentZone = computeZone(clamped)
        invalidate()
        if (notify) {
            onThrottleChanged?.invoke(clamped)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val padX = w * 0.16f
        val padY = 34f
        trackRect.set(padX, padY, w - padX, h - padY)
        fillPaint.shader = LinearGradient(
            0f, trackRect.bottom,
            0f, trackRect.top,
            intArrayOf(
                Color.parseColor("#00C853"),
                Color.parseColor("#00E676"),
                Color.parseColor("#FFB300"),
                Color.parseColor("#FF3D00")
            ),
            floatArrayOf(0f, 0.55f, 0.80f, 1.0f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (trackRect.height() <= 0f) return

        // Draw outer recessed track
        canvas.drawRoundRect(trackRect, 14f, 14f, bgPaint)
        canvas.drawRoundRect(trackRect, 14f, 14f, borderPaint)

        // Draw graduation ticks (0, 25, 50, 75, 80 AB, 100)
        val marks = floatArrayOf(0f, 0.25f, 0.50f, 0.80f, 1.0f)
        for (m in marks) {
            val y = trackRect.bottom - m * trackRect.height()
            val isAb = abs(m - 0.80f) < 0.01f
            val isHalf = abs(m - 0.50f) < 0.01f
            val paint = if (isAb) abGatePaint else tickPaint
            canvas.drawLine(trackRect.left - 12f, y, trackRect.right + 12f, y, paint)
            if (isAb) {
                canvas.drawText("AB", 4f, y + 6f, labelPaint.apply { color = Color.parseColor("#FF9100") })
            } else if (isHalf) {
                canvas.drawText("50", 4f, y + 6f, labelPaint.apply { color = Color.parseColor("#90A4AE") })
            }
        }

        // Draw thrust fill
        val currentY = trackRect.bottom - throttle * trackRect.height()
        fillRect.set(trackRect.left + 4f, currentY, trackRect.right - 4f, trackRect.bottom - 4f)
        if (fillRect.height() > 1f) {
            canvas.drawRoundRect(fillRect, 10f, 10f, fillPaint)
        }

        // Draw physical-style throttle grip handle
        val knobHalfH = 24f
        knobRect.set(8f, currentY - knobHalfH, width - 8f, currentY + knobHalfH)
        knobStrokePaint.color = if (throttle >= 0.80f) {
            Color.parseColor("#FF9100")
        } else {
            Color.parseColor("#00E676")
        }
        canvas.drawRoundRect(knobRect, 12f, 12f, knobPaint)
        canvas.drawRoundRect(knobRect, 12f, 12f, knobStrokePaint)

        val pct = Math.round(throttle * 100f)
        val text = if (pct >= 81) "AB $pct%" else "THR $pct%"
        val tw = textPaint.measureText(text)
        canvas.drawText(text, (width - tw) * 0.5f, currentY + 8f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(touchY: Float) {
        if (trackRect.height() <= 1f) return
        var raw = ((trackRect.bottom - touchY) / trackRect.height()).coerceIn(0f, 1f)

        // Subtle magnetic detents at 0%, 50%, 80% (AB gate), and 100%
        raw = when {
            raw < 0.02f -> 0f
            abs(raw - 0.50f) < 0.018f -> 0.50f
            abs(raw - 0.80f) < 0.016f -> 0.80f
            raw > 0.98f -> 1.0f
            else -> raw
        }

        val newZone = computeZone(raw)
        if (newZone != lastDetentZone) {
            when (newZone) {
                0, 4, 6 -> hapticHelper?.heavyDetent() // 0% IDLE, 80% AB Gate, 100% MAX
                2 -> hapticHelper?.detent()            // 50% MIL Cruise
            }
            lastDetentZone = newZone
        }

        if (abs(raw - throttle) > 0.0005f) {
            throttle = raw
            invalidate()
            onThrottleChanged?.invoke(throttle)
        }
    }

    private fun computeZone(v: Float): Int = when {
        v <= 0.001f -> 0
        v < 0.48f -> 1
        v <= 0.52f -> 2
        v < 0.785f -> 3
        v <= 0.815f -> 4
        v < 0.999f -> 5
        else -> 6
    }
}
