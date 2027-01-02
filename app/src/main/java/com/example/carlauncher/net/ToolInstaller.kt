package com.example.carlauncher.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.isActive
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** 向导可先查询版本。安装时按远端版本检查，旧包仍需要完整动态壁纸支持。 */
internal fun wallpaperRequirement(version: String, sdk: Int, full: () -> Boolean): String? = when {
    version.isBlank() || (CommunityReleases.compareVersions(version, "0.2.92") ?: -1) >= 0 -> null
    sdk < 29 && CommunityReleases.newer("0.2.86", version) -> "Android 8、9 请使用壁纸 0.2.86 或更新版本"
    !full() -> "此版本需要系统动态壁纸和 OpenGL ES 3.0。请更新至 0.2.95 或更高版本以使用桌面直放或栖湖静态背景"
    else -> null
}

/**
 * 工具下载器：车机上的可选小应用（调试推流、语音助手等）拆成独立 APK，
 * 桌面只负责"告诉你有没有、帮你装、帮你打开"，两边各自更新。
 *
 * 服务端目录：/car/tools/<id>.json + /car/tools/<id>.apk，
 * 清单字段跟 version.json 一样（versionCode / url / sha256），判断要不要装只比 versionCode。
 * 新增一个工具：在 [tools] 里加一条 Tool 描述即可，检查/下载/安装/打开全套复用。
 */
object ToolInstaller {
    internal fun toolAbis(ctx: Context): List<String> {
        val abis = Build.SUPPORTED_ABIS.toList()
        val ext = com.example.carshared.LocalExtensions
        return if (ext.nativeArm("armeabi-v7a", abis) && ext.installed(ctx, com.example.carshared.LocalExtensions.Module.VOICE))
            listOf("armeabi-v7a") + (abis - "armeabi-v7a") else abis
    }

    // Same-signature status provider, v1 = compatible streaming Sherpa already installed.
    // Old voice versions and any unsupported device fall back to a full installer.
    private fun canReuseModel(ctx: Context, tool: Tool): Boolean {
        if (tool.id != "voice" || tool.pkg != "com.shanoye.voice") return false
        return runCatching {
            val provider = ctx.packageManager.resolveContentProvider("com.shanoye.voice.models", 0)
            if (provider?.packageName != tool.pkg ||
                ctx.packageManager.checkSignatures(ctx.packageName, tool.pkg) !=
                    android.content.pm.PackageManager.SIGNATURE_MATCH) return false
            ctx.contentResolver.query(Uri.parse("content://com.shanoye.voice.models/v1"),
                null, null, null, null)?.use {
                it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow("sherpaReady")) == 1
            } == true
        }.getOrDefault(false)
    }

    private const val TAG = "ToolInstaller"

    /** 工具清单与安装包大小上限，避免异常服务端/中间人把磁盘和内存写爆 */
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    // Voice and the separate migration installer both contain the offline models.
    internal fun maxToolBytes(tool: Tool): Long =
        if ((tool.id == "voice" && tool.pkg == "com.shanoye.voice") || tool == migration) 256L * 1024 * 1024
        else 128L * 1024 * 1024

    /** 一个可选工具的安装描述 */
    data class Tool(
        val id: String,
        val pkg: String,
        /** root 静默安装后 am start 的 Component（显式 Activity） */
        val act: String,
        /** 打开时拉起的类名（无 root 兜底也用它） */
        val openClass: String,
    ) {
        val apkName get() = "$id.apk"
    }

    /** 已登记的可选工具。新增工具在这里加一条。 */
    val tools = listOf(
        Tool(
            id = "voice",
            pkg = "com.shanoye.voice",
            act = "com.shanoye.voice/.VoiceLaunchActivity",
            openClass = "com.shanoye.voice.VoiceLaunchActivity",
        ),
        Tool(
            id = "wallpaper",
            pkg = "com.example.carwallpaper",
            act = "com.example.carwallpaper/.WallpaperPreviewActivity",
            openClass = "com.example.carwallpaper.WallpaperPreviewActivity",
        ),
        Tool(
            id = "island",
            pkg = "com.shanoye.island",
            // 打开灵动岛 = 后台显示胶囊；全屏设置只能从胶囊里的设置入口进入
            act = "com.shanoye.island/.IslandLaunchActivity",
            openClass = "com.shanoye.island.IslandLaunchActivity",
        ),
        Tool(
            id = "obdbridge",
            pkg = "com.shanoye.obdbridge",
            act = "com.shanoye.obdbridge/.MainActivity",
            openClass = "com.shanoye.obdbridge.MainActivity",
        ),
    )

    fun tool(id: String): Tool? = tools.firstOrNull { it.id == id }

    // Optional one-off installer. It is never suggested on a normal community installation.
    val migration = Tool("migration", "com.shanoye.migration",
        "com.shanoye.migration/com.shanoye.setup.ManagerActivity", "com.shanoye.setup.ManagerActivity")

    fun otherSigner(ctx: Context, tool: Tool): Boolean = isInstalled(ctx, tool.pkg) &&
        ctx.packageManager.checkSignatures(ctx.packageName, tool.pkg) != android.content.pm.PackageManager.SIGNATURE_MATCH

    enum class VersionStatus(val canInstall: Boolean, val batchLabel: String) {
        NOT_INSTALLED(true, "尚未安装"), UPDATE(true, "可更新"), CURRENT(false, "版本一致"),
        LOCAL_NEWER(false, "本机版本较新"), UNKNOWN(false, "无法比较版本")
    }

    data class Info(
        val versionCode: Int = 0,
        val versionName: String = "",
        val url: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val note: String = "",
        val source: String = "",
        val abi: String = "",
        val appOnly: Boolean = false,
        val checkedBase: String = source,
        val epoch: Long = AppEndpoints.authEpoch,
    ) {
        fun current(base: String, currentEpoch: Long) = checkedBase == base && epoch == currentEpoch
        val provider get() = if (source.isBlank()) CommunityReleases.line(url) else "云端"

        fun versionStatus(local: Long, name: String): VersionStatus {
            if (local <= 0L) return VersionStatus.NOT_INSTALLED
            val order = if (source.isBlank()) CommunityReleases.compareVersions(versionName, name)
                else versionCode.toLong().takeIf { it > 0 }?.compareTo(local)
            return when (order) {
                null -> VersionStatus.UNKNOWN
                0 -> VersionStatus.CURRENT
                1 -> VersionStatus.UPDATE
                else -> VersionStatus.LOCAL_NEWER
            }
        }

        fun isNewer(local: Long, name: String) = versionStatus(local, name).canInstall

        fun versionMessage(local: Long, name: String): String {
            val installed = name.ifBlank { "#$local" }
            return when (versionStatus(local, name)) {
                VersionStatus.NOT_INSTALLED -> "可安装 $versionName"
                VersionStatus.UPDATE -> "本机 $installed，可更新到 $versionName" +
                    if (appOnly) " · 复用本地模型" else ""
                VersionStatus.LOCAL_NEWER -> "已安装 $installed，本机版本较新"
                VersionStatus.CURRENT -> "已安装 $installed，暂无更新"
                VersionStatus.UNKNOWN -> "本机 $installed，无法比较版本"
            }
        }

        fun noteTitle(local: Long, name: String) = when (versionStatus(local, name)) {
            VersionStatus.UPDATE -> "可更新到 $versionName"
            VersionStatus.NOT_INSTALLED -> "可安装 $versionName"
            VersionStatus.LOCAL_NEWER -> "$provider $versionName · 早于本机版本"
            VersionStatus.CURRENT -> "$provider $versionName · 与本机版本一致"
            VersionStatus.UNKNOWN -> "$provider $versionName · 无法比较版本"
        }
    }

    data class UiState(
        val busy: Boolean = false,
        val progress: Int = -1,
        val text: String = "点击检查工具更新",
        val remote: Info? = null,
        val localCode: Long = 0L,
        val localName: String = "",
        val checked: Boolean = false,
        val incompatible: Boolean = false,
    )

    /** 每个工具一份独立状态，Compose 按 id 取 */
    val state = mutableStateMapOf<String, UiState>()

    var batch by androidx.compose.runtime.mutableStateOf("")
        private set
    var batching by androidx.compose.runtime.mutableStateOf(false)
        private set
    private var stopBatch = false
    fun cancelBatch() {
        stopBatch = true
        tools.forEach { PackageTransfer.cancel(it.id) }
    }

    fun unsupported(ctx: Context, tool: Tool, version: String = ""): String? {
        if (otherSigner(ctx,tool)) return "签名不同，请先备份并迁移"
        if (tool.id != "wallpaper") return null
        return wallpaperRequirement(version, Build.VERSION.SDK_INT) {
            val live = ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LIVE_WALLPAPER)
            val es = ctx.getSystemService(android.app.ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
            live && es !in 1 until 0x30000
        }
    }

    suspend fun updateAll(ctx: Context) {
        if (batching || state.values.any { it.busy }) return
        batching = true
        stopBatch = false
        batch = "正在检查已安装的工具…"
        val done = mutableListOf<String>()
        try {
            val catalog = lazy { runCatching { CommunityReleases.fetch() } }
            val epoch = AppEndpoints.authEpoch
            val base = AppEndpoints.toolsBase(ctx)
            for (tool in tools) {
                if (stopBatch || base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) break
                if (!isInstalled(ctx, tool.pkg)) continue
                val title = when(tool.id) { "voice" -> "语音"; "island" -> "灵动岛"; "wallpaper" -> "壁纸"; else -> "车况桥" }
                batch = "正在处理$title，安装时按系统提示确认"
                if (unsupported(ctx, tool) != null) { done += "$title 已跳过"; continue }
                check(ctx, tool, catalog)
                if (stopBatch) break
                val info = st(tool.id).remote
                if (info == null) { done += "$title 检查失败"; continue }
                val status = info.versionStatus(installedCode(ctx, tool.pkg), installedName(ctx, tool.pkg))
                if (!status.canInstall || status == VersionStatus.NOT_INSTALLED) {
                    done += "$title ${status.batchLabel}"
                    continue
                }
                if (unsupported(ctx,tool,info.versionName) != null) { done += "$title 不兼容"; continue }
                if ((ctx as? android.app.Activity)?.hasWindowFocus() == false ||
                    com.example.carlauncher.scene.SceneSensors.movingNow() ||
                    com.example.carlauncher.nav.NavStateRepo.state.value.active) {
                    done += "已暂停，请停车后继续"
                    break
                }
                if (!InstallAccess.ready(ctx)) { done += "需安装权限"; break }
                downloadAndInstall(ctx, tool)
                val updated = installedName(ctx, tool.pkg) == info.versionName &&
                    !info.isNewer(installedCode(ctx, tool.pkg), installedName(ctx, tool.pkg))
                done += "$title " + if (updated) "已更新" else "未完成"
                if (!updated && (PackageTransfer.watch(tool.id).value?.paused == true || st(tool.id).text.contains("取消"))) break
            }
        } finally {
            batch = (if (stopBatch) "已停止  " else "") + done.joinToString(" · ").ifBlank {
                if (stopBatch) "可稍后继续" else "没有可更新的已安装工具"
            }
            batching = false
        }
    }

    private fun st(id: String): UiState = state[id] ?: UiState()
    private fun set(id: String, s: UiState) { state[id] = s }

    /** 切换服务端后清空旧服务器上的检查结果，下次进入工具页重新拉清单 */
    fun resetStates() {
        state.clear()
    }

    /** 已装版本，没装返回 0 */
    fun installedCode(ctx: Context, pkg: String): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(pkg, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }.getOrDefault(0L)

    fun installedName(ctx: Context, pkg: String): String = runCatching {
        ctx.packageManager.getPackageInfo(pkg, 0).versionName ?: ""
    }.getOrDefault("")

    fun isInstalled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** Only a user action starts a check. All four tools share one public catalog. */
    suspend fun checkAll(ctx: Context, githubOnly: Boolean = false) {
        if (state.values.any { it.busy }) return
        val base = AppEndpoints.toolsBase(ctx)
        val epoch = AppEndpoints.authEpoch
        val catalog = lazy { runCatching { CommunityReleases.fetch() } }
        var complete = true
        for (tool in tools) {
            if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
            if (PackageTransfer.watch(tool.id).value != null) {
                complete = false
                continue
            }
            val previous = st(tool.id)
            val cloud = previous.remote?.takeIf { githubOnly && it.source.isNotBlank() && it.current(base, epoch) }
            check(ctx, tool, catalog, githubOnly)
            if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
            val info = st(tool.id).remote
            if (info == null) complete = false
            if (cloud != null && UpdateCheck.keepCloud(cloud.versionName, info?.versionName)) {
                val resultLabel = if (info == null) "公开版核对失败" else "公开版 ${info.versionName}"
                val checked = st(tool.id)
                set(tool.id, previous.copy(
                    text = "$resultLabel · 云端 ${cloud.versionName} · " +
                        cloud.versionMessage(checked.localCode, checked.localName),
                    localCode = checked.localCode, localName = checked.localName
                ))
            }
        }
        if (complete) UpdateCheck.success(ctx, tools = true)
    }

    internal suspend fun check(ctx: Context, tool: Tool, catalog: Lazy<Result<CommunityReleases.Catalog>>? = null, githubOnly: Boolean = false) {
        if (st(tool.id).busy) return
        try {
            checkNow(ctx, tool, catalog, githubOnly)
        } finally {
            if (st(tool.id).busy) state.remove(tool.id)
        }
    }

    internal class NoCloudPackage(val reason: String) : IllegalStateException(reason)

    internal fun selectPackage(
        base: String, cloud: () -> Info, github: () -> Info, fallback: (String) -> Unit
    ): Info {
        if (base.isNotBlank()) {
            try {
                return cloud()
            } catch (e: NoCloudPackage) {
                fallback(e.reason)
            } catch (e: java.io.IOException) {
                fallback("云端暂不可用")
            }
        }
        return github().copy(checkedBase = base)
    }

    private suspend fun checkNow(ctx: Context, tool: Tool, catalog: Lazy<Result<CommunityReleases.Catalog>>?, githubOnly: Boolean) {
        val base = AppEndpoints.toolsBase(ctx)
        val epoch = AppEndpoints.authEpoch
        var github = githubOnly || base.isBlank()
        var reasonForFallback = ""
        val local = installedCode(ctx, tool.pkg)
        val localName = installedName(ctx, tool.pkg)
        if (tool == migration) {
            fun status(text: String, info: Info? = null) = UiState(text = text, remote = info,
                localCode = local, localName = localName, checked = true)
            if (github || otherSigner(ctx, tool)) {
                set(tool.id, status("请使用同签名的独立迁移包，已保留现有应用"))
                return
            }
            set(tool.id, UiState(busy = true, text = "正在查询云端迁移包…"))
            val result = withContext(Dispatchers.IO) { runCatching { fetch(ctx, base, tool) } }
            if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
            val info = result.getOrNull()
            val reason = (result.exceptionOrNull() as? NoCloudPackage)?.reason ?: "云端迁移包暂不可用"
            set(tool.id, if (info != null) status("云端迁移包 ${info.versionName}", info)
                else status("$reason，可通过 U 盘安装"))
            return
        }
        if (!github && CloudAccess.blockedMessage(ctx) != null) {
            github = true
            reasonForFallback = "云端未授权"
        }
        set(tool.id, UiState(busy = true, text = if (github) "正在检查 CNB / GitHub 稳定版…" else "正在连接工具源…"))
        val result = withContext(Dispatchers.IO) {
            runCatching {
                selectPackage(if (github) "" else base, cloud = {
                    fetch(ctx, base, tool)
                }, github = {
                    val text = catalog?.value?.getOrThrow() ?: CommunityReleases.fetch()
                    val apk = CommunityReleases.select(text, tool.id, toolAbis(ctx), local > 0 && canReuseModel(ctx, tool))
                    Info(versionName = apk.versionName, url = apk.at(text.page), sha256 = apk.sha256, note = apk.abi, abi = apk.abi, appOnly = apk.name.startsWith("Shanye-Voice-update-"))
                }, fallback = { github = true; reasonForFallback = it }).copy(checkedBase = base, epoch = epoch)
            }
        }
        if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
        val info = result.getOrNull()

        if (info == null) {
            val reason = result.exceptionOrNull()?.message.orEmpty()
            set(tool.id, UiState(
                busy = false,
                incompatible = result.exceptionOrNull() is CommunityReleases.NoCompatibleVoice,
                text = when {
                    github -> (if (reasonForFallback.isNotBlank()) "$reasonForFallback，" else "") +
                        CommunityReleases.errorMessage(result.exceptionOrNull())
                    reason == CloudAccess.LOGIN_OR_SELF_HOSTED -> reason
                    reason.startsWith("HTTP ") -> "工具源返回 $reason，检查更新与工具地址或服务端配置"
                    reason.startsWith("工具清单") || reason.contains("地址") -> reason
                    else -> "连不上工具源，检查一下网络与更新地址"
                },
                localCode = local,
                localName = localName,
                checked = true,
            ))
            return
        }

        val fallback = if (reasonForFallback.isBlank()) "" else "$reasonForFallback，改查${info.provider} · "
        set(tool.id, UiState(
            busy = false,
            text = fallback.ifBlank { info.provider + " · " } + info.versionMessage(local, localName),
            remote = info,
            localCode = local,
            localName = localName,
            checked = true,
        ))
    }

    /** 下载后核对系统回执和实际安装版本。工具保持在后台，避免打断批量安装。 */
    suspend fun downloadAndInstall(ctx: Context, tool: Tool) {
        val cur = st(tool.id)
        if (cur.busy) return
        val info = cur.remote ?: return
        unsupported(ctx, tool, info.versionName)?.let {
            set(tool.id, cur.copy(text = it, incompatible = true))
            return
        }
        if (InstallAccess.pauseReason(ctx) == null && !InstallAccess.ready(ctx)) return
        if (!info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
            set(tool.id, UiState(text = "工具源已切换，请重新检查", checked = true))
            return
        }
        if (info.source.isNotBlank()) CloudAccess.blockedMessage(ctx)?.let { msg ->
            set(tool.id, cur.copy(busy = false, progress = -1, text = msg))
            return
        }
        if (!info.isNewer(installedCode(ctx, tool.pkg), installedName(ctx, tool.pkg))) return
        try {
            installChecked(ctx, tool, info, cur)
        } finally {
            if (st(tool.id).busy) state.remove(tool.id)
        }
    }

    private suspend fun installChecked(ctx: Context, tool: Tool, info: Info, cur: UiState) {
        set(tool.id, cur.copy(busy = true, progress = 0, text = "开始下载…"))

        val apk = File(ctx.cacheDir, tool.apkName)
        var unavailable: String? = null
        var failure: Throwable? = null
        val downloaded = withContext(Dispatchers.IO) {
            runCatching {
                download(ctx, tool, info, apk) { p, msg ->
                    set(tool.id, st(tool.id).copy(progress = p, text = msg))
                }
                true
            }.getOrElse {
                failure = it
                Log.w(TAG, "下载失败 ${it.javaClass.simpleName}")
                if (info.source.isNotBlank()) unavailable = when (it) {
                    is NoCloudPackage -> it.reason
                    is PackageTransfer.Stopped -> null
                    is java.io.IOException -> if (tool != migration) "云端下载中断" else null
                    else -> null
                }
                false
            }
        }
        if (!downloaded) {
            if (!info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
                state.remove(tool.id)
                return
            }
            unavailable?.let { reason ->
                set(tool.id, cur.copy(busy = false, remote = null))
                check(ctx, tool, githubOnly = true)
                if (info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
                    val next = st(tool.id)
                    val alternate = next.remote
                    if (alternate != null && alternate.source.isBlank() && alternate.versionName == info.versionName &&
                        alternate.sha256.equals(info.sha256, true) && alternate.appOnly == info.appOnly) {
                        installChecked(ctx, tool, alternate, next)
                    } else set(tool.id, next.copy(text = "$reason，" + next.text))
                }
                return
            }
            val message = when (val e = failure) {
                is PackageTransfer.Stopped -> "下载已暂停"
                is PackageTransfer.Invalid -> e.hint
                else -> "下载中断，重试可续传。也可扫码下载"
            }
            set(tool.id, cur.copy(busy = false, progress = -1, text = message))
            return
        }

        val expected = info.sha256.trim()
        val digest = withContext(Dispatchers.IO) { runCatching { sha256(apk) }.getOrNull() }
        if (!expected.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            apk.delete()
            set(tool.id, st(tool.id).copy(
                busy = false, progress = -1,
                text = "清单缺少有效的 SHA-256，已拒绝安装"
            ))
            return
        }
        if (!digest.equals(expected, ignoreCase = true)) {
            apk.delete()
            set(tool.id, UiState(checked = true, text = "包校验不通过，已丢弃，请重新检查"))
            return
        }

        // 摘要一致只说明"字节和清单一致"；还要核对包名、版本与签名证书，防止清单和 APK 被一起替换
        val verifyError = withContext(Dispatchers.IO) {
            ApkVerify.verifyToolApk(ctx, apk, tool.pkg, info.versionCode, info.versionName.takeIf { info.source.isBlank() })
        }
        if (verifyError != null) {
            Log.w(TAG, "工具包校验失败（${tool.id}）：$verifyError")
            apk.delete()
            if (info.source.isNotBlank() && verifyError.contains("签名与可信发布者不一致") &&
                info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
                set(tool.id, cur.copy(busy = false, remote = null))
                check(ctx, tool, githubOnly = true)
                set(tool.id, st(tool.id).copy(text = "云端签名不匹配，" + st(tool.id).text))
            } else set(tool.id, UiState(checked = true, text = "包校验失败：$verifyError，已拒绝安装"))
            return
        }

        if (!info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
            apk.delete()
            state.remove(tool.id)
            return
        }
        if (info.appOnly && !withContext(Dispatchers.IO) { canReuseModel(ctx, tool) }) {
            apk.delete()
            set(tool.id, UiState(text = "本地模型状态已变化，请重新检查以获取完整包"))
            return
        }
        InstallAccess.pauseReason(ctx)?.let {
            set(tool.id, cur.copy(busy = false, text = "已下载，$it，点安装或更新继续"))
            return
        }
        if (!InstallAccess.ready(ctx)) {
            set(tool.id, cur.copy(busy = false, text = "已下载，授权后点安装或更新继续"))
            return
        }
        set(tool.id, st(tool.id).copy(progress = 100, text = "等待系统确认安装…"))
        val result = if (tool.pkg == com.example.carlauncher.data.SystemLiveWallpaper.OWN_PKG) {
            com.example.carlauncher.data.SystemLiveWallpaper.replacePackage { install(ctx, tool, apk) }
        } else install(ctx, tool, apk)
        fun confirmed(): Boolean {
            val code = installedCode(ctx, tool.pkg)
            return code > cur.localCode && (info.versionCode == 0 || code == info.versionCode.toLong()) &&
                installedName(ctx, tool.pkg) == info.versionName && !otherSigner(ctx,tool)
        }
        // ROMs vary in when PackageManager publishes the new package relative to the result.
        if (result == android.app.Activity.RESULT_OK) {
            kotlinx.coroutines.withTimeoutOrNull(4500L) { while (!confirmed()) kotlinx.coroutines.delay(200L) }
        }
        val ok = confirmed()
        if (ok) apk.delete()
        set(tool.id, cur.copy(busy = false, progress = -1, localCode = installedCode(ctx, tool.pkg),
            localName = installedName(ctx, tool.pkg), text = when {
                ok -> "已安装 " + info.versionName
                result == android.app.Activity.RESULT_CANCELED -> "已取消或系统未确认，重试可复用安装包"
                result == android.app.Activity.RESULT_OK -> "系统已返回，未确认新版本，请重新检查"
                else -> "安装未完成，请检查安装权限和剩余空间后重试"
            }))
    }

    fun openTool(ctx: Context, tool: Tool): Boolean = runCatching {
        val intent = if (tool.id == "voice") ctx.packageManager.getLaunchIntentForPackage(tool.pkg)
            ?: return false else Intent().setClassName(tool.pkg, tool.openClass)
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrElse { false }

    // ---------------- 内部 ----------------

    /** 顶层字段始终指向通用包，旧清单没有 variants。子包与通用包共用版本和签名。 */
    internal fun parseManifest(
        tool: Tool, manifest: JSONObject, base: String, supported: List<String>, appOnly: Boolean = false
    ): Info {
        val voice = tool.id == "voice" && tool.pkg == "com.shanoye.voice"
        val versionCode = manifest.optInt("versionCode")
        val versionName = manifest.optString("versionName")
        val full = if (voice && manifest.has("variants")) {
            val variants = manifest.optJSONObject("variants") ?: error("工具清单的语音架构列表无效")
            // x86 车机可能额外声明可转译 ARM。优先级以系统原生架构族为界。
            val native = when (supported.firstOrNull()) {
                "arm64-v8a", "armeabi-v7a" -> setOf("arm64-v8a", "armeabi-v7a")
                "x86_64", "x86" -> setOf("x86_64", "x86")
                else -> emptySet()
            }
            val abi = supported.firstOrNull { it in native && variants.has(it) }
                ?: throw NoCloudPackage("云端缺少兼容架构")
            val item = variants.optJSONObject(abi) ?: error("工具清单的 $abi 语音包信息无效")
            val path = item.optString("url")
            require(versionCode > 0 && versionName.isNotBlank() &&
                (!item.has("versionCode") || item.optInt("versionCode") == versionCode) &&
                (!item.has("versionName") || item.optString("versionName") == versionName) &&
                path.matches(Regex("(?:releases/)?[a-zA-Z0-9_-][a-zA-Z0-9_.-]*[.]apk")) &&
                item.optLong("size") in 1L..maxToolBytes(tool) &&
                item.optString("sha256").matches(Regex("[0-9a-fA-F]{64}"))
            ) { "工具清单的 $abi 语音包版本、地址、大小或校验码无效" }
            item
        } else manifest
        val selectedAbi = if (voice) supported.firstOrNull {
            manifest.optJSONObject("variants")?.optJSONObject(it) === full
        } ?: "universal" else ""
        val patch = if (voice && appOnly) full.optJSONObject("appOnly")?.takeIf {
            val name = "Shanye-Voice-update-$versionName-$selectedAbi.apk"
            it.optString("url") in setOf(name, "releases/$name") &&
                it.optLong("size") in 1L..maxToolBytes(tool) &&
                it.optString("sha256").matches(Regex("[a-fA-F0-9]{64}")) &&
                (!it.has("versionCode") || it.optInt("versionCode") == versionCode) &&
                (!it.has("versionName") || it.optString("versionName") == versionName)
        } else null
        val artifact = patch ?: full
        val downloadUrl = AppEndpoints.resolve(base, artifact.optString("url").ifBlank { tool.apkName })
        require(ServiceConfigRules.toolTokenAllowed(base, downloadUrl)) { "工具清单中的地址不在当前工具目录" }
        require(versionCode > 0 && versionName.isNotBlank() && artifact.optLong("size") in 0L..maxToolBytes(tool) &&
            artifact.optString("sha256").matches(Regex("[a-fA-F0-9]{64}"))) { "工具清单版本、大小或校验码无效" }
        return Info(
            versionCode = versionCode,
            versionName = versionName,
            url = downloadUrl,
            size = artifact.optLong("size"),
            sha256 = artifact.optString("sha256"),
            note = manifest.optString("note"),
            abi = selectedAbi,
            appOnly = patch != null,
            source = base,
        )
    }

    private fun fetch(ctx: Context, base: String, tool: Tool): Info {
        val url = "$base/${tool.id}.json"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
            instanceFollowRedirects = false
            AppEndpoints.toolToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        ServerTls.configure(ctx, conn)
        try {
            val code = conn.responseCode
            when (code) {
                401 -> throw NoCloudPackage("云端需登录")
                403 -> throw NoCloudPackage("云端无权限")
                404, 410 -> throw NoCloudPackage("云端未提供")
                in 500..599 -> throw NoCloudPackage("云端暂不可用")
            }
            if (code !in 200..299) error("HTTP $code")
            val body = conn.inputStream.use { input ->
                val bos = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_MANIFEST_BYTES) error("工具清单过大")
                    bos.write(buf, 0, n)
                }
                String(bos.toByteArray(), Charsets.UTF_8)
            }
            val manifest = JSONObject(body)
            val signer = manifest.optString("signerSha256").lowercase()
            if (signer.isNotEmpty() && signer !in ApkVerify.trustedToolSigners(ctx, tool.pkg))
                throw NoCloudPackage("云端签名不匹配")
            return parseManifest(tool, manifest, base, toolAbis(ctx), canReuseModel(ctx, tool))
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun download(ctx: Context, tool: Tool, info: Info, out: File, onProgress: (Int, String) -> Unit) {
        val job = kotlin.coroutines.coroutineContext
        if (info.source.isBlank()) {
            val cancelled = { !job.isActive || !info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch) }
            CommunityReleases.transfer(info.url, cancelled) { url ->
                val line = CommunityReleases.line(url)
                PackageTransfer.receive(tool.id, out, info.sha256, info.size, maxToolBytes(tool), cancelled,
                    { p, msg -> onProgress(p, "$line · $msg") }) { CommunityReleases.open(url, it) }
            }
            return
        }
        PackageTransfer.receive(tool.id, out, info.sha256, info.size, maxToolBytes(tool),
            { !job.isActive || !info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch) }, onProgress) { offset ->
            val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
                AppEndpoints.toolToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("X-CarCloud-Token", it)
                }
            }
            if (info.source.isNotBlank()) ServerTls.configure(ctx, conn)
            if (info.source.isNotBlank()) try {
                when (conn.responseCode) {
                    401 -> throw NoCloudPackage("云端下载需登录")
                    403 -> throw NoCloudPackage("云端无下载权限")
                    404, 410 -> throw NoCloudPackage("云端安装包已下架")
                    in 500..599 -> throw NoCloudPackage("云端下载暂不可用")
                }
            } catch (e: Exception) { conn.disconnect(); throw e }
            conn
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Only open the system installer while the initiating activity is visible. */
    private suspend fun install(ctx: Context, tool: Tool, apk: File): Int {
        val host = ctx as? androidx.activity.ComponentActivity ?: return 1
        if (host.isFinishing || !host.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
            com.example.carlauncher.scene.SceneSensors.movingNow() ||
            com.example.carlauncher.nav.NavStateRepo.state.value.active) return 1
        if (tool != migration && RootShell.isKnownRooted()) {
            return withContext(Dispatchers.IO) {
                val tmp = "/data/local/tmp/shanoye-${tool.id}.apk"
                val output = RootShell.exec("cp ${apk.absolutePath} $tmp && chmod 644 $tmp && pm install -r $tmp; rm -f $tmp", 140)
                if (output?.lineSequence()?.any { it.trim() == "Success" } == true) android.app.Activity.RESULT_OK else 1
            }
        }
        val result = kotlinx.coroutines.CompletableDeferred<Int>()
        val launcher = host.activityResultRegistry.register("install-${tool.id}-${android.os.SystemClock.elapsedRealtime()}",
            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result.complete(it.resultCode) }
        return try {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true)
            try { launcher.launch(intent) } catch (_: android.content.ActivityNotFoundException) {
                launcher.launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
            kotlinx.coroutines.withTimeoutOrNull(240000L) { result.await() } ?: 1
        } catch (_: android.content.ActivityNotFoundException) { 1 }
          catch (_: SecurityException) { 1 }
        finally { launcher.unregister() }
    }
}
