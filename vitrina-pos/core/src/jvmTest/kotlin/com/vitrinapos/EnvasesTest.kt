package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.EnvaseLinkIn
import com.vitrinapos.data.EnvaseQty
import com.vitrinapos.data.Envases
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.adjustEnvases
import com.vitrinapos.data.envaseLinks
import com.vitrinapos.data.envaseMovesOk
import com.vitrinapos.data.envaseSummary
import com.vitrinapos.data.envaseTicketForSale
import com.vitrinapos.data.envaseTruck
import com.vitrinapos.data.envaseTypes
import com.vitrinapos.data.envasesOfClient
import com.vitrinapos.data.returnEnvases
import com.vitrinapos.data.saveEnvaseType
import com.vitrinapos.data.setProductEnvases
import com.vitrinapos.db.EnvaseLink
import com.vitrinapos.db.EnvaseMove
import com.vitrinapos.db.EnvaseType
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_ENVASES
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
 * Envases retornables (74): las cuentas del depósito (con los números de la maqueta: 12 Presidente + 6 refrescos de 2 L y
 * trajo 12 cascos = RD$3,060), que el depósito no es venta (los totales, el ITBIS y el e-CF no cambian) pero sí entra a la
 * caja, "Devolver envases" (sale de la caja), el camión (la diferencia a la cuenta del proveedor) y el conteo.
 */
class EnvasesTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String, tax: Double = 0.0): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = tax, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina"))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private fun type(id: Long, name: String, deposit: Long, perCase: Long = 0, active: Long = 1) = EnvaseType(id, name, "🍺", deposit, null, perCase, active, 0, 0)
    private fun link(productId: Long, envaseId: Long, qty: Double = 1.0, pack: String = "") = EnvaseLink(0, productId, pack, envaseId, qty, 0, 0)
    private fun move(envaseId: Long, kind: String, qty: Int, empty: Int, street: Int, deposit: Long = 2_500, reason: String = "", at: Long = 1000, client: Long? = null, status: String = Envases.OK) =
        EnvaseMove(0, envaseId, kind, qty.toLong(), empty.toLong(), street.toLong(), deposit, 0, null, client, "", null, null, 0, reason, "", status, "", "", 1, at, at)

    private fun line(productId: Long, qty: Double, price: Long, packQty: Double = 1.0, name: String = "P") =
        CartLine(productId, name, "", qty, price, 0, false, null, true, packQty = packQty)

    // ---------------- Cuentas ----------------

    @Test
    fun textosDeLaCajaYDelTicket() {
        assertEquals("Envase Presidente 650 ml (depósito)", Envases.childLabel("Casco Presidente 650 ml"))
        assertEquals("Envase 2 L (depósito)", Envases.childLabel("Botella 2 L"))
        assertEquals("Caja de 24 (huacal) (depósito)", Envases.childLabel("Caja de 24 (huacal)"))
        assertEquals("Le quedan 6 envases 2 L (RD$120 si los devuelve)", Envases.leftText("Botella 2 L", 6, 2_000, "RD$"))
        assertEquals("Le queda 1 envase 2 L (RD$20 si los devuelve)", Envases.leftText("Botella 2 L", 1, 2_000, "RD$"))
        assertEquals("12 cascos Presidente 650 ml", Envases.broughtText(listOf("Casco Presidente 650 ml" to 12)))
        assertEquals("10 cajas", Envases.casesText(240, 24))
        assertEquals("", Envases.casesText(10, 24))
    }

    @Test
    fun cadaLineaLlevaSusEnvasesPorUnidadYPorPresentacion() {
        val types = listOf(type(1, "Casco Presidente 650 ml", 2_500), type(2, "Caja de 24 (huacal)", 15_000), type(3, "Viejo", 100, active = 0)).associateBy { it.id }
        val links = listOf(link(10, 1), link(10, 2, pack = "Caja"), link(10, 3), link(20, 1, 2.0))
        // 12 sueltas: 12 cascos (el inactivo no cobra).
        assertEquals(listOf(types.getValue(1) to 12), Envases.forLine(line(10, 12.0, 20_000), null, links, types))
        // 2 cajas de 24: 48 cascos y 2 huacales.
        assertEquals(listOf(types.getValue(1) to 48, types.getValue(2) to 2), Envases.forLine(line(10, 2.0, 450_000, packQty = 24.0), "Caja", links, types))
        // 2 por unidad.
        assertEquals(listOf(types.getValue(1) to 6), Envases.forLine(line(20, 3.0, 100), null, links, types))
        // Sin envase.
        assertTrue(Envases.forLine(line(30, 3.0, 100), null, links, types).isEmpty())
        // Toda la venta: los cascos se juntan; los que trajo quedan aparte.
        val sale = Envases.forSale(listOf(Envases.forLine(line(10, 12.0, 20_000), null, links, types), Envases.forLine(line(20, 3.0, 100), null, links, types)),
            mapOf(1L to 12, 2L to 1), types)
        assertEquals(listOf(EnvaseQty(1, 18, 12, 2_500), EnvaseQty(2, 0, 1, 15_000)), sale)
        assertEquals(18 * 2_500L - 12 * 2_500L - 15_000L, Envases.net(sale))
        assertEquals(13, Envases.backCount(sale))
    }

    @Test
    fun laMaquetaCuadra() {
        // 12 Presidente (RD$200) + 12 cascos (RD$25) + 6 Country Club 2 L (RD$90) + 6 botellas (RD$20) − 12 cascos que trajo = RD$3,060.
        val items = listOf(EnvaseQty(1, 12, 12, 2_500), EnvaseQty(2, 6, 0, 2_000))
        assertEquals(12_000, Envases.net(items))
        assertEquals(306_000, 12 * 20_000 + 6 * 9_000 + Envases.net(items))
        // Lo que le queda: tenía 0 y se lleva 6 botellas; los cascos que trajo cubren los que se lleva.
        assertEquals(mapOf(2L to 6), Envases.leftAfter(emptyMap(), items))
        assertEquals(mapOf(1L to 3, 2L to 6), Envases.leftAfter(mapOf(1L to 3), items))
    }

    @Test
    fun elEcfNoLlevaLosDepositos() {
        // Pago combinado de RD$3,060 (efectivo 1,060 + tarjeta 2,000) con RD$120 de depósito: el e-CF suma los RD$2,940 de la venta.
        val pays = listOf(PayPart(PaymentMethods.CASH, 106_000, 110_000), PayPart(PaymentMethods.CARD, 200_000))
        val f = Envases.fiscalPays(pays, 12_000)
        assertEquals(294_000, f.sumOf { it.amount })
        assertEquals(94_000, f.first { it.method == PaymentMethods.CASH }.amount)
        // El depósito pasa el efectivo: el resto sale de la tarjeta.
        assertEquals(listOf(PayPart(PaymentMethods.CARD, 190_000)), Envases.fiscalPays(listOf(PayPart(PaymentMethods.CASH, 5_000), PayPart(PaymentMethods.CARD, 200_000)), 15_000))
        // Trajo más envases de los que se lleva: el cliente pagó menos, la factura dice el total (va al efectivo).
        assertEquals(310_000, Envases.fiscalPays(pays, -4_000).sumOf { it.amount })
        // Una sola forma: el e-CF usa el total de la venta, no las formas.
        assertEquals(pays.take(1), Envases.fiscalPays(pays.take(1), 12_000))
    }

    @Test
    fun elLibroDaVaciosCalleYRotos() {
        val (from, to) = 0L to 10_000L
        val moves = listOf(
            move(1, Envases.SALE, 180, 0, 180), move(1, Envases.BROUGHT, 12, 12, -12), move(1, Envases.RETURNED, 6, 6, -6),
            move(1, Envases.TRUCK_OUT, 10, -10, 0), move(1, Envases.ADJUST, 3, -3, 0, reason = Envases.BROKEN),
            move(1, Envases.ADJUST, 5, 5, 0, reason = Envases.COUNT), move(1, Envases.SALE, 50, 0, 50, status = Envases.VOID),
            move(1, Envases.ADJUST, 2, -2, 0, reason = Envases.LOST, at = 20_000),
        )
        assertEquals(mapOf(1L to (8L to 162L)), Envases.balances(moves))
        assertEquals(3 to 7_500L, Envases.lost(moves, from, to))
        val s = Envases.summary(listOf(type(1, "Casco", 2_500, perCase = 4)), moves, mapOf(1L to 100L), emptyMap(), from, to)
        assertEquals(108, s.store); assertEquals(162, s.street); assertEquals(162 * 2_500L, s.streetMoney); assertEquals(8, s.empty)
        assertEquals("2 cajas de 4", s.emptyCases)
        assertEquals(1_200, Envases.truckDiff(240, 288, 25))
        assertEquals(-1_250, Envases.truckDiff(100, 50, 25))
    }

    // ---------------- La venta ----------------

    private class Shop(val r: Repository, val casco: Long, val botella: Long, val huacal: Long, val presidente: Long, val refresco: Long, val supplier: Long)

    private suspend fun shop(name: String, tax: Double = 0.0): Shop {
        val r = repo(name, tax)
        val sup = r.saveSupplier(null, "Cervecería Nacional", "", "", "", "", "", "")
        val casco = r.saveEnvaseType(null, "Casco Presidente 650 ml", "🍺", 2_500, sup, 24)
        val botella = r.saveEnvaseType(null, "Botella 2 L", "🥤", 2_000, null)
        val huacal = r.saveEnvaseType(null, "Caja de 24 (huacal)", "📦", 15_000, sup)
        val pres = r.saveProduct(ProductDraft(null, "Cerveza Presidente 650 ml", "PRES", null, sup, 12_000, 20_000, 100.0, 0.0, "und", true, true, null, "",
            packs = listOf(Pack("Caja", 24.0, 450_000))))
        val ref = r.saveProduct(ProductDraft(null, "Refresco Country Club 2 L", "CC2", null, null, 6_000, 9_000, 50.0, 0.0, "und", true, true, null, ""))
        r.setProductEnvases(pres, listOf(EnvaseLinkIn("", casco, 1.0), EnvaseLinkIn("Caja", huacal, 1.0)))
        r.setProductEnvases(ref, listOf(EnvaseLinkIn("", botella, 1.0)))
        return Shop(r, casco, botella, huacal, pres, ref, sup)
    }

    @Test
    fun ventaConEnvasesYLosQueTrajo(): Unit = runBlocking {
        val sh = shop("venta", tax = 18.0)
        val r = sh.r
        r.saveSettings(r.currentSettings().copy(pricesIncludeTax = true))
        r.openCashSession(100_000)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val pres = r.productById(sh.presidente)!!
        val ref = r.productById(sh.refresco)!!
        val client = r.saveClient(null, "Juan Pérez", "", "", "", "", "")
        val lines = listOf(CartLine.of(pres, 12.0), CartLine.of(ref, 6.0))
        // Lo que se ve en la caja: los envases que llevan las líneas y los 12 cascos que trajo.
        val types = r.envaseTypes().associateBy { it.id }
        val env = Envases.forSale(lines.map { Envases.forLine(it, null, r.envaseLinks(), types) }, mapOf(sh.casco to 12), types)
        assertEquals(listOf(EnvaseQty(sh.casco, 12, 12, 2_500), EnvaseQty(sh.botella, 6, 0, 2_000)), env)
        val plain = r.totalsFor(lines, 0)
        val saleId = r.recordSale(lines, r.db.clientQueries.selectById(client).executeAsOne(), 0, PaymentMethods.CASH, 400_000, null, envases = env)
        val sale = r.saleById(saleId)!!
        // La venta (lo que va al reporte, al ITBIS y al e-CF) no cambia con los depósitos.
        assertEquals(294_000, sale.total)
        assertEquals(plain.total, sale.total); assertEquals(plain.tax, sale.tax)
        assertEquals(r.db.saleQueries.taxBetween(0, Long.MAX_VALUE).executeAsOne(), sale.tax)
        // Lo cobrado sí: RD$3,060; cambio de RD$4,000 → RD$940.
        assertEquals(306_000, r.salePays(saleId).single().amount)
        assertEquals(94_000, sale.changeDue)
        assertEquals(100_000 + 306_000, r.expectedCash(session))
        // El libro: los 12 cascos salen y vuelven (vacíos); las 6 botellas quedan en la calle con el cliente.
        val bal = Envases.balances(r.envaseMovesOk())
        assertEquals(12L to 0L, bal[sh.casco]); assertEquals(0L to 6L, bal[sh.botella])
        assertEquals(mapOf(sh.botella to 6), r.envasesOfClient(client))
        // El ticket: los depósitos, lo que trajo y lo que le queda.
        val t = r.envaseTicketForSale(saleId, client)!!
        assertEquals(listOf(Triple("Envase Presidente 650 ml (depósito)", 12, 30_000L), Triple("Envase 2 L (depósito)", 6, 12_000L)), t.deposits)
        assertEquals(12, t.backQty); assertEquals(30_000, t.backAmount); assertEquals(12_000, t.net)
        assertEquals(listOf("Le quedan 6 envases 2 L (RD$120 si los devuelve)"), t.left)
        // Sin cliente: no sale "Le quedan".
        assertTrue(r.envaseTicketForSale(saleId, null)!!.left.isEmpty())
        // Anular la venta: el dinero sale de la caja con la venta y los envases dejan de contar.
        r.voidSale(saleId, "Error")
        assertEquals(SaleStatus.VOID, r.saleById(saleId)!!.status)
        assertEquals(100_000, r.expectedCash(session))
        assertTrue(Envases.balances(r.envaseMovesOk()).isEmpty())
        assertNull(r.envaseTicketForSale(saleId, client))
    }

    @Test
    fun cajaDeVeinticuatroLlevaCascosYHuacal(): Unit = runBlocking {
        val sh = shop("caja")
        val r = sh.r
        val pres = r.productById(sh.presidente)!!
        val pack = Packs.presentations(pres).single()
        val l = CartLine.ofPack(pres, pack, 1.0, auto = false)
        val types = r.envaseTypes().associateBy { it.id }
        val env = Envases.forSale(listOf(Envases.forLine(l, Packs.forLine(pres, l.name)?.name, r.envaseLinks(), types)), emptyMap(), types)
        assertEquals(listOf(EnvaseQty(sh.casco, 24, 0, 2_500), EnvaseQty(sh.huacal, 1, 0, 15_000)), env)
        val id = r.recordSale(listOf(l), null, 0, PaymentMethods.CARD, 0, null, envases = env)
        assertEquals(450_000, r.saleById(id)!!.total)
        assertEquals(450_000 + 75_000, r.salePays(id).single().amount)
    }

    @Test
    fun losEnvasesQueTrajoNoPasanLoQueCompra(): Unit = runBlocking {
        val sh = shop("pasa")
        val r = sh.r
        val ref = r.productById(sh.refresco)!!
        val e = assertFailsWith<RuleException> {
            r.recordSale(listOf(CartLine.of(ref, 1.0)), null, 0, PaymentMethods.CASH, 0, null, envases = listOf(EnvaseQty(sh.casco, 0, 10, 2_500)))
        }
        assertTrue(e.message!!.contains("Devolver envases"))
        // Exacto: compra RD$90 + 1 botella RD$20 y trajo 4 cascos RD$100 → paga RD$10.
        val id = r.recordSale(listOf(CartLine.of(ref, 1.0)), null, 0, PaymentMethods.CASH, 1_000, null,
            envases = listOf(EnvaseQty(sh.botella, 1, 0, 2_000), EnvaseQty(sh.casco, 0, 4, 2_500)))
        assertEquals(9_000, r.saleById(id)!!.total)
        assertEquals(1_000, r.salePays(id).single().amount)
    }

    // ---------------- Devolver envases ----------------

    @Test
    fun devolverEnvasesSaleDeLaCaja(): Unit = runBlocking {
        val sh = shop("devolver")
        val r = sh.r
        val client = r.saveClient(null, "María", "", "", "", "", "")
        // Sin la caja abierta no se puede dar el dinero.
        assertFailsWith<RuleException> { r.returnEnvases(listOf(EnvaseQty(sh.botella, back = 2, deposit = 2_000)), null, "") }
        r.openCashSession(10_000)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val ref = r.productById(sh.refresco)!!
        r.recordSale(listOf(CartLine.of(ref, 6.0)), r.db.clientQueries.selectById(client).executeAsOne(), 0, PaymentMethods.CASH, 66_000, null,
            envases = listOf(EnvaseQty(sh.botella, 6, 0, 2_000)))
        assertEquals(10_000 + 66_000, r.expectedCash(session))
        // Trae las 6 botellas sin comprar: se le dan RD$120 de la caja (como una devolución).
        assertEquals(12_000, r.returnEnvases(listOf(EnvaseQty(sh.botella, back = 6, deposit = 2_000)), client, ""))
        assertEquals(10_000 + 54_000, r.expectedCash(session))
        val m = r.db.cashSessionQueries.movesBySession(session.id).executeAsList().single()
        assertEquals(CashMoveType.REFUND, m.type); assertEquals(Envases.CASH_REF, m.ref); assertEquals(12_000, m.amount)
        assertTrue(m.note.startsWith("Devolución de envases"))
        assertTrue(r.envasesOfClient(client).isEmpty())
        assertEquals(6L to 0L, Envases.balances(r.envaseMovesOk())[sh.botella])
        assertEquals(12_000, r.cashSummary(session).refunds)
        // No hay tanto efectivo.
        assertFailsWith<RuleException> { r.returnEnvases(listOf(EnvaseQty(sh.huacal, back = 100, deposit = 15_000)), null, "") }
    }

    // ---------------- Camión y conteo ----------------

    @Test
    fun llegoElCamionVaALaCuentaDelProveedor(): Unit = runBlocking {
        val sh = shop("camion")
        val r = sh.r
        r.adjustEnvases(sh.casco, Envases.EMPTY, 264, Envases.COUNT)
        // Le doy 240 vacíos y me trae 288 llenos: 48 × RD$25 = RD$1,200 a su cuenta por pagar.
        val pid = r.envaseTruck(sh.casco, 240, 288, null)
        val p = r.db.payableQueries.byId(pid).executeAsOne()
        assertEquals(Envases.PAYABLE_KIND, p.kind); assertEquals(120_000, p.amount); assertEquals(120_000, p.balance)
        assertEquals(sh.supplier, p.supplierId); assertEquals("Depósito de envases", Payables.kindLabel(p.kind))
        assertEquals(24L, Envases.balances(r.envaseMovesOk())[sh.casco]!!.first)
        // Después le da 100 vacíos y trae 50: RD$1,250 a favor → la cuenta queda pagada y sobran RD$50 a favor.
        assertEquals(0, r.envaseTruck(sh.casco, 100, 50, null).let { if (it == 0L) 0 else 1 })
        assertEquals(Payables.PAID, r.db.payableQueries.byId(pid).executeAsOne().status)
        assertEquals(5_000, Envases.supplierCredit(r.envaseMovesOk(), sh.supplier))
        // La próxima diferencia usa primero lo que quedó a favor.
        val p2 = r.db.payableQueries.byId(r.envaseTruck(sh.casco, 0, 48, null)).executeAsOne()
        assertEquals(115_000, p2.amount)
        assertEquals(0, Envases.supplierCredit(r.envaseMovesOk(), sh.supplier))
        // Sin proveedor no se sabe a quién se le debe.
        assertFailsWith<RuleException> { r.envaseTruck(sh.botella, 0, 10, null) }
    }

    @Test
    fun ajustarConteoConMotivo(): Unit = runBlocking {
        val sh = shop("conteo")
        val r = sh.r
        r.adjustEnvases(sh.casco, Envases.EMPTY, 30, Envases.COUNT)
        // Lo roto o perdido solo baja.
        assertFailsWith<RuleException> { r.adjustEnvases(sh.casco, Envases.EMPTY, 40, Envases.BROKEN) }
        assertFailsWith<RuleException> { r.adjustEnvases(sh.casco, Envases.EMPTY, 30, Envases.COUNT) }
        r.adjustEnvases(sh.casco, Envases.EMPTY, 21, Envases.BROKEN)
        val s = r.envaseSummary()
        assertEquals(9, s.lostQty); assertEquals(22_500, s.lostMoney)
        assertEquals(21, s.empty)
        // En la tienda: 100 cascos llenos (la existencia de la cerveza), 4 huacales (100/24), 50 botellas llenas y 21 vacíos.
        assertEquals(100 + 4 + 50 + 21, s.store)
        assertEquals("Cervecería Nacional", s.rows.first { it.type.id == sh.casco }.supplier)
    }

    // ---------------- Permisos y red ----------------

    @Test
    fun permisosColaYRed() {
        assertEquals(listOf(Permission.SELL), OpRules.permissionFor(Op.ReturnEnvases(listOf(EnvaseQty(1, back = 1)))))
        assertEquals(listOf(Permission.PURCHASES), OpRules.permissionFor(Op.EnvaseTruck(1, 1, 1, null)))
        assertTrue(OfflineQueue.allowed(Op.ReturnEnvases(listOf(EnvaseQty(1, back = 1)))))
        val sale = Op.RecordSale(emptyList(), null, "", 0, PaymentMethods.CASH, 0, null, "", null, "", 0)
        assertFalse(Envases.needsNewPrincipal(sale))
        assertTrue(Envases.needsNewPrincipal(sale.copy(envases = listOf(EnvaseQty(1, 1)))))
        assertTrue(NET_LEVEL >= NET_LEVEL_ENVASES)
        // El usuario y el equipo los pone quien recibe.
        val stamped = OpRules.stamp(Op.ReturnEnvases(listOf(EnvaseQty(1, back = 1)), user = "Otro", deviceId = "x"), null, "caja-1") as Op.ReturnEnvases
        assertEquals("Dueño", stamped.user); assertEquals("caja-1", stamped.deviceId)
    }

    @Test
    fun tiposDeEnvaseSeRevisan(): Unit = runBlocking {
        val sh = shop("tipos")
        val r = sh.r
        assertFailsWith<RuleException> { r.saveEnvaseType(null, " ", "", 2_500, null) }
        assertFailsWith<RuleException> { r.saveEnvaseType(null, "Otro", "", 0, null) }
        assertFailsWith<RuleException> { r.saveEnvaseType(null, "botella 2 l", "", 100, null) }
        // Una presentación que el producto no tiene.
        assertFailsWith<RuleException> { r.setProductEnvases(sh.refresco, listOf(EnvaseLinkIn("Fardo", sh.botella))) }
        r.saveEnvaseType(sh.botella, "Botella 2 L", "🥤", 2_500, null, active = false)
        assertEquals(0L, r.envaseTypes().first { it.id == sh.botella }.active)
        assertNotNull(r.envaseTypes().first { it.id == sh.botella })
        // Un tipo apagado ya no cobra en la caja.
        val ref = r.productById(sh.refresco)!!
        val types = r.envaseTypes().associateBy { it.id }
        assertTrue(Envases.forLine(CartLine.of(ref, 2.0), null, r.envaseLinks(), types).isEmpty())
        assertEquals(Time.startOfMonth(Time.now()), Time.startOfMonth(Time.now()))
    }
}
