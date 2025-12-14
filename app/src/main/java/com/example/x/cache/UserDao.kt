package com.example.x.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for user profile caching.
 * 
 * Used for:
 * - Caching user profiles for join queries
 * - Providing profile data for post rendering
 */
@Dao
interface UserDao {
    
    // ========== REACTIVE QUERIES ==========
    
    /**
     * Get all users as Flow for reactive updates.
     */
    @Query("SELECT * FROM users")
    fun getAllUsersFlow(): Flow<List<UserEntity>>
    
    /**
     * Get single user as Flow.
     */
    @Query("SELECT * FROM users WHERE userId = :userId LIMIT 1")
    fun getUserFlow(userId: String): Flow<UserEntity?>
    
    // ========== ONE-TIME QUERIES ==========
    
    /**
     * Get user by ID.
     */
    @Query("SELECT * FROM users WHERE userId = :userId LIMIT 1")
    suspend fun getUserById(userId: String): UserEntity?
    
    /**
     * Get user by username.
     */
    @Query("SELECT * FROM users WHERE username = :username LIMIT 1")
    suspend fun getUserByUsername(username: String): UserEntity?
    
    /**
     * Check if user exists.
     */
    @Query("SELECT EXISTS(SELECT 1 FROM users WHERE userId = :userId LIMIT 1)")
    suspend fun userExists(userId: String): Boolean
    
    /**
     * Get all user IDs.
     */
    @Query("SELECT userId FROM users")
    suspend fun getAllUserIds(): List<String>
    
    // ========== WRITE OPERATIONS ==========
    
    /**
     * Insert or replace user.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: UserEntity)
    
    /**
     * Insert multiple users.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsers(users: List<UserEntity>)
    
    /**
     * Update profile picture.
     */
    @Query("UPDATE users SET profilePicture = :profilePicture, version = version + 1 WHERE userId = :userId")
    suspend fun updateProfilePicture(userId: String, profilePicture: String)
    
    /**
     * Update last seen.
     */
    @Query("UPDATE users SET lastSeenIST = :lastSeenIST WHERE userId = :userId")
    suspend fun updateLastSeen(userId: String, lastSeenIST: String)
    
    // ========== DELETE OPERATIONS ==========
    
    /**
     * Delete user.
     */
    @Query("DELETE FROM users WHERE userId = :userId")
    suspend fun deleteUser(userId: String)
    
    /**
     * Clear all users (for logout).
     */
    @Query("DELETE FROM users")
    suspend fun clearAll()
}
