package com.example.x

import android.content.Intent
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.util.Log
import androidx.appcompat.app.AlertDialog

import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SignupTermsActivity : BaseActivity() {

    companion object {
        private const val TAG = "SignupTerms"
    }

    private lateinit var chkAccept: MaterialCheckBox
    private lateinit var btnAccept: MaterialButton
    
    private val database by lazy { FirebaseDatabase.getInstance() }
    private val auth by lazy { FirebaseAuth.getInstance() }
    
    // Coroutine scope for AccountGuard validation
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // We'll read these once and keep them for the "Accept" click
    private var email: String? = null
    private var password: String? = null
    private var username: String? = null
    private var isGoogleSignIn: Boolean = false
    private var isPhoneAuth: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_signup_terms)

        // Pull the data passed from previous steps
        email = intent.getStringExtra("email")
        password = intent.getStringExtra("password")
        username = intent.getStringExtra("username")
        isGoogleSignIn = intent.getBooleanExtra("isGoogleSignIn", false)
        isPhoneAuth = intent.getBooleanExtra("isPhoneAuth", false)

        // Initialize views
        chkAccept = findViewById(R.id.chkAccept)
        btnAccept = findViewById(R.id.btnAccept)
        val termsText = findViewById<TextView>(R.id.termsText)

        // Load or set terms text
        termsText.text = getString(R.string.long_terms_placeholder)
        termsText.movementMethod = ScrollingMovementMethod()

        // Initial state for button
        btnAccept.isEnabled = false
        btnAccept.alpha = 0.6f

        // Enable/disable Accept button
        chkAccept.setOnCheckedChangeListener { _, isChecked ->
            btnAccept.isEnabled = isChecked
            btnAccept.alpha = if (isChecked) 1f else 0.6f
        }

        // Accept button animation + FINALIZE user + navigation
        btnAccept.setOnClickListener { v ->
            // disable to avoid double taps
            btnAccept.isEnabled = false

            v.animate()
                .scaleX(0.995f)
                .scaleY(0.995f)
                .setDuration(80)
                .withEndAction {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(120)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                .start()

            // Animate the arrow icon on the button
            val iconView = btnAccept.findViewById<ImageView>(com.google.android.material.R.id.icon)
            val dp = resources.displayMetrics.density
            val pushPx = 10f * dp
            iconView?.animate()
                ?.translationXBy(pushPx)
                ?.setDuration(150)
                ?.withEndAction { iconView.animate().translationX(0f).setDuration(150).start() }
                ?.start()

            // Safety checks before we persist
            val e = email?.trim().orEmpty()
            val p = password.orEmpty()
            val u = username?.trim().orEmpty()

            // For Google/Phone sign-in, relaxed checks
            if ((!isGoogleSignIn && !isPhoneAuth && (e.isEmpty() || p.isEmpty())) || u.isEmpty()) {
                btnAccept.isEnabled = true
                showBlockingError(
                    title = "Missing info",
                    message = "We're missing your email, password, or username. Please go back and fill them in."
                )
                return@setOnClickListener
            }

            // CRITICAL: Check if account already exists (prevent duplicate signup)
            scope.launch {
                try {
                    val exists = withContext(Dispatchers.IO) {
                        AccountGuard.accountExists(this@SignupTermsActivity)
                    }
                    
                    if (exists) {
                        btnAccept.isEnabled = true
                        showBlockingError(
                            title = "Account already exists",
                            message = "You already have an account. Please login instead."
                        )
                        return@launch
                    }
                    
                    // Execute transaction-based signup
                    performTransactionSignup(e, p, u)
                    
                } catch (ex: Exception) {
                    Log.e(TAG, "Account check failed: ${ex.message}")
                    btnAccept.isEnabled = true
                    // On error, proceed with signup (fail open for UX)
                    performTransactionSignup(e, p, u)
                }
            }
        }
    }
    
    /**
     * Transaction-based signup with atomic username reservation.
     * 
     * Flow:
     * 1. Reserve username via transaction (abort if taken)
     * 2. Create Firebase Auth user
     * 3. Create user profile in RTDB
     * 4. On any failure: cleanup sentinel + return error
     */
    private fun performTransactionSignup(email: String, password: String, username: String) {
        val usernameLower = username.lowercase()
        val sentinelRef = database.getReference("usernames").child(usernameLower)
        
        // Step 1: Reserve username atomically via transaction
        sentinelRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                // If already taken, abort (zero-cost)
                if (currentData.value != null) {
                    return Transaction.abort()
                }
                
                // Reserve with placeholder (will be updated with real UID after auth)
                currentData.value = mapOf(
                    "reservedAt" to ISTTimestamp.now(),
                    "pending" to true
                )
                return Transaction.success(currentData)
            }
            
            override fun onComplete(error: DatabaseError?, committed: Boolean, snapshot: DataSnapshot?) {
                if (!committed || error != null) {
                    // Username was taken by race condition
                    runOnUiThread {
                        btnAccept.isEnabled = true
                        showBlockingError(
                            title = "Username taken",
                            message = "Someone just took this username. Please choose another."
                        )
                    }
                    return
                }
                
                Log.d(TAG, "Username reserved: $usernameLower")
                
                // Step 2: Create Firebase Auth user
                createAuthUser(email, password, username, usernameLower)
            }
        })
    }
    
    private fun createAuthUser(email: String, password: String, username: String, usernameLower: String) {
        val currentUser = auth.currentUser

        // Case 1: Google/Phone (Explicit flags) OR Email user already created in SignupActivity
        // If current user exists and matches the email, reuse it.
        if (isGoogleSignIn || isPhoneAuth || (currentUser != null && currentUser.email.equals(email, ignoreCase = true))) {
            val uid = currentUser?.uid
            if (uid == null) {
                // Cleanup and fail
                cleanupSentinel(usernameLower)
                runOnUiThread {
                    btnAccept.isEnabled = true
                    showBlockingError("Auth Error", "Please sign in again.")
                }
                return
            }
            // Skip to user profile creation
            createUserProfile(uid, email, username, usernameLower)
            return
        }
        
        // Case 2: Create new email/password user (only if not already logged in)
        auth.createUserWithEmailAndPassword(email, password)
            .addOnSuccessListener { result ->
                val uid = result.user?.uid
                if (uid == null) {
                    cleanupSentinel(usernameLower)
                    runOnUiThread {
                        btnAccept.isEnabled = true
                        showBlockingError("Auth Error", "Failed to create account.")
                    }
                    return@addOnSuccessListener
                }
                
                Log.d(TAG, "Auth user created: $uid")
                createUserProfile(uid, email, username, usernameLower)
            }
            .addOnFailureListener { exception ->
                // Cleanup sentinel
                cleanupSentinel(usernameLower)
                
                val message = when {
                    exception.message?.contains("email address is already") == true -> 
                        "This email is already registered. Please log in instead."
                    exception.message?.contains("weak password") == true ->
                        "Please use a stronger password."
                    else -> exception.message ?: "Failed to create account."
                }
                
                runOnUiThread {
                    btnAccept.isEnabled = true
                    showBlockingError("Account Error", message)
                }
            }
    }
    
    private fun createUserProfile(authUid: String, email: String, username: String, usernameLower: String) {
        val now = ISTTimestamp.now()
        val userId = ISTTimestamp.generateUserId(username) // user_john_doe
        
        // User profile data (human-readable schema)
        val userData = hashMapOf<String, Any>(
            "uid" to userId,
            "authUid" to authUid, // Firebase Auth UID for authentication
            "username" to username,
            "usernameLower" to usernameLower,
            "email" to email,
            "phone" to (auth.currentUser?.phoneNumber ?: ""),
            "profilePicture" to "",
            "authMethod" to when {
                isPhoneAuth -> "phone"
                isGoogleSignIn -> "google"
                else -> "email"
            },
            "createdAtIST" to ISTTimestamp.formatISO(now),
            "lastSeenIST" to ISTTimestamp.formatISO(now),
            "version" to 1,
            "stats" to hashMapOf(
                "totalPosts" to 0,
                "totalLikes" to 0,
                "totalLikesGiven" to 0,
                "totalCommentsReceived" to 0,
                "totalCommentsGiven" to 0
            )
        )
        
        // Create user node with human-readable ID: /users/user_{username}
        // AND create lookup entry: /user_lookups/{authUid} -> { userId: ... }
        // AND create auth_state entry for account status
        val updates = hashMapOf<String, Any>(
            "/users/$userId" to userData,
            "/user_lookups/$authUid" to mapOf("userId" to userId),
            "/auth_state/$userId" to mapOf(
                "status" to "ACTIVE",
                "createdAtIST" to ISTTimestamp.formatISO(now),
                "lastUpdatedIST" to ISTTimestamp.formatISO(now)
            )
        )

        database.reference.updateChildren(updates)
            .addOnSuccessListener {
                Log.d(TAG, "User profile and lookup created: $userId")
                
                // CRITICAL: Set displayName in FirebaseAuth for SocialManager fallback
                val profileUpdates = com.google.firebase.auth.UserProfileChangeRequest.Builder()
                    .setDisplayName(username)
                    .build()
                auth.currentUser?.updateProfile(profileUpdates)
                    ?.addOnSuccessListener {
                        Log.d(TAG, "FirebaseAuth displayName set to: $username")
                    }
                    ?.addOnFailureListener { e ->
                        Log.w(TAG, "Failed to set displayName: ${e.message}")
                    }
                
                // Finalize sentinel with human-readable UID
                finalizeSentinel(usernameLower, userId)
                
                // Save locally (store human-readable ID)
                saveLocalCredentials(email, username, userId)
                
                // Navigate to onboarding
                runOnUiThread {
                    val intent = Intent(this@SignupTermsActivity, OnboardingActivity::class.java)
                    startActivity(intent)
                    finish()
                    overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                }
            }
            .addOnFailureListener { error ->
                Log.e(TAG, "Failed to create profile: ${error.message}")
                // Cleanup: delete auth user + sentinel
                auth.currentUser?.delete()
                cleanupSentinel(usernameLower)
                
                runOnUiThread {
                    btnAccept.isEnabled = true
                    showBlockingError("Profile Error", "Failed to create profile. Please try again.")
                }
            }
    }
    
    private fun finalizeSentinel(usernameLower: String, userId: String) {
        database.getReference("usernames").child(usernameLower).setValue(
            mapOf(
                "uid" to userId,
                "createdAtIST" to ISTTimestamp.formatISO(),
                "pending" to false
            )
        )
    }
    
    private fun cleanupSentinel(usernameLower: String) {
        database.getReference("usernames").child(usernameLower).removeValue()
        Log.d(TAG, "Cleaned up sentinel: $usernameLower")
    }
    
    private fun saveLocalCredentials(email: String, username: String, userId: String) {
        try {
            val store = CredentialsStore.getInstance(this)
            
            if (!isPhoneAuth && email.isNotEmpty()) {
                store.saveEmailAndPassword(email, password ?: "")
                store.addUsedEmail(email)
            }
            
            store.saveUsername(username)
            store.setAcceptedTerms(true)
            store.setRemembered(true)
            store.addUsedUsername(username)
            
            // Store human-readable user ID
            getSharedPreferences("user_session", MODE_PRIVATE)
                .edit()
                .putString("user_id", userId)
                .apply()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save local credentials", e)
        }
    }

    private fun showBlockingError(title: String, message: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_error, null)
        
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        val dialogTitle = dialogView.findViewById<android.widget.TextView>(R.id.dialogTitle)
        val dialogMessage = dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage)
        val btnOk = dialogView.findViewById<android.widget.TextView>(R.id.btnOk)
        
        dialogTitle.text = title
        dialogMessage.text = message
        
        btnOk.setOnClickListener {
            dialog.dismiss()
        }
        
        dialog.show()
    }
}
