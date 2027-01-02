package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.ImeiPlan
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** IMEI en la ficha del producto (maqueta maq-imei-ficha): escribirlos ahí, el repetido en rojo y el IMEI puesto en "Código de barras". */
@OptIn(ExperimentalTestApi::class)
class ImeiFichaTest {
    private val tablet = "Samsung Galaxy Tab A9+ 64 GB"

    private fun graph(tag: String, dark: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, themeMode = if (dark) "DARK" else "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    private fun serial(g: AppGraph, name: String, code: String, stock: Double, imeis: List<String> = emptyList()): Long = runBlocking {
        val id = g.repo.saveProduct(ProductDraft(null, name, code, null, null, 900_000, 1_250_000, stock, 0.0, "und", true, true, null, ""))
        g.repo.driver.execute(null, "UPDATE product SET serialized = 1 WHERE id = ?", 1) { bindLong(0, id) }
        if (imeis.isNotEmpty()) g.repo.addUnits(id, imeis)
        id
    }

    private fun ComposeUiTest.open(g: AppGraph, screen: Screen) {
        ScanWedge.reset(); TypingFocus.reset()
        // Reloj a mano: la ficha tiene animaciones que no terminan solas (con el reloj solo, setContent no queda quieto nunca).
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.Catalog); a.open(screen)
            }
        }
        settle()
    }

    private fun ComposeUiTest.has(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.hasText(t: String) = onAllNodesWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.settle() = repeat(8) { mainClock.advanceTimeBy(250); Thread.sleep(20) }
    private fun ComposeUiTest.esperar(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(200); Thread.sleep(40) }
        assertTrue(ok(), what)
    }
    private fun ComposeUiTest.guardar() { onAllNodesWithText("Guardar")[0].performClick(); settle() }

    @Test
    fun cuantosCompletanYCuantosEntran() {
        assertEquals(ImeiPlan(1, 0), ImeiPlan.of(1.0, 0, 1))
        assertEquals(ImeiPlan(1, 2), ImeiPlan.of(1.0, 0, 3))
        assertEquals(ImeiPlan(0, 2), ImeiPlan.of(4.0, 4, 2))
        assertEquals(ImeiPlan(0, 3), ImeiPlan.of(0.0, 0, 3))
        assertTrue(ImeiPlan.looksLikeImei(" 356789101234567 "))
        assertFalse(ImeiPlan.looksLikeImei("7460170303012"))
        assertFalse(ImeiPlan.looksLikeImei("35678910123456A"))
        assertEquals(listOf("356789101234567", "ABC123456"), ImeiPlan.split("356789101234567\n abc123456, "))
    }

    /** El caso de la tablet: 1 en existencia sin IMEI. El repetido de otro producto sale en rojo y no deja guardar. */
    @Test
    fun registrarElQueFaltaDesdeLaFicha() = runDesktopComposeUiTest(width = 1440, height = 2600) {
        val g = graph("imei-ficha-editar")
        serial(g, "iPhone 13 128 GB", "", 1.0, listOf("356789101234591"))
        val id = serial(g, tablet, "", 1.0)
        open(g, Screen.ProductForm(id))
        esperar("sale el aviso de que falta") { has("imei-faltan") && hasText("Falta 1 IMEI por registrar") }

        onNodeWithTag("imei-ficha-campo").performTextInput("356789101234591")
        onNodeWithTag("imei-ficha-agregar").performClick()
        settle()
        esperar("el repetido sale en rojo") { hasText("Ya está en existencia en \"iPhone 13 128 GB\"") }
        guardar()
        assertEquals(0, runBlocking { g.repo.unitsOf(id) }.size, "con uno en rojo no se guarda")

        onNodeWithContentDescription("Quitar 356789101234591").performClick()
        // Enter agrega (como el lector de códigos).
        onNodeWithTag("imei-ficha-campo").performTextInput("356789101234567")
        onNodeWithTag("imei-ficha-campo").performKeyInput { pressKey(Key.Enter) }
        settle()
        esperar("queda en la lista como nuevo") { has("imei-ficha-356789101234567") && hasText("el IMEI se le pone a la unidad que ya tenías") }
        guardar()
        esperar("se registró") { runBlocking { g.repo.unitsOf(id) }.size == 1 }
        assertEquals("356789101234567", runBlocking { g.repo.unitsOf(id) }.single().serial)
        assertEquals(1.0, runBlocking { g.repo.productById(id) }!!.stock, "la existencia sigue en 1: se le puso a la que ya estaba")
        g.repo.close()
    }

    /** Un IMEI escrito en "Código de barras": "Pasarlo a IMEI" lo mueve y al guardar entra la unidad. */
    @Test
    fun imeiEnElCodigoDeBarras() = runDesktopComposeUiTest(width = 1440, height = 2600) {
        val g = graph("imei-ficha-codigo")
        val id = serial(g, tablet, "356789101234575", 0.0)
        open(g, Screen.ProductForm(id))
        esperar("avisa que parece un IMEI") { has("imei-en-codigo") }
        onNodeWithTag("imei-pasar").performClick()
        settle()
        esperar("pasó a la lista") { has("imei-ficha-356789101234575") && !has("imei-en-codigo") }
        guardar()
        esperar("entró la unidad") { runBlocking { g.repo.unitsOf(id) }.size == 1 }
        val p = runBlocking { g.repo.productById(id) }!!
        assertEquals(1.0, p.stock)
        assertNotEquals("356789101234575", p.code)
        g.repo.close()
    }

    /** Producto nuevo: los IMEI escritos son la existencia. */
    @Test
    fun productoNuevoConSusImei() = runDesktopComposeUiTest(width = 1440, height = 2600) {
        val g = graph("imei-ficha-nuevo")
        open(g, Screen.ProductForm())
        onAllNodesWithText("Nombre del producto *")[0].performTextInput(tablet)
        onAllNodesWithText("Precio de venta", substring = true)[0].performTextInput("12500")
        if (!has("imei-ficha")) { onNodeWithTag("con-imei").performClick(); settle() }
        esperar("sale el recuadro") { has("imei-ficha") }
        onNodeWithTag("imei-ficha-campo").performTextInput("356789101234567 356789101234575")
        onNodeWithTag("imei-ficha-agregar").performClick()
        settle()
        esperar("dos en la lista") { has("imei-ficha-356789101234575") && hasText("2 unidades") }
        guardar()
        esperar("se creó con sus 2 IMEI") { runBlocking { g.repo.products.value.firstOrNull { it.name == tablet }?.let { g.repo.unitsOf(it.id).size } } == 2 }
        assertEquals(2.0, g.repo.products.value.first { it.name == tablet }.stock)
        g.repo.close()
    }

    /** Capturas para la guía (solo con -Dscreenshots=carpeta). Ventana alta y se recorta alrededor de [focus] (desplazar no termina con el reloj a mano). */
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots") ?: return
        val d = java.io.File(dir).apply { mkdirs() }
        fun shot(name: String, w: Int, cropH: Int, focus: String, prep: (AppGraph) -> Screen, act: ComposeUiTest.() -> Unit) {
            val g = graph("imei-shot-$name")
            val screen = prep(g)
            runDesktopComposeUiTest(width = w, height = 3200) {
                open(g, screen)
                esperar("sale $focus") { has(focus) }
                act()
                settle(); settle()
                val top = onAllNodesWithTag(focus, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top.toInt()
                val full = onRoot().captureToImage().asSkiaBitmap()
                val y = (top - 90).coerceIn(0, (full.height - cropH).coerceAtLeast(0))
                val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(full.width, cropH)
                surface.canvas.drawImage(org.jetbrains.skia.Image.makeFromBitmap(full), 0f, -y.toFloat())
                java.io.File(d, "$name.png").writeBytes(surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            g.repo.close()
        }
        shot("imei-ficha-celular", 412, 900, "imei-faltan", { g -> Screen.ProductForm(serial(g, tablet, "", 1.0)) }) {
            onNodeWithTag("imei-ficha-campo").performTextInput("356789101234567"); onNodeWithTag("imei-ficha-agregar").performClick()
        }
        shot("imei-ficha-pc", 1366, 760, "imei-ficha", { g ->
            Screen.ProductForm(serial(g, tablet, "", 4.0, listOf("356789101234567", "356789101234575", "356789101234583", "356789101234591")))
        }) {
            onNodeWithTag("imei-ficha-campo").performTextInput("356789101234609 356789101234617"); onNodeWithTag("imei-ficha-agregar").performClick()
        }
        shot("imei-en-codigo-celular", 412, 560, "imei-en-codigo", { Screen.ProductForm(serial(it, tablet, "356789101234567", 1.0)) }) {}
    }
}
