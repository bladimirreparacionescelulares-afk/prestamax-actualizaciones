package com.vitrinapos

import com.vitrinapos.data.Butcher
import com.vitrinapos.data.CutLine
import com.vitrinapos.data.MeatInfo
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_MEAT
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Carnicería (Fase 1): comprar por kilo y vender por libra (conversión y precio sugerido), recibir la carne como una compra
 * (los cortes listos entran en libras; las piezas quedan en kilos por despiezar), el aviso de que subió, despiezar con el
 * costo repartido según lo que vale cada corte (los números de la maqueta, al centavo), la merma, "Como la última vez",
 * la sincronización, los permisos y la red del local.
 */
class CarniceriaTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "carniceria"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private suspend fun Repository.meat(name: String, price: Long, unit: String = "lb", cost: Long = 0, meat: MeatInfo? = null, stock: Double = 0.0): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, stock, 0.0, unit, true, true, null, "", meat = meat)))!!

    private suspend fun Repository.pig() = meat("Cerdo entero", 30_000, "kg", meat = MeatInfo(carcass = true))

    private fun near(a: Double, b: Double, eps: Double = 0.001) = assertTrue(abs(a - b) < eps, "$a ≠ $b")

    /** Los cortes de la maqueta: Chuleta 40 lb a 200, Masita 60 a 180, Costilla 25 a 190, Tocino 20 a 120 y Patas 15 a 60. */
    private suspend fun Repository.cuts(): List<com.vitrinapos.db.Product> = listOf(
        meat("Chuleta", 20_000), meat("Masita / pierna", 18_000), meat("Costilla", 19_000), meat("Tocino y piel", 12_000), meat("Patas y cabeza", 6_000),
    )

    private val mockLbs = listOf(40.0, 60.0, 25.0, 20.0, 15.0)

    // ---------------- 1 · Ficha: comprar por kilo, vender por libra ----------------

    @Test
    fun kiloALibraYPrecioSugerido() {
        // RD$420 el kilo → te sale a RD$190.51 la libra (1 kilo = 2.2046 libras).
        assertEquals(19_051, Butcher.sellCost(42_000, "kg", "lb"))
        assertEquals(42_000, Butcher.buyCost(19_051, "kg", "lb"))
        // RD$330 el kilo se guarda como 149.69 la libra; al volver al kilo sale 330, no 330.01.
        assertEquals(14_969, Butcher.sellCost(33_000, "kg", "lb"))
        assertEquals(33_000, Butcher.buyCost(14_969, "kg", "lb"))
        assertEquals("1 kilo = 2.2046 libras", Butcher.factorText("kg", "lb"))
        near(2.2046, Butcher.factor("kg", "lb"), 0.0001)
        // 10 kg entran como 22.05 lb.
        near(22.046, Butcher.sellQty(10.0, "kg", "lb"))
        // Precio sugerido por libra: 20 % · RD$229, 30 % · RD$248, 40 % · RD$267 (pesos enteros, ganancia sobre el costo).
        assertEquals(listOf(22_900L, 24_800L, 26_700L), Butcher.SUGGESTED.map { Butcher.suggested(19_051, it) })
        // Ganas RD$57.49 por libra (30 %).
        assertEquals(5_749, 24_800L - 19_051)
        assertEquals(30, Butcher.gainPct(19_051, 24_800))
        assertEquals(30, Butcher.suggestedPct(19_051, 24_800))
        assertNull(Butcher.suggestedPct(19_051, 25_000))
        // Libra a onza y kilo a kilo.
        assertEquals(1_000, Butcher.sellCost(16_000, "lb", "oz"))
        assertFalse(Butcher.differs("lb", ""))
        assertFalse(Butcher.differs("lb", "lb"))
        assertTrue(Butcher.differs("lb", "kg"))
        assertFalse(Butcher.differs("und", "kg"))
    }

    @Test
    fun laFichaGuardaComoSeCompraYSiSeDespieza(): Unit = runBlocking {
        val r = repo()
        // El costo se guarda por libra (como en toda la app); "La compro por" Kilo queda en el producto.
        val molida = r.meat("Carne molida de res", 24_800, "lb", cost = Butcher.sellCost(42_000, "kg", "lb"), meat = MeatInfo(buyUnit = "kg"))
        assertEquals("kg", molida.buyUnit)
        assertEquals(19_051, molida.cost)
        assertEquals("kg", Butcher.buyUnitOf(molida))
        // Igual que la de venta: no se guarda.
        val queso = r.meat("Queso de freír", 25_000, "lb", meat = MeatInfo(buyUnit = "lb"))
        assertEquals("", queso.buyUnit)
        // Una pieza para despiezar se guarda en kilos, sin "La compro por".
        val pig = r.meat("Cerdo entero", 30_000, "kg", meat = MeatInfo(buyUnit = "lb", carcass = true))
        assertEquals(1, pig.carcass)
        assertEquals("", pig.buyUnit)
        // Por unidad no puede ser pieza ni comprarse por kilo.
        val salami = r.meat("Salami", 15_000, "und", meat = MeatInfo(buyUnit = "kg", carcass = true))
        assertEquals(0, salami.carcass)
        assertEquals("", salami.buyUnit)
        // Sin la parte de carnicería (pantallas de antes) no se toca.
        r.saveProduct(ProductDraft(molida.id, molida.name, molida.code, null, null, molida.cost, 25_000, 0.0, 0.0, "lb", true, true, null, ""))
        assertEquals("kg", r.productById(molida.id)!!.buyUnit)
        r.close()
    }

    // ---------------- 2 · Recibir carne ----------------

    @Test
    fun recibirCarneEsUnaCompra(): Unit = runBlocking {
        val r = repo()
        val supplier = r.saveSupplier(null, "Granja Los Pinos", "", "", "", "", "", "")
        val pig = r.pig()
        val molida = r.meat("Carne molida de res", 24_800, "lb", meat = MeatInfo(buyUnit = "kg"))
        // Cerdo entero 80 kg × RD$210 (para despiezar) y Carne molida 10 kg × RD$420 (corte listo: entran 22.05 lb).
        val lines = listOf(
            PurchaseLine(pig.id, 80.0, 21_000, buyQty = 80.0, buyUnit = "kg", buyCost = 21_000),
            PurchaseLine(molida.id, Butcher.sellQty(10.0, "kg", "lb"), Butcher.sellCost(42_000, "kg", "lb"), buyQty = 10.0, buyUnit = "kg", buyCost = 42_000),
        )
        assertEquals(1_680_000, lines[0].total)
        assertEquals(420_000, lines[1].total)
        val id = r.savePurchase(r.db.supplierQueries.selectById(supplier).executeAsOne(), "Granja Los Pinos", "", "", Time.now(), lines, 0, PaymentMethods.CREDIT, "Recibir carne")
        // El total cuadra con la factura (sin los centavos del redondeo de la libra).
        val purchase = r.purchaseById(id)!!
        assertEquals(2_100_000, purchase.total)
        assertEquals(supplier, purchase.supplierId)
        // A crédito: queda en cuentas por pagar.
        val payable = r.db.payableQueries.byPurchase(id).executeAsOne()
        assertEquals(2_100_000, payable.amount)
        // El corte listo entra en libras con su costo por libra; la pieza queda en kilos por despiezar.
        val m = r.productById(molida.id)!!
        near(22.046, m.stock)
        assertEquals(19_051, m.cost)
        val p = r.productById(pig.id)!!
        near(80.0, p.stock)
        assertEquals(21_000, p.cost)
        assertEquals(listOf(pig.id), Butcher.pending(listOf(p, m)).map { it.id })
        // Se recuerda cómo se compró.
        val items = r.purchaseItems(id)
        assertEquals(10.0, items.first { it.productId == molida.id }.buyQty)
        assertEquals("kg", items.first { it.productId == molida.id }.buyUnit)
        assertEquals(42_000, items.first { it.productId == molida.id }.buyCost)
        assertEquals(MoveType.PURCHASE, r.movesByProduct(molida.id).first().type)
        r.close()
    }

    @Test
    fun avisaSiLaCarneSubio(): Unit = runBlocking {
        val r = repo()
        val pig = r.pig()
        assertNull(r.lastBuyCost(pig))
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pig.id, 80.0, 19_500, buyQty = 80.0, buyUnit = "kg", buyCost = 19_500)), 0, "Contado", "")
        val before = r.lastBuyCost(r.productById(pig.id)!!)
        assertEquals(19_500, before)
        // Hoy a RD$210 el kilo: "Cerdo entero subió: antes RD$195 el kilo."
        assertEquals(19_500, Butcher.rose(before, 21_000))
        assertNull(Butcher.rose(before, 19_000))
        assertEquals("Cerdo entero subió: antes RD$195 el kilo.", Butcher.roseText("Cerdo entero", 19_500, "kg", "RD$"))
        // Una compra de antes (sin cómo se compró) se pasa a kilos desde el costo por libra.
        val molida = r.meat("Carne molida de res", 24_800, "lb", meat = MeatInfo(buyUnit = "kg"))
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(molida.id, 20.0, 19_051)), 0, "Contado", "")
        assertEquals(42_000, r.lastBuyCost(r.productById(molida.id)!!))
        r.close()
    }

    // ---------------- 3 · Despiezar ----------------

    @Test
    fun repartoDelCostoConLosNumerosDeLaMaqueta() {
        val names = listOf("Chuleta", "Masita / pierna", "Costilla", "Tocino y piel", "Patas y cabeza")
        val prices = listOf(20_000L, 18_000L, 19_000L, 12_000L, 6_000L)
        val plan = Butcher.plan(1_680_000, 80.0, "kg", names.indices.map { Butcher.CutInput(it.toLong(), names[it], mockLbs[it], "lb", prices[it]) })
        // cuesta/lb: 125.14 · 112.63 · 118.88 · 75.08 · 37.54
        assertEquals(listOf(12_514L, 11_263L, 11_888L, 7_508L, 3_754L), plan.cuts.map { it.unitCost })
        // Los centavos cuadran exactamente con lo que costó la pieza.
        assertEquals(1_680_000, plan.cuts.sumOf { it.cost })
        // Si lo vendes todo: RD$26,850 · ganas RD$10,050.
        assertEquals(2_685_000, plan.value)
        assertEquals(1_005_000, plan.gain)
        // 80 kg = 176.37 lb; vendible 160 lb (90.7 %); hueso y grasa 16.37 lb (9.3 %).
        assertEquals("lb", plan.show)
        near(176.37, plan.pieceShown, 0.005)
        near(160.0, plan.sellableShown)
        near(16.37, plan.lossShown, 0.005)
        assertEquals("90.7", String.format(java.util.Locale.US, "%.1f", plan.sellablePct))
        assertEquals("9.3", String.format(java.util.Locale.US, "%.1f", plan.lossPct))
        near(7.4252, plan.loss, 0.0005)
        assertFalse(plan.over)
        // La chuleta carga más costo por libra que las patas.
        assertTrue(plan.cuts[0].unitCost > plan.cuts[4].unitCost)
        // El reparto siempre cuadra, también con números feos.
        val odd = Butcher.allocate(1_000_001, listOf(BigDecimal("1"), BigDecimal("1"), BigDecimal("1")))
        assertEquals(1_000_001, odd.sum())
        assertEquals(listOf(333_334L, 333_334L, 333_333L), odd)
        // Más cortes que la pieza: se avisa.
        assertTrue(Butcher.plan(100_000, 1.0, "kg", listOf(Butcher.CutInput(1, "x", 3.0, "lb", 100))).over)
    }

    @Test
    fun despiezarPasaAlInventarioConMerma(): Unit = runBlocking {
        val r = repo()
        val pig = r.pig()
        val cuts = r.cuts()
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pig.id, 80.0, 21_000, buyQty = 80.0, buyUnit = "kg", buyCost = 21_000)), 0, "Contado", "")
        val id = r.breakDown(pig.id, 80.0, cuts.mapIndexed { i, c -> CutLine(c.id, mockLbs[i]) })
        // Sale la pieza: ya no queda por despiezar.
        val p = r.productById(pig.id)!!
        near(0.0, p.stock)
        assertTrue(Butcher.pending(listOf(p)).isEmpty())
        // Cada corte entra con su costo repartido.
        val after = cuts.map { r.productById(it.id)!! }
        assertEquals(mockLbs, after.map { it.stock })
        assertEquals(listOf(12_514L, 11_263L, 11_888L, 7_508L, 3_754L), after.map { it.cost })
        // En Movimientos: "Despiece: Cerdo entero → Chuleta", con el costo por libra.
        val chuletaMove = r.movesByProduct(cuts[0].id).first()
        assertEquals(MoveType.BREAKDOWN, chuletaMove.type)
        assertEquals("Despiece", MoveType.label(chuletaMove.type))
        assertEquals("Despiece: Cerdo entero → Chuleta", chuletaMove.note)
        assertEquals(12_514, chuletaMove.unitCost)
        // La pieza: lo que pasó a cortes y el hueso y la grasa como merma (sin costo: ya está en los cortes).
        val pieceMoves = r.movesByProduct(pig.id)
        val out = pieceMoves.first { it.type == MoveType.BREAKDOWN }
        val loss = pieceMoves.first { it.type == MoveType.LOSS }
        near(-(80.0 - 7.4252), out.qty, 0.0005)
        assertTrue(out.note.startsWith("Despiece: Cerdo entero → Chuleta, Masita / pierna"))
        near(-7.4252, loss.qty, 0.0005)
        assertEquals(0, loss.unitCost)
        assertEquals("Hueso y grasa · Despiece de Cerdo entero", loss.note)
        assertTrue(r.lossesBetween(0, Long.MAX_VALUE).any { it.productId == pig.id })
        // El despiece queda guardado: los centavos de los cortes suman lo que costó la pieza.
        val b = r.breakdownById(id)!!
        assertEquals(1_680_000, b.cost)
        assertEquals(2_685_000, b.saleValue)
        near(7.4252, b.lossQty, 0.0005)
        val saved = Butcher.cutsOf(b.cuts)
        assertEquals(1_680_000, saved.sumOf { it.cost })
        assertEquals(listOf("Chuleta", "Masita / pierna", "Costilla", "Tocino y piel", "Patas y cabeza"), saved.map { it.name })
        // Lo que rinde cada corte (en % del peso de la pieza).
        near(40.0 / Butcher.factor("kg", "lb") / 80.0 * 100, Butcher.yields(b).first().second, 0.01)
        r.close()
    }

    @Test
    fun despiezarUnaDeVariasPiezasYComoLaUltimaVez(): Unit = runBlocking {
        val r = repo()
        val pig = r.pig()
        val cuts = r.cuts()
        // Llegaron dos cerdos (160 kg): se despieza uno.
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pig.id, 160.0, 21_000, buyQty = 160.0, buyUnit = "kg", buyCost = 21_000)), 0, "Contado", "")
        r.breakDown(pig.id, 80.0, cuts.mapIndexed { i, c -> CutLine(c.id, mockLbs[i]) })
        near(80.0, r.productById(pig.id)!!.stock)
        assertEquals(listOf(pig.id), Butcher.pending(listOf(r.productById(pig.id)!!)).map { it.id })
        // La próxima vez (90 kg) los cortes salen en la misma proporción: solo se ajustan.
        val last = r.breakdownsOf(pig.id).first()
        val pre = Butcher.prefill(last, 90.0, "kg")
        assertEquals(cuts.map { it.id }, pre.map { it.first.productId })
        assertEquals(listOf(45.0, 67.5, 28.1, 22.5, 16.9), pre.map { it.second })
        // Con el segundo, el costo de los cortes se promedia con lo que ya había (como una compra).
        r.breakDown(pig.id, 80.0, cuts.mapIndexed { i, c -> CutLine(c.id, mockLbs[i]) })
        assertEquals(12_514, r.productById(cuts[0].id)!!.cost)
        assertEquals(80.0, r.productById(cuts[0].id)!!.stock)
        assertEquals(2, r.breakdownsOf(pig.id).size)
        near(0.0, r.productById(pig.id)!!.stock)
        r.close()
    }

    @Test
    fun reglasDelDespiece(): Unit = runBlocking {
        val r = repo()
        val pig = r.pig()
        val cuts = r.cuts()
        val por = r.meat("Salchichón", 9_000, "und")
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pig.id, 80.0, 21_000)), 0, "Contado", "")
        // Más de lo que hay.
        assertFailsWith<RuleException> { r.breakDown(pig.id, 81.0, listOf(CutLine(cuts[0].id, 40.0))) }
        // Los cortes pesan más que la pieza.
        val e = assertFailsWith<RuleException> { r.breakDown(pig.id, 10.0, listOf(CutLine(cuts[0].id, 40.0))) }
        assertTrue(e.message!!.contains("pesan más"))
        // Sin cortes, un corte por unidad, la misma pieza o un corte dos veces.
        assertFailsWith<RuleException> { r.breakDown(pig.id, 80.0, emptyList()) }
        assertFailsWith<RuleException> { r.breakDown(pig.id, 80.0, listOf(CutLine(por.id, 4.0))) }
        assertFailsWith<RuleException> { r.breakDown(pig.id, 80.0, listOf(CutLine(pig.id, 4.0))) }
        assertFailsWith<RuleException> { r.breakDown(pig.id, 80.0, listOf(CutLine(cuts[0].id, 4.0), CutLine(cuts[0].id, 5.0))) }
        // Nada cambió.
        near(80.0, r.productById(pig.id)!!.stock)
        // Un precio nuevo para un corte lo cambia y cuenta en el reparto.
        r.breakDown(pig.id, 80.0, listOf(CutLine(cuts[0].id, 100.0, price = 21_000), CutLine(cuts[4].id, 60.0)))
        assertEquals(21_000, r.productById(cuts[0].id)!!.price)
        assertEquals(6_000, r.productById(cuts[4].id)!!.price)
        r.close()
    }

    // ---------------- Otros equipos, permisos y red ----------------

    @Test
    fun seSincronizaConOtroEquipo(): Unit = runBlocking {
        val cloud = repo("nube")
        val pig = cloud.pig()
        val molida = cloud.meat("Carne molida de res", 24_800, "lb", meat = MeatInfo(buyUnit = "kg"))
        val cuts = cloud.cuts()
        val pid = cloud.savePurchase(null, "", "", "", Time.now(), listOf(
            PurchaseLine(pig.id, 80.0, 21_000, buyQty = 80.0, buyUnit = "kg", buyCost = 21_000),
            PurchaseLine(molida.id, 22.046, 19_051, buyQty = 10.0, buyUnit = "kg", buyCost = 42_000),
        ), 0, "Contado", "")
        val bid = cloud.breakDown(pig.id, 80.0, cuts.mapIndexed { i, c -> CutLine(c.id, mockLbs[i]) })
        val device = Repository(ServerLikePlatform(dir("equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        assertTrue("breakdown" in page.changes.map { it.t }.toSet())
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(1, device.productById(pig.id)!!.carcass)
        assertEquals("kg", device.productById(molida.id)!!.buyUnit)
        assertEquals(42_000, device.purchaseItems(pid).first { it.productId == molida.id }.buyCost)
        val b = device.breakdownById(bid)!!
        assertEquals(1_680_000, Butcher.cutsOf(b.cuts).sumOf { it.cost })
        assertEquals(12_514, device.productById(cuts[0].id)!!.cost)
        assertEquals(1_680_000, RowCodec.read(cloud.driver, "breakdown", bid.toString())!!["cost"]!!.jsonPrimitive.content.toLong())
        // "Como la última vez" también en el otro equipo.
        assertEquals(1, device.breakdownsOf(pig.id).size)
    }

    @Test
    fun permisosColaYRedDelLocal(): Unit = runBlocking {
        val op = Op.BreakDown(1, 80.0, listOf(CutLine(2, 40.0)))
        // Despiezar: quien maneja el inventario o las compras; espera en la cola sin internet (como la compra).
        assertEquals(listOf(Permission.ADJUST_STOCK, Permission.PURCHASES), OpRules.permissionFor(op))
        assertTrue(OfflineQueue.allowed(op))
        val r = repo("permisos")
        r.saveUser(null, "Ana", "2468", Roles.SELLER, true)
        val base = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
        fun user(vararg p: Permission) = base.copy(permissions = Permissions.encode(p.toSet()))
        assertNotNull(OpRules.deny(op, user(Permission.SELL)))
        assertNull(OpRules.deny(op, user(Permission.ADJUST_STOCK)))
        assertNull(OpRules.deny(op, user(Permission.PURCHASES)))
        // Cambiar el precio de un corte pide además editar productos.
        val priced = op.copy(cuts = listOf(CutLine(2, 40.0, price = 21_000)))
        assertNotNull(OpRules.deny(priced, user(Permission.ADJUST_STOCK)))
        assertNull(OpRules.deny(priced, user(Permission.ADJUST_STOCK, Permission.CATALOG_EDIT)))
        // El principal lo pone a nombre de quien entró.
        assertEquals("Ana", (OpRules.stamp(op, base, "d") as Op.BreakDown).user)
        // Un principal viejo no lo entiende: red nivel 14.
        assertEquals(14, NET_LEVEL_MEAT)
        assertTrue(NET_LEVEL >= NET_LEVEL_MEAT)
        assertTrue(Butcher.needsNewPrincipal(op))
        val draft = ProductDraft(null, "A", "", null, null, 0, 100, 0.0, 0.0, "lb", true, true, null, "")
        assertFalse(Butcher.needsNewPrincipal(Op.SaveProduct(draft, "u")))
        assertFalse(Butcher.needsNewPrincipal(Op.SaveProduct(draft.copy(meat = MeatInfo()), "u")))
        assertTrue(Butcher.needsNewPrincipal(Op.SaveProduct(draft.copy(meat = MeatInfo(buyUnit = "kg")), "u")))
        assertTrue(Butcher.needsNewPrincipal(Op.SaveProduct(draft.copy(meat = MeatInfo(carcass = true)), "u")))
        // Recibir carne es una compra normal: un principal viejo la guarda igual.
        assertFalse(Butcher.needsNewPrincipal(Op.SavePurchase(null, "", "", "", 0, listOf(PurchaseLine(1, 2.0, 3, buyQty = 1.0, buyUnit = "kg", buyCost = 6)), 0, "Contado", "", "u")))
        // La operación viaja y vuelve igual.
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
        r.close()
    }

    @Test
    fun sinInternetEsperaEnLaCola(): Unit = runBlocking {
        val r = repo("sinred")
        val pig = r.pig()
        val cuts = r.cuts()
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(pig.id, 80.0, 21_000, buyQty = 80.0, buyUnit = "kg", buyCost = 21_000)), 0, "Contado", "")
        r.remote = object : com.vitrinapos.data.RemoteGateway {
            override val knownOffline = true
            override suspend fun execute(op: Op, opId: String): kotlinx.serialization.json.JsonElement = throw com.vitrinapos.data.OfflineException("Sin internet")
            override suspend fun uploadImage(name: String, file: java.io.File) {}
        }
        // Sin internet se despieza igual: queda en este equipo con número provisional y se envía al volver la red.
        val id = r.breakDown(pig.id, 80.0, cuts.mapIndexed { i, c -> CutLine(c.id, mockLbs[i]) })
        assertTrue(OfflineQueue.isProvisional(id))
        assertEquals(40.0, r.productById(cuts[0].id)!!.stock)
        assertEquals(1, r.db.syncQueries.outboxCount().executeAsOne().toInt())
    }

    @Test
    fun cuandoSaleRecibirCarne(): Unit = runBlocking {
        val r = repo("tarjeta")
        assertFalse(Butcher.shown(true, emptyList(), emptyList()))
        assertTrue(Butcher.shown(false, emptyList(), listOf("Carnicería")))
        val queso = r.meat("Queso de freír", 25_000, "lb")
        assertTrue(Butcher.shown(true, listOf(queso), emptyList()))
        assertFalse(Butcher.shown(false, listOf(queso), listOf("Supermercado")))
        val pig = r.pig()
        assertTrue(Butcher.shown(false, listOf(pig), emptyList()))
        assertEquals(listOf("Cerdo entero", "Queso de freír"), Butcher.meats(listOf(queso, pig)).map { it.name }.sorted())
        assertEquals("Quedan 2 piezas por despiezar", Butcher.pendingText(2))
        assertEquals("Queda 1 pieza por despiezar", Butcher.pendingText(1))
        r.close()
    }
}
