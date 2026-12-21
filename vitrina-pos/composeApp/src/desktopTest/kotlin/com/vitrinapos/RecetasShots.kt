package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RecipeLineIn
import com.vitrinapos.data.Recipes
import com.vitrinapos.data.produce
import com.vitrinapos.data.saveRecipe
import com.vitrinapos.ui.screens.ProductionPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Recetas y producción (la maqueta aprobada), en la computadora (1440×900) y el celular (412): la receta del pan sobao en
 * la ficha del producto y la pantalla Producción con "Producir · Pan sobao" abierto (5 tandas, la mantequilla por acabarse).
 *   ./gradlew :composeApp:desktopTest --tests '*RecetasShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class RecetasShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                setup(app)
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val b = RecetasUiTest.bakery("recetas-shots")
        val g = b.g
        val r = g.repo
        // El día de la maqueta: pan sobao (Ramón), pan de agua (Ramón) y bizcocho de vainilla (Marta); 388 vendidos y 12 de merma.
        runBlocking {
            suspend fun item(n: String, cost: Long, price: Long, unit: String, stock: Double) =
                r.saveProduct(ProductDraft(null, n, "", null, null, cost, price, stock, 0.0, unit, true, true, null, ""))
            suspend fun stock(id: Long, q: Double) = r.adjustStock(id, q, "Conteo")
            stock(b.harina, 300.0); stock(b.mantequilla, 12.0); stock(b.levadura, 104.0); stock(b.azucar, 35.0); stock(b.sal, 300.0)
            val huevos = item("Huevos", 800, 1_000, "und", 120.0)
            val panAgua = item("Pan de agua francés", 0, 1_000, "und", 0.0)
            val bizcocho = item("Bizcocho de vainilla", 0, 6_000, "und", 0.0)
            r.saveRecipe(panAgua, Recipes.BATCH, 40.0, "panes", 90, listOf(RecipeLineIn(b.harina, 8.0, "lb"), RecipeLineIn(b.levadura, 4.0, "oz"), RecipeLineIn(b.sal, 8.0, "oz")), "Gas y luz (aprox.)", 2_500)
            r.saveRecipe(bizcocho, Recipes.BATCH, 12.0, "porciones", 60, listOf(RecipeLineIn(b.harina, 2.0, "lb"), RecipeLineIn(b.azucar, 1.0, "lb"), RecipeLineIn(huevos, 8.0)), "", 0)
            r.produce(b.pan, 5.0, "Ramón")
            r.produce(panAgua, 5.0, "Ramón")
            r.produce(bizcocho, 5.0, "Marta")
            suspend fun p(id: Long) = r.productById(id)!!
            r.recordSale(listOf(CartLine.of(p(b.pan), 188.0), CartLine.of(p(panAgua), 160.0), CartLine.of(p(bizcocho), 40.0)), null, 0, PaymentMethods.CASH, 10_000_000, null)
            r.stockLoss(b.pan, 12.0, "Vencido", "Pan de ayer")
        }
        val shots = listOf<Triple<String, (AppState) -> Unit, () -> Unit>>(
            Triple("7a-receta-del-producto", { a -> a.selectTab(Screen.Catalog); a.open(Screen.ProductForm(b.pan)) }, {}),
            Triple("7b-producir", { a -> a.selectTab(Screen.Catalog); a.open(Screen.Production(b.pan)) }, { ProductionPreview.batches = "5"; ProductionPreview.madeBy = "Ramón" }),
            Triple("7c-produccion-de-hoy", { a -> a.selectTab(Screen.Catalog); a.open(Screen.Production()) }, {}),
        )
        val guideNames = mapOf(
            "7a-receta-del-producto-pc" to "recetas-receta-pc", "7b-producir-pc" to "recetas-producir-pc",
            "7c-produccion-de-hoy-cel" to "recetas-produccion-celular",
        )
        try {
            for ((name, setup, pre) in shots) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                ProductionPreview.reset(); pre()
                val h = when {
                    name.startsWith("7a") && suffix == "pc" -> 1500
                    name.startsWith("7a") -> 2900
                    name.startsWith("7b") && suffix == "cel" -> 1000
                    else -> size.second
                }
                if (dir != null) shot(g, size.first, h, if (suffix == "pc") 1.4f else 2f, setup) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["$name-$suffix"]
                if (guia != null && gn != null) { ProductionPreview.reset(); pre(); shot(g, size.first, h, 1f, setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            if (dir != null) {
                runBlocking { r.updateSettings { it.copy(themeMode = "DARK") } }
                ProductionPreview.reset(); ProductionPreview.batches = "5"; ProductionPreview.madeBy = "Ramón"
                shot(g, 412, 1000, 2f, { a -> a.selectTab(Screen.Catalog); a.open(Screen.Production(b.pan)) }) { img -> File(dir, "7b-producir-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            ProductionPreview.reset()
            g.repo.close()
        }
    }
}
