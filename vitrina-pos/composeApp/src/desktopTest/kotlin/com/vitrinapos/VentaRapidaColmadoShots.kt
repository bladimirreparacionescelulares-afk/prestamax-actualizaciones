package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.components.CategoryPickerDialog
import com.vitrinapos.ui.components.PickItem
import com.vitrinapos.ui.components.UnitPickerDialog
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Capturas del colmado (computadora y celular): la categoría con buscador, "¿Cómo lo vendes?", vender 20 mentas y "20*"
 * en Vender. Solo con -Dscreenshots=CARPETA.
 */
class VentaRapidaColmadoShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    /** La app con [setup] y, encima, la ventana [over] (con la app de la pantalla). */
    @Composable
    private fun appWith(g: AppGraph, setup: (AppState) -> Unit, over: (@Composable (AppState) -> Unit)? = null) {
        var holder by remember { mutableStateOf<AppState?>(null) }
        Box {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(a); holder = a }
            val a = holder
            if (over != null && a != null) CompositionLocalProvider(LocalAppState provides a) { VitrinaTheme(false) { over(a) } }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = VentaRapidaColmadoTest.sample("colmado-shots")
        val r = g.repo
        val menta = r.products.value.first { it.code == VentaRapidaColmadoTest.MENTA }
        val counts = r.products.value.groupingBy { it.categoryId }.eachCount()
        val items = r.categories.value.map { PickItem(it.id.toString(), it.name, counts[it.id] ?: 0) }
        val dulces = r.categories.value.first { it.name.startsWith("Galletas,") }.id.toString()
        fun form(a: AppState) { a.selectTab(Screen.Catalog); a.open(Screen.ProductForm()) }
        for ((suffix, w, h) in listOf(Triple("pc", 1280, 800), Triple("cel", 412, 860))) {
            scene(dir, "categoria-$suffix", w, h) {
                appWith(g, ::form) { CategoryPickerDialog(items, dulces, {}, {}, {}, initialQuery = if (suffix == "pc") "gal" else "") }
            }
            scene(dir, "unidad-$suffix", w, h) { appWith(g, ::form) { UnitPickerDialog("funda", {}, {}) } }
            scene(dir, "vender20-$suffix", w, h) {
                appWith(g, { a -> a.clearCart(); a.selectTab(Screen.Pos); a.packPickerQty = 20.0; a.packPicker = menta.id })
            }
            scene(dir, "multiplicador-$suffix", w, h) {
                appWith(g, { a -> a.clearCart(); a.sellTimes = 20; a.selectTab(Screen.Pos) })
            }
            scene(dir, "ficha-$suffix", w, if (suffix == "pc") 1700 else 2000) { appWith(g, { a -> a.selectTab(Screen.Catalog); a.open(Screen.ProductForm(menta.id)) }) }
        }
    }
}
