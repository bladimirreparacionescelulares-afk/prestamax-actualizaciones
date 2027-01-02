package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Offers
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_CREDIT
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ofertas (precio de antes tachado) y saldo a favor de los clientes: el precio de venta según el reloj, las ofertas por
 * cantidad con el precio de oferta, el saldo que nunca baja de cero, la caja con el cambio guardado y lo devuelto en
 * efectivo, pagar con saldo y que vuelva al anular o devolver, la sincronización y la cola sin internet.
 */
class OfertasYSaldoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "ofertas"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        // Sin ITBIS para que los totales den redondos.
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private suspend fun Repository.product(price: Long, offer: OfferInfo? = null, name: String = "Aceite Crisol 1 gl", packs: List<Pack>? = null): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, name, "", null, null, price / 2, price, 100.0, 1.0, "und", true, true, null, "", offer = offer, packs = packs)))!!

    private suspend fun Repository.client(name: String = "María Gómez"): com.vitrinapos.db.Client = clientById(saveClient(null, name, "8095550101", "", "", "", ""))!!

    private fun Repository.balance(clientId: Long) = db.clientCreditQueries.balanceOf(clientId).executeAsOne()
    private fun Repository.session() = db.cashSessionQueries.selectOpen(deviceId).executeAsOne()
    private val today get() = Time.local(Time.now()).date

    // ---------------- Ofertas ----------------

    @Test
    fun precioDeOfertaConYSinFechaYVenceSolo(): Unit = runBlocking {
        val r = repo()
        val normal = r.product(20_000)
        assertEquals(20_000, Offers.effectivePrice(normal))
        assertEquals(0, Offers.listPrice(normal))
        // Sin fecha: vale hasta que la quiten.
        val sinFecha = r.product(20_000, OfferInfo(16_500), "Leche Rica 1 L")
        assertTrue(Offers.active(sinFecha))
        assertEquals(16_500, Offers.effectivePrice(sinFecha))
        assertEquals(20_000, Offers.listPrice(sinFecha))
        assertEquals(17, Offers.pct(20_000, 16_500))
        // Con fecha: vale hasta ese día incluido y al día siguiente vuelve sola al precio normal (por el reloj).
        val until = today.plus(2, DateTimeUnit.DAY)
        val conFecha = r.product(20_000, OfferInfo(16_500, until.toString()), "Arroz Campo 5 lb")
        val now = Time.now()
        assertEquals(16_500, Offers.effectivePrice(conFecha, now))
        assertEquals(16_500, Offers.effectivePrice(conFecha, Time.addDays(Time.startOfDay(now), 2) + 3_600_000L), "el último día todavía vale")
        assertEquals(20_000, Offers.effectivePrice(conFecha, Time.addDays(Time.startOfDay(now), 3) + 60_000L), "al otro día vuelve al normal")
        // El carrito toma el precio de ahora y guarda el normal para el "Antes".
        val line = CartLine.of(conFecha)
        assertEquals(16_500, line.price)
        assertEquals(20_000, line.listPrice)
        assertEquals(3_500, line.offerSaving)
        val later = CartLine.of(conFecha, now = Time.addDays(Time.startOfDay(now), 3) + 60_000L)
        assertEquals(20_000, later.price)
        assertEquals(0, later.listPrice)
        // La línea verde de la ficha.
        assertEquals("El cliente ahorra RD$35.00 (17 %) · vuelve a RD$200 el ${Offers.dayText(until.plus(1, DateTimeUnit.DAY), year = false)}",
            Offers.summary(20_000, OfferInfo(16_500, until.toString()), "RD$"))
    }

    @Test
    fun laOfertaDebeSerMenorYSeQuita(): Unit = runBlocking {
        val r = repo()
        assertFailsWith<RuleException> { r.product(20_000, OfferInfo(20_000)) }
        assertFailsWith<RuleException> { r.product(20_000, OfferInfo(25_000)) }
        assertFailsWith<RuleException> { r.product(20_000, OfferInfo(15_000, "31-12-2026x")) }
        val p = r.product(20_000, OfferInfo(15_000, today.toString()))
        assertEquals(15_000, p.offerPrice)
        // Quitarla: precio 0.
        r.saveProduct(ProductDraft(p.id, p.name, p.code, null, null, p.cost, p.price, 0.0, 1.0, "und", true, true, null, "", offer = OfferInfo()))
        val q = r.productById(p.id)!!
        assertEquals(0, q.offerPrice)
        assertEquals("", q.offerUntil)
        assertFalse(Offers.active(q))
        // Una pantalla que no maneja ofertas (offer = null) no la toca.
        val o = r.product(20_000, OfferInfo(15_000), "Café Santo Domingo")
        r.saveProduct(ProductDraft(o.id, "Café Santo Domingo 1 lb", o.code, null, null, o.cost, o.price, 0.0, 1.0, "und", true, true, null, ""))
        assertEquals(15_000, r.productById(o.id)!!.offerPrice)
        // Si suben la oferta por encima del precio (o bajan el precio), deja de valer sola.
        assertFalse(Offers.activeFor(14_000, 15_000, ""))
        // La actividad dice que se quitó la oferta (y al crearlo, que tenía oferta).
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertTrue(log.any { it.action == "Quitó la oferta" })
        assertTrue(log.any { it.action == "Creó un producto" && it.detail.contains("oferta RD$150.00") })
        r.saveProduct(ProductDraft(q.id, q.name, q.code, null, null, q.cost, q.price, 0.0, 1.0, "und", true, true, null, "", offer = OfferInfo(17_000, today.toString())))
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Puso una oferta" && it.detail.contains("RD$200.00 → RD$170.00") })
    }

    @Test
    fun ofertasPorCantidadUsanElPrecioDeOferta(): Unit = runBlocking {
        val r = repo()
        val deal = listOf(Pack("", 3.0, 5_000, deal = true))
        // Menta a RD$20 con "3 por RD$50": 3 mentas = RD$50.
        val sin = r.product(2_000, null, "Menta", deal)
        assertEquals(5_000, Packs.bestPrice(sin, 3.0))
        // En oferta a RD$15: 3 sueltas (RD$45) salen más baratas que el "3 por RD$50", y es lo que se cobra.
        val con = r.product(2_000, OfferInfo(1_500), "Menta verde", deal)
        assertEquals(4_500, Packs.bestPrice(con, 3.0))
        assertEquals(1_500 * 7L, Packs.bestPrice(con, 7.0))
        // Con la oferta más cara que el "3 por": entra el 3 por y lo suelto, al precio de oferta.
        val mitad = r.product(2_000, OfferInfo(1_900), "Menta fuerte", deal)
        assertEquals(5_000 + 1_900, Packs.bestPrice(mitad, 4.0))
    }

    @Test
    fun laVentaGuardaElPrecioDeAntes(): Unit = runBlocking {
        val r = repo()
        val aceite = r.product(20_000, OfferInfo(16_500))
        val leche = r.product(11_000, null, "Leche Rica 1 L")
        val sale = r.recordSale(listOf(CartLine.of(aceite), CartLine.of(leche, 2.0)), null, 0, PaymentMethods.CASH, 38_500, null)
        val s = r.saleById(sale)!!
        assertEquals(38_500, s.total)
        val items = r.saleItems(sale)
        assertEquals(16_500, items[0].price)
        assertEquals(20_000, items[0].listPrice, "para reimprimir el \"Antes\"")
        assertEquals(0, items[1].listPrice)
        // Con el precio cambiado a mano no es "la oferta".
        val manual = r.recordSale(listOf(CartLine.of(aceite).copy(price = 21_000)), null, 0, PaymentMethods.CASH, 21_000, null)
        assertEquals(0, r.saleItems(manual).single().listPrice)
    }

    // ---------------- Saldo a favor ----------------

    @Test
    fun elSaldoNuncaBajaDeCero(): Unit = runBlocking {
        val r = repo("saldo")
        val c = r.client()
        r.giveClientCredit(c.id, 10_000, "Compensación por un error")
        assertEquals(10_000, r.balance(c.id))
        assertFailsWith<RuleException> { r.giveClientCredit(c.id, 5_000, "") }   // sin motivo
        assertFailsWith<RuleException> { r.giveClientCredit(c.id, 0, "Nada") }
        r.openCashSession(100_000)
        assertFailsWith<RuleException> { r.cashOutClientCredit(c.id, 10_001) }
        // Pagar con más saldo del que tiene tampoco.
        val p = r.product(50_000)
        assertFailsWith<RuleException> {
            r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 40_000, null, creditPay = 10_001)
        }
        // Sin cliente no hay saldo.
        assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 40_000, null, creditPay = 10_000) }
        assertEquals(10_000, r.balance(c.id))
        // Cada movimiento guarda el saldo que quedó.
        val rows = r.db.clientCreditQueries.byClient(c.id).executeAsList()
        assertEquals(listOf(10_000L), rows.map { it.balance })
        assertEquals(ClientCredits.GIVEN, rows.single().kind)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Dio saldo a favor" && it.detail.contains("María Gómez") })
    }

    @Test
    fun dejarElCambioComoSaldoCuadraLaCaja(): Unit = runBlocking {
        val r = repo("cambio")
        val c = r.client()
        r.openCashSession(100_000)
        val p = r.product(38_500)
        // El cliente da RD$500 por RD$385: los RD$115 se le guardan como saldo.
        val sale = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 50_000, null, keepChange = true)
        val s = r.saleById(sale)!!
        assertEquals(38_500, s.total)
        assertEquals(50_000, s.received)
        assertEquals(0, s.changeDue, "el cambio no sale de la caja")
        assertEquals(11_500, r.balance(c.id))
        val row = r.creditOfSale(sale).single()
        assertEquals(ClientCredits.CHANGE, row.kind)
        assertEquals(s.number, row.saleNumber)
        // La caja: la venta cuenta su total y el saldo recibido entra aparte. Físicamente hay 1,000 + 500.
        val sm = r.cashSummary(r.session())
        assertEquals(38_500, sm.cashSales)
        assertEquals(11_500, sm.creditIn)
        assertEquals(0, sm.ins, "no se mezcla con las entradas")
        assertEquals(100_000 + 50_000, sm.expected)
        assertEquals(100_000 + 50_000, r.expectedCash(r.session()))
        // Sin cliente no se puede guardar el cambio.
        assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null, keepChange = true) }
        // Sin cambio (pago exacto) no se guarda nada.
        val exact = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 38_500, null, keepChange = true)
        assertTrue(r.creditOfSale(exact).isEmpty())
        // El cierre cuadra con lo contado (1,000 + 500 + 385).
        r.closeCashSession(r.session(), 100_000 + 50_000 + 38_500, "")
        assertEquals(0, r.db.cashSessionQueries.selectById(sm.moves.first().sessionId).executeAsOne().let { it.countedAmount!! - it.expectedAmount!! })
    }

    @Test
    fun cambioGuardadoEnUnPagoCombinado(): Unit = runBlocking {
        val r = repo("combinado")
        val c = r.client()
        r.openCashSession(0)
        val p = r.product(40_000)
        // RD$200 en efectivo (dio RD$300) y RD$200 con tarjeta: los RD$100 de cambio quedan de saldo.
        val sale = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 0, null, keepChange = true,
            pays = listOf(PayPart(PaymentMethods.CASH, 20_000, received = 30_000), PayPart(PaymentMethods.CARD, 20_000)))
        assertEquals(0, r.saleById(sale)!!.changeDue)
        assertEquals(10_000, r.balance(c.id))
        assertEquals(30_000, r.cashSummary(r.session()).expected)
    }

    @Test
    fun pagarConSaldoYVuelveAlAnular(): Unit = runBlocking {
        val r = repo("pagar")
        val c = r.client()
        r.openCashSession(100_000)
        r.giveClientCredit(c.id, 16_500, "Devolución de otra tienda")
        val p = r.product(54_000)
        // RD$540: RD$165 con saldo y RD$375 en efectivo.
        val sale = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 37_500, null, creditPay = 16_500)
        val s = r.saleById(sale)!!
        assertEquals(54_000, s.total)
        assertEquals(16_500, s.creditPaid)
        assertEquals(0, r.balance(c.id))
        assertEquals(-16_500, r.creditOfSale(sale).single().amount)
        // A la caja entra solo lo que se pagó en efectivo.
        val sm = r.cashSummary(r.session())
        assertEquals(37_500, sm.cashSales)
        assertEquals(100_000 + 37_500, sm.expected)
        // Toda con saldo: la forma de pago es "Saldo a favor" (y nada entra a la caja).
        r.giveClientCredit(c.id, 54_000, "Regalo")
        val all = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.SALDO, 0, null, creditPay = 54_000)
        assertEquals(PaymentMethods.SALDO, r.saleById(all)!!.paymentMethod)
        assertEquals(100_000 + 37_500, r.cashSummary(r.session()).expected)
        assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 54_000, null, creditPay = 1) }
        // Anular: el saldo vuelve al cliente (no a la caja) y el efectivo sale como siempre.
        r.voidSale(all, "Prueba")
        assertEquals(54_000, r.balance(c.id))
        r.voidSale(sale, "Prueba")
        assertEquals(54_000 + 16_500, r.balance(c.id))
        assertEquals(ClientCredits.RESTORE, r.creditOfSale(sale).last().kind)
        assertEquals(100_000, r.cashSummary(r.session()).expected, "la venta anulada ya no cuenta")
        // El e-CF: lo pagado con saldo va como "bonos o certificados de regalo".
        assertEquals(EcfPay.GIFT, EcfPay.fromMethod(PaymentMethods.SALDO))
    }

    @Test
    fun devolverUnaVentaPagadaConSaldo(): Unit = runBlocking {
        val r = repo("devolver")
        val c = r.client()
        r.openCashSession(100_000)
        r.giveClientCredit(c.id, 16_500, "Inicio")
        val a = r.product(20_000)
        val b = r.product(34_000, null, "Leche en polvo")
        val sale = r.recordSale(listOf(CartLine.of(a), CartLine.of(b)), c, 0, PaymentMethods.CASH, 37_500, null, creditPay = 16_500)
        val items = r.saleItems(sale)
        // Devuelve el aceite (RD$200): RD$165 vuelven al saldo y solo RD$35 salen en efectivo de la caja.
        r.returnSale(sale, listOf(ReturnLine(items[0].id, 1.0, true)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(16_500, r.balance(c.id))
        val sm = r.cashSummary(r.session())
        assertEquals(3_500, sm.refunds)
        // Devuelve lo demás como saldo a favor: no sale dinero.
        r.returnSale(sale, listOf(ReturnLine(items[1].id, 1.0, true)), "Cambió de idea", PaymentMethods.SALDO)
        assertEquals(16_500 + 34_000, r.balance(c.id))
        assertEquals(3_500, r.cashSummary(r.session()).refunds)
        val kinds = r.creditOfSale(sale).map { it.kind }
        assertEquals(listOf(ClientCredits.USED, ClientCredits.RESTORE, ClientCredits.RETURN), kinds)
        // Una venta sin cliente no se devuelve como saldo.
        val anon = r.recordSale(listOf(CartLine.of(a)), null, 0, PaymentMethods.CASH, 20_000, null)
        assertFailsWith<RuleException> { r.returnSale(anon, listOf(ReturnLine(r.saleItems(anon).single().id, 1.0, true)), "x", PaymentMethods.SALDO) }
    }

    @Test
    fun devolverEnEfectivoSaleDeLaCaja(): Unit = runBlocking {
        val r = repo("efectivo")
        val c = r.client()
        r.openCashSession(100_000)
        r.giveClientCredit(c.id, 8_000, "Garantía")
        // Sin caja abierta en otro equipo no se puede; aquí sí.
        r.cashOutClientCredit(c.id, 5_000, "Lo pidió")
        assertEquals(3_000, r.balance(c.id))
        val sm = r.cashSummary(r.session())
        assertEquals(5_000, sm.creditOut)
        assertEquals(0, sm.outs, "no se mezcla con gastos y retiros")
        assertEquals(95_000, sm.expected)
        assertEquals(ClientCredits.CASH, r.db.clientCreditQueries.byClient(c.id).executeAsList().first().kind)
        // Sin efectivo suficiente en la caja, no.
        r.giveClientCredit(c.id, 200_000, "Mucho")
        assertFailsWith<RuleException> { r.cashOutClientCredit(c.id, 100_000) }
        // Con la caja cerrada, tampoco.
        r.closeCashSession(r.session(), 95_000, "")
        assertFailsWith<RuleException> { r.cashOutClientCredit(c.id, 1_000) }
    }

    // ---------------- Red, nube y cola ----------------

    @Test
    fun seSincronizaConLosDemasEquipos(): Unit = runBlocking {
        val cloud = repo("nube")
        val c = cloud.client()
        val p = cloud.product(20_000, OfferInfo(16_500, "2099-12-31"))
        cloud.giveClientCredit(c.id, 12_345, "Prueba")
        cloud.openCashSession(0)
        val sale = cloud.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000, null, creditPay = 6_500)
        // Otro equipo baja los cambios (como la red del local o la nube).
        val device = Repository(ServerLikePlatform(dir("equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        val tables = page.changes.map { it.t }.toSet()
        assertTrue("clientCredit" in tables && "product" in tables && "saleItem" in tables)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(12_345 - 6_500, device.db.clientCreditQueries.balanceOf(c.id).executeAsOne())
        val dp = device.productById(p.id)!!
        assertEquals(16_500, dp.offerPrice)
        assertEquals("2099-12-31", dp.offerUntil)
        assertEquals(16_500, Offers.effectivePrice(dp))
        assertEquals(20_000, device.saleItems(sale).single().listPrice)
        assertEquals(6_500, device.saleById(sale)!!.creditPaid)
        // La fila completa del saldo viaja igual.
        val row = RowCodec.read(cloud.driver, "clientCredit", cloud.creditOfSale(sale).single().id.toString())!!
        assertEquals("USADO", row["kind"]!!.jsonPrimitive.content)
        assertEquals(sale, row["saleId"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun colaSinInternetYPermisos(): Unit = runBlocking {
        // Dar saldo y devolverlo en efectivo piden internet: el saldo lo revisa la nube (dos cajas no gastan el mismo).
        assertFalse(OfflineQueue.allowed(Op.GiveClientCredit(1, 100, "x")))
        assertFalse(OfflineQueue.allowed(Op.CashOutClientCredit(1, 100)))
        // Un principal viejo no los entiende (ni la venta con saldo ni la oferta del producto): nivel de red nuevo.
        assertTrue(NET_LEVEL >= NET_LEVEL_CREDIT)
        assertTrue(ClientCredits.needsNewPrincipal(Op.GiveClientCredit(1, 100, "x")))
        val sale = Op.RecordSale(emptyList(), 1, "María", 0, PaymentMethods.CASH, 0, null, "d", null, "", 0)
        assertFalse(ClientCredits.needsNewPrincipal(sale))
        assertTrue(ClientCredits.needsNewPrincipal(sale.copy(creditPay = 100)))
        assertTrue(ClientCredits.needsNewPrincipal(sale.copy(keepChange = true)))
        assertTrue(ClientCredits.needsNewPrincipal(Op.ReturnSale(1, emptyList(), "x", PaymentMethods.SALDO, "d", "u")))
        assertFalse(ClientCredits.needsNewPrincipal(Op.ReturnSale(1, emptyList(), "x", PaymentMethods.CASH, "d", "u")))
        val draft = ProductDraft(null, "A", "", null, null, 0, 100, 0.0, 0.0, "und", true, true, null, "")
        assertFalse(ClientCredits.needsNewPrincipal(Op.SaveProduct(draft, "u")))
        assertTrue(ClientCredits.needsNewPrincipal(Op.SaveProduct(draft.copy(offer = OfferInfo(90)), "u")))
        // Permisos: dar y devolver saldo, "Saldo a favor de clientes" (el administrador lo trae; el vendedor no).
        assertEquals(listOf(Permission.CLIENT_CREDIT), OpRules.permissionFor(Op.GiveClientCredit(1, 100, "x")))
        assertEquals(listOf(Permission.CLIENT_CREDIT), OpRules.permissionFor(Op.CashOutClientCredit(1, 100)))
        assertTrue(Permission.CLIENT_CREDIT in Permissions.defaults(Roles.ADMIN))
        assertFalse(Permission.CLIENT_CREDIT in Permissions.defaults(Roles.SELLER))
        // Usar el saldo al cobrar es de quien vende.
        assertEquals(listOf(Permission.SELL), OpRules.permissionFor(sale.copy(creditPay = 100)))
    }

    @Test
    fun sinInternetSeUsaElSaldoQueConoceElEquipo(): Unit = runBlocking {
        val r = repo("sinred")
        val c = r.client()
        val p = r.product(10_000)
        r.giveClientCredit(c.id, 5_000, "x")
        r.remote = object : RemoteGateway {
            override val knownOffline = true
            override suspend fun execute(op: Op, opId: String): JsonElement = throw com.vitrinapos.data.OfflineException("Sin internet")
            override suspend fun uploadImage(name: String, file: File) {}
        }
        // Pagar con saldo sí se puede sin internet (40), hasta lo que el equipo sabe que tiene: queda en la cola y el saldo
        // de aquí baja enseguida (no se gasta dos veces en este equipo).
        assertTrue(r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 5_000, null, creditPay = 5_000) < 0)
        assertEquals(0L, r.db.clientCreditQueries.balanceOf(c.id).executeAsOne())
        val e = assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 5_000, null, creditPay = 5_000) }
        assertTrue(e.message!!.contains("saldo a favor"), e.message)
        // Guardar el cambio como saldo también se puede sin internet (45): queda en la cola y el saldo de aquí sube enseguida.
        assertTrue(r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 20_000, null, keepChange = true) < 0)
        assertEquals(10_000L, r.db.clientCreditQueries.balanceOf(c.id).executeAsOne())
        // Una venta normal sí queda en la cola.
        assertTrue(r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000, null) < 0)
    }
}
