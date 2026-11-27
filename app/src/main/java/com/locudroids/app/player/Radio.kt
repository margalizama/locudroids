package com.locudroids.app.player

import android.app.Notification
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.Log
import com.locudroids.app.ai.NotifText
import com.locudroids.app.ai.ShowCue
import com.locudroids.app.ai.ScriptLine
import com.locudroids.app.ai.Slot
import com.locudroids.app.data.AppData
import com.locudroids.app.data.DjSettings
import com.locudroids.app.data.RecentSet
import com.locudroids.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Las funciones de la app que viven fuera del reproductor: leer notificaciones y comentar otros reproductores.
 * Es una sola instancia por proceso; la arrancan la pantalla y el servicio de notificaciones (varias veces no hace daño).
 */
object Radio {
    private const val TAG = "Radio"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    @Volatile
    var settings: DjSettings = DjSettings()
        private set

    private lateinit var appContext: Context
    private lateinit var speaker: FlashSpeaker
    private lateinit var externalDj: ExternalDj
    private lateinit var rideMonitor: RideMonitor
    private lateinit var traffic: TrafficWatcher
    private val recent = RecentSet(windowMs = 90_000L)
    private var variant = 0

    @Synchronized
    fun start(context: Context) {
        if (started) {
            externalDj.refresh()
            return
        }
        started = true
        appContext = context.applicationContext
        val data = AppData.get(appContext)
        speaker = FlashSpeaker(appContext, scope, data.voice) { settings }
        externalDj = ExternalDj(appContext, scope, { settings }, speaker)
        RideState.restore(appContext)
        rideMonitor = RideMonitor(appContext, scope) { settings }
        traffic = TrafficWatcher(appContext, scope) { settings }
        val repo = SettingsRepository(appContext)
        scope.launch {
            repo.flow.collect {
                settings = it
                externalDj.refresh()
                rideMonitor.refresh()
                traffic.refresh()
            }
        }
    }

    fun refreshExternal() {
        if (started) externalDj.refresh()
    }

    /** Prueba de los avisos de tráfico desde Ajustes. */
    fun testTraffic(onResult: (String) -> Unit) {
        if (!started) {
            onResult("La app aún está arrancando; inténtalo de nuevo.")
            return
        }
        scope.launch { onResult(traffic.test()) }
    }

    /** Un aviso listo para leer (lo usan el tráfico y otras funciones). */
    fun say(who: String, text: String, label: String, useGemini: Boolean = false, stillValid: () -> Boolean = { true }) {
        if (!started) return
        val cue = ShowCue(Slot.INTRO, "flash", listOf(ScriptLine(who, null, text)))
        speaker.enqueue(Flash(cue, useGemini, label, stillValid))
    }

    fun announcerName(index: Int = 0): String =
        settings.announcers.getOrNull(index)?.name ?: settings.announcers.firstOrNull()?.name ?: "Locutor"

    // ---------------------------------------------------------------- notificaciones

    fun onNotification(context: Context, sbn: StatusBarNotification) {
        if (!started) start(context)
        val s = settings
        if (!s.notifEnabled || !s.djEnabled) return
        if (!RideState.allows(s, com.locudroids.app.ai.RideRules.MSG)) return
        val pkg = sbn.packageName
        if (pkg == context.packageName || pkg !in s.notifApps) return

        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing) return
        if (n.visibility == Notification.VISIBILITY_SECRET) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        if (!recent.firstTime("$pkg|$title|$text")) return
        if (s.notifOnlyHeadset && !headsetConnected(appContext)) return

        val app = appLabel(pkg)
        val line = NotifText.line(app, title, text, variant++) ?: return
        Log.d(TAG, "Leyendo notificación de $pkg")
        say(announcerName(0), line, "Notificación de $app", useGemini = s.notifUseGemini)
    }

    private fun appLabel(pkg: String): String = try {
        val pm = appContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    /** Hay audífonos, Bluetooth o USB conectados como salida de audio. */
    fun headsetConnected(context: Context): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val types = buildSet {
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            add(AudioDeviceInfo.TYPE_HEARING_AID)
            if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }
}
