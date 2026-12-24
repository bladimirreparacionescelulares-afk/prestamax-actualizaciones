package com.vitrinapos

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.ShopPay
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.linkShopCustomer
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.rejectShopOrder
import com.vitrinapos.data.shopCheck
import com.vitrinapos.data.shopLinkOf
import com.vitrinapos.data.shopLinksOfClient
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.shopPointsAvailable
import com.vitrinapos.data.weighDelivery
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_SHOP_PAY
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
 * Vitrina Pedidos, fase 3 (83): el directorio (categorías, sectores, abierto ahora), "Tarjeta ahora" (el pedido entra pagado
 * y la venta lleva el cobro en línea), los puntos (se apartan al pedir, se gastan al cobrar y se sueltan si se rechaza), el
 * fiao de los clientes vinculados y el vínculo de la cuenta con el cliente.
 */
class VitrinaPedidosFase3Test {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private val allDay = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, cardNow = true, cardProvider = Payments.PRACTICE, credit = true)

    private class Super(val r: Repository, val arroz: Long, val malta: Long, val pollo: Long, val maria: Long)

    private suspend fun shop(name: String, c: ShopConfig = allDay): Super {
        val r = Repository(ServerLikePlatform(dir(name)))
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina", modDelivery = true).copy(
            deliveryFee = 10_000, deliveryZones = Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000))), shopConfig = Shop.encode(c),
            loyalty = Loyalty.encode(Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100, minRedeem = 200, expireMonths = 0))).copy(bookingSlug = "super-la-esquina", payPractice = true))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        fun p(n: String, code: String, price: Long, stock: Double, unit: String = "und") = ProductDraft(null, n, code, null, null, price / 2, price, stock, 0.0, unit, false, true, null, "")
        val arroz = r.saveProduct(p("Arroz Selecto 10 lb", "ARZ", 59_000, 50.0))
        val malta = r.saveProduct(p("Malta Morena 12 oz", "MAL", 4_500, 100.0))
        val pollo = r.saveProduct(p("Pollo entero", "POL", 9_500, 40.0, "lb"))
        val maria = r.saveClient(null, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")
        return Super(r, arroz, malta, pollo, maria)
    }

    private fun order(s: Super, pay: String = Shop.PAY_CASH, items: List<ShopItemReq> = listOf(ShopItemReq(s.arroz, 2.0)), customer: Long? = 77, client: Long? = null,
        points: Long = 0, paymentId: Long? = null) =
        Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() }, items, "María Pérez", "809-555-0142", "Calle 5 #12, Los Mina", zone = "Los Mina", pay = pay,
            customerId = customer, verified = true, clientId = client, points = points, paymentId = paymentId)

    // ---------------- Lo que no usa base de datos ----------------

    @Test
    fun directorioSectoresYCategorias() {
        assertEquals("los mina este", ShopPay.norm("  Los  Miná, Este "))
        assertEquals("Los Mina", ShopPay.zoneFor("los mina", listOf("Villa Duarte", "Los Mina")))
        assertEquals("Los Mina", ShopPay.zoneFor("Los Mina Norte", listOf("Los Mina")))
        assertNull(ShopPay.zoneFor("Minas", listOf("Los Mina")))
        assertNull(ShopPay.zoneFor("", listOf("Los Mina")))
        val c = ShopConfig()
        assertEquals(setOf(ShopPay.SUPER, ShopPay.BAKERY), ShopPay.categoriesOf(c, "SUPER", hasRecipes = true))
        assertEquals(setOf(ShopPay.COLMADO), ShopPay.categoriesOf(c, "COLMADO", hasRecipes = false))
        assertEquals(setOf(ShopPay.PHARMACY, ShopPay.BAKERY), ShopPay.categoriesOf(c.copy(category = ShopPay.PHARMACY, bakery = true), "OTHER", false))
        assertTrue(ShopPay.categoriesOf(c, "SPA", false).isEmpty())
        val l = ShopPay.Listing(1, "super-la-esquina", "Súper La Esquina", setOf(ShopPay.SUPER), "Los Mina", listOf("Los Mina", "Villa Duarte"), null, null)
        assertTrue(ShopPay.matches(l, "", "", open = true, openNow = true, sector = "Villa Duarte", productHit = false))
        assertFalse(ShopPay.matches(l, ShopPay.COLMADO, "", true, false, "", false))
        assertFalse(ShopPay.matches(l, "", "", open = false, openNow = true, sector = "", productHit = false))
        assertFalse(ShopPay.matches(l, "", "", true, false, "Alma Rosa", false))
        assertTrue(ShopPay.matches(l, "", "esquina", true, false, "", false))
        assertFalse(ShopPay.matches(l, "", "ferreteria", true, false, "", false))
        assertTrue(ShopPay.matches(l, "", "arroz", true, false, "", productHit = true))
        assertEquals("a 300 m", ShopPay.distanceText(310.0))
        assertEquals("a 1.2 km", ShopPay.distanceText(1_210.0))
        assertEquals("a 12 km", ShopPay.distanceText(12_300.0))
        assertTrue(ShopPay.meters(18.4861, -69.8572, 18.4861, -69.8472) in 1_000.0..1_100.0)
    }

    @Test
    fun puntosFiaoYVinculoSinBase() {
        val cfg = Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100, minRedeem = 200)
        assertEquals(261, ShopPay.pointsToUse(cfg, 261, 233_500))
        assertEquals(250, ShopPay.pointsToUse(cfg, 261, 25_000)) // el total limita: 250 puntos
        assertEquals(0, ShopPay.pointsToUse(cfg, 150, 233_500)) // no llega al mínimo
        assertEquals("Solo tienes 100 puntos disponibles", ShopPay.pointsProblem(cfg, 200, 100, 50_000, "RD$"))
        assertEquals(0, ShopPay.pointsAtCharge(cfg, 261, 150, 100_000)) // gastó puntos en la tienda: ya no llega al mínimo
        assertEquals(220, ShopPay.pointsAtCharge(cfg, 261, 400, 22_000)) // el pedido bajó al pesar
        assertEquals(30, ShopPay.earnPreview(cfg, 300_000, listOf(300_000L to false), 0, Time0))
        val split = ShopPay.Split(233_500, 207_400, 26_100)
        assertEquals(0, split.due); assertEquals(0, split.over)
        assertEquals(1_000, ShopPay.Split(10_000, 0, 9_000).due)
        assertNotNull(ShopPay.creditProblem(false, 500_000, 0, 1_000, "RD$"))
        assertNotNull(ShopPay.creditProblem(true, 0, 0, 1_000, "RD$"))
        assertEquals("Tu fiao disponible es RD$200: el pedido pasa tu límite", ShopPay.creditProblem(true, 500_000, 480_000, 30_000, "RD$"))
        assertNull(ShopPay.creditProblem(true, 500_000, 100_000, 30_000, "RD$"))
        val clients = listOf(ShopPay.ClientRef(1, "María", "809-555-0142", "MARIA@correo.com"), ShopPay.ClientRef(2, "Juan", "8095550142", ""))
        assertEquals(1, ShopPay.autoLink("maria@correo.com", true, clients)?.id)
        assertNull(ShopPay.autoLink("maria@correo.com", false, clients)) // correo sin confirmar: no
        assertNull(ShopPay.autoLink("otro@correo.com", true, clients))
        assertEquals(listOf(1L, 2L), ShopPay.suggest("", "+1 809 555 0142", clients).map { it.id }) // por teléfono: lo confirma el negocio
        assertEquals("María · 809 · m@c.com ✓", ShopPay.accountText("María", "809", "m@c.com", true))
        assertTrue(NET_LEVEL >= NET_LEVEL_SHOP_PAY)
        assertTrue(Shop.needsShopPayPrincipal(Op.LinkShopCustomer(1, 2)))
        assertEquals(listOf(Permission.CLIENTS, Permission.SETTINGS), OpRules.permissionFor(Op.LinkShopCustomer(1, 2)))
        assertEquals(DeliveryPay.ONLINE, Shop.deliveryPay(Shop.PAY_CARD_NOW)); assertEquals(DeliveryPay.CREDIT, Shop.deliveryPay(Shop.PAY_CREDIT))
        assertTrue(DeliveryPay.prepaid(DeliveryPay.ONLINE)); assertFalse(DeliveryPay.ONLINE in DeliveryPay.all)
    }

    private val Time0 = 1_766_300_000_000L // un lunes (sin días dobles)

    // ---------------- Con la base del negocio ----------------

    @Test
    fun vinculoYPuntosApartadosGastadosYSueltos(): Unit = runBlocking {
        val s = shop("f3-puntos")
        val r = s.r
        r.applyLocal(Op.AdjustPoints(s.maria, 500, "Regalo"))
        // Sin vínculo, la cuenta no usa puntos.
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, client = s.maria, points = 261)) }
        r.linkShopCustomer(77, s.maria, "María Pérez", "809-555-0142")
        assertEquals(s.maria, r.shopLinkOf(77)?.clientId)
        assertEquals(1, r.shopLinksOfClient(s.maria).size)
        // Otra cuenta no puede decir que es María.
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, customer = 88, client = s.maria, points = 200)) }
        // Aparta 300 puntos (RD$300): el pedido va al cliente y le quedan 200 disponibles.
        val id = r.placeShopOrder(order(s, client = s.maria, points = 300))
        val d = r.db.deliveryQueries.byId(id).executeAsOne()
        assertEquals(s.maria, d.clientId)
        assertEquals(300, r.shopOrderOf(id)!!.points); assertEquals(30_000, r.shopOrderOf(id)!!.pointsMoney)
        assertEquals(200, r.shopPointsAvailable(s.maria))
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, client = s.maria, points = 300)) }
        // Rechazado: los puntos quedan libres.
        r.rejectShopOrder(id, "Estamos cerrando")
        assertEquals(500, r.shopPointsAvailable(s.maria))
        // Otro pedido con 300 puntos: al cobrarlo se gastan (y gana los de la compra) y el mensajero cobra lo que falta.
        val id2 = r.placeShopOrder(order(s, client = s.maria, points = 300))
        val total = r.db.deliveryQueries.byId(id2).executeAsOne().total
        val sale = r.chargeDelivery(id2, PaymentMethods.CASH, 0)
        val row = r.db.saleQueries.selectById(sale).executeAsOne()
        assertEquals(total, row.total)
        assertEquals(total - 30_000, row.received)
        val moves = r.db.pointMoveQueries.bySale(sale).executeAsList()
        assertEquals(-300, moves.filter { it.kind == Loyalty.USED }.sumOf { it.points })
        assertTrue(moves.any { it.kind == Loyalty.EARNED })
        assertEquals(200 + moves.filter { it.kind == Loyalty.EARNED }.sumOf { it.points }, r.shopPointsAvailable(s.maria))
        // Desvincular: ya no usa puntos.
        r.linkShopCustomer(77, null)
        assertNull(r.shopLinkOf(77))
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, client = s.maria, points = 200)) }
    }

    @Test
    fun fiaoDeClientesVinculados(): Unit = runBlocking {
        val s = shop("f3-fiao")
        val r = s.r
        // Sin vínculo no hay fiao.
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, pay = Shop.PAY_CREDIT)) }
        r.linkShopCustomer(77, s.maria)
        // Sin crédito aprobado, tampoco.
        val noCredit = assertFailsWith<RuleException> { r.placeShopOrder(order(s, pay = Shop.PAY_CREDIT, client = s.maria)) }
        assertTrue("fiao" in noCredit.message!!, noCredit.message)
        r.setCreditLimit(r.db.clientQueries.selectById(s.maria).executeAsOne(), 150_000)
        // Pasa el límite (2 arroces + envío = RD$1,280): no.
        val over = assertFailsWith<RuleException> { r.placeShopOrder(order(s, pay = Shop.PAY_CREDIT, client = s.maria, items = listOf(ShopItemReq(s.arroz, 3.0)))) }
        assertTrue("límite" in over.message!!, over.message)
        // Puntos con fiao: no.
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, pay = Shop.PAY_CREDIT, client = s.maria, points = 200)) }
        val id = r.placeShopOrder(order(s, pay = Shop.PAY_CREDIT, client = s.maria))
        val d = r.db.deliveryQueries.byId(id).executeAsOne()
        assertEquals(DeliveryPay.CREDIT, d.pay); assertEquals(s.maria, d.clientId)
        val sale = r.chargeDelivery(id, PaymentMethods.CREDIT)
        assertEquals(d.total, r.db.saleQueries.selectById(sale).executeAsOne().balance)
    }

    @Test
    fun tarjetaAhoraElPedidoEntraPagadoYLaVentaLlevaElCobro(): Unit = runBlocking {
        val s = shop("f3-tarjeta")
        val r = s.r
        val op = order(s, pay = Shop.PAY_CARD_NOW)
        // Lo que se pesa no se paga con "Tarjeta ahora".
        val weighed = assertFailsWith<RuleException> { r.shopCheck(order(s, pay = Shop.PAY_CARD_NOW, items = listOf(ShopItemReq(s.pollo, 3.0)))) }
        assertEquals(ShopPay.WEIGHED_TEXT, weighed.message)
        // Sin pagar, el pedido no entra.
        assertFailsWith<RuleException> { r.placeShopOrder(op) }
        val k = r.shopCheck(op)
        assertEquals(128_000, k.due)
        // El cobro en línea (práctica) aprobado: el pedido entra Nuevo y pagado.
        fun pay(amount: Long): Long {
            val pid = r.applyLocal(Op.StartPayment(Payments.SHOP, Payments.PRACTICE, Payments.PRACTICE, "V" + System.nanoTime(), clientName = "María", concept = "Pedido Vitrina Pedidos · ${op.code}", amount = amount))
                .toString().trim('"').toLong()
            r.applyLocal(Op.SetPaymentResult(pid, Payments.APPROVED, "PR1234", "Visa ••1111"))
            return pid
        }
        // Un cobro por otro monto no vale.
        assertFailsWith<RuleException> { r.placeShopOrder(op.copy(paymentId = pay(100_000))) }
        val pid = pay(k.due)
        val id = r.placeShopOrder(op.copy(paymentId = pid))
        val d = r.db.deliveryQueries.byId(id).executeAsOne()
        assertEquals(DeliveryStatus.NEW, d.status); assertEquals(DeliveryPay.ONLINE, d.pay)
        assertEquals("Pagado · tarjeta", Delivery.pill(d.status, d.pay, "", d.total, "RD$").first)
        assertEquals(pid, r.shopOrderOf(id)!!.paymentId)
        // El mismo cobro no sirve para otro pedido.
        assertFailsWith<RuleException> { r.placeShopOrder(order(s, pay = Shop.PAY_CARD_NOW, paymentId = pid)) }
        // No se puede bajar el total de un pedido pagado.
        assertFailsWith<RuleException> {
            r.applyLocal(Op.SaveDelivery(d.id, d.uid, null, d.clientName, d.phone, d.address, zone = d.zone, lines = Delivery.items(d.items).map { it.copy(qty = 1.0) },
                fee = d.fee, pay = DeliveryPay.ONLINE))
        }
        // Al entregarlo: la venta va con tarjeta, con el cobro en línea (como los depósitos de las reservas), sin cobrar nada.
        val sale = r.chargeDelivery(id, PaymentMethods.CASH, 0)
        val row = r.db.saleQueries.selectById(sale).executeAsOne()
        assertEquals(PaymentMethods.CARD, row.paymentMethod); assertEquals(d.total, row.total)
        assertEquals(sale, r.db.paymentQueries.byId(pid).executeAsOne().saleId)
        assertEquals(0, r.db.saleQueries.selectById(sale).executeAsOne().balance)
    }

    @Test
    fun tarjetaAhoraConPuntosYLoQueSePesaAlRecibir(): Unit = runBlocking {
        val s = shop("f3-tarjeta-puntos")
        val r = s.r
        r.applyLocal(Op.AdjustPoints(s.maria, 300, "Regalo"))
        r.linkShopCustomer(77, s.maria)
        val op = order(s, pay = Shop.PAY_CARD_NOW, client = s.maria, points = 300)
        val k = r.shopCheck(op)
        assertEquals(128_000 - 30_000, k.due)
        val pid = r.applyLocal(Op.StartPayment(Payments.SHOP, Payments.PRACTICE, Payments.PRACTICE, "V" + System.nanoTime(), concept = "Pedido · ${op.code}", amount = k.due))
            .toString().trim('"').toLong()
        r.applyLocal(Op.SetPaymentResult(pid, Payments.APPROVED, "PR9", "Visa ••1111"))
        val id = r.placeShopOrder(op.copy(paymentId = pid))
        val sale = r.chargeDelivery(id, PaymentMethods.CASH, 0)
        val moves = r.db.pointMoveQueries.bySale(sale).executeAsList()
        assertEquals(-300, moves.filter { it.kind == Loyalty.USED }.sumOf { it.points })
        assertEquals(PaymentMethods.CARD, r.db.saleQueries.selectById(sale).executeAsOne().paymentMethod)
        // Un pedido con algo que se pesa, en efectivo, con puntos: al pesar baja y los puntos no pasan el total.
        r.applyLocal(Op.AdjustPoints(s.maria, 1_000, "Regalo"))
        val id2 = r.placeShopOrder(order(s, client = s.maria, points = 200, items = listOf(ShopItemReq(s.pollo, 4.0))))
        r.weighDelivery(id2, mapOf(0 to 3.2))
        val sale2 = r.chargeDelivery(id2, PaymentMethods.CASH, 0)
        val row2 = r.db.saleQueries.selectById(sale2).executeAsOne()
        assertEquals(row2.total - 20_000, row2.received)
    }
}
