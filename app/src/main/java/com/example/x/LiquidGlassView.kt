package com.example.x

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout

/**
 * LiquidGlassView - Apple-style frosted glass effect with real-time blur.
 * 
 * Features:
 * - Outer glow (doesn't overlap children)
 * - Frosted glass background
 * - Top specular highlight
 * - Premium thin border
 */
class LiquidGlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    
    private var cornerRadius = 35f * resources.displayMetrics.density
    private val glassRect = RectF()
    private val clipPath = Path()
    
    // Glass colors - Apple-like subtle tint
    private val glassColor = Color.argb(160, 35, 35, 35)  // Slightly more opaque
    private val borderColor = Color.argb(50, 255, 255, 255)
    private val glowColor = Color.argb(15, 255, 255, 255)  // Very subtle outer glow
    
    init {
        setWillNotDraw(false)
        
        // IMPORTANT: Don't clip children, but clip our own drawing to the rounded rect
        clipChildren = false
        clipToPadding = false
        
        // Enable hardware acceleration
        setLayerType(LAYER_TYPE_HARDWARE, null)
        
        // Glass background
        glassPaint.color = glassColor
        glassPaint.style = Paint.Style.FILL
        
        // Border
        borderPaint.color = borderColor
        borderPaint.style = Paint.Style.STROKE
        borderPaint.strokeWidth = 1f * resources.displayMetrics.density
        
        // Outer glow - very subtle, outside the view
        glowPaint.color = glowColor
        glowPaint.style = Paint.Style.STROKE
        glowPaint.strokeWidth = 4f * resources.displayMetrics.density
    }
    
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        
        glassRect.set(0f, 0f, w.toFloat(), h.toFloat())
        
        // Create clip path for rounded corners
        clipPath.reset()
        clipPath.addRoundRect(glassRect, cornerRadius, cornerRadius, Path.Direction.CW)
        
        // Highlight gradient (top light reflection)
        highlightPaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.25f,
            intArrayOf(
                Color.argb(40, 255, 255, 255),
                Color.argb(10, 255, 255, 255),
                Color.argb(0, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    
    override fun dispatchDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        
        // 1. Draw glass background (before children)
        canvas.drawRoundRect(0f, 0f, w, h, cornerRadius, cornerRadius, glassPaint)
        
        // 2. Draw top highlight (subtle light reflection)
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(0f, 0f, w, h * 0.25f, highlightPaint)
        canvas.restore()
        
        // 3. Draw children (nav items, pill, etc.)
        super.dispatchDraw(canvas)
        
        // 4. Draw border AFTER children (on top)
        canvas.drawRoundRect(
            borderPaint.strokeWidth / 2,
            borderPaint.strokeWidth / 2,
            w - borderPaint.strokeWidth / 2,
            h - borderPaint.strokeWidth / 2,
            cornerRadius, cornerRadius,
            borderPaint
        )
    }
    
    /**
     * Apply blur effect to content behind this view.
     */
    fun applyBlurToView(targetView: View, radius: Float = 25f) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            targetView.setRenderEffect(
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            )
        }
    }
    
    /**
     * Remove blur effect from view.
     */
    fun removeBlurFromView(targetView: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            targetView.setRenderEffect(null)
        }
    }
    
    companion object {
        private const val TAG = "LiquidGlassView"
    }
}
