package com.example.x.cache

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room entity for caching user profiles locally.
 * 
 * Production-grade design matching Firebase /users/{uid} schema:
 * - userId is human-readable: user_{username}
 * - Expanded fields for stats, presence
 * - Version for conflict resolution
 * - All timestamps in IST format
 */
@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey
    val userId: String,           // user_{username}
    val username: String,
    val usernameLower: String = "",
    val email: String = "",
    val authMethod: String = "",  // google, phone, email
    val profilePicture: String = "",
    val pfpVersion: Int = 0,      // Increments when PFP changes
    val cachedPfpPath: String = "", // Local file path for cached PFP
    val createdAtIST: String = "",
    val lastSeenIST: String = "",
    val version: Long = 1L,
    
    // Presence
    val presenceStatus: String = "offline", // online, offline
    
    // Stats (cached from Firebase)
    val totalPosts: Int = 0,
    val totalLikes: Int = 0,
    val totalLikesGiven: Int = 0
) {
    companion object {
        /**
         * Validate userId format (must be user_{username})
         */
        fun isValidUserId(userId: String): Boolean {
            return userId.startsWith("user_") && userId.length > 5
        }
        
        /**
         * Create minimal entity from basic info
         */
        fun fromBasic(
            userId: String,
            username: String,
            profilePicture: String
        ): UserEntity {
            return UserEntity(
                userId = userId,
                username = username,
                usernameLower = username.lowercase(),
                profilePicture = profilePicture
            )
        }
    }
}
