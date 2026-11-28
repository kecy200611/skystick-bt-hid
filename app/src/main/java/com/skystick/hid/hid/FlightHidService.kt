package com.skystick.hid.hid

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.skystick.hid.MainActivity
import com.skystick.hid.R
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground Service managing the Android BluetoothHidDevice profile and streaming
 * high-frequency (60-100Hz) HID Joystick Input Reports to a paired PC/Mac/Linux host.
 */
@SuppressLint("MissingPermission")
class FlightHidService : Service() {

    enum class ConnectionStatus {
        BLUETOOTH_OFF,
        PERMISSION_MISSING,
        INITIALIZING,
        READY_WAITING_HOST,
        CONNECTING,
        CONNECTED,
        ERROR
    }

    interface StatusListener {
        fun onStatusChanged(status: ConnectionStatus, hostName: String?, message: String?)
    }

    inner class LocalBinder : Binder() {
        fun getService(): FlightHidService = this@FlightHidService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hidCallbackExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SkyStick-HID-Callback").apply { isDaemon = true }
    }
    private val reportScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "SkyStick-HID-Sender").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
        }
    }

    private var sendLoopFuture: ScheduledFuture<*>? = null

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var hidDevice: BluetoothHidDevice? = null
    @Volatile
    private var connectedHost: BluetoothDevice? = null
    @Volatile
    private var appRegistered: Boolean = false

    @Volatile
    var currentStatus: ConnectionStatus = ConnectionStatus.INITIALIZING
        private set

    @Volatile
    var currentHostName: String? = null
        private set

    var statusListener: StatusListener? = null

    // Thread-safe atomic HID control state updated by Sensor & Cockpit UI
    private val rollX = AtomicInteger(0)
    private val pitchY = AtomicInteger(0)
    private val throttleZ = AtomicInteger(HidDescriptor.AXIS_MIN) // Default 0% idle = -32767
    private val rudderRz = AtomicInteger(0)
    private val hatSwitch = AtomicInteger(HidDescriptor.HAT_CENTER)
    private val buttonsMask = AtomicInteger(0)

    @Volatile
    private var reportRateHz: Int = 85

    private val hidProfileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = proxy as? BluetoothHidDevice
                registerHidApplication()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                appRegistered = false
                connectedHost = null
                updateStatus(ConnectionStatus.INITIALIZING, null, "藍牙 HID 服務已中斷，嘗試重連中")
            }
        }
    }

    private val hidDeviceCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            appRegistered = registered
            if (registered) {
                if (pluggedDevice != null && hidDevice?.getConnectionState(pluggedDevice) == BluetoothProfile.STATE_CONNECTED) {
                    connectedHost = pluggedDevice
                    val name = safeDeviceName(pluggedDevice)
                    updateStatus(ConnectionStatus.CONNECTED, name, "已連線至 $name")
                    startReportStreaming()
                } else {
                    updateStatus(ConnectionStatus.READY_WAITING_HOST, null, "HID 搖桿就緒，請選擇電腦連線或從電腦藍牙配對")
                    // Auto-reconnect if pluggedDevice was previously paired as HID host
                    if (pluggedDevice != null) {
                        hidDevice?.connect(pluggedDevice)
                    }
                }
            } else {
                connectedHost = null
                stopReportStreaming()
                updateStatus(ConnectionStatus.INITIALIZING, null, "HID 註冊已解除")
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            val name = safeDeviceName(device)
            when (state) {
                BluetoothProfile.STATE_CONNECTING -> {
                    updateStatus(ConnectionStatus.CONNECTING, name, "正在連線至 $name...")
                }
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedHost = device
                    updateStatus(ConnectionStatus.CONNECTED, name, "已連線: $name")
                    startReportStreaming()
                }
                BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING -> {
                    if (connectedHost?.address == device?.address) {
                        connectedHost = null
                        stopReportStreaming()
                    }
                    if (appRegistered) {
                        updateStatus(ConnectionStatus.READY_WAITING_HOST, null, "電腦已斷線，等待連線")
                    }
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val proxy = hidDevice ?: return
            val host = device ?: return
            if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && (id.toInt() == 0 || id.toInt() == HidDescriptor.REPORT_ID)) {
                val payload = buildCurrentPayload()
                proxy.replyReport(host, BluetoothHidDevice.REPORT_TYPE_INPUT, HidDescriptor.REPORT_ID.toByte(), payload)
            } else {
                proxy.reportError(host, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
            }
        }

        override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
            // Standard Report Protocol (0x01) is automatically supported
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        promoteToForeground("飛行搖桿待命中")
        initializeBluetoothHid()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!appRegistered && hidDevice == null) {
            initializeBluetoothHid()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        stopReportStreaming()
        try {
            connectedHost?.let { hidDevice?.disconnect(it) }
            if (appRegistered) {
                hidDevice?.unregisterApp()
            }
            hidDevice?.let {
                bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
            }
        } catch (_: Throwable) {
        }
        reportScheduler.shutdownNow()
        hidCallbackExecutor.shutdownNow()
        super.onDestroy()
    }

    fun initializeBluetoothHid() {
        if (!hasBluetoothConnectPermission()) {
            updateStatus(ConnectionStatus.PERMISSION_MISSING, null, "需要授予藍牙連線權限")
            return
        }
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        bluetoothAdapter = adapter

        if (adapter == null || !adapter.isEnabled) {
            updateStatus(ConnectionStatus.BLUETOOTH_OFF, null, "請先開啟手機藍牙")
            return
        }

        if (hidDevice != null) {
            if (!appRegistered) {
                registerHidApplication()
            }
            return
        }

        updateStatus(ConnectionStatus.INITIALIZING, null, "正在啟動藍牙 HID 搖桿服務...")
        val ok = adapter.getProfileProxy(applicationContext, hidProfileListener, BluetoothProfile.HID_DEVICE)
        if (!ok) {
            updateStatus(ConnectionStatus.ERROR, null, "此裝置不支援 BluetoothHidDevice Profile")
        }
    }

    private fun registerHidApplication() {
        val proxy = hidDevice ?: return
        if (!hasBluetoothConnectPermission()) {
            updateStatus(ConnectionStatus.PERMISSION_MISSING, null, "缺少 BLUETOOTH_CONNECT 權限")
            return
        }

        val sdpSettings = BluetoothHidDeviceAppSdpSettings(
            "SkyStick Flight HOTAS",
            "Driverless 4-Axis 16-Button Bluetooth Flight Joystick",
            "SkyStick Aviation",
            BluetoothHidDevice.SUBCLASS2_JOYSTICK,
            HidDescriptor.JOYSTICK_REPORT_DESCRIPTOR
        )

        val registered = try {
            proxy.registerApp(sdpSettings, null, null, hidCallbackExecutor, hidDeviceCallback)
        } catch (e: Throwable) {
            false
        }

        if (!registered) {
            updateStatus(ConnectionStatus.ERROR, null, "註冊藍牙 HID 失敗，請重新開關藍牙後再試")
        }
    }

    fun getBondedDevices(): List<BluetoothDevice> {
        if (!hasBluetoothConnectPermission()) return emptyList()
        val adapter = bluetoothAdapter ?: return emptyList()
        return try {
            adapter.bondedDevices?.toList()?.sortedBy { safeDeviceName(it) } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun connectToHost(device: BluetoothDevice): Boolean {
        val proxy = hidDevice ?: return false
        if (!appRegistered || !hasBluetoothConnectPermission()) return false
        connectedHost?.let { existing ->
            if (existing.address != device.address) {
                proxy.disconnect(existing)
            }
        }
        updateStatus(ConnectionStatus.CONNECTING, safeDeviceName(device), "正在向電腦發起 HID 搖桿連線...")
        return proxy.connect(device)
    }

    fun disconnectCurrentHost() {
        val proxy = hidDevice ?: return
        connectedHost?.let { proxy.disconnect(it) }
    }

    fun setReportRateHz(hz: Int) {
        val clamped = hz.coerceIn(30, 125)
        if (reportRateHz != clamped) {
            reportRateHz = clamped
            if (connectedHost != null) {
                startReportStreaming()
            }
        }
    }

    fun updateAttitudeAxes(rollNormalized: Float, pitchNormalized: Float, rudderNormalized: Float?) {
        rollX.set(HidDescriptor.normalizedToAxis16(rollNormalized))
        pitchY.set(HidDescriptor.normalizedToAxis16(pitchNormalized))
        if (rudderNormalized != null) {
            rudderRz.set(HidDescriptor.normalizedToAxis16(rudderNormalized))
        }
    }

    fun updateThrottleNormalized(throttleZeroToOne: Float, invert: Boolean) {
        val clamped = throttleZeroToOne.coerceIn(0f, 1f)
        // Map [0.0, 1.0] -> [-1.0, +1.0]
        val mapped = if (invert) (1.0f - 2.0f * clamped) else (2.0f * clamped - 1.0f)
        throttleZ.set(HidDescriptor.normalizedToAxis16(mapped))
    }

    fun updateRudderNormalized(rudderMinusOneToOne: Float) {
        rudderRz.set(HidDescriptor.normalizedToAxis16(rudderMinusOneToOne))
    }

    fun updateHatDirection(hatDir: Int) {
        hatSwitch.set(if (hatDir in 0..7) hatDir else HidDescriptor.HAT_CENTER)
    }

    fun setButtonPressed(buttonIndexOneBased: Int, pressed: Boolean) {
        if (buttonIndexOneBased !in 1..16) return
        val bit = 1 shl (buttonIndexOneBased - 1)
        while (true) {
            val current = buttonsMask.get()
            val next = if (pressed) (current or bit) else (current and bit.inv())
            if (buttonsMask.compareAndSet(current, next)) break
        }
    }

    fun getButtonsMask(): Int = buttonsMask.get()

    private fun buildCurrentPayload(reuseBuffer: ByteArray = ByteArray(HidDescriptor.REPORT_BYTE_LENGTH)): ByteArray {
        return HidDescriptor.packReport(
            rollX = rollX.get(),
            pitchY = pitchY.get(),
            throttleZ = throttleZ.get(),
            rudderRz = rudderRz.get(),
            hatDirection = hatSwitch.get(),
            buttonsMask = buttonsMask.get(),
            outBuffer = reuseBuffer
        )
    }

    private fun startReportStreaming() {
        stopReportStreaming()
        val intervalMs = (1000L / reportRateHz.coerceIn(30, 125)).coerceAtLeast(8L)
        val buffer = ByteArray(HidDescriptor.REPORT_BYTE_LENGTH)
        sendLoopFuture = reportScheduler.scheduleAtFixedRate({
            val proxy = hidDevice
            val host = connectedHost
            if (proxy != null && host != null && appRegistered) {
                try {
                    buildCurrentPayload(buffer)
                    proxy.sendReport(host, HidDescriptor.REPORT_ID, buffer)
                } catch (_: Throwable) {
                }
            }
        }, 0L, intervalMs, TimeUnit.MILLISECONDS)
    }

    private fun stopReportStreaming() {
        sendLoopFuture?.cancel(false)
        sendLoopFuture = null
    }

    private fun updateStatus(status: ConnectionStatus, hostName: String?, message: String?) {
        currentStatus = status
        currentHostName = hostName
        val notifText = when (status) {
            ConnectionStatus.CONNECTED -> "已連線至 ${hostName ?: "電腦"} (${reportRateHz}Hz 傳輸中)"
            ConnectionStatus.READY_WAITING_HOST -> "等待與電腦藍牙連線"
            else -> message ?: "飛行搖桿服務執行中"
        }
        updateNotification(notifText)
        mainHandler.post {
            statusListener?.onStatusChanged(status, hostName, message)
        }
    }

    fun safeDeviceName(device: BluetoothDevice?): String {
        if (device == null) return "未知裝置"
        return try {
            val n = device.name
            if (!n.isNullOrBlank()) n else device.address
        } catch (_: Throwable) {
            "已配對裝置"
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "維持藍牙 HID 飛行搖桿低延遲連線"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun promoteToForeground(statusText: String) {
        val notification = buildNotification(statusText)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            // Fallback if permission state transitions during startup
        }
    }

    private fun updateNotification(statusText: String) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(statusText))
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "skystick_hid_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
