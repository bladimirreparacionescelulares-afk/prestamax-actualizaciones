package com.vitrinapos

import com.vitrinapos.data.Areas
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Wholesale
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Venta al por mayor, segunda parte (86): las cotizaciones por mayor (guardar, abrir otra vez y convertir en venta), las
 * columnas de por mayor al importar y exportar productos (los archivos de antes se importan igual), el pedido a domicilio
 * por mayor que deja una venta por mayor, y "Por detalle" / "Por mayor" de un área en Reportes.
 */
class VentaAlPorMayorMasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private val on = Wholesale.Config(on = true, pct = 10, round = 1)

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, wholesaleOn = true, wholesalePct = 10, modDelivery = true))
    }

    private suspend fun Repository.product(name: String, price: Long, cost: Long, code: String = "", w: WholesaleInfo? = null, area: Long? = null) =
        productById(saveProduct(ProductDraft(null, name, code, null, null, cost, price, 200.0, 0.0, "und", true, true, null, "", wholesale = w, areaId = area)))!!

    private fun Repository.byId() = db.productQueries.selectActive().executeAsList().associateBy { it.id }

    @Test
    fun cotizacionPorMayor(): Unit = runBlocking {
        val r = repo("mayor-cot")
        val arroz = r.product("Arroz Selecto 5 lb", 5_000, 3_800, w = WholesaleInfo(min = 12.0))
        val cafe = r.product("Café", 32_000, 25_000, w = WholesaleInfo(Wholesale.NONE))
        val lines = Wholesale.reprice(listOf(CartLine.of(arroz, 5.0), CartLine.of(cafe, 2.0)), r.byId(), on, wholeSale = true, regroup = false)
        assertEquals(4_500, lines[0].price); assertEquals(0, lines[1].wholesale)
        val id = r.saveQuote(null, null, "Colmado Don Pepe", lines, 0, 15, "", QuoteStatus.DRAFT, wholesale = true, wholesaleBy = "Bladimir")
        val q = r.quoteById(id)!!
        assertEquals(1, q.wholesale); assertEquals("Bladimir", q.wholesaleBy); assertEquals(86_500, q.total)
        val items = r.quoteItems(id)
        assertEquals(1, items[0].wholesale); assertEquals(5_000, items[0].retailPrice); assertEquals(0, items[1].wholesale)
        // Al abrirla otra vez (o convertirla en venta) las líneas siguen por mayor, con su precio de detalle.
        val back = r.quoteToCart(id)
        assertEquals(1, back[0].wholesale); assertEquals(5_000, back[0].retailPrice); assertEquals(4_500, back[0].price)
        assertTrue(Wholesale.wholeSaleOf(back, r.byId(), on))
        // Quitarle "Por mayor" vuelve al detalle.
        assertEquals(5_000, Wholesale.reprice(back, r.byId(), on, wholeSale = false, regroup = false)[0].price)
        // La venta que sale de la cotización queda por mayor.
        val sale = r.recordSale(back, null, 0, PaymentMethods.CASH, 86_500, id, wholesale = true, wholesaleBy = "Cotización COT-0001")
        assertEquals(1, r.saleById(sale)!!.wholesale)
        assertEquals(QuoteStatus.SOLD, r.quoteById(id)!!.status)
        // Una cotización de detalle sigue igual que antes.
        val plain = r.saveQuote(null, null, "María", listOf(CartLine.of(arroz, 2.0)), 0, 15, "", QuoteStatus.DRAFT)
        assertEquals(0, r.quoteById(plain)!!.wholesale); assertEquals(0, r.quoteItems(plain).single().wholesale)
        // "Desde N" también en la cotización (sin el botón).
        val twelve = Wholesale.reprice(listOf(CartLine.of(arroz, 12.0)), r.byId(), on, wholeSale = false, regroup = false)
        assertEquals(4_500, twelve.single().price)
        // Permiso, red y la fila que se sincroniza.
        r.saveUser(null, "Ana", "1357", Roles.SELLER, true)
        val ana = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
        val op = Op.SaveQuote(null, null, "X", lines, 0, 15, "", QuoteStatus.DRAFT, "Ana", wholesale = true)
        assertEquals("No tienes permiso para cotizar al por mayor (Vender al por mayor)", OpRules.deny(op, ana))
        assertNull(OpRules.deny(op.copy(wholesaleBy = "Bladimir"), ana))
        assertTrue(Wholesale.needsNewPrincipal(op))
        assertFalse(Wholesale.needsNewPrincipal(op.copy(wholesale = false, lines = listOf(CartLine.of(arroz)))))
        assertEquals("Bladimir", RowCodec.read(r.driver, "quote", id.toString())!!["wholesaleBy"]!!.jsonPrimitive.content)
    }

    @Test
    fun importarYExportarPorMayor(): Unit = runBlocking {
        val r = repo("mayor-importar")
        val arroz = r.product("Arroz", 5_000, 3_800, "ARR")
        // Las columnas se reconocen por su título.
        val head = listOf("Código", "Nombre", "Precio", "Por mayor", "Precio por mayor", "Por mayor desde")
        assertEquals(listOf(ImportField.CODE, ImportField.NAME, ImportField.PRICE, ImportField.WHOLESALE_MODE, ImportField.WHOLESALE_PRICE, ImportField.WHOLESALE_MIN),
            ProductImport.guess(head))
        val rows = listOf(head,
            listOf("ARR", "Arroz", "50", "fijo", "42", "12"),
            listOf("HAB", "Habichuelas", "65", "general", "", "6"),
            listOf("CAF", "Café", "320", "no", "", ""),
            listOf("LEC", "Leche", "85", "", "80", ""),
            listOf("MAL", "Malta", "40", "talvez", "", ""),
            listOf("AZU", "Azúcar", "40", "fijo", "45", ""),
        )
        val map = ProductImport.guess(head)
        val prev = ProductImport.preview(rows, map, true, r.db.productQueries.selectActive().executeAsList(), ImportPolicy.PRICES, "RD$")
        assertEquals(ImportStatus.UPDATE, prev[0].status); assertTrue("Por mayor: precio fijo 42 desde 12" in prev[0].note, prev[0].note)
        assertEquals(ImportStatus.NEW, prev[1].status)
        assertEquals(ImportStatus.ERROR, prev[4].status); assertTrue("Por mayor no válido" in prev[4].note)
        assertEquals(ImportStatus.ERROR, prev[5].status); assertTrue("menor que el precio normal" in prev[5].note, prev[5].note)
        val items = ProductImport.items(rows, map, true).mapNotNull { (it, e) -> it.takeIf { e == null } }
        val res = r.importProducts("mayor.xlsx", ImportPolicy.PRICES, items.filter { it.code != "AZU" })
        assertEquals(3, res.created); assertEquals(1, res.updated)
        fun p(code: String) = r.db.productQueries.selectByCode(code).executeAsOne()
        assertEquals(WholesaleInfo(Wholesale.FIXED, 4_200, 12.0), WholesaleInfo(p("ARR").wholesaleMode.toInt(), p("ARR").wholesalePrice, p("ARR").wholesaleMin))
        assertEquals(0L, p("HAB").wholesaleMode); assertEquals(6.0, p("HAB").wholesaleMin)
        assertEquals(2L, p("CAF").wholesaleMode)
        assertEquals(1L, p("LEC").wholesaleMode, "con precio por mayor y sin decir cómo, es precio fijo"); assertEquals(8_000, p("LEC").wholesalePrice)
        assertEquals(listOf("no", "", ""), ProductImport.exportWholesale(p("CAF"), prices = true))
        assertEquals(listOf("general", "", "6"), ProductImport.exportWholesale(p("HAB"), prices = true))
        // Deshacer deja el arroz como estaba.
        r.undoImport(res.batch)
        assertEquals(0L, p("ARR").wholesaleMode); assertEquals(0.0, p("ARR").wholesaleMin)
        // Un archivo de antes (sin las columnas de por mayor) se importa igual: no toca lo de por mayor.
        r.saveProduct(ProductDraft(arroz.id, "Arroz", "ARR", null, null, 3_800, 5_000, 0.0, 0.0, "und", true, true, null, "", wholesale = WholesaleInfo(Wholesale.FIXED, 4_300, 10.0)))
        val old = listOf(listOf("Código", "Nombre", "Precio"), listOf("ARR", "Arroz", "55"))
        val oldItems = ProductImport.items(old, ProductImport.guess(old[0]), true).map { it.first!! }
        assertTrue(oldItems.all { it.wholesaleMode == null && it.wholesalePrice == null && it.wholesaleMin == null })
        r.importProducts("viejo.csv", ImportPolicy.PRICES, oldItems)
        assertEquals(5_500, p("ARR").price); assertEquals(1L, p("ARR").wholesaleMode); assertEquals(4_300, p("ARR").wholesalePrice); assertEquals(10.0, p("ARR").wholesaleMin)
        assertEquals(ProductImport.exportHeader, ProductImport.exportHeader(false, false), "apagada, el archivo exportado es el de siempre")
        // Exportar: las tres columnas al final, y se vuelven a importar.
        val header = ProductImport.exportHeader(false, true)
        assertEquals(listOf("Por mayor", "Precio por mayor", "Por mayor desde"), header.takeLast(3))
        assertEquals(listOf("fijo", "43.00", "10"), ProductImport.exportWholesale(p("ARR"), prices = true))
        assertEquals(listOf(ImportField.WHOLESALE_MODE, ImportField.WHOLESALE_PRICE, ImportField.WHOLESALE_MIN), ProductImport.guess(header).takeLast(3))
    }

    @Test
    fun pedidoADomicilioPorMayor(): Unit = runBlocking {
        val r = repo("mayor-domicilio")
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val junior = r.saveUser(null, "Junior", "5678", Roles.COURIER, true)
        val arroz = r.product("Arroz", 5_000, 3_800)
        val pepe = r.saveClient(null, "Colmado Don Pepe", "8095550101", "", "", "Calle 5", "", wholesale = true)
        val lines = Wholesale.reprice(listOf(CartLine.of(arroz, 20.0)), r.byId(), on, wholeSale = true, regroup = false)
        val id = r.saveDelivery(Op.SaveDelivery(null, "u-1", pepe, "", address = "Calle 5", lines = lines, pay = DeliveryPay.CASH, courierId = junior, wholesale = true))
        assertEquals(1, r.deliveryById(id)!!.wholesale)
        r.moveDelivery(id, DeliveryStatus.PREP); r.moveDelivery(id, DeliveryStatus.OUT)
        r.currentUser.value = r.db.appUserQueries.selectById(junior).executeAsOne()
        val saleId = r.chargeDelivery(id, PaymentMethods.CASH, received = 90_000)
        val sale = r.saleById(saleId)!!
        assertEquals(1, sale.wholesale, "la venta del pedido queda como venta por mayor")
        assertEquals(1, r.saleItems(saleId).first { it.productId == arroz.id }.wholesale)
        val (_, mayor) = r.wholesaleSplit(0, Long.MAX_VALUE)
        assertEquals(90_000, mayor.sold)
        // Un pedido de detalle sigue igual.
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val id2 = r.saveDelivery(Op.SaveDelivery(null, "u-2", pepe, "", address = "Calle 5", lines = listOf(CartLine.of(arroz, 2.0)), pay = DeliveryPay.CASH, courierId = junior))
        assertEquals(0, r.deliveryById(id2)!!.wholesale)
        assertTrue(Wholesale.needsNewPrincipal(Op.SaveDelivery(null, "u", null, "", address = "x", lines = lines, wholesale = true)))
    }

    @Test
    fun reportesPorAreaYPorMayor(): Unit = runBlocking {
        val r = repo("mayor-areas")
        val colmado = r.saveArea(null, "Colmado", Areas.palette[0])
        val ferreteria = r.saveArea(null, "Ferretería", Areas.palette[1])
        r.updateSettings { it.copy(areasOn = true, areaDefault = colmado) }
        val arroz = r.product("Arroz", 5_000, 3_800, area = colmado)
        val tubo = r.product("Tubo PVC", 12_000, 8_000, area = ferreteria)
        // Una venta por mayor con las dos áreas y una de detalle de la ferretería.
        val w = Wholesale.reprice(listOf(CartLine.of(arroz, 10.0), CartLine.of(tubo, 2.0)), r.byId(), on, wholeSale = true)
        r.recordSale(w, null, 0, PaymentMethods.CASH, w.sumOf { it.amount }, null, wholesale = true, wholesaleBy = "Ana")
        r.recordSale(listOf(CartLine.of(tubo, 1.0)), null, 0, PaymentMethods.CASH, 12_000, null)
        val (d, m) = r.wholesaleSplit(0, Long.MAX_VALUE)
        assertEquals(12_000, d.sold); assertEquals(45_000 + 21_600, m.sold)
        val (dc, mc) = r.wholesaleSplit(0, Long.MAX_VALUE, area = colmado)
        assertEquals(0, dc.sold); assertEquals(45_000, mc.sold); assertEquals(45_000 - 38_000, mc.profit)
        val (df, mf) = r.wholesaleSplit(0, Long.MAX_VALUE, area = ferreteria)
        assertEquals(12_000, df.sold); assertEquals(21_600, mf.sold)
    }
}
