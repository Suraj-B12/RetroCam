package com.example.x

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.auth.FirebaseAuth

/**
 * BootReceiver - Reschedules background workers after device reboot
 * 
 * WorkManager persists work across reboots, but this ensures
 * workers are explicitly re-scheduled when device boots.
 */
class BootReceiver : BroadcastReceiver() {
    
    companion object {
        private const val TAG = "BootReceiver"
    }
    
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.d(TAG, "Device booted - checking if user is logged in")
            
            // Only schedule workers if user is logged in
            if (FirebaseAuth.getInstance().currentUser != null) {
                LikeCheckWorker.schedule(context)
                CommentCheckWorker.schedule(context)
                NotificationWorker.schedule(context)
                Log.d(TAG, "Workers rescheduled after boot")
            }
        }
    }
}
