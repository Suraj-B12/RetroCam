package com.example.x

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * LoadingActivity - Entry point with AccountGuard validation.
 * 
 * Flow:
 * 1. Show loading animation
 * 2. Run AccountGuard.validate()
 * 3. Route based on AccountState:
 *    - Valid → DashboardActivity
 *    - NoAuth → LoginActivity
 *    - IncompleteSignup → SignupTermsActivity
 *    - SyncRequired → sync, then retry validation
 *    - Error → show error, go to MainActivity
 */
class LoadingActivity : BaseActivity() {

    companion object {
        private const val TAG = "LoadingActivity"
    }

    private val LOADING_DURATION_MS = 1800L
    private val handler = Handler(Looper.getMainLooper())
    private var progressAnimator: ValueAnimator? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    
    private var validationStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            setContentView(R.layout.activity_loading)
            Log.d(TAG, "Layout loaded")
            
            // Initialize analytics
            AnalyticsManager.initialize(this)
            AnalyticsManager.trackScreenView("Loading", "LoadingActivity")

            // Find views
            val topMessage = findViewById<TextView>(R.id.topMessage)
            val titleRetro = findViewById<TextView>(R.id.titleRetro)
            val titleCam = findViewById<TextView>(R.id.titleCam)
            val loadingBar = findViewById<ProgressBar>(R.id.loadingBar)
            val fadeOverlay = findViewById<View>(R.id.fadeOverlay)

            if (topMessage == null || titleRetro == null || titleCam == null ||
                loadingBar == null || fadeOverlay == null) {
                Log.e(TAG, "Views null, running validation")
                runValidation()
                return
            }

            // Initial setup
            topMessage.alpha = 0f
            titleRetro.alpha = 0f
            titleCam.alpha = 0f
            loadingBar.progress = 0
            fadeOverlay.alpha = 0f

            // Animate elements
            topMessage.animate()
                .alpha(1f)
                .setDuration(500L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            titleRetro.animate()
                .alpha(1f)
                .setDuration(600L)
                .setStartDelay(200L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            titleCam.animate()
                .alpha(1f)
                .setDuration(600L)
                .setStartDelay(300L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            // Start progress animation
            handler.postDelayed({
                animateProgressBar(loadingBar)
            }, 400L)

            // Start validation concurrently (will complete before or after animation)
            runValidation()

        } catch (e: Exception) {
            Log.e(TAG, "Error in onCreate: ${e.message}", e)
            runValidation()
        }
    }

    private fun runValidation() {
        if (validationStarted) return
        validationStarted = true
        
        scope.launch {
            try {
                Log.d(TAG, "Starting AccountGuard validation")
                
                val state = withContext(Dispatchers.IO) {
                    AccountGuard.validate(this@LoadingActivity)
                }
                
                Log.d(TAG, "Validation result: $state")
                
                when (state) {
                    is AccountGuard.AccountState.Valid -> {
                        // Request notification permission for Android 13+
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != 
                                android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
                            }
                        }
                        
                        // Schedule background workers for like checks and reminders
                        try {
                            LikeCheckWorker.schedule(this@LoadingActivity)
                            NotificationWorker.schedule(this@LoadingActivity)
                            Log.d(TAG, "Background workers scheduled successfully")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to schedule background workers: ${e.message}", e)
                        }
                        
                        // Wait for animation to complete, then navigate
                        handler.postDelayed({
                            navigateTo(DashboardActivity::class.java)
                        }, LOADING_DURATION_MS)
                    }
                    
                    is AccountGuard.AccountState.NoAuth -> {
                        // No auth - go to login immediately
                        navigateTo(LoginActivity::class.java)
                    }
                    
                    is AccountGuard.AccountState.Blocked -> {
                        // Account is suspended/banned - show error and go to login
                        showError("Account ${state.status.lowercase()}. Contact support.")
                        com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
                        navigateTo(LoginActivity::class.java)
                    }
                    
                    is AccountGuard.AccountState.IncompleteSignup -> {
                        // Auth exists but no RTDB user - need username first
                        Log.d(TAG, "Incomplete signup, redirecting to username screen")
                        val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                        navigateTo(SignupUsernameActivity::class.java, extras = mapOf(
                            "email" to (user?.email ?: ""),
                            "password" to "",
                            "isGoogleSignIn" to (user?.providerData?.any { it.providerId == "google.com" } ?: false),
                            "isPhoneAuth" to (user?.providerData?.any { it.providerId == "phone" } ?: false)
                        ))
                    }
                    
                    is AccountGuard.AccountState.SyncRequired -> {
                        // Sync Room and retry
                        Log.d(TAG, "Sync required for: ${state.userId}")
                        val synced = withContext(Dispatchers.IO) {
                            AccountGuard.syncUser(this@LoadingActivity, state.userId)
                        }
                        
                        if (synced) {
                            // Retry validation
                            val retryState = withContext(Dispatchers.IO) {
                                AccountGuard.validate(this@LoadingActivity)
                            }
                            
                            if (retryState is AccountGuard.AccountState.Valid) {
                                handler.postDelayed({
                                    navigateTo(DashboardActivity::class.java)
                                }, LOADING_DURATION_MS)
                            } else {
                                showError("Account sync failed")
                                navigateTo(MainActivity::class.java)
                            }
                        } else {
                            showError("Unable to sync account")
                            navigateTo(MainActivity::class.java)
                        }
                    }
                    
                    is AccountGuard.AccountState.Error -> {
                        showError(state.message)
                        navigateTo(MainActivity::class.java)
                    }
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Validation error: ${e.message}", e)
                showError("Authentication error")
                navigateTo(MainActivity::class.java)
            }
        }
    }

    private fun animateProgressBar(progressBar: ProgressBar) {
        progressAnimator = ValueAnimator.ofInt(0, 100).apply {
            duration = LOADING_DURATION_MS - 400L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                progressBar.progress = animator.animatedValue as Int
            }
            start()
        }
    }

    private fun navigateTo(activityClass: Class<*>, extras: Map<String, Any> = emptyMap()) {
        try {
            val intent = Intent(this@LoadingActivity, activityClass)
            extras.forEach { (key, value) ->
                when (value) {
                    is Boolean -> intent.putExtra(key, value)
                    is String -> intent.putExtra(key, value)
                    is Int -> intent.putExtra(key, value)
                }
            }
            startActivity(intent)
            finish()
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        } catch (e: Exception) {
            Log.e(TAG, "Navigation error: ${e.message}")
            finish()
        }
    }
    
    private fun showError(message: String) {
        handler.post {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        progressAnimator?.cancel()
    }
}
