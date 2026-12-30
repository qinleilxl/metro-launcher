package com.metrostart.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

private const val CODE = "pair"
private const val CHANNEL = "metro.activation"
private const val NOTICE = 4917

class PairingReply : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.toString()?.trim() ?: ""
        // Keep the process alive while the user remains in the system pairing sheet.
        val result = goAsync()
        MetroActivation.reply(context, action, code) { result.finish() }
    }
}

internal object PairingNotice {
    fun show(context: Context, reply: String? = null, message: String? = null): Boolean = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("增强服务"),
            NotificationManager.IMPORTANCE_HIGH))
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
            return false
        val body = message ?: tr("在无线调试中选择「使用配对码配对设备」，在此回复。")
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.g_apps)
            .setContentTitle(tr("增强服务"))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(if (reply != null) ActivationPolicy.REPLY_TTL else 15_000L)
        if (reply != null) {
            val target = Intent(context, PairingReply::class.java).setAction(reply)
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val send = PendingIntent.getBroadcast(context, NOTICE, target, flags)
            val input = RemoteInput.Builder(CODE).setLabel(tr("6 位配对码"))
                .setAllowFreeFormInput(true).build()
            val button = Notification.Action.Builder(null, tr("输入配对码"), send)
                .addRemoteInput(input).setAllowGeneratedReplies(false)
            if (Build.VERSION.SDK_INT >= 31) button.setAuthenticationRequired(true)
            builder.addAction(button.build())
        }
        manager.notify(NOTICE, builder.build())
        true
    }.getOrDefault(false)

    fun hide(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTICE)
    }
}
