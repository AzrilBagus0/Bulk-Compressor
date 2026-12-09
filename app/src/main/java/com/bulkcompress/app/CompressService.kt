package com.bulkcompress.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/** Keeps the process alive while compressing, even with the screen off. */
class CompressService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build(this, "Compressing...")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, n)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 1
        private const val CH = "compress"

        private fun build(ctx: Context, text: String): Notification {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    NotificationChannel(CH, "Compression", NotificationManager.IMPORTANCE_LOW)
                )
            }
            return Notification.Builder(ctx, CH)
                .setContentTitle("Bulk Compressor")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .build()
        }

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, CompressService::class.java))
        }

        fun update(ctx: Context, text: String) {
            ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, text))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, CompressService::class.java))
        }
    }
}
