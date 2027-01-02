package com.vitrinapos.server

import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.net.SignupRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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
 * Panel → ficha → Editar datos: el tipo de negocio (con su plan y sus extras, como si se hubiera registrado así), el dueño,
 * el correo con el que entra, WhatsApp, teléfono y RNC. Se revisan las filas de la base central y de la base del negocio.
 */
class PanelEditarTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var url: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer
    private val adminToken = "admin-" + Secure.token(16)

    /** Lo que pone el tipo de negocio en la configuración del negocio. */
    private val typeKeys = listOf("businessType", "modTaller", "modImei", "modVariants", "modQuotes", "modLabels", "modSpa", "modCarwash", "modInsurance", "modPharma")

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        mailer = LogMailer()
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

    private suspend inline fun <reified T> HttpClient.putAdmin(path: String, body: T, token: String? = adminToken): HttpResponse =
        put("/admin/v1$path") { contentType(ContentType.Application.Json); setBody(body); token?.let { header("Authorization", "Bearer $it") } }

    private fun create(email: String, name: String, type: String, plan: String): Long =
        runBlocking { server.createFromSignup(SignupRequest(email, "Mostrador2026", "Dueño Uno", name, type, "1234", plan = plan)) }

    /** Una consulta directa a la base central. */
    private fun <T> sql(q: String, vararg a: Any?, map: (java.sql.ResultSet) -> T): List<T> = DriverManager.getConnection(url).use { c ->
        c.prepareStatement(q).use { st -> a.forEachIndexed { i, v -> st.setObject(i + 1, v) }; st.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } } }
    }

    /** Las filas de la tabla `setting` de la base del negocio (no el flujo de la configuración). */
    private fun rows(id: Long): Map<String, String> = server.tenants.use(id) { r -> r.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content } }

    /** Lo del tipo, de las filas (lo que no tiene fila vale lo de siempre: así se guarda la configuración). */
    private fun typed(id: Long): Map<String, String> {
        val r = rows(id); val d = com.vitrinapos.data.AppSettings().toMap()
        return typeKeys.associateWith { r[it] ?: d.getValue(it) }
    }

    private fun log(): List<Pair<String, String>> = sql("SELECT accion, detalle FROM admin_actividad ORDER BY id") { it.getString(1) to it.getString(2) }

    @Test
    fun soloConLaClaveDelPanel() = testApplication {
        val c = api()
        val id = create("a@uno.do", "Farmacia Uno", "PHARMACY", "farmacia")
        assertEquals(HttpStatusCode.Unauthorized, c.putAdmin("/negocios/$id/datos", BusinessEdit(type = "SUPER"), token = null).status)
        assertEquals(HttpStatusCode.Unauthorized, c.putAdmin("/negocios/$id/datos", BusinessEdit(type = "SUPER"), token = "otra").status)
        assertEquals(HttpStatusCode.Unauthorized, c.putAdmin("/negocios/$id/tipo", TypeChange("SUPER"), token = null).status)
        assertEquals("PHARMACY", sql("SELECT tipo FROM negocio WHERE id = ?", id) { it.getString(1) }.single(), "sin la clave no cambia nada")
        assertEquals(HttpStatusCode.NotFound, c.putAdmin("/negocios/999999/tipo", TypeChange("SUPER")).status)
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/tipo", TypeChange("PANADERIA")).status)
    }

    @Test
    fun farmaciaASupermercadoComoSiSeHubieraRegistradoAsi() = testApplication {
        val c = api()
        val id = create("a@uno.do", "Farmacia San Rafael", "PHARMACY", "farmacia")
        server.control.addExtraModule(id, "seguros", 50000)
        server.control.addExtraModule(id, "pedido", 30000)
        server.control.addExtraModule(id, "taller", 40000)
        server.tenants.use(id) { it.applyLocal(Op.SaveSettings(mapOf("modInsurance" to "true", "modPharma" to "true")), "Prueba", "Nube") }
        assertEquals("PHARMACY", typed(id)["businessType"]); assertEquals("true", typed(id)["modPharma"])

        // En el panel se ve el plan del mismo nivel en cada familia: Farmacia → Negocio.
        val list: List<AdminBusiness> = c.get("/admin/v1/negocios") { header("Authorization", "Bearer $adminToken") }.body()
        assertEquals("negocio", list.single { it.id == id }.planFor["GENERAL"])
        assertEquals("farmacia", list.single { it.id == id }.planFor["PHARMACY"])

        // Tipo, plan y extras de farmacia en un solo paso (taller no es de farmacia: se queda).
        val res = c.putAdmin("/negocios/$id/datos", BusinessEdit(type = "SUPER", plan = "negocio", removeExtras = listOf("seguros", "pedido")))
        assertEquals(HttpStatusCode.OK, res.status, res.bodyAsText())
        val r: BusinessEdited = res.body()
        assertFalse(r.planMismatch); assertEquals("GENERAL", r.planKind)
        assertTrue("Tipo" in r.changed && "Plan" in r.changed, r.changed.toString())

        // Base central.
        assertEquals("SUPER", sql("SELECT tipo FROM negocio WHERE id = ?", id) { it.getString(1) }.single())
        assertEquals("negocio", sql("SELECT plan_id FROM suscripcion WHERE negocio_id = ?", id) { it.getString(1) }.single())
        val active = sql("SELECT modulo FROM modulo_extra WHERE negocio_id = ? AND (hasta IS NULL OR hasta > now())", id) { it.getString(1) }.toSet()
        assertEquals(setOf("taller"), active, "los extras de farmacia se quitan; los demás se quedan")
        assertEquals(3, sql("SELECT COUNT(*) FROM modulo_extra WHERE negocio_id = ?", id) { it.getInt(1) }.single(), "quitar un extra no borra la fila")

        // Base del negocio: igual que un supermercado recién registrado con el plan Negocio.
        val fresh = create("b@dos.do", "Super Nuevo", "SUPER", "negocio")
        assertEquals(typed(fresh), typed(id))
        assertEquals("false", typed(id)["modPharma"]); assertEquals("false", typed(id)["modInsurance"])
        assertEquals(BusinessType.SUPER.apply(com.vitrinapos.data.AppSettings()).toMap().filterKeys { it in typeKeys }, typed(id))
        // Los lotes de la farmacia no se tocan: solo se esconden (aquí: la configuración de la farmacia sigue).
        assertEquals("Farmacia San Rafael", rows(id)["businessName"])
        // En un supermercado se ve la báscula.
        assertTrue(BusinessType.scaleShown(server.tenants.use(id) { it.currentSettings() }, weighedProducts = false))

        // Actividad en palabras.
        val acts = log()
        assertTrue("Cambió el tipo de negocio" to "negocio $id · «Farmacia» → «Supermercado»" in acts, acts.toString())
        assertTrue("Cambió el plan" to "negocio $id → negocio" in acts)
        assertTrue("Quitó un módulo" to "negocio $id · seguros" in acts && "Quitó un módulo" to "negocio $id · pedido" in acts)
        val shown = PanelActivity.render("Cambió el tipo de negocio", "negocio $id · «Farmacia» → «Supermercado»", 0, mapOf(id to "Farmacia San Rafael"), emptyMap())
        assertEquals("Cambió el tipo de negocio · «Farmacia» → «Supermercado»", shown.text)
        assertEquals("Farmacia San Rafael", shown.sub)

        // Otra vez lo mismo: no hay nada que cambiar.
        assertEquals(emptyList(), c.putAdmin("/negocios/$id/tipo", TypeChange("SUPER")).body<BusinessEdited>().changed)
        // Un extra que no tiene no se puede quitar (y no se guarda nada).
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(type = "COLMADO", removeExtras = listOf("spa"))).status)
        assertEquals("SUPER", sql("SELECT tipo FROM negocio WHERE id = ?", id) { it.getString(1) }.single())
    }

    @Test
    fun avisaSiElPlanNoEsDeSuTipoYSugiereElDelMismoNivel() = testApplication {
        val c = api()
        val id = create("a@uno.do", "Farmacia Pro", "PHARMACY", "farmacia-pro")
        val r: BusinessEdited = c.putAdmin("/negocios/$id/tipo", TypeChange("SUPER")).body()
        assertTrue(r.planMismatch); assertEquals("GENERAL", r.planKind); assertEquals("pro", r.suggestedPlan)
        assertTrue("Farmacia Pro" in r.warning && "planes generales" in r.warning, r.warning)
        assertEquals("farmacia-pro", sql("SELECT plan_id FROM suscripcion WHERE negocio_id = ?", id) { it.getString(1) }.single(), "sin elegir plan, el plan no cambia")
        // Un supermercado con plan de farmacia: como si se hubiera registrado así (el plan trae farmacia y seguros).
        assertEquals("true", typed(id)["modPharma"])

        // Básico → básico, el del medio → el del medio, pro → pro (y al revés).
        val cs = server.control
        assertEquals("esencial", cs.equivalentPlan("farmacia-basica", "GENERAL"))
        assertEquals("negocio", cs.equivalentPlan("farmacia", "GENERAL"))
        assertEquals("pro", cs.equivalentPlan("farmacia-pro", "GENERAL"))
        assertEquals("farmacia-basica", cs.equivalentPlan("esencial", "PHARMACY"))
        assertEquals("lavadero-pro", cs.equivalentPlan("pro", "CARWASH"))
        assertNull(cs.equivalentPlan("negocio", "GENERAL"), "ya es de esa familia")
    }

    @Test
    fun supermercadoAFarmaciaEscondeLaBascula() = testApplication {
        val c = api()
        val id = create("a@uno.do", "Super La Fe", "SUPER", "negocio")
        assertTrue(BusinessType.scaleShown(server.tenants.use(id) { it.currentSettings() }, false))
        val r: BusinessEdited = c.putAdmin("/negocios/$id/tipo", TypeChange("PHARMACY", plan = "farmacia")).body()
        assertFalse(r.planMismatch)
        val fresh = create("b@dos.do", "Farmacia Nueva", "PHARMACY", "farmacia")
        assertEquals(typed(fresh), typed(id))
        val st = server.tenants.use(id) { it.currentSettings() }
        assertFalse(BusinessType.scaleShown(st, weighedProducts = false), "una farmacia no ve la báscula")
        assertTrue(BusinessType.scaleShown(st, weighedProducts = true), "salvo que ya venda por peso")
        assertTrue(BusinessType.scaleShown(st.copy(scaleOn = true), weighedProducts = false), "o tenga la báscula configurada")
        assertEquals("negocio $id · «Supermercado» → «Farmacia»", log().last { it.first == "Cambió el tipo de negocio" }.second)
    }

    @Test
    fun datosDelDuenoYDelNegocio() = testApplication {
        val c = api()
        val id = create("dueno@uno.do", "Celulares Uno", "PHONES", "pro")
        val other = create("otro@dos.do", "Colmado Dos", "COLMADO", "esencial")
        val accId = sql("SELECT cuenta_id FROM negocio WHERE id = ?", id) { it.getLong(1) }.single()
        server.control.addResetCode(accId, "hash-viejo", 30)

        // Lo que está mal no se guarda (y nada de lo demás tampoco).
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(rnc = "12345", ownerName = "Pedro Pérez")).status)
        assertEquals("Dueño Uno", sql("SELECT nombre FROM cuenta WHERE id = ?", accId) { it.getString(1) }.single())
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(email = "no-es-correo")).status)
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(whatsapp = "809")).status)
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(phone = "llamar")).status)
        assertEquals(HttpStatusCode.BadRequest, c.putAdmin("/negocios/$id/datos", BusinessEdit(ownerName = "P")).status)
        // El correo de otra cuenta no se puede usar.
        assertEquals(HttpStatusCode.Conflict, c.putAdmin("/negocios/$id/datos", BusinessEdit(email = " OTRO@dos.do ")).status)

        val res = c.putAdmin("/negocios/$id/datos", BusinessEdit(ownerName = " Pedro  Pérez ", email = "Pedro@Nuevo.do", whatsapp = "829 555 0101", phone = "809-555-0100", rnc = "131-23456-7"))
        assertEquals(HttpStatusCode.OK, res.status, res.bodyAsText())
        assertEquals(listOf("Dueño", "Correo", "WhatsApp", "Teléfono", "RNC"), res.body<BusinessEdited>().changed)
        // Cuenta: nombre y correo (entra con el nuevo; el código para recuperar que se mandó al de antes ya no sirve).
        assertEquals("Pedro Pérez" to "pedro@nuevo.do", sql("SELECT nombre, correo FROM cuenta WHERE id = ?", accId) { it.getString(1) to it.getString(2) }.single())
        assertEquals(accId, server.checkOwner("pedro@nuevo.do", "Mostrador2026").id)
        assertNull(server.control.accountByEmail("dueno@uno.do"))
        assertEquals(0, sql("SELECT COUNT(*) FROM restablecimiento WHERE cuenta_id = ? AND NOT usado", accId) { it.getInt(1) }.single())
        assertTrue(mailer.sent.any { it.first == "dueno@uno.do" } && mailer.sent.any { it.first == "pedro@nuevo.do" }, "se avisa a los dos correos")
        // WhatsApp en la base central; teléfono y RNC en la configuración del negocio.
        assertEquals("829 555 0101", sql("SELECT whatsapp FROM negocio WHERE id = ?", id) { it.getString(1) }.single())
        assertEquals("809-555-0100", rows(id)["phone"]); assertEquals("1-31-23456-7", rows(id)["taxId"])
        assertEquals("", rows(id)["fiscalRnc"].orEmpty(), "sin facturación electrónica, el RNC de la facturación no se toca")
        val acts = log()
        assertTrue("Cambió el correo del dueño" to "negocio $id · «dueno@uno.do» → «pedro@nuevo.do»" in acts, acts.toString())
        assertTrue("Cambió el nombre del dueño" to "negocio $id · «Dueño Uno» → «Pedro Pérez»" in acts)
        assertTrue("Cambió el WhatsApp" to "negocio $id · «—» → «829 555 0101»" in acts)
        assertTrue("Cambió el RNC" to "negocio $id · «—» → «1-31-23456-7»" in acts)
        assertEquals("Cambió el correo del dueño · «dueno@uno.do» → «pedro@nuevo.do»",
            PanelActivity.render("Cambió el correo del dueño", "negocio $id · «dueno@uno.do» → «pedro@nuevo.do»", 0, mapOf(id to "Celulares Uno"), emptyMap()).text)

        // Con facturación electrónica: el RNC de la facturación va con el del negocio, y no puede ser el de otro negocio.
        server.tenants.use(id) { it.applyLocal(Op.SaveSettings(mapOf("fiscalRnc" to "131234567")), "Prueba", "Nube") }
        server.control.setReceptor("101000011", other)
        assertEquals(HttpStatusCode.Conflict, c.putAdmin("/negocios/$id/datos", BusinessEdit(rnc = "101000011")).status)
        assertEquals("1-31-23456-7", rows(id)["taxId"])
        val r2: BusinessEdited = c.putAdmin("/negocios/$id/datos", BusinessEdit(rnc = "00112345678")).body()
        assertTrue("facturación electrónica" in r2.warning, r2.warning)
        assertEquals("001-1234567-8", rows(id)["taxId"]); assertEquals("00112345678", rows(id)["fiscalRnc"])
        assertEquals(id, server.control.receptorBusiness("00112345678"))
        assertNull(server.control.receptorBusiness("131234567"))
        // En la lista del panel se ven los datos nuevos.
        val b = c.get("/admin/v1/negocios") { header("Authorization", "Bearer $adminToken") }.body<List<AdminBusiness>>().single { it.id == id }
        assertEquals(listOf("Pedro Pérez", "pedro@nuevo.do", "829 555 0101", "809-555-0100", "001-1234567-8"), listOf(b.ownerName, b.email, b.whatsapp, b.phone, b.rnc))
        // El nombre por la vía de siempre sigue funcionando.
        assertEquals(HttpStatusCode.OK, c.put("/admin/v1/negocios/$id/nombre") { contentType(ContentType.Application.Json); setBody(com.vitrinapos.net.RenameRequest("Celulares Uno Plus")); header("Authorization", "Bearer $adminToken") }.status)
        assertEquals("Celulares Uno Plus", rows(id)["businessName"])
    }
}
