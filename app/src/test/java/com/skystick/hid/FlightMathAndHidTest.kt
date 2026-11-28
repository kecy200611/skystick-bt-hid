package com.skystick.hid

import com.skystick.hid.hid.HidDescriptor
import com.skystick.hid.sensor.AttitudeTracker
import com.skystick.hid.sensor.FlightSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class FlightMathAndHidTest {

    @Test
    fun verifyHidReportPackingLayoutAndEndianness() {
        val payload = HidDescriptor.packReport(
            rollX = -32767,       // 0x8001 -> LE [0x01, 0x80]
            pitchY = 32767,       // 0x7FFF -> LE [0xFF, 0x7F]
            throttleZ = 0,        // 0x0000 -> LE [0x00, 0x00]
            rudderRz = 256,       // 0x0100 -> LE [0x00, 0x01]
            hatDirection = HidDescriptor.HAT_CENTER,
            buttonsMask = 0b1000_0000_0000_0001 // Button 1 and Button 16 pressed -> [0x01, 0x80]
        )

        assertEquals(11, payload.size)
        // X = -32767
        assertEquals(0x01.toByte(), payload[0])
        assertEquals(0x80.toByte(), payload[1])
        // Y = +32767
        assertEquals(0xFF.toByte(), payload[2])
        assertEquals(0x7F.toByte(), payload[3])
        // Z = 0
        assertEquals(0x00.toByte(), payload[4])
        assertEquals(0x00.toByte(), payload[5])
        // Rz = 256
        assertEquals(0x00.toByte(), payload[6])
        assertEquals(0x01.toByte(), payload[7])
        // Hat center = 0x0F
        assertEquals(0x0F.toByte(), payload[8])
        // Buttons 1 & 16
        assertEquals(0x01.toByte(), payload[9])
        assertEquals(0x80.toByte(), payload[10])
    }

    @Test
    fun verifyHidDescriptorBitAlignmentToWholeBytes() {
        val desc = HidDescriptor.JOYSTICK_REPORT_DESCRIPTOR
        // Must start with Usage Page (Generic Desktop) 0x05, 0x01 and end with End Collection 0xC0
        assertEquals(0x05.toByte(), desc[0])
        assertEquals(0x01.toByte(), desc[1])
        assertEquals(0xC0.toByte(), desc.last())

        // Parse HID short items and verify total Input report bits == 88 bits (11 bytes)
        var i = 0
        var reportSize = 0
        var reportCount = 0
        var totalInputBits = 0
        while (i < desc.size) {
            val prefix = desc[i].toInt() and 0xFF
            val sizeCode = prefix and 0x03
            val dataLen = if (sizeCode == 3) 4 else sizeCode
            val type = (prefix shr 2) and 0x03
            val tag = (prefix shr 4) and 0x0F

            if (type == 1 && tag == 7) { // Report Size
                reportSize = desc[i + 1].toInt() and 0xFF
            } else if (type == 1 && tag == 9) { // Report Count
                reportCount = desc[i + 1].toInt() and 0xFF
            } else if (type == 0 && tag == 8) { // Input Main Item
                totalInputBits += reportSize * reportCount
            }
            i += 1 + dataLen
        }
        assertEquals("Descriptor must parse cleanly to exact end", desc.size, i)
        assertEquals("Total input bits must be 88 (11 bytes)", 88, totalInputBits)
    }

    @Test
    fun verifyQuaternionRecenterAndDeadzoneExpo() {
        val tracker = AttitudeTracker()
        val settings = FlightSettings(maxRollDeg = 40f, maxPitchDeg = 40f, deadzone = 0.05f, expo = 0.5f)

        // First reading at arbitrary 30-deg tilt becomes neutral (0, 0, 0) automatically
        val halfRad = Math.toRadians(15.0)
        val initialOut = tracker.processRotationVector(
            vx = sin(halfRad).toFloat(),
            vy = 0f,
            vz = 0f,
            vw = cos(halfRad).toFloat(),
            displayRotation = 1,
            settings = settings
        )
        assertEquals(0f, initialOut.rollNormalized, 1e-4f)
        assertEquals(0f, initialOut.pitchNormalized, 1e-4f)

        // Small jitter within 5% deadzone (1 deg < 2 deg deadzone) must output exact 0
        val deadzoneOut = AttitudeTracker.applyDeadzoneAndExpo(1.0f, 40f, 0.05f, 0.5f)
        assertEquals(0f, deadzoneOut, 1e-6f)

        // Full deflection (40 deg) must output exact 1.0f
        val fullOut = AttitudeTracker.applyDeadzoneAndExpo(40.0f, 40f, 0.05f, 0.5f)
        assertEquals(1.0f, fullOut, 1e-5f)

        // Mid deflection with positive expo must be gentler than linear (< 0.5)
        val midOut = AttitudeTracker.applyDeadzoneAndExpo(20.0f, 40f, 0.0f, 0.5f)
        assertTrue(abs(midOut) < 0.5f && midOut > 0.2f)
    }
}
