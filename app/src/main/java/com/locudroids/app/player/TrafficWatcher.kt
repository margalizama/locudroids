package com.locudroids.app.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.locudroids.app.data.DjSettings
import com.locudroids.app.data.RecentSet
import com.locudroids.app.data.TrafficClient
import com.locudroids.app.data.TrafficLogic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Mientras hay un viaje (modo ruta con tráfico activo) consulta cada par de minutos los incidentes cercanos y por delante,
 * y el locutor avisa de los nuevos.
 */
class TrafficWatcher(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: () -> DjSettings,
) {
    private val client = TrafficClient()
    private val location = LocationServices.getFusedLocationProviderClient(context)
    private val announced = RecentSet(windowMs = 30 * 60_000L)
    private var job: Job? = null
    private var previous: Location? = null

    init {
        scope.launch { RideState.profile.collect { refresh() } }
    }

    fun refresh() {
        val shouldRun = RideState.trafficActive(settings())
        if (shouldRun && job?.isActive != true) {
            job = scope.launch { loop() }
        } else if (!shouldRun) {
            job?.cancel()
            job = null
            previous = null
        }
    }

    private suspend fun loop() {
        while (scope.isActive) {
            val s = settings()
            if (!RideState.trafficActive(s)) return
            var moving = false
            try {
                val loc = currentLocation()
                if (loc != null) {
                    moving = isMoving(loc)
                    val found = withContext(Dispatchers.IO) { client.incidents(s.tomtomKey, loc.latitude, loc.longitude) }
                    val bearing = bearingOf(loc)
                    previous = loc
                    val picks = TrafficLogic.pick(found, loc.latitude, loc.longitude, bearing, moving)
                    for (p in picks) {
                        if (!announced.firstTime(p.incident.id)) continue
                        val who = Radio.announcerName(0)
                        Radio.say(who, TrafficLogic.phrase(p.incident, p.distanceM), "Tráfico", useGemini = true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Consulta de tráfico fallida: ${e.message}")
            }
            delay(if (moving) MOVING_EVERY_MS else STILL_EVERY_MS)
        }
    }

    /** Una consulta suelta para probar desde Ajustes: devuelve qué encontró (y la dice en voz alta si hay algo). */
    suspend fun test(): String {
        val s = settings()
        if (s.tomtomKey.isBlank()) return "Falta la clave de TomTom."
        if (!hasLocationPermission()) return "Falta el permiso de ubicación."
        val loc = currentLocation() ?: return "No se pudo obtener la ubicación (¿está activado el GPS?)."
        val found = try {
            withContext(Dispatchers.IO) { client.incidents(s.tomtomKey, loc.latitude, loc.longitude) }
        } catch (e: Exception) {
            return "TomTom respondió con error: ${e.message?.take(120)}"
        }
        val near = TrafficLogic.pick(found, loc.latitude, loc.longitude, null, moving = false, aheadM = 4_000.0, max = 1)
        val relevant = found.count(TrafficLogic::relevant)
        val first = near.firstOrNull()
            ?: return "Conexión correcta: $relevant incidentes en la zona, ninguno a menos de 1 km."
        Radio.say(Radio.announcerName(0), TrafficLogic.phrase(first.incident, first.distanceM), "Tráfico (prueba)", useGemini = true)
        return "Conexión correcta: $relevant incidentes en la zona. Leyendo el más cercano."
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private suspend fun currentLocation(): Location? {
        if (!hasLocationPermission()) return null
        return suspendCancellableCoroutine { cont ->
            val token = CancellationTokenSource()
            cont.invokeOnCancellation { token.cancel() }
            try {
                location.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, token.token)
                    .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            } catch (e: SecurityException) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun isMoving(loc: Location): Boolean {
        if (loc.hasSpeed()) return loc.speed > MOVING_SPEED_MS
        val prev = previous ?: return false
        return loc.distanceTo(prev) > 150
    }

    private fun bearingOf(loc: Location): Double? {
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > MOVING_SPEED_MS) return loc.bearing.toDouble()
        val prev = previous ?: return null
        if (loc.distanceTo(prev) < 80) return null
        return TrafficLogic.bearingDeg(prev.latitude, prev.longitude, loc.latitude, loc.longitude)
    }

    private companion object {
        const val TAG = "TrafficWatcher"
        const val MOVING_EVERY_MS = 90_000L
        const val STILL_EVERY_MS = 180_000L
        const val MOVING_SPEED_MS = 2.0f
    }
}
