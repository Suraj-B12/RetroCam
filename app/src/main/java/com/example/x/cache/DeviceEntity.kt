package com.example.x.cache

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room entity for caching device information locally.
 * 
 * Matches Firebase /devices/{deviceId} schema:
 * - Tracks push tokens for notifications
 * - Tracks background work timestamps
 * - Used for device-scoped operations
 */
@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey
    val deviceId: String,         // device_{model}_{username}
    val userId: String,           // FK to users table
    val pushToken: String = "",
    val appVersion: String = "",
    val osVersion: String = "",
    val backgroundAllowed: Boolean = true,
    
    // Notification stats
    val deliveredCount: Int = 0,
    val failedCount: Int = 0,
    val lastDeliveredAtIST: String = "",
    val lastFailedAtIST: String = "",
    
    // Background work tracking
    val lastSyncAtIST: String = "",
    val lastLikeCheckAtIST: String = "",
    
    // Activity
    val lastActiveAtIST: String = ""
) {
    companion object {
        /**
         * Generate device ID from model and username
         */
        fun generateDeviceId(model: String, username: String): String {
            val cleanModel = model.replace(" ", "_").lowercase()
            return "device_${cleanModel}_$username"
        }
    }
}
