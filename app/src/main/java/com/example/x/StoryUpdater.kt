package com.example.x

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

data class Story(val title: String, val subtitle: String)

class StoryAdapter(private val stories: List<Story>) :
    RecyclerView.Adapter<StoryAdapter.StoryVH>() {

    class StoryVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.storyTitle)
        val subtitle: TextView = itemView.findViewById(R.id.storySubtitle)
        val progress: ProgressBar = itemView.findViewById(R.id.storyProgress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StoryVH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_story, parent, false)
        return StoryVH(v)
    }

    override fun onBindViewHolder(holder: StoryVH, position: Int) {
        val s = stories[position]
        holder.title.text = s.title
        holder.subtitle.text = s.subtitle
        holder.progress.progress = 0
    }

    override fun getItemCount(): Int = stories.size
}
