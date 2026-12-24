package com.vitrinapos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PlanModules
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PublicPlan
import com.vitrinapos.net.PublicPlans
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.hrLeave
import com.vitrinapos.ui.screens.hrPay
import com.vitrinapos.ui.screens.hrStaff
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 1.87 · módulos que separan los planes en la app: sin cuenta en la nube todo queda abierto; en la nube, lo que el plan
 * no trae sale con candado ("Disponible en el plan …") y sin perder lo que ya hay anotado.
 */
class ModulosPlanTest {
    private val json = Json { encodeDefaults = true }
    private val day = 86_400_000L
    private val esencial = listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear")
    private val negocio = esencial + listOf("variantes", "actividad", "multiequipo", "facturacion", "bancos", "areas", "cobrarcaja", "bascula", "ponchador")
    private val pro = negocio + listOf("taller", "imei", "rrhh")
    private val offered = listOf(
        PublicPlan("esencial", "Esencial", monthly = 99000, modules = esencial),
        PublicPlan("negocio", "Negocio", monthly = 189000, modules = negocio, recommended = true),
        PublicPlan("pro", "Pro", monthly = 349000, modules = pro),
        PublicPlan("farmacia", "Farmacia", monthly = 199000, modules = negocio, kind = "PHARMACY"),
    )
    private val servers = mutableListOf<HttpServer>()
    private val graphs = mutableListOf<AppGraph>()

    @AfterTest
    fun tearDown() {
        graphs.forEach { runCatching { it.cloud?.stop(); it.repo.close() } }
        servers.forEach { it.stop(0) }
    }

    /** Un equipo del negocio "Colmado La Esquina": local (sin plan) o conectado a una nube de prueba con [modules]. */
    private fun graph(name: String, plan: String?, modules: List<String> = emptyList(), seed: (Repository) -> Unit = {}): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val platform = DesktopPlatform()
        Repository(platform).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$").copy(areasOn = true, ordersOn = true).copy(liveScaleOn = true))
                saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            }
            seed(this)
            if (plan != null) {
                val now = System.currentTimeMillis()
                val ent = Entitlements(plan, plan.replaceFirstChar { it.uppercase() }, "ACTIVE", now + 30 * day, modules, 3, 6, 1)
                val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                    fun reply(path: String, body: () -> String) = createContext(path) { ex ->
                        val b = body().toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
                    }
                    reply("/v1/sesion/ficha") { json.encodeToString(TokenResponse.serializer(), TokenResponse("t", now + day, "e1", ent, "PC")) }
                    reply("/v1/cambios") { Thread.sleep(500); json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1")) }
                    reply("/v1/planes") { json.encodeToString(PublicPlans.serializer(), PublicPlans(14, offered)) }
                    start()
                }
                servers += http
                metaPut("role", NetRole.CLOUD); metaPut("cloud.url", "http://127.0.0.1:${http.address.port}"); metaPut("cloud.device", "eq_1")
                metaPut("cloud.secret", Crypto.hex(platform.protect("s".toByteArray()))); metaPut("epoch", "e1")
                metaPut("cloud.plan", json.encodeToString(Entitlements.serializer(), ent))
            }
            close()
        }
        return AppGraph(platform).also { graphs += it }
    }

    private fun app(g: AppGraph): AppState = AppState(g, MainScope()).also { a ->
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    }

    private fun seedAreas(r: Repository) { r.applyLocal(Op.SaveArea(null, "Ferretería", 0, ""), "Prueba", "Prueba") }

    @Test
    fun sinNubeTodoAbierto() {
        val a = app(graph("modulos-local", null, seed = ::seedAreas))
        assertNull(a.graph.cloud)
        for (m in PlanModules.NEW_187) assertTrue(a.planHas(m), m)
        for (s in listOf(Screen.AreaSettings, Screen.ScanCreate, Screen.MoneyFlow, Screen.OrdersToCharge, Screen.ScaleDevice, Screen.PonchadorSettings, Screen.EmployeeAdvances, Screen.MyLeave))
            assertNull(a.planLock(s), "$s")
        assertTrue(a.can(Permission.BANKS) && a.can(Permission.ORDER_CHARGE) && a.can(Permission.HR_PAY))
        assertTrue(a.hrPay() && a.hrLeave() && a.hrStaff())
        assertTrue(a.areasOn() && a.scaleLiveOn())
    }

    @Test
    fun enEsencialSaleConCandadoYNoSePierdeNada() {
        val g = graph("modulos-esencial", "esencial", esencial, seed = ::seedAreas)
        val a = app(g)
        assertEquals(esencial, g.cloud!!.plan.value!!.modules)
        assertTrue(a.planHas(PlanModules.SCAN))
        assertNull(a.planLock(Screen.ScanCreate), "escanear viene desde Esencial")
        assertEquals(PlanModules.AREAS, a.planLock(Screen.AreaSettings))
        assertEquals(PlanModules.BANKS, a.planLock(Screen.MoneyFlow))
        assertEquals(PlanModules.BANKS, a.planLock(Screen.BankRecon(1L)))
        assertEquals(PlanModules.ORDERS, a.planLock(Screen.OrdersToCharge))
        assertEquals(PlanModules.SCALE, a.planLock(Screen.ScaleDevice))
        assertEquals(PlanModules.PONCHADOR, a.planLock(Screen.PonchadorSettings))
        assertEquals(PlanModules.HR, a.planLock(Screen.EmployeeAdvances))
        assertEquals(PlanModules.HR, a.planLock(Screen.Severance(1L)))
        // La caja, la lista de empleados y la asistencia siguen en todos los planes.
        assertNull(a.planLock(Screen.Banks)); assertNull(a.planLock(Screen.Cash)); assertNull(a.planLock(Screen.Employees))
        assertTrue(a.can(Permission.CASH) && a.hrStaff())
        assertFalse(a.can(Permission.BANKS)); assertFalse(a.can(Permission.ORDER_PREPARE)); assertFalse(a.hrPay()); assertFalse(a.hrLeave())
        // Encendidos en Configuración y con datos, pero el plan no los trae: no se usan... y los datos siguen ahí.
        assertFalse(a.areasOn()); assertFalse(a.scaleLiveOn()); assertFalse(a.chargesOrders()); assertFalse(a.preparesOrders())
        assertEquals(1, a.repo.db.areaQueries.selectAll().executeAsList().size)
        assertTrue(a.settingsNow.areasOn && a.settingsNow.liveScaleOn)
        // "Disponible en el plan …": sin preguntar a la nube, el texto de siempre; con los planes que se ofrecen, sus nombres.
        assertEquals("Negocio o Pro", a.plansWith(PlanModules.BANKS))
        assertEquals("Pro", a.plansWith(PlanModules.HR))
        a.offeredPlans = offered.map { if (it.id == "negocio") it.copy(name = "Negocio Plus") else it }
        assertEquals("Negocio Plus o Pro", a.plansWith(PlanModules.AREAS))
        assertEquals("Pro", a.plansWith(PlanModules.HR))
    }

    @Test
    fun enNegocioYProSeAbre() {
        val n = app(graph("modulos-negocio", "negocio", negocio, seed = ::seedAreas))
        for (s in listOf(Screen.AreaSettings, Screen.MoneyFlow, Screen.OrdersToCharge, Screen.ScaleDevice, Screen.PonchadorSettings)) assertNull(n.planLock(s), "$s")
        assertEquals(PlanModules.HR, n.planLock(Screen.EmployeeVacations))
        assertTrue(n.can(Permission.BANKS) && n.can(Permission.ORDER_CHARGE) && n.areasOn() && n.scaleLiveOn())
        assertFalse(n.hrPay())
        val p = app(graph("modulos-pro", "pro", pro))
        for (s in listOf(Screen.EmployeeAdvances, Screen.EmployeeVacations, Screen.MyLeave, Screen.Severance(1L))) assertNull(p.planLock(s), "$s")
        assertTrue(p.hrPay() && p.hrLeave())
    }

    /** Capturas (con -Dscreenshots=DIR): Caja y bancos en un negocio Esencial (bancos con candado) y en uno Pro. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let { File(it) }?.also { it.mkdirs() } ?: return
        val bank: (Repository) -> Unit = { r ->
            r.applyLocal(Op.OpenCash(250_000, r.deviceId, "Bladimir"), "Prueba", r.deviceId)
            r.applyLocal(Op.SaveBankAccount(null, "BANCO", "Banco Popular", "Corriente", "4521", 18_500_000, true, true), "Prueba", "Prueba")
            r.applyLocal(Op.SaveBankAccount(null, "BANCO", "Banreservas", "Ahorro", "1188", 7_250_000, true, false), "Prueba", "Prueba")
        }
        for ((plan, mods) in listOf("esencial" to esencial, "pro" to pro)) {
            val g = graph("modulos-shot-$plan", plan, mods, seed = bank)
            val a = app(g)
            a.offeredPlans = offered
            for ((name, w, h) in listOf(Triple("pc", 1280, 860), Triple("cel", 412, 1000))) {
                ImageComposeScene(w * 2, h * 2, Density(2f)) {
                    VitrinaTheme(dark = false) {
                        CompositionLocalProvider(LocalAppState provides a) {
                            Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(Screen.Banks, wide = w >= 900) }
                        }
                    }
                }.use { sc ->
                    var t = 0L
                    repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                    File(dir, "caja-y-bancos-$plan-$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
    }
}
