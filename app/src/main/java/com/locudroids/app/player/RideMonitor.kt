package com.locudroids.app.player

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.DetectedActivity
import com.locudroids.app.ai.RideProfile
import com.locudroids.app.data.DjSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Mantiene al día el modo de ruta: pide a Google Play Services los cambios de actividad (bici / vehículo),
 * vigila si el casco o intercomunicador de moto está conectado, y arranca el servicio de ruta cuando empieza un viaje.
 */
class RideMonitor(
    private val context: Context,
    scope: CoroutineScope,
    private val settings: () -> DjSettings,
) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var transitionsRequested = false
    private var deviceCallbackSet = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = checkMoto()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = checkMoto()
    }

    init {
        scope.launch {
            RideState.profile.collect { profile ->
                val s = settings()
                if (profile != RideProfile.NONE && RideState.trafficActive(s)) startService()
            }
        }
    }

    fun refresh() {
        val s = settings()
        RideState.setManual(s.rideManual)

        if (!deviceCallbackSet && s.motoDevices.isNotEmpty()) {
            audio.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
            deviceCallbackSet = true
        }
        checkMoto()

        val want = s.rideEnabled && activityPermission()
        if (want && !transitionsRequested) requestTransitions() else if (!want && transitionsRequested) removeTransitions()
    }

    private fun checkMoto() {
        val addresses = settings().motoDevices.map { it.substringBefore('|').uppercase() }.toSet()
        val connected = Build.VERSION.SDK_INT >= 28 && addresses.isNotEmpty() &&
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.address.uppercase() in addresses }
        RideState.setMotoConnected(connected)
    }

    private fun activityPermission(): Boolean =
        Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun pendingIntent(): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, 0, Intent(context, ActivityReceiver::class.java), flags)
    }

    private fun requestTransitions() {
        val list = listOf(DetectedActivity.IN_VEHICLE, DetectedActivity.ON_BICYCLE).flatMap { type ->
            listOf(ActivityTransition.ACTIVITY_TRANSITION_ENTER, ActivityTransition.ACTIVITY_TRANSITION_EXIT).map { t ->
                ActivityTransition.Builder().setActivityType(type).setActivityTransition(t).build()
            }
        }
        try {
            ActivityRecognition.getClient(context)
                .requestActivityTransitionUpdates(ActivityTransitionRequest(list), pendingIntent())
                .addOnSuccessListener { transitionsRequested = true }
                .addOnFailureListener { Log.w(TAG, "No se pudo pedir la detección de actividad: ${it.message}") }
        } catch (e: Exception) {
            Log.w(TAG, "Detección de actividad no disponible: ${e.message}")
        }
    }

    private fun removeTransitions() {
        try {
            ActivityRecognition.getClient(context).removeActivityTransitionUpdates(pendingIntent())
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo quitar la detección: ${e.message}")
        }
        transitionsRequested = false
        RideState.setMotion(context, com.locudroids.app.ai.Motion.OTHER)
    }

    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, RideService::class.java))
        } catch (e: Exception) {
            // Android 12+ no deja arrancar servicios en primer plano desde el fondo en algunos casos: no pasa nada.
            Log.w(TAG, "No se pudo iniciar el servicio de ruta: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "RideMonitor"
    }
}
