package com.example.x

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class ExploreActivity : AppCompatActivity() {

    private var postsRecyclerView: RecyclerView? = null
    private var loadingIndicator: ProgressBar? = null
    private var emptyState: LinearLayout? = null
    private var swipeRefresh: androidx.swiperefreshlayout.widget.SwipeRefreshLayout? = null
    private var adapter: SocialPostAdapter? = null
    private var emptyTitle: TextView? = null
    
    // Thread-safe list access
    @Volatile private var allPosts: List<SocialManager.SocialPost> = emptyList()
    @Volatile private var displayedPosts: MutableList<SocialManager.SocialPost> = mutableListOf()
    private var isFilterMine = false
    
    // UI elements for filtering
    private var tabAll: TextView? = null
    private var tabMine: TextView? = null
    
    // Repository for cache-first loading
    private val repository by lazy { PostRepository.getInstance(this) }
    
    // Activity lifecycle flag
    private var isActivityActive = true
    
    // Pagination - load 2 posts at a time
    private val PAGE_SIZE = 2
    private var currentPage = 0
    private var isLoadingMore = false
    private var hasMorePosts = true
    private var layoutManager: LinearLayoutManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_explore)
        
        // Full screen immersive mode
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        // Initialize views with null safety
        postsRecyclerView = findViewById(R.id.postsRecyclerView)
        loadingIndicator = findViewById(R.id.loadingIndicator)
        emptyState = findViewById(R.id.emptyState)
        emptyTitle = findViewById(R.id.emptyTitle)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        
        // Setup pull-to-refresh
        swipeRefresh?.setColorSchemeColors(android.graphics.Color.WHITE)
        swipeRefresh?.setProgressBackgroundColorSchemeColor(android.graphics.Color.parseColor("#1A1A1A"))
        swipeRefresh?.setOnRefreshListener {
            // Force sync from Firebase (bypass debounce)
            repository.syncPosts(force = true) {
                // Stop spinner when sync completes
                runOnUiThread {
                    swipeRefresh?.setRefreshing(false)
                }
            }
        }
        
        tabAll = findViewById(R.id.tabAll)
        tabMine = findViewById(R.id.tabMine)
        
        tabAll?.setOnClickListener { setFilter(false) }
        tabMine?.setOnClickListener { setFilter(true) }

        val btnBack = findViewById<ImageView>(R.id.btnBack)
        btnBack?.setOnClickListener { finish() }

        // Setup RecyclerView with pagination
        adapter = SocialPostAdapter(
            onLikeClick = { post -> handleLike(post) },
            onDeleteClick = { post -> handleDelete(post) },
            onLongPressLike = { post -> showLikedByDialog(post) }
        )
        layoutManager = LinearLayoutManager(this)
        postsRecyclerView?.layoutManager = layoutManager
        postsRecyclerView?.adapter = adapter
        
        // Add scroll listener for lazy loading
        postsRecyclerView?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                
                if (dy > 0 && !isLoadingMore && hasMorePosts) { // Scrolling down
                    val visibleItemCount = layoutManager?.childCount ?: 0
                    val totalItemCount = layoutManager?.itemCount ?: 0
                    val firstVisibleItemPosition = layoutManager?.findFirstVisibleItemPosition() ?: 0
                    
                    // Load more when user is near the end (within 3 items)
                    if ((visibleItemCount + firstVisibleItemPosition) >= totalItemCount - 3) {
                        loadMorePosts()
                    }
                }
            }
        })

        // Load initial posts
        loadPosts()
        
        // Track screen view
        AnalyticsManager.trackScreenView("Explore", "ExploreActivity")
    }
    
    override fun onDestroy() {
        super.onDestroy()
        isActivityActive = false
        
        // Clear adapter reference
        postsRecyclerView?.adapter = null
        adapter = null
    }
    
    private fun setFilter(mineOnly: Boolean) {
        if (!isActivityActive) return
        if (isFilterMine == mineOnly) return  // Skip if no change
        isFilterMine = mineOnly
        
        // Use BlurHelper for real blur transition (Android 12+ uses RenderEffect)
        BlurHelper.applyBlurTransition(postsRecyclerView) {
            // This callback runs at the blur midpoint
            
            // Update tabs with liquid glass effect
            if (mineOnly) {
                tabAll?.setBackgroundResource(0) // Transparent
                tabAll?.setTextColor(0xFF888888.toInt())
                
                tabMine?.setBackgroundResource(R.drawable.bg_glass_tab_active)
                tabMine?.setTextColor(0xFF0D0D0D.toInt())
            } else {
                tabAll?.setBackgroundResource(R.drawable.bg_glass_tab_active)
                tabAll?.setTextColor(0xFF0D0D0D.toInt())
                
                tabMine?.setBackgroundResource(0) // Transparent
                tabMine?.setTextColor(0xFF888888.toInt())
            }
            
            // Reset pagination state for the new view
            currentPage = 0
            displayedPosts.clear()
            hasMorePosts = true
            
            // Update list while blurred
            updateList()
        }
    }
    
    private fun updateList() {
        if (!isActivityActive) return
        
        // Apply filter
        val filtered = if (isFilterMine) {
            allPosts.filter { SocialManager.isOwnPost(it) }
        } else {
            allPosts
        }
        
        // Create a lookup map for O(1) access
        val freshPostMap = filtered.associateBy { it.postId }
        
        if (displayedPosts.isNotEmpty()) {
            // Update existing displayed posts with fresh data from Flow
            // Also filter out posts that no longer exist (deleted)
            val updatedDisplayList = displayedPosts.mapNotNull { displayed ->
                freshPostMap[displayed.postId] // Returns null if post was deleted
            }.toMutableList()
            
            // If all displayed posts were deleted, load initial page
            if (updatedDisplayList.isEmpty() && filtered.isNotEmpty()) {
                loadInitialPage(filtered)
                return
            }
            
            displayedPosts = updatedDisplayList
            hasMorePosts = displayedPosts.size < filtered.size
            
            adapter?.submitList(displayedPosts.toList())
        } else {
            // Initial load
            loadInitialPage(filtered)
        }
        
        // Update visibility
        if (displayedPosts.isEmpty()) {
            postsRecyclerView?.visibility = View.GONE
            emptyState?.visibility = View.VISIBLE
            emptyTitle?.text = if (isFilterMine) "You haven't posted yet" else "No moments yet"
        } else {
            postsRecyclerView?.visibility = View.VISIBLE
            emptyState?.visibility = View.GONE
        }
    }
    
    private fun loadInitialPage(posts: List<SocialManager.SocialPost>) {
        if (!isActivityActive) return
        
        val endIndex = minOf(PAGE_SIZE, posts.size)
        displayedPosts = posts.take(endIndex).toMutableList()
        hasMorePosts = posts.size > PAGE_SIZE
        currentPage = 1
        
        if (displayedPosts.isEmpty()) {
            postsRecyclerView?.visibility = View.GONE
            emptyState?.visibility = View.VISIBLE
            emptyTitle?.text = if (isFilterMine) "You haven't posted yet" else "No moments yet"
        } else {
            postsRecyclerView?.visibility = View.VISIBLE
            emptyState?.visibility = View.GONE
        }
        
        adapter?.submitList(displayedPosts.toList())
    }
    
    private fun loadMorePosts() {
        if (!isActivityActive || isLoadingMore || !hasMorePosts) return
        
        isLoadingMore = true
        
        val filtered = if (isFilterMine) {
            allPosts.filter { SocialManager.isOwnPost(it) }
        } else {
            allPosts
        }
        
        val startIndex = currentPage * PAGE_SIZE
        val endIndex = minOf(startIndex + PAGE_SIZE, filtered.size)
        
        if (startIndex >= filtered.size) {
            hasMorePosts = false
            isLoadingMore = false
            return
        }
        
        // Add next batch
        val newPosts = filtered.subList(startIndex, endIndex)
        displayedPosts.addAll(newPosts)
        currentPage++
        hasMorePosts = endIndex < filtered.size
        
        adapter?.submitList(displayedPosts.toList())
        isLoadingMore = false
    }

    private fun loadPosts() {
        loadingIndicator?.visibility = View.VISIBLE
        postsRecyclerView?.visibility = View.GONE
        emptyState?.visibility = View.GONE
        
        // Collect posts from repository (cache-first)
        lifecycleScope.launch {
            repository.posts.collectLatest { posts ->
                if (!isActivityActive) return@collectLatest
                
                loadingIndicator?.visibility = View.GONE
                swipeRefresh?.setRefreshing(false)  // Stop pull-to-refresh spinner
                allPosts = posts
                updateList()
            }
        }
        
        // Trigger background sync with Firebase
        repository.syncPosts()
    }

    private fun handleLike(post: SocialManager.SocialPost) {
        if (!isActivityActive) return
        // Use repository for optimistic update - UI updates instantly via Flow
        repository.toggleLike(post.postId) { success, newCount ->
            if (!success && isActivityActive) {
                runOnUiThread {
                    Toast.makeText(this@ExploreActivity, "Failed to update like", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun handleDelete(post: SocialManager.SocialPost) {
        if (!isActivityActive) return
        
        val dialogView = layoutInflater.inflate(R.layout.dialog_delete, null)
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        dialogView.findViewById<View>(R.id.btnCancel).setOnClickListener {
            dialog.dismiss()
        }
        
        dialogView.findViewById<View>(R.id.btnDelete).setOnClickListener {
            dialog.dismiss()
            // Use repository for optimistic delete - UI updates instantly via Flow
            repository.deletePost(post.postId) { success ->
                if (isActivityActive) {
                    runOnUiThread {
                        if (success) {
                            Toast.makeText(this, "Post deleted", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Failed to delete", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        
        dialog.show()
    }
    
    /**
     * Show dialog with list of users who liked this post.
     * Uses UserLookupService for robust authUid→user resolution.
     */
    private fun showLikedByDialog(post: SocialManager.SocialPost) {
        if (!isActivityActive || post.likedBy.isEmpty()) {
            Toast.makeText(this, "No likes yet", Toast.LENGTH_SHORT).show()
            return
        }
        
        android.util.Log.d("LikedByDialog", "Showing dialog for ${post.likedBy.size} likes")
        
        val dialogView = layoutInflater.inflate(R.layout.dialog_liked_by, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        val recycler = dialogView.findViewById<RecyclerView>(R.id.likedByRecycler)
        val emptyState = dialogView.findViewById<TextView>(R.id.emptyState)
        val btnClose = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClose)
        val dialogTitle = dialogView.findViewById<TextView>(R.id.dialogTitle)
        
        // Update title with count
        dialogTitle?.text = "Liked by (${post.likedBy.size})"
        
        btnClose.setOnClickListener { dialog.dismiss() }
        
        // Show loading state
        emptyState?.text = "Loading..."
        emptyState?.visibility = View.VISIBLE
        recycler?.visibility = View.GONE
        
        // Use UserLookupService for robust user resolution
        lifecycleScope.launch {
            val users = mutableListOf<LikedByAdapter.LikedUser>()
            
            for (authUid in post.likedBy) {
                try {
                    // Use the robust lookup service (with caching)
                    val userInfo = UserLookupService.lookupByAuthUid(authUid)
                    
                    if (userInfo != null) {
                        users.add(LikedByAdapter.LikedUser(
                            userId = userInfo.userId,
                            username = userInfo.username.ifEmpty { "User" },
                            profilePicture = userInfo.profilePicture
                        ))
                        android.util.Log.d("LikedByDialog", "Found: ${userInfo.username}")
                    } else {
                        // User not found - show formatted ID
                        android.util.Log.w("LikedByDialog", "User not found: $authUid")
                        users.add(LikedByAdapter.LikedUser(
                            userId = authUid,
                            username = "Unknown User",
                            profilePicture = ""
                        ))
                    }
                } catch (e: Exception) {
                    android.util.Log.e("LikedByDialog", "Lookup failed: ${e.message}")
                    users.add(LikedByAdapter.LikedUser(
                        userId = authUid,
                        username = "Unknown User",
                        profilePicture = ""
                    ))
                }
            }
            
            runOnUiThread {
                android.util.Log.d("LikedByDialog", "Displaying ${users.size} users")
                
                if (users.isNotEmpty()) {
                    recycler?.layoutManager = LinearLayoutManager(this@ExploreActivity)
                    recycler?.adapter = LikedByAdapter(users)
                    recycler?.visibility = View.VISIBLE
                    emptyState?.visibility = View.GONE
                } else {
                    recycler?.visibility = View.GONE
                    emptyState?.text = "No users found"
                    emptyState?.visibility = View.VISIBLE
                }
            }
        }
        
        dialog.show()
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

/**
 * Adapter for social posts
 */
/**
 * Adapter for social posts using ListAdapter and DiffUtil for smooth updates
 */
class SocialPostAdapter(
    private val onLikeClick: (SocialManager.SocialPost) -> Unit,
    private val onDeleteClick: (SocialManager.SocialPost) -> Unit,
    private val onLongPressLike: (SocialManager.SocialPost) -> Unit = {}  // New callback for like dialog
) : androidx.recyclerview.widget.ListAdapter<SocialManager.SocialPost, SocialPostAdapter.PostViewHolder>(PostDiffCallback()) {

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): PostViewHolder {
        val view = android.view.LayoutInflater.from(parent.context)
            .inflate(R.layout.item_social_post, parent, false)
        return PostViewHolder(view)
    }

    override fun onBindViewHolder(holder: PostViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class PostViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivAvatar: ImageView = itemView.findViewById(R.id.ivAvatar)
        private val tvUsername: TextView = itemView.findViewById(R.id.tvUsername)
        private val tvLocation: TextView = itemView.findViewById(R.id.tvLocation)
        private val ivPostImage: ImageView = itemView.findViewById(R.id.ivPostImage)
        private val tvCaption: TextView = itemView.findViewById(R.id.tvCaption)
        private val btnLike: ImageView = itemView.findViewById(R.id.btnLike)
        private val tvLikeCount: TextView = itemView.findViewById(R.id.tvLikeCount)
        private val btnDelete: ImageView = itemView.findViewById(R.id.btnDelete)
        private val tvTimeAgo: TextView = itemView.findViewById(R.id.tvTimeAgo)
        
        // Double-tap like views
        private val postImageContainer: View = itemView.findViewById(R.id.postImageContainer)
        private val doubleTapLikeAnimation: com.airbnb.lottie.LottieAnimationView = 
            itemView.findViewById(R.id.doubleTapLikeAnimation)
        
        // Helper for double-tap gesture (recreated on each bind)
        private var doubleTapHelper: DoubleTapLikeHelper? = null

        fun bind(post: SocialManager.SocialPost) {
            // Clean up previous helper to prevent memory leaks (skip if animation is playing)
            if (!doubleTapLikeAnimation.isAnimating) {
                doubleTapHelper?.cleanup()
            }
            
            // Basic info
            tvUsername.text = post.username
            tvLikeCount.text = post.likes.toString()
            tvTimeAgo.text = getTimeAgo(post.createdAt)
            
            // Location: Show only if available (aesthetic subtle display)
            if (post.location.isNotEmpty()) {
                tvLocation.text = post.location
                tvLocation.visibility = View.VISIBLE
            } else {
                tvLocation.visibility = View.GONE
            }
            
            // Caption logic: Hide if empty or default "retro cam"
            if (post.caption.isNotEmpty() && !post.caption.equals("retro cam", ignoreCase = true)) {
                tvCaption.text = post.caption
                tvCaption.visibility = View.VISIBLE
            } else {
                tvCaption.text = ""
                tvCaption.visibility = View.GONE
            }

            // Load profile picture
            loadProfilePicture(post)
            
            // Load post image
            loadPostImage(post)
            
            // Setup like button
            setupLikeButton(post)
            
            // Setup delete button
            setupDeleteButton(post)
            
            // Setup double-tap to like (skip if animation is currently playing)
            if (!doubleTapLikeAnimation.isAnimating) {
                setupDoubleTapLike(post)
            }
        }
        
        private fun setupDoubleTapLike(post: SocialManager.SocialPost) {
            // Clean up previous helper only if not animating
            if (!doubleTapLikeAnimation.isAnimating) {
                doubleTapHelper?.cleanup()
            }
            
            doubleTapHelper = DoubleTapLikeHelper(
                container = postImageContainer,
                lottieView = doubleTapLikeAnimation,
                onDoubleTapLike = {
                    // Only like if not already liked (prevent false increments)
                    val isCurrentlyLiked = SocialManager.hasLiked(post)
                    if (!isCurrentlyLiked) {
                        onLikeClick(post)
                    }
                }
            )
        }
        
        private fun loadProfilePicture(post: SocialManager.SocialPost) {
            // Set default first
            ivAvatar.setImageResource(R.drawable.ic_default_avatar)
            
            // Try from post data
            if (post.profilePicture.isNotEmpty() && post.profilePicture.startsWith("data:image")) {
                try {
                    val base64Data = post.profilePicture.substringAfter("base64,")
                    val imageBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                    if (bitmap != null) {
                        ivAvatar.setImageBitmap(bitmap)
                        return
                    }
                } catch (e: Exception) { }
            }
            
            // Fetch from user profile
            if (post.userId.isNotEmpty()) {
                SocialManager.loadUserProfilePicture(post.userId) { profilePicUrl ->
                    if (profilePicUrl != null && profilePicUrl.startsWith("data:image")) {
                        try {
                            val base64Data = profilePicUrl.substringAfter("base64,")
                            val imageBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                            val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                            if (bitmap != null) {
                                ivAvatar.setImageBitmap(bitmap)
                            }
                        } catch (e: Exception) { }
                    }
                }
            }
        }
        
        private fun loadPostImage(post: SocialManager.SocialPost) {
            try {
                if (post.imageData.startsWith("data:image")) {
                    val base64Data = post.imageData.substringAfter("base64,")
                    val imageBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                    ivPostImage.setImageBitmap(bitmap)
                } else {
                    Glide.with(itemView.context)
                        .load(post.imageData)
                        .placeholder(android.R.color.darker_gray)
                        .into(ivPostImage)
                }
            } catch (e: Exception) {
                ivPostImage.setImageResource(android.R.color.darker_gray)
            }
        }
        
        private fun setupLikeButton(post: SocialManager.SocialPost) {
            val isLiked = SocialManager.hasLiked(post)
            btnLike.setImageResource(
                if (isLiked) android.R.drawable.btn_star_big_on
                else android.R.drawable.btn_star_big_off
            )
            btnLike.setColorFilter(
                if (isLiked) 0xFFFFD700.toInt() else 0xFFFFFFFF.toInt()
            )
            btnLike.setOnClickListener { onLikeClick(post) }
            
            // Long-press to show who liked
            btnLike.setOnLongClickListener {
                onLongPressLike(post)
                true
            }
        }
        
        private fun setupDeleteButton(post: SocialManager.SocialPost) {
            if (SocialManager.isOwnPost(post)) {
                btnDelete.visibility = View.VISIBLE
                btnDelete.setOnClickListener { onDeleteClick(post) }
            } else {
                btnDelete.visibility = View.GONE
                btnDelete.setOnClickListener(null)
            }
        }

        private fun getTimeAgo(timestamp: Long): String {
            val now = System.currentTimeMillis()
            val diff = now - timestamp
            
            val seconds = diff / 1000
            val minutes = seconds / 60
            val hours = minutes / 60
            val days = hours / 24
            
            return when {
                days > 7 -> {
                    // Show date for older posts (IST format)
                    val sdf = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.getDefault())
                    sdf.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
                    sdf.format(java.util.Date(timestamp))
                }
                days > 0 -> "${days}d ago"
                hours > 0 -> "${hours}h ago"
                minutes > 0 -> "${minutes}m ago"
                else -> "Just now"
            }
        }
    }

    class PostDiffCallback : androidx.recyclerview.widget.DiffUtil.ItemCallback<SocialManager.SocialPost>() {
        override fun areItemsTheSame(oldItem: SocialManager.SocialPost, newItem: SocialManager.SocialPost): Boolean {
            return oldItem.postId == newItem.postId
        }

        override fun areContentsTheSame(oldItem: SocialManager.SocialPost, newItem: SocialManager.SocialPost): Boolean {
            return oldItem == newItem
        }
    }
}
