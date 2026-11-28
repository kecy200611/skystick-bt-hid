package com.skystick.hid.sensor

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistent flight control tuning & cockpit configuration.
 */
data class FlightSettings(
    val maxRollDeg: Float = 40f,
    val maxPitchDeg: Float = 35f,
    val maxYawDeg: Float = 30f,
    val deadzone: Float = 0.03f,        // 3% center deadzone
    val expo: Float = 0.35f,            // 35% cubic expo for fine center aim
    val reportRateHz: Int = 85,         // 85Hz Bluetooth HID update rate
    val gyroYawEnabled: Boolean = false,// Default Touch Rudder; toggleable on HUD
    val rollModeFlat: Boolean = false,  // false = Yoke Steer (-Z), true = Flat Wing Tilt (+Y)
    val invertRoll: Boolean = false,
    val invertPitch: Boolean = false,
    val invertThrottle: Boolean = false,
    val invertYaw: Boolean = false
) {
    companion object {
        private const val PREFS_NAME = "skystick_flight_prefs"

        fun load(context: Context): FlightSettings {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return FlightSettings(
                maxRollDeg = sp.getFloat("maxRollDeg", 40f).coerceIn(15f, 80f),
                maxPitchDeg = sp.getFloat("maxPitchDeg", 35f).coerceIn(15f, 80f),
                maxYawDeg = sp.getFloat("maxYawDeg", 30f).coerceIn(15f, 75f),
                deadzone = sp.getFloat("deadzone", 0.03f).coerceIn(0f, 0.25f),
                expo = sp.getFloat("expo", 0.35f).coerceIn(0f, 0.85f),
                reportRateHz = sp.getInt("reportRateHz", 85).coerceIn(30, 120),
                gyroYawEnabled = sp.getBoolean("gyroYawEnabled", false),
                rollModeFlat = sp.getBoolean("rollModeFlat", false),
                invertRoll = sp.getBoolean("invertRoll", false),
                invertPitch = sp.getBoolean("invertPitch", false),
                invertThrottle = sp.getBoolean("invertThrottle", false),
                invertYaw = sp.getBoolean("invertYaw", false)
            )
        }

        fun save(context: Context, settings: FlightSettings) {
            val sp: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sp.edit()
                .putFloat("maxRollDeg", settings.maxRollDeg)
                .putFloat("maxPitchDeg", settings.maxPitchDeg)
                .putFloat("maxYawDeg", settings.maxYawDeg)
                .putFloat("deadzone", settings.deadzone)
                .putFloat("expo", settings.expo)
                .putInt("reportRateHz", settings.reportRateHz)
                .putBoolean("gyroYawEnabled", settings.gyroYawEnabled)
                .putBoolean("rollModeFlat", settings.rollModeFlat)
                .putBoolean("invertRoll", settings.invertRoll)
                .putBoolean("invertPitch", settings.invertPitch)
                .putBoolean("invertThrottle", settings.invertThrottle)
                .putBoolean("invertYaw", settings.invertYaw)
                .apply()
        }
    }
}
