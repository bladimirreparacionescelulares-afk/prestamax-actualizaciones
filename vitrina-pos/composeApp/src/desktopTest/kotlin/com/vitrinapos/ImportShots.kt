package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: importar (revisar y columnas) y exportar productos. */
class ImportShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("impshots").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Colmado Ana", onboarded = true, modTaller = false, currencySymbol = "RD$"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.saveProduct(ProductDraft(null, "Refresco Coca-Cola 20 oz", "7501031311309", null, null, 2800, 4000, 20.0, 12.0, "und", true, true, null, ""))
            repo.saveProduct(ProductDraft(null, "Leche Rica 1 L", "7460101100011", null, null, 6000, 7500, 30.0, 10.0, "und", true, true, null, ""))
            repo.products.first { it.size >= 2 }
        }
        val rows = mutableListOf(
            listOf("Código", "Descripción", "Costo", "Precio", "Cant.", "Unid. por paquete", "Categoría"),
            listOf("7460170303012", "Menta Halls funda", "180.00", "3.00", "1200", "300", "Dulces"),
            listOf("7501031311309", "Refresco Coca-Cola 20 oz", "28.00", "45.00", "96", "24", "Bebidas"),
            listOf("7460115100017", "Arroz Campo 1 lb", "29.50", "38.00", "250", "", "Granos"),
            listOf("", "Salami Induveca", "95.00", "", "40", "", "Embutidos"),
            listOf("7460170303012", "Menta Halls", "0.60", "3.00", "50", "", "Dulces"),
            listOf("7460101100011", "Leche Rica 1 L", "60.00", "75.00", "", "", "Lácteos"),
        )
        val names = listOf("Aceite Crisol 1 L", "Azúcar Crema 2 lb", "Habichuelas rojas La Famosa", "Salsa de tomate Victorina", "Café Santo Domingo 1 lb", "Galletas Club Social", "Jabón Cuaba", "Papel higiénico Scott 4 rollos")
        names.forEachIndexed { i, n -> rows += listOf("74600${10000 + i}", n, "${40 + i * 7}.00", "${55 + i * 9}.00", "${24 + i * 6}", "", if (i % 2 == 0) "Despensa" else "Limpieza") }
        val xlsx = Sheets.writeXlsx(listOf("Productos" to rows), numeric = setOf(2, 3, 4, 5))
        fun user(app: AppState) { app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first() }
        scene(dir, "revisar-pc", 1440, 900) { App(g) { app -> user(app); app.pendingImport = xlsx; app.open(Screen.ImportProducts) } }
        scene(dir, "revisar-cel", 412, 880) { App(g) { app -> user(app); app.pendingImport = xlsx; app.open(Screen.ImportProducts) } }
        // Un archivo con una columna que no se reconoce: se elige a mano.
        val odd = rows.map { it.take(5) + listOf(if (it === rows[0]) "Ubicación" else "Pasillo 3") }
        val txt = Sheets.writeText(odd, '\t')
        scene(dir, "columnas-pc", 1280, 820) { App(g) { app -> user(app); app.pendingImport = txt; app.open(Screen.ImportProducts) } }
        scene(dir, "exportar-pc", 1280, 820) { App(g) { app -> user(app); app.open(Screen.ExportProducts) } }
    }
}
