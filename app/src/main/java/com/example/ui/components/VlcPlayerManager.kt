package com.example.ui.components

import android.content.Context
import android.net.Uri
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.ArrayList

class VlcPlayerManager(private val context: Context) {

    private var libVLC: LibVLC? = null
    var mediaPlayer: MediaPlayer? = null
        private set

    init {
        val options = ArrayList<String>().apply {
            add("--video-on-top")
            add("--no-drop-late-frames")
            add("--no-skip-frames")
            add("--rtsp-tcp") // Force TCP for RTSP stream stability
            add("-vvv")       // Verbose logging for debug
        }
        libVLC = LibVLC(context, options)
        mediaPlayer = MediaPlayer(libVLC)
    }

    fun attachView(videoLayout: VLCVideoLayout) {
        mediaPlayer?.let { player ->
            player.attachViews(videoLayout, null, true, false)
        }
    }

    fun detachView() {
        mediaPlayer?.detachViews()
    }

    fun play(url: String, startPositionMs: Long = 0L) {
        val lib = libVLC ?: return
        val player = mediaPlayer ?: return

        try {
            player.stop()

            val media = Media(lib, Uri.parse(url)).apply {
                addOption(":network-caching=5000") // 5s buffering for IPTV streams
                addOption(":clock-jitter=0")
                addOption(":clock-synchro=0")
                addOption(":http-reconnect=true")
                addOption(":http-user-agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            }

            player.media = media
            media.release()

            if (startPositionMs > 0) {
                player.time = startPositionMs
            }
            player.play()
        } catch (e: Exception) {
            android.util.Log.e("VlcPlayerManager", "Error preparing/playing VLC Media stream: $url", e)
        }
    }

    fun togglePlayPause(): Boolean {
        val player = mediaPlayer ?: return false
        if (player.isPlaying) {
            player.pause()
            return false
        } else {
            player.play()
            return true
        }
    }

    fun pause() {
        mediaPlayer?.pause()
    }

    fun play() {
        mediaPlayer?.play()
    }

    fun stop() {
        mediaPlayer?.stop()
    }

    fun seekTo(positionMs: Long) {
        mediaPlayer?.time = positionMs
    }

    fun getCurrentPosition(): Long {
        return mediaPlayer?.time ?: 0L
    }

    fun getDuration(): Long {
        return mediaPlayer?.length ?: 0L
    }

    fun setEventListener(listener: MediaPlayer.EventListener?) {
        mediaPlayer?.setEventListener(listener)
    }

    fun release() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.stop()
            }
            it.setEventListener(null)
            it.detachViews()
            it.release()
        }
        mediaPlayer = null

        libVLC?.release()
        libVLC = null
    }
}
