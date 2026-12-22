package com.example.tail.ui.timer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import com.example.tail.R
import com.example.tail.data.CountdownFinishSound

private const val TAG = "CountdownSound"

/**
 * Plays the "Habit Timer" end sound — the alert of a "Habit Timer" countdown
 * reaching zero ([com.example.tail.widget.FloatingBubbleService.finishCountdown])
 * and the preview when a sound is picked in Settings.
 *
 * One short local clip on the MEDIA stream — the volume the rocker changes
 * and the user actually sets; the alarm stream proved too quiet in practice
 * and a file can only be made louder by distorting it. Fire-and-forget,
 * released on completion. Never throws; a failure just means silence.
 */
internal object CountdownFinishSound {

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Raw resource of each non-silent sound, by lower-cased enum name. */
    private fun resIdOf(sound: CountdownFinishSound): Int = when (sound) {
        CountdownFinishSound.SKIBIDI -> R.raw.skibidi_alert
        CountdownFinishSound.NONE -> 0
    }

    fun play(context: Context, sound: CountdownFinishSound) {
        val resId = resIdOf(sound)
        if (resId == 0) return
        try {
            val am = context.getSystemService(AudioManager::class.java)
            if (am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return
            val player = MediaPlayer()
            player.setAudioAttributes(attributes)
            // Open the raw resource directly: a resource in a MediaPlayer
            // data source needs the AssetFileDescriptor form, not an R id.
            context.resources.openRawResourceFd(resId).use { afd ->
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            player.setOnCompletionListener { it.release() }
            player.setOnErrorListener { mp, what, extra ->
                Log.w(TAG, "Playback failed ($what/$extra)")
                mp.release()
                true
            }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            Log.w(TAG, "Not played: ${e.message}")
        }
    }
}
