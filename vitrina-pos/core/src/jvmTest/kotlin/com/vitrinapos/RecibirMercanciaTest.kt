package com.vitrinapos

import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OrderLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payables
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReceiveDraft
import com.vitrinapos.data.ReceiveLine
import com.vitrinapos.data.Receiving
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.data.closeReceivedOrder
import com.vitrinapos.data.receiveGoods
import com.vitrinapos.data.saveReceiving
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Recibir mercancía contra el pedido con el escáner (74): el estado de cada fila (completo, falta, no llegó, sobra, no estaba
 * en el pedido, costo subió o bajó), el precio que gana lo mismo, los totales, lo que faltó y su mensaje, y "Terminar" con
 * la compra (existencias, costo, kardex), Por pagar, los precios elegidos y lo que faltó pendiente en el pedido.
 */
class RecibirMercanciaTest {
    private fun line(ordered: Double, arrived: Double, cost: Long = 8_200, checked: Boolean = arrived > 0, pack: Double = 0.0) =
        ReceiveLine(1, ordered, arrived, cost, if (pack > 1) "Caja" else "", pack, checked)

    @Test
    fun estadoDeCadaFila() {
        assertEquals(Receiving.Kind.COMPLETE, Receiving.status(line(48.0, 48.0), 8_200).kind)
        assertEquals("Completo", Receiving.status(line(48.0, 48.0), 8_200).text)
        Receiving.status(line(20.0, 18.0, 54_000), 54_000).let { assertEquals(Receiving.Kind.SHORT, it.kind); assertEquals("Faltan 2", it.text); assertTrue(it.missing) }
        assertEquals("Falta 1", Receiving.status(line(20.0, 19.0), 8_200).text)
        Receiving.status(line(72.0, 84.0, 2_800), 2_800).let { assertEquals("Sobran 12", it.text); assertTrue(it.extra) }
        assertEquals("Sobra 1", Receiving.status(line(1.0, 2.0), 8_200).text)
        Receiving.status(line(0.0, 6.0, 4_500), 4_500).let { assertEquals("No estaba en el pedido", it.text); assertTrue(it.extra) }
        // Sin revisar: "Por revisar" hasta que se termina; revisada en 0: "No llegó".
        assertEquals(Receiving.Kind.PENDING, Receiving.status(line(24.0, 0.0, 3_800), 3_800).kind)
        assertEquals("No llegó", Receiving.status(line(24.0, 0.0, 3_800), 3_800, finishing = true).text)
        assertEquals("No llegó", Receiving.status(line(24.0, 0.0, 3_800, checked = true), 3_800).text)
        // Llegó justo con el costo distinto: el costo manda.
        Receiving.status(line(12.0, 12.0, 61_200), 58_500).let { assertEquals("Costo subió", it.text); assertTrue(it.cost) }
        assertEquals("Costo bajó", Receiving.status(line(12.0, 12.0, 56_000), 58_500).text)
        // Faltan y además cambió el costo: lo que falta manda.
        assertEquals("Faltan 2", Receiving.status(line(12.0, 10.0, 61_200), 58_500).text)
        // En cajas de 12: el costo de la caja contra 12 veces el de la unidad.
        assertEquals(Receiving.Kind.COMPLETE, Receiving.status(line(2.0, 2.0, 12_000, pack = 12.0), 1_000).kind)
        assertEquals(Receiving.Kind.COST_UP, Receiving.status(line(2.0, 2.0, 13_200, pack = 12.0), 1_000).kind)
        assertEquals(12_000, Receiving.oldCost(line(2.0, 2.0, 13_200, pack = 12.0), 1_000))
        assertEquals(1_100, line(2.0, 2.0, 13_200, pack = 12.0).unitCost)
        assertEquals(24.0, line(2.0, 2.0, 13_200, pack = 12.0).units)
    }

    @Test
    fun precioConLaMismaGanancia() {
        // La maqueta: de RD$585 a RD$612 (+4.6 %), se vende a RD$760 (gana 30 %) → RD$795.08, redondeado como Vitrina: RD$800.
        assertEquals(80_000, Receiving.sameMarginPrice(76_000, 58_500, 61_200, 18.0, true))
        assertEquals(30, Receiving.gainPct(76_000, 58_500, 0.0, false))
        assertEquals("+4.6 %", Receiving.changeText(58_500, 61_200))
        assertEquals("-4.3 %", Receiving.changeText(58_500, 56_000))
        // Menos de RD$100: a peso entero, hacia arriba.
        assertEquals(4_200, Receiving.sameMarginPrice(4_000, 2_000, 2_080, 0.0, false))
        // Bajó el costo: baja en la misma proporción, sin pasarse del precio de antes.
        assertEquals(73_000, Receiving.sameMarginPrice(76_000, 58_500, 56_000, 18.0, true))
        // Sin costo o sin precio: no se sabe lo que ganaba.
        assertEquals(76_000, Receiving.sameMarginPrice(76_000, 0, 61_200, 18.0, true))
        assertEquals(0, Receiving.sameMarginPrice(0, 58_500, 61_200, 18.0, true))
        // Sin elegir: si subió, lo que gana lo mismo; si bajó, se deja.
        val up = ReceiveLine(1, 12.0, 12.0, 61_200, checked = true)
        assertEquals(80_000, Receiving.chosenPrice(up, 76_000, 58_500, 18.0, true))
        assertNull(Receiving.chosenPrice(up.copy(priceSet = true, newPrice = null), 76_000, 58_500, 18.0, true), "eligió dejarlo")
        assertEquals(78_000, Receiving.chosenPrice(up.copy(priceSet = true, newPrice = 78_000), 76_000, 58_500, 18.0, true))
        assertNull(Receiving.chosenPrice(up.copy(cost = 56_000), 76_000, 58_500, 18.0, true))
    }

    @Test
    fun escanearYTotales() {
        var lines = Receiving.fromOrder(listOf(OrderLine(1, 48.0, 8_200), OrderLine(2, 2.0, 0, "Caja", 12.0), OrderLine(9, 5.0))) { id -> mapOf(1L to 8_200L, 2L to 1_000L)[id] }
        assertEquals(2, lines.size, "sin los productos que ya no existen")
        assertEquals(12_000, lines[1].cost, "sin costo en el pedido: el del producto por la caja")
        // Cada escaneo suma 1 en su presentación; el código de la caja en una fila por unidad suma la caja entera.
        repeat(3) { lines = Receiving.scan(lines, 1, 8_200).first }
        assertEquals(3.0, lines[0].arrived); assertTrue(lines[0].checked)
        lines = Receiving.scan(lines, 2, 1_000).first
        assertEquals(1.0, lines[1].arrived, "el código del producto en una fila por caja suma una caja")
        lines = Receiving.scan(lines, 1, 98_400, "Caja", 12.0).first
        assertEquals(15.0, lines[0].arrived, "la caja de 12 en una fila por unidad suma 12")
        val (withNew, i) = Receiving.scan(lines, 3, 4_500)
        assertEquals(2, i)
        assertEquals(ReceiveLine(3, 0.0, 1.0, 4_500, checked = true), withNew[2])
        val t = Receiving.totals(withNew)
        assertEquals(3, t.products); assertEquals(15.0 + 12 + 1, t.units); assertEquals(15 * 8_200L + 12_000 + 4_500, t.subtotal)
        assertEquals(3, t.checked); assertEquals(3, t.lines)
        assertEquals(Math.round(15 * 8_200 * 0.18), Receiving.tax(withNew) { if (it == 1L) 18.0 else 0.0 })
        // Lo que entra: en unidades, al costo de cada unidad.
        assertEquals(listOf(Triple(1L, 15.0, 8_200L), Triple(2L, 12.0, 1_000L), Triple(3L, 1.0, 4_500L)),
            Receiving.purchaseLines(withNew).map { Triple(it.productId, it.qty, it.unitCost) })
        // Guardar y volver a abrir: igual.
        val d = ReceiveDraft(withNew, "B0100004521", null, PaymentMethods.CREDIT, "Ana", 5)
        assertEquals(d, Receiving.parse(Receiving.encode(d)))
        assertNull(Receiving.parse(""))
        assertEquals("Recibiendo… 3 de 3 · Ana", Receiving.progressText(d))
    }

    @Test
    fun loQueFaltoYSuMensaje() {
        // La maqueta: Arroz 20 → 18 a RD$540 y Salsa 24 → 0 a RD$38: faltó RD$1,992.
        val lines = listOf(ReceiveLine(1, 48.0, 48.0, 8_200, checked = true), ReceiveLine(2, 20.0, 18.0, 54_000, checked = true),
            ReceiveLine(3, 72.0, 84.0, 2_800, checked = true), ReceiveLine(4, 0.0, 6.0, 4_500, checked = true), ReceiveLine(5, 24.0, 0.0, 3_800))
        val m = Receiving.missing(lines)
        assertEquals(listOf(2L, 5L), m.map { it.line.productId })
        assertEquals(199_200, m.sumOf { it.amount })
        assertEquals("faltan 2", m[0].text)
        assertEquals("no llegó (24)", m[1].text)
        assertEquals(listOf(OrderLine(2, 2.0, 54_000), OrderLine(5, 24.0, 3_800)), Receiving.remaining(lines))
        val names = mapOf(2L to "Arroz Selecto 10 lb", 5L to "Salsa Victorina")
        val text = Receiving.claimText("Súper La Esquina", 31, "B0100004521", m, { names.getValue(it) }, "RD$")
        assertTrue(text.startsWith("Hola, le escribe Súper La Esquina.\nRecibimos el pedido #31 (factura B0100004521) y faltó:"), text)
        assertTrue("• Arroz Selecto 10 lb: faltan 2\n• Salsa Victorina: no llegó (24)\n" in text, text)
        assertTrue("Total que faltó: RD$1,992.00" in text, text)
        // Vence a los 30 días de la factura, al final del día.
        val doc = Time.startOfDay(Time.now())
        assertEquals(Time.addDays(doc, Payables.DEFAULT_DAYS) + 86_399_000L, Receiving.dueAt(doc + 3_600_000))
    }

    private fun draft(name: String, supplier: Long?, cost: Long, price: Long, stock: Double, packs: List<Pack>? = null) =
        ProductDraft(null, name, "", null, supplier, cost, price, stock, 0.0, "und", true, true, null, "", packs = packs)

    @Test
    fun terminarEntraLaCompraPorPagarPreciosYPendiente(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("recibir").toFile()))
        r.saveSettings(r.settings.value.copy(taxRate = 18.0, pricesIncludeTax = true))
        val sp = r.saveSupplier(null, "Distribuidora Del Caribe", "", "809-555-0101", "", "101-55555-1", "", "")
        val leche = r.saveProduct(draft("Leche Rica 1 L", sp, 8_200, 11_000, 10.0))
        val aceite = r.saveProduct(draft("Aceite Crisol 1 gl", sp, 58_500, 76_000, 0.0))
        val salsa = r.saveProduct(draft("Salsa Victorina", sp, 3_800, 5_500, 0.0))
        val galletas = r.saveProduct(draft("Galletas Guarina", null, 4_500, 6_500, 0.0))
        val orderId = r.savePurchaseOrder(null, sp, "", listOf(OrderLine(leche, 48.0, 8_200), OrderLine(aceite, 12.0, 58_500), OrderLine(salsa, 24.0, 3_800)))
        // Escaneando: se guarda para seguir luego (otro equipo lo ve en el pedido).
        var lines = Receiving.fromOrder(SupplierOrders.parse(r.purchaseOrderById(orderId)!!.lines)) { r.db.productQueries.selectById(it).executeAsOneOrNull()?.cost }
        repeat(40) { lines = Receiving.scan(lines, leche, 8_200).first }
        r.saveReceiving(orderId, sp, "Distribuidora Del Caribe", ReceiveDraft(lines, "b0100004521"))
        val saved = assertNotNull(Receiving.parse(r.purchaseOrderById(orderId)!!.receiving))
        assertEquals(40.0, saved.lines.first { it.productId == leche }.arrived)
        assertEquals("B0100004521", saved.ncf)
        assertEquals(10.0, r.productById(leche)!!.stock, "todavía no entra al inventario")
        // Llega el resto: 48 leches, 12 aceites a RD$612 (sube a lo que gana lo mismo), salsa no llegó, 6 galletas sin pedido.
        lines = saved.lines.map { if (it.productId == leche) it.copy(arrived = 48.0) else if (it.productId == aceite) it.copy(arrived = 12.0, cost = 61_200, checked = true) else it }
        lines = Receiving.scan(lines, galletas, 4_500, qty = 6.0).first
        val price = Receiving.chosenPrice(lines.first { it.productId == aceite }, 76_000, 58_500, 18.0, true)
        assertEquals(80_000, price)
        val now = Time.now()
        val id = r.receiveGoods(orderId, sp, "Distribuidora Del Caribe", "B0100004521", now, lines, 0, PaymentMethods.CREDIT, null, listOf(PriceChange(aceite, price!!)))
        val pu = assertNotNull(r.db.inventoryQueries.purchaseById(id).executeAsOneOrNull())
        assertEquals("B0100004521", pu.ncf)
        assertEquals(48 * 8_200L + 12 * 61_200 + 6 * 4_500, pu.total)
        assertEquals(58.0, r.productById(leche)!!.stock)
        assertEquals(12.0, r.productById(aceite)!!.stock)
        assertEquals(61_200, r.productById(aceite)!!.cost, "sin existencias antes: el costo de la compra")
        assertEquals(80_000, r.productById(aceite)!!.price, "el precio que eligió")
        assertEquals(6.0, r.productById(galletas)!!.stock)
        assertEquals(sp, r.productById(galletas)!!.supplierId, "lo que llegó sin proveedor queda con este proveedor")
        assertEquals(0.0, r.productById(salsa)!!.stock)
        // Kardex: la entrada de la compra.
        assertTrue(r.db.stockMoveQueries.selectByProduct(aceite).executeAsList().any { it.qty == 12.0 })
        // Por pagar: a crédito, vence a los 30 días.
        val pay = r.db.payableQueries.byPurchase(id).executeAsList().single()
        assertEquals(pu.total, pay.balance)
        assertEquals(Receiving.dueAt(now), pay.dueAt)
        // Lo que faltó queda en el pedido (sin lo recibido); "Listo" sin dejarlo pendiente lo quita.
        val left = assertNotNull(r.purchaseOrderById(orderId))
        assertEquals(listOf(OrderLine(salsa, 24.0, 3_800)), SupplierOrders.parse(left.lines))
        assertEquals("", left.receiving)
        assertTrue(left.note.startsWith("Faltó al recibir"))
        r.closeReceivedOrder(orderId)
        assertNull(r.purchaseOrderById(orderId))
        // Recibir sin pedido: se guarda como un pedido vacío y al terminar se quita.
        val loose = r.saveReceiving(null, sp, "Distribuidora Del Caribe", ReceiveDraft(listOf(ReceiveLine(leche, 0.0, 2.0, 8_200, checked = true))))
        assertEquals("", r.purchaseOrderById(loose)!!.lines)
        r.receiveGoods(loose, sp, "Distribuidora Del Caribe", "", now, listOf(ReceiveLine(leche, 0.0, 2.0, 8_200, checked = true)), 0, PaymentMethods.CASH, null, emptyList())
        assertNull(r.purchaseOrderById(loose), "llegó todo: el pedido se quita")
        assertEquals(60.0, r.productById(leche)!!.stock)
        // Nada que entre, el mismo NCF otra vez o un pedido que ya no está: no.
        assertFailsWith<RuleException> { r.receiveGoods(null, sp, "", "", now, listOf(ReceiveLine(leche, 1.0, 0.0, 8_200)), 0, PaymentMethods.CREDIT, null, emptyList()) }
        assertFailsWith<RuleException> { r.receiveGoods(null, sp, "", "B0100004521", now, listOf(ReceiveLine(leche, 0.0, 1.0, 8_200)), 0, PaymentMethods.CREDIT, null, emptyList()) }
        assertFailsWith<RuleException> { r.receiveGoods(orderId, sp, "", "", now, listOf(ReceiveLine(leche, 0.0, 1.0, 8_200)), 0, PaymentMethods.CREDIT, null, emptyList()) }
    }

    @Test
    fun migracionAgregaLaColumna() {
        val f = Files.createTempDirectory("migra74").resolve("t.db").toFile()
        val props = java.util.Properties().apply { put("journal_mode", "WAL") }
        com.vitrinapos.data.PooledSqliteDriver.open("jdbc:sqlite:${f.path}", props, com.vitrinapos.db.VitrinaDb.Schema).close()
        fun sql(vararg s: String) = java.sql.DriverManager.getConnection("jdbc:sqlite:${f.path}").use { c -> c.createStatement().use { st -> s.forEach { st.execute(it) } } }
        // Una base de antes: el pedido sin lo recibido.
        sql("INSERT INTO purchaseOrder(supplierName, lines, createdAt, updatedAt) VALUES ('Del Caribe', '', 1, 1)", "ALTER TABLE purchaseOrder DROP COLUMN receiving",
            "ALTER TABLE product DROP COLUMN noReorder", "PRAGMA user_version = 76") // 76.sqm agrega la columna (después vienen otras migraciones)
        val d = com.vitrinapos.data.PooledSqliteDriver.open("jdbc:sqlite:${f.path}", props, com.vitrinapos.db.VitrinaDb.Schema)
        val o = com.vitrinapos.db.VitrinaDb(d).purchaseOrderQueries.all().executeAsList().single()
        d.close()
        assertEquals("", o.receiving, "los pedidos de antes quedan sin empezar a recibir")
    }

    @Test
    fun permisosRedYSincronizacion() {
        val save = Op.SaveReceiving(3, 1, "Del Caribe", ReceiveDraft(listOf(ReceiveLine(1, 2.0, 1.0, 100))))
        val done = Op.ReceiveGoods(3, 1, "Del Caribe", docDate = 5, lines = listOf(ReceiveLine(1, 2.0, 1.0, 100)), prices = listOf(PriceChange(1, 200)))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(save))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(done))
        assertTrue(OfflineQueue.allowed(save) && OfflineQueue.allowed(done), "sin internet, como la compra")
        assertTrue(Receiving.needsNewPrincipal(save) && Receiving.needsNewPrincipal(done))
        assertFalse(Receiving.needsNewPrincipal(Op.SavePurchaseOrder(null, 1, "", emptyList())))
        assertTrue(com.vitrinapos.net.NET_LEVEL >= com.vitrinapos.net.NET_LEVEL_RECEIVING)
        assertTrue("receiving" in RowCodec.tables.getValue("purchaseOrder").cols.map { it.first }, "lo recibido se sincroniza")
        for (op in listOf(save, done)) assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
    }
}
