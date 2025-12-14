package com.example.x

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import kotlin.math.abs
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    // UI/fade constants
    private val MAIN_FADE_DELAY_MS = 200L
    private val MAIN_FADE_DURATION_MS = 800L
    private val BUTTON_SCALE_FROM = 0.95f
    private val BUTTON_SCALE_TO = 1f

    // Stories auto-advance (7 seconds)
    private val STORY_DURATION_MS = 7_000L
    private val handler = Handler(Looper.getMainLooper())
    private var storyRunnable: Runnable? = null
    private var isUserTouchingStories = false

    // Scale effect constants
    private val CENTER_SCALE = 1.08f
    private val SIDE_SCALE = 0.92f

    private lateinit var recycler: RecyclerView
    private lateinit var storyAdapter: StoryAdapter
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var snapHelper: LinearSnapHelper
    private var currentAnimator: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Full screen immersive mode
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        
        setContentView(R.layout.activity_main)

        // UI elements
        val mainContent = findViewById<View>(R.id.mainContent)
        val titleContainer = findViewById<View>(R.id.titleContainer)
        val continueCard = findViewById<MaterialCardView>(R.id.continueButtonContainer)
        val arrowIcon = findViewById<ImageView>(R.id.arrowIcon)
        val newHereCard = findViewById<MaterialCardView>(R.id.newHereButtonContainer)
        val newHereArrow = findViewById<ImageView>(R.id.newHereArrow)

        // Initial visibility setup
        mainContent.alpha = 0f
        titleContainer.alpha = 0f
        continueCard.alpha = 0f
        newHereCard.alpha = 0f
        continueCard.scaleX = BUTTON_SCALE_FROM
        continueCard.scaleY = BUTTON_SCALE_FROM
        newHereCard.scaleX = BUTTON_SCALE_FROM
        newHereCard.scaleY = BUTTON_SCALE_FROM

        // Fade-in animation sequence
        mainContent.postDelayed({
            titleContainer.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(MAIN_FADE_DURATION_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()

            continueCard.animate()
                .alpha(1f)
                .scaleX(BUTTON_SCALE_TO)
                .scaleY(BUTTON_SCALE_TO)
                .setDuration(MAIN_FADE_DURATION_MS)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()

            newHereCard.animate()
                .alpha(1f)
                .scaleX(BUTTON_SCALE_TO)
                .scaleY(BUTTON_SCALE_TO)
                .setDuration(MAIN_FADE_DURATION_MS)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()

            mainContent.animate()
                .alpha(1f)
                .setDuration(MAIN_FADE_DURATION_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }, MAIN_FADE_DELAY_MS)

        // === Button actions ===
        // Continue → either LoadingActivity (if remembered) or LoginActivity
        setupContinueButtonWithRememberedCheck(continueCard, arrowIcon)

        // New Here → SignupActivity
        setupButtonWithArrow(newHereCard, newHereArrow) {
            val intent = Intent(this@MainActivity, SignupActivity::class.java)
            startActivity(intent)
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        }

        // === Stories carousel setup ===
        recycler = findViewById(R.id.storyRecycler)
        layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        recycler.layoutManager = layoutManager

        val storyList = listOf(
            Story("Daguerreotype", "Before Polaroid, photography was a slow art. The daguerreotype, invented in 1839, required long exposure times and complex chemical processing — no instant gratification yet."),
            Story("Edwin Land", "In 1947, inventor Edwin L. Land amazed the world by producing a finished photograph in under 60 seconds. His daughter's innocent question — 'Why can't I see it now?' — sparked the invention of Polaroid."),
            Story("Land Camera (1948)", "Polaroid's Model 95, released in 1948, was the first consumer instant camera. It sold out within minutes in Boston — people had never seen a picture develop before their eyes."),
            Story("Instant Revolution", "Polaroid turned photography into magic. Families, travelers, and artists could capture a moment, shake the photo, and watch their memories appear like alchemy."),
            Story("SX-70 (1972)", "The SX-70 was a game changer — a folding, SLR instant camera that developed photos without needing to peel apart film. Sleek, futuristic, and iconic."),
            Story("Polaroid Art Movement", "Artists like Andy Warhol and Robert Mapplethorpe fell in love with Polaroid. Instant film became a new artistic medium — raw, experimental, and personal."),
            Story("White Frame Legacy", "The white frame around Polaroid prints wasn't just aesthetic — it protected chemicals, provided a space to write notes, and became a design icon recognized worldwide."),
            Story("SX-70 Film Chemistry", "Polaroid film was a marvel of science — over 17 chemical layers that reacted in precise sequence to form an image, self-developing like a living photograph."),
            Story("Polaroid Originals", "After Polaroid's bankruptcy in 2008, fans revived it under the name 'Impossible Project.' By 2017, they rebranded as Polaroid Originals — keeping instant film alive."),
            Story("Instant Gratification", "Polaroids were the first true form of instant content — decades before social media. Each photo was physical, unedited, and truly one of a kind.")
        )

        storyAdapter = StoryAdapter(storyList)
        recycler.adapter = storyAdapter
        snapHelper = LinearSnapHelper()
        snapHelper.attachToRecyclerView(recycler)

        recycler.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyScaleToChildren() }

        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                applyScaleToChildren()
            }

            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val centerView = snapHelper.findSnapView(layoutManager)
                    val pos = centerView?.let { layoutManager.getPosition(it) }
                        ?: layoutManager.findFirstVisibleItemPosition()
                    if (pos != RecyclerView.NO_POSITION) startProgressForPosition(pos)
                    centerView?.let { animateScaleView(it, CENTER_SCALE) }
                } else {
                    stopProgressForAll()
                }
            }
        })

        recycler.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    isUserTouchingStories = true
                    stopStoryAutoAdvance()
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isUserTouchingStories = false
                    scheduleStoryAutoAdvance()
                }
            }
            false
        }

        storyRunnable = Runnable {
            if (!isUserTouchingStories && storyAdapter.itemCount > 0) {
                val centerView = snapHelper.findSnapView(layoutManager)
                val current =
                    centerView?.let { layoutManager.getPosition(it) }
                        ?: layoutManager.findFirstVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: 0
                val next = (current + 1) % storyAdapter.itemCount
                recycler.smoothScrollToPosition(next)
                startProgressForPosition(next)
            }
            scheduleStoryAutoAdvance()
        }

        recycler.post {
            val centerView = snapHelper.findSnapView(layoutManager)
            val startPos =
                centerView?.let { layoutManager.getPosition(it) }
                    ?: layoutManager.findFirstVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: 0
            startProgressForPosition(startPos)
            applyScaleToChildren()
            scheduleStoryAutoAdvance()
        }
    }

    /** Continue button: go to LoadingActivity (if remembered) or LoginActivity */
    private fun setupContinueButtonWithRememberedCheck(card: MaterialCardView, arrow: ImageView) {
        val dp = resources.displayMetrics.density
        val pushPx = 12f * dp

        // press-scale feedback
        card.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(120).setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }

        // arrow animation + navigation logic
        card.setOnClickListener {
            arrow.animate()
                .translationXBy(pushPx)
                .setDuration(150)
                .withEndAction {
                    arrow.animate()
                        .translationX(0f)
                        .setDuration(150)
                        .withEndAction {
                            // AFTER arrow finishes decide where to go
                            val store = CredentialsStore.getInstance(this@MainActivity)
                            val savedEmail = store.getEmail()
                            val savedUsername = store.getUsername()
                            val remembered = store.isRemembered()

                            // Debug logging
                            android.util.Log.d("MainActivity", "savedEmail: $savedEmail")
                            android.util.Log.d("MainActivity", "savedUsername: $savedUsername")
                            android.util.Log.d("MainActivity", "remembered: $remembered")

                            if (remembered && (!savedEmail.isNullOrEmpty() || !savedUsername.isNullOrEmpty())) {
                                // remembered → go to LoadingActivity
                                android.util.Log.d("MainActivity", "Going to LoadingActivity")
                                val intent = Intent(this@MainActivity, LoadingActivity::class.java)
                                startActivity(intent)
                                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                                finish()
                            } else {
                                // Not remembered -> go to LoginActivity
                                android.util.Log.d("MainActivity", "Going to LoginActivity")
                                val intent = Intent(this@MainActivity, LoginActivity::class.java)
                                startActivity(intent)
                                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                            }
                        }
                        .start()
                }
                .start()
        }
    }

    /** Shared animation for both Continue and New Here buttons (used for "New Here") */
    private fun setupButtonWithArrow(card: MaterialCardView, arrow: ImageView, onComplete: () -> Unit) {
        val dp = resources.displayMetrics.density
        val pushPx = 12f * dp

        // press-scale feedback
        card.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(120).setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }

        // unified arrow animation + click logic
        card.setOnClickListener {
            arrow.animate()
                .translationXBy(pushPx)
                .setDuration(150)
                .withEndAction {
                    arrow.animate()
                        .translationX(0f)
                        .setDuration(150)
                        .withEndAction { onComplete() }
                        .start()
                }
                .start()
        }
    }

    // === Story scaling and progress animation ===
    private fun applyScaleToChildren() {
        val centerX = (recycler.left + recycler.right) / 2f
        val halfWidth = recycler.width / 2f

        for (i in 0 until recycler.childCount) {
            val child = recycler.getChildAt(i)
            val childCenterX = (child.left + child.right) / 2f
            val dist = abs(centerX - childCenterX)
            val norm = min(1f, dist / halfWidth)
            val scale = CENTER_SCALE - (CENTER_SCALE - SIDE_SCALE) * norm
            child.scaleX = scale
            child.scaleY = scale
        }
    }

    private fun animateScaleView(view: View, target: Float) {
        view.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(180)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun startProgressForPosition(position: Int) {
        stopProgressForAll()
        val holder = recycler.findViewHolderForAdapterPosition(position) as? StoryAdapter.StoryVH
        holder?.let {
            it.progress.max = 100
            it.progress.progress = 0
            currentAnimator = ValueAnimator.ofInt(0, 100).apply {
                duration = STORY_DURATION_MS
                addUpdateListener { a -> it.progress.progress = a.animatedValue as Int }
                start()
            }
        }
    }

    private fun stopProgressForAll() {
        currentAnimator?.cancel()
        currentAnimator = null
    }

    private fun scheduleStoryAutoAdvance() {
        stopStoryAutoAdvance()
        storyRunnable?.let { handler.postDelayed(it, STORY_DURATION_MS) }
    }

    private fun stopStoryAutoAdvance() {
        storyRunnable?.let { handler.removeCallbacks(it) }
    }

    override fun onResume() {
        super.onResume()
        scheduleStoryAutoAdvance()
    }

    override fun onPause() {
        super.onPause()
        stopStoryAutoAdvance()
        stopProgressForAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopStoryAutoAdvance()
        currentAnimator?.cancel()
    }
    
    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}