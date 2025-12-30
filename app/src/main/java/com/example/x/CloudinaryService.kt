package com.example.x

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.cloudinary.android.MediaManager
import com.cloudinary.android.callback.ErrorInfo
import com.cloudinary.android.callback.UploadCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume

/**
 * CloudinaryService - Robust image upload service for Cloudinary CDN.
 * 
 * Features:
 * - Secure API key handling via BuildConfig
 * - Unsigned uploads using upload presets
 * - Progress callbacks for UI feedback
 * - Automatic image compression
 * - Retry logic for failed uploads
 * - Thread-safe singleton initialization
 */
object CloudinaryService {
    
    private const val TAG = "CloudinaryService"
    private var isInitialized = false
    
    /**
     * Upload result containing URL and public ID for transformations
     */
    data class UploadResult(
        val success: Boolean,
        val url: String = "",           // Full CDN URL for direct loading
        val secureUrl: String = "",     // HTTPS URL (preferred)
        val publicId: String = "",      // For on-the-fly transformations
        val error: String = ""
    )
    
    // ========== SECURITY CONSTRAINTS ==========
    private const val MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024  // 10MB max
    private const val MAX_IMAGE_DIMENSION = 4000              // 4000px max width/height
    private const val MIN_IMAGE_DIMENSION = 50                // 50px minimum
    
    /**
     * Validate image before upload.
     * Prevents abuse by checking size and dimensions.
     */
    private fun validateImage(bitmap: Bitmap): String? {
        // Check dimensions
        if (bitmap.width > MAX_IMAGE_DIMENSION || bitmap.height > MAX_IMAGE_DIMENSION) {
            return "Image too large (max ${MAX_IMAGE_DIMENSION}x${MAX_IMAGE_DIMENSION}px)"
        }
        if (bitmap.width < MIN_IMAGE_DIMENSION || bitmap.height < MIN_IMAGE_DIMENSION) {
            return "Image too small (min ${MIN_IMAGE_DIMENSION}x${MIN_IMAGE_DIMENSION}px)"
        }
        
        // Estimate compressed size (rough estimate: 0.5 bytes per pixel for JPEG)
        val estimatedSize = (bitmap.width * bitmap.height * 0.5).toLong()
        if (estimatedSize > MAX_FILE_SIZE_BYTES * 2) {  // Allow 2x for safety margin
            return "Image file size too large (max 10MB)"
        }
        
        return null  // Valid
    }
    
    /**
     * Initialize Cloudinary MediaManager.
     * Must be called once before any uploads (typically in Application.onCreate or first Activity).
     */
    @Synchronized
    fun initialize(context: Context) {
        if (isInitialized) {
            Log.d(TAG, "Already initialized")
            return
        }
        
        try {
            val config = HashMap<String, String>()
            config["cloud_name"] = BuildConfig.CLOUDINARY_CLOUD_NAME
            config["api_key"] = BuildConfig.CLOUDINARY_API_KEY
            config["api_secret"] = BuildConfig.CLOUDINARY_API_SECRET
            
            MediaManager.init(context.applicationContext, config)
            isInitialized = true
            Log.d(TAG, "Initialized with cloud: ${BuildConfig.CLOUDINARY_CLOUD_NAME}")
        } catch (e: Exception) {
            Log.e(TAG, "Initialization failed: ${e.message}", e)
        }
    }
    
    /**
     * Ensure MediaManager is initialized before use.
     */
    private fun ensureInitialized(context: Context) {
        if (!isInitialized) {
            initialize(context)
        }
    }
    
    /**
     * Upload a bitmap image to Cloudinary.
     * 
     * @param context Application context
     * @param bitmap Image to upload
     * @param folder Folder name in Cloudinary (e.g., "posts", "profiles")
     * @param publicId Optional custom public ID (auto-generated if null)
     * @param onProgress Progress callback (0-100)
     * @param onComplete Completion callback with UploadResult
     */
    fun uploadImage(
        context: Context,
        bitmap: Bitmap,
        folder: String = "posts",
        publicId: String? = null,
        onProgress: ((Int) -> Unit)? = null,
        onComplete: (UploadResult) -> Unit
    ) {
        ensureInitialized(context)
        
        // Security validation - reject invalid images before upload
        val validationError = validateImage(bitmap)
        if (validationError != null) {
            Log.w(TAG, "Upload rejected: $validationError")
            onComplete(UploadResult(false, error = validationError))
            return
        }
        
        Thread {
            try {
                onProgress?.invoke(5)
                
                // Compress bitmap to JPEG file
                val tempFile = compressBitmapToFile(context, bitmap, 85)
                if (tempFile == null) {
                    onComplete(UploadResult(false, error = "Failed to compress image"))
                    return@Thread
                }
                
                onProgress?.invoke(20)
                
                // Build upload request
                val requestBuilder = MediaManager.get().upload(tempFile.absolutePath)
                    .unsigned(BuildConfig.CLOUDINARY_UPLOAD_PRESET)
                    .option("folder", folder)
                
                // Add custom public ID if provided
                if (publicId != null) {
                    requestBuilder.option("public_id", publicId)
                }
                
                // Execute upload with callbacks
                requestBuilder.callback(object : UploadCallback {
                    override fun onStart(requestId: String) {
                        Log.d(TAG, "Upload started: $requestId")
                        onProgress?.invoke(30)
                    }
                    
                    override fun onProgress(requestId: String, bytes: Long, totalBytes: Long) {
                        val percent = if (totalBytes > 0) {
                            30 + ((bytes.toFloat() / totalBytes) * 60).toInt()
                        } else 50
                        onProgress?.invoke(percent)
                    }
                    
                    override fun onSuccess(requestId: String, resultData: Map<*, *>) {
                        Log.d(TAG, "Upload success: $resultData")
                        
                        val url = resultData["url"] as? String ?: ""
                        val secureUrl = resultData["secure_url"] as? String ?: url
                        val uploadedPublicId = resultData["public_id"] as? String ?: ""
                        
                        // Cleanup temp file
                        tempFile.delete()
                        
                        onProgress?.invoke(100)
                        onComplete(UploadResult(
                            success = true,
                            url = url,
                            secureUrl = secureUrl,
                            publicId = uploadedPublicId
                        ))
                    }
                    
                    override fun onError(requestId: String, error: ErrorInfo) {
                        Log.e(TAG, "Upload error: ${error.description}")
                        tempFile.delete()
                        onComplete(UploadResult(false, error = error.description))
                    }
                    
                    override fun onReschedule(requestId: String, error: ErrorInfo) {
                        Log.w(TAG, "Upload rescheduled: ${error.description}")
                    }
                }).dispatch()
                
            } catch (e: Exception) {
                Log.e(TAG, "Upload exception: ${e.message}", e)
                onComplete(UploadResult(false, error = e.message ?: "Unknown error"))
            }
        }.start()
    }
    
    /**
     * Upload image synchronously using coroutines (suspend function).
     */
    suspend fun uploadImageAsync(
        context: Context,
        bitmap: Bitmap,
        folder: String = "posts",
        publicId: String? = null,
        onProgress: ((Int) -> Unit)? = null
    ): UploadResult = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            uploadImage(context, bitmap, folder, publicId, onProgress) { result ->
                continuation.resume(result)
            }
        }
    }
    
    /**
     * Upload profile picture with optimized settings.
     */
    fun uploadProfilePicture(
        context: Context,
        bitmap: Bitmap,
        userId: String,
        onComplete: (UploadResult) -> Unit
    ) {
        // Scale down to 400x400 for profile pictures
        val scaledBitmap = Bitmap.createScaledBitmap(bitmap, 400, 400, true)
        
        uploadImage(
            context = context,
            bitmap = scaledBitmap,
            folder = "profiles",
            publicId = userId.replace("user_", "pfp_"),  // pfp_username
            onProgress = null,
            onComplete = { result ->
                if (scaledBitmap != bitmap) {
                    scaledBitmap.recycle()
                }
                onComplete(result)
            }
        )
    }
    
    /**
     * Generate an optimized URL with transformations.
     * 
     * @param publicId The public ID from upload result
     * @param width Desired width (0 for original)
     * @param height Desired height (0 for original)
     * @param quality Quality (auto, best, good, eco, low)
     */
    fun getOptimizedUrl(
        publicId: String,
        width: Int = 0,
        height: Int = 0,
        quality: String = "auto"
    ): String {
        val cloudName = BuildConfig.CLOUDINARY_CLOUD_NAME
        val transforms = mutableListOf<String>()
        
        // Add transformations
        transforms.add("f_auto")  // Auto format (webp when supported)
        transforms.add("q_$quality")  // Quality
        
        if (width > 0) transforms.add("w_$width")
        if (height > 0) transforms.add("h_$height")
        if (width > 0 || height > 0) transforms.add("c_fill")  // Crop mode
        
        val transformString = transforms.joinToString(",")
        
        return "https://res.cloudinary.com/$cloudName/image/upload/$transformString/$publicId"
    }
    
    /**
     * Compress bitmap to a temporary JPEG file.
     */
    private fun compressBitmapToFile(context: Context, bitmap: Bitmap, quality: Int): File? {
        return try {
            val file = File(context.cacheDir, "upload_${System.currentTimeMillis()}.jpg")
            val outputStream = FileOutputStream(file)
            
            // Scale down if too large (max 1200px for posts)
            val maxDimension = 1200
            val scaledBitmap = if (bitmap.width > maxDimension || bitmap.height > maxDimension) {
                val scale = maxDimension.toFloat() / maxOf(bitmap.width, bitmap.height)
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt(),
                    (bitmap.height * scale).toInt(),
                    true
                )
            } else {
                bitmap
            }
            
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)
            outputStream.close()
            
            if (scaledBitmap != bitmap) {
                scaledBitmap.recycle()
            }
            
            Log.d(TAG, "Compressed to ${file.length() / 1024}KB")
            file
        } catch (e: Exception) {
            Log.e(TAG, "Compression failed: ${e.message}")
            null
        }
    }
    
    /**
     * Check if Cloudinary is properly configured.
     */
    fun isConfigured(): Boolean {
        return BuildConfig.CLOUDINARY_CLOUD_NAME.isNotEmpty() &&
               BuildConfig.CLOUDINARY_UPLOAD_PRESET.isNotEmpty()
    }
    
    /**
     * Delete an image from Cloudinary by public ID.
     * Called when a post is deleted or when updating profile picture.
     * 
     * @param publicId The public ID of the image to delete (e.g., "posts/post_123")
     * @param onComplete Callback with success status
     */
    fun deleteImage(publicId: String, onComplete: ((Boolean) -> Unit)? = null) {
        if (publicId.isEmpty()) {
            onComplete?.invoke(false)
            return
        }
        
        Thread {
            try {
                val cloudName = BuildConfig.CLOUDINARY_CLOUD_NAME
                val apiKey = BuildConfig.CLOUDINARY_API_KEY
                val apiSecret = BuildConfig.CLOUDINARY_API_SECRET
                
                // Generate timestamp and signature for API auth
                val timestamp = (System.currentTimeMillis() / 1000).toString()
                val signatureString = "public_id=$publicId&timestamp=$timestamp$apiSecret"
                val signature = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(signatureString.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                
                // Make DELETE request to Cloudinary Admin API
                val url = java.net.URL("https://api.cloudinary.com/v1_1/$cloudName/image/destroy")
                val connection = url.openConnection() as java.net.HttpURLConnection
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                
                val postData = "public_id=$publicId&timestamp=$timestamp&api_key=$apiKey&signature=$signature"
                connection.outputStream.use { it.write(postData.toByteArray()) }
                
                val responseCode = connection.responseCode
                val success = responseCode == 200
                
                if (success) {
                    Log.d(TAG, "Deleted from Cloudinary: $publicId")
                } else {
                    Log.w(TAG, "Failed to delete from Cloudinary: $publicId (code: $responseCode)")
                }
                
                onComplete?.invoke(success)
                
            } catch (e: Exception) {
                Log.e(TAG, "Delete failed: ${e.message}")
                onComplete?.invoke(false)
            }
        }.start()
    }
    
    /**
     * Delete post image from Cloudinary.
     * Call this when a post is deleted.
     */
    fun deletePostImage(postId: String) {
        // Post images are stored with public_id format: "posts/post_xxx"
        val publicId = "posts/$postId"
        deleteImage(publicId) { success ->
            if (success) {
                Log.d(TAG, "Post image cleaned up: $postId")
            }
        }
    }
    
    /**
     * Delete old profile picture from Cloudinary.
     * Call this when user updates their profile picture.
     */
    fun deleteOldProfilePicture(userId: String) {
        // Profile pics are stored with public_id format: "profiles/pfp_username"
        val username = userId.removePrefix("user_")
        val publicId = "profiles/pfp_$username"
        deleteImage(publicId) { success ->
            if (success) {
                Log.d(TAG, "Old profile picture cleaned up: $userId")
            }
        }
    }
}
