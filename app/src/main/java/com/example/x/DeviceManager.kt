package com.example.x

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.x.cache.DeviceEntity
import com.example.x.cache.PostDatabase
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * DeviceManager - Manages device registration and tracking.
 * 
 * Handles:
 * - Registering device in /devices/{deviceId}
 * - Updating push tokens
 * - Tracking background work timestamps
 */
object DeviceManager {
    
    private const val TAG = "DeviceManager"
    private val database by lazy { FirebaseDatabase.getInstance() }
    
    private var currentDeviceId: String? = null
    
    /**
     * Register or update device in Firebase.
     */
    suspend fun registerDevice(
        context: Context,
        userId: String,
        username: String
    ): String = withContext(Dispatchers.IO) {
        try {
            val model = Build.MODEL
            val deviceId = DeviceEntity.generateDeviceId(model, username)
            currentDeviceId = deviceId
            
            val now = ISTTimestamp.format(ISTTimestamp.now())
            val appVersion = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
            } catch (e: Exception) { "" }
            
            val deviceData = mapOf(
                "deviceId" to deviceId,
                "uid" to userId,
                "pushToken" to "",
                "appVersion" to appVersion,
                "osVersion" to "Android ${Build.VERSION.RELEASE}",
                "backgroundAllowed" to true,
                "notifications" to mapOf(
                    "deliveredCount" to 0,
                    "failedCount" to 0,
                    "lastDeliveredAtIST" to "",
                    "lastFailedAtIST" to ""
                ),
                "background" to mapOf(
                    "lastSyncAtIST" to "",
                    "lastLikeCheckAtIST" to ""
                ),
                "lastActiveAtIST" to now
            )
            
            database.getReference("devices").child(deviceId).setValue(deviceData).await()
            
            // Also save to Room
            val deviceEntity = DeviceEntity(
                deviceId = deviceId,
                userId = userId,
                appVersion = appVersion,
                osVersion = "Android ${Build.VERSION.RELEASE}",
                lastActiveAtIST = now
            )
            
            val db = PostDatabase.getInstance(context)
            SyncCoordinator.withCacheWrite("registerDevice:$deviceId") {
                db.deviceDao().insertDevice(deviceEntity)
            }
            
            Log.d(TAG, "Device registered: $deviceId")
            deviceId
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register device: ${e.message}", e)
            ""
        }
    }
    
    /**
     * Update last like check timestamp.
     */
    suspend fun updateLastLikeCheck(context: Context) {
        val deviceId = currentDeviceId ?: return
        try {
            val now = ISTTimestamp.format(ISTTimestamp.now())
            database.getReference("devices").child(deviceId)
                .child("background").child("lastLikeCheckAtIST").setValue(now)
            
            PostDatabase.getInstance(context).deviceDao().updateLastLikeCheck(deviceId, now)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update last like check: ${e.message}")
        }
    }
    
    /**
     * Update last sync timestamp.
     */
    suspend fun updateLastSync(context: Context) {
        val deviceId = currentDeviceId ?: return
        try {
            val now = ISTTimestamp.format(ISTTimestamp.now())
            database.getReference("devices").child(deviceId)
                .child("background").child("lastSyncAtIST").setValue(now)
            
            PostDatabase.getInstance(context).deviceDao().updateLastSync(deviceId, now)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update last sync: ${e.message}")
        }
    }
    
    /**
     * Update last active timestamp.
     */
    suspend fun updateLastActive(context: Context) {
        val deviceId = currentDeviceId ?: return
        try {
            val now = ISTTimestamp.format(ISTTimestamp.now())
            database.getReference("devices").child(deviceId)
                .child("lastActiveAtIST").setValue(now)
            
            PostDatabase.getInstance(context).deviceDao().updateLastActive(deviceId, now)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update last active: ${e.message}")
        }
    }
    
    /**
     * Get current device ID.
     */
    fun getCurrentDeviceId(): String? = currentDeviceId
    
    /**
     * Load device ID from Room (for background workers).
     */
    suspend fun loadDeviceId(context: Context, userId: String): String? = withContext(Dispatchers.IO) {
        try {
            val devices = PostDatabase.getInstance(context).deviceDao().getDevicesForUser(userId)
            currentDeviceId = devices.firstOrNull()?.deviceId
            currentDeviceId
        } catch (e: Exception) {
            null
        }
    }
    
    // Extension to make Firebase awaitable
    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T {
        return suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { result ->
                continuation.resume(result)
            }
            addOnFailureListener { e ->
                continuation.cancel(e)
            }
        }
    }
}
