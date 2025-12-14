package com.example.x

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.max

class SplashActivity : AppCompatActivity() {

    private val PROGRESS_DURATION_MS = 1200L   // Reduced for faster startup
    private val ZOOM_DURATION_MS = 450L        // zoom duration
    private val OVERLAY_FADE_IN_MS = 200L      // overlay fade duration
    private val CUSHION = 10f                  // extra scale to ensure full coverage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Full screen immersive mode from start
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        
        setContentView(R.layout.activity_splash)

        val root = findViewById<View>(R.id.splashRoot)
        val titleContainer = findViewById<View>(R.id.titleContainer) // updated id
        val progressBar = findViewById<ProgressBar>(R.id.loadingBar)
        val overlay = findViewById<View>(R.id.fadeOverlay)

        // Progress animator
        val progressAnimator = ValueAnimator.ofInt(0, 100).apply {
            duration = PROGRESS_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                progressBar.progress = animation.animatedValue as Int
            }
        }

        progressAnimator.addListener(object : android.animation.Animator.AnimatorListener {
            override fun onAnimationStart(animation: android.animation.Animator) {}
            override fun onAnimationCancel(animation: android.animation.Animator) {}
            override fun onAnimationRepeat(animation: android.animation.Animator) {}

            override fun onAnimationEnd(animation: android.animation.Animator) {
                // Start zoom after progress completes
                root.post {
                    // ensure the container is measured before using width/height
                    titleContainer.post {
                        // set pivot to center of the container
                        titleContainer.pivotX = titleContainer.width / 2f
                        titleContainer.pivotY = titleContainer.height / 2f

                        // compute scale to cover whole screen (with cushion)
                        val scaleX = (root.width.toFloat() * CUSHION) / titleContainer.width.toFloat()
                        val scaleY = (root.height.toFloat() * CUSHION) / titleContainer.height.toFloat()
                        val targetScale = max(scaleX, scaleY)

                        // animate scale (no fade on title)
                        titleContainer.animate()
                            .scaleX(targetScale)
                            .scaleY(targetScale)
                            .setDuration(ZOOM_DURATION_MS)
                            .setInterpolator(AccelerateInterpolator())
                            .withEndAction {
                                // after zoom, fade overlay then start main
                                overlay.animate()
                                    .alpha(1f)
                                    .setDuration(OVERLAY_FADE_IN_MS)
                                    .setInterpolator(DecelerateInterpolator())
                                    .withEndAction {
                                        startActivity(Intent(this@SplashActivity, MainActivity::class.java))
                                        overridePendingTransition(0, 0)
                                        finish()
                                    }
                                    .start()
                            }
                            .start()
                    }
                }
            }
        })

        // start the progress animation
        progressAnimator.start()
    }
}
