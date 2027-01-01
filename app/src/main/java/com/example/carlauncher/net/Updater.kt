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
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 在线更新。
 *
 * 自建源以 versionCode 为准。没有配置发布源时，只在用户点按后匿名取社区版校验清单。
 * GitHub 先按三段数字版本提示，下载后核对归档 versionName、递增 versionCode 及签名。
 *
 * 装的时候优先走 root 静默装（这台车机有 su），装完由 `LauncherGuardService`
 * 兜底把桌面拉回来；没有 root 才退到系统的安装器界面。
 */
object Updater {

    private const val TAG = "Updater"

    private const val APK_NAME = "update.apk"
    private const val TMP_APK = "/data/local/tmp/shanoye-update.apk"

    data class Info(
        val versionCode: Int = 0,
        val versionName: String = "",
        val url: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val note: String = "",
        val publishedAt: String = "",
        val source: String = "",
    )

    data class UiState(
        val busy: Boolean = false,
        val progress: Int = -1,
        val text: String = "点一下检查是否有新版本",
        val remote: Info? = null,
        val checked: Boolean = false,
        val hasUpdate: Boolean = false,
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

    suspend fun check(ctx: Context, catalog: Lazy<Result<String>>? = null) {
        if (state.value.busy) return
        try {
            checkNow(ctx, catalog)
        } finally {
            if (state.value.busy) state.value = UiState()
        }
    }

    private suspend fun checkNow(ctx: Context, catalog: Lazy<Result<String>>?) {
        val source = AppEndpoints.updateManifestUrl(ctx)
        val github = source.isBlank()
        if (!github) CloudAccess.blockedMessage(ctx)?.let { msg ->
            state.value = UiState(text = msg, checked = true)
            return
        }
        state.value = UiState(busy = true, text = if (github) "正在检查 GitHub 稳定版…" else "正在连接更新源…")
        val result = withContext(Dispatchers.IO) {
            runCatching {
                if (github) {
                    val apk = CommunityReleases.select(catalog?.value?.getOrThrow() ?: CommunityReleases.fetch(), "app", emptyList())
                    Info(versionName = apk.versionName, url = apk.url, sha256 = apk.sha256)
                } else fetchManifest(ctx).copy(source = source)
            }
        }
        if (source != AppEndpoints.updateManifestUrl(ctx)) return
        val info = result.getOrNull()
        val local = localVersionCode(ctx)

        if (info == null) {
            val reason = result.exceptionOrNull()?.message.orEmpty()
            state.value = UiState(
                busy = false,
                text = when {
                    github -> CommunityReleases.errorMessage(result.exceptionOrNull())
                    reason == CloudAccess.LOGIN_OR_SELF_HOSTED -> reason
                    reason.startsWith("HTTP ") -> "更新源返回 $reason，检查更新地址或服务端配置"
                    else -> "连不上更新源，检查一下网络与更新地址"
                },
                checked = true,
            )
            return
        }

        val name = localVersionName(ctx)
        val newer = if (github) CommunityReleases.newer(info.versionName, name) else info.versionCode > local
        state.value = UiState(
            text = when {
                newer -> "发现 ${info.versionName}，本机 $name"
                github -> "GitHub 稳定版 ${info.versionName} · 本机 $name，无可用更新"
                else -> "已是最新版本 $name"
            },
            remote = info,
            checked = true,
            hasUpdate = newer,
        )
    }

    /** 下载 + 安装。装完进程会被系统杀掉，由守护进程把桌面拉回来 */
    suspend fun downloadAndInstall(ctx: Context) {
        val info = state.value.remote ?: return
        if (state.value.busy || !state.value.hasUpdate) return
        if (!InstallAccess.ready(ctx)) return
        if (info.source != AppEndpoints.updateManifestUrl(ctx)) {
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

        val apk = File(ctx.cacheDir, APK_NAME)
        val ok = withContext(Dispatchers.IO) {
            runCatching { download(ctx, info, apk) }.getOrElse {
                Log.w(TAG, "下载失败 ${it.javaClass.simpleName}")
                false
            }
        }

        if (!ok) {
            apk.delete()
            state.value = UiState(checked = true, text = "下载失败，请重新检查更新或使用 U 盘安装")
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

        if (info.source != AppEndpoints.updateManifestUrl(ctx)) {
            apk.delete()
            state.value = UiState(text = "更新源已切换，请重新检查")
            return
        }
        state.value = state.value.copy(progress = 100, text = "正在安装，桌面会自动重启…")
        val installed = withContext(Dispatchers.IO) { install(ctx, apk) }
        if (!installed) {
            state.value = state.value.copy(
                busy = false,
                text = "自动安装失败，已下载到 ${apk.absolutePath}",
            )
        }
        // 装成功的情况下，这一行基本显示不到——进程马上没了
    }

    // ---------------- 内部实现 ----------------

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
                throw IllegalStateException(CloudAccess.LOGIN_OR_SELF_HOSTED)
            }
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
            val o = JSONObject(body)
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

    private fun download(ctx: Context, info: Info, out: File): Boolean {
        out.parentFile?.mkdirs()
        val conn = if (info.source.isBlank()) CommunityReleases.open(info.url)
        else (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            AppEndpoints.releaseToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        if (info.source.isNotBlank()) ServerTls.configure(ctx, conn)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return false
            val total = conn.contentLengthLong
            val limit = 512L * 1024 * 1024
            if (total > limit || info.size > limit || (total > 0 && info.size > 0 && total != info.size)) return false
            var read = 0L
            var lastTick = 0L
            conn.inputStream.use { input ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (read + n > limit || (info.size > 0 && read + n > info.size)) return false
                        fos.write(buf, 0, n)
                        read += n
                        val now = System.currentTimeMillis()
                        // 每 120ms 刷一次状态就够，刷太勤主线程会被重组拖慢
                        if (now - lastTick > 120L) {
                            lastTick = now
                            val p = if (total > 0) (read * 100 / total).toInt() else -1
                            state.value = state.value.copy(progress = p, text = "下载中 ${read / 1024}KB / ${total / 1024}KB")
                        }
                    }
                }
            }
            return read > 0 && (info.size <= 0 || read == info.size) && (total <= 0 || read == total)
        } finally {
            conn.disconnect()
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

    /**
     * 安装。
     *
     * 有 root：拷到 /data/local/tmp 再 `pm install`，安装会把本进程杀掉，
     * 所以后面的 `am start` 必须放在 nohup 里，让它脱离本进程继续跑。
     * 没 root：交给系统安装器，用户自己点一下。
     */
    private fun install(ctx: Context, apk: File): Boolean {
        if (RootShell.isRooted(ctx)) {
            RootShell.exec("cp ${apk.absolutePath} $TMP_APK && chmod 644 $TMP_APK", 30)
            val component = android.content.ComponentName(ctx, com.example.carlauncher.MainActivity::class.java)
                .flattenToString()
            val out = RootShell.exec(
                "nohup sh -c 'pm install -r $TMP_APK; sleep 2; am start -n " +
                    "$component; sleep 1; input keyevent 3' " +
                    ">/dev/null 2>&1 &",
                20,
            )
            Log.i(TAG, "root 安装已下发: $out")
            return true
        }

        return runCatching {
            val uri: Uri = androidx.core.content.FileProvider.getUriForFile(
                ctx, "${ctx.packageName}.fileprovider", apk
            )
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
            true
        }.getOrElse {
            Log.w(TAG, "系统安装器起不来: $it")
            false
        }
    }
}
