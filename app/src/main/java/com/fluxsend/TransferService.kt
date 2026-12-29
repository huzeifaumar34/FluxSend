package com.fluxsend

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.*

private const val CHANNEL = "transfer"
private const val DONE_CHANNEL = "done"
private const val ONGOING = 1
private const val RESULT = 2
private const val CANCEL = "com.fluxsend.CANCEL"

/** Mantém o app vivo, com o Wi-Fi e o processador acordados, enquanto há transferência. */
class TransferService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val manager get() = getSystemService(NotificationManager::class.java)

    private val tick = object : Runnable {
        override fun run() {
            if (Session.active) {
                manager.notify(ONGOING, ongoing())
                handler.postDelayed(this, 1000)
            } else finish()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Transferência em curso", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(
            NotificationChannel(DONE_CHANNEL, "Transferência concluída", NotificationManager.IMPORTANCE_DEFAULT))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fluxsend:transfer")
            .apply { acquire(3 * 60 * 60 * 1000L) }
        @Suppress("DEPRECATION")
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fluxsend:transfer")
            .apply { acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground vem sempre primeiro: o Android exige, mesmo se já vamos parar
        startForeground(ONGOING, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (intent?.action == CANCEL) Session.reset()
        manager.cancel(RESULT)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 500)
        return START_NOT_STICKY
    }

    private fun open() = PendingIntent.getActivity(this, 0,
        packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(): Notification {
        val p = Session.progress
        val cancel = PendingIntent.getService(this, 1,
            Intent(this, TransferService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bolt)
            .setContentTitle(if (p == null) "FluxSend: à espera" else
                "%d%% · %.1f MB/s".format((p.fraction * 100).toInt(), p.speed))
            .setContentText(p?.let { "${it.index} de ${it.count}: ${it.name}" } ?: Session.status)
            .apply { if (p != null) setProgress(100, (p.fraction * 100).toInt(), false) }
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open())
            .addAction(Notification.Action.Builder(null, "Cancelar", cancel).build())
            .build()
    }

    private fun finish() {
        val end = Session.outcome
        if (end != null && !Session.visible) manager.notify(RESULT,
            Notification.Builder(this, DONE_CHANNEL).setSmallIcon(R.drawable.ic_bolt)
                .setContentTitle(end.title).setContentText(end.detail)
                .setContentIntent(open()).setAutoCancel(true).build())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        wake?.let { if (it.isHeld) it.release() }
        wifi?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
