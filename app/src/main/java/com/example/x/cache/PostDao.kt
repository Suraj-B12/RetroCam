package com.example.x.cache

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for post caching operations.
 * 
 * Production-grade design:
 * - Delta sync with comprehensive metadata comparison
 * - Atomic transactions for consistency
 * - Join queries for normalized user data
 */
@Dao
interface PostDao {
    
    // ========== REACTIVE QUERIES (UI) ==========
    
    /**
     * Get all posts as Flow (sorted by createdAt DESC).
     */
    @Query("SELECT * FROM posts ORDER BY createdAt DESC")
    fun getAllPostsFlow(): Flow<List<PostEntity>>
    
    /**
     * Get all posts with user data as Flow (for UI).
     */
    @Transaction
    @Query("SELECT * FROM posts ORDER BY createdAt DESC")
    fun getAllPostsWithUserFlow(): Flow<List<PostWithUser>>
    
    // ========== ONE-TIME QUERIES ==========
    
    /**
     * Get all posts (non-reactive).
     */
    @Query("SELECT * FROM posts ORDER BY createdAt DESC")
    suspend fun getAllPosts(): List<PostEntity>
    
    /**
     * Get all posts with user data.
     */
    @Transaction
    @Query("SELECT * FROM posts ORDER BY createdAt DESC")
    suspend fun getAllPostsWithUser(): List<PostWithUser>
    
    /**
     * Get single post by ID.
     */
    @Query("SELECT * FROM posts WHERE postId = :postId LIMIT 1")
    suspend fun getPostById(postId: String): PostEntity?
    
    /**
     * Get posts by user ID.
     */
    @Query("SELECT * FROM posts WHERE userId = :userId ORDER BY createdAt DESC")
    suspend fun getPostsByUserId(userId: String): List<PostEntity>
    
    /**
     * Get all post IDs.
     */
    @Query("SELECT postId FROM posts")
    suspend fun getAllPostIds(): List<String>
    
    /**
     * Check if cache has data.
     */
    @Query("SELECT EXISTS(SELECT 1 FROM posts LIMIT 1)")
    suspend fun hasCache(): Boolean
    
    /**
     * Get post count.
     */
    @Query("SELECT COUNT(*) FROM posts")
    suspend fun getPostCount(): Int
    
    // ========== DELTA SYNC METADATA ==========
    
    /**
     * Lightweight metadata for delta comparison.
     */
    @Query("SELECT postId, likes FROM posts")
    suspend fun getPostMetadata(): List<PostMetadata>
    
    /**
     * Comprehensive metadata for hash-based delta comparison.
     */
    @Query("SELECT postId, likes, likedByHash, commentCount, version, lastSyncedAt FROM posts")
    suspend fun getFullMetadata(): List<PostFullMetadata>
    
    // ========== WRITE OPERATIONS ==========
    
    /**
     * Insert posts (replace on conflict).
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPosts(posts: List<PostEntity>)
    
    /**
     * Insert single post.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPost(post: PostEntity)
    
    /**
     * Update mutable stats.
     */
    @Query("UPDATE posts SET likes = :likes, likedByJson = :likedByJson, likedByHash = :likedByHash, commentCount = :commentCount, version = :version, lastSyncedAt = :syncTime WHERE postId = :postId")
    suspend fun updateStats(postId: String, likes: Int, likedByJson: String, likedByHash: String, commentCount: Int, version: Long, syncTime: Long = System.currentTimeMillis())
    
    /**
     * Update only like-related stats (preserves commentCount).
     * Use this for like toggle operations to avoid overwriting fresh comment count with stale cache.
     */
    @Query("UPDATE posts SET likes = :likes, likedByJson = :likedByJson, likedByHash = :likedByHash, version = :version, lastSyncedAt = :syncTime WHERE postId = :postId")
    suspend fun updateLikeStats(postId: String, likes: Int, likedByJson: String, likedByHash: String, version: Long, syncTime: Long = System.currentTimeMillis())
    
    /**
     * Update cached image path.
     */
    @Query("UPDATE posts SET cachedImagePath = :imagePath WHERE postId = :postId")
    suspend fun updateCachedImagePath(postId: String, imagePath: String)
    
    // ========== DELETE OPERATIONS ==========
    
    /**
     * Delete single post.
     */
    @Query("DELETE FROM posts WHERE postId = :postId")
    suspend fun deletePost(postId: String)
    
    /**
     * Delete posts by IDs.
     */
    @Query("DELETE FROM posts WHERE postId IN (:postIds)")
    suspend fun deleteByIds(postIds: List<String>)
    
    /**
     * Clear all posts.
     */
    @Query("DELETE FROM posts")
    suspend fun clearAll()
    
    // ========== ATOMIC TRANSACTIONS ==========
    
    /**
     * Atomic delta sync operation.
     */
    @Transaction
    suspend fun atomicDeltaSync(
        toInsert: List<PostEntity>,
        toUpdate: List<PostStatsUpdate>,
        toDelete: List<String>
    ) {
        if (toInsert.isNotEmpty()) {
            insertPosts(toInsert)
        }
        for (update in toUpdate) {
            updateStats(update.postId, update.likes, update.likedByJson, update.likedByHash, update.commentCount, update.version)
        }
        if (toDelete.isNotEmpty()) {
            deleteByIds(toDelete)
        }
    }
}

/**
 * Post with embedded user data (for UI display).
 */
data class PostWithUser(
    @Embedded val post: PostEntity,
    @Relation(
        parentColumn = "userId",
        entityColumn = "userId"
    )
    val user: UserEntity?
) {
    /**
     * Convert to SocialPost for UI.
     */
    fun toSocialPost(): com.example.x.SocialManager.SocialPost {
        return post.toSocialPost(user?.profilePicture ?: "")
    }
}

/**
 * Lightweight metadata for delta comparison.
 */
data class PostMetadata(
    val postId: String,
    val likes: Int
)

/**
 * Comprehensive metadata for hash-based delta comparison.
 */
data class PostFullMetadata(
    val postId: String,
    val likes: Int,
    val likedByHash: String,
    val commentCount: Int,
    val version: Long,
    val lastSyncedAt: Long
)

/**
 * Data class for stats-only updates.
 */
data class PostStatsUpdate(
    val postId: String,
    val likes: Int,
    val likedByJson: String,
    val likedByHash: String,
    val commentCount: Int,
    val version: Long
)
