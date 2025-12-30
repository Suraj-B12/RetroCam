package com.example.x

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

import androidx.exifinterface.media.ExifInterface
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import kotlin.math.min

class PolaroidActivity : BaseActivity() {

    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var progressPercentage: TextView
    private lateinit var processingHint: TextView
    private lateinit var polaroidCard: MaterialCardView
    private lateinit var polaroidImage: ImageView
    private lateinit var loaderGroup: LinearLayout

    private lateinit var controlsContainer: LinearLayout
    private lateinit var resultText: TextView
    private lateinit var btnsRow: LinearLayout
    private lateinit var btnAddNote: MaterialButton
    private lateinit var btnContinue: MaterialButton

    private lateinit var noteInputLayout: TextInputLayout
    private lateinit var noteEditText: TextInputEditText
    private lateinit var btnProceed: MaterialButton

    private lateinit var finalActionsRow: LinearLayout
    private lateinit var btnSave: MaterialButton
    private lateinit var btnPost: MaterialButton

    private lateinit var polaroidCaption: TextView
    private lateinit var captionCharCounter: TextView

    private lateinit var locationInputRow: LinearLayout
    private lateinit var locationEditText: TextInputEditText
    private lateinit var btnUseCurrentLocation: com.airbnb.lottie.LottieAnimationView

    private val job = Job()
    private val uiScope = CoroutineScope(Dispatchers.Main + job)

    private val processingSteps = listOf(
        "Getting your picture",
        "Applying retro filter",
        "Adding vintage warmth",
        "Finalizing your polaroid"
    )

    // Keep both versions to save later
    private var originalBitmap: Bitmap? = null
    private var filteredBitmap: Bitmap? = null

    // Multiple filter support
    private var currentFilterIndex = 0
    private val filterNames = listOf("Vintage", "B&W", "Sepia", "Warm", "Cool", "Faded", "Sunset", "Noir", "Retro Pop", "Dreamy")
    
    // Location extracted from source image EXIF
    private var extractedLocation: String = ""
    private var isLocationFetching: Boolean = true  // Block save until location is fetched

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_polaroid)

        // find views
        progressBar = findViewById(R.id.progressBar)
        progressText = findViewById(R.id.progressText)
        progressPercentage = findViewById(R.id.progressPercentage)
        processingHint = findViewById(R.id.processingHint)
        polaroidCard = findViewById(R.id.polaroidCard)
        polaroidImage = findViewById(R.id.polaroidImage)
        loaderGroup = findViewById(R.id.loaderGroup)

        controlsContainer = findViewById(R.id.controlsContainer)
        resultText = findViewById(R.id.resultText)
        btnsRow = findViewById(R.id.initialButtonsRow)
        btnAddNote = findViewById(R.id.btnAddNote)
        btnContinue = findViewById(R.id.btnContinue)

        noteInputLayout = findViewById(R.id.noteInputLayout)
        noteEditText = findViewById(R.id.noteEditText)
        btnProceed = findViewById(R.id.btnProceed)

        finalActionsRow = findViewById(R.id.finalActionsRow)
        btnSave = findViewById(R.id.btnSave)
        btnPost = findViewById(R.id.btnPost)

        polaroidCaption = findViewById(R.id.polaroidCaption)
        polaroidCaption.text = "retro cam"

        locationInputRow = findViewById(R.id.locationInputRow)
        locationEditText = findViewById(R.id.locationEditText)
        btnUseCurrentLocation = findViewById(R.id.btnUseCurrentLocation)
        
        // Set Lottie colors for visibility on dark background
        btnUseCurrentLocation.addValueCallback(
            com.airbnb.lottie.model.KeyPath("**", ".primary", "**"),
            com.airbnb.lottie.LottieProperty.COLOR
        ) { android.graphics.Color.WHITE }
        btnUseCurrentLocation.addValueCallback(
            com.airbnb.lottie.model.KeyPath("**", ".secondary", "**"),
            com.airbnb.lottie.LottieProperty.COLOR
        ) { android.graphics.Color.parseColor("#AAAAAA") }  // Light gray for contrast

        // initial visibility
        loaderGroup.visibility = View.VISIBLE
        controlsContainer.visibility = View.GONE
        polaroidCard.visibility = View.INVISIBLE
        polaroidCard.alpha = 0f
        polaroidCard.scaleX = 0.85f
        polaroidCard.scaleY = 0.85f

        noteInputLayout.visibility = View.GONE
        btnProceed.visibility = View.GONE
        finalActionsRow.visibility = View.GONE

        btnAddNote.alpha = 0f
        btnAddNote.visibility = View.INVISIBLE
        btnContinue.alpha = 0f
        btnContinue.visibility = View.INVISIBLE
        resultText.alpha = 0f
        resultText.visibility = View.INVISIBLE

        noteEditText.maxLines = 1
        noteEditText.setHorizontallyScrolling(false)
        noteEditText.isVerticalScrollBarEnabled = false
        noteEditText.filters = arrayOf(android.text.InputFilter.LengthFilter(20))
        
        // Live character counter for caption
        captionCharCounter = findViewById(R.id.captionCharCounter)
        noteEditText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val len = s?.length ?: 0
                captionCharCounter.text = "$len/20"
                // Change color based on limit proximity
                captionCharCounter.setTextColor(
                    if (len >= 20) android.graphics.Color.parseColor("#FF6B6B")
                    else if (len >= 15) android.graphics.Color.parseColor("#FFB347")
                    else android.graphics.Color.parseColor("#888888")
                )
            }
        })
        
        // Location field: 30 char hard limit (no visual counter)
        locationEditText.filters = arrayOf(android.text.InputFilter.LengthFilter(30))

        val uriString = intent.getStringExtra("capturedImageUri")
        if (uriString.isNullOrEmpty()) {
            Toast.makeText(this, "No image received", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val imageUri = Uri.parse(uriString)
        
        // Extract location from EXIF, fallback to device location if enabled
        uiScope.launch(Dispatchers.IO) {
            extractedLocation = PhotoUtils.extractLocationFromExif(this@PolaroidActivity, imageUri)
            
            if (extractedLocation.isEmpty()) {
                // Auto-pull location if EXIF failed (per user request)
                extractedLocation = getDeviceLocation()
            }
            
            // Mark fetch as complete
            withContext(Dispatchers.Main) {
                isLocationFetching = false
                // If we found a location, pre-fill it immediately invisibly so it's ready
                if (extractedLocation.isNotEmpty()) {
                    locationEditText.setText(extractedLocation)
                }
            }
        }

        uiScope.launch {
            try {
                // Fixed output resolution for consistent cropping across ALL devices
                // Using fixed 900×1020 (aspect ratio 15:17) instead of density-dependent values
                // This prevents cropping differences between Samsung, Nothing Phone, etc.
                val targetW = 900  // 300 * 3 (high quality fixed width)
                val targetH = 1020 // 340 * 3 (maintains exact 15:17 polaroid ratio)

                val bitmap = withContext(Dispatchers.IO) {
                    loadBitmapFromUri(imageUri, targetW, targetH)
                } ?: throw IOException("Unable to decode image")

                originalBitmap = bitmap

                val filtered = withContext(Dispatchers.Default) {
                    applyEnhancedPolaroidFilter(bitmap)
                }

                filteredBitmap = filtered

                simulateConversionAndReveal(filtered)
            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this@PolaroidActivity, "Error processing image", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

        // Tap image to cycle through filters
        polaroidImage.setOnClickListener {
            cycleFilter()
        }

        // Add note flow
        btnAddNote.setOnClickListener {
            btnsRow.animate()
                .alpha(0f)
                .setDuration(250)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    btnsRow.visibility = View.GONE

                    noteInputLayout.alpha = 0f
                    noteInputLayout.translationY = 0f
                    noteInputLayout.visibility = View.VISIBLE
                    noteInputLayout.animate()
                        .alpha(1f)
                        .setDuration(350)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .start()
                    
                    // Show character counter with note input
                    captionCharCounter.alpha = 0f
                    captionCharCounter.visibility = View.VISIBLE
                    captionCharCounter.text = "${noteEditText.text?.length ?: 0}/20"
                    captionCharCounter.animate()
                        .alpha(1f)
                        .setDuration(350)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .start()

                    btnProceed.alpha = 0f
                    btnProceed.translationY = 0f
                    btnProceed.visibility = View.VISIBLE
                    btnProceed.animate()
                        .alpha(1f)
                        .setDuration(350)
                        .setStartDelay(100)
                        .setInterpolator(AccelerateDecelerateInterpolator())
                        .start()
                }.start()
        }

        btnContinue.setOnClickListener {
            btnsRow.animate()
                .alpha(0f)
                .setDuration(250)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    btnsRow.visibility = View.GONE
                    showFinalActions()
                }.start()
        }

        btnProceed.setOnClickListener {
            val noteText = noteEditText.text?.toString()?.trim().orEmpty()
            if (noteText.isNotEmpty()) {
                polaroidCaption.text = noteText
            }

            noteInputLayout.animate()
                .alpha(0f)
                .setDuration(250)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
            
            // Hide character counter
            captionCharCounter.animate()
                .alpha(0f)
                .setDuration(250)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    captionCharCounter.visibility = View.GONE
                }.start()

            btnProceed.animate()
                .alpha(0f)
                .setDuration(250)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    noteInputLayout.visibility = View.GONE
                    btnProceed.visibility = View.GONE
                    showFinalActions()
                }.start()
        }

        // Save: just save and close
        btnSave.setOnClickListener {
            animateButtonPress(it)
            savePhotoAndFinish(openProfileAfter = false)
        }

        // Post: save and tell caller to open ProfileFragment
        btnPost.setOnClickListener {
            animateButtonPress(it)
            savePhotoAndFinish(openProfileAfter = true)
        }
        
        // Use Current Location button with Lottie animation
        btnUseCurrentLocation.setOnClickListener {
            btnUseCurrentLocation.isEnabled = false
            
            // Play Lottie animation in loop while fetching
            btnUseCurrentLocation.repeatCount = com.airbnb.lottie.LottieDrawable.INFINITE
            btnUseCurrentLocation.speed = 0.8f  // Slow, elegant
            btnUseCurrentLocation.playAnimation()
            
            uiScope.launch(Dispatchers.IO) {
                val location = getDeviceLocation()
                withContext(Dispatchers.Main) {
                    // Stop looping and play once to finish
                    btnUseCurrentLocation.repeatCount = 0
                    btnUseCurrentLocation.cancelAnimation()
                    btnUseCurrentLocation.progress = 0f
                    
                    if (location.isNotEmpty()) {
                        locationEditText.setText(location)
                        extractedLocation = location
                        // Play animation once as success feedback
                        btnUseCurrentLocation.playAnimation()
                    } else {
                        Toast.makeText(this@PolaroidActivity, "Could not get location", Toast.LENGTH_SHORT).show()
                    }
                    btnUseCurrentLocation.isEnabled = true
                }
            }
        }
    }

    private fun savePhotoAndFinish(openProfileAfter: Boolean = false) {
        try {
            val filtered = filteredBitmap
            if (filtered == null) {
                Toast.makeText(this, "Error: No photo to save", Toast.LENGTH_SHORT).show()
                return
            }

            // Local Save

            val photosDir = File(filesDir, "retro_photos")
            if (!photosDir.exists()) {
                photosDir.mkdirs()
            }

            val timestamp = System.currentTimeMillis()
            val baseName = "retro_${timestamp}"
            val processedFile = File(photosDir, "$baseName.jpg")
            val originalFile = File(photosDir, "${baseName}_original.jpg")
            val noteFile = File(photosDir, "$baseName.txt")
            val postedFlagFile = File(photosDir, "${baseName}_posted")  // 🔹 marker file

            // save filtered (100% quality for ~1MB files)
            processedFile.outputStream().use { out ->
                filtered.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }

            // save original if we have it (100% quality)
            originalBitmap?.let { original ->
                originalFile.outputStream().use { out ->
                    original.compress(Bitmap.CompressFormat.JPEG, 100, out)
                }
            }

            // save note if present
            val noteText = noteEditText.text?.toString()?.trim().orEmpty()
            if (noteText.isNotEmpty()) {
                noteFile.writeText(noteText, Charsets.UTF_8)
            }
            
            // Get final location from text field (user may have edited or used current location button)
            val finalLocation = locationEditText.text?.toString()?.trim().orEmpty()
            
            // Write EXIF metadata to processed image (RetroCam branding, username, location)
            try {
                val exif = androidx.exifinterface.media.ExifInterface(processedFile.absolutePath)
                
                // RetroCam Branding
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ARTIST, "RetroCam")
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_COPYRIGHT, "© RetroCam 2025")
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SOFTWARE, "RetroCam for Android")
                
                // User attribution
                val username = try {
                    CredentialsStore.getInstance(this).getUsername() ?: ""
                } catch (e: Exception) { "" }
                if (username.isNotEmpty()) {
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_USER_COMMENT, "@$username via RetroCam")
                }
                
                // Location
                if (finalLocation.isNotEmpty()) {
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION, finalLocation)
                }
                
                // Timestamp
                val dateFormat = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US)
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, dateFormat.format(java.util.Date()))
                exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL, dateFormat.format(java.util.Date()))
                
                exif.saveAttributes()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            
            // save location to companion file for upload
            if (finalLocation.isNotEmpty()) {
                val locationFile = File(photosDir, "${baseName}_location.txt")
                locationFile.writeText(finalLocation, Charsets.UTF_8)
            }

            // 🔹 mark as "posted" ONLY if user tapped Post
            if (openProfileAfter) {
                postedFlagFile.writeText("1", Charsets.UTF_8)
            }
            
            // 🔹 Track with enhanced analytics (filter name + has note)
            val filterName = filterNames.getOrElse(currentFilterIndex) { "Unknown" }
            val hasNote = noteText.isNotEmpty()
            AnalyticsManager.trackImageConverted(filterName, hasNote)

            Toast.makeText(this, "Photo saved!", Toast.LENGTH_SHORT).show()

            // send result back to caller so it can navigate to Profile if needed
            val resultIntent = Intent().apply {
                putExtra("open_profile", openProfileAfter)
            }
            setResult(RESULT_OK, resultIntent)

            finish()
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Error saving photo", Toast.LENGTH_SHORT).show()
        }
    }


    override fun onDestroy() {
        super.onDestroy()
        job.cancel()
        // Recycle bitmaps to prevent memory leaks
        originalBitmap?.recycle()
        originalBitmap = null
        filteredBitmap?.recycle()
        filteredBitmap = null
    }

    private fun animateButtonPress(view: View) {
        view.animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(100)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(100)
                    .start()
            }.start()
    }

    private fun showFinalActions() {
        // Show location input row and pre-fill with extracted location
        locationInputRow.alpha = 0f
        locationInputRow.visibility = View.VISIBLE
        if (extractedLocation.isNotEmpty()) {
            locationEditText.setText(extractedLocation)
        }
        locationInputRow.animate()
            .alpha(1f)
            .setDuration(350)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
        
        finalActionsRow.alpha = 0f
        finalActionsRow.translationY = 0f
        finalActionsRow.visibility = View.VISIBLE
        finalActionsRow.animate()
            .alpha(1f)
            .setDuration(400)
            .setStartDelay(100)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
    }

    private fun simulateConversionAndReveal(bitmap: Bitmap) {
        progressBar.max = 10000
        progressBar.progress = 0
        progressPercentage.text = "0%"

        val totalDuration = 2500L  // Reduced from 10s for faster UX
        val updateInterval = 16L

        uiScope.launch {
            var currentStep = 0
            var elapsedTime = 0L
            var lastPercentage = 0

            while (elapsedTime < totalDuration) {
                delay(updateInterval)
                elapsedTime += updateInterval

                val smoothProgress =
                    ((elapsedTime.toFloat() / totalDuration) * 10000).toInt().coerceIn(0, 10000)
                progressBar.progress = smoothProgress

                val displayPercentage = (smoothProgress / 100).coerceIn(0, 100)
                if (displayPercentage != lastPercentage) {
                    progressPercentage.text = "$displayPercentage%"
                    lastPercentage = displayPercentage
                }

                val newStep =
                    ((elapsedTime.toFloat() / totalDuration) * processingSteps.size).toInt()
                        .coerceIn(0, processingSteps.size - 1)
                if (newStep != currentStep) {
                    currentStep = newStep
                    progressText.animate()
                        .alpha(0f)
                        .setDuration(200)
                        .withEndAction {
                            progressText.text = processingSteps[currentStep]
                            progressText.animate()
                                .alpha(1f)
                                .setDuration(200)
                                .start()
                        }.start()
                }
            }

            progressBar.progress = 10000
            progressPercentage.text = "100%"

            delay(300)

            processingHint.animate()
                .alpha(0f)
                .setDuration(300)
                .start()

            polaroidImage.setImageBitmap(bitmap)

            delay(200)

            loaderGroup.animate()
                .alpha(0f)
                .scaleX(0.9f)
                .scaleY(0.9f)
                .setDuration(300)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction {
                    loaderGroup.visibility = View.GONE
                }.start()

            delay(150)

            polaroidCard.visibility = View.VISIBLE
            polaroidCard.translationY = 0f
            polaroidCard.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(600)
                .setInterpolator(OvershootInterpolator(0.4f))
                .start()

            delay(2000L)

            val slideUpDistance = -60f * resources.displayMetrics.density
            polaroidCard.animate()
                .translationY(slideUpDistance)
                .setDuration(700)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withLayer()
                .start()

            delay(250)
            controlsContainer.visibility = View.VISIBLE
            controlsContainer.translationY = 40f
            controlsContainer.alpha = 0f
            controlsContainer.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(600)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withLayer()
                .start()
            
            // Show filter hint
            val filterHint = findViewById<TextView>(R.id.filterHint)
            filterHint.visibility = View.VISIBLE
            filterHint.alpha = 0f
            filterHint.animate()
                .alpha(1f)
                .setDuration(400)
                .setStartDelay(300)
                .start()

            delay(500)
            revealInitialButtonsSequence()
        }
    }

    private fun revealInitialButtonsSequence() {
        uiScope.launch {
            resultText.visibility = View.VISIBLE
            resultText.alpha = 0f
            resultText.translationY = 20f
            resultText.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(500)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()

            delay(400)

            btnAddNote.visibility = View.VISIBLE
            btnAddNote.alpha = 0f
            btnAddNote.translationY = 20f

            btnContinue.visibility = View.VISIBLE
            btnContinue.alpha = 0f
            btnContinue.translationY = 20f

            btnsRow.visibility = View.VISIBLE

            btnAddNote.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(500)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()

            btnContinue.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(500)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
        }
    }

    @Throws(IOException::class)
    private fun loadBitmapFromUri(uri: Uri, targetW: Int, targetH: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri).use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
        val photoW = opts.outWidth
        val photoH = opts.outHeight
        if (photoW <= 0 || photoH <= 0) throw IOException("Invalid image")

        var inSampleSize = 1
        if (photoH > targetH || photoW > targetW) {
            var halfH = photoH / 2
            var halfW = photoW / 2
            while (halfH / inSampleSize >= targetH && halfW / inSampleSize >= targetW) {
                inSampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inJustDecodeBounds = false
        }

        val decoded = contentResolver.openInputStream(uri).use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: throw IOException("Unable to decode")

        val rotated = try {
            val pfd = contentResolver.openFileDescriptor(uri, "r")
            val exif = pfd?.fileDescriptor?.let { fd -> ExifInterface(fd) }
            pfd?.close()
            val orientation =
                exif?.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            val rotation = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            if (rotation != 0) {
                val m = Matrix()
                m.postRotate(rotation.toFloat())
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
            } else decoded
        } catch (e: Exception) {
            decoded
        }

        val aspectRatio = rotated.width.toFloat() / rotated.height.toFloat()
        val targetRatio = targetW.toFloat() / targetH.toFloat()

        val finalW: Int
        val finalH: Int

        if (aspectRatio > targetRatio) {
            finalH = targetH
            finalW = (targetH * aspectRatio).toInt()
        } else {
            finalW = targetW
            finalH = (targetW / aspectRatio).toInt()
        }

        val scaled = Bitmap.createScaledBitmap(rotated, finalW, finalH, true)

        val xOffset = (scaled.width - targetW) / 2
        val yOffset = (scaled.height - targetH) / 2

        return Bitmap.createBitmap(scaled, xOffset, yOffset, targetW, targetH)
    }

    private fun applyEnhancedPolaroidFilter(src: Bitmap): Bitmap {
        return applyFilterByIndex(src, currentFilterIndex)
    }

    private fun cycleFilter() {
        val original = originalBitmap ?: return
        currentFilterIndex = (currentFilterIndex + 1) % filterNames.size
        
        // Track filter application with details
        val filterName = filterNames[currentFilterIndex]
        AnalyticsManager.trackFilterApplied(filterName, currentFilterIndex)
        
        uiScope.launch {
            val newFiltered = withContext(Dispatchers.Default) {
                applyFilterByIndex(original, currentFilterIndex)
            }
            filteredBitmap = newFiltered
            polaroidImage.setImageBitmap(newFiltered)
            Toast.makeText(this@PolaroidActivity, "Filter: ${filterNames[currentFilterIndex]}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyFilterByIndex(src: Bitmap, index: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val cm = when (index) {
            0 -> ColorMatrix(floatArrayOf(  // Vintage (warm retro)
                1.15f, 0.05f, 0.05f, 0f, 15f,
                0.05f, 1.08f, 0.05f, 0f, 8f,
                0.05f, 0.05f, 0.85f, 0f, -5f,
                0f, 0f, 0f, 0.98f, 0f
            ))
            1 -> ColorMatrix().apply { setSaturation(0f) }  // B&W
            2 -> ColorMatrix(floatArrayOf(  // Sepia
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            ))
            3 -> ColorMatrix(floatArrayOf(  // Warm
                1.2f, 0f, 0f, 0f, 20f,
                0f, 1.1f, 0f, 0f, 10f,
                0f, 0f, 0.9f, 0f, -10f,
                0f, 0f, 0f, 1f, 0f
            ))
            4 -> ColorMatrix(floatArrayOf(  // Cool
                0.9f, 0f, 0f, 0f, -10f,
                0f, 1.0f, 0f, 0f, 0f,
                0f, 0f, 1.2f, 0f, 20f,
                0f, 0f, 0f, 1f, 0f
            ))
            5 -> ColorMatrix(floatArrayOf(  // Faded Glory - washed out, low contrast vintage
                0.9f, 0.1f, 0.1f, 0f, 30f,
                0.1f, 0.9f, 0.1f, 0f, 25f,
                0.1f, 0.1f, 0.8f, 0f, 20f,
                0f, 0f, 0f, 0.9f, 0f
            ))
            6 -> ColorMatrix(floatArrayOf(  // Sunset Blaze - orange/pink warm tones
                1.3f, 0.1f, 0f, 0f, 25f,
                0.15f, 1.0f, 0.05f, 0f, 10f,
                0f, 0.1f, 0.85f, 0f, -15f,
                0f, 0f, 0f, 1f, 0f
            ))
            7 -> ColorMatrix(floatArrayOf(  // Noir - high contrast B&W with deep shadows
                0.35f, 0.45f, 0.2f, 0f, -20f,
                0.35f, 0.45f, 0.2f, 0f, -20f,
                0.35f, 0.45f, 0.2f, 0f, -20f,
                0f, 0f, 0f, 1.1f, 0f
            ))
            8 -> ColorMatrix(floatArrayOf(  // Retro Pop - vibrant, saturated 70s colors
                1.4f, 0f, 0f, 0f, 10f,
                0f, 1.3f, 0f, 0f, 5f,
                0f, 0f, 1.2f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            ))
            9 -> ColorMatrix(floatArrayOf(  // Dreamy - soft, lifted shadows, ethereal
                1.05f, 0.08f, 0.08f, 0f, 40f,
                0.08f, 1.05f, 0.08f, 0f, 35f,
                0.08f, 0.08f, 1.1f, 0f, 45f,
                0f, 0f, 0f, 0.95f, 0f
            ))
            else -> ColorMatrix()
        }

        val paint = android.graphics.Paint().apply {
            isFilterBitmap = true
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)

        // Add vignette effect
        val vignettePaint = android.graphics.Paint().apply {
            isAntiAlias = true
            shader = android.graphics.RadialGradient(
                src.width / 2f,
                src.height / 2f,
                (min(src.width, src.height) * 0.85f),
                intArrayOf(0x00000000, 0x22000000, 0x44000000),
                floatArrayOf(0f, 0.7f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, src.width.toFloat(), src.height.toFloat(), vignettePaint)

        // Add random light leak effect
        addLightLeak(canvas, src.width, src.height)

        // Add retro date stamp
        addDateStamp(canvas, src.width, src.height)

        return out
    }

    private fun addLightLeak(canvas: Canvas, width: Int, height: Int) {
        val random = java.util.Random()
        val leakType = random.nextInt(4)  // 4 different leak styles

        val leakPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            alpha = 40 + random.nextInt(30)  // subtle opacity
        }

        when (leakType) {
            0 -> {  // Top-right warm leak
                leakPaint.shader = android.graphics.LinearGradient(
                    width * 0.7f, 0f, width.toFloat(), height * 0.4f,
                    intArrayOf(0x00FF6B35, 0x55FF6B35, 0x00FF6B35),
                    floatArrayOf(0f, 0.5f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            1 -> {  // Bottom-left purple leak
                leakPaint.shader = android.graphics.LinearGradient(
                    0f, height * 0.6f, width * 0.4f, height.toFloat(),
                    intArrayOf(0x00C850C0, 0x44C850C0, 0x00C850C0),
                    floatArrayOf(0f, 0.5f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            2 -> {  // Diagonal orange streak
                leakPaint.shader = android.graphics.LinearGradient(
                    0f, 0f, width * 0.5f, height * 0.3f,
                    intArrayOf(0x00FFAA00, 0x40FFAA00, 0x00FFAA00),
                    floatArrayOf(0f, 0.4f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            3 -> {  // Subtle cyan corner
                leakPaint.shader = android.graphics.LinearGradient(
                    width * 0.8f, height * 0.7f, width.toFloat(), height.toFloat(),
                    intArrayOf(0x0000CED1, 0x3500CED1, 0x0000CED1),
                    floatArrayOf(0f, 0.6f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
        }

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), leakPaint)
    }

    private fun addDateStamp(canvas: Canvas, width: Int, height: Int) {
        val dateFormat = java.text.SimpleDateFormat("dd / MM / ''yy", java.util.Locale.US)
        val dateText = dateFormat.format(java.util.Date())

        val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#FF8C00")  // Amber/orange retro color
            textSize = (width * 0.05f)  // Slightly smaller for better fit
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setShadowLayer(2f, 1f, 1f, android.graphics.Color.parseColor("#55000000"))
        }

        // Generous padding (8% of dimensions) to ensure full visibility on all devices
        val paddingX = width * 0.07f
        val paddingY = height * 0.02f
        
        // Position in bottom-right corner with padding
        val textX = width - textPaint.measureText(dateText) - paddingX
        val textY = height - paddingY

        canvas.drawText(dateText, textX, textY, textPaint)
    }
    
    /**
     * Get device's current location as fallback when EXIF has no GPS.
     * Returns "City, Country" or empty string on failure.
     */
    @Suppress("MissingPermission")
    private suspend fun getDeviceLocation(): String {
        return try {
            val hasPermission = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == 
                android.content.pm.PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == 
                android.content.pm.PackageManager.PERMISSION_GRANTED
            
            if (!hasPermission) return ""
            
            val fusedLocationClient = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)
            
            // Get last known location using suspendCancellableCoroutine
            val location = kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { continuation ->
                fusedLocationClient.lastLocation
                    .addOnSuccessListener { loc -> continuation.resume(loc) { } }
                    .addOnFailureListener { continuation.resume(null) { } }
            }
            
            if (location != null) {
                // Reverse geocode to city name
                val geocoder = android.location.Geocoder(this, java.util.Locale.getDefault())
                val addresses = geocoder.getFromLocation(location.latitude, location.longitude, 1)
                
                if (!addresses.isNullOrEmpty()) {
                    val address = addresses[0]
                    val city = address.locality ?: address.subAdminArea ?: address.adminArea ?: ""
                    val country = address.countryName ?: ""
                    
                    when {
                        city.isNotEmpty() && country.isNotEmpty() -> "$city, $country"
                        city.isNotEmpty() -> city
                        country.isNotEmpty() -> country
                        else -> ""
                    }
                } else {
                    ""
                }
            } else {
                ""
            }
        } catch (e: Exception) {
            e.printStackTrace()
            ""
        }
    }
}


