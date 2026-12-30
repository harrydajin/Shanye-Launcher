package com.example.carlauncher.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.carlauncher.data.MediaRepo
import kotlinx.coroutines.awaitCancellation

/**
 * 在页面可见期间持有 MediaRepo 的共享轮询引用，页面不可见/退后台时自动释放。
 *
 * 以前三个页面各自用 DisposableEffect watch，页面留在组合树里但已不可见时
 * 依然占着引用，MediaRepo 的 1 秒循环就会一直跑。
 */
@Composable
fun MediaRepoLifecycleWatch() {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            MediaRepo.watch(ctx)
            try {
                awaitCancellation()
            } finally {
                MediaRepo.unwatch()
            }
        }
    }
}