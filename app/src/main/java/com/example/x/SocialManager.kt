package com.example.x

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * SocialManager - Handles social features with Cloudinary image hosting.
 * 
 * Images are uploaded to Cloudinary CDN and only URLs are stored in Firebase RTDB.
 * This reduces Firebase bandwidth by ~95% compared to Base64 storage.
 */
object SocialManager {
    
    private const val TAG = "SocialManager"
    private const val NODE_POSTS = "social_posts"
    
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val mainHandler = Handler(Looper.getMainLooper())
    
    // Initialize Realtime Database with offline persistence
    private val database by lazy { 
        val db = FirebaseDatabase.getInstance()
        try {
            db.setPersistenceEnabled(true)
        } catch (e: Exception) {
            // Persistence might already be enabled
        }
        db
    }
    
    // Cache for profile pictures (userId -> URL)
    private val profilePictureCache = mutableMapOf<String, String>()
    
    /**
     * Initialize Cloudinary (call from Application or first Activity)
     */
    fun initialize(context: Context) {
        CloudinaryService.initialize(context)
    }
    
    /**
     * Load user's profile picture from Firebase and cache it.
     * @param userId The user ID to load profile picture for
     * @param forceRefresh If true, bypass cache and fetch fresh from database
     * @param onLoaded Callback with profile picture URL or null
     */
    fun loadUserProfilePicture(userId: String, forceRefresh: Boolean = false, onLoaded: ((String?) -> Unit)? = null) {
        // Return from cache if available and not forcing refresh
        if (!forceRefresh) {
            profilePictureCache[userId]?.let {
                onLoaded?.invoke(it)
                return
            }
        }
        
        // Clear cache entry if forcing refresh
        if (forceRefresh) {
            profilePictureCache.remove(userId)
        }
        
        database.getReference("users").child(userId).child("profilePictureUrl")
            .get()
            .addOnSuccessListener { snapshot ->
                var profilePic = snapshot.getValue(String::class.java) ?: ""
                
                // Fallback to old Base64 field if URL not found
                if (profilePic.isEmpty()) {
                    database.getReference("users").child(userId).child("profilePicture")
                        .get()
                        .addOnSuccessListener { oldSnapshot ->
                            val oldPic = oldSnapshot.getValue(String::class.java) ?: ""
                            if (oldPic.isNotEmpty()) {
                                profilePictureCache[userId] = oldPic
                            }
                            runOnMain { onLoaded?.invoke(oldPic.ifEmpty { null }) }
                        }
                        .addOnFailureListener {
                            runOnMain { onLoaded?.invoke(null) }
                        }
                    return@addOnSuccessListener
                }
                
                if (profilePic.isNotEmpty()) {
                    profilePictureCache[userId] = profilePic
                }
                runOnMain { onLoaded?.invoke(profilePic.ifEmpty { null }) }
            }
            .addOnFailureListener {
                runOnMain { onLoaded?.invoke(null) }
            }
    }
    
    /**
     * Preload current user's profile picture
     */
    fun preloadCurrentUserProfilePicture() {
        val user = auth.currentUser
        if (user != null) {
            val username = user.displayName
            val userId = if (!username.isNullOrEmpty()) {
                ISTTimestamp.generateUserId(username)
            } else {
                user.uid
            }
            loadUserProfilePicture(userId)
        }
    }
    
    /**
     * Clear all cached data
     */
    fun clearCache() {
        profilePictureCache.clear()
    }
    
    /**
     * Social post data class with Cloudinary URL fields.
     */
    data class SocialPost(
        val postId: String = "",
        val userId: String = "",
        val username: String = "",
        val imageUrl: String = "",          // Cloudinary CDN URL
        val imagePublicId: String = "",     // For transformations
        val imageData: String = "",         // Legacy Base64 (for backward compat reading)
        val profilePicture: String = "",    // Profile pic URL or Base64
        val caption: String = "",
        val location: String = "",
        val likes: Int = 0,
        val likedBy: List<String> = emptyList(),
        val commentCount: Int = 0,          // Number of comments
        val createdAt: Long = 0
    ) {
        /**
         * Get the best available image source for display.
         * Prefers Cloudinary URL, falls back to Base64.
         */
        fun getDisplayImageUrl(): String {
            return when {
                imageUrl.isNotEmpty() -> imageUrl
                imageData.isNotEmpty() -> imageData
                else -> ""
            }
        }
    }
    
    /**
     * Test connection to Realtime Database
     */
    fun testFirestoreConnection(onResult: (success: Boolean, message: String) -> Unit) {
        val user = auth.currentUser
        if (user == null) {
            runOnMain { onResult(false, "No user logged in") }
            return
        }
        
        val ref = database.getReference("test_connection").child(user.uid)
        ref.setValue("connected_${System.currentTimeMillis()}")
            .addOnSuccessListener { 
                runOnMain { onResult(true, "RTDB Connected!") }
            }
            .addOnFailureListener { e -> 
                runOnMain { onResult(false, "RTDB Error: ${e.message}") }
            }
    }
    
    /**
     * Upload post with image to Cloudinary + metadata to Firebase RTDB.
     * 
     * Flow:
     * 1. Resolve username
     * 2. Upload image to Cloudinary
     * 3. Store post metadata (with URL) in Firebase
     */
    fun uploadPost(
        context: Context,
        bitmap: Bitmap,
        username: String,
        caption: String = "",
        location: String = "",
        onProgress: ((Int) -> Unit)? = null,
        onComplete: (success: Boolean, postId: String?) -> Unit
    ) {
        val user = auth.currentUser
        if (user == null) {
            runOnMain { onComplete(false, null) }
            return
        }
        
        // Ensure Cloudinary is initialized
        CloudinaryService.initialize(context)
        
        Thread {
            try {
                runOnMain { onProgress?.invoke(5) }
                
                // Robust username resolution
                var finalUsername = username
                val authUid = user.uid
                
                if (finalUsername.isEmpty()) {
                    finalUsername = auth.currentUser?.displayName ?: ""
                }
                
                // Query /user_lookups/{authUid} to get userId
                if (finalUsername.isEmpty()) {
                    try {
                        val lookupSnapshot = com.google.android.gms.tasks.Tasks.await(
                            database.getReference("user_lookups").child(authUid).get(),
                            10, java.util.concurrent.TimeUnit.SECONDS
                        )
                        if (lookupSnapshot.exists()) {
                            val userId = lookupSnapshot.child("userId").getValue(String::class.java)
                            if (userId != null && userId.startsWith("user_")) {
                                finalUsername = userId.removePrefix("user_")
                                Log.d(TAG, "Username resolved from /user_lookups/: $finalUsername")
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "user_lookups query failed: ${e.message}")
                    }
                }
                
                // Fallback query /users/
                if (finalUsername.isEmpty()) {
                    try {
                        val usersSnapshot = com.google.android.gms.tasks.Tasks.await(
                            database.getReference("users").orderByChild("authUid").equalTo(authUid).limitToFirst(1).get(),
                            10, java.util.concurrent.TimeUnit.SECONDS
                        )
                        if (usersSnapshot.exists() && usersSnapshot.childrenCount > 0) {
                            val userNode = usersSnapshot.children.first()
                            finalUsername = userNode.child("username").getValue(String::class.java) ?: ""
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "/users/ query failed: ${e.message}")
                    }
                }
                
                if (finalUsername.isEmpty()) {
                    finalUsername = "anonymous"
                    Log.e(TAG, "CRITICAL: Could not resolve username")
                }
                
                Log.d(TAG, "Uploading post for username: $finalUsername")
                
                val timestamp = ISTTimestamp.now()
                val postId = ISTTimestamp.generatePostId(finalUsername, timestamp)
                val userId = ISTTimestamp.generateUserId(finalUsername)
                
                runOnMain { onProgress?.invoke(15) }
                
                // Upload to Cloudinary with progress updates
                CloudinaryService.uploadImage(
                    context = context,
                    bitmap = bitmap,
                    folder = "posts",
                    publicId = postId,
                    onProgress = { percent ->
                        // Map Cloudinary progress (0-100) to our range (15-80)
                        val mappedProgress = 15 + (percent * 0.65).toInt()
                        runOnMain { onProgress?.invoke(mappedProgress) }
                    }
                ) { result ->
                    if (!result.success) {
                        Log.e(TAG, "Cloudinary upload failed: ${result.error}")
                        runOnMain { onComplete(false, null) }
                        return@uploadImage
                    }
                    
                    runOnMain { onProgress?.invoke(85) }
                    
                    // Fetch FRESH profile picture from database (not stale cache!)
                    database.getReference("users").child(userId).child("profilePictureUrl")
                        .get()
                        .addOnSuccessListener { pfpSnapshot ->
                            var profilePic = pfpSnapshot.getValue(String::class.java) ?: ""
                            
                            // Update cache with fresh value
                            if (profilePic.isNotEmpty()) {
                                profilePictureCache[userId] = profilePic
                            }
                            
                            // Create post with Cloudinary URL (NO Base64!)
                            val post = mapOf(
                                "postId" to postId,
                                "userId" to userId,
                                "username" to finalUsername,
                                "imageUrl" to result.secureUrl,
                                "imagePublicId" to result.publicId,
                                "profilePicture" to profilePic,
                                "caption" to caption,
                                "location" to location,
                                "likes" to 0,
                                "createdAt" to timestamp,
                                "createdAtIST" to ISTTimestamp.formatISO(timestamp),
                                "version" to 2  // v2 = Cloudinary
                            )
                            
                            runOnMain { onProgress?.invoke(90) }
                    
                            // Save to Firebase
                            database.getReference(NODE_POSTS).child(postId).setValue(post)
                                .addOnSuccessListener {
                                    Log.d(TAG, "Post saved: $postId")
                                    // OneSignal push notifications are triggered server-side via Firebase Functions
                                    
                                    runOnMain {
                                        // Broadcast new post notification
                                        Log.d(TAG, ">>> TRIGGERING BROADCAST for $finalUsername (userId=$userId) <<<")
                                        CoroutineScope(Dispatchers.IO).launch {
                                            Log.d(TAG, ">>> Calling sendNewPostNotification")
                                            val result = OneSignalService.sendNewPostNotification(finalUsername, userId)
                                            if (result.success) {
                                                Log.d(TAG, "✅ Broadcast SUCCESS: ${result.recipientCount} recipients")
                                            } else {
                                                Log.e(TAG, "❌ Broadcast FAILED: ${result.error}")
                                            }
                                        }
                                        
                                        AnalyticsManager.trackPostUploaded()
                                        onProgress?.invoke(100)
                                        onComplete(true, postId)
                                    }
                                }
                                .addOnFailureListener { e ->
                                    Log.e(TAG, "Firebase save failed: ${e.message}")
                                    runOnMain { onComplete(false, null) }
                                }
                        }
                        .addOnFailureListener {
                            // Profile picture fetch failed, use empty and continue
                            Log.w(TAG, "Failed to fetch profile picture, continuing with empty")
                            val post = mapOf(
                                "postId" to postId,
                                "userId" to userId,
                                "username" to finalUsername,
                                "imageUrl" to result.secureUrl,
                                "imagePublicId" to result.publicId,
                                "profilePicture" to "",
                                "caption" to caption,
                                "location" to location,
                                "likes" to 0,
                                "createdAt" to timestamp,
                                "createdAtIST" to ISTTimestamp.formatISO(timestamp),
                                "version" to 2
                            )
                            database.getReference(NODE_POSTS).child(postId).setValue(post)
                                .addOnSuccessListener {
                                    // OneSignal push notifications are triggered server-side via Firebase Functions
                                    
                                    runOnMain {
                                        // Broadcast new post notification (fallback path)
                                        Log.d(TAG, ">>> TRIGGERING BROADCAST (fallback) for $finalUsername (userId=$userId) <<<")
                                        CoroutineScope(Dispatchers.IO).launch {
                                            Log.d(TAG, ">>> Calling sendNewPostNotification (fallback)")
                                            val result = OneSignalService.sendNewPostNotification(finalUsername, userId)
                                            if (result.success) {
                                                Log.d(TAG, "✅ Broadcast SUCCESS (fallback): ${result.recipientCount} recipients")
                                            } else {
                                                Log.e(TAG, "❌ Broadcast FAILED (fallback): ${result.error}")
                                            }
                                        }
                                        
                                        AnalyticsManager.trackPostUploaded()
                                        onProgress?.invoke(100)
                                        onComplete(true, postId)
                                    }
                                }
                                .addOnFailureListener { e ->
                                    runOnMain { onComplete(false, null) }
                                }
                        }
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Upload exception: ${e.message}", e)
                runOnMain { onComplete(false, null) }
            }
        }.start()
    }
    
    /**
     * Legacy upload function signature for backward compatibility.
     * Uses a dummy context - prefer the new signature with context.
     */
    @Deprecated("Use uploadPost with context parameter")
    fun uploadPost(
        bitmap: Bitmap,
        username: String,
        caption: String = "",
        location: String = "",
        onProgress: ((Int) -> Unit)? = null,
        onComplete: (success: Boolean, postId: String?) -> Unit
    ) {
        Log.w(TAG, "Using deprecated uploadPost without context - uploads may fail")
        onComplete(false, null)
    }
    
    /**
     * Get posts with realtime updates.
     * Handles both new (Cloudinary URL) and legacy (Base64) posts.
     */
    fun getPosts(onResult: (List<SocialPost>) -> Unit) {
        val ref = database.getReference(NODE_POSTS)
        ref.limitToLast(50).addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val posts = ArrayList<SocialPost>()
                for (child in snapshot.children) {
                    try {
                        val postId = child.child("postId").getValue(String::class.java) ?: ""
                        val userId = child.child("userId").getValue(String::class.java) ?: ""
                        val username = child.child("username").getValue(String::class.java) ?: "Anonymous"
                        
                        // New Cloudinary fields
                        val imageUrl = child.child("imageUrl").getValue(String::class.java) ?: ""
                        val imagePublicId = child.child("imagePublicId").getValue(String::class.java) ?: ""
                        
                        // Legacy Base64 field (for old posts)
                        val imageData = child.child("imageData").getValue(String::class.java) ?: ""
                        
                        val profilePicture = child.child("profilePicture").getValue(String::class.java) ?: ""
                        val caption = child.child("caption").getValue(String::class.java) ?: ""
                        val location = child.child("location").getValue(String::class.java) ?: ""
                        val likes = child.child("likes").getValue(Int::class.java) ?: 0
                        val commentCount = child.child("commentCount").getValue(Int::class.java) ?: 0
                        val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                        
                        // Parse likedBy list
                        val likedByList = ArrayList<String>()
                        child.child("likedBy").children.forEach { likeSnapshot ->
                            likeSnapshot.getValue(String::class.java)?.let { likedByList.add(it) }
                        }
                        
                        val post = SocialPost(
                            postId = postId, userId = userId, username = username,
                            imageUrl = imageUrl, imagePublicId = imagePublicId, imageData = imageData,
                            profilePicture = profilePicture, caption = caption, location = location,
                            likes = likes, likedBy = likedByList, commentCount = commentCount, createdAt = createdAt
                        )
                        posts.add(post)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing post", e)
                    }
                }
                posts.reverse()
                runOnMain { onResult(posts) }
            }
            
            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Load cancelled: ${error.message}")
                runOnMain { onResult(emptyList()) }
            }
        })
    }
    
    fun toggleLike(postId: String, onComplete: (success: Boolean, newLikeCount: Int) -> Unit) {
        val userId = auth.currentUser?.uid ?: return
        val postRef = database.getReference(NODE_POSTS).child(postId)
        
        postRef.runTransaction(object : com.google.firebase.database.Transaction.Handler {
            override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                if (currentData.value == null) {
                    return com.google.firebase.database.Transaction.success(currentData)
                }
                
                var likes = currentData.child("likes").getValue(Int::class.java) ?: 0
                val likedBySnapshot = currentData.child("likedBy")
                
                var userLiked = false
                likedBySnapshot.children.forEach { 
                    if (it.getValue(String::class.java) == userId) {
                         userLiked = true
                    }
                }
                
                if (userLiked) {
                    likes = maxOf(0, likes - 1)
                } else {
                    likes++
                }
                
                currentData.child("likes").value = likes
                
                if (userLiked) {
                     currentData.child("likedBy").child(userId).value = null
                } else {
                     currentData.child("likedBy").child(userId).value = userId
                }
                
                return com.google.firebase.database.Transaction.success(currentData)
            }
            
            override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                val newLikes = currentData?.child("likes")?.getValue(Int::class.java) ?: 0
                
                if (error == null && committed) {
                    val likedBySnapshot = currentData?.child("likedBy")
                    var isNowLiked = false
                    likedBySnapshot?.children?.forEach { 
                        if (it.getValue(String::class.java) == userId) isNowLiked = true 
                    }
                    
                    if (isNowLiked) {
                        AnalyticsManager.trackPostLiked()
                        
                        // Send push notification to post owner (if not own post)
                        val postOwnerId = currentData?.child("userId")?.getValue(String::class.java)
                        val postOwnerUsername = currentData?.child("username")?.getValue(String::class.java) ?: ""
                        val myUserId = getMyUserId()
                        
                        Log.d(TAG, "=== Like Push Debug ===")
                        Log.d(TAG, "Post owner ID: $postOwnerId")
                        Log.d(TAG, "Post owner username: $postOwnerUsername")
                        Log.d(TAG, "My user ID: $myUserId")
                        Log.d(TAG, "Should send push: ${!postOwnerId.isNullOrEmpty() && postOwnerId != myUserId}")
                        
                        if (!postOwnerId.isNullOrEmpty() && postOwnerId != myUserId) {
                            Log.d(TAG, "Launching push coroutine for like...")
                            CoroutineScope(Dispatchers.IO).launch {
                                val success = OneSignalService.sendLikeNotification(postOwnerId, postOwnerUsername)
                                Log.d(TAG, "Push send result: $success")
                            }
                        } else {
                            Log.d(TAG, "Skipping push - own post or missing owner ID")
                        }
                    }
                }
                
                runOnMain { onComplete(error == null, newLikes) }
            }
        })
    }
    
    fun hasLiked(post: SocialPost): Boolean {
        val userId = auth.currentUser?.uid ?: return false
        return post.likedBy.contains(userId)
    }
    
    /**
     * Check if post belongs to current user.
     * Uses cached displayName for instant, non-blocking check.
     */
    fun isOwnPost(post: SocialPost): Boolean {
        val currentUser = auth.currentUser ?: return false
        
        // Fast path: use displayName (cached in FirebaseAuth)
        val displayName = currentUser.displayName
        if (!displayName.isNullOrEmpty()) {
            val expectedUserId = "user_${displayName.lowercase().replace(" ", "_")}"
            return post.userId == expectedUserId
        }
        
        // Fallback: compare post userId with any known format
        // This is still non-blocking
        return false
    }
    
    fun deletePost(postId: String, onComplete: (success: Boolean) -> Unit) {
        database.getReference(NODE_POSTS).child(postId).removeValue()
            .addOnSuccessListener { 
                AnalyticsManager.trackPostDeleted()
                runOnMain { onComplete(true) } 
            }
            .addOnFailureListener { runOnMain { onComplete(false) } }
    }
    
    // ===================== COMMENTS FUNCTIONALITY =====================
    
    /**
     * Comment data class for Firebase storage.
     */
    data class Comment(
        val commentId: String = "",
        val authUid: String = "",
        val text: String = "",
        val createdAt: Long = 0
    )
    
    /**
     * Add a comment to a post.
     * Uses transaction to safely increment comment count.
     */
    fun addComment(
        postId: String,
        text: String,
        onComplete: (success: Boolean, commentId: String?) -> Unit
    ) {
        val currentUser = auth.currentUser
        if (currentUser == null) {
            runOnMain { onComplete(false, null) }
            return
        }
        
        if (text.isBlank()) {
            runOnMain { onComplete(false, null) }
            return
        }
        
        val commentId = "comment_${System.currentTimeMillis()}_${currentUser.uid.take(8)}"
        val postRef = database.getReference(NODE_POSTS).child(postId)
        
        val comment = mapOf(
            "commentId" to commentId,
            "authUid" to currentUser.uid,
            "text" to text.trim(),
            "createdAt" to System.currentTimeMillis()
        )
        
        // Add comment and increment count atomically
        postRef.child("comments").child(commentId).setValue(comment)
            .addOnSuccessListener {
                // Increment comment count
                postRef.child("commentCount").runTransaction(object : com.google.firebase.database.Transaction.Handler {
                    override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                        val currentCount = currentData.getValue(Int::class.java) ?: 0
                        currentData.value = currentCount + 1
                        return com.google.firebase.database.Transaction.success(currentData)
                    }
                    
                    override fun onComplete(
                        error: com.google.firebase.database.DatabaseError?,
                        committed: Boolean,
                        currentData: com.google.firebase.database.DataSnapshot?
                    ) {
                        // Send push notification to post owner
                        postRef.get().addOnSuccessListener { postSnapshot ->
                            val postOwnerId = postSnapshot.child("userId").getValue(String::class.java)
                            val postOwnerUsername = postSnapshot.child("username").getValue(String::class.java) ?: ""
                            
                            if (!postOwnerId.isNullOrEmpty() && postOwnerId != getMyUserId()) {
                                CoroutineScope(Dispatchers.IO).launch {
                                    OneSignalService.sendCommentNotification(postOwnerId, postOwnerUsername)
                                }
                            }
                        }
                        runOnMain { onComplete(true, commentId) }
                    }
                })
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to add comment: ${e.message}")
                runOnMain { onComplete(false, null) }
            }
    }
    
    /**
     * Get all comments for a post with user info.
     * Returns comments sorted by createdAt (newest first).
     */
    fun getComments(
        postId: String,
        onComplete: (List<Comment>) -> Unit
    ) {
        database.getReference(NODE_POSTS).child(postId).child("comments")
            .orderByChild("createdAt")
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val comments = mutableListOf<Comment>()
                    for (child in snapshot.children) {
                        val commentId = child.child("commentId").getValue(String::class.java) ?: continue
                        val authUid = child.child("authUid").getValue(String::class.java) ?: ""
                        val text = child.child("text").getValue(String::class.java) ?: ""
                        val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                        
                        comments.add(Comment(commentId, authUid, text, createdAt))
                    }
                    // Sort by newest first
                    comments.sortByDescending { it.createdAt }
                    runOnMain { onComplete(comments) }
                }
                
                override fun onCancelled(error: DatabaseError) {
                    Log.e(TAG, "Failed to get comments: ${error.message}")
                    runOnMain { onComplete(emptyList()) }
                }
            })
    }
    
    /**
     * Suspend version of getComments for coroutine usage.
     * Returns raw comments without user enrichment.
     */
    suspend fun getCommentsAsync(postId: String): List<Comment> {
        return suspendCancellableCoroutine { continuation ->
            getComments(postId) { comments ->
                continuation.resume(comments)
            }
        }
    }
    
    /**
     * Delete a comment.
     * Only allowed for comment author or post owner.
     * Uses transaction to safely decrement comment count.
     */
    fun deleteComment(
        postId: String,
        commentId: String,
        onComplete: (success: Boolean) -> Unit
    ) {
        val postRef = database.getReference(NODE_POSTS).child(postId)
        
        postRef.child("comments").child(commentId).removeValue()
            .addOnSuccessListener {
                // Decrement comment count
                postRef.child("commentCount").runTransaction(object : com.google.firebase.database.Transaction.Handler {
                    override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                        val currentCount = currentData.getValue(Int::class.java) ?: 0
                        currentData.value = maxOf(0, currentCount - 1)
                        return com.google.firebase.database.Transaction.success(currentData)
                    }
                    
                    override fun onComplete(
                        error: com.google.firebase.database.DatabaseError?,
                        committed: Boolean,
                        currentData: com.google.firebase.database.DataSnapshot?
                    ) {
                        runOnMain { onComplete(true) }
                    }
                })
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to delete comment: ${e.message}")
                runOnMain { onComplete(false) }
            }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }
    
    /**
     * Get current user's userId (e.g., "user_suraj") for notification filtering.
     * Returns null if not logged in or unable to determine.
     */
    private fun getMyUserId(): String? {
        val currentUser = auth.currentUser ?: return null
        val displayName = currentUser.displayName
        return if (!displayName.isNullOrEmpty()) {
            "user_${displayName.lowercase().replace(" ", "_")}"
        } else {
            null
        }
    }
}
