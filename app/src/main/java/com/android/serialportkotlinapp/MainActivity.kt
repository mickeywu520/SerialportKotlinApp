package com.android.serialportkotlinapp

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import java.io.IOException

class MainActivity : AppCompatActivity(), View.OnClickListener {

    private val TAG = "serialport"
    private val mSerialPortManager = SerialPortManager()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        initView()
    }

    override fun onDestroy() {
        super.onDestroy()
        mSerialPortManager.closeSerialPort()
    }

    private fun initView() {
        val btn_openPort: Button = findViewById(R.id.button_open_port)
        val btn_sendData: Button = findViewById(R.id.button_send_data)
        btn_openPort.setOnClickListener(this)
        btn_sendData.setOnClickListener(this)
    }

    private fun openPort() {
        Log.d(TAG, "openPort: open port btn clicked!!!")
        try {
            // Adjust path and baudrate as needed
            val path = "/dev/ttyS3"
            val baudrate = 9600
            val type = 1

            val success = mSerialPortManager.openSerialPort(path, baudrate, type)
            if (success) {
                Log.d(TAG, "Serial port opened successfully: $path")

                // Example of setting up listener
                mSerialPortManager.onDataReceivedListener = { bytes ->
                    val received = String(bytes)
                    Log.d(TAG, "Received data: $received")
                    // If updating UI, remember to use runOnUiThread
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "You do not have read/write permission to the serial port.")
        } catch (e: IOException) {
            Log.e(TAG, "The serial port can not be opened for an unknown reason.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open serial port", e)
        }
    }

    private fun sendData() {
        mSerialPortManager.sendData("Hello SerialPort")
    }

    override fun onClick(p0: View?) {
        when(p0?.id) {
            R.id.button_open_port -> openPort()
            R.id.button_send_data -> sendData()
        }
    }
}
