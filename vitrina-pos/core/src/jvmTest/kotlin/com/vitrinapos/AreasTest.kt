package com.vitrinapos

import com.vitrinapos.data.AreaDevice
import com.vitrinapos.data.Areas
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.HttpStatusException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Áreas dentro de un mismo negocio: un local con colmado y ferretería, una sola cuenta y un solo RNC, con productos,
 * cajas, cierres, ganancias y reportes de cada parte sin mezclar.
 */
class AreasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    /** La "nube" (otro Repository) y la red del equipo hacia ella, que se puede cortar. */
    private class Red(val cloud: Repository, val who: String) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, who, who, opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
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

    /** El local de la maqueta: Colmado y Ferretería La Esquina. */
    private class Local(val r: Repository, val colmado: Long, val ferreteria: Long, val arroz: Long, val leche: Long, val tubo: Long, val llave: Long)

    private suspend fun Repository.product(name: String, cost: Long, price: Long, stock: Double, category: Long? = null, area: Long? = null) =
        saveProduct(ProductDraft(null, name, name.take(4).uppercase() + UUID.randomUUID().toString().take(4), category, null, cost, price, stock, 1.0, "und", false, true, null, "", areaId = area))

    private suspend fun local(): Local {
        val r = Repository(ServerLikePlatform(dir("esquina")))
        r.updateSettings { it.copy(businessName = "Colmado y Ferretería La Esquina", taxRate = 0.0, requireCash = false) }
        val colmado = r.saveArea(null, "Colmado", Areas.palette[0])
        val ferreteria = r.saveArea(null, "Ferretería", Areas.palette[1])
        r.updateSettings { it.copy(areasOn = true, areaDefault = colmado) }
        val arroz = r.product("Arroz Campo 5 lb", 15_000, 19_500, 100.0, area = colmado)
        val leche = r.product("Leche Rica 1 L", 6_500, 8_500, 50.0, area = colmado)
        val tubo = r.product("Tubo PVC 1/2\"", 8_000, 12_000, 40.0, area = ferreteria)
        val llave = r.product("Llave de paso 1/2\"", 20_000, 27_500, 10.0, area = ferreteria)
        return Local(r, colmado, ferreteria, arroz, leche, tubo, llave)
    }

    private suspend fun Repository.sell(vararg lines: Pair<Long, Double>): Long {
        val cart = lines.map { (id, q) -> CartLine.of(productById(id)!!, q) }
        return recordSale(cart, null, 0, PaymentMethods.CASH, totalsFor(cart, 0).total, null)
    }

    @Test
    fun crearAreasYAsignarProductosYCategorias(): Unit = runBlocking {
        val l = local(); val r = l.r
        assertEquals(listOf("Colmado", "Ferretería"), r.db.areaQueries.selectAll().executeAsList().map { it.name })
        assertEquals("cart", r.db.areaQueries.selectAll().executeAsList()[0].icon, "el ícono sale del nombre")
        assertEquals("tools", r.db.areaQueries.selectAll().executeAsList()[1].icon)
        assertFailsWith<RuleException> { r.saveArea(null, "colmado", 0) }
        assertFailsWith<RuleException> { r.saveArea(null, " ", 0) }
        assertEquals(mapOf(l.colmado to 2, l.ferreteria to 2), r.productsPerArea())
        // Una categoría entera a la ferretería: la categoría y sus productos.
        val plomeria = r.saveCategory(null, "Plomería", 0xFF2563C9)
        val codo = r.product("Codo PVC", 1_500, 2_500, 30.0, category = plomeria)
        assertEquals(l.colmado, r.db.productQueries.selectById(codo).executeAsOne().let { Areas.of(it, r.db.categoryQueries.selectAll().executeAsList(), r.currentSettings(), r.db.areaQueries.selectAll().executeAsList()) },
            "sin área va a \"Productos sin área van a\"")
        assertEquals(1, r.setCategoryArea(plomeria, l.ferreteria))
        assertEquals(l.ferreteria, r.db.productQueries.selectById(codo).executeAsOne().areaId)
        // Un producto nuevo de esa categoría toma su área.
        val cinta = r.product("Cinta teflón", 500, 1_000, 30.0, category = plomeria)
        assertEquals(l.ferreteria, r.db.productQueries.selectById(cinta).executeAsOne().areaId)
        // Mover productos sueltos; editar el producto sin decir el área no la cambia (pantallas y equipos de antes).
        assertEquals(1, r.setProductsArea(listOf(l.leche), l.ferreteria))
        val leche = r.productById(l.leche)!!
        r.saveProduct(ProductDraft(leche.id, leche.name, leche.code, null, null, leche.cost, 9_000, 0.0, 1.0, "und", false, true, null, ""))
        assertEquals(l.ferreteria, r.db.productQueries.selectById(l.leche).executeAsOne().areaId)
        r.saveProduct(ProductDraft(leche.id, leche.name, leche.code, null, null, leche.cost, 9_000, 0.0, 1.0, "und", false, true, null, "", areaId = l.colmado))
        assertEquals(l.colmado, r.db.productQueries.selectById(l.leche).executeAsOne().areaId)
        // Queda en la actividad.
        val acts = r.activity(0, Long.MAX_VALUE).map { it.action }
        assertTrue("Creó un área del negocio" in acts && "Cambió el área de una categoría" in acts && "Cambió el área de productos" in acts, acts.toString())
        // No se puede dejar el negocio sin ninguna área activa.
        r.saveArea(l.ferreteria, "Ferretería", Areas.palette[1], active = false)
        assertFailsWith<RuleException> { r.saveArea(l.colmado, "Colmado", Areas.palette[0], active = false) }
        r.close()
    }

    @Test
    fun ventaDeUnAreaYVentaMixtaCadaLineaEnLaSuya(): Unit = runBlocking {
        val l = local(); val r = l.r
        val solo = r.sell(l.tubo to 3.0, l.llave to 1.0)
        assertEquals(l.ferreteria, r.saleById(solo)!!.areaId)
        assertTrue(r.saleItems(solo).all { it.areaId == l.ferreteria })
        val mixta = r.sell(l.arroz to 1.0, l.tubo to 3.0)
        assertEquals(Areas.MIXED, r.saleById(mixta)!!.areaId, "de las dos áreas")
        val items = r.saleItems(mixta)
        assertEquals(l.colmado, items.first { it.productId == l.arroz }.areaId)
        assertEquals(l.ferreteria, items.first { it.productId == l.tubo }.areaId)
        // Mover el producto después no cambia la venta.
        r.setProductsArea(listOf(l.tubo), l.colmado)
        assertEquals(l.ferreteria, r.saleItems(mixta).first { it.productId == l.tubo }.areaId)
        // El ticket dice el área (o las dos) debajo del nombre del negocio.
        assertEquals("Ferretería", r.ticketArea(r.saleById(solo)!!, r.saleItems(solo)))
        assertEquals("Colmado y Ferretería", r.ticketArea(r.saleById(mixta)!!, items))
        r.updateSettings { it.copy(areaTicket = false) }
        assertEquals("", r.ticketArea(r.saleById(solo)!!, r.saleItems(solo)))
        // El pie del ticket: la caja que cobró, si se anotó.
        r.updateSettings { it.copy(areaTicket = true) }
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 2", "Computadora", listOf(l.ferreteria)))
        assertEquals("Caja 2", r.ticketStation(r.saleById(solo)!!))
        r.close()
    }

    @Test
    fun reportesPorAreaVendidoGananciaGastosEInventario(): Unit = runBlocking {
        val l = local(); val r = l.r
        val from = Time.startOfDay(); val to = Time.addDays(from, 1)
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 1", "Computadora", listOf(l.colmado)))
        r.openCashSession(200_000)
        r.sell(l.arroz to 2.0)                         // colmado 39,000 (costo 30,000)
        r.sell(l.tubo to 1.0, l.llave to 1.0)          // ferretería 39,500 (costo 28,000)
        val mix = r.sell(l.leche to 2.0, l.tubo to 1.0)  // colmado 17,000 (13,000) + ferretería 12,000 (8,000)
        r.cashMove(CashMoveType.EXPENSE, 1_350_00, "Fundas plásticas")
        r.savePayable(null, com.vitrinapos.data.Payables.EXPENSE, null, "Ferremax", "Estantes", "", 50_000, null, "", "", areaId = l.ferreteria)
        val rows = r.areaSummary(from, to).associateBy { it.areaId }
        val c = rows[l.colmado]!!; val f = rows[l.ferreteria]!!; val all = rows[null]!!
        assertEquals(2, c.sales); assertEquals(2, f.sales); assertEquals(3, all.sales, "la venta mixta cuenta en las dos áreas y una vez en el total")
        assertEquals(56_000, c.sold); assertEquals(51_500, f.sold); assertEquals(107_500, all.sold)
        assertEquals(13_000, c.profit); assertEquals(15_500, f.profit); assertEquals(28_500, all.profit)
        assertEquals(1_350_00, c.expenses, "el gasto de la caja del colmado es del colmado")
        assertEquals(50_000, f.expenses)
        assertEquals(185_000, all.expenses)
        // Inventario a costo: las existencias son del mismo local; solo se reparte el valor.
        assertEquals((98 * 15_000 + 48 * 6_500).toLong(), c.inventory)
        assertEquals((38 * 8_000 + 9 * 20_000).toLong(), f.inventory)
        assertEquals(c.inventory + f.inventory, all.inventory)
        assertEquals("Caja 1 · abierta", c.cash)
        assertEquals(c.sold + f.sold, all.sold)
        // Las ventas de un área (para Reportes): la mixta con solo su parte.
        val sales = r.salesBetween(from, to)
        val ferre = r.salesOfArea(sales, l.ferreteria, from, to)
        assertEquals(2, ferre.size)
        assertEquals(12_000, ferre.first { it.id == mix }.total)
        assertEquals(8_000, ferre.first { it.id == mix }.costTotal)
        assertEquals(listOf("Llave de paso 1/2\"", "Tubo PVC 1/2\""), r.topProducts(from, to, null, area = l.ferreteria).map { it.first })
        // Lo cobrado por forma de pago también se reparte.
        val shares = r.areaShares(sales, l.ferreteria, from, to)
        assertEquals(51_500, r.methodTotals(from, to, ferre, shares)[PaymentMethods.CASH]!!.first)
        // Una devolución de la ferretería cuenta en la ferretería.
        val item = r.saleItems(mix).first { it.productId == l.tubo }
        r.returnSale(mix, listOf(com.vitrinapos.data.ReturnLine(item.id, 1.0)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(12_000, r.returnsOfArea(l.ferreteria, from, to).sumOf { it.total })
        assertTrue(r.returnsOfArea(l.colmado, from, to).isEmpty())
        r.close()
    }

    @Test
    fun cierrePorCajaYPorArea(): Unit = runBlocking {
        val l = local(); val r = l.r
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 2", "Computadora", listOf(l.ferreteria)))
        r.openCashSession(10_000)
        r.sell(l.tubo to 1.0)
        val s = r.openCash.value ?: r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertEquals(l.ferreteria, s.areaId, "la caja de un equipo de un área es de esa área")
        r.closeCashSession(s, r.expectedCash(s), "")
        assertEquals(1, r.cashClosings(l.ferreteria).size)
        assertTrue(r.cashClosings(l.colmado).isEmpty())
        // Un equipo de las dos áreas: su caja es de todo el negocio.
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 2", "Computadora", emptyList()))
        r.openCashSession(0)
        assertNull(r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne().areaId)
        assertEquals(2, r.cashClosings(null).size)
        r.close()
    }

    @Test
    fun empleadoQueVeSoloSuAreaYCajaQueVendeSoloLaSuya(): Unit = runBlocking {
        val l = local(); val r = l.r
        r.saveUser(null, "Bladimir", "1111", Roles.ADMIN, true)
        val pedro = r.saveUser(null, "Pedro", "2222", Roles.SELLER, true)
        r.setUserAreas(pedro, listOf(l.ferreteria))
        val users = r.db.appUserQueries.selectAll().executeAsList()
        val p = users.first { it.id == pedro }; val admin = users.first { it.name == "Bladimir" }
        // Apagado "Cada empleado ve solo su área": todos ven todo.
        assertNull(r.visibleAreas(r.currentSettings(), p))
        r.updateSettings { it.copy(areaUserOnly = true) }
        assertEquals(listOf(l.ferreteria), r.visibleAreas(r.currentSettings(), p))
        assertNull(r.visibleAreas(r.currentSettings(), admin), "el administrador ve todo")
        // Un equipo del colmado con Pedro: no tienen áreas en común.
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 1", "Computadora", listOf(l.colmado)))
        assertEquals(emptyList(), r.visibleAreas(r.currentSettings(), p))
        assertEquals(listOf(l.colmado), r.visibleAreas(r.currentSettings(), admin))
        assertEquals(listOf("Arroz Campo 5 lb", "Leche Rica 1 L"), r.inArea(r.db.productQueries.selectActive().executeAsList(), l.colmado).map { it.name }.sorted())

        // "Cada caja vende solo su área": la Caja 1 (colmado) no cobra la llave; la Caja 2 es la de la ferretería.
        r.applyLocal(Op.RegisterAreaDevice(AreaDevice("caja-2", "Caja 2", "Computadora", listOf(l.ferreteria))))
        assertEquals(emptyList(), Areas.deviceAreas(r.currentSettings(), "caja-2"), "al anotarse, un equipo usa todas")
        r.setDeviceAreas(AreaDevice("caja-2", "Caja 2", "Computadora", listOf(l.ferreteria)))
        r.sell(l.llave to 1.0)
        r.updateSettings { it.copy(areaDeviceOnly = true) }
        val e = assertFailsWith<RuleException> { r.sell(l.arroz to 1.0, l.llave to 1.0) }
        assertTrue(e.message!!.startsWith("Este producto es de Ferretería: se cobra en la Caja 2"), e.message)
        r.sell(l.arroz to 1.0)
        // Anotarse otra vez no cambia el área que le pusieron.
        assertEquals(false, r.applyLocal(Op.RegisterAreaDevice(AreaDevice("caja-2", "Caja 2", "", emptyList()))).jsonPrimitive.content.toBoolean())
        assertEquals(listOf(l.ferreteria), Areas.deviceAreas(r.currentSettings(), "caja-2"))
        r.close()
    }

    @Test
    fun permisosDeLasAreas(): Unit = runBlocking {
        val l = local(); val r = l.r
        r.saveUser(null, "Bladimir", "1111", Roles.ADMIN, true)
        val pedro = r.saveUser(null, "Pedro", "2222", Roles.SELLER, true)
        val seller = r.db.appUserQueries.selectAll().executeAsList().first { it.id == pedro }
        assertNotNull(OpRules.deny(Op.SaveArea(null, "Bebidas", 0, "drink"), seller))
        assertNotNull(OpRules.deny(Op.SetDeviceAreas(AreaDevice("x", "Caja", "", listOf(l.colmado))), seller))
        assertNotNull(OpRules.deny(Op.SetUserAreas(pedro, l.colmado.toString()), seller))
        assertNull(OpRules.deny(Op.RegisterAreaDevice(AreaDevice("x", "Celular de Pedro", "Celular")), seller), "anotarse lo hace cualquiera")
        assertTrue(OfflineQueue.allowed(Op.SetProductsArea(listOf(1), l.colmado)))
        assertTrue(!OfflineQueue.allowed(Op.SaveArea(null, "Bebidas", 0, "drink")))
        r.close()
    }

    @Test
    fun pedidoDeCobrarEnCajaPorArea(): Unit = runBlocking {
        val l = local(); val r = l.r
        r.updateSettings { it.copy(ordersOn = true) }
        fun order(vararg lines: Pair<Long, Double>) = runBlocking {
            r.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), lines.map { (id, q) -> CartLine.of(r.productById(id)!!, q) }, null, "Juan", "", "", 0, null,
                null, "Luis", "celular-luis", Time.now())).jsonPrimitive.content.toLong()
        }
        val a = order(l.tubo to 2.0)
        val b = order(l.arroz to 1.0, l.tubo to 1.0)
        val oa = r.orderById(a)!!; val ob = r.orderById(b)!!
        assertEquals(l.ferreteria, oa.areaId)
        assertEquals(Areas.MIXED, ob.areaId)
        assertEquals(listOf(l.colmado, l.ferreteria), Orders.items(ob).map { it.areaId })
        // La caja del colmado ve el mixto (tiene algo suyo) pero no el de la ferretería; la de las dos, todos.
        assertEquals(listOf(b), Areas.ordersFor(listOf(oa, ob), listOf(l.colmado)).map { it.id })
        assertEquals(listOf(a, b), Areas.ordersFor(listOf(oa, ob), null).map { it.id })
        // Al cobrarlo, cada línea queda en su área.
        val sale = r.recordSale(Orders.items(ob), null, 0, PaymentMethods.CASH, ob.total, null, orderId = b)
        assertEquals(Areas.MIXED, r.saleById(sale)!!.areaId)
        assertEquals(setOf(l.colmado, l.ferreteria), r.saleItems(sale).map { it.areaId }.toSet())
        r.close()
    }

    @Test
    fun sinInternetLaVentaVaEnLaColaConSuArea(): Unit = runBlocking {
        val l = local(); val cloud = l.r
        val (caja, red) = device(cloud, "caja-2")
        assertEquals(2, caja.db.areaQueries.selectAll().executeAsList().size)
        red.down = true
        caja.updateSettings { it.copy(requireCash = false) }
        val p = caja.productById(l.tubo)!!
        val pid = caja.recordSale(listOf(CartLine.of(p, 2.0)), null, 0, PaymentMethods.CASH, 24_000, null)
        assertTrue(pid < 0, "venta pendiente")
        assertEquals(l.ferreteria, caja.saleById(pid)!!.areaId)
        assertEquals(l.ferreteria, caja.saleItems(pid).single().areaId)
        // Mientras tanto mueven el tubo al colmado en la nube: la venta sigue siendo de la ferretería (así se vendió).
        cloud.setProductsArea(listOf(l.tubo), l.colmado)
        red.down = false
        caja.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        val sale = cloud.salesBetween(0, Long.MAX_VALUE).single()
        assertEquals(l.ferreteria, sale.areaId)
        assertEquals(l.ferreteria, cloud.saleItems(sale.id).single().areaId)
        cloud.close(); caja.close()
    }

    @Test
    fun equipoViejoSinAreaYAreasApagadas(): Unit = runBlocking {
        val l = local(); val r = l.r
        // Un equipo de antes manda la venta sin áreas (sin el campo): cada línea toma el área del producto.
        val old = Op.RecordSale(listOf(CartLine.of(r.productById(l.arroz)!!, 1.0), CartLine.of(r.productById(l.tubo)!!, 1.0)), null, "Consumidor final", 0,
            PaymentMethods.CASH, 31_500, null, "equipo-viejo", null, "Ana", Time.now())
        val json = Op.json.encodeToString(Op.serializer(), old).replace(",\"areaId\":null", "")
        assertTrue("areaId" !in json)
        val id = r.applyLocal(Op.json.decodeFromString(Op.serializer(), json)).jsonPrimitive.content.toLong()
        assertEquals(Areas.MIXED, r.saleById(id)!!.areaId)
        assertEquals(listOf(l.colmado, l.ferreteria), r.saleItems(id).map { it.areaId })
        // Con las áreas apagadas nada cambia: ni áreas en la venta ni en el ticket ni en la caja.
        r.updateSettings { it.copy(areasOn = false, areaDeviceOnly = true) }
        r.setDeviceAreas(AreaDevice(r.deviceId, "Caja 1", "", listOf(l.colmado)))
        r.openCashSession(0)
        val off = r.sell(l.arroz to 1.0, l.llave to 1.0)
        assertNull(r.saleById(off)!!.areaId)
        assertTrue(r.saleItems(off).all { it.areaId == null })
        assertEquals("", r.ticketArea(r.saleById(off)!!, r.saleItems(off)))
        assertNull(r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne().areaId)
        assertNull(r.visibleAreas(r.currentSettings(), null))
        r.close()
    }

    @Test
    fun importarYExportarConLaColumnaArea(): Unit = runBlocking {
        val l = local(); val r = l.r
        val header = listOf("Código", "Nombre", "Precio", "Existencia", "Área")
        val rows = listOf(header, listOf("CEM-94", "Cemento gris 94 lb", "465", "40", "Ferretería"), listOf("SAL-01", "Salami Induveca", "320", "10", "colmado"),
            listOf("XYZ-1", "Otro", "10", "1", "Farmacia"))
        val map = ProductImport.guess(header)
        assertEquals(ImportField.AREA, map[4])
        val names = r.db.areaQueries.selectAll().executeAsList().map { it.name }.toSet()
        val view = ProductImport.preview(rows, map, true, r.db.productQueries.selectActive().executeAsList(), ImportPolicy.ADD_STOCK, "RD$", areaNames = names)
        assertEquals("El área Farmacia no existe: créala en Configuración → Áreas del negocio", view.last().note)
        val items = view.filter { it.status != com.vitrinapos.data.ImportStatus.ERROR }.mapNotNull { it.item }
        val res = r.importProducts("productos.xlsx", ImportPolicy.ADD_STOCK, items)
        assertEquals(2, res.created)
        val all = r.db.productQueries.selectActive().executeAsList()
        assertEquals(l.ferreteria, all.first { it.code == "CEM-94" }.areaId)
        assertEquals(l.colmado, all.first { it.code == "SAL-01" }.areaId)
        // Cambiar el área de uno que ya existe y deshacerlo.
        val again = listOf(header, listOf("CEM-94", "", "", "", "Colmado"))
        val upd = ProductImport.preview(again, map, true, all, ImportPolicy.PRICES, "RD$", areaNames = names, areaOf = { p -> r.db.areaQueries.selectAll().executeAsList().firstOrNull { it.id == p.areaId }?.name.orEmpty() })
        assertEquals("Área Ferretería → Colmado", upd.single().note)
        val res2 = r.importProducts("cambio.csv", ImportPolicy.PRICES, upd.mapNotNull { it.item })
        assertEquals(1, res2.updated)
        assertEquals(l.colmado, r.db.productQueries.selectByCode("CEM-94").executeAsList().single().areaId)
        r.undoImport(res2.batch)
        assertEquals(l.ferreteria, r.db.productQueries.selectByCode("CEM-94").executeAsList().single().areaId)
        // Exportar: con las áreas encendidas, la última columna es "Área".
        assertEquals("Área", ProductImport.exportHeader(true).last())
        assertEquals("Ferretería", ProductImport.exportRow(all.first { it.code == "CEM-94" }, "", true, true, true, area = "Ferretería").last())
        r.close()
    }
}
