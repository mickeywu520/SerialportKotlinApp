/*
 * Copyright 2009 Cedric Priscal
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package android.serialport

import android.util.Log
import java.io.*

class SerialPort private constructor(
    private val mFd: FileDescriptor,
    private val mFileInputStream: FileInputStream,
    private val mFileOutputStream: FileOutputStream
) {

    companion object {
        private const val TAG = "SerialPort"
        private const val DEFAULT_SU_PATH = "/system/xbin/su"
        private var sSuPath = DEFAULT_SU_PATH

        /**
         * Set the su binary path, the default su binary path is [DEFAULT_SU_PATH]
         */
        @JvmStatic
        fun setSuPath(suPath: String?) {
            suPath?.let { sSuPath = it }
        }

        // JNI native methods
        @JvmStatic
        private external fun open(
            path: String,
            baudrate: Int,
            databit: Int,
            parity: Int,
            stopbit: Int,
            flowctl: Int,
            type: Int
        ): FileDescriptor?

        init {
            System.loadLibrary("serial_port")
        }

        // Factory methods to keep constructor logic clean and private

        @Throws(SecurityException::class, IOException::class)
        operator fun invoke(
            device: File,
            baudrate: Int,
            databit: Int = 8,
            parity: Int = 0,
            stopbit: Int = 1,
            flowctl: Int = 0,
            type: Int = 0
        ): SerialPort {
            Log.e(TAG, "open file ${device.absolutePath} $baudrate $databit $parity $stopbit $flowctl $type")

            val fd = open(device.absolutePath, baudrate, databit, parity, stopbit, flowctl, type)
                ?: throw IOException("native open returns null")

            return SerialPort(
                mFd = fd,
                mFileInputStream = FileInputStream(fd),
                mFileOutputStream = FileOutputStream(fd)
            )
        }

        @Throws(SecurityException::class, IOException::class)
        operator fun invoke(devicePath: String, baudrate: Int, flags: Int): SerialPort {
            return SerialPort(File(devicePath), baudrate)
        }

        @Throws(SecurityException::class, IOException::class)
        operator fun invoke(device: File, baudrate: Int): SerialPort {
            return SerialPort(device, baudrate, 8, 0, 1, 0, 0)
        }

        @Throws(SecurityException::class, IOException::class)
        operator fun invoke(devicePath: String, baudrate: Int): SerialPort {
            return SerialPort(File(devicePath), baudrate)
        }
    }

    // Public API
    val inputStream: InputStream get() = mFileInputStream
    val outputStream: OutputStream get() = mFileOutputStream

    // Native close (note: must NOT be private; must be instance method with no params)
    external fun close()
}