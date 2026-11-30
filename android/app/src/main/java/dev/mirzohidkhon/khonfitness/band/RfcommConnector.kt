package dev.mirzohidkhon.khonfitness.band

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.UUID

/** The serial port of the bonded Xiaomi Smart Band, over classic Bluetooth. */
class RfcommConnector(context: Context) : BandConnector {
    private val context = context.applicationContext

    @SuppressLint("MissingPermission")
    override fun connect(): BandSocket? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        val device = adapter.bondedDevices.orEmpty().firstOrNull { it.name?.startsWith(BAND_NAME) == true } ?: return null
        val socket = device.createRfcommSocketToServiceRecord(SERIAL_PORT)
        try {
            socket.connect()
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        val input = socket.inputStream
        val output = socket.outputStream
        return object : BandSocket {
            override fun read(buffer: ByteArray) = input.read(buffer)
            override fun write(bytes: ByteArray) { output.write(bytes); output.flush() }
            override fun close() = socket.close()
        }
    }

    companion object {
        const val BAND_NAME = "Xiaomi Smart Band"
        val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

        /** Below Android 12 the link would need the legacy Bluetooth permission, which the app does not hold. */
        fun permitted(context: Context): Boolean = Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }
}
