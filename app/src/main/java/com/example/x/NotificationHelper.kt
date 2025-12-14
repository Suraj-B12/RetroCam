package com.example.x

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlin.random.Random

/**
 * NotificationHelper - Handles local notifications for RetroCam
 * 
 * Supports all notification types: heads-up, lock screen, drawer.
 * Each notification has a unique ID so they all show in history.
 */
object NotificationHelper {
    
    const val CHANNEL_ID = "retrocam_social"
    const val CHANNEL_NAME = "RetroCam Social"
    
    // Unique IDs for different notification types (use random offset for multiples)
    private const val LIKE_NOTIFICATION_BASE_ID = 2000
    private const val TEST_NOTIFICATION_BASE_ID = 3000
    private const val REMINDER_NOTIFICATION_BASE_ID = 4000
    
    /**
     * Clean, effortless engagement messages (lowkey, professional)
     */
    private val REMINDER_MESSAGES = listOf(
        "Time to capture something.",
        "New moments to explore.",
        "Fresh content in the feed.",
        "Something new awaits.",
        "The community's been active.",
        "New posts since you left.",
        "Moments are happening.",
        "Activity in the feed.",
        "Open up. See what's new.",
        "Others have been sharing.",
        "Jump back in.",
        "Check in."
    )
    
    /**
     * Create the notification channel with HIGH importance for heads-up display
     */
    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Social notifications from RetroCam"
                enableLights(true)
                lightColor = Color.WHITE
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 150, 75, 150)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
            
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    /**
     * Show notification when someone likes your post
     * Uses unique ID so multiple likes show separately in history
     */
    fun showLikeNotification(context: Context, username: String) {
        createNotificationChannel(context)
        
        val title = if (username.isNotEmpty()) username else "Hey"
        val body = "Someone appreciated your moment."
        
        // Use random ID so multiple notifications show in history
        val notificationId = LIKE_NOTIFICATION_BASE_ID + Random.nextInt(1000)
        showNotification(context, title, body, notificationId)
    }
    
    /**
     * Show notification with detailed like count (old → new)
     * Called by background worker when likes increase
     */
    fun showLikeNotificationWithCount(
        context: Context, 
        username: String,
        newLikesCount: Int,
        oldTotal: Int,
        newTotal: Int
    ) {
        createNotificationChannel(context)
        
        val title = if (username.isNotEmpty()) username else "RetroCam"
        
        // Keep it mysterious - no numbers, just curiosity
        val mysteryMessages = listOf(
            "Someone appreciated your moment.",
            "Your post caught someone's eye.",
            "A new like awaits you.",
            "Something happened on your post...",
            "Check your post. You might smile.",
            "Your moment resonated with someone."
        )
        val body = mysteryMessages[kotlin.random.Random.nextInt(mysteryMessages.size)]
        
        val notificationId = LIKE_NOTIFICATION_BASE_ID + Random.nextInt(1000)
        showNotification(context, title, body, notificationId)
    }
    
    /**
     * Show explore feed reminder notification
     */
    fun showReminderNotification(context: Context, username: String) {
        createNotificationChannel(context)
        
        val title = if (username.isNotEmpty()) username else "RetroCam"
        val body = REMINDER_MESSAGES[Random.nextInt(REMINDER_MESSAGES.size)]
        
        val notificationId = REMINDER_NOTIFICATION_BASE_ID + Random.nextInt(1000)
        showNotification(context, title, body, notificationId)
    }
    
    /**
     * Show all test notifications (5s delayed - called via handler)
     * Each with unique ID so they all appear in notification history
     */
    fun showAllTestNotifications(context: Context, username: String) {
        createNotificationChannel(context)
        
        val name = if (username.isNotEmpty()) username else "RetroCam"
        
        // Test 1: Like notification
        showNotification(context, name, "Test: Someone appreciated your moment.", 
            TEST_NOTIFICATION_BASE_ID + 1)
        
        // Test 2: Reminder notification
        showNotification(context, name, "Test: Seen anything new lately?", 
            TEST_NOTIFICATION_BASE_ID + 2)
        
        // Test 3: General notification
        showNotification(context, name, "Test: All systems working!", 
            TEST_NOTIFICATION_BASE_ID + 3)
    }
    
    /**
     * Core notification builder with all notification types enabled
     */
    private fun showNotification(context: Context, title: String, body: String, notificationId: Int) {
        // Intent to open ExploreActivity when notification is tapped
        val intent = Intent(context, ExploreActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("from_notification", true)
        }
        
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId, // Unique request code
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        // Default notification sound
        val defaultSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        
        // Build notification with all types enabled
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setSound(defaultSound)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(Color.BLACK)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setGroup("retrocam_notifications")
            .build()
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
    }
}
