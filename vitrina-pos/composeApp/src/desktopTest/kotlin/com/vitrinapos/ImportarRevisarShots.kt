package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ImportReview
import com.vitrinapos.data.ImportReview.Cell
import com.vitrinapos.data.ImportReview.Field
import com.vitrinapos.data.ImportReview.Kind
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductImport
import com.vitrinapos.data.Sheets
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Importar productos, paso 3 "Revisar y corregir" en la computadora: un Excel de verdad, lo corregido es lo que entra,
 * lo quitado no, lo que no tiene precio no se crea y se deshace todo; y las capturas (computadora y celular).
 *   ./gradlew :composeApp:desktopTest --tests '*ImportarRevisarShots*' -Dscreenshots=CARPETA
 */
class ImportarRevisarShots {
    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        return AppGraph(DesktopPlatform())
    }

    /** El archivo de la maqueta: 6 filas a la vista y otras 142 de relleno (148 en total). */
    private fun excel(): ByteArray {
        val rows = mutableListOf(
            listOf("Código", "Descripción", "Categoría", "Costo", "Precio", "Cant."),
            listOf("8806094936", "Cargador Samsung 25 W", "Cargadores", "450", "850", "10"),
            listOf("CBL-020", "Cable USB-C 2 m trenzado", "Cables", "120", "", "25"),
            listOf("FND-054", "Funda silicona A54", "Fundas", "110", "325", "12"),
            listOf("MIC-150", "Mica cristal iPhone 15", "Micas", "35", "250", "40"),
            listOf("6925281969", "Audífonos JBL Tune 520", "Audio", "2100", "1900", "3"),
            listOf("MEM-064", "Memoria SD 64 GB Kingston", "Memorias", "380", "650", "8"),
        )
        val kinds = listOf("Funda", "Cable", "Mica", "Cargador", "Audífonos", "Soporte")
        for (i in 1..142) {
            val k = kinds[i % kinds.size]
            rows += listOf("X-%03d".format(i), "$k modelo $i", k + "s", "${50 + i}", if (i % 70 == 0) "" else "${120 + i * 2}", "${i % 12 + 1}")
        }
        return Sheets.writeXlsx(listOf("Productos" to rows), numeric = setOf(3, 4, 5))
    }

    private fun AppGraph.seed() = runBlocking {
        repo.saveSettings(com.vitrinapos.data.BusinessType.PHONES.apply(repo.settings.value.copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
            taxName = "ITBIS", taxRate = 18.0, pricesIncludeTax = true, requireCash = false)))
        repo.metaPut("deviceName", "Caja 1")
        repo.saveUser(null, "Bladimir Sánchez", "2468", com.vitrinapos.data.Roles.ADMIN, true)
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
        val fundas = repo.saveCategory(null, "Fundas", 0xFF607D8B)
        repo.saveCategory(null, "Cargadores", 0xFF607D8B)
        repo.saveProduct(ProductDraft(null, "Funda silicona A54", "FND-054", fundas, null, 10_000, 30_000, 5.0, 0.0, "und", true, true, null, ""))
        for (i in 1..23) repo.saveProduct(ProductDraft(null, "${listOf("Funda", "Cable", "Mica", "Cargador", "Audífonos", "Soporte")[i % 6]} modelo $i", "X-%03d".format(i), null, null, 5_000L + i * 100, 12_000L + i * 200, 3.0, 0.0, "und", true, true, null, ""))
    }

    @Test
    fun revisarCorregirYTerminarConUnExcel(): Unit = runBlocking {
        val g = graph("importar-revisar")
        g.seed()
        val repo = g.repo
        val rows = Sheets.read("mercancia-diciembre.xlsx", excel())
        assertEquals(149, rows.size)
        val map = ProductImport.guess(rows[0])
        val products = repo.db.productQueries.selectActive().executeAsList()
        val view = ProductImport.preview(rows, map, true, products, ImportPolicy.ADD_STOCK, "RD$")
        val lines = ImportReview.lines(view)
        val ctx = ImportReview.Ctx(products, ImportPolicy.ADD_STOCK, categoryNames = repo.db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name })
        val byRow = lines.associateBy { it.row }
        var edits = emptyMap<Cell, String>()
        val removed = HashSet<Int>()
        var c = ImportReview.counts(ImportReview.evaluate(lines, edits, removed, ctx))
        assertEquals(148, c.rows); assertEquals(3, c.noPrice); assertEquals(24, c.update + c.same); assertEquals(121, c.new); assertEquals(1, c.below)
        // Se pone el precio del cable, se corrige la mica, se quita la memoria y los otros 2 sin precio quedan así.
        edits = ImportReview.put(edits, byRow.getValue(3), Field.PRICE, "275")
        edits = ImportReview.put(edits, byRow.getValue(5), Field.PRICE, "199")
        removed += 7
        val evals = ImportReview.evaluate(lines, edits, removed, ctx)
        c = ImportReview.counts(evals)
        assertEquals(2, c.noPrice); assertEquals(121, c.new); assertEquals(1, c.removed)
        val items = ImportReview.toImport(evals)
        assertTrue(items.none { it.code == "MEM-064" })
        val r = repo.importProducts("Excel (.xlsx)", ImportPolicy.ADD_STOCK, items)
        assertEquals(121, r.created); assertEquals(24, r.updated)
        assertEquals(27_500, repo.productForCode("CBL-020", repo.db.productQueries.selectActive().executeAsList())!!.price)
        assertEquals(19_900, repo.productForCode("MIC-150", repo.db.productQueries.selectActive().executeAsList())!!.price)
        assertNull(repo.db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "MEM-064" })
        // Los que no tenían precio (y no se les puso) no se crean.
        assertTrue(evals.filterNotNull().filter { it.kind == Kind.NO_PRICE }.all { e -> repo.db.productQueries.selectActive().executeAsList().none { it.code == e.item!!.code } })
        // Deshacer toda la importación.
        repo.undoImport(r.batch)
        assertNull(repo.db.productQueries.selectActive().executeAsList().firstOrNull { it.code == "CBL-020" })
        assertEquals(30_000, repo.db.productQueries.selectActive().executeAsList().first { it.code == "FND-054" }.price)
        repo.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File?, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        }

    private fun AppState.enter(bytes: ByteArray) {
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
        pendingImport = bytes
        selectTab(Screen.Catalog)
        open(Screen.ImportProducts)
    }

    /** Las capturas (con -Dscreenshots); sin carpeta igual se pinta, para ver que nada se rompe. */
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val file = excel()
        val g1 = graph("importar-pc"); g1.seed()
        scene(dir, "importar-1-revisar-pc", 1440, 900) { App(g1) { it.enter(file) } }
        // Windows sin pantalla completa (1366 × 768 menos la barra de tareas).
        val g2 = graph("importar-pc-chica"); g2.seed()
        scene(dir, "importar-2-revisar-pc-1366", 1366, 700) { App(g2) { it.enter(file) } }
        val g3 = graph("importar-cel"); g3.seed()
        scene(dir, "importar-3-revisar-cel", 412, 900) { App(g3) { it.enter(file) } }
    }
}
