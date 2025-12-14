package com.example.x

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * ISTTimestamp - Utility for IST-standardized timestamps and human-readable IDs.
 * 
 * All timestamps in Firebase, Room, and notifications use IST (+05:30).
 * 
 * ID Formats:
 * - User: user_{username} → user_john_doe
 * - Post: post_YYYYMMDD_HHMMSS_IST_{username} → post_20250212_213015_IST_john_doe
 * - Device: device_{model}_{username} → device_pixel7_john_doe
 * - Upload: upload_YYYYMMDD_HHMMSS_IST → upload_20250212_213015_IST
 * - Error: error_YYYYMMDD_HHMMSS_IST → error_20250212_214233_IST
 */
object ISTTimestamp {
    
    private val IST = TimeZone.getTimeZone("Asia/Kolkata")
    
    // Format patterns
    private const val ISO_PATTERN = "yyyy-MM-dd'T'HH:mm:ssXXX"
    private const val ID_PATTERN = "yyyyMMdd_HHmmss"
    private const val DISPLAY_PATTERN = "dd/MM/yyyy HH:mm:ss"
    
    /**
     * Get current timestamp in IST milliseconds.
     */
    fun now(): Long {
        return System.currentTimeMillis()
    }
    
    /**
     * Format timestamp for display in IST.
     */
    fun format(timestamp: Long, pattern: String = DISPLAY_PATTERN): String {
        val sdf = SimpleDateFormat(pattern, Locale.getDefault())
        sdf.timeZone = IST
        return sdf.format(timestamp)
    }
    
    /**
     * Format timestamp as ISO 8601 with IST offset.
     * Example: 2025-02-12T21:30:00+05:30
     */
    fun formatISO(timestamp: Long = now()): String {
        val sdf = SimpleDateFormat(ISO_PATTERN, Locale.US)
        sdf.timeZone = IST
        return sdf.format(timestamp)
    }
    
    /**
     * Parse ISO 8601 string back to timestamp in milliseconds.
     * Example: 2025-02-12T21:30:00+05:30 -> epoch millis
     */
    fun parseISO(isoString: String): Long {
        return try {
            val sdf = SimpleDateFormat(ISO_PATTERN, Locale.US)
            sdf.timeZone = IST
            sdf.parse(isoString)?.time ?: System.currentTimeMillis()
        } catch (e: Exception) {
            System.currentTimeMillis()
        }
    }
    
    /**
     * Format timestamp for use in IDs.
     * Example: 20250212_213015
     */
    fun formatForId(timestamp: Long = now()): String {
        val sdf = SimpleDateFormat(ID_PATTERN, Locale.US)
        sdf.timeZone = IST
        return sdf.format(timestamp)
    }
    
    /**
     * Get IST calendar for date calculations.
     */
    fun getCalendar(): Calendar = Calendar.getInstance(IST)
    
    // ==================== ID GENERATORS ====================
    
    /**
     * Generate user ID: user_{username}
     * Example: user_john_doe
     */
    fun generateUserId(username: String): String {
        return "user_${username.lowercase().replace(" ", "_")}"
    }
    
    /**
     * Generate post ID: post_YYYYMMDD_HHMMSS_IST_{username}
     * Example: post_20250212_213015_IST_john_doe
     */
    fun generatePostId(username: String, timestamp: Long = now()): String {
        val timeComponent = formatForId(timestamp)
        val userComponent = username.lowercase().replace(" ", "_")
        return "post_${timeComponent}_IST_$userComponent"
    }
    
    /**
     * Generate device ID: device_{model}_{username}
     * Example: device_pixel7_john_doe
     */
    fun generateDeviceId(model: String, username: String): String {
        val modelComponent = model.lowercase()
            .replace(" ", "")
            .replace("-", "")
            .take(15)
        val userComponent = username.lowercase().replace(" ", "_")
        return "device_${modelComponent}_$userComponent"
    }
    
    /**
     * Generate upload ID: upload_YYYYMMDD_HHMMSS_IST
     * Example: upload_20250212_213015_IST
     */
    fun generateUploadId(timestamp: Long = now()): String {
        return "upload_${formatForId(timestamp)}_IST"
    }
    
    /**
     * Generate error ID: error_YYYYMMDD_HHMMSS_IST
     * Example: error_20250212_214233_IST
     */
    fun generateErrorId(timestamp: Long = now()): String {
        return "error_${formatForId(timestamp)}_IST"
    }
    
    /**
     * Extract username from user ID.
     * user_john_doe → john_doe
     */
    fun extractUsername(userId: String): String {
        return userId.removePrefix("user_")
    }
}
