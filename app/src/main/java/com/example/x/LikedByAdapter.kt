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
 * Adapter for displaying users who liked a post.
 */
class LikedByAdapter(
    private val users: List<LikedUser>
) : RecyclerView.Adapter<LikedByAdapter.ViewHolder>() {

    data class LikedUser(
        val userId: String,
        val username: String,
        val profilePicture: String
    )

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val userPfp: ImageView = view.findViewById(R.id.userPfp)
        val username: TextView = view.findViewById(R.id.username)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_liked_user, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val user = users[position]
        
        // Set username
        holder.username.text = user.username
        
        // Load profile picture WITH CACHING for speed (pull-to-refresh clears cache when needed)
        val pfpUrl = user.profilePicture
        
        if (pfpUrl.isNotEmpty() && (pfpUrl.startsWith("http") || pfpUrl.startsWith("data:image"))) {
            Glide.with(holder.userPfp.context)
                .load(pfpUrl)
                .diskCacheStrategy(DiskCacheStrategy.ALL)  // Cache for speed
                .placeholder(R.drawable.ic_default_avatar)
                .error(R.drawable.ic_default_avatar)
                .circleCrop()
                .into(holder.userPfp)
        } else {
            holder.userPfp.setImageResource(R.drawable.ic_default_avatar)
        }
    }

    override fun getItemCount() = users.size
}
