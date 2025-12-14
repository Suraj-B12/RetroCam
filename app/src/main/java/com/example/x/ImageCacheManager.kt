package com.example.x

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * ImageCacheManager - Manages local disk cache for post images.
 * 
 * Reduces Firebase bandwidth by storing images as JPEG files instead of
 * downloading base64 data repeatedly.
 */
object ImageCacheManager {
    
    private const val TAG = "ImageCacheManager"
    private const val CACHE_DIR_NAME = "post_images"
    private const val MAX_CACHE_SIZE_MB = 200L  // 200MB cache limit
    
    /**
     * Save base64 image data to disk cache.
     * Returns the local file path.
     */
    fun saveImageToCache(context: Context, postId: String, base64Data: String): String? {
        return try {
            val cacheDir = getCacheDirectory(context)
            val imageFile = File(cacheDir, "$postId.jpg")
            
            // Decode base64
            val imageBytes = if (base64Data.startsWith("data:image")) {
                // Remove data URI prefix
                val base64Only = base64Data.substringAfter("base64,")
                Base64.decode(base64Only, Base64.DEFAULT)
            } else {
                Base64.decode(base64Data, Base64.DEFAULT)
            }
            
            // Write to file
            FileOutputStream(imageFile).use { fos ->
                fos.write(imageBytes)
            }
            
            Log.d(TAG, "Cached image: ${imageFile.name} (${imageBytes.size / 1024}KB)")
            imageFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "Failed to cache image: ${e.message}", e)
            null
        }
    }
    
    /**
     * Load image from disk cache.
     * Returns null if not cached or file corrupted.
     */
    fun loadImageFromCache(context: Context, postId: String): Bitmap? {
        return try {
            val cacheDir = getCacheDirectory(context)
            val imageFile = File(cacheDir, "$postId.jpg")
            
            if (!imageFile.exists()) {
                Log.d(TAG, "Cache miss: $postId")
                return null
            }
            
            BitmapFactory.decodeFile(imageFile.absolutePath)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load cached image: ${e.message}", e)
            null
        }
    }
    
    /**
     * Delete image from cache.
     */
    fun deleteImageFromCache(context: Context, postId: String): Boolean {
        return try {
            val cacheDir = getCacheDirectory(context)
            val imageFile = File(cacheDir, "$postId.jpg")
            
            if (imageFile.exists()) {
                val deleted = imageFile.delete()
                Log.d(TAG, "Deleted cache: $postId (success=$deleted)")
                deleted
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete cached image: ${e.message}", e)
            false
        }
    }
    
    /**
     * Check if image is cached.
     */
    fun isCached(context: Context, postId: String): Boolean {
        val cacheDir = getCacheDirectory(context)
        return File(cacheDir, "$postId.jpg").exists()
    }
    
    /**
     * Get cache directory size in MB.
     */
    fun getCacheSizeMB(context: Context): Long {
        val cacheDir = getCacheDirectory(context)
        return cacheDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() } / (1024 * 1024)
    }
    
    /**
     * Clear old cache entries (LRU eviction).
     * Keeps only the most recent N posts.
     */
    fun clearOldCache(context: Context, keepNewest: Int = 100) {
        try {
            val cacheDir = getCacheDirectory(context)
            val files = cacheDir.listFiles() ?: return
            
            if (files.size <= keepNewest) return
            
            // Sort by last modified (oldest first)
            val sortedFiles = files.sortedBy { it.lastModified() }
            
            // Delete oldest files
            val toDelete = sortedFiles.size - keepNewest
            sortedFiles.take(toDelete).forEach { file ->
                file.delete()
                Log.d(TAG, "Evicted old cache: ${file.name}")
            }
            
            Log.d(TAG, "Cache cleanup: deleted $toDelete files, kept $keepNewest")
        } catch (e: Exception) {
            Log.e(TAG, "Cache cleanup failed: ${e.message}", e)
        }
    }
    
    /**
     * Clear entire cache (for logout).
     */
    fun clearAllCache(context: Context) {
        try {
            val cacheDir = getCacheDirectory(context)
            cacheDir.deleteRecursively()
            Log.d(TAG, "Cache cleared")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear cache: ${e.message}", e)
        }
    }
    
    /**
     * Get or create cache directory.
     */
    private fun getCacheDirectory(context: Context): File {
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        return cacheDir
    }
}
