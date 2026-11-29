package com.jardines.sensores.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jardines.sensores.data.SensorRepository
import com.jardines.sensores.model.ConnectionType
import com.jardines.sensores.model.GardenSensor
import com.jardines.sensores.model.MoistureStatus
import com.jardines.sensores.model.SensorAlert
import com.jardines.sensores.model.SoilType
import com.jardines.sensores.model.WeatherForecast
import com.jardines.sensores.model.Zone
import com.jardines.sensores.utils.ArduinoBluetooth
import com.jardines.sensores.utils.BleConnectionState
import com.jardines.sensores.utils.NotificationHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class FilterStatus {
    TODOS,
    SECO,
    OPTIMO,
    EXCESO
}

data class UiSummaryState(
    val totalSensors: Int = 0,
    val optimalCount: Int = 0,
    val needsWaterCount: Int = 0,
    val excessCount: Int = 0,
    val averageMoisture: Int = 0,
    val unreadAlertsCount: Int = 0
)

class SensorViewModel(
    private val repository: SensorRepository = SensorRepository()
) : ViewModel() {

    val sensors: StateFlow<List<GardenSensor>> = repository.sensors
    val alerts: StateFlow<List<SensorAlert>> = repository.alerts
    val weatherForecast: StateFlow<WeatherForecast> = repository.weatherForecast

    val bleConnectionState: StateFlow<BleConnectionState> = ArduinoBluetooth.connectionState
    val liveHardwareHumidity: StateFlow<Int?> = ArduinoBluetooth.liveHumidity

    private val _actuatorMessage = MutableStateFlow<String?>(null)
    val actuatorMessage: StateFlow<String?> = _actuatorMessage.asStateFlow()

    private val _selectedFilter = MutableStateFlow(FilterStatus.TODOS)
    val selectedFilter: StateFlow<FilterStatus> = _selectedFilter.asStateFlow()

    private val _selectedZone = MutableStateFlow<Zone?>(null)
    val selectedZone: StateFlow<Zone?> = _selectedZone.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedSensorId = MutableStateFlow<String?>(null)
    val selectedSensorId: StateFlow<String?> = _selectedSensorId.asStateFlow()

    private val _isSimulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = _isSimulating.asStateFlow()

    val filteredSensors: StateFlow<List<GardenSensor>> = combine(
        sensors,
        selectedFilter,
        selectedZone,
        searchQuery
    ) { list, filter, zone, query ->
        list.filter { sensor ->
            val matchesFilter = when (filter) {
                FilterStatus.TODOS -> true
                FilterStatus.SECO -> sensor.status == MoistureStatus.SECO
                FilterStatus.OPTIMO -> sensor.status == MoistureStatus.OPTIMO
                FilterStatus.EXCESO -> sensor.status == MoistureStatus.EXCESO
            }
            val matchesZone = zone == null || sensor.zone == zone
            val matchesQuery = query.isBlank() ||
                    sensor.name.contains(query, ignoreCase = true) ||
                    sensor.zone.label.contains(query, ignoreCase = true)
            matchesFilter && matchesZone && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val uiSummary: StateFlow<UiSummaryState> = combine(
        sensors,
        alerts
    ) { sensorList, alertList ->
        val total = sensorList.size
        val optimal = sensorList.count { it.status == MoistureStatus.OPTIMO }
        val needsWater = sensorList.count { it.status == MoistureStatus.SECO }
        val excess = sensorList.count { it.status == MoistureStatus.EXCESO }
        val avgMoisture = if (total > 0) sensorList.map { it.moisturePercentage }.average().toInt() else 0
        val unread = alertList.count { !it.isRead }

        UiSummaryState(
            totalSensors = total,
            optimalCount = optimal,
            needsWaterCount = needsWater,
            excessCount = excess,
            averageMoisture = avgMoisture,
            unreadAlertsCount = unread
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiSummaryState())

    init {
        ArduinoBluetooth.connect()
        observeRealHardwareData()
        observeConnectionContingency()
    }

    private fun observeRealHardwareData() {
        viewModelScope.launch {
            ArduinoBluetooth.liveHumidity.collect { humidity ->
                if (humidity != null) {
                    repository.updateRealArduinoHumidity(humidity)

                    val arduinoSensor = sensors.value.find { it.id == SensorRepository.ARDUINO_SENSOR_ID }
                    if (arduinoSensor != null && arduinoSensor.isAutoIrrigationEnabled) {
                        if (humidity < arduinoSensor.minMoistureThreshold && !arduinoSensor.isIrrigatingNow) {
                            toggleIrrigation(arduinoSensor.id)
                        } else if (humidity >= arduinoSensor.maxMoistureThreshold && arduinoSensor.isIrrigatingNow) {
                            toggleIrrigation(arduinoSensor.id)
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            while (true) {
                delay(12000)
                repository.simulateSensorReadingUpdate()
            }
        }
    }

    private fun observeConnectionContingency() {
        viewModelScope.launch {
            ArduinoBluetooth.connectionState.collect { state ->
                when (state) {
                    BleConnectionState.DISCONNECTED,
                    BleConnectionState.RECONNECTING -> {
                        repository.stopArduinoIrrigationByContingency()
                        _actuatorMessage.value = "Sin conexión con Arduino. Reconectando automáticamente..."
                    }
                    BleConnectionState.CONNECTED -> {
                        _actuatorMessage.value = "Conectado a Arduino UNO R4"
                    }
                    BleConnectionState.CONNECTING -> {
                        _actuatorMessage.value = "Conectando a Arduino UNO R4..."
                    }
                }
            }
        }
    }

    fun setFilter(filter: FilterStatus) {
        _selectedFilter.value = filter
    }

    fun setZone(zone: Zone?) {
        _selectedZone.value = if (_selectedZone.value == zone) null else zone
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectSensor(sensorId: String?) {
        _selectedSensorId.value = sensorId
    }

    fun toggleIrrigation(sensorId: String) {
        repository.toggleIrrigation(sensorId) { success ->
            if (!success && sensorId == SensorRepository.ARDUINO_SENSOR_ID) {
                _actuatorMessage.value = "No se pudo enviar instrucción al actuador. Verifica conexión."
            }
        }
    }

    fun toggleAutoIrrigation(sensorId: String, enabled: Boolean) {
        repository.toggleAutoIrrigation(sensorId, enabled)
    }

    fun updateThresholds(sensorId: String, minThreshold: Int, maxThreshold: Int) {
        repository.updateThresholds(sensorId, minThreshold, maxThreshold)
    }

    fun addSensor(
        name: String,
        zone: Zone,
        soilType: SoilType,
        minMoisture: Int,
        maxMoisture: Int,
        connectionType: ConnectionType
    ) {
        repository.addSensor(
            name = name,
            zone = zone,
            soilType = soilType,
            minMoisture = minMoisture,
            maxMoisture = maxMoisture,
            connectionType = connectionType
        )
    }

    fun deleteSensor(sensorId: String) {
        if (_selectedSensorId.value == sensorId) {
            _selectedSensorId.value = null
        }
        repository.deleteSensor(sensorId)
    }

    fun refreshReadingsNow(context: Context? = null) {
        viewModelScope.launch {
            _isSimulating.value = true
            if (ArduinoBluetooth.connectionState.value == BleConnectionState.CONNECTED) {
                ArduinoBluetooth.readHumiditySensor()
            } else {
                ArduinoBluetooth.connect()
            }
            repository.simulateSensorReadingUpdate()
            delay(500)
            _isSimulating.value = false
            context?.let { checkAllSensorsForLowHumidity(it) }
        }
    }

    fun checkAndNotifyCriticalHumidity(
        context: Context,
        sensor: GardenSensor,
        criticalThreshold: Int = 20
    ) {
        if (sensor.moisturePercentage < criticalThreshold) {
            NotificationHelper.sendHumeAlertNotification(
                context = context,
                title = "¡Alerta de Humedad Crítica!",
                message = "El sensor '${sensor.name}' en zona '${sensor.zone.label}' tiene una humedad crítica del ${sensor.moisturePercentage}% (menor al $criticalThreshold%)."
            )
        }
    }

    fun checkAllSensorsForLowHumidity(
        context: Context,
        criticalThreshold: Int = 20
    ) {
        sensors.value.forEach { sensor ->
            if (sensor.moisturePercentage < criticalThreshold) {
                NotificationHelper.sendHumeAlertNotification(
                    context = context,
                    title = "¡Alerta: Humedad Crítica en ${sensor.name}!",
                    message = "La humedad actual de '${sensor.name}' es del ${sensor.moisturePercentage}%. Se requiere riego urgente."
                )
            }
        }
    }

    fun markAlertAsRead(alertId: String) {
        repository.markAlertAsRead(alertId)
    }

    fun clearAlerts() {
        repository.clearAllAlerts()
    }
}