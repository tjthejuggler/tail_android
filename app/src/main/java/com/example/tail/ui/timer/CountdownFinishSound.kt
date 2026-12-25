package com.example.tail.ui.timer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import com.example.tail.R
import com.example.tail.data.CountdownEndAlert

private const val TAG = "CountdownSound"

/**
 * Plays the "Habit Timer" end alert — the sound of a "Habit Timer" countdown
 * reaching zero ([com.example.tail.widget.FloatingBubbleService.finishCountdown])
 * and the preview when an alert is picked in edit mode. Per habit:
 *
 *  - [CountdownEndAlert.DEFAULT] — the built-in short alert, in full.
 *  - [CountdownEndAlert.NONE] — silent.
 *  - [CountdownEndAlert.MP3] — the START of an MP3, for a share of it that
 *    scales with the countdown length ([countdownMp3PlayMillis]): the custom
 *    file of [mp3Uri], or the bundled default when there is none. A file
 *    shorter than its share simply ends early; an unreadable custom file
 *    falls back to the default one.
 *
 * One clip on the MEDIA stream — the volume the rocker changes and the user
 * actually sets; the alarm stream proved too quiet in practice. Fire-and-
 * forget, released on completion; a new alert replaces the one still playing.
 * Never throws; a failure just means silence.
 */
internal object CountdownFinishSound {

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var playing: MediaPlayer? = null
    private val stopPlaying = Runnable { playing?.let { stop(it) } }

    private fun stop(player: MediaPlayer) {
        mainHandler.removeCallbacks(stopPlaying)
        runCatching { player.stop() }
        runCatching { player.release() }
        if (playing === player) playing = null
    }

    fun play(context: Context, alert: CountdownEndAlert, mp3Uri: String?, lengthSeconds: Int) {
        val limitMillis = when (alert) {
            CountdownEndAlert.NONE -> return
            CountdownEndAlert.DEFAULT -> 0L
            CountdownEndAlert.MP3 -> countdownMp3PlayMillis(lengthSeconds)
        }
        if (limitMillis < 0L) return
        playing?.let { stop(it) }
        try {
            val am = context.getSystemService(AudioManager::class.java)
            if (am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return
            val custom = alert == CountdownEndAlert.MP3 && mp3Uri != null
            val started = if (custom) start(context, mp3Uri, limitMillis) else false
            if (!started && alert == CountdownEndAlert.MP3) start(context, null, limitMillis) // default MP3
        } catch (e: Exception) {
            Log.w(TAG, "Not played: ${e.message}")
        }
    }

    /** Starts [mp3Uri] (null = the bundled default MP3) and caps it at [limitMillis]; false when it could not start. */
    private fun start(context: Context, mp3Uri: String?, limitMillis: Long): Boolean {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attributes)
            if (mp3Uri != null) {
                player.setDataSource(context, Uri.parse(mp3Uri))
            } else {
                // Open the raw resource directly: a resource in a MediaPlayer
                // data source needs the AssetFileDescriptor form, not an R id.
                context.resources.openRawResourceFd(R.raw.hibidi_skibidi).use { afd ->
                    player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            }
            player.setOnCompletionListener { stop(it) }
            player.setOnErrorListener { mp, what, extra ->
                Log.w(TAG, "Playback failed ($what/$extra)")
                stop(mp)
                true
            }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            runCatching { player.release() }
            return false
        }
        playing = player
        if (limitMillis > 0L) mainHandler.postDelayed(stopPlaying, limitMillis)
        return true
    }

    /** Name shown for a picked MP3, or "default MP3" for [uri] null. Never throws. */
    fun mp3DisplayName(context: Context, uri: String?): String {
        if (uri == null) return "default MP3 (HibidiSkibidi)"
        return try {
            context.contentResolver.query(Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                ?: Uri.parse(uri).lastPathSegment
                ?: uri
        } catch (e: Exception) {
            uri
        }
    }
}
