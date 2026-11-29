package com.jardines.sensores.utils

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

@SuppressLint("MissingPermission")
object ArduinoBluetooth {

    private const val MAC = "48:CA:43:5A:68:C1"

    private val SERVICE = UUID.fromString(
        "0000180a-0000-1000-8000-00805f9b34fb"
    )

    private val COMMAND = UUID.fromString(
        "00002a57-0000-1000-8000-00805f9b34fb"
    )

    private val handler = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var gatt: BluetoothGatt? = null
    private var characteristic: BluetoothGattCharacteristic? = null
    private var pending: ((Boolean) -> Unit)? = null
    private var value: Byte = 0

    private val timeout = Runnable {
        finish(false)
    }

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    fun sendCommand(enabled: Boolean, onResult: (Boolean) -> Unit) {
        handler.post {
            val ctx = context

            if (ctx == null || pending != null) {
                onResult(false)
                return@post
            }

            if (Build.VERSION.SDK_INT >= 31 &&
                ctx.checkSelfPermission(
                    Manifest.permission.BLUETOOTH_CONNECT
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                onResult(false)
                return@post
            }

            try {
                val manager = ctx.getSystemService(
                    Context.BLUETOOTH_SERVICE
                ) as BluetoothManager

                val adapter = manager.adapter

                if (adapter == null || !adapter.isEnabled) {
                    onResult(false)
                    return@post
                }

                pending = onResult
                value = if (enabled) 1 else 0

                handler.postDelayed(timeout, 12000)

                val connection = gatt

                if (connection != null && characteristic != null) {
                    write(connection)
                } else {
                    val device = adapter.getRemoteDevice(MAC)

                    gatt = device.connectGatt(
                        ctx,
                        false,
                        callback,
                        BluetoothDevice.TRANSPORT_LE
                    )

                    if (gatt == null) finish(false)
                }
            } catch (e: Exception) {
                if (pending != null) {
                    finish(false)
                } else {
                    onResult(false)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun write(connection: BluetoothGatt) {
        val c = characteristic ?: run {
            finish(false)
            return
        }

        try {
            val success = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeCharacteristic(
                    c,
                    byteArrayOf(value),
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType =
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

                c.value = byteArrayOf(value)
                connection.writeCharacteristic(c)
            }

            if (!success) finish(false)

        } catch (e: Exception) {
            finish(false)
        }
    }

    private fun finish(success: Boolean) {
        handler.removeCallbacks(timeout)

        val result = pending
        pending = null

        if (!success) {
            val old = gatt
            gatt = null
            characteristic = null

            try {
                old?.close()
            } catch (_: Exception) {
            }
        }

        result?.invoke(success)
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(
            connection: BluetoothGatt,
            status: Int,
            newState: Int
        ) {
            handler.post {
                if (connection !== gatt) return@post

                if (status != BluetoothGatt.GATT_SUCCESS ||
                    newState == BluetoothProfile.STATE_DISCONNECTED
                ) {
                    finish(false)
                } else if (
                    newState == BluetoothProfile.STATE_CONNECTED
                ) {
                    try {
                        if (!connection.discoverServices()) {
                            finish(false)
                        }
                    } catch (e: Exception) {
                        finish(false)
                    }
                }
            }
        }

        override fun onServicesDiscovered(
            connection: BluetoothGatt,
            status: Int
        ) {
            handler.post {
                if (connection !== gatt) return@post

                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finish(false)
                    return@post
                }

                characteristic = connection
                    .getService(SERVICE)
                    ?.getCharacteristic(COMMAND)

                if (characteristic == null) {
                    finish(false)
                } else {
                    write(connection)
                }
            }
        }

        override fun onCharacteristicWrite(
            connection: BluetoothGatt,
            c: BluetoothGattCharacteristic,
            status: Int
        ) {
            handler.post {
                if (connection === gatt &&
                    c.uuid == COMMAND &&
                    pending != null
                ) {
                    finish(status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }
    }
}