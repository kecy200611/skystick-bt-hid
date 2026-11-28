package com.skystick.hid.hid

/**
 * Standard USB-IF / Bluetooth HID Report Descriptor for a 4-Axis, 8-Way POV Hat, 16-Button Flight Stick.
 *
 * Recognized natively by Windows (joy.cpl / DirectInput), Linux (evdev/js), and macOS without any PC drivers.
 *
 * Report ID: 1
 * Payload size passed to BluetoothHidDevice.sendReport(device, REPORT_ID, payload): 11 bytes (88 bits):
 *  - Bytes 0..1 : X Axis  (Roll)     - int16 LE, range [-32767, +32767]
 *  - Bytes 2..3 : Y Axis  (Pitch)    - int16 LE, range [-32767, +32767]
 *  - Bytes 4..5 : Z Axis  (Throttle) - int16 LE, range [-32767, +32767]
 *  - Bytes 6..7 : Rz Axis (Rudder)   - int16 LE, range [-32767, +32767]
 *  - Byte  8    : Lower 4 bits = POV Hat (0=N, 1=NE, 2=E, 3=SE, 4=S, 5=SW, 6=W, 7=NW, 0x0F=Center/Null)
 *                 Upper 4 bits = Constant 0 padding
 *  - Bytes 9..10: 16 Tactical Buttons bitmask (uint16 LE, bit 0 = Button 1 ... bit 15 = Button 16)
 */
object HidDescriptor {

    const val REPORT_ID: Int = 1
    const val REPORT_BYTE_LENGTH: Int = 11

    const val AXIS_MIN: Int = -32767
    const val AXIS_MAX: Int = 32767

    const val HAT_CENTER: Int = 0x0F
    const val HAT_N: Int = 0
    const val HAT_NE: Int = 1
    const val HAT_E: Int = 2
    const val HAT_SE: Int = 3
    const val HAT_S: Int = 4
    const val HAT_SW: Int = 5
    const val HAT_W: Int = 6
    const val HAT_NW: Int = 7

    val JOYSTICK_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
        0x05.toByte(), 0x01.toByte(),                   // Usage Page (Generic Desktop)
        0x09.toByte(), 0x04.toByte(),                   // Usage (Joystick)
        0xA1.toByte(), 0x01.toByte(),                   // Collection (Application)
        0x85.toByte(), REPORT_ID.toByte(),              //   Report ID (1)

        // 4x 16-bit Signed Axes: X (Roll), Y (Pitch), Z (Throttle), Rz (Rudder)
        0x05.toByte(), 0x01.toByte(),                   //   Usage Page (Generic Desktop)
        0x09.toByte(), 0x30.toByte(),                   //   Usage (X)
        0x09.toByte(), 0x31.toByte(),                   //   Usage (Y)
        0x09.toByte(), 0x32.toByte(),                   //   Usage (Z)
        0x09.toByte(), 0x35.toByte(),                   //   Usage (Rz)
        0x16.toByte(), 0x01.toByte(), 0x80.toByte(),    //   Logical Minimum (-32767)
        0x26.toByte(), 0xFF.toByte(), 0x7F.toByte(),    //   Logical Maximum (32767)
        0x75.toByte(), 0x10.toByte(),                   //   Report Size (16)
        0x95.toByte(), 0x04.toByte(),                   //   Report Count (4)
        0x81.toByte(), 0x02.toByte(),                   //   Input (Data, Variable, Absolute)

        // 8-Way POV Hat Switch (4 bits) + 4-bit Padding
        0x05.toByte(), 0x01.toByte(),                   //   Usage Page (Generic Desktop)
        0x09.toByte(), 0x39.toByte(),                   //   Usage (Hat switch)
        0x15.toByte(), 0x00.toByte(),                   //   Logical Minimum (0)
        0x25.toByte(), 0x07.toByte(),                   //   Logical Maximum (7)
        0x35.toByte(), 0x00.toByte(),                   //   Physical Minimum (0)
        0x46.toByte(), 0x3B.toByte(), 0x01.toByte(),    //   Physical Maximum (315)
        0x65.toByte(), 0x14.toByte(),                   //   Unit (Eng Rot: Degrees)
        0x75.toByte(), 0x04.toByte(),                   //   Report Size (4)
        0x95.toByte(), 0x01.toByte(),                   //   Report Count (1)
        0x81.toByte(), 0x42.toByte(),                   //   Input (Data, Variable, Absolute, Null State)

        // Reset Physical/Unit state & pad remaining 4 bits to align to Byte 8
        0x65.toByte(), 0x00.toByte(),                   //   Unit (None)
        0x35.toByte(), 0x00.toByte(),                   //   Physical Minimum (0)
        0x45.toByte(), 0x00.toByte(),                   //   Physical Maximum (0)
        0x75.toByte(), 0x04.toByte(),                   //   Report Size (4)
        0x95.toByte(), 0x01.toByte(),                   //   Report Count (1)
        0x81.toByte(), 0x03.toByte(),                   //   Input (Constant, Variable, Absolute)

        // 16 Tactical Flight Buttons (2 bytes)
        0x05.toByte(), 0x09.toByte(),                   //   Usage Page (Button)
        0x19.toByte(), 0x01.toByte(),                   //   Usage Minimum (Button 1)
        0x29.toByte(), 0x10.toByte(),                   //   Usage Maximum (Button 16)
        0x15.toByte(), 0x00.toByte(),                   //   Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(),                   //   Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(),                   //   Report Size (1)
        0x95.toByte(), 0x10.toByte(),                   //   Report Count (16)
        0x81.toByte(), 0x02.toByte(),                   //   Input (Data, Variable, Absolute)

        0xC0.toByte()                                   // End Collection
    )

    /**
     * Converts normalized float [-1.0f, +1.0f] into symmetric signed 16-bit HID range [-32767, +32767].
     */
    fun normalizedToAxis16(value: Float): Int {
        val clamped = value.coerceIn(-1.0f, 1.0f)
        return Math.round(clamped * AXIS_MAX).coerceIn(AXIS_MIN, AXIS_MAX)
    }

    /**
     * Packs all axes, POV hat direction, and 16-button bitmask into an 11-byte HID input report payload.
     */
    fun packReport(
        rollX: Int,
        pitchY: Int,
        throttleZ: Int,
        rudderRz: Int,
        hatDirection: Int,
        buttonsMask: Int,
        outBuffer: ByteArray = ByteArray(REPORT_BYTE_LENGTH)
    ): ByteArray {
        require(outBuffer.size >= REPORT_BYTE_LENGTH) { "Buffer must be at least $REPORT_BYTE_LENGTH bytes" }

        val rx = rollX.coerceIn(AXIS_MIN, AXIS_MAX)
        val py = pitchY.coerceIn(AXIS_MIN, AXIS_MAX)
        val tz = throttleZ.coerceIn(AXIS_MIN, AXIS_MAX)
        val rz = rudderRz.coerceIn(AXIS_MIN, AXIS_MAX)
        val hat = if (hatDirection in 0..7) hatDirection else HAT_CENTER

        // X (Roll)
        outBuffer[0] = (rx and 0xFF).toByte()
        outBuffer[1] = ((rx shr 8) and 0xFF).toByte()

        // Y (Pitch)
        outBuffer[2] = (py and 0xFF).toByte()
        outBuffer[3] = ((py shr 8) and 0xFF).toByte()

        // Z (Throttle)
        outBuffer[4] = (tz and 0xFF).toByte()
        outBuffer[5] = ((tz shr 8) and 0xFF).toByte()

        // Rz (Rudder)
        outBuffer[6] = (rz and 0xFF).toByte()
        outBuffer[7] = ((rz shr 8) and 0xFF).toByte()

        // Hat switch (lower nibble) + 0 padding (upper nibble)
        outBuffer[8] = (hat and 0x0F).toByte()

        // 16 Buttons (uint16 LE)
        outBuffer[9] = (buttonsMask and 0xFF).toByte()
        outBuffer[10] = ((buttonsMask shr 8) and 0xFF).toByte()

        return outBuffer
    }
}
