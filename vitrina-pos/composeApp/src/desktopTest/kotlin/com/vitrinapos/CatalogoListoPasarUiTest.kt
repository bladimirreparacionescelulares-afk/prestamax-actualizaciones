package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.ReadyCatalog
import com.vitrinapos.data.Roles
import com.vitrinapos.data.TemplateItem
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.pendingPriceProducts
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.BasicStroke
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Catálogo listo (2.ª versión) con la app de verdad: marcar, escribir código, costo, precio y existencia, Enter y Tab como
 * en Excel, lo que ya tienes bloqueado, "Falta precio" que no deja pasar, el borrador que se queda al salir y volver, y
 * pasar: entran listos para vender (con su foto), sin nada pendiente en Poner precios. Con -Dscreenshots, las capturas.
 */
@OptIn(ExperimentalTestApi::class)
class CatalogoListoPasarUiTest {
    companion object {
        /** Una foto de prueba: un círculo de color sobre fondo claro (PNG). */
        fun photo(seed: String): ByteArray {
            val img = BufferedImage(160, 160, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = java.awt.Color(0xF6, 0xF4, 0xEE); g.fillRect(0, 0, 160, 160)
            val hue = (seed.hashCode() and 0xFFFF) / 65535f
            g.color = java.awt.Color.getHSBColor(hue, 0.45f, 0.92f); g.fillRoundRect(42, 22, 76, 120, 26, 26)
            g.color = java.awt.Color.getHSBColor(hue, 0.65f, 0.6f); g.stroke = BasicStroke(5f); g.drawRoundRect(42, 22, 76, 120, 26, 26)
            g.color = java.awt.Color.WHITE; g.fillRect(50, 64, 60, 30)
            g.dispose()
            return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        }

        val small = ProductTemplate("colmado", "Colmado y minimarket", listOf(
            TemplateItem("Leche Rica entera 1 L", "Lácteos y huevos", price = 11_000, photo = "colmado/leche-rica-entera-1-l.png", brand = "Rica"),
            TemplateItem("Queso de freír (libra)", "Lácteos y huevos", unit = "libra", tax = "exento", price = 19_000),
            TemplateItem("Mantequilla Manicera 1/2 lb", "Lácteos y huevos"),
            TemplateItem("Refresco de cola 2 L", "Bebidas y refrescos"),
            TemplateItem("Agua Planeta Azul 20 oz", "Bebidas y refrescos", price = 2_500),
        ))
    }

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun SkikoComposeUiTest.settleUntil(what: String = "", cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        settle()
        while (!cond() && System.currentTimeMillis() < end) { Thread.sleep(50); settle() }
        assertTrue(cond(), "esperando: $what")
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun graph(name: String, type: BusinessType = BusinessType.COLMADO): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            g.repo.saveSettings(type.apply(g.repo.settings.value).copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", modTaller = type == BusinessType.PHONES))
            g.repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        }
        return g
    }

    private fun cloud(change: (ProductTemplate) -> ProductTemplate, photos: Boolean = true): HttpServer =
        PlantillasTest.fakeCloud(change, photo = { p -> if (photos && p.endsWith(".png")) photo(p) else null }).also {
            System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${it.address.port}")
        }

    private fun run(g: AppGraph, w: Int, h: Int, block: SkikoComposeUiTest.(() -> AppState) -> Unit) {
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.selectTab(Screen.Catalog); app.open(Screen.LoadTemplate()); state = app
                }
            }
            settle()
            block { state!! }
        }
    }

    @Test
    fun marcarCompletarYPasar() {
        val http = cloud({ if (it.id == "colmado") small else it })
        val g = graph("catalogo-pasar-ui")
        val r = g.repo
        try {
            // Ya tiene el queso (con su código y su precio): sale bloqueado.
            runBlocking { r.saveProduct(ProductDraft(null, "Queso de freír (libra)", "Q-1", null, null, 18_000, 25_000, 3.0, 0.0, "lb", false, true, null, "")) }
            run(g, 1440, 900) { app ->
                settleUntil("la lista") { has("Leche Rica entera 1 L") }
                onNodeWithText("Por pasar · 4").assertExists()
                onNodeWithText("Ya los tengo · 1").assertExists()
                onNodeWithText("5 productos en la lista · ya tienes 1 en tu catálogo").assertExists()
                assertTrue(!has("Queso de freír (libra)"), "lo que ya tienes no sale en Por pasar")

                // Todos: el queso con candado, "Ya lo tienes" y su precio del catálogo; no se marca ni se cambia.
                onNodeWithText("Todos · 5").performClick(); settle()
                onNodeWithText("Ya lo tienes").assertExists()
                onNodeWithText("RD$250").assertExists()
                onNodeWithText("Q-1").assertExists()
                onNodeWithTag("marcar:Queso de freír (libra)").performClick(); settle()
                onNodeWithText("Llevas 0 marcados").assertExists()
                assertTrue(onAllNodesWithTag("precio:Queso de freír (libra)").fetchSemanticsNodes().isEmpty(), "no tiene casillas")
                onNodeWithText("Por pasar · 4").performClick(); settle()

                // Escribir el costo marca la fila; sin precio sale "Falta precio" y no deja pasar.
                onNodeWithTag("costo:Refresco de cola 2 L").performTextInput("80"); settle()
                onNodeWithText("Llevas 1 marcados").assertExists()
                onNodeWithText("Falta precio").assertExists()
                onNodeWithTag("pasar").assertIsNotEnabled()
                onNodeWithText("Desmarcar los que no tienen precio").assertExists()
                onNodeWithTag("precio:Refresco de cola 2 L").performTextInput("100"); settle()
                assertTrue(!has("Falta precio"))
                onNodeWithText("25 %").assertExists()
                onNodeWithTag("pasar").assertIsEnabled()

                // La mantequilla no trae sugerido: marcada, falta precio; "Desmarcar los que no tienen precio" la quita.
                onNodeWithTag("marcar:Mantequilla Manicera 1/2 lb").performClick(); settle()
                onNodeWithText("Llevas 2 marcados").assertExists()
                onNodeWithTag("pasar").assertIsNotEnabled()
                onNodeWithText("Desmarcar los que no tienen precio").performClick(); settle()
                onNodeWithText("Llevas 1 marcados").assertExists()
                onNodeWithTag("pasar").assertIsEnabled()

                // El lector escribe en Código y da Enter: baja al Código de la fila siguiente. Tab va a la casilla de al lado.
                onNodeWithTag("codigo:Leche Rica entera 1 L").performTextInput("7460123000016")
                onNodeWithTag("codigo:Leche Rica entera 1 L").performKeyInput { pressKey(Key.Enter) }; settle()
                onNodeWithTag("codigo:Mantequilla Manicera 1/2 lb").assertIsFocused()
                onNodeWithTag("codigo:Mantequilla Manicera 1/2 lb").performKeyInput { pressKey(Key.Tab) }; settle()
                onNodeWithTag("costo:Mantequilla Manicera 1/2 lb").assertIsFocused()
                onNodeWithTag("costo:Mantequilla Manicera 1/2 lb").performKeyInput { pressKey(Key.Enter) }; settle()
                onNodeWithTag("costo:Refresco de cola 2 L").assertIsFocused()
                onNodeWithTag("existencia:Leche Rica entera 1 L").performTextInput("12"); settle()
                onNodeWithText("Llevas 2 marcados").assertExists()
                assertTrue(has("sugerido"), "la leche va con el precio sugerido")

                // El borrador se guarda en el equipo; al salir y volver, sigue igual.
                settleUntil("el borrador") { r.metaGet(ReadyCatalog.draftKey("")).orEmpty().let { it.contains("7460123000016") && it.contains("\"12\"") } }
                runOnUiThread { app().back() }; settle()
                runOnUiThread { app().open(Screen.LoadTemplate()) }
                settleUntil("la lista otra vez") { onAllNodesWithTag("codigo:Leche Rica entera 1 L").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("codigo:Leche Rica entera 1 L").assert(hasText("7460123000016"))
                onNodeWithText("Llevas 2 marcados").assertExists()

                // Pasar: entran listos para vender.
                onNodeWithTag("pasar").performClick()
                settleUntil("los productos") { r.db.productQueries.selectActive().executeAsList().size == 3 }
                val db = r.db.productQueries.selectActive().executeAsList().associateBy { it.name }
                val leche = db.getValue("Leche Rica entera 1 L")
                assertEquals(listOf("7460123000016", 11_000L, 12.0), listOf(leche.code, leche.price, leche.stock))
                val refresco = db.getValue("Refresco de cola 2 L")
                assertEquals(listOf(8_000L, 10_000L), listOf(refresco.cost, refresco.price))
                assertEquals(listOf(12.0), r.db.stockMoveQueries.selectByProduct(leche.id).executeAsList().filter { it.type == MoveType.INITIAL }.map { it.qty })
                settleUntil("el aviso") { has("2 productos ya están en tu catálogo, listos para vender") }
                onNodeWithText("Llevas 0 marcados").assertExists()
                onNodeWithText("Ya los tengo · 3").assertExists()
                onNodeWithText("Por pasar · 2").assertExists()
                // Nada pendiente: ni en Poner precios ni en "por revisar".
                val pending = runBlocking { pendingPriceProducts(app(), r.db.productQueries.selectActive().executeAsList()) }
                assertEquals(emptyList(), pending.map { it.name })
                // Ya salen como "Ya lo tienes", y el borrador quedó vacío.
                // El aviso de arriba tapa un momento los filtros: se quita deslizándolo (aquí, directo).
                runOnUiThread { app().snackbar.currentSnackbarData?.dismiss() }; settle()
                onNodeWithText("Todos · 5").performClick(); settle()
                assertEquals(3, onAllNodesWithText("Ya lo tienes").fetchSemanticsNodes().size)
                settleUntil("el borrador vacío") { ReadyCatalog.decode(r.metaGet(ReadyCatalog.draftKey(""))).let { it.marked.isEmpty() && it.edits.isEmpty() } }
                // La foto de la lista llega sola, en segundo plano.
                settleUntil("la foto") { r.db.productQueries.selectById(leche.id).executeAsOne().imagePath != null }
                val img = assertNotNull(r.imageFile(r.db.productQueries.selectById(leche.id).executeAsOne().imagePath))
                assertTrue(img.length() > 0)
                assertEquals(null, r.db.productQueries.selectById(refresco.id).executeAsOne().imagePath, "sin foto en la lista, sin foto")
            }
        } finally {
            g.repo.close(); http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
    }

    @Test
    fun sinPermisoDeCostoNoSaleElCosto() {
        val http = cloud({ if (it.id == "colmado") small else it })
        val g = graph("catalogo-sin-costo")
        try {
            runBlocking { g.repo.saveUser(null, "Cajera", "1357", Roles.CASHIER, true) }
            val cashier = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Cajera" }
            // Una cajera con permiso de editar productos pero no de costos.
            runBlocking { g.repo.setUserPermissions(cashier.id, setOf(com.vitrinapos.data.Permission.CATALOG_EDIT, com.vitrinapos.data.Permission.SELL)) }
            var state: AppState? = null
            SkikoComposeUiTest(2880, 1800, EmptyCoroutineContext, Density(2f)).runTest {
                mainClock.autoAdvance = false
                setContent {
                    App(g) { app ->
                        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Cajera" }
                        app.selectTab(Screen.Catalog); app.open(Screen.LoadTemplate()); state = app
                    }
                }
                settleUntil("la lista") { has("Leche Rica entera 1 L") }
                assertTrue(onAllNodesWithTag("costo:Leche Rica entera 1 L").fetchSemanticsNodes().isEmpty())
                assertTrue(!has("Costo") && !has("Desde mi costo + "))
                onNodeWithTag("precio:Leche Rica entera 1 L").assertExists()
            }
        } finally {
            g.repo.close(); http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
    }

    // ---------------- Capturas ----------------

    private fun SkikoComposeUiTest.shot(dir: File, name: String) {
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** Las capturas: un colmado con cosas marcadas y escritas (y algunas que ya tiene), en la computadora y en el celular. */
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        // Las primeras de la lista con foto (las demás con el icono de su categoría).
        val withPhotos = setOf("Arroz selecto (libra)", "Arroz premium (libra)", "Arroz La Garza 5 lb", "Habichuelas rojas (libra)", "Leche entera Rica 1 L")
        val http = cloud({ t -> t.copy(items = t.items.map { if (it.name in withPhotos) it.copy(photo = "${t.id}/foto-${it.name.length}.png") else it }) })
        try {
            val g = graph("catalogo-listo2-shots")
            val r = g.repo
            val t = PlantillasTest.template("colmado")
            val lines = ProductTemplates.merge(listOf(t))
            fun k(n: String) = ReadyCatalog.key(lines.first { it.item.name == n })
            runBlocking {
                // Ya tiene algunos de la lista.
                for ((n, code, cost, price) in listOf(Quad("Arroz de segunda (libra)", "7460123000023", 3_000L, 3_500L), Quad("Arroz Campo 5 lb", "7460123000030", 19_500L, 23_500L),
                        Quad("Leche deslactosada Rica 1 L", "7460123000047", 9_000L, 11_000L)))
                    r.saveProduct(ProductDraft(null, n, code, null, null, cost, price, 10.0, 0.0, "und", false, true, null, ""))
            }
            fun seed(mode: ReadyCatalog.PriceMode) {
                val edits = mapOf(
                    "Arroz selecto (libra)" to ReadyCatalog.Edit(cost = "32", price = "40", stock = "100"),
                    "Arroz premium (libra)" to ReadyCatalog.Edit(code = "7460123000016", cost = "38"),
                    "Arroz selecto 5 lb" to ReadyCatalog.Edit(cost = "176", price = "220", stock = "12"),
                    "Arroz La Garza 5 lb" to ReadyCatalog.Edit(code = "7461234500018"),
                )
                val marked = listOf("Arroz selecto (libra)", "Arroz premium (libra)", "Arroz integral (libra)", "Arroz selecto 5 lb", "Arroz La Garza 5 lb", "Arroz La Garza 10 lb",
                    "Arroz Pimco 5 lb", "Habichuelas rojas (libra)", "Habichuelas negras (libra)", "Leche entera Rica 1 L", "Huevos (cartón de 30)")
                r.metaPut(ReadyCatalog.draftKey(""), ReadyCatalog.encode(ReadyCatalog.Draft(marked.map(::k), edits.mapKeys { k(it.key) }, mode.name, 25)))
            }
            seed(ReadyCatalog.PriceMode.SUGGESTED)
            run(g, 1440, 900) { _ ->
                settleUntil("la lista") { has("Arroz selecto (libra)") }
                settle(); Thread.sleep(800); settle()
                shot(dir, "catalogo-listo-1-colmado-pc")
                onNodeWithText("Todos · 1,142").performClick(); settle(); Thread.sleep(300); settle()
                shot(dir, "catalogo-listo-2-todos-con-los-que-ya-tienes-pc")
            }
            seed(ReadyCatalog.PriceMode.MANUAL)
            run(g, 1440, 900) { _ ->
                settleUntil("la lista") { has("Arroz selecto (libra)") }
                settle(); Thread.sleep(800); settle()
                shot(dir, "catalogo-listo-3-falta-precio-pc")
            }
            seed(ReadyCatalog.PriceMode.SUGGESTED)
            run(g, 412, 900) { _ ->
                settleUntil("la lista") { has("Arroz selecto (libra)") }
                settle(); Thread.sleep(800); settle()
                shot(dir, "catalogo-listo-4-colmado-celular")
                onNodeWithText("Todos").performClick(); settle(); Thread.sleep(300); settle()
                shot(dir, "catalogo-listo-5-todos-celular")
            }
            g.repo.close()
            // Celulares con taller: dos listas.
            val g2 = graph("catalogo-listo2-celulares", BusinessType.PHONES)
            run(g2, 1440, 900) { _ ->
                settleUntil("la lista") { onAllNodesWithText("Por pasar · ", substring = true).fetchSemanticsNodes().isNotEmpty() }
                settle(); Thread.sleep(500); settle()
                shot(dir, "catalogo-listo-6-celulares-y-taller-pc")
            }
            g2.repo.close()
        } finally {
            http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
    }

    private data class Quad(val a: String, val b: String, val c: Long, val d: Long)
}
