package com.vitrinapos.server

import com.vitrinapos.data.AreaDevice
import com.vitrinapos.data.Areas
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Áreas del negocio en la nube (una base por negocio con el mismo núcleo): crear áreas y asignar por la API, la venta de
 * un equipo de antes (sin áreas), "Cada caja vende solo su área" y la TV de un área.
 */
class AreasNubeTest {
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val device: String, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "COLMADO", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, c.deviceId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)
    private suspend fun HttpClient.id(s: Session, op: Op): Long = op(s, op).let { r ->
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText()); r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
    }

    @Test
    fun colmadoYFerreteriaEnLaNube() = testApplication {
        val c = api()
        val s = c.business("esquina@colmado.com", "Colmado y Ferretería La Esquina")
        val repo = server.tenants.repo(s.biz)
        // Crear las áreas y encenderlas.
        val colmado = c.id(s, Op.SaveArea(null, "Colmado", Areas.palette[0], "cart"))
        val ferreteria = c.id(s, Op.SaveArea(null, "Ferretería", Areas.palette[1], "tools"))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("areasOn" to "true", "areaDefault" to colmado.toString(), "requireCash" to "false", "taxRate" to "0"))).status)
        val arroz = c.id(s, Op.SaveProduct(ProductDraft(null, "Arroz Campo 5 lb", "ARZ", null, null, 15_000, 19_500, 50.0, 1.0, "und", false, true, null, "", areaId = colmado), ""))
        val tubo = c.id(s, Op.SaveProduct(ProductDraft(null, "Tubo PVC 1/2\"", "TUB", null, null, 8_000, 12_000, 50.0, 1.0, "und", false, true, null, "", areaId = ferreteria), ""))
        // Los equipos reciben las áreas con los cambios.
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue(changes.changes.count { it.t == "area" } >= 2)
        assertTrue(changes.changes.any { it.t == "product" && it.row?.get("areaId")?.jsonPrimitive?.content == ferreteria.toString() })

        // Un equipo de antes vende sin áreas (sin el campo): la nube pone cada línea en el área de su producto.
        val p1 = repo.db.productQueries.selectById(arroz).executeAsOne(); val p2 = repo.db.productQueries.selectById(tubo).executeAsOne()
        val sale = Op.RecordSale(listOf(CartLine.of(p1, 1.0), CartLine.of(p2, 1.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 31_500, null, "", null, "", 0)
        val oldJson = Op.json.encodeToString(Op.serializer(), sale).replace(",\"areaId\":null", "")
        val r = c.post("/v1/operaciones") {
            contentType(ContentType.Application.Json)
            setBody("{\"opId\":\"viejo-1\",\"op\":$oldJson}")
            header("X-Forwarded-For", "10.0.0.1"); header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user)
        }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val saleId = r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        assertEquals(Areas.MIXED, repo.db.saleQueries.selectById(saleId).executeAsOne().areaId)
        assertEquals(listOf(colmado, ferreteria), repo.db.saleQueries.itemsBySale(saleId).executeAsList().map { it.areaId })

        // Este equipo es la Caja 1 del colmado; con "Cada caja vende solo su área" no cobra el tubo.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SetDeviceAreas(AreaDevice(s.device, "Caja 1", "Computadora", listOf(colmado)))).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SetDeviceAreas(AreaDevice("caja-2", "Caja 2", "Computadora", listOf(ferreteria)))).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("areaDeviceOnly" to "true"))).status)
        val no = c.op(s, sale.copy(lines = listOf(CartLine.of(p2, 1.0)), received = 12_000))
        assertEquals(HttpStatusCode.UnprocessableEntity, no.status)
        assertTrue(no.bodyAsText().contains("Este producto es de Ferretería: se cobra en la Caja 2"), no.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.op(s, sale.copy(lines = listOf(CartLine.of(p1, 1.0)), received = 19_500)).status)
        // La caja que se abre en este equipo es del colmado.
        c.id(s, Op.OpenCash(0, "", "", at = System.currentTimeMillis()))
        assertEquals(colmado, repo.db.cashSessionQueries.allOpen().executeAsList().single().areaId)

        // La TV de la ferretería (".a2" en la dirección) muestra solo sus productos y el nombre del área.
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        c.op(s, Op.SaveSettings(mapOf("tvOfferIds" to "$arroz,$tubo", "tvTemplate" to "1")))
        val key = c.postJson("/v1/tv/enlace", TvLinkReq(false), s.token, s.user).body<CustomerTv.Link>().url.substringAfter("#").substringAfter('.')
        val all = c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>()
        assertEquals(2, all.offers.size)
        val ferre = c.get("/v1/tv/${s.biz}/datos?k=$key&area=$ferreteria").body<TvData>()
        assertEquals(listOf("Tubo PVC 1/2\""), ferre.offers.map { it.name })
        assertEquals("Ferretería", ferre.tagline)
        // Elegida en la app ("Qué área muestra"): sin nada en la dirección.
        c.op(s, Op.SaveSettings(mapOf("tvArea" to colmado.toString())))
        assertEquals(listOf("Arroz Campo 5 lb"), c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().offers.map { it.name })

        // "Su compra" en vivo por área: cada TV muestra la compra de la caja de su área; la de todo el negocio, la última.
        c.op(s, Op.SaveSettings(mapOf("tvArea" to "0")))
        suspend fun vivo(area: Long?) = c.get("/v1/tv/${s.biz}/vivo?k=$key" + (area?.let { "&area=$it" } ?: "")).body<TvLiveOut>().cart
        suspend fun manda(cart: CustomerTv.LiveCart, area: Long?) = c.postJson("/v1/tv/vivo", CustomerTv.LiveReq(cart, area = area), s.token).body<CustomerTv.LiveReply>()
        assertNull(vivo(ferreteria))
        val delColmado = CustomerTv.cartFrom(listOf(CartLine.of(p1, 2.0)), 0, null, 39_000)
        assertFalse(manda(delColmado, colmado).active, "ninguna TV del colmado mirando todavía")
        assertEquals(listOf("Arroz Campo 5 lb"), vivo(colmado)?.lines?.map { it.name })
        assertTrue(manda(delColmado, colmado).active, "ya la mira la TV del colmado")
        assertNull(vivo(ferreteria), "la TV de la ferretería no muestra la compra del colmado")
        val deFerreteria = CustomerTv.cartFrom(listOf(CartLine.of(p2, 1.0)), 0, null, 12_000)
        assertTrue(manda(deFerreteria, ferreteria).active)
        assertEquals(listOf("Tubo PVC 1/2\""), vivo(ferreteria)?.lines?.map { it.name })
        assertEquals(listOf("Arroz Campo 5 lb"), vivo(colmado)?.lines?.map { it.name }, "cada una la suya, a la vez")
        assertEquals(listOf("Tubo PVC 1/2\""), vivo(null)?.lines?.map { it.name }, "la de todo el negocio, la última")
        // La del colmado se cobra y se vacía: la de la ferretería sigue.
        manda(CustomerTv.cartFrom(emptyList(), 0, null, 0), colmado)
        assertTrue(vivo(colmado)?.lines.isNullOrEmpty())
        assertEquals(1, vivo(ferreteria)?.lines?.size)
        // Una caja sin área (o una compra de las dos áreas): la ven todas las TV.
        manda(CustomerTv.cartFrom(listOf(CartLine.of(p1, 1.0), CartLine.of(p2, 1.0)), 0, null, 31_500), null)
        assertEquals(2, vivo(colmado)?.lines?.size)
        assertEquals(2, vivo(ferreteria)?.lines?.size)
    }
}
