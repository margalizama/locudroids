package com.locudroids.app.player

import android.content.Context
import com.locudroids.app.ai.Motion
import com.locudroids.app.ai.RideProfile
import com.locudroids.app.ai.RideRules
import com.locudroids.app.data.DjSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** En qué modo de ruta está el teléfono ahora (bici, moto, auto, ninguno). Mismo proceso para pantalla y servicios. */
object RideState {
    private val _motion = MutableStateFlow(Motion.OTHER)
    val motion: StateFlow<Motion> = _motion.asStateFlow()

    private val _motoConnected = MutableStateFlow(false)
    private val _manual = MutableStateFlow(-1)

    private val _profile = MutableStateFlow(RideProfile.NONE)
    val profile: StateFlow<RideProfile> = _profile.asStateFlow()

    @Volatile
    private var snoozeUntil = 0L

    /** Lo último que detectó Android se guarda: el proceso puede morir entre una transición y otra. */
    fun restore(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MOTION, 0)
        _motion.value = Motion.entries.getOrElse(saved) { Motion.OTHER }
        recompute()
    }

    fun setMotion(context: Context, motion: Motion) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MOTION, motion.ordinal).apply()
        _motion.value = motion
        recompute()
    }

    fun setMotoConnected(value: Boolean) {
        if (_motoConnected.value == value) return
        _motoConnected.value = value
        recompute()
    }

    fun setManual(value: Int) {
        if (_manual.value == value) return
        _manual.value = value
        recompute()
    }

    /** El usuario cerró el aviso del modo ruta: se apaga por [minutes] minutos. */
    fun snooze(minutes: Int) {
        snoozeUntil = System.currentTimeMillis() + minutes * 60_000L
        recompute()
    }

    private fun recompute() {
        _profile.value = if (System.currentTimeMillis() < snoozeUntil) {
            RideProfile.NONE
        } else {
            RideRules.resolve(_manual.value, _motion.value, _motoConnected.value)
        }
    }

    fun rulesOf(s: DjSettings, profile: RideProfile): Int = when (profile) {
        RideProfile.BIKE -> s.bikeRules
        RideProfile.MOTO -> s.motoRules
        RideProfile.CAR -> s.carRules
        RideProfile.NONE -> 0
    }

    /** ¿Se permite este tipo de aviso ([RideRules.MSG]...) en el modo actual? Sin modo, siempre. */
    fun allows(s: DjSettings, bit: Int): Boolean {
        val p = _profile.value
        return p == RideProfile.NONE || RideRules.has(rulesOf(s, p), bit)
    }

    /** Los avisos de tráfico solo se dan dentro de un modo de ruta que los tenga activos. */
    fun trafficActive(s: DjSettings): Boolean {
        val p = _profile.value
        return s.trafficEnabled && s.tomtomKey.isNotBlank() && p != RideProfile.NONE &&
            RideRules.has(rulesOf(s, p), RideRules.TRAFFIC)
    }

    /** Con "locutor breve" en el modo actual, el nivel baja como máximo a 2 (Suave). */
    fun levelFor(s: DjSettings): Int {
        val p = _profile.value
        val short = p != RideProfile.NONE && RideRules.has(rulesOf(s, p), RideRules.SHORT)
        return if (short) minOf(s.level, 2) else s.level
    }

    private const val PREFS = "ride_state"
    private const val KEY_MOTION = "motion"
}
