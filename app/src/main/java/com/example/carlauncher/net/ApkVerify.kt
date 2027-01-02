package com.example.carlauncher.net

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 更新包落地前的第二个闸门：除了清单里的 SHA-256，再核对包体内的包名、
 * 版本号和签名证书。摘要只能证明"下载到的字节就是清单里那串"，签名核对才能
 * 保证"这个包装回去还是同一个开发者的应用、不会被系统当不同签名的包拒装或误装"。
 */
object ApkVerify {
    /** Only a bundled, same-code recovery build can take this path. Network updates stay strictly increasing. */
    internal fun verifyRestore(ctx: Context, file: File, version: String): String? {
        val pm = ctx.packageManager
        val target = archiveInfo(pm, file.absolutePath) ?: return "无法解析回退包"
        val local = installedInfo(pm, ctx.packageName) ?: return "无法核实本机版本"
        if (target.packageName != ctx.packageName || target.versionName != version ||
            versionCodeOf(target) != versionCodeOf(local) || versionCodeOf(local) <= 0 ||
            !CommunityReleases.newer(local.versionName.orEmpty(), version))
            return "回退包与当前桌面不匹配"
        val localSigner = currentSigner(local)
        if (localSigner == null || localSigner != currentSigner(target)) return "回退包签名不匹配"
        return null
    }

    @Suppress("DEPRECATION")
    internal fun currentSigner(info: PackageInfo): String? {
        val current = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo?.hasMultipleSigners() == true) return null
        return (current?.takeIf { it.isNotEmpty() } ?: info.signatures)?.singleOrNull()?.let { sha256(it.toByteArray()) }
    }

    /**
     * 校验下载好的更新包。
     *
     * 自建清单匹配 versionCode。GitHub 校验清单匹配文件名中的 versionName。
     * 两条路径都要求 APK 内的 versionCode 严格递增。
     * @return null = 通过；否则是给用户看的中文失败原因
     */
    fun verifyUpdateApk(ctx: Context, apk: File, expectedVersionCode: Int, githubVersion: String? = null): String? {
        if (!apk.isFile || apk.length() <= 0L) return "安装包为空"
        val pm = ctx.packageManager
        val archive = archiveInfo(pm, apk.absolutePath) ?: return "安装包无法解析"
        if (archive.packageName != ctx.packageName) return "安装包包名与本应用不一致"
        val archiveCode = versionCodeOf(archive)
        val localCode = runCatching { versionCodeOf(installedInfo(pm, ctx.packageName)) }.getOrDefault(0L)
        if (githubVersion != null) {
            if (githubVersion.isBlank() || archive.versionName != githubVersion) return "桌面版本与 公共清单不一致"
        } else if (expectedVersionCode <= 0 || archiveCode != expectedVersionCode.toLong()) {
            return "安装包版本（$archiveCode）与更新清单（$expectedVersionCode）不一致"
        }
        if (localCode <= 0L || archiveCode <= localCode) return "安装包版本不高于当前版本"
        val localCerts = certDigests(installedInfo(pm, ctx.packageName))
        val archiveCerts = certDigests(archive)
        if (localCerts.isEmpty() || archiveCerts.isEmpty()) return "读取签名证书失败"
        // 允许签名轮换场景下本机历史证书覆盖包内证书；包内证书必须全部是本机认识的
        if (!localCerts.containsAll(archiveCerts)) return "安装包签名与本机不一致"
        return null
    }

    /**
     * 校验工具 APK 的信任链。
     *
     * 工具清单和 APK 走同一条网络链路，清单里的 SHA-256 只能防传输损坏，防不了
     * 中间人同时替换清单和 APK。这里额外核对：
     * - 归档包名必须等于工具列表里登记的包名；
     * - 归档版本号必须等于清单声明，且高于本机已装版本（防降级）；
     * - 签名证书：首次安装以桌面自身的证书为信任锚（同签名生态）；升级已装工具
     *   则以该工具当前证书为锚，既兼容历史签名，又拒绝被替换成陌生证书的包。
     *
     * @return null = 通过；否则是给用户看的中文失败原因
     */
    fun verifyToolApk(
        ctx: Context,
        apk: File,
        expectedPackage: String,
        expectedVersionCode: Int,
        githubVersion: String? = null,
    ): String? {
        if (expectedPackage.isBlank()) return "工具清单缺少包名"
        if (githubVersion == null && expectedVersionCode <= 0) return "工具清单缺少有效的版本号"
        if (!apk.isFile || apk.length() <= 0L) return "安装包为空"
        val pm = ctx.packageManager
        val archive = archiveInfo(pm, apk.absolutePath) ?: return "安装包无法解析"
        if (archive.packageName != expectedPackage) return "安装包包名与工具清单不一致"
        val archiveCode = versionCodeOf(archive)
        if (githubVersion != null) {
            if (githubVersion.isBlank() || archive.versionName != githubVersion) return "工具版本与 公共清单不一致"
        } else if (archiveCode != expectedVersionCode.toLong()) {
            return "安装包版本（$archiveCode）与工具清单（$expectedVersionCode）不一致"
        }
        val localInfo = installedInfo(pm, expectedPackage)
        val localCode = versionCodeOf(localInfo)
        if (archiveCode <= localCode) return "安装包版本不高于已安装版本"
        val anchorCerts = if (localInfo != null) {
            certDigests(localInfo)
        } else {
            certDigests(installedInfo(pm, ctx.packageName))
        }
        val archiveCerts = certDigests(archive)
        if (anchorCerts.isEmpty()) return "读取可信签名证书失败"
        if (archiveCerts.isEmpty()) return "安装包缺少签名"
        if (!anchorCerts.containsAll(archiveCerts)) return "安装包签名与可信发布者不一致"
        return null
    }

    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()

    private fun installedInfo(pm: PackageManager, pkg: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()

    private fun versionCodeOf(pi: PackageInfo?): Long {
        if (pi == null) return 0L
        return if (Build.VERSION.SDK_INT >= 28) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
    }

    internal fun trustedToolSigners(ctx: Context, pkg: String): Set<String> {
        val pm = ctx.packageManager
        return certDigests(installedInfo(pm, pkg) ?: installedInfo(pm, ctx.packageName))
    }

    private fun certDigests(pi: PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            val si = pi.signingInfo
            when {
                si == null -> {
                    // 部分系统（如车机的 API 29）对归档 APK 不填 signingInfo，
                    // 但 GET_SIGNATURES 仍会返回解析出的签名，必须兜底读取
                    @Suppress("DEPRECATION")
                    pi.signatures
                }
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pi.signatures
        }
        return sigs?.map { sha256(it.toByteArray()) }?.toSet() ?: emptySet()
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
