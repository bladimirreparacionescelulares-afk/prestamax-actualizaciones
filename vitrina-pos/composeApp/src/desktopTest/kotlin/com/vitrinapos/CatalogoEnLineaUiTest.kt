package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.screens.CatalogPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Catálogo en línea en la app: el dueño lo enciende, elige qué se muestra y el color, y se guarda en la configuración del negocio. */
@OptIn(ExperimentalTestApi::class)
class CatalogoEnLineaUiTest {
    @AfterTest fun off() { CatalogPreview.reset() }

    @Test
    fun elDuenoEnciendeYConfiguraSuCatalogo() {
        val sh = DeliveryUiTest.shop("catalogo-en-linea")
        val r = sh.g.repo
        val (granos, bebidas) = runBlocking {
            val g = r.saveCategory(null, "Granos", 0xFF0E7C6B)
            val b = r.saveCategory(null, "Bebidas", 0xFF0E7C6B)
            r.saveProduct(ProductDraft(null, "Habichuelas rojas 1 lb", "HAB", g, null, 5_000, 9_500, 20.0, 0.0, "und", true, true, null, ""))
            r.saveProduct(ProductDraft(null, "Malta Morena 12 oz", "MAL", b, null, 2_500, 4_500, 50.0, 0.0, "und", true, true, null, ""))
            r.updateSettings { it.copy(phone = "849-409-8756") }
            g to b
        }
        CatalogPreview.base = "https://api.facturaprord.online"
        app(sh.g, phone = false, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("Mostrar mi catálogo en internet") }
            assertFalse(has("Qué se muestra"), "apagado: lo demás no sale")
            onNode(hasTestTag("catalogo-encendido")).tap(); settle()
            waitFor { has("Qué se muestra") && has("Apariencia") }
            onNode(hasTestTag("catalogo-enlace") and hasSetTextAction()).performTextReplacement("Súper La Esquina"); settle()
            onNode(hasTestTag("catalogo-precios")).tap(); settle()
            waitFor { has("Sale \"Pregunta el precio\"") }
            onNode(hasTestTag("catalogo-agotados")).tap(); settle()
            assertTrue(has("2 de 2 visibles"))
            onNode(hasTestTag("catalogo-categorias")).tap(); settle()
            waitFor { has("Categorías que se ven") }
            onNode(hasTestTag("catalogo-cat-$bebidas")).tap(); settle()
            onNode(androidx.compose.ui.test.hasText("Listo")).tap(); settle()
            waitFor { has("1 de 2 visibles") }
            assertTrue(has("849-409-8756"), "el número del negocio")
            onNode(hasTestTag("catalogo-cambiar-numero")).tap(); settle()
            onNode(hasTestTag("catalogo-whatsapp-numero") and hasSetTextAction()).performTextReplacement("809-555-0199"); settle()
            onNode(hasTestTag("catalogo-color-morado")).tap(); settle()
            onNode(hasTestTag("catalogo-guardar")).tap()
            waitFor { OnlineCatalog.config(r.currentSettings()).on }
        }
        val s = r.currentSettings()
        val c = OnlineCatalog.config(s)
        assertEquals("super-la-esquina", s.bookingSlug)
        assertFalse(c.prices); assertFalse(c.soldOut); assertTrue(c.offers); assertTrue(c.whatsapp)
        assertEquals(listOf(bebidas), c.hiddenCats); assertFalse(granos in c.hiddenCats)
        assertEquals("809-555-0199", c.whatsappPhone); assertEquals("morado", c.color)
        // Guardado: el enlace completo y los botones.
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("https://api.facturaprord.online/c/super-la-esquina") }
            for (t in listOf("catalogo-copiar", "catalogo-compartir", "catalogo-qr", "catalogo-ver")) onNode(hasTestTag(t)).assertExists()
            onNode(hasTestTag("catalogo-qr")).tap(); settle()
            waitFor { has("🧾 En la impresora de tickets") && has("📄 Hoja grande (PDF)") }
        }
    }

    @Test
    fun sinNubeExplicaQueLaNecesita() {
        val sh = DeliveryUiTest.shop("catalogo-sin-nube")
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("Necesita la nube", substring = true) }
            assertFalse(has("Mostrar mi catálogo en internet"))
        }
    }

    /** Las capturas de la pantalla (computadora y celular), con el catálogo encendido como en la maqueta. */
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val sh = DeliveryUiTest.shop("catalogo-capturas")
        val r = sh.g.repo
        runBlocking {
            val cats = listOf("Celulares", "Fundas", "Cargadores", "Audio", "Relojes", "Repuestos", "Bocinas", "Memorias").map { r.saveCategory(null, it, 0xFF0E7C6B) }
            cats.forEachIndexed { i, id -> r.saveProduct(ProductDraft(null, "Producto $i", "C$i", id, null, 100, 1_000, 5.0, 0.0, "und", true, true, null, "")) }
            r.updateSettings {
                it.copy(businessName = "Bladi Tech Celular", phone = "849-409-8756", bookingSlug = "bladitech",
                    catalogConfig = OnlineCatalog.encode(OnlineCatalogConfig(on = true, hiddenCats = listOf(cats[6], cats[7]))))
            }
        }
        CatalogPreview.base = "https://api.facturaprord.online"
        for ((phone, name) in listOf(false to "app-configurar-pc", true to "app-configurar-celular")) app(sh.g, phone, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("https://api.facturaprord.online/c/bladitech") }
            settle()
            val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
            File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        runCatching(ok).exceptionOrNull()?.let { println("DEBUG excepción: $it") }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1500 else 1440 to 1000
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
