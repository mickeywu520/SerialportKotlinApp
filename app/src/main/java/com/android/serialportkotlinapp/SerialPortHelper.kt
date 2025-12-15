package com.android.serialportkotlinapp

import android.serialport.SerialPort
import android.util.Log
import java.io.IOException
import java.nio.charset.StandardCharsets

object SerialPortHelper {
    private const val TAG = "SerialPortHelper"

    /**
     * Sends a string data to the serial port.
     *
     * @param serialPort The SerialPort instance.
     * @param data       The string to send.
     */
    fun sendString(serialPort: SerialPort?, data: String?) {
        if (serialPort == null) {
            Log.e(TAG, "SerialPort is null")
            return
        }
        if (data.isNullOrEmpty()) {
            return
        }

        try {
            val outputStream = serialPort.outputStream
            val bytes = data.toByteArray(StandardCharsets.UTF_8)
            outputStream.write(bytes)
            outputStream.flush()
            Log.d(TAG, "Send string success: $data")
        } catch (e: IOException) {
            Log.e(TAG, "Send string failed", e)
        }
    }
}
