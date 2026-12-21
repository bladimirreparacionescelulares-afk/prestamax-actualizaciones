package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.ui.screens.ReportTab
import com.vitrinapos.ui.screens.ReportsPreview
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test

/**
 * Reportes de súper (la maqueta aprobada), en la computadora (1440 de ancho) y el celular (412): el Resumen con la hora
 * pico, por cajero y por categoría, cada pestaña y "No se mueven".
 *   ./gradlew :composeApp:desktopTest --tests '*ReportesSuperShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class ReportesSuperShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: com.vitrinapos.data.AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == com.vitrinapos.data.Roles.ADMIN }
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
        val sh = ReportesSuperUiTest.shop("reportes-super-shots", scale = 3)
        val g = sh.g
        // nombre, pestaña, alto en la computadora, alto en el celular (0 = no se toma).
        val shots = listOf(
            Triple("5a-reportes-hora-cajero-categoria", ReportTab.SUMMARY, 1000 to 2300),
            Triple("5b-productos-que-no-se-mueven", ReportTab.STALE, 900 to 1300),
            Triple("5c-por-hora", ReportTab.HOURS, 1250 to 1900),
            Triple("5d-por-cajero", ReportTab.CASHIERS, 900 to 1100),
            Triple("5e-por-categoria", ReportTab.CATEGORIES, 900 to 1200),
        )
        val guideNames = mapOf("5a-reportes-hora-cajero-categoria-pc" to "reportes-super-resumen-pc",
            "5b-productos-que-no-se-mueven-pc" to "reportes-no-se-mueven-pc", "5d-por-cajero-pc" to "reportes-por-cajero-pc")
        try {
            for ((name, tab, heights) in shots) for ((suffix, w, h) in listOf(Triple("pc", 1440, heights.first), Triple("cel", 412, heights.second))) {
                val setup: (AppState) -> Unit = { a -> ReportsPreview.tab = tab; if (suffix == "pc") a.selectTab(Screen.Reports) else { a.selectTab(Screen.More); a.open(Screen.Reports) } }
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, setup) { img -> File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                val gn = guideNames["$name-$suffix"]
                if (guia != null && gn != null) shot(g, w, if (suffix == "cel") minOf(h, 1700) else h, 1f, setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                }
            }
            if (dir != null) {
                kotlinx.coroutines.runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                shot(g, 412, 2300, 2f, { a -> ReportsPreview.tab = ReportTab.SUMMARY; a.selectTab(Screen.More); a.open(Screen.Reports) }) { img ->
                    File(dir, "5a-reportes-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        } finally {
            ReportsPreview.tab = ReportTab.SUMMARY
            g.repo.close()
        }
    }
}
