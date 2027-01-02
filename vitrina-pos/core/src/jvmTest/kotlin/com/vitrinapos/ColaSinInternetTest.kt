package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.LotIn
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.PayLine
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiRequest
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.RowCodec
import com.vitrinapos.net.SyncServer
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
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Lo que se hace sin internet y se envía después: una "nube" (otro Repository) y un equipo conectado a ella con una
 * red que se puede cortar. Cada prueba es una falla que se encontró y ya no pasa.
 */
class ColaSinInternetTest {
    /** La red del equipo hacia la nube: se corta con [down]; [reject] simula que la nube no acepta lo que llega. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        @Volatile var reject = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private class Par(val cloud: Repository, val device: Repository, val red: Red) {
        /** Baja lo que cambió en la nube desde la última vez (como CloudClient.pull). */
        fun pull() {
            val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            device.metaPut("lastSeq", page.last.toString())
        }

        /** Envía la cola (como CloudClient.flushOutbox). */
        suspend fun send() = device.sendOutbox { id, op ->
            if (red.reject) throw HttpStatusException(422, "La nube no lo aceptó")
            try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
    }

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun par(): Par {
        val cloud = Repository(ServerLikePlatform(dir("nube")))
        val d = dir("equipo")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        return Par(cloud, device, red).also { it.pull() }
    }

    private fun draft(name: String, code: String, stock: Double, price: Long = 500) =
        ProductDraft(null, name, code, null, null, 300, price, stock, 1.0, "und", true, true, null, "")

    @Test
    fun ajusteSinInternetNoBorraLasVentasDeOtraCaja(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Arroz", "ARR-1", 50.0))
        p.cloud.openCashSession(0)
        p.pull()
        p.red.down = true
        // Aquí se ve 50 y se cuentan 45.
        p.device.adjustStock(pid, 45.0, "Conteo")
        assertEquals(45.0, p.device.productById(pid)!!.stock)
        // Mientras tanto otra caja vende 3.
        p.cloud.recordSale(listOf(CartLine.of(p.cloud.productById(pid)!!, 3.0)), null, 0, PaymentMethods.CASH, 10_000, null)
        p.red.down = false
        p.send()
        // Antes quedaba en 45 y la venta de la otra caja se perdía; ahora se aplica la diferencia (-5).
        assertEquals(42.0, p.cloud.productById(pid)!!.stock)
        // Un equipo viejo (sin la existencia que veía) sigue funcionando: deja el valor que escribió.
        p.cloud.applyLocal(Op.AdjustStock(pid, 40.0, "Equipo viejo", "Caja"))
        assertEquals(40.0, p.cloud.productById(pid)!!.stock)
    }

    @Test
    fun abonoAUnaVentaACreditoHechaSinInternet(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Abanico", "ABA-1", 10.0, 2_000))
        val cid = p.cloud.applyLocal(Op.SaveClient(null, "Marta", "", "", "", "", "", creditLimit = 1_000_000)).jsonPrimitive.content.toLong()
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        val sale = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CREDIT, 0, null)
        assertTrue(sale < 0, "venta pendiente: $sale")
        p.device.receiveCreditPayment(cid, sale, 500, PaymentMethods.CASH)
        p.red.down = false
        p.send()
        // El abono llegó a la venta de la nube (con su número de la nube), no quedó rechazado.
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val real = p.cloud.db.saleQueries.selectRecent(10).executeAsList().single()
        val pays = p.cloud.db.creditQueries.bySale(real.id).executeAsList()
        assertEquals(listOf(500L), pays.map { it.amount })
        assertEquals(real.total - 500, real.balance)
    }

    @Test
    fun cobroYPagoRepetidosSinInternetQuedanAnotados(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Nevera", "NEV-1", 5.0, 1_000))
        val cid = p.cloud.applyLocal(Op.SaveClient(null, "Luis", "", "", "", "", "", creditLimit = 1_000_000)).jsonPrimitive.content.toLong()
        p.cloud.openCashSession(0)
        val client = p.cloud.db.clientQueries.selectById(cid).executeAsOne()
        val sale = p.cloud.recordSale(listOf(CartLine.of(p.cloud.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CREDIT, 0, null)
        val owed = p.cloud.saleById(sale)!!.balance
        val payable = p.cloud.applyLocal(Op.SavePayable(null, com.vitrinapos.data.Payables.EXPENSE, null, "Luz", "Factura de luz", "", 1_000, null, "", "")).jsonPrimitive.content.toLong()
        p.device.openCashSession(100_000)
        p.pull()

        p.red.down = true
        p.device.receiveCreditPayment(cid, null, owed, PaymentMethods.CASH)
        p.device.payPayable(payable, 1_000, PaymentMethods.CASH)
        // Mientras tanto, en otra caja, el cliente paga 600 y se paga la luz completa.
        p.cloud.receiveCreditPayment(cid, null, 600, PaymentMethods.CASH)
        p.cloud.payPayable(payable, 1_000, PaymentMethods.CARD)
        p.red.down = false
        p.send()

        // Nada se deshizo: el dinero se movió de verdad. Lo que se debía se aplicó y lo de más quedó anotado.
        assertEquals(emptyList(), p.device.offlineNotices.value)
        assertEquals(0L, p.cloud.saleById(sale)!!.balance)
        val audit = p.cloud.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().map { it.action }
        assertTrue("Abono de más para revisar" in audit, "$audit")
        assertTrue("Pago de más para revisar" in audit, "$audit")
        // La caja del equipo cuadra con lo que tiene en la mano: entró todo lo cobrado y salió todo lo pagado.
        val session = p.cloud.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()
        assertEquals(100_000L + owed - 1_000, p.cloud.expectedCashNow(session))
    }

    @Test
    fun rechazoNoDejaDatosViejos(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Jugo", "JUG-1", 10.0, 500))
        p.pull()
        p.red.down = true
        // Sin internet se le pone un código que, mientras tanto, otra caja le dio a otro producto.
        val local = p.device.productById(pid)!!
        p.device.saveProduct(draft(local.name, "REF-9", local.stock, 500).copy(id = pid))
        p.cloud.saveProduct(draft("Refresco", "REF-9", 5.0))
        // Y otra caja le sube el precio al jugo.
        p.cloud.saveProduct(draft("Jugo", "JUG-1", 10.0, 650).copy(id = pid))
        p.red.down = false
        // Llega lo nuevo de la nube y después se envía la cola: la nube no acepta el código repetido.
        p.pull()
        p.send()
        assertEquals(1, p.device.offlineNotices.value.size)
        // Se volvió a pedir lo que cambió desde el cambio rechazado: queda el precio nuevo, no la copia de antes.
        p.pull()
        val after = p.device.productById(pid)!!
        assertEquals(650L, after.price)
        assertEquals("JUG-1", after.code)
    }

    @Test
    fun ventasPendientesNoRepitenNumeroYTotalesComoEnElEquipo(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Pan", "PAN-1", 50.0, 1_180))
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val a = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 2_000, null)
        // La nube no la acepta: queda aparte en el equipo, con su P1.
        p.red.down = false; p.red.reject = true
        p.send()
        p.red.reject = false; p.red.down = true
        val b = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 2_000, null)
        val na = p.device.saleById(a)!!.number
        val nb = p.device.saleById(b)!!.number
        assertNotEquals(na, nb, "cada venta pendiente con su número")
        val total = p.device.saleById(b)!!.total
        // Mientras tanto cambian en la nube a precios sin ITBIS incluido: la venta llega con lo que se cobró.
        p.cloud.updateSettings { it.copy(pricesIncludeTax = false) }
        p.red.down = false
        p.send()
        val real = p.cloud.db.saleQueries.selectRecent(10).executeAsList().single()
        assertEquals(total, real.total)
        assertEquals(1_180L, real.total)
    }

    @Test
    fun devolucionEnOtraSucursalVuelveALaDeLaVenta(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(dir("devolucion")))
        val pid = r.saveProduct(draft("Jarabe", "JAR-1", 0.0))
        val day = 86_400_000L
        r.savePurchase(null, "Distribuidora", "", "", Time.now(), listOf(PurchaseLine(pid, 10.0, 300, lots = listOf(LotIn("L1", Time.now() + 90 * day, 10.0)))), 0, "Contado", "")
        r.openCashSession(0)
        val sale = r.recordSale(listOf(CartLine.of(r.productById(pid)!!, 4.0)), null, 0, PaymentMethods.CASH, 10_000, null)
        val norte = r.saveBranch(null, "Norte", "", "")
        r.setThisDeviceBranch(norte)
        val item = r.db.saleQueries.itemsBySale(sale).executeAsList().single()
        r.returnSale(sale, listOf(ReturnLine(item.id, 4.0)), "No le sirvió", PaymentMethods.CARD)
        // La existencia y el lote vuelven juntos a la Principal (antes la existencia iba a Norte y el lote a la Principal).
        assertEquals(10.0, r.stockByBranch(pid)[MAIN_BRANCH])
        assertEquals(0.0, r.stockByBranch(pid)[norte] ?: 0.0)
        assertEquals(listOf(10.0), r.db.lotQueries.lotsOf(pid, MAIN_BRANCH).executeAsList().map { it.qty })
        val move = r.db.stockMoveQueries.selectRecent(50).executeAsList().first { it.note.startsWith("Devolución") }
        assertEquals(MAIN_BRANCH, move.branchId)
    }

    @Test
    fun filaQueLlegaSinUnaColumnaQuedaVaciaNoEnCero() {
        val r = Repository(ServerLikePlatform(dir("filas")))
        // Una venta de un equipo viejo: sin vencimiento ni seguro.
        RowCodec.upsert(r.driver, "sale", JsonObject(mapOf(
            "id" to JsonPrimitive(77), "number" to JsonPrimitive(77), "clientName" to JsonPrimitive("Ana"), "gross" to JsonPrimitive(100),
            "discount" to JsonPrimitive(0), "tax" to JsonPrimitive(15), "total" to JsonPrimitive(100), "costTotal" to JsonPrimitive(50),
            "taxIncluded" to JsonPrimitive(1), "paymentMethod" to JsonPrimitive("EFECTIVO"), "received" to JsonPrimitive(100),
            "changeDue" to JsonPrimitive(0), "status" to JsonPrimitive("OK"), "createdAt" to JsonPrimitive(1), "deviceId" to JsonPrimitive("x"),
            "userName" to JsonPrimitive(""), "clientId" to JsonNull,
        )))
        val row = RowCodec.read(r.driver, "sale", "77")!!
        assertEquals(JsonNull, row["dueAt"], "la fecha que no vino queda vacía, no en 1970")
        assertEquals(JsonNull, row["quoteId"])
        assertEquals(1L, row["branchId"]!!.jsonPrimitive.content.toLong())
        assertEquals(0L, row["balance"]!!.jsonPrimitive.content.toLong())
        // Una membresía sin pausa.
        RowCodec.upsert(r.driver, "membership", JsonObject(mapOf(
            "id" to JsonPrimitive(5), "clientId" to JsonPrimitive(1), "productId" to JsonPrimitive(1), "status" to JsonPrimitive("ACTIVA"),
            "startedAt" to JsonPrimitive(1), "paidUntil" to JsonPrimitive(2), "createdAt" to JsonPrimitive(1), "updatedAt" to JsonPrimitive(1),
        )))
        assertEquals(JsonNull, RowCodec.read(r.driver, "membership", "5")!!["pausedAt"])
        // Una venta con seguro sin reclamación.
        RowCodec.upsert(r.driver, "insuranceAuth", JsonObject(mapOf(
            "id" to JsonPrimitive(9), "saleId" to JsonPrimitive(77), "insurerId" to JsonPrimitive(1), "covered" to JsonPrimitive(10),
            "saleTotal" to JsonPrimitive(100), "copay" to JsonPrimitive(90), "createdAt" to JsonPrimitive(1), "updatedAt" to JsonPrimitive(1),
        )))
        val auth = RowCodec.read(r.driver, "insuranceAuth", "9")!!
        assertEquals(JsonNull, auth["claimId"])
        assertEquals("", auth["authCode"]!!.jsonPrimitive.content)
    }

    @Test
    fun laColaVaEnElOrdenEnQueSeGuardoAunqueCambienLaHora() {
        val r = Repository(ServerLikePlatform(dir("cola")))
        // La hora del equipo se atrasó entre el primero y el segundo.
        r.db.syncQueries.outboxAdd("abrir-caja", "{}", null, 2_000)
        r.db.syncQueries.outboxAdd("venta", "{}", null, 1_000)
        r.db.syncQueries.outboxAdd("cerrar-caja", "{}", null, 1_500)
        assertEquals(listOf("abrir-caja", "venta", "cerrar-caja"), r.outbox().map { it.opId })
    }

    @Test
    fun laColaViejaConservaSuOrdenAlActualizar() {
        val f = File(dir("migra50"), "t.db")
        val url = "jdbc:sqlite:${f.path}"
        val props = java.util.Properties()
        com.vitrinapos.data.PooledSqliteDriver.open(url, props, com.vitrinapos.db.VitrinaDb.Schema).close()
        // Como una base de antes del paso 50: la cola sin su orden, con horas desordenadas.
        java.sql.DriverManager.getConnection(url).use { c ->
            c.createStatement().use { st ->
                st.execute("ALTER TABLE outbox DROP COLUMN seq")
                st.execute("INSERT INTO outbox(opId, payload, provisionalSaleId, createdAt) VALUES ('a', '{}', NULL, 300)")
                st.execute("INSERT INTO outbox(opId, payload, provisionalSaleId, createdAt) VALUES ('b', '{}', NULL, 100)")
                st.execute("PRAGMA user_version = 50")
            }
        }
        val d = com.vitrinapos.data.PooledSqliteDriver.open(url, props, com.vitrinapos.db.VitrinaDb.Schema)
        val db = com.vitrinapos.db.VitrinaDb(d)
        db.syncQueries.outboxAdd("c", "{}", null, 50)
        assertEquals(listOf("a", "b", "c"), db.syncQueries.outboxAll().executeAsList().map { it.opId })
        d.close()
    }

    @Test
    fun elPrincipalDeLaRedRevisaLosPermisos(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(dir("principal")))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        val seller = r.saveUser(null, "Pedro", "5678", Roles.SELLER, true)
        val gone = r.saveUser(null, "Rosa", "4321", Roles.ADMIN, false)
        val server = SyncServer(r, { "Principal" }, "Prueba")
        val payroll = Op.PayPayroll(0, 1, "[]", false)
        val advance = Op.GiveAdvance(seller, 5_000, 1, "", false)
        fun req(user: String, id: Long? = null, pin: String = "") = ApiRequest("op", user = user, userId = id, pin = pin)
        // Un vendedor no paga la nómina ni se da avances, aunque su equipo lo pida.
        assertFails { server.verified(payroll, req("Pedro"), "caja") }
        assertFails { server.verified(advance, req("Pedro", seller), "caja") }
        // Un nombre que no existe o un usuario desactivado tampoco.
        assertFails { server.verified(advance, req("Jefe"), "caja") }
        assertFails { server.verified(advance, req("Rosa", gone), "caja") }
        assertFails { server.verified(advance, req(""), "caja") }
        // El administrador sí, y la operación queda a su nombre (no al que diga el equipo).
        val (ok, actor) = server.verified(advance.copy(by = "Otro"), req("Ana", admin), "caja")
        assertEquals("Ana", actor)
        assertEquals("Ana", (ok as Op.GiveAdvance).by)
        // Ponchar desde la entrada: con su PIN; con otro PIN, no.
        val punch = Op.ClockPunch(seller, "IN", Time.now(), "Caja")
        assertFails { server.verified(punch, req("Pedro", seller, pin = "0000"), "caja") }
        assertEquals("Pedro", server.verified(punch, req("Pedro", seller, pin = "5678"), "caja").second)
        // Vender sí puede.
        server.verified(Op.RecordSale(emptyList(), null, "", 0, PaymentMethods.CASH, 0, null, "caja", seller, "Pedro", Time.now()), req("Pedro", seller), "caja")
    }

    @Test
    fun laNominaRevisaLasCuotasDeLosAvances(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(dir("nomina")))
        r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        val pedro = r.saveUser(null, "Pedro", "5678", Roles.SELLER, true)
        val luis = r.saveUser(null, "Luis", "8765", Roles.SELLER, true)
        r.applyLocal(Op.GiveAdvance(pedro, 10_000, 2, "", false))
        r.applyLocal(Op.GiveAdvance(luis, 10_000, 2, "", false))
        val adv = r.db.payrollQueries.advances().executeAsList()
        val ofPedro = adv.single { it.userId == pedro }.id
        val ofLuis = adv.single { it.userId == luis }.id
        fun line(user: Long, name: String, parts: Map<Long, Long>) = PayLine(user, name, "", 100_000, 0, 0, 0, 0, "", 0, 0, 0, parts.values.sum(), 0, "",
            0, 0, 0, 0, advanceParts = parts)
        fun pay(vararg l: PayLine) = r.applyLocal(Op.PayPayroll(0, 1_000, Payroll.encodeLines(l.toList()), false))
        assertFails { pay(line(pedro, "Pedro", mapOf(ofPedro to -5_000))) }
        assertFails { pay(line(pedro, "Pedro", mapOf(ofLuis to 5_000))) }
        // El mismo avance en dos líneas no puede descontar más de lo que falta.
        assertFails { pay(line(pedro, "Pedro", mapOf(ofPedro to 6_000)), line(pedro, "Pedro", mapOf(ofPedro to 6_000))) }
        pay(line(pedro, "Pedro", mapOf(ofPedro to 5_000)), line(luis, "Luis", mapOf(ofLuis to 5_000)))
        assertEquals(5_000L, r.db.payrollQueries.advanceById(ofPedro).executeAsOne().paidBack)
        assertNull(r.db.payrollQueries.payrollOf(5, 6).executeAsOneOrNull())
    }
}
