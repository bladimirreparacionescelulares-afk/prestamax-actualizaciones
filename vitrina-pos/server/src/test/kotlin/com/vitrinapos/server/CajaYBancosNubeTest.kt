package com.vitrinapos.server

import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.LinkState
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Caja y bancos (Fase 2) con la nube de verdad: pagar desde un banco (con su permiso), un equipo viejo que paga sin
 * decir el banco, el depósito de las tarjetas y sacar efectivo sin internet (en la cola) y terminar un cuadre.
 */
class CajaYBancosNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var bridge: OfflineTest.Bridge
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        bridge = OfflineTest.Bridge(port)
    }

    @AfterTest
    fun tearDown() {
        clients.forEach { (r, c) -> c.stop(); runCatching { r.close() } }
        bridge.close()
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    @Test
    fun pagarDesdeElBancoTarjetasYCuadreEnLaNube(): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("bancos@tienda.com", "Mostrador2026", "Ana", "Repuestos Ana", "GROCERY", "1234", "Caja", "Android"))
        val dir = Files.createTempDirectory("equipo").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        val c = CloudClient(repo, url, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        c.pull()
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        repo.currentUser.value = admin
        assertTrue(c.loginUser(admin.id, "1234"))
        val cloud = server.tenants.repo(creds.businessId)
        fun cloudBalance(id: Long) = runBlocking { cloud.moneyOverview().accounts.first { it.id == id }.balance }

        repo.openCashSession(500_000)
        val bank = repo.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 2_000_000, true, true)
        val luz = repo.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz de noviembre", "", 300_000, null, "", "")
        c.pull()

        // 1) Pagar desde el banco: en la nube baja el banco y la caja no.
        repo.payPayable(luz, 100_000, PaymentMethods.TRANSFER, bank = PayFrom(bank, Banks.FORM_CHECK, "000771"))
        assertEquals(1_900_000, cloudBalance(bank))
        c.pull()
        assertEquals(500_000, repo.expectedCashNow(repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne()))
        assertEquals(1_900_000, repo.moneyOverview().accounts.first { it.id == bank }.balance, "el equipo ve el saldo nuevo")

        // 2) Un equipo viejo manda el pago sin decir el banco: sale de la caja como siempre.
        val old = """{"op":"payablePay","payableId":$luz,"amount":50000,"method":"Efectivo","note":"","deviceId":"${repo.deviceId}","user":"Ana"}"""
        val viejo = com.vitrinapos.data.Op.json.decodeFromString(Op.serializer(), old)
        c.execute(viejo, java.util.UUID.randomUUID().toString())
        c.pull()
        assertEquals(450_000, repo.expectedCashNow(repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne()))
        assertEquals(1_900_000, cloudBalance(bank))

        // 3) Quien no tiene "Caja y bancos" paga desde la caja, pero no desde el banco.
        val sellerId = repo.saveUser(null, "Luis Gómez", "4321", Roles.SELLER, true)
        repo.setUserPermissions(sellerId, setOf(Permission.PURCHASES, Permission.CASH, Permission.SELL))
        c.pull()
        repo.currentUser.value = repo.db.appUserQueries.selectById(sellerId).executeAsOne()
        assertTrue(c.loginUser(sellerId, "4321"))
        val denied = runCatching { repo.payPayable(luz, 10_000, PaymentMethods.TRANSFER, bank = PayFrom(bank)) }
        assertTrue(denied.exceptionOrNull()?.message.orEmpty().contains("Caja y bancos"), "${denied.exceptionOrNull()}")
        repo.payPayable(luz, 10_000, PaymentMethods.CASH)
        assertEquals(1_900_000, cloudBalance(bank))
        repo.currentUser.value = admin
        assertTrue(c.loginUser(admin.id, "1234"))

        // 4) Sin internet: sacar efectivo y el depósito de las tarjetas esperan en la cola y llegan al volver la red.
        val pid = repo.saveProduct(ProductDraft(null, "Bujía", "BUJ-1", null, null, 30_000, 77_500, 50.0, 1.0, "und", true, true, null, ""))
        repeat(2) { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.CARD, 0, null) }
        c.pull()
        val cards = repo.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }
        bridge.cut()
        repo.cashFromBank(bank, 200_000, "Para cambio")
        val s = Banks.settle(155_000, 3.5, 0)
        repo.settleCards(cards.id, bank, repo.unsettledCards(cards.id), 3.5, s, "Azul", "LQ-1")
        assertEquals(2L, repo.db.syncQueries.outboxCount().executeAsOne())
        assertEquals(1_900_000 - 200_000 + s.net, repo.moneyOverview().accounts.first { it.id == bank }.balance, "el equipo ya lo cuenta")
        bridge.restore()
        withTimeout(20_000) { while (repo.db.syncQueries.outboxCount().executeAsOne() > 0L) delay(100) }
        assertEquals(1_900_000 - 200_000 + s.net, cloudBalance(bank))
        assertTrue(cloud.unsettledCards(cards.id).isEmpty())
        assertEquals(s.costs, cloud.db.bankQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().single { it.kind == Banks.FEE }.amount * -1)

        // 5) Cuadre: el archivo se lee en el equipo; al terminar, en la nube quedan las filas y la transferencia confirmada.
        val sale = repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.TRANSFER, 0, null,
            pays = listOf(com.vitrinapos.data.PayPart(PaymentMethods.TRANSFER, 77_500, accountId = bank, ref = "556120")))
        assertTrue(sale > 0, "con internet la venta va directo a la nube")
        c.pull()
        val real = cloud.db.saleQueries.selectRecent(1).executeAsList().single()
        val today = Time.local(Time.now()).date
        val csv = "Fecha;Concepto;Referencia;Retiros;Depósitos;Balance\n" +
            "%02d-%02d-%d;TRANSFERENCIA RECIBIDA;556120;;775,00;0,00\n".format(today.dayOfMonth, today.monthNumber, today.year)
        val st = BankReconcile.read(Sheets.read("bhd.csv", csv.toByteArray()))
        val list = BankReconcile.match(st.lines, repo.reconMoves(bank, st.from!!, st.to!!), repo::moveRef)
        assertEquals(real.id, list.first { it.status == BankReconcile.MATCH }.move!!.saleId)
        repo.finishRecon(bank, st, list, 1_000_000, repo.balanceAt(bank, st.to!! + 86_400_000L), "bhd.csv")
        assertEquals(Banks.OK, cloud.db.bankQueries.movesBySale(real.id).executeAsList().single().status)
        assertEquals(Banks.CONFIRMED, cloud.db.bankQueries.paysBySale(real.id).executeAsList().single().status)
        val recon = cloud.recons(bank).single()
        assertEquals(1_000_000, recon.bankBalance)
        assertTrue(recon.rows.contains("556120") && !recon.rows.contains("Balance"), recon.rows)
        repo.close()
    }
}
