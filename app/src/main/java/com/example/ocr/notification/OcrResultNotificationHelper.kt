package com.example.ocr.notification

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
import com.example.ocr.R
import com.example.ocr.receiver.OcrNotificationActionReceiver
import com.example.ocr.ui.OcrResultActivity

object OcrResultNotificationHelper {

    private const val CHANNEL_ID = "ocr_results"
    const val EXTRA_NOTIFICATION_TEXT = "extra_notification_text"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val ACTION_COPY_RESULT = "com.example.ocr.action.COPY_RESULT"

    fun showRecognitionResult(
        context: Context,
        text: String,
        engineName: String,
    ): Boolean {
        if (!canPostNotifications(context) || text.isBlank()) {
            return false
        }

        createNotificationChannel(context)

        val notificationId = ((System.currentTimeMillis() / 1000L) % Int.MAX_VALUE).toInt()
        val openIntent = OcrResultActivity.createIntent(
            context = context,
            text = text,
            engineName = engineName,
        )
        val openPendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val copyIntent = Intent(context, OcrNotificationActionReceiver::class.java).apply {
            action = ACTION_COPY_RESULT
            putExtra(EXTRA_NOTIFICATION_TEXT, text)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        val copyPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId + 1,
            copyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val singleLinePreview = text
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle(context.getString(R.string.ocr_result_notification_title))
            .setContentText(singleLinePreview.take(72))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(text.take(4000))
                    .setSummaryText(engineName.takeIf { it.isNotBlank() })
            )
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .addAction(
                android.R.drawable.ic_menu_save,
                context.getString(R.string.ocr_result_notification_action_copy),
                copyPendingIntent,
            )
            .addAction(
                android.R.drawable.ic_menu_view,
                context.getString(R.string.ocr_result_notification_action_view),
                openPendingIntent,
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!permissionGranted) {
                return false
            }
        }

        return try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        val permissionGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return permissionGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.ocr_result_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        )
        channel.description = context.getString(R.string.ocr_result_notification_title)
        notificationManager.createNotificationChannel(channel)
    }
}
