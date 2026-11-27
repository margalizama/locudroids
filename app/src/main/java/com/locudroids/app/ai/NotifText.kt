package com.locudroids.app.ai

/** Convierte el texto crudo de una notificación en algo que se pueda leer en voz alta. */
object NotifText {
    private val URL = Regex("https?://\\S+|www\\.\\S+")
    private val SYMBOLS = Regex("[\\p{So}\\p{Cs}\\p{Sk}\\p{Cf}]")
    private val SPACES = Regex("\\s+")

    /** Quita enlaces, emojis y espacios de más, y recorta en una palabra completa si pasa de [max] letras. */
    fun clean(raw: String?, max: Int = 220): String {
        if (raw.isNullOrBlank()) return ""
        var t = URL.replace(raw, " enlace ")
        t = SYMBOLS.replace(t, " ")
        t = SPACES.replace(t, " ").trim()
        if (t.length > max) {
            val cut = t.take(max)
            val space = cut.lastIndexOf(' ')
            t = (if (space > max / 2) cut.take(space) else cut).trimEnd(',', ';', ':', ' ') + "…"
        }
        return t
    }

    /** La frase que dice el locutor. [variant] rota las fórmulas para que no suene siempre igual. Null si no hay nada que leer. */
    fun line(app: String, title: String?, text: String?, variant: Int): String? {
        val who = clean(title, 60)
        val body = clean(text)
        return when {
            body.isEmpty() && who.isEmpty() -> null
            body.isEmpty() -> "Notificación de $app. $who"
            who.isEmpty() -> "$app. $body"
            else -> when (Math.floorMod(variant, 3)) {
                0 -> "Mensaje de $app. $who dice: $body"
                1 -> "Te llegó algo de $app. $who: $body"
                else -> "Flash de $app. $who dice: $body"
            }
        }
    }
}
