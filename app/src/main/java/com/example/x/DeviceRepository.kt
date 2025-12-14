package com.example.x

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase

/**
 * DeviceRepository - Manages device-level data in Firebase.
 * 
 * Path: /devices/device_{model}_{username}
 * 
 * Tracks:
 * - Push tokens for notifications
 * - App/OS version
 * - Notification delivery stats
 * - Background sync timestamps (lastLikeCheckAtIST)
 */
object DeviceRepository {
    
    private const val TAG = "DeviceRepository"
    
    private val database by lazy { FirebaseDatabase.getInstance() }
    private val auth by lazy { FirebaseAuth.getInstance() }
    
    /**
     * Register or update device in Firebase.
     * Call on app launch and when push token changes.
     */
    fun registerDevice(context: Context, pushToken: String? = null) {
        val username = CredentialsStore.getInstance(context).getUsername() ?: return
        val deviceId = ISTTimestamp.generateDeviceId(Build.MODEL, username)
        val userId = ISTTimestamp.generateUserId(username)
        
        val now = ISTTimestamp.now()
        
        val deviceData = hashMapOf<String, Any>(
            "deviceId" to deviceId,
            "uid" to userId,
            "model" to Build.MODEL,
            "manufacturer" to Build.MANUFACTURER,
            "osVersion" to "Android ${Build.VERSION.RELEASE}",
            "appVersion" to getAppVersion(context),
            "lastActiveAtIST" to ISTTimestamp.formatISO(now)
        )
        
        pushToken?.let { deviceData["pushToken"] = it }
        
        database.getReference("devices").child(deviceId)
            .updateChildren(deviceData)
            .addOnSuccessListener {
                Log.d(TAG, "Device registered: $deviceId")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to register device: ${e.message}")
            }
    }
    
    /**
     * Update lastLikeCheckAtIST for background notification deduplication.
     */
    fun updateLastLikeCheck(context: Context) {
        val username = CredentialsStore.getInstance(context).getUsername() ?: return
        val deviceId = ISTTimestamp.generateDeviceId(Build.MODEL, username)
        
        val backgroundData = hashMapOf<String, Any>(
            "lastLikeCheckAtIST" to ISTTimestamp.formatISO(),
            "lastSyncAtIST" to ISTTimestamp.formatISO()
        )
        
        database.getReference("devices").child(deviceId)
            .child("background")
            .updateChildren(backgroundData)
            .addOnSuccessListener {
                Log.d(TAG, "Updated lastLikeCheckAtIST for $deviceId")
            }
    }
    
    /**
     * Track notification delivery.
     */
    fun trackNotificationDelivery(context: Context, success: Boolean) {
        val username = CredentialsStore.getInstance(context).getUsername() ?: return
        val deviceId = ISTTimestamp.generateDeviceId(Build.MODEL, username)
        val notifRef = database.getReference("devices").child(deviceId).child("notifications")
        
        val field = if (success) "deliveredCount" else "failedCount"
        val timeField = if (success) "lastDeliveredAtIST" else "lastFailedAtIST"
        
        // Increment counter via transaction
        notifRef.child(field).runTransaction(object : com.google.firebase.database.Transaction.Handler {
            override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                val current = currentData.getValue(Long::class.java) ?: 0L
                currentData.value = current + 1
                return com.google.firebase.database.Transaction.success(currentData)
            }
            
            override fun onComplete(error: com.google.firebase.database.DatabaseError?, committed: Boolean, snapshot: com.google.firebase.database.DataSnapshot?) {
                // Update timestamp
                notifRef.child(timeField).setValue(ISTTimestamp.formatISO())
            }
        })
    }
    
    /**
     * Get device ID for current device.
     */
    fun getDeviceId(context: Context): String? {
        val username = CredentialsStore.getInstance(context).getUsername() ?: return null
        return ISTTimestamp.generateDeviceId(Build.MODEL, username)
    }
    
    private fun getAppVersion(context: Context): String {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.0"
        } catch (e: Exception) {
            "unknown"
        }
    }
}
