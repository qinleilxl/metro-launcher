package com.metrostart.launcher

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import java.io.InputStream

internal data class PeopleContent(
    val photos: List<Bitmap> = emptyList(),
    val initials: List<String> = emptyList(),
    val hasContacts: Boolean = false,
    val unreadable: Boolean = false,
    val namesFailed: Boolean = false
) {
    val size get() = photos.size + initials.size
}

/** One foreground refresh. Contact ids and names never leave the worker. */
internal class PeopleReader(private val resolver: ContentResolver, private val signal: CancellationSignal,
                            private val favorites: Boolean, private val useInitials: Boolean) {
    private val photos = linkedMapOf<Long, Bitmap>()
    private val eligible = HashSet<Long>()
    private val initials = ArrayList<String>()
    private var unreadable = false

    fun read(): PeopleContent {
        val columns = arrayOf(Contacts._ID, Contacts.PHOTO_THUMBNAIL_URI, Contacts.PHOTO_URI, Contacts.PHOTO_ID)
        // A local/SIM contact may not belong to any group. A URI alone is also
        // sufficient: some providers never expose an aggregate photo id.
        if (tryRead { readContacts(columns) } == null) {
            // A few providers reject optional projections. Keep the system's
            // favorites filter and match the remaining photos by contact id.
            readContacts(arrayOf(Contacts._ID))
        }
        if (photos.size < MAX_PEOPLE && photos.size < eligible.size) {
            // A raw Photo row is also useful when the aggregate columns are empty.
            tryRead { readPhotoRows() }
        }
        val needNames = useInitials && photos.size < MAX_PEOPLE && photos.size < eligible.size
        val namesFailed = needNames && tryRead { readInitials() } == null
        return PeopleContent(photos.values.toList(), initials, eligible.isNotEmpty(), unreadable, namesFailed)
    }

    private fun readContacts(columns: Array<String>) {
        contacts(columns).use { c ->
            while (photos.size < MAX_PEOPLE && c.moveToNext()) {
                signal.throwIfCanceled()
                val id = c.getLong(0)
                eligible.add(id)
                if (columns.size == 1 || (c.isNull(1) && c.isNull(2) && c.isNull(3))) continue
                val image = photo(id, c.getString(2), c.getString(1))
                if (image != null) photos[id] = image else unreadable = true
            }
        }
    }

    private fun readInitials() {
        contacts(arrayOf(Contacts._ID, Contacts.DISPLAY_NAME_PRIMARY)).use { c ->
            while (photos.size + initials.size < MAX_PEOPLE && c.moveToNext()) {
                signal.throwIfCanceled()
                val id = c.getLong(0)
                if (id in eligible && id !in photos) {
                    contactInitial(c.getString(1))?.let { initials.add(it) }
                }
            }
        }
    }

    private fun contacts(columns: Array<String>): Cursor {
        val where = if (favorites) "${Contacts.STARRED}=1" else null
        fun query(sort: String?) = resolver.query(Contacts.CONTENT_URI, columns, where, null, sort, signal)
        return tryRead { query("${Contacts.STARRED} DESC, ${Contacts._ID} ASC") }
            ?: checkNotNull(query(null))
    }

    private fun readPhotoRows() {
        val fields = arrayOf(Data.CONTACT_ID, Photo.PHOTO)
        val where = "${Data.MIMETYPE}=?" + if (favorites) " AND ${Data.STARRED}=1" else ""
        resolver.query(Data.CONTENT_URI, fields, where, arrayOf(Photo.CONTENT_ITEM_TYPE),
            "${Data.IS_SUPER_PRIMARY} DESC", signal)?.use { c ->
            while (photos.size < MAX_PEOPLE && c.moveToNext()) {
                signal.throwIfCanceled()
                val id = c.getLong(0)
                if (id !in eligible || id in photos) continue
                if (c.isNull(1)) {
                    photo(id, null, null)?.let { photos[id] = it }
                    continue
                }
                val bitmap = tryRead {
                    val data = c.getBlob(1)
                    decode { data.inputStream() }
                }
                if (bitmap != null) photos[id] = bitmap else unreadable = true
            }
        }
    }

    private fun photo(id: Long, full: String?, thumb: String?): Bitmap? {
        for (source in listOfNotNull(full, thumb).distinct()) {
            val uri = Uri.parse(source)
            if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority != ContactsContract.AUTHORITY) continue
            tryRead { decode { resolver.openInputStream(uri) } }?.let { return it }
        }
        val contact = ContentUris.withAppendedId(Contacts.CONTENT_URI, id)
        return tryRead { decode { Contacts.openContactPhotoInputStream(resolver, contact, true) } }
            ?: tryRead { decode { Contacts.openContactPhotoInputStream(resolver, contact, false) } }
    }

    private inline fun <T> tryRead(block: () -> T?): T? {
        signal.throwIfCanceled()
        return try { block() } catch (e: Exception) {
            signal.throwIfCanceled()
            null
        }
    }

    private inline fun decode(open: () -> InputStream?): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, opts) }
        val edge = maxOf(opts.outWidth, opts.outHeight)
        if (edge !in 1..65536) return null
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        // Keep 200 square ARGB thumbnails within about 50 MiB per refresh.
        while (edge > 256 * opts.inSampleSize) opts.inSampleSize *= 2
        signal.throwIfCanceled()
        return open()?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
