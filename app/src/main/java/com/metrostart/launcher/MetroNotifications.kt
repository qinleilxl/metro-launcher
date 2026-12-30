package com.metrostart.launcher

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

object LiveFeed {
    // Listener callbacks and UI consumers share the application's main looper.
    private val main = Handler(Looper.getMainLooper())
    private var pendingUpdate = false
    private val notifyUI = Runnable { pendingUpdate = false; onUpdate?.invoke() }
    private var pendingBind: Runnable? = null
    private val bindRetry = ListenerRetry()
    private var foregroundApp: Context? = null
    private const val LISTENERS = "enabled_notification_listeners"
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                cancelBind()
                showPreviewsFor(emptySet())
            } else if (canRecover(context)) {
                onUnlock?.invoke()
                retryNow()
            }
        }
    }
    private val accessChanges = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            val app = foregroundApp ?: return
            // Another listener's grant can change too. Preserve our current delay.
            if (enabled(app) && pendingBind == null) retryNow()
            changed()
        }
    }
    var onUpdate: (() -> Unit)? = null
    internal var onUnlock: (() -> Unit)? = null
    internal var connection: MetroNotifications? = null
        private set
    val connected get() = connection != null
    internal val ready get() = connection?.snapshotReady == true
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

    // A failed lookup must not authorize access or permanently stop recovery.
    private fun access(context: Context): Boolean? {
        val component = ComponentName(context, MetroNotifications::class.java)
        return runCatching {
            if (Build.VERSION.SDK_INT >= 27) {
                context.getSystemService(NotificationManager::class.java)
                    ?.isNotificationListenerAccessGranted(component)
            } else {
                Settings.Secure.getString(context.contentResolver, LISTENERS)
                    ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
            }
        }.getOrNull()
    }

    fun enabled(context: Context): Boolean {
        val granted = access(context)
        if (granted != true) {
            if (Looper.myLooper() === Looper.getMainLooper()) {
                if (granted == false) cancelBind()
                // A transient permission lookup failure is not a framework
                // disconnect. Drop all data, but keep the live binding usable.
                connection?.suspendData(retryAccess = granted == null)
            } else main.post { enabled(context.applicationContext) }
        }
        return granted == true
    }

    /** Observe unlocks and grant changes only while Home is resumed. */
    fun resume(context: Context, deferSnapshot: Boolean = false) {
        val app = context.applicationContext
        if (foregroundApp == null) {
            foregroundApp = app
            app.registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            })
            // Some ROMs disallow observing secure settings. Every request also
            // checks the actual grant immediately before calling the framework.
            runCatching { app.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(LISTENERS), false, accessChanges) }
        }
        // Always observe grant changes and clear revoked data immediately.
        // An existing connection keeps receiving events during the return wave.
        if (deferSnapshot && connected) enabled(app) else retryNow()
    }

    fun pause() {
        val app = foregroundApp ?: return
        foregroundApp = null
        cancelBind()
        app.unregisterReceiver(screen)
        runCatching { app.contentResolver.unregisterContentObserver(accessChanges) }
    }

    fun retryNow() {
        val app = foregroundApp ?: return
        cancelBind()
        bindRetry.resume()
        if (connected) connection?.refresh()
        else if (access(app) != false) scheduleBind()
    }

    private fun canRecover(app: Context) = foregroundApp != null &&
        app.getSystemService(PowerManager::class.java)?.isInteractive == true &&
        app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

    // The system can miss both a notification callback and the disconnect.
    // Only check quiet listeners while the unlocked desktop is idle.
    internal fun checkConnection() {
        val app = foregroundApp ?: return
        if (pendingBind != null || !canRecover(app)) return
        val source = connection
        if (source != null) source.checkSnapshot()
        else if (access(app) != false) scheduleBind()
    }

    internal fun recover(source: MetroNotifications) {
        val app = foregroundApp ?: return
        if (source !== connection || !canRecover(app) || !enabled(app)) return
        requestBinding(app, source)
    }

    private fun requestBinding(app: Context, stalled: MetroNotifications? = null) {
        val now = SystemClock.elapsedRealtime()
        val component = ComponentName(app, MetroNotifications::class.java)
        // Repeating requestRebind alone can be a no-op when Android still
        // considers the listener bound. Older releases require a live token.
        val reset = (Build.VERSION.SDK_INT >= 34 || stalled != null) &&
            bindRetry.beginReset(now, failedReads = stalled != null)
        if (stalled != null && !reset) return
        bindRetry.requested(now)
        // Pair unbind and rebind in the same turn, even if Home pauses next.
        if (reset) {
            val unbound = runCatching {
                if (Build.VERSION.SDK_INT >= 34) NotificationListenerService.requestUnbind(component)
                else stalled?.requestUnbind()
            }.isSuccess
            if (unbound) stalled?.disconnect(reconnect = true)
        }
        runCatching { NotificationListenerService.requestRebind(component) }
    }

    private fun cancelBind() {
        pendingBind?.let { main.removeCallbacks(it) }
        pendingBind = null
    }

    private fun scheduleBind() {
        val app = foregroundApp ?: return
        if (connected || pendingBind != null) return
        val delay = bindRetry.delayMs(SystemClock.elapsedRealtime()) ?: return
        val task = Runnable {
            pendingBind = null
            if (connected || !canRecover(app)) return@Runnable
            when (access(app)) {
                false -> return@Runnable
                true -> requestBinding(app)
                null -> bindRetry.requested(SystemClock.elapsedRealtime())
            }
            scheduleBind()
        }
        pendingBind = task
        main.postDelayed(task, delay)
    }

    internal fun publish(source: MetroNotifications) {
        cancelBind()
        if (connection !== source) connection?.disconnect()
        connection = source
        bindRetry.connected(SystemClock.elapsedRealtime())
        changed()
    }

    internal fun clear(source: MetroNotifications, reconnect: Boolean) {
        if (connection === source) {
            connection = null
            bindRetry.disconnected(SystemClock.elapsedRealtime())
            changed()
            if (reconnect && foregroundApp != null && access(source) != false) scheduleBind()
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
    private val reader = Executors.newSingleThreadExecutor()
    private val sync = NoticeSync()
    internal val snapshotReady get() = sync.ready
    private var generation = 0
    private var reading = false
    private var readAgain = false
    private var refreshSessions = false
    private val component by lazy { ComponentName(this, MetroNotifications::class.java) }
    private val mediaManager by lazy { getSystemService(MediaSessionManager::class.java) }
    private var connected = false
    private var observingMedia = false
    private var retryCount = 0
    private var retryQueued = false
    private val retry = Runnable {
        retryQueued = false
        if (connected) reload()
    }
    private var noticePlayers = emptyMap<MediaSession.Token, MediaController>()
    private val media = linkedMapOf<MediaController, MediaController.Callback>()
    private val metadataDirty = mutableSetOf<MediaController>()
    private var mediaQueued = false
    internal var players = emptyMap<String, TilePlayer>()
        private set
    internal var badges = emptyMap<String,Badge>()
        private set

    private val sessionChanges = MediaSessionManager.OnActiveSessionsChangedListener {
        if (connected && observingMedia && LiveFeed.enabled(this)) bindPlayers(it.orEmpty())
    }

    private fun mediaChanges(player: MediaController) = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { scheduleMedia() }
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (player !in media) return
            metadataDirty.add(player)
            scheduleMedia()
        }
        override fun onSessionDestroyed() {
            if (connected && player in media) {
                noticePlayers = noticePlayers - player.sessionToken
                queryPlayers()
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (connected) disconnect()
        connected = true
        LiveFeed.publish(this)
        refresh()
    }

    internal fun refresh() {
        retryCount = 0
        handler.removeCallbacks(retry)
        retryQueued = false
        reload()
    }

    internal fun checkSnapshot() {
        if (!reading && !queued && sync.due(SystemClock.elapsedRealtime())) {
            if (!observingMedia) refresh() else scheduleNotices()
        }
    }

    private fun reload() {
        if (!connected || !LiveFeed.enabled(this)) return
        if (!observingMedia) {
            observingMedia = runCatching {
                mediaManager?.addOnActiveSessionsChangedListener(sessionChanges, component, handler)
            }.getOrNull() != null
        }
        handler.removeCallbacks(refreshNotices)
        readNotices(refreshPlayers = true)
    }

    private fun retrySnapshot() {
        if (!connected || retryQueued || retryCount >= 2) return
        retryQueued = true
        handler.postDelayed(retry, if (retryCount++ == 0) 600L else 2500L)
    }

    override fun onListenerDisconnected() {
        disconnect(reconnect = true)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        disconnect(reconnect = true)
        reader.shutdownNow()
        super.onDestroy()
    }

    internal fun disconnect(reconnect: Boolean = false) {
        if (!connected) return
        connected = false
        handler.removeCallbacksAndMessages(null)
        retryQueued = false
        suspendData()
        LiveFeed.clear(this, reconnect)
    }

    internal fun suspendData(retryAccess: Boolean = false) {
        generation++
        reading = false
        readAgain = false
        refreshSessions = false
        handler.removeCallbacks(retryNotices)
        handler.removeCallbacks(refreshNotices)
        handler.removeCallbacks(updateMedia)
        if (observingMedia) runCatching { mediaManager?.removeOnActiveSessionsChangedListener(sessionChanges) }
        observingMedia = false
        clearPlayers()
        noticePlayers = emptyMap()
        val changed = players.isNotEmpty() || badges.isNotEmpty() || sync.ready
        sync.reset()
        players = emptyMap()
        badges = emptyMap()
        mediaQueued = false
        queued = false
        if (changed) LiveFeed.changed()
        if (retryAccess) retrySnapshot()
        else {
            handler.removeCallbacks(retry)
            retryQueued = false
        }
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

    // Some players publish a valid MediaStyle token without appearing in
    // getActiveSessions(). Accept only the posting app's own personal session.
    @Suppress("DEPRECATION")
    private fun noticeController(s: StatusBarNotification): MediaController? = runCatching {
        val n = s.notification
        if (n.visibility == Notification.VISIBILITY_SECRET) return null
        val token = if (Build.VERSION.SDK_INT >= 33)
            n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        else n.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        if (token == null) return null
        val controller = noticePlayers[token] ?: MediaController(this, token)
        controller.takeIf { it.packageName == s.packageName }
    }.getOrNull()

    private var queued = false
    private val refreshNotices = Runnable {
        queued = false
        if (connected && LiveFeed.enabled(this)) readNotices(refreshPlayers = false)
    }
    private val retryNotices = Runnable {
        if (connected && !queued && LiveFeed.enabled(this)) readNotices(refreshPlayers = true)
    }

    private fun readNotices(refreshPlayers: Boolean) {
        queued = false
        handler.removeCallbacks(retryNotices)
        refreshSessions = refreshSessions || refreshPlayers
        if (reading) {
            readAgain = true
            return
        }
        reading = true
        val request = generation
        // The binder call can return a large parcel during a Home transition.
        // Keep at most one read in flight. Only the main thread may publish it.
        reader.execute {
            val active = runCatching { activeNotifications }.getOrNull()
            handler.post {
                if (request != generation || !connected) return@post
                reading = false
                if (!LiveFeed.enabled(this)) return@post
                val sessions = refreshSessions
                refreshSessions = false
                // Continuous progress updates must not starve publication.
                val again = readAgain
                readAgain = false
                applyNotices(active, sessions)
                if (again && request == generation) scheduleNotices()
            }
        }
    }

    private fun applyNotices(active: Array<out StatusBarNotification>?, refreshPlayers: Boolean) {
        val ranked = active != null && active.isEmpty() &&
            runCatching { currentRanking?.orderedKeys?.isNotEmpty() == true }.getOrDefault(false)
        val wasReady = sync.ready
        val result = sync.read(SystemClock.elapsedRealtime(), active?.size, ranked)
        if (wasReady != sync.ready) LiveFeed.changed()
        when (result) {
            NoticeSync.Result.RETRY_SOON, NoticeSync.Result.RETRY_LATER -> {
                handler.postDelayed(retryNotices, if (result == NoticeSync.Result.RETRY_SOON) 600L else 2500L)
                return
            }
            NoticeSync.Result.RECONNECT -> {
                if (badges.isNotEmpty()) {
                    badges = emptyMap()
                    LiveFeed.changed()
                }
                LiveFeed.recover(this)
                return
            }
            NoticeSync.Result.ACCEPT -> Unit
        }
        val user = Process.myUserHandle()
        val entries = active.orEmpty().asSequence()
            .filter { it.user == user && it.packageName != packageName }
            .sortedByDescending { it.postTime }
            .toList()
        val counts = entries.groupBy { it.packageName }
            .mapValues { (_, rows) -> Badge.from(rows.mapNotNull(::stat)) }
            .filterValues { it.count > 0 || it.progress != null }
        if (badges != counts) {
            badges = counts
            LiveFeed.changed()
        }
        val notices = entries.asSequence().mapNotNull(::noticeController)
            .distinctBy { it.sessionToken }.take(12).associateBy { it.sessionToken }
        if (refreshPlayers || notices.keys != noticePlayers.keys) {
            noticePlayers = notices
            queryPlayers()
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
        if (!connected) return
        val sessions = runCatching { mediaManager?.getActiveSessions(component) }.getOrNull()
        if (sessions == null || !observingMedia) retrySnapshot()
        bindPlayers(sessions.orEmpty())
    }

    private fun clearPlayers() {
        media.forEach { (controller, callback) -> runCatching { controller.unregisterCallback(callback) } }
        media.clear()
        metadataDirty.clear()
    }

    private fun bindPlayers(list: List<MediaController>) {
        clearPlayers()
        PlaybackRouting.sessions(list, noticePlayers.values) { it.sessionToken }.forEach { controller ->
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
