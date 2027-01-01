package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Volver sin perderse (guía 1.9): "atrás" sube un paso dentro de una sección (Configuración → Impresora → Configuración →
 * donde se estaba), las pestañas principales son pares (atrás no lleva de Vender a Inicio: pide salir con un aviso y
 * hay que tocarlo dos veces) y, al volver de una pantalla, la lista queda donde estaba (posición, búsqueda y categoría).
 * Captura del aviso (celular) con -Dscreenshots=CARPETA.
 */
@OptIn(ExperimentalTestApi::class)
class NavegacionAtrasTest {
    companion object {
        /** Un colmado con 60 productos repartidos en 15 categorías (para que las listas tengan que deslizarse). */
        fun sample(tag: String): AppGraph {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val cats = (1..15).map { i -> r.saveCategory(null, "Categoría %02d".format(i), 0xFF0E7C66) }
                for (i in 1..60) {
                    r.saveProduct(ProductDraft(null, "Producto %02d".format(i), "P%03d".format(i), cats[(i - 1) % cats.size], null,
                        5_000, 7_500 + i * 100L, 50.0, 5.0, "und", true, true, null, ""))
                }
            }
            return g
        }
    }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(100); waitForIdle() } }
    /**
     * A la vista: al cambiar de pantalla, la de antes se desvanece un momento (en una máquina lenta, más), y la fila de
     * categorías puede tener armada otra copia fuera de la vista; basta con que una de ellas se vea.
     */
    private fun ComposeUiTest.shownOnce(text: String) {
        esperar("$text a la vista", ms = 45_000) {
            mainClock.advanceTimeBy(100)
            val n = onAllNodesWithText(text, useUnmergedTree = true)
            (0 until n.fetchSemanticsNodes().size).any { i -> runCatching { n[i].assertIsDisplayed() }.isSuccess }
        }
    }

    /** Lo que se pone al día en otro hilo (la lista de productos, la búsqueda): se espera de verdad hasta que se cumpla. */
    private fun ComposeUiTest.waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) { if (cond()) return; mainClock.advanceTimeBy(50); Thread.sleep(20) }
        assertTrue(cond(), what)
    }

    private fun ComposeUiTest.shows(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit): AppState {
        // Los productos, las categorías y la configuración de la app (los flujos) se ponen al día en otro hilo: con la suite
        // completa a veces la lista todavía no tenía los 60 productos al deslizar.
        val r = g.repo
        waitFor("la app se puso al día con la base") {
            r.products.value.size == r.db.productQueries.selectActive().executeAsList().size &&
                r.categories.value.size == r.db.categoryQueries.selectAll().executeAsList().size &&
                r.settings.value.toMap() == r.currentSettings().toMap()
        }
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                setup(a); app = a
            }
        }
        settle()
        return app!!
    }

    private fun AppState.product(name: String) = repo.products.value.first { it.name == name }
    /** No se ve: o la fila ya no la tiene armada (salió de la vista) o está fuera de la pantalla. */
    private fun ComposeUiTest.notShown(text: String) {
        val n = onAllNodesWithText(text, useUnmergedTree = true)
        if (n.fetchSemanticsNodes().isNotEmpty()) n.onFirst().assertIsNotDisplayed()
    }

    private fun ComposeUiTest.top(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun enUnaPestanaPrincipalAtrasPideSalirConAviso() = runDesktopComposeUiTest(width = 412, height = 860) {
        // Desde Inicio se tocó Vender (las pestañas son pares): atrás no vuelve a Inicio.
        val app = start(sample("nav-salir")) { it.selectTab(Screen.Home); it.selectTab(Screen.Pos) }
        app.backKey(); settle()
        assertEquals(Screen.Pos, app.current, "atrás en Vender no lleva a Inicio")
        assertTrue(app.exitArmed, "el primer toque pide salir")
        assertEquals(EXIT_HINT, app.lastToast)
        // Si en vez de salir abre algo, atrás vuelve un paso (no sale).
        app.open(Screen.SalesHistory); settle()
        assertFalse(app.exitArmed)
        app.backKey(); settle()
        assertEquals(Screen.Pos, app.current)
        assertFalse(app.exitArmed, "cerrar una pantalla no cuenta como pedir salir")
        // Pasados los 2 segundos sin el segundo toque, se olvida (un toque suelto nunca sale).
        app.backKey(); settle()
        assertTrue(app.exitArmed)
        repeat(25) { mainClock.advanceTimeBy(100) }; settle()
        assertFalse(app.exitArmed, "a los 2 segundos vuelve a pedir dos toques")
        // Con el menú del módulo abierto, atrás lo cierra primero.
        app.moduleMenuOpen = true
        app.backKey(); settle()
        assertFalse(app.moduleMenuOpen)
        assertFalse(app.exitArmed)
        // Inicio también es una pestaña principal.
        app.selectTab(Screen.Home); settle()
        app.backKey(); settle()
        assertEquals(Screen.Home, app.current)
        assertTrue(app.exitArmed)
    }

    /**
     * En el celular, una pantalla que no es principal (Ventas, Clientes, Reportes) tiene la barra de abajo y su flecha arriba;
     * atrás vuelve a la principal de donde se entró, y ahí otro atrás pide salir.
     */
    @Test
    fun lasPantallasDelMenuVuelvenALaPrincipal() = runDesktopComposeUiTest(width = 412, height = 860) {
        val app = start(sample("nav-menu")) { it.selectTab(Screen.Home); it.selectTab(Screen.Clients) }
        onNodeWithContentDescription("Volver").assertExists()
        assertTrue(onAllNodesWithText("Inicio", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "la barra de abajo sigue")
        app.backKey(); settle()
        assertEquals(Screen.Home, app.current, "Inicio → Clientes → atrás vuelve a Inicio")
        assertFalse(app.exitArmed)
        onNodeWithContentDescription("Volver").assertDoesNotExist()
        app.backKey(); settle()
        assertTrue(app.exitArmed, "en Inicio, atrás pide salir")
        // Vender → Ventas → Reportes (desde la barra) → atrás vuelve a Vender; la flecha hace lo mismo.
        app.selectTab(Screen.Pos); app.selectTab(Screen.SalesHistory); app.selectTab(Screen.Reports); settle()
        onNodeWithContentDescription("Volver").performClick(); settle()
        assertEquals(Screen.Pos, app.current)
        app.selectTab(Screen.SalesHistory); settle()
        app.backKey(); settle()
        assertEquals(Screen.Pos, app.current)
        assertFalse(app.exitArmed)
        app.backKey(); settle()
        assertTrue(app.exitArmed, "ya en Vender, atrás pide salir")
    }

    @Test
    fun configuracionVuelveDondeSeEstaba() = runDesktopComposeUiTest(width = 412, height = 860) {
        // En el celular: Inicio → Configuración (botón de Inicio) → Impresora y ticket → atrás → Configuración → atrás → Inicio.
        val app = start(sample("nav-config")) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.SettingsSection("impresora")) }
        app.backKey(); settle()
        assertEquals(Screen.Settings, app.current)
        app.backKey(); settle()
        assertEquals(Screen.Home, app.current)
        assertFalse(app.exitArmed)
        // Desde el menú (Configuración como pestaña), entrando desde Vender: atrás vuelve a Vender, no a Inicio ni sale.
        app.selectTab(Screen.Pos); app.selectTab(Screen.Settings); app.open(Screen.SettingsSection("impresora")); settle()
        app.backKey(); settle()
        assertEquals(Screen.Settings, app.current)
        onNodeWithContentDescription("Volver").assertExists()
        app.backKey(); settle()
        assertEquals(Screen.Pos, app.current)
        assertNull(app.settingsFrom)
        assertFalse(app.exitArmed)
        app.backKey(); settle()
        assertTrue(app.exitArmed, "ya en Vender, atrás pide salir")
    }

    @Test
    fun laListaQuedaDondeEstaba() = runDesktopComposeUiTest(width = 412, height = 860) {
        val app = start(sample("nav-lista")) { it.selectTab(Screen.Catalog) }
        onNodeWithTag("catalogo-lista").performScrollToIndex(40); settle()
        onNodeWithText("Producto 41", useUnmergedTree = true).assertIsDisplayed()
        val before = top("Producto 41")
        // Entra a un producto de abajo y vuelve.
        onNodeWithText("Producto 41", useUnmergedTree = true).performClick(); settle()
        assertTrue(app.current is Screen.ProductForm)
        app.backKey(); settle()
        assertEquals(Screen.Catalog, app.current)
        onNodeWithText("Producto 41", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(abs(top("Producto 41") - before) < 2f, "la lista no vuelve al principio")
        onNodeWithText("Producto 01", useUnmergedTree = true).assertDoesNotExist()
        // La búsqueda también se queda.
        onNode(hasSetTextAction()).performTextInput("Producto 5"); settle()
        waitFor("la búsqueda muestra Producto 59") { shows("Producto 59") }
        app.open(Screen.ProductForm(app.product("Producto 59").id)); settle()
        app.back(); settle()
        // La ficha que se cerró se desvanece un momento (en una máquina lenta, mucho más): no se cuentan los campos, se busca
        // el buscador del catálogo con lo que tenía escrito.
        assertEquals(Screen.Catalog, app.current)
        esperar("el buscador sigue con Producto 5", ms = 45_000) {
            mainClock.advanceTimeBy(100); onAllNodes(hasSetTextAction() and hasText("Producto 5")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(onAllNodesWithText("Producto 59", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "la lista sigue filtrada")
        onNodeWithText("Producto 41", useUnmergedTree = true).assertDoesNotExist()
        // Una pantalla que se cerró empieza nueva al abrirla otra vez; la pestaña sí recuerda mientras la app esté abierta.
        app.selectTab(Screen.Pos); settle()
        app.selectTab(Screen.Catalog); settle()
        esperar("la pestaña recuerda la búsqueda") { onAllNodes(hasSetTextAction() and hasText("Producto 5")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun lasCategoriasNoVuelvenAlPrincipio() = runDesktopComposeUiTest(width = 412, height = 860) {
        // Catálogo: tocar una categoría de las de la derecha no regresa la fila al principio, y al volver sigue igual.
        val app = start(sample("nav-chips")) { it.selectTab(Screen.Catalog) }
        onNodeWithTag("catalogo-categorias").performScrollToIndex(17); settle()
        onNodeWithText("Categoría 14", useUnmergedTree = true).performClick(); settle()
        shownOnce("Categoría 14")
        notShown("Todos")
        onNodeWithText("Producto 14", useUnmergedTree = true).performClick(); settle()
        app.backKey(); settle()
        shownOnce("Categoría 14")
        notShown("Todos")
        onNodeWithText("Producto 29", useUnmergedTree = true).assertExists()
        onNodeWithText("Producto 13", useUnmergedTree = true).assertDoesNotExist()
        // Vender: lo mismo con su fila de categorías.
        app.selectTab(Screen.Pos); settle()
        onNodeWithTag("vender-categorias").performScrollToIndex(15); settle()
        onNodeWithText("Categoría 15", useUnmergedTree = true).performClick(); settle()
        shownOnce("Categoría 15")
        notShown("Todos")
        app.open(Screen.ProductForm(app.product("Producto 15").id)); settle()
        app.backKey(); settle()
        shownOnce("Categoría 15")
        onNodeWithText("Producto 30", useUnmergedTree = true).assertExists()
        onNodeWithText("Producto 01", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun configuracionQuedaDondeEstaba() = runDesktopComposeUiTest(width = 412, height = 860) {
        val app = start(sample("nav-config-lista")) { it.selectTab(Screen.Home); it.open(Screen.Settings); it.open(Screen.SettingsSection("impresora")) }
        app.backKey(); settle()
        // Baja la lista hasta que se vea "Usuarios y PIN" (de los últimos).
        onNodeWithText("Usuarios y PIN", useUnmergedTree = true).assertIsNotDisplayed()
        onNodeWithTag("configuracion-lista").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 900f) }; settle()
        onNodeWithText("Usuarios y PIN", useUnmergedTree = true).assertIsDisplayed()
        val before = top("Usuarios y PIN")
        onNodeWithText("Usuarios y PIN", useUnmergedTree = true).performClick(); settle()
        assertTrue(app.stack.size == 2, "abrió la parte de Configuración")
        app.backKey(); settle()
        assertEquals(Screen.Settings, app.current)
        onNodeWithText("Usuarios y PIN", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(abs(top("Usuarios y PIN") - before) < 2f, "Configuración no vuelve al principio")
    }

    // ---------------- Captura ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturaDelAviso() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = sample("nav-shot")
        ImageComposeScene(412 * 2, 860 * 2, Density(2f)) {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.Pos); a.backKey()
            }
        }.use { sc ->
            var t = 0L
            repeat(20) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "salir-dos-toques-celular.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
