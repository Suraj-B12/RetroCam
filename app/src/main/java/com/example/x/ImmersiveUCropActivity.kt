package com.example.x

import android.os.Bundle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.yalantis.ucrop.UCropActivity

class ImmersiveUCropActivity : UCropActivity() {

    private fun hideSystemBars() {
        // We set this to FALSE so we can handle the insets manually with padding
        WindowCompat.setDecorFitsSystemWindows(window, false)
        
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars()) 
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        
        // Legacy Flags
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Force Padding: If nav bar is visible, we pad the content up.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            
            // Apply bottom padding matching the nav bar height
            findViewById<android.view.View>(android.R.id.content)?.setPadding(
                0, 
                0, 
                0, 
                bars.bottom
            )
            
            insets
        }

        // Post the hide call logic
        window.decorView.post { hideSystemBars() }
    }

    override fun onResume() {
        super.onResume()
        // Aggressively hide on resume
        hideSystemBars()
        
        // Re-hide after a short delay to handle any library UI transitions
        window.decorView.postDelayed({ hideSystemBars() }, 500)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }


}
