package com.locudroids.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficTest {
    private val sample = """
        {"incidents":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-99.1300,19.4400]},
           "properties":{"id":"A1","iconCategory":1,"magnitudeOfDelay":3,
             "events":[{"description":"Accidente","code":401,"iconCategory":1}],
             "from":"Insurgentes","to":"Reforma","length":350.5,"delay":300,"roadNumbers":["Eje 4"]}},
          {"type":"Feature","geometry":{"type":"LineString","coordinates":[[-99.2000,19.4000],[-99.2010,19.4010]]},
           "properties":{"id":"B2","iconCategory":6,"magnitudeOfDelay":1,"events":[],"from":null,"to":null,"length":100,"delay":20,"roadNumbers":[]}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[-99.1290,19.4410]},
           "properties":{"id":"C3","iconCategory":8,"magnitudeOfDelay":4,"events":[{"description":"Vía cerrada"}]}}
        ]}
    """.trimIndent()

    @Test
    fun parsesIncidents() {
        val list = TrafficParser.parse(sample)
        assertEquals(3, list.size)
        val a = list[0]
        assertEquals("A1", a.id)
        assertEquals(19.44, a.points[0].first, 1e-9)
        assertEquals(-99.13, a.points[0].second, 1e-9)
        assertEquals("Accidente", a.description)
        assertEquals("Eje 4", a.road)
        assertEquals(300, a.delaySec)
        val b = list[1]
        assertEquals(2, b.points.size)
        assertNull(b.from)
        assertNull(b.road)
    }

    @Test
    fun badJsonGivesEmpty() {
        assertTrue(TrafficParser.parse("no es json").isEmpty())
        assertTrue(TrafficParser.parse("{}").isEmpty())
    }

    @Test
    fun relevanceFiltersMinorJams() {
        val list = TrafficParser.parse(sample)
        assertTrue(TrafficLogic.relevant(list[0]))
        assertFalse(TrafficLogic.relevant(list[1]))
        assertTrue(TrafficLogic.relevant(list[2]))
    }

    @Test
    fun distanceAndBearing() {
        // Un grado de latitud ≈ 111 km.
        assertEquals(111_195.0, TrafficLogic.distanceM(0.0, 0.0, 1.0, 0.0), 300.0)
        assertEquals(0.0, TrafficLogic.bearingDeg(0.0, 0.0, 1.0, 0.0), 0.5)
        assertEquals(90.0, TrafficLogic.bearingDeg(0.0, 0.0, 0.0, 1.0), 0.5)
        assertEquals(20.0, TrafficLogic.angleDiff(350.0, 10.0), 1e-9)
    }

    @Test
    fun bboxFormat() {
        val box = TrafficLogic.bbox(19.4, -99.1, 1000.0).split(",").map { it.toDouble() }
        assertEquals(4, box.size)
        assertTrue(box[0] < -99.1 && box[2] > -99.1)
        assertTrue(box[1] < 19.4 && box[3] > 19.4)
    }

    @Test
    fun picksOnlyWhatIsAhead() {
        val list = TrafficParser.parse(sample)
        // Estoy un poco al sur de A1 y C3 (≈ 500 m). Voy al norte: están delante.
        val ahead = TrafficLogic.pick(list, 19.4355, -99.1300, bearing = 0.0, moving = true)
        assertEquals(setOf("A1", "C3"), ahead.map { it.incident.id }.toSet())
        // Voy al sur: quedan detrás.
        val behind = TrafficLogic.pick(list, 19.4355, -99.1300, bearing = 180.0, moving = true)
        assertTrue(behind.isEmpty())
        // Detenido: se avisa lo cercano sin importar el rumbo.
        val still = TrafficLogic.pick(list, 19.4355, -99.1300, bearing = null, moving = false)
        assertEquals(2, still.size)
        // Muy lejos: nada.
        assertTrue(TrafficLogic.pick(list, 20.5, -100.0, null, false).isEmpty())
    }

    @Test
    fun phraseReadsNaturally() {
        val a = TrafficParser.parse(sample)[0]
        val text = TrafficLogic.phrase(a, 480.0)
        assertTrue(text.startsWith("Reporte vial: Accidente"))
        assertTrue(text.contains("en Eje 4"))
        assertTrue(text.contains("a 500 metros"))
        assertTrue(text.contains("Retraso de 5 minutos"))
        assertEquals("a 2 kilómetros", TrafficLogic.distanceWords(2_000.0))
        assertEquals("a 2,5 kilómetros", TrafficLogic.distanceWords(2_480.0))
    }
}
