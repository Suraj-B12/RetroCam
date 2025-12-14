package com.example.x

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * SocialManager (RTDB Version)
 * 
 * Uses Firebase Realtime Database instead of Firestore.
 * Stores images as Base64 strings directly in the JSON tree.
 */
object SocialManager {
    
    private const val TAG = "SocialManager"
    private const val NODE_POSTS = "social_posts"
    private const val UPLOAD_TIMEOUT_MS = 45000L // 45s timeout for RTDB
    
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
    
    // Cache for profile pictures
    private val profilePictureCache = mutableMapOf<String, String>()
    
    /**
     * Load user's profile picture from Firebase and cache it
     */
    fun loadUserProfilePicture(userId: String, onLoaded: ((String?) -> Unit)? = null) {
        // Return from cache if available
        profilePictureCache[userId]?.let {
            onLoaded?.invoke(it)
            return
        }
        
        database.getReference("users").child(userId).child("profilePicture")
            .get()
            .addOnSuccessListener { snapshot ->
                val profilePic = snapshot.getValue(String::class.java) ?: ""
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
            // Try to guess User ID first (user_username) to load CORRECT profile
            // We can't access Context here easily for prefs, but we can try Heuristic guess
            // If that fails, the caller (Dashboard) forces a refresh anyway
            val username = user.displayName
            val userId = if (!username.isNullOrEmpty()) {
                ISTTimestamp.generateUserId(username)
            } else {
                user.uid // Fallback (less likely to be correct query path if using user_ prefix)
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
    
    data class SocialPost(
        val postId: String = "",
        val userId: String = "",
        val username: String = "",
        val imageData: String = "",
        val profilePicture: String = "",
        val caption: String = "",  // Note from polaroid
        val location: String = "", // City, Country
        val likes: Int = 0,
        val likedBy: List<String> = emptyList(),
        val createdAt: Long = 0
    )
    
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
     * Upload post to Realtime Database
     */
    fun uploadPost(
        bitmap: Bitmap,
        username: String,
        caption: String = "",  // Note from polaroid
        location: String = "", // City, Country from EXIF
        onProgress: ((Int) -> Unit)? = null,
        onComplete: (success: Boolean, postId: String?) -> Unit
    ) {
        val user = auth.currentUser
        if (user == null) {
            runOnMain { onComplete(false, null) }
            return
        }
        
    Thread {
            try {
                runOnMain { onProgress?.invoke(10) }
                
                // Robust username resolution via Firebase lookup
                var finalUsername = username
                val authUid = user.uid
                
                // Step 1: Try passed username
                if (finalUsername.isEmpty()) {
                    // Step 2: Try FirebaseAuth displayName
                    finalUsername = auth.currentUser?.displayName ?: ""
                }
                
                // Step 3: Query /user_lookups/{authUid} to get userId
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
                
                // Step 4: Query /users/ by authUid as last resort
                if (finalUsername.isEmpty()) {
                    try {
                        val usersSnapshot = com.google.android.gms.tasks.Tasks.await(
                            database.getReference("users").orderByChild("authUid").equalTo(authUid).limitToFirst(1).get(),
                            10, java.util.concurrent.TimeUnit.SECONDS
                        )
                        if (usersSnapshot.exists() && usersSnapshot.childrenCount > 0) {
                            val userNode = usersSnapshot.children.first()
                            finalUsername = userNode.child("username").getValue(String::class.java) ?: ""
                            Log.d(TAG, "Username resolved from /users/ query: $finalUsername")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "/users/ query failed: ${e.message}")
                    }
                }
                
                if (finalUsername.isEmpty()) {
                    finalUsername = "anonymous"
                    Log.e(TAG, "CRITICAL: Could not resolve username for authUid=$authUid")
                }
                
                Log.d(TAG, "Uploading post for username: $finalUsername")
                
                val timestamp = ISTTimestamp.now()
                // Human-readable post ID: post_YYYYMMDD_HHMMSS_IST_{username}
                val postId = ISTTimestamp.generatePostId(finalUsername, timestamp)
                
                runOnMain { onProgress?.invoke(30) }
                
                // Compress (Target 700KB)
                val base64Data = compressImageToBase64(bitmap, 700)
                if (base64Data.isEmpty()) {
                    runOnMain { onComplete(false, null) }
                    return@Thread
                }
                
                runOnMain { onProgress?.invoke(60) }
                
                // Get human-readable user ID
                val userId = ISTTimestamp.generateUserId(finalUsername)
                
                // Normalized post schema (no embedded profilePicture)
                val post = mapOf(
                    "postId" to postId,
                    "userId" to userId,
                    "username" to finalUsername,  // CRITICAL: Must include username for display
                    "imageData" to "data:image/jpeg;base64,$base64Data",
                    "caption" to caption,
                    "location" to location,
                    "likes" to 0,
                    "createdAtIST" to ISTTimestamp.formatISO(timestamp),
                    "updatedAtIST" to ISTTimestamp.formatISO(timestamp),
                    "version" to 1
                )
                
                runOnMain { onProgress?.invoke(80) }
                
                val ref = database.getReference(NODE_POSTS).child(postId)
                ref.setValue(post)
                    .addOnSuccessListener {
                        runOnMain {
                            AnalyticsManager.trackPostUploaded() // Track upload
                            onProgress?.invoke(100)
                            onComplete(true, postId)
                        }
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "Upload failed: ${e.message}")
                        runOnMain { onComplete(false, null) }
                    }
                    
            } catch (e: Exception) {
                Log.e(TAG, "Exception: ${e.message}", e)
                runOnMain { onComplete(false, null) }
            }
        }.start()
    }
    
    /**
     * Get posts (Realtime updates)
     */
    fun getPosts(onResult: (List<SocialPost>) -> Unit) {
        val ref = database.getReference(NODE_POSTS)
        ref.limitToLast(50).addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val posts = ArrayList<SocialPost>()
                for (child in snapshot.children) {
                    try {
                        // Manual parsing for safety
                        val postId = child.child("postId").getValue(String::class.java) ?: ""
                        val userId = child.child("userId").getValue(String::class.java) ?: ""
                        val username = child.child("username").getValue(String::class.java) ?: "Anonymous"
                        val imageData = child.child("imageData").getValue(String::class.java) ?: ""
                        val profilePicture = child.child("profilePicture").getValue(String::class.java) ?: ""
                        val caption = child.child("caption").getValue(String::class.java) ?: ""
                        val location = child.child("location").getValue(String::class.java) ?: ""
                        val likes = child.child("likes").getValue(Int::class.java) ?: 0
                        val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                        
                        // Parse likedBy list
                        val likedByList = ArrayList<String>()
                        child.child("likedBy").children.forEach { likeSnapshot ->
                            likeSnapshot.getValue(String::class.java)?.let { likedByList.add(it) }
                        }
                        
                        val post = SocialPost(postId, userId, username, imageData, profilePicture, caption, location, likes, likedByList, createdAt)
                        posts.add(post)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error parsing post", e)
                    }
                }
                // RTDB returns oldest first, so reverse to show newest first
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
        
        // We'll track if we added a like to log it after transaction commits
        // But since doTransaction runs multiple times, we can't rely on local vars easily for the final result *inside* it.
        // We can infer it from the result in onComplete, or just rely on 'committed'.
        
        postRef.runTransaction(object : com.google.firebase.database.Transaction.Handler {
            override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                // Don't convert to POJO as it might fail due to structure mismatch of 'likedBy'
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
                    // Note: Analytics tracking moved to onComplete to avoid multiple counts on retries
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
                    // Check if user is now in the likedBy list to determine if it was a LIKE or UNLIKE action
                    // But 'currentData' here is the FINAL state.
                    val likedBySnapshot = currentData?.child("likedBy")
                    var isNowLiked = false
                    likedBySnapshot?.children?.forEach { 
                        if (it.getValue(String::class.java) == userId) isNowLiked = true 
                    }
                    
                    if (isNowLiked) {
                        AnalyticsManager.trackPostLiked()
                    }
                }
                
                runOnMain { onComplete(error == null, newLikes) }
            }
        })
    }
    
    // Easier Helper for Like toggle without full transaction complexity if needed
    // (But transaction is better for concurrency)
    
    fun hasLiked(post: SocialPost): Boolean {
        val userId = auth.currentUser?.uid ?: return false
        return post.likedBy.contains(userId)
    }
    
    fun isOwnPost(post: SocialPost): Boolean {
        val authUid = auth.currentUser?.uid ?: return false
        
        // The post.userId is in format "user_{username}"
        // We need to resolve authUid -> userId via /user_lookups/
        try {
            val lookupSnapshot = com.google.android.gms.tasks.Tasks.await(
                database.getReference("user_lookups").child(authUid).get(),
                5, java.util.concurrent.TimeUnit.SECONDS
            )
            if (lookupSnapshot.exists()) {
                val resolvedUserId = lookupSnapshot.child("userId").getValue(String::class.java)
                return post.userId == resolvedUserId
            }
        } catch (e: Exception) {
            Log.w(TAG, "isOwnPost lookup failed: ${e.message}")
        }
        
        // Fallback: compare username from displayName
        val displayName = auth.currentUser?.displayName
        if (displayName != null) {
            val expectedUserId = "user_${displayName.lowercase().replace(" ", "_")}"
            return post.userId == expectedUserId
        }
        
        return false
    }
    
    fun deletePost(postId: String, onComplete: (success: Boolean) -> Unit) {
        val userId = auth.currentUser?.uid ?: return
        database.getReference(NODE_POSTS).child(postId).removeValue()
            .addOnSuccessListener { 
                AnalyticsManager.trackPostDeleted() // Track delete
                runOnMain { onComplete(true) } 
            }
            .addOnFailureListener { runOnMain { onComplete(false) } }
    }

    private fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }
    
    private fun compressImageToBase64(original: Bitmap, targetSizeKB: Int): String {
        var workingBitmap: Bitmap? = null
        var resizedBitmap: Bitmap? = null
        
        return try {
            val outputStream = ByteArrayOutputStream()
            var quality = 100
            val maxDimension = 800 
            
            // Scale down if needed
            if (original.width > maxDimension || original.height > maxDimension) {
                val s = maxDimension.toFloat() / maxOf(original.width, original.height)
                workingBitmap = Bitmap.createScaledBitmap(original, (original.width * s).toInt(), (original.height * s).toInt(), true)
            } else {
                workingBitmap = original
            }
            
            do {
                outputStream.reset()
                workingBitmap?.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)
                if (outputStream.size() / 1024 <= targetSizeKB) break
                quality -= 10
                if (quality < 50 && workingBitmap != null) {
                     val w = (workingBitmap!!.width * 0.8f).toInt()
                     val h = (workingBitmap!!.height * 0.8f).toInt()
                     if (w > 100 && h > 100) {
                         resizedBitmap = Bitmap.createScaledBitmap(workingBitmap!!, w, h, true)
                         // Recycle old working bitmap if it's not the original
                         if (workingBitmap != original) {
                             workingBitmap?.recycle()
                         }
                         workingBitmap = resizedBitmap
                         resizedBitmap = null
                         quality = 80 
                     } else break
                }
            } while (quality > 10)
            
            val result = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
            
            // Cleanup: recycle working bitmap if it's not the original
            if (workingBitmap != original) {
                workingBitmap?.recycle()
            }
            
            result
        } catch (e: Exception) {
            Log.e(TAG, "Compression error: ${e.message}")
            // Cleanup on error
            if (workingBitmap != original) {
                workingBitmap?.recycle()
            }
            resizedBitmap?.recycle()
            ""
        }
    }
}
