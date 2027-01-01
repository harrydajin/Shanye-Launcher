package com.example.carwallpaper

import android.content.Context
import android.graphics.*
import java.io.File
import kotlin.math.*
import kotlin.random.Random

/** Local landscape plates. Generated once, off the UI thread. Water light is animated in GL. */
internal object StudioScenes {
    private data class View(val title: String, val x: Int, val y: Int, val palette: String)
    private val scenes = linkedMapOf(
        "studio_inlet.jpg" to View("松屿晨雾", 1030, 337, "193D56 60939B F7DEBB FFF0C7 213F4B 84B8B6 091E28"),
        "studio_cove.jpg" to View("橘海落日", 1100, 415, "3D396A D7837E FFC281 FFF7C2 723C56 CC7E73 130F27"),
        "studio_moon.jpg" to View("月下星河", 1070, 267, "050D26 222D62 8178A6 E0F6FF 191F4C 435B90 050A21")
    )
    fun title(file: File) = scenes[file.name]?.title
    fun list(ctx: Context) = scenes.keys.map { File(ctx.filesDir,"wallpapers/$it") }
        .filter { it.isFile && it.length() > 1024 }
    @Synchronized fun prepare(ctx: Context) {
        val dir = File(ctx.filesDir,"wallpapers")
        if (!dir.isDirectory && !dir.mkdirs()) return
        scenes.entries.forEachIndexed { index, (name, view) ->
            val out = File(dir,name)
            if (out.length() > 1024 || dir.usableSpace < 10L*1024*1024) return@forEachIndexed
            val temp = File(dir,"$name.part")
            runCatching {
                val bmp = Bitmap.createBitmap(1600,900,Bitmap.Config.ARGB_8888)
                try {
                    draw(Canvas(bmp),view,index)
                    temp.outputStream().buffered().use { check(bmp.compress(Bitmap.CompressFormat.JPEG,95,it)) }
                    check(temp.renameTo(out))
                } finally { bmp.recycle() }
            }.onFailure { temp.delete() }
        }
    }
    private fun draw(c: Canvas, view: View, mode: Int) {
        val r = Random(450 + mode)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        val p = view.palette.split(' ').map { Color.parseColor("#$it") }
        val x = view.x.toFloat()
        val y = view.y.toFloat()
        fun blend(a: Int,b: Int,t: Float) = android.graphics.Color.rgb(
            (Color.red(a)+(Color.red(b)-Color.red(a))*t).roundToInt(),
            (Color.green(a)+(Color.green(b)-Color.green(a))*t).roundToInt(),
            (Color.blue(a)+(Color.blue(b)-Color.blue(a))*t).roundToInt())
        fun glow(cx: Float, cy: Float, radius: Float, color: Int, alpha: Int) {
            paint.shader = RadialGradient(cx,cy,radius,color,color and 0xffffff,Shader.TileMode.CLAMP)
            paint.alpha = alpha
            c.drawCircle(cx,cy,radius,paint)
            paint.shader = null
            paint.alpha = 255
        }
        paint.shader = LinearGradient(0f,0f,0f,554f,intArrayOf(p[0],p[1],p[2]),
            floatArrayOf(0f,.65f,1f),Shader.TileMode.CLAMP)
        c.drawRect(0f,0f,1600f,556f,paint)
        paint.shader = null
        if (mode == 2) repeat(1460) {
            val sx = r.nextFloat()*1600f
            val sy = r.nextFloat()*490f
            val radius = r.nextFloat().pow(4)*1.35f+.45f
            paint.color = p[3]
            paint.alpha = ((1f-sy/540f)*r.nextInt(90,255)).toInt()
            c.drawCircle(sx,sy,radius,paint)
            if(radius>1.65f) glow(sx,sy,9f,p[3],42)
        }
        glow(x,y,430f,p[3],if(mode==2) 49 else 145)
        glow(x,y,145f,p[3],if(mode==2) 60 else 110)
        paint.color = p[3]
        c.drawCircle(x,y,floatArrayOf(45f,68f,39f)[mode],paint)
        if (mode==2) {
            paint.color = blend(p[1],p[2],.21f)
            c.drawCircle(x-14,y-12,37f,paint)
        } else repeat(80) {
            val cx=r.nextFloat()*1600f
            val cy=140+r.nextFloat()*345f
            c.save()
            c.scale(1f,.03f+r.nextFloat()*.045f,cx,cy)
            glow(cx,cy,60f+r.nextFloat()*390f,p[3],r.nextInt(6,48))
            c.restore()
        }
        for (i in 0..5) {
            val path = Path().apply { moveTo(0f,554f) }
            val offsets=FloatArray(7){r.nextFloat()*6.28f}
            for (step in 0..800) {
                val u=step*2f
                val edge=abs(u-x)/900f
                var h=0f
                for(k in offsets.indices) h+=sin(u*(1 shl k)*.005f+offsets[k])*(48f/(1 shl k))
                val depth=(if(mode==1) .56f else 1f)
                val v= (473+21*i-(122f*edge+h)*depth+if(i%2==0) u*.012f else -u*.012f)
                    .coerceAtMost(556f)
                path.lineTo(u,v)
            }
            path.lineTo(1600f,554f)
            path.close()
            val shade = blend(p[2],p[4],.28f+i*.141f)
            paint.shader=LinearGradient(0f,360f,0f,552f,shade,blend(shade,p[2],.23f),Shader.TileMode.CLAMP)
            c.drawPath(path,paint)
            paint.shader=null
        }
        paint.shader=LinearGradient(0f,553f,0f,900f,intArrayOf(p[2],p[5],p[6]),
            floatArrayOf(0f,.23f,1f),Shader.TileMode.CLAMP)
        c.drawRect(0f,553f,1600f,900f,paint)
        paint.shader=null
        repeat(4700) {
            val f=r.nextFloat()
            val sy=554+f*345f
            val sx=r.nextFloat()*1600
            paint.color=if (r.nextBoolean()) p[6] else p[3]
            paint.alpha=r.nextInt(5,38)
            c.drawOval(sx,sy,sx+3+r.nextFloat()*45f,sy+.5f+f*2,paint)
        }
        // Framing headlands leave a channel for the reflected light.
        for(side in 0..1) {
            c.save()
            if(side==1)c.scale(-1f,1f,800f,450f)
            val span = if(side==0) 700f else 335f
            val bank=Path().apply{moveTo(0f,900f)}
            paint.color=p[6]
            for(j in 0..400) {
                val u=j/400f
                val xx=u*span
                val yy=599f-(1f-u)*(92f+25f*sin(12*u)+11f*cos(26*u)+r.nextFloat()*4)
                bank.lineTo(xx,yy)
                if(mode==0 && r.nextFloat()<.85f){
                    val size=(1f-u)*r.nextInt(22,111)+3
                    for(k in 1..6){
                        val top=yy-size+k*.116f*size
                        val half=size*(.025f+k*.014f)
                        c.drawPath(Path().apply{moveTo(xx,top);lineTo(xx-half,top+size*.33f)
                            lineTo(xx+half,top+size*.33f);close()},paint)
                    }
                }
            }
            bank.lineTo(0f,694f)
            bank.close()
            c.drawPath(bank,paint)
            c.restore()
        }
        repeat(760) {
            val f = r.nextFloat()
            val sy = 554+f*f*330f
            val sx = x + (r.nextFloat()+r.nextFloat()-1f)*(48+f*120)
            paint.color=p[3]
            paint.alpha=(r.nextInt(95,250)*(1-f*.86f)).toInt()
            val w=r.nextFloat()*(4f+f*15f)
            c.drawOval(sx-w,sy,sx+w,sy+1.1f+f,paint)
        }
        paint.shader=LinearGradient(0f,0f,760f,0f,0x53001223,0x00001223,Shader.TileMode.CLAMP)
        paint.alpha=255
        c.drawRect(0f,0f,760f,900f,paint)
    }
}
