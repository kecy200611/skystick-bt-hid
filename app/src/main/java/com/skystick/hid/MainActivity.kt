package com.skystick.hid

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.skystick.hid.hid.FlightHidService
import com.skystick.hid.sensor.AttitudeTracker
import com.skystick.hid.sensor.FlightSettings
import com.skystick.hid.ui.ArtificialHorizonView
import com.skystick.hid.ui.HapticHelper
import com.skystick.hid.ui.PovHatView
import com.skystick.hid.ui.RudderBarView
import com.skystick.hid.ui.ThrottleSliderView

class MainActivity : AppCompatActivity(), SensorEventListener, FlightHidService.StatusListener {

    private lateinit var haptic: HapticHelper
    private lateinit var settings: FlightSettings
    private val attitudeTracker = AttitudeTracker()

    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null

    private var hidService: FlightHidService? = null
    private var serviceBound = false

    // UI References
    private lateinit var tvBtStatus: TextView
    private lateinit var tvTelemetry: TextView
    private lateinit var btnYawMode: TextView
    private lateinit var btnRecenter: View
    private lateinit var btnSettings: View
    private lateinit var throttleSlider: ThrottleSliderView
    private lateinit var btnThrottleZero: View
    private lateinit var adiHorizon: ArtificialHorizonView
    private lateinit var rudderBar: RudderBarView
    private lateinit var povHat: PovHatView

    private var currentThrottle: Float = 0f
    private var currentRudderOut: Float = 0f
    private var triggerFiring: Boolean = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasBluetoothPermission()) {
            startAndBindHidService()
        } else {
            tvBtStatus.text = "⚠ 缺少藍牙權限（點擊授權）"
            tvBtStatus.setTextColor(Color.parseColor("#FF5252"))
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? FlightHidService.LocalBinder ?: return
            val svc = localBinder.getService()
            hidService = svc
            serviceBound = true
            svc.statusListener = this@MainActivity
            svc.setReportRateHz(settings.reportRateHz)
            svc.updateThrottleNormalized(currentThrottle, settings.invertThrottle)
            onStatusChanged(svc.currentStatus, svc.currentHostName, null)
            svc.initializeBluetoothHid()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hidService?.statusListener = null
            hidService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        enableImmersiveFullscreen()

        haptic = HapticHelper(this)
        settings = FlightSettings.load(this)

        bindViews()
        setupFlightControls()
        setupSensors()

        if (hasBluetoothPermission()) {
            startAndBindHidService()
        } else {
            requestRequiredPermissions()
        }
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveFullscreen()
        rotationSensor?.let { sensor ->
            sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        hidService?.initializeBluetoothHid()
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    override fun onDestroy() {
        if (serviceBound) {
            hidService?.statusListener = null
            unbindService(serviceConnection)
            serviceBound = false
        }
        super.onDestroy()
    }

    private fun bindViews() {
        tvBtStatus = findViewById(R.id.tvBtStatus)
        tvTelemetry = findViewById(R.id.tvTelemetry)
        btnYawMode = findViewById(R.id.btnYawMode)
        btnRecenter = findViewById(R.id.btnRecenter)
        btnSettings = findViewById(R.id.btnSettings)
        throttleSlider = findViewById(R.id.throttleSlider)
        btnThrottleZero = findViewById(R.id.btnThrottleZero)
        adiHorizon = findViewById(R.id.adiHorizon)
        rudderBar = findViewById(R.id.rudderBar)
        povHat = findViewById(R.id.povHat)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFlightControls() {
        throttleSlider.hapticHelper = haptic
        rudderBar.hapticHelper = haptic
        povHat.hapticHelper = haptic

        updateYawModeButtonLabel()

        tvBtStatus.setOnClickListener {
            haptic.tick()
            if (!hasBluetoothPermission()) {
                requestRequiredPermissions()
            } else {
                showBluetoothHostDialog()
            }
        }

        btnRecenter.setOnClickListener {
            haptic.heavyDetent()
            attitudeTracker.recenter()
            Toast.makeText(this, "已將目前握持姿態設為中心原點", Toast.LENGTH_SHORT).show()
        }

        btnYawMode.setOnClickListener {
            haptic.detent()
            settings = settings.copy(gyroYawEnabled = !settings.gyroYawEnabled)
            FlightSettings.save(this, settings)
            if (!settings.gyroYawEnabled && !rudderBar.isUserTouching) {
                currentRudderOut = 0f
                rudderBar.setExternalDisplayValue(0f)
                hidService?.updateRudderNormalized(0f)
            }
            updateYawModeButtonLabel()
        }

        btnSettings.setOnClickListener {
            haptic.tick()
            showSettingsDialog()
        }

        throttleSlider.onThrottleChanged = { thr ->
            currentThrottle = thr
            hidService?.updateThrottleNormalized(thr, settings.invertThrottle)
        }

        btnThrottleZero.setOnClickListener {
            haptic.heavyDetent()
            throttleSlider.setThrottleValue(0f, notify = true)
        }

        rudderBar.onRudderTouchChanged = { value, isTouching ->
            if (isTouching || !settings.gyroYawEnabled) {
                val out = if (settings.invertYaw) -value else value
                currentRudderOut = out
                hidService?.updateRudderNormalized(out)
            }
        }

        povHat.onHatDirectionChanged = { hatDir ->
            hidService?.updateHatDirection(hatDir)
        }

        // Bind all 16 tactical flight buttons with independent multi-touch press/release
        val buttonIds = intArrayOf(
            R.id.btnB1, R.id.btnB2, R.id.btnB3, R.id.btnB4,
            R.id.btnB5, R.id.btnB6, R.id.btnB7, R.id.btnB8,
            R.id.btnB9, R.id.btnB10, R.id.btnB11, R.id.btnB12,
            R.id.btnB13, R.id.btnB14, R.id.btnB15, R.id.btnB16
        )

        for (i in buttonIds.indices) {
            val buttonNumber = i + 1
            val view = findViewById<View>(buttonIds[i])
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        if (buttonNumber == 1 || buttonNumber == 2) {
                            haptic.heavyDetent()
                        } else {
                            haptic.tick()
                        }
                        if (buttonNumber == 1) triggerFiring = true
                        hidService?.setButtonPressed(buttonNumber, true)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        if (buttonNumber == 1) triggerFiring = false
                        hidService?.setButtonPressed(buttonNumber, false)
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun setupSensors() {
        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensorManager = sm
        rotationSensor = sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        if (rotationSensor == null) {
            Toast.makeText(this, "此裝置無陀螺儀旋轉感測器，僅可使用觸控介面", Toast.LENGTH_LONG).show()
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val ev = event ?: return
        if (ev.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR &&
            ev.sensor.type != Sensor.TYPE_ROTATION_VECTOR
        ) return

        val vx = ev.values[0]
        val vy = ev.values[1]
        val vz = ev.values[2]
        val vw = if (ev.values.size >= 4) ev.values[3] else null

        val dispRot = getCurrentDisplayRotation()
        val out = attitudeTracker.processRotationVector(vx, vy, vz, vw, dispRot, settings)

        val rudderToSend: Float? = if (rudderBar.isUserTouching) {
            null // Touch rudder pedal takes priority while finger is on bar
        } else if (settings.gyroYawEnabled) {
            currentRudderOut = out.yawNormalized
            rudderBar.setExternalDisplayValue(out.yawNormalized)
            out.yawNormalized
        } else {
            null
        }

        hidService?.updateAttitudeAxes(
            rollNormalized = out.rollNormalized,
            pitchNormalized = out.pitchNormalized,
            rudderNormalized = rudderToSend
        )

        adiHorizon.updateHud(
            rollDeg = out.rollDeg,
            pitchDeg = out.pitchDeg,
            rollNormalized = out.rollNormalized,
            pitchNormalized = out.pitchNormalized,
            firing = triggerFiring
        )

        tvTelemetry.text = String.format(
            "X:%+4d%%  Y:%+4d%%  THR:%3d%%  Rz:%+4d%%",
            Math.round(out.rollNormalized * 100f),
            Math.round(out.pitchNormalized * 100f),
            Math.round(currentThrottle * 100f),
            Math.round(currentRudderOut * 100f)
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not required for GAME_ROTATION_VECTOR
    }

    override fun onStatusChanged(
        status: FlightHidService.ConnectionStatus,
        hostName: String?,
        message: String?
    ) {
        when (status) {
            FlightHidService.ConnectionStatus.CONNECTED -> {
                tvBtStatus.text = "🟢 已連線: ${hostName ?: "電腦"}"
                tvBtStatus.setTextColor(Color.parseColor("#00E676"))
            }
            FlightHidService.ConnectionStatus.CONNECTING -> {
                tvBtStatus.text = "🟡 連線中: ${hostName ?: "..."}"
                tvBtStatus.setTextColor(Color.parseColor("#FFB300"))
            }
            FlightHidService.ConnectionStatus.READY_WAITING_HOST -> {
                tvBtStatus.text = "🔵 HID 就緒（點此選電腦連線）"
                tvBtStatus.setTextColor(Color.parseColor("#00E5FF"))
            }
            FlightHidService.ConnectionStatus.BLUETOOTH_OFF -> {
                tvBtStatus.text = "🔴 請開啟藍牙（點此設定）"
                tvBtStatus.setTextColor(Color.parseColor("#FF5252"))
            }
            FlightHidService.ConnectionStatus.PERMISSION_MISSING -> {
                tvBtStatus.text = "⚠ 點此授予藍牙權限"
                tvBtStatus.setTextColor(Color.parseColor("#FF5252"))
            }
            FlightHidService.ConnectionStatus.INITIALIZING -> {
                tvBtStatus.text = "⏳ 啟動藍牙 HID..."
                tvBtStatus.setTextColor(Color.parseColor("#B0BEC5"))
            }
            FlightHidService.ConnectionStatus.ERROR -> {
                tvBtStatus.text = "⚠ HID 錯誤（點此重試）"
                tvBtStatus.setTextColor(Color.parseColor("#FF5252"))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showBluetoothHostDialog() {
        val svc = hidService
        if (svc == null) {
            startAndBindHidService()
            return
        }

        val bonded = svc.getBondedDevices()
        val items = mutableListOf<String>()
        bonded.forEach { dev ->
            items.add("💻 連線至已配對裝置：${svc.safeDeviceName(dev)}")
        }
        val idxDiscoverable = items.size
        items.add("📡 讓手機藍牙可被搜尋（新電腦首次配對必點）")
        val idxBtSettings = items.size
        items.add("⚙ 開啟系統藍牙設定")
        var idxDisconnect = -1
        if (svc.currentStatus == FlightHidService.ConnectionStatus.CONNECTED) {
            idxDisconnect = items.size
            items.add("🔌 中斷目前電腦連線")
        }

        AlertDialog.Builder(this)
            .setTitle("藍牙 HID 免驅動搖桿連線（Windows 支援 joy.cpl）")
            .setItems(items.toTypedArray()) { _, which ->
                when {
                    which < bonded.size -> {
                        svc.connectToHost(bonded[which])
                    }
                    which == idxDiscoverable -> {
                        try {
                            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)
                            }
                            startActivity(intent)
                        } catch (_: Throwable) {
                            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    }
                    which == idxBtSettings -> {
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                    which == idxDisconnect -> {
                        svc.disconnectCurrentHost()
                    }
                }
            }
            .setNegativeButton("關閉", null)
            .show()
    }

    private fun showSettingsDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val tvDz = dialogView.findViewById<TextView>(R.id.tvDeadzoneLabel)
        val sbDz = dialogView.findViewById<SeekBar>(R.id.sbDeadzone)
        val tvExpo = dialogView.findViewById<TextView>(R.id.tvExpoLabel)
        val sbExpo = dialogView.findViewById<SeekBar>(R.id.sbExpo)
        val tvRoll = dialogView.findViewById<TextView>(R.id.tvMaxRollLabel)
        val sbRoll = dialogView.findViewById<SeekBar>(R.id.sbMaxRoll)
        val tvPitch = dialogView.findViewById<TextView>(R.id.tvMaxPitchLabel)
        val sbPitch = dialogView.findViewById<SeekBar>(R.id.sbMaxPitch)
        val cbFlat = dialogView.findViewById<CheckBox>(R.id.cbRollModeFlat)
        val cbInvPitch = dialogView.findViewById<CheckBox>(R.id.cbInvertPitch)
        val cbInvRoll = dialogView.findViewById<CheckBox>(R.id.cbInvertRoll)
        val cbInvThr = dialogView.findViewById<CheckBox>(R.id.cbInvertThrottle)
        val cbHighRate = dialogView.findViewById<CheckBox>(R.id.cbHighRate)

        val initDz = Math.round(settings.deadzone * 100f).coerceIn(0, 20)
        val initExpo = Math.round(settings.expo * 100f).coerceIn(0, 80)
        val initRollProgress = (settings.maxRollDeg.toInt() - 15).coerceIn(0, 60)
        val initPitchProgress = (settings.maxPitchDeg.toInt() - 15).coerceIn(0, 60)

        sbDz.progress = initDz
        tvDz.text = "中心死區 (Deadzone): $initDz%"
        sbExpo.progress = initExpo
        tvExpo.text = "靈敏度指數曲線 (Expo): $initExpo%"
        sbRoll.progress = initRollProgress
        tvRoll.text = "滾轉滿舵角度 (Max Roll): ${initRollProgress + 15}°"
        sbPitch.progress = initPitchProgress
        tvPitch.text = "俯仰滿舵角度 (Max Pitch): ${initPitchProgress + 15}°"

        cbFlat.isChecked = settings.rollModeFlat
        cbInvPitch.isChecked = settings.invertPitch
        cbInvRoll.isChecked = settings.invertRoll
        cbInvThr.isChecked = settings.invertThrottle
        cbHighRate.isChecked = settings.reportRateHz >= 100

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvDz.text = "中心死區 (Deadzone): ${sbDz.progress}%"
                tvExpo.text = "靈敏度指數曲線 (Expo): ${sbExpo.progress}%"
                tvRoll.text = "滾轉滿舵角度 (Max Roll): ${sbRoll.progress + 15}°"
                tvPitch.text = "俯仰滿舵角度 (Max Pitch): ${sbPitch.progress + 15}°"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        sbDz.setOnSeekBarChangeListener(seekListener)
        sbExpo.setOnSeekBarChangeListener(seekListener)
        sbRoll.setOnSeekBarChangeListener(seekListener)
        sbPitch.setOnSeekBarChangeListener(seekListener)

        AlertDialog.Builder(this)
            .setTitle("飛行搖桿操控調校")
            .setView(dialogView)
            .setPositiveButton("儲存套用") { _, _ ->
                settings = settings.copy(
                    deadzone = sbDz.progress / 100f,
                    expo = sbExpo.progress / 100f,
                    maxRollDeg = (sbRoll.progress + 15).toFloat(),
                    maxPitchDeg = (sbPitch.progress + 15).toFloat(),
                    rollModeFlat = cbFlat.isChecked,
                    invertPitch = cbInvPitch.isChecked,
                    invertRoll = cbInvRoll.isChecked,
                    invertThrottle = cbInvThr.isChecked,
                    reportRateHz = if (cbHighRate.isChecked) 100 else 85
                )
                FlightSettings.save(this, settings)
                hidService?.setReportRateHz(settings.reportRateHz)
                hidService?.updateThrottleNormalized(currentThrottle, settings.invertThrottle)
                haptic.detent()
            }
            .setNeutralButton("恢復預設") { _, _ ->
                settings = FlightSettings()
                FlightSettings.save(this, settings)
                updateYawModeButtonLabel()
                hidService?.setReportRateHz(settings.reportRateHz)
                hidService?.updateThrottleNormalized(currentThrottle, settings.invertThrottle)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateYawModeButtonLabel() {
        btnYawMode.text = if (settings.gyroYawEnabled) "偏航: 陀螺儀" else "偏航: 觸控"
    }

    private fun getCurrentDisplayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_90
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }

    private fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun startAndBindHidService() {
        val intent = Intent(this, FlightHidService::class.java)
        ContextCompat.startForegroundService(this, intent)
        if (!serviceBound) {
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun enableImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
