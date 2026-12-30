package com.example.carlauncher.data

import android.content.pm.ApplicationInfo
import java.util.Locale

/** 持久化使用固定 ID，标题和显示顺序可以调整。 */
internal enum class AppFolder(val id: String, val title: String) {
    MAP("map", "地图导航"),
    AUDIO("audio", "音乐电台"),
    MEDIA("media", "视频相册"),
    CAR("car", "车辆工具"),
    LINK("link", "互联通讯"),
    THEME("theme", "桌面美化"),
    SYSTEM("system", "系统设置"),
    TOOLS("tools", "实用工具"),
    OTHER("other", "其他应用");

    companion object {
        private val byId = entries.associateBy { it.id }

        fun decode(values: Set<String>) = buildMap {
            for (value in values) {
                val pkg = value.substringBefore(':')
                val folder = byId[value.substringAfter(':', "")] ?: continue
                if (pkg.isNotBlank()) put(pkg, folder)
            }
        }

        fun detect(app: AppInfo): AppFolder {
            val pkg = app.packageName.lowercase(Locale.ROOT)
            val name = app.label.lowercase(Locale.ROOT)
            // 车机自带应用通常没有声明 Android category。
            return when (pkg) {
                "com.syu.onekeynavi", "com.autonavi.amapauto", "com.baidu.naviauto" -> MAP
                "com.syu.music", "com.syu.radio", "com.syu.eq", "cn.kuwo.tingshucar",
                "com.tencent.qqmusiccar", "cn.kuwo.kwmusiccar",
                "com.kugou.android.auto", "com.android.music",
                    "com.google.android.apps.youtube.music" -> AUDIO
                "com.syu.video", "com.ktcp.video", "com.syu.gallery", "com.android.camera",
                    "com.android.camera2", "com.android.gallery3d", "com.google.android.apps.photos" -> MEDIA
                "com.syu.camera360", "com.syu.canbus", "com.syu.steer", "com.shanoye.obdbridge",
                "com.ovz.carscanner", "com.teyes.teyesvision", "com.mapgoo.diruite" -> CAR
                "com.syu.bt", "com.syu.carlink", "com.syu.hicar", "net.easyconn", "com.android.mms",
                    "com.android.dialer", "com.android.contacts" -> LINK
                "com.example.carwallpaper", "com.shanoye.island", "com.deluxeware.earthmoon.wp",
                "io.wallpaperengine.weclient" -> THEME
                "com.syu.settings", "com.syu.standby", "com.abupdate.fota_demo_iot",
                "com.fyt.screenbutton", "com.topjohnwu.magisk", "org.lsposed.manager",
                "com.android.settings" -> SYSTEM
                "com.android.calculator2", "com.shanoye.voice", "com.syu.filemanager",
                "com.dofun.market", "org.chromium.browser", "com.android.deskclock",
                    "com.google.android.deskclock", "com.android.calendar", "com.google.android.calendar",
                    "com.android.documentsui", "com.google.android.documentsui" -> TOOLS
                else -> {
                    val text = "$name $pkg"
                    when {
                        carWords.containsMatchIn(text) -> CAR
                        mapWords.containsMatchIn(text) -> MAP
                        linkWords.containsMatchIn(text) -> LINK
                        themeWords.containsMatchIn(text) -> THEME
                        mediaWords.containsMatchIn(text) -> MEDIA
                        audioWords.containsMatchIn(text) -> AUDIO
                        systemWords.containsMatchIn(text) -> SYSTEM
                        toolWords.containsMatchIn(text) -> TOOLS
                        else -> when (app.category) {
                            ApplicationInfo.CATEGORY_MAPS -> MAP
                            ApplicationInfo.CATEGORY_AUDIO -> AUDIO
                            ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> MEDIA
                            ApplicationInfo.CATEGORY_SOCIAL -> LINK
                            ApplicationInfo.CATEGORY_PRODUCTIVITY -> TOOLS
                            else -> OTHER
                        }
                    }
                }
            }
        }

        private val carWords = Regex("车况|胎压|行车记录|全景|倒车|方向盘|车辆|仪表|obd|tpms|canbus|dashcam")
        private val mapWords = Regex("地图|导航|路况|autonavi|amap|naviauto|\\.maps\\b|waze")
        private val linkWords = Regex("互联|投屏|蓝牙|电话|微信|通讯录|carplay|carlink|hicar|bluetooth|mirroring")
        private val themeWords = Regex("壁纸|桌面|主题|灵动岛|wallpaper|launcher")
        private val mediaWords = Regex("视频|相册|图库|影视|哔哩|抖音|酷喵|爱奇艺|bilibili|video|gallery|youtube")
        private val audioWords = Regex("音乐|电台|收音机|播客|听书|喜马拉雅|酷狗|酷我|music|radio|spotify|podcast")
        private val systemWords = Regex("设置|系统更新|待机|系统升级|settings|systemui")
        private val toolWords = Regex("文件|计算器|浏览器|天气|应用市场|时钟|语音|助手|browser|calculator|filemanager")
    }
}
