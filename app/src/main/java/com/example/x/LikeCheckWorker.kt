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
 * LikeCheckWorker - Background worker to check for new likes.
 * 
 * Production-grade design:
 * - Uses PostRepository for cache coordination (no direct Firebase)
 * - Coordinates with SyncCoordinator to prevent concurrent syncs
 * - Stores baseline counts in SharedPreferences
 * - Shows detailed notifications with old → new counts
 * 
 * Features:
 * - Runs every 30 minutes
 * - Survives app kills and device reboots
 * - Only runs when network is available
 * - Retries safely on failure
 */
class LikeCheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    
    companion object {
        private const val TAG = "LikeCheckWorker"
        private const val WORK_NAME = "retrocam_like_checker"
        private const val INTERVAL_MINUTES = 60L  // 1-hour checks
        
        private const val PREFS_NAME = "like_check_prefs"
        private const val KEY_LIKE_COUNTS = "last_like_counts"
        private const val KEY_LAST_CHECK_AT = "last_like_check_at_ist"
        
        fun schedule(context: Context) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val workRequest = PeriodicWorkRequestBuilder<LikeCheckWorker>(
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
            // CRITICAL: Validate account state before any background work
            val accountState = AccountGuard.validate(applicationContext)
            if (accountState !is AccountGuard.AccountState.Valid) {
                Log.d(TAG, "Account not valid (${accountState::class.simpleName}), skipping like check")
                return Result.success()
            }
            
            // Check if we should run (12-hour inactivity pause)
            if (!NotificationCoordinator.shouldRunCheck(applicationContext)) {
                Log.d(TAG, "Coordinator says skip - inactive too long")
                return Result.success()
            }
            
            // Use the real User ID (user_suraj) validated by AccountGuard
            // AccountGuard.validate() ensures this pref is up to date
            val sessionPrefs = applicationContext.getSharedPreferences("user_session", Context.MODE_PRIVATE)
            val userId = sessionPrefs.getString("user_id", null) ?: FirebaseAuth.getInstance().currentUser?.uid
            
            if (userId == null) return Result.success() // No user logged in
            
            Log.d(TAG, "Starting like check for user: $userId (Real ID)")
            
            // Get stored like counts and last check time
            val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastCheckAt = prefs.getLong(KEY_LAST_CHECK_AT, 0L)
            val storedCounts = prefs.getString(KEY_LIKE_COUNTS, "") ?: ""
            val lastLikeCounts = parseLikeCounts(storedCounts)
            
            Log.d(TAG, "Last check at IST: ${ISTTimestamp.format(lastCheckAt)}")
            
            // Get repository and force sync
            val repository = PostRepository.getInstance(applicationContext)
            
            // Force sync through SyncCoordinator
            val (synced, _) = SyncCoordinator.withNetworkSync("likeCheckWorker", force = true) {
                // Sync will update Room, then we read from it
                repository.syncPosts(force = true)
                // Small delay to allow sync to complete
                kotlinx.coroutines.delay(1000)
            }
            
            if (!synced) {
                Log.d(TAG, "Sync was already in progress, reading from cache anyway")
            }
            
            // Read current user's posts from cache
            val userPosts = repository.getPostsForUser(userId)
            
            val currentLikeCounts = mutableMapOf<String, Int>()
            var totalNewLikes = 0
            var oldLikeCount = 0
            var newLikeCount = 0
            
            for (post in userPosts) {
                val postId = post.postId
                val currentLikes = post.likes
                
                currentLikeCounts[postId] = currentLikes
                
                val lastLikes = lastLikeCounts[postId] ?: 0
                if (currentLikes > lastLikes) {
                    val diff = currentLikes - lastLikes
                    totalNewLikes += diff
                    oldLikeCount = lastLikes
                    newLikeCount = currentLikes
                }
            }
            
            // Save current counts and lastLikeCheckAt for deduplication
            val nowIST = ISTTimestamp.now()
            prefs.edit()
                .putString(KEY_LIKE_COUNTS, serializeLikeCounts(currentLikeCounts))
                .putLong(KEY_LAST_CHECK_AT, nowIST)
                .apply()
            
            Log.d(TAG, "Saved check at IST: ${ISTTimestamp.format(nowIST)}")
            
            // Send notification only if likes increased
            if (totalNewLikes > 0) {
                // Record activity to reset inactivity timer
                NotificationCoordinator.recordActivity(applicationContext)
                
                val username = CredentialsStore.getInstance(applicationContext).getUsername()
                    ?: FirebaseAuth.getInstance().currentUser?.displayName
                    ?: ""
                
                NotificationHelper.showLikeNotificationWithCount(
                    applicationContext, 
                    username,
                    totalNewLikes,
                    oldLikeCount,
                    newLikeCount
                )
                Log.d(TAG, "Notification sent: $totalNewLikes new likes")
            } else {
                Log.d(TAG, "No new likes detected")
            }
            
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Like check failed: ${e.message}", e)
            Result.retry()
        }
    }
    
    private fun parseLikeCounts(data: String): Map<String, Int> {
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
    
    private fun serializeLikeCounts(counts: Map<String, Int>): String {
        return counts.entries.joinToString(";") { "${it.key}:${it.value}" }
    }
}
