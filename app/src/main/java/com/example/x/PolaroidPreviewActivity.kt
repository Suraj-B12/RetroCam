package com.example.x

import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.widget.ImageView


class PolaroidPreviewActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // use the same layout you pasted (file name is usually activity_polaroid.xml)
        setContentView(R.layout.activity_polaroid)

        val imagePath = intent.getStringExtra("photoPath")
        val imageView = findViewById<ImageView>(R.id.polaroidImage)

        // Hide loader / extra controls for preview mode
        findViewById<View>(R.id.loaderGroup)?.visibility = View.GONE
        findViewById<View>(R.id.processingHint)?.visibility = View.GONE
        findViewById<View>(R.id.controlsContainer)?.visibility = View.GONE

        if (!imagePath.isNullOrEmpty()) {
            val bitmap = BitmapFactory.decodeFile(imagePath)
            imageView.setImageBitmap(bitmap)
        }
    }
}

