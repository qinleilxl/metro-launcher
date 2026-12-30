package com.metrostart.launcher

import android.content.ComponentName
import android.content.Intent
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.Process
import android.os.UserHandle
import android.provider.Settings

/** ColorOS uses Launcher3's GestureNavContract v1 on the first of its two HOME intents. */
internal object HomeGesture {
    private const val CONTRACT = "gesture_nav_contract_v1"
    private const val CALLBACK = "android.intent.extra.REMOTE_CALLBACK"
    private const val POSITION = "gesture_nav_contract_icon_position"

    enum class Return { PREVIEW, WINDOW }

    /** The source is used only for this handoff. A broken reply must not interrupt HOME. */
    @Suppress("DEPRECATION")
    fun take(home: HomeActivity, intent: Intent, launched: String?, cold: Boolean = false): Return? {
        if (Build.VERSION.SDK_INT < 31 || home.deviceFamily != DeviceFamily.OPPO ||
            intent.action != Intent.ACTION_MAIN || !intent.hasCategory(Intent.CATEGORY_HOME)) return null
        return runCatching {
            if (home.isInMultiWindowMode || home.display?.displayId != 0 || home.homeRoleHeld() != true)
                return null
            val request = intent.getBundleExtra(CONTRACT)
            if (request == null) {
                // MemoryGuard may reclaim Metro after Quickstep's first HOME.
                // A recreated board has no surface to preview and may receive
                // only the second intent while the local service reconnects.
                if (intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0) return null
                if (cold && MetroActivation.homeReturn(home)) return Return.WINDOW
                // Some older ROMs omit the contract. Preserve the opt-in preview
                // for warm returns, excluding Metro's own direct HOME requests.
                return if (launched != null && LocalBridge.homeReturnActive) Return.PREVIEW else null
            }
            intent.removeExtra(CONTRACT)
            val target = request.getParcelable<ComponentName>(Intent.EXTRA_COMPONENT_NAME) ?: return null
            if (request.getParcelable<UserHandle>(Intent.EXTRA_USER) != Process.myUserHandle()) return null
            val message = request.getParcelable<Message>(CALLBACK) ?: return null
            if (message.replyTo == null || target.packageName == home.packageName ||
                target.packageName == "com.android.launcher") return null
            if (launched != null && home.board.isLaidOut)
                runCatching { sendPosition(home, launched, target, message) }
            // ColorOS subpages such as Display hide app overlays. Wait for
            // real focus there so the animation is still visible on return.
            if (cold || (target.packageName == "com.android.settings" &&
                target != Intent(Settings.ACTION_SETTINGS).resolveActivity(home.packageManager)))
                Return.WINDOW else Return.PREVIEW
        }.getOrNull()
    }

    // Only the visible tile that opened this app can supply a destination. Never
    // share a surface, a screenshot, or the positions of other pinned apps.
    private fun sendPosition(home: HomeActivity, id: String, target: ComponentName, message: Message) {
        val app = home.catalog.find(id) ?: return
        if (app.secondary || app.pkg != target.packageName) return
        val tile = home.board.motionTiles().firstOrNull { it.key == id }?.view ?: return
        val xy = IntArray(2)
        tile.getLocationOnScreen(xy)
        val bounds = RectF(xy[0].toFloat(), xy[1].toFloat(),
            (xy[0] + tile.width).toFloat(), (xy[1] + tile.height).toFloat())
        if (!bounds.intersect(0f, 0f, tile.rootView.width.toFloat(), tile.rootView.height.toFloat())) return
        val reply = Message.obtain(message)
        reply.data = Bundle().apply { putParcelable(POSITION, bounds) }
        message.replyTo.send(reply)
    }
}
