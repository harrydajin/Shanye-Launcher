package com.example.carlauncher.window

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon as ComposeIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.carlauncher.R
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.util.UserLaunch
import kotlinx.coroutines.launch

// A real PiP activity. It follows the active media session, without opening or changing players.
class MusicPipActivity : ComponentActivity() {
    companion object {
        fun supported(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        fun open(ctx: Context) {
            val ok = supported(ctx) && runCatching {
                UserLaunch.mark()
                ctx.startActivity(Intent(ctx, MusicPipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (!ok) Toast.makeText(ctx, "这台车机未开放系统画中画", Toast.LENGTH_LONG).show()
        }
    }

    private var pendingEntry = false
    private var small by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        small = isInPictureInPictureMode
        pendingEntry = savedInstanceState == null && !small
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        // PiP is normally paused. Keep the shared watcher only while the window is visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MediaRepo.watch(applicationContext)
                var last: Boolean? = null
                try {
                    MediaRepo.state.collect { state ->
                        if (last != state.isPlaying && supported(this@MusicPipActivity)) {
                            last = state.isPlaying
                            runCatching { setPictureInPictureParams(params(state.isPlaying)) }
                        }
                    }
                } finally { MediaRepo.unwatch() }
            }
        }
        setContent { Player() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingEntry = true
        if (hasWindowFocus() && !isInPictureInPictureMode) enter()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingEntry && !isInPictureInPictureMode) enter()
    }

    private fun enter() {
        pendingEntry = false
        val ok = runCatching { enterPictureInPictureMode(params(MediaRepo.state.value.isPlaying)) }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(this, "无法进入画中画，请在系统的画中画权限中允许山野桌面", Toast.LENGTH_LONG).show()
            finishAndRemoveTask()
        }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        small = inPip
    }

    private fun params(playing: Boolean): PictureInPictureParams {
        fun action(id: String, label: String, icon: Int): RemoteAction {
            val intent = Intent(this, PipMediaReceiver::class.java).setAction(id)
            val pi = PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return RemoteAction(Icon.createWithResource(this, icon), label, label, pi)
        }
        return PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(listOf(
            action("prev", "上一首", R.drawable.ic_prev),
            if (playing) action("pause", "暂停", R.drawable.ic_pause) else action("play", "播放", R.drawable.ic_play),
            action("next", "下一首", R.drawable.ic_next)
        )).build()
    }

    @Composable
    private fun Player() {
        val media by MediaRepo.state.collectAsState()
        val sub = when {
            media.denied -> "请开启通知使用权"
            media.lyric.isNotBlank() -> media.lyric
            media.artist.isNotBlank() -> media.artist
            media.isPlaying -> "正在播放"
            else -> "跟随当前音源"
        }
        Box(Modifier.fillMaxSize().background(Color(0xFF142337)), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 650.dp).padding(if (small) 14.dp else 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val art = media.art?.takeUnless { it.isRecycled }
                    val tile = Modifier.size(if (small) 60.dp else 108.dp).clip(RoundedCornerShape(14.dp))
                    if (art != null) Image(art.asImageBitmap(), null, tile, contentScale = ContentScale.Crop)
                    else Box(tile.background(Color(0xFF25415C)), contentAlignment = Alignment.Center) {
                        ComposeIcon(Icons.Rounded.MusicNote, null, Modifier.size(32.dp), tint = Color(0xFF9DD7FF))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(media.title.ifBlank { "山野音乐" }, color = Color.White, fontSize = if (small) 17.sp else 28.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(sub, color = Color(0xFFBED3EC), fontSize = if (small) 13.sp else 18.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!small) {
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IconButton({ MediaRepo.prev(applicationContext) }) { ComposeIcon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White) }
                        IconButton({ MediaRepo.toggle(applicationContext) }) {
                            ComposeIcon(if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (media.isPlaying) "暂停" else "播放", tint = Color.White)
                        }
                        IconButton({ MediaRepo.next(applicationContext) }) { ComposeIcon(Icons.Rounded.SkipNext, "下一首", tint = Color.White) }
                        IconButton({ enter() }) { ComposeIcon(Icons.Rounded.PictureInPictureAlt, "缩回小窗", tint = Color.White) }
                        IconButton({ finishAndRemoveTask() }) { ComposeIcon(Icons.Rounded.Close, "关闭小窗", tint = Color.White) }
                    }
                }
            }
        }
    }
}

class PipMediaReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        when (intent.action) {
            "prev" -> MediaRepo.prev(app)
            "next" -> MediaRepo.next(app)
            "play" -> MediaRepo.play(app)
            "pause" -> MediaRepo.pause(app)
        }
    }
}
