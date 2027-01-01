package com.example.carwallpaper

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import com.shanye.scene.SceneArchive
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Browse one directory at a time. Never crawl the disk or present links outside the selected volume. */
internal object WallpaperFiles {
    fun supported(file: File) = SceneArchive.isPackage(file.name) || MediaFormat.isStandardMedia(file.name)

    fun children(root: File, folder: File): List<File>? {
        val base = root.canonicalFile
        val dir = folder.canonicalFile
        if (dir != base && !dir.toPath().startsWith(base.toPath())) return null
        val rows = dir.listFiles() ?: return null
        return rows.filter { child ->
            !child.name.startsWith(".") && !child.name.equals("Android", ignoreCase = true) &&
                (child.isDirectory || (child.isFile && supported(child))) &&
                !java.nio.file.Files.isSymbolicLink(child.toPath())
        }.sortedWith(compareBy<File> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun readable(root: File, file: File): Boolean = runCatching {
        file.isFile && file.canRead() && supported(file) &&
            file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
    }.getOrDefault(false)
}

/** Used only on ROMs with no activity for OPEN_DOCUMENT or GET_CONTENT. */
internal class LocalWallpaperPicker(private val host: Activity, private val selected: (File) -> Unit) {
    private val io = Executors.newSingleThreadExecutor()
    private val images = Executors.newSingleThreadExecutor()
    private val cache = LruCache<String, Bitmap>(22)
    private var dialog: Dialog? = null
    @Volatile private var generation = 0
    private val ready get() = !host.isDestroyed && !host.isFinishing && !io.isShutdown
    private val needsPermission get() = Build.VERSION.SDK_INT <= 32 &&
        host.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
    private data class Place(val title: String, val dir: File, val icon: Int, val inbox: Boolean = false)
    private data class Item(val file: File, val folder: Boolean, val size: Long, val key: String)
    private var place: Place? = null
    private var folder: File? = null
    private var pendingPermission = false
    private val density get() = host.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).roundToInt()
    private val narrow get() = host.resources.displayMetrics.widthPixels < dp(950)
    private val margin get() = dp(if (narrow) 14 else 22)
    private val ink = Color.rgb(238,244,252)
    private val dim = Color.rgb(155,175,198)
    private val mint = Color.rgb(99,225,193)
    private fun shape(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (stroke != 0) setStroke(1,stroke)
    }
    private fun touch(color: Int, radius: Int) = RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x22ffffff), shape(color,radius), shape(Color.WHITE,radius))
    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w,h,weight)
    private fun row(vertical: Boolean = false) = LinearLayout(host).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun text(label: String, size: Int, tint: Int, bold: Boolean = false) = TextView(host).apply {
        text = label
        textSize = size.toFloat()
        setTextColor(tint)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun icon(id: Int, tint: Int, pad: Int = 0) = ImageView(host).apply {
        setImageResource(id)
        setColorFilter(tint)
        val gap = dp(pad)
        setPadding(gap,gap,gap,gap)
    }
    private fun action(id: Int, title: String, onTap: () -> Unit) = icon(id, ink, 11).apply {
        contentDescription = title
        background = touch(0xFF1C2A39.toInt(),12)
        setOnClickListener { onTap() }
    }
    private fun popup(width: Int, height: Int, content: View): Dialog {
        dialog?.dismiss()
        val screen = host.resources.displayMetrics
        return Dialog(host).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setDimAmount(0.68f)
            }
            setContentView(content)
            setCanceledOnTouchOutside(true)
            setOnDismissListener { if (dialog === this) { generation++; dialog = null; cache.evictAll() } }
            show()
            window?.setLayout(minOf(dp(width), (screen.widthPixels * .94f).toInt()),
                if (height < 0) height else minOf(dp(height), (screen.heightPixels * .87f).toInt()))
        }.also { dialog = it }
    }
    fun close() {
        generation++
        dialog?.dismiss()
        dialog = null
        io.shutdownNow()
        images.shutdownNow()
        cache.evictAll()
    }
    fun start(denied: Boolean = false) {
        if (!ready) return
        if (!needsPermission) { openStorage(true); return }
        val settings = denied && !host.shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)
        val content = row(true).apply {
            background = shape(0xFF101B28.toInt(),22,0xFF2C4154.toInt())
            setPadding(dp(26),dp(22),dp(26),dp(24))
        }
        val top = row()
        top.addView(icon(R.drawable.import_drive,mint),lp(dp(26),dp(26)))
        top.addView(text(if (denied) "存储权限未开启" else "从车机或 U 盘导入",21,ink,true),
            lp(0,-2,1f).apply { leftMargin = dp(12) })
        top.addView(action(R.drawable.import_close,"关闭") { dialog?.dismiss() },lp(dp(44),dp(44)))
        content.addView(top,lp(-1,-2))
        content.addView(text("允许读取存储后，可从下载目录或 U 盘选择壁纸。只复制选中的文件，原件保持不变。",16,dim).apply {
            isSingleLine = false
            setLineSpacing(dp(4).toFloat(),1f)
        },lp(-1,-2).apply { topMargin = dp(14); bottomMargin = dp(24) })
        val buttons = row()
        buttons.addView(text("使用免授权目录",16,ink).apply {
            gravity = Gravity.CENTER
            background = touch(0xFF203040.toInt(),12)
            setOnClickListener { openStorage(false) }
        },lp(0,dp(48),1f))
        buttons.addView(text(if (settings) "前往权限设置" else "允许读取",16,0xFF082C28.toInt(),true).apply {
            gravity = Gravity.CENTER
            background = touch(mint,12)
            setOnClickListener {
                dialog?.dismiss()
                if (settings) {
                    pendingPermission = true
                    runCatching {
                        host.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + host.packageName)))
                    }.onFailure { pendingPermission = false; openStorage(false) }
                } else runCatching {
                    host.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQUEST)
                }.onFailure { openStorage(false) }
            }
        },lp(0,dp(48),1f).apply { leftMargin = dp(12) })
        content.addView(buttons,lp(-1,-2))
        popup(530,-2,content)
    }
    fun resumed() {
        if (pendingPermission) { pendingPermission = false; start(denied = true) }
    }

    @Suppress("DEPRECATION")
    private fun places(shared: Boolean): List<Place> {
        val result = mutableListOf<Place>()
        if (shared) {
            val home = Environment.getExternalStorageDirectory()
            result += Place("下载", File(home, Environment.DIRECTORY_DOWNLOADS), R.drawable.import_download)
            result += Place("本机存储", home, R.drawable.import_drive)
            val volumes = host.getExternalFilesDirs(null).drop(1).filterNotNull()
                .mapNotNull { it.parentFile?.parentFile?.parentFile?.parentFile }
            val mounted = File("/storage").listFiles().orEmpty().filter {
                it.name !in setOf("self", "emulated", "sdcard0") && !it.name.startsWith(".") && it.isDirectory
            }
            for (root in (volumes + mounted).distinctBy { it.path }) {
                if (root.canRead()) result += Place("U 盘 · " + root.name, root, R.drawable.import_usb)
            }
        }
        host.getExternalFilesDir("Import")?.let { result += Place("导入目录", it, R.drawable.import_inbox, true) }
        return result.distinctBy { it.dir.path }
    }

    private fun openStorage(shared: Boolean) {
        val pane = row().apply {
            background = shape(0xFF0E1824.toInt(),22,0xFF2A3B4F.toInt())
            clipToOutline = true
        }
        val rail = row(true).apply {
            setBackgroundColor(0xFF15212F.toInt())
            setPadding(dp(12),0,dp(12),dp(16))
        }
        val header = row()
        header.addView(icon(R.drawable.import_inbox,mint),lp(dp(25),dp(25)))
        header.addView(text("导入壁纸",if (narrow) 19 else 22,ink,true),lp(-2,-2).apply { leftMargin=dp(10) })
        val barH = dp(if (narrow) 64 else 78)
        rail.addView(header,lp(-1,barH).apply { leftMargin=dp(10) })
        val roots = row(true)
        rail.addView(ScrollView(host).apply { addView(roots) },lp(-1,0,1f))
        rail.addView(text("MPKG  ·  图片  ·  视频",12,dim).apply { gravity=Gravity.CENTER },lp(-1,dp(24)))
        pane.addView(rail,lp(dp(if (narrow) 166 else 213),-1))
        val main = row(true).apply { setPadding(margin,0,margin,dp(12)) }
        pane.addView(main,lp(0,-1,1f))
        val bar = row()
        val path = text("",if (narrow) 17 else 19,ink,true).apply { ellipsize = TextUtils.TruncateAt.START }
        val count = text("",13,dim)
        val back = action(R.drawable.import_back,"返回上级") {}
        bar.addView(back,lp(dp(44),dp(44)).apply { rightMargin = dp(12) })
        bar.addView(path,lp(0,-2,1f))
        bar.addView(count,lp(-2,-2).apply { leftMargin = dp(8) })
        val refresh = action(R.drawable.import_refresh,"刷新") {}
        bar.addView(refresh,lp(dp(44),dp(44)).apply { leftMargin = dp(14) })
        bar.addView(action(R.drawable.import_close,"关闭") { dialog?.dismiss() },lp(dp(44),dp(44)).apply { leftMargin=dp(8) })
        main.addView(bar,lp(-1,barH))
        val frame = FrameLayout(host)
        main.addView(frame,lp(-1,0,1f))
        val grid = GridView(host).apply {
            numColumns = if (host.resources.displayMetrics.widthPixels < dp(750)) 1 else 2
            horizontalSpacing = dp(12)
            verticalSpacing = dp(10)
            selector = ColorDrawable(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        frame.addView(grid,FrameLayout.LayoutParams(-1,-1))
        val empty = row(true).apply { gravity=Gravity.CENTER }
        empty.addView(icon(R.drawable.import_photo,mint,14).apply { background=shape(0xFF173435.toInt(),19) },
            lp(dp(60),dp(60)))
        val state = text("正在读取…",18,ink,true)
        val hint = text("",14,dim).apply { isSingleLine=false; gravity=Gravity.CENTER; maxLines=4 }
        empty.addView(state,lp(-2,-2).apply { topMargin=dp(14) })
        empty.addView(hint,lp(-1,-2).apply { topMargin=dp(8) })
        frame.addView(empty,FrameLayout.LayoutParams(-1,-1))
        val d = popup(1100,572,pane)
        var locations = emptyList<Place>()
        fun read(site: Place?, dir: File? = site?.dir, refreshPlaces: Boolean = false) {
            val token = ++generation
            count.text = ""
            state.text = "正在读取…"
            hint.text = ""
            grid.visibility=View.GONE
            empty.visibility=View.VISIBLE
            io.execute {
                val disks = if (refreshPlaces) runCatching { places(shared) }.getOrDefault(emptyList()) else locations
                val current = disks.firstOrNull { it.dir == site?.dir } ?: disks.firstOrNull()
                val active = if (site == current) dir else current?.dir
                val found = if (current == null || active == null) null else runCatching {
                    WallpaperFiles.children(current.dir,active)?.map {
                        Item(it, it.isDirectory, it.length(), it.absolutePath + ":" + it.lastModified())
                    }
                }.getOrNull()
                host.runOnUiThread {
                    if (!ready || !d.isShowing || generation != token) return@runOnUiThread
                    locations = disks
                    place = current
                    folder = active
                    roots.removeAllViews()
                    disks.forEach { choice ->
                        val chosen = choice == current
                        val tile = row().apply {
                            background = touch(if (chosen) 0xFF1A413F.toInt() else Color.TRANSPARENT,12)
                            setPadding(dp(12),0,dp(6),0)
                            setOnClickListener { read(choice) }
                        }
                        tile.addView(icon(choice.icon,if (chosen) mint else dim),lp(dp(21),dp(21)))
                        tile.addView(text(choice.title,if (narrow) 15 else 17,if (chosen) mint else ink,chosen),
                            lp(0,-2,1f).apply { leftMargin = dp(10) })
                        roots.addView(tile,lp(-1,dp(if (narrow) 48 else 55)).apply { bottomMargin=dp(6) })
                    }
                    back.visibility = if (active==current?.dir) View.GONE else View.VISIBLE
                    if (current == null || active == null) {
                        state.text="存储暂时不可用"
                        hint.text="请连接存储设备后刷新"
                        return@runOnUiThread
                    }
                    path.text = current.title + if (active == current.dir) "" else "  /  " +
                        active.relativeTo(current.dir).path.replace("/","  /  ")
                    if (found.isNullOrEmpty()) {
                        state.text = if (found == null) "暂时无法读取此目录" else "这里还没有可导入的壁纸"
                        hint.text = when {
                            current.inbox -> "请将文件复制到以下位置后刷新\n" + current.dir.path
                            found == null -> "请检查存储权限或重新连接设备，然后刷新"
                            else -> "试试左侧其他位置，或放入壁纸文件后刷新"
                        }
                    } else {
                        count.text = found.size.toString() + " 项"
                        empty.visibility=View.GONE
                        grid.visibility=View.VISIBLE
                        grid.adapter = Tiles(found,token)
                        grid.setOnItemClickListener { _,_,pos,_ ->
                            val item = found[pos]
                            when {
                                generation != token -> Unit
                                item.folder -> read(current,item.file)
                                WallpaperFiles.readable(current.dir,item.file) -> { d.dismiss(); selected(item.file) }
                                else -> {
                                    Toast.makeText(host,"文件不可用，请检查存储设备",Toast.LENGTH_SHORT).show()
                                    read(current,active,true)
                                }
                            }
                        }
                    }
                }
            }
        }
        fun up() {
            val dir = folder ?: return
            val disk = place ?: return
            if (dir != disk.dir) read(disk,dir.parentFile)
        }
        back.setOnClickListener { up() }
        refresh.setOnClickListener { read(place,folder,true) }
        d.setOnKeyListener { _,key,event ->
            if (key != KeyEvent.KEYCODE_BACK || folder == place?.dir) false else {
                if (event.action == KeyEvent.ACTION_UP) up()
                true
            }
        }
        read(null,null,true)
    }

    private inner class Tiles(private val data: List<Item>, private val token: Int) : BaseAdapter() {
        override fun getCount() = data.size
        override fun getItem(i: Int) = data[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, recycled: View?, parent: ViewGroup): View {
            val cell = recycled as? LinearLayout ?: row().apply {
                background = touch(0xFF192736.toInt(),14)
                setPadding(dp(10),dp(10),dp(12),dp(10))
                addView(ImageView(host).apply { clipToOutline=true },
                    lp(dp(if (narrow) 68 else 106),dp(if (narrow) 52 else 68)))
                val captions = row(true)
                captions.addView(text("",if (narrow) 15 else 17,ink,true).apply { ellipsize=TextUtils.TruncateAt.MIDDLE },lp(-1,-2))
                captions.addView(text("",13,dim),lp(-1,-2).apply { topMargin=dp(5) })
                addView(captions,lp(0,-2,1f).apply { leftMargin=dp(if (narrow) 10 else 14) })
                addView(icon(R.drawable.import_forward,dim),lp(dp(18),dp(18)))
            }
            val item=data[i]
            val image = cell.getChildAt(0) as ImageView
            val captions=cell.getChildAt(1) as LinearLayout
            val file=item.file
            (captions.getChildAt(0) as TextView).text = file.name
            val pack=SceneArchive.isPackage(file.name)
            val photo=MediaFormat.isPhoto(file.name)
            val kind=when { pack -> "MPKG"; photo -> "图片"; else -> "视频" }
            val size=if (item.size < 1048576L) ((item.size+1023)/1024).toString()+" KB"
                else String.format(java.util.Locale.ROOT,"%.1f MB",item.size/1048576.0)
            (captions.getChildAt(1) as TextView).text = if (item.folder) "文件夹" else "$kind  ·  $size"
            image.tag=item.key
            image.scaleType=ImageView.ScaleType.CENTER_INSIDE
            image.setColorFilter(if (item.folder) 0xFFFFCB78.toInt() else mint)
            image.background = shape(if (item.folder) 0xFF3B3430.toInt() else 0xFF153737.toInt(),9)
            image.setImageResource(when {
                item.folder -> R.drawable.import_folder
                pack -> R.drawable.import_inbox
                photo -> R.drawable.import_photo
                else -> R.drawable.import_video
            })
            if (item.folder) return cell
            fun display(bitmap: Bitmap) {
                image.clearColorFilter()
                image.scaleType=ImageView.ScaleType.CENTER_CROP
                image.setImageBitmap(bitmap)
            }
            val hit=cache.get(item.key)
            if (hit != null) display(hit)
            else if (!images.isShutdown) images.execute {
                if (token != generation) return@execute
                val preview = runCatching {
                    when {
                        photo -> PhotoRenderer.decode(file.path,256)
                        pack -> SceneArchive.preview(file)?.let { PhotoRenderer.decodePreview(it,256) }
                            ?: VideoWallpaper.loadThumbnail(file.path,224,144)
                        else -> VideoWallpaper.loadThumbnail(file.path,224,144)
                    }
                }.getOrNull() ?: return@execute
                host.runOnUiThread {
                    if (ready && token==generation) {
                        cache.put(item.key,preview)
                        if (image.tag == item.key) display(preview)
                    }
                }
            }
            return cell
        }
    }
    companion object { const val REQUEST = 4103 }
}
