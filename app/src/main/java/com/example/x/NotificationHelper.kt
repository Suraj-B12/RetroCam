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
    
    // Quiet hours: 10 PM to 8 AM
    private const val QUIET_HOUR_START = 22  // 10 PM
    private const val QUIET_HOUR_END = 8     // 8 AM
    
    // Notification grouping
    private const val GROUP_KEY_LIKES = "retrocam_likes_group"
    private const val GROUP_KEY_POSTS = "retrocam_posts_group"
    private const val SUMMARY_ID_LIKES = 9001
    private const val SUMMARY_ID_POSTS = 9002
    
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
     * Check if current time is within quiet hours (10 PM - 8 AM)
     */
    fun isQuietHours(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return hour >= QUIET_HOUR_START || hour < QUIET_HOUR_END
    }
    
    /**
     * Show notification when someone uploads a new post.
     * Uses BigPictureStyle with profile picture.
     */
    fun showNewPostNotification(
        context: Context,
        username: String,
        profilePicUrl: String,
        postImageUrl: String = ""
    ) {
        // Respect quiet hours
        if (isQuietHours()) return
        
        createNotificationChannel(context)
        
        val title = "$username"
        val body = "uploaded a new moment ✨"
        
        val notificationId = 5000 + Random.nextInt(1000)
        
        // Build notification with profile picture
        val intent = Intent(context, ExploreActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(Color.BLACK)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setGroup(GROUP_KEY_POSTS)
        
        // Try to load profile picture for large icon
        if (profilePicUrl.startsWith("http")) {
            try {
                val future = com.bumptech.glide.Glide.with(context)
                    .asBitmap()
                    .load(profilePicUrl)
                    .circleCrop()
                    .submit(100, 100)
                val bitmap = future.get(5, java.util.concurrent.TimeUnit.SECONDS)
                builder.setLargeIcon(bitmap)
            } catch (e: Exception) { /* Ignore, show without icon */ }
        }
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, builder.build())
        
        // Show summary notification for grouping
        showPostSummaryNotification(context)
    }
    
    /**
     * Summary notification for grouped new posts
     */
    private fun showPostSummaryNotification(context: Context) {
        val summaryNotification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("RetroCam")
            .setContentText("New moments from the community")
            .setGroup(GROUP_KEY_POSTS)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .build()
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(SUMMARY_ID_POSTS, summaryNotification)
    }
    
    /**
     * Show notification when someone likes your post
     * Uses unique ID so multiple likes show separately in history
     */
    fun showLikeNotification(context: Context, username: String) {
        // Respect quiet hours
        if (isQuietHours()) return
        
        createNotificationChannel(context)
        
        val title = if (username.isNotEmpty()) username else "Hey"
        val body = "Someone appreciated your moment."
        
        // Use random ID so multiple notifications show in history
        val notificationId = LIKE_NOTIFICATION_BASE_ID + Random.nextInt(1000)
        showGroupedLikeNotification(context, title, body, notificationId)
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
        // Respect quiet hours
        if (isQuietHours()) return
        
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
        showGroupedLikeNotification(context, title, body, notificationId)
    }
    
    /**
     * Show notification when someone comments on your post.
     * Called by CommentCheckWorker.
     */
    fun showCommentNotification(
        context: Context,
        username: String,
        newCommentCount: Int
    ) {
        // Respect quiet hours
        if (isQuietHours()) return
        
        createNotificationChannel(context)
        
        val title = if (username.isNotEmpty()) username else "RetroCam"
        
        // Lowkey, mysterious comment messages
        val commentMessages = listOf(
            "Someone left a thought on your moment.",
            "New comment on your post.",
            "A new voice on your photo.",
            "Someone had something to say.",
            "Your post sparked a conversation.",
            "Check your comments."
        )
        val body = commentMessages[kotlin.random.Random.nextInt(commentMessages.size)]
        
        val notificationId = 6000 + Random.nextInt(1000)  // Unique range for comments
        showNotification(context, title, body, notificationId)
    }
    
    /**
     * Show grouped like notification with summary
     */
    private fun showGroupedLikeNotification(context: Context, title: String, body: String, notificationId: Int) {
        val intent = Intent(context, ExploreActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(Color.BLACK)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setGroup(GROUP_KEY_LIKES)
            .build()
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, notification)
        
        // Show summary for grouping multiple likes
        showLikeSummaryNotification(context)
    }
    
    /**
     * Summary notification for grouped likes
     */
    private fun showLikeSummaryNotification(context: Context) {
        val summaryNotification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("RetroCam")
            .setContentText("Your posts are getting love ❤️")
            .setGroup(GROUP_KEY_LIKES)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .build()
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(SUMMARY_ID_LIKES, summaryNotification)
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
    fun showAllTestNotifications(
        context: Context, 
        username: String,
        randomUsername: String = "TestUser",
        randomPfp: String = ""
    ) {
        createNotificationChannel(context)
        
        val name = if (username.isNotEmpty()) username else "RetroCam"
        
        // Test 1: Like notification (grouped)
        showGroupedLikeNotification(context, name, "Test: Someone appreciated your moment.", 
            TEST_NOTIFICATION_BASE_ID + 1)
        
        // Test 2: Reminder notification
        showNotification(context, name, "Test: Seen anything new lately?", 
            TEST_NOTIFICATION_BASE_ID + 2)
        
        // Test 3: New post notification with random user's profile picture
        showNewPostNotificationForTest(context, randomUsername, randomPfp)
        
        // Test 4: General notification
        showNotification(context, name, "Test: All systems working! ✨", 
            TEST_NOTIFICATION_BASE_ID + 4)
    }
    
    /**
     * Test version of new post notification (ignores quiet hours)
     */
    private fun showNewPostNotificationForTest(context: Context, username: String, profilePicUrl: String) {
        createNotificationChannel(context)
        
        val notificationId = TEST_NOTIFICATION_BASE_ID + 3
        
        val intent = Intent(context, ExploreActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(username)
            .setContentText("uploaded a new moment ✨")
            .setAutoCancel(true)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setColor(Color.BLACK)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
        
        // Try to load profile picture for large icon
        if (profilePicUrl.startsWith("http")) {
            try {
                val future = com.bumptech.glide.Glide.with(context)
                    .asBitmap()
                    .load(profilePicUrl)
                    .circleCrop()
                    .submit(100, 100)
                val bitmap = future.get(5, java.util.concurrent.TimeUnit.SECONDS)
                builder.setLargeIcon(bitmap)
            } catch (e: Exception) { /* Ignore, show without icon */ }
        }
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(notificationId, builder.build())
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
