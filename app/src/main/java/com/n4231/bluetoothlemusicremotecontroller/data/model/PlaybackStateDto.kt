package com.n4231.bluetoothlemusicremotecontroller.data.model

import kotlinx.serialization.Serializable

@Serializable
data class PlaybackStateDto(
    val state: String = STATE_NONE,
    val positionMs: Long = 0L,
    val volume: Int = 0,
    val maxVolume: Int = 15,
    val timestamp: Long = 0L
) {
    val isPlaying: Boolean
        get() = state == STATE_PLAYING

    companion object {
        const val STATE_PLAYING = "playing"
        const val STATE_PAUSED = "paused"
        const val STATE_STOPPED = "stopped"
        const val STATE_NONE = "none"
    }
}
