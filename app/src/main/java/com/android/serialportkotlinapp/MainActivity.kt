package com.android.serialportkotlinapp

import android.os.Bundle
import android.serialport.SerialPort
import android.util.Log
import android.view.View
import android.widget.Button
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity(), View.OnClickListener {

    private val TAG = "serialport"
    private var mSerialPort: SerialPort? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        initView()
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

            mSerialPort = SerialPort(
                device = File(path),
                baudrate = baudrate,
                databit = 8,
                parity = 0,
                stopbit = 1,
                type = type
            )

            Log.d(TAG, "Serial port opened successfully: $path")
        } catch (e: SecurityException) {
            Log.e(TAG, "You do not have read/write permission to the serial port.")
        } catch (e: IOException) {
            Log.e(TAG, "The serial port can not be opened for an unknown reason.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open serial port", e)
        }
    }

    private fun sendData() {
        Log.d(TAG, "sendData: send btn clicked!!!")
        mSerialPort?.let { port ->
            // You can replace "Hello SerialPort" with the actual data you want to send
            SerialPortHelper.sendString(port, "Hello SerialPort")
        } ?: Log.e(TAG, "SerialPort is not open")
    }

    override fun onClick(p0: View?) {
        when(p0?.id) {
            R.id.button_open_port -> openPort()
            R.id.button_send_data -> sendData()
        }
    }
}
