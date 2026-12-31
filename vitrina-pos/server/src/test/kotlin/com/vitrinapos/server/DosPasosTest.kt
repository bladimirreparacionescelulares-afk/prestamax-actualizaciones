package com.vitrinapos.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DosPasosTest {
    // RFC 6238, apéndice B: la clave "12345678901234567890" (SHA-1), 8 números; aquí se comparan los últimos 6.
    private val rfc = Totp.base32("12345678901234567890".toByteArray())

    @Test
    fun codigosDelEstandar() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", rfc)
        assertEquals("12345678901234567890", String(Totp.unbase32(rfc)))
        mapOf(59L to "287082", 1111111109L to "081804", 1111111111L to "050471", 1234567890L to "005924", 2000000000L to "279037", 20000000000L to "353130")
            .forEach { (sec, code) -> assertEquals(code, Totp.code(rfc, sec / 30), "t=$sec") }
    }

    @Test
    fun aceptaElDeAntesYElDeDespuesPeroNoRepetido() {
        val s = Totp.newSecret()
        assertEquals(32, s.length)
        val now = 1_800_000_000_000L
        val step = now / Totp.STEP_MS
        assertEquals(step, Totp.verify(s, Totp.code(s, step), now))
        assertEquals(step - 1, Totp.verify(s, Totp.code(s, step - 1), now))
        assertEquals(step + 1, Totp.verify(s, Totp.code(s, step + 1), now))
        assertNull(Totp.verify(s, Totp.code(s, step - 2), now))
        assertNull(Totp.verify(s, Totp.code(s, step + 2), now))
        // El mismo código otra vez (o uno de antes del último usado) no entra.
        assertNull(Totp.verify(s, Totp.code(s, step), now, lastStep = step))
        assertNull(Totp.verify(s, Totp.code(s, step - 1), now, lastStep = step))
        // Con espacios o guion cuenta igual; con letras o corto, no.
        val c = Totp.code(s, step)
        assertEquals(step, Totp.verify(s, c.take(3) + " " + c.drop(3), now))
        assertNull(Totp.verify(s, "12345", now))
        assertTrue(Totp.uri(s, "dueno@tienda.com").startsWith("otpauth://totp/Vitrina%20POS:dueno%40tienda.com?secret=$s&issuer=Vitrina%20POS"))
    }

    @Test
    fun codigosDeRespaldo() {
        val list = CodigosRespaldo.generate()
        assertEquals(10, list.size)
        assertEquals(10, list.toSet().size)
        list.forEach { assertTrue(Regex("^[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$").matches(it), it) }
        val c = list.first()
        assertEquals(CodigosRespaldo.hash(7, c), CodigosRespaldo.hash(7, c.lowercase().replace("-", " ")))
        assertNotEquals(CodigosRespaldo.hash(7, c), CodigosRespaldo.hash(8, c))
    }
}
