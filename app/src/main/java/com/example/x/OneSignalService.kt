package com.example.x

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * OneSignalService - Client-side push notification sender.
 * 
 * Sends push notifications directly from the app to OneSignal API.
 * Used when UserA likes/comments on UserB's post to notify UserB.
 * 
 * Note: This is a free alternative to Firebase Functions.
 * The REST API key is stored in BuildConfig (from secrets.properties).
 */
object OneSignalService {
    
    private const val TAG = "OneSignalService"
    private const val ONESIGNAL_API_URL = "https://onesignal.com/api/v1/notifications"
    
    // Mystery messages for likes (matching NotificationHelper style)
    private val LIKE_MESSAGES = listOf(
        "Someone appreciated your moment.",
        "Your post caught someone's eye.",
        "A new like awaits you.",
        "Your moment resonated with someone.",
        "Check your post. You might smile."
    )
    
    // Mystery messages for comments
    private val COMMENT_MESSAGES = listOf(
        "Someone left a thought on your moment.",
        "New comment on your post.",
        "A new voice on your photo.",
        "Your post sparked a conversation.",
        "Someone had something to say."
    )
    
    /**
     * Send push notification when someone likes a post.
     * 
     * @param postOwnerId The userId of the post owner (e.g., "user_suraj")
     * @param postOwnerUsername Display name for the notification title
     */
    suspend fun sendLikeNotification(
        postOwnerId: String,
        postOwnerUsername: String
    ): Boolean = withContext(Dispatchers.IO) {
        val message = LIKE_MESSAGES.random()
        sendNotification(
            targetUserId = postOwnerId,
            title = postOwnerUsername.ifEmpty { "RetroCam" },
            message = message,
            data = mapOf("type" to "like")
        )
    }
    
    /**
     * Send push notification when someone comments on a post.
     * 
     * @param postOwnerId The userId of the post owner
     * @param postOwnerUsername Display name for the notification title
     */
    suspend fun sendCommentNotification(
        postOwnerId: String,
        postOwnerUsername: String
    ): Boolean = withContext(Dispatchers.IO) {
        val message = COMMENT_MESSAGES.random()
        sendNotification(
            targetUserId = postOwnerId,
            title = postOwnerUsername.ifEmpty { "RetroCam" },
            message = message,
            data = mapOf("type" to "comment")
        )
    }
    
    /**
     * Send broadcast notification when a new post is uploaded.
     * Uses player IDs from Firebase for immediate, reliable delivery.
     * 
     * @return BroadcastResult with success status and recipient count
     */
    suspend fun sendNewPostNotification(
        senderUsername: String,
        senderUserId: String
    ): BroadcastResult = withContext(Dispatchers.IO) {
        val message = "$senderUsername uploaded a new moment"
        
        Log.d(TAG, "=== Starting Broadcast ===")
        Log.d(TAG, "Sender: $senderUsername ($senderUserId)")
        
        // Fetch sender's profile picture URL
        val profilePicUrl = getSenderProfilePicture(senderUserId)
        Log.d(TAG, "Sender profile pic: $profilePicUrl")
        
        // Fetch all active player IDs from Firebase (excluding sender)
        val playerIds = getAllActivePlayerIds(excludeUserId = senderUserId)
        
        if (playerIds.isEmpty()) {
            Log.w(TAG, "No active players found in Firebase")
            return@withContext BroadcastResult(false, 0, "No active players")
        }
        
        Log.d(TAG, "Broadcasting to ${playerIds.size} player(s): ${playerIds.take(3).joinToString(", ")}${if (playerIds.size > 3) "..." else ""}")
        
        // Send to specific player IDs (not segments!)
        val result = sendNotificationWithResult(
            title = "New Moment",
            message = message,
            includePlayerIds = playerIds,
            largeIcon = profilePicUrl,
            data = mapOf(
                "type" to "new_post",
                "senderId" to senderUserId
            )
        )
        
        if (result.success && result.recipientCount > 0) {
            Log.d(TAG, "✅ Broadcast SUCCESS: ${result.recipientCount} recipients")
        } else {
            Log.e(TAG, "❌ Broadcast FAILED: ${result.error}")
        }
        
        return@withContext result
    }
    
    /**
     * Fetch all active OneSignal player IDs from Firebase users node.
     * Excludes the sender to prevent self-notification.
     */
    private suspend fun getAllActivePlayerIds(excludeUserId: String?): List<String> {
        return suspendCancellableCoroutine { continuation ->
            val ref = com.google.firebase.database.FirebaseDatabase.getInstance()
                .getReference("users")
            
            Log.d(TAG, "Fetching player IDs from /users node...")
            
            ref.get().addOnSuccessListener { snapshot ->
                val playerIds = mutableListOf<String>()
                val now = System.currentTimeMillis()
                val thirtyDaysAgo = now - (30L * 24 * 60 * 60 * 1000)
                
                var totalUsers = 0
                var validPlayers = 0
                
                for (child in snapshot.children) {
                    totalUsers++
                    val currentUserId = child.key
                    val playerId = child.child("onesignalPlayerId").getValue(String::class.java)
                    val lastSeen = child.child("lastSeen").getValue(Long::class.java) ?: 0L
                    
                    // Filter: exclude sender, require player ID, check activity
                    if (currentUserId != excludeUserId && 
                        playerId != null && 
                        playerId.isNotEmpty() &&
                        lastSeen > thirtyDaysAgo) {
                        playerIds.add(playerId)
                        validPlayers++
                    }
                }
                
                Log.d(TAG, "Scanned $totalUsers users, found $validPlayers valid player IDs")
                Log.d(TAG, "Player IDs: ${playerIds.joinToString(", ")}")
                continuation.resume(playerIds)
                
            }.addOnFailureListener { e ->
                Log.e(TAG, "Failed to fetch users: ${e.message}")
                continuation.resume(emptyList())
            }
        }
    }
    
    /**
     * Fetch sender's profile picture URL from Firebase
     */
    private suspend fun getSenderProfilePicture(userId: String): String? {
        return suspendCancellableCoroutine { continuation ->
            com.google.firebase.database.FirebaseDatabase.getInstance()
                .getReference("users")
                .child(userId)
                .child("profilePictureUrl")
                .get()
                .addOnSuccessListener { snapshot ->
                    val url = snapshot.getValue(String::class.java)
                    continuation.resume(url)
                }
                .addOnFailureListener {
                    continuation.resume(null)
                }
        }
    }
    
    /**
     * Result of a broadcast notification containing recipient count
     */
    data class BroadcastResult(
        val success: Boolean,
        val recipientCount: Int,
        val error: String? = null
    )

    
    /**
     * Send notification and return detailed result with recipient count.
     * Parses JSON response from OneSignal API.
     */
    private fun sendNotificationWithResult(
        title: String,
        message: String,
        targetUserId: String? = null,
        targetSegments: List<String>? = null,
        includePlayerIds: List<String>? = null,
        largeIcon: String? = null,
        data: Map<String, String> = emptyMap()
    ): BroadcastResult {
        val appId = BuildConfig.ONESIGNAL_APP_ID
        val restKey = BuildConfig.ONESIGNAL_REST_KEY
        
        if (appId.isEmpty() || restKey.isEmpty()) {
            return BroadcastResult(false, 0, "Credentials not configured")
        }
        
        try {
            val url = URL(ONESIGNAL_API_URL)
            val connection = url.openConnection() as HttpURLConnection
            
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Basic $restKey")
            connection.doOutput = true
            
            // Build request body
            val payload = JSONObject().apply {
                put("app_id", appId)
                put("headings", JSONObject().put("en", title))
                put("contents", JSONObject().put("en", message))
                
                // Add profile picture as large icon
                if (!largeIcon.isNullOrEmpty()) {
                    put("large_icon", largeIcon)
                }
                
                // Targeting priority: Player IDs > External User IDs > Segments
                when {
                    !includePlayerIds.isNullOrEmpty() -> {
                        put("include_player_ids", JSONArray(includePlayerIds))
                    }
                    targetUserId != null -> {
                        put("include_external_user_ids", JSONArray().put(targetUserId))
                    }
                    !targetSegments.isNullOrEmpty() -> {
                        put("included_segments", JSONArray(targetSegments))
                    }
                }
                
                // Custom data
                if (data.isNotEmpty()) {
                    put("data", JSONObject().apply {
                        data.forEach { (key, value) -> put(key, value) }
                    })
                }
            }
            
            Log.d(TAG, "Sending: ${payload.toString(2)}")
            
            // Send request
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            
            val responseCode = connection.responseCode
            Log.d(TAG, "Response Code: $responseCode")
            
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val response = connection.inputStream.bufferedReader().readText()
                Log.d(TAG, "Response: $response")
                
                // Parse response JSON
                val json = JSONObject(response)
                val recipients = json.optInt("recipients", 0)
                val errors = json.optJSONArray("errors")
                
                if (errors != null && errors.length() > 0) {
                    val errorList = (0 until errors.length()).map { errors.getString(it) }
                    val errorMsg = errorList.joinToString(", ")
                    Log.w(TAG, "API returned errors: $errorMsg (recipients: $recipients)")
                    return BroadcastResult(false, recipients, errorMsg)
                }
                
                Log.d(TAG, "Success: $recipients recipients")
                return BroadcastResult(true, recipients)
            } else {
                val errorStream = connection.errorStream?.bufferedReader()?.readText() ?: "Unknown error"
                Log.e(TAG, "HTTP $responseCode: $errorStream")
                return BroadcastResult(false, 0, "HTTP $responseCode: $errorStream")
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "Exception: ${e.message}", e)
            return BroadcastResult(false, 0, e.message)
        }
    }

    /**
     * Core method to send notification via OneSignal REST API.
     * Supports targeting by User ID OR Segments.
     */
    private fun sendNotification(
        title: String,
        message: String,
        targetUserId: String? = null,
        targetSegments: List<String>? = null,
        excludedUserIds: List<String>? = null,
        data: Map<String, String> = emptyMap()
    ): Boolean {
        val appId = BuildConfig.ONESIGNAL_APP_ID
        val restKey = BuildConfig.ONESIGNAL_REST_KEY
        
        // Debug logging enabled
        Log.d(TAG, "=== OneSignal Broadcast Debug ===")
        Log.d(TAG, "Target User: $targetUserId")
        Log.d(TAG, "Target Segments: $targetSegments")
        Log.d(TAG, "Excluded Users: $excludedUserIds")
        
        if (appId.isEmpty() || restKey.isEmpty()) {
            Log.e(TAG, "OneSignal credentials not configured")
            return false
        }
        
        try {
            val url = URL(ONESIGNAL_API_URL)
            val connection = url.openConnection() as HttpURLConnection
            
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Basic $restKey")
            connection.doOutput = true
            
            // Build request body
            val payload = JSONObject().apply {
                put("app_id", appId)
                put("headings", JSONObject().put("en", title))
                put("contents", JSONObject().put("en", message))
                
                // Targeting logic
                if (targetUserId != null) {
                    put("include_external_user_ids", JSONArray().put(targetUserId))
                } else if (!targetSegments.isNullOrEmpty()) {
                    put("included_segments", JSONArray(targetSegments))
                }
                
                // Exclusions (only valid with segments)
                if (!excludedUserIds.isNullOrEmpty()) {
                    put("exclude_external_user_ids", JSONArray(excludedUserIds))
                }
                
                // Add custom data
                if (data.isNotEmpty()) {
                    put("data", JSONObject().apply {
                        data.forEach { (key, value) -> put(key, value) }
                    })
                }
            }
            
            Log.d(TAG, "Sending payload: ${payload.toString(2)}")
            
            // Send request
            connection.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            
            val responseCode = connection.responseCode
            Log.d(TAG, "Response Code: $responseCode")
            
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val response = connection.inputStream.bufferedReader().readText()
                Log.d(TAG, "Success Response: $response")
                return true
            } else {
                val errorStream = connection.errorStream?.bufferedReader()?.readText() ?: "Unknown error"
                Log.e(TAG, "OneSignal error ($responseCode): $errorStream")
                return false
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send push: ${e.message}", e)
            return false
        }
    }
}
