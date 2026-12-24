package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.CourierRules
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.courierCuadre
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.handoverDelivery
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.returnDelivery
import com.vitrinapos.data.saveCourier
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.data.sendDeliveryLocation
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_DELIVERY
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
 * Pedidos a domicilio (77): las cuentas (total con el envío, el cambio, el cuadre del mensajero), los estados, las reglas
 * del cobro (con el límite del fiao) y la ubicación solo mientras va en camino; y en la base: tomar el pedido, pesar,
 * salir, cobrar en la puerta (la venta queda fuera de las cajas), recibir el efectivo en la caja y que la caja cuadre.
 */
class DeliveryTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private class Shop(val r: Repository, val admin: Long, val junior: Long, val arroz: Long, val pollo: Long, val maria: Long)

    private suspend fun shop(name: String, tax: Double = 0.0): Shop {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(taxRate = tax, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina", modDelivery = true))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val junior = r.saveUser(null, "Junior Batista", "5678", Roles.COURIER, true)
        val arroz = r.saveProduct(ProductDraft(null, "Arroz Selecto 10 lb", "ARZ", null, null, 40_000, 59_000, 50.0, 0.0, "und", false, true, null, ""))
        val pollo = r.saveProduct(ProductDraft(null, "Pollo entero", "POL", null, null, 6_000, 9_500, 40.0, 0.0, "lb", false, true, null, ""))
        val maria = r.saveClient(null, "María Pérez", "8095550142", "", "", "Calle 5 #12, Los Mina", "")
        return Shop(r, admin, junior, arroz, pollo, maria)
    }

    private fun Repository.line(id: Long, qty: Double) = CartLine.of(db.productQueries.selectById(id).executeAsOne(), qty)

    private fun Repository.asUser(id: Long) { currentUser.value = db.appUserQueries.selectById(id).executeAsOne() }

    private suspend fun Shop.order(pay: String = DeliveryPay.CASH, changeFor: Long = 0, weighPollo: Boolean = false, courier: Long? = junior): Long =
        r.saveDelivery(Op.SaveDelivery(null, "u-${System.nanoTime()}", maria, "", address = "Calle 5 #12, Los Mina", reference = "casa verde, frente al colmado",
            zone = "Los Mina", lines = listOf(r.line(arroz, 2.0), r.line(pollo, 4.0)), weigh = if (weighPollo) listOf(1) else emptyList(), fee = 10_000,
            pay = pay, changeFor = changeFor, courierId = courier))

    // ---------------- Cuentas ----------------

    @Test
    fun totalConElEnvioYElCambio() {
        val s = AppSettings().copy(taxRate = 18.0, pricesIncludeTax = true)
        val lines = listOf(CartLine(1, "Arroz", "", 2.0, 59_000, 0, true, null, true), CartLine(2, "Aceite", "", 1.0, 69_500, 0, true, null, true))
        // 1,180 + 695 + envío 100 (precios con ITBIS incluido: el total es lo que dice el precio).
        assertEquals(197_500, Delivery.total(lines, 10_000, "Los Mina", s))
        val fee = Delivery.saleLines(lines, 10_000, "Los Mina", true).last()
        assertEquals("Envío Los Mina", fee.name); assertTrue(fee.service); assertFalse(fee.trackStock); assertTrue(fee.taxable)
        assertEquals(lines, Delivery.saleLines(lines, 0, "", true))
        // Sin ITBIS en el envío (Configuración): el ITBIS solo de los productos.
        assertFalse(Delivery.saleLines(lines, 10_000, "", false).last().taxable)
        assertEquals(64_500, Delivery.changeToCarry(300_000, 235_500))
        assertEquals("lleva cambio de RD$3,000", Delivery.changeNote(300_000, 245_000, "RD$"))
        assertNull(Delivery.changeNote(200_000, 245_000, "RD$"))
        assertEquals(55_000, Delivery.change(245_000, 300_000))
        assertEquals("Tu pedido #58 va en camino con Junior. Total RD$2,355.", Delivery.outMessage(58, "Junior Batista", 235_500, false, "RD$"))
        assertEquals("Tu pedido #58 va en camino con Junior. Total aprox. RD$2,355.", Delivery.outMessage(58, "Junior", 235_500, true, "RD$"))
        // Zonas: "Los Mina:10000;Villa Duarte:15000".
        val z = Delivery.zones("Los Mina:10000;Villa Duarte:15000")
        assertEquals(listOf("Los Mina" to 10_000L, "Villa Duarte" to 15_000L), z.map { it.name to it.fee })
        assertEquals("Los Mina:10000;Villa Duarte:15000", Delivery.encodeZones(z))
        assertEquals(15_000, Delivery.feeFor("villa duarte", AppSettings().copy(deliveryZones = "Los Mina:10000;Villa Duarte:15000", deliveryFee = 8_000)))
        assertEquals(8_000, Delivery.feeFor("Otra", AppSettings().copy(deliveryZones = "Los Mina:10000", deliveryFee = 8_000)))
    }

    @Test
    fun estadosDelPedido() {
        assertTrue(DeliveryStatus.canMove(DeliveryStatus.NEW, DeliveryStatus.PREP))
        assertTrue(DeliveryStatus.canMove(DeliveryStatus.PREP, DeliveryStatus.OUT))
        assertTrue(DeliveryStatus.canMove(DeliveryStatus.NEW, DeliveryStatus.OUT))
        assertTrue(DeliveryStatus.canMove(DeliveryStatus.BACK, DeliveryStatus.NEW))
        assertTrue(DeliveryStatus.canMove(DeliveryStatus.BACK, DeliveryStatus.VOID))
        assertFalse(DeliveryStatus.canMove(DeliveryStatus.OUT, DeliveryStatus.PREP))
        assertFalse(DeliveryStatus.canMove(DeliveryStatus.OUT, DeliveryStatus.VOID))
        assertFalse(DeliveryStatus.canMove(DeliveryStatus.DONE, DeliveryStatus.NEW))
        assertFalse(DeliveryStatus.canMove(DeliveryStatus.VOID, DeliveryStatus.OUT))
        assertTrue(DeliveryStatus.editable(DeliveryStatus.PREP)); assertFalse(DeliveryStatus.editable(DeliveryStatus.OUT))
        assertEquals("Paga al recibir · efectivo" to com.vitrinapos.data.PayTone.WARN, Delivery.pill(DeliveryStatus.NEW, DeliveryPay.CASH, "", 184_000, "RD$"))
        assertEquals("Cobrar RD$2,450", Delivery.pill(DeliveryStatus.OUT, DeliveryPay.CASH, "", 245_000, "RD$").first)
        assertEquals("Pagado · transferencia", Delivery.pill(DeliveryStatus.NEW, DeliveryPay.PAID, "", 1, "RD$").first)
        assertEquals("Pagado", Delivery.pill(DeliveryStatus.OUT, DeliveryPay.PAID, "", 1, "RD$").first)
        assertEquals("Cobrado ✓", Delivery.pill(DeliveryStatus.DONE, DeliveryPay.CASH, PaymentMethods.CASH, 1, "RD$").first)
        assertEquals("Cobrar · efectivo", Delivery.courierPill(DeliveryPay.CASH).first)
        assertEquals("Ya pagó", Delivery.courierPill(DeliveryPay.PAID).first)
    }

    @Test
    fun reglasDelCobroYElLimiteDelFiao() {
        val sym = "RD$"
        assertNull(Delivery.chargeProblem(PaymentMethods.CASH, 245_000, 300_000, null, null, "", 0, 0, sym))
        assertNull(Delivery.chargeProblem(PaymentMethods.CASH, 245_000, 0, null, null, "", 0, 0, sym)) // exacto
        assertEquals("Lo que recibiste no alcanza: faltan RD$450.00", Delivery.chargeProblem(PaymentMethods.CASH, 245_000, 200_000, null, null, "", 0, 0, sym))
        assertNotNull(Delivery.chargeProblem(PaymentMethods.CARD, 1, 0, CourierRules(canCard = false), null, "", 0, 0, sym))
        assertNull(Delivery.chargeProblem(PaymentMethods.CARD, 1, 0, CourierRules(canCard = true), null, "", 0, 0, sym))
        assertNull(Delivery.chargeProblem(PaymentMethods.CARD, 1, 0, null, null, "", 0, 0, sym))
        // Fiao: el permiso del mensajero, un cliente con crédito y sin pasar el límite.
        assertEquals("No tienes permiso para dar fiao: cobra en efectivo, tarjeta o transferencia",
            Delivery.chargeProblem(PaymentMethods.CREDIT, 64_000, 0, CourierRules(canCredit = false), 1, "Luis", 500_000, 0, sym))
        assertEquals("Para dar fiao el pedido debe ser de un cliente con crédito", Delivery.chargeProblem(PaymentMethods.CREDIT, 64_000, 0, null, null, "", 0, 0, sym))
        assertEquals("Luis no tiene crédito aprobado. Ponle un límite de crédito en su ficha.", Delivery.chargeProblem(PaymentMethods.CREDIT, 64_000, 0, null, 1, "Luis", 0, 0, sym))
        assertEquals("Pasa el límite de crédito de Luis: debe RD$4,500.00 y su límite es RD$5,000.00",
            Delivery.chargeProblem(PaymentMethods.CREDIT, 64_000, 0, CourierRules(canCredit = true), 1, "Luis", 500_000, 450_000, sym))
        assertNull(Delivery.chargeProblem(PaymentMethods.CREDIT, 50_000, 0, CourierRules(canCredit = true), 1, "Luis", 500_000, 450_000, sym))
        assertEquals("Elige cómo pagó", Delivery.chargeProblem("Cheque", 1, 0, null, null, "", 0, 0, sym))
    }

    @Test
    fun cuadreDelMensajero() {
        val rows = listOf(
            Delivery.DeliveryRow(1, PaymentMethods.CASH, 780_000, 10_000), Delivery.DeliveryRow(2, PaymentMethods.CASH, 506_000, 10_000),
            Delivery.DeliveryRow(3, PaymentMethods.CARD, 345_000, 15_000), Delivery.DeliveryRow(4, PaymentMethods.TRANSFER, 198_000, 10_000),
            Delivery.DeliveryRow(5, PaymentMethods.CREDIT, 64_000, 10_000),
        )
        val pending = rows.filter { it.method == PaymentMethods.CASH }
        val c = Delivery.cuadre(rows, pending, CourierRules(fee = 10_000), pendingTransfers = 1)
        assertEquals(5, c.count)
        assertEquals(1_286_000, c.cash); assertEquals(345_000, c.card); assertEquals(198_000, c.transfer); assertEquals(64_000, c.credit)
        assertEquals(50_000, c.fees) // 5 × RD$100
        assertEquals(1_286_000, c.inHand); assertEquals(listOf(1L, 2L), c.pendingIds); assertEquals(1, c.transferPending)
        // Por zona: gana lo que se cobró de envío en cada pedido.
        assertEquals(55_000, Delivery.cuadre(rows, emptyList(), CourierRules(byZone = true)).fees)
        // Lo que ya entregó en la caja no está en su mano.
        assertEquals(0, Delivery.cuadre(rows, emptyList(), CourierRules()).inHand)
    }

    @Test
    fun ubicacionSoloMientrasVaEnCaminoYLosEnlaces() {
        assertTrue(Delivery.sendsLocation(true, DeliveryStatus.OUT))
        assertFalse(Delivery.sendsLocation(false, DeliveryStatus.OUT))
        for (s in listOf(DeliveryStatus.NEW, DeliveryStatus.PREP, DeliveryStatus.DONE, DeliveryStatus.BACK, DeliveryStatus.VOID)) assertFalse(Delivery.sendsLocation(true, s))
        assertEquals("https://www.google.com/maps/search/?api=1&query=18.486100,-69.931200", Delivery.whereUrl(18.4861, -69.9312))
        assertEquals("https://www.google.com/maps/search/?api=1&query=Calle%20Duarte%20%238%2C%20port%C3%B3n%20negro", Delivery.mapUrl("Calle Duarte #8", "portón negro", ""))
        assertEquals("https://maps.app.goo.gl/abc", Delivery.mapUrl("Calle 5", "", "https://maps.app.goo.gl/abc"))
        assertEquals(18.4861 to -69.9312, Delivery.coordsIn("Mi ubicación: 18.4861,-69.9312"))
        assertEquals(18.48 to -69.93, Delivery.coordsIn("https://www.google.com/maps/@18.480,-69.930,17z"))
        assertNull(Delivery.coordsIn("Calle 5 #12"))
        assertEquals("a 600 m del cliente", Delivery.distanceText(18.4861, -69.9312, "18.4861,-69.9255"))
        assertEquals("tel:8095550142", Delivery.telUrl("809-555-0142"))
        assertNull(Delivery.telUrl("12"))
        assertEquals("hace 1 min", Delivery.ago(0, 90_000)); assertEquals("ahora", Delivery.ago(0, 30_000))
    }

    @Test
    fun permisosRolMensajeroYRed() {
        assertEquals(setOf(Permission.DELIVER), Permissions.defaults(Roles.COURIER))
        assertEquals(setOf(Permission.DELIVER), Permissions.effective(Roles.COURIER, ""))
        assertFalse(Permission.DELIVER in Permissions.defaults(Roles.SELLER))
        assertTrue(Permission.DELIVER in Permissions.defaults(Roles.ADMIN))
        assertEquals("Mensajero (delivery)", Roles.label(Roles.COURIER)); assertEquals("Mensajero", Roles.short(Roles.COURIER))
        assertTrue(Roles.description(Roles.COURIER).startsWith("Solo ve Mis entregas"))
        // Lo que espera en la cola sin internet: salir, cobrar y devolver sí; tomar uno nuevo, recibir el efectivo y la ubicación no.
        assertTrue(OfflineQueue.allowed(Op.ChargeDelivery(1, PaymentMethods.CASH)))
        assertTrue(OfflineQueue.allowed(Op.ReturnDelivery(1, "No estaba")))
        assertTrue(OfflineQueue.allowed(Op.MoveDelivery(1, DeliveryStatus.OUT)))
        assertFalse(OfflineQueue.allowed(Op.SaveDelivery(null, "u", null, "Ana", address = "x", lines = emptyList())))
        assertTrue(OfflineQueue.allowed(Op.SaveDelivery(5, "u", null, "Ana", address = "x", lines = emptyList())))
        assertFalse(OfflineQueue.allowed(Op.HandoverDelivery(1, 100, emptyList())))
        assertFalse(OfflineQueue.allowed(Op.DeliveryLocation(1, 1.0, 1.0, 0)))
        assertEquals(29, NET_LEVEL_DELIVERY); assertTrue(NET_LEVEL >= NET_LEVEL_DELIVERY)
        assertTrue(Delivery.needsNewPrincipal(Op.ChargeDelivery(1, PaymentMethods.CASH)))
        // El mensajero no toma pedidos ni recibe efectivo; la tienda no da fiao sin "Vender a crédito".
        val courier = com.vitrinapos.db.AppUser(9, "Junior", "", Roles.COURIER, 1, 0, "", "", "", "", "", "", 0, "", "", "", "", "", 0, 0.0, 0, "QUINCENAL", "", 1,
            "", "", null, "FIJO", "EFECTIVO", "", "", "", "", "", "", 0, 0, 0, 0, "")
        assertNotNull(OpRules.deny(Op.SaveDelivery(null, "u", null, "Ana", address = "x", lines = emptyList()), courier))
        assertNotNull(OpRules.deny(Op.HandoverDelivery(1, 100, emptyList()), courier))
        assertNull(OpRules.deny(Op.ChargeDelivery(1, PaymentMethods.CASH), courier))
        assertNull(OpRules.deny(Op.MoveDelivery(1, DeliveryStatus.OUT), courier))
        assertNotNull(OpRules.deny(Op.MoveDelivery(1, DeliveryStatus.VOID), courier))
        val cashier = courier.copy(role = Roles.CASHIER)
        assertNotNull(OpRules.deny(Op.ChargeDelivery(1, PaymentMethods.CREDIT), cashier))
        assertNull(OpRules.deny(Op.HandoverDelivery(1, 100, emptyList()), cashier))
    }

    // ---------------- En la base ----------------

    @Test
    fun deNuevoAEntregadoYLaCajaCuadra(): Unit = runBlocking {
        val sh = shop("delivery-flujo")
        val r = sh.r
        r.openCashSession(100_000)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val before = r.expectedCash(session)
        val id = sh.order(changeFor = 300_000, weighPollo = true)
        var d = r.deliveryById(id)!!
        assertEquals(1, d.number); assertEquals(DeliveryStatus.NEW, d.status); assertEquals("María Pérez", d.clientName); assertEquals("8095550142", d.phone)
        // 2 × 590 + 4 lb × 95 (aprox.) + envío 100.
        assertEquals(166_000, d.total)
        r.moveDelivery(id, DeliveryStatus.PREP)
        assertEquals("Ana", r.deliveryById(id)!!.preparedBy)
        // Sin pesar no sale.
        assertFailsWith<RuleException> { r.moveDelivery(id, DeliveryStatus.OUT) }.also { assertTrue(it.message!!.contains("Falta pesar: Pollo entero"), it.message) }
        r.weighDelivery(id, mapOf(1 to 4.2))
        d = r.deliveryById(id)!!
        assertEquals("", d.weigh); assertEquals(167_900, d.total)
        r.moveDelivery(id, DeliveryStatus.OUT)
        d = r.deliveryById(id)!!
        assertEquals(DeliveryStatus.OUT, d.status); assertEquals(sh.junior, d.courierId); assertNotNull(d.outAt)
        val stockBefore = r.db.productQueries.selectById(sh.arroz).executeAsOne().stock
        // El mensajero cobra en efectivo: le dieron RD$2,000.
        r.asUser(sh.junior)
        val saleId = r.chargeDelivery(id, PaymentMethods.CASH, received = 200_000)
        r.asUser(sh.admin)
        d = r.deliveryById(id)!!
        assertEquals(DeliveryStatus.DONE, d.status); assertEquals(PaymentMethods.CASH, d.method); assertEquals(167_900, d.paid); assertEquals(saleId, d.saleId)
        val sale = r.db.saleQueries.selectById(saleId).executeAsOne()
        assertEquals(167_900, sale.total); assertEquals(Delivery.saleDevice(sh.junior), sale.deviceId); assertEquals(32_100, sale.changeDue)
        val items = r.db.saleQueries.itemsBySale(saleId).executeAsList()
        assertEquals(listOf("Arroz Selecto 10 lb", "Pollo entero", "Envío Los Mina"), items.map { it.name })
        // La existencia bajó al entregar (el envío no tiene existencia).
        assertEquals(stockBefore - 2.0, r.db.productQueries.selectById(sh.arroz).executeAsOne().stock)
        // El efectivo está en la mano del mensajero: la caja no lo cuenta todavía.
        assertEquals(before, r.expectedCash(session))
        val c = r.courierCuadre(sh.junior)
        assertEquals(1, c.count); assertEquals(167_900, c.cash); assertEquals(167_900, c.inHand); assertEquals(listOf(id), c.pendingIds)
        // Lo que se ve debe ser lo que tiene.
        assertFailsWith<RuleException> { r.handoverDelivery(sh.junior, 100_000, c.pendingIds) }
        r.handoverDelivery(sh.junior, 167_900, c.pendingIds)
        assertEquals(before + 167_900, r.expectedCash(session))
        val move = r.db.cashSessionQueries.movesBySession(session.id).executeAsList().last()
        assertEquals(CashMoveType.IN, move.type); assertEquals(Delivery.CASH_REF, move.ref); assertTrue(move.note.startsWith("Efectivo de delivery · Junior Batista · 1 pedido"), move.note)
        assertEquals(0, r.courierCuadre(sh.junior).inHand)
        assertNotNull(r.deliveryById(id)!!.handoverId)
        assertFailsWith<RuleException> { r.handoverDelivery(sh.junior, 167_900, c.pendingIds) }
        // El resumen de la caja: la entrada está en las entradas y lo esperado cuadra.
        val sum = r.cashSummary(session)
        assertEquals(167_900, sum.ins); assertEquals(sum.expected, r.expectedCash(session))
        r.close()
    }

    @Test
    fun tarjetaTransferenciaYFiao(): Unit = runBlocking {
        val sh = shop("delivery-formas")
        val r = sh.r
        // Tarjeta: el mensajero sin permiso no puede.
        val card = sh.order(DeliveryPay.CARD)
        r.moveDelivery(card, DeliveryStatus.OUT)
        r.saveCourier(sh.junior, CourierRules(fee = 10_000, canCard = false))
        r.asUser(sh.junior)
        assertFailsWith<RuleException> { r.chargeDelivery(card, PaymentMethods.CARD) }
        r.asUser(sh.admin)
        r.saveCourier(sh.junior, CourierRules(fee = 10_000, canCard = true))
        r.asUser(sh.junior)
        val cardSale = r.chargeDelivery(card, PaymentMethods.CARD, cardAuth = "123456", cardLast4 = "4321")
        val pay = r.db.bankQueries.paysBySale(cardSale).executeAsList().single()
        assertEquals(PaymentMethods.CARD, pay.method); assertEquals("Aprob. 123456 · **4321", pay.ref)
        r.asUser(sh.admin)
        // Ya pagó por transferencia: al entregarlo, la venta lleva la transferencia por confirmar.
        val bank = r.saveBankAccount(null, com.vitrinapos.data.Banks.BANK, "Banreservas", "Corriente", "1234", 0, true, true)
        val paid = sh.order(DeliveryPay.PAID)
        r.moveDelivery(paid, DeliveryStatus.OUT)
        val trSale = r.chargeDelivery(paid, PaymentMethods.CASH)
        val tr = r.db.bankQueries.paysBySale(trSale).executeAsList().single()
        assertEquals(PaymentMethods.TRANSFER, tr.method); assertEquals(com.vitrinapos.data.Banks.PENDING, tr.status); assertEquals(bank, tr.accountId)
        assertEquals(1, r.courierCuadre(sh.junior).transferPending)
        // Fiao: solo con crédito y dentro del límite (al tomarlo y al cobrarlo).
        assertFailsWith<RuleException> { sh.order(DeliveryPay.CREDIT) }.also { assertTrue(it.message!!.contains("no tiene crédito aprobado"), it.message) }
        r.db.clientQueries.setCreditLimit(200_000, sh.maria)
        val credit = sh.order(DeliveryPay.CREDIT)
        r.moveDelivery(credit, DeliveryStatus.OUT)
        r.asUser(sh.junior)
        assertFailsWith<RuleException> { r.chargeDelivery(credit, PaymentMethods.CREDIT) }.also { assertTrue(it.message!!.contains("permiso para dar fiao"), it.message) }
        r.asUser(sh.admin)
        r.saveCourier(sh.junior, CourierRules(fee = 10_000, canCard = true, canCredit = true))
        r.db.clientQueries.setCreditLimit(100_000, sh.maria)
        r.asUser(sh.junior)
        assertFailsWith<RuleException> { r.chargeDelivery(credit, PaymentMethods.CREDIT) }.also { assertTrue(it.message!!.contains("Pasa el límite de crédito"), it.message) }
        r.asUser(sh.admin)
        r.db.clientQueries.setCreditLimit(500_000, sh.maria)
        r.asUser(sh.junior)
        val fiao = r.chargeDelivery(credit, PaymentMethods.CREDIT)
        r.asUser(sh.admin)
        assertEquals(r.deliveryById(credit)!!.total, r.db.saleQueries.selectById(fiao).executeAsOne().balance)
        val c = r.courierCuadre(sh.junior)
        assertEquals(3, c.count); assertEquals(0, c.inHand); assertEquals(30_000, c.fees)
        r.close()
    }

    @Test
    fun noLoRecibioYElMensajeroSoloLoSuyo(): Unit = runBlocking {
        val sh = shop("delivery-devolver")
        val r = sh.r
        val otro = r.saveUser(null, "Pedro Mensajero", "9999", Roles.COURIER, true)
        val id = sh.order()
        val stock = r.db.productQueries.selectById(sh.arroz).executeAsOne().stock
        // El mensajero sale con lo suyo ("Salir con este"); otro mensajero no puede.
        r.asUser(otro)
        assertFailsWith<RuleException> { r.moveDelivery(id, DeliveryStatus.OUT) }
        r.asUser(sh.junior)
        r.moveDelivery(id, DeliveryStatus.OUT)
        assertFailsWith<RuleException> { r.returnDelivery(id, "  ") }
        r.returnDelivery(id, "No estaba en la casa")
        r.asUser(sh.admin)
        val d = r.deliveryById(id)!!
        assertEquals(DeliveryStatus.BACK, d.status); assertEquals("No estaba en la casa", d.returnReason); assertNull(d.saleId)
        // No hubo venta: la existencia no se tocó.
        assertEquals(stock, r.db.productQueries.selectById(sh.arroz).executeAsOne().stock)
        assertEquals(0, r.db.saleQueries.selectRecent(10).executeAsList().size)
        r.moveDelivery(id, DeliveryStatus.NEW)
        assertEquals(DeliveryStatus.NEW, r.deliveryById(id)!!.status)
        r.moveDelivery(id, DeliveryStatus.VOID, reason = "El cliente canceló")
        assertEquals(DeliveryStatus.VOID, r.deliveryById(id)!!.status)
        assertFailsWith<RuleException> { r.chargeDelivery(id, PaymentMethods.CASH) }
        r.close()
    }

    @Test
    fun laUbicacionSoloConElPermisoYEnCamino(): Unit = runBlocking {
        val sh = shop("delivery-ubicacion")
        val r = sh.r
        val id = sh.order()
        r.asUser(sh.junior)
        r.sendDeliveryLocation(id, 18.48, -69.93)
        assertNull(r.deliveryById(id)!!.lat) // todavía no ha salido (y el permiso está apagado)
        r.moveDelivery(id, DeliveryStatus.OUT)
        r.sendDeliveryLocation(id, 18.48, -69.93)
        assertNull(r.deliveryById(id)!!.lat) // "Ver su ubicación en el mapa" apagado de entrada
        r.asUser(sh.admin)
        r.saveCourier(sh.junior, CourierRules(shareLocation = true))
        r.asUser(sh.junior)
        r.sendDeliveryLocation(id, 18.48, -69.93)
        val d = r.deliveryById(id)!!
        assertEquals(18.48, d.lat); assertEquals(-69.93, d.lng); assertNotNull(d.locAt)
        // Al entregarlo se deja de guardar (y se borra la última).
        r.chargeDelivery(id, PaymentMethods.CASH)
        assertNull(r.deliveryById(id)!!.lat)
        r.sendDeliveryLocation(id, 18.5, -69.9)
        assertNull(r.deliveryById(id)!!.lat)
        r.close()
    }

    @Test
    fun conItbisElEnvioVaComoServicio(): Unit = runBlocking {
        val sh = shop("delivery-itbis", tax = 18.0)
        val r = sh.r
        r.saveSettings(r.currentSettings().copy(pricesIncludeTax = true))
        val id = sh.order()
        r.moveDelivery(id, DeliveryStatus.OUT)
        val saleId = r.chargeDelivery(id, PaymentMethods.CASH)
        val items = r.db.saleQueries.itemsBySale(saleId).executeAsList()
        val fee = items.single { it.name == "Envío Los Mina" }
        assertEquals(1L, fee.taxable); assertEquals(10_000, fee.price); assertNull(fee.productId)
        r.close()
    }

    @Test
    fun tipoDeNegocioLoEnciende() {
        val s = AppSettings()
        assertTrue(com.vitrinapos.data.BusinessType.COLMADO.apply(s).modDelivery)
        assertTrue(com.vitrinapos.data.BusinessType.SUPER.apply(s).modDelivery)
        assertFalse(com.vitrinapos.data.BusinessType.HARDWARE.apply(s).modDelivery)
        assertFalse(AppSettings().modDelivery)
        val m = AppSettings().copy(modDelivery = true).copy(deliveryFee = 15_000, deliveryZones = "A:1", deliveryFeeTaxable = false).toMap()
        val back = AppSettings.fromMap(m)
        assertTrue(back.modDelivery); assertEquals(15_000, back.deliveryFee); assertEquals("A:1", back.deliveryZones); assertFalse(back.deliveryFeeTaxable)
        assertEquals(Time.startOfDay(0), Time.startOfDay(0))
    }
}
