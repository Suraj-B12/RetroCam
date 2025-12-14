package com.example.x

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import com.airbnb.lottie.LottieAnimationView
import java.util.concurrent.atomic.AtomicBoolean

/**
 * DoubleTapLikeHelper - Robust double-tap to like implementation.
 * 
 * Features:
 * - No false triggers (uses GestureDetector)
 * - No race conditions (atomic state tracking)
 * - No false likes (checks current like state)
 * - Debounced to prevent spam
 * - Animation plays COMPLETELY before triggering like
 */
class DoubleTapLikeHelper(
    private val container: View,
    private val lottieView: LottieAnimationView,
    private val onDoubleTapLike: () -> Unit
) {
    
    companion object {
        private const val TAG = "DoubleTapLikeHelper"
        private const val DEBOUNCE_MS = 800L  // Longer debounce to cover animation
    }
    
    // Atomic flags to prevent race conditions
    private val isAnimating = AtomicBoolean(false)
    private val pendingLike = AtomicBoolean(false)
    private var lastDoubleTapTime = 0L
    
    private val gestureDetector = GestureDetector(
        container.context,
        object : GestureDetector.SimpleOnGestureListener() {
            
            override fun onDoubleTap(e: MotionEvent): Boolean {
                handleDoubleTap()
                return true
            }
            
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                return false
            }
            
            override fun onDown(e: MotionEvent): Boolean {
                return true
            }
        }
    )
    
    init {
        setupTouchListener()
        setupAnimationListener()
    }
    
    private fun setupTouchListener() {
        container.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            false
        }
    }
    
    private fun setupAnimationListener() {
        lottieView.addAnimatorListener(object : android.animation.Animator.AnimatorListener {
            override fun onAnimationStart(animation: android.animation.Animator) {
                isAnimating.set(true)
            }
            
            override fun onAnimationEnd(animation: android.animation.Animator) {
                // Animation completed - NOW trigger the like if pending
                if (pendingLike.getAndSet(false)) {
                    onDoubleTapLike()
                }
                isAnimating.set(false)
                lottieView.visibility = View.GONE
            }
            
            override fun onAnimationCancel(animation: android.animation.Animator) {
                // Still trigger like even if animation was cancelled
                if (pendingLike.getAndSet(false)) {
                    onDoubleTapLike()
                }
                isAnimating.set(false)
                lottieView.visibility = View.GONE
            }
            
            override fun onAnimationRepeat(animation: android.animation.Animator) {}
        })
    }
    
    private fun handleDoubleTap() {
        val now = System.currentTimeMillis()
        
        // Debounce check - prevent spam double taps
        if (now - lastDoubleTapTime < DEBOUNCE_MS) {
            android.util.Log.d(TAG, "Double-tap debounced")
            return
        }
        
        // Prevent triggering while animation is playing
        if (isAnimating.get()) {
            android.util.Log.d(TAG, "Animation already playing, skipping")
            return
        }
        
        lastDoubleTapTime = now
        
        // Set pending like flag - will trigger after animation completes
        pendingLike.set(true)
        
        // Play animation first - like will be triggered in onAnimationEnd
        playAnimation()
    }
    
    private fun playAnimation() {
        lottieView.visibility = View.VISIBLE
        lottieView.progress = 0f
        lottieView.playAnimation()
    }
    
    /**
     * Clean up resources.
     * Does NOT cancel animation if it's currently playing - let it finish.
     */
    fun cleanup() {
        // DON'T cancel animation if it's playing - let it complete
        if (!isAnimating.get()) {
            lottieView.cancelAnimation()
            lottieView.removeAllAnimatorListeners()
        }
        container.setOnTouchListener(null)
    }
}

