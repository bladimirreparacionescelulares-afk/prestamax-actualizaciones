package com.vitrinapos.server

import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.fiadoRowSync
import com.vitrinapos.data.fiadoRemindersToday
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
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fiados de equipos en la nube: el módulo del plan y los permisos, la página del cliente (solo su fiado, sin sus datos; con la
 * firma mala, 404), "Pagar mi cuota" con el enlace de pago del negocio (la cuota se anota sola), "Pagué por transferencia" con
 * la foto (espera a que el negocio la apruebe) y los recordatorios del día por correo (sin repetirse).
 */
class FiadosNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mailer = LogMailer()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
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

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "PHONES", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private val png = byteArrayOf(0x89.toByte()) + "PNG\r\n".toByteArray() + ByteArray(300) { 1 }

    private fun newFiado(pid: Long, serial: String, first: kotlinx.datetime.LocalDate) = Op.SaveFiado(
        Op.FiadoClient(null, "María Pérez", "809-555-0142", "maria@correo.do", "001-1234567-8"), pid, serial, 2_250_000, 450_000, PaymentMethods.CASH,
        rate = 10.0, count = 16, freq = Fiados.WEEKLY, freqDay = 5, first = first.toString(), lateFee = 5_000, graceDays = 1)

    @Test
    fun elModuloLosPermisosYLaPaginaDelCliente() = testApplication {
        val c = api()
        val s = c.business("fiados@celulares.com", "Bladi Tech Celular")
        val repo = server.tenants.repo(s.biz)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", "phone" to "(809) 555-0100")))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Galaxy A15 128 GB", "A15", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf("356789012345678", "356789012345679"), "Dueño"))
        val today = Time.local(Time.now()).date
        val first = Fiados.firstDue(today, Fiados.WEEKLY, 5)

        // Sin el módulo en el plan no se hace un fiado (ni se enciende); con el módulo como extra, sí.
        assertTrue(Modules.FIADOS !in server.entitlements(s.biz).modules)
        assertEquals(HttpStatusCode.Forbidden, c.op(s, newFiado(pid, "356789012345678", first)).status)
        c.op(s, Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
        assertFalse(repo.db.settingQueries.selectAll().executeAsList().any { it.key == Fiados.MOD_KEY && it.content == "true" }, "sin el plan no se enciende")
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true"))).status)
        val made = c.op(s, newFiado(pid, "356789012345678", first))
        assertEquals(HttpStatusCode.OK, made.status, made.bodyAsText())
        val f = repo.db.fiadoQueries.listAll().executeAsList().single()
        // Un cajero cobra cuotas pero no hace fiados.
        val cashierId = repo.applyLocal(Op.SaveUser(null, "Ana Cajera", com.vitrinapos.net.Crypto.pinHash("2468"), Roles.CASHIER, true)).toString().toLong()
        val cashier = repo.db.appUserQueries.selectById(cashierId).executeAsOne()
        assertNotNull(Rules.deny(newFiado(pid, "356789012345679", first), cashier))
        assertEquals(null, Rules.deny(Op.CollectFiado(f.id, 100_000, 0, PaymentMethods.CASH), cashier))
        assertEquals(listOf(Permission.COLLECT), Rules.permissionFor(Op.CollectFiado(f.id, 100_000, 0, PaymentMethods.CASH)))
        // Lo que ya se fió se cobra aunque el plan ya no traiga el módulo.
        assertEquals(null, Rules.moduleFor(Op.CollectFiado(f.id, 100_000, 0, PaymentMethods.CASH)))
        assertEquals(Modules.FIADOS, Rules.moduleFor(newFiado(pid, "x", first)))

        // La página del cliente: con la llave de los enlaces (la misma del taller).
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        val key = repo.currentSettings().repairKey
        val (id, code) = Fiados.path(s.biz, key, f.number).removePrefix("/fiado/").split('/')
        assertEquals(HttpStatusCode.OK, c.get("/fiado/$id/$code").status)
        assertTrue("fiado.js" in c.get("/fiado/$id/$code").bodyAsText())
        assertTrue("Pagar mi cuota" in c.get("/fiado-app/fiado.js").bodyAsText())
        val raw = c.get("/v1/fiado/$id/$code") { header("X-Forwarded-For", "10.5.5.5") }
        assertEquals(HttpStatusCode.OK, raw.status, raw.bodyAsText())
        val text = raw.bodyAsText()
        val pub: PubFiado = json.decodeFromString(PubFiado.serializer(), text)
        assertEquals("María", pub.firstName)
        assertEquals("F-0001", pub.code)
        assertEquals(16, pub.count); assertEquals(1_980_000, pub.owed)
        assertEquals("18095550100", pub.whatsapp)
        // Solo lo de su fiado: nunca su cédula, su teléfono, su correo, su apellido ni el IMEI.
        listOf("001-1234567-8", "809-555-0142", "maria@correo.do", "Pérez", "356789012345678").forEach { assertFalse(it in text, "la página no muestra $it") }
        // Con la firma mala (o la de otro fiado) no existe.
        val badSig = code.dropLast(1) + if (code.last() == '0') '1' else '0'
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/fiado/$id/$badSig") { header("X-Forwarded-For", "10.5.5.6") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/fiado/$id/F-0002.${code.substringAfter('.')}") { header("X-Forwarded-For", "10.5.5.6") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/fiado/${s.biz}.0000000000/$code") { header("X-Forwarded-For", "10.5.5.6") }.status)
        // Probar firmas se agota.
        repeat(20) { c.get("/v1/fiado/$id/$badSig") { header("X-Forwarded-For", "10.5.5.7") } }
        assertEquals(HttpStatusCode.TooManyRequests, c.get("/v1/fiado/$id/$code") { header("X-Forwarded-For", "10.5.5.7") }.status)

        // "Pagar mi cuota": sin enlaces de pago no se ofrece; con la práctica, el enlace va a su fiado y la cuota se anota sola.
        assertFalse(pub.canPay)
        assertEquals(HttpStatusCode.Conflict, c.post("/v1/fiado/$id/$code/pagar") { header("X-Forwarded-For", "10.5.5.8") }.status)
        repo.applyLocal(Op.SaveSettings(mapOf("payPractice" to "true", "payLink" to "true", "payLinkProvider" to Payments.PRACTICE)))
        val pay: PubFiadoPay = c.post("/v1/fiado/$id/$code/pagar") { header("X-Forwarded-For", "10.5.5.8") }.body()
        val linkCode = pay.url.substringAfterLast("/p/")
        val link = repo.db.payLinkQueries.byCode(linkCode).executeAsOne()
        assertEquals(Payments.TO_FIADO, link.target); assertEquals(f.id, link.fiadoId); assertEquals(123_800, link.amount)
        val page = c.get("/v1/enlace/$linkCode/pagar").bodyAsText()
        val order = Regex("/v1/pago/e\\.$linkCode/([A-Z0-9]+)/practica").find(page)!!.groupValues[1]
        c.submitForm("/v1/pago/e.$linkCode/$order/practica", parameters { append("r", "ok") })
        val afterPay = repo.fiadoRowSync(repo.db.fiadoQueries.byId(f.id).executeAsOne())
        assertEquals(1, afterPay.paidCount)
        assertEquals(1_980_000 - 123_800, afterPay.balance)
        assertTrue(afterPay.pays.any { it.method == PaymentMethods.CARD && it.amount == 123_800L })

        // "Pagué por transferencia": la foto y el comprobante esperan; al aprobarlo se cobra como transferencia.
        val up = c.put("/v1/fiado/$id/$code/foto") { header("X-Forwarded-For", "10.5.5.9"); header("Content-Length", png.size.toString()); contentType(ContentType.Image.PNG); setBody(png) }
        assertEquals(HttpStatusCode.OK, up.status, up.bodyAsText())
        val photo = up.body<PubFiadoPhoto>().photo
        assertTrue(FiadoCloud.PHOTO_NAME.matches(photo), photo)
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/fiado/$id/$code/comprobante", PubFiadoProofReq(99_000_000, photo), ip = "10.5.5.9").status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/fiado/$id/$code/comprobante", PubFiadoProofReq(123_800, photo), ip = "10.5.5.9").status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/fiado/$id/$code/comprobante", PubFiadoProofReq(123_800, "fp_00000000000000000000.png"), ip = "10.5.5.9").status)
        val proof = repo.db.fiadoQueries.proofsPending().executeAsList().single()
        assertEquals(123_800L, c.get("/v1/fiado/$id/$code") { header("X-Forwarded-For", "10.5.5.10") }.body<PubFiado>().pending)
        // Un equipo no puede inventarse un comprobante del cliente (lo anota la nube).
        assertEquals(HttpStatusCode.Forbidden, c.op(s, Op.SaveFiadoProof(f.id, 100, photo)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.DecideFiadoProof(proof.id, true)).status)
        val afterProof = repo.fiadoRowSync(repo.db.fiadoQueries.byId(f.id).executeAsOne())
        assertEquals(2, afterProof.paidCount)
        assertTrue(afterProof.pays.any { it.method == PaymentMethods.TRANSFER })
        assertEquals(Fiados.PROOF_OK, repo.db.fiadoQueries.proofById(proof.id).executeAsOne().status)
    }

    @Test
    fun recordatoriosDelDiaPorCorreo() = testApplication {
        val c = api()
        val s = c.business("recordar@celulares.com", "Bladi Tech Celular")
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", Fiados.MOD_KEY to "true")))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "iPhone 12 64 GB", "IP12", null, null, 2_000_000, 3_000_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf("353912110000011"), "Dueño"))
        val today = Time.local(Time.now()).date
        val id = repo.applyLocal(newFiado(pid, "353912110000011", Fiados.firstDue(today, Fiados.WEEKLY, 5)).copy(price = 3_000_000)).toString().toLong()
        // La primera cuota vence mañana: le toca "1 día antes".
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        val tomorrow = today.plus(DatePeriod(days = 1))
        val cuotas = com.vitrinapos.data.Debts.decode(f.cuotas).mapIndexed { i, q -> q.copy(due = tomorrow.plus(DatePeriod(days = 7 * i))) }
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, com.vitrinapos.data.Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        assertEquals(1, repo.fiadoRemindersToday().size)
        val before = mailer.sent.size
        assertEquals(1, server.fiados.runAll())
        assertEquals(before + 1, mailer.sent.size)
        assertTrue(mailer.sent.last().let { it.first == "maria@correo.do" && "Mañana vence tu cuota" in it.second }, mailer.sent.last().toString())
        // Queda en el fiado y no se repite el mismo día.
        assertTrue(Fiados.messages(repo.db.fiadoQueries.byId(id).executeAsOne().events).any { it.kind == Fiados.EV_EMAIL })
        assertEquals(0, server.fiados.runAll())
        // Apagado en Configuración: no se manda (otro negocio igual, mañana; aquí basta con la regla).
        assertEquals(null, Fiados.remindToday(repo.fiadoRowSync(repo.db.fiadoQueries.byId(id).executeAsOne()), Fiados.Config(remindBefore = false)))
        // El recibo por correo al cobrar desde un equipo.
        val r = c.op(s, Op.CollectFiado(id, cuotas[0].amount, 0, PaymentMethods.CASH))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        server.background.drain() // el recibo sale en la fila de fondo (el equipo no espera)
        assertTrue(mailer.sent.last().second.endsWith("Recibo de tu cuota"), mailer.sent.last().second)
    }

    @Test
    fun pagarEnLineaLaCuotaConSuRecargo() = testApplication {
        val c = api()
        val s = c.business("recargo@celulares.com", "Bladi Tech Celular")
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "true", Fiados.MOD_KEY to "true")))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Galaxy A05", "A05", null, null, 800_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf("351234560000021"), "Dueño"))
        val today = Time.local(Time.now()).date
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false")))
        val id = repo.applyLocal(newFiado(pid, "351234560000021", Fiados.firstDue(today, Fiados.WEEKLY, 5)).copy(count = 8, rate = 0.0)).toString().toLong()
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "true")))
        // La primera cuota (RD$2,250) venció hace 4 días: 3 días de recargo de RD$50 (1 de gracia).
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        val dates = Fiados.dueDates(today.plus(DatePeriod(days = -4)), Fiados.WEEKLY, 0, 8)
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, com.vitrinapos.data.Debts.encode(com.vitrinapos.data.Debts.decode(f.cuotas).mapIndexed { i, q -> q.copy(due = dates[i]) }),
            f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        repo.applyLocal(Op.SaveSettings(mapOf("payPractice" to "true", "payLink" to "true", "payLinkProvider" to Payments.PRACTICE)))
        val (pubId, code) = Fiados.path(s.biz, repo.currentSettings().repairKey, f.number).removePrefix("/fiado/").split('/')
        // La página: el desglose (cuota + recargo = a pagar hoy), calculado aquí con las reglas de la app.
        val pub = c.get("/v1/fiado/$pubId/$code") { header("X-Forwarded-For", "10.6.6.1") }.body<PubFiado>()
        assertTrue(pub.canPay)
        assertEquals(240_000, pub.payAmount); assertEquals(15_000, pub.payFee); assertEquals("Recargo por atraso (3 días)", pub.feeLabel)
        assertEquals(listOf(225_000L), pub.payLines.map { it.amount })
        assertTrue(pub.payLines.single().label.startsWith("Cuota 1 · "))
        // El enlace cobra la cuota con el recargo, y el desglose sale en su página.
        val pay: PubFiadoPay = c.post("/v1/fiado/$pubId/$code/pagar") { header("X-Forwarded-For", "10.6.6.2") }.body()
        val linkCode = pay.url.substringAfterLast("/p/")
        val link = repo.db.payLinkQueries.byCode(linkCode).executeAsOne()
        assertEquals(240_000, link.amount)
        assertTrue(link.detail.contains("Recargo por atraso (3 días)|15000"), link.detail)
        val page = c.get("/v1/enlace/$linkCode/pagar").bodyAsText()
        val order = Regex("/v1/pago/e\\.$linkCode/([A-Z0-9]+)/practica").find(page)!!.groupValues[1]
        c.submitForm("/v1/pago/e.$linkCode/$order/practica", parameters { append("r", "ok") })
        // Se anota como en el negocio: primero el recargo (la venta "Recargo por atraso") y después la cuota más vieja.
        val r = repo.fiadoRowSync(repo.db.fiadoQueries.byId(id).executeAsOne())
        assertEquals(0, r.feesDue); assertEquals(1, r.paidCount); assertEquals(0, r.lateDays)
        val p = r.pays.single { it.method == PaymentMethods.CARD }
        assertEquals(240_000, p.amount); assertEquals(15_000, p.fee); assertEquals(225_000, p.cuota)
        val feeSale = repo.db.saleQueries.selectById(p.feeSaleId!!).executeAsOne()
        assertEquals(15_000, feeSale.total)
        assertTrue(repo.db.saleQueries.itemsBySale(feeSale.id).executeAsList().single().name.startsWith("Recargo por atraso"))
        // Sin atraso, la página vuelve a lo de siempre: la próxima cuota sola.
        val after = c.get("/v1/fiado/$pubId/$code") { header("X-Forwarded-For", "10.6.6.3") }.body<PubFiado>()
        assertEquals(0, after.payFee); assertEquals("", after.feeLabel); assertEquals(225_000, after.payAmount)
    }

    @Test
    fun losRecordatoriosSalenALaHoraDelNegocio() = testApplication {
        val c = api()
        val s = c.business("hora@celulares.com", "Bladi Tech Celular")
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", Fiados.MOD_KEY to "true")))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "iPhone 12 64 GB", "IP12", null, null, 2_000_000, 3_000_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf("353912110000099"), "Dueño"))
        val today = Time.local(Time.now()).date
        val id = repo.applyLocal(newFiado(pid, "353912110000099", Fiados.firstDue(today, Fiados.WEEKLY, 5)).copy(price = 3_000_000)).toString().toLong()
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        val tomorrow = today.plus(DatePeriod(days = 1))
        val cuotas = com.vitrinapos.data.Debts.decode(f.cuotas).mapIndexed { i, q -> q.copy(due = tomorrow.plus(DatePeriod(days = 7 * i))) }
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, com.vitrinapos.data.Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        // De entrada a las 9:00 a. m.; este negocio la puso a las 3:00 p. m.
        assertEquals(9, Fiados.Config().remindHour)
        assertEquals("3:00 p. m.", Fiados.hourText(15)); assertEquals("12:00 p. m.", Fiados.hourText(12)); assertEquals("9:00 a. m.", Fiados.hourText(9))
        repo.applyLocal(Op.SaveSettings(mapOf(Fiados.CFG_KEY to Fiados.encode(Fiados.Config(remindHour = 15)))))
        // Fuera de las horas que se ofrecen (6 a. m. a 9 p. m.) se acomoda: nunca a las 3:00 a. m. de las tareas de la noche.
        assertEquals(6, Fiados.parse(Fiados.encode(Fiados.Config(remindHour = 3))).remindHour)
        // A su hora o hasta 2 horas después (si el servidor estuvo apagado); nunca antes.
        assertFalse(FiadoCloud.hourDue(15, 14)); assertTrue(FiadoCloud.hourDue(15, 15)); assertTrue(FiadoCloud.hourDue(15, 17)); assertFalse(FiadoCloud.hourDue(15, 18))
        fun at(h: Int, m: Int) = java.time.ZonedDateTime.of(java.time.LocalDate.parse(today.toString()), java.time.LocalTime.of(h, m), Tenants.ZONE).toInstant().toEpochMilli()
        val before = mailer.sent.size
        // A las 9:10 a. m. no le toca (ni queda anotado).
        assertEquals(0, server.fiados.runHourly(at(9, 10)))
        assertEquals(null, server.control.setting(FiadoCloud.doneKey(s.biz)))
        // A las 3:10 p. m., sí: un correo.
        assertEquals(1, server.fiados.runHourly(at(15, 10)))
        assertEquals(before + 1, mailer.sent.size)
        assertTrue("Mañana vence tu cuota" in mailer.sent.last().second)
        // Nunca dos veces el mismo día (ni en la misma hora ni en la de ponerse al día).
        assertEquals(0, server.fiados.runHourly(at(15, 40)))
        assertEquals(0, server.fiados.runHourly(at(16, 10)))
        assertEquals(before + 1, mailer.sent.size)
        assertEquals(java.time.LocalDate.parse(today.toString()).toString(), server.control.setting(FiadoCloud.doneKey(s.biz)))
    }
}
