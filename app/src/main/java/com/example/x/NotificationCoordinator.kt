package com.example.x

import android.content.Context
import android.util.Log

/**
 * NotificationCoordinator - Central state manager for notification workers.
 * 
 * Controls when LikeCheckWorker and CommentCheckWorker should run:
 * - Pauses checking after 12 hours of no activity (no new likes/comments)
 * - Reactivates for 24 hours when user uploads a new moment
 * - The 12-hour inactivity rule still applies within the 24-hour window
 * 
 * This reduces Firebase calls when there's no engagement on user's posts.
 */
object NotificationCoordinator {
    
    private const val TAG = "NotificationCoordinator"
    private const val PREFS_NAME = "notification_coordinator_prefs"
    
    // Keys
    private const val KEY_LAST_ACTIVITY_AT = "last_activity_at"
    private const val KEY_LAST_UPLOAD_AT = "last_upload_at"
    private const val KEY_CHECKING_WINDOW_EXPIRY = "checking_window_expiry"
    
    // Thresholds
    private const val INACTIVITY_THRESHOLD_MS = 12 * 60 * 60 * 1000L  // 12 hours
    private const val UPLOAD_WINDOW_MS = 24 * 60 * 60 * 1000L         // 24 hours
    
    /**
     * Check if workers should run their checks.
     * Returns false if:
     * - No upload in last 24 hours AND
     * - No activity in last 12 hours
     */
    fun shouldRunCheck(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        
        val lastActivityAt = prefs.getLong(KEY_LAST_ACTIVITY_AT, 0L)
        val windowExpiry = prefs.getLong(KEY_CHECKING_WINDOW_EXPIRY, 0L)
        
        // If within the 24-hour upload window, apply 12-hour inactivity rule
        if (now < windowExpiry) {
            val inactivityDuration = now - lastActivityAt
            if (inactivityDuration > INACTIVITY_THRESHOLD_MS && lastActivityAt > 0) {
                Log.d(TAG, "Inactive for ${inactivityDuration / (60 * 60 * 1000)}h - skipping check")
                return false
            }
            return true
        }
        
        // Outside upload window - check 12-hour inactivity
        if (lastActivityAt == 0L) {
            // First run ever - allow check
            return true
        }
        
        val inactivityDuration = now - lastActivityAt
        if (inactivityDuration > INACTIVITY_THRESHOLD_MS) {
            Log.d(TAG, "Inactive for ${inactivityDuration / (60 * 60 * 1000)}h, no upload window - skipping check")
            return false
        }
        
        return true
    }
    
    /**
     * Record that activity was detected (new likes or comments).
     * Resets the inactivity timer.
     */
    fun recordActivity(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        prefs.edit().putLong(KEY_LAST_ACTIVITY_AT, now).apply()
        Log.d(TAG, "Activity recorded at ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(now)}")
    }
    
    /**
     * Called when user uploads a new moment.
     * Activates/reactivates checking for 24 hours.
     */
    fun onNewMomentUploaded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val expiry = now + UPLOAD_WINDOW_MS
        
        prefs.edit()
            .putLong(KEY_LAST_UPLOAD_AT, now)
            .putLong(KEY_CHECKING_WINDOW_EXPIRY, expiry)
            .putLong(KEY_LAST_ACTIVITY_AT, now)  // Reset activity timer too
            .apply()
        
        Log.d(TAG, "New moment uploaded - checking active for 24 hours")
    }
    
    /**
     * Get hours since last activity (for debugging/logging).
     */
    fun getInactivityHours(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastActivityAt = prefs.getLong(KEY_LAST_ACTIVITY_AT, 0L)
        if (lastActivityAt == 0L) return 0L
        return (System.currentTimeMillis() - lastActivityAt) / (60 * 60 * 1000)
    }
    
    /**
     * Clear all state (called on logout).
     */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().apply()
        Log.d(TAG, "State cleared")
    }
}
