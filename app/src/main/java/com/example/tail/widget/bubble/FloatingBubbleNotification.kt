package com.example.tail.widget.bubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.tail.R
import com.example.tail.widget.FloatingBubbleService

/**
 * The floating bubble's foreground-service notification ("Tail Bubble", with
 * its "Remove Bubble" action → [FloatingBubbleService.ACTION_STOP_BUBBLE]) and
 * its channel — what lets [FloatingBubbleService] run as a foreground service
 * (`foregroundServiceType="specialUse"`, Android 14+).
 *
 * Extracted verbatim from the service (2026-12-21): `FloatingBubbleService.kt`
 * sits at its size-guardrail allowance, so new bubble code extracts rather
 * than adds. Behaviour is unchanged.
 */
internal object FloatingBubbleNotification {
    const val NOTIFICATION_ID = 9911
    private const val CHANNEL_ID = "tail_floating_bubble"

    /** Creates the channel (idempotent) and returns the ongoing notification for `startForeground`. */
    fun build(context: Context): Notification {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Floating Bubble",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shown while the Tail floating bubble is active"
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)

        val stopIntent = Intent(context, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_STOP_BUBBLE
        }
        val stopPendingIntent = PendingIntent.getService(
            context, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("Tail Bubble")
            .setContentText("Tap: start/stop timer · Long-press: open Tail · Drag to ✕ to dismiss")
            .setSmallIcon(R.drawable.ic_stat_tail)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Remove Bubble",
                    stopPendingIntent
                ).build()
            )
            .build()
    }
}
