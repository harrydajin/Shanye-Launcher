package com.example.carlauncher.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import com.example.carlauncher.util.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.isActive
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 在线更新。
 *
 * 自建源以 versionCode 为准。公共源匿名获取校验清单，优先 CNB，GitHub 备用。
 * 公共源先按三段数字版本提示，下载后核对归档 versionName、递增 versionCode 及签名。
 *
 * 装的时候优先走 root 静默装（这台车机有 su），装完由 `LauncherGuardService`
 * 兜底把桌面拉回来；没有 root 才退到系统的安装器界面。
 */
object Updater {
    private const val TAG = "Updater"


    private const val APK_NAME = "update.apk"

    data class Info(
        val versionCode: Int = 0,
        val versionName: String = "",
        val url: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val note: String = "",
        val publishedAt: String = "",
        val source: String = "",
        val checkedBase: String = source,
        val epoch: Long = 0,
    ) {
        fun current(ctx: Context) = checkedBase == AppEndpoints.updateManifestUrl(ctx) && epoch == AppEndpoints.authEpoch
        val provider get() = if (source.isBlank()) CommunityReleases.line(url) else "云端"
    }

    data class UiState(
        val busy: Boolean = false,
        val progress: Int = -1,
        val text: String = "点一下检查是否有新版本",
        val remote: Info? = null,
        val checked: Boolean = false,
        val hasUpdate: Boolean = false,
        val pendingInstall: Boolean = false,
    )

    val state = mutableStateOf(UiState())

    /** 本机 versionCode。API 28 起用 longVersionCode，避免高位被截断 */
    fun localVersionCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }.getOrDefault(0L)

    fun localVersionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "—"
    }.getOrDefault("—")

    internal suspend fun check(ctx: Context, catalog: Lazy<Result<CommunityReleases.Catalog>>? = null, comparePublic: Boolean = false) {
        if (state.value.busy || DesktopRollback.busy) return
        try {
            checkNow(ctx, catalog, comparePublic)
        } finally {
            if (state.value.busy) state.value = UiState()
        }
    }

    private suspend fun checkNow(ctx: Context, catalog: Lazy<Result<CommunityReleases.Catalog>>?, comparePublic: Boolean) {
        val source = AppEndpoints.updateManifestUrl(ctx)
        val epoch = AppEndpoints.authEpoch
        val custom = source.isNotBlank() && !comparePublic
        val stable = AppEndpoints.updateChannel(ctx) == AppEndpoints.CHANNEL_STABLE
        val previous = state.value
        if (comparePublic && (!stable || previous.pendingInstall || PackageTransfer.watch("app").value != null)) return
        val priorCloud = previous.remote?.takeIf { comparePublic && it.current(ctx) && it.source.isNotBlank() }
        var fallback = ""
        state.value = UiState(busy = true, text = if (!custom) "正在检查 CNB / GitHub 稳定版…" else "正在连接更新源…")
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val cloud = if (!custom) null else try {
                    CloudAccess.blockedMessage(ctx)?.let { throw PublicFallback(it) }
                    fetchManifest(ctx).copy(source = source)
                } catch (ex: java.io.IOException) {
                    if (!stable) throw ex
                    fallback = when (ex.message) {
                        CloudAccess.LOGIN_OR_SELF_HOSTED -> "云端未授权，请检查登录 · "
                        INVALID_MANIFEST -> "云端更新清单无效 · "
                        "HTTP 404", "HTTP 410" -> "云端未提供桌面 · "
                        else -> "云端暂不可用 · "
                    }
                    null
                }
                (cloud ?: run {
                    val listing = catalog?.value?.getOrThrow() ?: CommunityReleases.fetch()
                    val apk = CommunityReleases.select(listing, "app", emptyList())
                    Info(versionName = apk.versionName, url = apk.at(listing.page), sha256 = apk.sha256)
                }).copy(checkedBase = source, epoch = epoch)
            }
        }
        if (source != AppEndpoints.updateManifestUrl(ctx) || epoch != AppEndpoints.authEpoch) return
        val info = result.getOrNull()
        val local = localVersionCode(ctx)
        if (info != null) UpdateCheck.success(ctx)
        if (priorCloud != null && UpdateCheck.keepCloud(priorCloud.versionName, info?.versionName)) {
            val resultLabel = if (info == null) "公开版核对失败" else "公开版 ${info.versionName}"
            state.value = previous.copy(text = "$resultLabel · 保留云端 ${priorCloud.versionName}")
            return
        }

        if (info == null) {
            val reason = result.exceptionOrNull()?.message.orEmpty()
            state.value = UiState(
                busy = false,
                text = when {
                    !custom || fallback.isNotBlank() -> fallback + CommunityReleases.errorMessage(result.exceptionOrNull())
                    reason == CloudAccess.LOGIN_OR_SELF_HOSTED || reason == INVALID_MANIFEST -> reason
                    reason.startsWith("HTTP ") -> "更新源返回 $reason，检查更新地址或服务端配置"
                    else -> "连不上更新源，检查一下网络与更新地址"
                },
                checked = true,
            )
            return
        }

        val name = localVersionName(ctx)
        val newer = if (info.source.isBlank()) CommunityReleases.newer(info.versionName, name) else info.versionCode > local
        state.value = UiState(
            text = fallback + info.provider + if (newer) " · 发现 ${info.versionName}，本机 $name"
                else " · 当前来源 ${info.versionName}，本机 $name，无可用更新",
            remote = info,
            checked = true,
            hasUpdate = newer,
        )
    }

    /** 下载 + 安装。装完进程会被系统杀掉，由守护进程把桌面拉回来 */
    suspend fun downloadAndInstall(ctx: Context) {
        val info = state.value.remote ?: return
        if (state.value.busy || DesktopRollback.busy || !state.value.hasUpdate) return
        val pause = InstallAccess.pauseReason(ctx)
        if (pause == null && !InstallAccess.ready(ctx)) return
        if (pause != null && state.value.pendingInstall) {
            state.value = state.value.copy(text = "已下载，$pause")
            return
        }
        if (!info.current(ctx)) {
            state.value = UiState(text = "更新源已切换，请重新检查")
            return
        }
        if (info.source.isNotBlank()) CloudAccess.blockedMessage(ctx)?.let {
            state.value = UiState(text = it, checked = true)
            return
        }
        try {
            installChecked(ctx, info)
        } finally {
            if (state.value.busy) state.value = state.value.copy(busy = false, progress = -1,
                text = "请在系统中确认安装，如已取消可重新下载")
        }
    }

    private suspend fun installChecked(ctx: Context, info: Info) {
        state.value = state.value.copy(busy = true, progress = 0, text = "开始下载…")

        val previousCode = localVersionCode(ctx)
        val apk = File(ctx.cacheDir, APK_NAME)
        val failure = withContext(Dispatchers.IO) {
            runCatching { download(ctx, info, apk) }.exceptionOrNull()
        }
        if (failure != null) {
            if (failure is java.io.IOException && failure !is PackageTransfer.Stopped &&
                info.source.isNotBlank() && info.current(ctx) && AppEndpoints.updateChannel(ctx) == AppEndpoints.CHANNEL_STABLE) {
                val backup = withContext(Dispatchers.IO) {
                    runCatching {
                        val listing = CommunityReleases.fetch()
                        val asset = CommunityReleases.select(listing, "app", emptyList())
                        if (asset.sha256.equals(info.sha256, true) && asset.versionName == info.versionName)
                            asset.at(listing.page) else null
                    }.getOrNull()
                }
                if (backup != null && info.current(ctx)) {
                    val public = info.copy(url = backup, source = "")
                    state.value = state.value.copy(text = "云端下载中断，正在切换到 ${public.provider}", remote = public)
                    installChecked(ctx, public)
                    return
                }
            }
            val message = when (failure) {
                is PackageTransfer.Stopped -> "下载已暂停"
                is PackageTransfer.Invalid -> failure.hint
                else -> when (failure.message) {
                    "HTTP 401" -> "云端下载需要登录，请到云端服务重新验证"
                    "HTTP 403" -> "云端拒绝下载，请检查账号的下载权限"
                    else -> "下载中断，点下载安装继续，或使用 U 盘安装"
                }
            }
            state.value = state.value.copy(busy=false, progress=-1, text=message)
            return
        }

        // 强制校验：清单没有合法摘要时拒绝安装，不能把"没提供 sha256"当成"跳过校验"
        val expected = info.sha256.trim()
        val digest = withContext(Dispatchers.IO) { runCatching { sha256(apk) }.getOrNull() }
        if (!expected.matches(Regex("^[0-9a-fA-F]{64}$"))) {
            apk.delete()
            state.value = state.value.copy(
                busy = false, progress = -1,
                text = "更新清单缺少有效的 SHA-256，已拒绝安装"
            )
            return
        }
        if (!digest.equals(expected, ignoreCase = true)) {
            Log.w(TAG, "SHA-256 不匹配：size=${apk.length()} actual=$digest expected=$expected")
            apk.delete()
            state.value = UiState(checked = true, text = "包校验不通过，已丢弃，请重新检查")
            return
        }

        // 摘要对上了还不够：再核对包名、版本号和签名证书是否与本机一致
        val verifyError = withContext(Dispatchers.IO) {
            ApkVerify.verifyUpdateApk(ctx, apk, info.versionCode, info.versionName.takeIf { info.source.isBlank() })
        }
        if (verifyError != null) {
            apk.delete()
            Log.w(TAG, "APK 二次校验不通过：$verifyError")
            state.value = state.value.copy(
                busy = false, progress = -1,
                text = "安装包校验失败（$verifyError），已拒绝安装"
            )
            return
        }

        if (!info.current(ctx)) {
            apk.delete()
            state.value = UiState(text = "更新源已切换，请重新检查")
            return
        }
        fun pending(message: String) {
            state.value = state.value.copy(busy = false, progress = -1, pendingInstall = true, text = message)
        }
        InstallAccess.pauseReason(ctx)?.let { pending("已下载，$it"); return }
        if (!InstallAccess.ready(ctx)) { pending("已下载，授权后点确认安装"); return }
        state.value = state.value.copy(progress = 100, text = "正在提交安装…")
        val message = install(ctx, apk, info)
        if (localVersionName(ctx) == info.versionName && localVersionCode(ctx) > previousCode)
            state.value = UiState(text = "已安装 ${info.versionName}", checked = true)
        else pending(message)
    }

    // ---------------- 内部实现 ----------------

    private const val INVALID_MANIFEST = "云端更新清单无效，请检查发布地址和版本信息"
    private class PublicFallback(reason: String) : java.io.IOException(reason)

    private fun fetchManifest(ctx: Context): Info {
        val base = AppEndpoints.carBase(ctx)
        val manifestUrl = AppEndpoints.updateManifestUrl(ctx)
        if (base.isBlank() || manifestUrl.isBlank()) throw IllegalStateException("未配置更新源")
        val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
            instanceFollowRedirects = false
            AppEndpoints.releaseToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        ServerTls.configure(ctx, conn)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                throw PublicFallback(CloudAccess.LOGIN_OR_SELF_HOSTED)
            }
            if (code in listOf(404, 410) || code >= 500) throw PublicFallback("HTTP $code")
            if (code != HttpURLConnection.HTTP_OK) throw IllegalStateException("HTTP $code")
            val body = conn.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(4096)
                val out = StringBuilder()
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    require(out.length + n <= 262144) { "更新清单过大" }
                    out.append(buf, 0, n)
                }
                out.toString()
            }
            val o = UpdateCheck.desktopManifest(body) ?: throw PublicFallback(INVALID_MANIFEST)
            val downloadUrl = AppEndpoints.resolve(base, o.optString("url").ifBlank { "app.apk" })
            if (downloadUrl.isBlank()) throw IllegalStateException("更新清单缺少下载地址")
            return Info(
                versionCode = o.optInt("versionCode"),
                versionName = o.optString("versionName"),
                url = downloadUrl,
                size = o.optLong("size"),
                sha256 = o.optString("sha256"),
                note = o.optString("note"),
                publishedAt = o.optString("publishedAt"),
            )
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun download(ctx: Context, info: Info, out: File) {
        val job = kotlin.coroutines.coroutineContext
        if (info.source.isBlank()) {
            val cancelled = { !job.isActive || !info.current(ctx) }
            CommunityReleases.transfer(info.url, cancelled) { url ->
                val line = CommunityReleases.line(url)
                PackageTransfer.receive("app", out, info.sha256, info.size, 512L shl 20, cancelled,
                    { p, msg -> state.value = state.value.copy(progress = p, text = "$line · $msg") }) { CommunityReleases.open(url, it) }
            }
            return
        }
        PackageTransfer.receive("app", out, info.sha256, info.size, 512L shl 20, { !job.isActive || !info.current(ctx) },
            { p, msg -> state.value = state.value.copy(progress = p, text = msg) }) { offset ->
            val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
                AppEndpoints.releaseToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("X-CarCloud-Token", it)
                }
            }
            if (info.source.isNotBlank()) ServerTls.configure(ctx, conn)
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

    private suspend fun install(ctx: Context, apk: File, info: Info): String {
        InstallAccess.pauseReason(ctx)?.let { return "已下载，$it" }
        if (!info.current(ctx)) return "更新源已切换，请重新检查"
        return submitVerified(ctx, apk, info.versionName)
    }

    internal suspend fun submitVerified(ctx: Context, apk: File, expectedName: String): String {
        val root = RootShell.isKnownRooted()
        if (root) {
            val component = android.content.ComponentName(ctx, com.example.carlauncher.MainActivity::class.java)
                .flattenToString()
            // 从已校验的私有缓存通过标准输入安装，避免拾取上次遗留的临时文件。
            // 成功时本进程会退出，独立 shell 只在安装成功后恢复桌面。
            val result = withContext(Dispatchers.IO) {
                RootShell.exec(
                    "nohup sh -c 'pm install -r -S ${apk.length()} < ${apk.absolutePath} && " +
                        "{ sleep 2; am start -n $component >/dev/null 2>&1; }' 2>&1", 140)
            }
            return when {
                result?.lineSequence()?.any { it.trim() == "Success" } == true &&
                    localVersionName(ctx) == expectedName -> "已安装 $expectedName"
                result?.contains("INSUFFICIENT_STORAGE") == true -> "空间不足，清理后再试"
                else -> "未确认桌面更新，已保留安装包，请重试或用 U 盘安装"
            }
        }
        return runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            ctx.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            "请在系统中确认安装，如已取消可重试"
        }.getOrDefault("无法打开安装器，请检查权限或用 U 盘安装")
    }
}
