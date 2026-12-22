package com.metrostart.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.os.Process
import android.provider.Settings
import java.util.ArrayDeque

/** Every request stays in the personal profile. Work apps and clones have
 * different launch identities and must never uninstall the owner's instance. */
internal class DrawerActions(private val home:HomeActivity, private val options:DrawerOptions) {
    private val launcher=home.getSystemService(LauncherApps::class.java)!!
    private val removals=ArrayDeque<AppEntry>()
    private fun eligible(e:AppEntry):Boolean {
        if(e.secondary || e.pkg.isEmpty() || e.pkg==home.packageName)return false
        val info=e.activity?.applicationInfo ?: return false
        return info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0
    }
    fun canRemove(selected:List<AppEntry>)=selected.any(::eligible)
    fun uninstall(selected:List<AppEntry>) {
        val candidates=selected.filter(::eligible).distinctBy{it.pkg}
        if(candidates.isEmpty() || removals.isNotEmpty())return
        val notice=if(candidates.size!=selected.size)"已跳过系统应用、重复应用和分身。\n" else ""
        val names=candidates.joinToString("\n"){it.title}
        AlertDialog.Builder(home).setTitle("卸载 ${candidates.size} 个应用？")
            .setMessage(notice+"系统将逐项确认。取消任意一次将结束本次操作。\n\n"+names)
            .setNegativeButton("取消",null)
            .setPositiveButton("继续"){_,_->removals.addAll(candidates);nextRemoval()}.show()
    }
    fun uninstallResult(code:Int) {
        if(code==Activity.RESULT_OK)nextRemoval() else removals.clear()
    }
    @Suppress("DEPRECATION")
    private fun nextRemoval() {
        val app=removals.pollFirst()?:return
        val target=home.catalog.find(app.id)
        if(home.isDestroyed || home.isFinishing || target==null || !eligible(target) || target.pkg!=app.pkg) {
            removals.clear()
            return
        }
        val request=Intent(Intent.ACTION_UNINSTALL_PACKAGE,Uri.fromParts("package",app.pkg,null))
            .putExtra(Intent.EXTRA_RETURN_RESULT,true)
        runCatching { home.startActivityForResult(request,752) }.onFailure {
            removals.clear()
            home.toast("系统未提供卸载入口，请在应用信息中操作")
        }
    }
    fun clearQueue()=removals.clear()

    private fun shortcuts(e:AppEntry):List<ShortcutInfo> = runCatching {
        if(!options.enabled("shortcuts")||!launcher.hasShortcutHostPermission())return emptyList()
        if(e.secondary&&e.activity==null)return emptyList()
        val user=e.activity?.user?:Process.myUserHandle()
        val query=LauncherApps.ShortcutQuery().setPackage(e.pkg)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        launcher.getShortcuts(query,user).orEmpty().filter{it.isEnabled&&it.shortLabel!=null}
            .sortedBy{it.rank}.take(5)
    }.getOrDefault(emptyList())

    fun menu(e:AppEntry,select:()->Unit) {
        val owner=home.board.owner(e.id)
        val main=when {
            owner==null -> "固定到开始屏幕"
            owner.stack -> "查看所在聚合磁贴"
            owner.folder -> "查看所在文件夹"
            else -> "从开始屏幕取消固定"
        }
        val actions=mutableListOf<Pair<String,()->Unit>>()
        fun add(title:String,action:()->Unit) { actions.add(title to action) }
        add(main){
            if(owner==null||owner.stack||owner.folder)home.pin(e.id)
            else {home.board.unpin(owner.id);home.toast("已取消固定")}
        }
        add("选择",select)
        add("自定义"){home.customizeApp(e.id)}
        add("更换图标"){home.iconLibrary(e)}
        if(options.grouping==2)add("移至类别"){options.moveTo(e)}
        if(!e.secondary){
            if(home.widgets.hasWidgets(e.pkg))add("小组件"){home.chooseWidgetsFor(e.pkg)}
            add(home.previewAction(e)){home.togglePreview(e)}
        }
        add("应用信息"){
            if(e.secondary) {
                if(!home.catalog.openCopy(e,details=true))home.toast("系统未开放分身应用信息")
            }else home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",e.pkg,null)))
        }
        if(eligible(e))add("卸载"){uninstall(listOf(e))}
        val dialog=AlertDialog.Builder(home).setTitle(e.title)
        val items = actions.map{it.first}.toMutableList()
        val callbacks = actions.map{it.second}.toMutableList()
        val list=android.widget.ListView(home)
        val adapter=android.widget.ArrayAdapter(home,android.R.layout.simple_list_item_1,items)
        list.adapter=adapter
        val popup=dialog.setView(list).setNegativeButton("取消",null).create()
        list.setOnItemClickListener { _,_,index,_ ->
            popup.dismiss()
            callbacks[index].invoke()
        }
        popup.show()
        // Query the shortcut host off the UI thread. Append actions so a late
        // result can never move a destructive action under a finger.
        if(!options.enabled("shortcuts"))return
        home.io.execute {
            val found=shortcuts(e)
            home.runOnUiThread {
                if(!home.isDestroyed&&popup.isShowing)for(shortcut in found) {
                    callbacks.add {
                        runCatching{launcher.startShortcut(shortcut,null,null)}
                            .onFailure {home.toast("此快捷方式已不可用")}
                    }
                    adapter.add("↗  "+shortcut.shortLabel)
                }
            }
        }
    }
}
