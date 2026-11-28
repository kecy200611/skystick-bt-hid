package com.skystick.hid.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Spring-centering Horizontal Rudder Pedal Touch Bar (Rz Axis).
 * Overrides gyro yaw while touched; automatically springs back to 0 on release.
 */
class RudderBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onRudderTouchChanged: ((value: Float, isTouching: Boolean) -> Unit)? = null
    var hapticHelper: HapticHelper? = null

    var isUserTouching: Boolean = false
        private set

    private var rudderValue: Float = 0f // [-1.0, +1.0]
    private var wasCentered: Boolean = true

    private val rect = RectF()
    private val barRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111923")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A3B4C")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.FILL
    }
    private val centerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#90A4AE")
        strokeWidth = 3f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0BEC5")
        textSize = 20f
        isFakeBoldText = true
    }

    /**
     * Updates the displayed rudder deflection when driven by Gyro Yaw (while user is not touching).
     */
    fun setExternalDisplayValue(value: Float) {
        if (!isUserTouching) {
            rudderValue = value.coerceIn(-1f, 1f)
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 6f
        rect.set(pad, pad, width - pad, height - pad)
        if (rect.width() <= 10f) return

        canvas.drawRoundRect(rect, 12f, 12f, bgPaint)
        canvas.drawRoundRect(rect, 12f, 12f, borderPaint)

        val cx = width * 0.5f
        val targetX = cx + rudderValue * (rect.width() * 0.46f)

        // Draw deflection bar from center
        val left = minOf(cx, targetX)
        val right = maxOf(cx, targetX)
        barRect.set(left, rect.top + 6f, right, rect.bottom - 6f)
        activePaint.color = if (isUserTouching) Color.parseColor("#00E676") else Color.parseColor("#00B0FF")
        if (barRect.width() > 2f) {
            canvas.drawRoundRect(barRect, 6f, 6f, activePaint)
        }

        // Center notch & thumb puck
        canvas.drawLine(cx, rect.top, cx, rect.bottom, centerTickPaint)
        canvas.drawCircle(targetX, height * 0.5f, (height * 0.34f).coerceAtLeast(10f), activePaint)

        val pct = Math.round(rudderValue * 100f)
        val label = String.format("◀ RUDDER (方向舵) %+d%% ▶", pct)
        val tw = textPaint.measureText(label)
        canvas.drawText(label, cx - tw * 0.5f, height * 0.5f + 7f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val halfW = (width * 0.45f).coerceAtLeast(1f)
        val cx = width * 0.5f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isUserTouching = true
                var v = ((event.x - cx) / halfW).coerceIn(-1f, 1f)
                if (abs(v) < 0.04f) {
                    v = 0f
                    if (!wasCentered) {
                        hapticHelper?.tick()
                        wasCentered = true
                    }
                } else {
                    wasCentered = false
                }
                rudderValue = v
                invalidate()
                onRudderTouchChanged?.invoke(rudderValue, true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isUserTouching = false
                wasCentered = true
                rudderValue = 0f
                hapticHelper?.tick()
                invalidate()
                onRudderTouchChanged?.invoke(0f, false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
