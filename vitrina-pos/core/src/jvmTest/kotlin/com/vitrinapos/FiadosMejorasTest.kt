package com.vitrinapos

import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.UnitStatus
import com.vitrinapos.data.cancelFiado
import com.vitrinapos.data.collectFiado
import com.vitrinapos.data.createFiado
import com.vitrinapos.data.fiadoCommissions
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoDailySync
import com.vitrinapos.data.fiadoHistory
import com.vitrinapos.data.fiadoOverpays
import com.vitrinapos.data.fiadoRoute
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.fiadoSheets
import com.vitrinapos.data.fiadoStatement
import com.vitrinapos.data.fiadoToday
import com.vitrinapos.data.recoverFiado
import com.vitrinapos.data.refundFiadoOverpay
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.data.setFiadoCollector
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fiados de equipos, mejoras (90): revisar al cliente (Buen pagador / Cuidado / No fiar), las reglas por tipo de equipo,
 * varios productos en un fiado, la comisión del vendedor al saldarse, recuperar el equipo, anular quedándose una parte, la
 * ruta de cobro, pagar todo en línea con el descuento, los pagos de más por devolver, el estado de cuenta y el resumen del día.
 */
class FiadosMejorasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val today get() = Time.local(Time.now()).date

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = true, businessName = "Bladi Tech Celular"))
        r.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.openCashSession(500_000)
    }

    private val imeis = listOf("356789012345678", "356789012345679", "356789012345670")

    private suspend fun phone(r: Repository): Long {
        val pid = r.saveProduct(ProductDraft(null, "Samsung Galaxy A15 128 GB", "A15", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "").copy(serialized = true))
        r.addUnits(pid, imeis)
        return pid
    }

    private suspend fun accessory(r: Repository, name: String, code: String, price: Long) =
        r.saveProduct(ProductDraft(null, name, code, null, null, price / 3, price, 10.0, 0.0, "und", true, true, null, ""))

    private fun op(pid: Long, serial: String = imeis[0], count: Int = 4, down: Long = 250_000, rate: Double = 0.0, name: String = "María Pérez", phone: String = "809-555-0142") =
        Op.SaveFiado(Op.FiadoClient(null, name, phone, "", "001-1234567-8"), pid, serial, 2_250_000, down, PaymentMethods.CASH, rate = rate, count = count,
            freq = Fiados.WEEKLY, freqDay = 5, first = Fiados.firstDue(today, Fiados.WEEKLY, 5).toString(), lateFee = 5_000, graceDays = 1)

    private fun backdate(r: Repository, id: Long, daysAgo: Int) {
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        val cuotas = Debts.decode(f.cuotas)
        val dates = Fiados.dueDates(today.plus(DatePeriod(days = -daysAgo)), f.freq, f.freqDay.toInt(), cuotas.size)
        r.db.fiadoQueries.setPlan(f.freq, f.freqDay, Debts.encode(cuotas.mapIndexed { i, c -> c.copy(due = dates[i]) }), f.planFrom, f.planAt, f.feesCarried, f.events, Time.now(), id)
    }

    // ---------------- Reglas por tipo de equipo ----------------

    @Test
    fun lasReglasPorTipoDeEquipo() {
        val rules = listOf(
            Fiados.DeviceRule(Fiados.IPHONE, 0, 40, 12),
            Fiados.DeviceRule(Fiados.SAMSUNG, 3_000_000, 30, 12),
            Fiados.DeviceRule("", 0, 25, 16),
        )
        // La primera que cuadra manda: iPhone por la marca, Samsung solo desde RD$30,000, los demás con la última.
        assertEquals(rules[0], Fiados.ruleFor(rules, "Apple iPhone 13 128 GB", 4_500_000))
        assertEquals(rules[1], Fiados.ruleFor(rules, "Samsung Galaxy S23", 3_500_000))
        assertEquals(rules[2], Fiados.ruleFor(rules, "Samsung Galaxy A15", 2_250_000))
        assertEquals(rules[2], Fiados.ruleFor(rules, "Xiaomi Redmi 13", 1_200_000))
        // Un texto del nombre también sirve; sin reglas, sin límites (como antes).
        assertEquals(Fiados.DeviceRule("Redmi", 0, 50, 4), Fiados.ruleFor(listOf(Fiados.DeviceRule("Redmi", 0, 50, 4)), "Xiaomi Redmi 13", 1))
        assertNull(Fiados.ruleFor(emptyList(), "Apple iPhone 13", 4_500_000))
        // 40 % de RD$45,000 = RD$18,000 (la maqueta).
        assertEquals(1_800_000, Fiados.minDown(rules[0], 4_500_000))
        assertEquals("iPhone: inicial mínima 40 % (RD$18,000) y máximo 12 cuotas.", Fiados.ruleBanner(rules[0], 4_500_000, "RD$"))
        assertEquals("La inicial mínima es 40 % (RD$18,000)", Fiados.ruleProblem(rules[0], 4_500_000, 1_000_000, 12, "RD$"))
        assertEquals("Son 12 cuotas como mucho", Fiados.ruleProblem(rules[0], 4_500_000, 1_800_000, 16, "RD$"))
        assertNull(Fiados.ruleProblem(rules[0], 4_500_000, 1_800_000, 12, "RD$"))
        assertEquals("Samsung de RD$30,000 o más", Fiados.ruleLabel(rules[1], "RD$"))
        assertEquals("Los demás", Fiados.ruleLabel(rules[2], "RD$"))
        // Se guardan en la configuración de los fiados (no en AppSettings).
        val back = Fiados.parse(Fiados.encode(Fiados.Config(rules = rules)))
        assertEquals(rules, back.rules)
        assertEquals(emptyList(), Fiados.parse("").rules)
    }

    @Test
    fun laReglaBloqueaSinPermisoDelDueno(): Unit = runBlocking {
        val r = repo("fiado-reglas")
        val pid = phone(r)
        r.saveFiadoConf(r.fiadoConfNow().cfg.copy(rules = listOf(Fiados.DeviceRule(Fiados.SAMSUNG, 0, 30, 12))))
        // 20 % de inicial y 16 cuotas: no cumple la regla.
        val e = assertFailsWith<RuleException> { r.createFiado(op(pid, count = 16, down = 450_000)) }
        assertTrue(e.message!!.contains("30 %"), e.message)
        assertFailsWith<RuleException> { r.createFiado(op(pid, count = 16, down = 700_000)) }
        // Con el permiso del dueño (PIN o carnet) sí, y queda anotado.
        val id = r.createFiado(op(pid, count = 16, down = 450_000).copy(authorizedBy = "Bladimir"))
        assertTrue(Fiados.events(r.db.fiadoQueries.byId(id).executeAsOne().events).first().text.contains("fuera de las reglas"))
        // Cumpliéndola, sin permiso.
        r.createFiado(op(pid, serial = imeis[1], count = 12, down = 700_000, name = "Luis Martínez", phone = "829-555-0101"))
        r.close()
    }

    // ---------------- Revisar al cliente ----------------

    @Test
    fun revisarAlClienteYNoFiar(): Unit = runBlocking {
        val r = repo("fiado-revisar")
        val pid = phone(r)
        // Cliente nuevo.
        assertEquals(Fiados.Risk.NEW, r.fiadoHistory(null, "809-555-0142").risk)
        // Un fiado saldado a tiempo: buen pagador.
        val a = r.createFiado(op(pid, count = 1))
        r.collectFiado(a, r.fiadoRow(a)!!.owed, 0, PaymentMethods.CASH)
        val good = r.fiadoHistory(null, "8095550142")
        assertEquals(Fiados.Risk.GOOD, good.risk); assertEquals(1, good.settled); assertEquals(1, good.paidCuotas); assertEquals(100, good.onTimePct)
        assertEquals("1 saldado", Fiados.pastText(good))
        // Otro fiado del mismo cliente con 12 días de atraso: "No fiar" (más de 7 días).
        val clientId = r.db.fiadoQueries.byId(a).executeAsOne().clientId
        val b = r.createFiado(op(pid, serial = imeis[1]).copy(client = Op.FiadoClient(clientId, "María Pérez", "809-555-0142")))
        backdate(r, b, 12)
        val no = r.fiadoHistory(clientId, "")
        assertEquals(Fiados.Risk.NO, no.risk); assertEquals(12, no.activeLate); assertEquals(Fiados.code(r.db.fiadoQueries.byId(b).executeAsOne().number), no.activeCode)
        assertTrue(no.reason.contains("atrasado"))
        // No se le fía otro sin permiso; con el permiso, sí.
        val e = assertFailsWith<RuleException> { r.createFiado(op(pid, serial = imeis[2]).copy(client = Op.FiadoClient(clientId, "María Pérez", "809-555-0142"))) }
        assertTrue(e.message!!.startsWith("No fiar"), e.message)
        r.createFiado(op(pid, serial = imeis[2]).copy(client = Op.FiadoClient(clientId, "María Pérez", "809-555-0142"), authorizedBy = "Bladimir"))
        // Con "Revisar al cliente" apagado no se revisa.
        r.saveFiadoConf(r.fiadoConfNow().cfg.copy(checkClient = false))
        r.close()
    }

    @Test
    fun cuidadoPorAtrasosDeAntes(): Unit = runBlocking {
        val r = repo("fiado-cuidado")
        val pid = phone(r)
        val a = r.createFiado(op(pid, count = 2))
        // Pagó la primera cuota 20 días tarde.
        backdate(r, a, 20)
        r.collectFiado(a, r.fiadoRow(a)!!.oneCuota, r.fiadoRow(a)!!.feesDue, PaymentMethods.CASH)
        val row = r.fiadoRow(a)!!
        r.collectFiado(a, row.owed, row.feesDue, PaymentMethods.CASH)
        val h = r.fiadoHistory(r.db.fiadoQueries.byId(a).executeAsOne().clientId, "")
        assertEquals(Fiados.Risk.CAREFUL, h.risk)
        assertTrue(h.worstDelay >= 13, "${h.worstDelay}")
        r.close()
    }

    // ---------------- Varios productos y comisión ----------------

    @Test
    fun variosProductosEnUnFiadoYLaComision(): Unit = runBlocking {
        val r = repo("fiado-varios")
        val pid = phone(r)
        val glass = accessory(r, "Protector 9H", "P9H", 25_000)
        val charger = accessory(r, "Cargador 25W", "C25", 27_500)
        r.saveFiadoConf(r.fiadoConfNow().cfg.copy(commissionPct = 3.0))
        val seller = r.saveUser(null, "Luis Pérez", "4321", Roles.CASHIER, true)
        val id = r.createFiado(op(pid).copy(extras = listOf(Op.FiadoExtra(glass, 1.0, 25_000), Op.FiadoExtra(charger, 1.0, 27_500)), sellerId = seller))
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        // El total de lo que se lleva: RD$22,500 + RD$250 + RD$275 = RD$23,025 (la maqueta).
        assertEquals(2_302_500, f.price)
        assertEquals(listOf("Protector 9H", "Cargador 25W"), Fiados.extras(f.extras).map { it.name })
        assertTrue(f.contract.contains("También se lleva: Protector 9H, Cargador 25W"), f.contract)
        assertEquals("Luis Pérez", f.sellerName); assertEquals(seller, f.sellerId); assertEquals(3.0, f.commissionPct)
        // Todo en la misma venta a crédito; el inventario baja de todos.
        val items = r.saleItems(f.saleId!!)
        assertEquals(3, items.size)
        assertEquals(9.0, r.productById(glass)!!.stock); assertEquals(9.0, r.productById(charger)!!.stock)
        assertEquals(UnitStatus.SOLD, r.db.inventoryQueries.unitBySerial(imeis[0]).executeAsList().single().status)
        // Con IMEI no se agrega como accesorio.
        assertFailsWith<RuleException> { r.createFiado(op(pid, serial = imeis[1]).copy(extras = listOf(Op.FiadoExtra(pid, 1.0, 100)))) }
        // La comisión se gana al saldarse: 3 % de RD$23,025 = RD$691.
        assertEquals(0, f.commission)
        r.collectFiado(id, r.fiadoRow(id)!!.owed, 0, PaymentMethods.CASH)
        val paid = r.db.fiadoQueries.byId(id).executeAsOne()
        assertEquals(Fiados.PAID, paid.status)
        assertEquals(69_100, paid.commission)
        assertEquals(69_100, Fiados.commissionOf(2_302_500, 3.0))
        val rep = r.fiadoCommissions(Time.startOfDay(), Long.MAX_VALUE)
        assertEquals(1, rep.size); assertEquals("Luis Pérez", rep[0].name); assertEquals(1, rep[0].count); assertEquals(69_100, rep[0].amount)
        r.close()
    }

    // ---------------- Recuperar el equipo ----------------

    @Test
    fun recuperarElEquipo(): Unit = runBlocking {
        val r = repo("fiado-recuperar")
        val pid = phone(r)
        val cfg = r.fiadoConfNow().cfg
        assertEquals(1_350_000, Fiados.recoverValue(2_250_000, Fiados.GOOD_COND, cfg))
        assertEquals(900_000, Fiados.recoverValue(2_250_000, Fiados.FAIR_COND, cfg))
        assertEquals(225_000, Fiados.recoverValue(2_250_000, Fiados.DAMAGED_COND, cfg))
        val id = r.createFiado(op(pid))
        backdate(r, id, 12)
        val row = r.fiadoRow(id)!!
        val saleId = row.f.saleId!!
        assertEquals(2_000_000, row.balance)
        val fees = row.feesDue
        assertTrue(fees > 0)
        val m = Fiados.recoverMath(row, 600_000)
        assertEquals(row.owed - 600_000, m.left)
        // Cobrar lo que falta: sigue en Por cobrar.
        r.recoverFiado(id, Fiados.GOOD_COND, 600_000, forgive = false, reason = "No pagó", authorizedBy = "")
        val after = r.fiadoRow(id)!!
        assertEquals(Fiados.RECOVERED, after.f.status); assertEquals(Fiados.Chip.RECOVERED, after.chip)
        assertEquals(600_000, after.f.recoverValue); assertEquals(Fiados.GOOD_COND, after.f.recoverCond)
        assertEquals(1_400_000, r.saleById(saleId)!!.balance)
        assertEquals(1_400_000 + fees, after.owed)
        assertTrue(r.receivables().any { it.id == saleId })
        // El equipo vuelve al inventario como usado, con su IMEI y de costo el valor.
        val used = r.db.productQueries.selectActive().executeAsList().single { it.name == "Samsung Galaxy A15 128 GB · Usado" }
        assertEquals(1.0, used.stock); assertEquals(600_000, used.cost); assertEquals(1L, used.serialized)
        val unit = r.db.inventoryQueries.unitBySerial(imeis[0]).executeAsList().single { it.productId == used.id }
        assertEquals(UnitStatus.AVAILABLE, unit.status); assertEquals(600_000, unit.cost)
        // El recargo ya no crece; lo que falta se puede cobrar desde el fiado.
        backdate(r, id, 30)
        assertEquals(fees, r.fiadoRow(id)!!.feesDue)
        r.collectFiado(id, 100_000 + fees, fees, PaymentMethods.CASH)
        assertEquals(1_300_000, r.saleById(saleId)!!.balance)
        // Cuenta en el historial del cliente: "No fiar".
        assertEquals(Fiados.Risk.NO, r.fiadoHistory(after.f.clientId, "").risk)
        // Perdonar lo que falta pide el permiso del dueño.
        val id2 = r.createFiado(op(pid, serial = imeis[1], name = "Ana Gómez", phone = "829-555-0177"))
        backdate(r, id2, 10)
        assertFailsWith<RuleException> { r.recoverFiado(id2, Fiados.DAMAGED_COND, 200_000, forgive = true, reason = "", authorizedBy = "") }
        r.recoverFiado(id2, Fiados.DAMAGED_COND, 200_000, forgive = true, reason = "", authorizedBy = "Bladimir")
        val r2 = r.fiadoRow(id2)!!
        assertEquals(0, r.saleById(r2.f.saleId!!)!!.balance); assertEquals(0, r2.owed)
        val reasons = r.db.inventoryQueries.returnsBySale(r2.f.saleId!!).executeAsList().map { it.reason }
        assertTrue(reasons.any { it.startsWith(Fiados.RECOVER_REASON) }); assertTrue(reasons.any { it.startsWith(Fiados.FORGIVE_REASON) })
        // Más de lo que falta no se puede.
        val id3 = r.createFiado(op(pid, serial = imeis[2], name = "José R.", phone = "849-555-0110"))
        assertFailsWith<RuleException> { r.recoverFiado(id3, Fiados.GOOD_COND, 2_100_000, false, "", "") }
        r.close()
    }

    // ---------------- Anular quedándose una parte ----------------

    @Test
    fun anularQuedandoseUnaParte(): Unit = runBlocking {
        val r = repo("fiado-anular-parte")
        val pid = phone(r)
        val id = r.createFiado(op(pid))
        r.collectFiado(id, 500_000, 0, PaymentMethods.CASH)
        val sale = r.saleById(r.db.fiadoQueries.byId(id).executeAsOne().saleId!!)!!
        // Pagó RD$7,500; se queda RD$3,000 por el uso y se le devuelven RD$4,500 en efectivo.
        assertFailsWith<RuleException> { r.cancelFiado(id, "Se arrepintió", refund = true, refundMethod = PaymentMethods.CASH, restock = true, keep = 800_000) }
        val before = r.expectedCash(r.openCash.value!!)
        r.cancelFiado(id, "Se arrepintió", refund = true, refundMethod = PaymentMethods.CASH, restock = true, keep = 300_000)
        assertEquals(before - 450_000, r.expectedCash(r.openCash.value!!))
        assertEquals(0, r.saleById(sale.id)!!.balance)
        val ret = r.db.inventoryQueries.returnsBySale(sale.id).executeAsList().single()
        assertEquals(sale.total - 300_000, ret.total)
        assertEquals(UnitStatus.AVAILABLE, r.db.inventoryQueries.unitBySerial(imeis[0]).executeAsList().single().status)
        assertTrue(Fiados.events(r.db.fiadoQueries.byId(id).executeAsOne().events).last().text.contains("se queda RD$3,000 por el uso"))
        // Como antes: sin "se le devuelve", todo lo pagado se queda.
        val id2 = r.createFiado(op(pid, serial = imeis[1], name = "Luis Martínez", phone = "829-555-0101"))
        val cash2 = r.expectedCash(r.openCash.value!!)
        r.cancelFiado(id2, "No siguió", refund = false, refundMethod = PaymentMethods.CASH, restock = true)
        assertEquals(cash2, r.expectedCash(r.openCash.value!!))
        r.close()
    }

    // ---------------- Ruta de cobro, cobrador y "para cobrar hoy" ----------------

    @Test
    fun laRutaDeCobro(): Unit = runBlocking {
        val r = repo("fiado-ruta")
        val pid = phone(r)
        val a = r.createFiado(op(pid, name = "Ana Gómez", phone = "829-555-0177"))
        val b = r.createFiado(op(pid, serial = imeis[1], name = "José Rodríguez", phone = "829-555-0188"))
        val c = r.createFiado(op(pid, serial = imeis[2], name = "María Pérez", phone = "809-555-0142"))
        backdate(r, a, 0)   // vence hoy
        backdate(r, b, 6)   // atrasado
        // c no vence todavía: no sale en la ruta.
        fun setAddress(id: Long, addr: String) {
            val cl = r.db.clientQueries.selectById(r.db.fiadoQueries.byId(id).executeAsOne().clientId!!).executeAsOne()
            r.db.clientQueries.update(cl.name, cl.phone, cl.email, cl.docId, addr, cl.notes, cl.id)
        }
        setAddress(a, "Av. Venezuela 45"); setAddress(b, "Calle 5 #12, Los Mina")
        val route = r.fiadoRoute(null)
        assertEquals(listOf(b, a), route.map { it.r.f.id }, "primero el atrasado")
        assertEquals("Calle 5 #12, Los Mina", route[0].address)
        assertTrue(Fiados.mapsUrl(route[0].address).startsWith("https://www.google.com/maps/search/?api=1&query=Calle%205"))
        // Por cobrador.
        val luis = r.saveUser(null, "Luis Cobrador", "5555", Roles.CASHIER, true)
        r.setFiadoCollector(a, luis, "")
        assertEquals("Luis Cobrador", r.db.fiadoQueries.byId(a).executeAsOne().collectorName)
        assertEquals(listOf(a), r.fiadoRoute(luis).map { it.r.f.id })
        // "Fiados para cobrar hoy" (Inicio): lo de hoy con lo atrasado.
        val t = r.fiadoToday()
        assertEquals(2, t.clients); assertEquals(1, t.late)
        assertEquals(route.sumOf { Fiados.routeAmount(it.r) }, t.amount)
        assertTrue(c > 0)
        // El resumen del día.
        val d = r.fiadoDailySync()
        assertEquals(1, d.todayCount); assertEquals(1, d.lateCount)
        val text = Fiados.dailyText(d, "Bladi Tech Celular", today, "RD$")
        assertTrue(text.contains("Vencen hoy: 1"), text); assertTrue(text.contains("Atrasados: 1"), text)
        r.close()
    }

    // ---------------- Pagar todo en línea, pagos de más y estado de cuenta ----------------

    @Test
    fun pagarTodoEnLineaConElDescuento(): Unit = runBlocking {
        val r = repo("fiado-pagar-todo")
        val pid = phone(r)
        r.saveFiadoConf(r.fiadoConfNow().cfg.copy(earlyDiscount = true, earlyPct = 50))
        val id = r.createFiado(op(pid, count = 8, rate = 10.0, down = 450_000))
        val row = r.fiadoRow(id)!!
        val disc = Fiados.earlyDiscount(row, r.fiadoConfNow().cfg)
        assertTrue(disc > 0)
        val detail = "Lo que falta|${row.owed}\n${Fiados.DISCOUNT_REASON}|-$disc"
        assertEquals(disc, Fiados.payoffDiscountOf(detail))
        r.applyLocal(Op.CreatePayLink("T-ALL", Payments.TO_FIADO, row.f.clientId, null, row.f.clientName, "", "Saldar", detail, row.owed - disc, 2, Payments.AZUL, fiadoId = id))
        val link = r.db.payLinkQueries.byCode("T-ALL").executeAsOne()
        val payId = r.applyLocal(Op.StartPayment(Payments.LINK, Payments.AZUL, "TEST", "O1", amount = row.owed - disc, linkId = link.id)).toString().toLong()
        r.applyLocal(Op.SetPaymentResult(payId, Payments.APPROVED, "123456", "Visa ···4242"))
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        assertEquals(Fiados.PAID, f.status)
        val ret = r.db.inventoryQueries.returnsBySale(f.saleId!!).executeAsList().single()
        assertTrue(ret.reason.startsWith(Fiados.DISCOUNT_REASON)); assertEquals(disc, ret.total)
        val pay = r.fiadoRow(id)!!.pays.single { it.method == PaymentMethods.CARD }
        assertEquals(payId, pay.paymentId); assertEquals(0, pay.overpay)
        // El estado de cuenta: el inicial, el pago y el descuento.
        val st = r.fiadoStatement(f)
        assertEquals("Inicial", st.first().detail); assertEquals(450_000, st.first().amount)
        assertTrue(st.any { it.detail.startsWith("Cuotas 1 a 8") }, st.toString())
        assertTrue(st.any { it.detail == Fiados.DISCOUNT_REASON && it.amount == -disc }, st.toString())
        r.close()
    }

    @Test
    fun pagosDeMasPorDevolver(): Unit = runBlocking {
        val r = repo("fiado-de-mas")
        val pid = phone(r)
        val id = r.createFiado(op(pid))
        val row = r.fiadoRow(id)!!
        // El cliente abre el enlace por la cuota; mientras tanto, la paga en la tienda.
        r.applyLocal(Op.CreatePayLink("T-ONE", Payments.TO_FIADO, row.f.clientId, null, row.f.clientName, "", "Cuota", "", row.oneCuota, 2, Payments.AZUL, fiadoId = id))
        r.collectFiado(id, 250_000, 0, PaymentMethods.CASH)
        r.collectFiado(id, r.fiadoRow(id)!!.owed - 100_000, 0, PaymentMethods.CASH)
        val link = r.db.payLinkQueries.byCode("T-ONE").executeAsOne()
        val payId = r.applyLocal(Op.StartPayment(Payments.LINK, Payments.AZUL, "TEST", "O2", amount = row.oneCuota, linkId = link.id)).toString().toLong()
        r.applyLocal(Op.SetPaymentResult(payId, Payments.APPROVED, "1", "Visa"))
        // Solo debía RD$1,000 de la cuota de RD$5,000: lo demás (RD$4,000) queda para devolver.
        val list = r.fiadoOverpays()
        assertEquals(1, list.size); assertEquals(400_000, list[0].amount)
        assertNotNull(list[0].payId)
        val before = r.expectedCash(r.openCash.value!!)
        r.refundFiadoOverpay(list[0].payId!!, PaymentMethods.CASH, null)
        assertEquals(before - 400_000, r.expectedCash(r.openCash.value!!))
        assertTrue(r.fiadoOverpays().isEmpty())
        assertFailsWith<RuleException> { r.refundFiadoOverpay(list[0].payId!!, PaymentMethods.CASH, null) }
        // El Excel de los fiados: tres hojas.
        val sheets = r.fiadoSheets()
        assertEquals(listOf("Fiados", "Cuotas", "Cobros"), sheets.map { it.first })
        assertEquals(2, sheets[0].second.size)
        r.close()
    }

    @Test
    fun laPlantillaDelResumen() {
        val d = Fiados.Daily(3, 461_700, 2, 1_160_000, 5, 625_000, 1, 0)
        val p = com.vitrinapos.data.WhatsAppAuto.daily(d, "Bladi Tech", LocalDate(2026, 12, 24), "RD$")
        assertEquals(7, p.size)
        assertEquals("3 por RD$4,617", p[2]); assertEquals("RD$6,250 en 5 cobros", p[4])
        val t = com.vitrinapos.data.WhatsAppAuto.Tpl.DAILY
        assertEquals(7, t.example.size)
        assertTrue(!t.body.trimEnd().endsWith("}}"))
    }
}
