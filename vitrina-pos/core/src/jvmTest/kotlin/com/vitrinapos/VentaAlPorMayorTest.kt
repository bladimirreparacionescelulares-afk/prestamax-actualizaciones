package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Wholesale
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.data.can
import com.vitrinapos.data.clientPoints
import com.vitrinapos.data.pointsToEarn
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_WHOLESALE
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Venta al por mayor (85): el precio menos el % general con su redondeo y nunca debajo del costo, el precio fijo y "no se
 * vende por mayor", "desde N unidades", lo mejor para el cliente con ofertas, descuentos, ofertas por cantidad y
 * presentaciones, las promociones que no se suman, la venta que lo guarda sin dar puntos, "Poner a varios", la red y la cola.
 */
class VentaAlPorMayorTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private val on = Wholesale.Config(on = true, pct = 10, round = 1)

    private suspend fun repo(name: String = "mayor", pct: Int = 10, round: Int = 1): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, wholesaleOn = true, wholesalePct = pct, wholesaleRound = round))
    }

    private suspend fun Repository.product(name: String, price: Long, cost: Long = price / 2, w: WholesaleInfo? = null, offer: OfferInfo? = null,
                                           discount: DiscountInfo? = null, packs: List<Pack>? = null): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, 500.0, 1.0, "und", true, true, null, "", offer = offer,
            discount = discount, packs = packs, wholesale = w)))!!

    private fun Repository.byId() = db.productQueries.selectActive().executeAsList().associateBy { it.id }

    @Test
    fun redondeoYNuncaDebajoDelCosto() {
        assertEquals(7_700, Wholesale.roundTo(7_650, 1), "76.50 al peso = 77")
        assertEquals(7_600, Wholesale.roundTo(7_649, 1))
        assertEquals(4_500, Wholesale.roundTo(4_300, 5))
        assertEquals(4_000, Wholesale.roundTo(4_200, 5))
        assertEquals(4_000, Wholesale.roundTo(4_499, 10))
        assertEquals(5_000, Wholesale.roundTo(4_500, 10))
        // RD$50 con 10 % = RD$45; RD$85 = RD$77 (76.50 sube); RD$480 = RD$432.
        assertEquals(4_500, Wholesale.generalPrice(5_000, 0, on))
        assertEquals(7_700, Wholesale.generalPrice(8_500, 0, on))
        assertEquals(43_200, Wholesale.generalPrice(48_000, 0, on))
        assertEquals(43_000, Wholesale.generalPrice(48_000, 0, on.copy(round = 5)))
        assertEquals(43_000, Wholesale.generalPrice(48_000, 0, on.copy(round = 10)))
        // Debajo del costo: se vende al costo.
        assertEquals(4_700, Wholesale.generalPrice(5_000, 4_700, on))
        assertTrue(Wholesale.generalBelowCost(5_000, 4_700, on))
        assertFalse(Wholesale.generalBelowCost(5_000, 4_000, on))
        // Sin ganancia para el cliente (costo igual al precio, o el redondeo lo sube): no hay precio por mayor.
        assertNull(Wholesale.generalPrice(5_000, 5_000, on))
        assertNull(Wholesale.generalPrice(300, 0, on.copy(round = 5)), "RD$3 de 5 en 5 sube a RD$5: no conviene")
        // Lo que de 5 en 5 queda en cero se redondea al peso.
        assertEquals(200, Wholesale.generalPrice(250, 0, on.copy(round = 5, pct = 20)))
        assertEquals("Ejemplo: un producto de RD$50 sale a RD$45 por mayor. Nunca queda por debajo del costo.", Wholesale.example(on, "RD$"))
        assertEquals("Al peso", Wholesale.roundLabel(1)); assertEquals("De 5 en 5", Wholesale.roundLabel(5)); assertEquals("De 10 en 10", Wholesale.roundLabel(10))
    }

    @Test
    fun fichaFijoYNoSeVende(): Unit = runBlocking {
        val r = repo()
        val arroz = r.product("Arroz Selecto 5 lb", 5_000, 3_800, WholesaleInfo(Wholesale.GENERAL, 0, 12.0))
        assertEquals(0, arroz.wholesaleMode); assertEquals(12.0, arroz.wholesaleMin)
        assertEquals(4_500, Wholesale.unitPrice(arroz, on))
        val hab = r.product("Habichuelas rojas lata", 6_500, 4_000, WholesaleInfo(Wholesale.FIXED, 5_800))
        assertEquals(1, hab.wholesaleMode); assertEquals(5_800, hab.wholesalePrice)
        assertEquals(5_800, Wholesale.unitPrice(hab, on))
        assertEquals(Wholesale.FIXED_LINE, Wholesale.lineKind(hab))
        val cafe = r.product("Café Santo Domingo 1 lb", 32_000, 25_000, WholesaleInfo(Wholesale.NONE))
        assertNull(Wholesale.unitPrice(cafe, on))
        // Apagada en Configuración: nada.
        assertNull(Wholesale.unitPrice(arroz, on.copy(on = false)))
        // Lo que se revisa al guardar.
        assertFailsWith<RuleException> { r.product("Malo", 5_000, 3_000, WholesaleInfo(Wholesale.FIXED, 0)) }
        assertFailsWith<RuleException> { r.product("Malo 2", 5_000, 3_000, WholesaleInfo(Wholesale.FIXED, 6_000)) }
        assertEquals("El precio por mayor debe ser menor que el precio normal", Wholesale.problem(5_000, WholesaleInfo(Wholesale.FIXED, 5_000)))
        // La línea de la ficha.
        val (a, b) = Wholesale.summary(5_000, 3_800, WholesaleInfo(Wholesale.GENERAL, 0, 12.0), on, "RD$")
        assertEquals("Por mayor: RD$45 (10 % menos · ganas RD$7)", a)
        assertEquals("Desde 12 unidades, o a clientes por mayor", b)
        assertEquals("Por mayor: RD$45 (10 % menos)", Wholesale.summary(5_000, null, WholesaleInfo(), on, "RD$").first, "sin ver el costo no dice la ganancia")
        assertEquals("Siempre a RD$320", Wholesale.summary(32_000, 25_000, WholesaleInfo(Wholesale.NONE), on, "RD$").second)
        // Cuántos de cada uno y los que quedarían debajo del costo.
        val justo = r.product("Leche Rica 1 L", 8_500, 8_000)
        val list = r.db.productQueries.selectActive().executeAsList()
        assertEquals(Wholesale.Counts(2, 1, 1), Wholesale.counts(list))
        assertEquals(listOf(justo.id), Wholesale.belowCost(list, on).map { it.id }, "8,500 con 10 % = 7,650 → 77, debajo de 80")
        assertEquals("1 producto quedaría debajo del costo con 10 %: se vende a su costo.", Wholesale.belowCostText(1, on))
        assertEquals("3 productos quedarían debajo del costo con 10 %: se venden a su costo.", Wholesale.belowCostText(3, on))
        // La actividad lo dice.
        r.saveProduct(ProductDraft(hab.id, hab.name, hab.code, null, null, hab.cost, hab.price, 0.0, 1.0, "und", true, true, null, "", wholesale = WholesaleInfo(Wholesale.NONE)))
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Cambió el precio por mayor" && it.detail.contains("no se vende por mayor") })
    }

    @Test
    fun todaLaVentaPorMayorYVolver(): Unit = runBlocking {
        val r = repo()
        val arroz = r.product("Arroz Selecto 5 lb", 5_000, 3_800)
        val hab = r.product("Habichuelas rojas lata", 6_500, 4_000, WholesaleInfo(Wholesale.FIXED, 5_800))
        val cafe = r.product("Café Santo Domingo 1 lb", 32_000, 25_000, WholesaleInfo(Wholesale.NONE))
        val jugo = r.product("Jugo de naranja", 10_000, 5_000, offer = OfferInfo(8_000))
        val queso = r.product("Queso", 20_000, 10_000, discount = DiscountInfo(5))
        val cart = listOf(CartLine.of(arroz, 24.0), CartLine.of(hab, 10.0), CartLine.of(cafe, 5.0), CartLine.of(jugo), CartLine.of(queso))
        val w = Wholesale.reprice(cart, r.byId(), on, wholeSale = true, sym = "RD$")
        assertEquals(4_500, w[0].price); assertEquals(Wholesale.GENERAL_LINE, w[0].wholesale); assertEquals(5_000, w[0].retailPrice)
        assertEquals(5_800, w[1].price); assertEquals(Wholesale.FIXED_LINE, w[1].wholesale)
        assertEquals(32_000, w[2].price); assertEquals(0, w[2].wholesale, "no se vende por mayor")
        assertTrue(Wholesale.notSold(w[2], cafe, true, on))
        // Lo más bajo para el cliente: la oferta de RD$80 gana a RD$90 por mayor; con 5 % de descuento (RD$190), gana por mayor (RD$180).
        assertEquals(8_000, w[3].price); assertEquals(0, w[3].wholesale); assertEquals(10_000, w[3].listPrice)
        assertEquals(18_000, w[4].price); assertEquals(Wholesale.GENERAL_LINE, w[4].wholesale); assertEquals(19_000, w[4].retailPrice); assertEquals(0, w[4].listPrice)
        // Ahorra: 24 × 5 + 10 × 7 + 10 = 200.
        assertEquals(12_000 + 7_000 + 1_000, Wholesale.saving(w))
        // Volver a llamarlo da lo mismo (el carrito lo llama después de cada cambio).
        assertSame(w, Wholesale.reprice(w, r.byId(), on, wholeSale = true, sym = "RD$"))
        // Apagar "Por mayor": vuelven los precios de siempre, con su descuento.
        val back = Wholesale.reprice(w, r.byId(), on, wholeSale = false, sym = "RD$")
        assertEquals(cart, back)
        // Con la venta al por mayor apagada en Configuración tampoco queda nada.
        assertEquals(cart, Wholesale.reprice(w, r.byId(), on.copy(on = false), wholeSale = true, sym = "RD$"))
        assertSame(cart, Wholesale.reprice(cart, r.byId(), on.copy(on = false), wholeSale = true), "apagada no toca el carrito")
        // Un precio cambiado a mano no se toca.
        val manual = CartLine.of(arroz).copy(price = 4_000)
        assertEquals(manual, Wholesale.reprice(listOf(manual), r.byId(), on, wholeSale = true).single())
    }

    @Test
    fun desdeNUnidades(): Unit = runBlocking {
        val r = repo()
        val arroz = r.product("Arroz Selecto 5 lb", 5_000, 3_800, WholesaleInfo(min = 12.0))
        val otro = r.product("Azúcar", 4_000, 2_000)
        val eleven = Wholesale.reprice(listOf(CartLine.of(arroz, 11.0), CartLine.of(otro, 30.0)), r.byId(), on, wholeSale = false)
        assertTrue(eleven.all { it.wholesale == 0 }, "11 no llegan; el azúcar no tiene \"desde\"")
        val twelve = Wholesale.reprice(listOf(CartLine.of(arroz, 12.0), CartLine.of(otro, 30.0)), r.byId(), on, wholeSale = false)
        assertEquals(4_500, twelve[0].price); assertEquals(0, twelve[1].wholesale, "solo la línea que llegó baja")
        assertFalse(Wholesale.wholeSaleOf(twelve, r.byId(), on), "bajó por la cantidad, no por toda la venta")
        assertTrue(Wholesale.wholeSaleOf(Wholesale.reprice(listOf(CartLine.of(otro, 2.0)), r.byId(), on, wholeSale = true), r.byId(), on))
        // Al bajar de 12 vuelve al detalle.
        val down = Wholesale.reprice(listOf(twelve[0].copy(qty = 11.0)), r.byId(), on, wholeSale = false)
        assertEquals(5_000, down.single().price); assertEquals(0, down.single().wholesale)
        // "No se vende por mayor" no baja ni con la cantidad.
        val no = r.product("Café", 32_000, 25_000, WholesaleInfo(Wholesale.NONE, 0, 2.0))
        assertEquals(0, Wholesale.reprice(listOf(CartLine.of(no, 5.0)), r.byId(), on, wholeSale = false).single().wholesale)
    }

    @Test
    fun presentacionesYOfertasPorCantidad(): Unit = runBlocking {
        val r = repo()
        // Saco de 25 a RD$1,150: por mayor baja 10 % = RD$1,035 (nunca debajo de 25 × costo).
        val arroz = r.product("Arroz Selecto 5 lb", 5_000, 3_800, packs = listOf(Pack("Saco", 25.0, 115_000)))
        val saco = Pack("Saco", 25.0, 115_000)
        assertEquals(103_500, Wholesale.packPrice(arroz, saco, on))
        val caro = r.product("Aceite", 10_000, 9_400, packs = listOf(Pack("Caja", 6.0, 58_000)))
        assertEquals(56_400, Wholesale.packPrice(caro, Pack("Caja", 6.0, 58_000), on), "52,200 queda debajo de 6 × 9,400")
        // El saco elegido en Vender baja; al quitar "Por mayor" vuelve.
        val chosen = CartLine.ofPack(arroz, saco, 2.0, "RD$")
        val w = Wholesale.reprice(listOf(chosen), r.byId(), on, wholeSale = true, sym = "RD$").single()
        assertEquals(103_500, w.price); assertEquals(115_000, w.retailPrice); assertEquals(Wholesale.GENERAL_LINE, w.wholesale)
        assertEquals(chosen, Wholesale.reprice(listOf(w), r.byId(), on, wholeSale = false, sym = "RD$").single())
        // Precio fijo por mayor: la unidad va fija y la presentación con el %.
        val fijo = r.product("Habichuelas", 6_500, 4_000, WholesaleInfo(Wholesale.FIXED, 5_800), packs = listOf(Pack("Caja", 24.0, 150_000)))
        val fw = Wholesale.reprice(listOf(CartLine.ofPack(fijo, Pack("Caja", 24.0, 150_000), 1.0, "RD$")), r.byId(), on, wholeSale = true, sym = "RD$").single()
        assertEquals(135_000, fw.price)
        // "No se vende por mayor": las presentaciones tampoco.
        val no = r.product("Café", 32_000, 25_000, WholesaleInfo(Wholesale.NONE), packs = listOf(Pack("Fardo", 10.0, 300_000)))
        assertNull(Wholesale.packPrice(no, Pack("Fardo", 10.0, 300_000), on))
        // Sueltas con "3 por RD$100" (RD$40 la unidad): por mayor a RD$36, 3 sueltas = RD$108, la oferta sigue ganando.
        val menta = r.product("Menta", 4_000, 1_000, packs = listOf(Pack("", 3.0, 10_000, deal = true)))
        val three = Wholesale.reprice(listOf(CartLine.ofPack(menta, Pack("", 3.0, 10_000, deal = true), 1.0, "RD$", auto = true)), r.byId(), on, wholeSale = true, sym = "RD$")
        assertEquals(10_000, three.sumOf { it.amount }, "el cliente paga lo menos")
        // Con 30 % por mayor (RD$28): 3 sueltas = RD$84, mejor que el 3 por 100.
        val c30 = on.copy(pct = 30)
        val best = Wholesale.reprice(three, r.byId(), c30, wholeSale = true, sym = "RD$")
        assertEquals(8_400, best.sumOf { it.amount })
        assertTrue(best.all { it.wholesale > 0 && !it.deal })
        // Y al quitar "Por mayor" vuelve la oferta por cantidad.
        assertEquals(10_000, Wholesale.reprice(best, r.byId(), c30, wholeSale = false, sym = "RD$").sumOf { it.amount })
        // 25 sueltas de arroz por mayor: el saco por mayor (1,035) gana a 25 × 45 (1,125).
        val loose = Wholesale.reprice(listOf(CartLine.ofPack(arroz, saco, 1.0, "RD$", auto = true)), r.byId(), on, wholeSale = true, sym = "RD$")
        assertEquals(103_500, loose.sumOf { it.amount })
        assertEquals(1, Wholesale.packFrom(arroz.copy(wholesaleMin = 12.0), saco))
        assertEquals(2, Wholesale.packFrom(arroz.copy(wholesaleMin = 30.0), saco))
    }

    @Test
    fun promocionesNoSeSuman(): Unit = runBlocking {
        val r = repo()
        val arroz = r.product("Arroz", 5_000, 3_800)
        val line = Wholesale.reprice(listOf(CartLine.of(arroz, 3.0)), r.byId(), on, wholeSale = true).single()
        val item = Promotions.itemOf(0, line, arroz)
        assertFalse(item.eligible, "una línea por mayor no recibe promociones")
        assertFalse(item.couponOk, "ni cupones")
        assertTrue(Promotions.itemOf(0, CartLine.of(arroz, 3.0), arroz).eligible)
    }

    @Test
    fun laVentaLoGuardaYNoDaPuntos(): Unit = runBlocking {
        val r = repo()
        r.saveSettings(r.currentSettings().copy(loyalty = Loyalty.encode(Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100))))
        val arroz = r.product("Arroz", 5_000, 3_800)
        val leche = r.product("Leche", 8_500, 5_000, WholesaleInfo(min = 6.0))
        val pepe = r.clientById(r.saveClient(null, "Colmado Don Pepe", "", "", "131456789", "", "", wholesale = true))!!
        assertEquals(1, pepe.wholesale)
        val maria = r.clientById(r.saveClient(null, "María", "", "", "", "", ""))!!
        assertEquals(0, maria.wholesale)
        // Venta por mayor (cliente por mayor): ni una línea gana puntos.
        val lines = Wholesale.reprice(listOf(CartLine.of(arroz, 20.0)), r.byId(), on, wholeSale = true)
        assertEquals(0, r.pointsToEarn(lines, 90_000, wholesale = true))
        val sale = r.recordSale(lines, pepe, 0, PaymentMethods.CASH, 90_000, null, wholesale = true, wholesaleBy = Wholesale.BY_CLIENT)
        val s = r.saleById(sale)!!
        assertEquals(1, s.wholesale); assertEquals(90_000, s.total)
        val item = r.saleItems(sale).single()
        assertEquals(1, item.wholesale); assertEquals(5_000, item.retailPrice); assertEquals(4_500, item.price)
        assertEquals(0, r.clientPoints(pepe.id).balance)
        // Venta de detalle con una línea que bajó por la cantidad: esa línea no da puntos; la otra sí.
        val mixed = Wholesale.reprice(listOf(CartLine.of(leche, 6.0), CartLine.of(arroz, 2.0)), r.byId(), on, wholeSale = false)
        assertEquals(1, mixed[0].wholesale); assertEquals(0, mixed[1].wholesale)
        assertEquals(1, r.pointsToEarn(mixed, mixed.sumOf { it.amount }), "solo los RD$100 del arroz dan puntos")
        val sale2 = r.recordSale(mixed, maria, 0, PaymentMethods.CASH, 100_000, null)
        assertEquals(0, r.saleById(sale2)!!.wholesale)
        assertEquals(listOf(1L, 0L), r.saleItems(sale2).map { it.wholesale })
        assertEquals(1, r.clientPoints(maria.id).balance)
        // Una venta normal queda igual que antes.
        val plain = r.recordSale(listOf(CartLine.of(arroz)), null, 0, PaymentMethods.CASH, 5_000, null)
        assertEquals(0, r.saleById(plain)!!.wholesale); assertEquals(0, r.saleItems(plain).single().retailPrice)
    }

    @Test
    fun ponerPrecioPorMayorAVarios(): Unit = runBlocking {
        val r = repo()
        val a = r.product("Arroz", 5_000, 3_800)
        val b = r.product("Habichuelas", 6_500, 4_000)
        val c = r.product("Leche", 8_500, 8_000)
        val ids = listOf(a.id, b.id, c.id)
        val plan = Wholesale.plan(listOf(a, b, c), Wholesale.FIXED, 4_200, on)
        assertEquals(listOf(a.id, b.id), plan.apply.map { it.id }); assertEquals(listOf(c.id), plan.belowCost.map { it.id })
        val res = r.setProductsWholesale(ids, Wholesale.FIXED, 4_200, 12.0)
        assertEquals(2, res.done); assertEquals(listOf("Leche"), res.skipped)
        assertEquals(4_200, r.productById(a.id)!!.wholesalePrice); assertEquals(12.0, r.productById(a.id)!!.wholesaleMin)
        assertEquals(0, r.productById(c.id)!!.wholesaleMode, "debajo del costo: no se toca")
        // El % general: todos (los de debajo del costo se venden a su costo y se avisa); "desde" no se toca si no se dice.
        assertEquals(listOf(c.id), Wholesale.plan(listOf(a, b, c), Wholesale.GENERAL, 0, on).belowCost.map { it.id })
        assertEquals(3, r.setProductsWholesale(ids, Wholesale.GENERAL).done)
        assertEquals(0, r.productById(a.id)!!.wholesaleMode); assertEquals(12.0, r.productById(a.id)!!.wholesaleMin)
        assertEquals(3, r.setProductsWholesale(ids, Wholesale.NONE, min = 0.0).done)
        assertTrue(ids.all { r.productById(it)!!.wholesaleMode == 2L && r.productById(it)!!.wholesaleMin == 0.0 })
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Puso precio por mayor" && it.detail.contains("precio fijo RD$42.00") })
        assertFailsWith<RuleException> { r.setProductsWholesale(ids, Wholesale.FIXED, 0) }
    }

    @Test
    fun configuracionYPermiso(): Unit = runBlocking {
        val r = repo(pct = 15, round = 5)
        val s = r.currentSettings()
        assertTrue(s.wholesaleOn); assertEquals(15, s.wholesalePct); assertEquals(5, s.wholesaleRound)
        assertEquals(Wholesale.Config(true, 15, 5), Wholesale.of(s))
        // Lo que no se entiende queda como viene; apagada por defecto.
        assertEquals(Wholesale.Config(false, 10, 1), Wholesale.of(AppSettings.fromMap(mapOf("wholesalePct" to "0", "wholesaleRound" to "7"))))
        assertFalse(AppSettings().wholesaleOn)
        // El permiso: el dueño y los administradores lo traen; el vendedor y el cajero no.
        assertTrue(can(Roles.ADMIN, Permission.WHOLESALE)); assertTrue(can(null, Permission.WHOLESALE))
        assertFalse(can(Roles.SELLER, Permission.WHOLESALE)); assertFalse(can(Roles.CASHIER, Permission.WHOLESALE))
        r.saveUser(null, "Ana", "1357", Roles.SELLER, true)
        r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        val ana = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
        val sale = Op.RecordSale(emptyList(), null, "", 0, PaymentMethods.CASH, 0, null, "", null, "", 0, wholesale = true)
        assertEquals("No tienes permiso para vender al por mayor (Vender al por mayor)", OpRules.deny(sale, ana))
        assertNull(OpRules.deny(sale.copy(wholesaleBy = "Bladimir"), ana), "con el PIN del encargado")
        assertNull(OpRules.deny(sale.copy(wholesaleBy = Wholesale.BY_CLIENT), ana), "el cliente por mayor no pide permiso")
        assertNull(OpRules.deny(sale.copy(wholesale = false), ana))
        // El PIN de quien tiene el permiso.
        assertEquals("Bladimir", r.authorizeFor("2468", Permission.WHOLESALE).second)
        assertTrue(r.authorizeFor("1357", Permission.WHOLESALE).first is Repository.PinResult.Wrong, "la vendedora no tiene el permiso")
    }

    /** La red hacia la nube (se corta con [down]), como en ColaSinInternetTest. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    @Test
    fun redColaYSinInternet(): Unit = runBlocking {
        val op = Op.SetProductsWholesale(listOf(1, 2), Wholesale.GENERAL)
        assertTrue(OfflineQueue.allowed(op))
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(op))
        assertEquals(35, NET_LEVEL_WHOLESALE); assertTrue(NET_LEVEL >= NET_LEVEL_WHOLESALE)
        assertTrue(Wholesale.needsNewPrincipal(op))
        val draft = ProductDraft(null, "A", "", null, null, 0, 100, 0.0, 0.0, "und", true, true, null, "")
        assertFalse(Wholesale.needsNewPrincipal(Op.SaveProduct(draft, "u")))
        assertFalse(Wholesale.needsNewPrincipal(Op.SaveProduct(draft.copy(wholesale = WholesaleInfo()), "u")))
        assertTrue(Wholesale.needsNewPrincipal(Op.SaveProduct(draft.copy(wholesale = WholesaleInfo(min = 6.0)), "u")))
        assertTrue(Wholesale.needsNewPrincipal(Op.SaveClient(null, "A", "", "", "", "", "", wholesale = true)))
        assertFalse(Wholesale.needsNewPrincipal(Op.SaveClient(null, "A", "", "", "", "", "")))
        // Una operación de antes (sin "wholesale") se lee igual.
        val old = Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), Op.SaveProduct(draft, "u")).replace(",\"wholesale\":null", ""))
        assertNull((old as Op.SaveProduct).draft.wholesale)

        // La nube y un equipo conectado a ella: sin internet, la venta por mayor queda en la cola con todo y se envía después.
        val cloud = repo("nube")
        val d = dir("equipo")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        val p = cloud.product("Arroz", 5_000, 3_800, WholesaleInfo(min = 12.0))
        val pepe = cloud.saveClient(null, "Colmado Don Pepe", "", "", "", "", "", wholesale = true)
        device.applyRemoteChanges(cloud.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        val dp = device.productById(p.id)!!
        assertEquals(12.0, dp.wholesaleMin)
        assertEquals(1, device.clientById(pepe)!!.wholesale)
        assertTrue(device.currentSettings().wholesaleOn)
        red.down = true
        val lines = Wholesale.reprice(listOf(CartLine.of(dp, 12.0)), mapOf(dp.id to dp), Wholesale.of(device.currentSettings()), wholeSale = true)
        val pending = device.recordSale(lines, device.clientById(pepe), 0, PaymentMethods.CASH, 54_000, null, wholesale = true, wholesaleBy = Wholesale.BY_CLIENT)
        assertEquals(1, device.saleById(pending)!!.wholesale, "la venta pendiente ya lo dice (ticket sin internet)")
        assertEquals(5_000, device.saleItems(pending).single().retailPrice)
        red.down = false
        device.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        val sale = cloud.db.saleQueries.selectRecent(1).executeAsOne()
        assertEquals(1, sale.wholesale); assertEquals(54_000, sale.total)
        val item = cloud.saleItems(sale.id).single()
        assertEquals(1, item.wholesale); assertEquals(5_000, item.retailPrice)
        val row = RowCodec.read(cloud.driver, "saleItem", item.id.toString())!!
        assertEquals("5000", row["retailPrice"]!!.jsonPrimitive.content)
    }
}
