package com.skystick.hid.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Fighter-Jet HUD Artificial Horizon (ADI) & Stick Output Vector Indicator.
 */
class ArtificialHorizonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var rollDeg: Float = 0f
    private var pitchDeg: Float = 0f
    private var stickX: Float = 0f // [-1, +1]
    private var stickY: Float = 0f // [-1, +1]
    private var weaponFiring: Boolean = false

    private val clipPath = Path()

    private val bgSkyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0D2137")
        style = Paint.Style.FILL
    }
    private val bgGroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D1912")
        style = Paint.Style.FILL
    }
    private val hudGreenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val hudDimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4CAF50")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        alpha = 150
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#29435C")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val vectorDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.FILL
    }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        textSize = 19f
        isFakeBoldText = true
    }

    fun updateHud(
        rollDeg: Float,
        pitchDeg: Float,
        rollNormalized: Float,
        pitchNormalized: Float,
        firing: Boolean
    ) {
        this.rollDeg = rollDeg
        this.pitchDeg = pitchDeg
        this.stickX = rollNormalized.coerceIn(-1f, 1f)
        this.stickY = pitchNormalized.coerceIn(-1f, 1f)
        this.weaponFiring = firing
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = min(width, height) * 0.46f
        if (radius <= 10f) return

        // Circular HUD aperture
        val saveCount = canvas.save()
        clipPath.reset()
        clipPath.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // Rotate & translate artificial horizon
        canvas.save()
        canvas.rotate(-rollDeg, cx, cy)
        val pxPerDeg = radius / 40f
        val horizonY = cy + pitchDeg * pxPerDeg

        canvas.drawRect(cx - radius * 2f, horizonY - radius * 4f, cx + radius * 2f, horizonY, bgSkyPaint)
        canvas.drawRect(cx - radius * 2f, horizonY, cx + radius * 2f, horizonY + radius * 4f, bgGroundPaint)
        canvas.drawLine(cx - radius * 1.5f, horizonY, cx + radius * 1.5f, horizonY, hudGreenPaint)

        // Pitch ladder (-30, -20, -10, +10, +20, +30)
        val ladderAngles = intArrayOf(-30, -20, -10, 10, 20, 30)
        for (ang in ladderAngles) {
            val y = horizonY - ang * pxPerDeg
            val barHalfW = if (ang % 20 == 0) radius * 0.34f else radius * 0.20f
            canvas.drawLine(cx - barHalfW, y, cx - barHalfW * 0.35f, y, hudDimPaint)
            canvas.drawLine(cx + barHalfW * 0.35f, y, cx + barHalfW, y, hudDimPaint)
        }
        canvas.restore()

        // Crosshair grid inside HUD
        canvas.drawLine(cx - radius, cy, cx - radius * 0.78f, cy, hudDimPaint)
        canvas.drawLine(cx + radius * 0.78f, cy, cx + radius, cy, hudDimPaint)
        canvas.drawLine(cx, cy - radius, cx, cy - radius * 0.78f, hudDimPaint)
        canvas.drawLine(cx, cy + radius * 0.78f, cx, cy + radius, hudDimPaint)

        // Fixed aircraft boresight wings (— v —)
        val wingW = radius * 0.24f
        canvas.drawLine(cx - wingW, cy, cx - wingW * 0.35f, cy, hudGreenPaint)
        canvas.drawLine(cx + wingW * 0.35f, cy, cx + wingW, cy, hudGreenPaint)
        canvas.drawCircle(cx, cy, 4f, hudGreenPaint)

        // Live HID Joystick X/Y output vector dot
        val dotX = cx + stickX * (radius * 0.82f)
        val dotY = cy + stickY * (radius * 0.82f)
        vectorDotPaint.color = if (weaponFiring) Color.parseColor("#FF5252") else Color.parseColor("#00E5FF")
        canvas.drawLine(cx, cy, dotX, dotY, hudDimPaint)
        canvas.drawCircle(dotX, dotY, 9f, vectorDotPaint)

        canvas.restoreToCount(saveCount)

        // Outer HUD bezel ring
        ringPaint.color = if (weaponFiring) Color.parseColor("#FF5252") else Color.parseColor("#29435C")
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // Telemetry overlay corners
        val rStr = String.format("R %+.0f°", rollDeg)
        val pStr = String.format("P %+.0f°", pitchDeg)
        canvas.drawText(rStr, 8f, 24f, hudTextPaint)
        val pw = hudTextPaint.measureText(pStr)
        canvas.drawText(pStr, width - pw - 8f, 24f, hudTextPaint)
    }
}
