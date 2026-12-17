package com.metrostart.launcher

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

internal class Pictures(private val context:Context){
    private val cache=object:LruCache<String,Bitmap>(18*1024*1024){
        override fun sizeOf(key:String,bmp:Bitmap)=bmp.allocationByteCount
    }
    fun get(name:String):Bitmap? {
        if(name.isEmpty())return null
        return cache.get(name)?:runCatching{
            if(name!="localWall"&&!name.matches(Regex("local[0-9]{1,2}")))return null
            val source=File(context.filesDir,"$name.jpg").inputStream()
            source.use{BitmapFactory.decodeStream(it)}?.also{cache.put(name,it)}
        }.getOrNull()
    }
    fun forget(name:String){cache.remove(name)}
}

internal class TileFace(val home:HomeActivity,val tile:Tile):View(home){
    val key=tile.id
    private val small=minOf(tile.cols,tile.rows)==1
    private val wide=tile.cols>=4
    private val store=if(key=="store")home.catalog.find(key) else null
    private val paint=TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pkg=home.catalog.find(key)?.statusKey
    private val previewPkg = pkg?.takeIf {
        tile.canPreview && !AppInstance.secondary(key) &&
            !(key == "people" && home.catalog.pinKey(key) == "action:contacts")
    }
    private val cycle = PreviewCycle()
    private var slideStarted = 0L
    private val visible = Rect()
    private val messagePaint by lazy { TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE } }
    private var bodyLayout: Pair<NoticePreview, StaticLayout>? = null
    private val icon:Drawable?=home.catalog.tileIcon(key)
    private val mediaOwner = PlaybackRouting.owner(key, pkg, key in builtinMap)
    internal val player get() = LiveFeed.player(mediaOwner)
    private val musicRow=if(mediaOwner!=null) MusicRow.create(tile.cols,tile.rows) else null
    private val musicBar by lazy { musicRow?.let{MusicControls(this,it)} }
    internal val buttons:MusicControls? get()=if(musicRow!=null&&player!=null)musicBar else null
    private val light=Typeface.create("sans-serif-light",Typeface.NORMAL)
    private val label=store?.title?:home.catalog.label(key)
    private val W=63f*tile.cols-7f
    private val H=63f*tile.rows-7f
    private val weatherFace by lazy { WeatherFace(W, H) }
    fun showWeatherDetails(x: Float, y: Float): Boolean {
        if (key != "weather" || cycle.showing || slideStarted != 0L || width <= 0 || height <= 0) return false
        val data = home.weather.reading ?: return false
        val px = x * W / width
        val py = y * H / height
        val onSource = when {
            W < 64f -> py >= H - 20f
            H < 64f -> py >= H - 26f && px >= W - 60f
            else -> py >= H - 28f && px <= minOf(W * .52f, 74f)
        }
        if (onSource) home.weatherDetails(data)
        return onSource
    }
    private val white=Color.WHITE
    private val bolt by lazy { Path().apply {
        moveTo(1.8f,0f);lineTo(-4f,7f);lineTo(.1f,7f)
        lineTo(-1.8f,12f);lineTo(4f,5f);lineTo(0f,5f);close()
    } }
    private val pic get()=home.pictures
    private val prefs get()=home.prefs
    private val gradient=LinearGradient(0f,H*.42f,0f,H,0,0x99000000.toInt(),Shader.TileMode.CLAMP)
    private val day by lazy{SimpleDateFormat("d",Locale.CHINA)}
    private val weekday by lazy{SimpleDateFormat("EEEE",Locale.CHINA)}
    private val date by lazy{SimpleDateFormat("M 月 d 日",Locale.CHINA)}
    private val compactTime by lazy{ SimpleDateFormat(if(android.text.format.DateFormat.is24HourFormat(home))"HH:mm" else "h:mm",Locale.CHINA) }
    private fun time()=android.text.format.DateFormat.getTimeFormat(home).format(Date())
    private var frame=0
    init { contentDescription=label;cameraDistance=resources.displayMetrics.density*1400f }
    private fun preview(): NoticePreview? {
        if (previewPkg == null || player != null || home.board.editing) return null
        return LiveFeed.preview(previewPkg)
    }

    fun clearPreview() {
        cycle.reset()
        slideStarted = 0L
        bodyLayout = null
    }

    fun refreshNotice() {
        val current = preview()
        if (current == null) clearPreview()
        else if (bodyLayout?.first != current) bodyLayout = null
        invalidate()
    }

    override fun onDetachedFromWindow() {
        clearPreview()
        super.onDetachedFromWindow()
    }

    fun advancePreview(animate: Boolean): Boolean {
        if (preview() == null) {
            if (cycle.showing || slideStarted != 0L) invalidate()
            clearPreview()
            return false
        }
        if (!isShown || !getLocalVisibleRect(visible) || (parent as? StackFace)?.turning == true ||
            rotationX != 0f) return true
        val now = SystemClock.uptimeMillis()
        if (cycle.advance(now, (key.hashCode() and 1) * 800)) {
            slideStarted = if (animate) now else 0L
            invalidate()
        }
        return true
    }
    fun pulse(){
        if(!isShown||!isAttachedToWindow||width<=0||(small&&key!="photo"))return
        if((parent as? StackFace)?.turning==true)return
        if(key=="people"&&home.deviceData.avatars.size>1){frame++;invalidate()}
        if(key!="photo")return
        val source=home.album
        if((source.auto&&source.ready)||(source.mode=="manual"&&prefs.getInt("photoCount",0)>1)){
            animate().rotationX(-89f).setDuration(220).withEndAction {
                if(source.auto)source.advance()else frame++
                invalidate();rotationX=89f
                animate().rotationX(0f).setDuration(265).setInterpolator(DecelerateInterpolator()).start()
            }.start()
        }
    }
    private fun Canvas.txt(value:String,x:Float,baseline:Float,size:Float,max:Float=W-16f,thin:Boolean=false,right:Boolean=false,shade:Boolean=false){
        paint.shader=null;paint.color=white;paint.textSize=size;paint.typeface=if(thin)light else Typeface.DEFAULT
        paint.textAlign=if(right)Paint.Align.RIGHT else Paint.Align.LEFT
        if(shade||home.board.cutout!=null)paint.setShadowLayer(2.8f,0f,1f,0x88000000.toInt()) else paint.clearShadowLayer()
        val s=TextUtils.ellipsize(value,paint,max,TextUtils.TruncateAt.END).toString()
        drawText(s,x,baseline,paint);paint.clearShadowLayer()
    }
    private fun Canvas.bitmap(b:Bitmap?,left:Float=0f,top:Float=0f,w:Float=W,h:Float=H){
        if(b==null||b.isRecycled)return
        val scale=maxOf(w/b.width,h/b.height)
        val cw=(w/scale).toInt().coerceIn(1,b.width);val ch=(h/scale).toInt().coerceIn(1,b.height)
        val dx=(b.width-cw)/2;val dy=(b.height-ch)/2
        paint.color=white;paint.shader=null
        drawBitmap(b,Rect(dx,dy,dx+cw,dy+ch),RectF(left,top,left+w,top+h),paint)
    }
    private fun Canvas.fade(){paint.shader=gradient;paint.alpha=255;drawRect(0f,0f,W,H,paint);paint.shader=null}
    private fun Canvas.fit(value:String,center:Float,baseline:Float,size:Float,limit:Float) {
        paint.typeface=light;paint.textSize=size
        val font=size*minOf(1f,limit/paint.measureText(value).coerceAtLeast(1f))
        paint.textSize=font
        txt(value,center-paint.measureText(value)/2f,baseline,font,limit+1,true)
    }
    private fun Canvas.tileIcon(left:Float,top:Float,size:Float){
        icon?.let{image->
            // AdaptiveIconDrawable caches at its integer bounds. Use native pixel
            // bounds so the grid's design coordinate system never enlarges its cache.
            val sx=width/W;val sy=height/H
            val side=(minOf(sx,sy)*size).roundToInt().coerceAtLeast(1)
            val x=((left+size/2)*sx-side/2f).roundToInt()
            val y=((top+size/2)*sy-side/2f).roundToInt()
            save()
            scale(1f/sx,1f/sy)
            image.setBounds(x,y,x+side,y+side)
            image.draw(this)
            restore()
        }
    }
    private fun Canvas.symbol(count:Int=0){
        val n=if(count>99)"99+" else count.toString()
        var size=if(small)28f else 47f
        if(key !in builtinMap||store!=null)size=if(small)37f else 59f
        if(!small)size*=minOf(1.65f,minOf(W,H)/119f)
        if(count>9&&!small)size=39f
        val off=if(!small&&count>0) (n.length*8f+6f) else 0f
        val left=(W-size)/2-off;val top=(H-size)/2-if(small)0f else 4f
        tileIcon(left,top,size)
        if(icon==null)txt(label.take(1).uppercase(),W/2-size/3,H/2+size/4,size*.88f)
        if(count>0)if(small){
            paint.color=0xff161616.toInt();drawCircle(W-11f,11f,10.5f,paint)
            txt(n,W-(if(count>9)20f else 15f),15f,if(count>9)10f else 12f)
        }else txt(n,left+size+5,H/2+7,if(count>9)28f else 34f,70f,true)
    }
    private fun Canvas.music(bar:MusicControls,session:TilePlayer,hasBadge:Boolean){
        val row=bar.row
        val title=session.track.title
        val artist=session.track.artist
        val art=session.track.art
        if(art!=null){
            bitmap(art)
            drawColor(0x85000000.toInt())
            fade()
        }else if(home.board.cutout!=null)drawColor(0x44000000)
        val start=if(row.strip)row.left else W
        if(title!=null&&start>=90){
            val room=start-16f-if(hasBadge&&!row.strip)16f else 0f
            val top=if(row.strip)22f else if(wide)25f else 23f
            txt(title,8f,top,if(wide&&!row.strip)20f else 16.5f,room,shade=true)
            txt(artist?:if(session.playing)"正在播放" else "已暂停",8f,top+18f,13f,start-16f,shade=true)
        }else{
            val side=if(row.strip)28f else if(H>=180)48f else 34f
            val center=if(row.strip)H/2 else (row.y-row.radius)/2
            tileIcon((start-side)/2,center-side/2,side)
        }
        bar.draw(this,session)
    }

    // On the board the holder owns the whole gesture. Inside an open folder the GridView
    // delegates the button area here, with its usual scrolling and cell click elsewhere.
    private var folderPress:MusicControls.Press?=null
    private var startX=0f
    private var startY=0f
    override fun onTouchEvent(e:MotionEvent):Boolean {
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                folderPress=buttons?.press(e.x,e.y)?:return super.onTouchEvent(e)
                startX=e.x;startY=e.y
            }
            MotionEvent.ACTION_MOVE->{
                if(maxOf(kotlin.math.abs(e.x-startX),kotlin.math.abs(e.y-startY))>ViewConfiguration.get(context).scaledTouchSlop){
                    folderPress?.cancel();folderPress=null
                }
            }
            MotionEvent.ACTION_UP->{folderPress?.release(e.x,e.y);folderPress=null}
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{folderPress?.cancel();folderPress=null}
        }
        return true
    }
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo){
        super.onInitializeAccessibilityNodeInfo(info)
        buttons?.describe(info)
    }
    override fun performAccessibilityAction(action:Int,args:Bundle?):Boolean =
        buttons?.perform(action)==true || super.performAccessibilityAction(action,args)

    override fun onDraw(c:Canvas){
        val base=when(key){"note"->0xff80399f.toInt();"files"->0xffe87508.toInt();"battery"->0xff55a40b.toInt();else->home.accent}
        c.drawColor(home.tileColor(base))
        c.save()
        c.scale(width/W,height/H)
        val badge=if(key=="phone"||pkg!=null)LiveFeed.badge(pkg.orEmpty(),key=="phone")else Badge.empty
        val message = preview()
        if (message == null) clearPreview()
        val elapsed = SystemClock.uptimeMillis() - slideStarted
        if (elapsed >= 340L) slideStarted = 0L
        if (message != null && slideStarted != 0L) {
            // Move just the two contents. Never transform the holder, its cutout
            // wallpaper, the launch wave or a cube's touch coordinates.
            val t = elapsed / 340f
            val shift = H * t * t * (3f - 2f * t)
            c.save()
            c.translate(0f, if (cycle.showing) -shift else H - shift)
            c.clipRect(0f,0f,W,H)
            drawNormal(c,badge)
            c.restore()
            c.save()
            c.translate(0f, if (cycle.showing) H - shift else -shift)
            c.clipRect(0f,0f,W,H)
            drawPreview(c,message,badge.count)
            c.restore()
            postInvalidateOnAnimation()
        } else if (message != null && cycle.showing) {
            drawPreview(c,message,badge.count)
        } else {
            bodyLayout = null
            drawNormal(c,badge)
        }
        badge.progress?.takeUnless { key == "weather" && home.weather.enabled }?.let{progress->
            paint.color=0x60000000
            c.drawRect(0f,H-3f,W,H,paint)
            paint.color=white
            c.drawRect(0f,H-3f,W*progress/100f,H,paint)
            if(!small && !cycle.showing && slideStarted == 0L){
                paint.color=0xcc161616.toInt();c.drawRect(0f,0f,43f,20f,paint)
                c.fit("$progress%",21f,15f,14f,40f)
            }
        }
        c.restore()
    }

    private fun drawPreview(c: Canvas, notice: NoticePreview, count: Int) {
        val roomy = tile.cols >= 3 && tile.rows >= 3
        val inset = if (roomy) 12f else 8f
        val textWidth = (W - 2 * inset).toInt()
        val footer = H - if (roomy) 24f else 17f
        val iconSize = if (roomy) 25f else 18f
        val bottom = footer - iconSize / 2 - 4f
        val title = notice.title.takeUnless { it == label }.orEmpty()
        val top = if (title.isEmpty()) inset else if (roomy) 45f else 33f
        val wallpaper = home.board.cutout != null
        if (wallpaper) c.drawColor(0x54000000)
        if (title.isNotEmpty()) c.txt(title, inset, top - 9f, if (roomy) 23f else if (wide) 20f else 18f, textWidth.toFloat())
        val text = messagePaint.apply {
            textSize = if (roomy) 17f else if (wide) 15f else 14f
            if (wallpaper) setShadowLayer(2.8f,0f,1f,0x88000000.toInt()) else clearShadowLayer()
        }
        val available = (bottom - top).toInt()
        // Leading is inserted only between lines. A 4×2 tile fits three 15-unit lines.
        val maxLines = ((available + 1) / (text.fontMetricsInt.run { descent - ascent } + 1)).coerceAtLeast(1)
        val body = bodyLayout?.takeIf { it.first == notice }?.second
            ?: StaticLayout.Builder.obtain(notice.body,0,notice.body.length,text,textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                .setLineSpacing(1f,1f).setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
                .build().also { bodyLayout = notice to it }
        c.save()
        c.translate(inset,top)
        c.clipRect(0,0,textWidth,available)
        body.draw(c)
        c.restore()
        val n = if (count > 99) "99+" else count.toString()
        val nameX = if (icon == null) inset else inset + iconSize + 5f
        val size = if (roomy) 15f else 12.5f
        c.tileIcon(inset, footer - iconSize / 2, iconSize)
        c.txt(label, nameX, footer + size * .36f, size, W - inset - nameX - n.length * 9 - 5f)
        c.txt(n, W - inset, footer + 5f, 16f, 39f, right = true)
    }

    private fun drawNormal(c: Canvas, badge: Badge) {
        if (key == "weather" && home.weather.enabled) {
            val service = home.weather
            val data = service.reading
            if (data != null) {
                weatherFace.draw(c, data, service.stale(data), home.board.cutout != null)
            } else {
                c.symbol()
                if (!small) c.txt(if (service.refreshing) "正在更新" else "天气暂不可用", 8f, H - 8f, 14f)
            }
            return
        }
        var caption=label
        val count=badge.count
        val session=player
        val song=session?.track?.song
        val bar=buttons
        val alarm=home.nextAlarm
        val level=home.charge
        var usedCount=false
        fun regular(){
            c.symbol(count)
            usedCount=count>0
            if(!small&&count>0)caption=when{
                badge.label=="未接来电"->"未接来电"
                label==badge.label -> label
                else -> "$label · ${badge.label}"
            }
        }
        when{
            key=="photo" -> {
                val total=prefs.getInt("photoCount",0)
                val image=when(home.album.mode){
                    "auto"->home.album.bitmap
                    "manual"->if(total>0)pic.get("local"+frame.mod(total))else null
                    else->null
                }
                if(image!=null){c.bitmap(image);if(!small)c.fade()}else regular()
            }
            key=="battery" && level!=null -> {
                val pct="$level%"
                if(small) {
                    c.fit(pct,W/2,H/2+if(home.charging)2f else 6f,19f,W-6)
                    if(home.charging){
                        paint.color=white
                        c.save();c.translate(W/2,H/2+6f);c.drawPath(bolt,paint);c.restore()
                    }
                } else {
                    c.fit(pct,W/2,H/2+9f,43f,W-14)
                    if(home.charging)caption="电池 · 充电中"
                }
            }
            key=="clock" -> {
                if(small)c.fit(compactTime.format(Date()),W/2,H/2+6f,19f,W-6)
                else{
                    c.fit(time(),W/2,H/2+7f,if(wide)50f else 34f,W-14)
                    if(alarm!=null)caption="闹钟 $alarm"
                }
            }
            small&&key=="calendar" -> c.fit(day.format(Date()),W/2,H/2+11f,34f,W-8)
            bar!=null && session!=null -> {
                c.music(bar,session,count>0)
                if(session.track.artist!=null)
                    caption=label+if(session.playing)" · 播放中" else " · 已暂停"
            }
            small -> regular()
            key=="calendar" -> {
                val now=Date()
                c.txt(day.format(now),W-9f,64f,64f,95f,true,true)
                c.txt(weekday.format(now),W-10f,89f,15f,105f,false,true)
                if(wide){
                    val info=home.deviceData
                    val memo=prefs.getString("agenda","").orEmpty().trim().lines()
                    val event=info.eventTitle.isNotBlank()
                    c.txt(if(event)info.eventTitle else memo.first().ifBlank{date.format(now)},10f,31f,18f,133f)
                    c.txt(if(event)info.eventTime else memo.getOrNull(1)?:time(),10f,54f,15f,132f,true)
                }
            }
            key=="people" -> {
                val list=home.deviceData.avatars
                if(list.isEmpty())regular() else{
                    val n=minOf(list.size,if(wide)12 else 9)
                    val cols=when{n==1->1;n<=4->2;wide&&n>6->4;else->3}
                    val rows=(n+cols-1)/cols
                    for(i in 0 until n){
                        val row=i/cols;val w=W/minOf(cols,n-row*cols);val h=H/rows
                        c.bitmap(list[(frame+i)%list.size],i%cols*w,row*h,w+.25f,h+.25f)
                    }
                    c.fade()
                }
            }
            song!=null -> {
                session.track.art?.let{c.bitmap(it);c.fade()}
                c.symbol()
                caption=(if(session.playing)"播放中 · " else "已暂停 · ")+song
            }
            key=="note"&&!prefs.getString("note","").isNullOrBlank() -> {
                val text=prefs.getString("note","").orEmpty().trim()
                text.lines().take(3).forEachIndexed{i,s->c.txt(s,8f,26f+i*23,16f)}
            }
            key=="files" && home.freeSpace!=null && count==0 -> {
                c.fit(home.freeSpace.orEmpty(),W/2,H/2+7f,if(wide)44f else 31f,W-16)
                caption="可用空间"
            }
            key=="settings" && home.ringMode!=null && count==0 -> {
                c.symbol();caption="设置 · ${home.ringMode}"
            }
            else->regular()
        }
        if(!small)c.txt(caption,8f,H-8f,14f,shade=key=="people"||key=="photo"||song!=null)
        if(count>0 && !usedCount) {
            paint.color=0xdd111111.toInt()
            c.drawCircle(W-12,12f,11f,paint)
            c.fit(if(count>99)"99+" else count.toString(),W-12,16f,13f,19f)
        }
        if(small && AppInstance.secondary(key))c.txt("Ⅱ",2f,11f,12f,14f,shade=true)
    }
}
