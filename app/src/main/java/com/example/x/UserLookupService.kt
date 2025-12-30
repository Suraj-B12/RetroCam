package com.example.x

import android.util.Log
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * UserLookupService - Production-grade user resolution with advanced caching.
 * 
 * Features:
 * - O(1) lookup via /user_lookups/ path
 * - TRUE PARALLEL batch lookups using coroutineScope + async
 * - Request deduplication (in-flight tracking)
 * - Dynamic cache TTL based on load
 * - Fallback to stale cache on network errors
 * - Thread-safe singleton pattern
 */
object UserLookupService {
    
    private const val TAG = "UserLookupService"
    
    /**
     * User data returned from lookup
     */
    data class UserInfo(
        val userId: String,
        val username: String,
        val profilePicture: String,
        val authUid: String,
        val cachedAt: Long = System.currentTimeMillis()
    )
    
    // ========== CACHE LAYER ==========
    
    // In-memory cache (authUid -> UserInfo) with TTL
    private val cache = ConcurrentHashMap<String, UserInfo?>()
    
    // Stale cache for fallback (never cleared automatically)
    private val staleCache = ConcurrentHashMap<String, UserInfo>()
    
    // ========== REQUEST DEDUPLICATION ==========
    
    // In-flight requests to prevent duplicate Firebase calls
    private val inFlightRequests = ConcurrentHashMap<String, Deferred<UserInfo?>>()
    
    // Background scope for async operations
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    // ========== DYNAMIC TTL ==========
    
    private const val TTL_NORMAL_MS = 5 * 60 * 1000L      // 5 minutes normal
    private const val TTL_MEDIUM_LOAD_MS = 60 * 1000L    // 1 minute medium load
    private const val TTL_HIGH_LOAD_MS = 30 * 1000L      // 30 seconds high load
    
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
     * Look up user data by Firebase Auth UID.
     * Uses request deduplication to prevent duplicate Firebase calls.
     * 
     * @param authUid Firebase Authentication UID
     * @param forceRefresh If true, bypass cache and fetch fresh from database
     * @return UserInfo if found, null otherwise
     */
    suspend fun lookupByAuthUid(authUid: String, forceRefresh: Boolean = false): UserInfo? {
        // Skip cache if forcing refresh
        if (forceRefresh) {
            Log.d(TAG, "Force refresh for $authUid - bypassing cache")
            cache.remove(authUid)
        } else {
            // Check cache first (with dynamic TTL)
            val cached = cache[authUid]
            if (cached != null) {
                val age = System.currentTimeMillis() - cached.cachedAt
                if (age < getDynamicTtl()) {
                    Log.d(TAG, "Cache hit for $authUid (age: ${age/1000}s)")
                    return cached
                } else {
                    Log.d(TAG, "Cache expired for $authUid (age: ${age/1000}s)")
                    // Don't remove yet - keep as stale fallback
                    staleCache[authUid] = cached
                    cache.remove(authUid)
                }
            }
        }
        
        // REQUEST DEDUPLICATION: Check if request is already in flight
        val existingRequest = inFlightRequests[authUid]
        if (existingRequest != null && existingRequest.isActive) {
            Log.d(TAG, "Joining existing request for $authUid")
            return try {
                existingRequest.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Existing request failed, using stale cache: ${e.message}")
                staleCache[authUid]
            }
        }
        
        // Create new deferred request
        val deferredRequest = scope.async {
            performLookup(authUid)
        }
        inFlightRequests[authUid] = deferredRequest
        
        return try {
            val result = deferredRequest.await()
            
            // Cache the result
            if (result != null) {
                cache[authUid] = result
                staleCache[authUid] = result
            } else {
                cache[authUid] = null
            }
            
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Lookup failed for $authUid: ${e.message}")
            // Fallback to stale cache
            staleCache[authUid]?.also {
                Log.d(TAG, "Using stale cache fallback for $authUid")
            }
        } finally {
            inFlightRequests.remove(authUid)
        }
    }
    
    /**
     * PARALLEL batch lookup - fetches all users concurrently.
     * Much faster than sequential lookups for large lists.
     * 
     * @param authUids List of Firebase Auth UIDs to lookup
     * @param pageSize Maximum users to fetch (for lazy loading)
     * @param timeout Max time to wait for all lookups (ms)
     * @return Map of authUid -> UserInfo (null if not found)
     */
    suspend fun lookupBatchParallel(
        authUids: List<String>,
        pageSize: Int = Int.MAX_VALUE,
        timeout: Long = 10_000L
    ): Map<String, UserInfo?> {
        if (authUids.isEmpty()) return emptyMap()
        
        val uidsToFetch = authUids.take(pageSize)
        Log.d(TAG, "Parallel batch lookup: ${uidsToFetch.size} users (timeout: ${timeout}ms)")
        
        return withTimeoutOrNull(timeout) {
            coroutineScope {
                uidsToFetch.associateWith { authUid ->
                    async {
                        try {
                            lookupByAuthUid(authUid, forceRefresh = false)
                        } catch (e: Exception) {
                            Log.e(TAG, "Batch lookup failed for $authUid: ${e.message}")
                            // Return stale cache as fallback
                            staleCache[authUid]
                        }
                    }
                }.mapValues { (_, deferred) -> deferred.await() }
            }
        } ?: run {
            Log.w(TAG, "Batch lookup timed out, returning partial results from cache")
            // On timeout, return whatever we have in cache
            uidsToFetch.associateWith { authUid ->
                cache[authUid] ?: staleCache[authUid]
            }
        }
    }
    
    /**
     * Legacy batch lookup for backward compatibility.
     * Now uses parallel implementation internally.
     */
    suspend fun lookupBatch(authUids: List<String>): Map<String, UserInfo?> {
        return lookupBatchParallel(authUids)
    }
    
    // ========== INTERNAL IMPLEMENTATION ==========
    
    private suspend fun performLookup(authUid: String): UserInfo? {
        val database = FirebaseDatabase.getInstance()
        
        // Step 1: Try /user_lookups/{authUid} for O(1) lookup
        val userId = getUserIdFromLookup(database, authUid)
        
        // Step 2: If lookup succeeded, get user data
        if (userId != null) {
            Log.d(TAG, "Found userId via lookup: $userId")
            return getUserData(database, userId, authUid)
        }
        
        // Step 3: Fallback - query /users/ by authUid field
        Log.d(TAG, "Lookup failed/empty, trying fallback query for authUid: $authUid")
        val fallbackInfo = getUserByAuthUidFallback(database, authUid)
        if (fallbackInfo != null) {
            Log.d(TAG, "Fallback SUCCESS: ${fallbackInfo.username}")
        } else {
            Log.w(TAG, "User not found via lookup or fallback: $authUid")
        }
        
        return fallbackInfo
    }
    
    /**
     * Fallback: Query /users/ by authUid field when /user_lookups/ entry is missing.
     */
    private suspend fun getUserByAuthUidFallback(database: FirebaseDatabase, authUid: String): UserInfo? {
        return suspendCancellableCoroutine { continuation ->
            database.getReference("users")
                .orderByChild("authUid")
                .equalTo(authUid)
                .limitToFirst(1)
                .get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists() && snapshot.childrenCount > 0) {
                        val userNode = snapshot.children.first()
                        val userId = userNode.key ?: ""
                        val username = userNode.child("username").getValue(String::class.java) ?: ""
                        // Prefer profilePictureUrl (Cloudinary), fallback to profilePicture (legacy)
                        val profilePicture = userNode.child("profilePictureUrl").getValue(String::class.java)?.takeIf { it.isNotEmpty() }
                            ?: userNode.child("profilePicture").getValue(String::class.java) ?: ""
                        
                        continuation.resume(UserInfo(userId, username, profilePicture, authUid))
                    } else {
                        continuation.resume(null)
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Fallback query failed: ${e.message}")
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Step 1: Lookup /user_lookups/{authUid} to get userId
     */
    private suspend fun getUserIdFromLookup(database: FirebaseDatabase, authUid: String): String? {
        return suspendCancellableCoroutine { continuation ->
            database.getReference("user_lookups").child(authUid).child("userId").get()
                .addOnSuccessListener { snapshot ->
                    val userId = snapshot.getValue(String::class.java)
                    continuation.resume(userId)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to get user_lookups: ${e.message}")
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Step 2: Fetch user data from /users/{userId}
     */
    private suspend fun getUserData(database: FirebaseDatabase, userId: String, authUid: String): UserInfo? {
        return suspendCancellableCoroutine { continuation ->
            database.getReference("users").child(userId).get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists()) {
                        val username = snapshot.child("username").getValue(String::class.java) ?: ""
                        // Prefer profilePictureUrl (Cloudinary), fallback to profilePicture (legacy)
                        val profilePicture = snapshot.child("profilePictureUrl").getValue(String::class.java)?.takeIf { it.isNotEmpty() }
                            ?: snapshot.child("profilePicture").getValue(String::class.java) ?: ""
                        
                        continuation.resume(UserInfo(userId, username, profilePicture, authUid))
                    } else {
                        Log.w(TAG, "User node not found: $userId")
                        continuation.resume(null)
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to get user data: ${e.message}")
                    continuation.resume(null)
                }
        }
    }
    
    // ========== CACHE MANAGEMENT ==========
    
    /**
     * Clear primary cache (useful for pull-to-refresh).
     * Stale cache is preserved for fallbacks.
     */
    fun clearCache() {
        cache.clear()
        inFlightRequests.clear()
        Log.d(TAG, "Primary cache cleared (stale cache preserved for fallbacks)")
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
     * Get cached user synchronously (no network call).
     * Returns null if user is not in cache.
     */
    fun getCachedUser(authUid: String): UserInfo? {
        return cache[authUid] ?: staleCache[authUid]
    }
    
    /**
     * Get cache statistics for debugging.
     */
    fun getCacheStats(): Map<String, Int> = mapOf(
        "primaryCache" to cache.size,
        "staleCache" to staleCache.size,
        "inFlightRequests" to inFlightRequests.size
    )
}