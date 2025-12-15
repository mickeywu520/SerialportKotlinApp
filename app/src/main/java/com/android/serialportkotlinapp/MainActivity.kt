package com.android.serialportkotlinapp

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.*
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity(), View.OnClickListener {

    private val TAG = "serialport"
    private val mSerialPortManager = SerialPortManager()

    // UI Components
    private lateinit var switchMode: SwitchMaterial
    private lateinit var btnStress: Button
    private lateinit var textStatus: TextView
    private lateinit var editStationId: EditText
    private lateinit var editSlaveCount: EditText
    private lateinit var textResultLog: TextView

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        initView()
    }

    override fun onDestroy() {
        super.onDestroy()
        mSerialPortManager.closeSerialPort()
        stressJob?.cancel()
        scope.cancel()
    }

    private fun initView() {
        findViewById<Button>(R.id.button_open_port).setOnClickListener(this)
        findViewById<Button>(R.id.button_send_data).setOnClickListener(this)
        switchMode = findViewById(R.id.switch_mode)
        btnStress = findViewById(R.id.button_stress)
        textStatus = findViewById(R.id.text_status)
        editStationId = findViewById(R.id.edit_station_id)
        editSlaveCount = findViewById(R.id.edit_slave_count)
        textResultLog = findViewById(R.id.text_result_log)

        btnStress.setOnClickListener(this)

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
                currentTargetStationId = currentId

                // 1. Send PING to current station
                waitingForAck = true
                val cmd = "$CMD_PING_PREFIX$currentId"
                mSerialPortManager.sendData(cmd)

                withContext(Dispatchers.Main) {
                    textStatus.text = "Polling Station $currentId..."
                }

                // 2. Wait for ACK (max 1000ms)
                var timeElapsed = 0L
                val timeout = 1000L
                while (waitingForAck && timeElapsed < timeout) {
                    delay(50)
                    timeElapsed += 50
                }

                if (waitingForAck) {
                    // Timeout occurred
                    updateStats(currentId, false)
                }
                // Else: ACK was received and handled in handleReceivedData, which called updateStats(currentId, true)

                // 3. Move to next station
                currentId++
                if (currentId > slaveCount) {
                    currentId = 1
                    // Add a small delay after a full cycle or between messages to avoid flooding
                    delay(100)
                } else {
                    // Small delay between polls to give slaves time to release bus (RS485 half-duplex)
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

    private fun handleReceivedData(data: String) {
        if (!isStressTesting && !isMaster) {
            // If not stress testing, simple echo or ignore?
            // Let's allow slave to respond even if 'Stress Test' button isn't clicked locally,
            // usually slave is always passive. But user requirement implies "start stress" sets parameters.
            // Let's assume slave needs to be "Ready" (Stress Test button clicked) to respond?
            // Or maybe Slave just always responds if port is open.
            // Let's check "isStressTesting" to know if we should enforce Station ID logic strictly from UI.
        }

        if (isMaster) {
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
            // Slave logic: Expecting PING:TargetID
            if (data.startsWith(CMD_PING_PREFIX)) {
                val targetIdStr = data.substringAfter(CMD_PING_PREFIX)
                val targetId = targetIdStr.toIntOrNull()

                // Read my ID from UI
                val myIdStr = editStationId.text.toString()
                val myId = myIdStr.toIntOrNull()

                if (targetId != null && targetId == myId) {
                    // Simulate processing time if needed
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
        }
    }
}
