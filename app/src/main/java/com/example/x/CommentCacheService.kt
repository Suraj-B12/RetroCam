package com.example.x

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * CommentCacheService - Production-grade comment caching with parallel loading.
 * 
 * Features:
 * - In-memory cache with dynamic TTL
 * - Stale cache fallback on network errors
 * - Request deduplication (in-flight tracking)
 * - Parallel user enrichment via UserLookupService
 * - Batch prefetching for scroll optimization
 * - Cache invalidation on add/delete
 */
object CommentCacheService {
    
    private const val TAG = "CommentCacheService"
    
    // ========== DATA CLASSES ==========
    
    /**
     * Enriched comment with user info already resolved.
     * Ready for direct display in UI.
     */
    data class EnrichedComment(
        val commentId: String,
        val authUid: String,
        val userId: String,
        val username: String,
        val profilePicture: String,
        val text: String,
        val createdAt: Long
    )
    
    /**
     * Cached comments with timestamp for TTL.
     */
    data class CachedComments(
        val comments: List<EnrichedComment>,
        val cachedAt: Long = System.currentTimeMillis()
    )
    
    // ========== CACHE LAYER ==========
    
    // Primary cache (postId → CachedComments)
    private val cache = ConcurrentHashMap<String, CachedComments>()
    
    // Stale cache for fallback (never cleared automatically)
    private val staleCache = ConcurrentHashMap<String, CachedComments>()
    
    // ========== REQUEST DEDUPLICATION ==========
    
    // In-flight requests to prevent duplicate Firebase calls
    private val inFlightRequests = ConcurrentHashMap<String, Deferred<List<EnrichedComment>>>()
    
    // Background scope for async operations
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    // ========== DYNAMIC TTL ==========
    
    private const val TTL_NORMAL_MS = 2 * 60 * 1000L      // 2 minutes normal
    private const val TTL_MEDIUM_LOAD_MS = 60 * 1000L     // 1 minute medium load
    private const val TTL_HIGH_LOAD_MS = 30 * 1000L       // 30 seconds high load
    
    private fun getDynamicTtl(): Long {
        val pendingCount = inFlightRequests.size
        return when {
            pendingCount > 10 -> TTL_HIGH_LOAD_MS
            pendingCount > 5 -> TTL_MEDIUM_LOAD_MS
            else -> TTL_NORMAL_MS
        }
    }
    
    // ========== PUBLIC API ==========
    
    /**
     * Get enriched comments for a post with cache-first strategy.
     * 
     * @param postId The post to get comments for
     * @param forceRefresh If true, bypass cache and fetch fresh from database
     * @return List of enriched comments with user info resolved
     */
    suspend fun getCommentsEnriched(postId: String, forceRefresh: Boolean = false): List<EnrichedComment> {
        // Skip cache if forcing refresh
        if (forceRefresh) {
            Log.d(TAG, "Force refresh for $postId - bypassing cache")
            cache.remove(postId)
        } else {
            // Check cache first (with dynamic TTL)
            val cached = cache[postId]
            if (cached != null) {
                val age = System.currentTimeMillis() - cached.cachedAt
                if (age < getDynamicTtl()) {
                    Log.d(TAG, "Cache hit for $postId (age: ${age/1000}s, ${cached.comments.size} comments)")
                    return cached.comments
                } else {
                    Log.d(TAG, "Cache expired for $postId (age: ${age/1000}s)")
                    // Keep as stale fallback
                    staleCache[postId] = cached
                    cache.remove(postId)
                }
            }
        }
        
        // REQUEST DEDUPLICATION: Check if request is already in flight
        val existingRequest = inFlightRequests[postId]
        if (existingRequest != null && existingRequest.isActive) {
            Log.d(TAG, "Joining existing request for $postId")
            return try {
                existingRequest.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Existing request failed, using stale cache: ${e.message}")
                staleCache[postId]?.comments ?: emptyList()
            }
        }
        
        // Create new deferred request
        val deferredRequest = scope.async {
            performFetchAndEnrich(postId)
        }
        inFlightRequests[postId] = deferredRequest
        
        return try {
            val result = deferredRequest.await()
            
            // Cache the result
            val cachedComments = CachedComments(result)
            cache[postId] = cachedComments
            staleCache[postId] = cachedComments
            
            Log.d(TAG, "Fetched and cached ${result.size} comments for $postId")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Fetch failed for $postId: ${e.message}")
            // Fallback to stale cache
            staleCache[postId]?.comments?.also {
                Log.d(TAG, "Using stale cache fallback for $postId (${it.size} comments)")
            } ?: emptyList()
        } finally {
            inFlightRequests.remove(postId)
        }
    }
    
    /**
     * Get cached comments synchronously without network call.
     * Returns null if not in cache.
     */
    fun getCachedComments(postId: String): List<EnrichedComment>? {
        return cache[postId]?.comments ?: staleCache[postId]?.comments
    }
    
    /**
     * Check if user has commented on a post (from cache).
     * Returns false if not in cache or user hasn't commented.
     */
    fun hasUserCommented(postId: String, authUid: String?): Boolean {
        if (authUid == null) return false
        val comments = cache[postId]?.comments ?: staleCache[postId]?.comments ?: return false
        return comments.any { it.authUid == authUid }
    }
    
    /**
     * Prefetch comments for multiple posts in parallel.
     * Non-blocking, returns immediately.
     */
    suspend fun prefetchComments(postIds: List<String>) {
        if (postIds.isEmpty()) return
        
        // Filter out already cached posts
        val uncachedIds = postIds.filter { postId ->
            val cached = cache[postId]
            cached == null || (System.currentTimeMillis() - cached.cachedAt) > getDynamicTtl()
        }
        
        if (uncachedIds.isEmpty()) {
            Log.d(TAG, "Prefetch: All ${postIds.size} posts already cached")
            return
        }
        
        Log.d(TAG, "Prefetching comments for ${uncachedIds.size} posts")
        
        // Fetch in parallel with timeout
        withTimeoutOrNull(5_000L) {
            coroutineScope {
                uncachedIds.forEach { postId ->
                    async {
                        try {
                            getCommentsEnriched(postId, forceRefresh = false)
                        } catch (e: Exception) {
                            Log.w(TAG, "Prefetch failed for $postId: ${e.message}")
                        }
                    }
                }
            }
        }
    }
    
    // ========== CACHE INVALIDATION ==========
    
    /**
     * Add a comment to the cache (optimistic update).
     */
    fun addCommentToCache(postId: String, comment: EnrichedComment) {
        val cached = cache[postId]
        if (cached != null) {
            val updatedComments = listOf(comment) + cached.comments
            val updated = CachedComments(updatedComments)
            cache[postId] = updated
            staleCache[postId] = updated
            Log.d(TAG, "Added comment to cache for $postId (now ${updatedComments.size} comments)")
        }
    }
    
    /**
     * Remove a comment from the cache (optimistic update).
     */
    fun removeCommentFromCache(postId: String, commentId: String) {
        val cached = cache[postId]
        if (cached != null) {
            val updatedComments = cached.comments.filter { it.commentId != commentId }
            val updated = CachedComments(updatedComments)
            cache[postId] = updated
            staleCache[postId] = updated
            Log.d(TAG, "Removed comment from cache for $postId (now ${updatedComments.size} comments)")
        }
    }
    
    /**
     * Invalidate cache for a specific post.
     */
    fun invalidatePost(postId: String) {
        cache.remove(postId)
        Log.d(TAG, "Invalidated cache for $postId")
    }
    
    /**
     * Clear primary cache (useful for pull-to-refresh).
     * Stale cache is preserved for fallbacks.
     */
    fun clearCache() {
        cache.clear()
        inFlightRequests.clear()
        Log.d(TAG, "Primary cache cleared (stale cache preserved)")
    }
    
    /**
     * Clear ALL caches including stale fallback cache.
     */
    fun clearAllCaches() {
        cache.clear()
        staleCache.clear()
        inFlightRequests.clear()
        Log.d(TAG, "All caches cleared")
    }
    
    /**
     * Get cache statistics for debugging.
     */
    fun getCacheStats(): Map<String, Int> = mapOf(
        "primaryCache" to cache.size,
        "staleCache" to staleCache.size,
        "inFlightRequests" to inFlightRequests.size
    )
    
    // ========== INTERNAL IMPLEMENTATION ==========
    
    /**
     * Fetch comments from Firebase and enrich with user data in parallel.
     */
    private suspend fun performFetchAndEnrich(postId: String): List<EnrichedComment> {
        // Step 1: Fetch raw comments from Firebase
        val rawComments = fetchRawComments(postId)
        if (rawComments.isEmpty()) {
            return emptyList()
        }
        
        // Step 2: Get unique auth UIDs
        val authUids = rawComments.map { it.authUid }.distinct()
        
        // Step 3: Parallel user lookup
        val userMap = UserLookupService.lookupBatchParallel(
            authUids = authUids,
            timeout = 8_000L
        )
        
        // Step 4: Enrich comments with user data
        return rawComments.map { comment ->
            val userInfo = userMap[comment.authUid]
            EnrichedComment(
                commentId = comment.commentId,
                authUid = comment.authUid,
                userId = userInfo?.userId ?: "",
                username = userInfo?.username ?: "User",
                profilePicture = userInfo?.profilePicture ?: "",
                text = comment.text,
                createdAt = comment.createdAt
            )
        }
    }
    
    /**
     * Raw comment from Firebase (before user enrichment).
     */
    private data class RawComment(
        val commentId: String,
        val authUid: String,
        val text: String,
        val createdAt: Long
    )
    
    /**
     * Fetch raw comments from Firebase.
     */
    private suspend fun fetchRawComments(postId: String): List<RawComment> {
        return suspendCancellableCoroutine { continuation ->
            val database = FirebaseDatabase.getInstance()
            database.getReference("social_posts").child(postId).child("comments")
                .orderByChild("createdAt")
                .addListenerForSingleValueEvent(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val comments = mutableListOf<RawComment>()
                        for (child in snapshot.children) {
                            val commentId = child.child("commentId").getValue(String::class.java) ?: continue
                            val authUid = child.child("authUid").getValue(String::class.java) ?: ""
                            val text = child.child("text").getValue(String::class.java) ?: ""
                            val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                            
                            comments.add(RawComment(commentId, authUid, text, createdAt))
                        }
                        // Sort by newest first
                        comments.sortByDescending { it.createdAt }
                        continuation.resume(comments)
                    }
                    
                    override fun onCancelled(error: DatabaseError) {
                        Log.e(TAG, "Failed to fetch comments: ${error.message}")
                        continuation.resume(emptyList())
                    }
                })
        }
    }
}
