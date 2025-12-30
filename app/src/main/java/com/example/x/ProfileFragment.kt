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

class ProfileFragment : Fragment() {

    private lateinit var photosRecyclerView: RecyclerView
    private lateinit var emptyState: LinearLayout

    private lateinit var polaroidOverlay: View
    private lateinit var polaroidImage: ImageView
    private lateinit var polaroidCard: MaterialCardView
    private lateinit var polaroidCaption: TextView

    private lateinit var overlayBtnDownload: MaterialButton
    private lateinit var overlayBtnUnfavourite: MaterialButton
    private lateinit var overlayBtnUpload: MaterialButton

    private val photosList = mutableListOf<PhotoItem>()
    private lateinit var photoAdapter: PhotoAdapter

    // track current item in overlay
    private var currentPhotoPath: String? = null
    private var currentNote: String? = null

    // permission launcher (for WRITE_EXTERNAL_STORAGE on older devices)
    private val requestWritePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                Toast.makeText(requireContext(), "Permission granted", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "Permission denied", Toast.LENGTH_SHORT).show()
            }
        }

    data class PhotoItem(
        val filePath: String,
        val timestamp: Long,
        val note: String?,
        val location: String? = null
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_profile, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        photosRecyclerView = view.findViewById(R.id.photosRecyclerView)
        emptyState = view.findViewById(R.id.emptyState)

        polaroidOverlay = view.findViewById(R.id.polaroidOverlay)
        polaroidImage = view.findViewById(R.id.polaroidImage)
        polaroidCard = view.findViewById(R.id.polaroidCard)
        polaroidCaption = view.findViewById(R.id.polaroidCaption)

        overlayBtnDownload = view.findViewById(R.id.overlayBtnDownload)
        overlayBtnUnfavourite = view.findViewById(R.id.overlayBtnUnfavourite)
        overlayBtnUpload = view.findViewById(R.id.overlayBtnUpload)

        polaroidOverlay.setOnClickListener { hidePolaroidOverlay() }
        polaroidCard.setOnClickListener { /* block clicks */ }

        // overlay button: Download -> save polaroid to Downloads
        overlayBtnDownload.setOnClickListener {
            val path = currentPhotoPath ?: return@setOnClickListener
            val item = photosList.firstOrNull { it.filePath == path } ?: return@setOnClickListener
            val file = File(item.filePath)
            if (!file.exists()) return@setOnClickListener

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

            val saved = try {
                savePolaroidToDownloads(file, item.note, item.location)
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }

            if (saved) {
                AnalyticsManager.incrementImagesDownloaded()
                Toast.makeText(requireContext(), "Downloaded", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "Download failed", Toast.LENGTH_SHORT).show()
            }
        }

        // overlay button: Unfavourite -> remove from this page (delete _posted flag)
        overlayBtnUnfavourite.setOnClickListener {
            unfavouriteCurrentPhoto()
        }

        // overlay button: Upload -> upload to Explore feed
        overlayBtnUpload.setOnClickListener {
            uploadCurrentPhoto()
        }

        setupRecyclerView()
        loadPhotos()
    }

    override fun onResume() {
        super.onResume()
        loadPhotos()
    }

    private fun setupRecyclerView() {
        photoAdapter = PhotoAdapter(photosList)
        photosRecyclerView.apply {
            layoutManager = GridLayoutManager(requireContext(), 2)
            adapter = photoAdapter
            setHasFixedSize(true)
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

        if (!files.isNullOrEmpty()) {
            files.forEach { file ->
                // only processed, non-original
                if (!file.nameWithoutExtension.endsWith("_original")) {
                    val baseName = file.nameWithoutExtension

                    // only include if posted flag exists
                    val postedFlagFile = File(photosDir, "${baseName}_posted")
                    if (!postedFlagFile.exists()) {
                        return@forEach  // skip non-posted photos
                    }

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
        }

        if (photosList.isNotEmpty()) {
            emptyState.visibility = View.GONE
            photosRecyclerView.visibility = View.VISIBLE
        } else {
            emptyState.visibility = View.VISIBLE
            photosRecyclerView.visibility = View.GONE
        }

        photoAdapter.notifyDataSetChanged()
    }

    inner class PhotoAdapter(private val photos: List<PhotoItem>) :
        RecyclerView.Adapter<PhotoAdapter.PhotoViewHolder>() {

        inner class PhotoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val photoCard: MaterialCardView = view.findViewById(R.id.photoCard)
            val photoImage: ImageView = view.findViewById(R.id.photoImage)
            val photoTimestamp: TextView = view.findViewById(R.id.photoTimestamp)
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

            holder.photoCard.setOnClickListener {
                showPolaroidOverlay(photo.filePath, photo.note)
            }
        }

        override fun getItemCount(): Int = photos.size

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

    // ---- overlay helpers ----

    private fun showPolaroidOverlay(photoPath: String, note: String?) {
        val file = File(photoPath)
        if (!file.exists()) return

        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        polaroidImage.setImageBitmap(bitmap)
        polaroidCaption.text = note ?: "retro cam"

        currentPhotoPath = photoPath
        currentNote = note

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
        if (polaroidOverlay.visibility == View.VISIBLE) {
            polaroidOverlay.animate()
                .alpha(0f)
                .setDuration(150)
                .withEndAction { polaroidOverlay.visibility = View.GONE }
                .start()
        }
    }

    // ---- UNFAVOURITE / DELETE / DOWNLOAD helpers ----

    private fun unfavouriteCurrentPhoto() {
        val path = currentPhotoPath ?: return
        val file = File(path)
        val parent = file.parentFile ?: return
        val baseName = file.nameWithoutExtension

        // remove posted flag
        val postedFlagFile = File(parent, "${baseName}_posted")
        if (postedFlagFile.exists()) {
            postedFlagFile.delete()
        }

        // remove from list & UI
        val index = photosList.indexOfFirst { it.filePath == path }
        if (index != -1) {
            photosList.removeAt(index)
            photoAdapter.notifyItemRemoved(index)
        }

        Toast.makeText(requireContext(), "Removed from favourites", Toast.LENGTH_SHORT).show()
        hidePolaroidOverlay()

        if (photosList.isEmpty()) {
            emptyState.visibility = View.VISIBLE
            photosRecyclerView.visibility = View.GONE
        }
    }

    private fun uploadCurrentPhoto() {
        val path = currentPhotoPath ?: return
        val item = photosList.firstOrNull { it.filePath == path } ?: return
        val file = File(item.filePath)
        
        if (!file.exists()) {
            Toast.makeText(requireContext(), "Photo not found", Toast.LENGTH_SHORT).show()
            return
        }
        
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        if (bitmap == null) {
            Toast.makeText(requireContext(), "Could not load photo", Toast.LENGTH_SHORT).show()
            return
        }
        
        // Get username
        // Get real username from AccountGuard session (robust)
        var username = ""
        try {
            val prefs = requireContext().getSharedPreferences("user_session", android.content.Context.MODE_PRIVATE)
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
        
        // Get caption from note
        val caption = if (item.note != null && item.note != "retro cam") item.note else ""
        
        // Get location from companion file first, then fallback to EXIF
        val locationFile = File(file.parent, file.nameWithoutExtension + "_location.txt")
        var location = if (locationFile.exists()) locationFile.readText().trim() else ""
        
        // Fallback: Read location from image EXIF if companion file doesn't exist
        if (location.isEmpty()) {
            try {
                val exif = androidx.exifinterface.media.ExifInterface(file.absolutePath)
                location = exif.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION) ?: ""
            } catch (e: Exception) {
                // EXIF read failed, location stays empty
            }
        }
        
        // Show uploading state
        Toast.makeText(requireContext(), "Uploading...", Toast.LENGTH_SHORT).show()
        overlayBtnUpload.isEnabled = false
        overlayBtnUpload.text = "Uploading..."
        
        SocialManager.uploadPost(
            context = requireContext(),
            bitmap = bitmap,
            username = username,
            caption = caption,
            location = location,
            onProgress = { progress ->
                if (isAdded) {
                    overlayBtnUpload.text = "$progress%"
                }
            },
            onComplete = { success, postId ->
                if (isAdded) {
                    overlayBtnUpload.isEnabled = true
                    overlayBtnUpload.text = "Upload"
                    
                    if (success) {
                        Toast.makeText(requireContext(), "Uploaded ✨", Toast.LENGTH_SHORT).show()
                        hidePolaroidOverlay()
                        // Redirect to Explore page after short delay
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (isAdded) {
                                startActivity(android.content.Intent(requireContext(), ExploreActivity::class.java))
                            }
                        }, 500)
                    } else {
                        Toast.makeText(requireContext(), "Upload failed", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    // ---- Download (Polaroid) helpers ----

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
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/RetroCam"
                )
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
                    
                    val dateFormat = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                    exif.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_DATETIME, dateFormat.format(Date()))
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
            } catch (_: Exception) {
            }
            false
        } finally {
            try {
                out?.close()
            } catch (_: Exception) {
            }
        }
    }
}
