package com.locudroids.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifTextTest {
    @Test
    fun removesLinksAndEmoji() {
        val t = NotifText.clean("Mira esto https://ejemplo.com/x 😀 genial")
        assertFalse(t.contains("http"))
        assertTrue(t.contains("enlace"))
        assertFalse(t.contains("😀"))
        assertEquals("Mira esto enlace genial", t)
    }

    @Test
    fun trimsLongTextAtAWord() {
        val long = "palabra ".repeat(60)
        val t = NotifText.clean(long, max = 50)
        assertTrue(t.length <= 51)
        assertTrue(t.endsWith("…"))
        assertFalse(t.contains("palabr…"))
    }

    @Test
    fun lineFormats() {
        assertEquals("Mensaje de WhatsApp. Ana dice: hola", NotifText.line("WhatsApp", "Ana", "hola", 0))
        assertEquals("WhatsApp. hola", NotifText.line("WhatsApp", null, "hola", 5))
        assertEquals("Notificación de Banco. Aviso", NotifText.line("Banco", "Aviso", "", 1))
        assertNull(NotifText.line("X", " ", null, 0))
    }

    @Test
    fun variantRotatesAndHandlesNegatives() {
        val a = NotifText.line("A", "B", "c", -1)
        assertTrue(a!!.contains("B"))
        assertTrue(NotifText.line("A", "B", "c", 0) != NotifText.line("A", "B", "c", 1))
    }
}
