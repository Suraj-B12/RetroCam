package com.example.x

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.Toast

import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import android.animation.ObjectAnimator
import com.google.firebase.database.FirebaseDatabase

class SignupUsernameActivity : BaseActivity() {

    private val ALLOWED_CHARS_REGEX = "^[A-Za-z0-9._]+$".toRegex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val database by lazy { FirebaseDatabase.getInstance() }

    private var email: String? = null
    private var password: String? = null
    private var isGoogleSignIn: Boolean = false
    private var isPhoneAuth: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_signup_second)

        email = intent.getStringExtra("email")
        password = intent.getStringExtra("password")
        isGoogleSignIn = intent.getBooleanExtra("isGoogleSignIn", false)
        isPhoneAuth = intent.getBooleanExtra("isPhoneAuth", false)

        val til = findViewById<TextInputLayout>(R.id.tilSignupUsername)
        val et = findViewById<TextInputEditText>(R.id.etSignupUsername)
        val btn = findViewById<MaterialButton>(R.id.btnContinueUsername)
        val icon = btn.findViewById<ImageView>(com.google.android.material.R.id.icon)

        // For Google sign-in or Phone Auth, checks are relaxed
        val hasSession = !email.isNullOrBlank() || isGoogleSignIn || isPhoneAuth
        if (!hasSession) {
            Toast.makeText(this, "Session expired. Please start over.", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, SignupActivity::class.java))
            finish()
            return
        }

        btn.isEnabled = false

        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                btn.isEnabled = !s.isNullOrBlank()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE && btn.isEnabled) {
                btn.performClick()
                true
            } else false
        }

        btn.setOnClickListener { v ->
            btn.isEnabled = false

            animateButton(v, icon)

            val username = et.text?.toString().orEmpty()

            if (!ALLOWED_CHARS_REGEX.matches(username)) {
                showFieldError(et, "Only letters, numbers, . and _")
                btn.isEnabled = true
                return@setOnClickListener
            }

            if (username.length !in 3..20) {
                showFieldError(et, "Use 3–20 characters")
                btn.isEnabled = true
                return@setOnClickListener
            }

            checkUsernameAvailability(username) { isAvailable ->
                if (!isAvailable) {
                    showFieldError(et, "Username already used")
                    btn.isEnabled = true
                } else {
                    v.postDelayed({
                        val i = Intent(this, SignupTermsActivity::class.java)
                        i.putExtra("email", email)
                        i.putExtra("password", password ?: "")
                        i.putExtra("username", username)
                        i.putExtra("isGoogleSignIn", isGoogleSignIn)
                        i.putExtra("isPhoneAuth", isPhoneAuth)
                        startActivity(i)
                        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                        finish() // Clear from back stack to prevent double T&C
                    }, 300)
                }
            }
        }
    }

    /**
     * Check username availability using RTDB sentinel documents.
     * Case-insensitive: "John" and "john" are treated as the same.
     * Zero-cost: If sentinel exists, returns immediately without writes.
     */
    private fun checkUsernameAvailability(username: String, callback: (Boolean) -> Unit) {
        val usernameLower = username.lowercase()
        val sentinelRef = database.getReference("usernames").child(usernameLower)
        
        // Single read - zero cost if username taken
        sentinelRef.get()
            .addOnSuccessListener { snapshot ->
                callback(!snapshot.exists()) // Available if doesn't exist
            }
            .addOnFailureListener {
                callback(true) // Allow on failure (optimistic)
            }
    }


    private fun animateButton(v: View, icon: ImageView?) {
        v.animate().scaleX(0.995f).scaleY(0.995f).setDuration(80)
            .withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120)
                    .setInterpolator(DecelerateInterpolator()).start()
            }.start()

        val dp = resources.displayMetrics.density
        icon?.animate()?.translationXBy(12f * dp)?.setDuration(150)
            ?.withEndAction { icon.animate().translationX(0f).setDuration(150).start() }
            ?.start()
    }

    private fun showFieldError(et: TextInputEditText, msg: String) {
        macShake(et)
        flashInlineMessage(et, msg)
    }

    private fun macShake(view: View) {
        view.animate().cancel()
        val delta = 12f * resources.displayMetrics.density
        val a = ObjectAnimator.ofFloat(view, "translationX", 0f, -delta, delta, -delta / 2, delta / 2, 0f)
        a.duration = 480
        a.interpolator = AccelerateDecelerateInterpolator()
        a.addUpdateListener {
            if (it.currentPlayTime < 40) {
                try { view.performHapticFeedback(HapticFeedbackConstants.REJECT) } catch (_: Throwable) {}
            }
        }
        a.start()
    }

    private fun flashInlineMessage(et: TextInputEditText, message: String) {
        val original = et.text?.toString() ?: ""
        val red = ContextCompat.getColor(this, android.R.color.holo_red_light)
        val white = ContextCompat.getColor(this, android.R.color.white)

        et.setText(message)
        et.setTextColor(red)
        et.isEnabled = false
        hideKeyboard(et)

        mainHandler.postDelayed({
            et.setText(original)
            et.setTextColor(white)
            et.isEnabled = true
            et.requestFocus()
            et.setSelection(original.length)
            showKeyboard(et)
        }, 1800)
    }

    private fun showKeyboard(v: TextInputEditText) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(v: TextInputEditText) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(v.windowToken, 0)
    }
}

