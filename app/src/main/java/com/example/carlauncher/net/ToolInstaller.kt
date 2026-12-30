package com.example.carlauncher.net

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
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
 * 工具下载器：车机上的可选小应用（调试推流、语音助手等）拆成独立 APK，
 * 桌面只负责"告诉你有没有、帮你装、帮你打开"，两边各自更新。
 *
 * 服务端目录：/car/tools/<id>.json + /car/tools/<id>.apk，
 * 清单字段跟 version.json 一样（versionCode / url / sha256），判断要不要装只比 versionCode。
 * 新增一个工具：在 [tools] 里加一条 Tool 描述即可，检查/下载/安装/打开全套复用。
 */
object ToolInstaller {

    private const val TAG = "ToolInstaller"

    /** 工具清单与安装包大小上限，避免异常服务端/中间人把磁盘和内存写爆 */
    private const val MAX_MANIFEST_BYTES = 256 * 1024
    // Only the signed voice companion bundles both offline speech models.
    internal fun maxToolBytes(tool: Tool): Long =
        if (tool.id == "voice" && tool.pkg == "com.shanoye.voice") 256L * 1024 * 1024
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
        val manifestUrl get() = AppEndpoints.toolsBase().let { base ->
            if (base.isBlank()) "" else "$base/$id.json"
        }
        val apkName get() = "$id.apk"
    }

    /** 已登记的可选工具。新增工具在这里加一条。 */
    val tools = listOf(
        Tool(
            id = "voice",
            pkg = "com.shanoye.voice",
            act = "com.shanoye.voice/.VoiceActivity",
            openClass = "com.shanoye.voice.VoiceActivity",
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

    data class Info(
        val versionCode: Int = 0,
        val versionName: String = "",
        val url: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val note: String = "",
    )

    data class UiState(
        val busy: Boolean = false,
        val progress: Int = -1,
        val text: String = "点一下从服务器取最新版",
        val remote: Info? = null,
        val localCode: Long = 0L,
        val localName: String = "",
        val checked: Boolean = false,
    )

    /** 每个工具一份独立状态，Compose 按 id 取 */
    val state = mutableStateMapOf<String, UiState>()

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

    /** 拉清单。已装而且不比服务器旧，就提示"已是最新"，不给下载按钮 */
    suspend fun check(ctx: Context, tool: Tool) {
        val cur = st(tool.id)
        if (cur.busy) return
        val local = installedCode(ctx, tool.pkg)
        val localName = installedName(ctx, tool.pkg)
        CloudAccess.blockedMessage(ctx)?.let { msg ->
            set(tool.id, UiState(
                busy = false,
                text = msg,
                localCode = local,
                localName = localName,
                checked = true,
            ))
            return
        }
        if (!AppEndpoints.updateEnabled(ctx) || AppEndpoints.toolsBase(ctx).isBlank()) {
            set(tool.id, UiState(
                busy = false,
                text = "未配置更新与工具源：当前为仅本地模式，或自建服务未填写该地址",
                localCode = local,
                localName = localName,
                checked = true,
            ))
            return
        }
        set(tool.id, cur.copy(busy = true, text = "正在连接服务器…", progress = -1))
        val result = withContext(Dispatchers.IO) {
            runCatching { fetch(ctx, tool.manifestUrl, tool.apkName) }
        }
        val info = result.getOrNull()

        if (info == null) {
            val reason = result.exceptionOrNull()?.message.orEmpty()
            set(tool.id, UiState(
                busy = false,
                text = when {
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

        set(tool.id, UiState(
            busy = false,
            text = when {
                local == 0L -> "服务器上是 ${info.versionName}，本机还没装"
                info.versionCode > local -> "服务器上是 ${info.versionName}，本机 $localName（可更新）"
                else -> "已是最新：$localName"
            },
            remote = info,
            localCode = local,
            localName = localName,
            checked = true,
        ))
    }

    /** 下载 + 安装。装完直接把工具打开，不用用户再回桌面找图标 */
    suspend fun downloadAndInstall(ctx: Context, tool: Tool) {
        val cur = st(tool.id)
        if (cur.busy) return
        CloudAccess.blockedMessage(ctx)?.let { msg ->
            set(tool.id, cur.copy(busy = false, progress = -1, text = msg))
            return
        }
        if (!AppEndpoints.updateEnabled(ctx) || AppEndpoints.toolsBase(ctx).isBlank()) {
            set(tool.id, cur.copy(
                busy = false,
                progress = -1,
                text = "未配置更新与工具源，无法下载安装包",
            ))
            return
        }
        val info = cur.remote ?: return
        set(tool.id, cur.copy(busy = true, progress = 0, text = "开始下载…"))

        val apk = File(ctx.cacheDir, tool.apkName)
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                download(ctx, tool, info, apk) { p, msg ->
                    set(tool.id, st(tool.id).copy(progress = p, text = msg))
                }
            }.getOrElse {
                Log.w(TAG, "下载失败: $it")
                false
            }
        }
        if (!ok) {
            apk.delete()
            set(tool.id, st(tool.id).copy(busy = false, progress = -1, text = "下载失败，稍后再试"))
            return
        }

        val expected = info.sha256.trim()
        val digest = withContext(Dispatchers.IO) { sha256(apk) }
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
            set(tool.id, st(tool.id).copy(busy = false, progress = -1, text = "包校验不通过，已丢弃"))
            return
        }

        // 摘要一致只说明"字节和清单一致"；还要核对包名、版本与签名证书，防止清单和 APK 被一起替换
        val verifyError = withContext(Dispatchers.IO) {
            ApkVerify.verifyToolApk(ctx, apk, tool.pkg, info.versionCode)
        }
        if (verifyError != null) {
            Log.w(TAG, "工具包校验失败（${tool.id}）：$verifyError")
            apk.delete()
            set(tool.id, st(tool.id).copy(
                busy = false, progress = -1,
                text = "包校验失败：$verifyError，已拒绝安装"
            ))
            return
        }

        set(tool.id, st(tool.id).copy(progress = 100, text = "正在安装…"))
        val installed = withContext(Dispatchers.IO) { install(ctx, tool, apk) }
        if (!installed) {
            set(tool.id, st(tool.id).copy(
                busy = false,
                text = "自动安装失败，包在 ${apk.absolutePath}",
            ))
            return
        }
        // 装的是别人的包，本进程不会死，等系统落盘后再刷新一次本地版本
        withContext(Dispatchers.IO) { Thread.sleep(2500) }
        val local = installedCode(ctx, tool.pkg)
        set(tool.id, st(tool.id).copy(
            busy = false,
            progress = -1,
            localCode = local,
            localName = installedName(ctx, tool.pkg),
            text = if (local > 0) "已装好 ${installedName(ctx, tool.pkg)}" else "安装没有生效，重试一次",
        ))
    }

    fun openTool(ctx: Context, tool: Tool): Boolean = runCatching {
        ctx.startActivity(
            Intent().setClassName(tool.pkg, tool.openClass)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrElse { false }

    // ---------------- 内部 ----------------

    private fun fetch(ctx: Context, url: String, defaultApk: String): Info {
        if (url.isBlank()) error("未配置工具源地址")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
            instanceFollowRedirects = false
            AppEndpoints.releaseToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        ServerTls.configure(null, conn)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED || code == HttpURLConnection.HTTP_FORBIDDEN) {
                error(CloudAccess.LOGIN_OR_SELF_HOSTED)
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
            val o = JSONObject(body)
            val downloadUrl = AppEndpoints.resolve(
                AppEndpoints.toolsBase(),
                o.optString("url").ifBlank { defaultApk }
            )
            if (downloadUrl.isBlank()) error("工具清单缺少下载地址")
            return Info(
                versionCode = o.optInt("versionCode"),
                versionName = o.optString("versionName"),
                url = downloadUrl,
                size = o.optLong("size"),
                sha256 = o.optString("sha256"),
                note = o.optString("note"),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun download(ctx: Context, tool: Tool, info: Info, out: File, onProgress: (Int, String) -> Unit): Boolean {
        val maxBytes = maxToolBytes(tool)
        if (info.size > maxBytes) {
            onProgress(-1, "安装包超过大小限制")
            return false
        }
        out.parentFile?.mkdirs()
        val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            AppEndpoints.releaseToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        ServerTls.configure(null, conn)
        return try {
            if (conn.responseCode !in 200..299) return false
            val declared = info.size
            val contentLen = conn.contentLengthLong
            if (contentLen > maxBytes) {
                onProgress(-1, "安装包超过大小限制")
                return false
            }
            if (declared > 0L && contentLen > 0L && contentLen != declared) {
                onProgress(-1, "服务器文件大小与清单不一致")
                return false
            }
            val limit = when {
                declared > 0L -> declared
                contentLen > 0L -> contentLen
                else -> maxBytes
            }
            val total = when {
                declared > 0L -> declared
                contentLen > 0L -> contentLen
                else -> -1L
            }
            var read = 0L
            var lastTick = 0L
            conn.inputStream.use { input ->
                FileOutputStream(out).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        read += n
                        if (read > limit || read > maxBytes) {
                            onProgress(-1, "安装包超过大小限制")
                            return false
                        }
                        fos.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastTick > 120L) {
                            lastTick = now
                            val p = if (total > 0) (read * 100 / total).toInt() else -1
                            val totalText = if (total > 0) "${total / 1024}KB" else "未知大小"
                            onProgress(p, "下载中 ${read / 1024}KB / $totalText")
                        }
                    }
                }
            }
            if (declared > 0L && read != declared) {
                onProgress(-1, "下载不完整，请重试")
                return false
            }
            out.length() > 0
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
     * 装的是另一个应用，不会杀掉本进程，所以 root 这条路上装完直接 am start 打开工具。
     * 没 root 就交给系统安装器。
     */
    private fun install(ctx: Context, tool: Tool, apk: File): Boolean {
        if (RootShell.isRooted(ctx)) {
            val tmp = "/data/local/tmp/shanoye-${tool.id}.apk"
            RootShell.exec("cp ${apk.absolutePath} $tmp && chmod 644 $tmp", 30)
            val out = RootShell.exec(
                "nohup sh -c 'pm install -r $tmp; sleep 1; am start -n ${tool.act}' >/dev/null 2>&1 &",
                15,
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
