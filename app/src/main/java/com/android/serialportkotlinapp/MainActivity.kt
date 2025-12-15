package com.android.serialportkotlinapp

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.*
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity(), View.OnClickListener {

    private val TAG = "serialport"
    private val mSerialPortManager = SerialPortManager()

    // UI Components
    private lateinit var switchMode: SwitchMaterial
    private lateinit var btnStress: Button
    private lateinit var textStatus: TextView
    private lateinit var textReceivedCount: TextView
    private lateinit var textTimeoutCount: TextView

    // State
    private var isMaster = false
    private var isStressTesting = false
    private var stressJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    // Counters
    private val receivedCount = AtomicInteger(0)
    private val timeoutCount = AtomicInteger(0)

    // Protocol
    private val CMD_PING = "PING"
    private val CMD_ACK = "ACK"

    // Master waiting logic
    private var waitingForAck = false
    private var lastPingTime = 0L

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
        textReceivedCount = findViewById(R.id.text_received_count)
        textTimeoutCount = findViewById(R.id.text_timeout_count)

        btnStress.setOnClickListener(this)

        switchMode.setOnCheckedChangeListener { _, isChecked ->
            isMaster = isChecked
            resetCounters()
            updateStatus("Mode changed to ${if (isMaster) "Master" else "Slave"}")
            // If mode changes during stress test, stop it
            if (isStressTesting) {
                stopStressTest()
            }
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
        if (!isMaster) {
            updateStatus("Stress test is only available in Master mode")
            return
        }

        if (isStressTesting) return
        isStressTesting = true
        btnStress.text = "Stop Stress"
        resetCounters()

        stressJob = scope.launch(Dispatchers.IO) {
            while (isActive && isStressTesting) {
                // 1. Send PING
                waitingForAck = true
                lastPingTime = System.currentTimeMillis()
                mSerialPortManager.sendData(CMD_PING)

                withContext(Dispatchers.Main) {
                    textStatus.text = "Status: Sent PING..."
                }

                // 2. Wait 1 second for ACK (or timeout)
                // We check every 100ms if ACK arrived (handled in onDataReceivedListener)
                var timeElapsed = 0L
                while (waitingForAck && timeElapsed < 1000) {
                    delay(100)
                    timeElapsed += 100
                }

                if (waitingForAck) {
                    // Timeout occurred
                    val currentTimeout = timeoutCount.incrementAndGet()
                    withContext(Dispatchers.Main) {
                        textTimeoutCount.text = "Timeout: $currentTimeout"
                        textStatus.text = "Status: Timeout waiting for ACK"
                    }
                } else {
                    // ACK received (waitingForAck set to false in handleReceivedData)
                     // Counters updated in handleReceivedData
                }

                // Ensure roughly 1 second cycle if ACK came back very fast
                // or just loop immediately. Requirement said "send a command every second".
                // So let's align the timing.
                val cycleTime = System.currentTimeMillis() - lastPingTime
                if (cycleTime < 1000) {
                    delay(1000 - cycleTime)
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
        if (isMaster) {
            // Master logic: Expecting ACK
            if (data == CMD_ACK) {
                if (waitingForAck) {
                    waitingForAck = false
                    val count = receivedCount.incrementAndGet()
                    textReceivedCount.text = "Received/Ack: $count"
                    textStatus.text = "Status: Received ACK"
                }
            }
        } else {
            // Slave logic: Expecting PING, send ACK
            if (data == CMD_PING) {
                mSerialPortManager.sendData(CMD_ACK)
                val count = receivedCount.incrementAndGet()
                textReceivedCount.text = "Received/Ack: $count"
                textStatus.text = "Status: Received PING, Sent ACK"
            }
        }
    }

    private fun resetCounters() {
        receivedCount.set(0)
        timeoutCount.set(0)
        textReceivedCount.text = "Received/Ack: 0"
        textTimeoutCount.text = "Timeout: 0"
    }

    private fun updateStatus(msg: String) {
        textStatus.text = "Status: $msg"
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
