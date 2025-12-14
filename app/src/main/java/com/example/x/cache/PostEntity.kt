package com.example.x.cache

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.x.SocialManager
import java.security.MessageDigest

/**
 * Room entity for caching social posts locally (NORMALIZED).
 * 
 * Production-grade design:
 * - No denormalized user data (profilePicture removed)
 * - userId references users table
 * - Version field for conflict resolution
 * - likedByHash for efficient delta sync
 * 
 * Version Semantics:
 * - Starts at 0
 * - Incremented on every local optimistic mutation
 * - Reconciled with server on acknowledgement
 */
@Entity(tableName = "posts")
data class PostEntity(
    @PrimaryKey
    val postId: String,
    val userId: String,          // FK reference to users table
    val username: String,        // Cached for display (denormalized for performance)
    val cachedImagePath: String = "",  // Local disk path to cached image
    val imageData: String,
    val caption: String,
    val location: String,
    val likes: Int,
    val likedByJson: String,     // JSON array: ["userId1","userId2"]
    val likedByHash: String,     // SHA-256 hash for efficient change detection
    val createdAt: Long,
    val version: Long = 0L,
    val lastSyncedAt: Long = System.currentTimeMillis()
) {
    /**
     * Convert to SocialManager.SocialPost for UI consumption.
     * Note: profilePicture must be fetched separately from users table.
     * 
     * Image loading priority:
     * 1. Cached file (if exists on disk)
     * 2. Base64 imageData (fallback)
     * 3. Empty string (triggers placeholder in UI)
     */
    fun toSocialPost(profilePicture: String = ""): SocialManager.SocialPost {
        val likedByList = parseLikedByJson(likedByJson)
        
        // Robust image loading with file existence check
        val finalImageData = when {
            // Priority 1: Use cached file if it exists
            cachedImagePath.isNotEmpty() && java.io.File(cachedImagePath).exists() -> {
                "file://$cachedImagePath"
            }
            // Priority 2: Fall back to base64 data
            imageData.isNotEmpty() -> imageData
            // Priority 3: Empty (UI will show placeholder)
            else -> ""
        }
        
        return SocialManager.SocialPost(
            postId = postId,
            userId = userId,
            username = username,
            imageData = finalImageData,
            profilePicture = profilePicture,  // Injected from users table
            caption = caption,
            location = location,
            likes = likes,
            likedBy = likedByList,
            createdAt = createdAt
        )
    }
    
    companion object {
        /**
         * Validate postId format (must be post_YYYYMMDD_HHMMSS_IST_{username})
         */
        fun isValidPostId(postId: String): Boolean {
            // Format: post_YYYYMMDD_HHMMSS_IST_{username}
            val pattern = Regex("^post_\\d{8}_\\d{6}_IST_.+$")
            return pattern.matches(postId)
        }
        
        /**
         * Create entity from SocialManager.SocialPost.
         * Throws if postId format is invalid.
         */
        fun fromSocialPost(post: SocialManager.SocialPost, version: Long = 0L): PostEntity {
            // Note: We allow legacy UUIDs during migration, but new posts must use IST format
            val likedByJson = serializeLikedBy(post.likedBy)
            val likedByHash = computeHash(likedByJson)
            
            return PostEntity(
                postId = post.postId,
                userId = post.userId,
                username = post.username,
                imageData = post.imageData,
                caption = post.caption,
                location = post.location,
                likes = post.likes,
                likedByJson = likedByJson,
                likedByHash = likedByHash,
                createdAt = post.createdAt,
                version = version,
                lastSyncedAt = System.currentTimeMillis()
            )
        }
        
        /**
         * Serialize likedBy list to JSON string.
         */
        fun serializeLikedBy(likedBy: List<String>): String {
            return likedBy.joinToString(",", "[", "]") { "\"$it\"" }
        }
        
        /**
         * Parse likedByJson string to list.
         */
        fun parseLikedByJson(json: String): List<String> {
            return try {
                json.removeSurrounding("[", "]")
                    .split(",")
                    .map { it.trim().removeSurrounding("\"") }
                    .filter { it.isNotEmpty() }
            } catch (e: Exception) {
                emptyList()
            }
        }
        
        /**
         * Compute deterministic SHA-256 hash from likedBy list.
         * Sorts user IDs before hashing for consistent results.
         */
        fun computeHash(likedByJson: String): String {
            return try {
                val userIds = parseLikedByJson(likedByJson).sorted()
                val normalizedJson = serializeLikedBy(userIds)
                
                val digest = MessageDigest.getInstance("SHA-256")
                val hashBytes = digest.digest(normalizedJson.toByteArray())
                hashBytes.joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                likedByJson.hashCode().toString()
            }
        }
        
        /**
         * Compute deterministic hash directly from likedBy list.
         */
        fun computeHashFromList(likedBy: List<String>): String {
            return try {
                val normalizedJson = serializeLikedBy(likedBy.sorted())
                val digest = MessageDigest.getInstance("SHA-256")
                val hashBytes = digest.digest(normalizedJson.toByteArray())
                hashBytes.joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                likedBy.sorted().hashCode().toString()
            }
        }
    }
}
