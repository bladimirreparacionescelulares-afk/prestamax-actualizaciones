package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Promotions.Item
import com.vitrinapos.data.Promotions.Promo
import com.vitrinapos.data.Promotions.Usage
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.deletePromo
import com.vitrinapos.data.promoList
import com.vitrinapos.data.promoUsage
import com.vitrinapos.data.savePromo
import com.vitrinapos.data.setPromoPaused
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_PROMOS
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Promociones (74): el cálculo de cada tipo, que no se suman dos en la misma unidad, la oferta y el descuento del producto,
 * fechas, días y horas, el cupón (una vez por cliente y el máximo), las líneas exactas al centavo, la venta, la devolución
 * y la sincronización.
 */
class PromocionesTest {
    // Miércoles 23 de diciembre de 2026, 10:00 a. m.
    private val wed10 = Time.startOfDay(LocalDate(2026, 12, 23)) + 10 * 3_600_000L
    private val thu10 = wed10 + 86_400_000L

    private fun promo(id: Long, d: PromoDraft, paused: Boolean = false, uses: Int = 0) = Promo(id, d.copy(id = id), paused, uses = uses)
    private fun item(i: Int, pid: Long, qty: Double, price: Long, regular: Long = price, cat: Long? = null, name: String = "Producto $pid", eligible: Boolean = true) =
        Item(i, pid, cat, name, qty, price, regular, eligible)

    private val malta = PromoDraft(name = "Malta Morena: lleva 3, paga 2", kind = Promotions.XY, productIds = listOf(1, 2), buy = 3, pay = 2)

    @Test
    fun llevaTresPagaDos() {
        val p = promo(10, malta)
        // 3 maltas de RD$45: la más barata gratis.
        var r = Promotions.apply(listOf(item(0, 1, 3.0, 4_500, name = "Malta Morena 12 oz")), listOf(p), wed10)
        assertEquals(4_500, r.saved)
        assertEquals(1, r.applied.single().times)
        assertEquals(13_500, r.applied.single().before); assertEquals(9_000, r.applied.single().paid)
        // Mezcla de los productos elegidos: la gratis es la más barata (la de 45, no la lata de 50); lo rebajado se reparte.
        r = Promotions.apply(listOf(item(0, 1, 1.0, 4_500), item(1, 2, 2.0, 5_000)), listOf(p), wed10)
        assertEquals(4_500, r.saved)
        assertEquals(4_500, (r.cuts[0] ?: 0) + (r.cuts[1] ?: 0))
        assertEquals(listOf(1_396L, 3_104L), listOf(r.cuts[0], r.cuts[1]), "repartido según el precio: 45/145 y 100/145 de 45.00")
        // 5 maltas: una promoción y las que sobran a precio normal; aviso de cuántas faltan.
        r = Promotions.apply(listOf(item(0, 1, 5.0, 4_500, name = "Malta Morena 12 oz")), listOf(p), wed10)
        assertEquals(4_500, r.saved)
        assertEquals(listOf("💡 Le falta 1 Malta para otra promo 3x2. Díselo al cliente."), r.hints)
        // 2 maltas: todavía no; le faltan 1.
        r = Promotions.apply(listOf(item(0, 1, 2.0, 4_500, name = "Malta Morena 12 oz")), listOf(p), wed10)
        assertEquals(0, r.saved)
        assertEquals(listOf("💡 Le falta 1 Malta para la promo 3x2. Díselo al cliente."), r.hints)
        // 6: dos veces; con máximo 1 por venta, una sola.
        assertEquals(9_000, Promotions.apply(listOf(item(0, 1, 6.0, 4_500)), listOf(p), wed10).saved)
        assertEquals(4_500, Promotions.apply(listOf(item(0, 1, 6.0, 4_500)), listOf(promo(10, malta.copy(maxPerSale = 1))), wed10).saved)
        // Otro producto no cuenta.
        assertEquals(0, Promotions.apply(listOf(item(0, 9, 3.0, 4_500)), listOf(p), wed10).saved)
    }

    @Test
    fun comboAPrecioFijo() {
        val combo = promo(20, PromoDraft(name = "Combo desayuno: pan + salami + queso", kind = Promotions.COMBO,
            items = listOf(ComboItem(1), ComboItem(2), ComboItem(3)), amount = 35_000))
        val cart = listOf(item(0, 1, 1.0, 2_500), item(1, 2, 1.0, 22_500), item(2, 3, 1.0, 16_500))
        val r = Promotions.apply(cart, listOf(combo), wed10)
        assertEquals(6_500, r.saved, "415.00 → 350.00")
        val a = r.applied.single()
        assertEquals(41_500, a.before); assertEquals(35_000, a.paid)
        assertEquals(6_500, a.cuts.values.sum())
        // Sin uno de los productos no hay combo.
        assertEquals(0, Promotions.apply(cart.take(2), listOf(combo), wed10).saved)
        // Dos de cada uno: dos combos.
        assertEquals(13_000, Promotions.apply(cart.map { it.copy(qty = 2.0) }, listOf(combo), wed10).saved)
        // Si el combo no sale más barato que por separado, no se aplica.
        assertEquals(0, Promotions.apply(cart, listOf(promo(20, combo.d.copy(amount = 50_000))), wed10).saved)
        // Las líneas que se cobran: el total exacto del combo.
        val lines = cart.map { CartLine(it.productId, it.name, "", it.qty, it.price, 0, true, null, true) }
        val sold = Promotions.saleLines(lines, r)
        assertEquals(35_000, sold.sumOf { it.amount })
        assertTrue(sold.all { it.promo?.label == "Combo desayuno" })
        assertEquals(listOf(2_500L, 22_500L, 16_500L), sold.map { it.listPrice })
    }

    @Test
    fun porCientoACategoriaYOfertaDelProducto() {
        val lacteos = promo(30, PromoDraft(name = "Lácteos −10 %", kind = Promotions.CATEGORY, categoryId = 7, pct = 10))
        // Sin oferta: 10 % menos.
        var r = Promotions.apply(listOf(item(0, 1, 2.0, 8_500, cat = 7)), listOf(lacteos), wed10)
        assertEquals(1_700, r.saved)
        // Con una oferta más barata que el 10 %: se queda la oferta (no se suma).
        r = Promotions.apply(listOf(item(0, 1, 1.0, 7_000, regular = 8_500, cat = 7)), listOf(lacteos), wed10)
        assertEquals(0, r.saved)
        // Con un descuento de 5 %: el 10 % es mejor para el cliente; se cuenta desde el precio normal (no 5 % + 10 %).
        r = Promotions.apply(listOf(item(0, 1, 1.0, 8_075, regular = 8_500, cat = 7)), listOf(lacteos), wed10)
        assertEquals(8_075 - 7_650L, r.saved)
        // Por peso: el por ciento por libra.
        r = Promotions.apply(listOf(item(0, 1, 1.5, 10_000, cat = 7)), listOf(lacteos), wed10)
        assertEquals(1_500, r.saved)
        // Otra categoría no.
        assertEquals(0, Promotions.apply(listOf(item(0, 1, 1.0, 8_500, cat = 8)), listOf(lacteos), wed10).saved)
    }

    @Test
    fun laSegundaAPorCiento() {
        val p = promo(40, PromoDraft(name = "Navidad: 2da botella a mitad", kind = Promotions.SECOND, productIds = listOf(5), pct = 50))
        var r = Promotions.apply(listOf(item(0, 5, 2.0, 60_000, name = "Vino tinto")), listOf(p), wed10)
        assertEquals(30_000, r.saved)
        r = Promotions.apply(listOf(item(0, 5, 3.0, 60_000, name = "Vino tinto")), listOf(p), wed10)
        assertEquals(30_000, r.saved)
        assertEquals(listOf("💡 Si lleva otra Vino, la segunda sale con 50 % menos. Díselo al cliente."), r.hints)
        // Con oferta: la segunda se calcula desde el precio normal; solo si deja la unidad más barata.
        r = Promotions.apply(listOf(item(0, 5, 2.0, 50_000, regular = 60_000)), listOf(p), wed10)
        assertEquals(50_000 - 30_000L, r.saved)
    }

    @Test
    fun noSeSumanDosEnLaMismaUnidad() {
        val xy = promo(10, malta)
        val pct = promo(11, PromoDraft(name = "Bebidas −10 %", kind = Promotions.CATEGORY, categoryId = 3, pct = 10))
        // 3 maltas: 3x2 ahorra 45; el 10 % ahorraría 13.50. Gana el 3x2 y las maltas ya no reciben el 10 %.
        var r = Promotions.apply(listOf(item(0, 1, 3.0, 4_500, cat = 3)), listOf(pct, xy), wed10)
        assertEquals(4_500, r.saved)
        assertEquals(listOf(10L), r.applied.map { it.promo.id })
        // 4 maltas: 3 con el 3x2 y la cuarta con el 10 %.
        r = Promotions.apply(listOf(item(0, 1, 4.0, 4_500, cat = 3)), listOf(pct, xy), wed10)
        assertEquals(4_500 + 450L, r.saved)
        assertEquals(listOf(10L, 11L), r.applied.map { it.promo.id })
        // Siempre lo mismo con lo mismo (el orden de las promociones no cambia nada).
        assertEquals(r, Promotions.apply(listOf(item(0, 1, 4.0, 4_500, cat = 3)), listOf(xy, pct), wed10))
        // Lo que no puede recibir promociones (funda, precio a mano…) no entra.
        assertEquals(0, Promotions.apply(listOf(item(0, 1, 3.0, 4_500, eligible = false)), listOf(xy), wed10).saved)
    }

    @Test
    fun fechasDiasYHoras() {
        val miercoles = promo(30, PromoDraft(name = "Lácteos −10 % los miércoles", kind = Promotions.CATEGORY, categoryId = 7, pct = 10, days = 1 shl 2))
        val cart = listOf(item(0, 1, 1.0, 8_500, cat = 7))
        assertEquals(850, Promotions.apply(cart, listOf(miercoles), wed10).saved)
        val jueves = Promotions.apply(cart, listOf(miercoles), thu10)
        assertEquals(0, jueves.saved)
        assertEquals("Lácteos −10 % los miércoles (hoy no)", jueves.notToday[0])
        assertEquals(Promotions.State.NOT_TODAY, Promotions.state(miercoles, thu10))
        assertEquals("miércoles", Promotions.daysText(1 shl 2))
        assertEquals("lunes a viernes", Promotions.daysText(31))
        // Fechas: antes de empezar y después de terminar, no.
        val dic = promo(31, miercoles.d.copy(days = 0, startOn = "2026-12-24", endOn = "2026-12-31"))
        assertEquals(Promotions.State.LATER, Promotions.state(dic, wed10))
        assertEquals(0, Promotions.apply(cart, listOf(dic), wed10).saved)
        assertEquals(850, Promotions.apply(cart, listOf(dic), thu10).saved)
        assertEquals(Promotions.State.ENDED, Promotions.state(dic, wed10 + 10 * 86_400_000L))
        // Pausada: no.
        assertEquals(0, Promotions.apply(cart, listOf(promo(30, miercoles.d, paused = true)), wed10).saved)
        assertEquals(Promotions.State.PAUSED, Promotions.state(promo(30, miercoles.d, paused = true), wed10))
        // Por horario: el pan de la tarde, de 3:00 p. m. a 7:00 p. m.
        val tarde = promo(32, PromoDraft(name = "Pan de la tarde −30 %", kind = Promotions.HOURS, productIds = listOf(1), pct = 30, fromMin = 15 * 60, toMin = 19 * 60))
        assertEquals(0, Promotions.apply(cart, listOf(tarde), wed10).saved)
        assertEquals("Pan de la tarde −30 % (3:00 p. m. a 7:00 p. m.)", Promotions.apply(cart, listOf(tarde), wed10).notToday[0])
        assertEquals(2_550, Promotions.apply(cart, listOf(tarde), wed10 + 6 * 3_600_000L).saved, "a las 4:00 p. m.")
        assertEquals(0, Promotions.apply(cart, listOf(tarde), wed10 + 9 * 3_600_000L).saved, "a las 7:00 p. m. ya no")
        // Que cruza la medianoche (10 p. m. a 2 a. m.).
        val noche = promo(33, tarde.d.copy(fromMin = 22 * 60, toMin = 2 * 60))
        assertEquals(2_550, Promotions.apply(cart, listOf(noche), wed10 + 13 * 3_600_000L).saved, "a las 11 p. m.")
        assertEquals(2_550, Promotions.apply(cart, listOf(noche), wed10 - 9 * 3_600_000L).saved, "a la 1 a. m.")
        assertEquals(0, Promotions.apply(cart, listOf(noche), wed10).saved)
        assertEquals(15 * 60 + 30, Promotions.parseTime("3:30 pm"))
        assertEquals(15 * 60, Promotions.parseTime("15:00"))
        assertEquals(0, Promotions.parseTime("12 am"))
        assertNull(Promotions.parseTime("25:00"))
    }

    @Test
    fun cupon() {
        val cupon = promo(50, PromoDraft(name = "Cupón BIENVENIDO: 10 % primera compra", kind = Promotions.COUPON, code = "bienvenido", pct = 10, oncePerClient = true))
        val xy = promo(10, malta)
        val cart = listOf(item(0, 1, 3.0, 4_500), item(1, 9, 1.0, 20_000))
        // Sin cliente: hay que elegirlo.
        var r = Promotions.apply(cart, listOf(xy, cupon), wed10, null, "BIENVENIDO")
        assertEquals("Elige el cliente: este cupón es de 1 vez por cliente", r.coupon?.problem)
        assertEquals(4_500, r.saved, "el 3x2 sigue")
        // Con cliente: 10 % encima de lo que queda (después del 3x2).
        r = Promotions.apply(cart, listOf(xy, cupon), wed10, 77, "bienvenido ")
        assertNull(r.coupon?.problem)
        assertEquals(900 + 2_000L, r.coupon?.saved)
        assertEquals(4_500 + 2_900L, r.saved)
        assertEquals(4_500, r.promoSaved)
        // El mismo cliente otra vez: no.
        r = Promotions.apply(cart, listOf(xy, cupon), wed10, 77, "BIENVENIDO", Usage(mapOf(50L to 3), mapOf(50L to 1)))
        assertEquals("Este cliente ya usó el cupón BIENVENIDO", r.coupon?.problem)
        // Un código que no existe.
        assertEquals("Ese cupón no existe", Promotions.apply(cart, listOf(cupon), wed10, 77, "OTRO").coupon?.problem)
        // Máximo de usos.
        val pocos = promo(51, PromoDraft(name = "Cupón VERANO", kind = Promotions.COUPON, code = "VERANO", amount = 10_000, maxUses = 2), uses = 2)
        assertEquals("Ese cupón ya se usó las 2 veces", Promotions.apply(cart, listOf(pocos), wed10, null, "verano", Usage(mapOf(51L to 2))).coupon?.problem)
        // RD$ de rebaja: se reparte entre las líneas al centavo.
        r = Promotions.apply(cart, listOf(promo(51, pocos.d)), wed10, null, "verano")
        assertEquals(10_000, r.saved)
        // De una categoría que no está en la venta.
        val cat = promo(52, PromoDraft(name = "Cupón LACTEOS", kind = Promotions.COUPON, code = "LACTEOS", pct = 15, categoryId = 7))
        assertEquals("El cupón es de otra categoría: no aplica a nada de esta venta", Promotions.apply(cart, listOf(cat), wed10, null, "LACTEOS").coupon?.problem)
    }

    @Test
    fun lineasExactasAlCentavo() {
        // 2x1 en una línea de 2 a RD$45.01: el cliente paga 45.01; 22.505 no es un precio, se parte en 22.51 + 22.50.
        val p = promo(10, malta.copy(buy = 2, pay = 1, productIds = listOf(1)))
        val line = CartLine(1, "Malta", "M1", 2.0, 4_501, 3_000, true, null, true)
        val r = Promotions.apply(listOf(Promotions.itemOf(0, line, null).copy(eligible = true)), listOf(p), wed10)
        val sold = Promotions.saleLines(listOf(line), r)
        assertEquals(2, sold.size)
        assertEquals(listOf(2_251L, 2_250L), sold.map { it.price })
        assertEquals(4_501, sold.sumOf { it.amount })
        assertEquals(4_501L, sold.sumOf { it.promo!!.cuts.sumOf { c -> c.cut } }, "lo rebajado se cuenta una sola vez")
        assertEquals(mapOf(10L to 4_501L), Promotions.usesOf(sold))
        assertTrue(sold.all { it.listPrice == 4_501L && it.promo!!.label == "Promo lleva 2 paga 1" })
        // Repartir: al centavo, sin perder nada.
        assertEquals(listOf(34L, 33L, 33L), Promotions.spread(100, listOf(1, 1, 1)))
        assertEquals(100, Promotions.spread(100, listOf(7, 13, 29)).sum())
    }

    @Test
    fun avisoDeCostoAlCrear() {
        val ps = listOf(Promotions.Priced(1, "Malta Morena 12 oz", 4_500, 2_400, 3), Promotions.Priced(2, "Malta Morena lata", 5_000, 2_600, 3))
        val ok = Promotions.preview(malta, ps, "RD$")!!
        assertEquals("La caja la aplica sola: al pasar la 3ra Malta, la más barata sale gratis. Ganancia con la promo: RD$18 por cada 3 (sigue por encima del costo ✓).", ok.text)
        assertFalse(ok.belowCost)
        val bad = Promotions.preview(malta.copy(buy = 2, pay = 1), ps, "RD$")!!
        assertTrue(bad.belowCost, bad.text)
        assertTrue(bad.text.contains("debajo del costo"))
        val pct = Promotions.preview(PromoDraft(name = "x", kind = Promotions.CATEGORY, categoryId = 3, pct = 50), ps, "RD$")!!
        assertTrue(pct.belowCost, pct.text)
        // Lo que se revisa al guardar.
        assertEquals("\"Paga\" tiene que ser menos que \"Lleva\" (3x2, 2x1…)", Promotions.problem(malta.copy(pay = 3)))
        assertEquals("Elige los productos de la promoción", Promotions.problem(malta.copy(productIds = emptyList())))
        assertEquals("Elige cuánto rebaja el cupón: por ciento o RD$", Promotions.problem(PromoDraft(name = "C", kind = Promotions.COUPON, code = "ABC")))
        assertEquals("La promoción termina antes de empezar", Promotions.problem(malta.copy(startOn = "2026-12-31", endOn = "2026-12-01")))
        assertNull(Promotions.problem(malta))
    }

    // ---------------- Con la base de datos ----------------

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "promos"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = false))
    }

    private suspend fun Repository.product(name: String, price: Long, cost: Long, cat: Long? = null, offer: OfferInfo? = null, discount: DiscountInfo? = null) =
        productById(saveProduct(ProductDraft(null, name, "", cat, null, cost, price, 50.0, 1.0, "und", true, true, null, "", offer = offer, discount = discount)))!!

    private fun cartOf(r: Repository, lines: List<CartLine>, now: Long, client: Long? = null, coupon: String = "", usage: Usage = Usage()): Pair<List<CartLine>, Promotions.Result> {
        val products = runBlocking { lines.mapNotNull { it.productId }.distinct().associateWith { r.productById(it)!! } }
        val promos = runBlocking { r.promoList() }
        val res = Promotions.apply(lines.mapIndexed { i, l -> Promotions.itemOf(i, l, l.productId?.let { products[it] }) }, promos, now, client, coupon, usage)
        return Promotions.saleLines(lines, res) to res
    }

    @Test
    fun ventaDevolucionYUsos(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val cat = r.saveCategory(null, "Bebidas", 0)
        val m = r.product("Malta Morena 12 oz", 4_500, 2_400, cat)
        val pan = r.product("Pan sobao", 2_500, 1_000)
        val salami = r.product("Salami Induveca 1 lb", 22_500, 15_000)
        val queso = r.product("Queso de freír 1 lb", 16_500, 11_000)
        val id = r.savePromo(malta.copy(productIds = listOf(m.id)))
        r.savePromo(PromoDraft(name = "Combo desayuno: pan + salami + queso", kind = Promotions.COMBO, items = listOf(ComboItem(pan.id), ComboItem(salami.id), ComboItem(queso.id)), amount = 35_000))
        val cupon = r.savePromo(PromoDraft(name = "Cupón BIENVENIDO", kind = Promotions.COUPON, code = "bienvenido", pct = 10, oncePerClient = true))
        assertEquals(3, r.promoList().size)
        assertFailsWith<RuleException> { r.savePromo(PromoDraft(name = "Otro", kind = Promotions.COUPON, code = "BIENVENIDO", pct = 5)) }
        val now = Time.now()
        val cart = listOf(CartLine.of(m, 3.0), CartLine.of(pan), CartLine.of(salami), CartLine.of(queso))
        val (lines, res) = cartOf(r, cart, now)
        assertEquals(4_500 + 6_500L, res.saved)
        val sale = r.recordSale(lines, null, 0, PaymentMethods.CASH, 50_000, null)
        val s = r.saleById(sale)!!
        assertEquals(9_000 + 35_000L, s.total, "el total con las promociones")
        assertEquals(9_000 + 35_000L, s.gross)
        // El ITBIS (incluido) de lo que de verdad se cobró.
        assertEquals(Math.round(44_000 - 44_000 / 1.18), s.tax)
        val items = r.saleItems(sale)
        assertEquals(3_000, items[0].price); assertEquals(4_500, items[0].listPrice); assertEquals("Promo lleva 3 paga 2", items[0].promo)
        assertTrue(items.drop(1).all { it.promo == "Combo desayuno" })
        assertEquals(35_000, items.drop(1).sumOf { Math.round(it.qty * it.price) })
        // Cuántas veces se usó cada una.
        assertEquals(1, r.promoList().first { it.id == id }.uses)
        // Devolver una malta: se devuelve lo que pagó (30.00, no 45.00).
        val ret = r.returnSale(sale, listOf(ReturnLine(items[0].id, 1.0)), "Vencida", PaymentMethods.CASH)
        assertEquals(3_000, r.db.inventoryQueries.returnsBySale(sale).executeAsList().single { it.id == ret }.total)
        // Cupón: una vez por cliente; la caja lo revisa otra vez al cobrar.
        val client = r.clientById(r.saveClient(null, "Juana Pérez", "", "", "", "", ""))!!
        val (lc, rc) = cartOf(r, listOf(CartLine.of(pan)), now, client.id, "BIENVENIDO", r.promoUsage(client.id))
        assertNull(rc.coupon?.problem)
        r.recordSale(lc, client, 0, PaymentMethods.CASH, 10_000, null)
        assertEquals(1, r.promoUsage(client.id).clientUses[cupon])
        assertEquals("Este cliente ya usó el cupón BIENVENIDO", cartOf(r, listOf(CartLine.of(pan)), now, client.id, "BIENVENIDO", r.promoUsage(client.id)).second.coupon?.problem)
        // Aunque la pantalla no lo viera (otro equipo), al guardar se rechaza.
        assertFailsWith<RuleException> { r.recordSale(lc, client, 0, PaymentMethods.CASH, 10_000, null) }
        // Pausar y borrar.
        r.setPromoPaused(id, true)
        assertTrue(r.promoList().first { it.id == id }.paused)
        assertEquals(0, cartOf(r, listOf(CartLine.of(m, 3.0)), now).second.saved)
        r.deletePromo(id)
        assertNull(r.promoList().firstOrNull { it.id == id })
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Creó una promoción" && it.detail.contains("Malta Morena") })
    }

    @Test
    fun ofertaDelProductoEnLaVenta(): Unit = runBlocking {
        val r = repo()
        val yogurt = r.product("Yogurt Yoplait", 8_500, 5_000, r.saveCategory(null, "Lácteos", 0), discount = DiscountInfo(5))
        r.savePromo(PromoDraft(name = "Lácteos −10 %", kind = Promotions.CATEGORY, categoryId = yogurt.categoryId, pct = 10))
        val (lines, res) = cartOf(r, listOf(CartLine.of(yogurt, 2.0)), Time.now())
        // El 10 % (desde 85.00) es mejor que el 5 %: queda 76.50, sin sumar los dos.
        assertEquals(2 * (8_075 - 7_650L), res.saved)
        assertEquals(7_650, lines.single().price)
        assertEquals(8_500, lines.single().listPrice)
        assertEquals(0, lines.single().listPct, "el ticket dice la promoción, no el descuento")
        // Precio cambiado a mano: no recibe promociones.
        val manual = CartLine.of(yogurt).copy(price = 6_000, listPrice = 0, listPct = 0)
        assertFalse(Promotions.itemOf(0, manual, yogurt).eligible)
    }

    @Test
    fun redColaYSincronizar(): Unit = runBlocking {
        val op = Op.SavePromo(malta)
        assertTrue(OfflineQueue.allowed(op))
        assertTrue(OfflineQueue.allowed(Op.DeletePromo(1)))
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertTrue(NET_LEVEL >= NET_LEVEL_PROMOS)
        assertTrue(Promotions.needsNewPrincipal(op))
        assertFalse(Promotions.needsNewPrincipal(Op.SetProductsDiscount(listOf(1), 10)))
        // Ida y vuelta en JSON.
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))

        val cloud = repo("nube")
        val m = cloud.product("Malta Morena 12 oz", 4_500, 2_400)
        val id = cloud.savePromo(malta.copy(productIds = listOf(m.id), days = 4, endOn = "2099-12-31"))
        val (lines, _) = cartOf(cloud, listOf(CartLine.of(m, 3.0)), wed10)
        val sale = cloud.recordSale(lines, null, 0, PaymentMethods.CASH, 9_000, null)
        val device = Repository(ServerLikePlatform(dir("equipo")))
        device.applyRemoteChanges(cloud.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        val p = device.promoList().single()
        assertEquals(id, p.id); assertEquals(listOf(m.id), p.d.productIds); assertEquals(4, p.d.days); assertEquals("2099-12-31", p.d.endOn)
        assertEquals(1, p.uses)
        assertEquals("Promo lleva 3 paga 2", device.saleItems(sale).single().promo)
        assertNotNull(RowCodec.read(cloud.driver, "promo", id.toString()))
    }
}
