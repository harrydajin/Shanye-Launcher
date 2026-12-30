package com.example.carlauncher.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.MusicOff
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import com.example.carlauncher.R
import com.example.carlauncher.theme.IconSet
import com.example.carlauncher.theme.LocalTheme

/**
 * 界面图标的一本总账：一个 [GlyphKind] 同时挂两套画法 ——
 *
 *  - **线性图标**（`res/drawable/ic_*.xml`，来自 Lucide，24×24、1.8 描边、圆头圆角）；
 *  - **原有的 Material 图标**（Compose 内置的圆角/实心那套）。
 *
 * 用哪一套由主题声明（[IconSet]，见 `AppTheme.iconSet`）。比亚迪那套配色偏冷、
 * 底栏是哑光深片，配线性图标干净；山野是暖色调的分层玻璃，原来的圆润图标更贴。
 *
 * 为什么做成"两种画法、一个入口"而不是各写一份界面：界面里近百处画图标，
 * 分两套就得两套布局。这里只是把"画哪一支笔的图标"收成一次判断，
 * 调用点写 `glyphPainter(GlyphKind.HOUSE)`，换主题时整屏一起换笔。
 *
 * 注意：这里只收"界面自己的图标"。应用图标（外面装的那些 App）另有来源，
 * 跟主题无关。
 */
enum class GlyphKind(val lineRes: Int, val material: ImageVector) {
    // ---- 底栏常驻键 ----
    HOUSE(R.drawable.ic_house, Icons.Rounded.Home),
    MUSIC(R.drawable.ic_music, Icons.Rounded.MusicNote),
    GRID(R.drawable.ic_grid, Icons.Rounded.Apps),
    SETTINGS(R.drawable.ic_settings, Icons.Rounded.Settings),
    BACK(R.drawable.ic_arrow_left, Icons.Rounded.ArrowBack),
    LAYERS(R.drawable.ic_layers, Icons.Rounded.Layers),
    NIGHT(R.drawable.ic_moon, Icons.Outlined.DarkMode),
    VOL_UP(R.drawable.ic_vol_up, Icons.Rounded.VolumeUp),
    VOL_DOWN(R.drawable.ic_vol_down, Icons.Rounded.VolumeDown),
    SCREEN(R.drawable.ic_monitor, Icons.Rounded.PowerSettingsNew),
    MIC(R.drawable.ic_mic, Icons.Rounded.Mic),

    // ---- 编辑态 ----
    PLUS(R.drawable.ic_plus, Icons.Rounded.Add),
    CLOSE(R.drawable.ic_close, Icons.Rounded.Close),
    RESET(R.drawable.ic_reset, Icons.Rounded.Refresh),
    CHECK(R.drawable.ic_check, Icons.Rounded.Check),

    // ---- 顶栏状态 ----
    WIFI(R.drawable.ic_wifi, Icons.Outlined.Wifi),
    BLUETOOTH(R.drawable.ic_bt, Icons.Outlined.Bluetooth),
    USB(R.drawable.ic_usb, Icons.Outlined.Usb),
    AUTO(R.drawable.ic_cloud_sun, Icons.Outlined.BrightnessAuto),
    LIGHT(R.drawable.ic_sun, Icons.Outlined.LightMode),
    DARK(R.drawable.ic_moon, Icons.Outlined.DarkMode),

    // ---- 天气 ----
    SUN(R.drawable.ic_sun, Icons.Rounded.WbSunny),
    CLOUD(R.drawable.ic_cloud, Icons.Rounded.Cloud),
    RAIN(R.drawable.ic_cloud_rain, Icons.Rounded.Grain),
    SNOW(R.drawable.ic_snow, Icons.Rounded.AcUnit),

    // ---- 导航 / 快捷 ----
    SEARCH(R.drawable.ic_search, Icons.Rounded.Search),
    NAV_HOME(R.drawable.ic_house, Icons.Rounded.Home),
    COMPANY(R.drawable.ic_building, Icons.Rounded.Business),
    FUEL(R.drawable.ic_fuel, Icons.Rounded.LocalGasStation),
    PARKING(R.drawable.ic_parking, Icons.Rounded.LocalParking),
    WASH(R.drawable.ic_droplet, Icons.Rounded.LocalCarWash),
    NAV(R.drawable.ic_nav, Icons.Rounded.Navigation),
    CHEVRON_R(R.drawable.ic_chevron_r, Icons.Rounded.ChevronRight),

    // ---- 媒体 ----
    PLAY(R.drawable.ic_play, Icons.Rounded.PlayArrow),
    PAUSE(R.drawable.ic_pause, Icons.Rounded.Pause),
    PREV(R.drawable.ic_prev, Icons.Rounded.SkipPrevious),
    NEXT(R.drawable.ic_next, Icons.Rounded.SkipNext),
    MUSIC_OFF(R.drawable.ic_music_off, Icons.Rounded.MusicOff),
    LIST_MUSIC(R.drawable.ic_list_music, Icons.Rounded.QueueMusic),
    SWAP(R.drawable.ic_swap, Icons.Rounded.SwapHoriz),
    EXT_LINK(R.drawable.ic_ext_link, Icons.Rounded.OpenInNew),
    CHEVRON_D(R.drawable.ic_chevron_d, Icons.Rounded.KeyboardArrowDown),
}

/** 按当前主题选一支笔画，交回一个统一的 [Painter] */
@Composable
fun glyphPainter(kind: GlyphKind): Painter =
    if (LocalTheme.current.iconSet == IconSet.LINE) painterResource(kind.lineRes)
    else rememberVectorPainter(kind.material)