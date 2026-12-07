package com.example.assistant

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/** Quiet, opt-in-by-OS-permission notification surface for companion nudges. */
object CompanionNudgeNotifier {
    private const val CHANNEL_ID = "smaranam_companion_nudges"
    private const val NOTIFICATION_ID = 4217

    fun show(context: Context, decision: CompanionDecision) {
        if (decision.intervention == CompanionIntervention.NONE) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Smaranam Companion",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Quiet, occasional reminders from the Smaranam companion"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }

        val (title, message) = when (decision.intervention) {
            CompanionIntervention.OFFER_BREAK -> Pair(
                "A gentle pause",
                "You've been studying for a while. Would a short break help?"
            )
            CompanionIntervention.GENTLE_REDIRECT -> Pair(
                "A gentle reminder",
                "Would you like to pause the entertainment and return to what matters?"
            )
            CompanionIntervention.PROTECTION_FOLLOW_UP -> Pair(
                "Smaranam protection",
                "Smaranam has protected you from content that may not be suitable."
            )
            CompanionIntervention.NONE -> return
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}
