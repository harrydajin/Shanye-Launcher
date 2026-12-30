package com.example.carlauncher.data

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 一支 U 盘：挂载点 + 名字 + 里面有几首能放的歌 */
data class UsbInfo(
    val attached: Boolean = false,
    /** 挂载根目录，例如 /storage/1A2B-3C4D；没挂上就是空串 */
    val root: String = "",
    val label: String = "",
    val trackCount: Int = 0,
    /** 正在扫盘：界面可以先说"正在读取" */
    val scanning: Boolean = false
)

/**
 * U 盘检测与曲库扫描。
 *
 * 车机上插 U 盘是很常见的用法，但状态栏得先能看见"插上了"，音乐页也得知道
 * 里面有没有能放的歌。这两件事都不该在主线程做：扫描一棵目录树在车机上
 * 能花上百毫秒，插着 64G 卡的时候更久。
 *
 * 挂载点不能写死 `/storage/XXXX-XXXX`。Android 10 上 `StorageVolume.getDirectory()`
 * 还没有（API 30 才有），但 `getPath()` 一直在，反射拿一下最省事；
 * 拿不到就退回遍历 `/storage`，把 `emulated` / `self` 之外的目录当候选。
 */
object UsbStorage {

    val state = MutableStateFlow(UsbInfo())

    private val AUDIO = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "ape", "wma")

    /**
     * 视频扩展名。曲线：这些也进曲库。
     *
     * 只有画面没画面的区别：MediaPlayer 播 mp4 一样出声，车机上"听着 MV 的歌"
     * 跟放 mp3 没差别。所以视频不再单开一条线，直接并进曲库，用户点得到、
     * 播得响就够了（要画面再让用户去系统的视频应用）。
     */
    private val VIDEO = setOf(
        "mp4", "mkv", "avi", "mov", "wmv", "flv", "ts", "m4v", "3gp",
        "rmvb", "rm", "webm", "mpg", "mpeg", "f4v", "vob"
    )

    /** 曲库真正收的扩展名 */
    private val MEDIA = AUDIO + VIDEO

    /** 最多收这么多首。真放几千首的盘，列表滚起来也不现实，先兜住内存 */
    private const val MAX_TRACKS = 1200


    /** 重新看一眼有没有盘、里面有多少歌。挂载广播来了就调一次 */
    suspend fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val vol = withContext(Dispatchers.IO) { detect(app) }
        if (vol == null) {
            android.util.Log.i("UsbStorage", "没找到可移动存储")
            // 插着的时候盘突然不见了：播放器得跟着收声，不然那首歌会一直"在播"
            if (state.value.attached) {
                com.example.carlauncher.music.UsbPlayer.onStorageRemoved()
            }
            cacheRoot = null
            cacheList = emptyList()
            state.value = UsbInfo(attached = false)
            return
        }
        val old = state.value
        // 同一支盘就别重复扫了：扫一棵目录树在车机上要几百毫秒。
        // 插拔会带 force=true，用户手动"重新读取"也走 force
        if (!force && old.root == vol.root && old.attached) {
            state.value = old.copy(label = vol.label)
            return
        }
        // 换了一支盘（或强制重扫）：旧曲库作废，播放中那首也留不住
        if (old.attached && old.root != vol.root) {
            com.example.carlauncher.music.UsbPlayer.onStorageRemoved()
        }
        cacheRoot = null
        cacheList = emptyList()
        state.value = old.copy(attached = true, root = vol.root, label = vol.label, scanning = true)
        val list = withContext(Dispatchers.IO) { scan(vol.root) }
        android.util.Log.i("UsbStorage", "挂载点=${vol.root} 可读=${File(vol.root).canRead()} 扫到 ${list.size} 首")
        state.value = UsbInfo(
            attached = true,
            root = vol.root,
            label = vol.label,
            trackCount = list.size,
            scanning = false
        )
    }

    fun refreshAsync(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        scope.launch { runCatching { refresh(app, force) } }
    }

    private var rx: android.content.BroadcastReceiver? = null

    /**
     * 盯着挂载广播。
     *
     * 以前插拔全靠下一次被人调 [refresh]（打开音乐页、点"重新读取"），所以拔了盘
     * 界面还显示"U盘音乐 · 88 首"，播放器也还攥着一个读不了的 fd。
     *
     * 后者在这台机器上会要命：vold 卸载公共卷之前会对"还开着卷上文件的进程"
     * 发 SIGTERM，实测直接把桌面进程打死（`Zygote: Process … exited due to signal 15`），
     * HOME 一空，系统就把容器里的高德搬到主屏顶上来 —— 用户看到的就是"拔个 U 盘
     * 怎么跳全屏高德了"。所以 EJECT/UNMOUNTED 一到，先让播放器松手，再去判断盘还在不在。
     */
    fun watch(ctx: Context) {
        if (rx != null) return
        // 只在主进程注册。守进进程（:guard）也跑这份 Application，它不播歌也不该
        // 跟着扫盘 —— 拔盘那一下会被两份代码同时处理，日志和扫描都是白费
        if (com.example.carlauncher.util.ProcessIdentity.guard) return
        val app = ctx.applicationContext
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) {
                val action = i?.action ?: return
                when (action) {
                    android.content.Intent.ACTION_MEDIA_EJECT,
                    android.content.Intent.ACTION_MEDIA_UNMOUNTED,
                    android.content.Intent.ACTION_MEDIA_REMOVED,
                    android.content.Intent.ACTION_MEDIA_BAD_REMOVAL -> {
                        // 先收声、先松 fd，再谈界面状态：卸载动作就在这几百毫秒里
                        com.example.carlauncher.music.UsbPlayer.onStorageRemoved()
                        cacheRoot = null
                        cacheList = emptyList()
                        state.value = UsbInfo(attached = false)
                        android.util.Log.i("UsbStorage", "存储移除：$action")
                    }
                    android.content.Intent.ACTION_MEDIA_MOUNTED -> {
                        android.util.Log.i("UsbStorage", "存储挂载：$action")
                        refreshAsync(app, force = true)
                    }
                }
            }
        }
        rx = r
        runCatching {
            app.registerReceiver(
                r,
                android.content.IntentFilter().apply {
                    addAction(android.content.Intent.ACTION_MEDIA_EJECT)
                    addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED)
                    addAction(android.content.Intent.ACTION_MEDIA_REMOVED)
                    addAction(android.content.Intent.ACTION_MEDIA_BAD_REMOVAL)
                    addAction(android.content.Intent.ACTION_MEDIA_MOUNTED)
                    // 这几个广播都带 file:// data；不加 scheme 一条都收不到
                    addDataScheme("file")
                }
            )
        }
    }

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    /** 扫描结果（按路径排序，目录顺序不会因为文件系统而乱跳） */
    suspend fun tracks(ctx: Context): List<File> = withContext(Dispatchers.IO) {
        val root = state.value.root
        if (root.isBlank()) emptyList() else scan(root)
    }

    /** 供壁纸库等其它模块查询当前可移动存储挂载点（不改动音乐曲库缓存） */
    suspend fun findRoot(ctx: Context): String = withContext(Dispatchers.IO) {
        detect(ctx.applicationContext)?.root.orEmpty()
    }

    /**
     * 曲库缓存：root → 文件列表。
     *
     * 以前每次点「U盘音乐」都重新 walk 一遍整棵树（64G 盘几百毫秒），
     * 用户在车机上看到的是"点了没反应"。同一支盘只扫一次，插拔或手动重扫才失效。
     */
    @Volatile private var cacheRoot: String? = null
    @Volatile private var cacheList: List<File> = emptyList()

    /**
     * 扫描结果转成播放器要的曲目。
     * 这里只按文件名猜歌名歌手，真正的标签在切歌那一刻由 MediaPlayer 那侧读，
     * 免得插上盘先卡几十秒去解析几百个 ID3。
     */
    suspend fun trackList(ctx: Context): List<com.example.carlauncher.music.UsbTrack> =
        withContext(Dispatchers.IO) {
            tracks(ctx).map { f ->
                val (title, artist) = com.example.carlauncher.music.UsbPlayer.guessName(f.absolutePath)
                com.example.carlauncher.music.UsbTrack(f.absolutePath, title, artist, 0L)
            }
        }

    private fun detect(ctx: Context): UsbVolume? {
        val sm = ctx.getSystemService(StorageManager::class.java)
        val volumes: List<StorageVolume> = runCatching { sm?.storageVolumes }.getOrNull().orEmpty()
        for (v in volumes) {
            if (!v.isRemovable) continue
            if (v.state != Environment.MEDIA_MOUNTED) continue
            val path = volumePath(v) ?: continue
            if (path.isBlank()) continue
            val dir = File(path)
            if (!dir.isDirectory || !dir.canRead()) continue
            val label = runCatching { v.getDescription(ctx) }.getOrNull().orEmpty()
            return UsbVolume(path, label.ifBlank { dir.name })
        }

        // 兜底：有些定制 ROM 的 StorageVolume 列表里没有 U 盘，但目录确实挂上了
        val storage = File("/storage")
        val kids = runCatching { storage.listFiles() }.getOrNull().orEmpty()
        for (d in kids) {
            val n = d.name
            if (n == "emulated" || n == "self" || n == "sdcard0") continue
            if (!d.isDirectory || !d.canRead()) continue
            return UsbVolume(d.absolutePath, n)
        }
        return null
    }

    private fun volumePath(v: StorageVolume): String? = runCatching {
        // API 30 才有 getDirectory()；这里反射老接口，两边都能用
        val m = StorageVolume::class.java.getMethod("getPath")
        m.invoke(v) as? String
    }.getOrNull()

    private fun scan(root: String): List<File> {
        if (root.isNotBlank() && root == cacheRoot && cacheList.isNotEmpty()) return cacheList
        val base = File(root)
        if (!base.isDirectory) return emptyList()
        val list = runCatching {
            base.walkTopDown()
                .maxDepth(6)
                .onEnter { dir ->
                    // 跳过系统目录和隐藏目录，省时间也避免把回收站里的东西列出来
                    val n = dir.name
                    !n.startsWith(".") && n != "Android" && n != "LOST.DIR"
                }
                .filter { it.isFile && it.length() > 64 * 1024 }
                .filter { it.extension.lowercase() in MEDIA }
                .take(MAX_TRACKS)
                .sortedBy { it.absolutePath.lowercase() }
                .toList()
        }.getOrDefault(emptyList())
        if (list.isNotEmpty()) {
            cacheRoot = root
            cacheList = list
        }
        return list
    }

    private data class UsbVolume(val root: String, val label: String)
}
