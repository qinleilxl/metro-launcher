package com.metrostart.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.Drawable

/** The persisted version contains overrides only. Never freeze the current global defaults. */
internal data class FaceStyle(
    val title:String="", val scale:Int=100, val dx:Int=0, val dy:Int=0,
    val showLabel:Boolean=true, val darkIcon:Boolean=false, val darkLabel:Boolean=false,
    val fill:Boolean=false, val liveStyle:String="flip", val density:String="normal",
    val peopleMotion:Boolean=true, val peopleShade:Boolean=true,
    val background:String="default", val color:Int=0, val frost:Int=2,
    val previewIcon:Boolean=false, val iconPick:String?=null,
    val showIcon:Boolean=true, val picture:TilePicture?=null
)

internal fun HomeActivity.globalFace(id:String):FaceStyle {
    val regular = id !in builtinMap
    return FaceStyle(
        showLabel=prefs.getBoolean("faceLabels",true),
        liveStyle=prefs.getString("liveStyle","flip")?:"flip",
        background=if(regular)prefs.getString("appTileBackground","accent")?:"accent" else "default"
    )
}

internal fun HomeActivity.faceStyle(id:String):FaceStyle {
    val base=globalFace(id)
    val k="face.$id."
    if(!prefs.contains(k+"version"))return base
    val background=prefs.getString(k+"bg",base.background)?:base.background
    val picture=if(background=="picture")readTilePicture(k) else null
    return FaceStyle(
        prefs.getString(k+"name","").orEmpty(),prefs.getInt(k+"scale",100).coerceIn(35,180),
        prefs.getInt(k+"x",0).coerceIn(-40,40),prefs.getInt(k+"y",0).coerceIn(-40,40),
        prefs.getBoolean(k+"label",base.showLabel),prefs.getBoolean(k+"ink",false),
        prefs.getBoolean(k+"text",false),prefs.getBoolean(k+"fill",false),
        prefs.getString(k+"motion",base.liveStyle)?:base.liveStyle,
        prefs.getString(k+"density","normal")?:"normal",prefs.getBoolean(k+"turn",true),
        prefs.getBoolean(k+"shade",true),background,
        prefs.getInt(k+"color",0),prefs.getInt(k+"frost",2).coerceIn(0,3),
        showIcon=prefs.getBoolean(k+"showIcon",true),picture=picture
    )
}

private fun HomeActivity.readTilePicture(k:String) = prefs.getString(k+"picture",null)
        ?.takeIf(ArtworkKey::tile)?.let { file ->
            TilePicture(file,ImageCrop(
                prefs.getInt(k+"zoom",100).coerceIn(100,300),
                prefs.getInt(k+"cropX",50).coerceIn(0,100),
                prefs.getInt(k+"cropY",50).coerceIn(0,100),
                prefs.getInt(k+"dim",25).coerceIn(0,85),
                prefs.getInt(k+"transparency",0).coerceIn(0,100),
                prefs.getInt(k+"saturation",100).coerceIn(0,200),
                prefs.getInt(k+"blur",0).coerceIn(0,100),
                prefs.getBoolean(k+"mirror",false)
            ))
        }

private fun android.content.SharedPreferences.Editor.storePicture(k:String,picture:TilePicture?){
    val e=this
    if(picture!=null){
        val crop=picture.crop
        e.putString(k+"picture",picture.file).putInt(k+"zoom",crop.zoom)
            .putInt(k+"cropX",crop.x).putInt(k+"cropY",crop.y).putInt(k+"dim",crop.shade)
            .putInt(k+"transparency",crop.transparency).putInt(k+"saturation",crop.saturation)
            .putInt(k+"blur",crop.blur).putBoolean(k+"mirror",crop.mirror)
    }else{
        for(field in listOf("picture","zoom","cropX","cropY","dim","transparency","saturation","blur","mirror"))
            e.remove(k+field)
    }
}

// The switch only replaces the artwork. Keep the previous crop and icon through
// Save and process restarts, without reverting unrelated edits such as the title.
internal data class BeforeLayers(val background:String?,val picture:TilePicture?,val icon:String?,
    val visible:Boolean,val darkIcon:Boolean,val darkLabel:Boolean)

internal fun HomeActivity.beforeLayers(id:String):BeforeLayers? {
    val k="face.$id.beforeLayers."
    if(!prefs.contains(k+"visible"))return null
    return BeforeLayers(prefs.getString(k+"bg",null),readTilePicture(k),prefs.getString(k+"icon",null),
        prefs.getBoolean(k+"visible",true),prefs.getBoolean(k+"ink",false),prefs.getBoolean(k+"text",false))
}

internal fun HomeActivity.saveStyle(id:String, style:FaceStyle, overrides:Set<String>, before:BeforeLayers?) {
    val k="face.$id."
    val e=prefs.edit().putInt(k+"version",1)
    with(style){
        e.putString(k+"name",title.trim()).putInt(k+"scale",scale).putInt(k+"x",dx).putInt(k+"y",dy)
            .putBoolean(k+"ink",darkIcon).putBoolean(k+"text",darkLabel).putBoolean(k+"fill",fill)
            .putString(k+"density",density).putBoolean(k+"turn",peopleMotion).putBoolean(k+"shade",peopleShade)
            .putInt(k+"color",color)
        if(id=="people")e.putInt(k+"frost",frost)
        if("label" in overrides)e.putBoolean(k+"label",showLabel)else e.remove(k+"label")
        if("motion" in overrides)e.putString(k+"motion",liveStyle)else e.remove(k+"motion")
        if("bg" in overrides)e.putString(k+"bg",background)else e.remove(k+"bg")
        e.putBoolean(k+"showIcon",showIcon)
        e.storePicture(k,picture?.takeIf{"bg" in overrides && background=="picture"})
        if(previewIcon)catalog.find(id)?.takeIf{it.pkg.isNotEmpty()}?.let{
            e.putString(IconLibrary.preference(it.statusKey),iconPick)
        }
    }
    val old=k+"beforeLayers."
    if(before!=null){
        e.putString(old+"bg",before.background).putString(old+"icon",before.icon)
            .putBoolean(old+"visible",before.visible).putBoolean(old+"ink",before.darkIcon)
            .putBoolean(old+"text",before.darkLabel)
        e.storePicture(old,before.picture)
    }else if(prefs.contains(old+"visible")){
        for(field in listOf("bg","icon","visible","ink","text"))e.remove(old+field)
        e.storePicture(old,null)
    }
    e.apply()
}

internal fun Catalog.styledIcon(id:String,style:FaceStyle):Drawable? {
    if(!style.previewIcon)return tileIcon(id)
    val app=find(id)?:return tileIcon(id)
    if(style.iconPick==null && id!="store" && id in builtinMap)return defaultSymbol(id)
    return appIcon(app,true,style.iconPick)
}

internal fun Catalog.styledBackground(id:String,style:FaceStyle):Drawable? =
    if(style.background=="adaptive")find(id)?.let(::backgroundLayer) else null

// Invert luminance without flattening original or adaptive app artwork.
internal val darkIconFilter by lazy {
    val inverse=ColorMatrix().apply { setSaturation(0f) }
    inverse.postConcat(ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )))
    ColorMatrixColorFilter(inverse)
}

/** Choose a saturated, readable swatch from the installed app's own artwork. */
internal fun Catalog.dominantColor(app:AppEntry):Int? = runCatching {
    val image=originalIcon(app,true)?:return null
    val b=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
    val old=image.copyBounds()
    try{image.setBounds(0,0,24,24);image.draw(Canvas(b))}finally{image.bounds=old}
    val hsv=FloatArray(3)
    val weights=FloatArray(24)
    val samples=IntArray(24)
    val best=FloatArray(24)
    for(y in 0..23)for(x in 0..23){
        val c=b.getPixel(x,y)
        if(Color.alpha(c)<170)continue
        Color.colorToHSV(c,hsv)
        if(hsv[1]<.24f || hsv[2]<.19f)continue
        val bin=(hsv[0]/15).toInt().coerceIn(0,23)
        val score=hsv[1]*hsv[2]
        weights[bin]+=score
        if(score>best[bin]){best[bin]=score;samples[bin]=c}
    }
    b.recycle()
    val bin=weights.indices.maxByOrNull{weights[it]}?:return null
    if(weights[bin]<1f)return null
    Color.colorToHSV(samples[bin],hsv)
    var c=samples[bin]
    while(Color.luminance(c)>.33 && hsv[2]>.28f){hsv[2]-=.05f;c=Color.HSVToColor(hsv)}
    c or Color.BLACK
}.getOrNull()

internal fun HomeActivity.faceColor(id:String,style:FaceStyle,useWallpaper:Boolean=true):Int {
    // A detached page has no spatial relationship to the desktop wallpaper.
    val overWallpaper = useWallpaper && wallVisible
    val base=when(style.background){
        "transparent"->return when {
            overWallpaper -> Color.TRANSPARENT
            !useWallpaper && style.darkIcon -> Color.LTGRAY
            palette.light -> 0xff616161.toInt()
            else -> Color.BLACK
        }
        "custom"->style.color
        "original"->appTint(id)
        "picture"->return if(overWallpaper && style.picture!=null)Color.TRANSPARENT else accent
        "accent","adaptive"->accent
        else->when(id){"note"->0xff80399f.toInt();"files"->0xffe87508.toInt();"battery"->0xff55a40b.toInt();else->accent}
    }
    // Explicit colors must remain visible even if wallpaper cutouts are 100% transparent.
    return if(!overWallpaper || style.background=="custom" || style.background=="original") base else tileColor(base)
}

internal fun HomeActivity.chooseWidgetsFor(pkg:String) = widgets.choose(pkg)
