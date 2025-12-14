package com.example.x

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

/**
 * UserPresenceManager - Tracks user online/offline status and last seen.
 * 
 * Uses human-readable schema:
 * - Path: /users/user_{username}/presence
 * - Timestamps: IST format (ISO 8601)
 */
object UserPresenceManager {
    
    private const val TAG = "UserPresenceManager"
    
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val database by lazy { FirebaseDatabase.getInstance() }
    
    private var connectedRef: com.google.firebase.database.DatabaseReference? = null
    private var connectedListener: ValueEventListener? = null
    private var isTracking = false
    private var currentUserId: String? = null
    
    /**
     * Start presence tracking - call in onCreate
     * Writes to /users/user_{username}/presence
     */
    fun startTracking(context: Context) {
        if (isTracking) return
        
        val username = CredentialsStore.getInstance(context).getUsername()
        if (username == null) {
            Log.w(TAG, "No username found, cannot track presence")
            return
        }
        
        // Human-readable user ID: user_{username}
        val userId = ISTTimestamp.generateUserId(username)
        currentUserId = userId
        
        isTracking = true
        
        // Reference to /users/user_{username}
        val userRef = database.getReference("users").child(userId)
        
        // Reference to .info/connected for reliable presence
        connectedRef = database.getReference(".info/connected")
        
        connectedListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) ?: false
                
                if (connected) {
                    // Write presence status with IST timestamps
                    val presenceData = mapOf(
                        "status" to "online",
                        "lastSeenIST" to ISTTimestamp.formatISO()
                    )
                    
                    userRef.child("presence").setValue(presenceData)
                        .addOnSuccessListener {
                            Log.d(TAG, "User online: $userId")
                        }
                        .addOnFailureListener { e ->
                            Log.e(TAG, "Failed to set online: ${e.message}")
                        }
                    
                    // Update lastSeenIST at user level
                    userRef.child("lastSeenIST").setValue(ISTTimestamp.formatISO())
                    
                    // Set up disconnect handlers
                    userRef.child("presence").child("status").onDisconnect().setValue("offline")
                    userRef.child("presence").child("lastSeenIST").onDisconnect().setValue(ISTTimestamp.formatISO())
                    userRef.child("lastSeenIST").onDisconnect().setValue(ISTTimestamp.formatISO())
                }
            }
            
            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Presence listener cancelled: ${error.message}")
            }
        }
        
        connectedRef?.addValueEventListener(connectedListener!!)
        Log.d(TAG, "Started tracking presence for $userId")
    }
    
    /**
     * Stop presence tracking - call in onDestroy
     */
    fun stopTracking() {
        if (!isTracking) return
        
        val userId = currentUserId
        
        // Remove listener first
        connectedListener?.let { listener ->
            connectedRef?.removeEventListener(listener)
        }
        connectedListener = null
        connectedRef = null
        
        // Mark as offline
        if (userId != null) {
            val userRef = database.getReference("users").child(userId)
            
            val offlineData = mapOf<String, Any>(
                "status" to "offline",
                "lastSeenIST" to ISTTimestamp.formatISO()
            )
            
            userRef.child("presence").updateChildren(offlineData)
                .addOnSuccessListener {
                    Log.d(TAG, "User offline: $userId")
                }
            
            userRef.child("lastSeenIST").setValue(ISTTimestamp.formatISO())
        }
        
        isTracking = false
        currentUserId = null
        Log.d(TAG, "Stopped tracking presence")
    }
}
