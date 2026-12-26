package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.LiveScale.Reading
import com.vitrinapos.data.LiveScale.State
import com.vitrinapos.data.Weigh
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Báscula conectada a la caja: cualquier conexión (USB HID, red, teclado), marcas nuevas y las reglas de la venta por peso. */
class BasculaConectadaTest {
    private fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    /** Báscula de mentira: responde a lo que se le escribe. */
    private class FakeScale(val respond: (ByteArray) -> ByteArray?) : LiveScale.Link {
        private val pending = java.io.ByteArrayOutputStream()
        val sent = mutableListOf<String>()
        override fun write(bytes: ByteArray) { sent += String(bytes, Charsets.ISO_8859_1); respond(bytes)?.let { pending.write(it) } }
        override fun read(maxMs: Int): ByteArray { val x = pending.toByteArray(); pending.reset(); return x }
        override fun close() {}
    }

    @Test
    fun usbDirectoHid() {
        // 1.250 lb quieto: estado 4, unidad 12 (libras), exponente -3, 1250 = 0x04E2.
        assertEquals(Reading(1.25, "lb", State.STABLE), LiveScale.parseHid(hex("03 04 0C FD E2 04")))
        // Sin el número de reporte al principio (5 bytes).
        assertEquals(Reading(1.25, "lb", State.STABLE), LiveScale.parseHid(hex("04 0C FD E2 04")))
        // Dymo en onzas: 10 × 10^-1 = 1.0 oz.
        assertEquals(Reading(1.0, "oz", State.STABLE), LiveScale.parseHid(hex("03 04 0B FF 0A 00")))
        // En gramos (exponente 0) y moviéndose.
        assertEquals(Reading(875.0, "g", State.MOTION), LiveScale.parseHid(hex("03 03 02 00 6B 03")))
        // Kilos, en cero, bajo cero y pasada.
        assertEquals(State.ZERO, LiveScale.parseHid(hex("03 02 03 FD 00 00"))!!.state)
        assertEquals(State.UNDER, LiveScale.parseHid(hex("03 05 03 FD 14 00"))!!.state)
        assertEquals(State.OVER, LiveScale.parseHid(hex("03 06 0C FD 00 00"))!!.state)
        // Falla o unidad rara: no se lee.
        assertNull(LiveScale.parseHid(hex("03 01 0C FD 00 00")))
        assertNull(LiveScale.parseHid(hex("03 04 07 FD 10 00")))
        assertNull(LiveScale.parseHid(hex("03 04")))
        // En la caja: 875 g → 0.875 kg → 1.929 lb.
        assertEquals(1.929, LiveScale.inUnit(Reading(875.0, "g", State.STABLE), "lb"))
        // Por el "puerto": la báscula HID manda sus reportes sola.
        val link = object : LiveScale.Link {
            override fun write(bytes: ByteArray) {}
            override fun read(maxMs: Int) = hex("03 04 0C FD E2 04")
            override fun close() {}
        }
        assertEquals(1.25, LiveScale.poll(link, LiveScale.HID, "kg")!!.first.weight)
    }

    @Test
    fun torrey() {
        // Por pedido: se manda "P" y responde el peso con su unidad (trama de ejemplo, por confirmar con báscula real).
        val scale = FakeScale { if (it.contentEquals(b("P"))) b("  1.250 lb\r\n") else null }
        val r = assertNotNull(LiveScale.poll(scale, LiveScale.TORREY, "kg"))
        assertEquals(Reading(1.25, "lb", State.STABLE), r.first)
        assertEquals("P", scale.sent.single())
        // Envío continuo con estado.
        assertEquals(true, LiveScale.parseLoose(b("ST,GS,  1.250lb\r\n"), "kg")!!.second)
        assertEquals(State.MOTION, LiveScale.parseLoose(b("US,GS,  1.248lb\r\n"), "kg")!!.first.state)
        // Si no contesta a "P", al siguiente intento se prueba "W" (como Toledo).
        val asToledo = FakeScale { if (it.contentEquals(b("W"))) b("\u000201250\r") else null }
        assertNull(LiveScale.poll(asToledo, LiveScale.TORREY, "lb", attempt = 0))
        assertEquals(12.5, LiveScale.poll(asToledo, LiveScale.TORREY, "lb", attempt = 1)!!.first.weight)
        assertEquals(1.25, LiveScale.poll(asToledo, LiveScale.TORREY, "kg", attempt = 1)!!.first.weight)
        // Pasada de la capacidad.
        assertEquals(State.OVER, LiveScale.parseLoose(b("OL,GS,+999.99lb\r\n"), "lb")!!.first.state)
    }

    @Test
    fun dibalYDigi() {
        // Dibal (protocolo de TPV, por confirmar): se pide con ENQ; el peso sin punto trae 3 decimales.
        val dibal = FakeScale { if (it.contentEquals(byteArrayOf(5))) b("\u000201250\u0003") else null }
        assertEquals(1.25, LiveScale.poll(dibal, LiveScale.DIBAL, "lb")!!.first.weight)
        assertEquals(Reading(0.875, "kg", State.STABLE), LiveScale.parseLoose(b("\u0002  0.875kg\u0003"), "lb")!!.first)
        // Digi (modo ECR, por confirmar): responde como Toledo a "W", o con estado y unidad.
        val digi = FakeScale { if (it.contentEquals(b("W"))) b("\u000200235\r") else null }
        assertEquals(2.35, LiveScale.poll(digi, LiveScale.DIGI, "lb")!!.first.weight)
        assertEquals(Reading(1.25, "kg", State.STABLE), LiveScale.parseLoose(b("ST,+001.250 kg\r\n"), "lb")!!.first)
        // Coma decimal.
        assertEquals(0.875, LiveScale.parseLoose(b("  0,875 kg\r\n"), "lb")!!.first.weight)
        // Nada que se parezca a un peso.
        assertNull(LiveScale.parseLoose(b("HOLA\r\n"), "lb"))
    }

    @Test
    fun mettlerSics() {
        assertEquals(Reading(1.25, "kg", State.STABLE), LiveScale.parseSics(b("S S      1.250 kg\r\n"), "lb"))
        assertEquals(State.MOTION, LiveScale.parseSics(b("S D      1.248 kg\r\n"), "lb")!!.state)
        assertEquals(State.OVER, LiveScale.parseSics(b("S +\r\n"), "lb")!!.state)
        assertEquals(State.UNDER, LiveScale.parseSics(b("S -\r\n"), "lb")!!.state)
        assertEquals(State.MOTION, LiveScale.parseSics(b("S I\r\n"), "lb")!!.state)
        assertEquals(State.ZERO, LiveScale.parseSics(b("S S      0.000 lb\r\n"), "kg")!!.state)
        val scale = FakeScale { if (String(it) == "SI\r\n") b("S S      2.350 lb\r\n") else null }
        assertEquals(2.35, LiveScale.poll(scale, LiveScale.METTLER, "kg")!!.first.weight)
        assertNull(LiveScale.parseSics(b("ES\r\n"), "lb"))
    }

    @Test
    fun escribeComoTeclado() {
        assertEquals(Reading(1.25, "lb", State.STABLE), LiveScale.parseTyped("1.250", "lb"))
        assertEquals(Reading(1.25, "kg", State.STABLE), LiveScale.parseTyped(" 001.250 kg ", "lb"))
        assertEquals(0.875, LiveScale.parseTyped("0,875", "lb")!!.weight)
        // Sin punto, con la unidad: como Toledo (libras con 2 decimales). Sin punto ni unidad puede ser un código: no.
        assertEquals(12.5, LiveScale.parseTyped("01250 lb", "kg")!!.weight)
        assertNull(LiveScale.parseTyped("123456", "lb"))
        assertEquals(State.ZERO, LiveScale.parseTyped("0.000", "lb")!!.state)
        // Un código de barras o un texto no es un peso.
        assertNull(LiveScale.parseTyped("7501234567890", "lb"))
        assertNull(LiveScale.parseTyped("ABC", "lb"))
        assertNull(LiveScale.parseTyped("12", "lb"))
    }

    @Test
    fun enLaRed() {
        assertEquals("192.168.1.50" to 4001, LiveScale.netAddress("192.168.1.50:4001"))
        assertEquals("bascula.local" to LiveScale.NET_PORT, LiveScale.netAddress("bascula.local"))
        assertNull(LiveScale.netAddress("192.168.1.50:99999"))
        assertNull(LiveScale.netAddress(":4001"))
        // Un "convertidor serie-red" de mentira: contesta como Toledo por el socket. Se habla igual que por cable.
        val server = java.net.ServerSocket(0)
        val t = thread(isDaemon = true) {
            server.accept().use { s ->
                val i = s.getInputStream(); val o = s.getOutputStream()
                while (true) { val c = i.read(); if (c < 0) break; if (c == 'W'.code) { o.write(b("\u000200235\r")); o.flush() } }
            }
        }
        LiveScale.NetLink("127.0.0.1", server.localPort).use { link ->
            assertEquals(Reading(2.35, "lb", State.STABLE), LiveScale.poll(link, LiveScale.TOLEDO, "lb")!!.first)
            // "Detectar sola" por la red: solo se prueba cada idioma (Toledo primero).
            assertEquals(LiveScale.TOLEDO, LiveScale.detectPlanNet().first().protocol)
        }
        server.close(); t.join(2_000)
        // Una dirección que no contesta: error con el motivo, sin quedarse pegado.
        val e = runCatching { LiveScale.NetLink("127.0.0.1", 1, 500) }.exceptionOrNull()
        assertTrue(e?.message?.contains("No se pudo conectar") == true)
    }

    @Test
    fun marcasYDeteccion() {
        // Cada marca de la lista tiene su nombre y está entre los idiomas que se guardan.
        LiveScale.brands.forEach { assertTrue(it in LiveScale.protocols); assertTrue(LiveScale.brandName(it).isNotBlank()) }
        val plan = LiveScale.detectPlan()
        assertEquals(plan.size, plan.toSet().size)
        assertTrue(plan.take(7).map { it.protocol }.containsAll(listOf(LiveScale.TORREY, LiveScale.METTLER, LiveScale.DIBAL, LiveScale.DIGI)))
        // Los equipos de antes (sin forma de conexión guardada) son cable serie.
        assertEquals(LiveScale.LINK_SERIAL, LiveScale.linkOf(""))
        assertEquals(LiveScale.LINK_USB, LiveScale.linkOf("USB"))
        // Ajustes nuevos: valores por defecto y de este equipo (no viajan a los demás).
        val d = AppSettings()
        assertEquals("", d.liveScaleLink); assertTrue(d.liveScaleBar); assertEquals(false, d.liveScaleTv); assertEquals(0.0, d.liveScaleTare)
        val back = AppSettings.fromMap(d.copy(liveScaleLink = "NET", liveScaleNet = "10.0.0.5:4001", liveScaleTare = 0.02, liveScaleProto = "TORREY").toMap())
        assertEquals("NET", back.liveScaleLink); assertEquals(0.02, back.liveScaleTare); assertEquals("TORREY", back.liveScaleProto)
        assertTrue("liveScaleLink" in AppSettings.LOCAL_KEYS && "liveScaleTv" in AppSettings.LOCAL_KEYS)
        assertEquals("", AppSettings.fromMap(mapOf("liveScaleLink" to "RARO")).liveScaleLink)
    }

    @Test
    fun reglasDeLaVentaPorPeso() {
        val stable = Reading(1.27, "lb", State.STABLE)
        // Tara del producto (funda de 0.020 lb): se cobran 1.250 lb a RD$ 320.00 = RD$ 400.00.
        val c = Weigh.calc(stable, "lb", productTare = 0.02)
        assertEquals(1.27, c.gross); assertEquals(0.02, c.tare); assertEquals(1.25, c.net); assertEquals(Weigh.TareFrom.PRODUCT, c.tareFrom)
        assertEquals(Weigh.Verdict.Ok(1.25), Weigh.verdict(c))
        assertEquals(40_000L, Weigh.price(c.net, 32_000))
        // 0.875 lb a RD$ 260.00 = RD$ 227.50.
        assertEquals(22_750L, Weigh.price(0.875, 26_000))
        // Redondeo a 3 decimales antes de cobrar.
        assertEquals(40_000L, Weigh.price(1.25049, 32_000))
        // La tara marcada con el botón manda sobre la del producto.
        val m = Weigh.calc(stable, "lb", manualTare = 0.05, productTare = 0.02)
        assertEquals(1.22, m.net); assertEquals(Weigh.TareFrom.MANUAL, m.tareFrom)
        // Sin tara propia, la de la caja (en kilos, convertida a libras).
        val dft = Weigh.calc(stable, "lb", defaultTare = 0.01, defaultTareUnit = "kg")
        assertEquals(0.022, dft.tare); assertEquals(Weigh.TareFrom.DEFAULT, dft.tareFrom)
        // La báscula pesa en kilos y el producto se vende por libra: se convierte sola.
        assertEquals(2.205, Weigh.calc(Reading(1.0, "kg", State.STABLE), "lb").net)
        assertEquals(0.454, Weigh.calc(Reading(1.0, "lb", State.STABLE), "kg").net)
        // Nunca con el peso moviéndose, en cero o bajo cero.
        assertEquals(Weigh.Verdict.Moving, Weigh.verdict(Weigh.calc(stable.copy(state = State.MOTION), "lb")))
        assertEquals(Weigh.Verdict.Empty, Weigh.verdict(Weigh.calc(Reading(0.0, "lb", State.ZERO), "lb")))
        assertEquals(Weigh.Verdict.Empty, Weigh.verdict(Weigh.calc(Reading(-0.02, "lb", State.UNDER), "lb")))
        assertEquals(Weigh.Verdict.Over, Weigh.verdict(Weigh.calc(Reading(0.0, "lb", State.OVER), "lb")))
        // Solo la funda en la báscula (la tara se lo come todo): no se agrega.
        assertEquals(Weigh.Verdict.Empty, Weigh.verdict(Weigh.calc(Reading(0.02, "lb", State.STABLE), "lb", productTare = 0.02)))
        // Peso mínimo del producto.
        assertIs<Weigh.Verdict.BelowMin>(Weigh.verdict(Weigh.calc(Reading(0.08, "lb", State.STABLE), "lb"), min = 0.1))
        assertEquals(Weigh.Verdict.Ok(0.1), Weigh.verdict(Weigh.calc(Reading(0.1, "lb", State.STABLE), "lb"), min = 0.1))
        // El botón Cero: lo que había queda como cero.
        val z = Weigh.zeroed(Reading(0.015, "lb", State.STABLE), 0.015)
        assertEquals(State.ZERO, z.state); assertEquals(0.0, z.weight)
        assertEquals(1.25, Weigh.zeroed(Reading(1.265, "lb", State.STABLE), 0.015).weight)
        assertEquals(State.UNDER, Weigh.zeroed(Reading(0.0, "lb", State.ZERO), 0.015).state)
        // Peso escrito a mano.
        assertEquals(1.25, Weigh.typed("1,25")); assertNull(Weigh.typed("0")); assertNull(Weigh.typed("abc"))
    }

    @Test
    fun pesoEnLaTv() {
        val c = CustomerTv.cartFrom(emptyList(), 0, null, 0, weight = "1.250 lb")
        assertEquals(CustomerTv.OPEN, c.state); assertEquals("1.250 lb", c.weight)
        assertEquals(CustomerTv.EMPTY, CustomerTv.cartFrom(emptyList(), 0, null, 0).state)
        // Lo raro no pasa.
        assertEquals("", CustomerTv.clean(c.copy(weight = "<b>1</b>")).weight)
        assertEquals("1.250 lb", CustomerTv.clean(c).weight)
    }
}
