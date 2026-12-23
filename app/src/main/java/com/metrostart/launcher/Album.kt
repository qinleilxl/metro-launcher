package com.metrostart.launcher

import android.Manifest.permission
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.MediaStore.Images.Media
import android.provider.Settings
import java.io.File
import java.util.concurrent.Executors

/** Automatic photos are decoded off the UI thread, never copied to disk. */
internal class Album(private val home:HomeActivity){
    private val prefs=home.prefs
    private val resolver=home.contentResolver
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val collection=Media.EXTERNAL_CONTENT_URI
    private var resumed=false
    private var observing=false
    private var closed=false
    private var reading:CancellationSignal?=null
    private var listing:CancellationSignal?=null
    private var ids=emptyList<Long>()
    private var shown:Long?=null
    private var recent:Long?=null
    private var next:Photo?=null
    private data class Photo(val id:Long,val bitmap:Bitmap)
    private var current:Photo?=null
    val mode get()=prefs.getString("album.mode","manual")
    val auto get()=mode=="auto"
    val bitmap:Bitmap? get()=if(resumed&&auto)current?.bitmap else null
    val ready:Boolean get()=next!=null
    private val bucket get()=prefs.getString("album.bucket",null)
    private val fullPermission get()=if(Build.VERSION.SDK_INT>=33)permission.READ_MEDIA_IMAGES else permission.READ_EXTERNAL_STORAGE
    private fun granted(p:String)=home.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private fun limited()=Build.VERSION.SDK_INT>=34&&!granted(fullPermission)&&granted(permission.READ_MEDIA_VISUAL_USER_SELECTED)
    private fun access()=granted(fullPermission)||limited()
    private val reload=Runnable{load()}
    private val observer=object:ContentObserver(main){
        override fun onChange(selfChange:Boolean){
            if(!observing)return
            // Clear previous pixels promptly, including when an image was deleted.
            cancelWork()
            main.postDelayed(reload,350)
        }
    }
    private fun cancelWork(){
        main.removeCallbacks(reload)
        reading?.cancel();reading=null
        current=null;next=null;ids=emptyList()
        home.invalidateFaces()
    }
    private fun stop(){
        if(observing)runCatching{resolver.unregisterContentObserver(observer)}
        observing=false
        cancelWork()
    }
    fun resume(){resumed=true;sync()}
    fun pause(){
        resumed=false
        listing?.cancel();listing=null
        stop()
    }
    fun close(){closed=true;pause();worker.shutdownNow();main.removeCallbacksAndMessages(null)}
    fun sync(){
        if(!resumed||closed)return
        if(!auto||!access()||home.board.owner("photo")==null||home.faceStyle("photo").let {
                it.picture!=null || home.catalog.styledBackground("photo",it)!=null
            }){
            if(observing||reading!=null||current!=null)stop()
            return
        }
        if(!observing)observing=runCatching{resolver.registerContentObserver(collection,true,observer);true}.getOrDefault(false)
        if(current==null&&reading==null)load()
    }
    private fun valid(job:CancellationSignal)=reading===job&&!job.isCanceled&&resumed&&!closed&&auto&&access()
    private fun load(){
        if(!resumed||closed||!auto||!access())return
        val filter=bucket
        val previous=shown;val first=recent
        val job=CancellationSignal()
        reading?.cancel();reading=job
        worker.execute{
            val results=runCatching{
                job.throwIfCanceled()
                val values=ArrayList<Long>(30)
                val where=if(filter==null)null else "${Media.BUCKET_ID}=?"
                resolver.query(collection,arrayOf(Media._ID),where,filter?.let{arrayOf(it)},
                    "${Media.DATE_ADDED} DESC, ${Media._ID} DESC",job)?.use{c->
                    while(values.size<30&&c.moveToNext()){
                        job.throwIfCanceled()
                        values.add(c.getLong(0))
                    }
                }
                values.toList()
            }.getOrDefault(emptyList())
            val start=if(results.firstOrNull()==first&&previous!=null)results.indexOf(previous).coerceAtLeast(0) else 0
            val photo=readNext(results,start,job)
            main.post{
                if(!valid(job))return@post
                ids=results;recent=results.firstOrNull();current=photo;shown=photo?.id
                home.invalidateFaces()
                preload()
            }
        }
    }
    private fun preload(){
        val job=reading?:return
        val id=current?.id?:return
        val list=ids
        if(list.size<2||!valid(job))return
        val start=list.indexOf(id)+1
        worker.execute{
            val other=readNext(list,start,job,id)
            main.post{if(valid(job)&&current?.id==id)next=other}
        }
    }
    fun advance(){
        val item=next?:return
        if(!resumed||!auto||!access()){stop();return}
        current=item;shown=item.id;next=null;preload()
    }
    private fun readNext(list:List<Long>,start:Int,job:CancellationSignal,exclude:Long?=null):Photo?{
        for(offset in list.indices){
            if(job.isCanceled)return null
            val id=list[(start+offset)%list.size]
            if(id==exclude)continue
            val uri=ContentUris.withAppendedId(collection,id)
            val bitmap=runCatching{decode(uri,job)}.getOrNull()
            if(bitmap!=null&&!job.isCanceled)return Photo(id,bitmap)
        }
        return null
    }
    private fun decode(uri:Uri,job:CancellationSignal):Bitmap?{
        val maxSide=1280
        job.throwIfCanceled()
        if(Build.VERSION.SDK_INT>=28){
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,uri)){decoder,info,_->
                job.throwIfCanceled()
                val size=info.size
                val ratio=PhotoPan.decodeLimit(size.width,size.height,maxSide).toFloat()/maxOf(size.width,size.height)
                if(ratio<1f)decoder.setTargetSize((size.width*ratio).toInt().coerceAtLeast(1),(size.height*ratio).toInt().coerceAtLeast(1))
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true;inSampleSize=1}
        resolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}
        if(options.outWidth<=0||options.outHeight<=0)return null
        val limit=PhotoPan.decodeLimit(options.outWidth,options.outHeight,maxSide)
        while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>limit)options.inSampleSize*=2
        options.inJustDecodeBounds=false
        job.throwIfCanceled()
        val pic=resolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}?:return null
        val angle=runCatching{resolver.query(uri,arrayOf(Media.ORIENTATION),null,null,null,job)?.use{
            if(it.moveToFirst())it.getInt(0)else 0
        }}.getOrNull()?:0
        return if(angle==0)pic else Bitmap.createBitmap(pic,0,0,pic.width,pic.height,Matrix().apply{postRotate(angle.toFloat())},true)
    }

    fun status()=when{
        auto&&!access()->tr("自动轮播 · 等待照片授权")
        auto->tr("自动轮播 · ")+(prefs.getString("album.label",null)?:tr("最近照片"))+(if(limited())tr("（部分授权）") else "")
        mode=="manual"&&prefs.getInt("photoCount",0)>0->tr("手选 {0} 张", prefs.getInt("photoCount",0))
        else->tr("仅显示图标")
    }
    fun options(){
        val names=ArrayList<String>()
        val actions=ArrayList<()->Unit>()
        fun add(title:String,block:()->Unit){names.add(title);actions.add(block)}
        add(tr("自动 · 最近照片")){authorize(742)}
        add(tr("自动 · 指定相册")){authorize(743)}
        if(limited())add(tr("调整允许访问的照片")){ask(744)}
        add(tr("手动选择照片")){home.pickPictures(false)}
        if(prefs.getInt("photoCount",0)>0){
            if(mode!="manual")add(tr("使用已手选的照片")){activate("manual")}
            add(tr("清除手选副本")){deleteManual()}
        }
        add(tr("关闭展示，只用图标")){activate("off")}
        add(tr("管理系统权限")){permissionPage()}
        home.choose(tr("照片磁贴\n{0}", status()),names){actions[it]()}
    }
    private fun deleteManual(){
        AlertDialog.Builder(home).setTitle(tr("删除手选照片的本机副本？"))
            .setMessage(tr("手机相册里的原图会保留。"))
            .setNegativeButton(tr("取消"),null).setPositiveButton(tr("删除副本")){_,_->
                prefs.edit().remove("photoCount").apply()
                for(i in 0..11){home.pictures.forget("local$i");File(home.filesDir,"local$i.jpg").delete()}
                home.invalidateFaces();home.toast(tr("已清除手选副本"))
            }.show()
    }
    private fun permissionPage(){
        home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",home.packageName,null)))
    }
    private fun authorize(request:Int){
        val detail=if(request==742)tr("会显示最近加入本机相册的 30 张可访问图片，可能包括截图与下载图片。") else tr("从手机可访问的相册中选择一个，只显示该相册最近加入的 30 张照片。")
        AlertDialog.Builder(home).setTitle(tr("自动更新照片磁贴"))
            .setMessage(detail+tr("\n\n开启轮播后，通常每 12 秒换图。长图和宽图会平移展示，超长图会多停留一会儿。仅在桌面使用，不上传。只授权部分照片时，新增照片需要另行授权。"))
            .setNegativeButton(tr("取消"),null).setPositiveButton(if(access())tr("继续") else tr("申请权限")){_,_->
                if(access())afterAccess(request)else ask(request)
            }.show()
    }
    private fun ask(code:Int){
        val permissions=if(Build.VERSION.SDK_INT>=34)arrayOf(fullPermission,permission.READ_MEDIA_VISUAL_USER_SELECTED)else arrayOf(fullPermission)
        runCatching{home.requestPermissions(permissions,code)}.onFailure{permissionPage()}
    }
    fun permissionResult(code:Int){
        if(access())afterAccess(code)else{
            sync()
            AlertDialog.Builder(home).setTitle(tr("尚无照片访问权限"))
                .setMessage(tr("原展示方式保留，也可以使用系统文件选择器手选照片。"))
                .setNegativeButton(tr("取消"),null).setNeutralButton(tr("手选照片")){_,_->home.pickPictures(false)}
                .setPositiveButton(tr("系统权限")){_,_->permissionPage()}.show()
        }
    }
    private fun afterAccess(code:Int){
        when(code){
            742->activate("auto")
            743->home.window.decorView.post{if(!closed&&!home.isFinishing)listAlbums()}
            744->{stop();sync();home.toast(tr("已刷新照片访问范围"))}
        }
    }
    private fun listAlbums(){
        listing?.cancel()
        val job=CancellationSignal()
        listing=job
        worker.execute{
            val folders=linkedMapOf<String,String>()
            val path=if(Build.VERSION.SDK_INT>=29)Media.RELATIVE_PATH else Media.BUCKET_DISPLAY_NAME
            val result=runCatching{
                resolver.query(collection,arrayOf(Media.BUCKET_ID,path),null,null,"${Media.DATE_ADDED} DESC",job)?.use{c->
                    while(c.moveToNext()){
                        job.throwIfCanceled()
                        val id=c.getString(0)?:continue
                        if(id !in folders)folders[id]=c.getString(1)?.trimEnd('/')?.takeIf{it.isNotBlank()}?:continue
                    }
                }
                folders.entries.toList()
            }.getOrNull()
            main.post{
                if(listing!==job||job.isCanceled||closed||home.isFinishing||!access())return@post
                listing=null
                when{
                    result==null->home.toast(tr("无法读取系统相册"))
                    result.isEmpty()->home.toast(tr("没有可访问的相册，请检查照片权限"))
                    else->home.choose(tr("选择自动轮播相册"),result.map{it.value}){index->
                        val entry=result[index]
                        activate("auto",entry.key,entry.value.substringAfterLast('/'))
                    }
                }
            }
        }
    }
    private fun activate(source:String,id:String?=null,name:String?=null){
        stop()
        recent=null;shown=null
        prefs.edit().putString("album.mode",source).putString("album.bucket",id).putString("album.label",name).apply()
        sync();home.invalidateFaces();home.home()
        if(source!="off"&&home.board.tiles.none{it.includes("photo")})home.pin("photo","w")
        home.toast(status())
    }
    fun manualChanged(){
        stop();recent=null;shown=null
        prefs.edit().putString("album.mode","manual").remove("album.bucket").remove("album.label").apply()
        home.invalidateFaces()
    }
}
