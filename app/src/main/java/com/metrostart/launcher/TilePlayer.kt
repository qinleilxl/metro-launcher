package com.metrostart.launcher

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState

/** One immutable session snapshot supplies the tile text, artwork and button targets. */
internal data class TilePlayer(
    val controller: MediaController,
    val playing: Boolean,
    private val actions: Long,
    val track: Track
) {
    class Track(data: MediaMetadata?) {
        private fun field(data: MediaMetadata?, key: String) = runCatching {
            data?.getString(key)?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        val title = field(data, MediaMetadata.METADATA_KEY_TITLE) ?: field(data, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = field(data, MediaMetadata.METADATA_KEY_ARTIST) ?: field(data, MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val song = title?.let { listOfNotNull(it, artist).joinToString(" · ") }
        val art = if (title == null) null else runCatching {
            (data?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: data?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: data?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.let { image ->
                val scale = 360f / maxOf(image.width, image.height)
                val scaled = if (scale >= 1f) image
                    else Bitmap.createScaledBitmap(image, maxOf(1, (image.width * scale).toInt()),
                        maxOf(1, (image.height * scale).toInt()), true)
                if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
            }
        }.getOrNull()
    }

    private fun mask(action: MusicAction) = when (action) {
        MusicAction.PREVIOUS -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
        MusicAction.NEXT -> PlaybackState.ACTION_SKIP_TO_NEXT
        MusicAction.TOGGLE -> PlaybackState.ACTION_PLAY_PAUSE or
            if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
    }

    fun supports(action: MusicAction) = actions and mask(action) != 0L

    fun send(context: Context, action: MusicAction): Boolean {
        if (!LiveFeed.enabled(context) || LiveFeed.player(controller.packageName) !== this) return false
        return runCatching {
            // A state callback can still be queued when the finger comes up.
            val state = controller.playbackState ?: return false
            if (state.state != (if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED) ||
                state.actions and mask(action) == 0L) return false
            val controls = controller.transportControls
            when (action) {
                MusicAction.PREVIOUS -> controls.skipToPrevious()
                MusicAction.NEXT -> controls.skipToNext()
                MusicAction.TOGGLE -> if (playing) controls.pause() else controls.play()
            }
            true
        }.getOrDefault(false)
    }
}
