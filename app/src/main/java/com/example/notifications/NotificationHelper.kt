package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.ChangeType
import com.example.data.local.ScheduleChangeEntity

object NotificationHelper {

    const val CHANNEL_CHANGES_ID = "ed_schedule_changes"
    const val CHANNEL_STATUS_ID = "ed_sync_alerts"
    const val EXTRA_OPEN_TAB = "open_tab"
    const val TAB_ALERTS = "alerts"

    private const val NOTIFICATION_ID_CHANGES_BASE = 4100
    private const val NOTIFICATION_ID_REAUTH = 4201
    private const val NOTIFICATION_ID_TEST = 4299

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return

            val changesChannel = NotificationChannel(
                CHANNEL_CHANGES_ID,
                context.getString(R.string.notif_channel_changes_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_changes_desc)
                enableVibration(true)
                enableLights(true)
            }

            val statusChannel = NotificationChannel(
                CHANNEL_STATUS_ID,
                context.getString(R.string.notif_channel_status_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_status_desc)
            }

            manager.createNotificationChannel(changesChannel)
            manager.createNotificationChannel(statusChannel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun notifyScheduleChanges(
        context: Context,
        eleveName: String,
        changes: List<ScheduleChangeEntity>
    ) {
        if (changes.isEmpty() || !hasNotificationPermission(context)) return
        createChannels(context)

        val pendingIntent = createAlertsPendingIntent(context)
        val first = changes.first()

        val builder = NotificationCompat.Builder(context, CHANNEL_CHANGES_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (changes.size == 1) {
            val titlePrefix = when (first.changeType) {
                ChangeType.CANCELLED -> "Cours annulé"
                ChangeType.REINSTATED -> "Cours rétabli"
                ChangeType.TIME_CHANGED -> "Horaire modifié"
                ChangeType.ROOM_CHANGED -> "Changement de salle"
                ChangeType.TEACHER_CHANGED -> "Remplacement / Professeur"
                ChangeType.ADDED -> "Nouveau cours ajouté"
                ChangeType.MODIFIED_FLAG -> "Emploi du temps modifié"
            }
            val title = if (eleveName.isNotBlank()) "$titlePrefix • $eleveName" else titlePrefix
            val body = "${first.subject} — ${first.details}"

            builder
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText("${first.summary}\n${first.details}"))
        } else {
            val title = if (eleveName.isNotBlank()) {
                "${changes.size} changements détectés • $eleveName"
            } else {
                "${changes.size} changements d'emploi du temps"
            }
            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle(title)
            changes.take(5).forEach { change ->
                inboxStyle.addLine("• ${change.summary} (${change.startTime})")
            }
            if (changes.size > 5) {
                inboxStyle.setSummaryText("+ ${changes.size - 5} autre(s) changement(s)")
            }

            builder
                .setContentTitle(title)
                .setContentText(first.summary)
                .setStyle(inboxStyle)
                .setNumber(changes.size)
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID_CHANGES_BASE + (System.currentTimeMillis() % 500).toInt(),
                builder.build()
            )
        }
    }

    fun notifyReauthNeeded(context: Context) {
        if (!hasNotificationPermission(context)) return
        createChannels(context)

        val builder = NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Vérification EcoleDirecte requise")
            .setContentText("Ouvrez EdAlerte pour valider la question de sécurité et reprendre la surveillance.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "EcoleDirecte demande une nouvelle validation de sécurité (QCM). Ouvrez EdAlerte pour vous reconnecter."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(createAlertsPendingIntent(context))

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_REAUTH, builder.build())
        }
    }

    fun notifyTestAlert(context: Context, eleveName: String? = null) {
        if (!hasNotificationPermission(context)) return
        createChannels(context)

        val target = eleveName?.takeIf { it.isNotBlank() } ?: "Votre enfant"
        val builder = NotificationCompat.Builder(context, CHANNEL_CHANGES_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Test d'alerte • $target")
            .setContentText("Exemple : Cours annulé • Mathématiques (08:00–09:00)")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Les notifications fonctionnent correctement. Dès qu'un cours est annulé, déplacé ou change de salle, vous recevrez une alerte similaire."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(createAlertsPendingIntent(context))

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_TEST, builder.build())
        }
    }

    private fun createAlertsPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_TAB, TAB_ALERTS)
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
