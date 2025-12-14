package com.example.x.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

/**
 * Room DAO for device operations.
 */
@Dao
interface DeviceDao {
    
    @Query("SELECT * FROM devices WHERE deviceId = :deviceId")
    suspend fun getDeviceById(deviceId: String): DeviceEntity?
    
    @Query("SELECT * FROM devices WHERE userId = :userId")
    suspend fun getDevicesForUser(userId: String): List<DeviceEntity>
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDevice(device: DeviceEntity)
    
    @Update
    suspend fun updateDevice(device: DeviceEntity)
    
    @Query("UPDATE devices SET lastLikeCheckAtIST = :timestamp WHERE deviceId = :deviceId")
    suspend fun updateLastLikeCheck(deviceId: String, timestamp: String)
    
    @Query("UPDATE devices SET lastSyncAtIST = :timestamp WHERE deviceId = :deviceId")
    suspend fun updateLastSync(deviceId: String, timestamp: String)
    
    @Query("UPDATE devices SET pushToken = :token WHERE deviceId = :deviceId")
    suspend fun updatePushToken(deviceId: String, token: String)
    
    @Query("UPDATE devices SET lastActiveAtIST = :timestamp WHERE deviceId = :deviceId")
    suspend fun updateLastActive(deviceId: String, timestamp: String)
    
    @Query("DELETE FROM devices WHERE deviceId = :deviceId")
    suspend fun deleteDevice(deviceId: String)
    
    @Query("DELETE FROM devices")
    suspend fun clearAll()
}
