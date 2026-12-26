package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.SuperReports
import com.vitrinapos.data.SuperReports.CashierSale
import com.vitrinapos.data.SuperReports.Closing
import com.vitrinapos.data.SuperReports.Line
import com.vitrinapos.data.SuperReports.SaleMoney
import com.vitrinapos.data.SuperReports.SalePoint
import com.vitrinapos.data.SuperReports.StockItem
import com.vitrinapos.data.cashierReport
import com.vitrinapos.data.categoryReport
import com.vitrinapos.data.stockForStale
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_NO_REORDER
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reportes de súper (77): ventas por hora (con la zona horaria del negocio), por cajero (lo que faltó o sobró en la caja),
 * por categoría (lo que deja cada una) y los productos que no se mueven, con "No volver a pedir".
 */
class ReportesSuperTest {
    private val rd = TimeZone.of("America/Santo_Domingo")
    private fun at(day: Int, h: Int, m: Int = 0, tz: TimeZone = rd) = LocalDateTime(2026, 12, day, h, m).toInstant(tz).toEpochMilliseconds()
    private val money: (Long) -> String = { Money.format(it, "RD$").substringBefore(".") }

    @Test
    fun porHoraConLaZonaHorariaYElPromedioPorDia() {
        // Dos días con ventas; a las 6 p. m. de Santo Domingo son las 10 p. m. en UTC.
        val points = listOf(
            SalePoint(at(14, 7, 30), 10_000), SalePoint(at(14, 18, 5), 900_000), SalePoint(at(14, 18, 40), 900_000), SalePoint(at(14, 17, 10), 700_000),
            SalePoint(at(15, 18, 15), 1_800_000), SalePoint(at(15, 19, 20), 650_000), SalePoint(at(15, 10, 0), 200_000),
        )
        val h = SuperReports.byHour(points, rd)
        assertEquals(2, h.days)
        assertEquals((7..19).toList(), h.rows.map { it.hour }, "de la primera hora con ventas a la última, sin huecos")
        assertEquals(0, h.rows.first { it.hour == 12 }.clients)
        val peak = assertNotNull(h.peak)
        assertEquals(18, peak.hour)
        assertEquals(1_800_000, peak.avgAmount, "RD$36,000 en dos días = RD$18,000 por día")
        assertEquals(1.5, peak.avgClients)
        assertEquals(7, h.slow!!.hour)
        assertEquals(18, h.busyFrom); assertEquals(19, h.busyTo, "a las 5 y a las 7 se vende menos del 70 % de la pico")
        assertEquals(1, h.registers)
        // En UTC las mismas ventas caen 4 horas después.
        assertEquals(22, SuperReports.byHour(points, TimeZone.UTC).peak!!.hour)
        val (head, rest) = SuperReports.tip(h, money)!!
        assertEquals("Hora pico: 6 a 7 p. m.", head)
        assertEquals(" (RD$18,000 promedio, 2 clientes). Con una caja alcanza; la de más trabajo es de 6 a 7 p. m. La hora más floja es 7 a 8 a. m.", rest)
        assertTrue(SuperReports.byHour(emptyList(), rd).rows.isEmpty())
        assertNull(SuperReports.tip(SuperReports.byHour(emptyList(), rd), money))
    }

    @Test
    fun horaPicoConMuchosClientesPideMasCajas() {
        // 96 clientes en la hora pico (un día) y 70 y 80 en las de al lado: dos cajas de 5 a 8 p. m.
        val points = List(96) { SalePoint(at(16, 18, it % 60), 19_000) } + List(80) { SalePoint(at(16, 17, it % 60), 19_000) } +
            List(70) { SalePoint(at(16, 19, it % 60), 19_000) } + List(10) { SalePoint(at(16, 8, it), 19_000) }
        val h = SuperReports.byHour(points, rd)
        assertEquals(17, h.busyFrom); assertEquals(20, h.busyTo)
        assertEquals(2, h.registers)
        assertEquals(" (RD$18,240 promedio, 96 clientes). Pon 2 cajas abiertas de 5 a 8 p. m. La hora más floja es 8 a 9 a. m.", SuperReports.tip(h, money)!!.second)
    }

    @Test
    fun horasEnPalabras() {
        assertEquals("6 a 7 p. m.", SuperReports.hourRange(18, 19))
        assertEquals("7 a 8 a. m.", SuperReports.hourRange(7, 8))
        assertEquals("11 a. m. a 12 p. m.", SuperReports.hourRange(11, 12))
        assertEquals("12 a 1 p. m.", SuperReports.hourRange(12, 13))
        assertEquals("11 p. m. a 12 a. m.", SuperReports.hourRange(23, 24))
        assertEquals(listOf("12", "7", "12", "1", "9"), listOf(0, 7, 12, 13, 21).map(SuperReports::hourLabel))
    }

    @Test
    fun porCajeroConLoQueFaltoOSobro() {
        val sales = listOf(CashierSale("Ana", 100_000), CashierSale("Ana", 50_000), CashierSale("Luis", 80_000), CashierSale("Luis", 20_000, voided = true),
            CashierSale(" ", 5_000))
        val closings = listOf(Closing("Ana", 500_000, 500_000), Closing("Luis", 300_000, 280_000), Closing("Luis", 200_000, 185_000), Closing("Carmen", 100_000, 102_000))
        val rows = SuperReports.byCashier(sales, listOf("Ana" to 10_000), closings)
        assertEquals(listOf("Ana", "Luis", "Sin usuario", "Carmen"), rows.map { it.name })
        val ana = rows[0]
        assertEquals(150_000, ana.sold); assertEquals(2, ana.sales); assertEquals(75_000, ana.avgTicket); assertEquals(1, ana.returns); assertEquals(10_000, ana.returned)
        assertEquals("Cuadró ✓", SuperReports.diffText(ana, money))
        val luis = rows[1]
        assertEquals(80_000, luis.sold); assertEquals(1, luis.sales); assertEquals(1, luis.voids, "la anulada no cuenta en lo vendido")
        assertEquals(-35_000, luis.diff); assertEquals(2, luis.diffTimes)
        assertEquals("−RD$350 (2 veces)", SuperReports.diffText(luis, money))
        assertEquals("+RD$20", SuperReports.diffText(rows[3], money))
        assertEquals("Sin cierres", SuperReports.diffText(rows[2], money))
        val mixed = SuperReports.byCashier(emptyList(), emptyList(), listOf(Closing("Pedro", 100, 50), Closing("Pedro", 100, 150))).single()
        assertEquals("Faltó y sobró (2 veces)", SuperReports.diffText(mixed, money))
    }

    @Test
    fun porCategoriaRepartiendoLaVenta() {
        // Venta 1: bebida y víveres con un descuento (total 900 de 1000 en líneas) e ITBIS 100. Venta 2: cigarrillos.
        val sales = listOf(SaleMoney(1, 90_000, 80_000), SaleMoney(2, 50_000, 50_000), SaleMoney(3, 30_000, 30_000))
        val lines = listOf(Line(1, 10, 60_000.0, 30_000.0), Line(1, 20, 40_000.0, 30_000.0), Line(2, 30, 50_000.0, 47_000.0), Line(3, null, 30_000.0, 20_000.0))
        val rows = SuperReports.byCategory(sales, lines)
        assertEquals(listOf(10L, 30L, 20L, null), rows.map { it.categoryId })
        val bebidas = rows.first { it.categoryId == 10L }
        assertEquals(54_000, bebidas.sold, "el 60 % de lo cobrado")
        assertEquals(18_000, bebidas.profit, "60 % de 800 sin ITBIS menos el costo de 300")
        assertEquals(33, bebidas.pct)
        val cig = rows.first { it.categoryId == 30L }
        assertEquals(6, cig.pct)
        assertTrue(cig.low); assertFalse(cig.best)
        assertEquals("deja poco", SuperReports.categoryNote(cig))
        assertEquals(setOf(10L, null), rows.filter { it.best }.map { it.categoryId }.toSet(), "las dos que más dejan")
        assertEquals("la que más deja", SuperReports.categoryNote(bebidas))
        // Con un área: las líneas de la otra área reparten la venta pero no salen.
        val area = SuperReports.byCategory(sales, lines.map { if (it.categoryId == 20L) it.copy(counted = false) else it })
        assertNull(area.firstOrNull { it.categoryId == 20L })
        assertEquals(54_000, area.first { it.categoryId == 10L }.sold)
    }

    @Test
    fun productosQueNoSeMueven() {
        val now = at(20, 12)
        val day = SuperReports.DAY
        val items = listOf(
            StockItem(1, "Salsa inglesa", 24.0, 18_000, now - 74 * day, now - 200 * day),
            StockItem(2, "Detergente Ace 4 kg", 9.0, 75_000, null, now - 70 * day),
            StockItem(3, "Arroz", 100.0, 4_000, now - 2 * day, now - 100 * day),
            StockItem(4, "Llegó ayer", 5.0, 10_000, null, now - day),
            StockItem(5, "Agotado", 0.0, 10_000, now - 100 * day, now - 100 * day),
            StockItem(6, "Atún", 36.0, 9_000, now - 35 * day, now - 90 * day),
        )
        val sixty = SuperReports.stale(items, 60, now)
        assertEquals(listOf(2L, 1L), sixty.map { it.item.productId }, "el que más dinero tiene parado arriba")
        assertEquals(675_000, sixty[0].tied)
        assertEquals("nunca (llegó hace 70 días)", SuperReports.lastSaleText(sixty[0]))
        assertEquals("hace 74 días", SuperReports.lastSaleText(sixty[1]))
        assertEquals(listOf(2L, 1L, 6L), SuperReports.stale(items, 30, now).map { it.item.productId })
        assertTrue(SuperReports.stale(items, 90, now).isEmpty(), "la salsa se vendió hace 74 días y el detergente llegó hace 70")
        assertEquals(listOf(1L), SuperReports.stale(items + StockItem(1, "Salsa inglesa", 24.0, 18_000, now - 95 * day, now - 200 * day), 90, now)
            .map { it.item.productId }.distinct())
        assertEquals("2 productos sin venderse en 60 días = ", SuperReports.staleCount(sixty, 60))
        val k = SuperReports.kpis(31_700_000, 1843, sixty)
        assertEquals(17_200, k.avgTicket); assertEquals(1_107_000, k.tied)
    }

    // ---------------- Con la base ----------------

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private suspend fun Repository.product(name: String, price: Long, cost: Long, stock: Double, category: Long? = null) =
        productById(saveProduct(ProductDraft(null, name, "", category, null, cost, price, stock, 2.0, "und", true, true, null, "")))!!

    @Test
    fun noVolverAPedirSacaDelPedidoSugeridoYSeSincroniza(): Unit = runBlocking {
        val r = repo("noPedir")
        // Con mínimo 2 y 1 en existencia: sale en el pedido sugerido.
        val a = r.product("Avena Quaker 2 lb", 22_000, 15_000, 1.0)
        val b = r.product("Vino Gato Negro", 60_000, 45_000, 1.0)
        assertEquals(setOf(a.id, b.id), r.reorderSuggestions(30).map { it.product.id }.toSet())
        assertEquals(1, r.setProductsNoReorder(listOf(a.id, a.id), true))
        assertEquals(1L, r.productById(a.id)!!.noReorder)
        assertEquals(listOf(b.id), r.reorderSuggestions(30).map { it.product.id })
        assertEquals(listOf(b.id), r.supplierOrders(30).flatMap { g -> g.items.map { it.product.id } })
        // Se sincroniza con los demás equipos.
        val device = Repository(ServerLikePlatform(dir("equipo")))
        device.applyRemoteChanges(r.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(1L, device.productById(a.id)!!.noReorder)
        assertEquals("1", RowCodec.read(r.driver, "product", a.id.toString())!!["noReorder"]!!.jsonPrimitive.content)
        // Volver a pedir.
        r.setProductsNoReorder(listOf(a.id), false)
        assertEquals(setOf(a.id, b.id), r.reorderSuggestions(30).map { it.product.id }.toSet())
    }

    @Test
    fun redColaYPermisos() {
        val op = Op.SetProductsNoReorder(listOf(1, 2), true)
        assertTrue(OfflineQueue.allowed(op))
        assertEquals(listOf(Permission.PURCHASES, Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertTrue(SuperReports.needsNewPrincipal(op))
        assertFalse(SuperReports.needsNewPrincipal(Op.SetProductsDiscount(listOf(1), 10)))
        assertTrue(NET_LEVEL >= NET_LEVEL_NO_REORDER)
        val back = Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op))
        assertEquals(op, back)
        assertEquals("No volver a pedir" to "2 productos: Uno, Dos", SuperReports.describe(op) { if (it == 1L) "Uno" else "Dos" })
    }

    @Test
    fun reportesDesdeLaBase(): Unit = runBlocking {
        val r = repo("reportesBase")
        val bebidas = r.saveCategory(null, "Bebidas", 0)
        val coca = r.product("Coca-Cola 2 L", 10_000, 6_000, 50.0, bebidas)
        val salsa = r.product("Salsa inglesa", 20_000, 18_000, 24.0)
        r.openCashSession(0)
        r.recordSale(listOf(CartLine.of(coca).copy(qty = 2.0)), null, 0, PaymentMethods.CASH, 20_000, null)
        r.recordSale(listOf(CartLine.of(salsa)), null, 0, PaymentMethods.CASH, 20_000, null)
        val from = com.vitrinapos.data.Time.startOfDay()
        val to = com.vitrinapos.data.Time.addDays(from, 1)
        val cats = r.categoryReport(from, to, null)
        assertEquals(20_000, cats.first { it.categoryId == bebidas }.sold)
        assertEquals(8_000, cats.first { it.categoryId == bebidas }.profit)
        assertEquals(2_000, cats.first { it.categoryId == null }.profit)
        // Cerrar la caja con RD$5 de menos.
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        r.closeCashSession(session, 40_000 - 500, "")
        val cashiers = r.cashierReport(from, to, null)
        assertEquals(1, cashiers.size)
        assertEquals(2, cashiers[0].sales); assertEquals(40_000, cashiers[0].sold); assertEquals(-500, cashiers[0].diff)
        // La salsa se vendió hoy: no sale en "No se mueven"; si la última venta fue hace 70 días, sí.
        val now = com.vitrinapos.data.Time.now()
        assertTrue(SuperReports.stale(r.stockForStale(null), 60, now).isEmpty())
        r.driver.execute(null, "UPDATE sale SET createdAt = ${now - 70 * SuperReports.DAY}", 0)
        r.driver.execute(null, "UPDATE product SET createdAt = ${now - 100 * SuperReports.DAY}", 0)
        r.driver.execute(null, "UPDATE stockMove SET createdAt = ${now - 100 * SuperReports.DAY}", 0)
        val stale = SuperReports.stale(r.stockForStale(null), 60, now)
        assertEquals(listOf(salsa.id, coca.id), stale.map { it.item.productId })
        assertEquals(23 * 18_000L, stale[0].tied)
        assertEquals("hace 70 días", SuperReports.lastSaleText(stale[0]))
    }
}
