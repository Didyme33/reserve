package com.didyme.reserve.store

import com.didyme.reserve.L
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.didyme.reserve.R
import com.didyme.reserve.Reserve
import com.didyme.reserve.ui.DownloadsActivity
import com.didyme.reserve.ui.Format

/**
 * Garde la file de téléchargement en vie, écran éteint ou app fermée, avec une notification qui
 * montre la progression. S'arrête seule quand la file est vide.
 */
class DownloadService : Service() {
    private val listener = { update() }
    private var last = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, L("Téléchargements", "Downloads"), NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(ID, build(L("Préparation…", "Preparing…"), 0, 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        Reserve.downloads(this).addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        update()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Reserve.downloads(this).removeListener(listener)
        super.onDestroy()
    }

    private fun update() {
        val jobs = Reserve.downloads(this).snapshot().filter { it.phase != Phase.FAILED }
        if (jobs.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val now = System.currentTimeMillis()
        if (now - last < 1000) return
        last = now
        val j = jobs.firstOrNull { it.phase == Phase.RUNNING || it.phase == Phase.VERIFYING } ?: jobs.first()
        val text = when (j.phase) {
            Phase.VERIFYING -> L("Vérification de l'empreinte", "Verifying the checksum")
            Phase.WAITING_WIFI -> L("En attente du Wi-Fi", "Waiting for Wi-Fi")
            Phase.WAITING_NETWORK -> L("En attente du réseau", "Waiting for the network")
            Phase.RUNNING -> "${Format.size(j.done)} sur ${Format.size(j.model.sizeBytes)}" + if (j.speed > 0) " · ${Format.size(j.speed.toLong())}/s" else ""
            else -> L("En attente", "Waiting")
        }
        val title = if (jobs.size > 1) "${j.model.title} (+${jobs.size - 1})" else j.model.title
        getSystemService(NotificationManager::class.java).notify(ID, build(title + " · " + text, j.done, j.model.sizeBytes))
    }

    private fun build(text: String, done: Long, total: Long): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, DownloadsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(L("Réserve télécharge", "Réserve is downloading"))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .apply { if (total > 0) setProgress(1000, (done * 1000 / total).toInt(), false) }
            .build()
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val ID = 1
    }
}
