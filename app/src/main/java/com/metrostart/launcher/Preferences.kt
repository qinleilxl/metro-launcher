package com.metrostart.launcher

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.*
import android.widget.*
import android.text.InputFilter
import java.io.File

internal fun HomeActivity.pinBuiltins(){
    val ready=builtins.filter{b->board.owner(b.id)==null}
    if(ready.isEmpty()){toast("内置磁贴都已固定");return}
    choose("固定内置磁贴",ready.map{it.title}){pos->
        val e=initialTiles().first{it.id==ready[pos].id}
        pin(e.id,e.size)
    }
}

internal fun HomeActivity.bind(id:String,missing:Boolean=false){
    val apps=catalog.apps.filterNot{it.secondary}
    val title=if(missing)"为“${catalog.label(id)}”选择应用" else "${catalog.label(id)}打开方式"
    val modes=if(id=="people")listOf("系统联系人列表（推荐）","联系人选择页（兼容模式）")else listOf("自动匹配")
    choose(title,modes+apps.map{it.title}){i->
        val binding=apps.getOrNull(i-modes.size)
        val existing=board.tiles.firstOrNull { it.includes(id) }
        if (binding!=null && existing!=null) {
            val occupied=board.owner(binding.id)
            if(occupied!=null && (occupied!=existing || occupied.members.any{
                    it.isNotEmpty() && it!=id && catalog.pinKey(it)==catalog.pinKey(binding.id)
                })){
                toast("该应用已固定，请先移除原磁贴或从分组中移出")
                return@choose
            }
        }
        val edit=prefs.edit()
        if(i<modes.size)edit.remove("bind.$id")
        else edit.putString("bind.$id",apps[i-modes.size].id)
        if(id=="people")edit.putBoolean("people.picker",i==1)
        edit.apply()
        board.refreshFaces()
        if(missing&&i>0)open(id)else toast("已保存")
    }
}

internal fun HomeActivity.listenerStatus()=when{
    !LiveFeed.enabled(this) -> "未授予通知使用权"
    !LiveFeed.connected -> "等待连接通知服务"
    else -> "已开启 · 通知计数与音乐控制"
}
internal fun HomeActivity.authorize(){
    LiveFeed.resume(this)
    val enabled=LiveFeed.enabled(this)
    val status=listenerStatus()
    val hint=if(enabled&&!LiveFeed.connected)"\n已请求重新连接。若一直未连接，请在系统设置里关闭再重新开启 Metro 的通知使用权。\n" else ""
    AlertDialog.Builder(this).setTitle("通知使用权")
        .setMessage("$status\n$hint\n允许后，磁贴可以显示通知计数、未接来电、任务进度和播放控制。数字可能与应用内未读数不同。\n\n2×2 及以上的应用磁贴默认轮播最新通知。可在「磁贴通知预览」单独关闭。正文只临时用于本机显示，不写入文件、不上传。")
        .setPositiveButton(if(enabled)"管理权限" else "前往授权"){_,_->external(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
        .setNegativeButton("关闭",null).show()
}
internal fun HomeActivity.memo(agenda:Boolean){
    val key=if(agenda)"agenda" else "note"
    val field=EditText(this).apply{
        hint=if(agenda)"第一行标题，第二行时间" else "记点什么…"
        setText(prefs.getString(key,""))
        minLines=if(agenda)2 else 4;maxLines=if(agenda)2 else 10
        filters=arrayOf(InputFilter.LengthFilter(if(agenda)60 else 1000))
        gravity=Gravity.TOP;setSelection(text.length)
    }
    val box=column().apply{pad(22,4);addView(field)}
    AlertDialog.Builder(this).setTitle(if(agenda)"日历磁贴 · 手动提醒" else "便笺").setView(box)
        .setPositiveButton("保存"){_,_->prefs.edit().putString(key,field.text.toString().trim()).apply();invalidateFaces()}
        .setNeutralButton("清空"){_,_->prefs.edit().remove(key).apply();invalidateFaces()}
        .setNegativeButton("取消",null).show()
}
internal fun HomeActivity.settings(restoreY:Int?=null){
    val screen=column().apply{setBackgroundColor(palette.background);pad(17,2)}
    val body=column()
    val back=symbol(R.drawable.g_back,"返回").apply{pad(9,9);press{closePage()}}
    screen.addView(row().apply{
        addView(back,dp(45),dp(48));weight(label("桌面设置",33).apply{pad(9,0)})
    },FILL,dp(69))
    val scroll=ScrollView(this).apply{tag="settingsScroll";isVerticalScrollBarEnabled=false;addView(body)}
    screen.addView(scroll,LinearLayout.LayoutParams(FILL,0,1f))
    val headings=mutableListOf<TextView>()
    fun group(s:String){
        val title=label(s,16,accentInk).apply{setPadding(0,dp(18),0,dp(7))}
        headings.add(title);body.addView(title)
    }
    fun action(s:String,icon:Int=0,desc:String="",statusTag:String?=null,help:(()->Unit)?=null,click:()->Unit){
        val item=row().apply{
            if(icon!=0)addView(symbol(icon).apply{setPadding(0,0,dp(13),0)},dp(39),dp(29))
            weight(column().apply{
                addView(label(s,20))
                if(desc.isNotBlank())addView(label(desc,13,palette.muted).apply{tag=statusTag})
            })
            if(help!=null) addView(helpButton(s,help),dp(48),dp(48))
            addView(symbol(R.drawable.g_chev),dp(18),dp(18))
            pad(0,9);minimumHeight=dp(50);press(click)
        }
        body.addView(item)
    }
    action("默认桌面",R.drawable.g_home,homeCaption(),"homeStatus",::homeHelp){defaultHome()}
    action(if(compatibleOS) "手势导航" else "手势兼容模式",R.drawable.g_swipe,gestureStatus(),"gestureStatus",::gestureHelp){
        if (compatibleOS && !useGestures && !NavigationBar(this).pending() && !hasNavGrant)
            defaultHome(navigationOnly = true)
        else gestureSettings()
    }
    action("批量固定应用",R.drawable.g_apps){closePage();pages.go(true,false);pages.apps.setSelecting(true)}
    action("Metro 图标库",R.drawable.g_cells,"自动匹配或为应用单独选择图标"){ iconLibrary() }
    action("新建文件夹",R.drawable.g_files,"将多个应用放进同一块磁贴"){createGroup(false)}
    action("新建聚合磁贴",R.drawable.g_apps,"正面、背面和四个侧面，最多 6 个应用"){createGroup(true)}
    action("编辑开始屏幕",R.drawable.g_edit){home();board.edit()}
    action("固定内置磁贴",R.drawable.g_pin){pinBuiltins()}
    action("添加 Android 小组件",R.drawable.g_widget){widgets.choose()}
    action("指定磁贴打开的应用",R.drawable.g_apps){
        val ids=assignable.toList()
        choose("磁贴与应用",ids.map{"${catalog.label(it)}   ·   ${catalog.destination(it)}"}){bind(ids[it])}
    }
    group("桌面背景")
    val modes=RadioGroup(this).apply{orientation=RadioGroup.HORIZONTAL}
    for(choice in BackgroundMode.entries){
        val option=RadioButton(this).apply{
            id=View.generateViewId()
            tag=choice
            text=choice.title
            textSize=16f
            setTextColor(palette.foreground)
            setSingleLine()
            setAutoSizeTextTypeUniformWithConfiguration(12,16,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        modes.addView(option,RadioGroup.LayoutParams(0,FILL,1f))
        if(choice==backgroundMode)modes.check(option.id)
    }
    modes.setOnCheckedChangeListener{group,id->
        val choice=group.findViewById<RadioButton>(id)?.tag as? BackgroundMode
        if(choice!=null)selectBackground(choice)
    }
    body.addView(modes,FILL,dp(48))
    group("主题色")
    val swatches=mutableListOf<TextView>()
    val opacity=SeekBar(this)
    fun tint(){
        swatches.forEachIndexed{i,t->t.text=if(colors[i]==accent)"✓" else ""}
        val ink=accentInk
        headings.forEach{it.setTextColor(ink)}
        val radioTint=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(ink,palette.muted))
        for(i in 0 until modes.childCount)(modes.getChildAt(i) as RadioButton).buttonTintList=radioTint
        opacity.progressTintList=ColorStateList.valueOf(accent)
        opacity.thumbTintList=ColorStateList.valueOf(accent)
    }
    colors.indices.chunked(6).forEach{line->
        body.addView(row().apply{
            for(i in line){
                val swatch=label("",25,Color.WHITE).apply{
                    contentDescription=colorNames[i];gravity=Gravity.CENTER;setBackgroundColor(colors[i])
                    press{prefs.edit().putInt("accent",colors[i]).apply();updateWall();tint()}
                }
                swatches+=swatch
                addView(swatch,LinearLayout.LayoutParams(0,dp(45),1f).apply{setMargins(dp(2),dp(2),dp(2),dp(2))})
            }
        })
    }
    group("壁纸")
    val hasWall=!prefs.getString("wall","").isNullOrBlank()
    val showWall=Switch(this).apply{
        text="显示壁纸";textSize=17f;setTextColor(palette.foreground)
        switchPadding=dp(8)
        isChecked=wallVisible
    }
    body.addView(row().apply{
        weight(label(if(hasWall)"更换本机图片" else "选择本机图片",18).apply{
            if(hasWall)press{pickPictures(true)}
        },dp(48))
        if(hasWall)addView(showWall,AUTO,dp(48))
        else{
            addView(symbol(R.drawable.g_chev),dp(18),dp(18))
            press{pickPictures(true)}
        }
    })
    val mode=Switch(this).apply{
        text="磁贴透景";textSize=19f;setTextColor(palette.foreground)
        isChecked=prefs.getBoolean("windowTiles",true)
    }
    body.addView(mode,FILL,dp(48))
    val wallHint=label("",14,palette.muted)
    body.addView(wallHint)
    fun updateWallHint(){
        wallHint.text=when{
            !hasWall -> "开启后，壁纸只显示在磁贴内。关闭后，壁纸铺满桌面。"
            !wallVisible -> "壁纸已隐藏，桌面使用纯色背景。"
            mode.isChecked -> "壁纸只显示在磁贴内，间隙使用桌面背景色。"
            else -> "壁纸铺满桌面。关闭「显示壁纸」即可使用纯色背景。"
        }
    }
    updateWallHint()
    showWall.setOnCheckedChangeListener{_,yes->
        prefs.edit().putBoolean("showWall",yes).apply()
        updateWall();updateWallHint()
    }
    val trans=label("",15,palette.muted).apply{pad(0,8)}
    fun transLabel(n:Int){trans.text="磁贴透明度  $n%   ·   显示壁纸时生效"}
    body.addView(trans)
    fun transKey()=if(mode.isChecked)"cutTrans" else "transparency"
    fun updateSlider(){
        opacity.max=100
        opacity.progress=prefs.getInt(transKey(),if(mode.isChecked)100 else 18)
        transLabel(opacity.progress)
    }
    updateSlider()
    mode.setOnCheckedChangeListener{_,yes->
        prefs.edit().putBoolean("windowTiles",yes).apply();updateSlider();updateWall();updateWallHint()
    }
    opacity.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
        override fun onProgressChanged(s:SeekBar,n:Int,user:Boolean){transLabel(n)}
        override fun onStartTrackingTouch(s:SeekBar){}
        override fun onStopTrackingTouch(s:SeekBar){
            prefs.edit().putInt(transKey(),s.progress).apply()
            updateWall()
        }
    })
    body.addView(opacity,FILL,dp(44))
    group("动态磁贴")
    fun motionSwitch(title:String,key:String){
        body.addView(Switch(this).apply{
            text=title;textSize=18f;setTextColor(palette.foreground);isChecked=prefs.getBoolean(key,true)
            setOnCheckedChangeListener{_,yes->prefs.edit().putBoolean(key,yes).apply()}
        },FILL,dp(53))
    }
    motionSwitch("打开应用时翻转磁贴","launchFlip")
    motionSwitch("返回桌面时翻转磁贴","returnFlip")
    motionSwitch("照片与人脉轮播","live")
    action("天气磁贴",R.drawable.g_weather,weather.status(),"weatherStatus"){weatherSettings()}
    action("通知与音乐",R.drawable.g_bell,listenerStatus(),"listenerStatus"){authorize()}
    action("磁贴通知预览",R.drawable.g_sms,previewStatus(),"previewStatus"){previewSettings()}
    action("人脉头像",R.drawable.g_people,"可选授权，只显示通讯录里已有的照片"){deviceData.manageContacts()}
    action("日历日程",R.drawable.g_calendar,"可选授权，显示未来 30 天内最近一项日程"){deviceData.manageCalendar()}
    action("照片轮播",R.drawable.g_photo,"${album.status()} · 可选最近照片或指定相册"){album.options()}
    action("日历自填提醒",R.drawable.g_calendar,"没有可显示的日程时使用，留空则显示当前日期和时间"){memo(true)}
    group("帮助与管理")
    action("使用指南", R.drawable.g_apps) {
        choose("使用指南", listOf("默认桌面", "手势兼容模式", "固定与整理磁贴", "聚合磁贴", "应用分身")) { index ->
            if (index == 0) homeHelp()
            else if (index == 1) gestureHelp()
            else {
                val (title, message) = when (index) {
                    2 -> "固定与整理磁贴" to "左滑打开「所有应用」，长按应用即可固定，点右上角「多选」可批量固定。\n\n长按磁贴进入编辑。拖动右下角调整大小，拖到另一个应用中央并停留可创建文件夹。点空白处退出。"
                    3 -> "聚合磁贴" to "在桌面设置中新建聚合磁贴，最多放入 6 个应用。\n\n按住磁贴直到轻轻下沉，再滑动切换应用。直接滑动可滚动桌面。长按进入编辑，点右上角的 × 移除当前应用。"
                    else -> "应用分身" to "在手机系统中创建分身，再到「所有应用」搜索「分身」。带 Ⅱ 标识的应用可以单独固定。部分系统只在自带桌面显示分身。"
                }
                AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("知道了",null).show()
            }
        }
    }
    action("恢复初始布局",R.drawable.g_reset){
        AlertDialog.Builder(this).setTitle("恢复初始布局？").setMessage("将重新排列内置磁贴，移除额外固定的应用和小组件。保留应用本身、便笺及个性化设置。")
            .setPositiveButton("恢复"){_,_->reset()}.setNegativeButton("取消",null).show()
    }
    body.addView(label("Metro Launcher   "+packageManager.getPackageInfo(packageName,0).versionName,14,palette.muted).apply{pad(0,18)})
    tint();showPage(screen,animate=restoreY==null)
    if(restoreY!=null)scroll.post{scroll.scrollTo(0,restoreY)}
}

internal fun HomeActivity.pickPictures(wall:Boolean){
    val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,!wall)
    runCatching{startActivityForResult(intent,if(wall)720 else 721)}.onFailure{toast("设备不支持选择图片")}
}
internal fun HomeActivity.importPictures(data:Intent,wall:Boolean){
    val clip=data.clipData
    val uris=if(clip==null)listOfNotNull(data.data) else (0 until minOf(clip.itemCount,12)).mapNotNull{clip.getItemAt(it).uri}
    if(uris.isEmpty())return
    io.execute{
        var count=0
        for(uri in uris.take(if(wall)1 else 12)){
            if(uri.scheme!="content")continue
            runCatching{
                val limit=if(wall)1920 else 960
                val bitmap=if(Build.VERSION.SDK_INT>=28){
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){decoder,info,_->
                        val size=info.size;val ratio=limit.toFloat()/maxOf(size.width,size.height)
                        if(ratio<1)decoder.setTargetSize((size.width*ratio).toInt().coerceAtLeast(1),(size.height*ratio).toInt().coerceAtLeast(1))
                        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                }else{
                    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,opts)}
                    opts.inJustDecodeBounds=false
                    while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize.coerceAtLeast(1)>limit)opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
                    contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,opts)}?:error("invalid image")
                }
                val name=if(wall)"localWall" else "local$count"
                val tmp=File(filesDir,"$name.tmp")
                tmp.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.JPEG,89,it))}
                check(tmp.renameTo(File(filesDir,"$name.jpg")))
                pictures.forget(name);count++
            }
        }
        if(!wall&&count>0)for(i in count..11){File(filesDir,"local$i.jpg").delete();pictures.forget("local$i")}
        if(count>0){
            val edit=prefs.edit()
            if(wall)edit.putString("wall","localWall").putBoolean("showWall",true) else edit.putInt("photoCount",count)
            edit.apply()
        }
        runOnUiThread{if(!isDestroyed){
            if(count==0)toast("无法读取图片")else{if(!wall)album.manualChanged();updateWall();home();toast(if(wall)"已设置背景" else "已导入 $count 张照片")}
        }}
    }
}
