package com.example.x

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import java.util.concurrent.TimeUnit
import android.animation.ObjectAnimator
import android.view.HapticFeedbackConstants
import android.view.animation.AccelerateDecelerateInterpolator

class PhoneAuthActivity : BaseActivity() {

    companion object {
        private const val TAG = "PhoneAuthActivity"
        private const val RESEND_TIMEOUT = 30L // seconds
    }

    private lateinit var firebaseAuth: FirebaseAuth
    
    // UI Components - Phone Input
    private lateinit var phoneInputContainer: LinearLayout
    private lateinit var etCountryCode: TextInputEditText
    private lateinit var etPhoneNumber: TextInputEditText
    private lateinit var btnSendOTP: MaterialButton
    private lateinit var sendOtpLoading: ProgressBar
    
    // UI Components - OTP Verification
    private lateinit var otpVerificationContainer: LinearLayout
    private lateinit var tvOtpSentTo: TextView
    private lateinit var otpBox1: TextInputEditText
    private lateinit var otpBox2: TextInputEditText
    private lateinit var otpBox3: TextInputEditText
    private lateinit var otpBox4: TextInputEditText
    private lateinit var otpBox5: TextInputEditText
    private lateinit var otpBox6: TextInputEditText
    private lateinit var btnVerifyOTP: MaterialButton
    private lateinit var tvResendOTP: TextView
    private lateinit var verifyOtpLoading: ProgressBar
    private lateinit var btnBack: ImageView
    
    // Firebase Phone Auth
    private var verificationId: String? = null
    private var resendToken: PhoneAuthProvider.ForceResendingToken? = null
    private var countDownTimer: CountDownTimer? = null
    
    private val otpBoxes by lazy {
        listOf(otpBox1, otpBox2, otpBox3, otpBox4, otpBox5, otpBox6)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_phone_auth)
        
        firebaseAuth = FirebaseAuth.getInstance()
        
        initViews()
        setupListeners()
        setupOtpBoxes()
    }
    
    private fun initViews() {
        // Phone Input
        phoneInputContainer = findViewById(R.id.phoneInputContainer)
        etCountryCode = findViewById(R.id.etCountryCode)
        etPhoneNumber = findViewById(R.id.etPhoneNumber)
        btnSendOTP = findViewById(R.id.btnSendOTP)
        sendOtpLoading = findViewById(R.id.sendOtpLoading)
        btnBack = findViewById(R.id.btnBack)
        
        // OTP Verification
        otpVerificationContainer = findViewById(R.id.otpVerificationContainer)
        tvOtpSentTo = findViewById(R.id.tvOtpSentTo)
        otpBox1 = findViewById(R.id.otpBox1)
        otpBox2 = findViewById(R.id.otpBox2)
        otpBox3 = findViewById(R.id.otpBox3)
        otpBox4 = findViewById(R.id.otpBox4)
        otpBox5 = findViewById(R.id.otpBox5)
        otpBox6 = findViewById(R.id.otpBox6)
        btnVerifyOTP = findViewById(R.id.btnVerifyOTP)
        tvResendOTP = findViewById(R.id.tvResendOTP)
        verifyOtpLoading = findViewById(R.id.verifyOtpLoading)
    }
    
    private fun setupListeners() {
        btnBack.setOnClickListener {
            onBackPressed()
        }
        
        btnSendOTP.setOnClickListener {
            val countryCode = etCountryCode.text?.toString()?.trim() ?: ""
            val phoneNumber = etPhoneNumber.text?.toString()?.trim() ?: ""
            
            if (validatePhoneNumber(countryCode, phoneNumber)) {
                val fullPhoneNumber = "$countryCode$phoneNumber"
                sendVerificationCode(fullPhoneNumber)
            }
        }
        
        btnVerifyOTP.setOnClickListener {
            val otp = getEnteredOTP()
            if (otp.length == 6) {
                verifyOTP(otp)
            } else {
                Toast.makeText(this, "Please enter complete OTP", Toast.LENGTH_SHORT).show()
            }
        }
        
        tvResendOTP.setOnClickListener {
            if (tvResendOTP.isClickable) {
                val countryCode = etCountryCode.text?.toString()?.trim() ?: ""
                val phoneNumber = etPhoneNumber.text?.toString()?.trim() ?: ""
                val fullPhoneNumber = "$countryCode$phoneNumber"
                resendVerificationCode(fullPhoneNumber)
            }
        }
    }
    
    private fun setupOtpBoxes() {
        otpBoxes.forEachIndexed { index, editText ->
            editText.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (s?.length == 1) {
                        // Move to next box
                        if (index < otpBoxes.size - 1) {
                            otpBoxes[index + 1].requestFocus()
                        }
                    }
                }
                
                override fun afterTextChanged(s: Editable?) {}
            })
            
            editText.setOnKeyListener { _, keyCode, event ->
                if (keyCode == android.view.KeyEvent.KEYCODE_DEL && editText.text.isNullOrEmpty()) {
                    // Move to previous box on backspace
                    if (index > 0) {
                        otpBoxes[index - 1].requestFocus()
                        otpBoxes[index - 1].text?.clear()
                    }
                }
                false
            }
        }
    }
    
    private fun validatePhoneNumber(countryCode: String, phoneNumber: String): Boolean {
        if (countryCode.isEmpty() || !countryCode.startsWith("+")) {
            Toast.makeText(this, "Invalid country code", Toast.LENGTH_SHORT).show()
            return false
        }
        
        if (phoneNumber.isEmpty() || phoneNumber.length < 10) {
            Toast.makeText(this, "Invalid phone number", Toast.LENGTH_SHORT).show()
            return false
        }
        
        return true
    }
    
    private fun sendVerificationCode(phoneNumber: String) {
        showSendOtpLoading()
        
        val options = PhoneAuthOptions.newBuilder(firebaseAuth)
            .setPhoneNumber(phoneNumber)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(this)
            .setCallbacks(phoneAuthCallbacks)
            .build()
        
        PhoneAuthProvider.verifyPhoneNumber(options)
        Log.d(TAG, "Verification code sent to $phoneNumber")
    }
    
    private fun resendVerificationCode(phoneNumber: String) {
        if (resendToken == null) {
            Toast.makeText(this, "Cannot resend yet", Toast.LENGTH_SHORT).show()
            return
        }
        
        showSendOtpLoading()
        
        val options = PhoneAuthOptions.newBuilder(firebaseAuth)
            .setPhoneNumber(phoneNumber)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(this)
            .setCallbacks(phoneAuthCallbacks)
            .setForceResendingToken(resendToken!!)
            .build()
        
        PhoneAuthProvider.verifyPhoneNumber(options)
        Log.d(TAG, "Resending verification code to $phoneNumber")
    }
    
    private val phoneAuthCallbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
        override fun onVerificationCompleted(credential: PhoneAuthCredential) {
            Log.d(TAG, "onVerificationCompleted: Auto-verification successful")
            hideSendOtpLoading()
            
            // Auto-verification succeeded, sign in directly
            val code = credential.smsCode
            if (code != null) {
                fillOtpBoxes(code)
            }
            signInWithPhoneAuthCredential(credential)
        }
        
        override fun onVerificationFailed(e: FirebaseException) {
            Log.e(TAG, "onVerificationFailed", e)
            hideSendOtpLoading()
            hideVerifyOtpLoading()
            
            // Parse the error for user-friendly messages
            val errorMessage = when {
                e.message?.contains("BILLING", true) == true ||
                e.message?.contains("quota", true) == true ||
                e.message?.contains("exceeded", true) == true -> 
                    "Phone verification is temporarily unavailable. Please try Google sign-in or email."
                
                e.message?.contains("blocked", true) == true ||
                e.message?.contains("unusual", true) == true ->
                    "Too many attempts. Please try again later."
                    
                e.message?.contains("invalid", true) == true ||
                e.message?.contains("format", true) == true ->
                    "Invalid phone number format. Please check and try again."
                    
                e.message?.contains("network", true) == true ||
                e.message?.contains("connection", true) == true ->
                    "Network error. Please check your internet connection."
                    
                e.message?.contains("app", true) == true &&
                e.message?.contains("not authorized", true) == true ->
                    "App configuration error. Please contact support."
                    
                else -> "Verification failed. Please try again or use another sign-in method."
            }
            
            Toast.makeText(
                this@PhoneAuthActivity,
                errorMessage,
                Toast.LENGTH_LONG
            ).show()
        }
        
        override fun onCodeSent(
            verificationId: String,
            token: PhoneAuthProvider.ForceResendingToken
        ) {
            Log.d(TAG, "onCodeSent: $verificationId")
            hideSendOtpLoading()
            
            this@PhoneAuthActivity.verificationId = verificationId
            this@PhoneAuthActivity.resendToken = token
            
            // Show OTP verification screen
            showOtpVerificationScreen()
            startResendTimer()
        }
    }
    
    private fun verifyOTP(otp: String) {
        if (verificationId == null) {
            Toast.makeText(this, "Verification error. Please try again", Toast.LENGTH_SHORT).show()
            return
        }
        
        showVerifyOtpLoading()
        
        val credential = PhoneAuthProvider.getCredential(verificationId!!, otp)
        signInWithPhoneAuthCredential(credential)
    }
    
    private fun signInWithPhoneAuthCredential(credential: PhoneAuthCredential) {
        firebaseAuth.signInWithCredential(credential)
            .addOnCompleteListener(this) { task ->
                hideVerifyOtpLoading()
                
                if (task.isSuccessful) {
                    Log.d(TAG, "signInWithCredential:success")
                    val user = firebaseAuth.currentUser
                    
                    // Save to credentials store
                    val store = CredentialsStore.getInstance(this)
                    user?.phoneNumber?.let { 
                        store.saveEmailAndPassword(it, "")
                    }
                    store.setRemembered(true)
                    
                    // Navigate to next screen
                    val isSignup = intent.getBooleanExtra("isSignup", false)
                    val nextActivityClass = if (isSignup) SignupUsernameActivity::class.java else LoadingActivity::class.java
                    
                    val intent = Intent(this@PhoneAuthActivity, nextActivityClass)
                    if (isSignup) {
                        intent.putExtra("isPhoneAuth", true)
                        intent.putExtra("email", "") // Placeholder
                        intent.putExtra("password", "") // Placeholder
                    }
                    startActivity(intent)
                    finish()
                    overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
                } else {
                    Log.e(TAG, "signInWithCredential:failure", task.exception)
                    
                    // Show error with shake animation
                    val errorMessage = when {
                        task.exception?.message?.contains("invalid", true) == true -> "Invalid OTP"
                        else -> "Verification failed. Please try again"
                    }
                    
                    Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
                    shakeOtpBoxes()
                    clearOtpBoxes()
                }
            }
    }
    
    private fun showOtpVerificationScreen() {
        phoneInputContainer.visibility = View.GONE
        otpVerificationContainer.visibility = View.VISIBLE
        
        val countryCode = etCountryCode.text?.toString()?.trim() ?: ""
        val phoneNumber = etPhoneNumber.text?.toString()?.trim() ?: ""
        val maskedNumber = phoneNumber.takeLast(4).padStart(phoneNumber.length, 'X')
        tvOtpSentTo.text = "OTP sent to $countryCode $maskedNumber"
        
        // Focus first OTP box
        otpBox1.requestFocus()
    }
    
    private fun startResendTimer() {
        tvResendOTP.isClickable = false
        tvResendOTP.setTextColor(ContextCompat.getColor(this, android.R.color.darker_gray))
        
        countDownTimer?.cancel()
        countDownTimer = object : CountDownTimer(RESEND_TIMEOUT * 1000, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val secondsRemaining = millisUntilFinished / 1000
                tvResendOTP.text = "Resend OTP in ${secondsRemaining}s"
            }
            
            override fun onFinish() {
                tvResendOTP.text = "Resend OTP"
                tvResendOTP.isClickable = true
                tvResendOTP.setTextColor(ContextCompat.getColor(this@PhoneAuthActivity, android.R.color.white))
            }
        }.start()
    }
    
    private fun getEnteredOTP(): String {
        return otpBoxes.joinToString("") { it.text?.toString() ?: "" }
    }
    
    private fun fillOtpBoxes(otp: String) {
        otp.forEachIndexed { index, char ->
            if (index < otpBoxes.size) {
                otpBoxes[index].setText(char.toString())
            }
        }
    }
    
    private fun clearOtpBoxes() {
        otpBoxes.forEach { it.text?.clear() }
        otpBox1.requestFocus()
    }
    
    private fun shakeOtpBoxes() {
        otpBoxes.forEach { box ->
            box.animate().cancel()
            box.translationX = 0f
            
            val dp = resources.displayMetrics.density
            val delta = 8f * dp
            
            val animator = ObjectAnimator.ofFloat(
                box, "translationX",
                0f, -delta, delta, -delta / 2, delta / 2, 0f
            )
            
            animator.duration = 400L
            animator.interpolator = AccelerateDecelerateInterpolator()
            
            animator.addUpdateListener {
                if (it.currentPlayTime < 40L) {
                    try {
                        box.performHapticFeedback(HapticFeedbackConstants.REJECT)
                    } catch (_: Throwable) { }
                }
            }
            
            animator.start()
        }
    }
    
    private fun showSendOtpLoading() {
        btnSendOTP.isEnabled = false
        btnSendOTP.alpha = 0.5f
        sendOtpLoading.visibility = View.VISIBLE
    }
    
    private fun hideSendOtpLoading() {
        btnSendOTP.isEnabled = true
        btnSendOTP.alpha = 1f
        sendOtpLoading.visibility = View.GONE
    }
    
    private fun showVerifyOtpLoading() {
        btnVerifyOTP.isEnabled = false
        btnVerifyOTP.alpha = 0.5f
        verifyOtpLoading.visibility = View.VISIBLE
    }
    
    private fun hideVerifyOtpLoading() {
        btnVerifyOTP.isEnabled = true
        btnVerifyOTP.alpha = 1f
        verifyOtpLoading.visibility = View.GONE
    }
    
    override fun onDestroy() {
        super.onDestroy()
        countDownTimer?.cancel()
    }
    
    override fun onBackPressed() {
        if (otpVerificationContainer.visibility == View.VISIBLE) {
            // Go back to phone input screen
            otpVerificationContainer.visibility = View.GONE
            phoneInputContainer.visibility = View.VISIBLE
            clearOtpBoxes()
            countDownTimer?.cancel()
        } else {
            super.onBackPressed()
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }
}

