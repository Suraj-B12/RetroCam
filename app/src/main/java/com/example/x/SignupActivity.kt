package com.example.x

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.PasswordTransformationMethod
import android.util.Patterns
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import android.animation.ObjectAnimator
import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.firebase.auth.GoogleAuthProvider
import android.util.Log
import android.widget.ProgressBar

class SignupActivity : BaseActivity() {

    companion object {
        private const val TAG = "SignupActivity"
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
        setContentView(R.layout.activity_signup_first)

        firebaseAuth = FirebaseAuth.getInstance()

        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .build()

        googleSignInClient = GoogleSignIn.getClient(this, gso)

        val btnContinue = findViewById<MaterialButton>(R.id.btnContinue)
        btnGoogle = findViewById<MaterialButton>(R.id.btnGoogleSignup)
        val emailField = findViewById<TextInputEditText>(R.id.etSignupEmail)
        val passwordField = findViewById<TextInputEditText>(R.id.etSignupPassword)
        googleLoadingIndicator = findViewById<ProgressBar>(R.id.googleLoadingIndicator)

        emailField.text?.clear()
        passwordField.text?.clear()

        btnContinue.setOnClickListener { v ->
            val email = emailField.text?.toString()?.trim().orEmpty()
            val password = passwordField.text?.toString().orEmpty()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Please enter your email and password", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (!isValidEmail(email)) {
                macShake(emailField)
                flashInlineMessage(emailField, "Invalid email")
                return@setOnClickListener
            }

            if (!isValidPassword(password)) {
                macShake(passwordField)
                flashInlineMessage(
                    passwordField,
                    "Needs 1 uppercase, 1 number, 1 symbol",
                    isPasswordField = true
                )
                return@setOnClickListener
            }

            btnContinue.isEnabled = false
            animateButton(v as MaterialButton, btnContinue, email, password)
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

        val btnPhone = findViewById<MaterialButton>(R.id.btnPhoneSignup)
        btnPhone?.setOnClickListener {
            val intent = Intent(this@SignupActivity, PhoneAuthActivity::class.java)
            intent.putExtra("isSignup", true)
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
                    val user = firebaseAuth.currentUser
                    val intent = Intent(this@SignupActivity, SignupUsernameActivity::class.java)
                    // Pass Google user email and flag indicating this is a Google sign-in
                    intent.putExtra("email", user?.email ?: "")
                    intent.putExtra("password", "") // Empty password for Google users
                    intent.putExtra("isGoogleSignIn", true)
                    startActivity(intent)
                    overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                    finish() // Clear from back stack
                } else {
                    // Hide loading on error
                    hideGoogleLoading()
                    
                    Log.e(TAG, "Firebase auth with Google failed", task.exception)
                    val errorMessage = task.exception?.message ?: "Authentication Failed"
                    Toast.makeText(this, "Authentication Failed: $errorMessage", Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun animateButton(v: View, btnContinue: MaterialButton, email: String, password: String) {
        v.animate()
            .scaleX(0.98f).scaleY(0.98f).setDuration(80)
            .withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
            .start()

        val iconView = btnContinue.findViewById<ImageView>(com.google.android.material.R.id.icon)
        val dp = resources.displayMetrics.density
        val pushPx = 10f * dp
        iconView?.animate()
            ?.translationXBy(pushPx)
            ?.setDuration(150)
            ?.withEndAction { iconView.animate().translationX(0f).setDuration(150).start() }
            ?.start()

        v.postDelayed({
            signupWithFirebase(email, password, btnContinue)
        }, 300)
    }

    private fun signupWithFirebase(email: String, password: String, btnContinue: MaterialButton) {
        firebaseAuth.createUserWithEmailAndPassword(email, password)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    val intent = Intent(this@SignupActivity, SignupUsernameActivity::class.java)
                    intent.putExtra("email", email)
                    intent.putExtra("password", password)
                    startActivity(intent)
                    overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                    finish() // Clear from back stack
                } else {
                    btnContinue.isEnabled = true
                    val error = when (task.exception) {
                        is FirebaseAuthUserCollisionException -> "Email already registered"
                        else -> task.exception?.message ?: "Signup failed"
                    }
                    Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
                }
            }
    }

    private fun isValidEmail(input: String) = Patterns.EMAIL_ADDRESS.matcher(input).matches()

    private fun isValidPassword(pw: String): Boolean {
        val hasUpper = pw.any { it.isUpperCase() }
        val hasDigit = pw.any { it.isDigit() }
        val hasSymbol = pw.any { !it.isLetterOrDigit() }
        return hasUpper && hasDigit && hasSymbol
    }

    private fun macShake(view: View) {
        view.animate().cancel()
        view.translationX = 0f

        val dp = view.resources.displayMetrics.density
        val delta = 12f * dp
        val a = ObjectAnimator.ofFloat(
            view,
            "translationX",
            0f, -delta, delta, -delta / 2, delta / 2, 0f
        )
        a.duration = 480L
        a.interpolator = AccelerateDecelerateInterpolator()
        a.addUpdateListener {
            if (it.currentPlayTime < 40L) {
                try { view.performHapticFeedback(HapticFeedbackConstants.REJECT) } catch (_: Throwable) {}
            }
        }
        a.start()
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
            et.animate().alpha(0f).setDuration(200).withEndAction {
                et.setText(original)
                et.setTextColor(white)
                if (isPasswordField) et.transformationMethod = PasswordTransformationMethod.getInstance()
                et.isEnabled = true
                et.alpha = 1f
                et.requestFocus()
                et.setSelection(original.length)
                showKeyboard(et)
            }.start()
        }, 2000L)
    }

    private fun showKeyboard(t: TextInputEditText) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(t, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(t: TextInputEditText) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(t.windowToken, 0)
    }
}

