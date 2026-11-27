package com.locudroids.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Un incidente de tráfico. [points] = (latitud, longitud); un punto, o varios si es un tramo de calle. */
data class Incident(
    val id: String,
    val points: List<Pair<Double, Double>>,
    val category: Int,
    val magnitude: Int,
    val description: String?,
    val from: String?,
    val to: String?,
    val road: String?,
    val delaySec: Int,
    val lengthM: Double,
)

object TrafficParser {
    fun parse(json: String): List<Incident> {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return emptyList()
        }
        val arr = root.optJSONArray("incidents") ?: return emptyList()
        val out = ArrayList<Incident>()
        for (k in 0 until arr.length()) {
            val o = arr.optJSONObject(k) ?: continue
            val props = o.optJSONObject("properties") ?: continue
            val points = points(o.optJSONObject("geometry")?.opt("coordinates"))
            if (points.isEmpty()) continue
            val events = props.optJSONArray("events")
            val description = events?.optJSONObject(0)?.let { str(it, "description") }
            val roads = props.optJSONArray("roadNumbers")
            out += Incident(
                id = str(props, "id") ?: "${points[0].first},${points[0].second}",
                points = points,
                category = props.optInt("iconCategory", 0),
                magnitude = props.optInt("magnitudeOfDelay", 0),
                description = description,
                from = str(props, "from"),
                to = str(props, "to"),
                road = if (roads != null && roads.length() > 0) roads.optString(0).takeIf { it.isNotBlank() } else null,
                delaySec = props.optInt("delay", 0),
                lengthM = props.optDouble("length", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            )
        }
        return out
    }

    private fun str(o: JSONObject, key: String): String? =
        if (o.isNull(key)) null else o.optString(key).trim().takeIf { it.isNotEmpty() }

    /** GeoJSON: un punto [lon, lat] o una lista de ellos. */
    private fun points(coords: Any?): List<Pair<Double, Double>> {
        val arr = coords as? JSONArray ?: return emptyList()
        if (arr.length() == 0) return emptyList()
        if (arr.opt(0) is Number) return listOf(arr.optDouble(1) to arr.optDouble(0))
        val step = max(1, arr.length() / 40)
        val list = ArrayList<Pair<Double, Double>>()
        var i = 0
        while (i < arr.length()) {
            val p = arr.optJSONArray(i)
            if (p != null && p.length() >= 2) list += p.optDouble(1) to p.optDouble(0)
            i += step
        }
        return list
    }
}

object TrafficLogic {
    private const val EARTH_M = 6_371_000.0

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_M * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Rumbo de un punto a otro, en grados (0 = norte). */
    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return if (d > 180) 360 - d else d
    }

    /** Cuadro "minLon,minLat,maxLon,maxLat" de [radiusM] metros alrededor del punto. */
    fun bbox(lat: Double, lon: Double, radiusM: Double): String {
        val dLat = Math.toDegrees(radiusM / EARTH_M)
        val dLon = Math.toDegrees(radiusM / (EARTH_M * max(0.2, cos(Math.toRadians(lat)))))
        return "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.US, lon - dLon, lat - dLat, lon + dLon, lat + dLat)
    }

    /** Lo que vale la pena avisar: accidentes, cierres, clima peligroso; tráfico y obras solo si pesan. */
    fun relevant(i: Incident): Boolean = when (i.category) {
        0 -> false
        6, 9 -> i.magnitude >= 2 || i.delaySec >= 180
        else -> true
    }

    class Pick(val incident: Incident, val distanceM: Double)

    /**
     * Incidentes cercanos y por delante. En movimiento ([moving]): hasta [aheadM] metros y dentro de 80° del rumbo;
     * detenido: solo lo que está a menos de 1 km.
     */
    fun pick(
        list: List<Incident>,
        lat: Double,
        lon: Double,
        bearing: Double?,
        moving: Boolean,
        aheadM: Double = 3_500.0,
        max: Int = 2,
    ): List<Pick> = list.filter(::relevant).mapNotNull { inc ->
        var best: Pair<Double, Double>? = null
        var bestD = Double.MAX_VALUE
        for (p in inc.points) {
            val d = distanceM(lat, lon, p.first, p.second)
            if (d < bestD) {
                bestD = d
                best = p
            }
        }
        val point = best ?: return@mapNotNull null
        val limit = if (moving) aheadM else 1_000.0
        if (bestD > limit) return@mapNotNull null
        if (moving && bearing != null && bestD > 150) {
            val toward = bearingDeg(lat, lon, point.first, point.second)
            if (angleDiff(bearing, toward) > 80) return@mapNotNull null
        }
        Pick(inc, bestD)
    }.sortedBy { it.distanceM }.take(max)

    private fun categoryName(c: Int): String = when (c) {
        1 -> "un accidente"
        2 -> "niebla"
        3 -> "condiciones peligrosas"
        4 -> "lluvia fuerte"
        5 -> "hielo en el camino"
        6 -> "tráfico pesado"
        7 -> "un carril cerrado"
        8 -> "la vía cerrada"
        9 -> "obras"
        10 -> "viento fuerte"
        11 -> "una inundación"
        14 -> "un vehículo descompuesto"
        else -> "un incidente"
    }

    fun distanceWords(m: Double): String =
        if (m < 950) {
            "a ${(max(50.0, m) / 50).roundToInt() * 50} metros"
        } else {
            val km = (m / 500).roundToInt() / 2.0
            if (km == km.toInt().toDouble()) "a ${km.toInt()} kilómetros" else "a $km kilómetros".replace('.', ',')
        }

    /** La frase del reporte, lista para decirse. */
    fun phrase(i: Incident, distanceM: Double): String {
        val what = i.description ?: categoryName(i.category).replaceFirstChar { it.uppercase() }
        val where = i.road ?: i.from
        val sb = StringBuilder("Reporte vial: ")
        sb.append(what)
        if (where != null) sb.append(", en ").append(where)
        sb.append(", ").append(distanceWords(distanceM)).append('.')
        if (i.delaySec >= 120) sb.append(" Retraso de ").append(min(i.delaySec / 60, 90)).append(" minutos.")
        return sb.toString()
    }
}

/** Consulta de incidentes a TomTom (clave gratuita en developer.tomtom.com). Bloqueante: llamar desde Dispatchers.IO. */
class TrafficClient {
    fun incidents(key: String, lat: Double, lon: Double, radiusM: Double = 4_000.0): List<Incident> {
        val fields = "{incidents{type,geometry{type,coordinates},properties{id,iconCategory,magnitudeOfDelay," +
            "events{description,code,iconCategory},from,to,length,delay,roadNumbers}}}"
        val url = "https://api.tomtom.com/traffic/services/5/incidentDetails" +
            "?key=${URLEncoder.encode(key.trim(), "UTF-8")}" +
            "&bbox=${TrafficLogic.bbox(lat, lon, radiusM)}" +
            "&fields=${URLEncoder.encode(fields, "UTF-8")}" +
            "&language=es-ES&timeValidityFilter=present"
        return TrafficParser.parse(Http.get(url, timeoutMs = 12_000))
    }
}
