package com.metrostart.launcher

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.provider.Settings
import android.view.*
import android.widget.*
import android.text.InputFilter
import java.io.File

internal fun HomeActivity.pinBuiltins(){
    val ready=builtins.filter{b->board.owner(b.id)==null}
    if(ready.isEmpty()){toast(tr("内置磁贴都已固定"));return}
    choose(tr("固定内置磁贴"),ready.map{it.title}){pos->
        val e=initialTiles().first{it.id==ready[pos].id}
        pin(e.id,e.size)
    }
}

internal fun HomeActivity.bind(id:String,missing:Boolean=false){
    val apps=catalog.apps.filterNot{it.secondary}
    val title=if(missing)tr("为“{0}”选择应用", catalog.label(id)) else tr("{0}打开方式", catalog.label(id))
    val modes=if(id=="people")listOf(tr("系统联系人列表（推荐）"),tr("联系人选择页（兼容模式）"))else listOf(tr("自动匹配"))
    choose(title,modes+apps.map{it.title}){i->
        val binding=apps.getOrNull(i-modes.size)
        val existing=board.tiles.firstOrNull { it.includes(id) }
        if (binding!=null && existing!=null) {
            val occupied=board.owner(binding.id)
            if(occupied!=null && (occupied!=existing || occupied.members.any{
                    it.isNotEmpty() && it!=id && catalog.pinKey(it)==catalog.pinKey(binding.id)
                })){
                toast(tr("该应用已固定，请先移除原磁贴或从分组中移出"))
                return@choose
            }
        }
        val edit=prefs.edit()
        if(i<modes.size)edit.remove("bind.$id")
        else edit.putString("bind.$id",apps[i-modes.size].id)
        if(id=="people")edit.putBoolean("people.picker",i==1)
        edit.apply()
        board.refreshFaces()
        if(missing&&i>0)open(id)else toast(tr("已保存"))
    }
}

internal fun HomeActivity.listenerStatus(enabled:Boolean=LiveFeed.enabled(this))=when{
    !enabled -> tr("未授予通知使用权")
    !LiveFeed.connected -> tr("等待连接通知服务")
    else -> tr("已开启 · 通知计数与音乐控制")
}
internal fun HomeActivity.updateNotificationPrompt(dialog:AlertDialog){
    val enabled=LiveFeed.enabled(this)
    val status=listenerStatus(enabled)
    val hint=if(enabled&&!LiveFeed.connected)tr("\n已请求重新连接。若一直未连接，请在系统设置里关闭再重新开启 Metro 的通知使用权。\n") else ""
    dialog.setMessage(tr("{0}\n{1}\n允许后，磁贴可以显示通知计数、未接来电、任务进度和播放控制。数字可能与应用内未读数不同。\n\n2×2 及以上的应用磁贴默认轮播最新通知。可在「磁贴通知预览」单独关闭。正文只临时用于本机显示，不写入文件、不上传。", status, hint))
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).text=if(enabled)tr("管理权限") else tr("前往授权")
}
internal fun HomeActivity.authorize(){
    LiveFeed.retryNow()
    val dialog=AlertDialog.Builder(this).setTitle(tr("通知使用权")).setMessage("")
        .setPositiveButton(tr("管理权限")){_,_->external(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
        .setNegativeButton(tr("完成"),null).create()
    notificationPrompt=dialog
    dialog.setOnDismissListener { if(notificationPrompt===dialog)notificationPrompt=null }
    dialog.show()
    updateNotificationPrompt(dialog)
}
internal fun HomeActivity.memo(agenda:Boolean){
    val key=if(agenda)"agenda" else "note"
    val field=EditText(this).apply{
        hint=if(agenda)tr("第一行标题，第二行时间") else tr("记点什么…")
        setText(prefs.getString(key,""))
        minLines=if(agenda)2 else 4;maxLines=if(agenda)2 else 10
        filters=arrayOf(InputFilter.LengthFilter(if(agenda)60 else 1000))
        gravity=Gravity.TOP;setSelection(text.length)
    }
    val box=column().apply{pad(22,4);addView(field)}
    AlertDialog.Builder(this).setTitle(if(agenda)tr("日历磁贴 · 手动提醒") else tr("便笺")).setView(box)
        .setPositiveButton(tr("保存")){_,_->prefs.edit().putString(key,field.text.toString().trim()).apply();invalidateFaces()}
        .setNeutralButton(tr("清空")){_,_->prefs.edit().remove(key).apply();invalidateFaces()}
        .setNegativeButton(tr("取消"),null).show()
}
internal fun HomeActivity.appearanceSettings(restoreY:Int?=null){
    val screen=column().apply{setBackgroundColor(palette.background);pad(17,2)}
    screen.tag="appearance"
    val body=column()
    val back=symbol(R.drawable.g_back,tr("返回")).apply{pad(9,9);press{closePage()}}
    screen.addView(row().apply{
        addView(back,dp(45),dp(48));weight(label(tr("颜色与壁纸"),31).apply{pad(9,0);fitLine(16,31)},dp(60))
    },FILL,dp(69))
    val scroll=ScrollView(this).apply{tag="settingsScroll";isVerticalScrollBarEnabled=false;addView(body)}
    screen.addView(scroll,LinearLayout.LayoutParams(FILL,0,1f))
    val headings=mutableListOf<TextView>()
    fun group(s:String){
        val title=label(s,16,accentInk).apply{setPadding(0,dp(18),0,dp(7))}
        headings.add(title);body.addView(title)
    }
    group(tr("桌面背景"))
    // Give translated labels their natural width. Stack the options on narrow
    // screens or at larger font sizes instead of clipping the longest label.
    val modes=object:RadioGroup(this){
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
            val needed=(0 until childCount).sumOf { index ->
                val option=getChildAt(index)
                option.measure(0,0)
                option.measuredWidth
            }
            val inline=needed<=MeasureSpec.getSize(widthMeasureSpec)
            orientation=if(inline) HORIZONTAL else VERTICAL
            for(i in 0 until childCount){
                val params=getChildAt(i).layoutParams as RadioGroup.LayoutParams
                params.width=if(inline) AUTO else FILL
                params.weight=if(inline) 1f else 0f
            }
            super.onMeasure(widthMeasureSpec,heightMeasureSpec)
        }
    }
    for(choice in BackgroundMode.entries){
        val option=RadioButton(this).apply{
            id=View.generateViewId()
            tag=choice
            text=choice.title
            textSize=16f
            setTextColor(palette.foreground)
            minimumHeight=dp(48)
        }
        modes.addView(option,RadioGroup.LayoutParams(AUTO,AUTO))
        if(choice==backgroundMode)modes.check(option.id)
    }
    modes.setOnCheckedChangeListener{group,id->
        val choice=group.findViewById<RadioButton>(id)?.tag as? BackgroundMode
        if(choice!=null)selectBackground(choice)
    }
    body.addView(modes,FILL,AUTO)
    body.addView(Switch(this).apply{
        text=tr("隐藏状态栏");textSize=19f;setTextColor(palette.foreground)
        isChecked=statusBarHidden
        setOnCheckedChangeListener{_,hidden->statusBarHidden=hidden}
    },FILL,dp(48))
    body.addView(label(tr("仅在 Metro 桌面内生效。从屏幕顶端下滑可临时查看状态栏。"),14,palette.muted))
    lateinit var swatches:AccentGrid
    val opacity=SeekBar(this)
    fun tint(){
        swatches.select(accent)
        val ink=accentInk
        headings.forEach{it.setTextColor(ink)}
        val radioTint=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(ink,palette.muted))
        for(i in 0 until modes.childCount)(modes.getChildAt(i) as RadioButton).buttonTintList=radioTint
        opacity.progressTintList=ColorStateList.valueOf(ink)
        opacity.thumbTintList=ColorStateList.valueOf(ink)
    }
    swatches=AccentGrid(this,tr("主题色")){color->
        prefs.edit().putInt("accent",color).apply()
        rememberColor(color)
        updateWall()
        tint()
    }
    body.addView(swatches,FILL,AUTO)
    group(tr("壁纸"))
    val hasWall=!prefs.getString("wall","").isNullOrBlank()
    val showWall=Switch(this).apply{
        text=tr("显示壁纸");textSize=17f;setTextColor(palette.foreground)
        switchPadding=dp(8)
        isChecked=wallVisible
    }
    body.addView(row().apply{
        weight(label(if(hasWall)tr("更换本机图片") else tr("选择本机图片"),18).apply{
            if(hasWall)press{pickPictures(true)}
        },dp(48))
        if(hasWall)addView(showWall,AUTO,dp(48))
        else{
            addView(symbol(R.drawable.g_chev),dp(18),dp(18))
            press{pickPictures(true)}
        }
    })
    if(hasWall)body.addView(row().apply{
        weight(label(tr("调整壁纸位置"),18,accentInk).apply{fitLine(12,18)},dp(48))
        addView(symbol(R.drawable.g_chev),dp(18),dp(18))
        press{editWallpaper()}
    })
    val mode=Switch(this).apply{
        text=tr("磁贴透景");textSize=19f;setTextColor(palette.foreground)
        isChecked=prefs.getBoolean("windowTiles",true)
    }
    body.addView(mode,FILL,dp(48))
    val wallHint=label("",14,palette.muted)
    body.addView(wallHint)
    fun updateWallHint(){
        wallHint.text=when{
            !hasWall -> tr("开启后，壁纸只显示在磁贴内。关闭后，壁纸铺满桌面。")
            !wallVisible -> tr("壁纸已隐藏，桌面使用纯色背景。")
            mode.isChecked -> tr("壁纸只显示在磁贴内，间隙使用桌面背景色。")
            else -> tr("壁纸铺满桌面。关闭「显示壁纸」即可使用纯色背景。")
        }
    }
    updateWallHint()
    showWall.setOnCheckedChangeListener{_,yes->
        prefs.edit().putBoolean("showWall",yes).apply()
        updateWall();updateWallHint()
    }
    val trans=label("",15,palette.muted).apply{pad(0,8)}
    fun transLabel(n:Int){trans.text=tr("磁贴透明度  {0}%   ·   显示壁纸时生效", n)}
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
    tint();showPage(screen,animate=restoreY==null)
    if(restoreY!=null)scroll.post{scroll.scrollTo(0,restoreY)}
}

internal fun HomeActivity.instructions() {
        choose(tr("使用指南"), listOf(tr("默认桌面"), tr("手势兼容模式"), tr("固定与整理磁贴"), tr("自动布局"), tr("调整壁纸位置"), tr("聚合磁贴"), tr("应用分身"))) { index ->
            if (index == 0) homeHelp()
            else if (index == 1) gestureHelp()
            else {
                val (title, message) = when (index) {
                    2 -> {
                        val intro=if(boardFormat.tablet)
                            tr("竖屏上下滚动，横屏左右滚动。横屏点右下角「所有应用」，或滚到最右端再左滑。固定的内容共用，位置和大小分开保存。")
                        else tr("左滑打开应用列表，长按应用即可固定或多选。")
                        tr("固定与整理磁贴") to tr("{0}\n\n长按磁贴进入编辑。按住其他磁贴片刻即可选中，直接滑动可滚动桌面。拖动右下角调整大小，拖到另一个应用中央并停留可创建文件夹。点空白处退出。", intro)
                    }
                    3 -> tr("自动布局") to tr("长按桌面磁贴，点「自动布局」预览全部已固定的磁贴。点「换一换」试试其他排列，也可以点模板名自己选。返回不会保存。\n\n点「应用布局」后，可在桌面底部点「撤销」。提示消失后，长按磁贴也能撤销。")
                    4 -> tr("调整壁纸位置") to tr("在「颜色与壁纸」选图，或点「调整壁纸位置」。单指拖动，用双指或滑杆缩放。关闭「预览磁贴」可单独查看壁纸。\n\n「重置取景」会将图片居中，缩放恢复到 100%。点「保存」生效，返回或取消会保留原设置。")
                    5 -> tr("聚合磁贴") to tr("在桌面设置中新建聚合磁贴，最多放入 6 个应用。\n\n长按聚合磁贴，点「设置 → 设置应用与位置」。长按图标拖到另一面可互换，拖到空位可移动。点图标更换应用，右上角 × 移除，右下角齿轮单独设置。点「撤销」还原上一步，点「完成」保存布局。\n\n按住磁贴直到轻轻下沉，再滑动切换应用。手指不用抬起，可以先横滑再竖滑，也可以先竖滑再横滑。直接滑动可滚动桌面。")
                    else -> tr("应用分身") to tr("在手机系统中创建分身，再到「所有应用」搜索「分身」。带 Ⅱ 标识的应用可以单独固定。部分系统只在自带桌面显示分身。")
                }
                AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(tr("知道了"),null).show()
            }
        }
    }

internal fun HomeActivity.resetPrompt() {
        val scope=if(boardFormat.tablet || prefs.contains(BoardLayout.WIDE.key) ||
            prefs.contains(BoardLayout.LANDSCAPE.key))tr("横屏和竖屏都会恢复初始布局。") else ""
        AlertDialog.Builder(this).setTitle(tr("恢复初始布局？")).setMessage(tr("{0}将重新排列内置磁贴，移除额外固定的应用和小组件。保留应用本身、便笺及个性化设置。", scope))
            .setPositiveButton(tr("恢复")){_,_->reset()}.setNegativeButton(tr("取消"),null).show()
    }
internal fun HomeActivity.pickPictures(wall:Boolean){
    val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,!wall)
    runCatching{startActivityForResult(intent,if(wall)720 else 721)}.onFailure{toast(tr("设备不支持选择图片"))}
}
internal fun HomeActivity.importPictures(data:Intent,wall:Boolean){
    val clip=data.clipData
    val uris=if(clip==null)listOfNotNull(data.data) else (0 until minOf(clip.itemCount,12)).mapNotNull{clip.getItemAt(it).uri}
    if(uris.isEmpty())return
    if(wall)return editWallpaper(uris.first())
    io.execute{
        var count=0
        for(uri in uris.take(12)){
            if(uri.scheme!="content")continue
            runCatching{
                val bitmap=decodePicture(uri,960,panorama=true)
                val name="local$count"
                val tmp=File(filesDir,"$name.tmp")
                tmp.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.JPEG,89,it))}
                check(tmp.renameTo(File(filesDir,"$name.jpg")))
                pictures.forget(name);count++
            }
        }
        if(count>0)for(i in count..11){File(filesDir,"local$i.jpg").delete();pictures.forget("local$i")}
        if(count>0){
            prefs.edit().putInt("photoCount",count).apply()
        }
        runOnUiThread{if(!isDestroyed){
            if(count==0)toast(tr("无法读取图片"))else{album.manualChanged();updateWall();home();toast(tr("已导入 {0} 张照片", count))}
        }}
    }
}
