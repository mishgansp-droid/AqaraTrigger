package ru.aqara.trigger

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri

object SoundPlayer {
    private var player: MediaPlayer? = null
    @Synchronized fun play(context: Context, uri: Uri, repeat: Boolean) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(context, uri)
                isLooping = repeat
                setOnPreparedListener { it.start() }
                setOnErrorListener { mp, _, _ -> mp.release(); if (player === mp) player = null; true }
                prepareAsync()
            }
        } catch (_: Exception) { player?.release(); player = null }
    }
    @Synchronized fun stop() { player?.stop(); player?.release(); player = null }
}
