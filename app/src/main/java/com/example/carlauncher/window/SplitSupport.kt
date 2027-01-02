package com.example.carlauncher.window

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.content.res.XmlResourceParser
import com.example.carlauncher.data.AppInfo
import com.example.carlauncher.data.AppRepository
import org.xmlpull.v1.XmlPullParser

/** Respect an explicit opt-out even on units with the developer "force resizable" switch enabled. */
internal object SplitSupport {
    private const val NS = "http://schemas.android.com/apk/res/android"

    fun eligible(activity: Boolean?, application: Boolean?, target: Int): Boolean =
        activity ?: application ?: (target >= 24)

    private fun XmlResourceParser.resizable(resources: Resources): Boolean? {
        val literal = getAttributeValue(NS, "resizeableActivity") ?: return null
        val id = getAttributeResourceValue(NS, "resizeableActivity", 0)
        return if (id != 0) resources.getBoolean(id) else when (literal) {
            "true", "1", "-1" -> true
            "false", "0" -> false
            else -> error("unknown resizeableActivity")
        }
    }

    private fun qualified(pkg: String, name: String) = when {
        name.startsWith('.') -> pkg + name
        '.' !in name -> "$pkg.$name"
        else -> name
    }

    // Use the manifest of the resolved entry (including the target of an activity-alias).
    // Hidden ActivityInfo.resizeMode fields are unavailable on some car firmwares.
    fun supports(ctx: Context, info: ActivityInfo): Boolean {
        // These two entries only start a service and finish, leaving a Home pane behind.
        if (info.name == "com.shanoye.voice.VoiceLaunchActivity" ||
            info.name == "com.shanoye.island.IslandLaunchActivity") return false
        @Suppress("DEPRECATION")
        val home = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(info.packageName), 0)
        if (home != null) return false
        val app: ApplicationInfo = info.applicationInfo
        val target = info.targetActivity ?: info.name
        val resources = ctx.packageManager.getResourcesForApplication(app)
        resources.assets.openXmlResourceParser("AndroidManifest.xml").use { xml ->
            var application: Boolean? = null
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "manifest" -> if (xml.getAttributeValue(null, "package") != app.packageName) return false
                    "application" -> application = xml.resizable(resources)
                    "activity" -> {
                        val name = xml.getAttributeValue(NS, "name") ?: continue
                        if (qualified(app.packageName, name) == target)
                            return eligible(xml.resizable(resources), application, app.targetSdkVersion)
                    }
                }
            }
        }
        return false
    }

    data class Candidate(val app: AppInfo, val minimum: WindowMinimum)
    data class Catalog(val first: WindowMinimum, val entries: List<Candidate>) {
        private fun fits(size: PaneSizes, incoming: DockSide, item: Candidate) =
            first.fits(size.width(incoming.other), size.height) &&
                item.minimum.fits(size.width(incoming), size.height)
        fun available(size: PaneSizes, incoming: DockSide = DockSide.RIGHT) =
            entries.filter { fits(size, incoming, it) }.map { it.app }
        fun canPair(size: PaneSizes, incoming: DockSide = DockSide.RIGHT) =
            entries.any { fits(size, incoming, it) }
    }

    fun candidates(ctx: Context, left: String): Catalog {
        val prefs = ctx.getSharedPreferences("app_drawer_ui", 0)
        val hidden = prefs.getStringSet("hidden", emptySet()).orEmpty()
        val pinned = prefs.getStringSet("pinned", emptySet()).orEmpty()
        val bridge = WindowBridge(ctx)
        val first = bridge.resolve(left).minimum
        val apps = AppRepository.load(ctx).mapNotNull { item ->
            val pkg = item.packageName
            if (pkg == left || pkg == ctx.packageName || pkg in hidden) return@mapNotNull null
            val target = runCatching { bridge.resolve(pkg) }.getOrNull() ?: return@mapNotNull null
            Candidate(item, target.minimum)
        }.sortedByDescending { it.app.packageName in pinned }
        return Catalog(first, apps)
    }
}
