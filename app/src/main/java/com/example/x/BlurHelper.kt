package com.example.x

import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * BlurHelper - Provides real blur effects for views.
 * 
 * Uses RenderEffect on Android 12+ for true gaussian blur.
 * Falls back to alpha animation on older versions.
 */
object BlurHelper {
    
    private const val MAX_BLUR_RADIUS = 25f
    private const val ANIMATION_DURATION = 200L
    
    /**
     * Apply blur transition animation to a view.
     * Blur out → callback → Blur in
     */
    fun applyBlurTransition(
        view: View?,
        onMidpoint: () -> Unit
    ) {
        if (view == null) {
            onMidpoint()
            return
        }
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+ - Use real RenderEffect blur
            animateBlurOut(view) {
                onMidpoint()
                animateBlurIn(view)
            }
        } else {
            // Fallback - Use alpha + scale animation
            animateFadeOut(view) {
                onMidpoint()
                animateFadeIn(view)
            }
        }
    }
    
    /**
     * Animate blur OUT (0 → max blur)
     */
    private fun animateBlurOut(view: View, onComplete: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ValueAnimator.ofFloat(0f, MAX_BLUR_RADIUS).apply {
                duration = ANIMATION_DURATION
                interpolator = DecelerateInterpolator()
                addUpdateListener { animator ->
                    val radius = animator.animatedValue as Float
                    if (radius > 0.1f) {
                        view.setRenderEffect(
                            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                        )
                    }
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        onComplete()
                    }
                })
                start()
            }
        }
    }
    
    /**
     * Animate blur IN (max blur → 0)
     */
    private fun animateBlurIn(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ValueAnimator.ofFloat(MAX_BLUR_RADIUS, 0f).apply {
                duration = ANIMATION_DURATION
                interpolator = DecelerateInterpolator()
                addUpdateListener { animator ->
                    val radius = animator.animatedValue as Float
                    if (radius > 0.1f) {
                        view.setRenderEffect(
                            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                        )
                    } else {
                        view.setRenderEffect(null) // Clear blur
                    }
                }
                start()
            }
        }
    }
    
    /**
     * Fallback: Fade out animation for older devices
     */
    private fun animateFadeOut(view: View, onComplete: () -> Unit) {
        view.animate()
            .alpha(0.3f)
            .scaleX(0.97f)
            .scaleY(0.97f)
            .setDuration(ANIMATION_DURATION)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { onComplete() }
            .start()
    }
    
    /**
     * Fallback: Fade in animation for older devices
     */
    private fun animateFadeIn(view: View) {
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ANIMATION_DURATION)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }
    
    /**
     * Clear any blur effect from the view.
     */
    fun clearBlur(view: View?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view?.setRenderEffect(null)
        }
    }
}
