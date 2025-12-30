package com.example.x

import android.content.Context
import android.util.Log
import com.example.x.cache.PostDatabase
import com.example.x.cache.PostEntity
import com.example.x.cache.PostStatsUpdate
import com.example.x.cache.PostWithUser
import com.example.x.cache.UserEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * PostRepository - Production-grade cache coordinator.
 * 
 * Architecture:
 * - Room as single source of truth (normalized)
 * - Users and posts in separate tables
 * - SyncCoordinator for mutex-protected writes
 * - Optimistic updates with rollback
 */
class PostRepository private constructor(context: Context) {
    
    companion object {
        private const val TAG = "PostRepository"
        
        @Volatile
        private var INSTANCE: PostRepository? = null
        
        fun getInstance(context: Context): PostRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PostRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
        
        fun clearInstance() {
            INSTANCE = null
        }
    }
    
    private val context = context.applicationContext
    private val database = PostDatabase.getInstance(context)
    private val postDao = database.postDao()
    private val userDao = database.userDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    /**
     * Flow of all posts with user data (SINGLE SOURCE OF TRUTH).
     */
    val postsWithUser: Flow<List<SocialManager.SocialPost>> = postDao.getAllPostsWithUserFlow()
        .map { list -> list.map { it.toSocialPost() } }
    
    /**
     * Legacy posts flow (for backward compatibility).
     */
    val posts: Flow<List<SocialManager.SocialPost>> = postsWithUser
    
    /**
     * Get current snapshot of all posts (for one-time access without Flow).
     */
    suspend fun getPostsSnapshot(): List<SocialManager.SocialPost> {
        return postDao.getAllPostsWithUser().map { it.toSocialPost() }
    }
    
    // ========== SYNC OPERATIONS ==========
    
    /**
     * Trigger background sync with Firebase.
     * @param force Skip debounce (for pull-to-refresh)
     * @param onComplete Called when sync finishes (success or failure)
     */
    fun syncPosts(force: Boolean = false, onComplete: (() -> Unit)? = null) {
        scope.launch {
            try {
                val (executed, _) = SyncCoordinator.withNetworkSync("syncPosts", force) {
                    performDeltaSync()
                }
                if (!executed) {
                    Log.d(TAG, "Sync skipped (debounced)")
                }
            } finally {
                onComplete?.invoke()
            }
        }
    }
    
    /**
     * Perform incremental sync with smart image caching.
     * - NEW posts: Download full data + cache image
     * - EXISTING posts: Fetch stats only (likes, likedBy)
     * - Order: LIFO (newest first)
     */
    private suspend fun performDeltaSync() {
        Log.d(TAG, "Starting incremental sync with image caching")
        
        // Get local metadata
        val localMetadata = postDao.getFullMetadata()
        val localMap = localMetadata.associateBy { it.postId }
        
        // Fetch remote posts (LIFO order)
        val remotePosts = fetchRemotePosts()
        val remoteMap = remotePosts.associateBy { it.postId }
        
        Log.d(TAG, "Sync: local=${localMetadata.size}, remote=${remotePosts.size}")
        
        // Determine changes
        val localIds = localMap.keys
        val remoteIds = remoteMap.keys
        
        // NEW posts - download full data + cache image
        val toInsert = remotePosts
            .filter { it.postId !in localIds }
            .map { remote ->
                // For Cloudinary posts, use URL; for legacy posts, cache Base64 to disk
                val cachedPath = if (remote.imageUrl.isEmpty() && remote.imageData.isNotEmpty()) {
                    ImageCacheManager.saveImageToCache(context, remote.postId, remote.imageData) ?: ""
                } else ""
                
                // Create entity with Cloudinary URL or cached path
                PostEntity.fromSocialPost(remote, version = 0L).copy(
                    cachedImagePath = cachedPath,
                    imageData = ""  // Don't store base64 in Room
                )
            }
        
        // EXISTING posts - stats-only update (NO image re-download)
        val toUpdate = remotePosts.mapNotNull { remote ->
            val local = localMap[remote.postId] ?: return@mapNotNull null
            
            val remoteLikedByJson = PostEntity.serializeLikedBy(remote.likedBy)
            val remoteLikedByHash = PostEntity.computeHash(remoteLikedByJson)
            
            val likesChanged = local.likes != remote.likes
            val likedByChanged = local.likedByHash != remoteLikedByHash
            val commentCountChanged = local.commentCount != remote.commentCount
            
            if (likesChanged || likedByChanged || commentCountChanged) {
                PostStatsUpdate(remote.postId, remote.likes, remoteLikedByJson, remoteLikedByHash, remote.commentCount, local.version)
            } else {
                null
            }
        }
        
        // Posts to delete - cleanup cached images
        val toDelete = localIds.filter { it !in remoteIds }
        toDelete.forEach { postId ->
            ImageCacheManager.deleteImageFromCache(context, postId)
        }
        
        Log.d(TAG, "Delta: insert=${toInsert.size}, update=${toUpdate.size}, delete=${toDelete.size}")
        
        // Apply changes atomically
        if (toInsert.isNotEmpty() || toUpdate.isNotEmpty() || toDelete.isNotEmpty()) {
            SyncCoordinator.withCacheWrite("atomicDeltaSync") {
                postDao.atomicDeltaSync(toInsert, toUpdate, toDelete)
            }
        }
        
        // Sync users referenced in posts
        syncUsersFromPosts(remotePosts)
    }
    
    /**
     * Sync users referenced in posts.
     * ALWAYS upserts all users to keep profile pictures fresh.
     */
    private suspend fun syncUsersFromPosts(posts: List<SocialManager.SocialPost>) {
        if (posts.isEmpty()) return
        
        // Create user entities from ALL posts (upsert = insert or update)
        val usersToUpsert = posts
            .distinctBy { it.userId }
            .filter { it.userId.isNotEmpty() }
            .map { post ->
                UserEntity(
                    userId = post.userId,
                    username = post.username,
                    profilePicture = post.profilePicture,
                    version = 1L,
                    lastSeenIST = ""
                )
            }
        
        if (usersToUpsert.isEmpty()) return
        
        Log.d(TAG, "Upserting ${usersToUpsert.size} users (fresh profile pictures)")
        
        SyncCoordinator.withCacheWrite("syncUsers") {
            // REPLACE on conflict = always update with fresh data
            userDao.insertUsers(usersToUpsert)
        }
    }
    
    /**
     * Fetch posts from Firebase.
     */
    private suspend fun fetchRemotePosts(): List<SocialManager.SocialPost> {
        return suspendCancellableCoroutine { continuation ->
            val ref = com.google.firebase.database.FirebaseDatabase.getInstance()
                .getReference("social_posts")
            
            ref.limitToLast(50).get()
                .addOnSuccessListener { snapshot ->
                    val posts = ArrayList<SocialManager.SocialPost>()
                    for (child in snapshot.children) {
                        try {
                            val postId = child.child("postId").getValue(String::class.java) ?: ""
                            val userId = child.child("userId").getValue(String::class.java) ?: ""
                            val username = child.child("username").getValue(String::class.java) ?: "Anonymous"
                            
                            // Cloudinary fields (v2 posts)
                            val imageUrl = child.child("imageUrl").getValue(String::class.java) ?: ""
                            val imagePublicId = child.child("imagePublicId").getValue(String::class.java) ?: ""
                            
                            // Legacy Base64 field (v1 posts)
                            val imageData = child.child("imageData").getValue(String::class.java) ?: ""
                            
                            // Prefer profilePictureUrl (Cloudinary) embedded in post, fallback to profilePicture (legacy)
                            val profilePicture = child.child("profilePictureUrl").getValue(String::class.java)?.takeIf { it.isNotEmpty() }
                                ?: child.child("profilePicture").getValue(String::class.java) ?: ""
                            val caption = child.child("caption").getValue(String::class.java) ?: ""
                            val location = child.child("location").getValue(String::class.java) ?: ""
                            val likes = child.child("likes").getValue(Int::class.java) ?: 0
                            
                            // Parse createdAtIST (ISO string) to Long timestamp
                            val createdAtIST = child.child("createdAtIST").getValue(String::class.java) ?: ""
                            val createdAt = try {
                                if (createdAtIST.isNotEmpty()) {
                                    ISTTimestamp.parseISO(createdAtIST)
                                } else {
                                    child.child("createdAt").getValue(Long::class.java) ?: System.currentTimeMillis()
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to parse createdAtIST: $createdAtIST")
                                System.currentTimeMillis()
                            }
                            
                            val likedByList = ArrayList<String>()
                            child.child("likedBy").children.forEach { likeSnapshot ->
                                // Firebase may store as {userId: true} OR as [userId1, userId2]
                                // Try key first (map style), then value (list style)
                                val key = likeSnapshot.key
                                val value = likeSnapshot.getValue(String::class.java)
                                
                                if (value != null && value.startsWith("user_")) {
                                    // List style: value is the userId
                                    likedByList.add(value)
                                } else if (key != null && key.startsWith("user_")) {
                                    // Map style: key is the userId
                                    likedByList.add(key)
                                } else if (key != null) {
                                    // Fallback: use key regardless
                                    likedByList.add(key)
                                }
                            }
                            
                            // Get comment count - either from field or count children
                            val commentCount = child.child("commentCount").getValue(Int::class.java)
                                ?: child.child("comments").childrenCount.toInt()
                            
                            posts.add(SocialManager.SocialPost(
                                postId = postId,
                                userId = userId,
                                username = username,
                                imageUrl = imageUrl,
                                imagePublicId = imagePublicId,
                                imageData = imageData,
                                profilePicture = profilePicture,
                                caption = caption,
                                location = location,
                                likes = likes,
                                likedBy = likedByList,
                                commentCount = commentCount,
                                createdAt = createdAt
                            ))
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing post", e)
                        }
                    }
                    posts.sortByDescending { it.createdAt }
                    continuation.resume(posts)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to fetch posts: ${e.message}")
                    continuation.resume(emptyList())
                }
        }
    }
    
    // ========== OPTIMISTIC UPDATES ==========
    
    /**
     * Toggle like with optimistic update.
     */
    fun toggleLike(postId: String, onComplete: (success: Boolean, newLikeCount: Int) -> Unit) {
        val userId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: run {
            onComplete(false, 0)
            return
        }
        
        scope.launch {
            try {
                val originalPost = postDao.getPostById(postId) ?: run {
                    Log.e(TAG, "Post not found: $postId")
                    withContext(Dispatchers.Main) { onComplete(false, 0) }
                    return@launch
                }
                
                val originalLikes = originalPost.likes
                val originalLikedByJson = originalPost.likedByJson
                
                val currentLikedBy = PostEntity.parseLikedByJson(originalPost.likedByJson)
                val wasLiked = currentLikedBy.contains(userId)
                
                val newLikes: Int
                val newLikedBy: List<String>
                
                if (wasLiked) {
                    newLikes = maxOf(0, originalLikes - 1)
                    newLikedBy = currentLikedBy.filter { it != userId }
                } else {
                    newLikes = originalLikes + 1
                    newLikedBy = currentLikedBy + userId
                }
                
                val newLikedByJson = PostEntity.serializeLikedBy(newLikedBy)
                val newLikedByHash = PostEntity.computeHash(newLikedByJson)
                val newVersion = originalPost.version + 1
                
                // Optimistic update (use updateLikeStats to preserve fresh commentCount in DB)
                SyncCoordinator.withCacheWrite("toggleLike:$postId") {
                    postDao.updateLikeStats(postId, newLikes, newLikedByJson, newLikedByHash, newVersion, ISTTimestamp.now())
                }
                Log.d(TAG, "Optimistic update: $postId -> $newLikes likes")
                
                // Firebase sync
                SocialManager.toggleLike(postId) { success, serverLikeCount ->
                    if (success) {
                        if (serverLikeCount != newLikes) {
                            scope.launch {
                                SyncCoordinator.withCacheWrite("reconcile:$postId") {
                                    postDao.updateLikeStats(postId, serverLikeCount, newLikedByJson, newLikedByHash, newVersion, ISTTimestamp.now())
                                }
                            }
                        }
                        onComplete(true, serverLikeCount)
                    } else {
                        // Rollback
                        scope.launch {
                            SyncCoordinator.withCacheWrite("rollback:$postId") {
                                val originalHash = PostEntity.computeHash(originalLikedByJson)
                                postDao.updateLikeStats(postId, originalLikes, originalLikedByJson, originalHash, originalPost.version, ISTTimestamp.now())
                            }
                            Log.d(TAG, "Rollback: $postId")
                        }
                        onComplete(false, originalLikes)
                    }
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "toggleLike failed: ${e.message}", e)
                withContext(Dispatchers.Main) { onComplete(false, 0) }
            }
        }
    }
    
    /**
     * Delete post with optimistic update.
     */
    fun deletePost(postId: String, onComplete: (success: Boolean) -> Unit) {
        scope.launch {
            try {
                val originalPost = postDao.getPostById(postId)
                
                SyncCoordinator.withCacheWrite("deletePost:$postId") {
                    postDao.deletePost(postId)
                }
                Log.d(TAG, "Optimistic delete: $postId")
                
                SocialManager.deletePost(postId) { success ->
                    if (!success && originalPost != null) {
                        scope.launch {
                            SyncCoordinator.withCacheWrite("rollbackDelete:$postId") {
                                postDao.insertPost(originalPost)
                            }
                            Log.d(TAG, "Rollback delete: $postId")
                        }
                    } else if (success) {
                        // Clean up Cloudinary storage
                        CloudinaryService.deletePostImage(postId)
                    }
                    onComplete(success)
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "deletePost failed: ${e.message}", e)
                onComplete(false)
            }
        }
    }
    
    // ========== PROFILE UPDATES ==========
    
    /**
     * Update profile picture for a user.
     * Now uses UserDao (normalized schema).
     */
    suspend fun updateUserProfilePicture(userId: String, newProfilePicture: String) {
        SyncCoordinator.withCacheWrite("updateProfilePic:$userId") {
            // Update user table (primary)
            userDao.updateProfilePicture(userId, newProfilePicture)
        }
        Log.d(TAG, "Updated profile picture for user $userId")
    }
    
    // ========== QUERIES ==========
    
    /**
     * Get posts for a specific user.
     */
    suspend fun getPostsForUser(userId: String): List<SocialManager.SocialPost> {
        if (!postDao.hasCache()) {
            SyncCoordinator.withNetworkSync("initialSync", force = true) {
                performDeltaSync()
            }
        }
        
        val user = userDao.getUserById(userId)
        val posts = postDao.getPostsByUserId(userId)
        return posts.map { it.toSocialPost(user?.profilePicture ?: "") }
    }
    
    /**
     * Get cached posts.
     */
    suspend fun getCachedPosts(): List<SocialManager.SocialPost> {
        val postsWithUser = postDao.getAllPostsWithUser()
        return postsWithUser.map { it.toSocialPost() }
    }
    
    /**
     * Check cache status.
     */
    suspend fun hasCache(): Boolean = postDao.hasCache()
    
    /**
     * Clear all cached data.
     */
    suspend fun clearCache() {
        SyncCoordinator.withCacheWrite("clearCache") {
            postDao.clearAll()
            userDao.clearAll()
        }
        PostDatabase.clearInstance()
        clearInstance()
        Log.d(TAG, "Cache cleared")
    }
    
    /**
     * Clear only the user cache (for refreshing profile pictures).
     * This forces fresh user data to be fetched from Firebase on next sync.
     */
    suspend fun clearUserCache() {
        SyncCoordinator.withCacheWrite("clearUserCache") {
            userDao.clearAll()
        }
        Log.d(TAG, "User cache cleared")
    }
}
