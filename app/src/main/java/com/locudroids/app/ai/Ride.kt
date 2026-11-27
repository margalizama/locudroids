package com.locudroids.app.ai

/** Lo que se detectó que hace el teléfono (según Android). */
enum class Motion { OTHER, VEHICLE, BICYCLE }

/** Modo de ruta: cambia qué avisos se dan. */
enum class RideProfile(val label: String) {
    NONE("Ninguno"),
    BIKE("Bici"),
    MOTO("Moto"),
    CAR("Auto"),
}

object RideRules {
    /** Bits de las reglas de cada modo. */
    const val MSG = 1
    const val TRAFFIC = 2
    const val SHORT = 4

    const val DEFAULT_BIKE = TRAFFIC or SHORT
    const val DEFAULT_MOTO = TRAFFIC or SHORT
    const val DEFAULT_CAR = MSG or TRAFFIC

    /**
     * Decide el modo. [manual] = -1 automático; si no, la posición (ordinal) del modo elegido a mano.
     * Con el casco o intercomunicador de moto conectado se asume moto, salvo que se detecte bicicleta.
     */
    fun resolve(manual: Int, motion: Motion, motoConnected: Boolean): RideProfile {
        if (manual >= 0) return RideProfile.entries.getOrElse(manual) { RideProfile.NONE }
        return when {
            motion == Motion.BICYCLE -> RideProfile.BIKE
            motoConnected -> RideProfile.MOTO
            motion == Motion.VEHICLE -> RideProfile.CAR
            else -> RideProfile.NONE
        }
    }

    fun has(rules: Int, bit: Int): Boolean = rules and bit != 0

    fun toggle(rules: Int, bit: Int, on: Boolean): Int = if (on) rules or bit else rules and bit.inv()
}
