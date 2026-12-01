package com.jardines.sensores.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface LocalDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReading(reading: MoistureReadingEntity): Long

    @Query("SELECT * FROM moisture_readings ORDER BY capturedAt DESC LIMIT :limit")
    suspend fun getRecentReadings(limit: Int = 100): List<MoistureReadingEntity>

    @Query("SELECT * FROM moisture_readings WHERE sensorId = :sensorId ORDER BY capturedAt DESC LIMIT :limit")
    suspend fun getReadingsForSensor(sensorId: String, limit: Int = 8): List<MoistureReadingEntity>

    @Query("SELECT * FROM moisture_readings WHERE syncPending = 1 AND ownerUid = :ownerUid ORDER BY capturedAt ASC")
    suspend fun getPendingReadings(ownerUid: String): List<MoistureReadingEntity>

    @Query("UPDATE moisture_readings SET syncPending = 0 WHERE id IN (:ids)")
    suspend fun markReadingsSynced(ids: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlert(alert: SensorAlertEntity)

    @Query("SELECT * FROM sensor_alerts ORDER BY timestampMillis DESC LIMIT :limit")
    suspend fun getRecentAlerts(limit: Int = 100): List<SensorAlertEntity>

    @Query("UPDATE sensor_alerts SET isRead = 1, syncPending = 1 WHERE id = :alertId")
    suspend fun markAlertRead(alertId: String)

    @Query("SELECT * FROM sensor_alerts WHERE syncPending = 1 AND ownerUid = :ownerUid ORDER BY timestampMillis ASC")
    suspend fun getPendingAlerts(ownerUid: String): List<SensorAlertEntity>

    @Query("UPDATE sensor_alerts SET syncPending = 0 WHERE id IN (:ids)")
    suspend fun markAlertsSynced(ids: List<String>)

    @Query("DELETE FROM sensor_alerts")
    suspend fun clearAlerts()
}
