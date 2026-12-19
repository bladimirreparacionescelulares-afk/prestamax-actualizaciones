package com.vitrinapos

import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.LiveScale.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Báscula conectada a la caja: los tres idiomas con un simulador de báscula. */
class LiveScaleTest {
    /** Báscula de mentira: responde a lo que se le escribe (o manda sola, si es continua). */
    private class FakeScale(val respond: (ByteArray) -> ByteArray?, val stream: (() -> ByteArray)? = null) : LiveScale.Link {
        private val pending = java.io.ByteArrayOutputStream()
        override fun write(bytes: ByteArray) { respond(bytes)?.let { pending.write(it) } }
        override fun read(maxMs: Int): ByteArray {
            stream?.let { pending.write(it()) }
            val b = pending.toByteArray(); pending.reset(); return b
        }
        override fun close() {}
    }

    private fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    @Test
    fun toledo() {
        // 2.35 lb: cinco números sin punto (las libras traen 2 decimales: 00235).
        assertEquals(LiveScale.Reading(2.35, "lb", State.STABLE), LiveScale.parseToledo(b("\u000200235\r"), "lb"))
        // En kilos, 3 decimales.
        assertEquals(1.25, LiveScale.parseToledo(b("\u000201250\r"), "kg")!!.weight)
        // Con decimales dichos en los ajustes.
        assertEquals(2.35, LiveScale.parseToledo(b("\u000202350\r"), "lb", 3)!!.weight)
        assertEquals(23.5, LiveScale.parseToledo(b("\u000202350\r"), "lb", 2)!!.weight)
        // Moviéndose / en cero / sobre la capacidad.
        assertEquals(State.MOTION, LiveScale.parseToledo(b("\u0002?a\r"), "lb")!!.state)
        assertEquals(State.ZERO, LiveScale.parseToledo(b("\u0002?p\r"), "lb")!!.state)
        assertEquals(State.OVER, LiveScale.parseToledo(b("\u0002?b\r"), "lb")!!.state)
        assertEquals(State.ZERO, LiveScale.parseToledo(b("\u000200000\r"), "lb")!!.state)
        // NCI: con punto, unidad y línea de estado.
        assertEquals(LiveScale.Reading(2.35, "lb", State.STABLE), LiveScale.parseToledo(b("\n0002.35LB\r\nS00\r\u0003"), "kg"))
        assertEquals(State.MOTION, LiveScale.parseToledo(b("\n0002.35LB\r\nS10\r\u0003"), "lb")!!.state)
        assertNull(LiveScale.parseToledo(b("hola"), "lb"))
        assertNull(LiveScale.parseToledo(ByteArray(0), "lb"))

        // Con el simulador: se manda W y responde.
        var weight = "00235"
        val scale = FakeScale({ if (it.contentEquals(b("W"))) b("\u0002$weight\r") else null })
        assertEquals(2.35, LiveScale.poll(scale, LiveScale.TOLEDO, "lb")!!.first.weight)
        weight = "?a"
        assertEquals(State.MOTION, LiveScale.poll(scale, LiveScale.TOLEDO, "lb")!!.first.state)
        // Una báscula CAS no entiende "W": no hay lectura.
        assertNull(LiveScale.poll(FakeScale({ null }), LiveScale.TOLEDO, "lb"))
    }

    @Test
    fun cas() {
        val frame = "\u0001\u0002S  2.350lb\u0007\u0003\u0004"
        assertEquals(LiveScale.Reading(2.35, "lb", State.STABLE), LiveScale.parseCas(b(frame), "kg"))
        assertEquals(State.MOTION, LiveScale.parseCas(b("\u0001\u0002U  0.812kg\u0003\u0004"), "lb")!!.state)
        assertEquals(State.UNDER, LiveScale.parseCas(b("\u0001\u0002S- 0.020kg\u0003\u0004"), "lb")!!.state)
        val scale = FakeScale({ when { it.contentEquals(byteArrayOf(5)) -> byteArrayOf(6); it.contentEquals(byteArrayOf(0x11)) -> b(frame); else -> null } })
        val r = assertNotNull(LiveScale.poll(scale, LiveScale.CAS, "lb")).first
        assertEquals(2.35, r.weight); assertEquals(State.STABLE, r.state)
        // Sin ACK no se sigue.
        assertNull(LiveScale.poll(FakeScale({ null }), LiveScale.CAS, "lb"))
    }

    @Test
    fun continuo() {
        assertEquals(LiveScale.Reading(2.35, "lb", State.STABLE) to true, LiveScale.parseContinuous(b("ST,GS,+0002.350lb\r\n"), "kg"))
        assertEquals(false, LiveScale.parseContinuous(b("US,GS,+0001.100kg\r\n"), "lb")!!.second)
        assertEquals(State.OVER, LiveScale.parseContinuous(b("OL,GS,+9999.999kg\r\n"), "lb")!!.first.state)
        // Solo el peso: la caja decide si está quieto.
        val (r, said) = LiveScale.parseContinuous(b("   2.350 lb\r\n   2.351 lb\r\n"), "kg")!!
        assertEquals(2.351, r.weight); assertNull(said)
        val steady = LiveScale.Steady()
        assertEquals(State.MOTION, steady.feed(r, null).state)
        assertEquals(State.MOTION, steady.feed(r, null).state)
        assertEquals(State.STABLE, steady.feed(r, null).state)
        assertEquals(State.MOTION, steady.feed(r.copy(weight = 2.5), null).state)
        // Con el simulador que manda solo.
        val scale = FakeScale({ null }, stream = { b("ST,GS,+0000.800lb\r\n") })
        assertEquals(0.8, LiveScale.poll(scale, LiveScale.CONT, "lb")!!.first.weight)
    }

    @Test
    fun detectarYUnidades() {
        // Una CAS a 9600 8N1: Detectar prueba Toledo primero (no responde) y la encuentra.
        val cas = { baud: Int, f: String ->
            FakeScale({ if (baud != 9600 || f != "8N1") null else when { it.contentEquals(byteArrayOf(5)) -> byteArrayOf(6); it.contentEquals(byteArrayOf(0x11)) -> b("\u0001\u0002S  1.000kg\u0003\u0004"); else -> null } })
        }
        val seen = mutableListOf<LiveScale.Found>()
        assertEquals(LiveScale.Found(LiveScale.CAS, 9600, "8N1"), LiveScale.detect({ bd, f -> cas(bd, f) }, "kg") { f, _, _ -> seen += f })
        assertEquals(LiveScale.Found(LiveScale.TOLEDO, 9600, "7E1"), seen.first())
        // Nada responde: null (y prueba todas las formas sin repetir).
        assertNull(LiveScale.detect({ _, _ -> FakeScale({ null }) }, "lb"))
        assertEquals(LiveScale.detectPlan().size, LiveScale.detectPlan().toSet().size)
        // Peso de la báscula en la unidad del producto.
        assertEquals(2.205, LiveScale.inUnit(LiveScale.Reading(1.0, "kg", State.STABLE), "lb"))
        assertEquals(0.5, LiveScale.inUnit(LiveScale.Reading(500.0, "g", State.STABLE), "kg"))
        assertEquals(Triple(7, 'E', 1), LiveScale.format("7E1"))
        assertEquals(Triple(8, 'N', 1), LiveScale.format("8N1"))
    }
}
