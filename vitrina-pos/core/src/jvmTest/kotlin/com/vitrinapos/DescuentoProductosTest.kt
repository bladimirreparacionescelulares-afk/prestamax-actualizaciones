package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Offers
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Packs
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_DISCOUNT
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Descuento de productos (72): un por ciento aparte de la oferta, que se queda hasta que lo quiten (o hasta un día). El
 * precio de venta con el mismo cálculo de las ofertas, nunca los dos juntos, el redondeo que no promete de más, "Poner
 * descuento" a varios (sin los que quedan debajo del costo y quitando las ofertas), la venta y la sincronización.
 */
class DescuentoProductosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "descuento"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private suspend fun Repository.product(price: Long, cost: Long = price / 2, name: String = "Funda iPhone 13", offer: OfferInfo? = null,
                                           discount: DiscountInfo? = null, packs: List<Pack>? = null): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, 10.0, 1.0, "und", true, true, null, "", offer = offer, discount = discount, packs = packs)))!!

    private suspend fun Repository.edit(p: com.vitrinapos.db.Product, offer: OfferInfo? = null, discount: DiscountInfo? = null, price: Long = p.price) =
        saveProduct(ProductDraft(p.id, p.name, p.code, null, null, p.cost, price, 0.0, 1.0, "und", true, true, null, "", offer = offer, discount = discount))

    private val today get() = Time.local(Time.now()).date

    @Test
    fun precioConDescuentoYRedondeo(): Unit = runBlocking {
        val r = repo()
        val p = r.product(50_000, 30_000, discount = DiscountInfo(10))
        assertEquals(10, p.discountPct)
        assertEquals("", p.discountUntil)
        assertTrue(Offers.active(p))
        assertTrue(Offers.discountActive(p))
        assertFalse(Offers.offerActive(p))
        assertEquals(45_000, Offers.effectivePrice(p))
        assertEquals(50_000, Offers.listPrice(p))
        assertEquals(10, Offers.discountPctNow(p))
        assertEquals("−10 %", Offers.badge(p))
        assertEquals(10, Offers.shownPct(p))
        // Si cambia el precio, el 10 % se calcula solo.
        r.edit(p, price = 60_000)
        assertEquals(54_000, Offers.effectivePrice(r.productById(p.id)!!))
        // Redondeo a centavos hacia arriba de lo rebajado: el cliente recibe por lo menos el por ciento del letrero.
        assertEquals(3_000, Offers.cut(19_999, 15))
        assertEquals(16_999, Offers.discounted(19_999, 15))
        assertEquals(1, Offers.cut(5, 10))
        assertEquals(0, Offers.cut(0, 10))
        for (price in listOf(1L, 99L, 12_345L, 19_999L, 50_000L)) for (pct in 1..90) {
            val sell = Offers.discounted(price, pct)
            assertTrue((price - sell) * 100 >= price * pct, "$price con $pct %: nunca menos de lo prometido")
            assertTrue((price - sell - 1) * 100 < price * pct, "$price con $pct %: a lo sumo un centavo de más")
        }
        // La línea verde de la ficha.
        assertEquals("Se vende a RD$450.00 (antes RD$500.00 tachado) · ganancia RD$150.00. Si cambias el precio, el 10 % se calcula solo.",
            Offers.discountSummary(50_000, DiscountInfo(10), 30_000, "RD$"))
        assertEquals("Se vende a RD$450.00 (antes RD$500.00 tachado). Si cambias el precio, el 10 % se calcula solo.",
            Offers.discountSummary(50_000, DiscountInfo(10), null, "RD$"), "sin ver el costo no dice la ganancia")
        assertNull(Offers.discountSummary(50_000, DiscountInfo(0), 30_000, "RD$"))
        // Debajo del costo: el aviso amarillo.
        assertTrue(Offers.belowCost(Offers.discounted(50_000, 45), 30_000))
        assertFalse(Offers.belowCost(Offers.discounted(50_000, 40), 30_000))
        assertFalse(Offers.belowCost(10_000, 0), "sin costo no se sabe")
        assertEquals("⚠ Ojo: con 45 % se vendería a RD$275.00, debajo del costo (RD$300.00).",
            Offers.belowCostText(Offers.discounted(50_000, 45), 30_000, "RD$", 45))
    }

    @Test
    fun conFechaVenceSoloYSeRevisa(): Unit = runBlocking {
        val r = repo()
        val until = today.plus(2, DateTimeUnit.DAY)
        val p = r.product(20_000, discount = DiscountInfo(25, until.toString()))
        val now = Time.now()
        assertEquals(15_000, Offers.effectivePrice(p, now))
        assertEquals(15_000, Offers.effectivePrice(p, Time.addDays(Time.startOfDay(now), 2) + 3_600_000L), "el último día todavía vale")
        val later = Time.addDays(Time.startOfDay(now), 3) + 60_000L
        assertEquals(20_000, Offers.effectivePrice(p, later), "al otro día vuelve al normal")
        assertEquals(0, Offers.listPrice(p, later))
        assertEquals(0, CartLine.of(p, now = later).listPct)
        assertTrue(Offers.discountSummary(20_000, DiscountInfo(25, until.toString()), null, "RD$")!!.endsWith(
            "Vuelve a RD$200 el ${Offers.dayText(until.plus(1, DateTimeUnit.DAY), year = false)}."))
        // Lo que no se puede guardar.
        assertFailsWith<RuleException> { r.product(20_000, discount = DiscountInfo(95)) }
        assertFailsWith<RuleException> { r.product(20_000, discount = DiscountInfo(-1)) }
        assertFailsWith<RuleException> { r.product(20_000, discount = DiscountInfo(10, "31-12-26x")) }
        assertFalse(Offers.discountActiveFor(20_000, 91, ""))
        assertFalse(Offers.discountActiveFor(0, 10, ""))
    }

    @Test
    fun nuncaLosDos(): Unit = runBlocking {
        val r = repo()
        assertFailsWith<RuleException> { r.product(20_000, offer = OfferInfo(15_000), discount = DiscountInfo(10)) }
        // Con oferta; al poner descuento se borra la oferta.
        val p = r.product(20_000, offer = OfferInfo(15_000, today.toString()))
        r.edit(p, offer = OfferInfo(), discount = DiscountInfo(10))
        var q = r.productById(p.id)!!
        assertEquals(0, q.offerPrice); assertEquals("", q.offerUntil); assertEquals(10, q.discountPct)
        assertEquals(18_000, Offers.effectivePrice(q))
        // Un equipo de antes guarda una oferta (sin saber del descuento): el descuento se borra.
        r.edit(q, offer = OfferInfo(17_000))
        q = r.productById(p.id)!!
        assertEquals(17_000, q.offerPrice); assertEquals(0, q.discountPct)
        // Solo el descuento, sin tocar la oferta (offer = null): también la borra.
        r.edit(q, discount = DiscountInfo(5))
        q = r.productById(p.id)!!
        assertEquals(0, q.offerPrice); assertEquals(5, q.discountPct)
        // Una pantalla que no maneja rebajas (los dos null) no toca nada; quitar la oferta (0) tampoco borra el descuento.
        r.edit(q)
        r.edit(r.productById(p.id)!!, offer = OfferInfo())
        assertEquals(5, r.productById(p.id)!!.discountPct)
        // Quitarlo.
        r.edit(q, discount = DiscountInfo())
        assertEquals(0, r.productById(p.id)!!.discountPct)
        // Si por algo llegaran los dos, manda la oferta.
        r.db.productQueries.setOffer(16_000, "", p.id); r.db.productQueries.setDiscount(10, "", p.id)
        val both = r.productById(p.id)!!
        assertEquals(16_000, Offers.effectivePrice(both))
        assertEquals("Oferta −20 %", Offers.badge(both))
        assertEquals(0, Offers.discountPctNow(both))
        // La actividad.
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertTrue(log.any { it.action == "Puso un descuento" && it.detail.contains("10 %: RD$200.00 → RD$180.00") && it.detail.contains("quitó la oferta") }, log.joinToString { it.action + ": " + it.detail })
        assertTrue(log.any { it.action == "Quitó el descuento" })
    }

    @Test
    fun laVentaGuardaElDescuento(): Unit = runBlocking {
        val r = repo()
        val funda = r.product(50_000, 30_000, discount = DiscountInfo(10))
        val cargador = r.product(90_000, 40_000, "Cargador 20W", offer = OfferInfo(75_000))
        val line = CartLine.of(funda)
        assertEquals(45_000, line.price); assertEquals(50_000, line.listPrice); assertEquals(10, line.listPct); assertEquals(5_000, line.offerSaving)
        assertEquals(0, CartLine.of(cargador).listPct)
        r.openCashSession(0)
        val sale = r.recordSale(listOf(line, CartLine.of(cargador)), null, 0, PaymentMethods.CASH, 120_000, null)
        assertEquals(120_000, r.saleById(sale)!!.total)
        val items = r.saleItems(sale)
        assertEquals(45_000, items[0].price); assertEquals(50_000, items[0].listPrice); assertEquals(10, items[0].listPct)
        assertEquals(75_000, items[1].price); assertEquals(90_000, items[1].listPrice); assertEquals(0, items[1].listPct)
        // Ofertas por cantidad: compiten con el precio del descuento (como con la oferta).
        val menta = r.product(2_000, 500, "Menta", discount = DiscountInfo(25), packs = listOf(Pack("", 3.0, 5_000, deal = true)))
        assertEquals(4_500, Packs.bestPrice(menta, 3.0), "3 sueltas a RD$15 salen mejor que el 3 por RD$50")
    }

    @Test
    fun ponerDescuentoAVarios(): Unit = runBlocking {
        val r = repo()
        val a = r.product(50_000, 30_000, "Funda iPhone 13")
        val b = r.product(45_000, 20_000, "Funda Samsung A54", offer = OfferInfo(40_000))
        val c = r.product(30_000, 28_000, "Protector de pantalla")
        val d = r.product(25_000, 10_000, "Cable USB-C 1 m", discount = DiscountInfo(10))
        val ids = listOf(a.id, b.id, c.id, d.id)
        val plan = Offers.plan(listOf(a, b, c, d), 15)
        assertEquals(listOf(a.id, b.id, d.id), plan.apply.map { it.id })
        assertEquals(listOf(b.id), plan.withOffer.map { it.id })
        assertEquals(listOf(c.id), plan.belowCost.map { it.id }, "300 con 15 % = 255, debajo de 280")
        val res = r.setProductsDiscount(ids, 15)
        assertEquals(3, res.done); assertEquals(1, res.replaced); assertEquals(listOf("Protector de pantalla"), res.skipped)
        assertEquals(15, r.productById(a.id)!!.discountPct)
        val pb = r.productById(b.id)!!
        assertEquals(15, pb.discountPct); assertEquals(0, pb.offerPrice, "se le quitó la oferta")
        assertEquals(0, r.productById(c.id)!!.discountPct, "debajo del costo: no se le pone")
        assertEquals(15, r.productById(d.id)!!.discountPct)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any {
            it.action == "Puso descuento" && it.detail.contains("15 % a 3 productos") && it.detail.contains("Protector de pantalla (debajo del costo)") })
        // Con fecha y luego quitarlo a todos.
        val until = today.plus(6, DateTimeUnit.DAY).toString()
        r.setProductsDiscount(listOf(a.id), 20, until)
        assertEquals(until, r.productById(a.id)!!.discountUntil)
        val off = r.setProductsDiscount(ids, 0)
        assertEquals(3, off.done)
        assertTrue(ids.all { r.productById(it)!!.discountPct == 0L })
        assertFailsWith<RuleException> { r.setProductsDiscount(ids, 95) }
        assertFailsWith<RuleException> { r.setProductsDiscount(ids, 10, "mañana") }
    }

    @Test
    fun redColaYPermisos(): Unit = runBlocking {
        val op = Op.SetProductsDiscount(listOf(1, 2), 10)
        assertTrue(OfflineQueue.allowed(op), "como cambiar el ITBIS: espera en la cola sin internet")
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertTrue(NET_LEVEL >= NET_LEVEL_DISCOUNT)
        assertTrue(Offers.needsNewPrincipal(op))
        val draft = ProductDraft(null, "A", "", null, null, 0, 100, 0.0, 0.0, "und", true, true, null, "")
        assertFalse(Offers.needsNewPrincipal(Op.SaveProduct(draft, "u")))
        assertFalse(Offers.needsNewPrincipal(Op.SaveProduct(draft.copy(discount = DiscountInfo()), "u")))
        assertTrue(Offers.needsNewPrincipal(Op.SaveProduct(draft.copy(discount = DiscountInfo(10)), "u")))
        // Una operación de antes (sin "discount") se lee igual.
        val old = Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), Op.SaveProduct(draft, "u")).replace(",\"discount\":null", ""))
        assertNull((old as Op.SaveProduct).draft.discount)

        // Se sincroniza con los demás equipos.
        val cloud = repo("nube")
        val p = cloud.product(50_000, 30_000, discount = DiscountInfo(10, "2099-12-31"))
        cloud.openCashSession(0)
        val sale = cloud.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 45_000, null)
        val device = Repository(ServerLikePlatform(dir("equipo")))
        device.applyRemoteChanges(cloud.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        val dp = device.productById(p.id)!!
        assertEquals(10, dp.discountPct); assertEquals("2099-12-31", dp.discountUntil)
        assertEquals(45_000, Offers.effectivePrice(dp))
        assertEquals(10, device.saleItems(sale).single().listPct)
        val row = RowCodec.read(cloud.driver, "product", p.id.toString())!!
        assertEquals("10", row["discountPct"]!!.jsonPrimitive.content)
    }
}
