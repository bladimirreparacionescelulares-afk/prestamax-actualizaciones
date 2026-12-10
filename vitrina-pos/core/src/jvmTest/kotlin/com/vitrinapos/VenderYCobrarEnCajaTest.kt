package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OrderStatus
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.net.ApiRequest
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.SyncServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Vender y cobrar en caja: el vendedor arma el pedido, la caja lo cobra (en la nube, en la red del local y por QR sin internet). */
class VenderYCobrarEnCajaTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    /** La "nube" (otro Repository) y la red del equipo hacia ella, que se puede cortar. */
    private class Red(val cloud: Repository, val who: String = "Caja") : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, who, who, opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private fun device(cloud: Repository, name: String): Pair<Repository, Red> {
        val d = dir(name)
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val r = Repository(ServerLikePlatform(d))
        val red = Red(cloud, name)
        r.remote = red
        pull(cloud, r)
        return r to red
    }

    /** Baja los cambios de la nube (como CloudClient.pull). */
    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    private suspend fun send(cloud: Repository, device: Repository) = device.sendOutbox { id, op ->
        try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
    }

    private suspend fun shop(): Repository = Repository(ServerLikePlatform(dir("tienda"))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, ordersOn = true, orderExpiry = 60))
    }

    private suspend fun Repository.product(name: String, price: Long, stock: Double, code: String = name.take(3).uppercase()) =
        productById(saveProduct(ProductDraft(null, name, code, null, null, price / 2, price, stock, 1.0, "und", false, true, null, "")))!!

    private fun Repository.order(lines: List<CartLine>, seller: Long? = null, sellerName: String = "Luis", note: String = "", uid: String = UUID.randomUUID().toString(), quoteId: Long? = null): Long =
        applyLocal(Op.CreateOrder(uid, lines, null, "Juan Méndez", "", note, 31, quoteId, seller, sellerName, "celular-luis", Time.now())).jsonPrimitive.content.toLong()

    private fun Repository.o(id: Long) = db.saleOrderQueries.byId(id).executeAsOne()

    private suspend fun Repository.charge(id: Long, lines: List<CartLine> = Orders.items(o(id)), priceAuthBy: String = ""): Long {
        val o = o(id)
        val total = totalsFor(lines, 0).total
        return recordSale(lines, null, 0, PaymentMethods.CASH, total, o.quoteId, orderId = id, priceAuthBy = priceAuthBy)
    }

    @Test
    fun elVendedorPreparaLaCajaCobraYLaComisionEsDelVendedor(): Unit = runBlocking {
        val r = shop()
        r.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
        val luis = r.saveUser(null, "Luis", "2222", Roles.SELLER, true)
        val carla = r.saveUser(null, "Carla", "3333", Roles.CASHIER, true)
        r.setUserWork(luis, WorkSchedule(), false, 5.0)
        val taladro = r.product("Taladro DeWalt 20 V", 895_000, 4.0)
        val brocas = r.product("Brocas para concreto (5)", 45_000, 10.0)
        val id = r.order(listOf(CartLine.of(taladro, 1.0), CartLine.of(brocas, 2.0)), luis, "Luis", "Lleva factura con RNC")
        val o = r.o(id)
        assertEquals("P-0001", o.number)
        assertEquals(OrderStatus.OPEN, o.status)
        assertEquals(985_000, o.total)
        assertEquals("Lleva factura con RNC", o.note)
        assertNotNull(o.expiresAt)
        // El siguiente del día sigue la cuenta.
        assertEquals("P-0002", r.o(r.order(listOf(CartLine.of(brocas, 1.0)), luis)).number)
        // La caja (Carla) lo cobra: la venta es de Carla (cobró) y de Luis (vendió).
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.id == carla }
        r.openCashSession(0)
        val saleId = r.charge(id)
        val sale = r.saleById(saleId)!!
        assertEquals("Carla", sale.userName)
        assertEquals(luis, sale.sellerId)
        assertEquals("Luis", sale.sellerName)
        assertEquals(id, sale.orderId)
        val paid = r.o(id)
        assertEquals(OrderStatus.DELIVERED, paid.status, "sin despacho queda entregado al cobrar")
        assertEquals(saleId, paid.saleId)
        assertEquals("Carla", paid.cashierName)
        // No se cobra dos veces.
        assertFailsWith<RuleException> { r.charge(id) }
        // La comisión va al vendedor, no a la cajera.
        val from = Time.startOfDay(); val to = Time.addDays(from, 1)
        val comm = r.commissions(from, to)
        assertEquals(985_000, comm.first { it.userId == luis }.sold)
        assertEquals(49_250, comm.first { it.userId == luis }.salesCommission)
        assertTrue(comm.none { it.userId == carla && it.sold > 0 })
        // Reporte: 2 pedidos, 1 cobrado, 1 abierto; por vendedor.
        val rep = r.orderReport(from, to)
        assertEquals(2, rep.made); assertEquals(1, rep.paid); assertEquals(1, rep.open)
        assertEquals(Triple("Luis", 1, 985_000L), rep.bySeller.single())
    }

    @Test
    fun apartarEvitaVenderLoMismoDosVecesYAlVencerSeLibera(): Unit = runBlocking {
        val r = shop()
        r.openCashSession(0)
        val p = r.product("Cemento gris", 60_000, 5.0)
        val id = r.order(listOf(CartLine.of(p, 3.0)))
        assertEquals(3.0, r.reservedAt(p.id, 1))
        // El inventario no baja hasta cobrar; lo disponible sí.
        assertEquals(5.0, r.productById(p.id)!!.stock)
        // Otra venta de 3 no se puede (solo hay 2 disponibles) y otro pedido de 3 tampoco.
        val e = assertFailsWith<RuleException> { r.recordSale(listOf(CartLine.of(p, 3.0)), null, 0, PaymentMethods.CASH, 180_000, null) }
        assertTrue(e.message!!.contains("apartados"), e.message)
        assertFailsWith<RuleException> { r.order(listOf(CartLine.of(p, 3.0))) }
        r.recordSale(listOf(CartLine.of(p, 2.0)), null, 0, PaymentMethods.CASH, 120_000, null)
        // Vence: se anula solo, libera lo apartado y queda en la actividad.
        val later = Time.now() + 61 * 60_000L
        assertEquals(1, r.expireOrdersDue(later))
        assertEquals(OrderStatus.EXPIRED, r.o(id).status)
        assertEquals(0.0, r.reservedAt(p.id, 1))
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Venció el pedido P-0001" })
        // Anular otro pedido también libera.
        val b = r.order(listOf(CartLine.of(p, 3.0)))
        r.voidOrder(b, "El cliente se fue")
        assertEquals(OrderStatus.VOID, r.o(b).status)
        assertEquals(0.0, r.reservedAt(p.id, 1))
        assertFailsWith<RuleException> { r.charge(b) }
        // Sin apartar: los pedidos no reservan.
        r.saveSettings(r.currentSettings().copy(orderReserve = false))
        val c = r.order(listOf(CartLine.of(p, 3.0)))
        assertEquals(0L, r.o(c).reserve)
        assertEquals(0.0, r.reservedAt(p.id, 1))
    }

    @Test
    fun laCajaCambiaPreciosSegunLaRegla(): Unit = runBlocking {
        val r = shop()
        r.openCashSession(0)
        val p = r.product("Tarugos 1/4 (100)", 18_000, 50.0)
        val cheaper = { id: Long -> Orders.items(r.o(id)).map { it.copy(price = 15_000) } }
        // "Con PIN" (lo de fábrica): sin el PIN de un administrador no; con él, sí.
        val a = r.order(listOf(CartLine.of(p, 1.0)))
        assertFailsWith<RuleException> { r.charge(a, cheaper(a)) }
        r.charge(a, cheaper(a), priceAuthBy = "Ana")
        // "No": nunca.
        r.saveSettings(r.currentSettings().copy(orderPrices = Orders.PRICES_NO))
        val b = r.order(listOf(CartLine.of(p, 1.0)))
        val e = assertFailsWith<RuleException> { r.charge(b, cheaper(b), priceAuthBy = "Ana") }
        assertTrue(e.message!!.contains("no puede cambiar"))
        // Quitar un artículo o cobrar con el mismo precio sí se puede.
        r.charge(b)
        // "Sí": libre.
        r.saveSettings(r.currentSettings().copy(orderPrices = Orders.PRICES_YES))
        val c = r.order(listOf(CartLine.of(p, 1.0)))
        r.charge(c, cheaper(c))
        assertEquals(15_000, r.saleById(r.o(c).saleId!!)!!.total)
    }

    @Test
    fun despachoYCotizacionEnviadaACaja(): Unit = runBlocking {
        val r = shop()
        r.saveSettings(r.currentSettings().copy(orderDispatch = true))
        r.openCashSession(0)
        val p = r.product("Varillas 3/8", 35_000, 100.0)
        val q = r.saveQuote(null, null, "Constructora Lara", listOf(CartLine.of(p, 40.0)), 0, 15, "", QuoteStatus.SENT)
        // La cotización aceptada se envía a caja con sus líneas.
        val id = r.order(r.quoteToCart(q), quoteId = q)
        assertEquals(q, r.o(id).quoteId)
        r.charge(id)
        assertEquals(QuoteStatus.SOLD, r.quoteById(q)!!.status)
        // Con despacho queda pagado y sale en "Por entregar".
        assertEquals(OrderStatus.PAID, r.o(id).status)
        assertEquals(listOf(id), r.db.saleOrderQueries.toDeliver().executeAsList().map { it.id })
        r.deliverOrder(id)
        assertEquals(OrderStatus.DELIVERED, r.o(id).status)
        assertTrue(r.db.saleOrderQueries.toDeliver().executeAsList().isEmpty())
        // Uno sin cobrar no se entrega.
        val b = r.order(listOf(CartLine.of(p, 1.0)))
        assertFailsWith<RuleException> { r.deliverOrder(b) }
    }

    @Test
    fun elPedidoSeVeEnLaCajaPorLaNubeYSeCobraAlli(): Unit = runBlocking {
        val cloud = shop()
        val luis = cloud.saveUser(null, "Luis", "2222", Roles.SELLER, true)
        val p = cloud.product("Taladro DeWalt 20 V", 895_000, 4.0)
        val (phone, _) = device(cloud, "celular")
        val (caja, _) = device(cloud, "caja")
        phone.currentUser.value = phone.db.appUserQueries.selectAll().executeAsList().first { it.id == luis }
        val id = phone.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(phone.productById(p.id)!!, 1.0)), null, "Pago en efectivo", callName = "Pedro")
        assertEquals("P-0001", cloud.o(id).number)
        assertEquals("Luis", cloud.o(id).sellerName)
        // La caja lo recibe con los cambios (en vivo con la espera larga) y lo cobra.
        pull(cloud, caja)
        assertEquals(listOf("P-0001"), caja.db.saleOrderQueries.open().executeAsList().map { it.number })
        assertEquals(id, caja.orderByCode("p0001")!!.id)
        assertEquals(id, caja.orderByCode("1")!!.id)
        caja.openCashSession(0)
        val sale = caja.charge(id)
        assertEquals("Luis", cloud.saleById(sale)!!.sellerName)
        pull(cloud, caja); pull(cloud, phone)
        assertTrue(caja.db.saleOrderQueries.open().executeAsList().isEmpty())
        assertEquals(OrderStatus.DELIVERED, phone.o(id).status)
    }

    @Test
    fun sinInternetElQrLlevaElPedidoYSeConcilia(): Unit = runBlocking {
        val cloud = shop()
        val luis = cloud.saveUser(null, "Luis", "2222", Roles.SELLER, true)
        val p = cloud.product("Taladro DeWalt 20 V", 895_000, 4.0)
        val b = cloud.product("Brocas para concreto (5)", 45_000, 10.0)
        val (phone, phoneNet) = device(cloud, "celular")
        val (caja, cajaNet) = device(cloud, "caja")
        caja.openCashSession(0)
        pull(cloud, caja)
        phone.currentUser.value = phone.db.appUserQueries.selectAll().executeAsList().first { it.id == luis }
        // Se va el internet en los dos equipos: el vendedor arma el pedido igual, con su número del equipo.
        phoneNet.down = true; cajaNet.down = true
        val uid = UUID.randomUUID().toString()
        val local = phone.createOrder(uid, listOf(CartLine.of(phone.productById(p.id)!!, 1.0), CartLine.of(phone.productById(b.id)!!, 2.0)), null, "", callName = "María Pérez")
        val made = phone.o(local)
        assertTrue(Regex("^P-[A-Z]\\d-01$").matches(made.number), made.number)
        val qr = Orders.qr(made)!!
        // La caja escanea el QR del papelito: lo crea aquí con el mismo número y lo cobra.
        val read = Orders.fromQr(qr)!!
        assertEquals(made.number, read.number); assertEquals(uid, read.uid); assertEquals(luis, read.sellerId); assertEquals(2, read.lines.size)
        assertEquals("María Pérez", read.callName)
        val atCaja = caja.orderFromQr(read)
        assertEquals(made.number, caja.o(atCaja).number)
        assertEquals("María Pérez", caja.o(atCaja).callName, "el nombre para llamarlo llega con el QR")
        assertEquals(985_000, caja.o(atCaja).total)
        // Escanearlo otra vez abre el mismo pedido.
        assertEquals(atCaja, caja.orderFromQr(read))
        val sale = caja.charge(atCaja)
        assertTrue(sale < 0, "venta pendiente")
        assertTrue(caja.db.saleOrderQueries.open().executeAsList().isEmpty(), "cobrado sin internet sale de Por cobrar")
        // Vuelve el internet: primero llega la caja (crea el pedido y la venta), después la cola del vendedor (mismo uid: el mismo pedido).
        cajaNet.down = false; phoneNet.down = false
        send(cloud, caja)
        send(cloud, phone)
        val all = cloud.db.saleOrderQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertEquals(1, all.size, "un solo pedido en la nube")
        val o = all.single()
        assertEquals(made.number, o.number)
        assertEquals(OrderStatus.DELIVERED, o.status)
        val s = cloud.saleById(o.saleId!!)!!
        assertEquals("Luis", s.sellerName)
        assertEquals(985_000, s.total)
        pull(cloud, phone); pull(cloud, caja)
        assertEquals(OrderStatus.DELIVERED, phone.db.saleOrderQueries.byUid(uid).executeAsOne().status)
        // Más de 40 líneas no caben en el QR: se busca por el número.
        val many = (1..41).map { CartLine.of(p, 1.0).copy(name = "L$it") }
        assertNull(Orders.qr(Orders.QrOrder("u", "P-0009", Time.now(), null, "", null, "", 0, "", many.map { Orders.QrLine(it.productId, it.code, 1.0, it.price, 1.0) })))
    }

    @Test
    fun numerosSinChoqueConVariosEquipos(): Unit = runBlocking {
        val cloud = shop()
        cloud.saveSettings(cloud.currentSettings().copy(orderReserve = false))
        val p = cloud.product("Arroz", 5_000, 100.0)
        val (a, netA) = device(cloud, "equipo-a")
        val (b, netB) = device(cloud, "equipo-b")
        assertNotEquals(Orders.deviceCode(a.deviceId), "", "código del equipo")
        // En línea: los números los da la nube, uno detrás del otro aunque vengan de dos equipos.
        val n1 = cloud.o(a.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "Pedro")).number
        val n2 = cloud.o(b.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "Pedro")).number
        assertEquals(listOf("P-0001", "P-0002"), listOf(n1, n2))
        // Sin internet: cada equipo con su código; nunca chocan con los de la nube ni entre ellos.
        netA.down = true; netB.down = true
        val offA = (1..3).map { a.o(a.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "Pedro")).number }
        val offB = (1..3).map { b.o(b.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "Pedro")).number }
        assertEquals(6, (offA + offB).toSet().size, "$offA $offB")
        assertTrue(offA.all { it.startsWith("P-" + Orders.deviceCode(a.deviceId) + "-") })
        netA.down = false; netB.down = false
        send(cloud, a); send(cloud, b)
        // En la nube quedan con el número impreso; el siguiente en línea sigue en P-0003.
        val numbers = cloud.db.saleOrderQueries.between(0, Long.MAX_VALUE).executeAsList().map { it.number }.toSet()
        assertTrue(numbers.containsAll(offA + offB))
        assertEquals("P-0003", cloud.o(a.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "Pedro")).number)
        // Mismo código de dos equipos (muy raro): el segundo lleva una letra más.
        val dup = cloud.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", number = offA.first())).jsonPrimitive.content.toLong()
        assertEquals(offA.first() + "B", cloud.o(dup).number)
        // Buscar por lo escaneado en el código de barras.
        assertEquals("PK703", Orders.normalize("P-K7-3"))
        assertEquals("P0157", Orders.normalize("157"))
        assertEquals("P0157", Orders.barcode("P-0157"))
    }

    @Test
    fun permisosDeLosPedidosEnLaRedDelLocal(): Unit = runBlocking {
        val r = shop()
        val ana = r.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
        val luis = r.saveUser(null, "Luis", "2222", Roles.SELLER, true)
        val carla = r.saveUser(null, "Carla", "3333", Roles.CASHIER, true)
        val p = r.product("Arroz", 5_000, 100.0)
        val server = SyncServer(r, { "Principal" }, "Prueba")
        fun req(user: String, id: Long) = ApiRequest("op", user = user, userId = id)
        val create = Op.CreateOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", sellerName = "Otro")
        // El vendedor prepara (y queda a su nombre aunque el equipo diga otro); la cajera no prepara.
        val (ok, actor) = server.verified(create, req("Luis", luis), "celular")
        assertEquals("Luis", actor)
        assertEquals(luis, (ok as Op.CreateOrder).sellerId)
        assertFails { server.verified(create, req("Carla", carla), "caja") }
        // Cobrar un pedido: la cajera sí, el vendedor no.
        val charge = Op.RecordSale(listOf(CartLine.of(p, 1.0)), null, "", 0, PaymentMethods.CASH, 5_000, null, "caja", null, "", Time.now(), orderId = 1)
        server.verified(charge, req("Carla", carla), "caja")
        assertFails { server.verified(charge, req("Luis", luis), "celular") }
        // Anular y llamar: la caja. Entregar: los dos.
        assertFails { server.verified(Op.VoidOrder(1), req("Luis", luis), "celular") }
        server.verified(Op.DeliverOrder(1), req("Luis", luis), "celular")
        server.verified(Op.CallOrder(1, "Caja 1"), req("Carla", carla), "caja")
        server.verified(Op.VoidOrder(1), req("Ana", ana), "caja")
        // Lo que trae cada rol, y los permisos guardados antes de los pedidos reciben los de su rol.
        assertTrue(Permission.ORDER_PREPARE in Permissions.defaults(Roles.SELLER))
        assertTrue(Permission.ORDER_CHARGE !in Permissions.defaults(Roles.SELLER))
        assertTrue(Permission.ORDER_CHARGE in Permissions.defaults(Roles.CASHIER))
        assertTrue(Permission.ORDER_PREPARE !in Permissions.defaults(Roles.CASHIER))
        assertTrue(Permission.ORDER_PREPARE in Permissions.effective(Roles.SELLER, "SELL,CLIENTS"))
        assertTrue(Permission.ORDER_PREPARE !in Permissions.effective(Roles.SELLER, Permissions.encode(setOf(Permission.SELL))))
        assertTrue(Permissions.effective(Roles.SELLER, Permissions.encode(emptySet())).isEmpty())
        assertEquals(listOf(Permission.ORDER_PREPARE), OpRules.permissionFor(create))
    }

    @Test
    fun elNombreParaLlamarloSeGuardaYEsObligatorioSinCliente(): Unit = runBlocking {
        val r = shop()
        val p = r.product("Taladro DeWalt 20 V", 895_000, 10.0)
        val juan = r.clientById(r.saveClient(null, "Juan Méndez", "8095550147", "", "", "", ""))!!
        // Con cliente: se llena solo con su nombre.
        val a = r.o(r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), juan, ""))
        assertEquals("Juan Méndez", a.callName)
        // Con cliente, pero el vendedor lo cambió (lo llaman distinto).
        val b = r.o(r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), juan, "", callName = "  Juancito  "))
        assertEquals("Juancito", b.callName)
        assertEquals("Juan Méndez", b.clientName)
        // Consumidor final: hay que escribirlo.
        val e = assertFailsWith<RuleException> { r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "   ") }
        assertEquals(Orders.CALL_NAME_MISSING, e.message)
        // Cualquier texto corto sirve.
        val c = r.o(r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "La señora de azul"))
        assertEquals("La señora de azul", c.callName)
        assertEquals(Orders.WALK_IN, c.clientName)
        // Lo muy largo se corta.
        val d = r.o(r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "", callName = "x".repeat(90)))
        assertEquals(Orders.CALL_NAME_MAX, d.callName.length)
        // Un equipo viejo no manda el nombre: se guarda el del cliente, o vacío si es consumidor final (no se rechaza).
        val old = r.o(r.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), null, "Consumidor final")).jsonPrimitive.content.toLong())
        assertEquals("", old.callName)
        val oldJuan = r.o(r.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), juan.id, "Juan Méndez")).jsonPrimitive.content.toLong())
        assertEquals("Juan Méndez", oldJuan.callName)
        // Un pedido guardado antes de la migración (columna vacía) toma el nombre del cliente al mostrarlo.
        r.db.saleOrderQueries.byId(oldJuan.id).executeAsOne().let { assertEquals("Juan Méndez", Orders.callName(it.copy(callName = ""))) }
        assertEquals("", Orders.callName(old))
    }

    @Test
    fun laCajaBuscaPorNombre(): Unit = runBlocking {
        val r = shop()
        val p = r.product("Arroz", 5_000, 100.0)
        val lara = r.clientById(r.saveClient(null, "Constructora Lara", "8095550199", "", "", "", ""))!!
        fun mk(name: String, client: com.vitrinapos.db.Client? = null) =
            runBlocking { r.o(r.createOrder(UUID.randomUUID().toString(), listOf(CartLine.of(p, 1.0)), client, "", callName = name)) }
        val juan = mk("Juan Méndez")
        val jose = mk("José Martínez")
        val ing = mk("Ingeniero Ramírez", lara)
        val open = r.db.saleOrderQueries.open().executeAsList()
        fun find(q: String) = open.filter { Orders.matches(it, q) }.map { it.id }.toSet()
        assertEquals(setOf(juan.id), find("juan"))
        assertEquals(setOf(juan.id), find("mendez"), "sin acento también")
        assertEquals(setOf(jose.id), find("JOSÉ"))
        assertEquals(setOf(ing.id), find("lara"), "por el cliente")
        assertEquals(setOf(ing.id), find("ramírez"), "por el nombre para llamarlo")
        assertEquals(setOf(jose.id), find(jose.number), "por el número")
        assertEquals(setOf(jose.id), find(jose.number.replace("-", "").lowercase()))
        assertEquals(open.map { it.id }.toSet(), find(""))
        assertTrue(find("Pedro").isEmpty())
    }

    @Test
    fun enLaTvSaleElPrimerNombreYLaInicial() {
        assertEquals("Juan M.", Orders.tvName("Juan Méndez"))
        assertEquals("Juan M.", Orders.tvName("  juan   méndez "))
        assertEquals("Juan M.", Orders.tvName("Juan Carlos Méndez"))
        assertEquals("María P.", Orders.tvName("María José Pérez Gómez"))
        assertEquals("Ana C.", Orders.tvName("Ana de la Cruz"))
        assertEquals("Pedro", Orders.tvName("Pedro"))
        assertEquals("", Orders.tvName("  "))
        // Dos que se llaman igual en la TV: los distingue el número (sale grande encima).
        assertEquals(Orders.tvName("Juan Méndez"), Orders.tvName("Juan Martínez"))
    }

    @Test
    fun elQrLlevaElNombreYUnQrViejoSigueSirviendo() {
        val lines = listOf(Orders.QrLine(15, "TAL-20", 1.0, 895_000, 1.0))
        val q = Orders.QrOrder("u-1", "P-0007", 1_765_400_000_000, 7, "Luis", null, "Consumidor final", 0, "", lines, callName = "Juan | Méndez")
        val back = Orders.fromQr(Orders.qr(q)!!)!!
        assertEquals("Juan / Méndez", back.callName)
        assertEquals(lines.first().copy(code = ""), back.lines.single())
        // Un QR de antes (11 campos, sin el nombre): se lee igual, con el nombre vacío.
        val oldText = listOf("VP1", "u-2", "P-0008", (1_765_400_000_000 / 60_000).toString(36), "7", "Luis", "", "Juan Méndez", "0", "", "f*1*" + 895_000L.toString(36))
            .joinToString("|")
        val old = Orders.fromQr(Orders.QR_PREFIX + deflate(oldText))!!
        assertEquals("P-0008", old.number)
        assertEquals("", old.callName)
        assertEquals(1, old.lines.size)
        // Y una caja vieja (lee 11 campos) lee el QR nuevo igual: el nombre va al final.
        val f = inflate(Orders.qr(q)!!.removePrefix(Orders.QR_PREFIX)).split('|')
        assertEquals(12, f.size)
        assertEquals("P-0007", f[2]); assertEquals("Juan / Méndez", f[11])
        assertEquals(1, f[10].split(',').size)
    }

    private fun deflate(text: String): String {
        val d = java.util.zip.Deflater(java.util.zip.Deflater.BEST_COMPRESSION)
        d.setInput(text.toByteArray(Charsets.UTF_8)); d.finish()
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    private fun inflate(b64: String): String {
        val inf = java.util.zip.Inflater(); inf.setInput(java.util.Base64.getUrlDecoder().decode(b64))
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1024)
        while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0) break; out.write(buf, 0, n) }
        inf.end()
        return out.toString(Charsets.UTF_8)
    }

    @Test
    fun elQrSeLeeIgualQueSeEscribio() {
        val q = Orders.QrOrder("8f2c1d", "P-0157", 1_765_400_000_000, 7, "Luis | Pérez", 12, "Juan Méndez", 31, "Lleva factura\ncon RNC",
            listOf(Orders.QrLine(15, "TAL-20", 1.0, 895_000, 1.0), Orders.QrLine(16, "BRO", 2.5, 45_000, 1.0), Orders.QrLine(9_000_000_000_000_000, "NUEVO-1", 1.0, 100, 12.0)))
        val text = Orders.qr(q)!!
        assertTrue(text.startsWith(Orders.QR_PREFIX))
        assertTrue(text.length < 300, "cabe en un QR pequeño: ${text.length}")
        val back = Orders.fromQr(text)!!
        assertEquals("P-0157", back.number); assertEquals(7L, back.sellerId); assertEquals("Luis / Pérez", back.sellerName)
        assertEquals(12L, back.clientId); assertEquals(31, back.ecfType); assertEquals("Lleva factura con RNC", back.note)
        assertEquals(q.createdAt / 60_000 * 60_000, back.createdAt)
        assertEquals(Orders.QrLine(15, "", 1.0, 895_000, 1.0), back.lines[0])
        assertEquals(2.5, back.lines[1].qty)
        assertEquals(Orders.QrLine(null, "NUEVO-1", 1.0, 100, 12.0), back.lines[2])
        assertNull(Orders.fromQr("VPP1:basura"))
        assertNull(Orders.fromQr("hola"))
    }
}
