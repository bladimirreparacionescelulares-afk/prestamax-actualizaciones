package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.PrinterQueues
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.print.PrinterBusyException
import com.vitrinapos.print.PrinterOffException
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Los 10 diseños del ticket (Configuración → Impresora y ticket → Cambiar diseño), las franjas negras más altas, el total
 * de Ordenado con su margen, el QR de "Con redes y QR", la impresora que queda guardada al volver a abrir la app y cómo
 * se encuentra otra vez la impresora en la Mac (USB tomada por el sistema, cola con otro nombre).
 */
class TicketDisenosTest {
    private val base = AppSettings(
        businessName = "Bladi Tech Celular", address = "Calle principal Angelina", phone = "849-409-8756", currencySymbol = "RD$",
        businessTagline = "Tu solución tecnológica", sellerName = "Bladimir", ticketFooter = "¡Gracias por su compra!\nVuelva pronto",
    )

    private fun ByteArray.indexOf(vararg seq: Int, from: Int = 0): Int {
        for (i in from..size - seq.size) if (seq.indices.all { this[i + it] == seq[it].toByte() }) return i
        return -1
    }

    private fun ByteArray.count(vararg seq: Int): Int {
        var n = 0; var i = indexOf(*seq)
        while (i >= 0) { n++; i = indexOf(*seq, from = i + 1) }
        return n
    }

    @Test
    fun losDiezDisenosCabenYLlevanLoMismo() {
        assertEquals(AppSettings.TICKET_DESIGNS, Ticket.Design.entries.map { it.name }, "los que se guardan son los de la galería")
        assertEquals((1..10).toList(), Ticket.Design.entries.map { it.number })
        for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) for (ascii in listOf(false, true)) {
            val s = base.copy(ticketDesign = design.name, paperWidthMm = paper, ticketAscii = ascii, ticketQrLink = "809-555-0100")
            val t = Ticket.sample(s)
            val where = "${design.title}, $paper mm${if (ascii) ", sin acentos" else ""}"
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach {
                assertTrue(t.aligned(it).length <= t.cols(it.style), "No cabe ($where): '${t.aligned(it)}'")
            }
            val text = t.preview()
            // El contenido es el mismo en todos: artículos, total, pago, cambio y la oferta.
            listOf("Copia a Color", "Funda Samsung A15", "Cargador tipo C", "915.00", "1,000.00", "85.00", "400.00", "Oferta", "-50.00").forEach {
                assertTrue(it in text, "Falta \"$it\" ($where):\n$text")
            }
            assertTrue("ITBIS" in text, "Falta el ITBIS ($where)")
            // La prueba dice qué diseño es.
            assertTrue("Diseño ${design.number}: ${design.title}" in Ticket.test(s).preview(), where)
            val bytes = t.escPos(ascii, openDrawer = false)
            if (ascii) {
                assertEquals(-1, bytes.indexOf(0x1B, 0x74, 2), "Sin acentos no se pide la tabla PC850 ($where)")
                assertFalse(text.any { it in "┌┐└┘─│" }, "Sin acentos el recuadro va con +---+ ($where)")
            }
        }
    }

    @Test
    fun lasFranjasNegrasNoLlevanNegroSolido() {
        val t = Ticket.sample(base.copy(ticketDesign = "MODERN", paperWidthMm = 80))
        val bytes = t.escPos(ascii = false, openDrawer = false)
        val runs = t.lines.indices.count { t.bandEdges(it).first }
        assertTrue(runs >= 2, "TICKET DE VENTA y ARTÍCULOS")
        // La franja es solo la letra en blanco sobre negro (GS B 1 … GS B 0). Sin filas de puntos todo negras (GS v 0 de
        // 0xFF): eso reiniciaba impresoras baratas a mitad del ticket (cortado, o letras raras donde va el logo).
        assertEquals(runs, bytes.count(0x1D, 0x42, 1))
        assertEquals(0, bytes.count(0x1D, 0x76, 0x30, 0, 72, 0, 8, 0), "sin filas negras de 8 puntos")
        assertEquals(0, bytes.count(0x1B, 0x33, 24), "la franja avanza normal")
        assertEquals(0, Ticket.BAND_PAD_DOTS, "la vista previa igual que la impresora")
        val o = Ticket(32, Ticket.Design.CLASSIC)
        Ticket.totalBand(o, 123_456_789, "RD$")
        val ob = o.escPos(ascii = false, openDrawer = false, cut = false)
        assertEquals(0, ob.count(0x1D, 0x76, 0x30), "58 mm: sin imagen negra")
        // Ahorraste (Con ahorro y ITBIS) y el TOTAL de Ordenado también van con franja (sin negro sólido).
        listOf("SAVINGS", "CLASSIC").forEach { d ->
            val x = Ticket.sample(base.copy(ticketDesign = d))
            assertTrue(x.lines.any { it.inverse }, d)
            assertEquals(0, x.escPos(false, false).count(0x1D, 0x76, 0x30), d)
        }
        assertTrue(Ticket.sample(base.copy(ticketDesign = "SAVINGS")).lines.any { it.inverse && "Ahorraste RD$50.00" in it.text })
    }

    @Test
    fun elTotalDeOrdenadoNoTocaLosBordes() {
        fun band(width: Int, total: Long) = Ticket(width, Ticket.Design.CLASSIC).also { Ticket.totalBand(it, total, "RD$") }.let { t -> t to t.lines.map { t.aligned(it) } }
        // 80 mm: "TOTAL" separado del borde izquierdo y el último número del derecho, en letra grande.
        val (t80, l80) = band(48, 91_500)
        assertEquals(listOf(" TOTAL" + " ".repeat(8) + "RD$915.00 "), l80)
        assertEquals(Ticket.Style.Big, t80.lines.single().style)
        // Un total grande todavía cabe en letra grande (justo) con dos espacios en medio.
        assertEquals(listOf(" TOTAL  RD$1,234,567.89 "), band(48, 123_456_789).second)
        // Más grande: en negrita del tamaño normal, en una franja.
        val (tb, lb) = band(48, 1_234_567_890)
        assertEquals(Ticket.Style.Bold, tb.lines.single().style)
        assertTrue(lb.single().startsWith(" TOTAL ") && lb.single().endsWith("RD$12,345,678.90 "), lb.single())
        // 58 mm: el título y el importe en dos líneas negras, cada una con su espacio a los lados.
        for (total in listOf(91_500L, 123_456_789L, 100_000_000_000L)) {
            val (t, lines) = band(32, total)
            lines.forEachIndexed { i, l ->
                val cols = t.cols(t.lines[i].style)
                assertTrue(l.length <= cols, "'$l'")
                assertTrue(l.startsWith(" ") && l.endsWith(" "), "con margen a los dos lados: '$l'")
                assertTrue(t.lines[i].inverse)
            }
            assertTrue(lines.first().startsWith(" TOTAL A PAGAR"), lines.first())
            assertTrue(lines.last().trim() == com.vitrinapos.data.Money.plain(total), lines.last())
        }
        assertEquals(Ticket.Style.Big, band(32, 91_500).first.lines.last().style)
        assertEquals(Ticket.Style.Big, band(32, 123_456_789).first.lines.last().style, "1,234,567.89 cabe al doble en 58 mm con su margen")
        assertEquals(Ticket.Style.Bold, band(32, 100_000_000_000).first.lines.last().style, "1,000,000,000.00 no cabe al doble: negrita normal")
        // En el ticket de verdad.
        val sale = Ticket.sample(base.copy(ticketDesign = "CLASSIC", paperWidthMm = 80))
        assertTrue(sale.lines.any { it.inverse && sale.aligned(it) == " TOTAL" + " ".repeat(8) + "RD$915.00 " }, sale.preview())
    }

    @Test
    fun totalEnRecuadroConSignosOConMas() {
        val t = Ticket.sample(base.copy(ticketDesign = "BOXED", paperWidthMm = 80))
        val p = t.preview()
        assertTrue("┌" + "─".repeat(46) + "┐" in p, p)
        assertTrue(p.lines().any { it.startsWith("│ TOTAL A PAGAR") && it.endsWith("RD$915.00 │") && it.length == 48 }, p)
        // A la impresora: los signos de recuadro de su tabla PC850 (0xDA ┌, 0xC4 ─, 0xB3 │).
        val bytes = t.escPos(ascii = false, openDrawer = false)
        assertTrue(bytes.indexOf(0xDA, 0xC4, 0xC4) >= 0 && bytes.indexOf(0xB3, 0x20, 'T'.code) >= 0)
        // Las tres líneas del cuadro van pegadas (ESC 3 24) para que las rayas verticales se unan; después, el avance normal.
        val box = bytes.indexOf(0xDA, 0xC4, 0xC4)
        assertTrue(bytes.indexOf(0x1B, 0x33, 24) in (box - 20) until box)
        assertTrue(bytes.indexOf(0x1B, 0x32, from = box) > bytes.indexOf(0xC0, 0xC4, 0xC4))
        // Sin acentos: +---+ y |.
        val a = Ticket.sample(base.copy(ticketDesign = "BOXED", paperWidthMm = 58, ticketAscii = true))
        val ap = a.preview()
        assertTrue("+" + "-".repeat(30) + "+" in ap && ap.lines().any { it.startsWith("| TOTAL A PAGAR") && it.endsWith("|") }, ap)
        // Un total largo en 58 mm: "TOTAL" y el importe, sin pasarse.
        val big = Ticket(32, Ticket.Design.BOXED); Ticket.boxedTotal(big, "RD$1,234,567.89")
        big.lines.forEach { assertEquals(32, big.aligned(it).length, big.preview()) }
        assertTrue(big.preview().lines().any { it.startsWith("│ TOTAL") && "RD$1,234,567.89" in it }, big.preview())
    }

    @Test
    fun letraGrandeUsaDobleAlto() {
        for (paper in listOf(58, 80)) {
            val t = Ticket.sample(base.copy(ticketDesign = "LARGE", paperWidthMm = paper))
            assertTrue(t.lines.any { it.style == Ticket.Style.Tall && "Cargador tipo C" in it.text })
            assertTrue(t.lines.any { it.text.startsWith("TOTAL") && it.style == Ticket.Style.Big }, t.preview())
            assertTrue(t.escPos(false, false).indexOf(0x1D, 0x21, 0x01) >= 0, "GS ! 1: doble alto")
        }
    }

    @Test
    fun elQrSoloConEnlace() {
        val qrCmd = intArrayOf(0x1D, 0x28, 0x6B, 4, 0, 49, 65, 50, 0)
        val none = Ticket.sample(base.copy(ticketDesign = "SOCIAL"))
        assertTrue(none.lines.none { it.qr != null })
        assertEquals(-1, none.escPos(false, false).indexOf(*qrCmd))
        val withLink = Ticket.sample(base.copy(ticketDesign = "SOCIAL", ticketQrLink = "809-555-0100"))
        assertEquals("https://wa.me/18095550100", withLink.lines.single { it.qr != null }.qr)
        assertTrue("Escanea y escríbenos por WhatsApp" in withLink.preview())
        assertTrue(withLink.escPos(false, false).indexOf(*qrCmd) >= 0)
        // Con otro diseño el enlace no saca QR.
        assertTrue(Ticket.sample(base.copy(ticketDesign = "CLASSIC", ticketQrLink = "809-555-0100")).lines.none { it.qr != null })
        assertEquals("https://instagram.com/bladitech", Ticket.qrLink("@bladitech"))
        assertEquals("https://facebook.com/bladitech", Ticket.qrLink("facebook.com/bladitech"))
        assertEquals("https://wa.me/18095550100", Ticket.qrLink("+1 (809) 555-0100"))
        assertEquals("https://linktr.ee/x", Ticket.qrLink(" https://linktr.ee/x "))
        assertNull(Ticket.qrLink("  "))
    }

    @Test
    fun losNombresDeAntesSiguenSirviendo() {
        assertEquals("MODERN", AppSettings.fromMap(mapOf("ticketDesign" to "Moderno")).ticketDesign)
        assertEquals("CLASSIC", AppSettings.fromMap(mapOf("ticketDesign" to "Ordenado")).ticketDesign)
        assertEquals("MODERN", AppSettings.fromMap(mapOf("ticketDesign" to "MODERN")).ticketDesign)
        assertEquals("SOCIAL", AppSettings.fromMap(mapOf("ticketDesign" to "SOCIAL")).ticketDesign)
        assertEquals("CLASSIC", AppSettings.fromMap(mapOf("ticketDesign" to "otro")).ticketDesign)
        assertEquals(Ticket.Design.MODERN, Ticket.Design.of("Moderno"))
    }

    /** Lo de la impresora se guarda en este equipo y sigue ahí al cerrar y volver a abrir la app (el mismo archivo). */
    @Test
    fun laImpresoraQuedaGuardadaAlVolverAAbrir() = runBlocking {
        val dir = Files.createTempDirectory("impresora-guardada").toString()
        System.setProperty("vitrina.dataDir", dir)
        val g = AppGraph(DesktopPlatform())
        g.repo.saveSettings(g.repo.settings.value.copy(
            printerId = "usb:0483:5743", printerName = "QMAX QCCP-80H · USB directo", printerLink = "usb", paperWidthMm = 80,
            ticketDesign = "BOXED", ticketQrLink = "@bladitech", openDrawer = true,
        ))
        g.repo.metaPut("printer.queue.usb:0483:5743", "QMAX_QCCP_80H")
        g.repo.close()
        System.setProperty("vitrina.dataDir", dir)
        val again = AppGraph(DesktopPlatform())
        try {
            val s = again.repo.settings.value
            assertEquals("usb:0483:5743", s.printerId)
            assertEquals("QMAX QCCP-80H · USB directo", s.printerName)
            assertEquals("usb", s.printerLink)
            assertEquals(80, s.paperWidthMm)
            assertTrue(s.openDrawer)
            assertEquals("BOXED", s.ticketDesign)
            assertEquals("@bladitech", s.ticketQrLink)
            assertEquals(s, again.repo.currentSettings())
            assertEquals("QMAX_QCCP_80H", again.repo.metaGet("printer.queue.usb:0483:5743"))
        } finally { again.repo.close() }
    }

    private val lpstat = """
        device for HP_LaserJet: ipp://192.168.1.40/ipp/print
        device for POS_80: usb://Printer/POS-80?serial=FC2A3B40D1
        device for QMAX_QCCP_80H: usb://QMAX/QCCP-80H
        device for Brother_QL_800: usb://Brother/QL-800?serial=000G0Z123456
    """.trimIndent()

    @Test
    fun encontrarLaColaDeLaImpresora() {
        val uris = PrinterQueues.parseLpstat(lpstat)
        assertEquals(4, uris.size)
        assertEquals("usb://Printer/POS-80?serial=FC2A3B40D1", uris["POS_80"])
        assertEquals(PrinterQueues.UsbUri("Printer", "POS-80", "FC2A3B40D1"), PrinterQueues.usbUri(uris.getValue("POS_80")))
        assertEquals(PrinterQueues.UsbUri("Brother", "QL 800", ""), PrinterQueues.usbUri("usb://Brother/QL%20800"))
        assertNull(PrinterQueues.usbUri("ipp://192.168.1.40/ipp/print"))
        // La USB directa que la Mac tomó: la cola con su marca y modelo.
        assertEquals("QMAX_QCCP_80H", PrinterQueues.queueForUsb("QMAX QCCP-80H · USB directo", uris))
        assertEquals("POS_80", PrinterQueues.queueForUsb("Printer POS-80 · USB directo", uris))
        // La que sirvió la última vez va primero; si ya no está, se busca otra vez.
        assertEquals("POS_80", PrinterQueues.queueForUsb("Impresora USB", uris, remembered = "POS_80"))
        assertEquals("QMAX_QCCP_80H", PrinterQueues.queueForUsb("QMAX QCCP-80H · USB directo", uris, remembered = "YA_NO_ESTA"))
        // Sin parecido: solo si hay una sola por USB.
        assertNull(PrinterQueues.queueForUsb("Impresora USB", uris))
        assertEquals("POS_80", PrinterQueues.queueForUsb("Impresora USB", mapOf("POS_80" to "usb://Printer/POS-80", "HP" to "ipp://x")))
        assertNull(PrinterQueues.queueForUsb("Impresora USB", mapOf("HP" to "ipp://x")))
        // La cola guardada con otro nombre (el sistema la agregó otra vez): por la dirección o por el nombre con un número.
        val renamed = mapOf("POS_80_2" to "usb://Printer/POS-80?serial=FC2A3B40D1", "HP_LaserJet" to "ipp://192.168.1.40/ipp/print")
        assertEquals("POS_80", PrinterQueues.queueFor("POS_80", uris))
        assertEquals("POS_80_2", PrinterQueues.queueFor("POS_80", renamed, "usb://Printer/POS-80?serial=FC2A3B40D1"))
        assertEquals("POS_80_2", PrinterQueues.queueFor("POS_80", renamed))
        assertEquals("Caja", PrinterQueues.queueFor("Caja", mapOf("Caja" to ""), null))
        assertEquals("POS-80 (copia 1)", PrinterQueues.queueFor("POS-80", mapOf("POS-80 (copia 1)" to "", "POS-58" to "")))
        assertNull(PrinterQueues.queueFor("POS-80", mapOf("POS-58" to "", "POS_80_FISCAL" to "")), "no se confunde con otra")
        assertEquals("TICKETS", PrinterQueues.queueFor("Caja", mapOf("TICKETS" to "usb://QMAX/QCCP-80H"), "usb://QMAX/QCCP-80H"))
        assertNull(PrinterQueues.queueFor("Caja", renamed))
    }

    /** Una Mac de prueba: la USB directa la tiene el sistema (o está apagada) y sus colas son las de [lpstat]. */
    private class MacDePrueba(base: Platform, var usb: String, var queues: Map<String, String>) : Platform by base {
        val printed = mutableListOf<String>()
        override val isDesktop: Boolean get() = true
        override suspend fun systemPrinterUris() = queues
        override suspend fun printRaw(printer: PrinterDevice, bytes: ByteArray) {
            when {
                printer.id.startsWith("usb:") && usb == "busy" -> throw PrinterBusyException("La Mac está usando esta impresora")
                printer.id.startsWith("usb:") && usb == "off" -> throw PrinterOffException()
                printer.id.startsWith("usb:") -> printed += printer.id
                printer.id in queues -> printed += printer.id
                else -> throw PrinterOffException()
            }
        }
    }

    @Test
    fun siLaMacTomaLaImpresoraSeImprimePorSuCola() = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("impresora-mac").toString())
        val mac = MacDePrueba(DesktopPlatform(), "busy", PrinterQueues.parseLpstat(lpstat))
        val g = AppGraph(mac)
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val app = AppState(g, scope)
            val qmax = PrinterDevice("usb:0483:5743", "QMAX QCCP-80H · USB directo")
            app.sendToPrinter(qmax, byteArrayOf(1))
            assertEquals(listOf("QMAX_QCCP_80H"), mac.printed)
            assertEquals("QMAX_QCCP_80H", g.repo.metaGet("printer.queue.usb:0483:5743"), "queda anotada")
            assertEquals("", g.repo.settings.value.printerId, "la configuración no se toca")
            // Si la Mac la suelta, otra vez por USB directo.
            mac.usb = "ok"; mac.printed.clear()
            app.sendToPrinter(qmax, byteArrayOf(1))
            assertEquals(listOf("usb:0483:5743"), mac.printed)
            // Apagada: "No encuentro la impresora…" (y no se borra nada).
            mac.usb = "off"
            val e = assertFailsWith<PrinterOffException> { app.sendToPrinter(qmax, byteArrayOf(1)) }
            assertEquals("No encuentro la impresora. Revisa que esté encendida y con el cable puesto.", e.message)
            // Tomada y sin cola en el sistema: el aviso de qué hacer en la Mac.
            mac.usb = "busy"; mac.queues = mapOf("HP" to "ipp://x")
            assertFailsWith<PrinterBusyException> { app.sendToPrinter(qmax, byteArrayOf(1)) }
            // La de la computadora con otro nombre: la de la misma dirección.
            mac.queues = mapOf("POS_80_2" to "usb://Printer/POS-80?serial=FC2A3B40D1"); mac.printed.clear()
            g.repo.metaPut("printer.uri.POS_80", "usb://Printer/POS-80?serial=FC2A3B40D1")
            app.sendToPrinter(PrinterDevice("POS_80", "POS_80"), byteArrayOf(1))
            assertEquals(listOf("POS_80_2"), mac.printed)
            assertEquals("POS_80_2", g.repo.metaGet("printer.queue.POS_80"))
            // Sin ninguna parecida: no la encuentra.
            mac.queues = emptyMap()
            assertFailsWith<PrinterOffException> { app.sendToPrinter(PrinterDevice("POS_80", "POS_80"), byteArrayOf(1)) }
            assertFalse(g.repo.metaGet("printer.queue.POS_80").isNullOrBlank())
        } finally { scope.cancel(); g.repo.close() }
    }

    @Test
    fun enLaMacSeImprimePorElNombreDeLaColaYNoPorElQueSeVe() {
        val lpstat = """
            printer POS_80 is idle.  enabled since Mon Dec 21 10:00:00 2026
                Form mounted:
                Description: POS-80
                Location:
            printer HP_LaserJet is idle.  enabled since Mon Dec 21 10:00:00 2026
                Description: HP LaserJet Pro
        """.trimIndent()
        val d = PrinterQueues.parseDescriptions(lpstat)
        assertEquals(mapOf("POS_80" to "POS-80", "HP_LaserJet" to "HP LaserJet Pro"), d)
        assertEquals("POS_80", PrinterQueues.lpQueue("POS-80", d))
        assertEquals("POS_80", PrinterQueues.lpQueue("POS_80", d))
        assertEquals("HP_LaserJet", PrinterQueues.lpQueue("hp laserjet pro", d))
        // Sin descripción: se escribe igual sin signos.
        assertEquals("Q_Max_POS_80", PrinterQueues.lpQueue("Q-Max POS-80", emptyMap(), setOf("Q_Max_POS_80")))
        assertEquals(null, PrinterQueues.lpQueue("Epson", d))
    }

    @Test
    fun elLogoVaEnTirasPequenas() {
        // 296 × 200 puntos: 37 bytes por fila, en tiras de 24 filas (la última de 8), cada una con su GS v 0 entero.
        val m = com.vitrinapos.print.MonoBitmap(296, 200, BooleanArray(296 * 200) { it % 3 == 0 })
        val b = com.vitrinapos.print.LogoRaster.escPos(m)
        val strips = (200 + com.vitrinapos.print.LogoRaster.STRIP_ROWS - 1) / com.vitrinapos.print.LogoRaster.STRIP_ROWS
        assertEquals(strips, b.count(0x1D, 0x76, 0x30, 0, 37, 0))
        assertEquals(3 + strips * 8 + 37 * 200 + 3, b.size, "centrado + cabeceras + puntos + izquierda")
        assertEquals(strips - 1, b.count(0x1D, 0x76, 0x30, 0, 37, 0, 24, 0))
        assertEquals(1, b.count(0x1D, 0x76, 0x30, 0, 37, 0, 8, 0))
    }
}
