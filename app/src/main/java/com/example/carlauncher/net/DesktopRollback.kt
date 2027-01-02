package com.example.carlauncher.net

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.carlauncher.data.ConfigSnapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** This tracks versions that really started. A download, cancelled install or reboot never shifts history. */
internal object DesktopRollback {
    private const val ARCHIVES = "desktop-restore"
    private const val HISTORY = "desktop_install_history"
    private val name = Regex("""[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}""")
    private val hash = Regex("[a-f0-9]{64}")
    data class History(val current: String, val previous: String)
    data class Bundle(val version: String, val bytes: Long, val digest: String)
    data class Choice(val bundle: Bundle?, val detail: String, val fallback: Boolean = false)

    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    fun observed(history: History, version: String): History =
        if (history.current == version || !name.matches(version)) history
        else History(version, history.current.takeIf { name.matches(it) }.orEmpty())

    private fun history(ctx: Context): History {
        val prefs = ctx.getSharedPreferences(HISTORY, Context.MODE_PRIVATE)
        return History(prefs.getString("current", "").orEmpty(), prefs.getString("previous", "").orEmpty())
    }

    fun recordLaunch(ctx: Context) {
        val old = history(ctx)
        val now = observed(old, Updater.localVersionName(ctx))
        if (old != now) ctx.getSharedPreferences(HISTORY, Context.MODE_PRIVATE).edit()
            .putString("current", now.current).putString("previous", now.previous).apply()
    }

    fun parse(line: String): Bundle? {
        val parts = line.split(' ')
        if (parts.size != 3 || !name.matches(parts[0]) || !hash.matches(parts[2])) return null
        val size = parts[1].toLongOrNull()?.takeIf { it in 1L..(128L shl 20) } ?: return null
        return Bundle(parts[0], size, parts[2])
    }

    fun choose(h: History, upgraded: Boolean, options: List<Bundle>): Choice {
        if (!upgraded) return Choice(null, "未检测到上一次桌面安装记录")
        val usable = options.filter { CommunityReleases.newer(h.current, it.version) }
        // Older versions stored no history. Identify the fallback explicitly, never guess a known version.
        if (h.previous.isEmpty()) {
            val baseline = usable.singleOrNull() ?: return Choice(null, "旧版未记录版本，当前包没有唯一可用的恢复版本")
            return Choice(baseline, "旧版未记录版本，可离线恢复稳定版 " + baseline.version, true)
        }
        val match = usable.singleOrNull { it.version == h.previous }
            ?: return Choice(null, "上次使用 ${h.previous}，当前安装包未提供对应的回退版本")
        return Choice(match, "回到上次使用的 ${match.version}，保留本机设置")
    }

    fun available(ctx: Context): Choice {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val options = runCatching {
            ctx.assets.open("$ARCHIVES/index.txt").bufferedReader().useLines { lines ->
                lines.take(12).mapNotNull(::parse).toList()
            }
        }.getOrDefault(emptyList())
        return choose(history(ctx), info.lastUpdateTime > info.firstInstallTime, options)
    }

    private fun blocked(): String? = when {
        Updater.state.value.busy || Updater.state.value.pendingInstall ||
            PackageTransfer.watch("app").value != null -> "请先处理当前的桌面更新"
        ToolInstaller.state.values.any { it.busy } -> "请等工具安装完成后再试"
        else -> null
    }

    private fun prepare(ctx: Context, choice: Choice): File {
        val item = requireNotNull(choice.bundle)
        check(choice == available(ctx)) { "版本记录发生变化，请重新打开更新页" }
        val file = File(ctx.cacheDir, "desktop-restore.apk")
        check(ctx.cacheDir.usableSpace + file.length() > item.bytes * 3 + (32L shl 20)) { "存储空间不足，请清理后再试" }
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            ctx.assets.open("$ARCHIVES/${item.version}.apk").use { input ->
                FileOutputStream(file).use { output ->
                    val buf = ByteArray(128 * 1024)
                    var written = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        written += n
                        check(written <= item.bytes) { "回退包大小异常" }
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                    output.fd.sync()
                }
            }
            val sum = digest.digest().joinToString("") { "%02x".format(it) }
            check(file.length() == item.bytes && sum == item.digest) { "回退包校验失败，已保留当前版本" }
            ApkVerify.verifyRestore(ctx, file, item.version)?.let { error(it) }
            check(ConfigSnapshots.capture(ctx, "before_rollback", force = true) != null) { "无法备份当前设置，已取消回退" }
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    suspend fun restore(ctx: Context, choice: Choice) {
        if (busy || choice.bundle == null) return
        blocked()?.let { message = it; return }
        InstallAccess.pauseReason(ctx)?.let { message = it; return }
        if (!InstallAccess.ready(ctx)) return
        busy = true
        message = "正在核验回退包并备份桌面设置…"
        try {
            val file = withContext(Dispatchers.IO) { prepare(ctx.applicationContext, choice) }
            blocked()?.let { message = it; return }
            InstallAccess.pauseReason(ctx)?.let { message = it; return }
            if (!InstallAccess.ready(ctx)) { message = "请允许安装应用后重试"; return }
            message = Updater.submitVerified(ctx, file, choice.bundle.version)
        } catch (e: CancellationException) {
            message = ""
            throw e
        } catch (e: IllegalStateException) {
            message = e.message ?: "无法回退，请重试"
        } catch (_: IOException) {
            message = "读取回退包失败，请检查剩余空间后重试"
        } catch (_: Exception) {
            message = "未能确认回退，请在本机信息中核对版本"
        } finally {
            busy = false
        }
    }
}
