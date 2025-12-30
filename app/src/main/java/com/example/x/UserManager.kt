package com.example.x

import android.content.Context
import android.util.Log
import com.example.x.cache.PostDatabase
import com.example.x.cache.UserEntity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * UserManager - Manages user profile operations.
 * 
 * Handles:
 * - Reading/writing to /users/{uid}
 * - Updating stats (totalPosts, totalLikes, etc.)
 * - Syncing with Room cache
 */
object UserManager {
    
    private const val TAG = "UserManager"
    private val database by lazy { FirebaseDatabase.getInstance() }
    
    /**
     * Create new user in Firebase.
     * Writes to /users/{uid}, /usernames/{username}, /auth_state/{uid}
     */
    suspend fun createUser(
        userId: String,
        username: String,
        email: String,
        authMethod: String,
        profilePicture: String = ""
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val usernameLower = username.lowercase()
            val now = ISTTimestamp.now()
            val nowFormatted = ISTTimestamp.format(now)
            
            // 1. Write to /auth_state/{uid}
            val authStateData = mapOf(
                "status" to "ACTIVE",
                "createdAtIST" to nowFormatted,
                "lastUpdatedIST" to nowFormatted
            )
            database.getReference("auth_state").child(userId).setValue(authStateData).await()
            
            // 2. Write to /usernames/{username}
            val usernameData = mapOf(
                "uid" to userId,
                "createdAtIST" to nowFormatted,
                "pending" to false
            )
            database.getReference("usernames").child(usernameLower).setValue(usernameData).await()
            
            // 3. Write to /users/{uid}
            val userData = mapOf(
                "uid" to userId,
                "username" to username,
                "usernameLower" to usernameLower,
                "email" to email,
                "phone" to "",
                "authMethod" to authMethod,
                "profilePicture" to profilePicture,
                "createdAtIST" to nowFormatted,
                "lastSeenIST" to nowFormatted,
                "version" to 1,
                "presence" to mapOf(
                    "status" to "online",
                    "lastSeenIST" to nowFormatted
                ),
                "stats" to mapOf(
                    "totalPosts" to 0,
                    "totalLikes" to 0,
                    "totalLikesGiven" to 0,
                    "appOpens" to 1,
                    "lastPostAtIST" to "",
                    "lastLikeAtIST" to ""
                )
            )
            database.getReference("users").child(userId).setValue(userData).await()
            
            Log.d(TAG, "User created: $userId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create user: ${e.message}", e)
            false
        }
    }
    
    /**
     * Update user stats in Firebase.
     */
    suspend fun incrementStat(userId: String, stat: String, delta: Int = 1) {
        try {
            val ref = database.getReference("users").child(userId).child("stats").child(stat)
            ref.get().addOnSuccessListener { snapshot ->
                val current = snapshot.getValue(Int::class.java) ?: 0
                ref.setValue(current + delta)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to increment stat: ${e.message}")
        }
    }
    
    /**
     * Update presence status.
     */
    suspend fun updatePresence(userId: String, status: String) {
        try {
            val now = ISTTimestamp.format(ISTTimestamp.now())
            val presenceData = mapOf(
                "status" to status,
                "lastSeenIST" to now
            )
            database.getReference("users").child(userId).child("presence").setValue(presenceData)
            database.getReference("users").child(userId).child("lastSeenIST").setValue(now)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update presence: ${e.message}")
        }
    }
    
    /**
     * Increment app opens counter.
     */
    suspend fun trackAppOpen(userId: String) {
        incrementStat(userId, "appOpens")
    }
    
    /**
     * Sync user from Firebase to Room.
     */
    suspend fun syncToRoom(context: Context, userId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val snapshot = database.getReference("users").child(userId).get().await()
            if (!snapshot.exists()) return@withContext false
            
            val username = snapshot.child("username").getValue(String::class.java) ?: ""
            val usernameLower = snapshot.child("usernameLower").getValue(String::class.java) ?: username.lowercase()
            val email = snapshot.child("email").getValue(String::class.java) ?: ""
            val authMethod = snapshot.child("authMethod").getValue(String::class.java) ?: ""
            val profilePicture = snapshot.child("profilePictureUrl").getValue(String::class.java)?.takeIf { it.isNotEmpty() }
                ?: snapshot.child("profilePicture").getValue(String::class.java) ?: ""
            val createdAtIST = snapshot.child("createdAtIST").getValue(String::class.java) ?: ""
            val lastSeenIST = snapshot.child("lastSeenIST").getValue(String::class.java) ?: ""
            val version = snapshot.child("version").getValue(Long::class.java) ?: 1L
            
            val presenceStatus = snapshot.child("presence").child("status").getValue(String::class.java) ?: "offline"
            val totalPosts = snapshot.child("stats").child("totalPosts").getValue(Int::class.java) ?: 0
            val totalLikes = snapshot.child("stats").child("totalLikes").getValue(Int::class.java) ?: 0
            val totalLikesGiven = snapshot.child("stats").child("totalLikesGiven").getValue(Int::class.java) ?: 0
            
            val userEntity = UserEntity(
                userId = userId,
                username = username,
                usernameLower = usernameLower,
                email = email,
                authMethod = authMethod,
                profilePicture = profilePicture,
                createdAtIST = createdAtIST,
                lastSeenIST = lastSeenIST,
                version = version,
                presenceStatus = presenceStatus,
                totalPosts = totalPosts,
                totalLikes = totalLikes,
                totalLikesGiven = totalLikesGiven
            )
            
            val db = PostDatabase.getInstance(context)
            SyncCoordinator.withCacheWrite("syncUser:$userId") {
                db.userDao().insertUser(userEntity)
            }
            
            Log.d(TAG, "User synced to Room: $userId")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Sync failed: ${e.message}", e)
            false
        }
    }
    
    /**
     * Check if username is available.
     */
    suspend fun isUsernameAvailable(username: String): Boolean = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val usernameLower = username.lowercase()
            database.getReference("usernames").child(usernameLower).get()
                .addOnSuccessListener { snapshot ->
                    continuation.resume(!snapshot.exists())
                }
                .addOnFailureListener {
                    continuation.resume(false)
                }
        }
    }
    
    // Extension to make Firebase awaitable
    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T {
        return suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { result ->
                continuation.resume(result)
            }
            addOnFailureListener { e ->
                continuation.cancel(e)
            }
        }
    }
}
