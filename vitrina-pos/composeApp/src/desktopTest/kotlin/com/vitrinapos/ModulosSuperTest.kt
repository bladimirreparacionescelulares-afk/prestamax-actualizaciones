package com.vitrinapos

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.saveEnvaseType
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ExtraModulesPreview
import com.vitrinapos.ui.screens.PromoPreview
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Los módulos del supermercado por tipo de negocio (lo que aprobó el dueño): un colmado ve domicilio, envases y los 3
 * tipos sencillos de promoción (los otros en "Más tipos") y no ve recetas; un supermercado lo ve todo; una ferretería no
 * ve envases ni recetas, salvo que ya los use. Capturas de Módulos con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class ModulosSuperTest {
    private val graphs = mutableListOf<AppGraph>()

    @AfterTest
    fun tearDown() {
        graphs.forEach { runCatching { it.repo.close() } }
        PromoPreview.reset(); ExtraModulesPreview.fresh = null
    }

    private val names = mapOf(BusinessType.COLMADO to "Colmado La Esquina", BusinessType.SUPER to "Súper La Esquina", BusinessType.HARDWARE to "Ferretería Los Pinos")

    /** Un negocio nuevo de [type] (como al crearlo: applyNew) con su administrador. */
    private fun graph(name: String, type: BusinessType, seed: suspend (Repository) -> Unit = {}): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val platform = DesktopPlatform()
        Repository(platform).apply {
            runBlocking {
                saveSettings(type.applyNew(settings.value.copy(businessName = names[type] ?: "Mi negocio", onboarded = true, currencySymbol = "RD$", requireCash = false)))
                metaPut("deviceName", "Caja 1")
                saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
                seed(this@apply)
            }
            close()
        }
        return AppGraph(platform).also { graphs += it }
    }

    private fun ComposeUiTest.settle() { mainClock.autoAdvance = false; repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.open(g: AppGraph, tab: Screen, vararg screens: Screen): () -> AppState {
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(tab); screens.forEach { a.open(it) }; app = a
            }
        }
        settle()
        return { app!! }
    }

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.hasTag(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private val rows = listOf("Pedidos a domicilio", "Envases retornables", "Promociones", "Puntos para clientes", "Recetas y producción")

    private fun ComposeUiTest.modulos(g: AppGraph): List<String> {
        open(g, Screen.More, Screen.SettingsSection("modulos"))
        return rows.filter { has(it) }
    }

    @Test
    fun modulosDeColmadoSuperYFerreteria() {
        runDesktopComposeUiTest(width = 412, height = 2000) {
            val g = graph("mod-colmado", BusinessType.COLMADO)
            // Recetas sale apagada (se puede encender); lo demás, encendido.
            assertEquals(rows, modulos(g))
            val s = g.repo.settings.value
            assertTrue(s.modDelivery); assertTrue(s.modEnvases); assertTrue(s.modPromos); assertFalse(s.modRecipes); assertFalse(com.vitrinapos.data.Loyalty.of(s).on)
        }
        // La ficha del producto: el colmado (recetas apagadas) y la ferretería no ven "Receta"; el súper sí.
        for ((type, sees) in listOf(BusinessType.COLMADO to false, BusinessType.HARDWARE to false, BusinessType.SUPER to true)) runDesktopComposeUiTest(width = 1280, height = 2600) {
            open(graph("ficha-${type.name}", type), Screen.Catalog, Screen.ProductForm())
            assertEquals(sees, onAllNodesWithTag("producto-receta", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "$type ve la receta: $sees")
        }
        runDesktopComposeUiTest(width = 412, height = 2000) {
            assertEquals(rows, modulos(graph("mod-super", BusinessType.SUPER)), "el súper lo ve todo")
        }
        runDesktopComposeUiTest(width = 412, height = 2000) {
            val g = graph("mod-ferreteria", BusinessType.HARDWARE)
            assertEquals(listOf("Pedidos a domicilio", "Promociones", "Puntos para clientes"), modulos(g), "la ferretería no ve envases ni recetas")
            val s = g.repo.settings.value
            assertFalse(s.modDelivery); assertTrue(s.modPromos)
        }
    }

    @Test
    fun laFerreteriaQueYaTieneEnvasesLosSigueViendo() {
        runDesktopComposeUiTest(width = 412, height = 2000) {
            val g = graph("mod-ferreteria-envases", BusinessType.HARDWARE) { r -> r.saveEnvaseType(null, "Galón de agua", "💧", 5_000, null) }
            assertTrue("Envases retornables" in modulos(g))
            assertTrue(has("Ya tienes envases: se siguen viendo aunque lo apagues"))
        }
        // En Más: el colmado ve Envases; la ferretería sin envases, no.
        runDesktopComposeUiTest(width = 412, height = 2400) {
            open(graph("mas-colmado", BusinessType.COLMADO), Screen.More)
            assertTrue(has("Envases"))
        }
        runDesktopComposeUiTest(width = 412, height = 2400) {
            open(graph("mas-ferreteria", BusinessType.HARDWARE), Screen.More)
            assertFalse(has("Envases"))
        }
    }

    @Test
    fun tiposDePromocionDelColmadoYDelSuper() {
        runDesktopComposeUiTest(width = 1280, height = 1400) {
            PromoPreview.formOpen = true
            open(graph("promo-colmado", BusinessType.COLMADO), Screen.Catalog, Screen.Promotions)
            for (k in listOf("XY", "COMBO", "CATEGORIA")) assertTrue(hasTag("tipo-$k"), "el colmado ve $k")
            for (k in listOf("SEGUNDA", "CUPON", "HORARIO")) assertFalse(hasTag("tipo-$k"), "$k va en Más tipos")
            onNodeWithTag("promo-mas-tipos").performClick(); settle()
            for (k in listOf("SEGUNDA", "CUPON", "HORARIO")) assertTrue(hasTag("tipo-$k"), "con Más tipos sale $k")
        }
        runDesktopComposeUiTest(width = 1280, height = 1400) {
            PromoPreview.formOpen = true
            open(graph("promo-super", BusinessType.SUPER), Screen.Catalog, Screen.Promotions)
            for (k in listOf("XY", "COMBO", "CATEGORIA", "SEGUNDA", "CUPON", "HORARIO")) assertTrue(hasTag("tipo-$k"), "el súper ve $k")
            assertFalse(hasTag("promo-mas-tipos"))
        }
        // Con promociones apagadas y sin ninguna guardada, el Catálogo no muestra la pestaña.
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            PromoPreview.reset()
            val g = graph("promo-celulares", BusinessType.PHONES)
            open(g, Screen.Catalog)
            assertTrue(hasTag("tab-productos")); assertFalse(hasTag("tab-promociones"))
        }
        runDesktopComposeUiTest(width = 1280, height = 1000) {
            open(graph("promo-ferreteria", BusinessType.HARDWARE), Screen.Catalog)
            assertTrue(hasTag("tab-promociones"))
        }
    }

    @Test
    fun nuevoSaleLaPrimeraVez() {
        runDesktopComposeUiTest(width = 412, height = 2000) {
            val g = graph("mod-nuevo", BusinessType.COLMADO)
            open(g, Screen.More, Screen.SettingsSection("modulos"))
            assertTrue(hasTag("mod-envases-nuevo"))
            settle()
            assertEquals("1", g.repo.db.syncQueries.metaAll().executeAsList().firstOrNull { it.key == "extraModsSeen" }?.content, "la próxima vez ya no sale")
        }
    }

    /** Capturas (con -Dscreenshots=DIR): Configuración → Módulos del colmado, el súper y la ferretería, en celular y computadora. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let { File(it) }?.also { it.mkdirs() } ?: return
        ExtraModulesPreview.fresh = true
        for ((tag, type) in listOf("colmado" to BusinessType.COLMADO, "super" to BusinessType.SUPER, "ferreteria" to BusinessType.HARDWARE)) {
            val g = graph("shot-mod-$tag", type)
            val a = AppState(g, MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } }
            Thread.sleep(400)
            for ((device, w, h) in listOf(Triple("pc", 1280, 1000), Triple("cel", 412, 1500))) {
                ImageComposeScene(w * 2, h * 2, Density(2f)) {
                    VitrinaTheme(dark = false) {
                        CompositionLocalProvider(LocalAppState provides a) {
                            Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(Screen.SettingsSection("modulos"), wide = w >= 900) }
                        }
                    }
                }.use { sc ->
                    var t = 0L
                    repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                    File(dir, "modulos-$tag-$device.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
        // El formulario de promoción del colmado (3 tipos y "Más tipos").
        PromoPreview.formOpen = true
        val g = graph("shot-promo-colmado", BusinessType.COLMADO)
        val a = AppState(g, MainScope()).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } }
        Thread.sleep(400)
        for ((device, w, h) in listOf(Triple("pc", 1280, 1000), Triple("cel", 412, 1100))) {
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides a) {
                        Surface(color = MaterialTheme.colorScheme.background) { ScreenContent(Screen.Promotions, wide = w >= 900) }
                    }
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "promo-colmado-$device.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
