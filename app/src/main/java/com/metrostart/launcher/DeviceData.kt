package com.metrostart.launcher

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CONTACTS
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.provider.ContactsContract
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** Personal-profile tile sources. Only the two opt-in switches are persisted. */
internal class DeviceData(val home: HomeActivity) {
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val resolver = home.applicationContext.contentResolver
    private var active = false
    private var closed = false

    private val photos = Source(740, READ_CONTACTS, "use.contactPhotos", Contacts.CONTENT_URI,
        emptyList<Bitmap>(), ::readAvatars)
    private val calendar = Source<Event?>(741, READ_CALENDAR, "use.calendarEvents", CalendarContract.CONTENT_URI,
        null, ::readEvent)

    val avatars: List<Bitmap> get() = photos.value
    private val event: Event? get() = calendar.value?.takeIf { it.until > System.currentTimeMillis() }
    val eventTitle: String get() = event?.title.orEmpty()
    val eventTime: String get() = event?.label.orEmpty()

    fun manageContacts() = photos.manage("人脉头像",
        "开启后，Metro 会读取手机通讯录中最多 12 位联系人的头像，在人脉磁贴上展示。不读取姓名或号码。")
    fun manageCalendar() = calendar.manage("日历日程",
        "开启后，Metro 会在宽日历磁贴上显示手机可见日历中正在进行或未来 30 天内最近一项日程的标题和时间。")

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
        private fun enabled() = home.prefs.getBoolean(key, false)

        fun manage(title: String, detail: String) {
            val on = enabled() && granted()
            AlertDialog.Builder(home)
                .setTitle(title + if (on) " · 已开启" else " · 已关闭")
                .setMessage(detail + "\n\n仅在本机内存中处理，不上传。关闭会清空磁贴数据。可在系统权限页撤销授权。")
                .setPositiveButton(if (on) "关闭" else "开启") { _, _ ->
                    if (on) enable(false)
                    else if (granted()) enable(true)
                    else runCatching { home.requestPermissions(arrayOf(permission), code) }
                        .onFailure { home.toast("请在系统权限页授权后重试") }
                }
                .setNeutralButton("系统权限") { _, _ ->
                    home.external(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", home.packageName, null)))
                }
                .setNegativeButton("取消", null)
                .show()
        }

        fun enable(yes: Boolean) {
            home.prefs.edit().putBoolean(key, yes).apply()
            if (!yes) stop() else if (active) refresh()
            home.toast(if (yes) "已开启" else "已关闭，磁贴仅显示基础信息")
        }

        fun stop() {
            ui.removeCallbacks(update)
            signal?.cancel()
            signal = null
            if (observing) runCatching { resolver.unregisterContentObserver(observer) }
            observing = false
            if (value != empty) {
                value = empty
                if (!closed) home.invalidateFaces()
            }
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
            worker.execute {
                if (job.isCanceled) return@execute
                val result = runCatching { read(job) }.getOrDefault(empty)
                ui.post {
                    if (signal !== job || !active || closed) return@post
                    signal = null
                    if (!granted() || !enabled()) {
                        stop()
                        return@post
                    }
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

    private fun readAvatars(signal: CancellationSignal): List<Bitmap> {
        val images = ArrayList<Bitmap>(12)
        val where = "${Contacts.PHOTO_ID} IS NOT NULL AND ${Contacts.IN_VISIBLE_GROUP}=1"
        val contacts = Contacts.CONTENT_URI.buildUpon()
            .appendQueryParameter(ContactsContract.LIMIT_PARAM_KEY, "12").build()
        resolver.query(contacts, arrayOf(Contacts.PHOTO_THUMBNAIL_URI), where, null,
            "${Contacts.STARRED} DESC, ${Contacts._ID} ASC", signal)?.use { cursor ->
            while (images.size < 12 && cursor.moveToNext()) {
                signal.throwIfCanceled()
                val uri = Uri.parse(cursor.getString(0) ?: continue)
                if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != ContactsContract.AUTHORITY) continue
                val photo = runCatching {
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }.getOrNull() ?: continue
                images.add(photo)
            }
        }
        return images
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
        val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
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
                    date == today.plusDays(1) -> "明天 "
                    else -> "${date.monthValue}月${date.dayOfMonth}日 "
                }
                val label = when {
                    allDay -> "${prefix}全天"
                    ongoing -> "至 ${prefix}${target.format(clock)}"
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
