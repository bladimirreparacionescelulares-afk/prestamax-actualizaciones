package com.vitrinapos.server

import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Catálogo en línea (…/c/<enlace>): apagado no existe, solo da lo público, respeta lo que el dueño escondió y los precios. */
class CatalogoTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer

    @BeforeTest
    fun setUp() {
        dbName = "vc_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private val json = Json(Op.json) { explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String, type: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, type, "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)
    private suspend fun HttpClient.id(s: Session, op: Op): Long = op(s, op).body<ApiResponse>().result.jsonPrimitive.long
    private suspend fun HttpClient.catalog(slug: String): PubCatalog = json.decodeFromString(PubCatalog.serializer(), get("/v1/c/$slug/datos").bodyAsText())
    private suspend fun HttpClient.config(s: Session, c: OnlineCatalogConfig) =
        assertEquals(HttpStatusCode.OK, op(s, Op.SaveSettings(mapOf(OnlineCatalog.SETTING to OnlineCatalog.encode(c)))).status)

    @Test
    fun apagadoPublicoYEscondidos() = testApplication {
        val c = api()
        val s = c.business("bladi@tech.com", "Bladi Tech <Celular>", "PHONES")
        val celulares = c.id(s, Op.SaveCategory(null, "Celulares", 0xFF0E7C6B))
        val repuestos = c.id(s, Op.SaveCategory(null, "Repuestos", 0xFF0E7C6B))
        val suplidor = c.id(s, Op.SaveSupplier(null, "Distribuidora Secreta", "", "", "", "", "", ""))
        var code = 7460000000123L
        fun p(n: String, price: Long, stock: Double, cat: Long? = null) = ProductDraft(null, n, (code++).toString(), cat, suplidor, 123_456, price, stock, 0.0, "und", true, true, null, "")
        val a15 = c.id(s, Op.SaveProduct(p("Samsung Galaxy A15 128 GB", 1_090_000, 3.0, celulares).copy(offer = OfferInfo(990_000), description = "Pantalla de 6.5\" y 128 GB",
            imagePath = "p_a15.jpg"), "Dueño"))
        val reloj = c.id(s, Op.SaveProduct(p("Reloj inteligente S8", 230_000, 0.0), "Dueño"))
        val pantalla = c.id(s, Op.SaveProduct(p("Pantalla A10 original", 180_000, 4.0, repuestos), "Dueño"))
        val servicio = c.id(s, Op.SaveProduct(p("Cambio de pantalla", 250_000, 0.0).copy(isService = true, trackStock = false), "Dueño"))
        val viejo = c.id(s, Op.SaveProduct(p("Galaxy J7 viejo", 500_000, 2.0, celulares), "Dueño"))
        c.op(s, Op.DeleteProduct(viejo, false, "Dueño"))
        val raro = c.id(s, Op.SaveProduct(p("<img src=x onerror=alert(1)>", 10_000, 9.0), "Dueño"))
        // Variantes: una sola tarjeta con sus colores.
        val negro = c.id(s, Op.SaveProduct(p("Funda A15", 40_000, 5.0).copy(variantGroup = "g-funda", variantName = "Negro"), "Dueño"))
        val azul = c.id(s, Op.SaveProduct(p("Funda A15", 45_000, 0.0).copy(variantGroup = "g-funda", variantName = "Azul"), "Dueño"))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SavePromo(PromoDraft(name = "Combo funda + protector", kind = Promotions.COMBO,
            items = listOf(com.vitrinapos.data.ComboItem(negro, 1), com.vitrinapos.data.ComboItem(reloj, 1)), amount = 255_000), "Dueño")).status)
        val repo = server.tenants.repo(s.biz)
        File(repo.imagesDir, "p_a15.jpg").apply { parentFile.mkdirs() }.writeBytes(ByteArray(200) { 1 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        File(repo.imagesDir, "hd_cedula.jpg").writeBytes(ByteArray(200) { 2 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })

        // Apagado (y sin enlace): la página no existe.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "bladitech", "phone" to "849-409-8756"))).status)
        val off = c.get("/c/bladitech")
        assertEquals(HttpStatusCode.NotFound, off.status)
        assertTrue("Este catálogo no está disponible" in off.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/c/bladitech/datos").status)

        // Encendido desde la app (la configuración viaja como cualquier ajuste).
        c.config(s, OnlineCatalogConfig(on = true, hiddenCats = listOf(repuestos)))
        val page = c.get("/c/bladitech")
        assertEquals(HttpStatusCode.OK, page.status)
        val html = page.bodyAsText()
        assertTrue("/catalogo-app/app.js" in html && page.headers["Content-Security-Policy"]!!.contains("script-src 'self'"))
        // El nombre del negocio va escapado en el título y en lo que se comparte.
        assertTrue("<title>Bladi Tech &lt;Celular&gt; · Catálogo</title>" in html, html)
        assertFalse("<Celular>" in html)
        assertEquals(HttpStatusCode.OK, c.get("/c/BladiTech").status, "el enlace sin importar mayúsculas")
        assertEquals(HttpStatusCode.NotFound, c.get("/c/otro-negocio").status)
        assertEquals(HttpStatusCode.OK, c.get("/catalogo-app/app.js").status)
        assertEquals(HttpStatusCode.OK, c.get("/catalogo-app/inter-800.woff2").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/catalogo-app/../index.html").status)

        val raw = c.get("/v1/c/bladitech/datos").bodyAsText()
        // Solo lo público: nunca el costo, la existencia, el suplidor, el código de barras.
        for (secret in listOf("123456", "746000000012", "746000000013", "Distribuidora Secreta", "\"cost\"", "\"stock\"", "\"code\"", "\"supplier")) assertFalse(secret in raw, "se filtró $secret")
        val d = c.catalog("bladitech")
        val names = d.items.map { it.name }
        assertTrue("Samsung Galaxy A15 128 GB" in names && "Reloj inteligente S8" in names)
        assertFalse("Pantalla A10 original" in names, "categoría escondida"); assertFalse("Cambio de pantalla" in names, "el servicio no va entre los productos")
        // Los servicios van aparte, con su precio.
        assertEquals(listOf("Cambio de pantalla"), d.services.map { it.name }); assertEquals(250_000, d.services.single().price); assertEquals("", d.services.single().kind)
        assertEquals(servicio, d.services.single().id)
        // Sin foto: el dibujito del producto (o de su categoría), no una letra.
        assertEquals("⌚", d.items.single { it.id == reloj }.ic)
        assertFalse("Galaxy J7 viejo" in names, "inactivo")
        assertEquals(listOf("Celulares"), d.categories.map { it.name })
        // El texto viene como dato (la página lo pone con textContent).
        assertTrue("<img src=x onerror=alert(1)>" in names)
        val item = d.items.single { it.id == a15 }
        assertEquals(990_000, item.price); assertEquals(1_090_000, item.old); assertEquals(celulares, item.cat)
        assertEquals("Pantalla de 6.5\" y 128 GB", item.desc)
        assertEquals(listOf("/v1/c/bladitech/foto/p_a15.jpg"), item.photos)
        assertEquals("/v1/c/bladitech/mini/p_a15.jpg", item.mini)
        assertTrue(d.items.single { it.id == reloj }.out, "agotado sale marcado")
        val funda = d.items.single { it.name == "Funda A15" }
        assertEquals(listOf("Negro", "Azul"), funda.opts.map { it.name }); assertEquals(listOf(negro, azul), funda.opts.map { it.id })
        assertTrue(funda.opts[1].out); assertFalse(funda.out); assertTrue(funda.from); assertEquals(40_000, funda.price)
        assertEquals("18494098756", d.whatsapp)
        assertTrue(d.taxNote.endsWith("con ITBIS incluido"), d.taxNote)
        // Ofertas de la semana: el combo y el A15 rebajado.
        assertTrue(d.offers.any { it.title == "Combo funda + protector" && it.ids == listOf(negro, reloj) })
        assertNotNull(d.offers.firstOrNull { it.ids == listOf(a15) && it.tag.startsWith("Ahorras") })
        // Las fotos: solo las de los productos que se ven (ni documentos ni otras).
        assertEquals(HttpStatusCode.OK, c.get("/v1/c/bladitech/foto/p_a15.jpg").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/c/bladitech/foto/hd_cedula.jpg").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/c/bladitech/mini/hd_cedula.jpg").status, "la foto chica, con la misma regla")
        // Una foto que no se puede leer como imagen: se sirve la de siempre.
        assertEquals(HttpStatusCode.OK, c.get("/v1/c/bladitech/mini/p_a15.jpg").status)
        assertTrue(raw.contains("\"id\":$raro"))

        // Sin precios y sin agotados.
        c.config(s, OnlineCatalogConfig(on = true, prices = false, soldOut = false, whatsapp = false))
        val np = c.catalog("bladitech")
        assertFalse(np.prices)
        assertTrue(np.items.all { it.price == 0L && it.old == 0L && it.opts.all { o -> o.price == 0L && o.old == 0L } })
        assertFalse(np.offers.any { "RD$" in it.title || "RD$" in it.tag || "Ahorras" in it.tag })
        assertNull(np.items.firstOrNull { it.id == reloj }, "agotado escondido")
        assertTrue(np.items.any { it.name == "Funda A15 · Negro" && it.opts.isEmpty() }, "la variante agotada no sale")
        assertEquals("", np.whatsapp)
        assertEquals("consultar", np.services.single().kind, "sin precios, los servicios dicen Consultar"); assertEquals(0, np.services.single().price)
        assertFalse("990000" in c.get("/v1/c/bladitech/datos").bodyAsText())

        // Apagado otra vez: desaparece.
        c.config(s, OnlineCatalogConfig(on = false))
        assertEquals(HttpStatusCode.NotFound, c.get("/c/bladitech").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/c/bladitech/foto/p_a15.jpg").status)
    }

    @Test
    fun conVitrinaPedidosYHorario() = testApplication {
        val c = api()
        val s = c.business("super@esquina.com", "Súper La Esquina", "SUPER")
        c.id(s, Op.SaveProduct(ProductDraft(null, "Arroz Selecto 10 lb", "", null, null, 30_000, 59_000, 50.0, 0.0, "und", true, true, null, ""), "Dueño"))
        val settings = mapOf("bookingSlug" to "super-la-esquina", "modDelivery" to "true", "address" to "Calle 5 #12, Los Mina",
            "shopConfig" to Shop.encode(ShopConfig(on = true, hours = List(7) { "00:00-24:00" })), OnlineCatalog.SETTING to OnlineCatalog.encode(OnlineCatalogConfig(on = true, color = "azul")))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(settings)).status)
        val d = c.catalog("super-la-esquina")
        assertTrue(d.delivery); assertEquals("/pedidos/t/super-la-esquina", d.shopUrl)
        assertTrue(d.open); assertTrue(d.hours.startsWith("Abierto ahora · hasta"), d.hours)
        assertEquals("Los Mina", d.place)
        assertEquals("#1c2a44", d.colors[1])
        // Sin el botón "Pedir a domicilio".
        c.config(s, OnlineCatalogConfig(on = true, delivery = false))
        assertFalse(c.catalog("super-la-esquina").delivery)
        // Un negocio sin horario de Vitrina Pedidos: no sale "Abierto".
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("shopConfig" to ""))).status)
        assertEquals("", c.catalog("super-la-esquina").hours)
    }

    /**
     * Lo que más le importa al dueño: cada negocio muestra solo lo suyo, por sus categorías y como lo deja desde Vitrina. Un
     * colmado no muestra "Repuestos" si no tiene esa área o categoría con productos, ni lo que el dueño escondió.
     */
    @Test
    fun cadaNegocioSoloLoSuyo() = testApplication {
        val c = api()
        val tech = c.business("bladi@tech.com", "Bladi Tech", "PHONES")
        val colmado = c.business("colmado@esquina.com", "Colmado La Esquina", "COLMADO")
        fun p(n: String, price: Long, cat: Long?, stock: Double = 5.0) = ProductDraft(null, n, "", cat, null, price / 2, price, stock, 0.0, "und", true, true, null, "")
        // Bladi Tech: celulares, repuestos y un servicio.
        val celulares = c.id(tech, Op.SaveCategory(null, "Celulares", 0xFF0E7C6B))
        val repuestos = c.id(tech, Op.SaveCategory(null, "Repuestos", 0xFF0E7C6B))
        c.id(tech, Op.SaveProduct(p("Samsung Galaxy A15", 990_000, celulares), "Dueño"))
        c.id(tech, Op.SaveProduct(p("Batería A10", 95_000, repuestos), "Dueño"))
        c.id(tech, Op.SaveProduct(p("Cambio de batería", 50_000, null).copy(isService = true, trackStock = false), "Dueño"))
        // El colmado: granos, bebidas, un área de repuestos (escondida), un producto escondido, una categoría escondida y servicios apagados.
        val repo = server.tenants.repo(colmado.biz)
        val areaColmado = repo.applyLocal(Op.SaveArea(null, "Colmado", 0xFF0E7C6B, "")).jsonPrimitive.long
        val areaRepuestos = repo.applyLocal(Op.SaveArea(null, "Repuestos", 0xFF0E7C6B, "")).jsonPrimitive.long
        repo.applyLocal(Op.SaveSettings(mapOf("areasOn" to "true")))
        val granos = c.id(colmado, Op.SaveCategory(null, "Granos", 0xFF0E7C6B))
        val bebidas = c.id(colmado, Op.SaveCategory(null, "Bebidas", 0xFF0E7C6B))
        val limpieza = c.id(colmado, Op.SaveCategory(null, "Limpieza", 0xFF0E7C6B))
        val vacia = c.id(colmado, Op.SaveCategory(null, "Carnes", 0xFF0E7C6B))
        val motos = c.id(colmado, Op.SaveCategory(null, "Piezas de motor", 0xFF0E7C6B))
        c.id(colmado, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, granos).copy(areaId = areaColmado), "Dueño"))
        c.id(colmado, Op.SaveProduct(p("Habichuelas rojas", 9_500, granos), "Dueño"))
        val malta = c.id(colmado, Op.SaveProduct(p("Malta Morena", 4_500, bebidas), "Dueño"))
        val escondido = c.id(colmado, Op.SaveProduct(p("Ron de la casa", 45_000, bebidas), "Dueño"))
        c.id(colmado, Op.SaveProduct(p("Cloro 1 galón", 12_000, limpieza), "Dueño"))
        c.id(colmado, Op.SaveProduct(p("Bujía de motor", 30_000, motos).copy(areaId = areaRepuestos), "Dueño"))
        c.id(colmado, Op.SaveProduct(p("Hielo", 5_000, null), "Dueño"))
        c.id(colmado, Op.SaveProduct(p("Recarga de gas", 2_000, null).copy(isService = true, trackStock = false), "Dueño"))
        assertEquals(HttpStatusCode.OK, c.op(tech, Op.SaveSettings(mapOf("bookingSlug" to "bladitech"))).status)
        assertEquals(HttpStatusCode.OK, c.op(colmado, Op.SaveSettings(mapOf("bookingSlug" to "la-esquina"))).status)
        c.config(tech, OnlineCatalogConfig(on = true))
        c.config(colmado, OnlineCatalogConfig(on = true, hiddenAreas = listOf(areaRepuestos), hiddenProducts = listOf(escondido), hiddenCats = listOf(limpieza), services = false))

        val t = c.catalog("bladitech")
        assertEquals(listOf("Celulares", "Repuestos"), t.categories.map { it.name })
        assertEquals(setOf("Samsung Galaxy A15", "Batería A10"), t.items.map { it.name }.toSet())
        assertEquals(listOf("Cambio de batería"), t.services.map { it.name })

        val e = c.catalog("la-esquina")
        // Solo sus categorías con algo que se ve: ni "Repuestos" (de otro negocio), ni la de su área escondida, ni la escondida, ni la vacía.
        assertEquals(listOf("Bebidas", "Granos"), e.categories.map { it.name })
        assertEquals(setOf("Arroz Selecto 10 lb", "Habichuelas rojas", "Malta Morena", "Hielo"), e.items.map { it.name }.toSet())
        assertTrue(e.categories.none { it.id == vacia || it.id == motos || it.id == limpieza })
        assertTrue(e.categories.none { it.name == "Repuestos" }, "los repuestos son de otro negocio")
        assertEquals(1, e.categories.single { it.id == bebidas }.count, "el escondido no cuenta")
        assertTrue(e.services.isEmpty(), "servicios apagados")
        assertNull(e.items.firstOrNull { it.cat == null && it.name != "Hielo" })
        // Nada del otro negocio, ni por su número.
        assertFalse(c.get("/v1/c/la-esquina/datos").bodyAsText().contains("Samsung"))
        assertEquals(HttpStatusCode.BadRequest, c.post("/v1/c/la-esquina/evento") { setBody("""{"k":"vista","p":$escondido}"""); header("X-Forwarded-For", "10.0.0.9") }.status)
        // El dueño vuelve a mostrar el área: "Piezas de motor" sale (con su producto); la malta escondida ahora.
        c.config(colmado, OnlineCatalogConfig(on = true, hiddenProducts = listOf(malta)))
        val e2 = c.catalog("la-esquina")
        assertEquals(listOf("Bebidas", "Granos", "Limpieza", "Piezas de motor"), e2.categories.map { it.name })
        assertTrue(e2.items.none { it.id == malta }); assertTrue(e2.items.any { it.id == escondido })
        assertEquals(listOf("Recarga de gas"), e2.services.map { it.name })
        // Con las áreas apagadas en el negocio, las áreas escondidas no cuentan.
        c.config(colmado, OnlineCatalogConfig(on = true, hiddenAreas = listOf(areaRepuestos)))
        repo.applyLocal(Op.SaveSettings(mapOf("areasOn" to "false")))
        assertTrue(c.catalog("la-esquina").items.any { it.name == "Bujía de motor" })
    }

    @Test
    fun serviciosFotosChicasEstadisticasYPortada() = testApplication {
        val c = api()
        val s = c.business("spa@relax.com", "Relax Spa y Lavado", "SPA")
        fun p(n: String, price: Long) = ProductDraft(null, n, "", null, null, price / 2, price, 0.0, 0.0, "und", true, false, null, "", isService = true)
        val masaje = c.id(s, Op.SaveProduct(p("Masaje relajante", 150_000).copy(description = "60 minutos\nCon aceites"), "Dueño"))
        c.id(s, Op.SaveProduct(p("Diagnóstico", 100).copy(askPrice = com.vitrinapos.data.AskPrice(true)), "Dueño"))
        c.id(s, Op.SaveProduct(p("Lavado completo", 50_000).copy(washPrices = com.vitrinapos.data.WashPrices(mapOf("CARRO" to 50_000, "YIPETA" to 70_000))), "Dueño"))
        c.id(s, Op.SaveProduct(p("10 masajes", 900_000).copy(sessions = 10), "Dueño"))
        val foto = c.id(s, Op.SaveProduct(ProductDraft(null, "Aceite de coco", "", null, null, 10_000, 30_000, 4.0, 0.0, "und", true, true, "p_grande.png", ""), "Dueño"))
        val repo = server.tenants.repo(s.biz)
        // Una foto grande de verdad (1200 x 800): la foto chica sale de 480 px.
        val big = java.awt.image.BufferedImage(1200, 800, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        javax.imageio.ImageIO.write(big, "png", File(repo.imagesDir.apply { mkdirs() }, "p_grande.png"))
        File(repo.imagesDir, "portada_1.jpg").writeBytes(ByteArray(100) { 3 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        File(repo.imagesDir, "portada_2.jpg").writeBytes(ByteArray(100) { 4 }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "relax"))).status)
        c.config(s, OnlineCatalogConfig(on = true, cover = "portada_1.jpg"))

        val d = c.catalog("relax")
        assertEquals(listOf("Diagnóstico", "Lavado completo", "Masaje relajante"), d.services.map { it.name }, "los paquetes de sesiones no salen")
        val m = d.services.single { it.id == masaje }
        assertEquals("60 minutos", m.sub); assertEquals(150_000, m.price); assertEquals("💆", m.ic)
        assertEquals("consultar", d.services.single { it.name == "Diagnóstico" }.kind)
        d.services.single { it.name == "Lavado completo" }.let { assertEquals("desde", it.kind); assertEquals(50_000, it.price) }
        // La foto chica: JPEG de 480 px, guardada en disco para la próxima vez.
        val item = d.items.single { it.id == foto }
        assertEquals("/v1/c/relax/mini/p_grande.png", item.mini)
        val r = c.get(item.mini)
        assertEquals(HttpStatusCode.OK, r.status)
        val img = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(r.body<ByteArray>()))
        assertEquals(480, img.width); assertEquals(320, img.height)
        assertTrue(File(File(repo.imagesDir.parentFile, Catalogo.MINI_DIR), "p_grande.png.jpg").isFile)
        assertEquals(HttpStatusCode.OK, c.get(item.mini).status)

        // "Cómo le va a tu catálogo": solo cuentas (con límite de tamaño y de lo que se entiende).
        suspend fun ev(body: String) = c.post("/v1/c/relax/evento") { setBody(body); header("X-Forwarded-For", "10.0.0.7") }.status
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"visita"}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"visita"}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"whatsapp"}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"pedir"}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"vista","p":$foto}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"vista","p":$foto}"""))
        assertEquals(HttpStatusCode.NoContent, ev("""{"k":"vista","p":$masaje}"""))
        assertEquals(HttpStatusCode.BadRequest, ev("""{"k":"vista","p":999999}"""))
        assertEquals(HttpStatusCode.BadRequest, ev("""{"k":"borrar"}"""))
        assertEquals(HttpStatusCode.PayloadTooLarge, ev("""{"k":"visita","x":"${"a".repeat(400)}"}"""))
        assertEquals(HttpStatusCode.NotFound, c.post("/v1/c/no-existe/evento") { setBody("""{"k":"visita"}""") }.status)
        // La app los lee con la sesión del equipo (sin ella, no).
        assertEquals(HttpStatusCode.Unauthorized, c.get("/v1/catalogo/estadisticas").status)
        val st = json.decodeFromString(com.vitrinapos.data.CatalogStats.serializer(), c.get("/v1/catalogo/estadisticas") { header("Authorization", "Bearer ${s.token}") }.bodyAsText())
        assertEquals(2, st.visits); assertEquals(1, st.whatsapp); assertEquals(1, st.orders); assertEquals(3, st.views)
        assertEquals(listOf(foto, masaje), st.top.map { it.id }); assertEquals(2, st.top.first().n); assertEquals("Aceite de coco", st.top.first().name)
        // Lo de hace más de 90 días se borra solo.
        server.control.catalogHit(s.biz, java.sql.Date.valueOf("2020-01-01"), "visitas", null)
        server.control.catalogPurge(java.sql.Date.valueOf(com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date.toString()).let { java.sql.Date(it.time - 90L * 86_400_000L) })
        assertEquals(2, json.decodeFromString(com.vitrinapos.data.CatalogStats.serializer(),
            c.get("/v1/catalogo/estadisticas?dias=90") { header("Authorization", "Bearer ${s.token}") }.bodyAsText()).visits)

        // La portada vieja se borra al cambiarla (si nada más la usa); la que también es el logo, no.
        assertEquals(HttpStatusCode.OK, c.get("/v1/c/relax/foto/portada_1.jpg").status)
        c.config(s, OnlineCatalogConfig(on = true, cover = "portada_2.jpg"))
        assertFalse(File(repo.imagesDir, "portada_1.jpg").exists(), "la portada vieja se borró")
        assertTrue(File(repo.imagesDir, "portada_2.jpg").exists())
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("logoPath" to "portada_2.jpg"))).status)
        c.config(s, OnlineCatalogConfig(on = true, cover = ""))
        assertTrue(File(repo.imagesDir, "portada_2.jpg").exists(), "la usa el logo: no se borra")
    }

    @Test
    fun ayudas() {
        assertEquals("Los Mina", Catalogo.shortPlace("Calle 5 #12, Los Mina"))
        assertEquals("Angelina", Catalogo.shortPlace("Angelina"))
        assertEquals("", Catalogo.shortPlace("Av. 27 de Febrero #200"))
        assertEquals("&lt;b&gt; &amp; &quot;x&quot;", Catalogo.esc("<b> & \"x\""))
        val now = System.currentTimeMillis()
        val today = com.vitrinapos.data.Time.local(now).date
        assertEquals("Solo hoy", Catalogo.until(today, now))
        assertEquals("Hasta mañana", Catalogo.until(today.plus(1, kotlinx.datetime.DateTimeUnit.DAY), now))
        assertTrue(Catalogo.until(today.plus(3, kotlinx.datetime.DateTimeUnit.DAY), now)!!.startsWith("Hasta el "))
        assertNull(Catalogo.until(today.plus(-1, kotlinx.datetime.DateTimeUnit.DAY), now))
    }
}
