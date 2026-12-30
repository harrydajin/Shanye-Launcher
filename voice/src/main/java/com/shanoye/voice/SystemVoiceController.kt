package com.shanoye.voice

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.example.carshared.RootAccess
import java.io.File

/**
 * 车机预装系统语音（com.syu.voice）的探测与管理。
 *
 * 系统语音是系统签名应用，数据目录和包启停都只能通过 Root 修改：
 *   - 包启停：pm disable-user / pm enable
 *   - 免唤醒控制命令：shared_prefs/com.syu.voice.xml 里的 wake_ctrl
 *
 * 首次启动语音 App 时扫描一次，只有设备上存在 com.syu.voice 才会把
 * 「系统语音」页加入设置页；之后检测到安装也会自动补齐。
 *
 * Root 权限不静默探测：未授权时由页面上的「获取 Root 权限」按钮主动发起，
 * 避免只是打开页面就在后台弹出一个没人处理的授权框。
 */
object SystemVoiceController {

    const val PACKAGE = "com.syu.voice"
    private const val PREFS_XML =
        "/data/data/com.syu.voice/shared_prefs/com.syu.voice.xml"
    private const val PREFS_NAME = "voice_prefs"
    private const val KEY_SCANNED = "system_voice_scanned"
    private const val KEY_EVER_DETECTED = "system_voice_ever_detected"
    private const val KEY_ROOT_GRANTED = "system_voice_root_granted"

    /** 系统语音偏好里的键：语音唤醒功能 / 免唤醒控制命令 */
    const val KEY_WAKE_SWITCH = "wake_switch"
    const val KEY_WAKE_CTRL = "wake_ctrl"

    data class State(
        val installed: Boolean,
        val enabled: Boolean,
        val hasRoot: Boolean,
        val wakeCtrl: Boolean?,
        val wakeSwitch: Boolean?,
        val error: String? = null
    )

    data class ControlResult(
        val ok: Boolean,
        val message: String? = null
    )

    data class WakeFreeGroup(
        val title: String,
        val scene: String,
        val commands: List<String>
    )

    /**
     * 系统语音的免唤醒词库（从系统语音 APK 的 WakeManager 中整理）。
     * 这些指令只在系统语音已启用且 wake_ctrl=true 时生效，并按当前前台场景动态注册。
     */
    val WAKE_FREE_GROUPS: List<WakeFreeGroup> = listOf(
        WakeFreeGroup(
            title = "音乐播放",
            scene = "当前在放歌（酷我 / 本地音乐 / 蓝牙音乐）",
            commands = listOf(
                "下一曲", "下一首", "上一曲", "上一首",
                "开始播放", "继续播放", "音乐播放", "播放音乐",
                "暂停播放", "音乐暂停", "暂停音乐"
            )
        ),
        WakeFreeGroup(
            title = "收音机",
            scene = "当前在收音机界面",
            commands = listOf(
                "下一个台", "上一个台", "搜台", "开始扫台", "搜下一个台", "搜上一个台"
            )
        ),
        WakeFreeGroup(
            title = "桌面",
            scene = "停在桌面时直接说",
            commands = listOf(
                "打开收音机", "打开蓝牙音乐", "打开蓝牙", "打开通讯",
                "打开音乐", "打开视频", "打开导航",
                "返回主页", "返回主界面", "打开屏幕", "关闭屏幕",
                "增大音量", "音量增大", "减小音量", "音量减小"
            )
        ),
        WakeFreeGroup(
            title = "全景与窄道（需硬件支持）",
            scene = "车机支持 360 全景时生效",
            commands = listOf(
                "打开三六零", "打开全景", "打开三六零全景", "打开全景三六零",
                "关闭三六零", "关闭全景", "关闭三六零全景", "关闭流媒体",
                "关闭窄道模式", "退出全景", "退出三六零", "退出三六零全景"
            )
        ),
        WakeFreeGroup(
            title = "任意前台应用",
            scene = "按当前应用动态生成",
            commands = listOf("关闭 + 当前应用名", "例如：关闭微信 / 关闭音乐 / 关闭视频")
        )
    )

    @Volatile
    private var rootChecked: Boolean = false

    @Volatile
    private var rootGranted: Boolean = false

    private fun rootPrefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前已知的 Root 状态（不触发 su 授权框）；供页面先渲染按钮状态用。 */
    fun cachedRootState(ctx: Context): Boolean {
        if (rootChecked) return rootGranted
        rootGranted = rootPrefs(ctx).getBoolean(KEY_ROOT_GRANTED, false)
        rootChecked = true
        return rootGranted
    }

    /**
     * 主动申请 Root 权限：会触发 Root 管理器的授权弹窗并等待用户点「允许」。
     * 调用方必须放在后台线程。
     */
    fun requestRootPermission(ctx: Context, timeoutSec: Long = 45L): RootAccess.Result {
        val res = RootAccess.request(timeoutSec)
        rootChecked = true
        rootGranted = res.granted
        rootPrefs(ctx).edit().putBoolean(KEY_ROOT_GRANTED, res.granted).apply()
        return res
    }

    /**
     * 首次安装启动时扫描系统语音是否存在；存在则记录并让设置页添加「系统语音」页。
     * 可重复调用：之后若检测到新安装也会自动补齐，已记录存在但当前被停用也不会丢失页面。
     */
    fun scanOnStartup(ctx: Context): Boolean {
        val installed = isInstalled(ctx)
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ever = prefs.getBoolean(KEY_EVER_DETECTED, false) || installed
        val scanned = prefs.getBoolean(KEY_SCANNED, false)
        if (!scanned || ever != prefs.getBoolean(KEY_EVER_DETECTED, false)) {
            prefs.edit()
                .putBoolean(KEY_SCANNED, true)
                .putBoolean(KEY_EVER_DETECTED, ever)
                .apply()
        }
        return ever
    }

    fun shouldShow(ctx: Context): Boolean = scanOnStartup(ctx)

    fun isInstalled(ctx: Context): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(PACKAGE, 0) != null
    }.getOrDefault(false)

    fun readState(ctx: Context, forceRootCheck: Boolean = false): State {
        val installed = isInstalled(ctx)
        if (!installed) {
            return State(
                installed = false,
                enabled = false,
                hasRoot = hasRoot(ctx, forceRootCheck),
                wakeCtrl = null,
                wakeSwitch = null
            )
        }
        val root = hasRoot(ctx, forceRootCheck)
        val enabled = if (root) !isDisabledByPm() else isEnabledByPackageManager(ctx)
        if (!root) {
            return State(
                installed = true,
                enabled = enabled,
                hasRoot = false,
                wakeCtrl = null,
                wakeSwitch = null,
                error = "未获得 Root 权限，无法读取或修改系统语音配置"
            )
        }
        val xml = readPrefsXml()
            ?: return State(
                installed = true,
                enabled = enabled,
                hasRoot = true,
                wakeCtrl = null,
                wakeSwitch = null,
                error = "没有找到系统语音配置文件 com.syu.voice.xml"
            )
        return State(
            installed = true,
            enabled = enabled,
            hasRoot = true,
            wakeCtrl = parseBoolean(xml, KEY_WAKE_CTRL),
            wakeSwitch = parseBoolean(xml, KEY_WAKE_SWITCH)
        )
    }

    fun setPackageEnabled(ctx: Context, enable: Boolean): ControlResult {
        if (!hasRoot(ctx, true)) return ControlResult(false, "需要 Root 权限")
        if (!isInstalled(ctx)) return ControlResult(false, "车机没有预装系统语音")
        val cmd = if (enable) {
            "pm enable $PACKAGE"
        } else {
            "pm disable-user --user 0 $PACKAGE"
        }
        var r = runSu(cmd)
        if (!r.ok && !enable && !r.timedOut) {
            r = runSu("pm disable --user 0 $PACKAGE")
        }
        val accepted = r.ok || r.output.contains("new state", ignoreCase = true)
        if (!accepted) {
            return ControlResult(false, "修改系统语音开关失败：${r.output.trim().take(120)}")
        }
        if (enable) {
            ensureSystemVoiceStarted()
        }
        return ControlResult(true)
    }

    fun setWakeCtrl(ctx: Context, enabled: Boolean): ControlResult {
        if (!hasRoot(ctx, false) && !hasRoot(ctx, true)) return ControlResult(false, "需要 Root 权限")
        val res = writePrefBoolean(ctx, KEY_WAKE_CTRL, enabled)
        if (!res.ok) return res
        // 系统语音进程只在初始化时读取 wake_ctrl，改写偏好后要重启它才能生效。
        if (!isDisabledByPm()) restartSystemVoice()
        return ControlResult(true)
    }

    fun openSystemVoiceSettings(ctx: Context): Boolean {
        val candidates = listOf(
            Intent("com.syu.voice.settings").setPackage(PACKAGE),
            Intent().setClassName(PACKAGE, "com.syu.voice.VoiceSetup")
        )
        for (intent in candidates) {
            val ok = runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    // ------------------------------------------------------------ 修改系统语音偏好

    private fun writePrefBoolean(ctx: Context, key: String, value: Boolean): ControlResult {
        val xml = readPrefsXml()
            ?: return ControlResult(false, "没有找到系统语音配置文件")
        val updated = updateBooleanXml(xml, key, value)
            ?: return ControlResult(false, "系统语音配置文件格式无法识别")
        // 用应用自己的缓存目录暂存，root 可以跨 SELinux 读取并写回原文件；
        // 用 > 覆盖原文件可保留原文件的 system:system 属主和 SELinux 标签。
        val out = File(ctx.cacheDir, "carvoice_sys_voice.xml")
        return runCatching {
            out.writeText(updated, Charsets.UTF_8)
            val r = runSu("cat '${out.absolutePath}' > '$PREFS_XML'")
            out.delete()
            if (r.ok) ControlResult(true)
            else ControlResult(false, "写入系统语音配置失败：${r.output.trim().take(120)}")
        }.getOrElse {
            out.delete()
            ControlResult(false, "写入系统语音配置失败：${it.message ?: "未知错误"}")
        }
    }

    private fun readPrefsXml(): String? {
        val r = runSu("cat '$PREFS_XML'")
        if (!r.ok) return null
        val text = r.output
        return text.takeIf { it.contains("<map") && it.contains("</map>") }
    }

    private fun isDisabledByPm(): Boolean {
        val r = runSu("pm list packages -d")
        if (!r.ok) return false
        return r.output.lineSequence().any { it.trim() == "package:$PACKAGE" }
    }

    private fun isEnabledByPackageManager(ctx: Context): Boolean {
        val info = runCatching {
            ctx.packageManager.getApplicationInfo(PACKAGE, 0)
        }.getOrNull() ?: return isInstalled(ctx)
        return info.enabled
    }

    private fun ensureSystemVoiceStarted() {
        val deadline = SystemClock.elapsedRealtime() + 2200L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isSystemVoiceRunning()) return
            runCatching { Thread.sleep(200L) }
        }
        if (!isSystemVoiceRunning()) {
            runSu("am startservice -n $PACKAGE/com.syu.voice.BootService -a com.syu.voice.VoiceService")
            runCatching { Thread.sleep(300L) }
        }
    }

    private fun restartSystemVoice() {
        runSu("am force-stop $PACKAGE")
        val deadline = SystemClock.elapsedRealtime() + 2200L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isSystemVoiceRunning()) return
            runCatching { Thread.sleep(200L) }
        }
        ensureSystemVoiceStarted()
    }

    private fun isSystemVoiceRunning(): Boolean = runSu("pidof $PACKAGE").ok

    // ------------------------------------------------------------ Root 执行

    private fun hasRoot(ctx: Context, force: Boolean = false): Boolean {
        if (!force && rootChecked) return rootGranted
        if (!force) {
            // 未主动申请过就不在后台碰 su，避免打开页面时弹出一个很快超时的授权框。
            // 如果之前授权过，再静默确认一次（已授权时 su 会立即返回，不会弹框）。
            val pref = rootPrefs(ctx).getBoolean(KEY_ROOT_GRANTED, false)
            if (!pref) {
                rootChecked = true
                rootGranted = false
                return false
            }
            val r = RootAccess.check(6L)
            val ok = r.ok && r.output.contains("uid=0")
            rootChecked = true
            rootGranted = ok
            if (!ok) rootPrefs(ctx).edit().putBoolean(KEY_ROOT_GRANTED, false).apply()
            return ok
        }
        return requestRootPermission(ctx).granted
    }

    private fun runSu(command: String, timeoutSec: Long = 8L): RootAccess.ExecResult =
        RootAccess.exec(command, timeoutSec)

    // ------------------------------------------------------------ XML 工具（纯函数）

    fun parseBoolean(xml: String, key: String): Boolean? {
        val pattern = Regex("""<boolean\s+name="$key"\s+value="(true|false)"\s*/>""")
        return pattern.find(xml)?.groupValues?.getOrNull(1)?.toBoolean()
    }

    fun updateBooleanXml(xml: String, key: String, value: Boolean): String? {
        val v = value.toString()
        val pattern = Regex("""<boolean\s+name="$key"\s+value="(true|false)"\s*/>""")
        if (pattern.containsMatchIn(xml)) {
            return pattern.replace(xml, """<boolean name="$key" value="$v" />""")
        }
        if (!xml.contains("</map>")) return null
        return xml.replace(
            "</map>",
            """    <boolean name="$key" value="$v" />
</map>"""
        )
    }
}