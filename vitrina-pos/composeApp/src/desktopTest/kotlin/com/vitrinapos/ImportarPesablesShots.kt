package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.Sheets
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Importar productos por peso con la app de verdad (la maqueta aprobada): "Pesable" y "PLU" en "¿Qué es cada columna?"
 * con Libra / Kilo, "¿Por peso?" y "Marcarlos por peso" en "Revisar y corregir" (filtros y columna Báscula), el aviso de
 * los códigos que parecen etiquetas de la báscula y, al terminar, "Ponerles número". Con -Dscreenshots, las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*ImportarPesablesShots*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class ImportarPesablesShots {
    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        return AppGraph(DesktopPlatform()).also { g ->
            runBlocking {
                val repo = g.repo
                repo.saveSettings(repo.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", taxName = "ITBIS", taxRate = 18.0,
                    pricesIncludeTax = true, requireCash = false, modTaller = false).copy(scaleCodeLen = 5, scalePrefixes = "20"))
                repo.metaPut("deviceName", "Caja 1")
                repo.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
                repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                // Ya hay dos pesables con los números 1 y 3.
                repo.saveProduct(ProductDraft(null, "Pechuga de pollo", "P-1", null, null, 0, 9_500, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00001", 5)))
                repo.saveProduct(ProductDraft(null, "Morcilla", "M-1", null, null, 0, 15_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00003", 5)))
            }
        }
    }

    /** El Excel del programa viejo: "Pesable" S/N, "PLU" y "U/M" ("LIBRA", vacía o "UND"). */
    private fun excel(): ByteArray = Sheets.writeXlsx(listOf("Productos" to listOf(
        listOf("Código", "Descripción", "P.Venta", "Pesable", "PLU", "U/M"),
        listOf("1001", "Queso de freír", "260.00", "S", "4", "LIBRA"),
        listOf("1002", "Salami Induveca", "180.00", "S", "2", ""),
        listOf("1003", "Jamón picado x lb", "123.45", "N", "", "UND"),
        listOf("1004", "Arroz granel", "45.00", "", "", "UND"),
        listOf("1005", "Leche Rica 1 L", "110.00", "", "", "UND"),
        listOf("1006", "Pollo entero", "67.00", "S", "", ""),
        listOf("1007", "Chuleta ahumada", "210.00", "S", "", ""),
        listOf("1008", "Longaniza", "190.00", "S", "", ""),
        listOf("2001234567890", "Galletas Club Social", "35.00", "N", "", "CAJA"),
        listOf("1009", "Aceite Crisol 16 oz", "165.00", "N", "", "UND"),
    )), numeric = setOf(2))

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun SkikoComposeUiTest.settleUntil(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        settle()
        while (!runCatching(cond).getOrDefault(false) && System.currentTimeMillis() < end) { Thread.sleep(50); settle() }
        assertTrue(runCatching(cond).getOrDefault(false), "esperando: $what")
    }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = true) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.hasTag(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** Todo el texto de lo que tiene esa marca (y sus hijos). */
    private fun SkikoComposeUiTest.textOf(tag: String): String {
        fun all(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            (if (n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text)) n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text } else emptyList()) +
                n.children.flatMap { all(it) }
        return all(onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()).joinToString(" ")
    }

    private fun SkikoComposeUiTest.shot(dir: File?, name: String) {
        dir ?: return
        settle(); Thread.sleep(300); settle()
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun run(g: AppGraph, w: Int, h: Int, block: SkikoComposeUiTest.() -> Unit) {
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.pendingImport = excel(); app.pendingImportName = "inventario.xlsx"
                    app.selectTab(Screen.Catalog); app.open(Screen.ImportProducts)
                }
            }
            settle()
            block()
        }
    }

    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }

    @Test
    fun computadora() {
        val g = graph("pesables-pc")
        run(g, 1440, 900) {
            // ¿Qué es cada columna?: no salta a revisar porque hay que decir libra o kilo.
            settleUntil("las columnas") { hasTag("col-seguir") }
            assertTrue(textOf("col-3").contains("Se vende por peso"), textOf("col-3"))
            assertTrue(textOf("col-4").contains("Número de báscula"), textOf("col-4"))
            assertTrue(hasTag("peso-lb") && hasTag("peso-kg"))
            assertTrue(has("se guardan como"))
            shot(dir, "pesables-1-columnas-pc")
            // Con Kilo, el salami (marcado pesable y sin unidad) se vende por kilo.
            onNodeWithTag("peso-kg").performClick(); settle()
            onNodeWithTag("col-seguir").performClick()
            settleUntil("revisar") { hasTag("bascula-2") }
            assertEquals("4", textOf("bascula-2"))
            assertEquals("2", textOf("bascula-3"))
            assertTrue(has("kilo", substring = false))
            // Vuelve a Columnas y elige Libra.
            onNodeWithText("Columnas", substring = false).performClick()
            settleUntil("columnas otra vez") { hasTag("peso-lb") }
            onNodeWithTag("peso-lb").performClick(); settle()
            onNodeWithTag("col-seguir").performClick()
            settleUntil("revisar con libra") { hasTag("marcar-por-peso") }
            assertTrue(!has("kilo", substring = false))
            // Los que parecen por peso por su nombre: la franja, los filtros y la columna Báscula.
            assertTrue(has("2 productos parecen por peso"))
            assertTrue(has("Por peso · 5", substring = false), "filtro Por peso")
            assertTrue(has("¿Por peso? · 2", substring = false), "filtro ¿Por peso?")
            assertEquals("—", textOf("bascula-4"))
            assertEquals("—", textOf("bascula-7"))
            assertEquals("", textOf("bascula-6"))
            shot(dir, "pesables-2-revisar-pc")
            // El filtro "¿Por peso?" y marcar uno solo tocando su etiqueta.
            onNodeWithText("¿Por peso? · 2", substring = false).performClick(); settle()
            settleUntil("solo los 2") { !has("Leche Rica 1 L") }
            onNodeWithTag("por-peso-4").performClick()
            settleUntil("queda 1") { has("1 producto parece por peso") }
            // "Marcarlos por peso": el que queda.
            onNodeWithTag("marcar-por-peso").performClick()
            settleUntil("sin franja") { !hasTag("marcar-por-peso") }
            onNodeWithText("Todos · 10", substring = false).performClick(); settle()
            settleUntil("Por peso 7") { has("Por peso · 7", substring = false) }
            // Terminar: los códigos que parecen etiquetas de la báscula.
            onNodeWithText("Terminar: crear 10", substring = false).performClick()
            settleUntil("el aviso rojo") { hasTag("codigos-bascula") }
            assertTrue(textOf("codigos-bascula").contains("1 producto tiene un código que empieza con 20"), textOf("codigos-bascula"))
            assertTrue(textOf("codigos-bascula").contains("Galletas Club Social · 2001234567890"))
            shot(dir, "pesables-3-codigos-pc")
            onNodeWithTag("codigo-nuevo").performClick()
            // Al terminar: el resumen y "Ponerles número".
            settleUntil("el resumen") { has("se venden por peso") }
            assertTrue(has("Entraron 10 productos"))
            assertTrue(has("5 no traían número de báscula"))
            assertTrue(has("Se les dan los siguientes números libres: 5, 6, 7… (su tecla es su número)."))
            assertTrue(has("Enviar a la báscula") && has("Ver mi catálogo"))
            shot(dir, "pesables-4-terminar-pc")
            onNodeWithTag("poner-numero").performClick()
            settleUntil("los números") { hasTag("numeros-dados") }
            shot(dir, "pesables-5-numeros-pc")
        }
        val ps = g.repo.db.productQueries.selectActive().executeAsList()
        val by = ps.associateBy { it.name }
        // Los números: los que traían (4 y 2) y los siguientes libres (sin el 1 ni el 3), por nombre.
        assertEquals(mapOf("Arroz granel" to "00005", "Chuleta ahumada" to "00006", "Jamón picado x lb" to "00007", "Longaniza" to "00008", "Pollo entero" to "00009",
            "Queso de freír" to "00004", "Salami Induveca" to "00002"),
            ps.filter { com.vitrinapos.data.Scale.isWeight(it.unit) && it.code !in setOf("P-1", "M-1") }.associate { it.name to it.scaleCode })
        assertTrue(ps.filter { it.name in setOf("Queso de freír", "Arroz granel", "Pollo entero") }.all { it.unit == "lb" && it.weighQuick == 1L })
        assertEquals("und", by.getValue("Leche Rica 1 L").unit)
        // Las galletas tienen un código nuevo de Vitrina.
        assertNotEquals("2001234567890", by.getValue("Galletas Club Social").code)
        assertEquals("caja", by.getValue("Galletas Club Social").unit)
        g.repo.close()
    }

    @Test
    fun celular() {
        val g = graph("pesables-cel")
        run(g, 412, 900) {
            settleUntil("las columnas") { hasTag("col-seguir") }
            shot(dir, "pesables-6-columnas-cel")
            onNodeWithTag("col-seguir").performClick()
            settleUntil("revisar") { hasTag("marcar-por-peso") }
            shot(dir, "pesables-7-revisar-cel")
            onNodeWithTag("marcar-por-peso").performClick()
            settleUntil("sin franja") { !hasTag("marcar-por-peso") }
            onNodeWithText("Terminar: crear 10", substring = false).performClick()
            settleUntil("el aviso rojo") { hasTag("codigos-bascula") }
            shot(dir, "pesables-8-codigos-cel")
            onNodeWithTag("dejarlos-asi").performClick()
            settleUntil("el resumen") { has("se venden por peso") }
            shot(dir, "pesables-9-terminar-cel")
            onNodeWithTag("poner-numero").performClick()
            settleUntil("los números") { hasTag("numeros-dados") }
        }
        // "Dejarlos así": las galletas se quedan con su código.
        assertTrue(g.repo.db.productQueries.selectActive().executeAsList().any { it.code == "2001234567890" })
        g.repo.close()
    }
}
