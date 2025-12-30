package com.example.x

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import java.io.File

class MessagesFragment : Fragment() {

    private lateinit var uploadCard: MaterialCardView
    private lateinit var exploreCard: MaterialCardView
    
    private var selectedImageUri: Uri? = null

    // Launcher to pick an image from gallery / file picker
    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                selectedImageUri = uri
                startCrop(uri)
            } else {
                Toast.makeText(requireContext(), "No image selected", Toast.LENGTH_SHORT).show()
            }
        }
    
    // Crop result handler
    private val cropResultLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == AppCompatActivity.RESULT_OK) {
                result.data?.let { data ->
                    val croppedUri = com.yalantis.ucrop.UCrop.getOutput(data)
                    if (croppedUri != null) {
                        openPolaroidActivity(croppedUri)
                    }
                }
            } else {
                // User cancelled crop - still allow using original
                selectedImageUri?.let { openPolaroidActivity(it) }
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_messages, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        uploadCard = view.findViewById(R.id.uploadCard)
        exploreCard = view.findViewById(R.id.exploreCard)

        uploadCard.setOnClickListener {
            // open image picker
            pickImageLauncher.launch("image/*")
        }

        exploreCard.setOnClickListener {
            // Open Explore Activity
            val intent = Intent(requireContext(), ExploreActivity::class.java)
            startActivity(intent)
        }
        
        // Track screen view
        AnalyticsManager.trackScreenView("Convert", "MessagesFragment")
    }
    
    private fun startCrop(sourceUri: Uri) {
        try {
            val destinationUri = Uri.fromFile(
                File(requireContext().cacheDir, "cropped_gallery_${System.currentTimeMillis()}.jpg")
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
                .getIntent(requireContext())
            
            cropIntent.setClass(requireContext(), ImmersiveUCropActivity::class.java)
            
            cropResultLauncher.launch(cropIntent)
        } catch (e: Exception) {
            android.util.Log.e("MessagesFragment", "Crop failed: ${e.message}", e)
            // Fallback - go to polaroid without cropping
            openPolaroidActivity(sourceUri)
        }
    }

    private fun openPolaroidActivity(uri: Uri) {
        val intent = Intent(requireContext(), PolaroidActivity::class.java).apply {
            putExtra("capturedImageUri", uri.toString())
        }
        startActivity(intent)
    }
}

