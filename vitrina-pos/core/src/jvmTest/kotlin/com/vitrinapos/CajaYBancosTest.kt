package com.vitrinapos

import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Caja y bancos (Fase 1): pago combinado, cuentas, depósitos, mover entre cuentas y confirmar transferencias. */
class CajaYBancosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(): Repository = Repository(ServerLikePlatform(dir("bancos"))).also { r ->
        // Precios sin ITBIS para que los totales den redondos.
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0))
    }

    private suspend fun Repository.product(price: Long, code: String = "P-$price"): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, "Producto $code", code, null, null, price / 2, price, 100.0, 1.0, "und", false, true, null, "")))!!

    private suspend fun Repository.popular(): Long = saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "8001234521", 0, true, false)

    private fun Repository.pays(sale: Long) = db.bankQueries.paysBySale(sale).executeAsList()
    private fun Repository.moves(sale: Long) = db.bankQueries.movesBySale(sale).executeAsList()

    @Test
    fun ventaCombinadaEfectivoYTransferencia(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100_000)
        val bank = r.popular()
        assertEquals("4521", r.db.bankQueries.accountById(bank).executeAsOne().last4)
        val p = r.product(345_000)
        val sale = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 150_000, received = 200_000), PayPart(PaymentMethods.TRANSFER, 195_000, accountId = bank, ref = "778812")))
        val s = r.saleById(sale)!!
        assertEquals(PaymentMethods.COMBINED, s.paymentMethod)
        assertEquals(345_000, s.total)
        assertEquals(50_000, s.changeDue, "el vuelto sale solo del efectivo")
        assertEquals(395_000, s.received)
        assertEquals(0, s.balance)
        // Cada forma con su monto; la transferencia, en su banco y por confirmar.
        val pays = r.pays(sale)
        assertEquals(listOf(PaymentMethods.CASH to 150_000L, PaymentMethods.TRANSFER to 195_000L), pays.map { it.method to it.amount })
        assertEquals(200_000, pays[0].received)
        assertEquals(Banks.PENDING, pays[1].status)
        assertEquals(bank, pays[1].accountId)
        val move = r.moves(sale).single()
        assertEquals(195_000, move.amount)
        assertEquals(Banks.PENDING, move.status)
        assertEquals("778812", move.doc)
        assertEquals(1L, r.pendingTransfers.value.let { r.db.bankQueries.pendingCount().executeAsOne() })
        // La caja espera solo el efectivo.
        val cash = r.openCash.value ?: r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val sm = r.cashSummary(cash)
        assertEquals(100_000 + 150_000, sm.expected)
        assertEquals(150_000, sm.cashSales)
        assertEquals(195_000, sm.transferSales)
        // Caja y bancos: el banco ya lo cuenta (por confirmar).
        val ov = r.moneyOverview()
        val pop = ov.accounts.first { it.id == bank }
        assertEquals(195_000, pop.balance)
        assertEquals(195_000, pop.pending)
        assertEquals(1, ov.pendingCount)
        assertEquals(250_000, ov.accounts.first { it.kind == Banks.CASH }.balance)
        // Reportes: cada parte en su forma.
        val day = r.methodTotals(Time.startOfDay(), Long.MAX_VALUE, r.salesBetween(Time.startOfDay(), Long.MAX_VALUE))
        assertEquals(150_000L, day[PaymentMethods.CASH]?.first)
        assertEquals(195_000L, day[PaymentMethods.TRANSFER]?.first)
        r.close()
    }

    @Test
    fun cobroQueNoCuadraNoSeGuarda(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val p = r.product(100_000)
        val e = assertFailsWith<RuleException> {
            r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 40_000), PayPart(PaymentMethods.CARD, 50_000)))
        }
        assertTrue(e.message!!.contains("Falta"), e.message)
        assertFailsWith<RuleException> {
            r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 60_000, received = 50_000), PayPart(PaymentMethods.CARD, 40_000)))
        }
        assertTrue(r.salesBetween(0, Long.MAX_VALUE).isEmpty())
        // Tarjeta: va a "Tarjetas por depositar" (se crea sola) y no a la caja.
        val sale = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 60_000), PayPart(PaymentMethods.CARD, 40_000)))
        val cards = r.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        assertEquals(40_000, r.moves(sale).single { it.accountId == cards.id }.amount)
        assertEquals(Banks.OK, r.moves(sale).single().status)
        assertEquals(60_000, r.expectedCash(r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()))
        r.close()
    }

    @Test
    fun combinadaConCreditoSoloDebeLaParteACredito(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val p = r.product(300_000)
        val cid = r.applyLocal(Op.SaveClient(null, "María Peña", "", "", "", "", "", creditLimit = 250_000)).jsonPrimitive.content.toLong()
        val c = r.clientById(cid)!!
        val parts = listOf(PayPart(PaymentMethods.CASH, 100_000), PayPart(PaymentMethods.CREDIT, 200_000))
        // Sin cliente no se fía.
        assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null, pays = parts) }
        val sale = r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 0, null, pays = parts)
        val s = r.saleById(sale)!!
        assertEquals(200_000, s.balance, "solo la parte a crédito queda como deuda")
        assertNotNull(s.dueAt)
        assertEquals(200_000, r.clientBalance(cid))
        assertEquals(100_000, r.expectedCash(r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()))
        // El límite cuenta solo lo fiado: ya debe 200 000 de 250 000.
        val e = assertFailsWith<RuleException> {
            r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 200_000), PayPart(PaymentMethods.CREDIT, 100_000)))
        }
        assertTrue(e.message!!.contains("límite"), e.message)
        r.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 250_000), PayPart(PaymentMethods.CREDIT, 50_000)))
        assertEquals(250_000, r.clientBalance(cid))
        // Quien no puede vender a crédito tampoco deja una parte a crédito.
        r.saveUser(null, "Pedro", "1234", Roles.SELLER, true)
        val pedro = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Pedro" }
        val op = Op.RecordSale(listOf(CartLine.of(p)), cid, c.name, 0, PaymentMethods.COMBINED, 0, null, "x", pedro.id, "Pedro", Time.now(), pays = parts)
        assertEquals("No tienes permiso para vender a crédito", OpRules.deny(op, pedro))
        assertNull(OpRules.deny(op.copy(pays = listOf(PayPart(PaymentMethods.CASH, 100_000), PayPart(PaymentMethods.CARD, 200_000))), pedro))
        r.close()
    }

    @Test
    fun confirmarYNoLlego(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val bank = r.popular()
        val p = r.product(100_000)
        val cid = r.applyLocal(Op.SaveClient(null, "Taller Méndez", "", "", "", "", "")).jsonPrimitive.content.toLong()
        val transfer = { client: com.vitrinapos.db.Client? ->
            runBlocking { r.recordSale(listOf(CartLine.of(p)), client, 0, PaymentMethods.TRANSFER, 0, null, pays = listOf(PayPart(PaymentMethods.TRANSFER, 100_000, accountId = bank, ref = "556120"))) }
        }
        val a = transfer(null)
        val b = transfer(r.clientById(cid))
        val c = transfer(null)
        assertEquals(PaymentMethods.TRANSFER, r.saleById(a)!!.paymentMethod)
        assertEquals(3, r.transferChecks().size)
        assertEquals("556120", r.transferChecks().first().ref)

        // Llegó: queda quién y cuándo.
        r.checkTransfer(r.moves(a).single().id, Banks.CONFIRMED)
        assertEquals(Banks.OK, r.moves(a).single().status)
        assertEquals(Banks.CONFIRMED, r.pays(a).single().status)
        assertNotNull(r.pays(a).single().checkedAt)
        assertFailsWith<RuleException> { r.checkTransfer(r.moves(a).single().id, Banks.MISSING) }

        // No llegó, con cliente: pasa a lo que debe.
        r.checkTransfer(r.moves(b).single().id, Banks.MISSING)
        assertEquals(100_000, r.saleById(b)!!.balance)
        assertEquals(100_000, r.clientBalance(cid))
        assertTrue(b in r.db.bankQueries.salesWithMissing().executeAsList())
        assertEquals(200_000, r.moneyOverview().accounts.first { it.id == bank }.balance, "la confirmada y la que espera; la que no llegó no cuenta")

        // No llegó, consumidor final: queda para resolverla a mano (y en la actividad).
        r.checkTransfer(r.moves(c).single().id, Banks.MISSING)
        assertEquals(0, r.saleById(c)!!.balance)
        assertEquals(2, r.transferChecks(Banks.MISSING).size)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Transferencia no recibida" })
        assertFailsWith<RuleException> { r.checkTransfer(r.moves(c).single().id, Banks.RESOLVED) }
        r.checkTransfer(r.moves(c).single().id, Banks.RESOLVED, "Pagó en efectivo al otro día")
        assertEquals(1, r.transferChecks(Banks.MISSING).size)

        // La del cliente llegó después: se le quita la deuda.
        r.checkTransfer(r.moves(b).single().id, Banks.CONFIRMED)
        assertEquals(0, r.saleById(b)!!.balance)
        assertEquals(200_000, r.moneyOverview().accounts.first { it.id == bank }.balance)
        assertEquals(0, r.moneyOverview().pendingCount)

        // Un abono por transferencia que no llegó se anula y vuelve a deberse.
        r.applyLocal(Op.SaveClient(cid, "Taller Méndez", "", "", "", "", "", creditLimit = 1_000_000))
        val credit = r.recordSale(listOf(CartLine.of(p)), r.clientById(cid), 0, PaymentMethods.CREDIT, 0, null)
        val n = r.receiveCreditPayment(cid, credit, 40_000, PaymentMethods.TRANSFER)
        val m = r.db.bankQueries.movesByCredit(n).executeAsList().single()
        assertEquals(Banks.PENDING, m.status)
        assertEquals(60_000, r.saleById(credit)!!.balance)
        r.checkTransfer(m.id, Banks.MISSING)
        assertEquals(100_000, r.saleById(credit)!!.balance)
        r.close()
    }

    @Test
    fun depositoYMoverEntreCuentas(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(300_000)
        val pop = r.popular()
        val res = r.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 500_000, true, false)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertFailsWith<RuleException> { r.depositCash(pop, 400_000, "00451") }
        r.depositCash(pop, 250_000, "00451")
        val sm = r.cashSummary(session)
        assertEquals(50_000, sm.expected, "el depósito baja lo que debe haber en la caja")
        assertEquals(250_000, sm.deposits)
        assertEquals(CashMoveType.DEPOSIT, sm.moves.single().type)
        val ov = r.moneyOverview()
        assertEquals(250_000, ov.accounts.first { it.id == pop }.balance)
        assertEquals(500_000, ov.accounts.first { it.id == res }.balance, "saldo inicial")
        assertEquals("00451", r.bankMoves(pop).single().move.doc)
        // Mover entre cuentas.
        assertFailsWith<RuleException> { r.moveMoney(pop, res, 300_000) }
        r.moveMoney(res, pop, 100_000, "Para el cheque del alquiler")
        val after = r.moneyOverview()
        assertEquals(350_000, after.accounts.first { it.id == pop }.balance)
        assertEquals(400_000, after.accounts.first { it.id == res }.balance)
        assertEquals(50_000 + 350_000 + 400_000, after.total)
        // Un solo banco predeterminado: el primero.
        assertEquals(listOf(pop), r.db.bankQueries.accounts().executeAsList().filter { it.isDefault == 1L }.map { it.id })
        r.saveBankAccount(res, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 500_000, true, true)
        assertEquals(listOf(res), r.db.bankQueries.accounts().executeAsList().filter { it.isDefault == 1L }.map { it.id })
        r.close()
    }

    @Test
    fun devolucionDeVentaCombinada(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val bank = r.popular()
        val p = r.product(100_000)
        val sale = r.recordSale(listOf(CartLine.of(p, 2.0)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 120_000), PayPart(PaymentMethods.TRANSFER, 80_000, accountId = bank)))
        // Se propone devolver por las mismas formas, en proporción.
        val proposal = Banks.proposeRefund(r.salePays(sale), 100_000)
        assertEquals(listOf(PaymentMethods.CASH to 60_000L, PaymentMethods.TRANSFER to 40_000L), proposal.map { it.method to it.amount })
        val item = r.saleItems(sale).single()
        // Lo repartido debe sumar lo que se devuelve.
        assertFailsWith<RuleException> {
            r.returnSale(sale, listOf(ReturnLine(item.id, 1.0)), "No le sirvió", PaymentMethods.CASH,
                refunds = listOf(PayPart(PaymentMethods.CASH, 10_000), PayPart(PaymentMethods.TRANSFER, 10_000)))
        }
        r.returnSale(sale, listOf(ReturnLine(item.id, 1.0)), "No le sirvió", PaymentMethods.CASH, refunds = proposal)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertEquals(120_000 - 60_000, r.expectedCash(session))
        val back = r.db.bankQueries.movesBySale(sale).executeAsList().single { it.kind == Banks.REFUND }
        assertEquals(-40_000, back.amount)
        assertEquals(bank, back.accountId)
        assertEquals(PaymentMethods.COMBINED, r.returnsBySale(sale).single().method)
        // Anular una venta combinada: lo que entró al banco ya no cuenta y su efectivo sale de lo esperado.
        val other = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 30_000), PayPart(PaymentMethods.TRANSFER, 70_000, accountId = bank)))
        assertEquals(60_000 + 30_000, r.expectedCash(session))
        r.applyLocal(Op.VoidSale(other, "Ana", "prueba", r.deviceId))
        assertEquals(60_000, r.expectedCash(session))
        assertEquals(Banks.VOID, r.moves(other).single().status)
        assertEquals(80_000 - 40_000, r.moneyOverview().accounts.first { it.id == bank }.balance)
        r.close()
    }

    @Test
    fun ventaDeAntesSinFilasSeLeeIgual(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(10_000)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val now = Time.now()
        // Una venta que llegó de un equipo viejo: sin formas de pago guardadas.
        fun old(id: Long, method: String, total: Long) = RowCodec.upsert(r.driver, "sale", JsonObject(mapOf(
            "id" to JsonPrimitive(id), "number" to JsonPrimitive(id), "clientId" to JsonNull, "clientName" to JsonPrimitive("Consumidor final"),
            "gross" to JsonPrimitive(total), "discount" to JsonPrimitive(0), "tax" to JsonPrimitive(0), "total" to JsonPrimitive(total),
            "costTotal" to JsonPrimitive(0), "taxIncluded" to JsonPrimitive(1), "paymentMethod" to JsonPrimitive(method), "received" to JsonPrimitive(total),
            "changeDue" to JsonPrimitive(0), "status" to JsonPrimitive("OK"), "quoteId" to JsonNull, "createdAt" to JsonPrimitive(now),
            "deviceId" to JsonPrimitive(r.deviceId), "userId" to JsonNull, "userName" to JsonPrimitive("Ana"),
        )))
        old(900, PaymentMethods.CASH, 40_000)
        old(901, PaymentMethods.CARD, 25_000)
        assertTrue(r.salePays(900).isEmpty())
        assertEquals(50_000, r.expectedCash(session))
        val sm = r.cashSummary(session)
        assertEquals(40_000, sm.cashSales)
        assertEquals(25_000, sm.cardSales)
        // Un equipo viejo que cobra con transferencia (sin formas): queda su fila y entra por confirmar al banco predeterminado.
        val bank = r.popular()
        val p = r.product(70_000)
        val op = Op.RecordSale(listOf(CartLine.of(p)), null, "Consumidor final", 0, PaymentMethods.TRANSFER, 0, null, r.deviceId, null, "Ana", Time.now())
        val sale = r.applyLocal(op).jsonPrimitive.content.toLong()
        assertEquals(PaymentMethods.TRANSFER, r.saleById(sale)!!.paymentMethod)
        assertEquals(listOf(PaymentMethods.TRANSFER to 70_000L), r.pays(sale).map { it.method to it.amount })
        assertEquals(bank, r.moves(sale).single().accountId)
        assertEquals(Banks.PENDING, r.moves(sale).single().status)
        r.close()
    }

    /** La red del equipo hacia la nube (como en ColaSinInternetTest). */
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
    fun ventaCombinadaSinInternetEnCola(): Unit = runBlocking {
        val cloud = repo()
        val bank = cloud.popular()
        val p = cloud.product(345_000)
        val d = dir("equipo")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        fun pull() {
            val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            device.metaPut("lastSeq", page.last.toString())
        }
        device.openCashSession(50_000)
        pull()
        assertEquals(bank, device.transferAccountFor(device.db.bankQueries.accounts().executeAsList())?.id)
        red.down = true
        val local = device.recordSale(listOf(CartLine.of(device.productById(p.id)!!)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 150_000, received = 200_000), PayPart(PaymentMethods.TRANSFER, 195_000, accountId = bank, ref = "1234")))
        assertTrue(local < 0, "venta pendiente")
        val s = device.saleById(local)!!
        assertEquals(PaymentMethods.COMBINED, s.paymentMethod)
        assertEquals(50_000, s.changeDue)
        assertEquals(2, device.salePays(local).size)
        // La caja de este equipo ya cuenta solo el efectivo, aun sin internet.
        val session = device.db.cashSessionQueries.selectOpen(device.deviceId).executeAsOne()
        assertEquals(200_000, device.expectedCash(session))
        // Confirmar una transferencia también espera en la cola.
        red.down = false
        device.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        pull()
        val real = cloud.db.saleQueries.selectRecent(5).executeAsList().single()
        assertEquals(PaymentMethods.COMBINED, real.paymentMethod)
        assertEquals(listOf(150_000L, 195_000L), cloud.pays(real.id).map { it.amount })
        assertEquals(Banks.PENDING, cloud.moves(real.id).single().status)
        // En el equipo, la copia provisional se fue y llegó la de la nube.
        assertTrue(device.salePays(local).isEmpty())
        assertEquals(2, device.salePays(real.id).size)
        assertEquals(200_000, device.expectedCash(device.db.cashSessionQueries.selectOpen(device.deviceId).executeAsOne()))
        val moveId = cloud.moves(real.id).single().id
        red.down = true
        device.checkTransfer(moveId, Banks.CONFIRMED)
        assertEquals(1L, device.db.syncQueries.outboxCount().executeAsOne())
        red.down = false
        device.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        assertEquals(Banks.OK, cloud.moves(real.id).single().status)
        device.close(); cloud.close()
    }
}
