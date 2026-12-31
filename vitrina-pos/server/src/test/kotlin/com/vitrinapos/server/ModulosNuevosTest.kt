package com.vitrinapos.server

import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.Op
import com.vitrinapos.data.PlanModules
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
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 1.87 · módulos nuevos: la migración V18 agrega escanear, bancos, áreas, cobrar en caja, báscula, ponchador y Recursos
 * Humanos a los planes por escalón sin quitar nada; el servidor frena lo de un módulo que el plan no trae; quien ya lo
 * usaba lo conserva como extra; y el panel lee la lista de módulos con su nombre.
 */
class ModulosNuevosTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var url: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)
    private val extraDbs = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { c -> (extraDbs + dbName).forEach { c.createStatement().execute("DROP DATABASE IF EXISTS $it") } }
    }

    private val json = Json(Op.json) { explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.${(1..250).random()}")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private fun planModules(c: Connection): Map<String, Set<String>> =
        c.createStatement().executeQuery("SELECT plan_id, modulo FROM plan_modulo").use { rs ->
            buildList { while (rs.next()) add(rs.getString(1) to rs.getString(2)) }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

    private val new7 = PlanModules.NEW_187.toSet()
    private val middle = setOf("escanear", "bancos", "areas", "cobrarcaja", "bascula", "ponchador")

    @Test
    fun laMigracionAgregaPorEscalonYNoQuitaNada() {
        // Una base con las migraciones hasta la V17 (como está hoy en producción), con un plan hecho a mano en el panel.
        val old = "vt_" + Secure.digits(10); extraDbs += old
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $old") }
        val oldUrl = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$old?")
        DriverManager.getConnection(oldUrl).use { c ->
            for ((v, file) in ControlStore.MIGRATIONS) {
                if (v >= 18) continue
                c.createStatement().execute(javaClass.getResource("/db/$file")!!.readText())
            }
            c.createStatement().execute("INSERT INTO plan(id, nombre, max_equipos, max_usuarios) VALUES ('ferreteria-plus', 'Ferretería Plus', 2, 4)")
            c.createStatement().execute("INSERT INTO plan_modulo(plan_id, modulo) VALUES ('ferreteria-plus', 'ventas'), ('ferreteria-plus', 'inventario')")
            val before = planModules(c)
            c.createStatement().execute(javaClass.getResource("/db/V18__modulos_nuevos.sql")!!.readText())
            val after = planModules(c)
            // No se quita ningún módulo de ningún plan.
            before.forEach { (plan, mods) -> assertTrue(after.getValue(plan).containsAll(mods), "$plan perdió ${mods - after.getValue(plan)}") }
            fun added(p: String) = after.getValue(p) - before.getValue(p)
            // Generales.
            assertEquals(setOf("inventario", "cotizaciones", "escanear"), added("esencial"))
            assertEquals(setOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear"), after.getValue("esencial"))
            assertEquals(middle, added("negocio"))
            assertTrue(after.getValue("pro").containsAll(new7 + before.getValue("pro")))
            assertTrue("rrhh" !in after.getValue("negocio") && "rrhh" !in after.getValue("esencial"))
            // Farmacia, masajes y lavadero, por escalón.
            for ((basic, mid, top) in listOf(Triple("farmacia-basica", "farmacia", "farmacia-pro"), Triple("masajes-basico", "spa", "masajes-pro"),
                    Triple("lavadero-basico", "lavadero", "lavadero-pro"))) {
                assertEquals(setOf("escanear"), added(basic), basic)
                assertEquals(middle, added(mid), mid)
                assertEquals(new7, added(top), top)
            }
            // El plan hecho a mano conserva todo lo que ya traía (los siete).
            assertEquals(new7, added("ferreteria-plus"))
        }
        // La base nueva (todas las migraciones) queda igual.
        DriverManager.getConnection(url).use { c ->
            val now = planModules(c)
            assertTrue(now.getValue("negocio").containsAll(middle))
            assertTrue(now.getValue("pro").containsAll(new7))
        }
    }

    @Test
    fun elPanelLeeLosModulosConSuNombre() = testApplication {
        val c = api()
        assertTrue(c.get("/admin/v1/modulos").status in setOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden), "sin la llave del panel, no")
        val list: List<ModuleInfo> = c.get("/admin/v1/modulos") { header("Authorization", "Bearer $adminToken") }.body()
        assertEquals(Modules.all.toSet() - Modules.retired, list.map { it.key }.toSet())
        assertEquals("Recursos Humanos y nómina", list.single { it.key == "rrhh" }.nombre)
        assertEquals("Escanear y crear y plantillas de productos", list.single { it.key == "escanear" }.nombre)
        assertEquals(listOf("ventas"), list.filter { it.siempre }.map { it.key })
        assertTrue(list.all { it.nombre.isNotBlank() && it.nombre != it.key || it.key == "ventas" })
        // Se puede poner un módulo nuevo en un plan desde el panel.
        val r = c.postJson("/admin/v1/planes/esencial/modulos", PlanModule("bancos", true), adminToken)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue("bancos" in server.control.plan("esencial")!!.modules)
    }

    @Test
    fun elServidorFrenaLoQueElPlanNoTrae() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("dueno@colmado.com", "Mostrador2026", "Ana", "Colmado Ana", "COLMADO", "1234", "Caja 1", "Windows")).body()
        server.control.setPlan(cred.businessId, "esencial")
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        assertTrue("escanear" in t.entitlements.modules && "bancos" !in t.entitlements.modules && "rrhh" !in t.entitlements.modules)
        val admin = server.tenants.repo(cred.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), t.token, u.token)
        val bank = Op.SaveBankAccount(null, "BANCO", "Banco Popular", "Corriente", "4521", 0, true, false)

        // Esencial: ni bancos, ni áreas, ni ponchador, ni nómina. Lo básico (empleados, caja) sigue.
        val r1 = op(bank)
        assertEquals(HttpStatusCode.Forbidden, r1.status, r1.bodyAsText())
        assertTrue(r1.bodyAsText().contains("Caja y bancos"), r1.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, op(Op.SaveArea(null, "Ferretería", 0, "")).status)
        assertEquals(HttpStatusCode.Forbidden, op(Op.SetPonchador(cred.deviceId, "Entrada", true)).status)
        val emp = op(Op.SaveEmployee(EmployeeDraft(null, "Pedro Gómez", "809-555-0101", "", "", "Delivery")))
        assertEquals(HttpStatusCode.OK, emp.status, emp.bodyAsText())
        val pedro = server.tenants.repo(cred.businessId).db.appUserQueries.selectAll().executeAsList().single { it.name == "Pedro Gómez" }.id
        assertEquals(HttpStatusCode.Forbidden, op(Op.GiveAdvance(pedro, 100_000, 2, "", false, loan = true)).status)
        assertEquals(HttpStatusCode.OK, op(Op.OpenCash(10_000, "", "")).status, "la caja es de todos los planes")
        // Encender "cobrar en caja" o las áreas en Configuración no tiene efecto sin el módulo.
        assertEquals(HttpStatusCode.OK, op(Op.SaveSettings(mapOf("ordersOn" to "true", "areasOn" to "true"))).status)
        server.tenants.repo(cred.businessId).currentSettings().let { assertTrue(!it.ordersOn && !it.areasOn) }
        // Nada quedó en la base del negocio.
        assertEquals(0L, server.tenants.repo(cred.businessId).db.bankQueries.accounts().executeAsList().count { it.kind == "BANCO" }.toLong())

        // Negocio: bancos, áreas y ponchador sí; la nómina sigue siendo del Pro.
        server.control.setPlan(cred.businessId, "negocio")
        assertEquals(HttpStatusCode.OK, op(bank).status)
        assertEquals(HttpStatusCode.OK, op(Op.SaveArea(null, "Ferretería", 0, "")).status)
        assertEquals(HttpStatusCode.Forbidden, op(Op.GiveAdvance(pedro, 100_000, 2, "", false, loan = true)).status)
        // Pro: todo.
        server.control.setPlan(cred.businessId, "pro")
        assertEquals(HttpStatusCode.OK, op(Op.GiveAdvance(pedro, 100_000, 2, "", false, loan = true)).status)

        // El catálogo Vitrina es de "Escanear y crear": un plan hecho a mano sin ese módulo no busca.
        server.control.createPlan("solo-ventas", "Solo ventas")
        server.control.setPlan(cred.businessId, "solo-ventas")
        val look = c.postJson("/v1/catalogo/codigos", com.vitrinapos.data.CatalogLookupReq(listOf("7460000000001")), t.token, u.token)
        assertEquals(HttpStatusCode.Forbidden, look.status, look.bodyAsText())
        server.control.setPlan(cred.businessId, "esencial")
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/catalogo/codigos", com.vitrinapos.data.CatalogLookupReq(listOf("7460000000001")), t.token, u.token).status)
    }

    @Test
    fun quienYaLoUsabaLoConservaComoExtra() = testApplication {
        val c = api()
        suspend fun signup(email: String, name: String): Long =
            c.postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Dueño", name, "COLMADO", "1234", "Caja", "Windows")).body<DeviceCredentials>().businessId
        val usa = signup("usa@colmado.com", "Colmado que ya usa")
        val nuevo = signup("nuevo@colmado.com", "Colmado nuevo")
        val pro = signup("pro@colmado.com", "Colmado Pro")
        // Datos de antes de la 1.87 (cuando todo venía en todos los planes): banco, áreas, un pedido, nómina y ponchador.
        server.tenants.use(usa) { r ->
            r.applyLocal(Op.SaveBankAccount(null, "BANCO", "Banreservas", "Ahorro", "1188", 0, true, true), "Prueba", "Prueba")
            r.applyLocal(Op.SaveArea(null, "Ferretería", 0, ""), "Prueba", "Prueba")
            r.applyLocal(Op.SaveSettings(mapOf("ordersOn" to "true", "ponchadores" to """{"tableta-1":"Entrada"}""")), "Prueba", "Prueba")
            r.applyLocal(Op.SaveEmployee(EmployeeDraft(null, "Luis Peña", "809-555-0102", "", "", "Almacén")), "Prueba", "Prueba")
            val luis = r.db.appUserQueries.selectAll().executeAsList().single { it.name == "Luis Peña" }.id
            r.applyLocal(Op.GiveAdvance(luis, 50_000, 1, "", false), "Prueba", "Prueba")
        }
        server.tenants.use(pro) { r -> r.applyLocal(Op.SaveBankAccount(null, "BANCO", "Popular", "Corriente", "0001", 0, true, true), "Prueba", "Prueba") }
        server.control.setPlan(usa, "esencial")
        server.control.setPlan(nuevo, "esencial")

        val given = ModulosNuevos.grandfather(server)
        // Se lee de la base central: los extras quedaron sin costo.
        DriverManager.getConnection(url).use { db ->
            val rows = db.prepareStatement("SELECT modulo, precio_mensual FROM modulo_extra WHERE negocio_id = ? AND hasta IS NULL ORDER BY modulo").apply { setLong(1, usa) }
                .executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1) to rs.getLong(2)) } }
            assertEquals(listOf("areas", "bancos", "cobrarcaja", "ponchador", "rrhh"), rows.map { it.first })
            assertTrue(rows.all { it.second == 0L })
            val log = db.createStatement().executeQuery("SELECT detalle FROM admin_actividad WHERE accion = 'Módulos heredados'").use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
            assertEquals(1, log.size); assertTrue(log.single().contains("negocio $usa"))
        }
        assertEquals(mapOf(usa to listOf("areas", "bancos", "cobrarcaja", "ponchador", "rrhh")), given)
        // El que no usaba nada no recibe nada; el que está en Pro ya lo tiene en su plan.
        assertTrue(server.control.extraModules(nuevo).isEmpty())
        assertTrue(server.control.extraModules(pro).isEmpty())
        val ent = server.entitlements(usa).modules
        assertTrue(ent.containsAll(listOf("bancos", "areas", "cobrarcaja", "ponchador", "rrhh")) && "bascula" !in ent)
        // Una sola vez: si después le quitan un extra en el panel, no vuelve solo.
        server.control.removeExtraModule(usa, "rrhh")
        assertEquals(emptyMap(), ModulosNuevos.grandfather(server))
        assertTrue("rrhh" !in server.entitlements(usa).modules)
    }

    /**
     * 1.115: los planes de masajes y lavadero quedan sin lo que su tipo no ve (etiquetas, áreas, cobrar en caja, báscula…);
     * el spa que ya tenía áreas las conserva como extra sin costo; uno que no las usaba no recibe nada; una sola vez.
     */
    @Test
    fun losPlanesDeMasajesYLavaderoQuedanSoloConLoSuyo() = testApplication {
        val c = api()
        suspend fun signup(email: String, name: String, type: String): Long =
            c.postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja", "Windows")).body<DeviceCredentials>().businessId
        val usa = signup("usa@spa.com", "Spa que ya usa áreas", "SPA")
        val nuevo = signup("nuevo@spa.com", "Spa nuevo", "SPA")
        val lava = signup("lava@lavadero.com", "Lavadero", "CARWASH")
        server.tenants.use(usa) { r -> r.applyLocal(Op.SaveArea(null, "Cabinas", 0, ""), "Prueba", "Prueba") }
        server.control.setPlan(usa, "spa"); server.control.setPlan(nuevo, "spa"); server.control.setPlan(lava, "lavadero-pro")
        val before = server.control.plans().associate { it.id to it.modules }
        val general = before.filterKeys { it in setOf("esencial", "negocio", "pro", "farmacia") }
        val gone = PlanesPorTipo.run(server)
        println("Planes limpiados: $gone")
        assertTrue(gone.keys.all { it.startsWith("masajes") || it.startsWith("lavadero") || it == "spa" }, "solo masajes y lavadero: $gone")
        assertTrue("areas" in gone.getValue("spa") && "bascula" in gone.getValue("spa"))
        val after = server.control.plans().associate { it.id to it.modules }
        // Lo de su tipo sigue: el masaje, las reservas, ventas.
        assertTrue(after.getValue("spa").containsAll(listOf("ventas", "spa")))
        gone.forEach { (p, mods) -> assertTrue(mods.none { it in after.getValue(p) }, "$p sin $mods") }
        // Los demás planes no se tocan.
        assertEquals(general, after.filterKeys { it in general.keys })
        // El que ya tenía áreas las conserva sin costo; el nuevo, nada.
        assertEquals(listOf("areas"), server.control.extraModules(usa))
        assertTrue("areas" in server.entitlements(usa).modules)
        assertTrue(server.control.extraModules(nuevo).isEmpty())
        assertTrue("areas" !in server.entitlements(nuevo).modules && "bascula" !in server.entitlements(lava).modules)
        // Una sola vez: si el panel le vuelve a sumar algo a un plan, se queda.
        server.control.setPlanModule("spa", "bascula", true)
        assertEquals(emptyMap(), PlanesPorTipo.run(server))
        assertTrue("bascula" in server.control.plans().single { it.id == "spa" }.modules)
    }
}
