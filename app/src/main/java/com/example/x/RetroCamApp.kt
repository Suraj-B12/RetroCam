package com.example.x

import android.app.Application
import android.content.Context

/**
 * RetroCamApp - Application class for RetroCam
 * 
 * Provides global application context for managers that need it.
 */
class RetroCamApp : Application() {
    
    companion object {
        lateinit var appContext: Context
            private set
    }
    
    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
    }
}
