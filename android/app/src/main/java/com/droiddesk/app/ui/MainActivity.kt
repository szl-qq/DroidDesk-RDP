package com.droiddesk.app.ui

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.droiddesk.app.R
import com.droiddesk.app.databinding.ActivityMainBinding

/**
 * 应用主框架：底部导航切换三个独立页面（电脑 / 设置 / 帮助与关于），
 * 每个页面一个界面，用 Fragment show/hide 保留各自滚动位置与输入状态。
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var currentTag = ""

    private companion object {
        const val TAG_PC = "page_pc"
        const val TAG_SETTINGS = "page_settings"
        const val TAG_ABOUT = "page_about"
        const val KEY_TAB = "current_tab"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val initialTag = savedInstanceState?.getString(KEY_TAB) ?: TAG_PC
        showPage(initialTag, force = true)
        binding.bottomNav.selectedItemId = tabIdOf(initialTag)

        binding.bottomNav.setOnItemSelectedListener { item ->
            showPage(tagOf(item.itemId))
            true
        }

        // 在“设置”“帮助”页按返回键先回到“电脑”页，再按一次才退出应用
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTag != TAG_PC) {
                    binding.bottomNav.selectedItemId = R.id.nav_pc
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TAB, currentTag)
    }

    private fun tabIdOf(tag: String): Int = when (tag) {
        TAG_SETTINGS -> R.id.nav_settings
        TAG_ABOUT -> R.id.nav_about
        else -> R.id.nav_pc
    }

    private fun tagOf(id: Int): String = when (id) {
        R.id.nav_settings -> TAG_SETTINGS
        R.id.nav_about -> TAG_ABOUT
        else -> TAG_PC
    }

    private fun showPage(tag: String, force: Boolean = false) {
        if (!force && tag == currentTag) return
        val fm = supportFragmentManager
        val tx = fm.beginTransaction().setReorderingAllowed(true)
        val target = fm.findFragmentByTag(tag) ?: when (tag) {
            TAG_SETTINGS -> SettingsFragment()
            TAG_ABOUT -> AboutFragment()
            else -> PcListFragment()
        }
        for (f in fm.fragments) {
            if (f !== target && f.isAdded && !f.isHidden) tx.hide(f)
        }
        if (target.isAdded) tx.show(target) else tx.add(R.id.contentContainer, target, tag)
        tx.commitAllowingStateLoss()
        currentTag = tag
    }
}
