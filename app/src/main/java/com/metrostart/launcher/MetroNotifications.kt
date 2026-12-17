package com.metrostart.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

object LiveFeed {
    // Listener callbacks and UI consumers share the application's main looper.
    private val main = Handler(Looper.getMainLooper())
    private var pendingUpdate = false
    private val notifyUI = Runnable { pendingUpdate = false; onUpdate?.invoke() }
    private var pendingBind: Runnable? = null
    private var earliestBind = 0L
    var onUpdate: (() -> Unit)? = null
    internal var connection: MetroNotifications? = null
        private set
    val connected get() = connection != null
    internal var previewPackages: Set<String> = emptySet()
        private set

    internal fun showPreviewsFor(packages: Set<String>) {
        if (packages == previewPackages) return
        previewPackages = packages
        connection?.previewTargetsChanged()
    }

    // A delegated Telecom count is useful but its text must not cross package boundaries.
    internal fun preview(pkg: String?): NoticePreview? =
        if (pkg != null && pkg in previewPackages) connection?.badges?.get(pkg)?.preview else null

    internal fun player(pkg: String?): TilePlayer? = if (pkg == null) null else connection?.players?.get(pkg)
    internal fun badge(pkg: String, phone: Boolean=false): Badge {
        val map=connection?.badges ?: return Badge.empty
        val own=map[pkg] ?: Badge.empty
        // Some ROMs post a missed call from Telecom on behalf of the default dialer.
        if(phone && own.missed==0) {
            for (source in listOf("com.android.server.telecom","com.android.phone"))
                map[source]?.takeIf{it.missed>0}?.let{return it}
        }
        return own
    }

    fun enabled(context: Context): Boolean {
        val component = ComponentName(context, MetroNotifications::class.java)
        val granted = runCatching {
            if (Build.VERSION.SDK_INT >= 27) {
                context.getSystemService(NotificationManager::class.java)
                    ?.isNotificationListenerAccessGranted(component) == true
            } else {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                    ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
            }
        }.getOrDefault(false)
        if (!granted) {
            if (Looper.myLooper() === Looper.getMainLooper()) {
                cancelBind()
                connection?.disconnect()
            } else main.post { enabled(context.applicationContext) }
        }
        return granted
    }

    /** Called from HomeActivity.onResume, including returns from notification access settings. */
    fun resume(context: Context) {
        if (!enabled(context)) return
        connection?.refresh() ?: scheduleBind(context, foreground = true)
    }

    private fun cancelBind() {
        pendingBind?.let { main.removeCallbacks(it) }
        pendingBind = null
    }

    private fun scheduleBind(context: Context, foreground: Boolean) {
        if (connected || pendingBind != null) return
        val cooldown = earliestBind - SystemClock.elapsedRealtime()
        // Allow Android to bind normally first. A failed bind or rapid disconnect
        // never starts a retry loop. Only a new foreground visit can defer a retry.
        if (!foreground && cooldown > 0L) return
        val app = context.applicationContext
        val task = Runnable {
            pendingBind = null
            if (connected || !enabled(app)) return@Runnable
            earliestBind = SystemClock.elapsedRealtime() + 30_000L
            runCatching {
                NotificationListenerService.requestRebind(ComponentName(app, MetroNotifications::class.java))
            }
        }
        pendingBind = task
        main.postDelayed(task, maxOf(500L, cooldown))
    }

    internal fun publish(source: MetroNotifications) {
        cancelBind()
        if (connection !== source) connection?.disconnect()
        connection = source
        changed()
    }

    internal fun clear(source: MetroNotifications, reconnect: Boolean) {
        if (connection === source) {
            connection = null
            changed()
            if (reconnect) scheduleBind(source, foreground = false)
        }
    }

    internal fun changed() {
        if (onUpdate == null || pendingUpdate) return
        pendingUpdate = true
        main.post(notifyUI)
    }

}

class MetroNotifications : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private val component by lazy { ComponentName(this, MetroNotifications::class.java) }
    private val mediaManager by lazy { getSystemService(MediaSessionManager::class.java) }
    private var connected = false
    private val media = linkedMapOf<MediaController, MediaController.Callback>()
    private val metadataDirty = mutableSetOf<MediaController>()
    private var mediaQueued = false
    internal var players = emptyMap<String, TilePlayer>()
        private set
    internal var badges = emptyMap<String,Badge>()
        private set

    private val sessionChanges = MediaSessionManager.OnActiveSessionsChangedListener {
        if (connected) bindPlayers(it.orEmpty())
    }

    private fun mediaChanges(player: MediaController) = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { scheduleMedia() }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (player !in media) return
            metadataDirty.add(player)
            scheduleMedia()
        }
        override fun onSessionDestroyed() { if (connected) queryPlayers() }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (connected) disconnect()
        if (!LiveFeed.enabled(this)) return
        connected = true
        LiveFeed.publish(this)
        runCatching { mediaManager?.addOnActiveSessionsChangedListener(sessionChanges, component, handler) }
        refresh()
    }

    internal fun refresh() {
        if (!connected) return
        handler.removeCallbacks(refreshNotices)
        refreshNotices.run()
        queryPlayers()
    }

    override fun onListenerDisconnected() {
        disconnect(reconnect = true)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        disconnect(reconnect = true)
        super.onDestroy()
    }

    internal fun disconnect(reconnect: Boolean = false) {
        if (!connected) return
        connected = false
        handler.removeCallbacksAndMessages(null)
        runCatching { mediaManager?.removeOnActiveSessionsChangedListener(sessionChanges) }
        clearPlayers()
        players = emptyMap()
        badges = emptyMap()
        mediaQueued = false
        queued = false
        LiveFeed.clear(this, reconnect)
    }

    internal fun previewTargetsChanged() {
        // Drop the text immediately on pause, lock, unpin or opt-out, even while
        // Android is waiting to deliver the next notification callback.
        val targets = LiveFeed.previewPackages
        if (badges.any { (pkg, badge) -> badge.preview != null && pkg !in targets }) {
            badges = badges.mapValues { (pkg, badge) ->
                if (pkg in targets || badge.preview == null) badge else badge.copy(preview = null)
            }
            LiveFeed.changed()
        }
        if (targets.isNotEmpty()) scheduleNotices()
    }

    @Suppress("DEPRECATION")
    private fun preview(n: Notification): NoticePreview? = runCatching {
        val extras = n.extras
        val last = if (Build.VERSION.SDK_INT >= 30 && extras.containsKey(Notification.EXTRA_MESSAGES)) {
            runCatching {
                Notification.MessagingStyle.Message.getMessagesFromBundleArray(
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ).lastOrNull()
            }.getOrNull()
        } else null
        // The sender is null for the user's own inline reply. Don't mirror it as new mail.
        if (last != null && last.sender == null) return@runCatching null
        NoticePreview.from(
            extras.getCharSequence(Notification.EXTRA_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.firstOrNull { !it.isNullOrBlank() },
            last?.text, last?.sender, extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
        )
    }.getOrNull()

    // Bad extras on one row must not suppress another app's badge.
    private fun stat(s: StatusBarNotification): NoticeStat? = runCatching {
        val n = s.notification
        if (n.visibility == Notification.VISIBILITY_SECRET || n.category == Notification.CATEGORY_TRANSPORT)
            return@runCatching null
        val progress = runCatching {
            val max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val value = n.extras.getInt(Notification.EXTRA_PROGRESS, -1)
            if (max > 0 && value in 0 until max && !n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
                (value * 100L / max).toInt() else null
        }.getOrNull()
        val countable = NoticeStat.countable(n.category, s.isClearable, s.isOngoing,
            n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)
        val show = countable && progress == null && s.packageName in LiveFeed.previewPackages &&
            n.category != Notification.CATEGORY_SERVICE && n.category != Notification.CATEGORY_PROGRESS
        NoticeStat(
            s.groupKey ?: s.key, n.category, n.number,
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0, progress, countable,
            if (show) preview(n) else null
        )
    }.getOrNull()

    private var queued = false
    private val refreshNotices = Runnable {
        queued = false
        if (!connected || !LiveFeed.enabled(this)) return@Runnable
        val user = Process.myUserHandle()
        val active = runCatching { activeNotifications }.getOrNull()
        if (active == null) {
            badges = emptyMap()
            LiveFeed.changed()
            return@Runnable
        }
        val counts = active.asSequence()
            .filter { it.user == user && it.packageName != packageName }
            .sortedByDescending { it.postTime }
            .groupBy { it.packageName }
            .mapValues { (_, entries) -> Badge.from(entries.mapNotNull(::stat)) }
            .filterValues { it.count > 0 || it.progress != null }
        if (badges != counts) {
            badges = counts
            LiveFeed.changed()
        }
    }

    private fun scheduleNotices() {
        if (connected && !queued) {
            queued = true
            handler.postDelayed(refreshNotices, 120)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = scheduleNotices()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = scheduleNotices()

    private fun queryPlayers() {
        if (connected) bindPlayers(runCatching { mediaManager?.getActiveSessions(component) }.getOrNull().orEmpty())
    }

    private fun clearPlayers() {
        media.forEach { (controller, callback) -> runCatching { controller.unregisterCallback(callback) } }
        media.clear()
        metadataDirty.clear()
    }

    private fun bindPlayers(list: List<MediaController>) {
        clearPlayers()
        list.take(12).forEach { controller ->
            val callback = mediaChanges(controller)
            media[controller] = callback
            metadataDirty.add(controller)
            runCatching { controller.registerCallback(callback, handler) }
        }
        scheduleMedia()
    }

    private fun scheduleMedia() {
        if (!connected || mediaQueued) return
        mediaQueued = true
        handler.postDelayed(updateMedia, 60)
    }

    private val updateMedia = Runnable {
        mediaQueued = false
        if (!connected || !LiveFeed.enabled(this)) return@Runnable
        val candidates = media.keys.mapNotNull { controller ->
            val state = runCatching { controller.playbackState }.getOrNull() ?: return@mapNotNull null
            val playing = when (state.state) {
                PlaybackState.STATE_PLAYING -> true
                PlaybackState.STATE_PAUSED -> false
                else -> return@mapNotNull null
            }
            PlaybackRouting.Candidate(controller.packageName, playing, controller to state.actions)
        }
        val next = PlaybackRouting.select(candidates).mapValues { (pkg, candidate) ->
            val (controller, actions) = candidate.session
            val previous = players[pkg]
            val track = if (previous != null && previous.controller === controller && controller !in metadataDirty)
                previous.track
            else TilePlayer.Track(runCatching { controller.metadata }.getOrNull())
            TilePlayer(controller, candidate.playing, actions, track)
        }
        metadataDirty.clear()
        if (players != next) {
            players = next
            LiveFeed.changed()
        }
    }
}
