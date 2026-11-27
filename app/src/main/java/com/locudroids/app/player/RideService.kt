package com.locudroids.app.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.locudroids.app.MainActivity
import com.locudroids.app.ai.RideProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano del modo ruta: mantiene vivo el proceso y con permiso de ubicación mientras dura el viaje,
 * para que lleguen los avisos de tráfico. Se apaga solo unos minutos después de que termina el viaje.
 */
class RideService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            RideState.snooze(SNOOZE_MINUTES)
            stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        try {
            val notification = buildNotification(RideState.profile.value)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Sin permiso de ubicación (o Android lo impide): no se puede mantener el servicio.
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        Radio.start(applicationContext)
        scope.launch {
            RideState.profile.collectLatest { profile ->
                if (profile == RideProfile.NONE) {
                    delay(IDLE_STOP_MS)
                    stopSelf()
                } else {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(profile))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(profile: RideProfile): android.app.Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Modo ruta", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RideService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (profile == RideProfile.NONE) "Modo ruta" else "Modo ruta: ${profile.label}"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText("Avisos de tráfico activos")
            .setContentIntent(open)
            .addAction(0, "Detener 30 min", stop)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "ride"
        const val NOTIFICATION_ID = 42
        const val ACTION_STOP = "locudroids.RIDE_STOP"
        const val IDLE_STOP_MS = 3 * 60_000L
        const val SNOOZE_MINUTES = 30
    }
}
