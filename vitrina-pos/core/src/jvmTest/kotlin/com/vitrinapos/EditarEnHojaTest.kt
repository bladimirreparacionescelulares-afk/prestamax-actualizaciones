package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EcfEntry
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SheetChange
import com.vitrinapos.data.SheetEdit
import com.vitrinapos.data.SheetEdit.Col
import com.vitrinapos.data.SheetEdit.Key
import com.vitrinapos.data.SheetEdit.Mode
import com.vitrinapos.data.SheetEdit.V
import com.vitrinapos.net.HttpStatusException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Editar en hoja (18-B): una sola operación por guardado (todo o nada), permisos por columna (el costo escondido),
 * las existencias como ajuste con su motivo, "Cambiar varios" (%, ganancia, monto, redondeo), pegar desde Excel,
 * códigos repetidos, lo que cambió en otra caja, y la cola sin internet que llega a otro equipo.
 */
class EditarEnHojaTest {
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw RuleException(e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private class Equipo(val repo: Repository, val red: Red)

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun equipo(cloud: Repository, n: String): Equipo {
        val d = dir(n)
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        pull(cloud, device)
        return Equipo(device, red)
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    private suspend fun send(cloud: Repository, device: Repository) = device.sendOutbox { id, op ->
        try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
    }

    private fun solo(): Repository = Repository(ServerLikePlatform(dir("hoja")))

    private fun draft(name: String, code: String, cost: Long, price: Long, stock: Double = 10.0, unit: String = "und") =
        ProductDraft(null, name, code, null, null, cost, price, stock, 2.0, unit, true, true, null, "")

    private fun ctx(r: Repository) = SheetEdit.Ctx(r.categories.value, r.settings.value.taxRate)

    private fun byId(r: Repository) = r.db.productQueries.selectActive().executeAsList().associateBy { it.id }

    @Test
    fun guardaTodoONada(): Unit = runBlocking {
        val r = solo()
        val arroz = r.saveProduct(draft("Arroz La Garza 5 lb", "7460001200017", 16_500, 19_500))
        val aceite = r.saveProduct(draft("Aceite Crisol 32 oz", "7460001200024", 21_000, 26_000))
        // Uno bien y otro con el código del arroz: no se guarda ninguno.
        assertFailsWith<RuleException> {
            r.editProductsBatch(listOf(SheetChange(arroz, price = 20_500), SheetChange(aceite, code = "7460001200017")), "")
        }
        assertEquals(19_500, r.productById(arroz)!!.price)
        assertEquals("7460001200024", r.productById(aceite)!!.code)
        // Un precio en 0 tampoco deja pasar nada.
        assertFailsWith<RuleException> { r.editProductsBatch(listOf(SheetChange(arroz, price = 20_500), SheetChange(aceite, price = 0)), "") }
        assertEquals(19_500, r.productById(arroz)!!.price)
        // Bien: todo junto, y queda una sola línea en la actividad.
        assertEquals(2, r.editProductsBatch(listOf(SheetChange(arroz, price = 20_500), SheetChange(aceite, cost = 22_500, price = 27_500, taxRate = 16.0)), ""))
        assertEquals(20_500, r.productById(arroz)!!.price)
        val a = r.productById(aceite)!!
        assertEquals(22_500, a.cost); assertEquals(27_500, a.price); assertEquals(16.0, a.taxRate); assertEquals(1L, a.taxable)
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.action == "Editó en hoja" }
        assertEquals(1, log.size)
        assertTrue(log.single().detail.contains("2 productos"), log.single().detail)
        // Intercambiar dos códigos en la misma hoja sí se puede.
        r.editProductsBatch(listOf(SheetChange(arroz, code = "7460001200024"), SheetChange(aceite, code = "7460001200017")), "")
        assertEquals("7460001200024", r.productById(arroz)!!.code)
        r.close()
    }

    @Test
    fun existenciasComoAjusteConSuMotivo(): Unit = runBlocking {
        val r = solo()
        val habichuela = r.saveProduct(draft("Habichuela roja Goya 15 oz", "7460001200031", 5_800, 8_000, stock = 12.0))
        val queso = r.saveProduct(draft("Queso de freír", "Q-1", 18_000, 26_500, stock = 4.5, unit = "lb"))
        val servicio = r.saveProduct(draft("Recarga", "S-1", 0, 5_000, stock = 0.0).copy(isService = true, trackStock = false))
        // Sin motivo no se guarda una existencia.
        assertFailsWith<RuleException> { r.editProductsBatch(listOf(SheetChange(habichuela, stock = 24.0)), "") }
        // Un servicio no lleva existencia.
        assertFailsWith<RuleException> { r.editProductsBatch(listOf(SheetChange(servicio, stock = 3.0)), SheetEdit.COUNT) }
        r.openCashSession(0)
        // Se veía 12; mientras tanto se vendieron 2: lo contado (24) más lo vendido después queda en 22.
        val seen = r.productById(habichuela)!!.stock
        r.recordSale(listOf(CartLine.of(r.productById(habichuela)!!, 2.0)), null, 0, PaymentMethods.CASH, 100_000, null)
        r.editProductsBatch(listOf(
            SheetChange(habichuela, stock = 24.0, was = com.vitrinapos.data.SheetValues(stock = seen)),
            SheetChange(queso, stock = 3.25, was = com.vitrinapos.data.SheetValues(stock = 4.5)),
        ), SheetEdit.reason("Conteo", ""))
        assertEquals(22.0, r.productById(habichuela)!!.stock)
        assertEquals(3.25, r.productById(queso)!!.stock)
        val (_, moves) = r.kardex(habichuela, 0, Long.MAX_VALUE)
        val adj = moves.last()
        assertEquals(MoveType.ADJUST, adj.type)
        assertEquals("Conteo (hoja)", adj.note)
        assertEquals(12.0, adj.qty)
        assertEquals("Ajuste", MoveType.label(adj.type))
        // "Otro" con su nota.
        r.editProductsBatch(listOf(SheetChange(queso, stock = 3.0)), SheetEdit.reason("Otro", "Se derritió"))
        assertEquals("Se derritió (hoja)", r.kardex(queso, 0, Long.MAX_VALUE).second.last().note)
        assertEquals("Otro (hoja)", SheetEdit.moveNote(SheetEdit.reason("Otro", "  ")))
        r.close()
    }

    @Test
    fun permisosPorColumnaYCostoEscondido(): Unit = runBlocking {
        val r = solo()
        r.saveUser(null, "Ana", "2468", Roles.SELLER, true)
        val base = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
        fun user(vararg p: Permission) = base.copy(permissions = Permissions.encode(p.toSet()))
        val price = Op.EditProductsBatch(listOf(SheetChange(1, price = 100)))
        val stock = Op.EditProductsBatch(listOf(SheetChange(1, stock = 3.0)), "Conteo")
        val cost = Op.EditProductsBatch(listOf(SheetChange(1, cost = 100)))
        // Solo editar productos: precios sí; existencias y costo no.
        val catalog = user(Permission.CATALOG_EDIT)
        assertNull(OpRules.deny(price, catalog))
        assertNotNull(OpRules.deny(stock, catalog))
        assertNotNull(OpRules.deny(cost, catalog))
        // Solo inventario: existencias sí; precios no.
        val inv = user(Permission.ADJUST_STOCK)
        assertNull(OpRules.deny(stock, inv))
        assertNotNull(OpRules.deny(price, inv))
        // El costo pide su propio permiso ("Cambiar costos en la hoja") además de editar productos; ver reportes no basta.
        assertNull(OpRules.deny(cost, user(Permission.CATALOG_EDIT, Permission.COST_EDIT)))
        assertNotNull(OpRules.deny(cost, user(Permission.CATALOG_EDIT, Permission.REPORTS)))
        assertNotNull(OpRules.deny(cost, user(Permission.REPORTS)))
        // El administrador (y el dueño) lo trae siempre; los demás roles no lo traen de entrada.
        assertTrue(Permission.COST_EDIT in Permissions.defaults(Roles.ADMIN))
        assertTrue(Permission.COST_EDIT !in Permissions.defaults(Roles.CASHIER))
        // En la ficha del producto también: un vendedor con "Crear y editar productos" pero sin "Cambiar costos" no cambia el costo.
        run {
            val pid = r.saveProduct(draft("Galleta", "GA-1", 50, 80))
            r.saveUser(null, "Vende", "1357", Roles.SELLER, true)
            val seller = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Vende" }
            r.db.appUserQueries.setPermissions(Permission.CATALOG_EDIT.name, seller.id)
            val d = draft("Galleta", "GA-1", 50, 80).copy(id = pid)
            assertFailsWith<RuleException> { r.applyLocal(Op.SaveProduct(d.copy(cost = 60), "Vende")) }
            r.applyLocal(Op.SaveProduct(d.copy(price = 90), "Vende")) // el precio sí
            r.db.appUserQueries.setPermissions("${Permission.CATALOG_EDIT.name},${Permission.COST_EDIT.name}", seller.id)
            r.applyLocal(Op.SaveProduct(d.copy(cost = 60, price = 90), "Vende"))
            assertEquals(60L, r.productById(pid)!!.cost)
        }
        // Con Reportes ve el costo pero no lo cambia (gris); con el permiso lo cambia.
        val pc = r.productById(r.saveProduct(draft("Aceite", "AC-1", 100, 200)))!!
        assertNotNull(SheetEdit.lock(pc, Col.COST, SheetEdit.Access(catalog = true, stock = true, cost = true, costEdit = false)))
        assertNull(SheetEdit.lock(pc, Col.COST, SheetEdit.Access(catalog = true, stock = true, cost = true, costEdit = true)))
        assertNotNull(OpRules.deny(price, user(Permission.SELL)))
        // La pantalla: sin ver costos no salen Costo ni Ganancia; sin inventario en el plan, ni Existencia ni Mínimo.
        val noCost = SheetEdit.Access(catalog = true, stock = false, cost = false)
        assertEquals(listOf(Col.CODE, Col.NAME, Col.CATEGORY, Col.PRICE, Col.STOCK, Col.MIN, Col.TAX), SheetEdit.columns(noCost))
        assertEquals(listOf(Col.CODE, Col.NAME, Col.CATEGORY, Col.COST, Col.PRICE, Col.GAIN, Col.TAX),
            SheetEdit.columns(SheetEdit.Access(catalog = true, stock = true, cost = true, inventory = false)))
        val p = r.productById(r.saveProduct(draft("Arroz", "A-1", 100, 200)))!!
        assertNotNull(SheetEdit.lock(p, Col.STOCK, noCost))
        assertNull(SheetEdit.lock(p, Col.PRICE, noCost))
        assertNotNull(SheetEdit.lock(p, Col.PRICE, SheetEdit.Access(catalog = false, stock = true, cost = true)))
        assertNotNull(SheetEdit.lock(p, Col.GAIN, SheetEdit.Access(true, true, true)))
        // Sin ver costos, la hoja tampoco avisa "por debajo del costo" (no se puede saber).
        val c = ctx(r)
        val pend = mapOf(Key(p.id, Col.PRICE) to "0.50")
        assertTrue(SheetEdit.issues(mapOf(p.id to p), pend, c, emptyMap(), seeCost = false).isEmpty())
        assertEquals(false, SheetEdit.issues(mapOf(p.id to p), pend, c, emptyMap(), seeCost = true)[Key(p.id, Col.PRICE)]!!.blocks)
        // IMEI, servicios y variantes: la existencia no se cambia en la hoja.
        val imei = r.productById(r.saveProduct(draft("Celular", "C-1", 100, 200, stock = 0.0).copy(serialized = true)))!!
        assertNotNull(SheetEdit.lock(imei, Col.STOCK, SheetEdit.Access(true, true, true)))
        assertTrue(SheetEdit.stockLock(imei)!!.contains("IMEI"))
        r.close()
    }

    @Test
    fun cambiarVariosALaVez(): Unit = runBlocking {
        val r = solo()
        val c = SheetEdit.Ctx(emptyList(), 18.0)
        val aceite = r.productById(r.saveProduct(draft("Aceite", "A", 22_500, 27_500)))!!
        val habichuela = r.productById(r.saveProduct(draft("Habichuela", "H", 5_800, 8_000)))!!
        val salami = r.productById(r.saveProduct(draft("Salami", "S", 14_500, 19_000)))!!
        fun price(p: com.vitrinapos.db.Product, mode: Mode, amount: Double, round: Boolean, included: Boolean = true) =
            (SheetEdit.bulkValue(p, Col.PRICE, mode, amount, round, emptyMap(), c, included) as V.Money?)?.cents
        // +5 % redondeado (la maqueta): 275 → 290 (288.75 a 5 en 5), 80 → 84, 190 → 200 (199.50).
        assertEquals(29_000, price(aceite, Mode.PERCENT, 5.0, true))
        assertEquals(8_400, price(habichuela, Mode.PERCENT, 5.0, true))
        assertEquals(20_000, price(salami, Mode.PERCENT, 5.0, true))
        // Sin redondear: al centavo.
        assertEquals(28_875, price(aceite, Mode.PERCENT, 5.0, false))
        // Bajar 10 %.
        assertEquals(7_200, price(habichuela, Mode.PERCENT, -10.0, false))
        // Sumar y restar un monto.
        assertEquals(9_000, price(habichuela, Mode.AMOUNT, 10.0, false))
        assertEquals(7_000, price(habichuela, Mode.AMOUNT, -10.0, false))
        // El mismo precio a todos.
        assertEquals(15_000, price(salami, Mode.SET, 150.0, false))
        // Ganancia sobre el costo (sin el ITBIS, como al entrar mercancía): 58 × 1.30 × 1.18 = 88.97 → 89.
        assertEquals(8_900, price(habichuela, Mode.MARGIN, 30.0, true))
        assertEquals(EcfEntry.priceForMargin(5_800, 30.0, 18.0, true), price(habichuela, Mode.MARGIN, 30.0, true))
        // Con precios sin ITBIS: 58 × 1.30 = 75.40 → 76.
        assertEquals(7_600, price(habichuela, Mode.MARGIN, 30.0, true, included = false))
        // Sin costo no hay ganancia que poner.
        val sinCosto = r.productById(r.saveProduct(draft("Sin costo", "X", 0, 1_000)))!!
        assertNull(price(sinCosto, Mode.MARGIN, 30.0, true))
        // Un precio no baja de cero: queda sin cambio para ese producto.
        assertNull(price(habichuela, Mode.AMOUNT, -100.0, false))
        // Existencias: enteras para lo que se cuenta por unidad, con decimales para lo pesado.
        assertEquals(V.Qty(13.0), SheetEdit.bulkValue(aceite, Col.STOCK, Mode.PERCENT, 25.0, false, emptyMap(), c, true))
        val queso = r.productById(r.saveProduct(draft("Queso", "Q", 100, 200, stock = 4.5, unit = "lb")))!!
        assertEquals(V.Qty(5.625), SheetEdit.bulkValue(queso, Col.STOCK, Mode.PERCENT, 25.0, false, emptyMap(), c, true))
        assertEquals(V.Qty(0.0), SheetEdit.bulkValue(aceite, Col.STOCK, Mode.AMOUNT, -50.0, false, emptyMap(), c, true))
        // Usa lo que ya está escrito en la hoja (no lo guardado).
        assertEquals(31_500, (SheetEdit.bulkValue(aceite, Col.PRICE, Mode.AMOUNT, 10.0, false, mapOf(Key(aceite.id, Col.PRICE) to "305"), c, true) as V.Money).cents)
        // Redondeo de entrar mercancía: a peso entero; de 5 en 5 desde RD$100.
        assertEquals(4_200, EcfEntry.roundPrice(4_120.0))
        assertEquals(28_500, EcfEntry.roundPrice(28_410.0))
        r.close()
    }

    @Test
    fun pegarDesdeExcel() {
        // Una columna de Excel (con el salto de línea del final).
        assertEquals(listOf(listOf("205"), listOf("275"), listOf("80")), SheetEdit.clipboard("205\r\n275\r\n80\r\n"))
        // Un bloque, con una celda entre comillas que lleva salto de línea y comillas.
        assertEquals(listOf(listOf("Arroz", "RD$ 1,200.50"), listOf("Aceite \"Crisol\"\nlitro", "45")),
            SheetEdit.clipboard("Arroz\tRD$ 1,200.50\n\"Aceite \"\"Crisol\"\"\nlitro\"\t45\n"))
        assertEquals(listOf(listOf("a", "", "c")), SheetEdit.clipboard("a\t\tc"))
        // Números como los pega Excel o los escribe la gente.
        assertEquals(1200.5, SheetEdit.number("RD$ 1,200.50"))
        assertEquals(1200.5, SheetEdit.number("1.200,50"))
        assertEquals(45.0, SheetEdit.number(" 45 "))
        assertEquals(1500.0, SheetEdit.number("RD$1,500"))
        assertNull(SheetEdit.number("doce"))
        assertNull(SheetEdit.number("12x"))
        assertNull(SheetEdit.number(""))
        // Pegar desde la fila 2, columna Precio: las celdas que no se editan se saltan.
        val cols = listOf(Col.CODE, Col.NAME, Col.PRICE, Col.GAIN, Col.STOCK)
        val (cells, skipped) = SheetEdit.paste(SheetEdit.clipboard("205\t0\t42\n275\t0\t18\n80\t0\t24\n"), listOf(10, 11, 12, 13), cols, 1, 2) { id, col -> col != Col.GAIN && !(id == 13L && col == Col.STOCK) }
        assertEquals(mapOf(Key(11, Col.PRICE) to "205", Key(11, Col.STOCK) to "42", Key(12, Col.PRICE) to "275", Key(12, Col.STOCK) to "18", Key(13, Col.PRICE) to "80"), cells)
        assertEquals(4, skipped)
    }

    @Test
    fun problemasDeLaHoja(): Unit = runBlocking {
        val r = solo()
        val cat = r.saveCategory(null, "Granos", 0xFF607D8B)
        val arroz = r.productById(r.saveProduct(draft("Arroz", "7460001200017", 16_500, 19_500)))!!
        val leche = r.productById(r.saveProduct(draft("Leche Rica", "7460001200055", 7_200, 7_500)))!!
        val funda = r.productById(r.saveProduct(draft("Galleta", "G-1", 500, 1_000).copy(packs = listOf(Pack("Funda", 24.0, 20_000, code = "FUNDA-24")))))!!
        val all = byId(r)
        val c = ctx(r)
        val owners = SheetEdit.codeOwners(all.values)
        var pend = mapOf(
            Key(leche.id, Col.CODE) to "7460001200017",   // el del arroz
            Key(arroz.id, Col.PRICE) to "doce",            // no es número
            Key(leche.id, Col.PRICE) to "65",              // por debajo del costo
            Key(funda.id, Col.CATEGORY) to "Lácteos",      // no existe
        )
        val issues = SheetEdit.issues(all, pend, c, owners)
        assertTrue(issues.getValue(Key(leche.id, Col.CODE)).blocks)
        assertTrue(issues.getValue(Key(leche.id, Col.CODE)).text.contains("Arroz"))
        assertTrue(issues.getValue(Key(arroz.id, Col.PRICE)).blocks)
        assertEquals(false, issues.getValue(Key(leche.id, Col.PRICE)).blocks)
        assertTrue(issues.getValue(Key(funda.id, Col.CATEGORY)).blocks)
        // El código de una presentación tampoco se puede usar; dos iguales en la hoja, tampoco.
        pend = mapOf(Key(arroz.id, Col.CODE) to "funda-24")
        assertTrue(SheetEdit.issues(all, pend, c, owners).getValue(Key(arroz.id, Col.CODE)).blocks)
        pend = mapOf(Key(arroz.id, Col.CODE) to "NUEVO", Key(leche.id, Col.CODE) to "nuevo")
        assertEquals(2, SheetEdit.issues(all, pend, c, owners).count { it.value.blocks })
        // Precio negativo, existencia con decimales en algo que se cuenta por unidad, ITBIS raro.
        assertEquals("El precio no puede ser negativo", SheetEdit.parse(Col.PRICE, "-5", arroz, c).second)
        assertEquals("Se cuenta por unidad: sin decimales", SheetEdit.parse(Col.STOCK, "2.5", arroz, c).second)
        assertEquals("Escribe 18, 16 o exento", SheetEdit.parse(Col.TAX, "12", arroz, c).second)
        assertEquals(V.Tax(0.0), SheetEdit.parse(Col.TAX, "Exento", arroz, c).first)
        assertEquals(V.Cat(cat), SheetEdit.parse(Col.CATEGORY, "granos", arroz, c).first)
        assertEquals(V.Money(120_050), SheetEdit.parse(Col.PRICE, "RD$ 1,200.50", arroz, c).first)
        // Escribir lo mismo que había quita el cambio (deja de estar amarillo).
        assertTrue(SheetEdit.put(emptyMap(), arroz, Col.PRICE, "195.00", c).isEmpty())
        assertEquals(1, SheetEdit.put(emptyMap(), arroz, Col.PRICE, "205", c).size)
        // El resumen y lo que se guarda (solo lo que se entiende).
        pend = mapOf(Key(arroz.id, Col.PRICE) to "205", Key(arroz.id, Col.STOCK) to "42", Key(leche.id, Col.COST) to "70", Key(leche.id, Col.CATEGORY) to "Granos")
        val s = SheetEdit.summary(pend)
        assertEquals(listOf(1, 1, 1, 1, 2), listOf(s.prices, s.costs, s.stocks, s.others, s.products))
        val ch = SheetEdit.changes(all, pend, c)
        assertEquals(2, ch.size)
        val a = ch.first { it.id == arroz.id }
        assertEquals(20_500, a.price); assertEquals(42.0, a.stock); assertEquals(19_500, a.was!!.price); assertEquals(10.0, a.was!!.stock)
        assertEquals(cat, ch.first { it.id == leche.id }.categoryId)
        // El guardado frena el código repetido aunque la pantalla no lo hubiera visto.
        assertFailsWith<RuleException> { r.editProductsBatch(listOf(SheetChange(leche.id, code = "FUNDA-24")), "") }
        r.close()
    }

    @Test
    fun loQueCambioEnOtraCaja(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz", "A-1", 16_500, 19_500))
        val aceite = cloud.saveProduct(draft("Aceite", "B-1", 21_000, 26_000))
        val caja1 = equipo(cloud, "caja1")
        val caja2 = equipo(cloud, "caja2")
        // La caja 1 carga la hoja.
        val base = byId(caja1.repo)
        val c = ctx(caja1.repo)
        val pend = mapOf(Key(arroz, Col.PRICE) to "205", Key(aceite, Col.PRICE) to "275")
        // Mientras tanto la caja 2 cambia el precio del arroz.
        caja2.repo.editProductsBatch(listOf(SheetChange(arroz, price = 21_000, was = com.vitrinapos.data.SheetValues(price = 19_500))), "")
        pull(cloud, caja1.repo)
        val now = byId(caja1.repo)
        val conflicts = SheetEdit.conflicts(base, now, pend, c)
        assertEquals(1, conflicts.size)
        assertEquals(listOf("195.00", "205.00", "210.00"), conflicts.single().let { listOf(it.was, it.mine, it.theirs) })
        // Si se manda igual (sin revisar), la nube no lo pisa: no se guarda nada.
        assertFailsWith<RuleException> { caja1.repo.editProductsBatch(SheetEdit.changes(base, pend, c), "") }
        assertEquals(26_000, cloud.productById(aceite)!!.price)
        // "Dejar el mío": la hoja toma lo de ahora como base y se guarda.
        val kept = base + (arroz to now.getValue(arroz))
        assertTrue(SheetEdit.conflicts(kept, now, pend, c).isEmpty())
        caja1.repo.editProductsBatch(SheetEdit.changes(kept, pend, c), "")
        assertEquals(20_500, cloud.productById(arroz)!!.price)
        assertEquals(27_500, cloud.productById(aceite)!!.price)
        // Un producto borrado en otra caja sale como conflicto.
        cloud.deleteProduct(aceite)
        pull(cloud, caja1.repo)
        val gone = SheetEdit.conflicts(kept, byId(caja1.repo), mapOf(Key(aceite, Col.PRICE) to "300"), c)
        assertEquals("Lo borraron", gone.single().theirs)
        listOf(cloud, caja1.repo, caja2.repo).forEach { it.close() }
    }

    @Test
    fun sinInternetEsperaEnLaColaYLlegaAOtraCaja(): Unit = runBlocking {
        val cloud = solo()
        val arroz = cloud.saveProduct(draft("Arroz", "A-1", 16_500, 19_500, stock = 40.0))
        val cafe = cloud.saveProduct(draft("Café Santo Domingo", "C-1", 31_000, 39_500, stock = 15.0))
        val caja1 = equipo(cloud, "cola1")
        val caja2 = equipo(cloud, "cola2")
        assertTrue(OfflineQueue.allowed(Op.EditProductsBatch(emptyList())))
        caja1.red.down = true
        val base = byId(caja1.repo)
        val c = ctx(caja1.repo)
        val pend = mapOf(Key(arroz, Col.PRICE) to "205", Key(cafe, Col.STOCK) to "20")
        caja1.repo.editProductsBatch(SheetEdit.changes(base, pend, c), SheetEdit.COUNT)
        // En la caja 1 ya se ve; en la nube todavía no.
        assertEquals(20_500, caja1.repo.productById(arroz)!!.price)
        assertEquals(20.0, caja1.repo.productById(cafe)!!.stock)
        assertEquals(19_500, cloud.productById(arroz)!!.price)
        assertEquals(1L, caja1.repo.db.syncQueries.outboxCount().executeAsOne())
        // Mientras tanto otra caja cambió el precio del arroz: lo que esperó en la cola se guarda igual (no se pierde).
        cloud.editProductsBatch(listOf(SheetChange(arroz, price = 19_900)), "")
        caja1.red.down = false
        send(cloud, caja1.repo)
        assertEquals(0L, caja1.repo.db.syncQueries.outboxCount().executeAsOne())
        assertEquals(20_500, cloud.productById(arroz)!!.price)
        assertEquals(20.0, cloud.productById(cafe)!!.stock)
        assertEquals("Conteo (hoja)", cloud.kardex(cafe, 0, Long.MAX_VALUE).second.last().note)
        // La otra caja lo recibe.
        pull(cloud, caja2.repo)
        assertEquals(20_500, caja2.repo.productById(arroz)!!.price)
        assertEquals(20.0, caja2.repo.productById(cafe)!!.stock)
        listOf(cloud, caja1.repo, caja2.repo).forEach { it.close() }
    }

    @Test
    fun subirDeExcelQuedaEnLaHoja(): Unit = runBlocking {
        val r = solo()
        r.saveCategory(null, "Granos", 0xFF607D8B)
        val arroz = r.productById(r.saveProduct(draft("Arroz", "7460001200017", 16_500, 19_500)))!!
        val aceite = r.productById(r.saveProduct(draft("Aceite", "7460001200024", 21_000, 26_000)))!!
        val c = ctx(r)
        val rows = SheetEdit.exportRows(listOf(arroz, aceite), mapOf(Key(arroz.id, Col.PRICE) to "205"), c, seeCost = true, stock = true)
        assertEquals("205.00", rows[1][4])
        // Se cambia en Excel: el precio del aceite, su existencia y una fila de un producto que no existe.
        val edited = rows.map { it.toMutableList() }.also { it[2][4] = "RD$ 275"; it[2][5] = "18"; it[2][2] = "Granos" } +
            listOf(listOf("999", "Nuevo", "", "", "50", "", "", "und", "18", "", "", "", ""))
        val loaded = SheetEdit.fromFile(edited, listOf(arroz, aceite), c, emptyMap()) { _, _ -> true }
        assertEquals(2, loaded.products)
        assertEquals(1, loaded.notFound)
        assertEquals("205.00", loaded.pending[Key(arroz.id, Col.PRICE)])
        assertEquals("275.00", loaded.pending[Key(aceite.id, Col.PRICE)])
        assertEquals("18", loaded.pending[Key(aceite.id, Col.STOCK)])
        assertEquals("Granos", loaded.pending[Key(aceite.id, Col.CATEGORY)])
        // Lo que no se puede cambiar (sin permiso de inventario) no entra.
        val noStock = SheetEdit.fromFile(edited, listOf(arroz, aceite), c, emptyMap()) { _, col -> col != Col.STOCK }
        assertNull(noStock.pending[Key(aceite.id, Col.STOCK)])
        // Nada se guardó: queda en la hoja hasta "Guardar".
        assertEquals(26_000, r.productById(aceite.id)!!.price)
        r.close()
    }
}
