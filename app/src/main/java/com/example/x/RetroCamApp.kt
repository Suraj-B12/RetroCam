package com.example.x

import android.app.Application
import android.content.Context
import android.util.Log
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel

/**
 * RetroCamApp - Application class for RetroCam
 * 
 * Provides global application context for managers that need it.
 * Initializes OneSignal for push notifications.
 */
class RetroCamApp : Application() {
    
    companion object {
        private const val TAG = "RetroCamApp"
        lateinit var appContext: Context
            private set
    }
    
    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        
        // Initialize OneSignal Push Notifications
        initOneSignal()
    }
    
    private fun initOneSignal() {
        // Verbose logging for debugging (remove in production)
        OneSignal.Debug.logLevel = LogLevel.VERBOSE
        
        // Initialize with App ID from BuildConfig (loaded from secrets.properties)
        val appId = BuildConfig.ONESIGNAL_APP_ID
        if (appId.isNotEmpty()) {
            OneSignal.initWithContext(this, appId)
            Log.d(TAG, "OneSignal initialized with App ID")
            
            // Note: Removed foreground notification listener to allow background notifications
            // OneSignal will now display all notifications automatically in both foreground and background
            // If sender suppression is needed, implement server-side by excluding sender's player ID
        } else {
            Log.e(TAG, "OneSignal App ID not found in secrets.properties")
        }
    }
}
