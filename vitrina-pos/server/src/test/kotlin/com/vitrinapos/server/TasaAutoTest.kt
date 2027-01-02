package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.TasaDolar
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.DollarRateInfo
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
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tasa del dólar automática: los lectores de cada fuente, los reintentos, el panel y los negocios con "Sola cada día". */
class TasaAutoTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    /** Hora de República Dominicana. */
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, Tenants.ZONE).toInstant().toEpochMilli()
    private fun res(name: String) = javaClass.getResource("/tasa/$name")!!.readBytes()
    private fun market(v: Double) = """{"result":"success","base_code":"USD","rates":{"USD":1,"DOP":$v}}""".toByteArray()

    // ---------- Los lectores, con ejemplos guardados ----------

    @Test
    fun lectorDelBancoCentral() {
        // La hoja "Diaria" (aunque no sea la primera), la columna "VENTA" y la última fila con tasa: 61.2611 → 61.26.
        assertEquals(6126L, FuenteBancoCentral.parse(res("banco-central-tasa-referencia.xlsx")))
        // Lo que no es un Excel, o un Excel sin tasas, no da tasa (se sigue con la última).
        assertNull(FuenteBancoCentral.parse("<html>Mantenimiento</html>".toByteArray()))
        assertNull(FuenteBancoCentral.parse(res("mercado-er-api.json")))
        // Sin el encabezado "Venta": la última fila con compra y venta, la de la derecha.
        assertEquals(6126L, FuenteBancoCentral.venta(listOf(
            mapOf("A" to 2026.0, "B" to "Dic", "C" to 26.0, "D" to 61.0377, "E" to 61.2588),
            mapOf("C" to 27.0, "D" to 61.0402, "E" to 61.2611),
            mapOf("A" to "Fuente: Banco Central"),
        )))
    }

    @Test
    fun lectorDeLaOtraFuenteDeMercado() {
        assertEquals(6306L, FuenteMercado.parse(res("mercado-er-api.json")))
        assertNull(FuenteMercado.parse("""{"result":"error","error-type":"quota-reached"}""".toByteArray()))
        assertNull(FuenteMercado.parse("""{"result":"success","rates":{"DOP":0.6}}""".toByteArray()))
        assertNull(FuenteMercado.parse("no es json".toByteArray()))
        // El otro formato gratis ("usd" → "dop"), por si se cambia la dirección.
        assertEquals(6310L, FuenteMercado.parse("""{"date":"2026-12-27","usd":{"dop":63.1}}""".toByteArray()))
    }

    // ---------- A las 7:00 y, si falla, cada hora hasta las 12:00 ----------

    @Test
    fun reintentaCadaHoraHastaLasDoce() {
        val t = server.tasa
        var calls = 0
        var fail = true
        t.download = { url -> calls++; assertEquals(TASA_BANCO_CENTRAL_URL, url); if (fail) throw IOException("sin internet") else res("banco-central-tasa-referencia.xlsx") }
        assertFalse(t.tick(at(26, 6, 55))); assertEquals(0, calls)       // antes de las 7:00, nada
        assertFalse(t.tick(at(26, 7, 2))); assertEquals(1, calls)        // 7:00: falla
        assertFalse(t.admin(at(26, 7, 3)).failed)                        // con la tasa a mano no sale el aviso rojo
        assertFalse(t.tick(at(26, 7, 40))); assertEquals(1, calls)       // misma hora: no se repite
        assertFalse(t.tick(at(26, 8, 1))); assertEquals(2, calls)        // 8:00: otra vez
        fail = false
        assertTrue(t.tick(at(26, 9, 4))); assertEquals(3, calls)         // 9:00: se leyó
        assertEquals(6126L, server.control.dollarRates(TasaDolar.BC, 1).single().rate)
        assertFalse(t.tick(at(26, 10, 0))); assertEquals(3, calls)       // ya está la de hoy
        // Al otro día no contesta nunca: 7, 8, 9, 10, 11 y 12; a la 1:00 de la tarde ya no se intenta.
        fail = true
        for (h in 7..12) t.tick(at(27, h, 5))
        assertEquals(9, calls)
        assertFalse(t.tick(at(27, 13, 5))); assertEquals(9, calls)
    }

    // ---------- El panel ----------

    @Test
    fun panelSolaCadaDiaConSusAvisos() {
        val t = server.tasa
        var dop = 61.26
        var fail = false
        t.download = { if (fail) throw IOException("sin internet") else market(dop) }
        server.billing.saveSettings(BillingSettings(paypalOn = true, rate = 6113))
        t.savePanel(false, TasaDolar.MARKET, 3, at(26, 6))
        // Apagada: se lee igual (para "Banco Central hoy: X · Usar esa"), pero la tasa a mano no cambia.
        assertTrue(t.readNow(TasaDolar.MARKET, at(26, 7)))
        assertEquals(6113, server.billing.rate())
        assertEquals(6126, t.admin(at(26, 8)).today)

        // Encendida: la última leída más el margen (61.26 + 3 % = 63.10).
        t.savePanel(true, null, null, at(26, 8))
        assertEquals(6310, server.billing.rate())
        // Cambiar el margen la recalcula con la misma lectura.
        t.savePanel(null, null, 2, at(26, 8, 5)); assertEquals(6249, server.billing.rate())
        t.savePanel(null, null, 3, at(26, 8, 6)); assertEquals(6310, server.billing.rate())
        // Un panel de antes (sin los campos nuevos) no pisa la tasa que pone la nube.
        server.billing.saveSettings(BillingSettings(paypalOn = true, rate = 5000))
        assertEquals(6310, server.billing.rate())

        // Menos de 5 %: se pone sola.
        dop = 61.40
        assertTrue(t.readNow(TasaDolar.MARKET, at(27, 7)))
        assertEquals(6324, server.billing.rate())
        assertEquals(0, t.admin(at(27, 8)).pending)

        // 5 % o más: no se pone; queda el aviso amarillo (y el de Inicio).
        dop = 65.06
        assertTrue(t.readNow(TasaDolar.MARKET, at(28, 7)))
        assertEquals(6324, server.billing.rate())
        val a = t.admin(at(28, 8))
        assertEquals(6506, a.pending); assertEquals(6701, a.pendingRate); assertEquals("6.0", TasaDolar.pctText(a.pendingPct))
        assertEquals(a, server.billing.admin(at(28, 8)).tasa)
        // "Seguir con 63.24": se queda la de ahora; al otro día, si sigue igual de lejos, pregunta otra vez.
        t.decidePanel(false, at(28, 9))
        assertEquals(0, t.admin(at(28, 9)).pending); assertEquals(6324, server.billing.rate())
        assertTrue(t.readNow(TasaDolar.MARKET, at(29, 7)))
        assertEquals(6506, t.admin(at(29, 8)).pending)
        // "Usar 67.01".
        t.decidePanel(true, at(29, 9))
        assertEquals(6701, server.billing.rate())
        assertEquals(6506, t.admin(at(29, 9)).base)

        // No se pudo leer: se sigue con la última y sale el aviso rojo (se reintenta cada hora hasta las 12).
        fail = true
        assertFalse(t.readNow(TasaDolar.MARKET, at(30, 7)))
        val bad = t.admin(at(30, 8))
        assertTrue(bad.failed); assertTrue(bad.retry); assertEquals(6701, server.billing.rate())
        assertFalse(t.admin(at(30, 13)).retry)
        // Los últimos días leídos, el más nuevo a la derecha ("hoy" cuando es de hoy).
        fail = false; dop = 65.10
        assertTrue(t.readNow(TasaDolar.MARKET, at(31, 7)))
        val days = t.admin(at(31, 8)).days
        assertEquals(5, days.size)
        assertEquals("hoy", days.last().label); assertEquals(6510, days.last().rate)
        assertEquals(listOf(6126L, 6140L, 6506L, 6506L, 6510L), days.map { it.rate })
        assertFalse(t.admin(at(31, 8)).failed)

        // Apagarla: vuelve a escribirse a mano.
        t.savePanel(false, null, null, at(31, 9))
        server.billing.saveSettings(BillingSettings(paypalOn = true, rate = 6600, rateAuto = false))
        assertEquals(6600, server.billing.rate())
        assertTrue(t.readNow(TasaDolar.MARKET, at(31, 10)))
        assertEquals(6600, server.billing.rate())
    }

    @Test
    fun panelPorLaRed() = testApplication {
        val c = api()
        server.tasa.download = { market(61.26) }
        server.tasa.clock = { at(26, 8) }
        server.tasa.savePanel(false, TasaDolar.MARKET, 3)
        assertTrue(server.tasa.readNow(TasaDolar.MARKET))
        val r: AdminBilling = c.postJson("/admin/v1/cobros/ajustes", BillingSettings(paypalOn = true, rate = 6113, rateAuto = true, rateSource = TasaDolar.MARKET, rateMargin = 3), adminToken).body()
        assertEquals(6310, r.settings.rate); assertEquals(true, r.settings.rateAuto); assertEquals(6126, r.tasa!!.base)
        server.tasa.download = { market(65.06) }
        server.tasa.clock = { at(27, 7) }
        assertTrue(server.tasa.readNow(TasaDolar.MARKET))
        val used: AdminBilling = c.postJson("/admin/v1/cobros/tasa", TasaDecision(true), adminToken).body()
        assertEquals(6701, used.settings.rate); assertEquals(0, used.tasa!!.pending)
    }

    // ---------- Los negocios ----------

    private val json = Json(Op.json) { explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) }; followRedirects = false }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest("tasa@bladi.com", "Mostrador2026", "Bladimir", "Lavadero Bladi", "CARWASH", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    @Test
    fun negocioConLaTasaSolaCadaDia() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val t = server.tasa
        var dop = 61.26
        t.download = { market(dop) }
        t.savePanel(false, TasaDolar.MARKET, 3, at(26, 6))
        assertTrue(t.readNow(TasaDolar.MARKET, at(26, 7)))
        // La app pregunta la lectura de hoy para mostrar "Hoy: RD$ 62.49 por US$1" antes de guardar.
        val info: DollarRateInfo = c.get("/v1/cobros/tasa") { header("Authorization", "Bearer ${s.token}") }.body()
        assertEquals(DollarRateInfo(6126, TasaDolar.MARKET, at(26, 7)), info)

        // A mano, como hoy.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("payPaypalRate" to "5935"))).status)
        t.readNow(TasaDolar.MARKET, at(26, 7, 30))
        assertEquals(5935, repo.currentSettings().payPaypalRate)
        assertFalse(s.biz in t.registered())

        // "Sola cada día" con 2 %: la nube la pone ya (61.26 + 2 % = 62.49) en su payPaypalRate.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(TasaDolar.AUTO_KEY to TasaDolar.encodeAuto(TasaDolar.Auto(true, 2))))).status)
        assertEquals(6249, repo.currentSettings().payPaypalRate)
        val v0 = repo.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content }
        assertEquals(6126, TasaDolar.cloud(v0).base)
        assertTrue(s.biz in t.registered())

        // Al otro día, menos de 5 %: se pone sola (61.40 + 2 % = 62.63).
        dop = 61.40
        assertTrue(t.readNow(TasaDolar.MARKET, at(27, 7)))
        assertEquals(6263, repo.currentSettings().payPaypalRate)
        val v1 = repo.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content }
        assertEquals(TasaDolar.Cloud(6140, TasaDolar.MARKET, at(27, 7)), TasaDolar.cloud(v1))

        // Salta 6 %: no se pone; el negocio ve el aviso amarillo para aceptar o seguir.
        dop = 65.06
        assertTrue(t.readNow(TasaDolar.MARKET, at(28, 7)))
        assertEquals(6263, repo.currentSettings().payPaypalRate)
        val v2 = TasaDolar.cloud(repo.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content })
        assertEquals(6506, v2.pend); assertEquals(6140, v2.base)
        // "Usar 66.36" (lo hace la app en una sola operación).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("payPaypalRate" to TasaDolar.final(6506, 2).toString(),
            TasaDolar.CLOUD_KEY to TasaDolar.encodeCloud(v2.copy(base = 6506, pend = 0, at = at(28, 8)))))).status)
        assertEquals(6636, repo.currentSettings().payPaypalRate)

        // Cambiar el margen a 3 %: se recalcula con la lectura que tenía (65.06 + 3 % = 67.01).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(TasaDolar.AUTO_KEY to TasaDolar.encodeAuto(TasaDolar.Auto(true, 3))))).status)
        assertEquals(6701, repo.currentSettings().payPaypalRate)

        // "La escribo yo": se queda la que puso hasta que la cambie (la nube ya no la toca).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(TasaDolar.AUTO_KEY to TasaDolar.encodeAuto(TasaDolar.Auto(false, 3)), "payPaypalRate" to "6600"))).status)
        assertFalse(s.biz in t.registered())
        dop = 65.20
        assertTrue(t.readNow(TasaDolar.MARKET, at(29, 7)))
        assertEquals(6600, repo.currentSettings().payPaypalRate)
    }
}
