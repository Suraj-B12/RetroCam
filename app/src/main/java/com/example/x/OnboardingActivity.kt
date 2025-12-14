package com.example.x

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView

import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton

class OnboardingActivity : BaseActivity() {

    private lateinit var viewPager: ViewPager2
    private lateinit var btnNext: MaterialButton
    private lateinit var btnSkip: TextView
    private lateinit var dots: List<View>
    
    private val slides = listOf(
        OnboardingSlide(
            title = "Capture",
            description = "Tap the camera button to take a photo. Your shot will be transformed into a beautiful polaroid.",
            iconRes = R.drawable.ic_camera
        ),
        OnboardingSlide(
            title = "Filters",
            description = "Choose from vintage, sepia, noir, and other retro filters to give your photos that classic look.",
            iconRes = R.drawable.ic_filters
        ),
        OnboardingSlide(
            title = "Gallery",
            description = "All your photos are saved in the Gallery tab. Long press to select multiple photos.",
            iconRes = R.drawable.ic_gallery
        ),
        OnboardingSlide(
            title = "Upload",
            description = "Share your retrofied moments with the community by tapping Upload in the photo preview.",
            iconRes = R.drawable.ic_upload
        ),
        OnboardingSlide(
            title = "Explore",
            description = "Discover what others are capturing. Like and explore retrofied photos from the community.",
            iconRes = R.drawable.ic_explore
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding)
        
        // Immersive mode
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        
        initViews()
        setupViewPager()
        setupListeners()
    }
    
    private fun initViews() {
        viewPager = findViewById(R.id.onboardingViewPager)
        btnNext = findViewById(R.id.btnNext)
        btnSkip = findViewById(R.id.btnSkip)
        
        dots = listOf(
            findViewById(R.id.dot1),
            findViewById(R.id.dot2),
            findViewById(R.id.dot3),
            findViewById(R.id.dot4),
            findViewById(R.id.dot5)
        )
    }
    
    private fun setupViewPager() {
        viewPager.adapter = OnboardingAdapter(slides)
        
        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateDots(position)
                updateButton(position)
            }
        })
    }
    
    private fun setupListeners() {
        btnNext.setOnClickListener {
            val current = viewPager.currentItem
            if (current < slides.size - 1) {
                viewPager.currentItem = current + 1
            } else {
                completeOnboarding()
            }
        }
        
        btnSkip.setOnClickListener {
            completeOnboarding()
        }
    }
    
    private fun updateDots(position: Int) {
        dots.forEachIndexed { index, dot ->
            dot.setBackgroundResource(
                if (index == position) R.drawable.dot_indicator_active
                else R.drawable.dot_indicator_inactive
            )
        }
    }
    
    private fun updateButton(position: Int) {
        if (position == slides.size - 1) {
            btnNext.text = "Get Started"
            btnSkip.visibility = View.GONE
        } else {
            btnNext.text = "Next"
            btnSkip.visibility = View.VISIBLE
        }
    }
    
    private fun completeOnboarding() {
        // Save completion flag
        CredentialsStore.getInstance(this).setOnboardingComplete(true)
        
        // Navigate to dashboard
        val intent = Intent(this, DashboardActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
        finish()
    }
    
    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()
        )
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}

data class OnboardingSlide(
    val title: String,
    val description: String,
    val iconRes: Int
)

class OnboardingAdapter(
    private val slides: List<OnboardingSlide>
) : RecyclerView.Adapter<OnboardingAdapter.SlideViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlideViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_onboarding_slide, parent, false)
        return SlideViewHolder(view)
    }

    override fun onBindViewHolder(holder: SlideViewHolder, position: Int) {
        holder.bind(slides[position])
    }

    override fun getItemCount() = slides.size

    class SlideViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val icon: ImageView = itemView.findViewById(R.id.slideIcon)
        private val title: TextView = itemView.findViewById(R.id.slideTitle)
        private val description: TextView = itemView.findViewById(R.id.slideDescription)

        fun bind(slide: OnboardingSlide) {
            icon.setImageResource(slide.iconRes)
            title.text = slide.title
            description.text = slide.description
        }
    }
}

