package com.example.x

import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
class DashboardPagerAdapter(activity: AppCompatActivity) : FragmentStateAdapter(activity) {
    override fun getItemCount() = 4 // number of tabs/pages
    override fun createFragment(position: Int): Fragment {
        return when (position) {
            0 -> HomeFragment()
            1 -> GalleryFragment()
            2 -> MessagesFragment()
            3 -> ProfileFragment()
            else -> HomeFragment()
        }
    }
}
