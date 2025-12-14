package com.example.x

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import java.util.TimeZone
import java.util.Locale

/**
 * AnalyticsManager - Comprehensive analytics using Firebase Analytics + RTDB.
 * 
 * Uses:
 * - Firebase Analytics SDK - For dashboard visibility and Google Analytics
 * - RTDB /users/{uid} - For detailed custom data storage (consolidated schema)
 * 
 * No Firestore dependencies. Uses /users/{uid}/stats for counters.
 */
object AnalyticsManager {
    
    private const val TAG = "AnalyticsManager"
    // Uses /users/{uid}/stats for all analytics (consolidated schema)
    
    private var firebaseAnalytics: FirebaseAnalytics? = null
    private val database by lazy { com.google.firebase.database.FirebaseDatabase.getInstance() }
    private val auth by lazy { FirebaseAuth.getInstance() }
    
    private var appContext: Context? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    // Session tracking
    private var sessionStartTime: Long = 0
    private var sessionId: String = ""
    private var isInitialized = false

    /**
     * Initialize analytics - MUST be called on app start
     */
    fun initialize(context: Context) {
        if (isInitialized) return
        isInitialized = true
        
        appContext = context.applicationContext
        firebaseAnalytics = FirebaseAnalytics.getInstance(context)
        
        // Start session
        sessionStartTime = System.currentTimeMillis()
        sessionId = "session_${sessionStartTime}"
        
        // Enable analytics collection
        firebaseAnalytics?.setAnalyticsCollectionEnabled(true)
        
        // Set user properties
        setUserProperties()
        
        // Track app open
        trackAppOpen()
        
        Log.d(TAG, "Analytics initialized - Session: $sessionId")
    }
    
    // ============== USER PROPERTIES ==============
    
    private fun setUserProperties() {
        val context = appContext ?: return
        val user = auth.currentUser
        
        firebaseAnalytics?.apply {
            // Device properties
            setUserProperty("device_model", Build.MODEL)
            setUserProperty("device_manufacturer", Build.MANUFACTURER)
            setUserProperty("os_version", Build.VERSION.RELEASE)
            setUserProperty("sdk_version", Build.VERSION.SDK_INT.toString())
            setUserProperty("app_version", getAppVersion())
            
            // Locale properties
            setUserProperty("device_language", Locale.getDefault().language)
            setUserProperty("device_country", Locale.getDefault().country)
            setUserProperty("timezone", TimeZone.getDefault().id)
            
            // Screen properties
            val displayMetrics = context.resources.displayMetrics
            setUserProperty("screen_density", displayMetrics.densityDpi.toString())
            setUserProperty("screen_width", displayMetrics.widthPixels.toString())
            setUserProperty("screen_height", displayMetrics.heightPixels.toString())
            
            // Auth properties
            if (user != null) {
                setUserId(user.uid)
                val authMethod = when {
                    user.phoneNumber != null -> "phone"
                    user.providerData.any { it.providerId == "google.com" } -> "google"
                    user.email != null -> "email"
                    else -> "unknown"
                }
                setUserProperty("auth_method", authMethod)
            }
        }
        
        // Also save to RTDB for detailed analysis
        saveUserDataToRTDB()
    }
    
    private fun saveUserDataToRTDB() {
        val user = auth.currentUser ?: return
        val context = appContext ?: return
        val store = CredentialsStore.getInstance(context)
        val displayMetrics = context.resources.displayMetrics
        
        val userData = hashMapOf<String, Any>(
            "userId" to user.uid,
            "username" to (store.getUsername() ?: "unknown"),
            "email" to (user.email ?: ""),
            "phone" to (user.phoneNumber ?: ""),
            "authMethod" to when {
                user.phoneNumber != null -> "phone"
                user.providerData.any { it.providerId == "google.com" } -> "google"
                user.email != null -> "email"
                else -> "unknown"
            },
            "device" to hashMapOf(
                "model" to Build.MODEL,
                "manufacturer" to Build.MANUFACTURER,
                "brand" to Build.BRAND,
                "product" to Build.PRODUCT,
                "osVersion" to Build.VERSION.RELEASE,
                "sdkVersion" to Build.VERSION.SDK_INT,
                "appVersion" to getAppVersion(),
                "language" to Locale.getDefault().language,
                "country" to Locale.getDefault().country,
                "timezone" to TimeZone.getDefault().id,
                "screenHeight" to displayMetrics.heightPixels,
                "freeStorageMB" to getFreeStorageMB(),
                "networkType" to getNetworkType(context)
            ),
            "lastSeen" to System.currentTimeMillis()
        )
        
        database.getReference("users").child(user.uid)
            .updateChildren(userData)
            .addOnSuccessListener {
                Log.d(TAG, "User data saved to RTDB")
            }
    }
    
    // ============== SOCIAL STATS ==============
    
    fun trackPostUploaded() {
        incrementStat("social_uploads")
        trackUserEngagement("upload_post")
    }
    
    fun trackPostLiked() {
        incrementStat("social_likes_given")
        trackUserEngagement("like_post")
    }
    
    fun trackPostDeleted() {
        incrementStat("social_deletes")
    }
    
    private fun trackUserEngagement(action: String) {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val timeBucket = when(hour) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..22 -> "evening"
            else -> "night"
        }
        incrementStat("engagement_$timeBucket")
        incrementStat("total_actions")
    }
    
    private fun getFreeStorageMB(): Long {
        return try {
            val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            (stat.availableBlocksLong * stat.blockSizeLong) / (1024 * 1024)
        } catch (e: Exception) { -1L }
    }
    
    private fun getNetworkType(context: Context): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return "none"
                val caps = cm.getNetworkCapabilities(network) ?: return "none"
                when {
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    else -> "other"
                }
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                when (info?.type) {
                    android.net.ConnectivityManager.TYPE_WIFI -> "wifi"
                    android.net.ConnectivityManager.TYPE_MOBILE -> "cellular"
                    else -> "none"
                }
            }
        } catch (e: Exception) { "unknown" }
    }

    // ============== EVENT TRACKING ==============
    
    /**
     * Track app open event
     */
    fun trackAppOpen() {
        logEvent("app_open", Bundle().apply {
            putLong("timestamp", System.currentTimeMillis())
            putString("session_id", sessionId)
        })
        incrementStat("appOpens")
    }
    
    /**
     * Track screen view
     */
    fun trackScreenView(screenName: String, screenClass: String) {
        logEvent(FirebaseAnalytics.Event.SCREEN_VIEW, Bundle().apply {
            putString(FirebaseAnalytics.Param.SCREEN_NAME, screenName)
            putString(FirebaseAnalytics.Param.SCREEN_CLASS, screenClass)
            putLong("timestamp", System.currentTimeMillis())
        })
        // Optional: Log screen view stream to RTDB if needed, usually Analytics SDK handles this well enough
    }
    
    /**
     * Track image captured
     */
    fun trackImageCaptured(source: String = "camera") {
        logEvent("image_captured", Bundle().apply {
            putString("source", source)
            putLong("timestamp", System.currentTimeMillis())
        })
        incrementStat("imagesCaptured")
    }
    
    /**
     * Track filter applied
     */
    fun trackFilterApplied(filterName: String, filterIndex: Int) {
        logEvent("filter_applied", Bundle().apply {
            putString("filter_name", filterName)
            putInt("filter_index", filterIndex)
            putLong("timestamp", System.currentTimeMillis())
        })
        incrementStat("filtersApplied")
    }
    
    /**
     * Track image converted/saved
     */
    fun trackImageConverted(filterName: String, hasNote: Boolean) {
        logEvent("image_converted", Bundle().apply {
            putString("filter_name", filterName)
            putBoolean("has_note", hasNote)
            putLong("timestamp", System.currentTimeMillis())
        })
        incrementStat("imagesConverted")
    }
    
    /**
     * Track image deleted
     */
    fun trackImageDeleted(count: Int = 1, source: String = "gallery") {
        logEvent("image_deleted", Bundle().apply {
            putInt("count", count)
            putString("source", source)
            putLong("timestamp", System.currentTimeMillis())
        })
        incrementStat("imagesDeleted", count.toLong())
    }
    
    /**
     * Track image downloaded
     */
    fun trackImageDownloaded(count: Int = 1, source: String = "gallery") {
        logEvent("image_downloaded", Bundle().apply {
            putInt("count", count)
            putString("source", source)
            putLong("timestamp", System.currentTimeMillis())
        })
        incrementStat("imagesDownloaded", count.toLong())
    }
    
    /**
     * Track button click
     */
    fun trackButtonClick(buttonName: String, screenName: String) {
        logEvent("button_click", Bundle().apply {
            putString("button_name", buttonName)
            putString("screen_name", screenName)
            putLong("timestamp", System.currentTimeMillis())
        })
    }
    
    /**
     * Track login event
     */
    fun trackLogin(method: String) {
        logEvent(FirebaseAnalytics.Event.LOGIN, Bundle().apply {
            putString(FirebaseAnalytics.Param.METHOD, method)
            putLong("timestamp", System.currentTimeMillis())
        })
        setUserProperties() // Refresh user properties
    }
    
    /**
     * Track signup event
     */
    fun trackSignup(method: String) {
        logEvent(FirebaseAnalytics.Event.SIGN_UP, Bundle().apply {
            putString(FirebaseAnalytics.Param.METHOD, method)
            putLong("timestamp", System.currentTimeMillis())
        })
        setUserProperties() // Set user properties
        
        // Initialize stats node
        val user = auth.currentUser ?: return
        val initialStats = mapOf(
            "appOpens" to 1,
            "imagesCaptured" to 0,
            "filtersApplied" to 0,
            "imagesConverted" to 0,
            "imagesDeleted" to 0,
            "imagesDownloaded" to 0,
            "totalSessionTime" to 0
        )
        database.getReference("users").child(user.uid).child("stats").setValue(initialStats)
    }
    
    /**
     * Track logout event
     */
    fun trackLogout() {
        val sessionDuration = System.currentTimeMillis() - sessionStartTime
        logEvent("logout", Bundle().apply {
            putLong("session_duration_ms", sessionDuration)
            putString("session_id", sessionId)
        })
        incrementStat("totalSessionTime", sessionDuration)
    }
    
    /**
     * Track error event
     */
    fun trackError(errorType: String, errorMessage: String, screenName: String) {
        logEvent("app_error", Bundle().apply {
            putString("error_type", errorType)
            putString("error_message", errorMessage.take(100))
            putString("screen_name", screenName)
            putLong("timestamp", System.currentTimeMillis())
        })
        
        val user = auth.currentUser ?: return
        val errorData = mapOf(
            "errorType" to errorType,
            "errorMessage" to errorMessage,
            "screenName" to screenName,
            "timestamp" to System.currentTimeMillis(),
            "sessionId" to sessionId
        )
        database.getReference("users").child(user.uid).child("errors").push().setValue(errorData)
    }
    
    // ============== LEGACY METHODS ==============
    
    fun incrementAppOpens() = trackAppOpen()
    fun incrementImagesCaptured() = trackImageCaptured()
    fun incrementFiltersApplied() = trackFilterApplied("unknown", -1)
    fun incrementImagesConverted() = trackImageConverted("unknown", false)
    fun incrementImagesDeleted(count: Int = 1) = trackImageDeleted(count)
    fun incrementImagesDownloaded(count: Int = 1) = trackImageDownloaded(count)
    
    // ============== PRIVATE HELPERS ==============
    
    private fun logEvent(eventName: String, params: Bundle) {
        firebaseAnalytics?.logEvent(eventName, params)
        Log.d(TAG, "Event logged: $eventName")
    }
    
    private fun incrementStat(statName: String, amount: Long = 1) {
        val userId = auth.currentUser?.uid ?: return
        
        // In RTDB, atomic increments are done via transactions
        // Uses /users/{uid}/stats/{statName}
        val ref = database.getReference("users").child(userId).child("stats").child(statName)
        
        ref.runTransaction(object : com.google.firebase.database.Transaction.Handler {
            override fun doTransaction(currentData: com.google.firebase.database.MutableData): com.google.firebase.database.Transaction.Result {
                val currentValue = currentData.getValue(Long::class.java) ?: 0L
                currentData.value = currentValue + amount
                return com.google.firebase.database.Transaction.success(currentData)
            }
            
            override fun onComplete(error: com.google.firebase.database.DatabaseError?, committed: Boolean, currentData: com.google.firebase.database.DataSnapshot?) {
                if (error != null) {
                    Log.e(TAG, "Failed to increment stat: ${error.message}")
                }
            }
        })
        
        // Update last seen using IST
        database.getReference("users").child(userId).child("lastSeen").setValue(ISTTimestamp.now())
    }
    
    private fun getAppVersion(): String {
        return try {
            val context = appContext ?: return "unknown"
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.0"
        } catch (e: Exception) {
            "unknown"
        }
    }
    
    /**
     * Call when app goes to background or closes
     */
    fun onAppPause() {
        val sessionDuration = System.currentTimeMillis() - sessionStartTime
        logEvent("session_pause", Bundle().apply {
            putLong("session_duration_ms", sessionDuration)
            putString("session_id", sessionId)
        })
    }
    
    /**
     * Force sync (for compatibility)
     */
    fun forceSync() {
        // Firebase Analytics handles sync automatically
    }
}
