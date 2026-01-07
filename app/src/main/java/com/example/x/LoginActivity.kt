package com.example.x

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.PasswordTransformationMethod
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import android.animation.ObjectAnimator
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.example.x.CredentialsStore
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.firebase.auth.GoogleAuthProvider
import android.util.Log
import android.widget.ProgressBar

class LoginActivity : BaseActivity() {

    companion object {
        private const val TAG = "LoginActivity"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var firebaseAuth: FirebaseAuth
    private lateinit var googleSignInClient: GoogleSignInClient
    private var googleLoadingIndicator: ProgressBar? = null
    private var btnGoogle: MaterialButton? = null

    private val googleSignInLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)!!
            Log.d(TAG, "Google sign in successful, authenticating with Firebase")
            firebaseAuthWithGoogle(account.idToken!!)
        } catch (e: ApiException) {
            // Hide loading and re-enable button on error
            hideGoogleLoading()
            
            Log.e(TAG, "Google sign in failed with status code: ${e.statusCode}")
            val errorMessage = when (e.statusCode) {
                CommonStatusCodes.CANCELED -> "Sign in was cancelled"
                CommonStatusCodes.NETWORK_ERROR -> "Network error. Please check your connection"
                CommonStatusCodes.TIMEOUT -> "Sign in timed out. Please try again"
                12501 -> "Sign in was cancelled" // Sign in cancelled by user
                12502 -> "Sign in failed. Please try again" // Sign in currently in progress
                10 -> "Developer error. Check OAuth configuration" // Developer error
                else -> "Google sign in failed (${e.statusCode}): ${e.message}"
            }
            Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)



        firebaseAuth = FirebaseAuth.getInstance()

        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .build()

        googleSignInClient = GoogleSignIn.getClient(this, gso)

        val etEmail = findViewById<TextInputEditText>(R.id.etUsername)
        val etPassword = findViewById<TextInputEditText>(R.id.etPassword)
        val btnLogin = findViewById<MaterialButton>(R.id.btnLogin)
        btnGoogle = findViewById<MaterialButton>(R.id.btnGoogle)
        googleLoadingIndicator = findViewById<ProgressBar>(R.id.googleLoadingIndicator)

        etEmail.text?.clear()
        etPassword.text?.clear()

        val iconView = btnLogin.findViewById<ImageView>(com.google.android.material.R.id.icon)
        val dp = resources.displayMetrics.density
        val pushPx = 12f * dp

        btnLogin.setOnClickListener { v ->
            v.animate()
                .scaleX(0.995f)
                .scaleY(0.995f)
                .setDuration(80)
                .withEndAction {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(120)
                        .start()
                }
                .start()

            iconView?.animate()
                ?.translationXBy(pushPx)
                ?.setDuration(150)
                ?.withEndAction {
                    iconView.animate().translationX(0f).setDuration(150).start()
                }
                ?.start()

            val email = etEmail.text?.toString()?.trim() ?: ""
            val password = etPassword.text?.toString() ?: ""

            if (email.isEmpty() || password.isEmpty()) {
                showToast("Please enter both fields")
                return@setOnClickListener
            }

            btnLogin.isEnabled = false
            loginWithFirebase(email, password, etEmail, etPassword, btnLogin)
        }

        btnGoogle?.setOnClickListener {
            // Show loading and disable button
            showGoogleLoading()
            
            // Sign out first to ensure fresh account selection and avoid stale session issues
            googleSignInClient.signOut().addOnCompleteListener {
                Log.d(TAG, "Signed out from previous Google session, starting new sign in")
                val signInIntent = googleSignInClient.signInIntent
                googleSignInLauncher.launch(signInIntent)
            }
        }
        
        val btnPhone = findViewById<MaterialButton>(R.id.btnPhone)
        btnPhone?.setOnClickListener {
            val intent = Intent(this@LoginActivity, PhoneAuthActivity::class.java)
            startActivity(intent)
            overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        }
    }
    
    private fun showGoogleLoading() {
        btnGoogle?.isEnabled = false
        btnGoogle?.alpha = 0.5f
        googleLoadingIndicator?.visibility = View.VISIBLE
    }
    
    private fun hideGoogleLoading() {
        btnGoogle?.isEnabled = true
        btnGoogle?.alpha = 1f
        googleLoadingIndicator?.visibility = View.GONE
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        firebaseAuth.signInWithCredential(credential)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    Log.d(TAG, "Firebase auth with Google successful")
                    // Save Google user info to credentials store
                    val user = firebaseAuth.currentUser
                    val store = CredentialsStore.getInstance(this)
                    user?.email?.let { store.saveEmailAndPassword(it, "") }
                    store.setRemembered(true)
                    
                    // Navigate immediately to LoadingActivity
                    val intent = Intent(this@LoginActivity, LoadingActivity::class.java)
                    startActivity(intent)
                    finish()
                    overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                } else {
                    // Hide loading on error
                    hideGoogleLoading()
                    
                    Log.e(TAG, "Firebase auth with Google failed", task.exception)
                    val errorMessage = task.exception?.message ?: "Authentication Failed"
                    Toast.makeText(this, "Authentication Failed: $errorMessage", Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun loginWithFirebase(
        email: String,
        password: String,
        etEmail: TextInputEditText,
        etPassword: TextInputEditText,
        btnLogin: MaterialButton
    ) {
        firebaseAuth.signInWithEmailAndPassword(email, password)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {

                    val store = CredentialsStore.getInstance(this)
                    store.saveEmailAndPassword(email, password)
                    store.setRemembered(true)

                    mainHandler.postDelayed({
                        val intent = Intent(this@LoginActivity, LoadingActivity::class.java)
                        startActivity(intent)
                        finish()
                        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                    }, 300L)
                } else {
                    btnLogin.isEnabled = true
                    val error = when (task.exception) {
                        is FirebaseAuthInvalidUserException -> "User not found"
                        is FirebaseAuthInvalidCredentialsException -> "Incorrect password"
                        else -> task.exception?.message ?: "Login failed"
                    }
                    if (error.contains("not found", ignoreCase = true)) {
                        showErrorDialog("Signup first", "No account found with this email. Please signup first.")
                    } else if (error.contains("password", ignoreCase = true)) {
                        macShake(etPassword)
                        flashInlineMessage(etPassword, error, isPasswordField = true)
                    } else {
                        showToast(error)
                    }
                }
            }
    }

    private fun macShake(view: View) {
        view.animate().cancel()
        view.translationX = 0f

        val dp = view.resources.displayMetrics.density
        val delta = 12f * dp

        val animator = ObjectAnimator.ofFloat(
            view, "translationX",
            0f, -delta, delta, -delta / 2, delta / 2, 0f
        )

        animator.duration = 480L
        animator.interpolator = AccelerateDecelerateInterpolator()

        animator.addUpdateListener {
            if (it.currentPlayTime < 40L) {
                try {
                    view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                } catch (_: Throwable) { }
            }
        }

        animator.start()
    }

    private fun flashInlineMessage(
        et: TextInputEditText,
        message: String,
        isPasswordField: Boolean = false
    ) {
        val original = et.text?.toString() ?: ""
        val red = ContextCompat.getColor(this, android.R.color.holo_red_light)
        val white = ContextCompat.getColor(this, android.R.color.white)

        et.setText(message)
        et.setTextColor(red)
        et.transformationMethod = null
        et.isEnabled = false
        et.alpha = 1f
        hideKeyboard(et)

        mainHandler.postDelayed({
            et.animate()
                .alpha(0f)
                .setDuration(200)
                .withEndAction {
                    et.setText(original)
                    et.setTextColor(white)
                    if (isPasswordField) {
                        et.transformationMethod = PasswordTransformationMethod.getInstance()
                    }
                    et.isEnabled = true
                    et.alpha = 1f
                    et.requestFocus()
                    et.setSelection(original.length)
                    showKeyboard(et)
                }
                .start()
        }, 2000L)
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showKeyboard(target: TextInputEditText) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(target: TextInputEditText) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(target.windowToken, 0)
    }
    
    private fun showErrorDialog(title: String, message: String) {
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

