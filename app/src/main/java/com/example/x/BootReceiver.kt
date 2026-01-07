package com.example.x

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * BootReceiver - Handles device boot events
 * 
 * OneSignal SDK handles its own push notification persistence automatically.
 * This receiver is kept for any future boot-time logic.
 */
class BootReceiver : BroadcastReceiver() {
    
    companion object {
        private const val TAG = "BootReceiver"
    }
    
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.d(TAG, "Device booted - OneSignal handles push notification persistence automatically")
            // OneSignal SDK automatically re-registers for push notifications after boot
            // No manual worker scheduling needed
        }
    }
}
