package com.android.serialportkotlinapp

import android.serialport.SerialPort
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Manager class for handling SerialPort lifecycle and threads.
 */
class SerialPortManager {

    companion object {
        private const val TAG = "SerialPortManager"
    }

    private var mSerialPort: SerialPort? = null
    private var mInputStream: InputStream? = null
    private var mOutputStream: OutputStream? = null
    private var mReadThread: ReadThread? = null
    private var isSending = false

    // Callback for received data
    var onDataReceivedListener: ((ByteArray) -> Unit)? = null

    /**
     * Open the serial port
     */
    @Throws(SecurityException::class, IOException::class, Exception::class)
    fun openSerialPort(path: String, baudrate: Int, type: Int = 0): Boolean {
        closeSerialPort() // Ensure previous connection is closed

        Log.d(TAG, "Opening serial port: $path, baudrate: $baudrate")
        try {
            val device = File(path)
            
            // Invoke the specific constructor used in this project
            mSerialPort = SerialPort(
                device = device,
                baudrate = baudrate,
                databit = 8,
                parity = 0,
                stopbit = 1,
                type = type
            )

            mInputStream = mSerialPort?.inputStream
            mOutputStream = mSerialPort?.outputStream

            // Start the reading thread
            mReadThread = ReadThread()
            mReadThread?.start()

            Log.d(TAG, "Serial port opened successfully")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open serial port", e)
            throw e
        }
    }

    /**
     * Close the serial port and stop the thread
     */
    fun closeSerialPort() {
        Log.d(TAG, "Closing serial port")
        
        // 1. Stop the read thread
        if (mReadThread != null) {
            mReadThread?.interrupt()
            mReadThread = null
        }

        // 2. Close streams
        try {
            mInputStream?.close()
            mOutputStream?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Error closing streams", e)
        }

        // 3. Close the native port
        try {
            mSerialPort?.close()
        } catch (e: Exception) {
             Log.e(TAG, "Error closing serial port", e)
        }

        mSerialPort = null
        mInputStream = null
        mOutputStream = null
    }

    /**
     * Send string data
     */
    fun sendData(data: String) {
        if (mSerialPort == null || mOutputStream == null) {
            Log.e(TAG, "SerialPort not open, cannot send data")
            return
        }
        if (data.isEmpty()) return

        try {
            val bytes = data.toByteArray(StandardCharsets.UTF_8)
            mOutputStream?.write(bytes)
            mOutputStream?.flush()
            Log.d(TAG, "Sent: $data")
        } catch (e: IOException) {
            Log.e(TAG, "Failed to send data", e)
        }
    }

    /**
     * Thread for reading data from InputStream
     */
    private inner class ReadThread : Thread() {
        override fun run() {
            super.run()
            while (!isInterrupted) {
                try {
                    val buffer = ByteArray(64)
                    if (mInputStream == null) return

                    val size = mInputStream!!.read(buffer)
                    if (size > 0) {
                        val receivedBytes = ByteArray(size)
                        System.arraycopy(buffer, 0, receivedBytes, 0, size)
                        
                        // Notify listener (Note: This is still on background thread)
                        onDataReceivedListener?.invoke(receivedBytes)
                    } else {
                        // Avoid busy loop if read returns 0 immediately (unlikely in blocking mode but safe to have)
                        sleep(10)
                    }
                } catch (e: IOException) {
                    Log.e(TAG, "Read thread IOException", e)
                    return
                } catch (e: InterruptedException) {
                    Log.d(TAG, "Read thread interrupted")
                    return
                } catch (e: Exception) {
                    Log.e(TAG, "Read thread exception", e)
                    // Depending on severity, you might want to break or continue
                    // break 
                    try { sleep(1000) } catch (ex: InterruptedException) { return }
                }
            }
        }
    }
}
