package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.PromoReport
import com.vitrinapos.data.PromoReport.Period
import com.vitrinapos.data.PromoReport.SaleInfo
import com.vitrinapos.data.PromoReport.Use
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.promoList
import com.vitrinapos.data.promoReport
import com.vitrinapos.data.savePromo
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reportes → Promociones ("Lo que rebajaron las promociones"): lo rebajado con las devoluciones y las anuladas, varias
 * promociones en una venta, los bordes de los periodos en la hora de Santo Domingo, la sucursal, el área y el Excel.
 */
class PromoReporteTest {
    private val rd = TimeZone.of("America/Santo_Domingo")
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = LocalDateTime(y, m, d, h, min).toInstant(rd).toEpochMilliseconds()
    private val promos = mapOf(
        1L to PromoReport.PromoInfo(1, "Malta Morena 2x1", Promotions.XY, "2x1"),
        2L to PromoReport.PromoInfo(2, "Combo desayuno", Promotions.COMBO, "Combo"),
        3L to PromoReport.PromoInfo(3, "Cupón VERANO", Promotions.COUPON, "Cupón"),
    )

    @Test
    fun variasPromocionesEnUnaVentaYDevoluciones() {
        val sales = listOf(
            // Venta 10: el 2x1 y el combo y encima el cupón; nada devuelto.
            SaleInfo(10, total = 50_000, tax = 7_627, cost = 30_000, promoAmount = 45_000),
            // Venta 11: el 2x1; devolvieron la mitad de lo que llevaba promoción.
            SaleInfo(11, total = 20_000, tax = 3_051, cost = 10_000, returned = 5_000, returnedTax = 763, returnedCost = 2_500, promoAmount = 10_000, promoReturned = 5_000),
            // Venta 12: el combo; lo devolvieron todo (ya no cuenta).
            SaleInfo(12, total = 35_000, tax = 5_339, cost = 26_000, returned = 35_000, returnedTax = 5_339, returnedCost = 26_000, promoAmount = 35_000, promoReturned = 35_000),
        )
        val uses = listOf(Use(1, 10, 4_500), Use(2, 10, 6_500), Use(3, 10, 5_000), Use(1, 11, 4_500), Use(2, 12, 6_500))
        val r = PromoReport.build(uses, sales, promos)
        assertEquals(2, r.sales, "la venta devuelta completa no cuenta")
        assertEquals(4_500 + 6_500 + 5_000 + 2_250L, r.saved, "la mitad devuelta resta la mitad de lo rebajado")
        assertEquals(50_000 + 15_000L, r.sold)
        assertEquals((50_000 - 7_627 - 30_000) + (20_000 - 3_051 - 10_000) - (5_000 - 763 - 2_500L), r.profit)
        val malta = r.row(1)!!
        assertEquals(2, malta.times); assertEquals(6_750, malta.saved); assertEquals(65_000, malta.sold)
        assertEquals(listOf(1L, 2L, 3L), r.rows.map { it.promoId }, "de la que más rebajó a la que menos")
        assertEquals(1, r.row(2)!!.times); assertEquals(6_500, r.row(2)!!.saved)
        assertEquals(6_750, r.maxSaved)
        // Lo de cada venta (para la lista y el Excel).
        assertEquals(4_500 + 6_500 + 5_000L, r.saleLines.first { it.saleId == 10L }.saved)
        assertEquals(listOf(1L, 2L, 3L), r.saleLines.first { it.saleId == 10L }.promos)
        // Sin líneas de promoción anotadas (ventas de antes): se resta lo devuelto de toda la venta.
        assertEquals(0.75, PromoReport.kept(SaleInfo(1, total = 20_000, returned = 5_000)))
        assertTrue(PromoReport.build(emptyList(), sales, promos).rows.isEmpty())
    }

    @Test
    fun sucursalYArea() {
        val sales = listOf(SaleInfo(1, branchId = 1, total = 10_000, promoAmount = 10_000), SaleInfo(2, branchId = 2, total = 30_000, promoAmount = 30_000))
        val uses = listOf(Use(1, 1, 1_000), Use(1, 2, 3_000))
        assertEquals(4_000, PromoReport.build(uses, sales, promos).saved)
        val b2 = PromoReport.build(uses, sales, promos, branch = 2)
        assertEquals(3_000, b2.saved); assertEquals(1, b2.sales); assertEquals(30_000, b2.sold)
        // Con un área: solo la parte de cada venta que es de esa área.
        val a = PromoReport.build(uses, sales, promos, share = mapOf(2L to 0.5))
        assertEquals(1_500, a.saved); assertEquals(15_000, a.sold); assertEquals(1, a.sales)
    }

    @Test
    fun periodosEnLaHoraDeSantoDomingo() {
        // Viernes 1 de enero de 2027, 11:30 p. m. en Santo Domingo (ya es 2 de enero en UTC).
        val now = at(2027, 1, 1, 23, 30)
        assertEquals(at(2027, 1, 1, 0) to at(2027, 1, 2, 0), PromoReport.range(Period.TODAY, now, rd))
        assertEquals(at(2026, 12, 26, 0) to at(2027, 1, 2, 0), PromoReport.range(Period.WEEK, now, rd))
        assertEquals(at(2027, 1, 1, 0) to at(2027, 1, 2, 0), PromoReport.range(Period.MONTH, now, rd))
        assertEquals(at(2026, 12, 1, 0) to at(2027, 1, 1, 0), PromoReport.range(Period.LAST_MONTH, now, rd), "mes pasado: diciembre completo")
        // En UTC el mismo momento ya es 2 de enero.
        assertEquals(LocalDateTime(2027, 1, 2, 0, 0).toInstant(TimeZone.UTC).toEpochMilliseconds(), PromoReport.range(Period.TODAY, now, TimeZone.UTC).first)
        // Elegir fechas: los dos días completos (al revés se acomodan).
        val d1 = LocalDate(2026, 12, 20); val d2 = LocalDate(2026, 12, 12)
        assertEquals(at(2026, 12, 12, 0) to at(2026, 12, 21, 0), PromoReport.range(Period.CUSTOM, now, rd, d1, d2))
        assertEquals("12 dic – 20 dic", PromoReport.periodTitle(Period.CUSTOM, d1, d2))
        assertEquals("Mes pasado", PromoReport.periodTitle(Period.LAST_MONTH))
        assertEquals("2x1", PromoReport.chip(Promotions.XY, 2, 1)); assertEquals("% menos", PromoReport.chip(Promotions.CATEGORY))
    }

    @Test
    fun laListaYElExcel() {
        assertEquals("Usada 48 veces · " to "rebajó RD$1,042", PromoReport.monthLine(48, 104_200, "RD$"))
        assertEquals("Usada 1 vez · " to "rebajó RD$45", PromoReport.monthLine(1, 4_500, "RD$"))
        assertNull(PromoReport.monthLine(0, 0, "RD$"))
        val r = PromoReport.build(listOf(Use(1, 10, 4_500), Use(2, 10, 6_500)), listOf(SaleInfo(10, number = 7, total = 50_000, cost = 30_000, promoAmount = 45_000, clientName = "Juana")), promos)
        val sheets = PromoReport.sheets(r, "Este mes", "Súper La Esquina") { "25/12/2026" }
        assertEquals(listOf("Promociones", "Ventas"), sheets.map { it.first })
        val rows = sheets[0].second
        assertEquals("Lo que rebajaron las promociones · Este mes", rows[0][0])
        assertEquals(listOf("Rebajado en total", "", "110.00"), rows[2])
        assertEquals(listOf("Promoción", "Tipo", "Veces", "Rebajado", "Vendido con ella"), rows[7])
        assertEquals(listOf("Combo desayuno", "Combo", "1", "65.00", "500.00"), rows[8])
        assertEquals(listOf("Venta #7", "25/12/2026", "Juana", "110.00", "500.00", "Malta Morena 2x1 + Combo desayuno"), sheets[1].second[1])
        // Se abre como Excel de verdad.
        val back = Sheets.readXlsxSheets(Sheets.writeXlsx(sheets, numeric = PromoReport.NUMERIC))
        assertTrue(back[0].second.any { it.firstOrNull() == "Malta Morena 2x1" })
        assertTrue(back[1].second.any { it.firstOrNull() == "Venta #7" })
    }

    // ---------------- Con la base de datos ----------------

    private fun dir(name: String) = Files.createTempDirectory("vitrina-$name").toFile()
    private suspend fun repo(): Repository = Repository(ServerLikePlatform(dir("promo-reporte"))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = false))
    }
    private suspend fun Repository.product(name: String, price: Long, cost: Long) =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, 50.0, 1.0, "und", true, true, null, "")))!!

    private fun cartOf(r: Repository, lines: List<CartLine>, now: Long, coupon: String = ""): List<CartLine> {
        val products = runBlocking { lines.mapNotNull { it.productId }.distinct().associateWith { r.productById(it)!! } }
        val res = Promotions.apply(lines.mapIndexed { i, l -> Promotions.itemOf(i, l, l.productId?.let { products[it] }) }, runBlocking { r.promoList() }, now, null, coupon)
        return Promotions.saleLines(lines, res)
    }

    @Test
    fun conLaBaseDevolucionesAnuladasSucursalYPeriodo(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val m = r.product("Malta Morena 12 oz", 4_500, 2_400)
        val pan = r.product("Pan sobao", 2_500, 1_000)
        val salami = r.product("Salami Induveca 1 lb", 22_500, 15_000)
        val queso = r.product("Queso de freír 1 lb", 16_500, 11_000)
        val xy = r.savePromo(PromoDraft(name = "Malta Morena: lleva 3, paga 2", kind = Promotions.XY, productIds = listOf(m.id), buy = 3, pay = 2))
        val combo = r.savePromo(PromoDraft(name = "Combo desayuno", kind = Promotions.COMBO, items = listOf(ComboItem(pan.id), ComboItem(salami.id), ComboItem(queso.id)), amount = 35_000))
        val cupon = r.savePromo(PromoDraft(name = "Cupón VERANO", kind = Promotions.COUPON, code = "VERANO", amount = 5_000))
        val now = Time.now()
        // Venta A: 3x2 + combo + cupón (tres promociones en una venta).
        val a = r.recordSale(cartOf(r, listOf(CartLine.of(m, 3.0), CartLine.of(pan), CartLine.of(salami), CartLine.of(queso)), now, "VERANO"), null, 0, PaymentMethods.CASH, 50_000, null)
        // Venta B: solo el 3x2; después devuelven una malta.
        val b = r.recordSale(cartOf(r, listOf(CartLine.of(m, 3.0)), now), null, 0, PaymentMethods.CASH, 10_000, null)
        // Venta C: el 3x2, anulada.
        val c = r.recordSale(cartOf(r, listOf(CartLine.of(m, 3.0)), now), null, 0, PaymentMethods.CASH, 10_000, null)
        r.voidSale(c)
        val (from, to) = PromoReport.range(Period.MONTH, now)
        var rep = r.promoReport(from, to)
        assertEquals(2, rep.sales, "la anulada no cuenta")
        val useA = r.db.promoQueries.usesOfSale(a).executeAsList().associate { it.promoId to it.amount }
        assertEquals(setOf(xy, combo, cupon), useA.keys)
        assertEquals(useA.values.sum() + 4_500, rep.saved)
        assertEquals(2, rep.row(xy)!!.times); assertEquals(1, rep.row(cupon)!!.times)
        val saleA = r.saleById(a)!!; val saleB = r.saleById(b)!!
        assertEquals(saleA.total + saleB.total, rep.sold)
        assertEquals(saleA.total - saleA.tax - saleA.costTotal + saleB.total - saleB.tax - saleB.costTotal, rep.profit)
        assertEquals("3x2", rep.row(xy)!!.chip)
        // Devuelven 1 de las 3 maltas de B: lo rebajado de B baja un tercio y lo vendido, lo devuelto.
        val itemB = r.saleItems(b).first()
        r.returnSale(b, listOf(ReturnLine(itemB.id, 1.0)), "Vencida", PaymentMethods.CASH)
        rep = r.promoReport(from, to)
        assertEquals(useA.values.sum() + 3_000, rep.saved)
        assertEquals(useA.getValue(xy) + 3_000, rep.row(xy)!!.saved)
        assertEquals(saleA.total + saleB.total - 3_000, rep.sold)
        // Sucursal: B pasa a la sucursal 2.
        r.driver.execute(null, "UPDATE sale SET branchId = 2 WHERE id = $b", 0)
        assertEquals(listOf(b), r.promoReport(from, to, branch = 2).saleLines.map { it.saleId })
        assertEquals(listOf(a), r.promoReport(from, to, branch = 1).saleLines.map { it.saleId })
        // Periodo: A pasa al mes pasado (el último minuto del mes); ya no sale en este mes y sí en el pasado.
        r.driver.execute(null, "UPDATE sale SET createdAt = ${from - 60_000} WHERE id = $a", 0)
        assertEquals(listOf(b), r.promoReport(from, to).saleLines.map { it.saleId })
        val (pf, pt) = PromoReport.range(Period.LAST_MONTH, now)
        assertEquals(listOf(a), r.promoReport(pf, pt).saleLines.map { it.saleId })
        assertEquals(useA.values.sum(), r.promoReport(pf, pt).saved)
        r.close()
    }
}
