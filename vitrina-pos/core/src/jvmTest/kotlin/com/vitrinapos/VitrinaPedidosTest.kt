package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.Time
import com.vitrinapos.data.acceptShopOrder
import com.vitrinapos.data.blockShopPhone
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.rejectShopOrder
import com.vitrinapos.data.savePromo
import com.vitrinapos.data.setShopItems
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.shopPhoneHistory
import com.vitrinapos.data.shopCustomerHistory
import com.vitrinapos.data.shopProducts
import com.vitrinapos.data.shopQuote
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SHOP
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
 * Vitrina Pedidos (81): el carrito de la página calculado como lo cobra la caja (ofertas, promociones, envío por zona,
 * envío gratis y mínimo), el pedido que entra como pedido a domicilio (📱 Vitrina Pedidos), aceptar y rechazar, las reglas
 * contra abusos (cerrado, bloqueado, teléfono nuevo, sin existencia) y que al entregarlo se cobra igual que lo calculado.
 */
class VitrinaPedidosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private val allDay = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, eta = "40-60", zoneTimes = mapOf("Alma Rosa" to "60-80"))

    private class Super(val r: Repository, val arroz: Long, val aceite: Long, val malta: Long, val pollo: Long, val agotado: Long, val junior: Long)

    private suspend fun shop(name: String, c: ShopConfig = allDay, tax: Double = 0.0): Super {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(taxRate = tax, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina", modDelivery = true).copy(
            deliveryFee = 10_000, deliveryZones = Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Alma Rosa", 20_000))),
            shopConfig = Shop.encode(c)).copy(bookingSlug = "super-la-esquina"))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val junior = r.saveUser(null, "Junior Batista", "5678", Roles.COURIER, true)
        fun p(n: String, code: String, price: Long, stock: Double, unit: String = "und") = ProductDraft(null, n, code, null, null, price / 2, price, stock, 0.0, unit, false, true, null, "")
        val arroz = r.saveProduct(p("Arroz Selecto 10 lb", "ARZ", 59_000, 50.0))
        val aceite = r.saveProduct(p("Aceite Crisol 1 gl", "ACE", 76_000, 20.0))
        val malta = r.saveProduct(p("Malta Morena 12 oz", "MAL", 4_500, 100.0))
        val pollo = r.saveProduct(p("Pollo entero", "POL", 9_500, 40.0, "lb"))
        val agotado = r.saveProduct(p("Leche Rica 1 L", "LEC", 9_500, 0.0))
        // Aceite en oferta (RD$695) y la malta "lleva 3, paga 2".
        r.db.productQueries.setOffer(69_500, "", aceite)
        r.savePromo(PromoDraft(name = "Malta 3x2", kind = Promotions.XY, productIds = listOf(malta), buy = 3, pay = 2))
        return Super(r, arroz, aceite, malta, pollo, agotado, junior)
    }

    private val cart get() = listOf<Pair<(Super) -> Long, Double>>({ s: Super -> s.arroz } to 2.0, { s: Super -> s.aceite } to 1.0, { s: Super -> s.malta } to 3.0, { s: Super -> s.pollo } to 4.0)
    private fun Super.items() = cart.map { (f, q) -> ShopItemReq(f(this), q) }

    private fun order(s: Super, phone: String = "809-555-0142", pay: String = Shop.PAY_CASH, zone: String = "Los Mina", items: List<ShopItemReq> = s.items(), photo: String = "") =
        Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() }, items, "María Pérez", phone, "Calle 5 #12, Los Mina", "Casa verde, frente al colmado",
            zone = zone, pay = pay, changeFor = 300_000, ifMissing = Shop.SWAP, note = "El pollo picado en presas", payPhoto = photo)

    // ---------------- El carrito ----------------

    @Test
    fun elCarritoSeCalculaComoEnLaCaja(): Unit = runBlocking {
        val s = shop("cotizar")
        val q = s.r.shopQuote(s.items(), "Los Mina")
        assertEquals(listOf(118_000L, 69_500L, 9_000L, 38_000L), q.lines.map { it.amount })
        assertEquals("Oferta · ahorras RD$65", q.lines[1].label)
        assertEquals("Lleva 3, paga 2 · −RD$45", q.lines[2].label)
        assertTrue(q.lines[3].weighed); assertEquals("", q.lines[3].label)
        assertEquals(245_500, q.products); assertEquals(11_000, q.savings); assertEquals(10_000, q.fee)
        assertEquals(244_500, q.total); assertTrue(q.approx); assertTrue(q.missing.isEmpty())
        // Lo que se pesa queda marcado para pesar al preparar (y nunca se parte en dos).
        assertEquals(listOf(q.saleLines.indexOfFirst { it.productId == s.pollo }), q.weigh)
        assertEquals(4.0, q.saleLines[q.weigh.single()].qty)
        // Las líneas del pedido son las mismas que cobraría la caja: el mismo cálculo de promociones y el mismo total.
        val total = Delivery.total(q.saleLines, q.fee, "Los Mina", s.r.currentSettings())
        assertEquals(q.total, total)
        assertEquals(4_500, Promotions.usesOf(q.saleLines).values.sum())
        // Otra zona: otro envío y otro tiempo.
        assertEquals(20_000, s.r.shopQuote(s.items(), "Alma Rosa").fee)
        assertEquals("60–80 min", Shop.eta(Shop.config(s.r.currentSettings()), "Alma Rosa"))
        // Sin existencia o que no existe: no se puede pedir.
        val miss = s.r.shopQuote(s.items() + ShopItemReq(s.agotado, 1.0) + ShopItemReq(9_999, 1.0), "Los Mina")
        assertEquals(listOf("Leche Rica 1 L", "Un producto"), miss.missing)
    }

    @Test
    fun conITBISAparteYEnvioGratisYMinimo(): Unit = runBlocking {
        val s = shop("itbis", allDay.copy(minimum = 50_000, freeFrom = 200_000), tax = 18.0)
        s.r.saveSettings(s.r.currentSettings().copy(pricesIncludeTax = false))
        val small = s.r.shopQuote(listOf(ShopItemReq(s.malta, 2.0)), "Los Mina")
        assertEquals(41_000, small.shortOfMinimum)
        // 2 × 45 = 90 (exento) + envío 100 + ITBIS 18 % del envío (el envío lleva ITBIS).
        assertEquals(20_800, small.total); assertEquals(1_800, small.taxAdded)
        val big = s.r.shopQuote(s.items(), "Los Mina")
        assertTrue(big.freeShipping); assertEquals(0, big.fee); assertEquals(0, big.shortOfMinimum)
    }

    @Test
    fun ajusteHorarioYTiempo() {
        val c = ShopConfig(on = true, hours = listOf("7:00 am-9:00 pm", "07:00-21:00", "07:00-21:00", "07:00-21:00", "07:00-21:00", "07:00-21:00", "8:00 am - 1:00 pm"),
            eta = "40 a 60", busy = true, zoneTimes = mapOf(" Los Mina " to "30-45"))
        val clean = Shop.parse(Shop.encode(c))
        assertEquals("07:00-21:00", clean.hours[0]); assertEquals("08:00-13:00", clean.hours[6]); assertEquals("40-60", clean.eta)
        assertEquals("50–65 min", Shop.eta(clean, "los mina"))
        assertEquals("60–80 min", Shop.eta(clean, ""))
        assertEquals("Lunes a sábado 7:00 a. m. – 9:00 p. m. · Domingo 8:00 a. m. – 1:00 p. m.", Shop.hoursSummary(clean))
        // Lunes 21 de diciembre de 2026 a las 10:00 a. m. y a las 10:00 p. m.
        val monday10 = kotlinx.datetime.LocalDateTime(2026, 12, 21, 10, 0).let { Time.startOfDay(it.date) + 10 * 3_600_000L }
        assertTrue(Shop.openNow(clean, monday10))
        assertEquals("Abierto hasta 9:00 p. m.", Shop.openText(clean, monday10))
        assertFalse(Shop.openNow(clean, monday10 + 12 * 3_600_000L))
        assertEquals("Cerrado · abre mañana 7:00 a. m.", Shop.openText(clean, monday10 + 12 * 3_600_000L))
        assertNotNull(Shop.problem(clean.copy(cash = false, card = false)))
        assertNotNull(Shop.problem(clean.copy(transfer = true)))
        assertNull(Shop.problem(clean))
        assertEquals(420 to 1260, Shop.range("7:00 a. m. – 9:00 p. m."))
        assertEquals(480 to 780, Shop.range("8 am a 1 pm"))
        assertEquals("8095550142", Shop.phoneKey("+1 (809) 555-0142"))
        assertEquals("María", Shop.firstName("  María Pérez"))
        assertEquals("3er pedido", Shop.nth(3))
        assertEquals("https://reservas.vitrinapos.com/t/super", Shop.link("https://reservas.vitrinapos.com", "super"))
        assertEquals("https://api.vitrinapos.com/t/super", Shop.link("https://api.vitrinapos.com/reservas", "super"))
        val code = Shop.newCode { (Math.random() * it).toInt() }
        assertTrue(Shop.validCode(code)); assertFalse(Shop.validCode("abc"))
    }

    // ---------------- El pedido ----------------

    @Test
    fun elPedidoEntraComoPedidoADomicilioYSeCobraIgual(): Unit = runBlocking {
        val s = shop("pedido")
        val q = s.r.shopQuote(s.items(), "Los Mina")
        val id = s.r.placeShopOrder(order(s))
        val d = s.r.deliveryById(id)!!
        assertEquals(DeliveryOrigin.APP, d.origin); assertEquals(DeliveryStatus.NEW, d.status); assertEquals(Shop.DEVICE, d.deviceId)
        assertEquals(q.total, d.total); assertEquals(10_000, d.fee); assertEquals("Los Mina", d.zone); assertEquals(DeliveryPay.CASH, d.pay)
        assertEquals(300_000, d.changeFor); assertEquals("El pollo picado en presas", d.note)
        val o = s.r.shopOrderOf(id)!!
        assertEquals(Shop.SWAP, o.ifMissing); assertEquals("8095550142", o.phoneKey); assertEquals(11_000, o.savings); assertNull(o.acceptedAt)
        // Repetido (la página lo mandó dos veces): el mismo pedido.
        assertEquals(id, s.r.placeShopOrder(order(s).copy(code = o.code)))
        assertEquals(1 to false, s.r.shopPhoneHistory("8095550142"))
        // Aceptar: pasa a Preparando con el tiempo.
        s.r.acceptShopOrder(id, "40-60")
        assertEquals(DeliveryStatus.PREP, s.r.deliveryById(id)!!.status)
        assertEquals("40–60 min", s.r.shopOrderOf(id)!!.eta); assertNotNull(s.r.shopOrderOf(id)!!.acceptedAt)
        // Pesar, salir y cobrar: la venta es la misma cuenta, con la promoción anotada.
        s.r.weighDelivery(id, mapOf(Delivery.parseWeigh(d.weigh).single() to 4.2))
        s.r.moveDelivery(id, DeliveryStatus.OUT, s.junior)
        val saleId = s.r.chargeDelivery(id, PaymentMethods.CASH, received = 300_000)
        val sale = s.r.db.saleQueries.selectById(saleId).executeAsOne()
        val done = s.r.deliveryById(id)!!
        assertEquals(DeliveryStatus.DONE, done.status); assertEquals(done.total, sale.total)
        assertEquals(1, s.r.db.promoQueries.usesOfSale(saleId).executeAsList().size)
        assertEquals(1 to true, s.r.shopPhoneHistory("8095550142"))
        // Rechazar uno que ya se entregó no se puede.
        assertFailsWith<RuleException> { s.r.rejectShopOrder(id, "Estamos cerrando") }
    }

    @Test
    fun cuentasDeClientesFase2(): Unit = runBlocking {
        val s = shop("cuentas", allDay.copy(guest = false))
        val noWeigh = listOf(ShopItemReq(s.arroz, 2.0), ShopItemReq(s.malta, 3.0))
        // "Pedir sin cuenta" apagado: sin cuenta no se puede.
        val e0 = assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, items = noWeigh)) }
        assertEquals(Shop.ACCOUNT_NEEDED, e0.message)
        // Con la cuenta (correo confirmado): entra con la cuenta y "verificado".
        val id = s.r.placeShopOrder(order(s, items = noWeigh).copy(customerId = 7, verified = true))
        val o = s.r.shopOrderOf(id)!!
        assertEquals(7L, o.customerId); assertEquals(1L, o.verified)
        assertEquals(Shop.Who(1, false, true), s.r.shopCustomerHistory(o))
        assertEquals("María Pérez · 809-555-0142 · 1er pedido · cliente verificado ✓", Shop.whoText("María Pérez", "809-555-0142", s.r.shopCustomerHistory(o)))
        // La cuenta cuenta para "un solo pedido abierto" aunque pida con otro número.
        val e1 = assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, phone = "829-555-0001", items = noWeigh).copy(customerId = 7, verified = true)) }
        assertTrue(e1.message!!.contains("Ya tienes un pedido abierto"), e1.message)
        // Recibió su primer pedido: la cuenta verificada ya no es nueva (puede pedir otra vez, también con otro número).
        s.r.moveDelivery(id, DeliveryStatus.OUT, s.junior)
        s.r.chargeDelivery(id, PaymentMethods.CASH, received = 300_000)
        val id2 = s.r.placeShopOrder(order(s, phone = "829-555-0001", items = noWeigh).copy(customerId = 7, verified = true))
        val id3 = s.r.placeShopOrder(order(s, phone = "829-555-0001", items = noWeigh).copy(customerId = 7, verified = true))
        val w = s.r.shopCustomerHistory(s.r.shopOrderOf(id3)!!)
        assertEquals(3, w.orders); assertTrue(w.known); assertTrue(w.verified)
        assertEquals("3er pedido", Shop.nth(w.orders))
        // Sin verificar, la cuenta que ya recibió no cuenta como conocida (solo el teléfono).
        assertFalse(Shop.knownCustomer(emptyList(), listOf(Shop.Past(1, DeliveryStatus.DONE, DeliveryPay.CASH)), false, false))
        assertEquals(1, Shop.openUnpaid(listOf(Shop.Past(1, DeliveryStatus.NEW, DeliveryPay.CASH)), listOf(Shop.Past(1, DeliveryStatus.NEW, DeliveryPay.CASH))))
        // Bloquear el teléfono de un pedido con cuenta bloquea también la cuenta (aunque pida con otro número).
        s.r.blockShopPhone("829-555-0001", true, "María Pérez", "Pedido", customerId = 7)
        assertTrue(Shop.needsCustomersPrincipal(Op.BlockShopPhone("8295550001", true, customerId = 7)))
        assertFalse(Shop.needsCustomersPrincipal(Op.BlockShopPhone("8295550001", true)))
        val e2 = assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, phone = "849-555-0002", items = noWeigh).copy(customerId = 7, verified = true)) }
        assertTrue(e2.message!!.contains("esta cuenta"), e2.message)
        // Desbloquear el teléfono quita también el bloqueo de la cuenta.
        s.r.blockShopPhone("829-555-0001", false)
        listOf(id2, id3).forEach { s.r.rejectShopOrder(it, "Prueba") }
        s.r.placeShopOrder(order(s, phone = "849-555-0002", items = noWeigh).copy(customerId = 7, verified = true))
        assertEquals(31, com.vitrinapos.net.NET_LEVEL_CUSTOMERS); assertTrue(NET_LEVEL >= com.vitrinapos.net.NET_LEVEL_CUSTOMERS)
    }

    @Test
    fun aceptarSoloRechazarYReglasContraAbusos(): Unit = runBlocking {
        val s = shop("reglas", allDay.copy(autoAccept = true, minimum = 20_000))
        // Aceptar pedidos solo: entra en Preparando, aceptado.
        val id = s.r.placeShopOrder(order(s))
        assertEquals(DeliveryStatus.PREP, s.r.deliveryById(id)!!.status)
        assertNotNull(s.r.shopOrderOf(id)!!.acceptedAt)
        // Un teléfono nuevo: un solo pedido abierto que paga al recibir.
        val e1 = assertFailsWith<RuleException> { s.r.placeShopOrder(order(s)) }
        assertTrue(e1.message!!.contains("Ya tienes un pedido abierto"), e1.message)
        // Rechazar: se anula con el motivo (lo ve el cliente) y ya puede volver a pedir.
        s.r.rejectShopOrder(id, "No llegamos a esa zona")
        assertEquals(DeliveryStatus.VOID, s.r.deliveryById(id)!!.status)
        assertEquals("No llegamos a esa zona", s.r.shopOrderOf(id)!!.rejectReason)
        s.r.placeShopOrder(order(s))
        // Mínimo, zona, forma de pago, sin existencia y sin foto de la transferencia.
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550001", items = listOf(ShopItemReq(s.malta, 1.0)))) }.message!!.contains("mínimo"))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550002", zone = "Marte")) }.message!!.contains("sector"))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550003", pay = Shop.PAY_TRANSFER)) }.message!!.contains("forma de pago"))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550004", items = s.items() + ShopItemReq(s.agotado, 1.0))) }.message!!.contains("Ya no hay: Leche Rica"))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "12345")) }.message!!.contains("teléfono"))
        // Bloqueado: no puede pedir; desbloqueado, sí.
        s.r.blockShopPhone("829-555-0005", true, "Pedro", "No recibió")
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550005")) }.message!!.contains("no está recibiendo pedidos de este número"))
        s.r.blockShopPhone("8295550005", false)
        s.r.placeShopOrder(order(s, "8295550005"))
        // Cerrado (hoy sin horario) o apagado: no se recibe.
        val today = Time.local(Time.now()).date.dayOfWeek.ordinal
        s.r.saveSettings(s.r.currentSettings().copy(shopConfig = Shop.encode(allDay.copy(hours = allDay.hours.mapIndexed { i, h -> if (i == today) "" else h }))))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550006")) }.message!!.contains("cerrado"))
        s.r.saveSettings(s.r.currentSettings().copy(shopConfig = Shop.encode(allDay.copy(on = false))))
        assertTrue(assertFailsWith<RuleException> { s.r.placeShopOrder(order(s, "8295550007")) }.message!!.contains("no está recibiendo pedidos por la app"))
    }

    @Test
    fun transferenciaYProductosMarcados(): Unit = runBlocking {
        val s = shop("transfer", allDay.copy(transfer = true, transferInfo = "Banreservas 960-123456-7 · Súper La Esquina"))
        val id = s.r.placeShopOrder(order(s, pay = Shop.PAY_TRANSFER, photo = "tp_0123456789abcdef0123.jpg"))
        val d = s.r.deliveryById(id)!!
        // La transferencia: "ya pagó", por confirmar en Caja y bancos al entregarlo.
        assertEquals(DeliveryPay.PAID, d.pay); assertEquals(0, d.changeFor)
        assertEquals("tp_0123456789abcdef0123.jpg", s.r.shopOrderOf(id)!!.payPhoto)
        // Con transferencia el límite de teléfonos nuevos no aplica.
        s.r.placeShopOrder(order(s, pay = Shop.PAY_TRANSFER, photo = "tp_0123456789abcdef0124.jpg"))
        // "Solo los que yo marque": solo los marcados; y esconder uno con "todos".
        assertEquals(4, s.r.shopProducts().size)
        s.r.saveSettings(s.r.currentSettings().copy(shopConfig = Shop.encode(Shop.config(s.r.currentSettings()).copy(onlyMarked = true))))
        assertEquals(0, s.r.shopProducts().size)
        s.r.setShopItems(listOf(s.arroz, s.aceite), true)
        assertEquals(listOf("Aceite Crisol 1 gl", "Arroz Selecto 10 lb"), s.r.shopProducts().map { it.name })
        s.r.saveSettings(s.r.currentSettings().copy(shopConfig = Shop.encode(Shop.config(s.r.currentSettings()).copy(onlyMarked = false))))
        s.r.setShopItems(listOf(s.arroz), false)
        assertFalse(s.r.shopProducts().any { it.id == s.arroz })
        assertEquals(listOf("Arroz Selecto 10 lb"), s.r.shopQuote(listOf(ShopItemReq(s.arroz, 1.0)), "Los Mina").missing)
    }

    @Test
    fun permisosColaYRed() {
        val courier = com.vitrinapos.db.AppUser(9, "Junior", "", Roles.COURIER, 1, 0, "", "", "", "", "", "", 0, "", "", "", "", "", 0, 0.0, 0, "QUINCENAL", "", 1,
            "", "", null, "FIJO", "EFECTIVO", "", "", "", "", "", "", 0, 0, 0, 0, "")
        val seller = courier.copy(role = Roles.SELLER)
        val accept = Op.AcceptShopOrder(1, "40-60")
        assertEquals(listOf(Permission.SELL, Permission.ORDER_PREPARE), OpRules.permissionFor(accept))
        assertNull(OpRules.deny(accept, seller))
        assertNotNull(OpRules.deny(accept, courier))
        assertNotNull(OpRules.deny(Op.PlaceShopOrder("X", emptyList(), "", "", ""), seller))
        assertTrue(OfflineQueue.allowed(accept)); assertTrue(OfflineQueue.allowed(Op.RejectShopOrder(1, "x")))
        assertFalse(OfflineQueue.allowed(Op.BlockShopPhone("8095550142", true)))
        assertTrue(Shop.needsNewPrincipal(accept)); assertEquals(30, NET_LEVEL_SHOP); assertTrue(NET_LEVEL >= NET_LEVEL_SHOP)
        assertEquals("📱 Vitrina Pedidos", DeliveryOrigin.label(DeliveryOrigin.APP))
        assertFalse(DeliveryOrigin.APP in DeliveryOrigin.all)
        assertEquals(AppSettings().shopConfig, "")
    }
}
