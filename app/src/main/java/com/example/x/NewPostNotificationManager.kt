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
 * NewPostNotificationManager - Notifies when other users upload new posts.
 * 
 * Shows: "<username> uploaded a new moment ✨" with their profile picture.
 * Respects quiet hours (10 PM - 8 AM).
 */
object NewPostNotificationManager {
    
    private const val TAG = "NewPostNotification"
    
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    // Track known post IDs to detect new posts
    private val knownPostIds = mutableSetOf<String>()
    
    // Collection job
    private var collectionJob: Job? = null
    private var isListening = false
    private var isInitialLoad = true
    
    // Context for notifications
    private var appContext: Context? = null
    
    /**
     * Start listening for new posts from other users.
     */
    fun startListening(context: Context) {
        if (isListening) return
        
        val currentUserId = auth.currentUser?.uid ?: return
        
        isListening = true
        isInitialLoad = true
        appContext = context.applicationContext
        NotificationHelper.createNotificationChannel(context)
        
        val repository = PostRepository.getInstance(context)
        
        collectionJob = scope.launch {
            repository.posts.collectLatest { allPosts ->
                // On initial load, just record all existing post IDs
                if (isInitialLoad) {
                    knownPostIds.clear()
                    allPosts.forEach { knownPostIds.add(it.postId) }
                    isInitialLoad = false
                    Log.d(TAG, "Initial load: ${knownPostIds.size} posts recorded")
                    return@collectLatest
                }
                
                // Check for new posts from OTHER users
                for (post in allPosts) {
                    if (post.postId !in knownPostIds) {
                        // This is a new post!
                        knownPostIds.add(post.postId)
                        
                        // Only notify if it's from someone else
                        if (post.userId != "user_${getCurrentUsername(context)}") {
                            showNewPostNotification(post)
                        }
                    }
                }
            }
        }
        
        Log.d(TAG, "Started listening for new posts")
    }
    
    /**
     * Get current username from credentials store
     */
    private fun getCurrentUsername(context: Context): String {
        return CredentialsStore.getInstance(context).getUsername()
            ?: auth.currentUser?.displayName?.lowercase()
            ?: ""
    }
    
    /**
     * Show notification for new post
     */
    private fun showNewPostNotification(post: SocialManager.SocialPost) {
        val context = appContext ?: return
        
        Log.d(TAG, "New post detected from ${post.username}: ${post.postId}")
        
        NotificationHelper.showNewPostNotification(
            context = context,
            username = post.username,
            profilePicUrl = post.profilePicture,
            postImageUrl = post.getDisplayImageUrl()
        )
    }
    
    /**
     * Stop listening for new posts.
     */
    fun stopListening() {
        if (!isListening) return
        
        collectionJob?.cancel()
        collectionJob = null
        knownPostIds.clear()
        isListening = false
        isInitialLoad = true
        appContext = null
        
        Log.d(TAG, "Stopped listening for new posts")
    }
    
    /**
     * Reset tracking (call when user changes or on fresh start).
     */
    fun resetTracking() {
        knownPostIds.clear()
        isInitialLoad = true
        Log.d(TAG, "Tracking reset")
    }
}
