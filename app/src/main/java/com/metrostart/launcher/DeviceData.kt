package com.metrostart.launcher

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CONTACTS
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** Personal-profile tile sources. Only settings are persisted. */
internal class DeviceData(val home: HomeActivity) {
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val resolver = home.applicationContext.contentResolver
    private var active = false
    private var closed = false

    private val photos = Source(740, READ_CONTACTS, "use.contactPhotos", Contacts.CONTENT_URI,
        PeopleContent()) { signal ->
        PeopleReader(resolver, signal, home.prefs.getBoolean("peopleFavorites", false), useInitials).read()
    }
    private val calendar = Source<Event?>(741, READ_CALENDAR, "use.calendarEvents", CalendarContract.CONTENT_URI,
        null, ::readEvent)

    val avatars: PeopleContent get() = photos.value
    // Older versions promised photo-only access. Do not silently start reading names.
    val useInitials get() = home.prefs.getBoolean("peopleInitials", false)
    fun setInitials(on: Boolean) {
        home.prefs.edit().putBoolean("peopleInitials", on).apply()
        if (photos.enabled() && photos.granted()) reloadAvatars()
        else if (on) manageContacts()
    }

    fun peopleStatus(): String {
        val data = avatars
        val favorites = home.prefs.getBoolean("peopleFavorites", false)
        return when {
            !photos.granted() -> tr("未获通讯录权限 · 点此授权")
            !photos.enabled() -> tr("已授权，头像未开启 · 点此开启")
            photos.loading && data.size == 0 -> tr("正在读取联系人头像…")
            photos.failed -> tr("读取失败 · 点此重试或检查权限")
            !data.hasContacts -> if (favorites) tr("没有收藏联系人 · 可关闭收藏筛选") else tr("未读到联系人 · 检查系统授权范围")
            data.namesFailed -> tr("{0} 张照片 · 首字读取失败", data.photos.size)
            data.photos.isEmpty() && data.unreadable -> tr("照片读取失败 · {0} 个首字", data.initials.size)
            data.photos.isEmpty() && data.initials.isNotEmpty() -> tr("未读到照片 · {0} 个首字", data.initials.size)
            data.photos.isEmpty() && useInitials -> tr("未读到照片或有效名字 · 点此重试")
            data.photos.isEmpty() -> if (favorites) tr("收藏中没有照片 · 可关闭筛选") else tr("未读到照片 · 可开启名字首字")
            data.initials.isNotEmpty() -> tr("{0} 张照片 · {1} 个首字", data.photos.size, data.initials.size)
            else -> tr("已读取 {0} 张照片", data.photos.size)
        }
    }
    private val event: Event? get() = calendar.value?.takeIf { it.until > System.currentTimeMillis() }
    val eventTitle: String get() = event?.title.orEmpty()
    val eventTime: String get() = event?.label.orEmpty()

    fun reloadAvatars() {
        if (closed) return
        photos.stop()
        if (active) photos.refresh()
    }

    fun manageContacts() {
        val detail = if (useInitials) tr("空位用其他联系人的名字首字补齐，仅在内存中保留首字。")
            else tr("当前只显示照片。可在人脉磁贴的「内容」中开启名字首字。")
        photos.manage(tr("人脉头像"), tr("人脉磁贴每次最多读取 {0} 位联系人，优先显示照片。", MAX_PEOPLE) +
            detail + tr("仅显示收藏联系人时，其他联系人不会出现在磁贴上。联系人搜索需单独开启。"),
            if (photos.enabled() && photos.granted()) ::reloadAvatars else null)
    }
    fun manageCalendar() = calendar.manage(tr("日历日程"),
        tr("开启后，Metro 会在宽日历磁贴上显示手机可见日历中正在进行或未来 30 天内最近一项日程的标题和时间。"))

    fun permissionsResult(request: Int) {
        if (closed) return
        val source = when (request) {
            740 -> photos
            741 -> calendar
            else -> return
        }
        source.enable(source.granted())
    }

    fun resume() {
        if (closed) return
        active = true
        photos.refresh()
        calendar.refresh()
    }

    fun pause() {
        active = false
        photos.stop()
        calendar.stop()
    }

    fun close() {
        closed = true
        pause()
        worker.shutdownNow()
    }

    private inner class Source<T>(
        val code: Int, val permission: String, val key: String, val uri: Uri,
        val empty: T, val read: (CancellationSignal) -> T
    ) {
        var value: T = empty
            private set
        private var signal: CancellationSignal? = null
        private var observing = false
        private val update = Runnable { refresh() }
        private val observer = object : ContentObserver(ui) {
            override fun onChange(selfChange: Boolean) {
                if (active && observing) later(500L)
            }
        }

        private fun later(delay: Long) {
            ui.removeCallbacks(update)
            ui.postDelayed(update, delay)
        }

        fun granted() = home.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        fun enabled() = home.prefs.getBoolean(key, false)
        val loading get() = signal != null
        var failed = false
            private set

        fun manage(title: String, detail: String, refreshNow: (() -> Unit)? = null) {
            val on = enabled() && granted()
            AlertDialog.Builder(home)
                .setTitle(title + if (on) tr(" · 已开启") else tr(" · 已关闭"))
                .setMessage(detail + tr("\n\n仅在本机内存中处理，不上传。关闭会清空磁贴数据。可在系统权限页撤销授权。"))
                .setPositiveButton(if (on) tr("关闭") else tr("开启")) { _, _ ->
                    if (on) enable(false)
                    else if (granted()) enable(true)
                    else runCatching { home.requestPermissions(arrayOf(permission), code) }
                        .onFailure { home.toast(tr("请在系统权限页授权后重试")) }
                }
                .setNeutralButton(tr("系统权限")) { _, _ ->
                    home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", home.packageName, null)))
                }
                .apply {
                    if (refreshNow == null) setNegativeButton(tr("取消"), null)
                    else setNegativeButton(tr("重新读取")) { _, _ -> refreshNow() }
                }
                .show()
        }

        fun enable(yes: Boolean) {
            home.prefs.edit().putBoolean(key, yes).apply()
            if (!yes) stop() else if (active) refresh()
            home.toast(if (yes) tr("已开启") else tr("已关闭，磁贴仅显示基础信息"))
        }

        fun stop() {
            ui.removeCallbacks(update)
            signal?.cancel()
            signal = null
            if (observing) runCatching { resolver.unregisterContentObserver(observer) }
            observing = false
            val changed = value != empty || failed
            failed = false
            value = empty
            if (!closed && (changed || code == 740)) home.invalidateFaces()
        }

        fun refresh() {
            if (!active || !enabled()) return
            if (!granted()) {
                home.prefs.edit().remove(key).apply()
                stop()
                return
            }
            if (!observing) observing = runCatching {
                resolver.registerContentObserver(uri, true, observer)
            }.isSuccess
            ui.removeCallbacks(update)
            signal?.cancel()
            val job = CancellationSignal()
            signal = job
            if (code == 740 && value == empty) home.invalidateFaces()
            worker.execute {
                if (job.isCanceled) return@execute
                val attempt = runCatching { read(job) }
                val result = attempt.getOrDefault(empty)
                ui.post {
                    if (signal !== job || !active || closed) return@post
                    signal = null
                    if (!granted() || !enabled()) {
                        stop()
                        return@post
                    }
                    failed = attempt.isFailure
                    value = result
                    home.invalidateFaces()
                    if (code == 741) {
                        val now = System.currentTimeMillis()
                        val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
                            .toInstant().toEpochMilli()
                        val next = (result as? Event)?.changeAt ?: midnight
                        later((minOf(next, midnight) - now + 100L).coerceIn(1000L, 900_000L))
                    } else if (!observing) later(900_000L)
                }
            }
        }
    }

    private data class Event(val title: String, val label: String, val until: Long, val changeAt: Long)

    private fun readEvent(signal: CancellationSignal): Event? {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = now.atZone(zone).toLocalDate()
        val limit = now.atZone(zone).plusDays(30).toInstant()
        val uri = Instances.CONTENT_URI.buildUpon().apply {
            // All-day dates are UTC midnights. Pad both ends before converting to local dates.
            ContentUris.appendId(this, now.minusSeconds(86400).toEpochMilli())
            ContentUris.appendId(this, limit.plusSeconds(86400).toEpochMilli())
        }.build()
        val where = "${Instances.VISIBLE}=1 AND " +
            "(${Instances.STATUS} IS NULL OR ${Instances.STATUS}!=${Instances.STATUS_CANCELED}) AND " +
            "(${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS}!=" +
            "${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED})"
        val columns = arrayOf(Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.TITLE)
        val clock = DateTimeFormatter.ofPattern("HH:mm", I18n.locale)
        var selected: Event? = null
        var bestRank = Int.MAX_VALUE
        var bestStart = Instant.MAX
        var nextStart = limit
        resolver.query(uri, columns, where, null, "${Instances.BEGIN} ASC", signal)?.use { cursor ->
            while (cursor.moveToNext()) {
                signal.throwIfCanceled()
                val allDay = cursor.getInt(2) != 0
                fun localInstant(column: Int): Instant {
                    val raw = Instant.ofEpochMilli(cursor.getLong(column))
                    return if (!allDay) raw else raw.atZone(ZoneOffset.UTC).toLocalDate()
                        .atStartOfDay(zone).toInstant()
                }
                val start = localInstant(0)
                val end = localInstant(1)
                if (end <= now || start > limit) continue
                val title = cursor.getString(3)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val ongoing = start <= now
                if (!ongoing && start < nextStart) nextStart = start
                // A multi-day holiday should not hide today's timed appointments.
                val rank = when {
                    !allDay && ongoing -> 0
                    !allDay && start.atZone(zone).toLocalDate() == today -> 1
                    ongoing -> 2
                    else -> 3
                }
                if (rank > bestRank || (rank == bestRank &&
                    (if (rank == 0) start <= bestStart else start >= bestStart))) continue
                val time = if (!allDay && ongoing) end else start
                val target = time.atZone(zone)
                val date = target.toLocalDate()
                val prefix = when {
                    date <= today -> ""
                    date == today.plusDays(1) -> tr("明天 ")
                    else -> tr("{0}月{1}日 ", date.monthValue, date.dayOfMonth)
                }
                val label = when {
                    allDay -> tr("{0}全天", prefix)
                    ongoing -> tr("至 {0}{1}", prefix, target.format(clock))
                    else -> prefix + target.format(clock)
                }
                bestRank = rank
                bestStart = start
                selected = Event(title.take(128), label, end.toEpochMilli(),
                    (if (ongoing) end else start).toEpochMilli())
            }
        }
        return selected?.let { it.copy(changeAt = minOf(it.changeAt, nextStart.toEpochMilli())) }
    }
}
