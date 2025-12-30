package com.example.x

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*
import android.view.GestureDetector
import android.os.Vibrator
import android.os.VibrationEffect
import android.content.Context

class GalleryFragment : Fragment() {

    private lateinit var photosRecyclerView: RecyclerView
    private lateinit var emptyState: LinearLayout
    private lateinit var photoAdapter: PhotoAdapter
    private val photosList = mutableListOf<PhotoItem>()

    // selection mode state
    private var isSelectionMode = false
    private val selectedPositions = mutableSetOf<Int>()

    // selection bar UI
    private lateinit var selectionBar: LinearLayout
    private lateinit var selectionCountText: TextView
    private lateinit var btnDelete: Button
    private lateinit var btnDownload: Button
    private lateinit var btnFavourite: Button   // 🔹 new

    // polaroid overlay
    private lateinit var polaroidOverlay: View
    private lateinit var polaroidImage: ImageView
    private lateinit var polaroidCard: MaterialCardView
    private lateinit var polaroidCaption: TextView
    private lateinit var overlayBtnDownload: MaterialButton   // 🔹 new
    private lateinit var overlayBtnFavourite: MaterialButton  // 🔹 new
    private lateinit var overlayBtnUpload: MaterialButton     // 🔹 upload to social
    private lateinit var overlayBtnShare: MaterialButton      // 🔹 share feature

    // track current photo for toggle original/filtered
    private var currentProcessedPath: String? = null
    private var currentOriginalPath: String? = null
    private var currentNote: String? = null
    private var showingOriginal = false

    // For swipe navigation in overlay
    private var currentPhotoIndex = -1
    private lateinit var gestureDetector: GestureDetector

    // Photo count stats
    private lateinit var photoStatsText: TextView

    // Sort mode
    private var sortMode = SortMode.NEWEST_FIRST
    private enum class SortMode { NEWEST_FIRST, OLDEST_FIRST, FAVOURITES_FIRST }

    // permission launcher (for WRITE_EXTERNAL_STORAGE on older devices)
    private val requestWritePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                Toast.makeText(requireContext(), "Permission granted", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "Permission denied", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_gallery, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        photosRecyclerView = view.findViewById(R.id.photosRecyclerView)
        emptyState = view.findViewById(R.id.emptyState)

        selectionBar = view.findViewById(R.id.selectionBar)
        selectionCountText = view.findViewById(R.id.selectionCountText)
        btnDelete = view.findViewById(R.id.btnDelete)
        btnDownload = view.findViewById(R.id.btnDownload)
        btnFavourite = view.findViewById(R.id.btnFavourite) // 🔹

        polaroidOverlay = view.findViewById(R.id.polaroidOverlay)
        polaroidImage = view.findViewById(R.id.polaroidImage)
        polaroidCard = view.findViewById(R.id.polaroidCard)
        polaroidCaption = view.findViewById(R.id.polaroidCaption)

        overlayBtnDownload = view.findViewById(R.id.overlayBtnDownload)   // 🔹
        overlayBtnFavourite = view.findViewById(R.id.overlayBtnFavourite) // 🔹
        overlayBtnUpload = view.findViewById(R.id.overlayBtnUpload)       // 🔹 upload
        overlayBtnShare = view.findViewById(R.id.overlayBtnShare)         // 🔹 share

        // Try to find stats text (may not exist in old layouts)
        photoStatsText = view.findViewById(R.id.photoStatsText) ?: TextView(requireContext())

        btnDelete.setOnClickListener { deleteSelected() }
        btnDownload.setOnClickListener { downloadSelected() }
        btnFavourite.setOnClickListener { favouriteSelected() } // 🔹

        // tap outside closes overlay
        polaroidOverlay.setOnClickListener {
            hidePolaroidOverlay()
        }
        // prevent card click from closing overlay
        polaroidCard.setOnClickListener { /* no-op */ }

        // tap image toggles filtered <-> original
        polaroidImage.setOnClickListener {
            toggleOriginalView()
        }

        // 🔹 overlay buttons
        overlayBtnDownload.setOnClickListener {
            val processed = currentProcessedPath ?: return@setOnClickListener

            // Same permission logic as multi-download
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                val hasPermission = ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED

                if (!hasPermission) {
                    requestWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    Toast.makeText(
                        requireContext(),
                        "Please grant permission and try again",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
            }

            val item = photosList.firstOrNull { it.filePath == processed }
            if (item != null) {
                val file = File(item.filePath)
                if (file.exists()) {
                    val saved = try {
                        savePolaroidToDownloads(file, item.note, item.location)
                    } catch (e: Exception) {
                        e.printStackTrace()
                        false
                    }
                    if (saved) {
                        Toast.makeText(
                            requireContext(),
                            "Downloaded 1 image",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            requireContext(),
                            "Download failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        overlayBtnFavourite.setOnClickListener {
            favouriteCurrentPhoto()
        }

        overlayBtnUpload.setOnClickListener {
            uploadCurrentPhoto()
        }

        // 🔹 Share button handler
        overlayBtnShare.setOnClickListener {
            shareCurrentPhoto()
        }

        setupRecyclerView()
        loadPhotos()

        // Setup gesture detector for swipe in overlay
        gestureDetector = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
            private val SWIPE_THRESHOLD = 100
            private val SWIPE_VELOCITY_THRESHOLD = 100

            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val diffX = e2.x - e1.x
                val diffY = e2.y - e1.y

                if (kotlin.math.abs(diffX) > kotlin.math.abs(diffY)) {
                    if (kotlin.math.abs(diffX) > SWIPE_THRESHOLD && kotlin.math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                        if (diffX > 0) {
                            // Swipe right - previous photo
                            navigateToPreviousPhoto()
                        } else {
                            // Swipe left - next photo
                            navigateToNextPhoto()
                        }
                        return true
                    }
                }
                return false
            }

            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                toggleOriginalView()
                return true
            }
        })

        polaroidImage.setOnTouchListener { v, event ->
            gestureDetector.onTouchEvent(event)
            true
        }

        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    polaroidOverlay.visibility == View.VISIBLE -> hidePolaroidOverlay()
                    isSelectionMode -> exitSelectionMode()
                    else -> {
                        isEnabled = false
                        requireActivity().onBackPressed()
                    }
                }
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
    }

    private fun setupRecyclerView() {
        photoAdapter = PhotoAdapter(photosList)
        photosRecyclerView.apply {
            layoutManager = GridLayoutManager(requireContext(), 2)
            adapter = photoAdapter
            setHasFixedSize(true)
            
            // Remove all decorations first to prevent stacking
            while (itemDecorationCount > 0) {
                removeItemDecorationAt(0)
            }
            
            addItemDecoration(GridSpacingItemDecoration(2, 0, false))
        }
    }

    // Navigate to previous photo
    private fun navigateToPreviousPhoto() {
        if (currentPhotoIndex > 0) {
            currentPhotoIndex--
            val photo = photosList[currentPhotoIndex]
            transitionToPhoto(photo.filePath, photo.note)
            vibrateLight()
        }
    }

    // Navigate to next photo
    private fun navigateToNextPhoto() {
        if (currentPhotoIndex < photosList.size - 1) {
            currentPhotoIndex++
            val photo = photosList[currentPhotoIndex]
            transitionToPhoto(photo.filePath, photo.note)
            vibrateLight()
        }
    }

    private fun transitionToPhoto(photoPath: String, note: String?) {
        val file = File(photoPath)
        if (!file.exists()) return

        currentProcessedPath = photoPath
        currentOriginalPath = getOriginalPathFromProcessed(photoPath)
        currentNote = note
        showingOriginal = false

        // Animate transition
        polaroidCard.animate()
            .alpha(0.5f)
            .setDuration(100)
            .withEndAction {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                polaroidImage.setImageBitmap(bitmap)
                polaroidCaption.text = note ?: "retro cam"
                polaroidCard.animate()
                    .alpha(1f)
                    .setDuration(150)
                    .start()
            }.start()
    }

    // Haptic feedback helper
    private fun vibrateLight() {
        try {
            val vibrator = requireContext().getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(30)
            }
        } catch (e: Exception) {
            // Ignore vibration errors
        }
    }

    // Update photo stats display
    private fun updatePhotoStats() {
        val total = photosList.size
        val photosDir = File(requireContext().filesDir, "retro_photos")
        var favCount = 0
        photosList.forEach { item ->
            val file = File(item.filePath)
            val baseName = file.nameWithoutExtension
            val postedFlag = File(photosDir, "${baseName}_posted")
            if (postedFlag.exists()) favCount++
        }
        try {
            photoStatsText.text = "$total photos · $favCount ❤️"
            photoStatsText.visibility = if (total > 0) View.VISIBLE else View.GONE
        } catch (e: Exception) {
            // Stats view may not exist
        }
    }

    private fun loadPhotos() {
        photosList.clear()

        val photosDir = File(requireContext().filesDir, "retro_photos")
        if (!photosDir.exists()) {
            photosDir.mkdirs()
        }

        val files = photosDir.listFiles { file ->
            file.isFile && (file.extension.equals("jpg", true) || file.extension.equals("png", true))
        }?.sortedByDescending { it.lastModified() }

        if (files != null && files.isNotEmpty()) {
            files.forEach { file ->
                // only show processed ones (skip *_original)
                if (!file.nameWithoutExtension.endsWith("_original")) {
                    val baseName = file.nameWithoutExtension   // retro_<timestamp>
                    val noteFile = File(photosDir, "$baseName.txt")
                    val note = if (noteFile.exists()) {
                        noteFile.readText().trim().ifEmpty { null }
                    } else null
                    
                    // Load location from _location.txt file
                    val locationFile = File(photosDir, "${baseName}_location.txt")
                    val location = if (locationFile.exists()) {
                        locationFile.readText().trim().ifEmpty { null }
                    } else null

                    photosList.add(
                        PhotoItem(
                            filePath = file.absolutePath,
                            timestamp = file.lastModified(),
                            note = note,
                            location = location
                        )
                    )
                }
            }
            if (photosList.isNotEmpty()) {
                emptyState.visibility = View.GONE
                photosRecyclerView.visibility = View.VISIBLE
            } else {
                emptyState.visibility = View.VISIBLE
                photosRecyclerView.visibility = View.GONE
            }
        } else {
            emptyState.visibility = View.VISIBLE
            photosRecyclerView.visibility = View.GONE
        }

        photoAdapter.notifyDataSetChanged()
        exitSelectionMode()
        updatePhotoStats()
    }

    override fun onResume() {
        super.onResume()
        loadPhotos()
    }

    data class PhotoItem(
        val filePath: String,
        val timestamp: Long,
        val note: String?,
        val location: String? = null
    )

    inner class PhotoAdapter(private val photos: List<PhotoItem>) :
        RecyclerView.Adapter<PhotoAdapter.PhotoViewHolder>() {

        inner class PhotoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val photoCard: MaterialCardView = view.findViewById(R.id.photoCard)
            val photoImage: ImageView = view.findViewById(R.id.photoImage)
            val photoTimestamp: TextView = view.findViewById(R.id.photoTimestamp)
            val selectedOverlay: View = view.findViewById(R.id.selectedOverlay)
            val selectionIndicatorContainer: View = view.findViewById(R.id.selectionIndicatorContainer)
            val selectionIndicator: ImageView = view.findViewById(R.id.selectionIndicator)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_gallery_photo, parent, false)

            val width = if (parent.width > 0) parent.width / 2
                        else (parent.context.resources.displayMetrics.widthPixels / 2)
            val lp = RecyclerView.LayoutParams(width, width)
            view.layoutParams = lp

            return PhotoViewHolder(view)
        }

        override fun onBindViewHolder(holder: PhotoViewHolder, position: Int) {
            val photo = photos[position]

            val file = File(photo.filePath)
            if (file.exists()) {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, options)

                val targetWidth = holder.photoImage.width.takeIf { it > 0 } ?: 400
                options.inSampleSize = calculateInSampleSize(options, targetWidth, targetWidth)
                options.inJustDecodeBounds = false

                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                holder.photoImage.setImageBitmap(bitmap)
            } else {
                holder.photoImage.setImageDrawable(null)
            }

            holder.photoTimestamp.text = formatTimestamp(photo.timestamp)

            val selected = selectedPositions.contains(position)
            holder.selectedOverlay.visibility = if (selected) View.VISIBLE else View.GONE
            holder.selectionIndicatorContainer.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
            holder.selectionIndicator.visibility = if (selected) View.VISIBLE else View.GONE

            holder.photoCard.setOnClickListener {
                if (isSelectionMode) {
                    toggleSelection(position)
                } else {
                    showPolaroidOverlay(photo.filePath, photo.note)
                }
            }

            holder.photoCard.setOnLongClickListener {
                if (!isSelectionMode) {
                    // Add position BEFORE entering selection mode so it's selected when adapter refreshes
                    selectedPositions.add(position)
                    enterSelectionMode()
                } else {
                    toggleSelection(position)
                }
                true
            }
        }

        override fun getItemCount() = photos.size

        private fun calculateInSampleSize(
            options: BitmapFactory.Options,
            reqWidth: Int,
            reqHeight: Int
        ): Int {
            val height = options.outHeight
            val width = options.outWidth
            var inSampleSize = 1

            if (height > reqHeight || width > reqWidth) {
                var halfHeight = height / 2
                var halfWidth = width / 2
                while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize
        }

        private fun formatTimestamp(ts: Long): String {
            return try {
                val sdf = SimpleDateFormat("dd/MM/yyyy, hh:mm a", Locale.getDefault())
                sdf.format(Date(ts))
            } catch (e: Exception) {
                "Just now"
            }
        }
    }

    // -------- Polaroid overlay helpers --------

    private fun showPolaroidOverlay(photoPath: String, note: String?) {
        val file = File(photoPath)
        if (!file.exists()) return

        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        polaroidImage.setImageBitmap(bitmap)

        currentProcessedPath = photoPath
        currentOriginalPath = getOriginalPathFromProcessed(photoPath)
        currentNote = note
        showingOriginal = false
        currentPhotoIndex = photosList.indexOfFirst { it.filePath == photoPath }

        polaroidCaption.text = note ?: "retro cam"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val header = view?.findViewById<View>(R.id.headerSection)
            val bar = view?.findViewById<View>(R.id.selectionBar)
            val grid = view?.findViewById<View>(R.id.photosRecyclerView)
            val effect = RenderEffect.createBlurEffect(25f, 25f, Shader.TileMode.CLAMP)
            header?.setRenderEffect(effect)
            bar?.setRenderEffect(effect)
            grid?.setRenderEffect(effect)
        }

        polaroidOverlay.alpha = 0f
        polaroidOverlay.visibility = View.VISIBLE
        polaroidOverlay.animate().alpha(1f).setDuration(150).start()

        polaroidCard.scaleX = 0.85f
        polaroidCard.scaleY = 0.85f
        polaroidCard.alpha = 0f
        polaroidCard.animate()
            .scaleX(1.03f)
            .scaleY(1.03f)
            .alpha(1f)
            .setDuration(220)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.2f))
            .withEndAction {
                polaroidCard.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(80)
                    .start()
            }
            .start()
    }

    private fun hidePolaroidOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val header = view?.findViewById<View>(R.id.headerSection)
            val bar = view?.findViewById<View>(R.id.selectionBar)
            val grid = view?.findViewById<View>(R.id.photosRecyclerView)
            header?.setRenderEffect(null)
            bar?.setRenderEffect(null)
            grid?.setRenderEffect(null)
        }

        if (polaroidOverlay.visibility == View.VISIBLE) {
            polaroidOverlay.animate()
                .alpha(0f)
                .setDuration(150)
                .withEndAction { polaroidOverlay.visibility = View.GONE }
                .start()
        }
    }

    private fun toggleOriginalView() {
        val processed = currentProcessedPath ?: return
        val original = currentOriginalPath

        if (!showingOriginal && original != null) {
            val originalFile = File(original)
            if (originalFile.exists()) {
                val bitmap = BitmapFactory.decodeFile(originalFile.absolutePath)
                polaroidImage.setImageBitmap(bitmap)
                showingOriginal = true
                return
            }
        }

        val processedFile = File(processed)
        if (processedFile.exists()) {
            val bitmap = BitmapFactory.decodeFile(processedFile.absolutePath)
            polaroidImage.setImageBitmap(bitmap)
        }
        showingOriginal = false
    }

    private fun getOriginalPathFromProcessed(processedPath: String): String? {
        val file = File(processedPath)
        val parent = file.parentFile ?: return null
        val name = file.nameWithoutExtension
        val ext = file.extension.ifEmpty { "jpg" }

        val originalName = "${name}_original.$ext"
        return File(parent, originalName).absolutePath
    }

    // -------- Share helper --------

    private fun shareCurrentPhoto() {
        val processed = currentProcessedPath ?: return
        val file = File(processed)
        if (!file.exists()) {
            Toast.makeText(requireContext(), "Photo not found", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                requireContext(),
                "com.example.x.fileprovider",
                file
            )

            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            startActivity(android.content.Intent.createChooser(shareIntent, "Share via"))
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(requireContext(), "Unable to share", Toast.LENGTH_SHORT).show()
        }
    }

    // -------- Favourite helpers --------

    private fun favouriteCurrentPhoto() {
        val processed = currentProcessedPath ?: return
        val file = File(processed)
        val parent = file.parentFile ?: return
        val baseName = file.nameWithoutExtension

        val postedFlagFile = File(parent, "${baseName}_posted")
        if (!postedFlagFile.exists()) {
            postedFlagFile.writeText("1", Charsets.UTF_8)
        }

        Toast.makeText(requireContext(), "Added to favourites", Toast.LENGTH_SHORT).show()
    }

    private fun favouriteSelected() {
        if (selectedPositions.isEmpty()) return

        var favCount = 0
        val positions = selectedPositions.sorted()
        positions.forEach { pos ->
            val item = photosList.getOrNull(pos) ?: return@forEach
            val file = File(item.filePath)
            val parent = file.parentFile ?: return@forEach
            val baseName = file.nameWithoutExtension

            val postedFlagFile = File(parent, "${baseName}_posted")
            if (!postedFlagFile.exists()) {
                postedFlagFile.writeText("1", Charsets.UTF_8)
                favCount++
            }
        }

        Toast.makeText(requireContext(), "Marked $favCount as favourites", Toast.LENGTH_SHORT).show()
        exitSelectionMode()
    }

    private fun deleteCurrentPhoto() {
        val processed = currentProcessedPath ?: return
        val index = photosList.indexOfFirst { it.filePath == processed }
        if (index == -1) {
            hidePolaroidOverlay()
            return
        }

        val item = photosList[index]
        val file = File(item.filePath)
        if (file.exists()) file.delete()

        // also delete original & note & posted flag if exist
        val originalPath = getOriginalPathFromProcessed(item.filePath)
        originalPath?.let { path ->
            val origFile = File(path)
            if (origFile.exists()) origFile.delete()
        }

        val parent = file.parentFile
        if (parent != null) {
            val baseName = file.nameWithoutExtension
            val noteFile = File(parent, "$baseName.txt")
            if (noteFile.exists()) noteFile.delete()

            val postedFlagFile = File(parent, "${baseName}_posted")
            if (postedFlagFile.exists()) postedFlagFile.delete()
        }

        photosList.removeAt(index)
        photoAdapter.notifyDataSetChanged()

        // Track deletion
        AnalyticsManager.incrementImagesDeleted()
        
        Toast.makeText(requireContext(), "Photo deleted", Toast.LENGTH_SHORT).show()
        hidePolaroidOverlay()

        if (photosList.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            photosRecyclerView.visibility = View.GONE
        }
    }

    private fun uploadCurrentPhoto() {
        val processed = currentProcessedPath ?: return
        val file = File(processed)
        
        if (!file.exists()) {
            Toast.makeText(requireContext(), "Photo not found", Toast.LENGTH_SHORT).show()
            return
        }
        
        // Get bitmap
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        if (bitmap == null) {
            Toast.makeText(requireContext(), "Could not load photo", Toast.LENGTH_SHORT).show()
            return
        }
        
        // Get real username from AccountGuard session (robust)
        var username = ""
        try {
            val prefs = requireContext().getSharedPreferences("user_session", Context.MODE_PRIVATE)
            val userId = prefs.getString("user_id", null)
            if (userId != null && userId.startsWith("user_")) {
                username = userId.removePrefix("user_")
            } else {
                // Fallback to CredentialsStore (legacy)
                username = CredentialsStore.getInstance(requireContext()).getUsername() ?: ""
            }
        } catch (e: Exception) {
            // Ignore
        }
        
        // Final fallback to Auth
        if (username.isEmpty()) {
            val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            username = user?.displayName ?: "retro_user"
        }
        
        // Show uploading toast
        Toast.makeText(requireContext(), "Uploading to Explore...", Toast.LENGTH_SHORT).show()
        
        // Disable button during upload
        overlayBtnUpload.isEnabled = false
        overlayBtnUpload.text = "Uploading..."
        
        // Get caption from note (exclude default "retro cam")
        val caption = if (currentNote != null && currentNote != "retro cam") currentNote!! else ""
        
        // Get location from companion file first, then fallback to EXIF
        val locationFile = File(file.parent, file.nameWithoutExtension + "_location.txt")
        var location = if (locationFile.exists()) locationFile.readText(Charsets.UTF_8).trim() else ""
        
        // Fallback: Read location from image EXIF if companion file doesn't exist
        if (location.isEmpty()) {
            try {
                val exif = androidx.exifinterface.media.ExifInterface(file.absolutePath)
                location = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION) ?: ""
            } catch (e: Exception) {
                // EXIF read failed, location stays empty
            }
        }
        
        SocialManager.uploadPost(
            context = requireContext(),
            bitmap = bitmap,
            username = username,
            caption = caption,
            location = location,
            onProgress = { progress ->
                // Already on main thread from SocialManager
                if (isAdded) {
                    overlayBtnUpload.text = "$progress%"
                }
            },
            onComplete = { success, postId ->
                // Already on main thread from SocialManager
                if (isAdded) {
                    overlayBtnUpload.isEnabled = true
                    overlayBtnUpload.text = "Upload"
                    
                    if (success) {
                        Toast.makeText(requireContext(), "Uploaded! ✨", Toast.LENGTH_SHORT).show()
                        hidePolaroidOverlay()
                    } else {
                        Toast.makeText(requireContext(), "Upload failed. Check your connection.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
    }

    // -------- Selection helpers & UI updates --------

    private fun enterSelectionMode() {
        isSelectionMode = true
        showSelectionBarIfNeeded()
        photoAdapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        selectedPositions.clear()
        hideSelectionBar(immediate = true)
        photoAdapter.notifyDataSetChanged()
    }

    private fun toggleSelection(position: Int) {
        if (selectedPositions.contains(position)) selectedPositions.remove(position)
        else selectedPositions.add(position)
        showSelectionBarIfNeeded()
        photoAdapter.notifyItemChanged(position)
    }

    private fun selectPosition(position: Int) {
        selectedPositions.add(position)
        showSelectionBarIfNeeded()
        photoAdapter.notifyItemChanged(position)
    }

    private fun showSelectionBarIfNeeded() {
        val count = selectedPositions.size
        selectionCountText.text = "$count"

        if (count > 0) {
            if (selectionBar.visibility != View.VISIBLE) {
                selectionBar.visibility = View.VISIBLE
                selectionBar.animate().translationY(0f).setDuration(200).start()
            }
        } else {
            // Exit selection mode entirely when no items selected
            exitSelectionMode()
        }
    }

    private fun hideSelectionBar(immediate: Boolean = false) {
        if (selectionBar.visibility == View.VISIBLE) {
            if (immediate) {
                selectionBar.visibility = View.GONE
                selectionBar.translationY = 120f
            } else {
                selectionBar.animate().translationY(120f).setDuration(200).withEndAction {
                    selectionBar.visibility = View.GONE
                }.start()
            }
        } else {
            selectionBar.translationY = 120f
            selectionBar.visibility = View.GONE
        }
    }

    // -------- Delete & Download implementations --------

    private fun deleteSelected() {
        if (selectedPositions.isEmpty()) return

        val dialogView = layoutInflater.inflate(R.layout.dialog_delete, null)
        
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        // Update the message to show the count
        dialogView.findViewById<android.widget.TextView>(R.id.dialogMessage)?.text = 
            "Are you sure you want to delete ${selectedPositions.size} image(s)?"
        
        dialogView.findViewById<View>(R.id.btnCancel).setOnClickListener {
            dialog.dismiss()
        }
        
        dialogView.findViewById<View>(R.id.btnDelete).setOnClickListener {
            dialog.dismiss()
            
            val positions = selectedPositions.sortedDescending()
            positions.forEach { pos ->
                val item = photosList.getOrNull(pos)
                item?.let {
                    val file = File(it.filePath)
                    if (file.exists()) {
                        file.delete()
                    }
                    // also delete original & note & posted flag if exist
                    val originalPath = getOriginalPathFromProcessed(it.filePath)
                    originalPath?.let { path ->
                        val origFile = File(path)
                        if (origFile.exists()) origFile.delete()
                    }

                    val parent = file.parentFile
                    if (parent != null) {
                        val baseName = file.nameWithoutExtension
                        val noteFile = File(parent, "$baseName.txt")
                        if (noteFile.exists()) noteFile.delete()

                        val postedFlagFile = File(parent, "${baseName}_posted")
                        if (postedFlagFile.exists()) postedFlagFile.delete()
                    }

                    photosList.removeAt(pos)
                }
            }
            photoAdapter.notifyDataSetChanged()
            
            // Track deletions
            repeat(positions.size) { AnalyticsManager.incrementImagesDeleted() }
            
            Toast.makeText(requireContext(), "Deleted", Toast.LENGTH_SHORT).show()
            if (photosList.isEmpty()) {
                emptyState.visibility = View.VISIBLE
                photosRecyclerView.visibility = View.GONE
            }
            exitSelectionMode()
        }
        
        dialog.show()
    }

    private fun downloadSelected() {
        if (selectedPositions.isEmpty()) return

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val hasPermission = ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasPermission) {
                requestWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                Toast.makeText(
                    requireContext(),
                    "Please grant permission and try again",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
        }

        var savedCount = 0
        val positions = selectedPositions.sorted()
        for (pos in positions) {
            val item = photosList.getOrNull(pos) ?: continue
            val file = File(item.filePath)
            if (!file.exists()) continue

            val saved = try {
                savePolaroidToDownloads(file, item.note)
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
            if (saved) savedCount++
        }

        // Track downloads
        repeat(savedCount) { AnalyticsManager.incrementImagesDownloaded() }
        
        Toast.makeText(requireContext(), "Downloaded $savedCount image(s)", Toast.LENGTH_SHORT).show()
        exitSelectionMode()
    }

    // Save the complete polaroid card to Downloads - exactly as shown in preview
    private fun savePolaroidToDownloads(srcFile: File, note: String?, location: String? = null): Boolean {
        val photo = BitmapFactory.decodeFile(srcFile.absolutePath) ?: return false
        val caption = note ?: "retro cam"
        val polaroidBitmap = createPolaroidBitmap(photo, caption, location)
        return saveBitmapToDownloads(polaroidBitmap, srcFile)
    }

    private fun createPolaroidBitmap(photo: Bitmap, caption: String, location: String? = null): Bitmap {
        // Match the preview layout proportions exactly:
        // Image area: 300x340dp (ratio ~0.88)
        // Padding: 16dp on sides/top
        // Bottom area: 50dp for caption + 30dp for location if present
        
        val imageWidth = 900  // 300dp * 3 for high quality
        val imageHeight = 1020  // 340dp * 3
        val padding = 48  // 16dp * 3
        val captionArea = 120  // Reduced from 150 to make room for location
        val locationArea = if (!location.isNullOrEmpty()) 60 else 0  // Extra space for location
        val bottomArea = captionArea + locationArea
        
        val cardWidth = imageWidth + (padding * 2)
        val cardHeight = padding + imageHeight + bottomArea
        
        val out = Bitmap.createBitmap(cardWidth, cardHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        
        // White card background
        canvas.drawColor(Color.WHITE)
        
        // Image area bounds
        val imageLeft = padding
        val imageTop = padding
        val imageRight = padding + imageWidth
        val imageBottom = padding + imageHeight
        
        // Draw the photo - scale to fill the image area (centerCrop style)
        val destRect = Rect(imageLeft, imageTop, imageRight, imageBottom)
        val srcRatio = photo.width.toFloat() / photo.height.toFloat()
        val destRatio = destRect.width().toFloat() / destRect.height().toFloat()
        
        val srcRect: Rect = if (srcRatio > destRatio) {
            val cropWidth = (photo.height * destRatio).toInt()
            val srcLeft = (photo.width - cropWidth) / 2
            Rect(srcLeft, 0, srcLeft + cropWidth, photo.height)
        } else {
            val cropHeight = (photo.width / destRatio).toInt()
            val srcTop = (photo.height - cropHeight) / 2
            Rect(0, srcTop, photo.width, srcTop + cropHeight)
        }
        
        canvas.drawBitmap(photo, srcRect, destRect, null)
        
        // Caption text - centered in upper portion of bottom area
        paint.color = Color.parseColor("#555555")
        paint.textSize = 75f  // ~25sp * 3
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        paint.isAntiAlias = true
        paint.letterSpacing = 0.03f
        
        val captionWidth = paint.measureText(caption)
        val captionX = (cardWidth - captionWidth) / 2f
        val captionY = imageBottom + (captionArea * 0.65f)
        
        canvas.drawText(caption, captionX, captionY, paint)
        
        // Location text - smaller and lighter, centered below caption
        if (!location.isNullOrEmpty()) {
            paint.color = Color.parseColor("#888888")  // Lighter gray
            paint.textSize = 45f  // ~15sp * 3 - smaller than caption
            paint.letterSpacing = 0.02f
            
            val locationWidth = paint.measureText(location)
            val locationX = (cardWidth - locationWidth) / 2f
            val locationY = imageBottom + captionArea + (locationArea * 0.5f)
            
            canvas.drawText(location, locationX, locationY, paint)
        }
        
        return out
    }

    private fun saveBitmapToDownloads(bitmap: Bitmap, srcFile: File): Boolean {
        val filename = srcFile.nameWithoutExtension + "_polaroid.jpg"
        val mimeType = "image/jpeg"

        val resolver = requireContext().contentResolver
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/RetroCam")
            }
        }

        val itemUri = resolver.insert(collection, values) ?: return false

        var out: OutputStream? = null
        return try {
            out = resolver.openOutputStream(itemUri)
            out?.use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
            }
            
            // Write branded EXIF data after file is saved
            try {
                resolver.openFileDescriptor(itemUri, "rw")?.use { pfd ->
                    val exif = androidx.exifinterface.media.ExifInterface(pfd.fileDescriptor)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ARTIST, "RetroCam")
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_COPYRIGHT, "© RetroCam 2025")
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SOFTWARE, "RetroCam for Android")
                    
                    // Get username
                    val username = try {
                        CredentialsStore.getInstance(requireContext()).getUsername() ?: ""
                    } catch (e: Exception) { "" }
                    if (username.isNotEmpty()) {
                        exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_USER_COMMENT, "@$username via RetroCam")
                    }
                    
                    // Get location from companion file
                    val locationFile = File(srcFile.parent, srcFile.nameWithoutExtension + "_location.txt")
                    if (locationFile.exists()) {
                        val location = locationFile.readText().trim()
                        if (location.isNotEmpty()) {
                            exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION, location)
                        }
                    }
                    
                    val dateFormat = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, dateFormat.format(java.util.Date()))
                    exif.saveAttributes()
                }
            } catch (e: Exception) {
                // EXIF write failed but image is saved
                e.printStackTrace()
            }
            
            true
        } catch (e: Exception) {
            e.printStackTrace()
            try {
                resolver.delete(itemUri, null, null)
            } catch (_: Exception) { }
            false
        } finally {
            try { out?.close() } catch (_: Exception) { }
        }
    }

    // Custom ItemDecoration for grid spacing
    inner class GridSpacingItemDecoration(
        private val spanCount: Int,
        private val spacing: Int,
        private val includeEdge: Boolean
    ) : RecyclerView.ItemDecoration() {

        override fun getItemOffsets(
            outRect: android.graphics.Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val position = parent.getChildAdapterPosition(view)
            val column = position % spanCount

            if (includeEdge) {
                outRect.left = spacing - column * spacing / spanCount
                outRect.right = (column + 1) * spacing / spanCount
                if (position < spanCount) {
                    outRect.top = spacing
                }
                outRect.bottom = spacing
            } else {
                outRect.left = column * spacing / spanCount
                outRect.right = spacing - (column + 1) * spacing / spanCount
                if (position >= spanCount) {
                    outRect.top = spacing
                }
            }
        }
    }
}
