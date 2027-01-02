package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CatalogItem
import com.vitrinapos.data.ScanCreate
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Escanear y crear: las capturas de la maqueta aprobada (1: celular, del catálogo y "No está en el catálogo"; 2: la
 * computadora con el lector, el modo rápido y la lista) y el lector de códigos en la pantalla de verdad.
 *   ./gradlew :composeApp:desktopTest --tests '*EscanearShots*' -Dscreenshots=CARPETA
 */
class EscanearShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, frames: Int = 60, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(frames) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        return AppGraph(DesktopPlatform())
    }

    private fun AppState.enter(s: EscanearSample, open: String?, wedge: Boolean = false) {
        repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
        catalogApi = s.catalog
        wedgeSeen = wedge
        scanOpen = open
        selectTab(Screen.Catalog)
        open(Screen.ScanCreate)
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        // 1 · Celular: el arroz salió del catálogo Vitrina (con la lista de la sesión).
        val g1 = graph("escanear-cel")
        val s1 = EscanearSample(g1.repo).build(desktop = false)
        scene(dir, "escanear-1-catalogo-cel", 412, 820) { App(g1) { it.enter(s1, s1.arroz) } }
        // 1 · Celular: el salami no está en el catálogo (se escribe una vez, con sugerencias).
        val g2 = graph("escanear-nuevo")
        val s2 = EscanearSample(g2.repo).build(desktop = false).withSalami()
        scene(dir, "escanear-1-nuevo-cel", 412, 820) { App(g2) { it.enter(s2, s2.salami) } }
        // 2 · Computadora con lector: modo rápido y la lista para poner precios.
        val g3 = graph("escanear-pc")
        val s3 = EscanearSample(g3.repo).build(desktop = true)
        scene(dir, "escanear-2-pc", 1440, 860) { App(g3) { it.enter(s3, s3.aceite, wedge = true) } }
        // La computadora con uno que no está en el catálogo (el formulario en la tarjeta de la izquierda).
        val g4 = graph("escanear-pc-nuevo")
        val s4 = EscanearSample(g4.repo).build(desktop = true).withSalami()
        scene(dir, "escanear-2-nuevo-pc", 1440, 860) { App(g4) { it.enter(s4, s4.salami, wedge = true) } }
        // Configuración → Productos y catálogo.
        scene(dir, "escanear-3-config-pc", 1280, 760) {
            App(g4) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.open(Screen.SettingsSection("catalogo")) }
        }
    }

    /**
     * Quitar de la lista: el zafacón al final de cada fila (computadora y celular), "Quitar" en el último escaneado y el
     * aviso "Se quitó «…» · Deshacer" después de quitar uno recién creado.
     */
    @Test
    fun quitarCapturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        fun AppState.removeLater(code: String) = scope.launch {
            delay(400)
            val r = scanCreate.removeEntry(code)
            toastAction(r.message, "Deshacer") { scanCreate.undo(r) }
        }
        val g1 = graph("quitar-pc")
        val s1 = EscanearSample(g1.repo).build(desktop = true)
        scene(dir, "escanear-quitar-1-lista-pc", 1440, 860) { App(g1) { it.enter(s1, s1.aceite, wedge = true) } }
        val g2 = graph("quitar-pc-deshacer")
        val s2 = EscanearSample(g2.repo).build(desktop = true)
        scene(dir, "escanear-quitar-2-deshacer-pc", 1440, 860) { App(g2) { it.enter(s2, s2.aceite, wedge = true); it.removeLater("7460000555123") } }
        val g3 = graph("quitar-cel")
        val s3 = EscanearSample(g3.repo).build(desktop = false)
        scene(dir, "escanear-quitar-3-lista-cel", 412, 1100) { App(g3) { it.enter(s3, s3.arroz) } }
        val g4 = graph("quitar-cel-deshacer")
        val s4 = EscanearSample(g4.repo).build(desktop = false)
        scene(dir, "escanear-quitar-4-deshacer-cel", 412, 820) { App(g4) { it.enter(s4, s4.arroz); it.removeLater("7460000555123") } }
        // Uno nuevo a medio escribir: "Quitar de la lista" debajo del formulario.
        val g5 = graph("quitar-nuevo-cel")
        val s5 = EscanearSample(g5.repo).build(desktop = false).withSalami()
        scene(dir, "escanear-quitar-5-nuevo-cel", 412, 1200) { App(g5) { it.enter(s5, s5.salami) } }
    }

    /** El lector (que escribe como teclado) en la pantalla: el código sale del catálogo, el segundo suma 1 y lo escrito en un campo se quita. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun lectorEnLaPantalla() {
        val g = graph("escanear-lector")
        val s = EscanearSample(g.repo).build(desktop = false)
        g.repo.metaPut("scan.session", "")
        val code = "7501031311309"
        s.catalog.items[code] = CatalogItem(code, "Refresco Coca-Cola 20 oz", category = "Bebidas", itbis = 18.0, confirmed = 4)
        var app: AppState? = null
        ScanWedge.reset()
        ImageComposeScene(900, 1600, Density(2f)) { App(g) { a -> app = a; a.enter(s, null) } }.use { sc ->
            var t = 0L
            fun spin(n: Int) = repeat(n) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            spin(15)
            fun wedge(c: String) { var at = 1_000_000L + t / 1_000_000; c.forEach { ch -> ScanWedge.char(ch, at); at += 5 }; assertTrue(ScanWedge.enter(at)) }
            wedge(code)
            val sc1 = app!!.scanCreate
            repeat(60) { if (sc1.entries.value.isEmpty()) spin(1) }
            assertEquals("Refresco Coca-Cola 20 oz", sc1.entry(code)?.name)
            assertEquals(ScanCreate.CATALOG, sc1.entry(code)?.origin)
            assertTrue(app!!.wedgeSeen)
            spin(5)
            wedge(code)
            repeat(60) { if ((sc1.entry(code)?.stock ?: 0.0) < 2.0) spin(1) }
            assertEquals(2.0, sc1.entry(code)?.stock, "el mismo código otra vez suma 1 a Tengo")
            assertEquals(1, sc1.entries.value.size)
        }
    }
}
