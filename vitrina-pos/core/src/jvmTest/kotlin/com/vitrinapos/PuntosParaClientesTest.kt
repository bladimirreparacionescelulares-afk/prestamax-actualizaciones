package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.data.clientPoints
import com.vitrinapos.data.pointsOfSale
import com.vitrinapos.data.pointsToEarn
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_LOYALTY
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Puntos para clientes: las cuentas (ganar hacia abajo, categorías que no dan puntos, días dobles, el mínimo para usar,
 * vencer por no comprar y quitar en proporción al devolver) y lo que pasa en la base al vender, pagar con puntos, devolver,
 * anular y ajustar a mano.
 */
class PuntosParaClientesTest {
    private val cfg = Loyalty.Config(on = true)

    // ---------------- Las cuentas ----------------

    @Test
    fun ganaUnPuntoPorCadaCienHaciaAbajo() {
        val noon = Time.startOfDay() + 12 * 3_600_000L
        assertEquals(21, Loyalty.earn(cfg, 216_000, noon))
        assertEquals(0, Loyalty.earn(cfg, 9_999, noon))
        assertEquals(1, Loyalty.earn(cfg, 10_000, noon))
        assertEquals(1, Loyalty.earn(cfg, 19_999, noon))
        // RD$50 por punto: el doble de puntos.
        assertEquals(43, Loyalty.earn(cfg.copy(perAmount = 5_000), 216_000, noon))
        assertEquals(0, Loyalty.earn(cfg, 0, noon))
    }

    @Test
    fun lasCategoriasQueNoDanPuntosYLoPagadoConPuntosNoCuentan() {
        // Arroz 1,180 + aceite 695 + leche 285 + recarga 200 (no da puntos) = 2,360.
        val lines = listOf(118_000L to false, 69_500L to false, 28_500L to false, 20_000L to true)
        assertEquals(216_000, Loyalty.eligible(236_000, lines))
        assertEquals(21, Loyalty.earn(cfg, Loyalty.eligible(236_000, lines), Time.now()))
        // Pagó RD$1,000 con puntos: eso no da puntos.
        assertEquals(116_000, Loyalty.eligible(236_000, lines, pointsPaid = 100_000))
        // Con descuento (total 2,124 de 2,360): la parte que no da puntos se quita en proporción.
        assertEquals(194_400, Loyalty.eligible(212_400, lines))
        // Todo lo que no da puntos: 0. Y nunca baja de cero.
        assertEquals(0, Loyalty.eligible(20_000, listOf(20_000L to true)))
        assertEquals(0, Loyalty.eligible(10_000, listOf(10_000L to false), pointsPaid = 50_000))
    }

    @Test
    fun losDiasDoblesDanElDoble() {
        // Un miércoles a mediodía y el jueves siguiente.
        var day = Time.local(Time.now()).date
        while (day.dayOfWeek.isoDayNumber != 3) day = day.minus(DatePeriod(days = 1))
        val wed = Time.startOfDay(day) + 12 * 3_600_000L
        val thu = Time.addDays(Time.startOfDay(day), 1) + 12 * 3_600_000L
        val c = cfg.copy(doubleDays = setOf(3))
        assertTrue(Loyalty.isDouble(c, wed))
        assertEquals(42, Loyalty.earn(c, 216_000, wed))
        assertEquals(21, Loyalty.earn(c, 216_000, thu))
        assertEquals("Los miércoles se gana el doble de puntos.", Loyalty.doubleText(setOf(3)))
        assertEquals("Los lunes y los viernes se gana el doble de puntos.", Loyalty.doubleText(setOf(5, 1)))
    }

    @Test
    fun elMinimoNoPasarLoQueTieneNiElTotal() {
        assertNull(Loyalty.redeemProblem(cfg, 1_000, 1_240, 236_000))
        assertEquals("Los puntos se usan desde 200", Loyalty.redeemProblem(cfg, 150, 1_240, 236_000))
        assertEquals("Solo tiene 1,240 puntos", Loyalty.redeemProblem(cfg, 1_300, 1_240, 236_000))
        assertTrue(Loyalty.redeemProblem(cfg, 1_000, 1_240, 50_000)!!.startsWith("Los puntos pagan más"))
        assertEquals("Los puntos para clientes están apagados", Loyalty.redeemProblem(cfg.copy(on = false), 500, 1_240, 236_000))
        assertNull(Loyalty.redeemProblem(cfg, 0, 0, 0))
        assertEquals(1_240, Loyalty.maxUsable(cfg, 1_240, 236_000))
        assertEquals(500, Loyalty.maxUsable(cfg, 1_240, 50_000))
        assertEquals(250, Loyalty.maxUsable(cfg.copy(pointValue = 200), 1_240, 50_000))
        assertEquals(100_000, Loyalty.value(cfg, 1_000))
        assertEquals("Así queda: por cada RD$1,000 que compre, el cliente gana 10 puntos = RD$10 (1 %).", Loyalty.summary(cfg, "RD$"))
    }

    @Test
    fun vencenALosMesesSinComprar() {
        val bought = Time.addDays(Time.startOfDay(), -400) + 10 * 3_600_000L
        val now = Time.now()
        assertTrue(Loyalty.expired(cfg, 500, bought, now))
        assertEquals(0, Loyalty.effective(cfg, 500, bought, now))
        // 0 meses = nunca vencen; sin puntos no hay nada que vencer.
        assertEquals(500, Loyalty.effective(cfg.copy(expireMonths = 0), 500, bought, now))
        assertTrue(!Loyalty.expired(cfg, 0, bought, now))
        // Justo antes de cumplir los 12 meses todavía valen.
        val due = Loyalty.expiresAt(cfg, bought)!!
        assertTrue(!Loyalty.expired(cfg, 500, bought, due - 1))
        assertTrue(Loyalty.expired(cfg, 500, bought, due))
    }

    @Test
    fun alDevolverSeQuitaEnProporcion() {
        // Ganó 21 en una venta de 2,360: devuelve 1,180 (la mitad) → se quitan 11; después el resto → los 10 que quedaban.
        assertEquals(11, Loyalty.reversal(21, 0, 236_000, 0, 118_000))
        assertEquals(10, Loyalty.reversal(21, 11, 236_000, 118_000, 118_000))
        assertEquals(0, Loyalty.reversal(21, 21, 236_000, 236_000, 10_000))
        // Lo pagado con puntos vuelve primero en puntos.
        assertEquals(100_000L to 18_000L, Loyalty.returnSplit(100_000, 118_000))
        assertEquals(500, Loyalty.pointsFor(1_000, 100_000, 50_000))
    }

    @Test
    fun laConfiguracionSeGuardaYSeLee() {
        val c = Loyalty.Config(on = true, perAmount = 5_000, pointValue = 50, minRedeem = 100, expireMonths = 6, excluded = setOf(3, 7), doubleDays = setOf(3), whatsapp = true)
        assertEquals(c, Loyalty.parse(Loyalty.encode(c)))
        assertEquals(Loyalty.Config(), Loyalty.parse(""))
        assertEquals(Loyalty.Config(), Loyalty.parse("basura"))
        assertTrue(Loyalty.problem(c.copy(pointValue = 6_000)) != null)
        assertNull(Loyalty.problem(Loyalty.Config()))
    }

    // ---------------- En la base ----------------

    private suspend fun repo(): Repository = Repository(ServerLikePlatform(Files.createTempDirectory("puntos").toFile())).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina"))
    }

    private class Store(val arroz: CartLine, val aceite: CartLine, val leche: CartLine, val recarga: CartLine, val maria: com.vitrinapos.db.Client)

    private suspend fun Repository.store(on: Boolean = true): Store {
        val recargas = saveCategory(null, "Recargas", 0xFF607D8B)
        updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = on, excluded = setOf(recargas)))) }
        suspend fun p(n: String, price: Long, cat: Long? = null) =
            productById(saveProduct(ProductDraft(null, n, "", cat, null, price / 2, price, 100.0, 1.0, "und", true, true, null, "")))!!
        val c = clientById(saveClient(null, "María Pérez", "8095550142", "", "", "", ""))!!
        val recarga = p("Recarga Claro", 20_000, recargas)
        // Lo que lee el carrito (la lista de productos y la configuración) se pone al día en un momento.
        kotlinx.coroutines.withTimeout(5_000) {
            while (products.value.none { it.id == recarga.id } || Loyalty.of(settings.value).on != on) kotlinx.coroutines.delay(20)
        }
        return Store(CartLine.of(p("Arroz Selecto 10 lb", 59_000), 2.0), CartLine.of(p("Aceite Crisol 1 gl", 69_500)),
            CartLine.of(p("Leche Rica 1 L", 9_500), 3.0), CartLine.of(recarga), c)
    }

    private fun Repository.balance(id: Long) = db.pointMoveQueries.balanceOf(id).executeAsOne()

    @Test
    fun venderConClienteGanaYPagarConPuntosNoEntraALaCaja(): Unit = runBlocking {
        val r = repo()
        val s = r.store()
        val cart = listOf(s.arroz, s.aceite, s.leche, s.recarga)
        val doubleToday = Loyalty.isDouble(Loyalty.of(r.currentSettings()), Time.now())
        assertTrue(!doubleToday)
        // El carrito lo dice antes de cobrar.
        assertEquals(21, r.pointsToEarn(cart, 236_000))
        // Sin cliente no gana nada.
        r.recordSale(cart, null, 0, PaymentMethods.CASH, 236_000, null)
        assertEquals(0, r.db.pointMoveQueries.balanceOf(s.maria.id).executeAsOne())
        // Con cliente: 21 (la recarga no da puntos).
        val first = r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 236_000, null)
        assertEquals(21, r.balance(s.maria.id))
        assertEquals(Loyalty.SaleInfo("María Pérez", 21, 0, 0, 21, 2_100), r.pointsOfSale(first))
        // Le damos 1,219 más a mano para tener 1,240.
        r.adjustPoints(s.maria.id, 1_219, "Compensación")
        assertEquals(1_240, r.clientPoints(s.maria.id).effective)
        // Paga 1,000 puntos (RD$1,000) y el resto en efectivo.
        r.openCashSession(0)
        assertFailsWith<RuleException> { r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 150, pointsPay = 15_000) }
        assertFailsWith<RuleException> { r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_500, pointsPay = 150_000) }
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_000, pointsPay = 100_000) }
        // Lo que vio el cajero tiene que ser lo que valen.
        assertFailsWith<RuleException> { r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_000, pointsPay = 90_000) }
        val sale = r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_000, pointsPay = 100_000)
        // Ganó 11 (2,160 que dan puntos − 1,000 pagados con puntos = 1,160) y le quedan 1,240 − 1,000 + 11 = 251.
        val info = r.pointsOfSale(sale)!!
        assertEquals(11, info.earned); assertEquals(1_000, info.used); assertEquals(100_000, info.usedMoney); assertEquals(251, info.balance)
        assertEquals(listOf("Cliente: María Pérez", "Ganó 11 puntos · Usó 1,000", "Tiene 251 puntos (RD$251)"), Loyalty.ticketLines(info))
        // La caja cuenta solo el efectivo: 1,360.
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertEquals(136_000, r.expectedCash(session))
        // Por forma de pago: Puntos aparte.
        val saleRow = r.saleById(sale)!!
        val by = r.methodTotals(0, Long.MAX_VALUE, listOf(saleRow))
        assertEquals(100_000L to 1, by[Loyalty.METHOD])
        assertEquals(136_000L, by[PaymentMethods.CASH]?.first)
        // Todo con puntos: la forma de pago es Puntos.
        r.adjustPoints(s.maria.id, 1_000, "Regalo")
        assertFailsWith<RuleException> { r.recordSale(listOf(s.aceite), s.maria, 0, PaymentMethods.CASH, 0, null, pointsUsed = 695, pointsPay = 69_500) }
        val all = r.recordSale(listOf(s.aceite), s.maria, 0, Loyalty.METHOD, 0, null, pointsUsed = 695, pointsPay = 69_500)
        assertEquals(Loyalty.METHOD, r.saleById(all)!!.paymentMethod)
        assertEquals(136_000, r.expectedCash(session))
        // La factura electrónica lo trata como un bono (igual que el saldo a favor).
        assertEquals(EcfPay.GIFT, EcfPay.fromMethod(Loyalty.METHOD))
    }

    @Test
    fun devolverYAnularDevuelvenLoUsadoYQuitanLoGanado(): Unit = runBlocking {
        val r = repo()
        val s = r.store()
        r.adjustPoints(s.maria.id, 1_240, "Puntos de antes")
        r.openCashSession(500_000)
        val cart = listOf(s.arroz, s.aceite, s.leche, s.recarga)
        val sale = r.recordSale(cart, s.maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_000, pointsPay = 100_000)
        assertEquals(251, r.balance(s.maria.id))
        // Devuelve el arroz (1,180): los RD$1,000 pagados con puntos vuelven primero como 1,000 puntos; RD$180 en efectivo.
        val item = r.saleItems(sale).first { it.name.startsWith("Arroz") }
        r.returnSale(sale, listOf(ReturnLine(item.id, 2.0, true)), "No le sirvió", PaymentMethods.CASH)
        val moves = r.db.pointMoveQueries.bySale(sale).executeAsList()
        assertEquals(1_000, moves.single { it.kind == Loyalty.RESTORED }.points)
        // Se quitan los ganados en proporción: 11 × 1,180 / 2,360 = 6 (redondeado).
        assertEquals(-6, moves.single { it.kind == Loyalty.REVERSED }.points)
        assertEquals(251 + 1_000 - 6, r.balance(s.maria.id))
        val ret = r.db.inventoryQueries.returnsBySale(sale).executeAsList().single()
        assertTrue(ret.method.contains(Loyalty.METHOD) || ret.method == PaymentMethods.COMBINED, ret.method)
        // Otra venta anulada: todo vuelve.
        val before = r.balance(s.maria.id)
        val other = r.recordSale(listOf(s.aceite), s.maria, 0, PaymentMethods.CASH, 49_500, null, pointsUsed = 200, pointsPay = 20_000)
        assertEquals(before - 200 + 4, r.balance(s.maria.id))
        r.voidSale(other, "Prueba")
        assertEquals(before, r.balance(s.maria.id))
    }

    @Test
    fun seVencenAlVolverYElAjusteNuncaBajaDeCero(): Unit = runBlocking {
        val r = repo()
        val s = r.store()
        // Compró hace 13 meses y le quedaron 500 puntos.
        val old = Time.addDays(Time.startOfDay(), -400) + 10 * 3_600_000L
        r.db.pointMoveQueries.insert(s.maria.id, 500, Loyalty.EARNED, 50_000, null, null, "", 500, "", "", old)
        val p = r.clientPoints(s.maria.id)
        assertEquals(500, p.balance); assertEquals(0, p.effective); assertTrue(p.expired)
        // No los puede usar.
        assertFailsWith<RuleException> { r.recordSale(listOf(s.aceite), s.maria, 0, PaymentMethods.CASH, 49_500, null, pointsUsed = 200, pointsPay = 20_000) }
        // Al volver a comprar se anota que vencieron y gana los de hoy.
        r.recordSale(listOf(s.aceite), s.maria, 0, PaymentMethods.CASH, 69_500, null)
        val moves = r.db.pointMoveQueries.byClient(s.maria.id).executeAsList()
        assertEquals(-500, moves.single { it.kind == Loyalty.EXPIRED }.points)
        assertEquals(6, r.balance(s.maria.id))
        // El ajuste no deja el saldo por debajo de cero y pide el motivo.
        assertFailsWith<RuleException> { r.adjustPoints(s.maria.id, -10, "Error") }
        assertFailsWith<RuleException> { r.adjustPoints(s.maria.id, 5, "") }
        r.adjustPoints(s.maria.id, -6, "Error en una venta")
        assertEquals(0, r.balance(s.maria.id))
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Quitó puntos" && it.detail.contains("María Pérez") })
    }

    @Test
    fun apagadoNoDaPuntos(): Unit = runBlocking {
        val r = repo()
        val s = r.store(on = false)
        r.recordSale(listOf(s.aceite), s.maria, 0, PaymentMethods.CASH, 69_500, null)
        assertEquals(0, r.balance(s.maria.id))
        assertEquals(0, r.pointsToEarn(listOf(s.aceite), 69_500))
    }

    @Test
    fun redPermisoYColaSinInternet() {
        val op = Op.AdjustPoints(1, 50, "Regalo")
        assertTrue(OfflineQueue.allowed(op))
        assertEquals(listOf(Permission.CLIENT_CREDIT), OpRules.permissionFor(op))
        assertTrue(Loyalty.needsNewPrincipal(op))
        assertTrue(NET_LEVEL >= NET_LEVEL_LOYALTY)
        assertTrue("pointMove" in RowCodec.tables)
        // Una venta pagada con puntos no va por la cola general: sin conexión va por su propio camino (Repository.recordSaleOffline).
        val sale = Op.RecordSale(emptyList(), 1, "María", 0, PaymentMethods.CASH, 0, null, "d", null, "", 0, pointsUsed = 200, pointsPay = 20_000)
        assertTrue(!OfflineQueue.allowed(sale))
        assertTrue(Loyalty.needsNewPrincipal(sale))
    }
}
