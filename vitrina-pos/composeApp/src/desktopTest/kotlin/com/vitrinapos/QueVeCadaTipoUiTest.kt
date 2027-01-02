package com.vitrinapos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.TypeFit
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * La regla única de qué ve cada tipo de negocio, en las pantallas: un centro de masajes y un lavadero recorren las pantallas
 * principales (Inicio, Más, Configuración y cada parte, Usuarios y permisos, WhatsApp automático, ficha de producto y de
 * cliente, Módulos, Reportes, Pantalla para clientes, tarjetas de regalo, Recursos Humanos, la muestra del ticket) y ninguna
 * dice nada de otro negocio ("IMEI", "Taller", "cuota", "fiado", "Samsung", "lavador"…). Una tienda de celulares, de control.
 *
 * El negocio de prueba tiene encendidos, como un spa que antes fue tienda de celulares, el taller, el IMEI, las variantes, las
 * cotizaciones y los fiados (sin datos de eso) y todavía no se le hizo el ajuste de una vez: la regla sola los tiene que
 * esconder. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class QueVeCadaTipoUiTest {
    private val graphs = mutableListOf<AppGraph>()

    @AfterTest
    fun tearDown() { graphs.forEach { runCatching { it.repo.close() } } }

    private class Seeded(val g: AppGraph, val seller: Long, val client: Long, val service: Long)

    private fun graph(name: String, type: BusinessType, leftovers: Boolean = true): Seeded {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val platform = DesktopPlatform()
        var seller = 0L; var client = 0L; var service = 0L
        Repository(platform).apply {
            runBlocking {
                val typed = type.apply(settings.value.copy(businessName = "Mi Negocio", onboarded = true, currencySymbol = "RD$", requireCash = false))
                saveSettings(if (leftovers) typed.copy(modTaller = true, modImei = true, modVariants = true, modQuotes = true) else typed)
                if (leftovers) saveFiadoConf(Fiados.Config(), on = true)
                // Sin el ajuste de una vez: la regla sola esconde lo que quedó encendido.
                metaPut(TypeFit.DONE, "1")
                metaPut("deviceName", "Caja 1")
                saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
                seller = saveUser(null, "Rosa", "1357", Roles.SELLER, true)
                client = saveClient(null, "Laura Méndez", "809-555-0142", "", "", "", "")
                service = saveProduct(ProductDraft(null, "Servicio de la casa", "", null, null, 0, 150_000, 0.0, 0.0, "und", true, false, null, "", isService = true))
            }
            close()
        }
        return Seeded(AppGraph(platform).also { graphs += it }, seller, client, service)
    }

    private fun appOf(g: AppGraph) = AppState(g, MainScope()).also {
        it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN }
    }

    /** Todo el texto del árbol (textos, lo escrito en los campos, ejemplos de los campos y descripciones). */
    private fun ComposeUiTest.allText(): String =
        onAllNodes(SemanticsMatcher("todo") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text) +
                n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }.joinToString("\n")

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private val common = listOf("imei", "taller", "técnico", "cuota", "fiado", "samsung", "liberaciones", "lavador", "báscula", "receta", "bizcocho", "mensajero")

    private fun screens(s: Seeded, home: Screen) = listOf(
        home, Screen.More, Screen.Settings,
        Screen.SettingsSection("negocio"), Screen.SettingsSection("impuestos"), Screen.SettingsSection("impresora"), Screen.SettingsSection("ventas"),
        Screen.SettingsSection("seguridad"), Screen.SettingsSection("modulos"), Screen.SettingsSection("catalogo"), Screen.SettingsSection("datos"),
        Screen.Users, Screen.UserDetail(s.seller), Screen.WhatsAppSettings, Screen.ProductForm(), Screen.ProductForm(s.service),
        Screen.ClientForm(s.client), Screen.ClientDetail(s.client), Screen.Reports, Screen.PharmaTv, Screen.GiftCards, Screen.GiftBatchForm(),
        Screen.Employees, Screen.Inventory,
    )

    /** Recorre las pantallas (las que el negocio puede abrir) y junta lo que dice cada una. */
    private fun visit(s: Seeded, home: Screen, forbidden: List<String>, seen: StringBuilder = StringBuilder()): List<String> {
        val problems = mutableListOf<String>()
        for (wide in listOf(true, false)) runDesktopComposeUiTest(width = if (wide) 1280 else 412, height = 2600) {
            val a = appOf(s.g)
            val current = androidx.compose.runtime.mutableStateOf<Screen>(home)
            // Con el reloj parado (las animaciones sin fin no dejan que la prueba quede "quieta"): se avanza a mano.
            mainClock.autoAdvance = false
            setContent {
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides a) {
                        Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(current.value, wide = wide) }
                    }
                }
            }
            for (screen in screens(s, home)) {
                if (!a.allows(screen)) continue
                current.value = screen
                settle()
                esperar("se dibuja $screen", 5_000) { allText().isNotBlank() }
                Thread.sleep(200); settle()
                val text = allText().lowercase()
                seen.append(text).append('\n')
                forbidden.filter { it in text }.forEach { w ->
                    val line = text.lines().first { w in it }
                    problems += "$screen (${if (wide) "computadora" else "celular"}): \"$w\" en \"$line\""
                }
            }
        }
        return problems
    }

    /** El menú del programa (con "Otras funciones" y sus candados) y el menú del módulo, con la app completa. */
    private fun menus(s: Seeded, forbidden: List<String>): List<String> {
        val problems = mutableListOf<String>()
        runDesktopComposeUiTest(width = 1280, height = 1600) {
            var app: AppState? = null
            mainClock.autoAdvance = false
            setContent { App(s.g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; app = a } }
            esperar("abre la app") { app != null }
            settle(); Thread.sleep(300); settle()
            app!!.mainMenuOpen = true
            settle(); Thread.sleep(300); settle()
            val text = allText().lowercase()
            forbidden.filter { it in text }.forEach { w -> problems += "Menús: \"$w\" en \"${text.lines().first { w in it }}\"" }
        }
        return problems
    }

    @Test
    fun unCentroDeMasajesNoVeNadaDeOtroNegocio() {
        val s = graph("tipo-ui-spa", BusinessType.SPA)
        val problems = visit(s, Screen.SpaHome, common) + menus(s, common)
        assertTrue(problems.isEmpty(), "Lo que un spa no debería ver:\n" + problems.joinToString("\n"))
        val a = appOf(s.g)
        assertFalse(a.allows(Screen.Taller)); assertFalse(a.allows(Screen.Fiados)); assertFalse(a.allows(Screen.Quotes))
        assertFalse(a.allows(Screen.OrderSettings), "Cobrar en caja no es de un spa"); assertFalse(a.allows(Screen.AreaSettings))
        assertTrue(a.allows(Screen.WhatsAppSettings), "las citas sí")
        assertTrue(com.vitrinapos.data.Roles.TECH !in a.rolesFor() && com.vitrinapos.data.Roles.COURIER !in a.rolesFor())
    }

    @Test
    fun unLavaderoNoVeNadaDeOtroNegocio() {
        val s = graph("tipo-ui-lavadero", BusinessType.CARWASH)
        // Al lavadero le tocan sus lavadores; no los terapeutas ni los masajes.
        val words = common.filter { it != "lavador" } + listOf("terapeuta", "masaje")
        val problems = visit(s, Screen.WashHome, words) + menus(s, words)
        assertTrue(problems.isEmpty(), "Lo que un lavadero no debería ver:\n" + problems.joinToString("\n"))
        assertFalse(appOf(s.g).allows(Screen.WhatsAppSettings), "ninguna plantilla de WhatsApp le aplica todavía")
    }

    @Test
    fun unaTiendaDeCelularesSigueViendoLoSuyo() {
        val s = graph("tipo-ui-celulares", BusinessType.PHONES, leftovers = false)
        val seen = StringBuilder()
        val problems = visit(s, Screen.Home, listOf("terapeuta", "lavado", "masaje"), seen)
        assertTrue(problems.isEmpty(), "Lo que una tienda de celulares no debería ver:\n" + problems.joinToString("\n"))
        // De control (la prueba sí lee las pantallas): lo suyo sí sale.
        for (w in listOf("imei", "taller", "técnico", "samsung", "cotizaciones")) assertTrue(w in seen, "una tienda de celulares ve \"$w\"")
        val a = appOf(s.g)
        assertTrue(a.allows(Screen.Taller)); assertTrue(a.allows(Screen.Quotes)); assertTrue(Roles.TECH in a.rolesFor())
    }

    /** Capturas (con -Dscreenshots=DIR): WhatsApp automático, Usuarios y la ficha de un usuario de un spa. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let { File(it) }?.also { it.mkdirs() } ?: return
        val s = graph("tipo-ui-shot", BusinessType.SPA)
        val a = appOf(s.g)
        Thread.sleep(400)
        for ((name, screen) in listOf("whatsapp" to Screen.WhatsAppSettings, "usuarios" to Screen.Users, "usuario" to Screen.UserDetail(s.seller)))
            for ((device, w, h) in listOf(Triple("pc", 1280, 900), Triple("cel", 412, 1400))) {
                ImageComposeScene(w * 2, h * 2, Density(2f)) {
                    VitrinaTheme(dark = false) {
                        CompositionLocalProvider(LocalAppState provides a) {
                            Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(screen, wide = w >= 900) }
                        }
                    }
                }.use { sc ->
                    var t = 0L
                    repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                    File(dir, "spa-$name-$device.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
    }
}
