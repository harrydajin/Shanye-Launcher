package com.example.carlauncher.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import com.example.carlauncher.nav.NavDeliveryProbe

/**
 * 跨屏启动检测用的透明探针页。
 *
 * 只做一件事：被启动后立即读取自己实际所在的 displayId（由系统分配，不会因为我们
 * 传了 launchDisplayId 就造假），回传给 [NavDeliveryProbe.onProbeResult]，然后关闭。
 * 页面是透明的且无动画，若 ROM 把启动改投到主屏，用户也基本看不到内容。
 */
class CrossDisplayProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = intent?.getStringExtra(NavDeliveryProbe.EXTRA_TOKEN).orEmpty()
        val actualDisplay = try {
            if (Build.VERSION.SDK_INT >= 30) {
                display?.displayId ?: -1
            } else {
                windowManager.defaultDisplay.displayId
            }
        } catch (_: Throwable) {
            -1
        }
        NavDeliveryProbe.onProbeResult(token, actualDisplay)
        finish()
        overridePendingTransition(0, 0)
    }
}