package com.vitrinapos.server

import com.vitrinapos.data.CatalogApi
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.LookupGap
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.data.ScanResult
import com.vitrinapos.data.VitrinaCatalog
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Catálogo Vitrina: los negocios lo llenan al crear productos con código de barras (sin precios), las reglas de calidad
 * (dígito verificador, 2 negocios de acuerdo o uno sin conflicto, el nombre más confirmado), Open Food Facts de respaldo
 * (de mentira: las pruebas nunca salen a internet) y "Escanear y crear" de punta a punta con la nube.
 */
class CatalogoVitrinaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var url: String
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()
    private val off = FakeOff()

    /** Open Food Facts de mentira: lo que tiene, lo que falla y cuánto tarda. */
    class FakeOff : ExternalCatalog {
        val products = HashMap<String, ExternalProduct>()
        val failing = HashSet<String>()
        var slowMs = 0L
        val asked = mutableListOf<String>()
        /** Una foto de verdad (JPEG pequeño). */
        val image: ByteArray = java.io.ByteArrayOutputStream().also { out ->
            val img = java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_RGB)
            img.createGraphics().apply { color = java.awt.Color(0xE0, 0x61, 0x2F); fillRect(0, 0, 40, 40); dispose() }
            javax.imageio.ImageIO.write(img, "jpg", out)
        }.toByteArray()
        override fun product(code: String, timeoutMs: Long): ExternalProduct? {
            synchronized(asked) { asked += code }
            if (slowMs > 0) { Thread.sleep(minOf(slowMs, timeoutMs)); if (slowMs > timeoutMs) throw IOException("tardó") }
            if (code in failing) throw IOException("sin respuesta")
            return products[code]
        }
        override fun image(url: String, timeoutMs: Long): ByteArray? = image.takeIf { OpenFoodFacts.safeImageUrl(url) }
        fun count(code: String) = synchronized(asked) { asked.count { it == code } }
    }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        server.catalog.external = off
        val port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        url = "http://127.0.0.1:$port"
    }

    @AfterTest
    fun tearDown() {
        clients.forEach { (r, c) -> c.stop(); runCatching { r.close() } }
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    /** Un código EAN-13 con su dígito verificador. */
    private fun ean(base12: String): String {
        val sum = base12.reversed().mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 3 else 1 }.sum()
        return base12 + ((10 - sum % 10) % 10)
    }

    private class Shop(val repo: Repository, val cloud: CloudClient, val creds: DeviceCredentials) { var token: String? = null }

    /** Un negocio nuevo con su caja ya adentro (usuario con PIN). */
    private suspend fun shop(email: String, name: String): Shop {
        val creds = CloudClient.signup(url, SignupRequest(email, "Mostrador2026", "Dueño", name, "COLMADO", "1234", "Caja 1", "Windows"))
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
        return Shop(repo, c, creds)
    }

    private suspend fun Shop.product(name: String, code: String, cost: Long = 24_000, price: Long = 28_500, category: Long? = null, taxable: Boolean = false) =
        repo.saveProduct(ProductDraft(null, name, code, category, null, cost, price, 24.0, 0.0, "und", taxable, true, null, ""))

    private fun aportes(code: String): Int = server.control.tx { c -> c.q("SELECT count(*) FROM catalogo_aporte WHERE codigo = ?", code) { it.getInt(1) }.single() }

    /** Lo que responde la nube tal cual (para ver que no sale nada de más). */
    private fun raw(s: Shop, path: String, body: String? = null): String {
        val token = s.token ?: CloudClient.deviceToken(url, s.creds).token.also { s.token = it }
        return String(CloudClient.http(url, if (body == null) "GET" else "POST", path, body?.toByteArray(), "application/json", token, null, 5_000))
    }

    @Test
    fun losNegociosLlenanElCatalogoSinPrecios(): Unit = runBlocking {
        val arroz = ean("746123456789")
        val a = shop("ana@colmado.com", "Colmado Ana")
        val viveres = a.repo.saveCategory(null, "Víveres", 0xFF2E7D32)
        a.product("Arroz Selecto 5 lb", arroz, category = viveres)
        assertEquals(1, aportes(arroz), "al crear el producto con código de barras, va al catálogo")

        // Otro negocio lo escanea: sale con nombre, categoría y ITBIS (exento), sin precio ni costo.
        val b = shop("beto@colmado.com", "Colmado Beto")
        val scanB = ScanCreate(b.repo) { b.cloud }
        val found = scanB.scan(arroz)
        assertIs<ScanResult.FromCatalog>(found)
        assertEquals("Arroz Selecto 5 lb", found.entry.name)
        assertEquals("Víveres", found.entry.category)
        assertEquals(0.0, found.entry.itbis)
        assertNull(found.entry.price); assertNull(found.entry.cost)
        assertEquals(VitrinaCatalog.VITRINA, found.item.source)
        val body = raw(b, "/v1/catalogo/codigos", "{\"codes\":[\"$arroz\"]}")
        assertTrue(body.contains("Arroz Selecto 5 lb"), body)
        for (secret in listOf("28500", "24000", "price", "cost", "stock", "Colmado Ana", "negocio", "business", "Dueño"))
            assertFalse(body.contains(secret, ignoreCase = true), "no sale $secret: $body")

        // Beto le pone otro nombre: hay conflicto (1 contra 1) y ya no se muestra.
        scanB.save(found.entry.copy(name = "Arroz Campo 5 lb", price = 27_500, cost = 23_000))
        assertEquals(2, aportes(arroz))
        assertTrue(server.catalog.lookup(listOf(arroz)).isEmpty(), "con dos nombres distintos no se muestra")
        // Un tercero escribe lo mismo que Ana (en mayúsculas): 2 contra 1, gana el más confirmado y queda limpio.
        val c = shop("caro@colmado.com", "Colmado Caro")
        c.product("ARROZ SELECTO 5 LB", arroz)
        val back = server.catalog.lookup(listOf(arroz)).single()
        assertEquals("Arroz Selecto 5 lb", back.name)
        assertEquals(2, back.confirmed)
        // Un negocio cuenta una vez aunque lo aporte de nuevo.
        assertTrue(server.catalog.contribute(c.creds.businessId, arroz, "Arroz Selecto 5 lb", "", "und", null, null))
        assertEquals(3, aportes(arroz))

        // Códigos que no sirven a otros: dígito verificador malo y códigos internos (los que inventa la app empiezan en 2).
        val bad = arroz.dropLast(1) + ((arroz.last() - '0' + 1) % 10)
        a.product("Salami Induveca", bad)
        a.product("Queso de hoja", ean("200123456789"))
        a.product("Huevos", "HUE-01")
        assertEquals(0, aportes(bad)); assertEquals(0, aportes(ean("200123456789"))); assertEquals(0, aportes("HUE-01"))
        assertFalse(server.catalog.contribute(a.creds.businessId, ean("746000000001"), "  1 ", "", "", null, null), "un nombre que no dice nada no entra")

        // Sin "Compartir mis productos nuevos…", nada va al catálogo.
        val d = shop("dani@colmado.com", "Colmado Dani")
        d.repo.updateSettings { it.copy(shareCatalog = false) }
        val leche = ean("746111122223")
        d.product("Leche Rica 1 L", leche)
        assertEquals(0, aportes(leche))

        // Buscar por nombre (las sugerencias al escribir): solo lo que se muestra.
        assertEquals(listOf("Arroz Selecto 5 lb"), b.cloud.catalogSearch("arroz sel").map { it.name })
        assertTrue(b.cloud.catalogSearch("arroz campo").isEmpty())
        val search = raw(b, "/v1/catalogo/nombres?q=arroz")
        for (secret in listOf("28500", "price", "Colmado")) assertFalse(search.contains(secret, ignoreCase = true), search)
    }

    @Test
    fun openFoodFactsCuandoNadieLoTiene(): Unit = runBlocking {
        val galleta = ean("762230044193")
        off.products[galleta] = ExternalProduct("Galletas de soda Club Social 26 g", "Club Social", "26 g", "Galletas y dulces",
            "https://images.openfoodfacts.org/images/products/762/galleta.200.jpg")
        val s = shop("eva@colmado.com", "Colmado Eva")
        val scan = ScanCreate(s.repo) { s.cloud }
        val r = scan.scan(galleta)
        assertIs<ScanResult.FromCatalog>(r)
        assertEquals(VitrinaCatalog.OFF, r.item.source)
        assertEquals(ScanCreate.OFF, r.entry.origin)
        assertEquals("Galletas y dulces", r.entry.category)
        // La foto se baja en la nube y la caja la guarda como foto del producto.
        assertTrue(r.item.photo.startsWith("off_"))
        val photo = scan.fetchPhoto(galleta, r.item.photo)
        assertTrue(photo != null && s.repo.imageFile(photo) != null)
        // Lo de Open Food Facts se guarda: la segunda vez no se le pregunta.
        assertEquals(1, server.catalog.lookup(listOf(galleta)).size)
        assertEquals(1, off.count(galleta))
        // Lo que no tiene, también se guarda (un tiempo); un error no.
        val nada = ean("746999999990")
        assertTrue(server.catalog.lookup(listOf(nada)).isEmpty()); assertTrue(server.catalog.lookup(listOf(nada)).isEmpty())
        assertEquals(1, off.count(nada))
        val falla = ean("746888888880")
        off.failing += falla
        server.catalog.lookup(listOf(falla)); server.catalog.lookup(listOf(falla))
        assertEquals(2, off.count(falla))
        // Nunca se espera de más: si Open Food Facts tarda, la nube contesta igual (y la caja pasa a escribir el nombre).
        off.slowMs = 5_000
        val lento = ean("746777777770")
        val t0 = System.currentTimeMillis()
        val slow = scan.scan(lento)
        assertTrue(System.currentTimeMillis() - t0 < 2_600, "tardó ${System.currentTimeMillis() - t0} ms")
        assertIs<ScanResult.NotFound>(slow)
        // Un código malo ni se pregunta.
        assertTrue(server.catalog.lookup(listOf("12345678")).isEmpty())
        assertEquals(0, off.count("12345678"))
    }

    @Test
    fun soloEquiposConSesionYConLimite(): Unit = runBlocking {
        val s = shop("fer@colmado.com", "Colmado Fer")
        val noAuth = runCatching { CloudClient.http(url, "POST", "/v1/catalogo/codigos", "{\"codes\":[]}".toByteArray(), "application/json", null, null, 5_000) }.exceptionOrNull()
        assertTrue(noAuth is HttpStatusException && noAuth.code == 401, "$noAuth")
        val noPhoto = runCatching { raw(s, "/v1/catalogo/fotos/..%2Fsecreto.jpg") }.exceptionOrNull()
        assertTrue(noPhoto is HttpStatusException && noPhoto.code == 404, "$noPhoto")
        val many = (1..60).joinToString(",") { "\"${ean("746" + it.toString().padStart(9, '0'))}\"" }
        val tooMany = runCatching { raw(s, "/v1/catalogo/codigos", "{\"codes\":[$many]}") }.exceptionOrNull()
        assertTrue(tooMany is HttpStatusException && tooMany.code == 400, "$tooMany")
        // Demasiadas búsquedas seguidas desde un equipo: espera un momento.
        var limited: Throwable? = null
        repeat(130) { if (limited == null) limited = runCatching { raw(s, "/v1/catalogo/codigos", "{\"codes\":[]}") }.exceptionOrNull() }
        assertTrue(limited is HttpStatusException && (limited as HttpStatusException).code == 429, "$limited")
    }

    @Test
    fun sinInternetSeEscribeElNombre(): Unit = runBlocking {
        val s = shop("gil@colmado.com", "Colmado Gil")
        val down = object : CatalogApi {
            override suspend fun catalogLookup(codes: List<String>): List<CatalogItem> = throw IOException("Sin internet")
            override suspend fun catalogSearch(text: String): List<CatalogItem> = throw IOException("Sin internet")
            override suspend fun catalogPhoto(name: String): ByteArray? = throw IOException("Sin internet")
        }
        val scan = ScanCreate(s.repo) { down }
        val r = scan.scan(ean("746555555555"))
        assertIs<ScanResult.NotFound>(r)
        assertEquals(LookupGap.OFFLINE, r.gap)
        assertTrue(scan.suggestions("salami").isEmpty())
    }

    @Test
    fun respuestaDeOpenFoodFacts() {
        val body = """{"code":"7622300441937","status":1,"product":{"product_name":"Galletas de soda","brands":"Club Social,Mondelez",
            "quantity":"26 g","categories":"Snacks, Sweet snacks, Biscuits and cakes, Biscuits","image_front_small_url":"https://images.openfoodfacts.org/images/x.200.jpg"}}"""
        val p = OpenFoodFacts.parse(body)!!
        assertEquals("Galletas de soda Club Social 26 g", p.name)
        assertEquals("Club Social", p.brand)
        assertEquals("Galletas y dulces", p.category)
        assertNull(OpenFoodFacts.parse("""{"status":0,"status_verbose":"product not found"}"""))
        assertNull(OpenFoodFacts.parse("""{"status":1,"product":{"brands":"X"}}"""), "sin nombre no sirve")
        assertEquals("Cervezas y licores", OpenFoodFacts.category("Beverages, Alcoholic beverages, Beers"))
        assertEquals("Bebidas", OpenFoodFacts.category("en:beverages, en:sodas"))
        assertTrue(OpenFoodFacts.safeImageUrl("https://images.openfoodfacts.org/a.jpg"))
        assertFalse(OpenFoodFacts.safeImageUrl("http://images.openfoodfacts.org/a.jpg"))
        assertFalse(OpenFoodFacts.safeImageUrl("https://openfoodfacts.org.malo.com/a.jpg"))
        assertEquals("VitrinaPOS/1.0", OpenFoodFacts.USER_AGENT)
    }
}
