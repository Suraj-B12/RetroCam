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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        
        // Setup pull-to-refresh with SEQUENTIAL cache clearing
        swipeRefresh?.setColorSchemeColors(android.graphics.Color.WHITE)
        swipeRefresh?.setProgressBackgroundColorSchemeColor(android.graphics.Color.parseColor("#1A1A1A"))
        swipeRefresh?.setOnRefreshListener {
            lifecycleScope.launch {
                android.util.Log.d("ExploreActivity", "Pull-to-refresh: Starting comprehensive cache clear...")
                
                // Step 1: Clear ALL memory caches SYNCHRONOUSLY (on main thread)
                SocialManager.clearCache()
                UserLookupService.clearCache()
                CommentCacheService.clearCache()
                Glide.get(this@ExploreActivity).clearMemory()
                
                android.util.Log.d("ExploreActivity", "Memory caches cleared")
                
                // Step 2: Clear disk caches in PARALLEL on IO thread
                val diskClearJobs = listOf(
                    launch(Dispatchers.IO) {
                        try {
                            Glide.get(this@ExploreActivity).clearDiskCache()
                            android.util.Log.d("ExploreActivity", "Glide disk cache cleared")
                        } catch (e: Exception) {
                            android.util.Log.w("ExploreActivity", "Glide disk clear failed: ${e.message}")
                        }
                    },
                    launch(Dispatchers.IO) {
                        try {
                            repository.clearUserCache()
                            android.util.Log.d("ExploreActivity", "Room user cache cleared")
                        } catch (e: Exception) {
                            android.util.Log.w("ExploreActivity", "Room user clear failed: ${e.message}")
                        }
                    },
                    launch(Dispatchers.IO) {
                        try {
                            ImageCacheManager.clearAllCache(this@ExploreActivity)
                            android.util.Log.d("ExploreActivity", "Image disk cache cleared")
                        } catch (e: Exception) {
                            android.util.Log.w("ExploreActivity", "Image cache clear failed: ${e.message}")
                        }
                    }
                )
                
                // Wait for ALL disk caches to clear before syncing
                diskClearJobs.joinAll()
                android.util.Log.d("ExploreActivity", "All caches cleared, starting sync...")
                
                // Step 3: Reset pagination state (LIKE TAB SWITCH)
                currentPage = 0
                displayedPosts.clear()
                hasMorePosts = true
                
                // Step 4: Now sync from Firebase with FRESH data
                repository.syncPosts(force = true) {
                    runOnUiThread {
                        swipeRefresh?.isRefreshing = false
                        android.util.Log.d("ExploreActivity", "Pull-to-refresh complete!")
                    }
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
            onLongPressLike = { post -> showLikedByDialog(post) },
            onCommentClick = { post -> showCommentsDialog(post) }
        )
        layoutManager = LinearLayoutManager(this)
        postsRecyclerView?.layoutManager = layoutManager
        postsRecyclerView?.adapter = adapter
        
        // Add scroll listener for lazy loading posts
        postsRecyclerView?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                
                // Load more posts when scrolling down near the end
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
            // Build lookup of currently displayed post IDs for O(1) lookup
            val displayedIds = displayedPosts.map { it.postId }.toSet()
            
            // Find NEW posts (in filtered but not currently displayed)
            // These are posts added since last refresh (e.g., new uploads)
            val newPosts = filtered.filter { it.postId !in displayedIds }
            
            // Update existing displayed posts with fresh data from Flow
            // Also filter out posts that no longer exist (deleted)
            val updatedDisplayList = displayedPosts.mapNotNull { displayed ->
                freshPostMap[displayed.postId] // Returns null if post was deleted
            }.toMutableList()
            
            // Add new posts to the list
            if (newPosts.isNotEmpty()) {
                android.util.Log.d("ExploreActivity", "Adding ${newPosts.size} new posts after refresh")
                updatedDisplayList.addAll(newPosts)
            }
            
            // ENFORCE LIFO ORDER: Sort by createdAt descending (newest first)
            updatedDisplayList.sortByDescending { it.createdAt }
            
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
        
        // Find the current post from cache (not the stale callback object)
        val position = displayedPosts.indexOfFirst { it.postId == post.postId }
        if (position < 0) return
        
        // Get CURRENT state from cache (important for rapid toggles)
        val currentPost = displayedPosts[position]
        val viewHolder = postsRecyclerView?.findViewHolderForAdapterPosition(position) as? SocialPostAdapter.PostViewHolder
        
        // Calculate new like state from CURRENT cache
        val userId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: return
        val wasLiked = currentPost.likedBy.contains(userId)
        val newLikes = if (wasLiked) maxOf(0, currentPost.likes - 1) else currentPost.likes + 1
        val newIsLiked = !wasLiked
        
        // Update UI directly in ViewHolder (ISOLATED - doesn't touch comments)
        viewHolder?.updateLikeUI(newLikes, newIsLiked)
        
        // Update cache immediately (optimistic update)
        val newLikedBy = if (wasLiked) {
            currentPost.likedBy.filter { it != userId }
        } else {
            currentPost.likedBy + userId
        }
        val updatedPost = currentPost.copy(likes = newLikes, likedBy = newLikedBy)
        displayedPosts[position] = updatedPost
        
        // Also update allPosts cache for consistency
        val allPostsIdx = allPosts.indexOfFirst { it.postId == post.postId }
        if (allPostsIdx >= 0) {
            allPosts = allPosts.toMutableList().also { it[allPostsIdx] = updatedPost }
        }
        
        // Persist to Firebase (background, no UI update needed - cache is source of truth)
        SocialManager.toggleLike(post.postId) { success, _ ->
            if (!success && isActivityActive) {
                // Rollback cache and UI on failure
                runOnUiThread {
                    Toast.makeText(this@ExploreActivity, "Failed to update like", Toast.LENGTH_SHORT).show()
                    val pos = displayedPosts.indexOfFirst { it.postId == post.postId }
                    if (pos >= 0) {
                        displayedPosts[pos] = currentPost  // Restore from before
                        val vh = postsRecyclerView?.findViewHolderForAdapterPosition(pos) as? SocialPostAdapter.PostViewHolder
                        vh?.updateLikeUI(currentPost.likes, wasLiked)
                        
                        // Restore allPosts too
                        val aIdx = allPosts.indexOfFirst { it.postId == post.postId }
                        if (aIdx >= 0) {
                            allPosts = allPosts.toMutableList().also { it[aIdx] = currentPost }
                        }
                    }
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
        
        // Apply layout AFTER show() for proper sizing
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.85).toInt(),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )
    }
    /**
     * Show dialog with list of users who liked this post.
     * Features:
     * - Lazy loading: loads 10 users initially, more on scroll
     * - Parallel batch lookup for speed
     * - Fallback to stale cache on network errors
     */
    private fun showLikedByDialog(post: SocialManager.SocialPost) {
        if (!isActivityActive || post.likedBy.isEmpty()) {
            Toast.makeText(this, "No likes yet", Toast.LENGTH_SHORT).show()
            return
        }
        
        val totalLikes = post.likedBy.size
        android.util.Log.d("LikedByDialog", "Showing dialog for $totalLikes likes")
        
        val dialogView = layoutInflater.inflate(R.layout.dialog_liked_by, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        val recycler = dialogView.findViewById<RecyclerView>(R.id.likedByRecycler)
        val emptyStateContainer = dialogView.findViewById<View>(R.id.emptyStateContainer)
        val emptyState = dialogView.findViewById<TextView>(R.id.emptyState)
        val emptyProgress = dialogView.findViewById<View>(R.id.emptyProgress)
        val loadingProgress = dialogView.findViewById<View>(R.id.loadingProgress)
        val btnClose = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClose)
        val dialogTitle = dialogView.findViewById<TextView>(R.id.dialogTitle)
        
        // Update title with count
        dialogTitle?.text = "Liked by ($totalLikes)"
        btnClose?.setOnClickListener { dialog.dismiss() }
        
        // Show loading state
        emptyStateContainer?.visibility = View.VISIBLE
        emptyProgress?.visibility = View.VISIBLE
        emptyState?.text = "Loading..."
        recycler?.visibility = View.GONE
        
        // Lazy loading state
        val PAGE_SIZE = 10
        val loadedUsers = mutableListOf<LikedByAdapter.LikedUser>()
        var currentPage = 0
        var isLoadingMore = false
        var hasMoreUsers = totalLikes > PAGE_SIZE
        
        // Setup RecyclerView with scroll listener for lazy loading
        val likedByLayoutManager = LinearLayoutManager(this)
        recycler?.layoutManager = likedByLayoutManager
        
        // Function to load next page of users
        fun loadNextPage() {
            if (isLoadingMore) return
            isLoadingMore = true
            
            val startIndex = currentPage * PAGE_SIZE
            val endIndex = minOf(startIndex + PAGE_SIZE, totalLikes)
            val uidsToFetch = post.likedBy.subList(startIndex, endIndex)
            
            android.util.Log.d("LikedByDialog", "Loading page $currentPage: users $startIndex-$endIndex")
            
            lifecycleScope.launch {
                try {
                    // Use parallel batch lookup with timeout
                    val userMap = UserLookupService.lookupBatchParallel(
                        authUids = uidsToFetch,
                        pageSize = PAGE_SIZE,
                        timeout = 8_000L
                    )
                    
                    val newUsers = uidsToFetch.map { authUid ->
                        val userInfo = userMap[authUid]
                        if (userInfo != null) {
                            LikedByAdapter.LikedUser(
                                userId = userInfo.userId,
                                username = userInfo.username.ifEmpty { "User" },
                                profilePicture = userInfo.profilePicture
                            )
                        } else {
                            LikedByAdapter.LikedUser(
                                userId = authUid,
                                username = "Unknown User",
                                profilePicture = ""
                            )
                        }
                    }
                    
                    withContext(Dispatchers.Main) {
                        loadedUsers.addAll(newUsers)
                        currentPage++
                        hasMoreUsers = endIndex < totalLikes
                        
                        if (recycler?.adapter == null) {
                            // First page - create adapter
                            recycler?.adapter = LikedByAdapter(loadedUsers)
                            recycler?.visibility = View.VISIBLE
                            emptyStateContainer?.visibility = View.GONE
                        } else {
                            // Subsequent pages - notify adapter
                            recycler?.adapter?.notifyItemRangeInserted(
                                loadedUsers.size - newUsers.size,
                                newUsers.size
                            )
                        }
                        
                        android.util.Log.d("LikedByDialog", "Loaded ${loadedUsers.size}/$totalLikes users")
                        isLoadingMore = false
                    }
                } catch (e: Exception) {
                    android.util.Log.e("LikedByDialog", "Page load failed: ${e.message}")
                    withContext(Dispatchers.Main) {
                        isLoadingMore = false
                        if (loadedUsers.isEmpty()) {
                            emptyProgress?.visibility = View.GONE
                            emptyState?.text = "Failed to load users"
                            emptyStateContainer?.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
        
        // Add scroll listener for lazy loading more users
        recycler?.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && hasMoreUsers && !isLoadingMore) {
                    val visibleCount = likedByLayoutManager.childCount
                    val totalCount = likedByLayoutManager.itemCount
                    val firstVisible = likedByLayoutManager.findFirstVisibleItemPosition()
                    
                    // Load more when near bottom (within 3 items)
                    if ((visibleCount + firstVisible) >= totalCount - 3) {
                        loadNextPage()
                    }
                }
            }
        })
        
        // Load first page
        loadNextPage()
        
        dialog.show()
    }
    
    /**
     * Show dialog with comments for a post.
     * Features:
     * - Add new comments
     * - Delete own comments or any if post owner
     * - Real-time user lookup for PFPs
     */
    private fun showCommentsDialog(post: SocialManager.SocialPost) {
        if (!isActivityActive) return
        
        val dialogView = layoutInflater.inflate(R.layout.dialog_comments, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        val recycler = dialogView.findViewById<RecyclerView>(R.id.commentsRecycler)
        val emptyStateContainer = dialogView.findViewById<View>(R.id.emptyStateContainer)
        val emptyState = dialogView.findViewById<TextView>(R.id.emptyState)
        val emptyProgress = dialogView.findViewById<View>(R.id.emptyProgress)
        val btnClose = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClose)
        val dialogTitle = dialogView.findViewById<TextView>(R.id.dialogTitle)
        val commentInput = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.commentInput)
        val btnSend = dialogView.findViewById<ImageView>(R.id.btnSend)
        
        dialogTitle?.text = "Comments (${post.commentCount})"
        btnClose?.setOnClickListener { dialog.dismiss() }
        
        // Character counter for comment input
        val commentCharCounter = dialogView.findViewById<TextView>(R.id.commentCharCounter)
        commentInput?.filters = arrayOf(android.text.InputFilter.LengthFilter(100))
        commentInput?.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val len = s?.length ?: 0
                commentCharCounter?.text = "$len/100"
                commentCharCounter?.setTextColor(
                    if (len >= 100) android.graphics.Color.parseColor("#FF6B6B")
                    else if (len >= 80) android.graphics.Color.parseColor("#FFB347")
                    else android.graphics.Color.parseColor("#666666")
                )
            }
        })
        
        // Show loading state
        emptyStateContainer?.visibility = View.VISIBLE
        emptyProgress?.visibility = View.VISIBLE
        emptyState?.text = "Loading comments..."
        recycler?.visibility = View.GONE
        
        val currentUserAuthUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid ?: ""
        val isPostOwner = SocialManager.isOwnPost(post)
        val commentsList = mutableListOf<CommentsAdapter.Comment>()
        
        // Setup RecyclerView
        recycler?.layoutManager = LinearLayoutManager(this)
        
        // Setup adapter with delete callback
        val adapter = CommentsAdapter(
            comments = commentsList,
            currentUserAuthUid = currentUserAuthUid,
            isCurrentUserPostOwner = isPostOwner,
            onDeleteClick = { comment ->
                // Show confirmation dialog
                showDeleteCommentConfirmation(post.postId, comment, dialog, dialogTitle, commentsList)
            }
        )
        recycler?.adapter = adapter
        
        // Load comments with cache-first strategy
        lifecycleScope.launch {
            try {
                // Helper to convert and display comments
                fun displayComments(comments: List<CommentCacheService.EnrichedComment>) {
                    val adapterComments = comments.map { c ->
                        CommentsAdapter.Comment(
                            commentId = c.commentId,
                            authUid = c.authUid,
                            userId = c.userId,
                            username = c.username,
                            profilePicture = c.profilePicture,
                            text = c.text,
                            createdAt = c.createdAt
                        )
                    }
                    
                    commentsList.clear()
                    commentsList.addAll(adapterComments)
                    adapter.notifyDataSetChanged()
                    
                    dialogTitle?.text = "Comments (${comments.size})"
                    
                    if (comments.isEmpty()) {
                        emptyProgress?.visibility = View.GONE
                        emptyState?.text = "No comments yet. Be the first!"
                        emptyStateContainer?.visibility = View.VISIBLE
                        recycler?.visibility = View.GONE
                    } else {
                        emptyStateContainer?.visibility = View.GONE
                        recycler?.visibility = View.VISIBLE
                    }
                }
                
                // Step 1: Show cached data instantly (stale-while-revalidate)
                val cached = CommentCacheService.getCachedComments(post.postId)
                if (cached != null) {
                    withContext(Dispatchers.Main) {
                        displayComments(cached)
                        android.util.Log.d("Comments", "Showed ${cached.size} cached comments instantly")
                    }
                }
                
                // Step 2: Fetch fresh data (will be instant if cache is valid)
                val fresh = CommentCacheService.getCommentsEnriched(
                    postId = post.postId,
                    forceRefresh = cached != null  // Only force if we showed cached first
                )
                
                // Step 3: Update display if data changed
                withContext(Dispatchers.Main) {
                    if (cached != fresh || cached == null) {
                        displayComments(fresh)
                        android.util.Log.d("Comments", "Updated with ${fresh.size} fresh comments")
                    }
                    
                    // Ensure loading state is cleared
                    emptyProgress?.visibility = View.GONE
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    android.util.Log.e("Comments", "Load failed: ${e.message}")
                    // Try to show stale cache as fallback
                    val stale = CommentCacheService.getCachedComments(post.postId)
                    if (stale != null && stale.isNotEmpty()) {
                        val adapterComments = stale.map { c ->
                            CommentsAdapter.Comment(
                                commentId = c.commentId,
                                authUid = c.authUid,
                                userId = c.userId,
                                username = c.username,
                                profilePicture = c.profilePicture,
                                text = c.text,
                                createdAt = c.createdAt
                            )
                        }
                        commentsList.clear()
                        commentsList.addAll(adapterComments)
                        adapter.notifyDataSetChanged()
                        
                        dialogTitle?.text = "Comments (${stale.size}) - Offline"
                        emptyStateContainer?.visibility = View.GONE
                        recycler?.visibility = View.VISIBLE
                    } else {
                        emptyProgress?.visibility = View.GONE
                        emptyState?.text = "Failed to load comments"
                    }
                }
            }
        }
        
        // Handle send button
        btnSend?.setOnClickListener {
            val text = commentInput?.text?.toString()?.trim() ?: ""
            if (text.isEmpty()) {
                Toast.makeText(this, "Enter a comment", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            // Disable input while sending
            commentInput?.isEnabled = false
            btnSend.isEnabled = false
            
            SocialManager.addComment(post.postId, text) { success, commentId ->
                commentInput?.isEnabled = true
                btnSend.isEnabled = true
                
                if (success && commentId != null) {
                    // Clear input
                    commentInput?.text?.clear()
                    
                    // Get current user info for the new comment
                    val userInfo = UserLookupService.getCachedUser(currentUserAuthUid)
                    val newComment = CommentsAdapter.Comment(
                        commentId = commentId,
                        authUid = currentUserAuthUid,
                        userId = userInfo?.userId ?: "",
                        username = userInfo?.username ?: "You",
                        profilePicture = userInfo?.profilePicture ?: "",
                        text = text,
                        createdAt = System.currentTimeMillis()
                    )
                    
                    // Optimistic update in dialog
                    adapter.addComment(newComment)
                    recycler?.scrollToPosition(0)
                    
                    // Update title count
                    dialogTitle?.text = "Comments (${commentsList.size})"
                    
                    // Update CommentCacheService with new comment
                    val enrichedComment = CommentCacheService.EnrichedComment(
                        commentId = commentId,
                        authUid = currentUserAuthUid,
                        userId = userInfo?.userId ?: "",
                        username = userInfo?.username ?: "You",
                        profilePicture = userInfo?.profilePicture ?: "",
                        text = text,
                        createdAt = System.currentTimeMillis()
                    )
                    CommentCacheService.addCommentToCache(post.postId, enrichedComment)
                    
                    // === UPDATE CACHE AND MAIN FEED UI ===
                    val position = displayedPosts.indexOfFirst { it.postId == post.postId }
                    if (position >= 0) {
                        // Update cache with new comment count
                        val currentPost = displayedPosts[position]
                        val newCommentCount = currentPost.commentCount + 1
                        val updatedPost = currentPost.copy(commentCount = newCommentCount)
                        displayedPosts[position] = updatedPost
                        
                        // Update allPosts cache too
                        val allIdx = allPosts.indexOfFirst { it.postId == post.postId }
                        if (allIdx >= 0) {
                            allPosts = allPosts.toMutableList().also { it[allIdx] = updatedPost }
                        }
                        
                        // Update main feed UI directly (ISOLATED from likes)
                        val viewHolder = postsRecyclerView?.findViewHolderForAdapterPosition(position) as? SocialPostAdapter.PostViewHolder
                        viewHolder?.updateCommentUI(newCommentCount, true)  // User just commented, so hasUserCommented = true
                    }
                    
                    // Show recycler if it was hidden
                    if (recycler?.visibility != View.VISIBLE) {
                        emptyStateContainer?.visibility = View.GONE
                        recycler?.visibility = View.VISIBLE
                    }
                    
                    // Hide keyboard
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.hideSoftInputFromWindow(commentInput?.windowToken, 0)
                } else {
                    Toast.makeText(this, "Failed to add comment", Toast.LENGTH_SHORT).show()
                }
            }
        }
        
        dialog.show()
        
        // Apply layout
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )
    }
    
    /**
     * Show confirmation dialog before deleting a comment.
     */
    private fun showDeleteCommentConfirmation(
        postId: String,
        comment: CommentsAdapter.Comment,
        parentDialog: AlertDialog,
        titleView: TextView?,
        commentsList: MutableList<CommentsAdapter.Comment>
    ) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_delete, null)
        val confirmDialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        confirmDialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        // Fix title for comment deletion
        dialogView.findViewById<TextView>(R.id.dialogTitle)?.text = "Delete Comment"
        
        dialogView.findViewById<TextView>(R.id.dialogMessage)?.text = 
            "Are you sure you want to delete this comment?"
        
        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            confirmDialog.dismiss()
        }
        
        dialogView.findViewById<View>(R.id.btnDelete)?.setOnClickListener {
            confirmDialog.dismiss()
            
            // Optimistic delete from dialog
            val adapter = (parentDialog.findViewById<RecyclerView>(R.id.commentsRecycler)?.adapter) 
                as? CommentsAdapter
            adapter?.removeComment(comment.commentId)
            
            // Update title count
            titleView?.text = "Comments (${commentsList.size})"
            
            // Update CommentCacheService
            CommentCacheService.removeCommentFromCache(postId, comment.commentId)
            
            // === UPDATE CACHE AND MAIN FEED UI ===
            val position = displayedPosts.indexOfFirst { it.postId == postId }
            if (position >= 0) {
                val currentPost = displayedPosts[position]
                val newCommentCount = maxOf(0, currentPost.commentCount - 1)
                val updatedPost = currentPost.copy(commentCount = newCommentCount)
                displayedPosts[position] = updatedPost
                
                // Update allPosts cache too
                val allIdx = allPosts.indexOfFirst { it.postId == postId }
                if (allIdx >= 0) {
                    allPosts = allPosts.toMutableList().also { it[allIdx] = updatedPost }
                }
                
                // Check if current user still has comments in the list
                val currentUserUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                val hasUserCommented = commentsList.any { it.authUid == currentUserUid }
                
                // Update main feed UI directly (ISOLATED from likes)
                val viewHolder = postsRecyclerView?.findViewHolderForAdapterPosition(position) as? SocialPostAdapter.PostViewHolder
                viewHolder?.updateCommentUI(newCommentCount, hasUserCommented)
            }
            
            // Delete from Firebase
            SocialManager.deleteComment(postId, comment.commentId) { success ->
                if (!success) {
                    Toast.makeText(this, "Failed to delete comment", Toast.LENGTH_SHORT).show()
                    // TODO: Restore comment on failure
                }
            }
        }
        
        confirmDialog.show()
        
        // Apply 80% width layout (10% gap on each side)
        confirmDialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.80).toInt(),
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )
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
    private val onLongPressLike: (SocialManager.SocialPost) -> Unit = {},
    private val onCommentClick: (SocialManager.SocialPost) -> Unit = {}  // Callback for comment dialog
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
        private val btnComment: ImageView = itemView.findViewById(R.id.btnComment)
        private val tvCommentCount: TextView = itemView.findViewById(R.id.tvCommentCount)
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
            
            // Use cached comment count from post object (synced by PostRepository)
            // This eliminates the N+1 query problem where each post fetched comments separately
            tvCommentCount.text = post.commentCount.toString()
            
            // Check if current user has commented using CommentCacheService (cache-only, no network)
            // Icon will be accurate after user opens comment dialog once (which populates cache)
            val currentUserUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
            val hasUserCommentedCached = CommentCacheService.hasUserCommented(post.postId, currentUserUid)
            
            // Set state from cache only - no background fetch to save Firebase reads
            btnComment.setColorFilter(
                if (hasUserCommentedCached) 0xFFFFD700.toInt() else 0xFFFFFFFF.toInt()
            )
            
            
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
            
            // Setup comment button
            setupCommentButton(post)
            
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
            
            // ALWAYS fetch FRESH profile picture from Firebase (ignore stale embedded URLs)
            // This ensures PFPs stay in sync when users update them
            if (post.userId.isNotEmpty()) {
                SocialManager.loadUserProfilePicture(post.userId, forceRefresh = false) { fetchedUrl ->
                    if (fetchedUrl != null && fetchedUrl.isNotEmpty()) {
                        when {
                            fetchedUrl.startsWith("http") -> {
                                try {
                                    Glide.with(itemView.context)
                                        .load(fetchedUrl)
                                        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                                        .skipMemoryCache(true)
                                        .circleCrop()
                                        .placeholder(R.drawable.ic_default_avatar)
                                        .error(R.drawable.ic_default_avatar)
                                        .into(ivAvatar)
                                } catch (e: Exception) {
                                    // View might be recycled
                                }
                            }
                            fetchedUrl.startsWith("data:image") -> {
                                try {
                                    val base64Data = fetchedUrl.substringAfter("base64,")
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
            }
        }
        
        private fun loadPostImage(post: SocialManager.SocialPost) {
            try {
                // Get best available image source (URL preferred over Base64)
                val imageSource = post.getDisplayImageUrl()
                
                when {
                    // Cloudinary URL or any HTTP URL - use Glide with caching
                    imageSource.startsWith("http") -> {
                        Glide.with(itemView.context)
                            .load(imageSource)
                            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.ALL)
                            .placeholder(android.R.color.darker_gray)
                            .error(android.R.color.darker_gray)
                            .into(ivPostImage)
                    }
                    // Local file path
                    imageSource.startsWith("file://") -> {
                        Glide.with(itemView.context)
                            .load(imageSource)
                            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.ALL)
                            .into(ivPostImage)
                    }
                    // Legacy Base64 data
                    imageSource.startsWith("data:image") -> {
                        val base64Data = imageSource.substringAfter("base64,")
                        val imageBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT)
                        val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                        ivPostImage.setImageBitmap(bitmap)
                    }
                    // Fallback: try as URL anyway
                    imageSource.isNotEmpty() -> {
                        Glide.with(itemView.context)
                            .load(imageSource)
                            .placeholder(android.R.color.darker_gray)
                            .into(ivPostImage)
                    }
                    else -> {
                        ivPostImage.setImageResource(android.R.color.darker_gray)
                    }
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
        
        private fun setupCommentButton(post: SocialManager.SocialPost) {
            btnComment.setOnClickListener {
                onCommentClick(post)
            }
        }
        
        /**
         * Update only like-related UI (ISOLATED from comments).
         * This allows like updates without triggering full rebind.
         */
        fun updateLikeUI(newLikes: Int, isLiked: Boolean) {
            tvLikeCount.text = newLikes.toString()
            btnLike.setImageResource(
                if (isLiked) android.R.drawable.btn_star_big_on
                else android.R.drawable.btn_star_big_off
            )
            btnLike.setColorFilter(
                if (isLiked) 0xFFFFD700.toInt() else 0xFFFFFFFF.toInt()
            )
        }
        
        /**
         * Update only comment-related UI (ISOLATED from likes).
         * This allows comment updates without triggering full rebind.
         */
        fun updateCommentUI(newCount: Int, hasUserCommented: Boolean) {
            tvCommentCount.text = newCount.toString()
            btnComment.setColorFilter(
                if (hasUserCommented) 0xFFFFD700.toInt() else 0xFFFFFFFF.toInt()
            )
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
