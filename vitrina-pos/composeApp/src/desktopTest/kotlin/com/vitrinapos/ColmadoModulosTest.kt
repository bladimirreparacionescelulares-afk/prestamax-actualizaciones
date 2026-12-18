package com.vitrinapos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.PlanModules
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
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
import kotlin.test.assertTrue

/**
 * 1.90 · lo que vio el dueño de un colmado (1.89.0): en Configuración → Módulos salían el taller, el lavadero, la farmacia,
 * los seguros, el IMEI, las variantes y las cotizaciones; en Inventario no estaba la báscula; y "Ventas y cotizaciones"
 * mostraba las cotizaciones aunque no las usa. Una tienda de celulares sigue viendo lo suyo. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class ColmadoModulosTest {
    private val json = Json { encodeDefaults = true }
    private val day = 86_400_000L
    private val negocio = listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear", "variantes", "actividad", "multiequipo", "facturacion",
        "bancos", "areas", "cobrarcaja", "bascula", "ponchador")
    private val servers = mutableListOf<HttpServer>()
    private val graphs = mutableListOf<AppGraph>()

    @AfterTest
    fun tearDown() {
        graphs.forEach { runCatching { it.cloud?.stop(); it.repo.close() } }
        servers.forEach { it.stop(0) }
    }

    /**
     * Un negocio de [type] con su administrador. [modules]: en la nube con ese plan (null = sin nube); [extras]: lo que el
     * panel le sumó al plan como módulo extra.
     */
    private fun graph(name: String, type: BusinessType, modules: List<String>? = null, extras: List<String> = emptyList(), seed: suspend (Repository) -> Unit = {}): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val platform = DesktopPlatform()
        Repository(platform).apply {
            runBlocking {
                saveSettings(type.apply(settings.value.copy(businessName = if (type == BusinessType.COLMADO) "Colmado La Esquina" else "Celulares El Punto",
                    onboarded = true, currencySymbol = "RD$", requireCash = false)))
                metaPut("deviceName", "Caja 1")
                saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
                seed(this@apply)
            }
            if (modules != null) {
                val now = System.currentTimeMillis()
                val ent = Entitlements("negocio", "Negocio", "ACTIVE", now + 30 * day, (modules + extras).distinct().sorted(), 3, 6, 1, extras = extras)
                val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                    fun reply(path: String, body: () -> String) = createContext(path) { ex ->
                        val b = body().toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
                    }
                    reply("/v1/sesion/ficha") { json.encodeToString(TokenResponse.serializer(), TokenResponse("t", now + day, "e1", ent, "PC")) }
                    reply("/v1/cambios") { Thread.sleep(500); json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1")) }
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

    private fun ComposeUiTest.settle() { mainClock.autoAdvance = false; repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.open(g: AppGraph, vararg screens: Screen): () -> AppState {
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.More); screens.forEach { a.open(it) }; app = a
            }
        }
        settle()
        return { app!! }
    }

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private val otherModules = listOf("Taller de reparación", "Lavadero de vehículos", "Centro de masajes", "Medicamentos y vencimientos", "Seguros (ARS)",
        "IMEI y número de serie", "Variantes", "Cotizaciones")

    @Test
    fun colmadoVeLaBasculaEnInventarioEnCelularYComputadora() {
        for ((w, h) in listOf(412 to 1400, 1280 to 900)) runDesktopComposeUiTest(width = w, height = h) {
            val app = open(graph("colmado-inv-$w", BusinessType.COLMADO), Screen.Inventory)
            onNodeWithText("Báscula").assertExists()
            onNodeWithText("Productos por peso y enviar a la báscula").assertExists()
            onNodeWithText("Báscula").performClick()
            settle()
            assertEquals(Screen.ScaleLabels, app().current, "abre lo mismo que Configuración → Etiquetas de báscula")
        }
    }

    @Test
    fun celularesNoVeLaBasculaSalvoQueElPanelLaActive() {
        runDesktopComposeUiTest(width = 412, height = 1400) {
            open(graph("celulares-inv", BusinessType.PHONES), Screen.Inventory)
            assertTrue(has("Conteo físico"))
            assertFalse(has("Báscula"), "una tienda de celulares no pesa")
        }
        // Su plan (Negocio) trae la báscula para cualquier negocio, pero eso solo no la muestra; activada desde el panel, sí.
        runDesktopComposeUiTest(width = 412, height = 1400) {
            val app = open(graph("celulares-plan", BusinessType.PHONES, negocio), Screen.Inventory)
            assertFalse(app().scaleShown())
            assertFalse(has("Báscula"))
        }
        runDesktopComposeUiTest(width = 412, height = 1400) {
            val app = open(graph("celulares-extra", BusinessType.PHONES, listOf("ventas", "inventario"), extras = listOf(PlanModules.SCALE)), Screen.Inventory)
            assertTrue(app().scaleShown())
            assertTrue(app().planHas(PlanModules.SCALE), "el extra del panel gana aunque el plan no la traiga")
            assertEquals(null, app().planLock(Screen.ScaleSend))
            onNodeWithText("Báscula").assertExists()
        }
    }

    @Test
    fun modulosDeUnColmadoYDeUnaTiendaDeCelulares() {
        runDesktopComposeUiTest(width = 412, height = 1600) {
            open(graph("colmado-mod", BusinessType.COLMADO, negocio), Screen.SettingsSection("modulos"))
            assertTrue(has("Etiquetas"))
            for (t in otherModules) assertFalse(has(t), "un colmado no ve $t")
            assertTrue(has("Solo salen los módulos de tu tipo de negocio. ¿Necesitas otro? Pide que te lo activen o cambia el tipo a Otro."))
        }
        // El panel le activó el taller como extra: sale (y lo demás sigue escondido).
        runDesktopComposeUiTest(width = 412, height = 1600) {
            open(graph("colmado-extra", BusinessType.COLMADO, negocio, extras = listOf(PlanModules.WORKSHOP)), Screen.SettingsSection("modulos"))
            assertTrue(has("Taller de reparación"))
            assertFalse(has("Medicamentos y vencimientos")); assertFalse(has("IMEI y número de serie"))
        }
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            open(graph("celulares-mod", BusinessType.PHONES), Screen.SettingsSection("modulos"))
            for (t in listOf("Taller de reparación", "IMEI y número de serie", "Variantes", "Cotizaciones", "Etiquetas")) assertTrue(has(t), "celulares ve $t")
            assertFalse(has("Medicamentos y vencimientos")); assertFalse(has("Seguros (ARS)")); assertFalse(has("Lavadero de vehículos"))
        }
    }

    @Test
    fun ventasSinCotizacionesEnUnColmado() {
        runDesktopComposeUiTest(width = 412, height = 1200) {
            open(graph("colmado-ventas", BusinessType.COLMADO), Screen.SettingsSection("ventas"))
            assertTrue(has("Ventas")); assertTrue(has("Reglas de venta y descuentos"))
            assertFalse(has("Ventas y cotizaciones")); assertFalse(has("Días de validez")); assertFalse(has("Condiciones"))
            assertTrue(has("Exigir caja abierta para cobrar"))
        }
        runDesktopComposeUiTest(width = 412, height = 1200) {
            open(graph("celulares-ventas", BusinessType.PHONES), Screen.SettingsSection("ventas"))
            assertTrue(has("Ventas y cotizaciones")); assertTrue(has("Días de validez")); assertTrue(has("Condiciones"))
        }
    }

    /** Capturas (con -Dscreenshots=DIR): Inventario, Módulos y Ventas de un colmado, y Módulos de una tienda de celulares, en celular y computadora. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let { File(it) }?.also { it.mkdirs() } ?: return
        val colmadoSeed: suspend (Repository) -> Unit = { r ->
            r.saveProduct(ProductDraft(null, "Queso de hoja", "", null, null, 20_000, 32_000, 10.0, 0.0, "lb", true, true, null, ""))
            r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460170303012", null, null, 20_000, 24_500, 50.0, 5.0, "und", true, true, null, ""))
        }
        val shots = listOf(
            Triple("colmado", BusinessType.COLMADO, listOf("inventario" to Screen.Inventory, "modulos" to Screen.SettingsSection("modulos"), "ventas" to Screen.SettingsSection("ventas"))),
            Triple("celulares", BusinessType.PHONES, listOf("modulos" to Screen.SettingsSection("modulos"))),
        )
        for ((tag, type, screens) in shots) {
            val g = graph("shot-$tag", type, negocio, seed = if (type == BusinessType.COLMADO) colmadoSeed else { _ -> })
            val a = AppState(g, MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } }
            Thread.sleep(400)
            for ((name, screen) in screens) for ((device, w, h) in listOf(Triple("pc", 1280, 860), Triple("cel", 412, 1000))) {
                ImageComposeScene(w * 2, h * 2, Density(2f)) {
                    VitrinaTheme(dark = false) {
                        CompositionLocalProvider(LocalAppState provides a) {
                            Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(screen, wide = w >= 900) }
                        }
                    }
                }.use { sc ->
                    var t = 0L
                    repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                    File(dir, "$tag-$name-$device.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
    }
}
