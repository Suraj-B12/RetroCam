package com.example.x

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * Shared utility functions for photo operations.
 * Extracted from GalleryFragment and ProfileFragment to reduce code duplication.
 */
object PhotoUtils {

    /**
     * Calculate optimal inSampleSize for memory-efficient bitmap loading.
     */
    fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val (height, width) = options.outHeight to options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    /**
     * Format a timestamp to a human-readable date string.
     */
    fun formatTimestamp(ts: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - ts
        return when {
            diff < 60_000 -> "Just now"
            diff < 3600_000 -> "${diff / 60_000}m ago"
            diff < 86400_000 -> "${diff / 3600_000}h ago"
            diff < 604800_000 -> "${diff / 86400_000}d ago"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ts))
        }
    }

    /**
     * Create a polaroid-style bitmap with photo and caption.
     */
    fun createPolaroidBitmap(context: Context, photo: Bitmap, caption: String): Bitmap {
        val photoW = photo.width
        val photoH = photo.height
        val border = (photoW * 0.08f).toInt()
        val bottomBorder = (photoH * 0.22f).toInt()
        val totalW = photoW + 2 * border
        val totalH = photoH + border + bottomBorder

        val out = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // White background
        canvas.drawColor(Color.WHITE)

        // Shadow under photo
        val shadowPaint = Paint().apply {
            color = Color.argb(30, 0, 0, 0)
            maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawRect(
            border.toFloat() + 4,
            border.toFloat() + 4,
            (border + photoW).toFloat() + 4,
            (border + photoH).toFloat() + 4,
            shadowPaint
        )

        // Photo
        canvas.drawBitmap(photo, border.toFloat(), border.toFloat(), null)

        // Caption
        if (caption.isNotEmpty()) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#333333")
                textSize = (bottomBorder * 0.28f)
                textAlign = Paint.Align.CENTER
                try {
                    typeface = ResourcesCompat.getFont(context, R.font.urbanist_font)
                } catch (e: Exception) {
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
            }
            val textY = border + photoH + bottomBorder * 0.6f
            canvas.drawText(caption, totalW / 2f, textY, textPaint)
        }

        return out
    }

    /**
     * Save a bitmap to the Downloads folder.
     * Returns true on success, false on failure.
     */
    fun saveBitmapToDownloads(context: Context, bitmap: Bitmap, baseName: String): Boolean {
        return try {
            val filename = "${baseName}_${System.currentTimeMillis()}.jpg"
            val outputStream: OutputStream?

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
                )
                if (uri == null) return false
                outputStream = context.contentResolver.openOutputStream(uri)
                outputStream?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } else {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val file = File(downloadsDir, filename)
                outputStream = file.outputStream()
                outputStream.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Load a bitmap efficiently with optional sampling.
     */
    fun loadSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            options.inSampleSize = calculateInSampleSize(options, reqWidth, reqHeight)
            options.inJustDecodeBounds = false
            BitmapFactory.decodeFile(path, options)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Extract location from image EXIF data.
     * Returns "City, Country" or empty string if not available.
     */
    fun extractLocationFromExif(context: Context, uri: Uri): String {
        return try {
            // Try InputStream approach (more reliable for content:// URIs)
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val exif = androidx.exifinterface.media.ExifInterface(inputStream)
                
                // Method 1: Use built-in getLatLong (handles DMS conversion)
                val latLong = FloatArray(2)
                if (exif.getLatLong(latLong)) {
                    val result = reverseGeocode(context, latLong[0].toDouble(), latLong[1].toDouble())
                    if (result.isNotEmpty()) return result
                }
                
                // Method 2: Manually read GPS tags (fallback for non-standard formats)
                val latRef = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LATITUDE_REF)
                val latDms = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LATITUDE)
                val lonRef = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LONGITUDE_REF)
                val lonDms = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_GPS_LONGITUDE)
                
                if (latDms != null && lonDms != null) {
                    val lat = convertDmsToDecimal(latDms, latRef ?: "N")
                    val lon = convertDmsToDecimal(lonDms, lonRef ?: "E")
                    if (lat != 0.0 || lon != 0.0) {
                        val result = reverseGeocode(context, lat, lon)
                        if (result.isNotEmpty()) return result
                    }
                }
            }
            ""
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
    }
    
    /**
     * Convert DMS (degrees/minutes/seconds) string to decimal degrees
     * Format: "36/1,51/1,3050/100" or "36,51,30.5"
     */
    private fun convertDmsToDecimal(dmsString: String, ref: String): Double {
        return try {
            val parts = dmsString.split(",")
            if (parts.size >= 3) {
                val degrees = parseFraction(parts[0].trim())
                val minutes = parseFraction(parts[1].trim())
                val seconds = parseFraction(parts[2].trim())
                
                var decimal = degrees + minutes / 60.0 + seconds / 3600.0
                if (ref == "S" || ref == "W") decimal = -decimal
                decimal
            } else {
                0.0
            }
        } catch (e: Exception) {
            0.0
        }
    }
    
    private fun parseFraction(value: String): Double {
        return try {
            if (value.contains("/")) {
                val parts = value.split("/")
                parts[0].toDouble() / parts[1].toDouble()
            } else {
                value.toDouble()
            }
        } catch (e: Exception) {
            0.0
        }
    }
    
    /**
     * Reverse geocode coordinates to "Neighborhood, City, Country" format.
     * Example: "Basavanagudi, Bengaluru, India"
     */
    private fun reverseGeocode(context: Context, lat: Double, lon: Double): String {
        return try {
            val geocoder = android.location.Geocoder(context, Locale.getDefault())
            val addresses = geocoder.getFromLocation(lat, lon, 1)
            if (!addresses.isNullOrEmpty()) {
                val address = addresses[0]
                
                // Get neighborhood/area (most specific)
                val neighborhood = address.subLocality ?: ""
                // Get city
                val city = address.locality ?: address.subAdminArea ?: address.adminArea ?: ""
                // Get country
                val country = address.countryName ?: ""
                
                // Build location string: Neighborhood, City, Country
                val parts = listOf(neighborhood, city, country).filter { it.isNotEmpty() }
                parts.joinToString(", ")
            } else {
                ""
            }
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
    }
    
    /**
     * Write branded EXIF data to a saved image file.
     * Adds: Artist=RetroCam, Copyright, UserComment=@username, GPS if available.
     */
    fun writeBrandedExif(filePath: String, username: String, location: String) {
        try {
            val exif = androidx.exifinterface.media.ExifInterface(filePath)
            
            // RetroCam Branding
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ARTIST, "RetroCam")
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_COPYRIGHT, "© RetroCam ${Calendar.getInstance().get(Calendar.YEAR)}")
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SOFTWARE, "RetroCam for Android")
            
            // User attribution
            if (username.isNotEmpty()) {
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_USER_COMMENT, "@$username via RetroCam")
            }
            
            // Capture date
            val dateFormat = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, dateFormat.format(Date()))
            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL, dateFormat.format(Date()))
            
            exif.saveAttributes()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Save bitmap with branded EXIF to Downloads.
     * Enhanced version that writes RetroCam branding.
     */
    fun saveBitmapWithExif(context: Context, bitmap: Bitmap, baseName: String, username: String, location: String): Boolean {
        return try {
            val filename = "${baseName}_${System.currentTimeMillis()}.jpg"
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values
                ) ?: return false
                
                // Write bitmap first
                context.contentResolver.openOutputStream(uri)?.use { 
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) 
                }
                
                // Write EXIF via file descriptor
                try {
                    context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                        val exif = androidx.exifinterface.media.ExifInterface(pfd.fileDescriptor)
                        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ARTIST, "RetroCam")
                        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_COPYRIGHT, "© RetroCam ${Calendar.getInstance().get(Calendar.YEAR)}")
                        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SOFTWARE, "RetroCam for Android")
                        if (username.isNotEmpty()) {
                            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_USER_COMMENT, "@$username via RetroCam")
                        }
                        if (location.isNotEmpty()) {
                            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION, location)
                        }
                        val dateFormat = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, dateFormat.format(Date()))
                        exif.saveAttributes()
                    }
                } catch (e: Exception) {
                    // EXIF write failed, image still saved
                    e.printStackTrace()
                }
                
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            } else {
                // Legacy save
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val file = File(downloadsDir, filename)
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                writeBrandedExif(file.absolutePath, username, location)
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}
