package com.vitrinapos.server

import com.vitrinapos.data.Feature
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.TypeFit
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import com.vitrinapos.net.WaAccountReq
import com.vitrinapos.net.WaStatus
import com.vitrinapos.net.WaTemplateReq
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * La regla única de qué ve cada tipo de negocio, en la nube: WhatsApp automático de un spa no muestra ni crea en Meta las
 * plantillas de fiados ni la del taller; la nube no acepta lo de un módulo que el tipo no ve; y el ajuste de una vez de los
 * negocios que ya existen (apaga lo que no corresponde, sin borrar datos, y no se repite).
 */
class TiposDeNegocioNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val calls = mutableListOf<List<String?>>()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        server.whatsapp.http = { m, u, b, t ->
            synchronized(calls) { calls += listOf(m, u, b, t) }
            when {
                m == "GET" && "fields=display_phone_number" in u -> 200 to """{"display_phone_number":"+1 809-555-0100","verified_name":"Spa Armonía","id":"109876543210"}"""
                m == "POST" && u.endsWith("/message_templates") -> 200 to """{"id":"55","status":"PENDING","category":"UTILITY"}"""
                m == "GET" && "/message_templates" in u -> 200 to """{"data":[""" + WhatsAppAuto.Tpl.entries.joinToString(",") { """{"name":"${it.metaName}","status":"APPROVED","language":"es","id":"1"}""" } + "]}"
                else -> 404 to """{"error":{"message":"no","code":100}}"""
            }
        }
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
            header("X-Forwarded-For", "10.0.0.8")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, type: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Ana", name, type, "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.status(s: Session): WaStatus =
        get("/v1/whatsapp") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    @Test
    fun whatsAppDeUnSpaSoloConSusCitas() = testApplication {
        val c = api()
        val s = c.business("spa@tipos.com", "SPA", "Spa Armonía")
        val repo = server.tenants.repo(s.biz)
        // Como un spa que antes fue tienda de celulares: el taller y los fiados quedaron encendidos.
        repo.applyLocal(Op.SaveSettings(mapOf("modTaller" to "true", Fiados.MOD_KEY to "true")))
        assertEquals(setOf("cita", "agendada"), c.status(s).templates.map { it.key }.toSet(), "sin cuotas, recibos ni \"Equipo listo\"")
        val r = c.postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", "EAAGm0PX4ZCpsBAKZBZCtokenDePrueba1234567890"), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        calls.clear()
        val made: WaStatus = c.postJson("/v1/whatsapp/plantillas/crear", "{}", s.token, s.user).body()
        val created = calls.filter { it[0] == "POST" && it[1]!!.endsWith("/message_templates") }.map { Json.parseToJsonElement(it[2]!!).jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(setOf("vitrina_recordatorio_cita", "vitrina_cita_agendada"), created.toSet(), "en su Meta solo las de citas")
        assertEquals(setOf("cita", "agendada"), made.templates.map { it.key }.toSet())
        val pub = repo.waConfNow()
        for (t in listOf(WhatsAppAuto.Tpl.REMINDER, WhatsAppAuto.Tpl.LATE, WhatsAppAuto.Tpl.RECEIPT, WhatsAppAuto.Tpl.DAILY, WhatsAppAuto.Tpl.REPAIR_READY))
            assertFalse(pub.tpl(t).on, "$t no se enciende")
        // Encender una que no es de su tipo no se puede.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/whatsapp/plantilla", WaTemplateReq("recordatorio", true), s.token, s.user).status)
    }

    @Test
    fun laNubeNoAceptaLoDeUnModuloQueElTipoNoVe() = testApplication {
        val c = api()
        // Un colmado en el plan Pro (que trae el taller para cualquier negocio): el tipo no lo ve.
        val s = c.business("colmado-pro@tipos.com", "COLMADO", "Colmado La Esquina")
        val repo = server.tenants.repo(s.biz)
        // Una orden de taller desde un equipo de antes: no entra.
        val rep = c.op(s, Op.SaveRepair(RepairDraft(clientName = "Pedro", brand = "Samsung", model = "A15", problem = "Pantalla"), "EFECTIVO", "eq", null, "Ana"))
        assertEquals(HttpStatusCode.Forbidden, rep.status, rep.bodyAsText())
        assertTrue("no es de tu tipo de negocio" in rep.bodyAsText(), rep.bodyAsText())
        // Encender el taller desde Configuración de un equipo de antes no tiene efecto.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("modTaller" to "true", "phone" to "809-555-0100"))).status)
        assertFalse(repo.currentSettings().modTaller); assertEquals("809-555-0100", repo.currentSettings().phone, "lo demás sí se guarda")
        // Comprado como extra: sí.
        server.control.addExtraModule(s.biz, Modules.WORKSHOP, 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("modTaller" to "true"))).status)
        assertTrue(repo.currentSettings().modTaller)
    }

    @Test
    fun losQueYaExistenSeAjustanUnaVez() = testApplication {
        val c = api()
        val spa = c.business("viejo@tipos.com", "SPA", "Spa Viejo")
        val col = c.business("colmado@tipos.com", "COLMADO", "Colmado La Esquina")
        val rs = server.tenants.repo(spa.biz)
        val rc = server.tenants.repo(col.biz)
        // El spa tiene el IMEI, las cotizaciones y los fiados encendidos (sin datos) y el taller con una orden vieja.
        rs.applyLocal(Op.SaveSettings(mapOf("modImei" to "true", "modQuotes" to "true", "modTaller" to "true", Fiados.MOD_KEY to "true")))
        rs.applyLocal(Op.SaveRepair(RepairDraft(clientName = "Laura", brand = "Samsung", model = "A15", problem = "Pantalla"), "EFECTIVO", "eq", null, "Ana"))
        // El colmado compró las cotizaciones como extra: no se tocan.
        server.control.addExtraModule(col.biz, Modules.QUOTES, 0)
        rc.applyLocal(Op.SaveSettings(mapOf("modQuotes" to "true", "modImei" to "true")))
        val done = TiposDeNegocio.fitBusinessTypes(server)
        assertEquals(listOf(Feature.IMEI, Feature.FIADOS, Feature.QUOTES), done[spa.biz])
        assertEquals(listOf(Feature.IMEI), done[col.biz])
        assertFalse(rs.currentSettings().modImei); assertFalse(rs.currentSettings().modQuotes); assertFalse(rs.fiadoConfNow().on)
        assertTrue(rs.currentSettings().modTaller, "con órdenes del taller lo sigue viendo")
        assertEquals(1, rs.db.repairQueries.selectAll().executeAsList().size, "no se borró nada")
        assertTrue(rc.currentSettings().modQuotes, "el extra comprado se queda")
        val log = rs.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.userName == TypeFit.ACTOR }.map { it.action }
        assertTrue("Se apagó Fiados de equipos: no corresponde a centro de masajes o spa" in log, log.toString())
        // Una sola vez: aunque se vuelva a encender, otro arranque no lo apaga.
        rs.applyLocal(Op.SaveSettings(mapOf("modImei" to "true")))
        assertTrue(TiposDeNegocio.fitBusinessTypes(server).isEmpty())
        server.control.setSetting(TiposDeNegocio.DONE, "")
        assertTrue(TiposDeNegocio.fitBusinessTypes(server).isEmpty(), "cada negocio guarda su marca")
        assertTrue(rs.currentSettings().modImei)
    }
}
