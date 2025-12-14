package com.example.x

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * LikeNotificationManager - Real-time like notifications using Room as source of truth.
 * 
 * Production-grade design:
 * - Observes PostRepository.posts Flow (no parallel Firebase listener)
 * - Tracks like counts per post to detect new likes
 * - Single source of truth eliminates race conditions
 * - Coordinates with SyncCoordinator via repository
 */
object LikeNotificationManager {
    
    private const val TAG = "LikeNotification"
    
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    // Track known like counts to detect new likes
    private val knownLikeCounts = mutableMapOf<String, Int>()
    
    // Collection job
    private var collectionJob: Job? = null
    private var isListening = false
    
    // Context for notifications
    private var appContext: Context? = null
    
    /**
     * Start listening for likes on current user's posts.
     * Observes Room Flow instead of Firebase directly.
     */
    fun startListening(context: Context) {
        if (isListening) return
        
        val userId = auth.currentUser?.uid ?: return
        
        isListening = true
        appContext = context.applicationContext
        NotificationHelper.createNotificationChannel(context)
        
        val repository = PostRepository.getInstance(context)
        
        collectionJob = scope.launch {
            repository.posts.collectLatest { allPosts ->
                // Filter to current user's posts only
                val userPosts = allPosts.filter { it.userId == userId }
                
                for (post in userPosts) {
                    val postId = post.postId
                    val currentLikes = post.likes
                    val previousLikes = knownLikeCounts[postId]
                    
                    if (previousLikes != null && currentLikes > previousLikes) {
                        // New like detected!
                        val newLikeCount = currentLikes - previousLikes
                        showLikeNotification(newLikeCount, previousLikes, currentLikes)
                        Log.d(TAG, "Like detected: $postId ($previousLikes -> $currentLikes)")
                    }
                    
                    // Update tracking
                    knownLikeCounts[postId] = currentLikes
                }
            }
        }
        
        Log.d(TAG, "Started listening for likes (Room Flow)")
    }
    
    /**
     * Show notification for new likes.
     */
    private fun showLikeNotification(newLikes: Int, oldCount: Int, newCount: Int) {
        val context = appContext ?: return
        
        val username = CredentialsStore.getInstance(context).getUsername()
            ?: auth.currentUser?.displayName
            ?: ""
        
        if (newLikes == 1) {
            NotificationHelper.showLikeNotification(context, username)
        } else {
            NotificationHelper.showLikeNotificationWithCount(
                context,
                username,
                newLikes,
                oldCount,
                newCount
            )
        }
    }
    
    /**
     * Stop listening for likes.
     */
    fun stopListening() {
        if (!isListening) return
        
        collectionJob?.cancel()
        collectionJob = null
        knownLikeCounts.clear()
        isListening = false
        appContext = null
        
        Log.d(TAG, "Stopped listening for likes")
    }
    
    /**
     * Reset tracking (call when user changes or on fresh start).
     */
    fun resetTracking() {
        knownLikeCounts.clear()
        Log.d(TAG, "Tracking reset")
    }
}
