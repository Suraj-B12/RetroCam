package com.example.x

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.MenuItem
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.FileProvider
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.card.MaterialCardView
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.*

// Immersive mode
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

// Logout
import com.google.firebase.auth.FirebaseAuth
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions

// Profile picture
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.firebase.database.FirebaseDatabase
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DashboardActivity : AppCompatActivity() {

    private lateinit var navActivePill: View
    private lateinit var navHome: LinearLayout
    private lateinit var navGallery: LinearLayout
    private lateinit var navMessages: LinearLayout
    private lateinit var navProfile: LinearLayout

    private lateinit var iconHome: com.airbnb.lottie.LottieAnimationView
    private lateinit var iconGallery: com.airbnb.lottie.LottieAnimationView
    private lateinit var iconMessages: com.airbnb.lottie.LottieAnimationView
    private lateinit var iconProfile: com.airbnb.lottie.LottieAnimationView

    private lateinit var cameraButton: MaterialCardView
    private lateinit var iconCamera: ImageView

    private lateinit var viewPager: ViewPager2

    // Settings icon
    private lateinit var settingsIcon: ImageView

    // Camera capture
    private var cameraImageUri: Uri? = null
    private var cameraImageFile: File? = null

    private val takePictureLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            if (success && cameraImageUri != null) {
                // Launch crop for polaroid aspect ratio (3:4)
                startPhotoCrop(cameraImageUri!!)
            } else {
                cameraImageFile?.takeIf { it.exists() }?.delete()
                cameraImageUri = null
                cameraImageFile = null
            }
        }
    
    // Photo crop result handler for camera images
    private val photoCropResultLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                result.data?.let { data ->
                    val croppedUri = com.yalantis.ucrop.UCrop.getOutput(data)
                    if (croppedUri != null) {
                        val intent = Intent(this, PolaroidActivity::class.java)
                        intent.putExtra("capturedImageUri", croppedUri.toString())
                        startActivity(intent)
                    }
                }
            } else {
                // User cancelled - still allow using original
                cameraImageUri?.let { uri ->
                    val intent = Intent(this, PolaroidActivity::class.java)
                    intent.putExtra("capturedImageUri", uri.toString())
                    startActivity(intent)
                }
            }
        }
    
    private fun startPhotoCrop(sourceUri: Uri) {
        try {
            val destinationUri = Uri.fromFile(
                File(cacheDir, "cropped_photo_${System.currentTimeMillis()}.jpg")
            )
            
            val options = com.yalantis.ucrop.UCrop.Options().apply {
                setShowCropGrid(true)
                setShowCropFrame(true)
                setFreeStyleCropEnabled(false)
                setToolbarColor(0xFF1A1A1A.toInt())
                setStatusBarColor(0xFF1A1A1A.toInt())
                setRootViewBackgroundColor(0xFF0D0D0D.toInt())
                setToolbarWidgetColor(0xFFFFFFFF.toInt())
                setActiveControlsWidgetColor(0xFFFFD54F.toInt())
                setCompressionQuality(95)
                setToolbarTitle("Crop for Polaroid")
            }
            
            // 15:17 aspect ratio matches polaroid display (300x340dp)
            val cropIntent = com.yalantis.ucrop.UCrop.of(sourceUri, destinationUri)
                .withAspectRatio(15f, 17f)
                .withMaxResultSize(1020, 1156)
                .withOptions(options)
                .getIntent(this)
            
            photoCropResultLauncher.launch(cropIntent)
        } catch (e: Exception) {
            android.util.Log.e("Dashboard", "Photo crop failed: ${e.message}", e)
            // Fallback - go to polaroid without cropping
            val intent = Intent(this, PolaroidActivity::class.java)
            intent.putExtra("capturedImageUri", sourceUri.toString())
            startActivity(intent)
        }
    }
    
    // Profile picture picker - launches crop after selection
    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let { startCrop(it) }
        }
    
    // Crop result handler
    private val cropResultLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                result.data?.let { data ->
                    val croppedUri = com.yalantis.ucrop.UCrop.getOutput(data)
                    croppedUri?.let { uploadProfilePicture(it) }
                }
            }
        }
    
    private fun startCrop(sourceUri: Uri) {
        try {
            val destinationUri = Uri.fromFile(
                File(cacheDir, "cropped_profile_${System.currentTimeMillis()}.jpg")
            )
            
            val options = com.yalantis.ucrop.UCrop.Options().apply {
                setCircleDimmedLayer(true)
                setShowCropGrid(false)
                setShowCropFrame(false)
                setToolbarColor(0xFF1A1A1A.toInt())
                setStatusBarColor(0xFF1A1A1A.toInt())
                setRootViewBackgroundColor(0xFF0D0D0D.toInt())
                setToolbarWidgetColor(0xFFFFFFFF.toInt())
                setActiveControlsWidgetColor(0xFFFFD54F.toInt())
                setCompressionQuality(90)
            }
            
            val cropIntent = com.yalantis.ucrop.UCrop.of(sourceUri, destinationUri)
                .withAspectRatio(1f, 1f)
                .withMaxResultSize(400, 400)
                .withOptions(options)
                .getIntent(this)
            
            cropIntent.setClass(this, ImmersiveUCropActivity::class.java)
            
            cropResultLauncher.launch(cropIntent)
        } catch (e: Exception) {
            android.util.Log.e("Dashboard", "Crop failed: ${e.message}", e)
            // Fallback - upload with center crop programmatically
            uploadProfilePictureWithAutoCrop(sourceUri)
        }
    }
    
    private fun uploadProfilePictureWithAutoCrop(uri: Uri) {
        Toast.makeText(this, "Processing profile picture...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val inputStream = contentResolver.openInputStream(uri)
                val originalBitmap = BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                
                if (originalBitmap == null) {
                    runOnUiThread { Toast.makeText(this, "Could not load image", Toast.LENGTH_SHORT).show() }
                    return@Thread
                }
                
                // Center crop to square
                val size = minOf(originalBitmap.width, originalBitmap.height)
                val x = (originalBitmap.width - size) / 2
                val y = (originalBitmap.height - size) / 2
                val croppedBitmap = Bitmap.createBitmap(originalBitmap, x, y, size, size)
                if (croppedBitmap != originalBitmap) {
                    originalBitmap.recycle()
                }
                
                // Scale to 200x200
                val scaledBitmap = Bitmap.createScaledBitmap(croppedBitmap, 200, 200, true)
                if (scaledBitmap != croppedBitmap) {
                    croppedBitmap.recycle()
                }
                
                // Save to cache and upload
                val file = File(cacheDir, "autocrop_${System.currentTimeMillis()}.jpg")
                val fos = java.io.FileOutputStream(file)
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 85, fos)
                fos.close()
                scaledBitmap.recycle()
                
                runOnUiThread {
                    uploadProfilePicture(Uri.fromFile(file))
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    // Back-press tracking
    private var backPressedOnce = false
    private val backResetHandler = Handler(Looper.getMainLooper())
    private val backResetRunnable = Runnable { backPressedOnce = false }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        // Edge-to-edge + immersive
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        
        // CRITICAL: Validate account state before any privileged operations
        validateAccountGuard()

        // === Background Process Initialization ===
        // OneSignal handles push automatically.
        // We schedule a local 2-hour engagement reminder worker.
        try {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.NOT_REQUIRED)
                .build()

            val engagementWork = androidx.work.PeriodicWorkRequestBuilder<EngagementWorker>(
                2, java.util.concurrent.TimeUnit.HOURS
            )
            .setConstraints(constraints)
            .build()

            androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                EngagementWorker.WORK_NAME,
                androidx.work.ExistingPeriodicWorkPolicy.UPDATE, // Resets timer on app open
                engagementWork
            )
        } catch (e: Exception) {
            android.util.Log.e("Dashboard", "Worker schedule failed: ${e.message}")
        }
        // 1. Create Notification Channel (for any local notifications)
        NotificationHelper.createNotificationChannel(this)
        
        // 2. OneSignal handles push notifications automatically
        // Login user to OneSignal with external ID for targeted notifications
        loginToOneSignal()
        
        // 3. Request Notification Permission (Android 13+) handled by requestAllPermissions()
        requestAllPermissions()
        
        // Initialize Cloudinary CDN service
        CloudinaryService.initialize(this)
        
        // Clear stale profile picture cache on startup
        SocialManager.clearCache()
        
        // Preload user's profile picture for social posts
        SocialManager.preloadCurrentUserProfilePicture()
        
        // Track user presence (online/offline + last seen)
        UserPresenceManager.startTracking(this)

        val rootView = findViewById<RelativeLayout>(R.id.rootDashboard)
        rootView.alpha = 0f
        rootView.animate().alpha(1f).setDuration(800).start()

        navActivePill = findViewById(R.id.navActivePill)
        navHome = findViewById(R.id.navHome)
        navGallery = findViewById(R.id.navGallery)
        navMessages = findViewById(R.id.navMessages)
        navProfile = findViewById(R.id.navProfile)

        iconHome = findViewById(R.id.iconHome)
        iconGallery = findViewById(R.id.iconGallery)
        iconMessages = findViewById(R.id.iconMessages)
        iconProfile = findViewById(R.id.iconProfile)

        cameraButton = findViewById(R.id.cameraButton)
        iconCamera = findViewById(R.id.iconCamera)

        viewPager = findViewById(R.id.viewPager)
        viewPager.adapter = DashboardPagerAdapter(this)
        viewPager.isUserInputEnabled = true

        settingsIcon = findViewById(R.id.settings_icon)
        settingsIcon.setOnClickListener { showSettingsMenu(it) }

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                when (position) {
                    0 -> updateNav(navHome, iconHome)
                    1 -> updateNav(navGallery, iconGallery)
                    2 -> updateNav(navMessages, iconMessages)
                    3 -> updateNav(navProfile, iconProfile)
                }
            }
        })

        cameraButton.setOnClickListener { 
            AnalyticsManager.incrementImagesCaptured()
            launchCameraFullRes() 
        }
        iconCamera.setOnClickListener { 
            AnalyticsManager.incrementImagesCaptured()
            launchCameraFullRes() 
        }

        navHome.post {
            viewPager.setCurrentItem(0, false)
            movePillTo(navHome)
            setActiveIcon(iconHome)
        }

        navHome.setOnClickListener { viewPager.setCurrentItem(0, true) }
        navGallery.setOnClickListener { viewPager.setCurrentItem(1, true) }
        navMessages.setOnClickListener { viewPager.setCurrentItem(2, true) }
        navProfile.setOnClickListener { viewPager.setCurrentItem(3, true) }

        // Double-back to exit
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backPressedOnce) {
                    backResetHandler.removeCallbacks(backResetRunnable)
                    finishAffinity()
                } else {
                    backPressedOnce = true
                    Toast.makeText(
                        this@DashboardActivity,
                        "Go back again to ext",
                        Toast.LENGTH_SHORT
                    ).show()
                    backResetHandler.postDelayed(backResetRunnable, 2000)
                }
            }
        })
    }

    override fun onDestroy() {
        super.onDestroy()
        backResetHandler.removeCallbacks(backResetRunnable)
        UserPresenceManager.stopTracking()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // Camera

    private fun launchCameraFullRes() {
        try {
            cameraImageFile = createImageFile()
            cameraImageFile?.let { file ->
                cameraImageUri = FileProvider.getUriForFile(
                    this,
                    "${applicationContext.packageName}.fileprovider",
                    file
                )
                takePictureLauncher.launch(cameraImageUri)
            }
        } catch (e: IOException) {
            e.printStackTrace()
        }
    }

    @Throws(IOException::class)
    private fun createImageFile(): File {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val filename = "JPEG_${timestamp}_"
        val storageDir = getExternalFilesDir("images")
        return File.createTempFile(filename, ".jpg", storageDir)
    }

    // Nav

    private fun movePillTo(target: View) {
        val targetCenterX = target.x + target.width / 2f
        val pillHalfWidth = navActivePill.width / 2f
        navActivePill.animate()
            .x(targetCenterX - pillHalfWidth)
            .setDuration(250)
            .start()
    }

    private fun setActiveIcon(active: com.airbnb.lottie.LottieAnimationView) {
        // Reset all icons to inactive (gray tint, no animation)
        listOf(iconHome, iconGallery, iconMessages, iconProfile).forEach { icon ->
            icon.addValueCallback(
                com.airbnb.lottie.model.KeyPath("**"),
                com.airbnb.lottie.LottieProperty.COLOR_FILTER
            ) { android.graphics.PorterDuffColorFilter(0xFF666666.toInt(), android.graphics.PorterDuff.Mode.SRC_ATOP) }
        }
        
        // Set active icon to white and play animation
        active.addValueCallback(
            com.airbnb.lottie.model.KeyPath("**"),
            com.airbnb.lottie.LottieProperty.COLOR_FILTER
        ) { android.graphics.PorterDuffColorFilter(0xFFFFFFFF.toInt(), android.graphics.PorterDuff.Mode.SRC_ATOP) }
        active.playAnimation()
    }

    private fun updateNav(targetView: View, activeIcon: com.airbnb.lottie.LottieAnimationView) {
        movePillTo(targetView)
        setActiveIcon(activeIcon)
    }

    private fun goToMainScreen() {
        val intent = Intent(this@DashboardActivity, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    // Immersive

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(
            WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.navigationBars()
        )
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    // Settings popup + logout

    private fun showSettingsMenu(anchor: View) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_settings, null)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnProfilePicture = dialogView.findViewById<android.widget.LinearLayout>(R.id.btnProfilePicture)
        val btnRefreshCache = dialogView.findViewById<android.widget.LinearLayout>(R.id.btnRefreshCache)
        val btnLogout = dialogView.findViewById<android.widget.LinearLayout>(R.id.btnLogoutSetting)

        btnProfilePicture.setOnClickListener {
            dialog.dismiss()
            pickImageLauncher.launch("image/*")
        }

        btnRefreshCache.setOnClickListener {
            dialog.dismiss()
            refreshCache()
        }
        
        val btnTestNotification = dialogView.findViewById<android.widget.LinearLayout>(R.id.btnTestNotification)
        btnTestNotification.setOnClickListener {
            dialog.dismiss()
            // Get username for notification
            val username = CredentialsStore.getInstance(this).getUsername() 
                ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.displayName 
                ?: ""
            
            Toast.makeText(this, "Sending all test notifications in 5 seconds...", Toast.LENGTH_LONG).show()
            
            // Fetch a random user's profile picture for test notification
            val repository = PostRepository.getInstance(this)
            
            // 5 second delay before sending all test notifications
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                // Get random user pfp from cached posts
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val posts = repository.getPostsSnapshot()
                    val randomPost = posts.filter { it.profilePicture.startsWith("http") }.randomOrNull()
                    val randomUsername = randomPost?.username ?: "TestUser"
                    val randomPfp = randomPost?.profilePicture ?: ""
                    
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        NotificationHelper.showAllTestNotifications(this@DashboardActivity, username, randomUsername, randomPfp)
                        Toast.makeText(this@DashboardActivity, "All test notifications sent!", Toast.LENGTH_SHORT).show()
                    }
                }
            }, 5000)
        }

        btnLogout.setOnClickListener {
            dialog.dismiss()
            showLogoutConfirmDialog()
        }

        dialog.show()
    }

    private fun showLogoutConfirmDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_logout, null)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnCancel = dialogView.findViewById<TextView>(R.id.btnCancel)
        val btnLogout = dialogView.findViewById<TextView>(R.id.btnLogout)

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        btnLogout.setOnClickListener {
            try {
                // Firebase sign out
                FirebaseAuth.getInstance().signOut()
                
                // Google sign out - important for allowing account switching
                val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                    .requestIdToken(getString(R.string.default_web_client_id))
                    .requestEmail()
                    .build()
                GoogleSignIn.getClient(this, gso).signOut()
                
                // clear stored credentials + remember flag
                CredentialsStore.getInstance(this).clearAll()
                
                // Logout from OneSignal (clears external user ID)
                com.onesignal.OneSignal.logout()
                
                // Clear caches safely using applicationContext
                val appContext = applicationContext
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        PostRepository.getInstance(appContext).clearCache()
                        UserLookupService.clearCache()
                        ImageCacheManager.clearAllCache(appContext)
                    } catch (e: Exception) {
                        android.util.Log.e("Logout", "Cache clear failed: ${e.message}")
                    }
                }

                dialog.dismiss()

                val intent = Intent(this, MainActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            } catch (e: Exception) {
                android.util.Log.e("Logout", "Logout failed: ${e.message}", e)
                Toast.makeText(this, "Logout failed. Please try again.", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }
    
    private fun uploadProfilePicture(uri: Uri) {
        Toast.makeText(this, "Uploading profile picture...", Toast.LENGTH_SHORT).show()
        
        try {
            val inputStream = contentResolver.openInputStream(uri)
            val originalBitmap = BitmapFactory.decodeStream(inputStream)
            inputStream?.close()
            
            if (originalBitmap == null) {
                Toast.makeText(this, "Could not load image", Toast.LENGTH_SHORT).show()
                return
            }
            
            // Get userId first - required for upload
            val prefs = getSharedPreferences("user_session", android.content.Context.MODE_PRIVATE)
            val userId = prefs.getString("user_id", null)
            
            if (userId == null) {
                Toast.makeText(this, "Verifying identity... try again in a moment", Toast.LENGTH_SHORT).show()
                validateAccountGuard()
                originalBitmap.recycle()
                return
            }
            
            // Delete old profile picture from Cloudinary first (cleanup)
            CloudinaryService.deleteOldProfilePicture(userId)
            
            // Upload to Cloudinary (profile pictures folder)
            CloudinaryService.uploadProfilePicture(this, originalBitmap, userId) { result ->
                originalBitmap.recycle()
                
                runOnUiThread {
                    if (result.success) {
                        val profilePicUrl = result.secureUrl
                        
                        // Save URL to Firebase
                        val database = FirebaseDatabase.getInstance()
                        val userRef = database.getReference("users").child(userId)
                        
                        // Save new URL field (primary)
                        userRef.child("profilePictureUrl").setValue(profilePicUrl)
                        
                        // Keep legacy field updated for backward compatibility
                        userRef.child("profilePicture").setValue(profilePicUrl)
                        
                        // Increment profile picture change counter
                        userRef.child("profilePictureChanges").get().addOnSuccessListener { snapshot ->
                            val currentCount = snapshot.getValue(Int::class.java) ?: 0
                            userRef.child("profilePictureChanges").setValue(currentCount + 1)
                        }
                        
                        // Also save locally
                        CredentialsStore.getInstance(this).saveProfilePicture(profilePicUrl)
                        
                        // Preload in SocialManager cache for future uploads
                        SocialManager.preloadCurrentUserProfilePicture()
                        
                        // Update all cached posts with new profile picture
                        CoroutineScope(Dispatchers.IO).launch {
                            PostRepository.getInstance(this@DashboardActivity)
                                .updateUserProfilePicture(userId, profilePicUrl)
                        }
                        
                        Toast.makeText(this, "Profile picture updated! ✨", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Upload failed: ${result.error}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
                
        } catch (e: Exception) {
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    private fun refreshCache() {
        Toast.makeText(this, "Refreshing cache...", Toast.LENGTH_SHORT).show()
        
        // Clear all memory caches immediately
        SocialManager.clearCache()
        UserLookupService.clearCache()
        com.bumptech.glide.Glide.get(this).clearMemory()
        
        // Background operations
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Clear app cache directory
                cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                
                // Clear external cache
                externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
                
                // Clear Glide disk cache
                com.bumptech.glide.Glide.get(this@DashboardActivity).clearDiskCache()
                
                // Clear Room user cache (stale profile pictures)
                val repo = PostRepository.getInstance(this@DashboardActivity)
                repo.clearUserCache()
                
                // Force Firebase to sync fresh data
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    FirebaseDatabase.getInstance().goOffline()
                    FirebaseDatabase.getInstance().goOnline()
                }
                
                // Trigger fresh sync
                repo.syncPosts(force = true) {
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                        Toast.makeText(this@DashboardActivity, "Cache cleared! Fresh data loaded ✨", Toast.LENGTH_SHORT).show()
                        
                        // Preload current user's profile picture again
                        SocialManager.preloadCurrentUserProfilePicture()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("Dashboard", "Cache refresh error: ${e.message}")
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    Toast.makeText(this@DashboardActivity, "Cache cleared!", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    /**
     * Request all required permissions at startup
     */
    private fun requestAllPermissions() {
        val permissionsToRequest = mutableListOf<String>()
        
        // Notification permission (Android 13+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) 
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        
        // Camera permission
        if (checkSelfPermission(android.Manifest.permission.CAMERA) 
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(android.Manifest.permission.CAMERA)
        }
        
        // Storage permissions
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ uses READ_MEDIA_IMAGES
            if (checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) 
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(android.Manifest.permission.READ_MEDIA_IMAGES)
            }
        } else {
            // Older versions
            if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) 
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        
        // Location permissions (coarse for analytics, fine for GPS/EXIF)
        if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) 
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) 
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        
        // Request all needed permissions
        if (permissionsToRequest.isNotEmpty()) {
            requestPermissions(permissionsToRequest.toTypedArray(), PERMISSION_REQUEST_CODE)
        }
    }
    
    /**
     * Validate account state using AccountGuard.
     * Redirects to appropriate activity if invalid.
     */
    private fun validateAccountGuard() {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val state = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    AccountGuard.validate(this@DashboardActivity)
                }
                
                when (state) {
                    is AccountGuard.AccountState.Valid -> {
                        // Account valid, continue
                    }
                    is AccountGuard.AccountState.NoAuth -> {
                        // Not logged in, go to login
                        android.util.Log.w("Dashboard", "No auth, redirecting to login")
                        startActivity(Intent(this@DashboardActivity, LoginActivity::class.java))
                        finish()
                    }
                    is AccountGuard.AccountState.Blocked -> {
                        // Account suspended/banned
                        android.util.Log.w("Dashboard", "Account blocked: ${state.status}")
                        android.widget.Toast.makeText(this@DashboardActivity, 
                            "Account ${state.status.lowercase()}. Contact support.", 
                            android.widget.Toast.LENGTH_LONG).show()
                        com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
                        startActivity(Intent(this@DashboardActivity, LoginActivity::class.java))
                        finish()
                    }
                    is AccountGuard.AccountState.IncompleteSignup -> {
                        // Incomplete signup - need to complete username + T&C
                        android.util.Log.w("Dashboard", "Incomplete signup, redirecting to username")
                        val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                        val intent = Intent(this@DashboardActivity, SignupUsernameActivity::class.java)
                        intent.putExtra("email", user?.email ?: "")
                        intent.putExtra("password", "")
                        intent.putExtra("isGoogleSignIn", user?.providerData?.any { it.providerId == "google.com" } ?: false)
                        intent.putExtra("isPhoneAuth", user?.providerData?.any { it.providerId == "phone" } ?: false)
                        startActivity(intent)
                        finish()
                    }
                    is AccountGuard.AccountState.SyncRequired -> {
                        // Try to sync
                        val synced = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            AccountGuard.syncUser(this@DashboardActivity, state.userId)
                        }
                        if (!synced) {
                            android.util.Log.w("Dashboard", "Sync failed, redirecting")
                            startActivity(Intent(this@DashboardActivity, MainActivity::class.java))
                            finish()
                        }
                    }
                    is AccountGuard.AccountState.Error -> {
                        android.util.Log.e("Dashboard", "Account validation error: ${state.message}")
                        // Continue anyway (fail open for UX)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("Dashboard", "AccountGuard error: ${e.message}")
                // Continue anyway
            }
        }
    }
    
    /**
     * Setup OneSignal push notifications with explicit subscription.
     * CRITICAL: Must call optIn() to subscribe device to push notifications.
     */
    private fun loginToOneSignal() {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                // Step 1: Get user ID from multiple sources
                val prefs = getSharedPreferences("user_session", android.content.Context.MODE_PRIVATE)
                var userId = prefs.getString("user_id", null)
                
                android.util.Log.d("Dashboard", "=== OneSignal Setup Start ===")
                android.util.Log.d("Dashboard", "user_session userId: $userId")
                
                // Fallback 1: Generate from FirebaseAuth displayName
                if (userId.isNullOrEmpty()) {
                    val displayName = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.displayName
                    if (!displayName.isNullOrEmpty()) {
                        userId = "user_${displayName.lowercase().replace(" ", "_")}"
                        android.util.Log.d("Dashboard", "Using displayName userId: $userId")
                        prefs.edit().putString("user_id", userId).apply()
                    }
                }
                
                // Fallback 2: CredentialsStore username
                if (userId.isNullOrEmpty()) {
                    val username = CredentialsStore.getInstance(this@DashboardActivity).getUsername()
                    if (!username.isNullOrEmpty()) {
                        userId = "user_${username.lowercase().replace(" ", "_")}"
                        android.util.Log.d("Dashboard", "Using CredentialsStore userId: $userId")
                        prefs.edit().putString("user_id", userId).apply()
                    }
                }
                
                if (userId.isNullOrEmpty()) {
                    android.util.Log.e("Dashboard", "❌ No user ID found - aborting OneSignal setup")
                    return@launch
                }
                
                // Step 2: Login to OneSignal
                com.onesignal.OneSignal.login(userId)
                android.util.Log.d("Dashboard", "✅ OneSignal login: $userId")
                
                // Step 3: Request permission (Android 13+)
                val permissionGranted = withContext(Dispatchers.IO) {
                    com.onesignal.OneSignal.Notifications.requestPermission(true)
                }
                android.util.Log.d("Dashboard", "Permission granted: $permissionGranted")
                
                // Step 4: CRITICAL - Explicitly opt-in to push subscription
                // Without this, device won't appear in "Subscribed Users" segment
                com.onesignal.OneSignal.User.pushSubscription.optIn()
                android.util.Log.d("Dashboard", "✅ Opted in to push subscription")
                
                // Step 5: Wait for SDK to register subscription
                delay(2000)
                
                // Step 6: Verify subscription state
                val isSubscribed = com.onesignal.OneSignal.User.pushSubscription.optedIn
                val subscriptionId = com.onesignal.OneSignal.User.pushSubscription.id
                
                android.util.Log.d("Dashboard", "=== Subscription Verified ===")
                android.util.Log.d("Dashboard", "Is Subscribed: $isSubscribed")
                android.util.Log.d("Dashboard", "Subscription ID: $subscriptionId")
                
                if (!isSubscribed) {
                    android.util.Log.e("Dashboard", "⚠️ WARNING: Device not subscribed after opt-in!")
                } else {
                    android.util.Log.d("Dashboard", "🎉 Device successfully subscribed to push!")
                }
                
                
                // Step 7: Set user tags for targeting
                val username = CredentialsStore.getInstance(this@DashboardActivity).getUsername() ?: ""
                if (username.isNotEmpty()) {
                    com.onesignal.OneSignal.User.addTag("username", username)
                    android.util.Log.d("Dashboard", "Set username tag: $username")
                }
                
                // Step 8: Register player ID in Firebase for broadcast targeting
                // Store in /users/{userId}/ node (has existing write permissions)
                if (isSubscribed && subscriptionId != null && userId != null) {
                    try {
                        FirebaseDatabase.getInstance()
                            .getReference("users")
                            .child(userId)
                            .child("onesignalPlayerId")
                            .setValue(subscriptionId)
                            .addOnSuccessListener {
                                android.util.Log.d("Dashboard", "✅ Player ID stored in users/$userId")
                            }
                            .addOnFailureListener { e ->
                                android.util.Log.e("Dashboard", "❌ Failed to store player ID: ${e.message}")
                            }
                        
                        // Also store metadata
                        FirebaseDatabase.getInstance()
                            .getReference("users")
                            .child(userId)
                            .child("lastSeen")
                            .setValue(System.currentTimeMillis())
                            
                        android.util.Log.d("Dashboard", "Player ID: $subscriptionId stored for user: $userId")
                    } catch (e: Exception) {
                        android.util.Log.e("Dashboard", "Failed to register player ID: ${e.message}")
                    }
                }
                
            } catch (e: Exception) {
                android.util.Log.e("Dashboard", "❌ OneSignal setup failed: ${e.message}", e)
            }
        }
    }
    
    companion object {
        private const val PERMISSION_REQUEST_CODE = 1001
    }
}
