package com.jardines.sensores.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "moisture_readings", indices = [Index("sensorId"), Index("syncPending")])
data class MoistureReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sensorId: String,
    val moisturePercentage: Int,
    val capturedAt: Long,
    /** REAL = recibido desde BLE; SIMULATED = generado para demostración. */
    val source: String,
    val ownerUid: String,
    /** Solo las lecturas reales se envían a la nube. */
    val syncPending: Boolean
)

@Entity(tableName = "sensor_alerts", indices = [Index("timestampMillis")])
data class SensorAlertEntity(
    @PrimaryKey val id: String,
    val sensorId: String,
    val sensorName: String,
    val message: String,
    val timestamp: String,
    val timestampMillis: Long,
    val severity: String,
    val isRead: Boolean,
    val ownerUid: String,
    val syncPending: Boolean = true
)
