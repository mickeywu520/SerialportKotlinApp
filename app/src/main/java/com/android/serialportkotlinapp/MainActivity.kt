package com.android.serialportkotlinapp

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.*
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

class MainActivity : AppCompatActivity(), View.OnClickListener {

    private val TAG = "serialport"
    private val mSerialPortManager = SerialPortManager()

    // UI Components
    private lateinit var switchMode: SwitchMaterial
    private lateinit var btnStress: Button
    private lateinit var btnBtScan: Button
    private lateinit var textStatus: TextView
    private lateinit var editStationId: EditText
    private lateinit var editSlaveCount: EditText
    private lateinit var editDelayTime: EditText
    private lateinit var textResultLog: TextView
    private lateinit var textBtLog: TextView
    private lateinit var switchClosePortOnScan: SwitchMaterial

    // State
    private var isMaster = false
    private var isStressTesting = false
    private var stressJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    // Stats
    data class StationStats(var received: Int = 0, var timeout: Int = 0)
    private val stationStatsMap = ConcurrentHashMap<Int, StationStats>()

    // Protocol
    private val CMD_PING_PREFIX = "PING:"
    private val CMD_ACK_PREFIX = "ACK:"

    // Master waiting logic
    private var waitingForAck = false
    private var currentTargetStationId = -1

    // BT Logic
    private var isBtScanning = false
    private var isAutoScanEnabled = false
    private var autoScanJob: Job? = null
    private val btDevices = mutableSetOf<String>()

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when(intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    device?.let {
                        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                            val name = it.name ?: "Unknown"
                            val address = it.address
                            val info = "$name ($address)"
                            if (btDevices.add(info)) {
                                updateBtLog()
                            }
                        } else {
                            // Even if permission is technically missing for getName(), we might still get address
                            val address = it.address
                            if (btDevices.add("Unknown ($address)")) {
                                updateBtLog()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        initView()
        checkPermissions()

        // Register BT Receiver
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        registerReceiver(btReceiver, filter)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(btReceiver)
        mSerialPortManager.closeSerialPort()
        stressJob?.cancel()
        autoScanJob?.cancel()
        scope.cancel()
    }

    private fun initView() {
        findViewById<Button>(R.id.button_open_port).setOnClickListener(this)
        findViewById<Button>(R.id.button_send_data).setOnClickListener(this)

        switchMode = findViewById(R.id.switch_mode)
        btnStress = findViewById(R.id.button_stress)
        btnBtScan = findViewById(R.id.button_bt_scan)
        textStatus = findViewById(R.id.text_status)
        editStationId = findViewById(R.id.edit_station_id)
        editSlaveCount = findViewById(R.id.edit_slave_count)
        editDelayTime = findViewById(R.id.edit_delay_time)
        textResultLog = findViewById(R.id.text_result_log)
        textBtLog = findViewById(R.id.text_bt_log)
        switchClosePortOnScan = findViewById(R.id.switch_close_port_on_scan)

        btnStress.setOnClickListener(this)
        btnBtScan.setOnClickListener(this)

        switchMode.setOnCheckedChangeListener { _, isChecked ->
            isMaster = isChecked
            updateUIForMode()

            // If mode changes during stress test, stop it
            if (isStressTesting) {
                stopStressTest()
            }
        }

        // Initialize UI state
        updateUIForMode()
    }

    private fun updateUIForMode() {
        if (isMaster) {
            editStationId.visibility = View.GONE
            editSlaveCount.visibility = View.VISIBLE
            updateStatus("Mode: Master")
        } else {
            editStationId.visibility = View.VISIBLE
            editSlaveCount.visibility = View.GONE
            updateStatus("Mode: Slave")
        }
        textResultLog.text = ""
    }

    private fun checkPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        }

        val needed = permissions.filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
        }
    }

    private fun openPort() {
        Log.d(TAG, "openPort: open port btn clicked!!!")
        try {
            val path = "/dev/ttyS3"
            val baudrate = 9600
            val type = 1

            val success = mSerialPortManager.openSerialPort(path, baudrate, type)
            if (success) {
                updateStatus("Serial port opened: $path")

                mSerialPortManager.onDataReceivedListener = { bytes ->
                    val received = String(bytes, StandardCharsets.UTF_8).trim()
                    Log.d(TAG, "Received data: $received")
                    runOnUiThread {
                        handleReceivedData(received)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open serial port", e)
            updateStatus("Failed to open serial port")
        }
    }

    private fun sendData() {
        mSerialPortManager.sendData("Hello SerialPort")
    }

    private fun startStressTest() {
        if (isStressTesting) return

        // Validate inputs
        if (isMaster) {
            val countStr = editSlaveCount.text.toString()
            if (countStr.isEmpty() || countStr.toIntOrNull() == null) {
                updateStatus("Error: Invalid Slave Count")
                return
            }
        } else {
            val idStr = editStationId.text.toString()
            if (idStr.isEmpty() || idStr.toIntOrNull() == null) {
                updateStatus("Error: Invalid Station ID")
                return
            }
        }

        isStressTesting = true
        btnStress.text = "Stop Stress"
        resetStats()

        if (isMaster) {
            startMasterLoop()
        } else {
            updateStatus("Slave listening (ID: ${editStationId.text})...")
        }
    }

    private fun startMasterLoop() {
        val slaveCount = editSlaveCount.text.toString().toInt()

        stressJob = scope.launch(Dispatchers.IO) {
            var currentId = 1

            while (isActive && isStressTesting) {
                // 修改：只有在需要關閉串口時才暫停循環
                if (isBtScanning && switchClosePortOnScan.isChecked) {
                    delay(500)
                    continue
                }

                currentTargetStationId = currentId

                // 1. Send PING to current station
                waitingForAck = true
                val cmd = "$CMD_PING_PREFIX$currentId"
                mSerialPortManager.sendData(cmd)

                withContext(Dispatchers.Main) {
                    textStatus.text = if (isBtScanning) {
                        "BT Scanning + Polling Station $currentId..."
                    } else {
                        "Polling Station $currentId..."
                    }
                }

                // 2. Wait for ACK (max 1000ms)
                var timeElapsed = 0L
                val timeout = 1000L
                while (waitingForAck && timeElapsed < timeout) {
                    delay(50)
                    timeElapsed += 50
                    // 修改：只有在關閉串口模式下才提前退出
                    if (isBtScanning && switchClosePortOnScan.isChecked) break
                }

                // 修改：只有在關閉串口模式下才跳過統計更新
                if (isBtScanning && switchClosePortOnScan.isChecked) continue

                if (waitingForAck) {
                    // Timeout occurred
                    updateStats(currentId, false)
                }

                // 3. Move to next station
                currentId++
                if (currentId > slaveCount) {
                    currentId = 1
                    delay(100)
                } else {
                    delay(50)
                }
            }
        }
    }

    private fun stopStressTest() {
        isStressTesting = false
        stressJob?.cancel()
        btnStress.text = "Stress Test"
        updateStatus("Stress test stopped")
    }

    private fun startBtScan() {
        if (isBtScanning) return

        // 0. Check prerequisites BEFORE doing anything
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = bluetoothManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            updateStatus("Bluetooth not enabled/available")
            return
        }

        // Permission Check
        val hasPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }

        if (!hasPermission) {
            updateStatus("BT Permission missing! Requesting...")
            checkPermissions()
            return
        }

        // 首次按下按鈕時，啟動自動掃描
        if (!isAutoScanEnabled) {
            isAutoScanEnabled = true
            btnBtScan.text = "Stop Auto Scan"
            startAutoScanLoop()
            return
        } else {
            // 停止自動掃描
            stopAutoScan()
        }
    }

    private fun startAutoScanLoop() {
        autoScanJob = scope.launch {
            while (isActive && isAutoScanEnabled) {
                // 執行一次掃描
                performSingleBtScan()

                // 等待 60 秒後再次掃描
                if (isAutoScanEnabled) {
                    for (i in 60 downTo 1) {
                        if (!isAutoScanEnabled) break
                        updateStatus("Next auto scan in $i seconds...")
                        delay(1000)
                    }
                }
            }
        }
    }

    private fun stopAutoScan() {
        isAutoScanEnabled = false
        autoScanJob?.cancel()
        autoScanJob = null
        btnBtScan.text = "BT Scan"
        updateStatus("Auto scan stopped")
    }

    private suspend fun performSingleBtScan() {
        if (isBtScanning) return

        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = bluetoothManager.adapter ?: return

        isBtScanning = true
        runOnUiThread {
            btnBtScan.isEnabled = false
        }

        // Clear previous BT results
        btDevices.clear()
        updateBtLog()

        // Get delay time from UI
        val delaySeconds = editDelayTime.text.toString().toIntOrNull() ?: 0
        val shouldClosePort = switchClosePortOnScan.isChecked

        if (shouldClosePort) {
            updateStatus("Pausing SerialPort for BT Scan...")

            // 1. Close SerialPort
            withContext(Dispatchers.IO) {
                mSerialPortManager.closeSerialPort()
            }

            // GAP 1: Wait before starting BT Scan
            if (delaySeconds > 0) {
                for (i in delaySeconds downTo 1) {
                    updateStatus("Waiting driver release: $i s")
                    delay(1000)
                }
            }
        } else {
            // 串口保持開啟模式
            updateStatus("BT Scan (port kept open)...")
            Log.d(TAG, "BT Scan started with port open - serial communication continues")
        }

        // 2. Start BT Scan
        updateStatus(if (shouldClosePort) "Starting BT Discovery (10s)..." else "BT Scanning (10s) - SerialPort active...")
        adapter.startDiscovery()

        // Scan for 10 seconds
        delay(10000)

        adapter.cancelDiscovery()
        updateStatus("BT Discovery Stopped")

        if (shouldClosePort) {
            // GAP 2: Wait before re-opening SerialPort
            if (delaySeconds > 0) {
                for (i in delaySeconds downTo 1) {
                    updateStatus("Waiting driver release: $i s")
                    delay(1000)
                }
            }

            // 3. Re-open SerialPort
            updateStatus("Re-opening SerialPort...")
            val path = "/dev/ttyS3"
            val baudrate = 9600
            val type = 1

            val success = withContext(Dispatchers.IO) {
                try {
                    mSerialPortManager.openSerialPort(path, baudrate, type)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to re-open port", e)
                    false
                }
            }

            if (success) {
                // Restore listener
                mSerialPortManager.onDataReceivedListener = { bytes ->
                    val received = String(bytes, StandardCharsets.UTF_8).trim()
                    runOnUiThread {
                        Log.d(TAG, "Data received after port reopen: $received")
                        handleReceivedData(received)
                    }
                }
                if (isMaster) {
                    updateStatus("SerialPort Re-opened. Resuming Stress Test...")
                } else {
                    updateStatus("SerialPort Re-opened. Resuming Slave Listening...")
                }
            } else {
                updateStatus("Failed to re-open SerialPort!")
            }
        } else {
            // 串口未關閉，無需重新設置 listener
            updateStatus("BT Scan completed - SerialPort remained active")
        }

        isBtScanning = false
        runOnUiThread {
            btnBtScan.isEnabled = true
        }
    }

    private fun updateBtLog() {
        runOnUiThread {
            val sb = StringBuilder()
            sb.append("Found ${btDevices.size} devices:\n")
            btDevices.forEach {
                sb.append(it).append("\n")
            }
            textBtLog.text = sb.toString()
        }
    }

    private fun handleReceivedData(data: String) {
        val shouldClosePort = switchClosePortOnScan.isChecked

        // 修改：只有在關閉串口模式下才忽略數據
        if (shouldClosePort && isBtScanning) {
            Log.d(TAG, "Data ignored during BT scan (port closed mode)")
            return
        }

        if (isMaster) {
            Log.d(TAG, "Master received: $data")
            // Master logic: Expecting ACK:ID
            if (data.startsWith(CMD_ACK_PREFIX)) {
                val idStr = data.substringAfter(CMD_ACK_PREFIX)
                val id = idStr.toIntOrNull()

                if (id == currentTargetStationId && waitingForAck) {
                    waitingForAck = false
                    updateStats(id, true)
                }
            }
        } else {
            Log.d(TAG, "Slave received: $data")
            // Slave logic: Expecting PING:TargetID
            if (data.startsWith(CMD_PING_PREFIX)) {
                val targetIdStr = data.substringAfter(CMD_PING_PREFIX)
                val targetId = targetIdStr.toIntOrNull()

                // Read my ID from UI
                val myIdStr = editStationId.text.toString()
                val myId = myIdStr.toIntOrNull()

                if (targetId != null && targetId == myId) {
                    // Send ACK
                    mSerialPortManager.sendData("$CMD_ACK_PREFIX$myId")

                    // Update Slave UI to show we responded
                    val stats = stationStatsMap.getOrPut(myId) { StationStats() }
                    stats.received++
                    updateResultLog()
                }
            }
        }
    }

    private fun resetStats() {
        stationStatsMap.clear()
        textResultLog.text = "No results yet."
    }

    private fun updateStats(stationId: Int, success: Boolean) {
        val stats = stationStatsMap.getOrPut(stationId) { StationStats() }
        if (success) {
            stats.received++
        } else {
            stats.timeout++
        }

        // Update UI
        runOnUiThread {
            updateResultLog()
        }
    }

    private fun updateResultLog() {
        val sb = StringBuilder()
        if (isMaster) {
            val sortedKeys = stationStatsMap.keys.sorted()
            for (key in sortedKeys) {
                val stats = stationStatsMap[key]
                sb.append("Station $key: OK=${stats?.received}  TO=${stats?.timeout}\n")
            }
        } else {
            // Slave view
            val myId = editStationId.text.toString().toIntOrNull() ?: 0
            val stats = stationStatsMap[myId]
            if (stats != null) {
                sb.append("My Station ($myId): Responded=${stats.received}")
            }
        }
        textResultLog.text = sb.toString()
    }

    private fun updateStatus(msg: String) {
        runOnUiThread {
            textStatus.text = "Status: $msg"
        }
    }

    override fun onClick(p0: View?) {
        when(p0?.id) {
            R.id.button_open_port -> openPort()
            R.id.button_send_data -> sendData()
            R.id.button_stress -> {
                if (isStressTesting) stopStressTest() else startStressTest()
            }
            R.id.button_bt_scan -> startBtScan()
        }
    }
}