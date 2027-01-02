package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairPublicOut
import com.vitrinapos.data.SaleInsurance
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
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pantalla para los clientes de la farmacia: código de 4 dígitos, datos de la TV, videos y la compra en vivo. */
class PantallaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null, ip: String = "10.0.0.1"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", ip)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String, type: String = "PHARMACY"): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, type, "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)
    private suspend fun HttpClient.link(s: Session, renew: Boolean = false): HttpResponse = postJson("/v1/tv/enlace", TvLinkReq(renew), s.token, s.user)
    private suspend fun HttpClient.open(code: String, ip: String = "10.0.0.7"): HttpResponse = postJson("/v1/tv/abrir", TvOpenReq(code), ip = ip)
    private suspend fun HttpClient.upload(s: Session, bytes: ByteArray): HttpResponse = put("/v1/tv/medios") {
        header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user); header("X-Forwarded-For", "10.0.0.1")
        contentType(ContentType.Application.OctetStream); setBody(bytes)
    }
    private suspend fun HttpClient.live(s: Session, r: CustomerTv.LiveReq): CustomerTv.LiveReply = postJson("/v1/tv/vivo", r, s.token).body()

    /** Un MP4 de mentira (solo la cabecera importa) y un PNG chiquito. */
    private val mp4 = byteArrayOf(0, 0, 0, 0x20) + "ftypisom".toByteArray() + ByteArray(2000) { (it % 7).toByte() }
    private val png = byteArrayOf(0x89.toByte()) + "PNG\r\n".toByteArray() + ByteArray(300) { 1 }

    @Test
    fun pantallaDeLaFarmacia() = testApplication {
        val c = api()
        val s = c.business("farmacia@bladi.com", "Farmacia Los Ángeles")
        val repo = server.tenants.repo(s.biz)

        // El plan Farmacia no trae la pantalla: la app recibe el aviso del plan.
        assertTrue(Modules.TV !in server.entitlements(s.biz).modules)
        val sinPlan = c.link(s)
        assertEquals(HttpStatusCode.Forbidden, sinPlan.status)
        assertTrue("plan" in sinPlan.bodyAsText())

        // Con la pantalla como extra: da un código de 4 dígitos y queda en la configuración del negocio.
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val l1: CustomerTv.Link = c.link(s).body()
        assertTrue(Regex("\\d{4}").matches(l1.code), l1.code)
        assertEquals("localhost/tv", l1.address)
        val st1 = repo.currentSettings()
        assertEquals(l1.code, st1.tvCode)
        assertTrue(l1.url.endsWith("/tv/ver#${s.biz}.${st1.tvKey}"), l1.url)
        // Pedirlo otra vez no lo cambia.
        assertEquals(l1.code, c.link(s).body<CustomerTv.Link>().code)

        // La TV escribe el código y queda con la página de este negocio.
        val wrongCode = (if (l1.code == "1234") "4321" else "1234")
        assertEquals(HttpStatusCode.NotFound, c.open(wrongCode).status)
        val opened = c.open(l1.code)
        assertEquals(HttpStatusCode.OK, opened.status, opened.bodyAsText())
        val token = opened.body<TvOpenReply>().token
        assertEquals("${s.biz}.${st1.tvKey}", token)
        val key = st1.tvKey
        // Sin clave o con otra clave, nada.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tv/${s.biz}/datos?k=mala").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tv/${s.biz}/datos").status)

        // Videos y fotos: se suben desde la app; lo que no es video ni foto no entra.
        assertEquals(HttpStatusCode.UnsupportedMediaType, c.upload(s, "hola, esto no es un video".toByteArray()).status)
        val v: CustomerTv.Uploaded = c.upload(s, mp4).body()
        val p: CustomerTv.Uploaded = c.upload(s, png).body()
        assertEquals(CustomerTv.VIDEO, v.kind)
        assertEquals(CustomerTv.PHOTO, p.kind)
        assertTrue(v.file.endsWith(".mp4") && p.file.endsWith(".png"))

        // Lo que se elige en la app (horario, seguros, servicios, letrero, lista en orden).
        val list = listOf(CustomerTv.Media(p.file, "Consejo de salud", CustomerTv.PHOTO, 10), CustomerTv.Media(v.file, "Vitamina C oferta", CustomerTv.VIDEO))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveInsurer(null, "SENASA", "", 80, 30)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveInsurer(null, "ARS Humano", "", 70, 45)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveInsurer(null, "Vieja", "", 70, 45, active = false)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(
            "phone" to "809-555-0123", "address" to "Av. Duarte 45, Santiago", "currencySymbol" to "RD$",
            "tvTemplate" to "3", "tvMedia" to CustomerTv.formatMedia(list),
            "tvHours" to "123456=08:00-22:00;7=09:00-18:00",
            "tvServices" to "Toma de presión=0\nPrueba de glucosa=15000",
            "tvTicker" to "2x1 en vitaminas infantiles\n\nDelivery gratis a partir de RD$ 1,500",
            "tvPharmacist" to "Lic. María Gómez", "tvTurns" to "true",
        ))).status)
        val d: TvData = c.get("/v1/tv/${s.biz}/datos?k=$key").body()
        assertEquals("Farmacia Los Ángeles", d.name)
        // La farmacia sigue con sus tarjetas de siempre: ninguna de las nuevas.
        assertEquals(CustomerTv.PHARMACY, d.kind)
        assertTrue(d.cards.isEmpty() && d.prices.isEmpty() && d.star == null && d.weight)
        assertEquals("FL", d.initials)
        assertEquals(3, d.template)
        assertEquals(listOf("Lunes a sábado" to "8:00 a. m. – 10:00 p. m.", "Domingo" to "9:00 a. m. – 6:00 p. m."), d.hours.map { it.label to it.value })
        assertTrue(d.openText.isNotBlank())
        assertEquals(listOf("ARS Humano", "SENASA"), d.insurers.sorted())
        assertEquals(listOf("Toma de presión" to "Gratis", "Prueba de glucosa" to "RD$ 150"), d.services.map { it.label to it.value })
        assertEquals(listOf("2x1 en vitaminas infantiles", "Delivery gratis a partir de RD$ 1,500"), d.ticker)
        assertEquals("Lic. María Gómez", d.pharmacist)
        assertEquals(listOf(CustomerTv.PHOTO, CustomerTv.VIDEO), d.media.map { it.kind })
        assertEquals(listOf("Consejo de salud", "Vitamina C oferta"), d.media.map { it.title })
        assertTrue(d.qr.startsWith("data:image/svg+xml;base64,"))
        assertEquals("809-555-0123", d.whatsapp)
        // El video se baja tal cual (y la TV lo guarda); uno que no está en la lista, no.
        val got = c.get(d.media[1].url)
        assertEquals(HttpStatusCode.OK, got.status)
        assertContentEquals(mp4, got.readRawBytes())
        assertTrue(got.headers["Cache-Control"].orEmpty().contains("immutable"))
        val stray: CustomerTv.Uploaded = c.upload(s, mp4).body()
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tv/${s.biz}/medio/${stray.file}?k=$key").status)
        // Si cambia algo, cambia la versión (la TV se vuelve a dibujar); si no, no.
        assertEquals(d.version, c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().version)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvTemplate" to "2"))).status)
        assertNotEquals(d.version, c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().version)

        // La compra en vivo: aparece mientras se cobra y se quita al vaciar; sin datos del cliente.
        assertNull(c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart)
        val lines = listOf(
            CartLine(1, "Losartán 50 mg", "", 2.0, 65000, 30000, false, null, true),
            CartLine(2, "Amoxicilina 500 mg", "", 1.0, 29000, 10000, false, null, true),
        )
        val ins = SaleInsurance(1, "ARS Humano", affiliate = "AF-99887766", authCode = "AU-5544", covered = 74900, patient = "Juan Pérez", doctor = "Dra. Ruiz")
        val cart = CustomerTv.cartFrom(lines, 0, ins, 159000)
        val sent = json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(cart))
        assertFalse("AF-99887766" in sent || "Juan" in sent || "AU-5544" in sent || "Ruiz" in sent, sent)
        assertTrue(c.live(s, CustomerTv.LiveReq(cart)).active, "la TV ya preguntó: está activa")
        val lv = c.get("/v1/tv/${s.biz}/vivo?k=$key")
        val lvText = lv.bodyAsText()
        val shown = json.decodeFromString(TvLiveOut.serializer(), lvText).cart!!
        assertEquals(listOf("Losartán 50 mg", "Amoxicilina 500 mg"), shown.lines.map { it.name })
        assertEquals(74900, shown.covered)
        assertEquals(159000 - 74900, shown.total)
        assertEquals("ARS Humano", shown.insurer)
        assertFalse("AF-99887766" in lvText || "Juan" in lvText || "cedula" in lvText.lowercase(), lvText)
        // Al cobrar se ve "Gracias" unos segundos; al vaciar se quita.
        c.live(s, CustomerTv.LiveReq(cart.copy(state = CustomerTv.PAID)))
        assertEquals(CustomerTv.PAID, c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart?.state)
        c.live(s, CustomerTv.LiveReq(CustomerTv.cartFrom(emptyList(), 0, null, 0)))
        assertNull(c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart)
        // El turno.
        c.live(s, CustomerTv.LiveReq(turn = 23))
        assertEquals(23, c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().turn)
        // Solo video: llega a la TV, que no pide ni muestra la compra en vivo; el turno sí (en la esquina, siempre en el mismo lugar).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvTemplate" to "4"))).status)
        val full: TvData = c.get("/v1/tv/${s.biz}/datos?k=$key").body()
        assertEquals(4, full.template)
        assertFalse(full.cart)
        assertTrue(full.turns)
        assertEquals(listOf(CustomerTv.PHOTO, CustomerTv.VIDEO), full.media.map { it.kind })
        assertFalse(CustomerTv.showsLive(server.tenants.repo(s.biz).currentSettings().tvTemplate))
        c.live(s, CustomerTv.LiveReq(cart))
        val lv4 = c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>()
        assertNull(lv4.cart)
        assertEquals(23, lv4.turn)
        // Al volver a una plantilla con tarjetas, la compra y el turno vuelven a salir.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvTemplate" to "3"))).status)
        assertEquals(23, c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().turn)
        assertEquals(2, c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart?.lines?.size)

        // Cambiar el código: el viejo y su enlace dejan de funcionar; el nuevo sí.
        val l2: CustomerTv.Link = c.link(s, renew = true).body()
        assertNotEquals(l1.code, l2.code)
        assertEquals(HttpStatusCode.NotFound, c.open(l1.code).status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tv/${s.biz}/datos?k=$key").status)
        val token2 = c.open(l2.code).body<TvOpenReply>().token
        val key2 = token2.substringAfter('.')
        assertEquals(HttpStatusCode.OK, c.get("/v1/tv/${s.biz}/datos?k=$key2").status)
        // Otro negocio no puede usar la clave de este.
        val otro = c.business("otra@farmacia.com", "Farmacia Otra")
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tv/${otro.biz}/datos?k=$key2").status)

        // Sin la pantalla en el plan, la TV muestra el aviso.
        server.control.removeExtraModule(s.biz, Modules.TV)
        server.control.forgetCache()
        assertEquals(HttpStatusCode.Gone, c.get("/v1/tv/${s.biz}/datos?k=$key2").status)
        assertEquals(HttpStatusCode.Gone, c.open(l2.code, ip = "10.0.0.8").status)

        // La página de la TV.
        val page = c.get("/tv")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("Pantalla para clientes" in page.bodyAsText())
        assertTrue(page.headers["Content-Security-Policy"].orEmpty().contains("media-src 'self' blob:"))
        assertEquals(HttpStatusCode.OK, c.get("/tv/ver").status)
        assertEquals(HttpStatusCode.OK, c.get("/tv-app/tv.js").status)
    }

    /**
     * Quién cambia la TV: en un negocio sin usuarios con PIN (todo permitido), los empleados sin entrada al programa (solo
     * Recursos Humanos o el ponchador) no cuentan como usuarios; con un usuario que entra con PIN, sí se pide el administrador.
     */
    @Test
    fun losEmpleadosSinEntradaNoPidenUsuarioParaLaTv() = testApplication {
        val c = api()
        val s = c.business("sinpin@farmacia.com", "Farmacia Sin PIN")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val repo = server.tenants.repo(s.biz)
        // El administrador de la cuenta ya no entra al programa y queda un empleado sin entrada (activo).
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        repo.db.appUserQueries.setUsesApp(0, admin.role, admin.pinHash, admin.id)
        repo.applyLocal(Op.SaveEmployee(com.vitrinapos.data.EmployeeDraft(null, "Pedro Gómez", usesApp = false), null, "Dueño", false))
        val users = repo.db.appUserQueries.selectAll().executeAsList()
        assertTrue(users.any { it.active == 1L && it.usesApp == 0L }, users.toString())
        assertTrue(com.vitrinapos.data.Hr.loginUsers(users).isEmpty())
        // Sin usuario (el equipo solo): da el código.
        val sinUsuario = c.postJson("/v1/tv/enlace", TvLinkReq(), s.token)
        assertEquals(HttpStatusCode.OK, sinUsuario.status, sinUsuario.bodyAsText())
        assertTrue(Regex("\\d{4}").matches(sinUsuario.body<CustomerTv.Link>().code))
        // Con un usuario que entra con PIN, sin decir quién: solo el administrador.
        repo.db.appUserQueries.setUsesApp(1, admin.role, admin.pinHash, admin.id)
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/tv/enlace", TvLinkReq(), s.token).status)
    }

    @Test
    fun limiteDeIntentosDelCodigo() = testApplication {
        val c = api()
        val s = c.business("limite@farmacia.com", "Farmacia Limite")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val code = c.link(s).body<CustomerTv.Link>().code
        val wrong = (1000..9999).map { it.toString() }.first { it != code }
        repeat(PantallaTv.CODE_TRIES) { assertEquals(HttpStatusCode.NotFound, c.open(wrong, ip = "10.9.9.9").status) }
        // Ya probó demasiado: ni con el código bueno, hasta que espere.
        assertEquals(HttpStatusCode.TooManyRequests, c.open(code, ip = "10.9.9.9").status)
        // Desde otra dirección sí.
        assertEquals(HttpStatusCode.OK, c.open(code, ip = "10.9.9.10").status)
        // Apagarla: el código deja de servir.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/tv/enlace/apagar", TvLinkReq(), s.token, s.user).status)
        assertEquals(HttpStatusCode.NotFound, c.open(code, ip = "10.9.9.11").status)
        assertEquals("", server.tenants.repo(s.biz).currentSettings().tvKey)
    }

    @Test
    fun horarioYPrecios() {
        val h = CustomerTv.parseHours("123456=08:00-22:00;7=09:00-18:00;=1-2")
        assertEquals(2, h.size)
        assertEquals(true to "Abierto · cierra 10:00 p. m.", CustomerTv.openNow(h, 1, 16 * 60 + 32))
        assertEquals(false to "Cerrado · abre a las 9:00 a. m.", CustomerTv.openNow(h, 7, 7 * 60))
        assertEquals(false to "Cerrado · abre mañana 8:00 a. m.", CustomerTv.openNow(h, 7, 19 * 60))
        // Sin domingo: el sábado en la noche abre el lunes; el domingo sale "Cerrado" en el horario.
        val sinDomingo = CustomerTv.parseHours("123456=08:00-18:00")
        assertEquals(false to "Cerrado · abre el lunes 8:00 a. m.", CustomerTv.openNow(sinDomingo, 6, 20 * 60))
        assertEquals(listOf("Domingo"), CustomerTv.closedDays(sinDomingo).map { it.label })
        assertEquals(listOf("Sábado y domingo"), CustomerTv.closedDays(CustomerTv.parseHours("12345=08:00-18:00")).map { it.label })
        assertEquals(listOf("Miércoles", "Domingo"), CustomerTv.closedDays(CustomerTv.parseHours("1245=08:00-18:00;6=08:00-12:00")).map { it.label })
        assertTrue(CustomerTv.closedDays(h).isEmpty())
        assertEquals(true to "Abierto las 24 horas", CustomerTv.openNow(CustomerTv.parseHours("1234567=00:00-24:00"), 3, 3 * 60))
        assertEquals("RD$ 1,221.50", CustomerTv.priceText(122150, "RD$"))
        assertEquals("Gratis", CustomerTv.priceText(0, "RD$"))
        // Ofertas de la semana: la oferta por cantidad con el precio normal tachado; si no conviene, el precio de siempre.
        assertEquals("2 por RD$ 750" to "RD$ 900", CustomerTv.offerPrice(45000, listOf(3.0 to 120000L, 2.0 to 75000L), "RD$"))
        assertEquals("RD$ 450" to "", CustomerTv.offerPrice(45000, listOf(2.0 to 95000L), "RD$"))
        assertEquals("RD$ 450" to "", CustomerTv.offerPrice(45000, emptyList(), "RD$"))
        assertEquals("mp4", CustomerTv.sniff(mp4))
        assertEquals("png", CustomerTv.sniff(png))
        assertNull(CustomerTv.sniff("<html>".toByteArray()))
    }

    private fun product(repo: com.vitrinapos.data.Repository, name: String, price: Long, unit: String = "und", packs: List<com.vitrinapos.data.Pack>? = null): Long =
        repo.applyLocal(Op.SaveProduct(com.vitrinapos.data.ProductDraft(null, name, "", null, null, price / 2, price, 10.0, 1.0, unit, false, true, null, "", packs = packs), "Dueño")).toString().toLong()

    /** Tipos de negocio → tipo de la TV; lavadero y masajes no tienen esta pantalla. */
    @Test
    fun tiposDeNegocio() {
        assertEquals(CustomerTv.COLMADO, CustomerTv.kindFor("COLMADO"))
        assertEquals(CustomerTv.COLMADO, CustomerTv.kindFor("SUPER"))
        assertEquals(CustomerTv.HARDWARE, CustomerTv.kindFor("HARDWARE"))
        assertEquals(CustomerTv.PHONES, CustomerTv.kindFor("PHONES"))
        assertEquals(CustomerTv.PHONES, CustomerTv.kindFor("REPAIR"))
        assertEquals(CustomerTv.PHARMACY, CustomerTv.kindFor("PHARMACY"))
        assertEquals(CustomerTv.STORE, CustomerTv.kindFor("CLOTHES"))
        assertEquals(CustomerTv.STORE, CustomerTv.kindFor("OTHER"))
        assertEquals(CustomerTv.STORE, CustomerTv.kindFor(""))
        assertEquals(CustomerTv.PHARMACY, CustomerTv.kindFor("", modPharma = true))
        assertFalse(CustomerTv.sellsProducts(com.vitrinapos.data.AppSettings().copy(businessType = "SPA")))
        assertFalse(CustomerTv.sellsProducts(com.vitrinapos.data.AppSettings().copy(businessType = "CARWASH")))
        assertTrue(CustomerTv.sellsProducts(com.vitrinapos.data.AppSettings().copy(businessType = "COLMADO")))
        // Sugeridas en orden; las demás quedan al final, apagadas.
        val col = CustomerTv.cards(com.vitrinapos.data.AppSettings().copy(businessType = "COLMADO"))
        assertEquals(listOf("OFFERS", "PAY", "RECHARGE", "SERVICES", "DELIVERY", "LIVE"), col.take(6).map { it.first.name })
        assertEquals(false, col.first { it.first == CustomerTv.Card.SCALE }.second)
        assertEquals(CustomerTv.Card.entries.size, col.size)
        assertEquals(listOf("SERVICES", "OFFERS", "BRANDS", "CREDIT", "QUOTE"), CustomerTv.suggestedCards(CustomerTv.HARDWARE).take(5).map { it.first.name })
        assertEquals(listOf("REPAIRS", "REPAIR_STATUS", "OFFERS", "WARRANTY"), CustomerTv.suggestedCards(CustomerTv.PHONES).take(4).map { it.first.name })
        assertEquals(listOf("OFFERS", "HIGHLIGHTS", "PAY"), CustomerTv.suggestedCards(CustomerTv.STORE).take(3).map { it.first.name })
        // Lo guardado manda ("-" = apagada).
        val saved = CustomerTv.cards(com.vitrinapos.data.AppSettings().copy(businessType = "COLMADO").copy(tvCards = "PAY,-OFFERS"))
        assertEquals(listOf(CustomerTv.Card.PAY to true, CustomerTv.Card.OFFERS to false), saved.take(2))
        assertEquals(listOf(CustomerTv.Card.PAY), CustomerTv.cardsOn(com.vitrinapos.data.AppSettings().copy(businessType = "COLMADO").copy(tvCards = "PAY,-OFFERS")))
        // La farmacia no usa estas tarjetas.
        assertTrue(CustomerTv.cardsOn(com.vitrinapos.data.AppSettings().copy(businessType = "PHARMACY")).isEmpty())
        // "desde", nota de la unidad y dibujitos.
        val pr = CustomerTv.parsePriced("Cambio de pantalla=250000+\nDiagnóstico=0")
        assertEquals("desde 2,500", CustomerTv.pricedText(pr[0], "RD$"))
        assertEquals("Gratis", CustomerTv.pricedText(pr[1], "RD$"))
        assertEquals("Cambio de pantalla=250000+\nDiagnóstico=0", CustomerTv.formatPriced(pr))
        assertEquals(250000, CustomerTv.parseServices("Cambio=250000+").single().price)
        assertEquals("la libra", CustomerTv.unitNote("libras", null))
        assertEquals("la unidad · 30 por 250", CustomerTv.unitNote("und", 30.0 to 25000L))
        assertEquals("🥚", CustomerTv.emojiFor("Huevos"))
        assertEquals("📱", CustomerTv.emojiFor("Protector de pantalla"))
        assertEquals("", CustomerTv.emojiFor("Xyz"))
    }

    @Test
    fun tarjetasDelColmadoYLaFerreteria() = testApplication {
        val c = api()
        val s = c.business("tv@colmado.com", "Colmado La Esquina", "COLMADO")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val repo = server.tenants.repo(s.biz)
        val arroz = product(repo, "Arroz Campo 5 lb", 19500)
        val refresco = product(repo, "Refresco 2 L", 11000, packs = listOf(com.vitrinapos.data.Pack("", 2.0, 20000, deal = true)))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("phone" to "809-555-0123", "currencySymbol" to "RD$", "tvTemplate" to "3",
            "tvOfferIds" to "$arroz,$refresco", "tvServices" to "Hielo en funda=6000\nGas propano=14500+", "tvTicker" to "Cerveza bien fría",
            "tvExtra" to CustomerTv.formatExtra(CustomerTv.Extra(payNote = "Fiamos a clientes de la casa", recharges = "Recargas Claro\nPago de luz", deliveryTitle = "Delivery gratis", deliveryNote = "desde RD$ 500")),
        ))).status)
        val key = c.link(s).body<CustomerTv.Link>().url.substringAfter("#").substringAfter('.')
        val d: TvData = c.get("/v1/tv/${s.biz}/datos?k=$key").body()
        assertEquals(CustomerTv.COLMADO, d.kind)
        // Las sugeridas para el colmado, en orden (sin las que no tienen nada: horario vacío).
        assertEquals(listOf("OFFERS", "PAY", "RECHARGE", "SERVICES", "DELIVERY", "LIVE"), d.cards.map { it.type })
        assertEquals("Ofertas de hoy", d.cards[0].title)
        assertEquals(listOf("co", "cg", "cy", "cv", "cd", "cf"), d.cards.map { it.css })
        assertEquals(listOf("💵 Efectivo", "💳 Tarjeta", "🏦 Transferencia"), d.cards[1].chips)
        assertEquals("Fiamos a clientes de la casa", d.cards[1].note)
        assertEquals(listOf("Recargas Claro", "Pago de luz"), d.cards[2].lines)
        assertEquals(listOf("Hielo en funda" to "RD$ 60", "Gas propano" to "desde 145"), d.cards[3].rows.map { it.label to it.value })
        assertEquals("Delivery gratis", d.cards[4].head)
        assertTrue(d.cards[4].qr.startsWith("data:image/svg+xml;base64,"))
        assertEquals(listOf("desde RD$ 500", "Pide por WhatsApp", "809-555-0123"), d.cards[4].lines)
        assertEquals(listOf("RD$ 195" to "", "2 por RD$ 200" to "RD$ 220"), d.offers.map { it.price to it.was })
        assertEquals("🥤", d.offers[1].emoji)
        assertTrue(d.cart && !d.weight && !d.turns)
        assertEquals(listOf("Cerveza bien fría"), d.ticker)
        assertTrue(d.insurers.isEmpty() && d.pharmacist.isEmpty() && d.qr.isEmpty())

        // El orden se cambia en la app con subir y bajar, y la TV lo respeta.
        val st = repo.currentSettings()
        var orden = CustomerTv.cards(st)
        val vistas = { orden.filter { it.second }.map { it.first } }
        orden = CustomerTv.moveCard(orden, vistas(), CustomerTv.Card.LIVE, -1)
        orden = CustomerTv.moveCard(orden, vistas(), CustomerTv.Card.PAY, -1)
        assertEquals(orden, CustomerTv.moveCard(orden, vistas(), CustomerTv.Card.PAY, -1), "la primera no sube más")
        assertEquals(orden, CustomerTv.moveCard(orden, vistas(), CustomerTv.Card.TICKER, 1), "la última no baja más")
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to CustomerTv.formatCards(orden)))).status)
        assertEquals(listOf("PAY", "OFFERS", "RECHARGE", "SERVICES", "LIVE", "DELIVERY"), c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().cards.map { it.type })
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to ""))).status)

        // El peso de la báscula: solo si su tarjeta está encendida; sin "Su compra en vivo" sale solo el peso.
        val cart = CustomerTv.cartFrom(listOf(CartLine(1, "Salami", "", 1.25, 40000, 0, false, null, true)), 0, null, 40000, "1.250 lb")
        c.live(s, CustomerTv.LiveReq(cart))
        val sinPeso = c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart!!
        assertEquals("", sinPeso.weight)
        assertEquals(1, sinPeso.lines.size)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to "OFFERS,-LIVE,SCALE"))).status)
        val soloPeso = c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart!!
        assertEquals("1.250 lb", soloPeso.weight)
        assertTrue(soloPeso.lines.isEmpty() && soloPeso.total == 0L)
        assertTrue(c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().weight)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to "OFFERS,-LIVE,-SCALE"))).status)
        assertNull(c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().cart)
        assertFalse(c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().cart)

        // Ferretería: las marcas salen de los productos si no se escriben; el producto estrella.
        val f = c.business("tv@ferreteria.com", "Ferretería Los Pinos", "HARDWARE")
        server.control.addExtraModule(f.biz, Modules.TV, 0)
        val frepo = server.tenants.repo(f.biz)
        val taladro = product(frepo, "Taladro DeWalt 20 V", 895000)
        listOf("Truper", "Truper", "Stanley").forEachIndexed { i, b ->
            val id = product(frepo, "Martillo $i", 50000)
            frepo.db.productQueries.setDrug("", "", "", b, 0, "", id)
        }
        assertEquals(HttpStatusCode.OK, c.op(f, Op.SaveSettings(mapOf("phone" to "809-555-0123", "tvTemplate" to "2",
            "tvCards" to "BRANDS,CREDIT,QUOTE,STAR",
            "tvExtra" to CustomerTv.formatExtra(CustomerTv.Extra(credit = "Compra hoy y paga a fin de mes.", quotePhone = "809-555-0177", star = taladro, starNote = "con 2 baterías")),
        ))).status)
        val fkey = c.link(f).body<CustomerTv.Link>().url.substringAfter("#").substringAfter('.')
        val fd: TvData = c.get("/v1/tv/${f.biz}/datos?k=$fkey").body()
        assertEquals(CustomerTv.HARDWARE, fd.kind)
        assertEquals(listOf("BRANDS", "CREDIT", "QUOTE", "STAR"), fd.cards.map { it.type })
        assertEquals(listOf("Truper", "Stanley"), fd.cards[0].chips)
        assertEquals("Pregunta en caja", fd.cards[1].note)
        assertTrue(fd.cards[2].lines.single().endsWith("809-555-0177"))
        assertEquals("Taladro DeWalt 20 V", fd.star?.products?.single()?.name)
        assertEquals("con 2 baterías", fd.star?.note)
        assertFalse(fd.cart)
    }

    @Test
    fun preciosALaVista() = testApplication {
        val c = api()
        val s = c.business("tv@precios.com", "Colmado Precios", "COLMADO")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val repo = server.tenants.repo(s.biz)
        val queso = product(repo, "Queso de freír", 26000, "lb")
        val huevos = product(repo, "Huevos", 900, packs = listOf(com.vitrinapos.data.Pack("", 30.0, 25000, deal = true)))
        val otros = (1..10).map { product(repo, "Producto $it", 1000L * it) }
        val ids = listOf(queso, huevos) + otros
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("currencySymbol" to "RD$", "tvTemplate" to "5", "tvOfferIds" to "$huevos",
            "tvExtra" to CustomerTv.formatExtra(CustomerTv.Extra(prices = ids, priceNotes = mapOf(otros[0].toString() to "bien fría"))),
        ))).status)
        val key = c.link(s).body<CustomerTv.Link>().url.substringAfter("#").substringAfter('.')
        val d: TvData = c.get("/v1/tv/${s.biz}/datos?k=$key").body()
        assertEquals(5, d.template)
        // Más de 8: llegan todos (la TV los turna de 8 en 8) y sin compra en vivo.
        assertEquals(12, d.prices.size)
        assertFalse(d.cart || d.turns)
        assertFalse(CustomerTv.showsLive(5))
        assertEquals(TvPrice("Queso de freír", "RD$ 260", "la libra", emoji = "🧀"), d.prices[0])
        assertEquals("la unidad · 30 por 250", d.prices[1].note)
        assertTrue(d.prices[1].offer, "los huevos están en ofertas")
        assertFalse(d.prices[0].offer)
        assertEquals("bien fría", d.prices[2].note)
        // El precio sale del catálogo en vivo: se cambia en la caja y la TV lo ve (con otra versión).
        repo.db.productQueries.selectById(queso).executeAsOne().let { p ->
            repo.applyLocal(Op.SaveProduct(com.vitrinapos.data.ProductDraft(queso, p.name, "", null, null, p.cost, 28500, 10.0, 1.0, "lb", false, true, null, ""), "Dueño"))
        }
        val d2: TvData = c.get("/v1/tv/${s.biz}/datos?k=$key").body()
        assertEquals("RD$ 285", d2.prices[0].price)
        assertNotEquals(d.version, d2.version)
        // No pasa de 16.
        assertEquals(CustomerTv.MAX_PRICES, CustomerTv.parseExtra(CustomerTv.formatExtra(CustomerTv.Extra(prices = (1L..30L).toList()))).prices.size)
        // Con otra plantilla no se mandan.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvTemplate" to "1"))).status)
        assertTrue(c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().prices.isEmpty())
    }

    @Test
    fun estadoDeLaReparacion() = testApplication {
        val c = api()
        val s = c.business("tv@celulares.com", "Repuestos Sánchez", "PHONES")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val repo = server.tenants.repo(s.biz)
        val rid = repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Juan Pérez", clientPhone = "8095551234", brand = "Samsung", model = "A54",
            serial = "IMEI-998877", problem = "Pantalla rota", unlockCode = "1379"), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.REPAIRING, "Cambio de pantalla", "Dueño"))
        c.link(s)
        val d: TvData = c.get("/v1/tv/${s.biz}/datos?k=${repo.currentSettings().tvKey}").body()
        val card = d.cards.first { it.type == "REPAIR_STATUS" }
        assertTrue(card.qr.startsWith("data:image/svg+xml;base64,"))
        val path = PantallaTv(server).repairPath(s.biz, repo.currentSettings().tvKey)
        val qrText = String(java.util.Base64.getDecoder().decode(card.qr.substringAfter(",")))
        assertTrue(qrText.contains("<svg"), "el QR es una imagen")
        val id = path.substringAfterLast('/')
        // La página.
        val page = c.get(path)
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("¿Cómo va tu equipo?" in page.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.get("/tv-app/equipo.js").status)
        // Con el código del ticket: solo el estado y la fecha, sin datos personales.
        val r = c.get("/v1/equipo/$id/REP-0001") { header("X-Forwarded-For", "10.1.1.1") }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val text = r.bodyAsText()
        val out = json.decodeFromString(CustomerTv.RepairOut.serializer(), text)
        assertEquals("REP-0001", out.code)
        assertEquals("En reparación", out.status)
        assertEquals(1, out.step)
        assertEquals("En reparación", out.stepLabel)
        assertEquals(listOf("En reparación", "Recibido"), out.history.map { it.status })
        assertEquals("Repuestos Sánchez", out.business)
        assertEquals("no-store", r.headers["Cache-Control"])
        listOf("Juan", "Pérez", "8095551234", "Samsung", "A54", "IMEI", "Pantalla rota", "1379", "Cambio de pantalla", "Dueño").forEach { assertFalse(it in text, "no debe salir: $it") }
        // También solo con el número.
        assertEquals(HttpStatusCode.OK, c.get("/v1/equipo/$id/1") { header("X-Forwarded-For", "10.1.1.1") }.status)
        // Listo.
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.READY, "", "Dueño"))
        assertEquals(2, c.get("/v1/equipo/$id/rep-0001") { header("X-Forwarded-For", "10.1.1.1") }.body<CustomerTv.RepairOut>().step)
        // Código que no existe o mal escrito.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo/$id/REP-0099") { header("X-Forwarded-For", "10.1.1.1") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo/$id/hola") { header("X-Forwarded-For", "10.1.1.1") }.status)
        // Enlace con otra firma o de otro negocio: nada.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo/${s.biz}.0000000000000000/REP-0001") { header("X-Forwarded-For", "10.1.1.1") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo/999.${id.substringAfter('.')}/REP-0001") { header("X-Forwarded-For", "10.1.1.1") }.status)
        // Sin la tarjeta encendida, no se consulta.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to "REPAIRS,-REPAIR_STATUS"))).status)
        assertEquals(HttpStatusCode.Gone, c.get("/v1/equipo/$id/REP-0001") { header("X-Forwarded-For", "10.1.1.1") }.status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("tvCards" to ""))).status)
        // Al cambiar el código de la TV, el enlace viejo deja de servir.
        c.link(s, renew = true)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo/$id/REP-0001") { header("X-Forwarded-For", "10.1.1.1") }.status)
        // Pocos intentos por dirección (los códigos son seguidos).
        val id2 = PantallaTv(server).repairPath(s.biz, repo.currentSettings().tvKey).substringAfterLast('/')
        repeat(PantallaTv.REPAIR_TRIES) { c.get("/v1/equipo/$id2/REP-0001") { header("X-Forwarded-For", "10.2.2.2") } }
        assertEquals(HttpStatusCode.TooManyRequests, c.get("/v1/equipo/$id2/REP-0001") { header("X-Forwarded-For", "10.2.2.2") }.status)
    }

    @Test
    fun enlaceDeLaOrdenSeActualizaAlInstante() = testApplication {
        val c = api()
        val s = c.business("vivo@celulares.com", "Bladi Tech Celular", "PHONES")
        val repo = server.tenants.repo(s.biz)
        val rid = repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Juan Pérez", clientPhone = "8095551234", brand = "LG", model = "V60 ThinQ",
            problem = "No enciende"), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("phone" to "(809) 555-0000", "address" to "Calle Duarte 12, Santiago"))).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        val (id, order) = RepairLink.path(s.biz, repo.currentSettings().repairKey, 1).removePrefix("/equipo/").split('/')
        val first = c.get("/v1/equipo-orden/$id/$order") { header("X-Forwarded-For", "10.4.4.4") }.body<RepairPublicOut>()
        assertEquals(16, first.version.length)
        // Los botones: llamar y WhatsApp al teléfono del negocio, y "Cómo llegar" con su dirección (nunca el teléfono del cliente).
        assertEquals("8095550000", first.phone)
        assertEquals("18095550000", first.whatsapp)
        assertTrue(first.mapUrl.startsWith("https://www.google.com/maps/search/") && "Duarte" in first.mapUrl, first.mapUrl)
        assertEquals("Teléfono", first.deviceType)
        // Sin cambios, la misma huella (la página no redibuja nada).
        assertEquals(first.version, c.get("/v1/equipo-orden/$id/$order") { header("X-Forwarded-For", "10.4.4.4") }.body<RepairPublicOut>().version)
        // Esperando: un cambio de otra cosa del negocio no la despierta; el cambio de estado sí, al momento.
        val t0 = System.currentTimeMillis()
        val waiting = kotlinx.coroutines.coroutineScope {
            val call = async { c.get("/v1/equipo-orden/$id/$order?v=${first.version}&esperar=1") { header("X-Forwarded-For", "10.4.4.4") } }
            kotlinx.coroutines.delay(600)
            repo.applyLocal(Op.SaveSettings(mapOf("ticketFooter" to "Gracias")))
            kotlinx.coroutines.delay(600)
            assertFalse(call.isCompleted, "un cambio que no es de la orden no contesta")
            repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "", "Dueño"))
            call.await()
        }
        val took = System.currentTimeMillis() - t0
        assertEquals(HttpStatusCode.OK, waiting.status)
        val now = waiting.body<RepairPublicOut>()
        assertEquals("En diagnóstico", now.stepLabel)
        assertNotEquals(first.version, now.version)
        assertTrue(took < 5_000, "tardó $took ms")
        // Una huella vieja contesta al momento con lo de ahora.
        val stale = c.get("/v1/equipo-orden/$id/$order?v=${first.version}&esperar=1") { header("X-Forwarded-For", "10.4.4.4") }.body<RepairPublicOut>()
        assertEquals(now.version, stale.version)
        // La página nueva trae la espera y el diseño nuevo.
        val js = c.get("/tv-app/orden.js").bodyAsText()
        assertTrue("esperar=1" in js && "wa.me" in js, "orden.js")
    }

    @Test
    fun enlaceDeCadaOrden() = testApplication {
        val c = api()
        val s = c.business("orden@celulares.com", "Bladi Tech Celular", "PHONES")
        val repo = server.tenants.repo(s.biz)
        val rid = repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Juan Pérez", clientPhone = "8095551234", brand = "Apple", model = "XS Max",
            serial = "IMEI-998877", problem = "Pantalla rota", unlockCode = "1379", notes = "Cliente difícil", estimate = 450000,
            estimatedAt = System.currentTimeMillis() + 2 * 86_400_000L), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
        repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Ana Gómez", brand = "Samsung", model = "A54", problem = "No carga"), "Efectivo", "Caja 1", null, "Dueño"))

        // La llave la crea la nube (con la TV apagada y sin la pantalla en el plan) y no cambia al pedirla otra vez.
        assertTrue(Modules.TV !in server.entitlements(s.biz).modules)
        assertEquals("", repo.currentSettings().repairKey)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        val key = repo.currentSettings().repairKey
        assertTrue(RepairLink.usable(key), key)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        assertEquals(key, repo.currentSettings().repairKey)
        // Un equipo no la puede cambiar ni borrar (los recibos impresos dejarían de servir).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("repairKey" to "otra-llave-de-mentira-123456"))).status)
        assertEquals(key, repo.currentSettings().repairKey)

        val path = RepairLink.path(s.biz, key, 1)
        val (id, order) = path.removePrefix("/equipo/").split('/')
        suspend fun get(i: String = id, o: String = order, ip: String = "10.3.3.3") = c.get("/v1/equipo-orden/$i/$o") { header("X-Forwarded-For", ip) }
        // La página y su programa.
        val page = c.get(path)
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("orden.js" in page.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.get("/tv-app/orden.js").status)
        // El estado: el negocio, el equipo, el código, el paso y las fechas, sin datos personales.
        val r = get()
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val text = r.bodyAsText()
        val out = json.decodeFromString(RepairPublicOut.serializer(), text)
        assertEquals("Bladi Tech Celular", out.business)
        assertEquals("Apple XS Max", out.device)
        assertEquals("REP-0001", out.code)
        assertEquals(0, out.step)
        assertTrue(out.estimated.isNotBlank() && out.updated.isNotBlank(), text)
        listOf("Juan", "Pérez", "8095551234", "IMEI", "Pantalla rota", "1379", "Cliente difícil", "4500", "Ana").forEach { assertFalse(it in text, "no debe salir: $it") }
        System.getenv("TALLER_SHOTS")?.let { java.io.File(it).apply { mkdirs() }.resolve("orden.json").writeText(text) }
        assertEquals("no-store", r.headers["Cache-Control"])
        assertEquals("", out.stepLabel)
        assertEquals(listOf("Recibido"), out.history.map { it.status })
        // Pasos: en proceso (con el nombre del estado de ahora en el 2.º paso), listo y entregado.
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "Revisar placa", "Técnico Pedro"))
        repo.applyLocal(Op.SetRepairNote(rid, "Nota privada del taller", "Técnico Pedro"))
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "Aviso por WhatsApp: Cómo va", "Técnico Pedro"))
        // Un abono (sin caja abierta aquí: el evento como lo deja el abono, con el mismo estado).
        repo.db.repairQueries.insertEvent(rid, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "Abono RD$ 777.00 · Efectivo", "Técnico Pedro", System.currentTimeMillis())
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.REPAIRING, "Cambio de pantalla", "Dueño"))
        get().let { res ->
            val t = res.bodyAsText()
            val it = json.decodeFromString(RepairPublicOut.serializer(), t)
            assertEquals(1, it.step); assertEquals("En reparación", it.status); assertEquals("En reparación", it.stepLabel)
            // Lo que ha pasado: solo los cambios de estado, del más nuevo al más viejo (sin el aviso, la nota ni el abono).
            assertEquals(listOf("En reparación", "En diagnóstico", "Recibido"), it.history.map { h -> h.status })
            assertTrue(it.history.all { h -> h.at.startsWith("Hoy ") }, t)
            listOf("Técnico", "Pedro", "Dueño", "Revisar placa", "Nota privada", "WhatsApp", "Cómo va", "777", "Efectivo", "Cambio de pantalla", "Juan", "8095551234")
                .forEach { w -> assertFalse(w in t, "no debe salir: $w") }
        }
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.PARTS, "", "Dueño"))
        get().body<RepairPublicOut>().let { assertEquals(1, it.step); assertEquals("Esperando repuesto", it.stepLabel) }
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.READY, "", "Dueño"))
        get().body<RepairPublicOut>().let {
            assertEquals(2, it.step); assertEquals("", it.estimated); assertEquals("", it.stepLabel)
            assertEquals("Listo para entregar", it.history.first().status)
        }

        // Otra firma, otra orden con la misma firma u otro negocio: nada (y el mismo mensaje, sin decir qué falló).
        val bad = order.dropLast(1) + (if (order.last() == '0') '1' else '0')
        assertEquals(HttpStatusCode.NotFound, get(o = bad).status)
        assertEquals(HttpStatusCode.NotFound, get(o = "REP-0002." + order.substringAfter('.')).status)
        assertEquals(HttpStatusCode.NotFound, get(i = "${s.biz}.0000000000").status)
        assertEquals(HttpStatusCode.NotFound, get(i = "999.${id.substringAfter('.')}").status)
        assertEquals(HttpStatusCode.NotFound, get(o = "REP-0001").status)
        // La segunda orden, con su propio enlace.
        val second = RepairLink.path(s.biz, key, 2).substringAfterLast('/')
        assertEquals("Samsung A54", get(o = second).body<RepairPublicOut>().device)

        // Apagada en Configuración → Taller.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("repairOnline" to "false"))).status)
        val off = get()
        assertEquals(HttpStatusCode.Gone, off.status)
        assertTrue("apagó" in off.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("repairOnline" to "true"))).status)
        // Un plan sin el taller.
        val plan = server.entitlements(s.biz).plan
        server.control.setPlanModule(plan, Modules.WORKSHOP, false)
        val noPlan = get()
        assertEquals(HttpStatusCode.Gone, noPlan.status)
        assertTrue("plan" in noPlan.bodyAsText())
        server.control.setPlanModule(plan, Modules.WORKSHOP, true)
        assertEquals(HttpStatusCode.OK, get().status)

        // El enlace de la TV sigue sirviendo (con la TV encendida).
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        c.link(s)
        val tvId = PantallaTv(server).repairPath(s.biz, repo.currentSettings().tvKey).substringAfterLast('/')
        assertEquals(HttpStatusCode.OK, c.get("/v1/equipo/$tvId/REP-0001") { header("X-Forwarded-For", "10.4.4.4") }.status)
        assertEquals(HttpStatusCode.OK, c.get("/equipo/$tvId").status)
        // Y el de la orden no depende de la TV: al apagarla sigue igual.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/tv/enlace/apagar", mapOf<String, String>(), s.token, s.user).status)
        assertEquals("", repo.currentSettings().tvKey)
        assertEquals(HttpStatusCode.OK, get().status)

        // La página se refresca sola cada 30 s: varios clientes con el Wi-Fi del local (la misma IP) y la página abierta
        // un buen rato no se quedan sin consultas (antes con 30 cada 10 minutos sí).
        repeat(PantallaTv.REPAIR_TRIES + 10) { assertEquals(HttpStatusCode.OK, get(ip = "10.5.5.5").status) }
        assertEquals(HttpStatusCode.OK, get(o = second, ip = "10.5.5.5").status)
        // Pero un mismo enlace sin parar sí se frena (y no frena a otro cliente con otra orden en la misma IP).
        repeat(PantallaTv.ORDER_VIEWS) { get(ip = "10.7.7.7") }
        assertEquals(HttpStatusCode.TooManyRequests, get(ip = "10.7.7.7").status)
        assertEquals(HttpStatusCode.OK, get(o = second, ip = "10.7.7.7").status)
        // Probar firmas sí gasta el límite estricto: al agotarlo, esa IP no consulta nada (ni un enlace bueno).
        repeat(PantallaTv.REPAIR_TRIES) { assertEquals(HttpStatusCode.NotFound, get(o = bad, ip = "10.8.8.8").status) }
        assertEquals(HttpStatusCode.TooManyRequests, get(o = bad, ip = "10.8.8.8").status)
        assertEquals(HttpStatusCode.TooManyRequests, get(ip = "10.8.8.8").status)
        assertEquals(HttpStatusCode.OK, get(ip = "10.6.6.6").status)
        // El límite de todas las órdenes de una IP.
        val lim = RateLimiter(3, 60_000)
        assertFalse(lim.full("x")); repeat(3) { assertTrue(lim.allow("x")) }
        assertTrue(lim.full("x")); assertFalse(lim.allow("x")); assertFalse(lim.full("y"))
    }

    @Test
    fun enlaceDeLaOrdenConLogoYFotoDelEquipo() = testApplication {
        val c = api()
        val s = c.business("fotos@celulares.com", "Bladi Tech Celular", "PHONES")
        val repo = server.tenants.repo(s.biz)
        val rid = repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Juan", brand = "Lenovo", model = "Tab K10",
            deviceType = com.vitrinapos.data.DeviceTypes.TABLET, problem = "No enciende"), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
        repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Ana", brand = "Samsung", model = "A54", problem = "No carga"), "Efectivo", "Caja 1", null, "Dueño"))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        val key = repo.currentSettings().repairKey
        val (id, order) = RepairLink.path(s.biz, key, 1).removePrefix("/equipo/").split('/')
        suspend fun out() = json.decodeFromString(RepairPublicOut.serializer(), c.get("/v1/equipo-orden/$id/$order") { header("X-Forwarded-For", "10.6.6.6") }.bodyAsText())

        // Sin logo ni fotos: la llave arriba y el dibujito de su tipo (tablet).
        out().let { assertEquals("", it.logo); assertEquals("", it.photo); assertEquals(com.vitrinapos.data.DeviceTypes.TABLET, it.deviceKind) }

        // Con logo del negocio y fotos del equipo: el logo y la PRIMERA foto, por la misma orden.
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        listOf("logo_neg.png", "rep_a.jpg", "rep_b.jpg", "otra_foto.jpg").forEach { java.io.File(repo.imagesDir, it).apply { parentFile.mkdirs() }.writeBytes(png) }
        repo.applyLocal(Op.SaveSettings(mapOf("logoPath" to "logo_neg.png")))
        repo.applyLocal(Op.SetRepairPhotos(rid, "rep_a.jpg,rep_b.jpg", "Dueño"))
        val o = out()
        assertTrue(o.logo.startsWith("/v1/equipo-orden/$id/$order/foto/logo_neg.png?t="), o.logo)
        assertTrue(o.photo.startsWith("/v1/equipo-orden/$id/$order/foto/rep_a.jpg?t="), o.photo)
        listOf(o.logo, o.photo).forEach { u ->
            val r = c.get(u) { header("X-Forwarded-For", "10.6.6.6") }
            assertEquals(HttpStatusCode.OK, r.status, u)
            assertTrue(png.contentEquals(r.readRawBytes()))
        }
        // Ninguna otra foto: ni la segunda de la orden, ni otra del negocio, ni rutas raras.
        listOf("rep_b.jpg", "otra_foto.jpg", "..%2Flogo_neg.png").forEach { n ->
            assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo-orden/$id/$order/foto/$n") { header("X-Forwarded-For", "10.6.6.6") }.status, n)
        }
        // Con un enlace de otra orden (otra firma) no se da la foto.
        val (_, order2) = RepairLink.path(s.biz, key, 2).removePrefix("/equipo/").split('/')
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/equipo-orden/$id/$order2/foto/rep_a.jpg") { header("X-Forwarded-For", "10.6.6.6") }.status)
        // La página tiene dónde ponerlos.
        assertTrue("id=\"logo\"" in c.get(RepairLink.path(s.biz, key, 1)).bodyAsText())
    }

    /**
     * Novedad al cliente ("Mensaje del taller"): la página de la orden trae la última (texto, hora, primer nombre y puesto
     * de quien la mandó) y las últimas 20 en "Lo que ha pasado", como texto. Sin novedades se ve como siempre. Nunca sale
     * otra cosa de la orden (nombre, teléfono, nota, diagnóstico) y con el enlace de otra orden no se leen.
     */
    @Test
    fun novedadesDelTallerEnLaPaginaDelCliente() = testApplication {
        val c = api()
        val s = c.business("novedad@celulares.com", "Bladi Tech Celular", "PHONES")
        val repo = server.tenants.repo(s.biz)
        val rid = repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Juan Cliente", clientPhone = "8095550001", brand = "LG", model = "V60 ThinQ",
            problem = "No enciende", technician = "Bladimir Rodríguez", notes = "NOTA-INTERNA"), "Efectivo", "Caja 1", null, "Dueño")).toString().toLong()
        repo.applyLocal(Op.SaveRepair(com.vitrinapos.data.RepairDraft(clientName = "Ana", brand = "Samsung", model = "A54", problem = "No carga"), "Efectivo", "Caja 1", null, "Dueño"))
        repo.applyLocal(Op.SetRepairStatus(rid, com.vitrinapos.data.RepairStatus.DIAGNOSIS, "", "Dueño"))
        repo.applyLocal(Op.SetRepairDiagnosis(rid, "DIAG-SECRETO", "Dueño"))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        val key = repo.currentSettings().repairKey
        val (id, order) = RepairLink.path(s.biz, key, 1).removePrefix("/equipo/").split('/')
        val (_, order2) = RepairLink.path(s.biz, key, 2).removePrefix("/equipo/").split('/')
        var n = 0
        suspend fun raw(o: String = order) = c.get("/v1/equipo-orden/$id/$o") { header("X-Forwarded-For", "10.8.8.${++n}") }
        suspend fun out(o: String = order) = json.decodeFromString(RepairPublicOut.serializer(), raw(o).bodyAsText())

        // Sin novedades: como siempre (sin tarjeta y solo los cambios de estado).
        out().let { o ->
            assertEquals(null, o.news)
            assertEquals(listOf("En diagnóstico", "Recibido"), o.history.map { it.status })
            assertTrue(o.history.all { it.text.isEmpty() })
        }

        // 25 novedades (una con HTML): la tarjeta trae la última y "Lo que ha pasado" solo las últimas 20, como texto.
        val html = "<img src=x onerror=alert(1)> Seguimos <b>trabajando</b> & \"listo\""
        for (i in 1..24) repo.applyLocal(Op.SendRepairNews(rid, "Mensaje $i", null, "Bladimir Rodríguez"))
        repo.applyLocal(Op.SendRepairNews(rid, html, null, "Bladimir Rodríguez"))
        val body = raw().bodyAsText()
        val o = json.decodeFromString(RepairPublicOut.serializer(), body)
        val news = assertNotNull(o.news)
        assertEquals(html, news.text, "el texto llega tal cual: la página lo pone como texto, nunca como HTML")
        assertEquals("Bladimir", news.by)
        assertEquals("técnico", news.role)
        assertTrue(news.fresh)
        val msgs = o.history.filter { it.text.isNotEmpty() }
        assertEquals(com.vitrinapos.data.RepairNews.PUBLIC_MAX, msgs.size)
        assertEquals(html, msgs.first().text)
        assertEquals("Mensaje 6", msgs.last().text)
        assertTrue(msgs.all { it.status == RepairLink.NEWS_TITLE })
        assertEquals(listOf("En diagnóstico", "Recibido"), o.history.filter { it.text.isEmpty() }.map { it.status })
        // El JSON no rompe nada (comillas escapadas) y no trae nada más de la orden.
        assertFalse(body.contains("alert(1)> Seguimos <b>trabajando</b> & \"listo\""), "las comillas van escapadas en el JSON")
        listOf("Juan", "8095550001", "NOTA-INTERNA", "DIAG-SECRETO", "Rodríguez", "No enciende").forEach { assertFalse(body.contains(it), "no debe salir: $it") }

        // Con el enlace de la otra orden no se ven (y una firma cambiada no abre nada).
        out(order2).let { o2 -> assertEquals(null, o2.news); assertTrue(o2.history.none { it.text.isNotEmpty() }) }
        val forged = order.substringBefore('.') + "." + order2.substringAfter('.')
        assertEquals(HttpStatusCode.NotFound, raw(forged).status)

        // La página pone el texto con textContent (nunca innerHTML) y sin novedades dice "Último cambio" como antes.
        val js = c.get("/tv-app/orden.js").bodyAsText()
        assertTrue("$(\"msjTxt\").textContent = n.text" in js)
        assertTrue("p.textContent = h.text" in js)
        assertFalse(Regex("innerHTML\\s*=\\s*[^\"';]*(text|news)").containsMatchIn(js))
        val page = c.get(RepairLink.path(s.biz, key, 1)).bodyAsText()
        assertTrue("id=\"msj\" hidden" in page && ">Último cambio<" in page)
    }
}
