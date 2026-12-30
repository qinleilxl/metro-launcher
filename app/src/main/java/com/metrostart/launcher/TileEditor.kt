package com.metrostart.launcher

import android.app.AlertDialog
import android.graphics.Canvas
import android.net.Uri
import android.text.InputFilter
import android.text.TextUtils
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

private val backgrounds by Localized { linkedMapOf("accent" to tr("主题色"),"original" to tr("应用原色"),
    "adaptive" to tr("分层图标背景"),"transparent" to tr("透明")) }
private val densities by Localized { linkedMapOf("normal" to tr("标准"),"dense" to tr("密集"),"circles" to tr("圆形"),"sparse" to tr("稀疏")) }

private class Pivot(val a:HomeActivity, names:List<String>, change:(Int)->Unit):LinearLayout(a){
    init {
        names.forEachIndexed{i,title->
            weight(a.label(title,22).apply{
                gravity=Gravity.CENTER
                pad(3,0)
                fitLine(12,22)
                press{select(i);change(i)}
            },a.dp(49))
        }
        select(0)
    }
    fun select(index:Int){
        for(i in 0 until childCount)(getChildAt(i) as TextView).apply{
            isSelected=i==index
            setTextColor(if(isSelected)a.accentInk else a.palette.muted)
            setTypeface(null,if(isSelected)android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }
}
private fun HomeActivity.checkRow(parent:LinearLayout,title:String,value:Boolean,change:(Boolean)->Unit){
    parent.addView(Switch(this).apply{
        text=title;isChecked=value;switchPadding=dp(12);setTextColor(palette.foreground)
        textSize=17f;minimumHeight=dp(51)
        setOnCheckedChangeListener{_,on->change(on)}
    },FILL,AUTO)
}

internal fun HomeActivity.customizeApp(id:String){
    val owner=board.owner(id)
    val key=if(id in builtinMap || owner==null)id else
        board.rules.faceIds(listOf(owner))[catalog.pinKey(id)] ?: id
    val tile=when{
        owner?.stack==true->Tile(key,owner.size)
        owner?.id==key->owner
        else->initialTiles().firstOrNull{it.id==key}?:Tile(key)
    }
    showPage(TileEditor(this,tile,id))
}
internal fun HomeActivity.tileEditor(tile:Tile)=showPage(TileEditor(this,tile))

internal fun HomeActivity.tileCenter(initial:Int=0):MetroPanel{
    val p=MetroPanel(this,tr("磁贴"))
    var index=initial
    val order=listOf("people","photo","calendar","weather","music","clock","battery","note")
    fun rowFor(tile:Tile):View{
        val name=if(tile.simple)faceStyle(tile.id).title.ifBlank{catalog.label(tile.id)} else tile.groupLabel
        val cover=AppIconView(this,dp(38)).apply{
            if(tile.simple)bindFace(tile.id)
            else bind(getDrawable(if(tile.stack || tile.workspace != null)R.drawable.g_cells else R.drawable.g_files))
        }
        val owner=board.owner(tile.id)
        val status=when{
            owner==null->tr("未固定")
            owner.id==tile.id->"${owner.cols} × ${owner.rows}"
            owner.folder->tr("在文件夹中")
            owner.stack->tr("在聚合磁贴中")
            else->tr("已固定对应应用")
        }
        return row().apply{
            addView(cover,dp(38),dp(38))
            weight(label(name,19).apply{pad(13,0);isSingleLine=true;ellipsize=TextUtils.TruncateAt.END})
            addView(label(status,14,palette.muted).apply{maxWidth=dp(116)})
            addView(symbol(R.drawable.g_chev).apply{setColorFilter(palette.muted)},dp(22),dp(16))
            minimumHeight=dp(58)
            press{if(tile.simple)customizeApp(tile.id)else configureTile(tile)}
        }
    }
    fun rows(tiles:List<Tile>){
        tiles.chunked(2).forEach{pair->
            val second=pair.getOrNull(1)?.let{rowFor(it)}
            p.body.addView(SettingsPair(this,rowFor(pair.first()),second,tiles=true),FILL,AUTO)
        }
    }
    fun render(){
        p.body.removeAllViews()
        when(index){
            0->{
                p.heading(tr("常用动态磁贴"))
                val list=initialTiles().associateBy{it.id}
                rows(order.map{list.getValue(it)})
                p.heading(tr("其他内置磁贴"))
                rows(list.values.filter{it.id !in order})
            }
            1->{
                val tiles=board.tiles.filter{it.id !in builtinMap&&!it.id.startsWith("widget:")}
                p.entry(tr("从应用列表选择"),tr("长按应用即可定制或固定"),R.drawable.g_apps){
                    dismissPages();pages.go(true,false)
                }
                if(tiles.isNotEmpty())p.heading(tr("已固定"))
                rows(buildList{
                    for(t in tiles){
                        add(t)
                        if(t.folder||t.stack)t.members.filter{it.isNotBlank()&&it !in builtinMap}.forEach{add(Tile(it))}
                    }
                })
            }
            else->{
                val appearance=p.heading(tr("默认外观"))
                p.entry(tr("应用磁贴背景"),backgrounds[prefs.getString("appTileBackground","accent")]?:tr("主题色")){
                    choose(tr("应用磁贴背景"),backgrounds.values.toList()){i->
                        prefs.edit().putString("appTileBackground",backgrounds.keys.elementAt(i)).apply()
                        refreshCatalogFaces();refreshVisiblePage()
                    }
                }
                if(prefs.getString("appTileBackground","accent")=="adaptive")
                    p.info(tr("未提供独立背景层的应用将使用主题色。"))
                checkRow(p.body,tr("显示磁贴名称"),prefs.getBoolean("faceLabels",true)){
                    prefs.edit().putBoolean("faceLabels",it).apply();refreshCatalogFaces()
                }
                p.entry(tr("动态磁贴动画"),liveStyles[prefs.getString("liveStyle","flip")]?:tr("翻转")){globalLiveStyle()}
                p.entry(tr("颜色与壁纸"),tr("深浅模式、主题色和全局透明度")){openSetting(SettingsSection.APPEARANCE)}
                p.info(tr("单独设置过的项目保持不变。Android 小组件跟随全局主题色和壁纸。"))
                val content=p.heading(tr("内容"))
                p.entry(tr("磁贴通知预览"),previewStatus(),mark="previewStatus"){openSetting(SettingsSection.PREVIEWS, nested = true)}
                p.entry(tr("指定磁贴打开的应用")){manageAppLinks()}
                p.entry(tr("固定内置磁贴")){pinBuiltins()}
                p.columnsFrom(appearance,content)
            }
        }
    }
    p.addView(Pivot(this,listOf(tr("内置"),tr("应用"),tr("全局"))){index=it;p.tag=SettingsSection.tiles(index);render();p.scroll.scrollTo(0,0)}.apply{select(initial)},1)
    p.refresh={val y=p.scroll.scrollY;render();p.scroll.post{p.scroll.scrollTo(0,y)}}
    return p
}

internal class TileEditor(
    private val a:HomeActivity,
    private val tile:Tile,
    private val requestedId:String=tile.id,
    private val stackMember:Boolean=false,
    private val useWallpaper:Boolean=true
):LinearLayout(a){
    private val key=tile.id
    private val source=a.catalog.find(key)
    private val app=source?.takeIf{it.pkg.isNotBlank()}
    private val original=a.faceStyle(key)
    private var draft=original
    private val inherited=a.globalFace(key)
    private val originalIcon=app?.let(a.catalog::iconChoice)
    private val selectedIcon get()=if(draft.previewIcon)draft.iconPick else originalIcon
    private val paired get()=IconLibrary.paired(selectedIcon,draft.background,draft.showIcon)
    private var beforeLayers=if(paired)a.beforeLayers(key) else null
    private val initialOverrides=setOf("label","bg","motion").filter{a.prefs.contains("face.$key.$it")}.toSet()
    private val overrides=initialOverrides.toMutableSet()
    private val favoritesStart=a.prefs.getBoolean("peopleFavorites",false)
    private var favorites=favoritesStart
    private val notifyStart=app?.pkg !in a.hiddenPreviews
    private var notify=notifyStart
    private val initialTab=if(key in setOf("people","calendar","weather","music","photo","note"))1 else 0
    private var tab=initialTab
    private val sample=FrameLayout(a)
    private val panel=MetroPanel(a,"")
    private val body=panel.body
    private val scroll=panel.scroll
    private val name=if(key=="store")app?.title?:a.catalog.label(key) else a.catalog.label(key)
    private val dirty get()=draft!=original||overrides!=initialOverrides||favorites!=favoritesStart||notify!=notifyStart
    private var isBig=false
    private var contentRefresh:(()->Unit)?=null

    init {
        orientation=VERTICAL;setBackgroundColor(a.palette.background)
        val inset=maxOf(a.dp(17),(a.resources.displayMetrics.widthPixels-a.dp(640))/2)
        setPadding(inset,0,inset,0)
        addView(a.row().apply{
            addView(a.symbol(R.drawable.g_back,tr("取消")).apply{pad(8,8);press{back()}},a.dp(45),a.dp(50))
            weight(a.label(name,27).apply{pad(8,0);isSingleLine=true;ellipsize=TextUtils.TruncateAt.END})
            addView(a.label(tr("保存"),17,a.accentText).apply{gravity=Gravity.CENTER;setBackgroundColor(a.accent);press{save()}},a.dp(70),a.dp(43))
        },FILL,a.dp(63))
        val maxH=minOf(164,(a.resources.configuration.screenHeightDp*.23f).roundToInt())
        addView(sample,FILL,a.dp(maxH))
        val tabs=if(stackMember && key !in assignable)listOf(tr("外观"),tr("内容")) else listOf(tr("外观"),tr("内容"),tr("操作"))
        val pivots=Pivot(a,tabs){tab=it;render();scroll.scrollTo(0,0);a.hideKeyboard()}
        pivots.select(tab)
        addView(pivots)
        panel.removeView(scroll)
        addView(scroll,LayoutParams(FILL,0,1f))
        sample.addOnLayoutChangeListener{_,l,t,r,b,ol,ot,or,ob->if(r-l!=or-ol||b-t!=ob-ot)preview()}
        sample.press{isBig=!isBig;preview()}
        render()
    }

    private var previewScheduled=false
    private fun preview(){
        if(sample.width<1 || sample.height<1 || previewScheduled)return
        previewScheduled=true
        sample.postOnAnimation{
            previewScheduled=false
            if(!isAttachedToWindow)return@postOnAnimation
            sample.removeAllViews()
            val t=if(isBig)Tile(key,if(tile.size=="w")"m" else "w")else tile
            val w=63*t.cols-7
            val h=63*t.rows-7
            val scale=minOf((sample.height-a.dp(10))/h.toFloat(),(sample.width-a.dp(12))/w.toFloat(), a.resources.displayMetrics.density*1.15f)
            val area=FrameLayout(a)
            if(useWallpaper && a.wallVisible){
                area.addView(object:View(a){
                    override fun onDraw(canvas:Canvas){
                        a.board.drawWallpaperPreview(canvas,t,width,height)
                    }
                },FILL,FILL)
            }
            area.addView(TileFace(a,t,draft,previewOnly=true,useWallpaper=useWallpaper),FILL,FILL)
            sample.addView(area,FrameLayout.LayoutParams((w*scale).roundToInt().coerceAtLeast(1),(h*scale).roundToInt().coerceAtLeast(1),Gravity.CENTER))
            sample.contentDescription=tr("预览 {0} × {1}，点击切换尺寸", t.cols, t.rows)
        }
    }
    private fun previewFace() = (sample.getChildAt(0) as? FrameLayout)?.let{it.getChildAt(it.childCount-1) as? TileFace}
    fun pulsePeople(){ if (key=="people") previewFace()?.pulse() }
    fun updateData(){
        previewFace()?.invalidate()
        contentRefresh?.invoke()
    }
    fun returned(){preview();updateData()}
    fun back(){
        if(!dirty){a.closePage();return}
        AlertDialog.Builder(a).setTitle(tr("保存对「{0}」的更改？", name))
            .setPositiveButton(tr("保存")){_,_->save()}.setNegativeButton(tr("放弃更改")){_,_->a.closePage()}
            .setNeutralButton(tr("继续编辑"),null).show()
    }
    private fun save(){
        a.saveStyle(key,draft,overrides,beforeLayers?.takeIf{paired})
        if(key=="photo" && (draft.picture!=original.picture || draft.background!=original.background))a.album.sync()
        if(draft.background=="custom" && draft.color!=original.color)a.rememberColor(draft.color)
        if(requestedId!=key && requestedId !in builtinMap && draft.title!=original.title){
            a.prefs.edit().putString("face.$requestedId.name",draft.title.trim())
                .putInt("face.$requestedId.version",1).apply()
        }
        if(key=="people"&&favorites!=favoritesStart){
            a.prefs.edit().putBoolean("peopleFavorites",favorites).apply()
            a.deviceData.reloadAvatars()
        }
        if(app!=null && !app.secondary && notify!=(app.pkg !in a.hiddenPreviews))a.togglePreview(app,false)
        a.refreshCatalogFaces();a.closePage()
    }
    private fun change(next:FaceStyle,field:String?=null){
        draft=next
        if(field!=null)overrides.add(field)
        preview()
    }
    private fun rerender(){
        val y=scroll.scrollY;render();scroll.post{scroll.scrollTo(0,y)}
    }
    private fun slider(label:String,start:Int,lower:Int,upper:Int,apply:(Int)->Unit){
        val value=a.label("$start%",15,a.accentInk)
        val seek=SeekBar(a).apply{
            max=upper-lower;progress=start-lower;contentDescription=label
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(s:SeekBar,n:Int,fromUser:Boolean){
                    if(fromUser){value.text="${n+lower}%";apply(n+lower)}
                }
                override fun onStartTrackingTouch(s:SeekBar){}
                override fun onStopTrackingTouch(s:SeekBar){}
            })
        }
        body.addView(a.row().apply{
            addView(a.label(label,16),a.dp(80),AUTO)
            weight(seek,a.dp(48));value.gravity=Gravity.END or Gravity.CENTER_VERTICAL
            addView(value,a.dp(50),a.dp(47))
        })
    }
    private fun rename(){
        val field=a.searchField(name).apply{
            filters=arrayOf(InputFilter.LengthFilter(42))
            setText(draft.title);setSelection(text.length)
        }
        val box=a.column().apply{pad(18,6);addView(field)}
        AlertDialog.Builder(a).setTitle(tr("磁贴名称")).setView(box)
            .setPositiveButton(tr("确定")){_,_->change(draft.copy(title=field.text.toString().trim()));rerender()}
            .setNegativeButton(tr("取消"),null).setNeutralButton(tr("恢复默认")){_,_->change(draft.copy(title=""));rerender()}.show()
    }
    fun importBackground(uri:Uri){
        a.editArtwork(this,uri,tile){usePicture(it)}
    }
    private fun usePicture(picture:TilePicture){
        isBig=false
        change(draft.copy(background="picture",picture=picture),"bg")
        rerender()
    }
    private fun toggleLayers(on:Boolean, source:AppEntry?){
        if(on){
            if(source==null || a.catalog.foreground(source)==null){
                a.toast(tr("没有可用的前景层，可在「磁贴背景」单独选择背景层"))
            }else{
                beforeLayers=BeforeLayers(draft.background.takeIf{"bg" in overrides},draft.picture,
                    selectedIcon,draft.showIcon,draft.darkIcon,draft.darkLabel)
                change(draft.copy(background="adaptive",picture=null,showIcon=true,darkIcon=false,
                    darkLabel=a.catalog.lightBackground(source),previewIcon=true,iconPick=IconLibrary.FOREGROUND),"bg")
            }
        }else{
            // Old one-tap combinations have no saved predecessor. Return them to the defaults.
            val old=beforeLayers
            if(old?.background==null)overrides.remove("bg") else overrides.add("bg")
            val icon=old?.icon
            change(draft.copy(background=old?.background?:inherited.background,picture=old?.picture,
                showIcon=old?.visible?:true,darkIcon=old?.darkIcon?:false,darkLabel=old?.darkLabel?:false,
                previewIcon=icon!=originalIcon,iconPick=icon.takeIf{it!=originalIcon}))
            beforeLayers=null
        }
        rerender()
    }
    private fun appearance(){
        val bg=linkedMapOf("default" to tr("跟随全局"),"accent" to tr("主题色"))
        val layerSource=a.catalog.find(key)?.takeIf{a.catalog.backgroundLayer(it)!=null}
        if(app!=null)bg["original"]=tr("应用原色")
        if(app!=null || draft.background=="adaptive")bg["adaptive"]=tr("分层图标背景")
        bg["transparent"]=tr("透明");bg["custom"]=tr("自选颜色");bg["picture"]=tr("自定义图片")
        val choice=if(draft.background=="custom")tr("自选颜色  ")+AccentColors.hex(draft.color)
            else bg[draft.background].orEmpty()
        panel.entry(tr("磁贴背景"),if("bg" in overrides)choice else tr("跟随全局")){
            a.choose(tr("磁贴背景"),bg.values.toList()){i->
                val id=bg.keys.elementAt(i)
                if(id=="picture")a.pickArtwork(PICK_BACKGROUND)
                else if(id=="adaptive" && layerSource==null)a.toast(tr("这个应用没有可单独使用的背景层"))
                else if(id=="custom"){
                    a.chooseTileColor(if(draft.background=="custom")draft.color else a.accent){color->
                        change(draft.copy(background=id,color=color,picture=null),"bg");rerender()
                    }
                }else{
                    if(id=="default"){overrides.remove("bg");change(draft.copy(background=inherited.background,picture=null))}
                    else change(draft.copy(background=id,picture=null,
                        darkLabel=if(id=="adaptive" && layerSource!=null)a.catalog.lightBackground(layerSource) else draft.darkLabel),"bg")
                    rerender()
                }
            }
        }
        if(layerSource!=null || paired) {
            a.checkRow(body,tr("使用图标前景和背景"),paired){toggleLayers(it,layerSource)}
            if(layerSource!=null)panel.info(tr("分层显示，去掉原图标外框"))
        }
        if(layerSource==null && draft.background=="adaptive")panel.info(tr("应用未提供独立背景层，已使用主题色。"))
        draft.picture?.let { image ->
            panel.entry(tr("调整图片"),tr("裁剪、透明度、遮罩、饱和度和模糊"),R.drawable.g_edit){
                a.editArtwork(this,null,tile,image){usePicture(it)}
            }
            panel.entry(tr("更换图片"),icon=R.drawable.g_photo){a.pickArtwork(PICK_BACKGROUND)}
        }
        if((key=="photo"||key=="people") && (draft.picture!=null || (draft.background=="adaptive" && layerSource!=null)))
            panel.info(tr("使用自定义背景时暂停显示照片和头像。切换其他背景可恢复。"))
        panel.entry(tr("名称"),draft.title.ifBlank{name}){rename()}
        a.checkRow(body,tr("显示磁贴名称"),draft.showLabel){change(draft.copy(showLabel=it),"label");rerender()}
        if(draft.showLabel)a.checkRow(body,tr("使用黑色标签"),draft.darkLabel){change(draft.copy(darkLabel=it))}
        if(key !in setOf("calendar","clock","battery") || app!=null){
            panel.heading(tr("图标"))
            if(app!=null){
                val selected=selectedIcon
                val title=when{
                    paired->tr("分层图标")
                    ArtworkKey.icon(selected)->tr("自定义图片")
                    PackIcon.read(selected)!=null->tr("图标包")
                    selected==IconLibrary.FOREGROUND->tr("分层图标 · 仅前景")
                    selected==IconLibrary.ORIGINAL->tr("原图标")
                    else->IconLibrary.find(selected)?.name?:tr("自动 · Metro 图标库、分层或图片")
                }
                panel.entry(tr("更换图标"),title){
                    a.showPage(IconGallery(a,app,selected){choice->
                        change(draft.copy(previewIcon=true,iconPick=choice))
                        rerender()
                    })
                }
            }
            a.checkRow(body,tr("显示磁贴图标"),draft.showIcon){change(draft.copy(showIcon=it));rerender()}
            if(draft.showIcon){
                a.checkRow(body,tr("使用黑色图标"),draft.darkIcon){change(draft.copy(darkIcon=it))}
                a.checkRow(body,tr("图标铺满"),draft.fill){change(draft.copy(fill=it));rerender()}
                if(!draft.fill)slider(tr("图标大小"),draft.scale,35,180){change(draft.copy(scale=it))}
                slider(tr("水平偏移"),draft.dx,-40,40){change(draft.copy(dx=it))}
                slider(tr("垂直偏移"),draft.dy,-40,40){change(draft.copy(dy=it))}
            }
        }
        panel.entry(tr("恢复跟随全局"),tr("清除这块磁贴的外观、名称和动效覆盖"),R.drawable.g_reset){
            overrides.clear()
            change(inherited.copy(previewIcon=app!=null));rerender()
        }
    }
    private fun content(){
        if(key=="people"){
            val state=panel.entry(tr("人脉头像"),"…",R.drawable.g_people){a.deviceData.manageContacts()}
            contentRefresh={state.text=a.deviceData.peopleStatus()}
            contentRefresh?.invoke()
            a.checkRow(body,tr("用名字首字补齐空位"),a.deviceData.useInitials){a.deviceData.setInitials(it)}
            panel.entry(tr("头像布局"),densities[draft.density].orEmpty()){
                a.choose(tr("头像布局"),densities.values.toList()){i->change(draft.copy(density=densities.keys.elementAt(i)));rerender()}
            }
            a.checkRow(body,tr("网格内轮换联系人"),draft.peopleMotion){change(draft.copy(peopleMotion=it))}
            val strengths=listOf(tr("关闭"),tr("轻柔"),tr("标准"),tr("浓厚"))
            panel.entry(tr("网格磨砂"),strengths[draft.frost]){
                a.choose(tr("网格磨砂"),strengths){i->change(draft.copy(frost=i));rerender()}
            }
            a.checkRow(body,tr("名称下方阴影"),draft.peopleShade){change(draft.copy(peopleShade=it))}
            a.checkRow(body,tr("仅显示收藏联系人（保存后刷新）"),favorites){favorites=it}
        }
        when(key){
            "photo"->panel.entry(tr("照片轮播"),a.album.status(),R.drawable.g_photo){a.album.options()}
            "calendar"->{
                panel.entry(tr("日历日程"),tr("管理本机日历访问"),R.drawable.g_calendar){a.deviceData.manageCalendar()}
                panel.entry(tr("自填提醒"),tr("没有可显示日程时使用")){a.memo(true)}
            }
            "weather"->panel.entry(tr("天气设置"),a.weather.status(),R.drawable.g_weather){a.weatherSettings()}
            "note"->panel.entry(tr("编辑便笺"),a.prefs.getString("note","").orEmpty().ifBlank{tr("添加文字")},R.drawable.g_note){a.memo(false)}
            "music"->panel.entry(tr("通知与音乐"),a.listenerStatus(),R.drawable.g_music){a.authorize()}
        }
        val canNotify=app!=null && !app.secondary && !(key=="people"&&a.catalog.pinKey(key)=="action:contacts")
        if(canNotify){
            a.checkRow(body,tr("显示通知预览"),notify){notify=it}
            panel.info(tr("2 × 2 及以上才显示通知正文。总开关关闭时仅显示计数。"))
        }
        if(key in setOf("people","photo") || canNotify){
            val prefix=if("motion" in overrides)"" else tr("跟随全局 · ")
            panel.entry(tr("动态磁贴动画"),prefix+liveStyles[draft.liveStyle].orEmpty()){
                a.livePicker(draft.liveStyle){change(draft.copy(liveStyle=it),"motion");rerender()}
            }
            if("motion" in overrides)panel.entry(tr("动画恢复跟随全局")){
                overrides.remove("motion");change(draft.copy(liveStyle=inherited.liveStyle));rerender()
            }
        }
        if(body.childCount==0)panel.info(tr("此磁贴没有可更改的数据来源。"))
    }
    private fun afterSave(perform:()->Unit){
        if(!dirty){a.closePage();perform();return}
        AlertDialog.Builder(a).setTitle(tr("保存更改并继续？"))
            .setPositiveButton(tr("保存并继续")){_,_->save();perform()}.setNegativeButton(tr("取消"),null).show()
    }
    private fun actions(){
        if(key in assignable){
            val target=panel.entry(tr("点按打开"),a.catalog.destination(key),R.drawable.g_arr){a.bind(key)}
            contentRefresh={target.text=a.catalog.destination(key)}
        }else panel.info(tr("点按磁贴打开{0}", name))
        // A draft member may still be pinned separately until the group is saved.
        // Only the parent editor can change layout or membership.
        if(stackMember)return
        val pinned=a.board.tiles.firstOrNull{it.id==key}
        if(pinned==null && a.board.owner(key)==null){
            panel.entry(tr("固定到开始屏幕"),icon=R.drawable.g_pin){afterSave{a.pin(key,tile.size)}}
        }
        if(pinned!=null&&a.catalog.canGroup(key)){
            panel.entry(tr("设为聚合磁贴"),icon=R.drawable.g_cells){afterSave{a.createGroup(true,pinned)}}
            panel.entry(tr("新建文件夹"),icon=R.drawable.g_files){afterSave{a.createGroup(false,pinned)}}
        }
        if(pinned!=null)panel.entry(tr("移动或调整大小"),tr("进入开始屏幕编辑模式"),R.drawable.g_edit){afterSave{a.home();a.board.edit(key)}}
    }
    private fun render(){
        body.removeAllViews()
        contentRefresh=null
        when(tab){0->appearance();1->content();else->actions()}
    }
}
