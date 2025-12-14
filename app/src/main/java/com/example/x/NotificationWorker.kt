package com.example.x

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * NotificationWorker - Scheduled worker for 5-hour reminder notifications
 * 
 * Uses WorkManager for reliable, battery-efficient scheduling.
 * Works even when app is closed.
 */
class NotificationWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    
    companion object {
        private const val TAG = "NotificationWorker"
        private const val WORK_NAME = "retrocam_reminder_notification"
        private const val INTERVAL_HOURS = 2L  // Changed from 4L per user request
        
        /**
         * Schedule the periodic notification worker.
         * Call this once when the user logs in.
         */
        fun schedule(context: Context) {
            NotificationHelper.createNotificationChannel(context)
            
            // No restrictive constraints - notifications should always work
            val workRequest = PeriodicWorkRequestBuilder<NotificationWorker>(
                INTERVAL_HOURS, TimeUnit.HOURS
            )
                .setInitialDelay(30, TimeUnit.SECONDS)  // Quick first notification for testing
                .build()
            
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.REPLACE,  // Replace to pick up new settings
                workRequest
            )
            
            Log.d(TAG, "Notification worker scheduled for every $INTERVAL_HOURS hours (first in 30s)")
        }
        
        /**
         * Cancel all scheduled notifications.
         * Call this when the user logs out.
         */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            Log.d(TAG, "Notification worker cancelled")
        }
    }
    
    override suspend fun doWork(): Result {
        return try {
            // Get username
            var username: String? = null
            username = CredentialsStore.getInstance(applicationContext).getUsername()
            if (username.isNullOrEmpty()) {
                username = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.displayName
            }
            
            val finalUsername = username ?: ""
            
            Log.d(TAG, "Sending reminder notification for user: $finalUsername")
            
            NotificationHelper.showReminderNotification(applicationContext, finalUsername)
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send notification: ${e.message}")
            Result.failure()
        }
    }
}
