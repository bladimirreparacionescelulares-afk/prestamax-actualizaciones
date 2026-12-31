package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.LinkState
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Sin internet la app no se queda "pensando": lo que necesita la nube avisa rápido, las ventas siguen
 * y al volver la red se reconecta sola. La red se simula con un puente que puede dejar de responder.
 */
class OfflineTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var bridge: Bridge
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()

    /**
     * Puente TCP hacia el servidor. Al "caerse el internet" las conexiones abiertas se quedan mudas
     * (no responden ni se cierran) y las nuevas no conectan, como pasa en la calle.
     */
    class Bridge(private val target: Int) {
        @Volatile var down = false
        /** Red rota "a medias" (Wi-Fi sin salida): conecta, pero nadie responde. */
        @Volatile var mute = false
        val port = ServerSocket(0).use { it.localPort }
        @Volatile private var ss: ServerSocket? = null
        private val upstream = java.util.concurrent.CopyOnWriteArrayList<Socket>()
        init { listen() }
        private fun listen() {
            val server = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", port)) }
            ss = server
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    if (mute) continue
                    thread(isDaemon = true) {
                        runCatching {
                            Socket().use { t ->
                                t.connect(InetSocketAddress("127.0.0.1", target))
                                upstream += t
                                val a = thread(isDaemon = true) { runCatching { s.getInputStream().copyTo(t.getOutputStream()) }; runCatching { t.shutdownOutput() } }
                                runCatching { t.getInputStream().copyTo(s.getOutputStream()) }
                                a.join()
                            }
                        }
                        // Sin internet la conexión del equipo no se entera: queda abierta y muda.
                        if (!down) runCatching { s.close() }
                    }
                }
            }
        }
        fun cut(halfway: Boolean = false) {
            down = true; mute = halfway
            if (!halfway) ss?.close()
            upstream.forEach { runCatching { it.close() } }; upstream.clear()
        }
        fun restore() { if (!mute) listen(); down = false; mute = false }
        fun close() { ss?.close(); upstream.forEach { runCatching { it.close() } } }
    }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        bridge = Bridge(port)
    }

    @AfterTest
    fun tearDown() {
        clients.forEach { (r, c) -> c.stop(); runCatching { r.close() } }
        bridge.close()
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun ms(start: Long) = System.currentTimeMillis() - start

    private suspend fun <T> timed(what: String, block: suspend () -> T): Pair<Result<T>, Long> {
        val t = System.currentTimeMillis()
        val r = runCatching { block() }
        val d = ms(t)
        println("[sin internet] $what: ${d} ms → ${r.exceptionOrNull()?.message ?: "bien"}")
        return r to d
    }

    @Test
    fun sinInternetNoSeTraba() = scenario(halfway = false)

    @Test
    fun wifiSinSalidaNoSeTraba() = scenario(halfway = true)

    private fun scenario(halfway: Boolean): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("red@tienda.com", "Mostrador2026", "Ana", "Colmado Ana", "GROCERY", "1234", "Caja", "Android"))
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
        repo.openCashSession(100000)
        val pid = repo.saveProduct(ProductDraft(null, "Menta", "MEN-1", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, ""))
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }

        // Se cae el internet: guardar sigue funcionando (queda en el equipo y se envía al volver la red, 1.71).
        bridge.cut(halfway)
        val first = timed("guardar un producto (primera vez)") { repo.saveProduct(ProductDraft(null, "Chicle", "CHI-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(first.first.isSuccess, "${first.first.exceptionOrNull()}")
        assertTrue(first.second < 5_000, "la primera vez se da cuenta en pocos segundos (${first.second} ms)")
        val again = timed("guardar un producto (ya se sabe que no hay red)") { repo.saveProduct(ProductDraft(null, "Galleta", "GAL-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(again.first.isSuccess, "${again.first.exceptionOrNull()}")
        assertTrue(again.second < 1_000, "ya sin red se guarda enseguida (${again.second} ms)")
        // Lo que de verdad necesita la nube avisa enseguida, sin quedarse pensando.
        val gift = timed("crear un usuario sin red") { repo.saveUser(null, "Pedro", "5678", com.vitrinapos.data.Roles.SELLER, true) }
        assertTrue(gift.first.isFailure)
        assertTrue(gift.second < 4_000, "lo que necesita la nube avisa rápido (${gift.second} ms)")
        // Varios toques seguidos no se acumulan uno detrás de otro.
        val t = System.currentTimeMillis()
        (1..3).map { i -> async { runCatching { repo.saveCategory(null, "Dulces $i", 0L) } } }.awaitAll()
        val three = ms(t)
        println("[sin internet] tres guardados a la vez: $three ms")
        assertTrue(three < 2_000, "tres toques a la vez no se encadenan ($three ms)")
        // Vender sí se puede.
        val sale = timed("vender sin internet") { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 2.0)), null, 0, PaymentMethods.CASH, 1000, null) }
        assertTrue(sale.first.isSuccess, "${sale.first.exceptionOrNull()}")
        assertTrue(sale.second < 2_000, "la venta se guarda enseguida (${sale.second} ms)")

        // Vuelve el internet: se reconecta solo y en poco tiempo, y la venta sube.
        bridge.restore()
        val back = System.currentTimeMillis()
        withTimeout(20_000) { while (c.status.value.state != LinkState.ONLINE || repo.pendingSales.value > 0) delay(100) }
        println("[sin internet] se reconectó en ${ms(back)} ms")
        val ok = timed("guardar al volver la red") { repo.saveProduct(ProductDraft(null, "Maní", "MAN-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(ok.first.isSuccess, "${ok.first.exceptionOrNull()}")
        // Lo guardado sin internet llegó a la nube, y en el equipo no quedan copias provisionales.
        val cloud = server.tenants.repo(creds.businessId)
        val names = cloud.db.productQueries.selectActive().executeAsList().map { it.code }
        assertTrue("CHI-1" in names && "GAL-1" in names && "MAN-1" in names, "$names")
        assertEquals(3, cloud.db.categoryQueries.selectAll().executeAsList().count { it.name.startsWith("Dulces") })
        withTimeout(10_000) { while (repo.db.productQueries.selectActive().executeAsList().any { com.vitrinapos.data.OfflineQueue.isProvisional(it.id) }) delay(100) }
        assertEquals(cloud.db.productQueries.selectActive().executeAsList().map { it.id }.sorted(), repo.db.productQueries.selectActive().executeAsList().map { it.id }.sorted())
    }

    /**
     * Sin internet todo el día: cambia el nombre del negocio, crea un cliente, lo corrige y le vende; otro equipo crea
     * un producto con un código que este también usó. Al volver la red todo sube en orden, la venta queda con el cliente
     * de la nube y lo que la nube no acepta se deshace aquí con un aviso.
     */
    @Test
    fun cambiosSinInternetSeEnvianAlVolver(): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("dia@tienda.com", "Mostrador2026", "Ana", "Colmado Ana", "GROCERY", "1234", "Caja", "Android"))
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
        repo.openCashSession(100000)
        val pid = repo.saveProduct(ProductDraft(null, "Menta", "MEN-1", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, ""))
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }
        val cloud = server.tenants.repo(creds.businessId)

        bridge.cut()
        repo.updateSettings { it.copy(businessName = "Colmado Ana y Hermanos") }
        assertEquals("Colmado Ana y Hermanos", repo.currentSettings().businessName)
        val cid = repo.saveClient(null, "José Pérez", "8095550000", "", "", "", "")
        assertTrue(com.vitrinapos.data.OfflineQueue.isProvisional(cid), "número provisional: $cid")
        repo.saveClient(cid, "José Pérez Gómez", "8095550000", "", "", "", "")
        val sale = repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 1.0)), repo.db.clientQueries.selectById(cid).executeAsOne(), 0, PaymentMethods.CASH, 500, null)
        assertTrue(sale < 0)
        repo.saveProduct(ProductDraft(null, "Refresco", "REF-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, ""))
        repo.adjustStock(pid, 70.0, "Conteo de la mañana")
        // Mientras tanto, otra caja (con internet) crea un producto con el mismo código.
        cloud.applyLocal(com.vitrinapos.data.Op.SaveProduct(ProductDraft(null, "Refresco rojo", "REF-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, ""), "Otra caja"))
        assertTrue(repo.pendingSales.value >= 5)

        bridge.restore()
        withTimeout(20_000) { while (c.status.value.state != LinkState.ONLINE || repo.pendingSales.value > 0) delay(100) }
        c.pull()

        assertEquals("Colmado Ana y Hermanos", cloud.currentSettings().businessName)
        val jose = cloud.db.clientQueries.selectAll().executeAsList().single { it.name.startsWith("José") }
        assertEquals("José Pérez Gómez", jose.name)
        val cloudSale = cloud.db.saleQueries.selectRecent(100).executeAsList().single { it.clientName.startsWith("José") }
        assertEquals(jose.id, cloudSale.clientId)
        assertEquals(1, cloud.db.productQueries.selectActive().executeAsList().count { it.code == "REF-1" })
        assertEquals(70.0, cloud.productById(pid)!!.stock)
        // La nube no aceptó el producto repetido: aquí se deshizo y quedó el aviso.
        val notices = repo.offlineNotices.value
        assertEquals(1, notices.size, "$notices")
        assertTrue("REF-1" in notices.single().why, notices.single().why)
        withTimeout(10_000) { while (repo.db.clientQueries.selectAll().executeAsList().any { com.vitrinapos.data.OfflineQueue.isProvisional(it.id) }) delay(100) }
        assertEquals(listOf(jose.id), repo.db.clientQueries.selectAll().executeAsList().filter { it.name.startsWith("José") }.map { it.id })
        assertEquals(listOf("Refresco rojo"), repo.db.productQueries.selectActive().executeAsList().filter { it.code == "REF-1" }.map { it.name })
        assertEquals(70.0, repo.productById(pid)!!.stock)
        assertEquals("Colmado Ana y Hermanos", repo.currentSettings().businessName)
    }

    /**
     * Farmacia sin internet: ventas con seguro (una con más cobertura que el total y otra con una ARS creada sin internet)
     * y con lotes. Al volver la red todo llega, nada se repite y la cola no se tranca aunque la ARS se haya desactivado en otra caja.
     */
    @Test
    fun farmaciaSinInternetSeEnviaAlVolver(): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("farmacia@offline.com", "Mostrador2026", "Luis", "Farmacia Sol", "PHARMACY", "1234", "Caja", "Android"))
        val dir = Files.createTempDirectory("farmacia").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        val c = CloudClient(repo, url, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        c.pull()
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        repo.currentUser.value = admin
        assertTrue(c.loginUser(admin.id, "1234"))
        repo.openCashSession(100000)
        val pid = repo.saveProduct(ProductDraft(null, "Amoxicilina 500 mg", "AMX-500", null, null, 1000, 2000, 0.0, 1.0, "und", true, true, null, ""))
        val day = 86_400_000L
        repo.savePurchase(null, "Distribuidora", "", "", System.currentTimeMillis(), listOf(com.vitrinapos.data.PurchaseLine(pid, 10.0, 1000,
            lots = listOf(com.vitrinapos.data.LotIn("A1", System.currentTimeMillis() + 30 * day, 4.0), com.vitrinapos.data.LotIn("A2", System.currentTimeMillis() + 300 * day, 6.0)))), 0, "Contado", "")
        val humano = repo.saveInsurer(null, "ARS Humano", "", 80, 30, "", "", false, true)
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }
        val cloud = server.tenants.repo(creds.businessId)

        bridge.cut()
        // Cubre más que el total: se ajusta al total aquí mismo.
        val s1 = repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 3.0)), null, 0, PaymentMethods.CASH, 0, null,
            insurance = com.vitrinapos.data.SaleInsurance(humano, "ARS Humano", "AF-1", "AUT-1", 99_999))
        assertTrue(s1 < 0)
        val local = repo.db.insuranceQueries.authBySale(s1).executeAsOne()
        assertEquals(6000L, local.covered)
        // La misma autorización no se usa dos veces, tampoco sin internet.
        assertTrue(runCatching { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 2000, null,
            insurance = com.vitrinapos.data.SaleInsurance(humano, "ARS Humano", "AF-1", "AUT-1", 500)) }.isFailure)
        // Una ARS creada sin internet y una venta con ella.
        val senasa = repo.saveInsurer(null, "Senasa", "", 90, 30, "", "", false, true)
        assertTrue(com.vitrinapos.data.OfflineQueue.isProvisional(senasa))
        repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 2.0)), null, 0, PaymentMethods.CASH, 400, null,
            insurance = com.vitrinapos.data.SaleInsurance(senasa, "Senasa", "AF-2", "AUT-2", 3600))
        // Los lotes bajan como en la nube: primero el que vence antes.
        assertEquals(listOf(5.0 to "A2"), repo.db.lotQueries.lotsOf(pid, 1).executeAsList().map { it.qty to it.lot })
        // Mientras tanto, otra caja desactiva ARS Humano.
        cloud.applyLocal(com.vitrinapos.data.Op.SaveInsurer(cloud.db.insuranceQueries.insurers().executeAsList().single { it.name == "ARS Humano" }.id,
            "ARS Humano", "", 80, 30, active = false, requireRx = false), "Otra caja")

        bridge.restore()
        withTimeout(20_000) { while (c.status.value.state != LinkState.ONLINE || repo.pendingSales.value > 0) delay(100) }
        c.pull()

        // Llegaron las dos ventas con su seguro (la cola no se trancó) y nada se repitió.
        val auths = cloud.db.insuranceQueries.authsAll().executeAsList()
        assertEquals(listOf("AUT-1" to 6000L, "AUT-2" to 3600L), auths.sortedBy { it.authCode }.map { it.authCode to it.covered })
        assertEquals(listOf("ARS Humano", "Senasa"), auths.sortedBy { it.authCode }.map { it.insurerName })
        assertEquals(5.0, cloud.productById(pid)!!.stock)
        assertEquals(listOf(5.0), cloud.db.lotQueries.lotsOf(pid, 1).executeAsList().map { it.qty })
        // En el equipo: ya sin lo provisional, igual que la nube.
        withTimeout(10_000) { while (repo.db.insuranceQueries.authsAll().executeAsList().any { it.saleId < 0 }) delay(100) }
        assertEquals(2, repo.db.insuranceQueries.authsAll().executeAsList().size)
        assertEquals(listOf(5.0), repo.db.lotQueries.lotsOf(pid, 1).executeAsList().map { it.qty })
        assertEquals(5.0, repo.productById(pid)!!.stock)
    }

    /**
     * Caja abierta y cerrada sin internet, con ventas en medio: llega a la nube con sus horas del equipo y cerrada.
     * Una venta que la nube no acepta (un paquete sin cliente) queda aparte para revisarla y no tranca la cola.
     */
    @Test
    fun cajaSinInternetYVentaRechazada(): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("caja@offline.com", "Mostrador2026", "Rosa", "Colmado Rosa", "COLMADO", "1234", "Caja", "Android"))
        val dir = Files.createTempDirectory("caja").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        val c = CloudClient(repo, url, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        c.pull()
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        repo.currentUser.value = admin
        assertTrue(c.loginUser(admin.id, "1234"))
        val pid = repo.saveProduct(ProductDraft(null, "Arroz", "ARR-1", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, ""))
        val pack = repo.saveProduct(ProductDraft(null, "Paquete 5 sesiones", "PAQ-5", null, null, 0, 5000, 0.0, 0.0, "und", false, false, null, "", sessions = 5))
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }
        val cloud = server.tenants.repo(creds.businessId)

        bridge.cut()
        val opened = System.currentTimeMillis()
        repo.openCashSession(100000)
        repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 2.0)), null, 0, PaymentMethods.CASH, 1000, null)
        // Esta la nube no la acepta (un paquete se vende con cliente): no debe trancar lo demás.
        repo.recordSale(listOf(CartLine.of(repo.productById(pack)!!, 1.0)), null, 0, PaymentMethods.CASH, 5000, null)
        repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 500, null)
        val session = repo.openCash.value ?: repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne()
        repo.closeCashSession(session, 106500, "")
        Thread.sleep(1500)

        bridge.restore()
        withTimeout(25_000) { while (c.status.value.state != LinkState.ONLINE || repo.pendingSales.value > 0) delay(100) }
        c.pull()

        // La caja llegó con la hora del equipo y cerrada; cuenta las ventas que sí entraron (1,000 + 500).
        val cs = cloud.db.cashSessionQueries.selectRecent(creds.deviceId).executeAsList().single()
        assertTrue(cs.closedAt != null, "la caja quedó cerrada en la nube")
        assertTrue(kotlin.math.abs(cs.openedAt - opened) < 5_000, "abrió a la hora del equipo")
        assertEquals(100000L + 1500L, cs.expectedAmount)
        assertEquals(2, cloud.db.saleQueries.selectRecent(100).executeAsList().size)
        // La venta que no entró quedó aparte con su aviso, y la cola está vacía.
        assertEquals(0L, repo.db.syncQueries.outboxCount().executeAsOne())
        assertTrue(repo.offlineNotices.value.any { "no entró a la nube" in it.what }, "${repo.offlineNotices.value}")
    }
}
