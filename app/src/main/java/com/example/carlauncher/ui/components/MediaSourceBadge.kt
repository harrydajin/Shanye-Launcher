package com.example.carlauncher.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.carlauncher.data.AppRepository
import com.example.carlauncher.data.roundCorners
import com.example.carlauncher.music.UsbPlayer

/**
 * 当前播放来源的小图标角标，和灵动岛胶囊封面上那枚一致。
 *
 * 普通音乐 App 取应用图标（优先主题图标层，和自己图标库保持同源），
 * U 盘播放没有可用的应用包，画 USB 标识兜底。
 */
@Composable
fun MediaSourceBadge(
    pkg: String,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    corner: Dp = 7.dp,
) {
    if (pkg.isBlank()) return
    val ctx = LocalContext.current
    val usb = pkg == UsbPlayer.PKG
    val icon = remember(pkg) {
        if (usb) null else loadSourceIcon(ctx, pkg)
    }
    if (icon == null && !usb) return
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .size(size)
            .shadow(3.dp, shape, clip = false)
            .clip(shape)
            .background(Color(0xE60B0F15))
            .border(0.75.dp, Color(0x40FFFFFF), shape)
            .padding(if (size >= 18.dp) 1.5.dp else 1.dp),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(corner * 0.72f)),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                painter = glyphPainter(GlyphKind.USB),
                contentDescription = "U盘音乐",
                tint = Color(0xFFE8F2FA),
                modifier = Modifier.fillMaxSize(0.62f)
            )
        }
    }
}

/** 优先走桌面统一的应用图标（含主题图标层），失败时退回系统原始图标再裁圆角 */
private fun loadSourceIcon(ctx: android.content.Context, pkg: String): ImageBitmap? {
    AppRepository.iconOf(ctx, pkg)?.icon?.let { return it }
    return runCatching {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, 72, 72)
        d.draw(c)
        bmp.roundCorners().asImageBitmap()
    }.getOrNull()
}