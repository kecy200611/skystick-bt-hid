package com.skystick.hid.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.skystick.hid.hid.HidDescriptor
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * 8-Way POV Hat Switch (Coolie Hat) for cockpit camera look-around.
 * Outputs standard USB HID Hat values: 0=N, 1=NE, 2=E, 3=SE, 4=S, 5=SW, 6=W, 7=NW, 0x0F=Center.
 */
class PovHatView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onHatDirectionChanged: ((Int) -> Unit)? = null
    var hapticHelper: HapticHelper? = null

    private var currentDirection: Int = HidDescriptor.HAT_CENTER
    private var knobOffsetX: Float = 0f
    private var knobOffsetY: Float = 0f

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#131C27")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2E445B")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#607D8B")
        style = Paint.Style.FILL
    }
    private val activeTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.FILL
    }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#243447")
        style = Paint.Style.FILL
    }
    private val capBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#90A4AE")
        textSize = 18f
        isFakeBoldText = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(width, height) * 0.45f
        if (radius <= 8f) return

        canvas.drawCircle(cx, cy, radius, basePaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // Draw 8 directional nodes (0 = North = -90 deg, clockwise every 45 deg)
        for (dir in 0..7) {
            val rad = Math.toRadians((dir * 45.0) - 90.0)
            val tx = cx + (radius * 0.78f * cos(rad)).toFloat()
            val ty = cy + (radius * 0.78f * sin(rad)).toFloat()
            val isSelected = (dir == currentDirection)
            canvas.drawCircle(
                tx,
                ty,
                if (isSelected) 8.5f else 4.5f,
                if (isSelected) activeTickPaint else tickPaint
            )
        }

        // Draw POV thumb cap
        val capR = radius * 0.38f
        val kx = cx + knobOffsetX * (radius * 0.38f)
        val ky = cy + knobOffsetY * (radius * 0.38f)
        canvas.drawCircle(kx, ky, capR, capPaint)
        canvas.drawCircle(kx, ky, capR, capBorderPaint)

        val label = "POV"
        val lw = labelPaint.measureText(label)
        canvas.drawText(label, kx - lw * 0.5f, ky + 6f, labelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(width, height) * 0.45f
        if (radius <= 1f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val dx = event.x - cx
                val dy = event.y - cy
                val dist = hypot(dx, dy)
                val normDist = (dist / radius).coerceIn(0f, 1f)

                if (normDist < 0.28f) {
                    knobOffsetX = dx / radius
                    knobOffsetY = dy / radius
                    setDirection(HidDescriptor.HAT_CENTER)
                } else {
                    val scale = normDist / dist
                    knobOffsetX = dx * scale
                    knobOffsetY = dy * scale
                    // Angle from North (0 deg = Up, clockwise 0..360)
                    var deg = Math.toDegrees(atan2(dx.toDouble(), (-dy).toDouble()))
                    if (deg < 0.0) deg += 360.0
                    val sector = (((deg + 22.5) / 45.0).toInt()) % 8
                    setDirection(sector)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                knobOffsetX = 0f
                knobOffsetY = 0f
                setDirection(HidDescriptor.HAT_CENTER)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun setDirection(newDir: Int) {
        if (newDir != currentDirection) {
            currentDirection = newDir
            hapticHelper?.tick()
            onHatDirectionChanged?.invoke(newDir)
        }
    }
}
