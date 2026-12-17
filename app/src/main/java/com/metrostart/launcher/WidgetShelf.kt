package com.metrostart.launcher

import android.app.Activity
import android.appwidget.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View

internal class WidgetShelf(private val a:HomeActivity){
    private val host=object:AppWidgetHost(a,1024){
        override fun onCreateView(context:Context,id:Int,info:AppWidgetProviderInfo) = MetroWidgetView(a)
    }
    private val manager=AppWidgetManager.getInstance(a)
    private val views=hashMapOf<Int,MetroWidgetView>()
    private val pending get()=a.prefs.getInt("pendingWidget",-1)

    init {
        // Retire the hidden weather binding. cleanup() releases IDs not on
        // the board, while an ordinary widget being configured must survive.
        val prefs=a.prefs
        if(prefs.contains("weatherWidget") || prefs.contains("weatherNotificationPackage") ||
            prefs.contains("pendingWeather")){
            val edit=prefs.edit().remove("weatherWidget").remove("weatherNotificationPackage")
            if(prefs.getBoolean("pendingWeather",false))edit.remove("pendingWidget")
            edit.remove("pendingWeather").apply()
        }
    }
    private fun setPending(id:Int){
        a.prefs.edit().putInt("pendingWidget",id).apply()
    }
    fun listen(yes:Boolean){
        runCatching{if(yes)host.startListening() else host.stopListening()}
    }
    private fun discard(id:Int){
        views.remove(id);runCatching{host.deleteAppWidgetId(id)}
    }
    fun refreshTheme() = views.values.forEach { it.refreshTheme() }
    fun cleanup(tiles:List<Tile>){
        val keys=tiles.map{it.id}.toSet()
        runCatching{host.appWidgetIds.filter{it!=pending&&"widget:$it" !in keys}.forEach(::discard)}
    }
    fun choose(){
        val options=runCatching{manager.installedProviders.filter{it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN!=0}.map{
            val title=it.loadLabel(a.packageManager)?:it.provider.packageName
            val app=runCatching{a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(it.provider.packageName,0))}.getOrNull()
            (if(app!=null&&title!=app)"$app  ·  $title" else title) to it
        }.sortedBy{it.first}}.getOrDefault(emptyList())
        if(options.isEmpty()){
            a.toast("设备上没有可添加的小组件")
            return
        }
        a.choose("添加小组件",options.map{it.first}){n->
            val provider=options[n].second
            runCatching{
                if(pending>=0)discard(pending)
                setPending(host.allocateAppWidgetId())
                if(manager.bindAppWidgetIdIfAllowed(pending,provider.provider))configure()
                else a.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,pending)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER,provider.provider),710)
            }.onFailure{fail()}
        }
    }
    fun result(request:Int,code:Int){
        if(pending<0)return
        if(code!=Activity.RESULT_OK){fail(false);return}
        if(request==710)configure() else finish()
    }
    private fun fail(show:Boolean=true){
        if(pending>=0)discard(pending)
        setPending(-1)
        if(show)a.toast("无法添加此小组件，请尝试其他组件")
    }
    private fun configure(){
        val info=runCatching{manager.getAppWidgetInfo(pending)}.getOrNull()?:return fail()
        if(info.configure==null){finish();return}
        runCatching{host.startAppWidgetConfigureActivityForResult(a,pending,0,711,null)}.onFailure{fail()}
    }
    private fun finish(){
        val id=pending
        if(runCatching{manager.getAppWidgetInfo(id)}.getOrNull()==null)return fail()
        a.pin("widget:$id","w")
        setPending(-1)
    }
    @Suppress("DEPRECATION")
    fun view(tile:Tile):View{
        val id=tile.id.substringAfter(':').toIntOrNull()?:-1
        return runCatching{
            val info=manager.getAppWidgetInfo(id)?:error("missing")
            views.getOrPut(id){
                (host.createView(a,id,info) as MetroWidgetView).apply{
                    refreshTheme()
                    contentDescription=info.loadLabel(a.packageManager)
                    addOnLayoutChangeListener{_,left,top,right,bottom,pl,pt,pr,pb->
                        if(right-left!=pr-pl||bottom-top!=pb-pt){
                            val w=((right-left)/resources.displayMetrics.density).toInt()
                            val h=((bottom-top)/resources.displayMetrics.density).toInt()
                            if(w>0&&h>0)runCatching{updateAppWidgetSize(null,w,h,w,h)}
                        }
                    }
                }
            }
        }.getOrNull()?:a.label("小组件不可用",15,Color.WHITE).apply{gravity=Gravity.CENTER}
    }
}
