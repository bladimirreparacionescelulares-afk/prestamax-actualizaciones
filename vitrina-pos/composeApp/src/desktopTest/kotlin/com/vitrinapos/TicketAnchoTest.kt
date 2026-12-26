package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.GiftCardInfo
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Repository
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashItem
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WasherPay
import com.vitrinapos.db.Branch
import com.vitrinapos.db.ClientPackage
import com.vitrinapos.db.CreditPayment
import com.vitrinapos.db.EcfDoc
import com.vitrinapos.db.GiftBatch
import com.vitrinapos.db.GiftCard
import com.vitrinapos.db.InsuranceAuth
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.db.SaleOrder
import com.vitrinapos.db.SalePay
import com.vitrinapos.db.SessionUse
import com.vitrinapos.db.WashMember
import com.vitrinapos.db.WashTicket
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Todos los tickets, con datos largos y feos (nombres, eslogan, dirección, falla, "Funciona:", montos grandes), en
 * 58 mm (32 letras) y 80 mm (48 letras) y en los dos diseños: ninguna línea se pasa del ancho del papel y no se
 * pierde ninguna palabra (lo largo pasa a la línea siguiente, nunca se corta).
 * Con -Dscreenshots=/carpeta guarda en tickets-texto/ el texto de cada ticket como sale impreso.
 */
class TicketAnchoTest {
    private val now = Time.now()
    private val longName = "María Altagracia de los Santos Fernández Rodríguez"
    private val longTech = "Bladimir Rodríguez Peña del Carmen"

    private val base = com.vitrinapos.data.AppSettings().copy(
        businessName = "Bladi Tech Celular & Accesorios Multiservicios",
        businessTagline = "Tu solución Tecnológica en un solo Lugar, con garantía y servicio a domicilio",
        address = "Calle Prof. Juan Bosch esquina Av. 27 de Febrero, Plaza Comercial Las Américas, local 14-B, Santo Domingo Este",
        phone = "809-555-0100 / 829-555-0199", taxId = "1-31-12345-6", currencySymbol = "RD$",
        fiscalName = "Inversiones Tecnológicas Bladimir & Asociados, S.R.L.", fiscalRnc = "131123456",
        fiscalAddress = "Av. Winston Churchill #1099, Torre Empresarial Acrópolis, piso 17, Ensanche Piantini",
        ticketFooter = "¡Gracias por preferirnos, vuelva pronto!\nNo se aceptan devoluciones después de 30 días ni sin la factura original\nSíguenos en Instagram @bladitechcelular",
        sellerName = "Vendedor de turno", ticketBarcode = true, modInsurance = true,
    ).copy(
        repairTerms = "El taller no se hace responsable por pérdida de datos, SIM o memorias dejadas en el equipo. Revise su equipo al retirarlo.",
    )

    private fun branch() = Branch(2, "Sucursal Megacentro, segundo nivel, frente a la plaza de comidas", "Av. San Vicente de Paúl, Megacentro, local 220-B, Santo Domingo Este", "809-555-0200", 1, 0, 0)

    private fun repair(deviceStatus: String = "RECIBIDO") = RepairOrder(
        1, 3, null, longName, "+1 (809) 555-0101 ext. 25", "maria.altagracia.santos@correo-largo.com.do", "TELEFONO", "Apple", "iPhone XS Max 256GB Dorado edición especial",
        "356789012345678", "Dorado rosado con borde negro", "NONE", "",
        "Batería mala (realizar cambio), la pantalla parpadea al subir el brillo y el altavoz superior se escucha muy bajo en llamadas",
        "Pantalla=mal;Tapa trasera rayada en la esquina=mal;Enciende=ok;Sin humedad=ok;Táctil=ok;Carga=ok;Cámara=ok;Audio=ok;Botones=ok;Señal / Wi-Fi=ok;Face ID=ok",
        "SIM,Funda de silicona transparente,Protector de pantalla,Cargador original", "",
        123_456_789, 2_500_000, 1_500_000, now + 6 * 86_400_000L, longTech, deviceStatus, "", longTech, 0, 30, now, null, now - 86_400_000L, now, 1L, null, null, "", "", null, "",
    )

    private fun ecf(type: Long, env: String = "CERT") = EcfDoc(
        1, 1, type, "E310000000123", "ACEPTADO", "<FechaVencimientoSecuencia>31-12-2027</FechaVencimientoSecuencia>", "", "AbC123", now, 123_456_789,
        "131987654", "Distribuidora Internacional de Repuestos y Accesorios Móviles del Caribe, S.R.L.", if (type == 34L) "E310000000099" else "",
        "", "", 0, null, "", env, now, now, "", "", null, "", "", null, "", 0, "",
    )

    private fun wash(status: String = "QUEUE") = WashTicket(
        1, "2026-12-16", 34, "L-034-XYZ", "A123456", "YIPETA", "Gris plata metalizado", "Toyota Land Cruiser Prado TX-L 2019", null, longName, "8095550101",
        WashItems.encode(listOf(
            WashItem(null, "Lavado completo premium con aspirado de alfombras y maletero", 125_000, 30),
            WashItem(null, "Encerado a mano", 80_000, 20, qty = 2.0),
            WashItem(null, "Ambientador", 15_000, 0),
        )),
        305_000, 50, status, 0, "Pedro", "Cliente pide no usar silicona en el tablero", "", null, "", 1, now, null, null, null, now, 0, -1, 0, 0, "", null,
    )

    private fun all(s: com.vitrinapos.data.AppSettings, sale: com.vitrinapos.db.Sale, items: List<com.vitrinapos.db.SaleItem>): Map<String, Ticket> {
        val r = repair()
        val delivered = r.copy(status = "ENTREGADO", deliveredAt = now)
        val pays = listOf(
            SalePay(1, sale.id, PaymentMethods.CASH, 60_000_000, 100_000_000, null, "", "OK", "", null, 1, now),
            SalePay(2, sale.id, PaymentMethods.TRANSFER, 40_000_000, 0, null, "REF-2026121600098765", "OK", "", null, 1, now),
            SalePay(3, sale.id, PaymentMethods.CREDIT, 23_456_789, 0, null, "", "OK", "", null, 1, now),
        )
        val ins = InsuranceAuth(1, sale.id, 1, "Seguro Nacional de Salud Plan Avanzado Internacional", "0123456789012", longName, "AUT-998877665544", 5_000_000,
            sale.total, 1_000_000, 0, "", null, "OPEN", 0, "", 1, "", now, now)
        val insured = sale.copy(insured = 5_000_000)
        val credit = sale.copy(paymentMethod = PaymentMethods.CREDIT, received = 1_000_000, balance = 122_456_789, dueAt = now + 30 * 86_400_000L)
        val batch = GiftBatch(1, "Navidad", "AMOUNT", 1_500_000_000, null, "", 0, 1, 10, now + 90 * 86_400_000L, "zen",
            "Tarjeta de regalo especial de Navidad para alguien muy querido", "Que disfrutes este regalo con mucho cariño de parte de toda la familia Rodríguez", null,
            "OK", "", 1, now, "", null, null)
        val card = GiftCard(1, "GC-7Q2K-9XHM-44PL", 1, "SOLD", 750_000_000, null, now, null, null, longName, longTech, null, now, now)
        val pack = ClientPackage(1, 1, null, null, "Paquete de masajes relajantes con piedras calientes y aromaterapia", 10, 3, now + 60 * 86_400_000L, "OK", 1, now, longTech, 0)
        val use = SessionUse(1, 1, 1, 3, "Terapeuta Ana Lucía Martínez de la Cruz", "Sala Zen del segundo piso con vista al jardín", "Prefiere presión suave en la espalda baja y el cuello", "OK", "", "", 1, now, 0)
        val payRows = listOf(
            CreditPayment(1, 12, 1, 1, 50_000_000, PaymentMethods.TRANSFER, "Abono de la quincena, pagó por transferencia del Banco Popular", "OK", longTech, "", 1, now),
            CreditPayment(2, 12, 1, 2, 1_234_567, PaymentMethods.TRANSFER, "", "OK", longTech, "", 1, now),
        )
        val order = SaleOrder(1, "u", "P-0042", "2026-12-16", 42, null, longName, "", "Llevar a la caja de la izquierda, el cliente espera en la fila de preferencia", 0,
            Orders.encodeItems(listOf(
                CartLine(null, "Cargador Samsung original 25W tipo C con cable de dos metros", "", 3.0, 125_000, 0, true, null, false),
                CartLine(null, "Funda", "", 1.0, 99_999_999, 0, true, null, false),
            )),
            100_374_999, 0, "OPEN", 1, now + 3_600_000L, null, longTech, "", null, null, null, "", null, null, "", "", null, "", "", 1, now, now, "", null, "", null)
        val member = WashMember(1, 1, longName, "", 1, "Plan Oro Ilimitado Familiar con encerado mensual", 1, "A123456,G456789,L998877", 0, 0, now + 20 * 86_400_000L,
            "ACTIVE", null, null, 0, 0, null, 1, now, now, "", "", null)
        val sm = Repository.CashSummary(500_000, 987_654_321, 12_345_678, 23_456_789, 100_000, 2_000_000, 300_000, 985_754_321, emptyList(), 44_444_444, 5_555_555, 100_000_000)
        val washerPay = WasherPay(longTech, 40, 3, 912_345_678, 364_938_271, 2_500_000, 35, listOf(wash(), wash().copy(number = 35, plate = "G456789", tip = 50_000)))
        return linkedMapOf(
            "venta" to Ticket.forSale(s, sale, items, area = "Colmado, Ferretería y Repuestos de Celulares", station = "Caja 2 del pasillo central"),
            "venta-copia-sucursal" to Ticket.forSale(s, sale, items, reprint = true, branch = branch()),
            "venta-combinado" to Ticket.forSale(s, sale.copy(balance = 23_456_789, dueAt = now), items, pays = pays),
            "venta-credito" to Ticket.forSale(s, credit, items),
            "venta-seguro" to Ticket.forSale(s, insured, items, insurance = ins),
            "venta-ecf31" to Ticket.forSale(s, sale, items, ecf = ecf(31)),
            "venta-ecf32" to Ticket.forSale(s, sale, items, ecf = ecf(32, "PROD").copy(buyerRnc = "", buyerName = "")),
            "nota-credito-ecf34" to Ticket.forSale(s, sale, items, ecf = ecf(34)),
            "venta-sin-conexion" to Ticket.forSale(s, sale.copy(number = -7, status = "VOID"), items),
            "entrega-taller" to Ticket.forSale(s, sale, items, repair = delivered),
            "entrega-sin-reparar" to Ticket.forSale(s, sale, items, repair = delivered.copy(warrantyDays = 0)),
            "recepcion-taller" to Ticket.forRepair(s, r, branch(), "https://vitrinapos.app/t/bladitech/REP-0003-9f8e7d6c5b4a3f2e1d0c"),
            "recepcion-taller-sin-enlace" to Ticket.forRepair(s, r),
            "corte-caja" to Ticket.forCashClose(s, now - 36_000_000L, now, sm, 990_000_000, longTech, "Faltó cambio de 2,000 y se pagó al mensajero de la farmacia con efectivo de la caja",
                listOf(200_000L to 4321, 100_000L to 12, 5_000L to 3)),
            "tarjeta-regalo" to Ticket.forGiftCard(s, GiftCardInfo(card, batch), branch()),
            "regalo-paquete" to Ticket.forGift(s, pack, longName, branch()),
            "sesion-spa" to Ticket.forSession(s, use, pack, longName),
            "abono-credito" to Ticket.forCreditPayment(s, payRows, longName, mapOf(1L to 1234L, 2L to 98765L), 0, 51_234_567),
            "turno-lavado" to Ticket.forWash(s, wash(), 3, 45, branch(), "https://vitrinapos.app/l/bladitech/L-034-XYZ-ABCDEFGHIJKLMNOP", "Lleva 7 de 10 sellos: el próximo lavado completo le sale gratis"),
            "pedido" to Ticket.forOrder(s, order, Orders.qr(order)),
            "pago-lavador" to Ticket.forWasherPay(s, washerPay, "Del lunes 7 al domingo 13 de diciembre de 2026"),
            "carnet-socio" to Ticket.forMemberCard(s, member, "SOC-000123", "https://vitrinapos.app/m/bladitech/SOC-000123"),
            "cartel-reservas" to Ticket.forBookingPoster(s, "https://vitrinapos.app/reservas/bladi-tech-celular-accesorios", "Reparaciones, lavado de vehículos y masajes relajantes", com.vitrinapos.data.BookingKind.WASH),
            "prueba" to Ticket.test(s),
            "prueba-conexion" to Ticket.connectionTest(s, "Red · 192.168.100.250:9100 (Impresora de la cocina, segundo piso)"),
        )
    }

    /** Palabras del texto que deben verse completas en el ticket. */
    private fun words(vararg texts: String) = texts.flatMap { it.split(' ', '\n') }.map { it.trim(',', '.', '(', ')') }.filter { it.length > 2 }

    @Test
    fun ningunTicketSePasaDelPapelNiSeCorta(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("tickets-ancho").toString())
        val graph = AppGraph(DesktopPlatform())
        val repo = graph.repo
        SampleData.load(repo)
        repo.openCashSession(0)
        val products = repo.db.productQueries.selectActive().executeAsList()
        val lines = products.take(3).mapIndexed { i, p -> CartLine.of(p, (i % 2 + 1).toDouble()) }
        val saleId = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 1_000_000_000, null)
        val sale = repo.saleById(saleId)!!.copy(
            clientName = longName, userName = longTech, discount = 1_234_567, gross = 124_691_356, tax = 18_833_408, total = 123_456_789,
            received = 200_000_000, changeDue = 76_543_211,
        )
        val raw = repo.saleItems(saleId)
        val items = listOf(
            raw[0].copy(name = "Pantalla OLED original iPhone XS Max con marco y adhesivo incluido", qty = 1.255, price = 99_999_999, code = "PANT-XSMAX-OLED-ORIG", serials = "356789012345678,356789012345679"),
            raw[1].copy(name = "Cable", qty = 1234.0, price = 25_000, taxable = 0, taxRate = 0.0),
            raw[2].copy(name = "Supercalifragilisticoexpialidoso-accesorio-de-nombre-muy-largo-sin-espacios", qty = 2.0, price = 1_234_500, taxRate = 16.0),
        )
        val out = System.getProperty("screenshots")?.let { File(it, "tickets-texto") }?.also { it.mkdirs() }
        val expect = mapOf(
            "recepcion-taller" to words(longName, "Batería mala (realizar cambio), la pantalla parpadea al subir el brillo", "Funda de silicona transparente", longTech, base.businessTagline),
            "recepcion-taller-sin-enlace" to words(base.address, base.repairTerms, "Tapa trasera rayada en la esquina"),
            "venta" to words(longName, longTech, "Pantalla OLED original iPhone XS Max con marco y adhesivo incluido", base.ticketFooter, "Colmado, Ferretería y Repuestos de Celulares"),
            "venta-seguro" to words("Seguro Nacional de Salud Plan Avanzado Internacional"),
            "venta-combinado" to words("REF-2026121600098765"),
            "venta-ecf31" to words("Distribuidora Internacional de Repuestos y Accesorios Móviles del Caribe", base.fiscalName, base.fiscalAddress),
            "turno-lavado" to words("Lavado completo premium con aspirado de alfombras y maletero", "Toyota Land Cruiser Prado TX-L 2019", longName),
            "pedido" to words("Cargador Samsung original 25W tipo C con cable de dos metros", "Llevar a la caja de la izquierda"),
            "corte-caja" to words(longTech, "Faltó cambio de 2,000 y se pagó al mensajero de la farmacia"),
            "tarjeta-regalo" to words("Tarjeta de regalo especial de Navidad para alguien muy querido", "Que disfrutes este regalo con mucho cariño"),
            "sesion-spa" to words("Terapeuta Ana Lucía Martínez de la Cruz", "Sala Zen del segundo piso con vista al jardín", "Paquete de masajes relajantes con piedras calientes y aromaterapia"),
            "abono-credito" to words("Abono de la quincena, pagó por transferencia del Banco Popular", longName),
            "pago-lavador" to words(longTech, "Del lunes 7 al domingo 13 de diciembre de 2026"),
            "carnet-socio" to words(longName, "Plan Oro Ilimitado Familiar con encerado mensual"),
        )
        for (design in Ticket.Design.entries) for (paper in listOf(58, 80)) {
            val s = base.copy(ticketDesign = design.name, paperWidthMm = paper)
            for ((name, t) in all(s, sale, items)) {
                val where = "$name, $paper mm, ${design.title}"
                assertEquals(if (paper == 58) 32 else 48, t.width)
                t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach { l ->
                    val text = t.aligned(l)
                    assertTrue(text.length <= t.cols(l.style), "No cabe ($where): '$text' (${text.length} de ${t.cols(l.style)})")
                }
                val flat = t.preview().replace('\n', ' ').lowercase()
                expect[name]?.forEach { w -> assertTrue(w.lowercase() in flat || w.length > t.width / 2, "Se perdió \"$w\" ($where):\n${t.preview()}") }
                // Los códigos caben en el papel: QR con su margen y barras.
                t.lines.mapNotNull { it.qr }.forEach { q -> assertTrue((t.qrModules(q) + 4) * t.qrModuleDots(q) <= t.paperDots, "QR muy ancho ($where)") }
                t.lines.mapNotNull { it.barcode }.forEach { b ->
                    assertTrue(com.vitrinapos.ui.components.code128Modules(b).size * t.barcodeModuleDots(b) <= t.paperDots, "Código de barras muy ancho ($where)")
                }
                // Lo que se manda a la impresora: con acentos (PC850) sale ñ/á y la ✗ como x; sin acentos, todo en ASCII.
                val cp850 = String(t.escPos(ascii = false, openDrawer = false), charset("IBM850"))
                assertFalse('✗' in cp850, "La ✗ no está en la tabla de la impresora ($where)")
                out?.let { File(it, "$name-$paper-${design.name.lowercase()}.txt").writeText(t.preview()) }
            }
        }
        // La recepción del taller en 80 mm (la de la captura): nada cortado y lo largo sigue con sangría.
        val rep = Ticket.forRepair(base.copy(paperWidthMm = 80), repair()).preview()
        assertTrue("Funciona: Enciende, Sin humedad, Táctil, Carga," in rep, rep)
        assertTrue(rep.lines().any { it.startsWith("  Cámara, Audio") }, rep)
        assertTrue(rep.lines().any { it.trimStart().startsWith("Técnico") } && longTech in rep, rep)
        assertTrue("Llega con daño: Pantalla" in rep && "✗" !in rep, rep)
        val printed = String(Ticket.forRepair(base.copy(paperWidthMm = 80), repair()).escPos(ascii = false, openDrawer = false), charset("IBM850"))
        assertTrue("Llega con daño: Pantalla" in printed && "Señal / Wi-Fi" in printed)
        val plain = String(Ticket.forRepair(base.copy(paperWidthMm = 80), repair()).escPos(ascii = true, openDrawer = false), Charsets.US_ASCII)
        assertTrue("Llega con dano: Pantalla" in plain && "Senal / Wi-Fi" in plain && "Bateria mala" in plain, plain)
        repo.close()
    }

    @Test
    fun partirLineas() {
        // Por palabras, con sangría para lo que sigue; la sangría del principio se respeta; una palabra larga se parte.
        assertEquals(listOf("Funciona: Enciende,", "  Táctil, Carga"), Ticket.wrap("Funciona: Enciende, Táctil, Carga", 20, 2))
        assertEquals(listOf("  IMEI:", "  356789012345678"), Ticket.wrap("  IMEI: 356789012345678", 18))
        assertEquals(listOf("abcdefghij", "klm"), Ticket.wrap("abcdefghijklm", 10))
        assertEquals(listOf(""), Ticket.wrap("", 10))
        val t = Ticket(32)
        t.pair("Técnico", longTech)
        assertEquals(listOf("Técnico", "Bladimir Rodríguez Peña del", "Carmen"), t.lines.map { it.text })
        assertEquals(Ticket.Align.Right, t.lines.last().align)
        val u = Ticket(32)
        u.pair("2 x Lavado completo premium con aspirado", "2,500.00")
        assertEquals(listOf("2 x Lavado completo", "  premium con aspirado  2,500.00"), u.lines.map { it.text })
    }
}
