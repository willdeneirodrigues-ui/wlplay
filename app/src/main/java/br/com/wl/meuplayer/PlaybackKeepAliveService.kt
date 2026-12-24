package br.com.wl.meuplayer

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * Mantém o processo em primeiro plano enquanto o player toca.
 * O áudio continua no MediaPlayer mantido pela Activity/processo.
 */
class PlaybackKeepAliveService : Service() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("wl_player_playback", "Reprodução de música", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val pending = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, "wl_player_playback")
        else
            Notification.Builder(this)
        startForeground(41, notification.setContentTitle("Meu Player Pessoal")
            .setContentText("Reprodução de MP3 em andamento")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pending).setOngoing(true).build())
        return START_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
