package com.jardines.sensores.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.jardines.sensores.data.local.GardenDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sincroniza lecturas físicas y alertas pendientes. Las lecturas simuladas nunca se suben.
 * Requiere que Firebase Authentication y Firestore estén habilitados en el proyecto Firebase.
 */
class FirestoreSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val user = FirebaseAuth.getInstance().currentUser ?: return@withContext Result.retry()
        try {
            val dao = GardenDatabase.getInstance(applicationContext).localDao()
            val pending = dao.getPendingReadings(user.uid)
            val pendingAlerts = dao.getPendingAlerts(user.uid)
            if (pending.isEmpty() && pendingAlerts.isEmpty()) return@withContext Result.success()

            val firestore = FirebaseFirestore.getInstance()
            val syncedIds = mutableListOf<Long>()
            val syncedAlertIds = mutableListOf<String>()

            pending.forEach { reading ->
                val payload = hashMapOf(
                    "sensorId" to reading.sensorId,
                    "moisturePercentage" to reading.moisturePercentage,
                    "capturedAt" to reading.capturedAt,
                    "source" to reading.source
                )
                val documentId = "${reading.sensorId}_${reading.capturedAt}_${reading.id}"
                Tasks.await(
                    firestore.collection("users")
                        .document(user.uid)
                        .collection("moisture_readings")
                        .document(documentId)
                        .set(payload)
                )
                syncedIds += reading.id
            }
            pendingAlerts.forEach { alert ->
                val payload = hashMapOf(
                    "sensorId" to alert.sensorId,
                    "sensorName" to alert.sensorName,
                    "message" to alert.message,
                    "timestamp" to alert.timestamp,
                    "timestampMillis" to alert.timestampMillis,
                    "severity" to alert.severity,
                    "isRead" to alert.isRead
                )
                Tasks.await(
                    firestore.collection("users")
                        .document(user.uid)
                        .collection("sensor_alerts")
                        .document(alert.id)
                        .set(payload)
                )
                syncedAlertIds += alert.id
            }
            if (syncedIds.isNotEmpty()) dao.markReadingsSynced(syncedIds)
            if (syncedAlertIds.isNotEmpty()) dao.markAlertsSynced(syncedAlertIds)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
