package com.music.laya.ios

import kotlinx.coroutines.flow.MutableStateFlow

/** Native cookie installation completes before these UI events are published. No credentials here. */
object IosBrowserConnection {
    val revision = MutableStateFlow(0)
    val error = MutableStateFlow<String?>(null)
    private var youtubePending = false
    private var musicNotice = false
    var lastDestination: String = "music"; private set
    fun imported(service: String, destination: String) {
        if (service == "youtube") youtubePending = true
        lastDestination = destination
        musicNotice = destination == "music"
        error.value = null
        revision.value++
    }
    fun consumeYouTubeImport(): Boolean {
        val result = youtubePending
        youtubePending = false
        return result
    }
    fun failed(message: String) { error.value = message }
    fun consumeMusicNotice(): Boolean { val result=musicNotice;musicNotice=false;return result }
}
