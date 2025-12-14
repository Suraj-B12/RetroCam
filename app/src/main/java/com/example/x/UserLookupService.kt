package com.example.x

import android.util.Log
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * UserLookupService - Robust user resolution from Firebase Auth UID to user data.
 * 
 * Uses the /user_lookups/{authUid} path for O(1) lookup to get userId,
 * then fetches user data from /users/{userId}.
 * 
 * Features:
 * - O(1) lookup via /user_lookups/ path
 * - In-memory cache to avoid repeated lookups
 * - Thread-safe singleton pattern
 * - Graceful fallback for missing users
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
    
    // In-memory cache (authUid -> UserInfo) with TTL
    private val cache = mutableMapOf<String, UserInfo?>()
    private const val CACHE_TTL_MS = 15 * 60 * 1000L  // 15 minutes
    
    /**
     * Look up user data by Firebase Auth UID.
     * Uses /user_lookups/{authUid} -> userId -> /users/{userId}
     * Cache expires after 15 minutes to pick up PFP changes.
     * 
     * @param authUid Firebase Authentication UID
     * @return UserInfo if found, null otherwise
     */
    suspend fun lookupByAuthUid(authUid: String): UserInfo? {
        // Check cache first (with TTL)
        val cached = cache[authUid]
        if (cached != null) {
            val age = System.currentTimeMillis() - cached.cachedAt
            if (age < CACHE_TTL_MS) {
                Log.d(TAG, "Cache hit for $authUid (age: ${age/1000}s)")
                return cached
            } else {
                Log.d(TAG, "Cache expired for $authUid (age: ${age/1000}s)")
                cache.remove(authUid)
            }
        }
        
        val database = FirebaseDatabase.getInstance()
        
        // Step 1: Get userId from /user_lookups/{authUid}
        val userId = getUserIdFromLookup(database, authUid)
        
        if (userId == null) {
            Log.w(TAG, "No lookup entry for authUid: $authUid")
            cache[authUid] = null
            return null
        }
        
        Log.d(TAG, "Found userId via lookup: $userId")
        
        // Step 2: Get user data from /users/{userId}
        val userInfo = getUserData(database, userId, authUid)
        
        cache[authUid] = userInfo
        return userInfo
    }
    
    /**
     * Step 1: Lookup /user_lookups/{authUid} to get userId
     */
    private suspend fun getUserIdFromLookup(database: FirebaseDatabase, authUid: String): String? {
        return suspendCancellableCoroutine { continuation ->
            database.getReference("user_lookups").child(authUid).child("userId").get()
                .addOnSuccessListener { snapshot ->
                    val userId = snapshot.getValue(String::class.java)
                    Log.d(TAG, "user_lookups/$authUid/userId = $userId")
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
                        val profilePicture = snapshot.child("profilePicture").getValue(String::class.java) ?: ""
                        
                        Log.d(TAG, "Found user: $username with pfp: ${profilePicture.take(50)}...")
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
    
    /**
     * Batch lookup multiple users by their Auth UIDs.
     * Returns map of authUid -> UserInfo (null if not found).
     */
    suspend fun lookupBatch(authUids: List<String>): Map<String, UserInfo?> {
        val results = mutableMapOf<String, UserInfo?>()
        
        for (authUid in authUids) {
            results[authUid] = lookupByAuthUid(authUid)
        }
        
        return results
    }
    
    /**
     * Clear the cache (useful for testing or force-refresh).
     */
    fun clearCache() {
        cache.clear()
        Log.d(TAG, "Cache cleared")
    }
    
    /**
     * Get cache size for debugging.
     */
    fun cacheSize(): Int = cache.size
}