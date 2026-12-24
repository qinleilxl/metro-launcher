package com.metrostart.launcher

fun main() {
    val video = "tv.danmaku.bili"
    val music = "com.android.music"
    val videoTile = "$video/.Main"
    val musicOwner = PlaybackRouting.owner("music", music, true)
    val videoOwner = PlaybackRouting.owner(videoTile, video, false)
    check(musicOwner == music && videoOwner == video)
    check(PlaybackRouting.owner("music", null, true) == null)
    check(PlaybackRouting.owner("music", "", true) == null)
    check(PlaybackRouting.owner("music", video, true) == video)
    check(PlaybackRouting.owner("web", video, true) == null)
    check(PlaybackRouting.owner("photo", video, true) == null)
    check(PlaybackRouting.owner(AppInstance.id(videoTile, 10), video, false) == null)
    check(PlaybackRouting.owner("music", "profile:10:$music", true) == null)
    val videoPlaying = PlaybackRouting.Candidate(video, true, "video A")
    val musicPaused = PlaybackRouting.Candidate(music, false, "song A")
    val videoPaused = videoPlaying.copy(playing = false)
    val musicPlaying = musicPaused.copy(playing = true, session = "song B")
    val fromNotification = videoPlaying.copy(session = "video notification")
    val duplicate = videoPlaying.copy(playing = false)
    fun sessions(active: List<PlaybackRouting.Candidate<String>>, vararg extra: PlaybackRouting.Candidate<String>) =
        PlaybackRouting.sessions(active, extra.toList()) { it.session }
    check(sessions(listOf(videoPlaying), duplicate, musicPaused) == listOf(videoPlaying, musicPaused))
    check(sessions(emptyList(), fromNotification) == listOf(fromNotification))
    check(sessions(listOf(musicPlaying), fromNotification, fromNotification) == listOf(musicPlaying, fromNotification))
    check(sessions(listOf(musicPlaying)) == listOf(musicPlaying))
    check(PlaybackRouting.select(sessions(listOf(videoPaused), fromNotification))[video] == fromNotification)
    fun route(vararg candidates: PlaybackRouting.Candidate<String>) =
        PlaybackRouting.select(candidates.toList())
    check(route(videoPlaying)[musicOwner] == null)
    check(route(musicPlaying)[videoOwner] == null)
    check(route()[musicOwner] == null)
    for (a in listOf(videoPlaying, videoPaused)) {
        for (b in listOf(musicPlaying, musicPaused)) {
            for (table in listOf(route(a, b), route(b, a))) {
                check(table[videoOwner] == a)
                check(table[musicOwner] == b)
            }
        }
    }
    check(route(musicPaused, videoPlaying, musicPlaying)[musicOwner] == musicPlaying)
    check(route(musicPlaying, musicPaused, videoPlaying)[musicOwner] == musicPlaying)
    check(route(videoPlaying, videoPlaying.copy(session = "video B"))[videoOwner] == videoPlaying)
    println("PASS: independent video/music playback, same-package priority, manual bindings and profile isolation.")
}
