package com.example.x

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * ImageUploadManager - Handles compressed image uploads to Firebase Storage.
 * 
 * Uses consolidated RTDB schema:
 * - Uploads images to Firebase Storage
 * - Stores metadata in RTDB /users/{uid}/uploads/{imageId}
 * 
 * No Firestore dependencies.
 */
object ImageUploadManager {
    
    private const val TAG = "ImageUploadManager"
    private const val TARGET_SIZE_KB = 50
    private const val MAX_DIMENSION = 800 // Max width/height for thumbnail
    
    private val storage by lazy { FirebaseStorage.getInstance() }
    private val database by lazy { FirebaseDatabase.getInstance() }
    private val auth by lazy { FirebaseAuth.getInstance() }
    
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    /**
     * Upload a compressed version of the image to Firebase Storage.
     * 
     * @param bitmap The original bitmap to upload
     * @param filterName The filter that was applied (for metadata)
     * @param onComplete Callback with success status and URL
     */
    fun uploadImage(
        bitmap: Bitmap,
        filterName: String = "none",
        username: String = "",
        onComplete: ((success: Boolean, url: String?) -> Unit)? = null
    ) {
        if (username.isEmpty()) {
            Log.w(TAG, "No username provided, skipping upload")
            onComplete?.invoke(false, null)
            return
        }
        
        scope.launch {
            try {
                // Compress the image
                val originalSize = bitmap.byteCount
                val compressedData = compressImage(bitmap)
                val compressedSize = compressedData.size
                
                Log.d(TAG, "Compressed image: ${originalSize / 1024}KB -> ${compressedSize / 1024}KB")
                
                // Human-readable IDs
                val timestamp = ISTTimestamp.now()
                val uploadId = ISTTimestamp.generateUploadId(timestamp) // upload_YYYYMMDD_HHMMSS_IST
                val userId = ISTTimestamp.generateUserId(username)      // user_{username}
                val filename = "${uploadId}.jpg"
                
                // Upload to Storage under human-readable user ID
                val storageRef = storage.reference
                    .child("users")
                    .child(userId)
                    .child("images")
                    .child(filename)
                
                val uploadTask = storageRef.putBytes(compressedData)
                
                uploadTask.addOnSuccessListener { taskSnapshot ->
                    // Get download URL
                    storageRef.downloadUrl.addOnSuccessListener { uri ->
                        val downloadUrl = uri.toString()
                        
                        // Save metadata to RTDB with human-readable paths
                        saveImageMetadata(
                            userId = userId,
                            uploadId = uploadId,
                            downloadUrl = downloadUrl,
                            filterName = filterName,
                            originalSize = originalSize,
                            compressedSize = compressedSize,
                            timestamp = timestamp
                        )
                        
                        Log.d(TAG, "Image uploaded successfully: $downloadUrl")
                        onComplete?.invoke(true, downloadUrl)
                        
                    }.addOnFailureListener { e ->
                        Log.e(TAG, "Failed to get download URL: ${e.message}")
                        onComplete?.invoke(false, null)
                    }
                    
                }.addOnFailureListener { e ->
                    Log.e(TAG, "Failed to upload image: ${e.message}")
                    onComplete?.invoke(false, null)
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Error uploading image: ${e.message}")
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(false, null)
                }
            }
        }
    }
    
    /**
     * Compress bitmap to approximately TARGET_SIZE_KB.
     * Uses progressive quality reduction and optional downsampling.
     */
    private fun compressImage(original: Bitmap): ByteArray {
        // First, resize if too large
        val resized = resizeIfNeeded(original)
        
        val outputStream = ByteArrayOutputStream()
        var quality = 90
        
        // Compress with progressively lower quality until we hit target size
        do {
            outputStream.reset()
            resized.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)
            quality -= 10
        } while (outputStream.size() > TARGET_SIZE_KB * 1024 && quality > 10)
        
        // If still too big, resize further
        if (outputStream.size() > TARGET_SIZE_KB * 1024) {
            val smallerBitmap = Bitmap.createScaledBitmap(
                resized,
                resized.width / 2,
                resized.height / 2,
                true
            )
            outputStream.reset()
            smallerBitmap.compress(Bitmap.CompressFormat.JPEG, 60, outputStream)
            if (smallerBitmap != resized) {
                smallerBitmap.recycle()
            }
        }
        
        // Clean up
        if (resized != original) {
            resized.recycle()
        }
        
        return outputStream.toByteArray()
    }
    
    /**
     * Resize bitmap if it exceeds maximum dimensions.
     */
    private fun resizeIfNeeded(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        
        if (width <= MAX_DIMENSION && height <= MAX_DIMENSION) {
            return bitmap
        }
        
        val ratio = minOf(
            MAX_DIMENSION.toFloat() / width,
            MAX_DIMENSION.toFloat() / height
        )
        
        val newWidth = (width * ratio).toInt()
        val newHeight = (height * ratio).toInt()
        
        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }
    
    /**
     * Save image metadata to RTDB under /users/user_{username}/uploads/upload_YYYYMMDD_HHMMSS_IST
     */
    private fun saveImageMetadata(
        userId: String,
        uploadId: String,
        downloadUrl: String,
        filterName: String,
        originalSize: Int,
        compressedSize: Int,
        timestamp: Long
    ) {
        val metadata = hashMapOf<String, Any>(
            "uploadId" to uploadId,
            "downloadUrl" to downloadUrl,
            "filterUsed" to filterName,
            "originalSizeBytes" to originalSize,
            "compressedSizeBytes" to compressedSize,
            "uploadedAtIST" to ISTTimestamp.formatISO(timestamp)
        )
        
        // Write to RTDB: /users/user_{username}/uploads/upload_YYYYMMDD_HHMMSS_IST
        database.getReference("users")
            .child(userId)
            .child("uploads")
            .child(uploadId)
            .setValue(metadata)
            .addOnSuccessListener {
                Log.d(TAG, "Image metadata saved: $uploadId")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to save image metadata: ${e.message}")
            }
    }
}
