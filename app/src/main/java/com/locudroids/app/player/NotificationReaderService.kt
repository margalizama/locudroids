package com.locudroids.app.player

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * El permiso de "acceso a notificaciones" de Android pasa por este servicio. Con él se leen las notificaciones
 * de las apps elegidas y se ve qué canción suena en otros reproductores. No guarda nada: solo lee y habla.
 */
class NotificationReaderService : NotificationListenerService() {

    override fun onListenerConnected() {
        Radio.start(applicationContext)
        Radio.refreshExternal()
    }

    override fun onListenerDisconnected() {
        // Android a veces lo desconecta; se pide volver a conectar.
        requestRebind(ComponentName(this, NotificationReaderService::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) Radio.onNotification(applicationContext, sbn)
    }
}
