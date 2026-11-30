package com.jardines.sensores.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [MoistureReadingEntity::class, SensorAlertEntity::class],
    version = 1,
    exportSchema = false
)
abstract class GardenDatabase : RoomDatabase() {
    abstract fun localDao(): LocalDao

    companion object {
        @Volatile private var INSTANCE: GardenDatabase? = null

        fun getInstance(context: Context): GardenDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                GardenDatabase::class.java,
                "garden_local.db"
            ).build().also { INSTANCE = it }
        }
    }
}
