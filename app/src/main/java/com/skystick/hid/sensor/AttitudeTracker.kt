package com.skystick.hid.sensor

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Gimbal-lock-free Quaternion Attitude Tracker designed for Android Sensor.TYPE_GAME_ROTATION_VECTOR.
 *
 * Computes relative 3D axis-angle attitude in screen-local coordinates relative to any user-chosen
 * comfortable grip orientation (Recenter), then applies smooth deadzone and cubic exponential curves.
 */
class AttitudeTracker {

    data class AttitudeOutput(
        val rollDeg: Float,
        val pitchDeg: Float,
        val yawDeg: Float,
        val rollNormalized: Float,
        val pitchNormalized: Float,
        val yawNormalized: Float
    )

    private var hasReference = false
    private var refX = 0f
    private var refY = 0f
    private var refZ = 0f
    private var refW = 1f

    private var lastX = 0f
    private var lastY = 0f
    private var lastZ = 0f
    private var lastW = 1f
    private var hasSample = false

    /**
     * Records the current phone grip orientation as the new (0, 0, 0) neutral origin.
     */
    @Synchronized
    fun recenter() {
        if (hasSample) {
            refX = lastX
            refY = lastY
            refZ = lastZ
            refW = lastW
            hasReference = true
        } else {
            hasReference = false
        }
    }

    /**
     * Processes a rotation vector sample (x, y, z, optional w) and returns flight control outputs.
     *
     * @param displayRotation Surface.ROTATION_0 (0), ROTATION_90 (1), ROTATION_180 (2), ROTATION_270 (3)
     */
    @Synchronized
    fun processRotationVector(
        vx: Float,
        vy: Float,
        vz: Float,
        vw: Float?,
        displayRotation: Int,
        settings: FlightSettings
    ): AttitudeOutput {
        val computedW = vw ?: run {
            val sq = 1f - (vx * vx + vy * vy + vz * vz)
            if (sq > 0f) sqrt(sq) else 0f
        }

        val norm = sqrt(vx * vx + vy * vy + vz * vz + computedW * computedW)
        val qx: Float
        val qy: Float
        val qz: Float
        val qw: Float
        if (norm > 1e-6f) {
            qx = vx / norm
            qy = vy / norm
            qz = vz / norm
            qw = computedW / norm
        } else {
            qx = 0f
            qy = 0f
            qz = 0f
            qw = 1f
        }

        lastX = qx
        lastY = qy
        lastZ = qz
        lastW = qw
        hasSample = true

        if (!hasReference) {
            refX = qx
            refY = qy
            refZ = qz
            refW = qw
            hasReference = true
        }

        // Relative quaternion in local device body frame: q_rel = conjugate(q_ref) * q_cur
        val px = -refX
        val py = -refY
        val pz = -refZ
        val pw = refW

        var rx = pw * qx + px * qw + py * qz - pz * qy
        var ry = pw * qy - px * qz + py * qw + pz * qx
        var rz = pw * qz + px * qy - py * qx + pz * qw
        var rw = pw * qw - px * qx - py * qy - pz * qz

        // Enforce shortest-path hemisphere to prevent 180-degree sign discontinuity
        if (rw < 0f) {
            rx = -rx
            ry = -ry
            rz = -rz
            rw = -rw
        }

        // Convert unit quaternion into 3D rotation vector in degrees
        val vMag = sqrt(rx * rx + ry * ry + rz * rz)
        val devDegX: Float
        val devDegY: Float
        val devDegZ: Float
        if (vMag > 1e-6f) {
            val angleRad = 2.0 * atan2(vMag.toDouble(), rw.toDouble())
            val scale = (Math.toDegrees(angleRad) / vMag.toDouble()).toFloat()
            devDegX = rx * scale
            devDegY = ry * scale
            devDegZ = rz * scale
        } else {
            devDegX = 0f
            devDegY = 0f
            devDegZ = 0f
        }

        // Remap device local axes -> screen local axes (+X right, +Y up, +Z out of screen)
        val scrDegX: Float
        val scrDegY: Float
        val scrDegZ: Float = devDegZ
        when (displayRotation) {
            1 -> { // Surface.ROTATION_90 (Standard Landscape)
                scrDegX = -devDegY
                scrDegY = devDegX
            }
            2 -> { // Surface.ROTATION_180
                scrDegX = -devDegX
                scrDegY = -devDegY
            }
            3 -> { // Surface.ROTATION_270 (Reverse Landscape)
                scrDegX = devDegY
                scrDegY = -devDegX
            }
            else -> { // Surface.ROTATION_0 (Portrait)
                scrDegX = devDegX
                scrDegY = devDegY
            }
        }

        // Pitch: +scrDegX = pulling top edge towards user (Pitch Up +Y)
        val pitchDeg = scrDegX

        // Roll & Yaw depending on grip mode:
        // - Yoke mode (default): Roll = -scrDegZ (steering clockwise = right bank), Yaw = +scrDegY
        // - Flat mode:           Roll = +scrDegY (tilting right wing down = right bank), Yaw = -scrDegZ
        val rollDeg: Float
        val yawDeg: Float
        if (settings.rollModeFlat) {
            rollDeg = scrDegY
            yawDeg = -scrDegZ
        } else {
            rollDeg = -scrDegZ
            yawDeg = scrDegY
        }

        val rollNorm = applyDeadzoneAndExpo(
            angleDeg = rollDeg,
            maxAngleDeg = settings.maxRollDeg,
            deadzone = settings.deadzone,
            expo = settings.expo,
            invert = settings.invertRoll
        )
        val pitchNorm = applyDeadzoneAndExpo(
            angleDeg = pitchDeg,
            maxAngleDeg = settings.maxPitchDeg,
            deadzone = settings.deadzone,
            expo = settings.expo,
            invert = settings.invertPitch
        )
        val yawNorm = applyDeadzoneAndExpo(
            angleDeg = yawDeg,
            maxAngleDeg = settings.maxYawDeg,
            deadzone = settings.deadzone,
            expo = settings.expo,
            invert = settings.invertYaw
        )

        return AttitudeOutput(
            rollDeg = rollDeg,
            pitchDeg = pitchDeg,
            yawDeg = yawDeg,
            rollNormalized = rollNorm,
            pitchNormalized = pitchNorm,
            yawNormalized = yawNorm
        )
    }

    companion object {
        /**
         * Maps raw tilt angle into [-1.0f, +1.0f] with smooth deadzone rescaling and cubic expo curve.
         */
        fun applyDeadzoneAndExpo(
            angleDeg: Float,
            maxAngleDeg: Float,
            deadzone: Float,
            expo: Float,
            invert: Boolean = false
        ): Float {
            val safeMax = maxAngleDeg.coerceAtLeast(5f)
            val dz = deadzone.coerceIn(0f, 0.45f)
            val ex = expo.coerceIn(0f, 1f)

            val raw = (angleDeg / safeMax).coerceIn(-1f, 1f)
            val mag = abs(raw)
            if (mag <= dz) return 0f

            val rescaled = ((mag - dz) / (1f - dz)).coerceIn(0f, 1f)
            val curved = (1f - ex) * rescaled + ex * (rescaled * rescaled * rescaled)
            val signed = sign(raw) * curved
            return if (invert) -signed else signed
        }
    }
}
