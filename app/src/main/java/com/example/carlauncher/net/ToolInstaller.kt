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
    private fun toolAbis(ctx: Context): List<String> {
        val abis = Build.SUPPORTED_ABIS.toList()
        val ext = com.example.carshared.LocalExtensions
        return if (ext.nativeArm("armeabi-v7a", abis) && ext.installed(ctx, com.example.carshared.LocalExtensions.Module.VOICE))
            listOf("armeabi-v7a") + (abis - "armeabi-v7a") else abis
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

    data class Info(
        val versionCode: Int = 0,
        val versionName: String = "",
        val url: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val note: String = "",
        val source: String = "",
        val checkedBase: String = source,
        val epoch: Long = AppEndpoints.authEpoch,
    ) {
        fun current(base: String, currentEpoch: Long) = checkedBase == base && epoch == currentEpoch
        fun isNewer(local: Long, name: String) = local <= 0L ||
            if (source.isBlank()) CommunityReleases.newer(versionName, name) else versionCode > local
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

    /** Only a user action starts a check. All four tools share one GitHub request. */
    suspend fun checkAll(ctx: Context, githubOnly: Boolean = false) {
        if (state.values.any { it.busy }) return
        val base = AppEndpoints.toolsBase(ctx)
        val epoch = AppEndpoints.authEpoch
        val catalog = lazy { runCatching { CommunityReleases.fetch() } }
        for (tool in tools) {
            if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
            check(ctx, tool, catalog, githubOnly)
        }
    }

    suspend fun check(ctx: Context, tool: Tool, catalog: Lazy<Result<String>>? = null, githubOnly: Boolean = false) {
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

    private suspend fun checkNow(ctx: Context, tool: Tool, catalog: Lazy<Result<String>>?, githubOnly: Boolean) {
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
        if (!github) CloudAccess.blockedMessage(ctx)?.let { msg ->
            set(tool.id, UiState(text = msg, localCode = local, localName = localName, checked = true))
            return
        }
        set(tool.id, UiState(busy = true, text = if (github) "正在检查 GitHub 稳定版…" else "正在连接工具源…"))
        val result = withContext(Dispatchers.IO) {
            runCatching {
                selectPackage(if (githubOnly) "" else base, cloud = {
                    fetch(ctx, base, tool)
                }, github = {
                    val text = catalog?.value?.getOrThrow() ?: CommunityReleases.fetch()
                    val apk = CommunityReleases.select(text, tool.id, toolAbis(ctx))
                    Info(versionName = apk.versionName, url = apk.url, sha256 = apk.sha256, note = apk.abi)
                }, fallback = { github = true; reasonForFallback = it }).copy(checkedBase = base, epoch = epoch)
            }
        }
        if (base != AppEndpoints.toolsBase(ctx) || epoch != AppEndpoints.authEpoch) return
        val label = when {
            reasonForFallback.isNotBlank() -> "$reasonForFallback，改查 GitHub · "
            github -> "GitHub · "
            else -> "云端 · "
        }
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

        set(tool.id, UiState(
            busy = false,
            text = label + when {
                local == 0L -> "可安装 ${info.versionName}" + if (github && info.note.isNotBlank()) " · ${info.note}" else ""
                info.isNewer(local, localName) -> "本机 $localName，可更新到 ${info.versionName}"
                else -> "已安装 $localName，无可用更新"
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
        val info = cur.remote ?: return
        if (!InstallAccess.ready(ctx)) return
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
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                download(ctx, tool, info, apk) { p, msg ->
                    set(tool.id, st(tool.id).copy(progress = p, text = msg))
                }
            }.getOrElse {
                Log.w(TAG, "下载失败 ${it.javaClass.simpleName}")
                if (info.source.isNotBlank()) unavailable = when (it) {
                    is NoCloudPackage -> it.reason
                    is java.io.IOException -> "云端下载中断"
                    else -> null
                }
                false
            }
        }
        if (!ok) {
            apk.delete()
            if (!info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch)) {
                state.remove(tool.id)
                return
            }
            unavailable?.let { reason ->
                set(tool.id, cur.copy(busy = false, remote = null))
                check(ctx, tool, githubOnly = true)
                if (info.current(AppEndpoints.toolsBase(ctx), AppEndpoints.authEpoch))
                    set(tool.id, st(tool.id).copy(text = "$reason，" + st(tool.id).text))
                return
            }
            set(tool.id, st(tool.id).copy(busy = false, progress = -1, text = "下载失败，稍后再试"))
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
        kotlinx.coroutines.delay(2500L)
        val local = installedCode(ctx, tool.pkg)
        set(tool.id, st(tool.id).copy(
            busy = false,
            progress = -1,
            localCode = local,
            localName = installedName(ctx, tool.pkg),
            text = if (local > cur.localCode && installedName(ctx, tool.pkg) == info.versionName)
                "已安装 ${info.versionName}" else "请在系统安装器确认安装，取消后可重试",
        ))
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
        tool: Tool, manifest: JSONObject, base: String, supported: List<String>
    ): Info {
        val voice = tool.id == "voice" && tool.pkg == "com.shanoye.voice"
        val versionCode = manifest.optInt("versionCode")
        val versionName = manifest.optString("versionName")
        val artifact = if (voice && manifest.has("variants")) {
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
            return parseManifest(tool, manifest, base, toolAbis(ctx))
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
        val conn = if (info.source.isBlank()) CommunityReleases.open(info.url)
        else (URL(info.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            AppEndpoints.toolToken(ctx, url.toString()).takeIf { it.isNotBlank() }?.let {
                setRequestProperty("X-CarCloud-Token", it)
            }
        }
        if (info.source.isNotBlank()) ServerTls.configure(ctx, conn)
        return try {
            val code = conn.responseCode
            if (info.source.isNotBlank()) when (code) {
                401 -> throw NoCloudPackage("云端下载需登录")
                403 -> throw NoCloudPackage("云端无下载权限")
                404, 410 -> throw NoCloudPackage("云端安装包已下架")
                in 500..599 -> throw NoCloudPackage("云端下载暂不可用")
            }
            if (code !in 200..299) return false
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
            if ((declared > 0L && read != declared) || (contentLen > 0L && read != contentLen)) {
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
        if (tool != migration && RootShell.isRooted(ctx)) {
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
