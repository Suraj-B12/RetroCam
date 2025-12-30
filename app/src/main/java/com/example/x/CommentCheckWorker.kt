package com.example.x

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.TimeUnit

/**
 * CommentCheckWorker - Background worker to check for new comments on user's posts.
 * 
 * Minimal design - similar to LikeCheckWorker:
 * - Uses PostRepository for cache coordination
 * - Stores baseline comment counts in SharedPreferences
 * - Notifies when comment count increases
 * - Runs every 30 minutes
 */
class CommentCheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    
    companion object {
        private const val TAG = "CommentCheckWorker"
        private const val WORK_NAME = "retrocam_comment_checker"
        private const val INTERVAL_MINUTES = 60L  // 1-hour checks
        
        private const val PREFS_NAME = "comment_check_prefs"
        private const val KEY_COMMENT_COUNTS = "last_comment_counts"
        private const val KEY_LAST_CHECK_AT = "last_comment_check_at"
        
        fun schedule(context: Context) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val workRequest = PeriodicWorkRequestBuilder<CommentCheckWorker>(
                INTERVAL_MINUTES, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()
            
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                workRequest
            )
            
            Log.d(TAG, "Worker scheduled for every $INTERVAL_MINUTES minutes")
        }
        
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().clear().apply()
            Log.d(TAG, "Worker cancelled and data cleared")
        }
    }
    
    override suspend fun doWork(): Result {
        return try {
            // Validate account state
            val accountState = AccountGuard.validate(applicationContext)
            if (accountState !is AccountGuard.AccountState.Valid) {
                Log.d(TAG, "Account not valid, skipping comment check")
                return Result.success()
            }
            
            // Check if we should run (12-hour inactivity pause)
            if (!NotificationCoordinator.shouldRunCheck(applicationContext)) {
                Log.d(TAG, "Coordinator says skip - inactive too long")
                return Result.success()
            }
            
            // Get user ID
            val sessionPrefs = applicationContext.getSharedPreferences("user_session", Context.MODE_PRIVATE)
            val userId = sessionPrefs.getString("user_id", null) ?: FirebaseAuth.getInstance().currentUser?.uid
            
            if (userId == null) return Result.success()
            
            Log.d(TAG, "Starting comment check for user: $userId")
            
            // Get stored comment counts
            val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val storedCounts = prefs.getString(KEY_COMMENT_COUNTS, "") ?: ""
            val lastCommentCounts = parseCounts(storedCounts)
            
            // Get repository and sync
            val repository = PostRepository.getInstance(applicationContext)
            
            // Force sync through SyncCoordinator
            SyncCoordinator.withNetworkSync("commentCheckWorker", force = true) {
                repository.syncPosts(force = true)
                kotlinx.coroutines.delay(1000)
            }
            
            // Read current user's posts from cache
            val userPosts = repository.getPostsForUser(userId)
            
            val currentCommentCounts = mutableMapOf<String, Int>()
            var totalNewComments = 0
            
            for (post in userPosts) {
                val postId = post.postId
                val currentComments = post.commentCount
                
                currentCommentCounts[postId] = currentComments
                
                val lastComments = lastCommentCounts[postId] ?: 0
                if (currentComments > lastComments) {
                    val diff = currentComments - lastComments
                    totalNewComments += diff
                }
            }
            
            // Save current counts
            prefs.edit()
                .putString(KEY_COMMENT_COUNTS, serializeCounts(currentCommentCounts))
                .putLong(KEY_LAST_CHECK_AT, System.currentTimeMillis())
                .apply()
            
            // Send notification only if comments increased
            if (totalNewComments > 0) {
                // Record activity to reset inactivity timer
                NotificationCoordinator.recordActivity(applicationContext)
                
                val username = CredentialsStore.getInstance(applicationContext).getUsername()
                    ?: FirebaseAuth.getInstance().currentUser?.displayName
                    ?: ""
                
                NotificationHelper.showCommentNotification(
                    applicationContext, 
                    username,
                    totalNewComments
                )
                Log.d(TAG, "Notification sent: $totalNewComments new comments")
            } else {
                Log.d(TAG, "No new comments detected")
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Comment check failed: ${e.message}", e)
            Result.retry()
        }
    }
    
    private fun parseCounts(data: String): Map<String, Int> {
        if (data.isEmpty()) return emptyMap()
        return try {
            data.split(";")
                .filter { it.contains(":") }
                .associate { 
                    val parts = it.split(":")
                    parts[0] to (parts.getOrNull(1)?.toIntOrNull() ?: 0)
                }
        } catch (e: Exception) {
            emptyMap()
        }
    }
    
    private fun serializeCounts(counts: Map<String, Int>): String {
        return counts.entries.joinToString(";") { "${it.key}:${it.value}" }
    }
}
