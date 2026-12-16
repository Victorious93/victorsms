package com.victorious.sms.matrix

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.victorious.sms.R

/** "Keep chats connected in the background" (off by default). Stored on this phone only. */
object MatrixBackground {
    private const val PREFS = "matrix_background"
    private const val KEY = "keep_connected"
    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        val i = Intent(context, MatrixSyncService::class.java)
        if (on) runCatching { context.startForegroundService(i) } else context.stopService(i)
    }
}

/**
 * Keeps the Matrix sync running while the app is closed, so new chat alerts still arrive. A foreground service with a
 * quiet, permanent notification; it uses battery and data. Only runs when the owner turned it on.
 */
class MatrixSyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MatrixBackground.enabled(this)) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.matrix_sync_channel), NotificationManager.IMPORTANCE_MIN))
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_sms_alert)
            .setContentTitle(getString(R.string.matrix_sync_title)).setContentText(getString(R.string.matrix_sync_text))
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
        Thread { runCatching { kotlinx.coroutines.runBlocking { MatrixManager.get(this@MatrixSyncService).restoreAll() } } }.start()
        return START_STICKY
    }

    private companion object {
        const val CHANNEL = "matrix_sync"
        const val NOTIFICATION_ID = 7
    }
}

/** Starts the background connection again after a reboot or an app update, only if the owner turned it on. */
class MatrixSyncBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (MatrixBackground.enabled(context)) runCatching { context.startForegroundService(Intent(context, MatrixSyncService::class.java)) }
    }
}
