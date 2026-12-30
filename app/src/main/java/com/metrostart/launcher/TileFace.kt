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
import android.animation.ValueAnimator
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
    fun rememberWallpaper(bitmap:Bitmap){cache.put("localWall",bitmap)}
}

internal class TileFace(
    val home: HomeActivity,
    val tile: Tile,
    private val style: FaceStyle = home.faceStyle(tile.id),
    private val previewOnly: Boolean = false,
    private val useWallpaper: Boolean = true
) : View(home) {
    val key=tile.id
    private val small=minOf(tile.cols,tile.rows)==1
    private val wide=tile.cols>=4
    private val store=if(key=="store")home.catalog.find(key) else null
    private val paint=TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pkg=home.catalog.find(key)?.statusKey
    private val previewPkg = pkg?.takeIf {
        !previewOnly && tile.canPreview && !AppInstance.secondary(key) &&
            !(key == "people" && home.catalog.pinKey(key) == "action:contacts")
    }
    private val cycle = PreviewCycle()
    private var slideStarted = 0L
    private val visible = Rect()
    private val messagePaint by lazy { TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE } }
    private var bodyLayout: Pair<NoticePreview, StaticLayout>? = null
    private var backdrop: Bitmap? = null
    private val adaptiveLayer = home.catalog.styledBackground(key, style)
    private val hasCutout get() = useWallpaper && home.board.cutout != null
    private val hasBackdrop get() = backdrop != null || adaptiveLayer != null
    private val replacesArtwork = style.picture != null || adaptiveLayer != null
    private val imagePaint by lazy { Paint(Paint.FILTER_BITMAP_FLAG) }
    private val icon: Drawable? = if (!style.showIcon) null else home.catalog.styledIcon(key, style)?.apply {
        if (style.darkIcon) mutate().colorFilter = darkIconFilter
    }
    private val mediaOwner = PlaybackRouting.owner(key, pkg, key in builtinMap)
    internal val player get() = LiveFeed.player(mediaOwner)
    private val musicRow=if(mediaOwner!=null) MusicRow.create(tile.cols,tile.rows) else null
    private val musicBar by lazy { musicRow?.let{MusicControls(this,it)} }
    internal val buttons:MusicControls? get()=if(musicRow!=null&&player!=null)musicBar else null
    private val light=Typeface.create("sans-serif-light",Typeface.NORMAL)
    private val label = style.title.ifBlank { store?.title ?: home.catalog.label(key) }
    private val labelColor = if (style.darkLabel) Color.BLACK else Color.WHITE
    private val W=63f*tile.cols-7f
    private val H=63f*tile.rows-7f
    private val liveTransition by lazy { LiveTransition() }
    private val people by lazy { PeopleWall(this, style.density, style.frost, previewOnly) }
    private val peopleShade by lazy {
        LinearGradient(0f,H-28f,0f,H,intArrayOf(0,0x1a000000,0x41000000),null,Shader.TileMode.CLAMP)
    }
    private var slideDuration = 0L
    private var photoStarted = 0L
    private var photoDuration = 0L
    private var previousPhoto: Bitmap? = null
    private var pan: PhotoPan? = null
    private var outgoingPan: PhotoPan? = null
    private val redrawPhoto = Runnable { invalidate() }
    private val photoBounds by lazy { RectF() }
    private val clearOldPhoto = Runnable {
        previousPhoto = null
        outgoingPan = null
        invalidate()
    }
    private fun moving(): Boolean =
        (if (previewOnly) key == "people" && hasWindowFocus() else home.canAnimateTiles) &&
        isShown && windowVisibility == VISIBLE &&
        (parent as? StackFace)?.turning != true && getLocalVisibleRect(visible) &&
        ValueAnimator.areAnimatorsEnabled()

    // Hardware display lists can be reused without drawing when a tile scrolls back
    // into view. The existing foreground one-second tick restarts motion if necessary.
    private var lastAmbientFrame = 0L
    private fun ambientFrame(delay: Long) {
        lastAmbientFrame = SystemClock.uptimeMillis()
        postInvalidateDelayed(delay)
    }
    private val weatherFace by lazy { WeatherFace(W, H) }
    fun showWeatherDetails(x: Float, y: Float): Boolean {
        if (previewOnly || key != "weather" || cycle.showing || slideStarted != 0L || width <= 0 || height <= 0) return false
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
    private val day by lazy{SimpleDateFormat("d",I18n.locale)}
    private val weekday by lazy{SimpleDateFormat("EEEE",I18n.locale)}
    private val date by lazy{SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(I18n.locale,"MMMd"),I18n.locale)}
    private val compactTime by lazy{ SimpleDateFormat(if(android.text.format.DateFormat.is24HourFormat(home))"HH:mm" else "h:mm",I18n.locale) }
    private fun time()=android.text.format.DateFormat.getTimeFormat(home).format(Date())
    private var frame=0
    init { contentDescription=label;cameraDistance=resources.displayMetrics.density*1400f }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        adaptiveLayer?.let {
            val (x, y, side) = backgroundBounds(w, h)
            it.setBounds(x, y, x + side, y + side)
        }
        val picture = style.picture ?: return
        home.artwork.render(picture, w, h) { bitmap ->
            if (width == w && height == h) {
                backdrop = bitmap
                invalidate()
            }
        }
    }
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
        if (key == "photo" && home.album.auto && home.album.bitmap == null) clearPhoto()
        val current = preview()
        if (current == null) clearPreview()
        else if (bodyLayout?.first != current) bodyLayout = null
        invalidate()
    }

    private fun clearPhoto() {
        removeCallbacks(redrawPhoto)
        removeCallbacks(clearOldPhoto)
        previousPhoto = null
        outgoingPan = null
        pan = null
    }

    override fun onDetachedFromWindow() {
        if (key == "photo") clearPhoto()
        clearPreview()
        super.onDetachedFromWindow()
    }

    fun advancePreview(animate: Boolean): Boolean {
        if (animate && SystemClock.uptimeMillis() - lastAmbientFrame > 800L &&
            ((key == "weather" && home.weather.reading != null && prefs.getBoolean("weatherMotion",true)) ||
                (!replacesArtwork && player?.let { it.playing && it.track.art != null } == true && prefs.getBoolean("musicMotion",true))) &&
            moving()) invalidate()
        if (preview() == null) {
            if (cycle.showing || slideStarted != 0L) invalidate()
            clearPreview()
            return false
        }
        if (!isShown || !getLocalVisibleRect(visible) || (parent as? StackFace)?.turning == true ||
            rotationX != 0f) return true
        val now = SystemClock.uptimeMillis()
        if (cycle.advance(now, (key.hashCode() and 1) * 800)) {
            slideDuration = if (animate) liveDuration() else 0L
            slideStarted = if (slideDuration > 0L) now else 0L
            invalidate()
        }
        return true
    }
    private fun liveDuration() = if (style.liveStyle == "none") 0L
        else home.liveMotionDuration(LiveTransition.duration(style.liveStyle))

    private fun photo(): Bitmap? = when (home.album.mode) {
        "auto" -> home.album.bitmap
        "manual" -> prefs.getInt("photoCount", 0).takeIf { it > 0 }?.let { pic.get("local" + frame.mod(it)) }
        else -> null
    }

    fun pulse() {
        if (replacesArtwork) return
        if (!moving() || width <= 0) return
        if (key == "people" && style.peopleMotion && (!small || home.deviceData.avatars.size > 1)) {
            val duration = if (style.liveStyle == "flip") home.liveMotionDuration(PeopleGrid.FLIP_MS) else liveDuration()
            people.advance(home.deviceData.avatars, SystemClock.uptimeMillis(), duration)
            invalidate()
        }
        if (key != "photo") return
        val source = home.album
        val old = photo()
        val current = pan
        val now = SystemClock.uptimeMillis()
        if (old != null) {
            if (current == null || current.id != old.generationId) {
                invalidate()
                return
            }
            current.sample(now)
            if (!current.finished) {
                // The pulse also restarts a hardware display list after a scroll or pause.
                if (current.travels && now - lastAmbientFrame > 800L) invalidate()
                return
            }
        }
        if (source.auto && source.ready || source.mode == "manual" && prefs.getInt("photoCount", 0) > 1) {
            clearPhoto()
            if (source.auto) source.advance() else frame++
            photoDuration = liveDuration()
            if (old != null && photoDuration > 0L && photo() != null) {
                previousPhoto = old
                outgoingPan = current
                photoStarted = now
                postDelayed(clearOldPhoto, photoDuration + 32)
            }
            invalidate()
        } else if (old != null && current != null && current.travels) {
            current.reverse()
            invalidate()
        }
    }
    private fun Canvas.txt(value:String,x:Float,baseline:Float,size:Float,max:Float=W-16f,thin:Boolean=false,right:Boolean=false,shade:Boolean=false,color:Int=Color.WHITE){
        paint.shader=null;paint.color=color;paint.textSize=size;paint.typeface=if(thin)light else Typeface.DEFAULT
        paint.textAlign=if(right)Paint.Align.RIGHT else Paint.Align.LEFT
        if(shade||hasBackdrop||hasCutout && (key!="people" || style.peopleShade))paint.setShadowLayer(2.8f,0f,1f,0x88000000.toInt()) else paint.clearShadowLayer()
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
    // Clip only the image. Labels, badges and the gradient stay attached to the tile.
    private fun Canvas.photoFrame(image: Bitmap, path: PhotoPan?) {
        if (path == null) return bitmap(image)
        val x = -W * path.extraX * path.position
        val y = -H * path.extraY * path.position
        photoBounds.set(x, y, x + W * (1f + path.extraX), y + H * (1f + path.extraY))
        paint.color = white
        paint.shader = null
        save()
        clipRect(0f, 0f, W, H)
        drawBitmap(image, null, photoBounds, paint)
        restore()
    }

    private fun Canvas.drawPhoto(image: Bitmap) {
        removeCallbacks(redrawPhoto)
        val enabled = !previewOnly && style.liveStyle != "none" &&
            prefs.getBoolean("live", true) && !home.reducedMotion()
        val path = pan?.takeIf {
            it.id == image.generationId && it.tileW == width && it.tileH == height && it.enabled == enabled
        } ?: PhotoPan(image.generationId, image.width, image.height, width, height, enabled).also { pan = it }
        val old = previousPhoto
        val now = SystemClock.uptimeMillis()
        val elapsed = now - photoStarted
        val visibleNow = moving() && prefs.getBoolean("live", true)
        if (old != null && elapsed < photoDuration && visibleNow) {
            liveTransition.draw(this, W, H, style.liveStyle, elapsed / photoDuration.toFloat()) { next ->
                if (next) photoFrame(image, path) else photoFrame(old, outgoingPan)
            }
            postInvalidateOnAnimation()
            return
        }
        if (visibleNow) path.sample(now) else path.pause()
        photoFrame(image, path)
        val delay = path.nextFrameDelay
        if (visibleNow && delay >= 0L) {
            lastAmbientFrame = now
            postOnAnimationDelayed(redrawPhoto, delay)
        }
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
        if(small && icon is AppSourceIcon)size=minOf(W,H)*IconLibrary.SMALL_FRACTION
        if(!small)size*=minOf(1.65f,minOf(W,H)/119f)
        val cornerBadge = !style.showIcon || small || style.fill || style.scale != 100 || style.dx != 0 || style.dy != 0
        if(count>9&&!cornerBadge)size=39f
        val off=if(!cornerBadge&&count>0) (n.length*8f+6f) else 0f
        size = if (style.fill) minOf(W,H) else icon.scaledIconSide(size, minOf(W,H) * .9f, style.scale != 100) * style.scale / 100f
        val left = (W-size)/2 - off + W*style.dx/100f
        val top = (H-size)/2 - (if (small || style.fill || !style.showLabel) 0f else 4f) + H*style.dy/100f
        tileIcon(left,top,size)
        if(style.showIcon && icon==null)txt(label.take(1).uppercase(),left+size/6,top+size*.75f,size*.88f,
            color=if(style.darkIcon) Color.BLACK else Color.WHITE)
        if(count>0)if(cornerBadge){
            paint.color=0xff161616.toInt();drawCircle(W-11f,11f,10.5f,paint)
            txt(n,W-(if(count>9)20f else 15f),15f,if(count>9)10f else 12f)
        }else txt(n,minOf(left+size+5,W-n.length*16-6),H/2+7,if(count>9)28f else 34f,70f,true)
    }
    // Pan only the album art. The transport buttons and touch targets remain fixed.
    private fun Canvas.cover(image: Bitmap, playing: Boolean) {
        if (!playing || !prefs.getBoolean("musicMotion",true) || !moving()) {
            bitmap(image)
            return
        }
        val phase = (SystemClock.uptimeMillis() % 24000L) * (2.0*Math.PI / 24000)
        val extra = W * .09f
        bitmap(image, -extra * (.5f + .5f * kotlin.math.cos(phase).toFloat()), -H * .045f, W + extra, H * 1.09f)
        ambientFrame(75)
    }
    private fun Canvas.music(bar:MusicControls,session:TilePlayer,hasBadge:Boolean){
        val row=bar.row
        val title=session.track.title
        val artist=session.track.artist
        val art=session.track.art
        if(art!=null && !replacesArtwork){
            cover(art,session.playing)
            drawColor(0x85000000.toInt())
            fade()
        }else if(hasCutout && !hasBackdrop)drawColor(0x44000000)
        val start=if(row.strip)row.left else W
        if(title!=null&&start>=90){
            val room=start-16f-if(hasBadge&&!row.strip)16f else 0f
            val top=if(row.strip)22f else if(wide)25f else 23f
            txt(title,8f,top,if(wide&&!row.strip)20f else 16.5f,room,shade=true)
            txt(artist?:if(session.playing)tr("正在播放") else tr("已暂停"),8f,top+18f,13f,start-16f,shade=true)
        }else{
            val side=if(row.strip)28f else if(H>=180)48f else 34f
            val center=if(row.strip)H/2 else (row.y-row.radius)/2
            tileIcon((start-side)/2,center-side/2,side)
        }
        bar.draw(this,session)
    }

    // The board holder owns its gesture. Inline folders delegate music controls here.
    private var folderPress:MusicControls.Press?=null
    private var startX=0f
    private var startY=0f
    override fun onTouchEvent(e:MotionEvent):Boolean {
        if (previewOnly) return false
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
        if (!previewOnly) buttons?.describe(info)
    }
    override fun performAccessibilityAction(action:Int,args:Bundle?):Boolean =
        (!previewOnly && buttons?.perform(action)==true) || super.performAccessibilityAction(action,args)

    override fun onDraw(c:Canvas){
        c.drawColor(home.faceColor(key,style,useWallpaper))
        adaptiveLayer?.let {
            c.save()
            c.clipRect(0, 0, width, height)
            it.draw(c)
            c.restore()
        }
        backdrop?.let { image ->
            visible.set(0,0,width,height)
            c.drawBitmap(image,null,visible,imagePaint)
        }
        c.save()
        c.scale(width/W,height/H)
        val badge=if(!previewOnly && (key=="phone"||pkg!=null))LiveFeed.badge(pkg.orEmpty(),key=="phone")else Badge.empty
        val message = preview()
        if (message == null) clearPreview()
        val elapsed = SystemClock.uptimeMillis() - slideStarted
        if (elapsed >= slideDuration || (slideStarted != 0L && !moving())) slideStarted = 0L
        if (message != null && slideStarted != 0L) {
            liveTransition.draw(c,W,H,style.liveStyle,elapsed/slideDuration.toFloat()) { next ->
                if (cycle.showing == next) drawPreview(c,message,badge.count) else drawNormal(c,badge)
            }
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
        val wallpaper = hasCutout || hasBackdrop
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
        if (style.showLabel) c.txt(label, nameX, footer + size * .36f, size, W - inset - nameX - n.length * 9 - 5f, color = labelColor)
        c.txt(n, W - inset, footer + 5f, 16f, 39f, right = true)
    }

    private fun drawNormal(c: Canvas, badge: Badge) {
        if (key == "weather" && home.weather.enabled) {
            val service = home.weather
            val data = service.reading
            if (data != null) {
                val weatherMotion = prefs.getBoolean("weatherMotion",true) && moving() && !service.stale(data)
                weatherFace.draw(c, data, service.stale(data), hasCutout || hasBackdrop, weatherMotion)
                if (weatherMotion && weatherFace.animated) ambientFrame(90)
            } else {
                c.symbol()
                if (!small) c.txt(if (service.refreshing) tr("正在更新") else tr("天气暂不可用"), 8f, H - 8f, 14f)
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
                badge.missed>0->tr("未接来电")
                label==tr(badge.label) -> label
                else -> "$label · ${tr(badge.label)}"
            }
        }
        when{
            replacesArtwork && (key=="photo" || key=="people") -> regular()
            key=="photo" -> {
                val image = photo()
                if (image == null) {
                    clearPhoto()
                    regular()
                } else c.drawPhoto(image)
                if (image != null && !small && style.showLabel) c.fade()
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
                    if(home.charging)caption=tr("电池 · 充电中")
                }
            }
            key=="clock" -> {
                if(small)c.fit(compactTime.format(Date()),W/2,H/2+6f,19f,W-6)
                else{
                    c.fit(time(),W/2,H/2+7f,if(wide)50f else 34f,W-14)
                    if(alarm!=null)caption=tr("闹钟 {0}", alarm)
                }
            }
            small&&key=="calendar" -> c.fit(day.format(Date()),W/2,H/2+11f,34f,W-8)
            bar!=null && session!=null -> {
                c.music(bar,session,count>0)
                if(session.track.artist!=null)
                    caption=label+if(session.playing)tr(" · 播放中") else tr(" · 已暂停")
            }
            key=="people" -> {
                val data = home.deviceData.avatars
                if (data.size == 0 && (small || !style.showLabel)) regular() else {
                    val showLabel = !small && style.showLabel
                    if (people.draw(c, data, SystemClock.uptimeMillis(), style.liveStyle,
                            style.peopleMotion && moving(), showLabel, Color.alpha(home.faceColor(key, style, useWallpaper)),
                            width / (W * resources.displayMetrics.density))) postInvalidateOnAnimation()
                    if (style.peopleShade && showLabel) {
                        paint.alpha = 255
                        paint.shader = peopleShade
                        c.drawRect(0f,H-34f,W,H,paint)
                        paint.shader = null
                    }
                }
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
            song!=null -> {
                if(!replacesArtwork)session.track.art?.let{c.cover(it,session.playing);c.fade()}
                c.symbol()
                caption=(if(session.playing)tr("播放中 · ") else tr("已暂停 · "))+song
            }
            key=="note"&&!prefs.getString("note","").isNullOrBlank() -> {
                val text=prefs.getString("note","").orEmpty().trim()
                text.lines().take(3).forEachIndexed{i,s->c.txt(s,8f,26f+i*23,16f)}
            }
            key=="files" && home.freeSpace!=null && count==0 -> {
                c.fit(home.freeSpace.orEmpty(),W/2,H/2+7f,if(wide)44f else 31f,W-16)
                caption=tr("可用空间")
            }
            key=="settings" && home.ringMode!=null && count==0 -> {
                c.symbol();caption=style.title.ifBlank { tr("设置 · {0}", home.ringMode) }
            }
            else->regular()
        }
        if (style.title.isNotBlank() && !usedCount && song == null) caption = label
        if(!small && style.showLabel)c.txt(caption,8f,H-8f,14f,
            shade=(key=="people" && style.peopleShade)||key=="photo"||song!=null, color=labelColor)
        if(count>0 && !usedCount) {
            paint.color=0xdd111111.toInt()
            c.drawCircle(W-12,12f,11f,paint)
            c.fit(if(count>99)"99+" else count.toString(),W-12,16f,13f,19f)
        }
        if(small && AppInstance.secondary(key))c.txt("Ⅱ",2f,11f,12f,14f,shade=true)
    }
}
