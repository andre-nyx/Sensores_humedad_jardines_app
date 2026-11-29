package com.jardines.sensores.utils

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class BleConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING
}

@SuppressLint("MissingPermission")
object ArduinoBluetooth {

    private const val MAC = "48:CA:43:5A:68:C1"
    private const val RECONNECT_DELAY_MS = 4000L

    private val SERVICE_UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
    // Característica de escritura para el actuador (Bomba / Válvula) - Paso 4
    private val ACTUATOR_COMMAND_UUID = UUID.fromString("00002a57-0000-1000-8000-00805f9b34fb")
    // Característica de lectura/notificación para el sensor de humedad - Paso 3
    private val HUMIDITY_SENSOR_UUID = UUID.fromString("00002a6f-0000-1000-8000-00805f9b34fb")
    private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private val handler = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var gatt: BluetoothGatt? = null
    private var actuatorChar: BluetoothGattCharacteristic? = null
    private var humidityChar: BluetoothGattCharacteristic? = null

    private var pendingWrite: ((Boolean) -> Unit)? = null
    private var pendingValue: Byte = 0
    private var shouldStayConnected = false
    private var isLowPowerMode = false

    // Estados observables para la interfaz (Pasos 3 y 4)
    private val _connectionState = MutableStateFlow(BleConnectionState.DISCONNECTED)
    val connectionState: StateFlow<BleConnectionState> = _connectionState.asStateFlow()

    private val _liveHumidity = MutableStateFlow<Int?>(null)
    val liveHumidity: StateFlow<Int?> = _liveHumidity.asStateFlow()

    private val writeTimeoutRunnable = Runnable {
        finishWrite(false)
    }

    private val reconnectRunnable = Runnable {
        if (shouldStayConnected && _connectionState.value != BleConnectionState.CONNECTED) {
            _connectionState.value = BleConnectionState.RECONNECTING
            connectInternal()
        }
    }

    // Polling periódico de respaldo si el microcontrolador no envía Notify (optimizado por modo energía)
    private val sensorPollRunnable = object : Runnable {
        override fun run() {
            if (_connectionState.value == BleConnectionState.CONNECTED) {
                readHumiditySensor()
            }
            val interval = if (isLowPowerMode) 15000L else 3000L
            handler.postDelayed(this, interval)
        }
    }

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    fun hasRequiredPermissions(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Inicia la conexión persistente con reconexión automática (Pasos 3 y 4).
     */
    fun connect() {
        handler.post {
            shouldStayConnected = true
            if (_connectionState.value == BleConnectionState.CONNECTED ||
                _connectionState.value == BleConnectionState.CONNECTING
            ) return@post

            _connectionState.value = BleConnectionState.CONNECTING
            connectInternal()
        }
    }

    fun disconnect() {
        handler.post {
            shouldStayConnected = false
            handler.removeCallbacks(reconnectRunnable)
            handler.removeCallbacks(sensorPollRunnable)
            closeGatt()
            _connectionState.value = BleConnectionState.DISCONNECTED
        }
    }

    /**
     * Paso 3: Optimización de energía cuando la app pasa a segundo plano.
     */
    fun setLowPowerMode(enabled: Boolean) {
        handler.post {
            isLowPowerMode = enabled
            val connection = gatt ?: return@post
            val hChar = humidityChar ?: return@post
            if (_connectionState.value == BleConnectionState.CONNECTED) {
                setHumidityNotifications(connection, hChar, !enabled)
            }
        }
    }

    private fun connectInternal() {
        val ctx = context ?: return
        if (!hasRequiredPermissions(ctx)) {
            _connectionState.value = BleConnectionState.DISCONNECTED
            return
        }

        try {
            val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = manager.adapter
            if (adapter == null || !adapter.isEnabled) {
                scheduleReconnect()
                return
            }

            closeGatt()
            val device = adapter.getRemoteDevice(MAC)
            gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) scheduleReconnect()
        } catch (e: Exception) {
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        handler.removeCallbacks(reconnectRunnable)
        if (shouldStayConnected) {
            _connectionState.value = BleConnectionState.RECONNECTING
            handler.postDelayed(reconnectRunnable, RECONNECT_DELAY_MS)
        } else {
            _connectionState.value = BleConnectionState.DISCONNECTED
        }
    }

    private fun closeGatt() {
        val old = gatt
        gatt = null
        actuatorChar = null
        humidityChar = null
        try {
            old?.close()
        } catch (_: Exception) {
        }
    }

    /**
     * Paso 3: Solicita lectura manual al sensor de humedad.
     */
    @Suppress("DEPRECATION")
    fun readHumiditySensor() {
        handler.post {
            val connection = gatt ?: return@post
            val hChar = humidityChar ?: return@post
            if (_connectionState.value != BleConnectionState.CONNECTED) return@post

            try {
                connection.readCharacteristic(hChar)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Paso 4: Envía comando de control al actuador (bomba/válvula) con confirmación.
     */
    fun sendCommand(enabled: Boolean, onResult: (Boolean) -> Unit) {
        handler.post {
            val ctx = context
            if (ctx == null || pendingWrite != null || !hasRequiredPermissions(ctx)) {
                onResult(false)
                return@post
            }

            pendingWrite = onResult
            pendingValue = if (enabled) 1 else 0
            handler.postDelayed(writeTimeoutRunnable, 8000L)

            val connection = gatt
            if (connection != null && actuatorChar != null &&
                _connectionState.value == BleConnectionState.CONNECTED
            ) {
                writeActuator(connection)
            } else {
                // Si estaba desconectado, intenta conectar y enviar
                shouldStayConnected = true
                _connectionState.value = BleConnectionState.CONNECTING
                connectInternal()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun writeActuator(connection: BluetoothGatt) {
        val c = actuatorChar ?: run {
            finishWrite(false)
            return
        }

        try {
            val success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                connection.writeCharacteristic(
                    c,
                    byteArrayOf(pendingValue),
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                c.value = byteArrayOf(pendingValue)
                connection.writeCharacteristic(c)
            }
            if (!success) finishWrite(false)
        } catch (e: Exception) {
            finishWrite(false)
        }
    }

    private fun finishWrite(success: Boolean) {
        handler.removeCallbacks(writeTimeoutRunnable)
        val result = pendingWrite
        pendingWrite = null
        result?.invoke(success)
    }

    @Suppress("DEPRECATION")
    private fun setHumidityNotifications(
        connection: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        enable: Boolean
    ) {
        try {
            connection.setCharacteristicNotification(characteristic, enable)
            val descriptor = characteristic.getDescriptor(CCCD_UUID) ?: return
            val payload = if (enable) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                connection.writeDescriptor(descriptor, payload)
            } else {
                descriptor.value = payload
                connection.writeDescriptor(descriptor)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Valida e interpreta la trama recibida del sensor (Integridad de datos - Paso 3).
     * Soporta tanto 1 byte directo (0..100) como texto ASCII tipo "HUM:45" o "45".
     */
    private fun parseHumidityPayload(bytes: ByteArray) {
        if (bytes.isEmpty()) return

        val parsedValue: Int? = if (bytes.size == 1) {
            bytes[0].toInt() and 0xFF
        } else {
            val text = bytes.toString(Charsets.UTF_8).trim()
            val cleanNumber = text.removePrefix("HUM:").removePrefix("S:").trim()
            cleanNumber.toFloatOrNull()?.toInt()
        }

        // Validación de rango lógico (0% a 100%) para descartar lecturas corruptas
        if (parsedValue != null && parsedValue in 0..100) {
            _liveHumidity.value = parsedValue
        }
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) {
            handler.post {
                if (connection !== gatt) return@post

                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finishWrite(false)
                    handler.removeCallbacks(sensorPollRunnable)
                    closeGatt()
                    scheduleReconnect()
                } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                    _connectionState.value = BleConnectionState.CONNECTED
                    try {
                        if (!connection.discoverServices()) {
                            scheduleReconnect()
                        }
                    } catch (e: Exception) {
                        scheduleReconnect()
                    }
                }
            }
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            handler.post {
                if (connection !== gatt) return@post

                if (status != BluetoothGatt.GATT_SUCCESS) {
                    scheduleReconnect()
                    return@post
                }

                val service = connection.getService(SERVICE_UUID)
                actuatorChar = service?.getCharacteristic(ACTUATOR_COMMAND_UUID)
                humidityChar = service?.getCharacteristic(HUMIDITY_SENSOR_UUID)

                // Activar lectura y notificaciones de humedad (Paso 3)
                humidityChar?.let { hChar ->
                    if (!isLowPowerMode) {
                        setHumidityNotifications(connection, hChar, true)
                    }
                    connection.readCharacteristic(hChar)
                }

                handler.removeCallbacks(sensorPollRunnable)
                handler.postDelayed(sensorPollRunnable, 3000L)

                // Si había un comando pendiente al conectar, enviarlo ahora (Paso 4)
                if (pendingWrite != null) {
                    if (actuatorChar != null) {
                        writeActuator(connection)
                    } else {
                        finishWrite(false)
                    }
                }
            }
        }

        override fun onCharacteristicWrite(
            connection: BluetoothGatt,
            c: BluetoothGattCharacteristic,
            status: Int
        ) {
            handler.post {
                if (connection === gatt && c.uuid == ACTUATOR_COMMAND_UUID && pendingWrite != null) {
                    finishWrite(status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            connection: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == HUMIDITY_SENSOR_UUID) {
                @Suppress("DEPRECATION")
                parseHumidityPayload(characteristic.value ?: return)
            }
        }

        override fun onCharacteristicRead(
            connection: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == HUMIDITY_SENSOR_UUID) {
                parseHumidityPayload(value)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            connection: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == HUMIDITY_SENSOR_UUID) {
                @Suppress("DEPRECATION")
                parseHumidityPayload(characteristic.value ?: return)
            }
        }

        override fun onCharacteristicChanged(
            connection: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == HUMIDITY_SENSOR_UUID) {
                parseHumidityPayload(value)
            }
        }
    }
}