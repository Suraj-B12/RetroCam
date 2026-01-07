package com.example.x

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import android.util.Log

/**
 * EngagementWorker - Lightweight 2-hour inactivity reminder.
 * 
 * Runs locally to show a random "Come back" message if the app hasn't been opened.
 * This restores the "random message" functionality the user liked, 
 * without needing complex OneSignal dashboard setup.
 */
class EngagementWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    companion object {
        private const val TAG = "EngagementWorker"
        const val WORK_NAME = "engagement_reminder_work"
        
        // 2 hours in minutes
        const val REPEAT_INTERVAL_MINUTES = 120L 
    }

    override fun doWork(): Result {
        Log.d(TAG, "Engagement worker running")

        // 1. Check quiet hours (don't disturb at night)
        if (NotificationHelper.isQuietHours()) {
            Log.d(TAG, "Quiet hours - skipping engagement notification")
            return Result.success()
        }

        // 2. Show random reminder notification locally
        // NotificationHelper handles the random message selection
        try {
            NotificationHelper.showReminderNotification(applicationContext, "")
            Log.d(TAG, "Engagement notification shown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show notification", e)
            return Result.failure()
        }

        return Result.success()
    }
}
