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
        var malta = 0L
        var ron = 0L
        val (granos, bebidas) = runBlocking {
            val g = r.saveCategory(null, "Granos", 0xFF0E7C6B)
            val b = r.saveCategory(null, "Bebidas", 0xFF0E7C6B)
            r.saveProduct(ProductDraft(null, "Habichuelas rojas 1 lb", "HAB", g, null, 5_000, 9_500, 20.0, 0.0, "und", true, true, null, ""))
            malta = r.saveProduct(ProductDraft(null, "Malta Morena 12 oz", "MAL", b, null, 2_500, 4_500, 50.0, 0.0, "und", true, true, null, ""))
            ron = r.saveProduct(ProductDraft(null, "Ron Barceló Añejo", "RON", b, null, 30_000, 55_000, 6.0, 0.0, "und", true, true, null, ""))
            r.saveProduct(ProductDraft(null, "Recarga de gas", "GAS", null, null, 100, 2_000, 0.0, 0.0, "und", true, false, null, "", isService = true))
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
            assertFalse(has("Áreas"), "sin áreas en el negocio, no sale la fila")
            assertTrue(has("Tus servicios con su precio (1)"))
            onNode(hasTestTag("catalogo-servicios")).tap(); settle()
            waitFor { has("No salen") }
            // Productos: esconder uno (y buscar sin acentos).
            assertTrue(has("Todos"))
            onNode(hasTestTag("catalogo-productos")).tap(); settle()
            waitFor { has("Productos que se ven") && has("BEBIDAS") }
            assertTrue(has("Escondidos (0)"))
            onNode(hasTestTag("catalogo-productos-buscar") and hasSetTextAction()).performTextReplacement("barcelo anejo"); settle()
            waitFor { has("Ron Barceló Añejo") && !has("Malta Morena 12 oz") }
            onNode(hasTestTag("catalogo-prod-$ron")).tap(); settle()
            waitFor { has("Escondidos (1)") && has("Escondido") }
            onNode(hasTestTag("catalogo-productos-buscar") and hasSetTextAction()).performTextReplacement(""); settle()
            onNode(hasTestTag("catalogo-productos-escondidos")).tap(); settle()
            waitFor { has("Ron Barceló Añejo") && !has("Malta Morena 12 oz") }
            onNode(hasTestTag("catalogo-productos-listo")).tap(); settle()
            waitFor { has("Todos menos 1 que escondiste") }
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
        assertEquals(listOf(ron), c.hiddenProducts); assertFalse(malta in c.hiddenProducts); assertFalse(c.services)
        // Guardado: el enlace completo y los botones.
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("https://api.facturaprord.online/c/super-la-esquina") }
            for (t in listOf("catalogo-copiar", "catalogo-compartir", "catalogo-qr", "catalogo-ver")) onNode(hasTestTag(t)).assertExists()
            // Sin conexión con la nube: "Cómo le va a tu catálogo" solo avisa (no traba la pantalla).
            waitFor { has("Cómo le va a tu catálogo") && has("Se ve con internet") }
            onNode(hasTestTag("catalogo-qr")).tap(); settle()
            waitFor { has("🧾 En la impresora de tickets") && has("📄 Hoja grande (PDF)") }
        }
    }

    /** Un negocio con áreas (colmado y ferretería): el dueño esconde un área y lo de esa área no sale. */
    @Test
    fun areasYEstadisticas() {
        val sh = DeliveryUiTest.shop("catalogo-areas")
        val r = sh.g.repo
        val repuestos = runBlocking {
            r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Colmado", 0xFF0E7C6B, ""))
            r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Ferretería", 0xFF0E7C6B, ""))
            val rep = r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Repuestos", 0xFF0E7C6B, "")).toString().toLong()
            r.updateSettings { it.copy(areasOn = true, catalogConfig = OnlineCatalog.encode(OnlineCatalogConfig(on = true))).copy(phone = "849-409-8756").copy(bookingSlug = "la-esquina") }
            rep
        }
        CatalogPreview.base = "https://api.facturaprord.online"
        CatalogPreview.stats = com.vitrinapos.data.CatalogStats(7, 128, 23, 9, 80, listOf(com.vitrinapos.data.CatalogTop(1, "Samsung Galaxy A15 128 GB", "📱", 41)))
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("Cómo le va a tu catálogo") && has("128") && has("toques a WhatsApp") && has("Samsung Galaxy A15 128 GB") }
            waitFor { has("Todas: Colmado, Ferretería y Repuestos") }
            onNode(hasTestTag("catalogo-areas")).tap(); settle()
            waitFor { has("Áreas que se ven") }
            onNode(hasTestTag("catalogo-area-$repuestos")).tap(); settle()
            onNode(androidx.compose.ui.test.hasText("Listo")).tap(); settle()
            waitFor { has("Colmado y Ferretería · Repuestos no sale") }
            onNode(hasTestTag("catalogo-guardar")).tap()
            waitFor { OnlineCatalog.config(r.currentSettings()).hiddenAreas == listOf(repuestos) }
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
        var firstProduct = 0L
        runBlocking {
            // Lo que trae la tienda de prueba no va en estas capturas.
            r.products.value.forEach { r.deleteProduct(it.id) }
            val cats = listOf("Celulares", "Fundas", "Cargadores", "Audio", "Relojes", "Repuestos", "Bocinas", "Memorias").map { r.saveCategory(null, it, 0xFF0E7C6B) }
            val colmado = r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Colmado", 0xFF0E7C6B, "")).toString().toLong()
            r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Ferretería", 0xFF0E7C6B, ""))
            val repArea = r.applyLocal(com.vitrinapos.data.Op.SaveArea(null, "Repuestos", 0xFF0E7C6B, "")).toString().toLong()
            var n = 0
            suspend fun p(name: String, price: Long, cat: Long?, group: String = "", variant: String = "", service: Boolean = false) =
                r.saveProduct(ProductDraft(null, name, "C${n++}", cat, null, price / 2, price, 5.0, 0.0, "und", true, !service, null, "", isService = service,
                    variantGroup = group, variantName = variant, areaId = colmado))
            firstProduct = p("Samsung Galaxy A15 128 GB", 990_000, cats[0], "g-a15", "Negro")
            p("Samsung Galaxy A15 128 GB", 990_000, cats[0], "g-a15", "Azul"); p("Samsung Galaxy A15 128 GB", 990_000, cats[0], "g-a15", "Amarillo")
            val iphone = p("iPhone 12 64 GB (usado)", 1_850_000, cats[0])
            p("Xiaomi Redmi 13C 128 GB", 795_000, cats[0])
            listOf("Funda A15", "Protector de pantalla 9H").forEach { p(it, 40_000, cats[1]) }
            p("Cargador tipo C 25W", 27_500, cats[2]); p("Audífonos Bluetooth Pro", 145_000, cats[3]); p("Reloj inteligente S8", 230_000, cats[4])
            p("Batería A10", 95_000, cats[5])
            val b12 = p("Batería A12", 95_000, cats[5])
            val pan = p("Pantalla A10 original", 201_000, cats[5])
            p("Bocina JBL Go", 210_000, cats[6]); p("Memoria 64 GB", 60_000, cats[7])
            p("Cable USB-C 1 m", 15_000, null)
            p("Cambio de pantalla", 150_000, null, service = true); p("Cambio de batería", 50_000, null, service = true); p("Liberación", 80_000, null, service = true)
            r.updateSettings {
                it.copy(businessName = "Bladi Tech Celular", phone = "849-409-8756").copy(bookingSlug = "bladitech").copy(areasOn = true,
                    catalogConfig = OnlineCatalog.encode(OnlineCatalogConfig(on = true, hiddenCats = listOf(cats[6], cats[7]), hiddenAreas = listOf(repArea),
                        hiddenProducts = listOf(iphone, b12, pan))))
            }
        }
        CatalogPreview.base = "https://api.facturaprord.online"
        CatalogPreview.stats = com.vitrinapos.data.CatalogStats(7, 128, 23, 9, 96, listOf(com.vitrinapos.data.CatalogTop(firstProduct, "Samsung Galaxy A15 128 GB", "📱", 41),
            com.vitrinapos.data.CatalogTop(2, "Audífonos Bluetooth Pro", "🎧", 19), com.vitrinapos.data.CatalogTop(3, "Batería A12", "🔋", 12)))
        fun save(t: SkikoComposeUiTest, name: String) {
            val img = Image.makeFromBitmap(t.captureToImage().asSkiaBitmap())
            File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        for ((phone, name) in listOf(false to "app-configurar-pc", true to "app-configurar-celular")) app(sh.g, phone, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) },
            height = if (phone) 2900 else 2050) {
            waitFor { has("https://api.facturaprord.online/c/bladitech") && has("Cómo le va a tu catálogo") }
            settle()
            save(this, name)
        }
        // "Productos que se ven" en una pantalla del tamaño de siempre.
        for ((phone, name) in listOf(false to "app-productos-pc", true to "app-productos-celular")) app(sh.g, phone, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) },
            height = if (phone) 892 else null) {
            waitFor { has("Cómo le va a tu catálogo") }
            onNode(hasTestTag("catalogo-productos")).tap(); settle()
            waitFor { has("Productos que se ven") && has("No sale: escondiste su categoría") }
            settle()
            save(this, name)
        }
        // La pantalla del tamaño de siempre (para la guía): arriba, con "Cómo le va a tu catálogo".
        app(sh.g, false, { it.selectTab(Screen.More); it.open(Screen.CatalogSettings) }) {
            waitFor { has("Cómo le va a tu catálogo") }
            settle()
            save(this, "app-estadisticas-pc")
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

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, height: Int? = null, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to (height ?: 1500) else 1440 to (height ?: 1000)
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
