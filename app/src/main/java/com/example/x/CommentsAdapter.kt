package com.example.x

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy

/**
 * Adapter for displaying comments on a post.
 * Supports delete functionality for post owners and commenters.
 */
class CommentsAdapter(
    private val comments: MutableList<Comment>,
    private val currentUserAuthUid: String,
    private val isCurrentUserPostOwner: Boolean,  // Whether current user owns the post
    private val onDeleteClick: (Comment) -> Unit
) : RecyclerView.Adapter<CommentsAdapter.ViewHolder>() {

    data class Comment(
        val commentId: String,
        val authUid: String,
        val userId: String,
        val username: String,
        val profilePicture: String,
        val text: String,
        val createdAt: Long
    )

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val userPfp: ImageView = view.findViewById(R.id.userPfp)
        val username: TextView = view.findViewById(R.id.username)
        val commentText: TextView = view.findViewById(R.id.commentText)
        val timeAgo: TextView = view.findViewById(R.id.timeAgo)
        val btnDelete: ImageView = view.findViewById(R.id.btnDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_comment, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val comment = comments[position]
        
        // Set username
        holder.username.text = comment.username.ifEmpty { "User" }
        
        // Set comment text
        holder.commentText.text = comment.text
        
        // Set time ago
        holder.timeAgo.text = getTimeAgo(comment.createdAt)
        
        // Load profile picture
        val pfpUrl = comment.profilePicture
        if (pfpUrl.isNotEmpty() && pfpUrl.startsWith("http")) {
            Glide.with(holder.userPfp.context)
                .load(pfpUrl)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .placeholder(R.drawable.ic_default_avatar)
                .error(R.drawable.ic_default_avatar)
                .circleCrop()
                .into(holder.userPfp)
        } else {
            holder.userPfp.setImageResource(R.drawable.ic_default_avatar)
        }
        
        // Show delete button for:
        // 1. The comment author (can delete their own comment)
        // 2. The post owner (can delete any comment on their post)
        val isCommentAuthor = comment.authUid == currentUserAuthUid
        val canDelete = isCommentAuthor || isCurrentUserPostOwner
        
        holder.btnDelete.visibility = if (canDelete) View.VISIBLE else View.GONE
        
        holder.btnDelete.setOnClickListener {
            onDeleteClick(comment)
        }
    }

    override fun getItemCount() = comments.size
    
    /**
     * Remove a comment from the list (for optimistic delete).
     */
    fun removeComment(commentId: String) {
        val index = comments.indexOfFirst { it.commentId == commentId }
        if (index >= 0) {
            comments.removeAt(index)
            notifyItemRemoved(index)
        }
    }
    
    /**
     * Add a comment to the list (for optimistic insert).
     */
    fun addComment(comment: Comment) {
        comments.add(0, comment)
        notifyItemInserted(0)
    }
    
    /**
     * Convert timestamp to "time ago" format.
     */
    private fun getTimeAgo(timestamp: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - timestamp
        
        val seconds = diff / 1000
        val minutes = seconds / 60
        val hours = minutes / 60
        val days = hours / 24
        val weeks = days / 7
        val months = days / 30
        
        return when {
            seconds < 60 -> "now"
            minutes < 60 -> "${minutes}m"
            hours < 24 -> "${hours}h"
            days < 7 -> "${days}d"
            weeks < 4 -> "${weeks}w"
            else -> "${months}mo"
        }
    }
}
