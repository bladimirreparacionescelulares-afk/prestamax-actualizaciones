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
 * Una venta de verdad para probar los diseños: 5 artículos (uno al 16 %, uno exento, uno en oferta y uno con código),
 * un descuento de toda la venta, el ITBIS incluido y pagada en efectivo. [credit]: a crédito, con saldo pendiente.
 * [included]: el ITBIS va incluido en el precio (si no, se suma aparte).
 */
internal fun ventaDeMuestra(s: AppSettings, credit: Boolean = false, included: Boolean = true, now: Long = 1_797_000_000_000L): Pair<com.vitrinapos.db.Sale, List<com.vitrinapos.db.SaleItem>> {
    fun item(id: Long, name: String, qty: Double, price: Long, list: Long = 0, rate: Double? = null, taxable: Long = 1, code: String = "") = com.vitrinapos.db.SaleItem(
        id = id, saleId = 0, productId = null, name = name, code = code, qty = qty, price = price, cost = 0, taxable = taxable, serials = "",
        packQty = 1.0, taxRate = rate, areaId = null, listPrice = list, detail = "", listPct = 0L, promo = "", wholesale = 0, retailPrice = 0,
    )
    val items = listOf(
        item(1, "Copia a Color", 1.0, 1_500),
        item(2, "Funda Samsung A15", 1.0, 35_000, list = 40_000),
        item(3, "Cargador tipo C 25W", 2.0, 27_500, code = "CRG-25W"),
        item(4, "Protector de pantalla", 1.0, 25_000, rate = 16.0),
        item(5, "Recarga Claro", 1.0, 20_000, rate = 0.0, taxable = 0),
    )
    val discount = 5_000L
    val calc = com.vitrinapos.data.Totals.compute(items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) }, discount, s.taxRate, included)
    val received = if (credit) 50_000L else 150_000L
    val sale = com.vitrinapos.db.Sale(
        id = 0, number = 128, clientId = null, clientName = if (credit) "María Pérez" else com.vitrinapos.data.Orders.WALK_IN, gross = calc.gross, discount = discount,
        tax = calc.tax, total = calc.total, costTotal = 0, taxIncluded = if (included) 1 else 0,
        paymentMethod = if (credit) com.vitrinapos.data.PaymentMethods.CREDIT else com.vitrinapos.data.PaymentMethods.CASH,
        received = received, changeDue = if (credit) 0 else received - calc.total, status = "OK", quoteId = null, createdAt = now, deviceId = "", userId = null,
        userName = s.sellerName, branchId = com.vitrinapos.data.MAIN_BRANCH, balance = if (credit) calc.total - received else 0, dueAt = null, giftPaid = 0,
        insured = 0, sellerId = null, sellerName = "", orderId = null, areaId = null, creditPaid = 0, wholesale = 0,
    )
    return sale to items
}

/**
 * Los 15 diseños del ticket (Configuración → Impresora y ticket → Cambiar diseño), las franjas negras más altas, el total
 * de Ordenado con su margen, el QR de "Con redes y QR", la impresora que queda guardada al volver a abrir la app y cómo
 * se encuentra otra vez la impresora en la Mac (USB tomada por el sistema, cola con otro nombre).
 */
class TicketDisenosTest {
    private val base = AppSettings().copy(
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
    fun losQuinceDisenosCabenYLlevanLoMismo() {
        assertEquals(AppSettings.TICKET_DESIGNS, Ticket.Design.entries.map { it.name }, "los que se guardan son los de la galería")
        assertEquals((1..15).toList(), Ticket.Design.entries.map { it.number })
        for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) for (ascii in listOf(false, true)) {
            val s = base.copy(ticketDesign = design.name, paperWidthMm = paper, ticketAscii = ascii, ticketQrLink = "809-555-0100")
            val t = Ticket.sample(s)
            val where = "${design.title}, $paper mm${if (ascii) ", sin acentos" else ""}"
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach {
                assertTrue(t.aligned(it).length <= t.cols(it.style), "No cabe ($where): '${t.aligned(it)}'")
            }
            val text = t.preview()
            // El contenido es el mismo en todos: artículos, total, pago, cambio y la oferta (Supermercado, en mayúsculas).
            listOf("Copia a Color", "Funda Samsung A15", "Cargador tipo C", "915.00", "1,000.00", "85.00", "400.00", "Oferta", "-50.00").forEach {
                assertTrue(text.contains(it, ignoreCase = true), "Falta \"$it\" ($where):\n$text")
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
            assertTrue(lines.first().startsWith(" TOTAL PAGADO"), lines.first())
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
        assertTrue(p.lines().any { it.startsWith("│ TOTAL PAGADO") && it.endsWith("RD$915.00 │") && it.length == 48 }, p)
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
        assertTrue("+" + "-".repeat(30) + "+" in ap && ap.lines().any { it.startsWith("| TOTAL PAGADO") && it.endsWith("|") }, ap)
        // Un total largo en 58 mm: "TOTAL" y el importe, sin pasarse.
        val big = Ticket(32, Ticket.Design.BOXED); Ticket.boxedTotal(big, "RD$1,234,567.89")
        big.lines.forEach { assertEquals(32, big.aligned(it).length, big.preview()) }
        assertTrue(big.preview().lines().any { it.startsWith("│ TOTAL") && "RD$1,234,567.89" in it }, big.preview())
    }

    /** Moderno, Total en recuadro, Ordenado en 58 mm y los nuevos: "TOTAL PAGADO" si ya pagó; "TOTAL A PAGAR" si queda saldo. */
    @Test
    fun totalPagadoOTotalAPagar() {
        val designs = listOf("MODERN" to 80, "MODERN" to 58, "BOXED" to 80, "BOXED" to 58, "CLASSIC" to 58) + Ticket.Design.entries.filter { it.lowEnergy }.flatMap { listOf(it.name to 80, it.name to 58) }
        for ((d, mm) in designs) {
            val s = base.copy(ticketDesign = d, paperWidthMm = mm)
            val (paid, items) = ventaDeMuestra(s)
            val p = Ticket.forSale(s, paid, items).preview()
            assertTrue("TOTAL PAGADO" in p && "A PAGAR" !in p, "$d $mm mm, pagada:\n$p")
            val (credit, items2) = ventaDeMuestra(s, credit = true)
            val c = Ticket.forSale(s, credit, items2).preview()
            assertTrue("TOTAL A PAGAR" in c && "PAGADO" !in c, "$d $mm mm, a crédito:\n$c")
            // Anulada: solo "TOTAL".
            val v = Ticket.forSale(s, paid.copy(status = "VOID"), items).preview()
            assertTrue("PAGADO" !in v && "A PAGAR" !in v && "TOTAL" in v, "$d $mm mm, anulada:\n$v")
        }
        // El de la venta de muestra de la galería (pagada en efectivo).
        assertTrue("TOTAL PAGADO" in Ticket.sample(base.copy(ticketDesign = "MODERN")).preview())
        val sale = ventaDeMuestra(base).first
        assertEquals("TOTAL PAGADO", Ticket.totalLabel(sale))
        assertEquals("TOTAL A PAGAR", Ticket.totalLabel(sale.copy(balance = 100)))
        assertEquals("TOTAL", Ticket.totalLabel(sale.copy(insured = 100)), "lo que paga el cliente va aparte")
        // Total en recuadro con un total enorme en 58 mm: no cabe "TOTAL PAGADO" y queda "TOTAL".
        val big = Ticket(32, Ticket.Design.BOXED); Ticket.boxedTotal(big, "RD$123,456,789.00", Ticket.PAID)
        assertTrue(big.preview().lines().any { it.startsWith("│ TOTAL ") && "RD$123,456,789.00" in it } && "PAGADO" !in big.preview(), big.preview())
    }

    /**
     * Los diseños nuevos (11 al 15) gastan poca energía: ninguna línea en blanco sobre negro (sin GS B 1 en lo que se manda
     * a la impresora), y todos los diseños caben en 58 y 80 mm con una venta de verdad (16 %, exento, descuento, a crédito).
     */
    @Test
    fun losNuevosNoLlevanFranjasNegrasYTodosCaben() {
        for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) for (credit in listOf(false, true)) for (ascii in listOf(false, true)) {
            val s = base.copy(ticketDesign = design.name, paperWidthMm = paper, ticketAscii = ascii, ticketBarcode = true)
            val (sale, items) = ventaDeMuestra(s, credit = credit)
            val t = Ticket.forSale(s, sale, items)
            val where = "${design.number}. ${design.title}, $paper mm${if (credit) ", a crédito" else ""}${if (ascii) ", sin acentos" else ""}"
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach {
                assertTrue(t.aligned(it).length <= t.cols(it.style), "No cabe ($where): '${t.aligned(it)}'")
            }
            val text = t.preview()
            listOf("Copia a Color", "Protector de pantalla", "Recarga Claro", "-50.00", com.vitrinapos.data.Money.plain(sale.total)).forEach {
                assertTrue(text.contains(it, ignoreCase = true), "Falta \"$it\" ($where):\n$text")
            }
            if (design.lowEnergy) {
                assertTrue(t.lines.none { it.inverse }, "Franja negra en un diseño de poca energía ($where):\n$text")
                assertEquals(-1, t.escPos(ascii, openDrawer = false).indexOf(0x1D, 0x42, 1), "GS B 1 ($where)")
            }
        }
        // Ultraligero: nada en letra grande; solo el total de doble alto.
        val light = Ticket.sample(base.copy(ticketDesign = "LIGHT", paperWidthMm = 80))
        assertTrue(light.lines.none { it.style == Ticket.Style.Big }, light.preview())
        assertEquals(listOf("TOTAL PAGADO"), light.lines.filter { it.style == Ticket.Style.Tall }.map { it.text.substringBefore("  ") })
        // Punteado: puntitos entre el nombre y el importe.
        val dotted = Ticket.sample(base.copy(ticketDesign = "DOTTED", paperWidthMm = 80)).preview()
        assertTrue(Regex("Cargador tipo C \\.{5,} 550\\.00").containsMatchIn(dotted), dotted)
        // Factura: el cuadro de la venta y las columnas con el precio.
        val inv = Ticket.sample(base.copy(ticketDesign = "INVOICE", paperWidthMm = 80)).preview()
        assertTrue(inv.lines().any { it.startsWith("│ Venta #0009") && it.endsWith("│") && it.length == 48 }, inv)
        assertTrue(inv.lines().any { Regex("^CANT DESCRIPCIÓN +PRECIO +IMPORTE$").matches(it) }, inv)
        // Supermercado: "2 @ 275.00" arriba y el nombre en mayúsculas.
        val market = Ticket.sample(base.copy(ticketDesign = "MARKET", paperWidthMm = 58)).preview()
        assertTrue("  2 @ 275.00\nCARGADOR TIPO C" in market, market)
    }

    /**
     * Detallado: CANT · DESCRIPCIÓN · ITBIS · IMPORTE en 80 mm (en 58 mm, la descripción arriba y la cantidad,
     * el ITBIS y el importe debajo). La columna del ITBIS suma exactamente el ITBIS de la venta y el de cada tasa de los
     * totales: cada línea se redondea y la diferencia la absorbe la línea con más ITBIS de su tasa.
     */
    @Test
    fun detalladoConItbisPorArticulo() {
        for (included in listOf(true, false)) for (credit in listOf(false, true)) {
            val s = base.copy(ticketDesign = "DETAILED", paperWidthMm = 80)
            val (sale, items) = ventaDeMuestra(s, credit = credit, included = included)
            val taxes = Ticket.lineTaxes(s, sale, items)
            assertEquals(sale.tax, taxes.sum(), "la columna suma el ITBIS de la venta (incluido: $included)")
            assertEquals(0L, taxes[4], "el exento no lleva ITBIS")
            val t = Ticket.forSale(s, sale, items)
            val p = t.preview()
            assertTrue(p.lines().any { Regex("^CANT DESCRIPCIÓN +ITBIS +IMPORTE$").matches(it) }, p)
            // Cada artículo con su ITBIS (con su letra: hay 18 %, 16 % y exento) y su importe.
            val rows = items.mapIndexed { i, it -> p.lines().first { l -> l.contains(it.name.take(18)) } to i }
            rows.forEach { (row, i) ->
                val want = if (i == 4) " E " else " " + com.vitrinapos.data.Money.plain(taxes[i]) + if (i == 3) " R " else " G "
                assertTrue(want in row, "'$row' sin '$want':\n$p")
            }
            // Los totales: subtotal sin ITBIS, el ITBIS de cada tasa (lo de su columna), lo exento y el total.
            val g = taxes.filterIndexed { i, _ -> i < 3 }.sum(); val r = taxes[3]
            assertTrue(Regex("ITBIS 18% \\(G\\) +${Regex.escape(com.vitrinapos.data.Money.plain(g))}").containsMatchIn(p), p)
            assertTrue(Regex("ITBIS 16% \\(R\\) +${Regex.escape(com.vitrinapos.data.Money.plain(r))}").containsMatchIn(p), p)
            assertTrue(Regex("Subtotal sin ITBIS +${Regex.escape(com.vitrinapos.data.Money.plain(sale.total - sale.tax))}").containsMatchIn(p), p)
            assertTrue("  Incluye exento (E)" in p, p)
            assertTrue(Regex((if (credit) "TOTAL A PAGAR" else "TOTAL PAGADO") + " +RD\\$").containsMatchIn(p), p)
            // 58 mm: lo mismo, la descripción en su línea.
            val n = Ticket.forSale(s.copy(paperWidthMm = 58), sale, items)
            val np = n.preview()
            n.lines.forEach { assertTrue(n.aligned(it).length <= n.cols(it.style), "'${n.aligned(it)}'") }
            assertTrue(np.lines().any { Regex("^CANT x PRECIO +ITBIS +IMPORTE$").matches(it) }, np)
            assertTrue(np.lines().any { it.startsWith("  2 x 275.00") && it.endsWith("550.00") && " " + com.vitrinapos.data.Money.plain(taxes[2]) + " G " in it }, np)
        }
        // Una sola tasa (la muestra de la galería): sin letras, y la columna suma lo mismo.
        val s = base.copy(ticketDesign = "DETAILED", paperWidthMm = 80)
        val sample = Ticket.sample(s).preview()
        assertTrue(Regex("ITBIS 18% +139\\.58").containsMatchIn(sample) && "(G)" !in sample, sample)
        // Un negocio sin ITBIS: la columna en 0.00 y el exento con E.
        val (sale, items) = ventaDeMuestra(s.copy(taxRate = 0.0))
        assertEquals(List(5) { 0L }, Ticket.lineTaxes(s.copy(taxRate = 0.0), sale, items))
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
