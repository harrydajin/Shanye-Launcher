package com.example.carlauncher.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.carlauncher.theme.CarTheme
import com.example.carlauncher.theme.LocalTokens

/**
 * 分屏右半边专用：只放音乐控制。
 *
 * 为什么不直接让桌面（MainActivity）待在右半边？实测 Android 10 上
 * home task 被挤进 split-secondary 后，task 的 bounds 会停在 [114,0][1280,720]，
 * 而真正可见的区域是 [645,0][1280,720] —— 桌面按 1166dp 排版，左边 531px
 * 被左半边的导航盖住，Dock 直接排到屏幕外面。普通 Activity 不会有这个问题
 * （同样的位置放 Chrome、Clock 都是正确宽度），所以专门做一个轻量 Activity
 * 承载右半边。
 */
class MusicPaneActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            CarTheme { Pane() }
        }
    }

    @Composable
    private fun Pane() {
        val t = LocalTokens.current
        Box(Modifier.fillMaxSize().background(t.bg)) {
            MusicScreen(
                compact = true,
                inSplit = true,
                // 分屏里退回全屏 = 关掉自己，系统会把左半边撑满
                onBackHome = { finish() },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
