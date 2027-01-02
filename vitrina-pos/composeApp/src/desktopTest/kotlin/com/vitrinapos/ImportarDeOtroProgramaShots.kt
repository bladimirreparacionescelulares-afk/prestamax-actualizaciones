package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportPrep
import com.vitrinapos.data.ImportItem
import com.vitrinapos.data.PdfTable
import com.vitrinapos.data.PdfText
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Sheets
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.PdfBoxText
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.jetbrains.skia.EncodedImageFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Importar productos de otro programa (la maqueta aprobada): la entrada con las tres formas, pegar desde Excel, el PDF
 * del reporte de inventario, "¿Qué es cada columna?" (listas, opciones y lo recordado) y la guía. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*ImportarDeOtroPrograma*' -Dscreenshots=CARPETA
 */
class ImportarDeOtroProgramaShots {
    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        return AppGraph(DesktopPlatform()).also { g ->
            runBlocking {
                val repo = g.repo
                repo.saveSettings(repo.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", taxName = "ITBIS", taxRate = 18.0,
                    pricesIncludeTax = true, requireCash = false, modTaller = false))
                repo.metaPut("deviceName", "Caja 1")
                repo.saveUser(null, "Ana Martínez", "2468", com.vitrinapos.data.Roles.ADMIN, true)
                repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
                repo.saveProduct(ProductDraft(null, "Arroz Selecto 1 lb", "7460001", null, null, 3_200, 4_000, 50.0, 0.0, "und", true, true, null, ""))
            }
        }
    }

    private fun AppState.enter() {
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
        selectTab(Screen.Catalog)
        open(Screen.ImportProducts)
    }

    /** El reporte de inventario en PDF que imprime el programa viejo (con 2 filas que no se entienden). */
    private fun inventarioPdf(pages: Int = 3, perPage: Int = 30, bad: Set<Int> = setOf(25, 71)): ByteArray = PDDocument().use { doc ->
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA); val bold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
        var n = 0
        for (pg in 1..pages) {
            val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                fun t(f: PDType1Font, x: Float, y: Float, s: String, right: Boolean = false) {
                    cs.beginText(); cs.setFont(f, 9f); cs.newLineAtOffset(if (right) x - f.getStringWidth(s) / 1000f * 9f else x, y); cs.showText(s); cs.endText()
                }
                t(bold, 40f, 750f, "SUPERMERCADO EL AHORRO - INVENTARIO DE PRODUCTOS")
                t(font, 470f, 750f, "Página $pg de $pages")
                var y = 720f
                t(bold, 40f, y, "Código"); t(bold, 120f, y, "Descripción"); t(bold, 360f, y, "P.Venta", true); t(bold, 420f, y, "Costo", true); t(bold, 470f, y, "Exist.", true)
                val names = listOf("ARROZ SELECTO LB", "HABICHUELA ROJA LATA", "ACEITE CRISOL 16 OZ", "AZUCAR CREMA 2 LB", "CAFE SANTO DOMINGO 1 LB", "LECHE RICA 1 L", "SALAMI INDUVECA LB")
                repeat(perPage) {
                    n++; y -= 13f
                    val code = "74600${"%02d".format(n)}"
                    if (n in bad) { t(font, 40f, y, code); t(font, 120f, y, "${names[n % names.size]} PAQUETE FAMILIAR EDICION NAVIDAD 99.00"); return@repeat }
                    t(font, 40f, y, code); t(font, 120f, y, names[n % names.size])
                    t(font, 360f, y, "%.2f".format(java.util.Locale.US, 40.0 + n * 5), true); t(font, 420f, y, "%.2f".format(java.util.Locale.US, 30.0 + n * 4), true); t(font, 470f, y, "${n % 60}", true)
                }
            }
        }
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private fun fotoPdf(): ByteArray = PDDocument().use { doc ->
        val page = PDPage(PDRectangle.LETTER); doc.addPage(page)
        PDPageContentStream(doc, page).use { it.drawImage(LosslessFactory.createFromImage(doc, java.awt.image.BufferedImage(300, 200, java.awt.image.BufferedImage.TYPE_INT_RGB)), 40f, 400f) }
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    /** Lo pegado de la maqueta: con títulos, una columna sin título (S/N) y "Usuario". */
    private val pegado = buildString {
        append("Código\tDescripción\tP.Venta\tCosto\tExist.\t\tUsuario\n")
        append("7460001\tARROZ SELECTO LB\t45.00\t38.00\t120\tS\tMARIA\n")
        append("7460002\tHABICHUELA ROJA LATA\t85.00\t70.00\t48\tN\tMARIA\n")
        append("7460003\tACEITE CRISOL 16 OZ\t165.00\t140.00\t30\tS\tJUAN\n")
        append("7460004\tAZUCAR CREMA 2LB\t95.00\t80.00\t12\tN\tMARIA\n")
    }

    // ---------- La computadora lee el PDF con PDFBox ----------

    @Test
    fun pdfConPdfBoxYSinLibrerias() {
        val bytes = inventarioPdf()
        for (r in listOf(PdfBoxText.read(bytes), PdfText.read(bytes))) {
            val t = PdfTable.build(r.runs, r.pages)
            assertEquals(3, r.pages)
            assertTrue(t.header)
            assertEquals(listOf("Código", "Descripción", "P.Venta", "Costo", "Exist."), t.rows[0])
            assertEquals(88, t.dataRows)
            assertEquals(listOf(1, 3), t.badPages)
            assertEquals(listOf("7460001", "HABICHUELA ROJA LATA", "45.00", "34.00", "1"), t.rows[1])
        }
        assertEquals(0, PdfTable.build(PdfBoxText.read(fotoPdf()).runs, 1).textChars)
    }

    // ---------- Las pantallas ----------

    /**
     * La app tiene animaciones y tareas que no paran: el reloj de la prueba se mueve a mano (sin esperar a que todo
     * quede quieto) y se mira cada poco si ya salió lo que se espera.
     */
    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.until(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(25)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.waitText(text: String, substring: Boolean = true, ms: Long = 15_000) =
        until(text, ms) { onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }

    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.waitTag(tag: String, ms: Long = 15_000) =
        until(tag, ms) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }

    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.start(content: @Composable () -> Unit) {
        mainClock.autoAdvance = false
        setContent(content)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun entradaPegarColumnasYRevisar() = androidx.compose.ui.test.runDesktopComposeUiTest(1280, 1100) {
        val g = graph("imp2-pegar")
        var app: AppState? = null
        start { App(g) { a -> app = a; a.enter() } }
        waitTag("imp-pegar")
        // La entrada: las tres formas, la guía, los formatos y lo de siempre (exportar, plantilla).
        for (t in listOf("Desde un archivo", "Pegar desde Excel", "Escanear y crear", "¿Vienes de otro programa?", ".xls", ".pdf", "Exportar los productos que ya tengo", "Bajar plantilla vacía (Excel)"))
            onNodeWithText(t, substring = false).assertExistsSafe(t)
        onNodeWithTag("imp-pegar").performClick()
        waitTag("pegar-caja")
        onNodeWithTag("pegar-caja").performTextInput(pegado)
        waitTag("pegar-entendi")
        waitText("Entendí 4 filas y 7 columnas")
        onNodeWithText("Seguir", substring = false).performClick()
        // ¿Qué es cada columna?: verde lo reconocido, amarillo lo adivinado, gris lo que no se importa.
        waitTag("col-seguir")
        val labels = listOf("Código", "Nombre", "Precio", "Costo", "Existencia", "¿ITBIS?", "No importar")
        labels.forEachIndexed { i, l -> onNode(hasTestTag("col-$i")).assertTextContainsSafe(l) }
        // La lista de una columna: "Usuario" pasa a ser la categoría.
        onNodeWithTag("col-6").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Categoría", substring = false)
        onAllNodes(hasText("Categoría", substring = false)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        onNodeWithText("Categoría", substring = false).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        until("col-6 Categoría", 5_000) { onNode(hasTestTag("col-6")).assertTextContainsSafe("Categoría"); true }
        // Nombres en MAYÚSCULAS → Normal.
        onNodeWithTag("op-nombres").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Pasar a letra normal")
        onNodeWithText("Pasar a letra normal", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Arroz Selecto lb")
        onNodeWithTag("col-seguir").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        // Revisar y corregir: con los nombres ya convertidos y la categoría de "Usuario".
        waitText("Habichuela Roja Lata", ms = 20_000)
        // Lo elegido se recuerda para el próximo archivo del mismo programa.
        val key = ImportPrep.memoryKey(pegado.lines().first().split('\t'))!!
        val saved = ImportPrep.decode(g.repo.metaGet(key), 7)
        assertNotNull(saved)
        assertEquals(ImportField.CATEGORY, saved.first[6]); assertEquals(ImportField.TAXABLE, saved.first[5]); assertTrue(saved.second.normalNames)
        assertNotNull(app)
        g.repo.close()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pdfColumnasYRevisar() = runComposeUiTest {
        val g = graph("imp2-pdf")
        start { App(g) { a -> a.pendingImport = inventarioPdf(); a.pendingImportName = "Inventario_marzo.pdf"; a.enter() } }
        waitTag("pdf-encontre", 30_000)
        waitText("Encontré una tabla de 88 productos en 3 páginas")
        waitText("2 filas no se entendieron bien (en las páginas 1 y 3)")
        onNodeWithText("Inventario_marzo.pdf", substring = false).assertExistsSafe("el nombre del PDF arriba")
        onNodeWithText("Seguir", substring = false).performClick()
        waitTag("col-seguir")
        onNodeWithTag("col-seguir").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        // Las filas que no se entendieron llegan a "Revisar y corregir" con todo su texto, para corregirlas.
        waitText("PAQUETE FAMILIAR EDICION NAVIDAD", ms = 20_000)
        g.repo.close()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pdfFotoYGuia() = runComposeUiTest {
        val g = graph("imp2-foto")
        start { App(g) { a -> a.pendingImport = fotoPdf(); a.pendingImportName = "escaneado.pdf"; a.enter() } }
        waitTag("pdf-imagen", 30_000)
        waitText("Este PDF es una imagen; pídele al programa que lo guarde como PDF de texto o expórtalo a Excel.")
        onNodeWithText("Pegar desde Excel", substring = false).performClick()
        waitTag("pegar-caja")
        g.repo.close()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun guiaDeOtroPrograma() = runComposeUiTest {
        val g = graph("imp2-guia")
        start { App(g) { a -> a.enter() } }
        waitTag("imp-guia")
        onNodeWithTag("imp-guia").performClick()
        waitText("Elige tu programa")
        waitText("escríbenos y te ayudamos")
        onNodeWithText("Otro", substring = false).assertExistsSafe("Otro")
        g.repo.close()
    }

    // ---------- Capturas ----------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File?, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(80) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }

    /** Las capturas (con -Dscreenshots); sin carpeta igual se pinta, para ver que nada se rompe. */
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val tsv = Sheets.writeText(pegado.lines().filter { it.isNotBlank() }.map { it.split('\t') }, '\t')
        val pdf = inventarioPdf(38, 33, setOf(130, 131, 132, 133, 134, 135, 690, 691, 692, 693, 694, 695))
        for ((suffix, w, h) in listOf(Triple("pc", 1280, 800), Triple("cel", 412, 880))) {
            val g = graph("imp2-shots-$suffix")
            runBlocking { g.repo.importProducts("Productos.xlsx", ImportPolicy.PRICES, listOf(ImportItem(2, "7460009", "Leche Rica 1 L", 6_000, 7_500))) }
            scene(dir, "importar2-1-entrada-$suffix", w, h) { App(g) { it.enter() } }
            scene(dir, "importar2-2-pegar-$suffix", w, h) { App(g) { it.pendingPaste = pegado; it.enter() } }
            scene(dir, "importar2-3-pdf-$suffix", w, h) { App(g) { it.pendingImport = pdf; it.pendingImportName = "Inventario_marzo.pdf"; it.enter() } }
            scene(dir, "importar2-4-columnas-$suffix", w, h) { App(g) { it.pendingImport = tsv; it.pendingImportName = "inventario.txt"; it.enter() } }
            scene(dir, "importar2-5-guia-$suffix", w, h) { App(g) { it.pendingImportGuide = true; it.enter() } }
            scene(dir, "importar2-6-pdf-foto-$suffix", w, h) { App(g) { it.pendingImport = fotoPdf(); it.pendingImportName = "escaneado.pdf"; it.enter() } }
            g.repo.close()
        }
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsSafe(what: String) {
    try { assertExists() } catch (e: AssertionError) { throw AssertionError("No está: $what", e) }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextContainsSafe(text: String) {
    val node = fetchSemanticsNode()
    fun all(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        (if (n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)) n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { t -> t.text } else emptyList()) +
            n.children.flatMap { c -> all(c) }
    val texts = all(node)
    if (texts.none { it.contains(text) }) throw AssertionError("Se esperaba \"$text\" y hay $texts")
}
