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
        val notice=if(candidates.size!=selected.size)tr("已跳过系统应用、重复应用和分身。\n") else ""
        val names=candidates.joinToString("\n"){it.title}
        AlertDialog.Builder(home).setTitle(tr("卸载 {0} 个应用？", candidates.size))
            .setMessage(notice+tr("系统将逐项确认。取消任意一次将结束本次操作。\n\n")+names)
            .setNegativeButton(tr("取消"),null)
            .setPositiveButton(tr("继续")){_,_->removals.addAll(candidates);nextRemoval()}.show()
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
            home.toast(tr("系统未提供卸载入口，请在应用信息中操作"))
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

    fun menu(e:AppEntry,anchor:android.view.View,row:android.view.View,select:()->Unit) {
        if(home.pages.appMenu!=null || !anchor.isAttachedToWindow)return
        val owner=home.board.owner(e.id)
        val main=when {
            owner==null -> tr("固定到开始屏幕")
            owner.stack -> tr("查看所在聚合磁贴")
            owner.folder -> tr("查看所在文件夹")
            else -> tr("从开始屏幕取消固定")
        }
        val popup=AppMenu(home,anchor,row,e.title)
        fun add(title:String,action:()->Unit) = popup.command(title,action)
        add(main){
            if(owner==null||owner.stack||owner.folder)home.pin(e.id)
            else {home.board.unpin(owner.id);home.toast(tr("已取消固定"))}
        }
        add(tr("选择"),select)
        add(tr("自定义")){home.customizeApp(e.id)}
        add(tr("更换图标")){home.iconLibrary(e)}
        if(options.grouping==2)add(tr("移至类别")){options.moveTo(e)}
        if(!e.secondary){
            if(home.widgets.hasWidgets(e.pkg))add(tr("小组件")){home.chooseWidgetsFor(e.pkg)}
            add(home.previewAction(e)){home.togglePreview(e)}
        }
        add(tr("应用信息")){
            if(e.secondary) {
                if(!home.catalog.openCopy(e,details=true))home.toast(tr("系统未开放分身应用信息"))
            }else home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",e.pkg,null)))
        }
        if(eligible(e))add(tr("卸载")){uninstall(listOf(e))}
        popup.show()
        // Query the shortcut host off the UI thread. Append actions so a late
        // result can never move a destructive action under a finger.
        if(!options.enabled("shortcuts"))return
        home.io.execute {
            val found=shortcuts(e)
            home.runOnUiThread {
                if(!home.isDestroyed&&home.pages.appMenu===popup)for(shortcut in found) {
                    add("↗  "+shortcut.shortLabel) {
                        runCatching{launcher.startShortcut(shortcut,null,null)}
                            .onFailure {home.toast(tr("此快捷方式已不可用"))}
                    }
                }
            }
        }
    }
}
