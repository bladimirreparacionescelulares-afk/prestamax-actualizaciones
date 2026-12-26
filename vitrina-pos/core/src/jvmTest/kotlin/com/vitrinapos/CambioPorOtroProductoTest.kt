package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ChangeVouchers
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftPay
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.changeVoucher
import com.vitrinapos.data.changeVoucherOfReturn
import com.vitrinapos.data.changeVoucherOut
import com.vitrinapos.data.changeVouchers
import com.vitrinapos.data.changeVouchersOfSale
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.data.voucherPaidLeftOfSale
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_CHANGE_VOUCHER
import com.vitrinapos.net.RowCodec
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
 * Cambiar por otro producto (84): la devolución deja el dinero a favor en un vale de cambio (con o sin cliente), el vale
 * paga primero en la venta nueva (falta la diferencia o sobra), lo que sobra se devuelve en efectivo, queda en el mismo
 * vale o pasa al saldo, y el vale vence. La caja solo ve el efectivo que de verdad entra o sale.
 */
class CambioPorOtroProductoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "cambio"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
        r.openCashSession(100_000)
    }

    private suspend fun Repository.product(price: Long, name: String): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, name, "", null, null, price / 2, price, 100.0, 1.0, "und", true, true, null, "")))!!

    private fun Repository.session() = db.cashSessionQueries.selectOpen(deviceId).executeAsOne()

    // ---------------- Las cuentas (sin base de datos) ----------------

    @Test
    fun lasCuentasDelCambio() {
        // Cuesta más: paga solo la diferencia.
        assertEquals(ChangeVouchers.Settle(45_000, 20_000, 0), ChangeVouchers.settle(65_000, 45_000))
        // Cuesta menos: sobra.
        assertEquals(ChangeVouchers.Settle(30_000, 0, 15_000), ChangeVouchers.settle(30_000, 45_000))
        // Igual: ni falta ni sobra.
        assertEquals(ChangeVouchers.Settle(45_000, 0, 0), ChangeVouchers.settle(45_000, 45_000))
        assertEquals(ChangeVouchers.Settle(0, 0, 45_000), ChangeVouchers.settle(0, 45_000))
        // El saldo a favor solo con cliente.
        assertEquals(listOf(ChangeVouchers.LEFT_CASH, ChangeVouchers.LEFT_VALE), ChangeVouchers.leftOptions(false))
        assertEquals(listOf(ChangeVouchers.LEFT_CASH, ChangeVouchers.LEFT_VALE, ChangeVouchers.LEFT_SALDO), ChangeVouchers.leftOptions(true))
        assertEquals("Forro A54", ChangeVouchers.itemsLabel(listOf("Forro A54")))
        assertEquals("Forro A54 y 2 más", ChangeVouchers.itemsLabel(listOf("Forro A54", "Mica", "Cable")))
    }

    @Test
    fun codigoCortoSinLetrasQueSeConfunden() {
        val codes = (1..500).map { ChangeVouchers.newCode() }
        codes.forEach { c ->
            assertTrue(Regex("^VC-[2-9A-Z]{4}$").matches(c), c)
            assertTrue(c.drop(3).none { it in "01OIL" }, "sin 0/O ni 1/I/L: $c")
            assertTrue(ChangeVouchers.looksLikeCode(c))
            // No se confunde con una tarjeta de regalo ni con el número de un ticket.
            assertFalse(GiftCards.looksLikeCode(c))
        }
        // Nunca repite uno que ya existe.
        val taken = setOf("VC-2222")
        repeat(50) { assertTrue(ChangeVouchers.newCode { it in taken } != "VC-2222") }
        // Escrito a mano o leído por el lector.
        assertEquals("VC-7K3P", ChangeVouchers.normalize("vc 7k3p"))
        assertEquals("VC-7K3P", ChangeVouchers.normalize("VC7K3P"))
        assertTrue(ChangeVouchers.looksLikeCode("vc-7k3p"))
        assertFalse(ChangeVouchers.looksLikeCode("VC-0042"), "el 0 no se usa")
        assertFalse(ChangeVouchers.looksLikeCode("NAV-7K3P-9QX2"))
    }

    @Test
    fun venceAlFinalDelDia() {
        val dec21 = Time.startOfDay(kotlinx.datetime.LocalDate(2026, 12, 21)) + 15 * 3_600_000L
        val until = ChangeVouchers.expiresAt(dec21, 30)!!
        assertEquals(Time.local(until).date, kotlinx.datetime.LocalDate(2027, 1, 20))
        assertFalse(ChangeVouchers.expired(until, until - 1))
        assertTrue(ChangeVouchers.expired(until, until + 1))
        assertNull(ChangeVouchers.expiresAt(dec21, 0), "0 días = no vence")
        assertFalse(ChangeVouchers.expired(null, Long.MAX_VALUE))
    }

    // ---------------- Con la base de datos ----------------

    @Test
    fun devolverSinClienteYPagarLaDiferencia(): Unit = runBlocking {
        val r = repo()
        val forro = r.product(45_000, "Forro Samsung A54 transparente")
        val mica = r.product(35_000, "Mica de cristal A54")
        val antichoque = r.product(65_000, "Forro Samsung A54 5G antichoque")
        val sale = r.recordSale(listOf(CartLine.of(forro), CartLine.of(mica)), null, 0, PaymentMethods.CASH, 80_000, null)
        val before = r.cashSummary(r.session())
        // Devuelve el forro "para cambiarlo": no sale dinero de la caja y queda un vale de RD$450.
        val retId = r.returnSale(sale, listOf(ReturnLine(r.saleItems(sale).first { it.name.startsWith("Forro") }.id, 1.0, true)), "Le quedó grande", ChangeVouchers.METHOD)
        val after = r.cashSummary(r.session())
        assertEquals(before.expected, after.expected, "no sale dinero de la caja")
        assertEquals(0, after.refunds)
        val v = assertNotNull(r.changeVoucherOfReturn(retId))
        assertEquals(45_000, v.balance); assertEquals(45_000, v.amount)
        assertEquals(r.saleById(sale)!!.number, v.originNumber)
        assertEquals("Forro Samsung A54 transparente", v.items)
        assertTrue(ChangeVouchers.looksLikeCode(v.code))
        assertTrue(v.usable)
        // Vence a los 30 días (Configuración).
        assertEquals(Time.local(Time.addDays(Time.startOfDay(), 30)).date, Time.local(v.expiresAt!!).date)
        // El forro volvió al inventario y la devolución dice que fue a un vale.
        assertEquals(100.0, r.productById(forro.id)!!.stock)
        assertEquals(ChangeVouchers.METHOD, r.returnsBetween(0, Long.MAX_VALUE).single().method)
        // Los vales no salen entre los lotes de tarjetas de regalo, sí en su lista.
        assertTrue(r.giftStats().isEmpty())
        assertEquals(listOf(v.code), r.changeVouchers().map { it.code })
        // Escoge uno más caro: el vale paga RD$450 y en efectivo solo entra la diferencia (RD$200).
        val sale2 = r.recordSale(listOf(CartLine.of(antichoque)), null, 0, PaymentMethods.CASH, 20_000, null, giftPays = listOf(GiftPay(v.code, 45_000)))
        val s2 = r.saleById(sale2)!!
        assertEquals(65_000, s2.total); assertEquals(45_000, s2.giftPaid)
        assertEquals(after.expected + 20_000, r.cashSummary(r.session()).expected, "solo la diferencia entra a la caja")
        val used = r.changeVoucher(v.code)!!
        assertEquals(0, used.balance); assertEquals(GiftCards.USED, used.status)
        assertEquals(listOf(v.code to 45_000L), r.changeVouchersOfSale(sale2).map { it.first.code to it.second })
        // Usado: no paga otra vez.
        val e = assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(mica)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(v.code, 35_000))) }
        assertTrue(e.message!!.contains("El vale ${v.code}"), e.message)
        // Al anular la venta del cambio, lo que pagó el vale vuelve al vale.
        r.voidSale(sale2, "Se equivocó de modelo")
        assertEquals(45_000, r.changeVoucher(v.code)!!.balance)
        // Flujo de dinero: la devolución en vale no es dinero que salió.
        val flow = r.moneyFlow(Time.startOfDay(), Time.startOfDay() + 86_400_000L)
        assertEquals(0, flow.filter { it.category == MoneyFlow.OTHER_OUT }.sumOf { it.amount })
    }

    @Test
    fun loPagadoConValeNoVuelveEnEfectivo(): Unit = runBlocking {
        val r = repo("hueco")
        val forro = r.product(45_000, "Forro A54")
        val cargador = r.product(80_000, "Cargador rápido")
        val s = r.recordSale(listOf(CartLine.of(forro)), null, 0, PaymentMethods.CASH, 45_000, null)
        val vale = r.changeVoucherOfReturn(r.returnSale(s, listOf(ReturnLine(r.saleItems(s).single().id, 1.0, true)), "Cambio", ChangeVouchers.METHOD))!!.code
        // Compra un cargador de RD$800: RD$450 con el vale y RD$350 en efectivo.
        val s2 = r.recordSale(listOf(CartLine.of(cargador)), null, 0, PaymentMethods.CASH, 35_000, null, giftPays = listOf(GiftPay(vale, 45_000)))
        assertEquals(45_000, r.voucherPaidLeftOfSale(s2))
        val before = r.cashSummary(r.session()).expected
        // Lo devuelve pidiendo efectivo: solo sale lo que pagó en efectivo; lo del vale vuelve en un vale nuevo.
        val ret = r.returnSale(s2, listOf(ReturnLine(r.saleItems(s2).single().id, 1.0, true)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(before - 35_000, r.cashSummary(r.session()).expected, "en efectivo solo sale lo que entró en efectivo")
        val nuevo = assertNotNull(r.changeVoucherOfReturn(ret))
        assertEquals(45_000, nuevo.balance)
        assertTrue(nuevo.code != vale)
        assertEquals(0, r.voucherPaidLeftOfSale(s2))
        assertEquals(PaymentMethods.COMBINED, r.returnsBetween(0, Long.MAX_VALUE).single { it.saleId == s2 }.method)

        // Por partes: devolver la mitad devuelve primero en vale, y lo ya devuelto en vale no se cuenta dos veces.
        val dos = r.recordSale(listOf(CartLine.of(forro, 2.0)), null, 0, PaymentMethods.CASH, 45_000, null, giftPays = listOf(GiftPay(nuevo.code, 45_000)))
        val item = r.saleItems(dos).single().id
        val cash0 = r.cashSummary(r.session()).expected
        val r1 = r.returnSale(dos, listOf(ReturnLine(item, 1.0, true)), "Uno no", PaymentMethods.CASH)
        assertEquals(45_000, r.changeVoucherOfReturn(r1)!!.balance)
        assertEquals(cash0, r.cashSummary(r.session()).expected, "la primera mitad vuelve toda en vale")
        val r2 = r.returnSale(dos, listOf(ReturnLine(item, 1.0, true)), "El otro tampoco", PaymentMethods.CASH)
        assertNull(r.changeVoucherOfReturn(r2))
        assertEquals(cash0 - 45_000, r.cashSummary(r.session()).expected, "la segunda mitad sí se pagó en efectivo")
    }

    @Test
    fun cuestaMenosLoQueSobra(): Unit = runBlocking {
        val r = repo("sobra")
        val forro = r.product(45_000, "Forro Samsung A54 transparente")
        val cable = r.product(30_000, "Cable USB-C 1 m")
        fun newVale(): String = runBlocking {
            val s = r.recordSale(listOf(CartLine.of(forro)), null, 0, PaymentMethods.CASH, 45_000, null)
            r.changeVoucherOfReturn(r.returnSale(s, listOf(ReturnLine(r.saleItems(s).single().id, 1.0, true)), "Cambio", ChangeVouchers.METHOD))!!.code
        }
        // Sobran RD$150 y se le devuelven en efectivo: sale de la caja como una devolución.
        val a = newVale()
        val sa = r.recordSale(listOf(CartLine.of(cable)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(a, 30_000)))
        assertEquals(15_000, r.changeVoucher(a)!!.balance, "lo que sobra queda en el mismo vale")
        val exp = r.cashSummary(r.session()).expected
        r.changeVoucherOut(a, ChangeVouchers.LEFT_CASH, saleId = sa)
        val sm = r.cashSummary(r.session())
        assertEquals(exp - 15_000, sm.expected)
        assertEquals(15_000, sm.refunds)
        assertEquals(GiftCards.USED, r.changeVoucher(a)!!.status)
        assertEquals(15_000, r.moneyFlow(Time.startOfDay(), Time.startOfDay() + 86_400_000L).filter { it.category == MoneyFlow.OTHER_OUT }.sumOf { -it.amount })
        // Ya no le queda nada.
        assertFailsWith<RuleException> { r.changeVoucherOut(a, ChangeVouchers.LEFT_CASH) }
        // Sobran RD$150 y se queda en el vale para otro día: el mismo vale, con lo que le queda.
        val b = newVale()
        r.recordSale(listOf(CartLine.of(cable)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(b, 30_000)))
        val vb = r.changeVoucher(b)!!
        assertEquals(15_000, vb.balance); assertTrue(vb.usable)
        // Otro día: paga parte de otra venta con lo que le queda.
        val chicle = r.product(10_000, "Protector de cámara")
        r.recordSale(listOf(CartLine.of(chicle)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(b, 10_000)))
        assertEquals(5_000, r.changeVoucher(b)!!.balance)
        // Al saldo a favor: solo con cliente.
        val c = newVale()
        assertFailsWith<RuleException> { r.changeVoucherOut(c, ChangeVouchers.LEFT_SALDO) }
        val maria = r.clientById(r.saveClient(null, "María Gómez", "8095550101", "", "", "", ""))!!
        r.changeVoucherOut(c, ChangeVouchers.LEFT_SALDO, clientId = maria.id)
        assertEquals(45_000, r.db.clientCreditQueries.balanceOf(maria.id).executeAsOne())
        assertEquals(ClientCredits.RETURN, r.db.clientCreditQueries.byClient(maria.id).executeAsList().first().kind)
        // Sin caja abierta no se devuelve en efectivo.
        val d = newVale()
        r.closeCashSession(r.session(), r.cashSummary(r.session()).expected, "")
        assertFailsWith<RuleException> { r.changeVoucherOut(d, ChangeVouchers.LEFT_CASH) }
        assertEquals(45_000, r.changeVoucher(d)!!.balance, "si no se pudo, el vale sigue igual")
    }

    @Test
    fun valeVencidoYConClienteYPuntos(): Unit = runBlocking {
        val r = repo("vencido")
        val forro = r.product(45_000, "Forro Samsung A54 transparente")
        val s = r.recordSale(listOf(CartLine.of(forro)), null, 0, PaymentMethods.CASH, 45_000, null)
        val code = r.changeVoucherOfReturn(r.returnSale(s, listOf(ReturnLine(r.saleItems(s).single().id, 1.0, true)), "Cambio", ChangeVouchers.METHOD))!!.code
        // Vence: ya no paga ni se devuelve.
        val v = r.changeVoucher(code)!!
        r.driver.execute(null, "UPDATE giftBatch SET expiresAt = ${Time.now() - 1000} WHERE id = ${v.batchId}", 0)
        assertFalse(r.changeVoucher(code)!!.usable)
        assertEquals("Vencido", r.changeVoucher(code)!!.statusLabel())
        val e = assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(forro)), null, 0, PaymentMethods.GIFT, 0, null, giftPays = listOf(GiftPay(code, 45_000))) }
        assertTrue(e.message!!.contains("venció"), e.message)
        assertFailsWith<RuleException> { r.changeVoucherOut(code, ChangeVouchers.LEFT_CASH) }
        // Los días del vale salen de Configuración (0 = no vence).
        r.saveSettings(r.currentSettings().copy(changeVoucherDays = 0))
        val s2 = r.recordSale(listOf(CartLine.of(forro)), null, 0, PaymentMethods.CASH, 45_000, null)
        assertNull(r.changeVoucherOfReturn(r.returnSale(s2, listOf(ReturnLine(r.saleItems(s2).single().id, 1.0, true)), "Cambio", ChangeVouchers.METHOD))!!.expiresAt)
    }

    @Test
    fun permisosSincronizacionYPrincipalViejo() {
        // Devolver el vale en efectivo es una devolución; pasarlo al saldo, de quien vende.
        assertEquals(listOf(Permission.RETURNS), OpRules.permissionFor(Op.ChangeVoucherOut("VC-2222", ChangeVouchers.LEFT_CASH)))
        assertEquals(listOf(Permission.SELL), OpRules.permissionFor(Op.ChangeVoucherOut("VC-2222", ChangeVouchers.LEFT_SALDO)))
        // Un principal de antes no sabe hacer vales.
        assertEquals(33, NET_LEVEL_CHANGE_VOUCHER); assertTrue(NET_LEVEL >= NET_LEVEL_CHANGE_VOUCHER)
        assertTrue(ChangeVouchers.needsNewPrincipal(Op.ReturnSale(1, emptyList(), "x", ChangeVouchers.METHOD, "", "")))
        assertFalse(ChangeVouchers.needsNewPrincipal(Op.ReturnSale(1, emptyList(), "x", PaymentMethods.CASH, "", "")))
        assertTrue(ChangeVouchers.needsNewPrincipal(Op.ChangeVoucherOut("VC-2222", ChangeVouchers.LEFT_CASH)))
        // Se copian a los demás equipos con lo nuevo.
        assertTrue(RowCodec.tables.getValue("giftBatch").cols.any { it.first == "originSaleId" })
        assertTrue(RowCodec.tables.getValue("giftBatch").cols.any { it.first == "returnId" })
        assertTrue(RowCodec.tables.getValue("giftUse").cols.any { it.first == "kind" })
    }
}
