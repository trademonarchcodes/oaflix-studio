package com.devlyon.oaflixstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class OaflixStudioFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Thread { runCatching { StudioPushSync.register(applicationContext, token) } }.start()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data["app_id"] != "studio") return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val title = data["title"] ?: message.notification?.title ?: "Manifest Studio update"
        val body = data["body"] ?: message.notification?.body ?: "You have a new Studio update."
        val channelId = "oaflix_studio_updates_v2"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channelId, "Studio activity alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Heads-up alerts for Studio activity, creator and admin updates"
                }
            )
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("push_target_tab", data["target_tab"])
            putExtra("push_notification_id", data["notification_id"])
            putExtra("push_entity_type", data["entity_type"])
            putExtra("push_entity_id", data["entity_id"])
        }
        val pending = PendingIntent.getActivity(
            this, (data["notification_id"] ?: System.currentTimeMillis().toString()).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        OaflixNotificationArtwork.post(this, (data["notification_id"] ?: title).hashCode(), builder, body) {
            data["notification_image_url"]
        }
    }
}
