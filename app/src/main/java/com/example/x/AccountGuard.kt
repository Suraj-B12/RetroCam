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
 * AccountGuard - Centralized account state validation.
 * 
 * Authoritative Account State:
 * - Firebase Auth user exists AND
 * - /auth_state/{uid} status is "ACTIVE" AND
 * - /users/{uid} exists in Firebase RTDB AND
 * - UserEntity exists in Room
 * 
 * This is the SINGLE SOURCE OF TRUTH for account validity.
 * All entry points must validate through this guard.
 */
object AccountGuard {
    
    private const val TAG = "AccountGuard"
    
    /**
     * Account states for routing decisions.
     */
    sealed class AccountState {
        /** All conditions met - valid account */
        object Valid : AccountState()
        
        /** No Firebase Auth user - must login */
        object NoAuth : AccountState()
        
        /** Auth exists but account is suspended/banned */
        data class Blocked(val status: String) : AccountState()
        
        /** Auth exists but no RTDB user record - must complete signup */
        object IncompleteSignup : AccountState()
        
        /** Auth + RTDB exist but Room empty - sync required */
        data class SyncRequired(val userId: String) : AccountState()
        
        /** Error during validation */
        data class Error(val message: String) : AccountState()
    }
    
    /**
     * Validate account state.
     * Returns the current account state.
     */
    suspend fun validate(context: Context): AccountState = withContext(Dispatchers.IO) {
        try {
            // Step 1: Check Firebase Auth
            val auth = FirebaseAuth.getInstance()
            val authUser = auth.currentUser
            
            if (authUser == null) {
                Log.d(TAG, "No Firebase Auth user")
                return@withContext AccountState.NoAuth
            }
            
            val authUid = authUser.uid
            Log.d(TAG, "Firebase Auth user: $authUid")
            
            // Step 2: Check local preferences for stored user ID
            val prefs = context.getSharedPreferences("user_session", Context.MODE_PRIVATE)
            val storedUserId = prefs.getString("user_id", null)
            
            var rtdbUser: RtdbUserInfo? = null
            
            if (!storedUserId.isNullOrEmpty()) {
                Log.d(TAG, "Checking stored user ID: $storedUserId")
                
                // Step 2a: Check /auth_state/{uid} first
                val authState = checkAuthState(storedUserId)
                if (authState != null && authState != "ACTIVE") {
                    Log.d(TAG, "Account blocked: $authState")
                    return@withContext AccountState.Blocked(authState)
                }
                
                rtdbUser = fetchRtdbUserById(storedUserId)
                
                // Security check: ensure the stored user maps to this auth user
                if (rtdbUser != null && rtdbUser.authUid != authUid) {
                    Log.w(TAG, "Security: Stored user $storedUserId belongs to ${rtdbUser.authUid}, expected $authUid")
                    rtdbUser = null
                }
            }
            
            // Fallback: Try lookup via /user_lookups/{authUid}
            if (rtdbUser == null) {
                val lookupId = fetchUserIdFromLookup(authUid)
                if (lookupId != null) {
                    Log.d(TAG, "Found user via lookup: $lookupId")
                    
                    // Check auth_state for this user
                    val authState = checkAuthState(lookupId)
                    if (authState != null && authState != "ACTIVE") {
                        return@withContext AccountState.Blocked(authState)
                    }
                    
                    rtdbUser = fetchRtdbUserById(lookupId)
                }
            }
            
            // Final fallback: Query by authUid
            if (rtdbUser == null) {
                rtdbUser = checkRtdbUser(authUid)
                
                if (rtdbUser != null) {
                    val authState = checkAuthState(rtdbUser.userId)
                    if (authState != null && authState != "ACTIVE") {
                        return@withContext AccountState.Blocked(authState)
                    }
                }
            }
            
            // Heuristic recovery from displayName
            if (rtdbUser == null && !authUser.displayName.isNullOrEmpty()) {
                val candidateId = "user_${authUser.displayName!!.lowercase().replace(" ", "_")}"
                Log.d(TAG, "Heuristic: Checking $candidateId")
                
                val candidateUser = fetchRtdbUserById(candidateId)
                if (candidateUser != null && candidateUser.authUid == authUid) {
                    rtdbUser = candidateUser
                    
                    // Self-heal: Write lookup entry
                    try {
                        val database = FirebaseDatabase.getInstance()
                        database.getReference("user_lookups").child(authUid).child("userId").setValue(candidateId)
                    } catch (e: Exception) {
                        Log.e(TAG, "Self-heal failed: ${e.message}")
                    }
                }
            }
            
            if (rtdbUser == null) {
                Log.d(TAG, "No RTDB user for authUid: $authUid")
                return@withContext AccountState.IncompleteSignup
            }
            
            val userId = rtdbUser.userId
            Log.d(TAG, "RTDB user found: $userId")
            
            // Update local storage
            if (storedUserId != userId) {
                prefs.edit().putString("user_id", userId).apply()
            }
            
            // Sync to legacy CredentialsStore
            try {
                CredentialsStore.getInstance(context).saveUsername(rtdbUser.username)
            } catch (e: Exception) {
                Log.e(TAG, "Credentials sync failed: ${e.message}")
            }
            
            // Step 3: Check Room UserEntity
            val database = PostDatabase.getInstance(context)
            val userDao = database.userDao()
            val roomUser = userDao.getUserById(userId)
            
            if (roomUser == null) {
                Log.d(TAG, "Room user missing, sync required: $userId")
                return@withContext AccountState.SyncRequired(userId)
            }
            
            Log.d(TAG, "Account valid: $userId")
            return@withContext AccountState.Valid
            
        } catch (e: Exception) {
            Log.e(TAG, "Validation error: ${e.message}", e)
            return@withContext AccountState.Error(e.message ?: "Unknown error")
        }
    }
    
    /**
     * Check /auth_state/{uid} status.
     * Returns status string or null if not found.
     */
    private suspend fun checkAuthState(userId: String): String? {
        return suspendCancellableCoroutine { continuation ->
            val database = FirebaseDatabase.getInstance()
            database.getReference("auth_state").child(userId).child("status").get()
                .addOnSuccessListener { snapshot ->
                    continuation.resume(snapshot.getValue(String::class.java))
                }
                .addOnFailureListener {
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Check if RTDB user exists and return user data.
     */
    private suspend fun checkRtdbUser(authUid: String): RtdbUserInfo? {
        return suspendCancellableCoroutine { continuation ->
            val database = FirebaseDatabase.getInstance()
            val usersRef = database.getReference("users")
            
            usersRef.orderByChild("authUid").equalTo(authUid).limitToFirst(1)
                .get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists() && snapshot.childrenCount > 0) {
                        val child = snapshot.children.first()
                        val userId = child.key ?: ""
                        val username = child.child("username").getValue(String::class.java) ?: ""
                        val profilePicture = child.child("profilePicture").getValue(String::class.java) ?: ""
                        continuation.resume(RtdbUserInfo(userId, authUid, username, profilePicture))
                    } else {
                        continuation.resume(null)
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "RTDB query failed: ${e.message}")
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Sync Room with RTDB user data.
     */
    suspend fun syncUser(context: Context, userId: String): Boolean {
        return UserManager.syncToRoom(context, userId)
    }
    
    /**
     * Fetch user by userId from RTDB.
     */
    private suspend fun fetchRtdbUserById(userId: String): RtdbUserInfo? {
        return suspendCancellableCoroutine { continuation ->
            val database = FirebaseDatabase.getInstance()
            database.getReference("users").child(userId)
                .get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists()) {
                        val authUid = snapshot.child("authUid").getValue(String::class.java) ?: ""
                        val username = snapshot.child("username").getValue(String::class.java) ?: ""
                        val profilePicture = snapshot.child("profilePicture").getValue(String::class.java) ?: ""
                        continuation.resume(RtdbUserInfo(userId, authUid, username, profilePicture))
                    } else {
                        continuation.resume(null)
                    }
                }
                .addOnFailureListener {
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Check if account already exists.
     */
    suspend fun accountExists(context: Context): Boolean {
        return validate(context) == AccountState.Valid
    }
    
    /**
     * Data class for RTDB user info.
     */
    data class RtdbUserInfo(
        val userId: String,
        val authUid: String,
        val username: String,
        val profilePicture: String
    )

    /**
     * Fetch userId from /user_lookups/{authUid}.
     */
    private suspend fun fetchUserIdFromLookup(authUid: String): String? {
        return suspendCancellableCoroutine { continuation ->
            val database = FirebaseDatabase.getInstance()
            database.getReference("user_lookups").child(authUid)
                .get()
                .addOnSuccessListener { snapshot ->
                    if (snapshot.exists()) {
                        val userId = snapshot.child("userId").getValue(String::class.java)
                        continuation.resume(userId)
                    } else {
                        continuation.resume(null)
                    }
                }
                .addOnFailureListener {
                    continuation.resume(null)
                }
        }
    }
}
