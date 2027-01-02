package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.LocalSeasons
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SeasonInfo
import com.vitrinapos.data.Seasons
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Temporadas en la caja: con una temporada guardada en el equipo y puesta hoy, el carrito de Vender se viste (marco,
 * ticket y talón); fuera de las fechas o con "Diseños de temporada en la caja" apagado, se ve como siempre.
 */
@OptIn(ExperimentalTestApi::class)
class TemporadasUiTest {
    private fun ComposeUiTest.settle() { repeat(5) { mainClock.advanceTimeBy(200) } }

    private fun season(key: String, fromDays: Int, toDays: Int, id: Long = 1): SeasonInfo {
        val today = Seasons.today()
        return Seasons.resolve(id, key, today.plus(fromDays, DateTimeUnit.DAY), today.plus(toDays, DateTimeUnit.DAY))
    }

    private fun graph(tag: String, list: List<SeasonInfo>, on: Boolean = true): AppGraph {
        val g = VentaRapidaColmadoTest.sample(tag)
        LocalSeasons.save(g.repo, list)
        if (!on) runBlocking { g.repo.updateSettings { it.copy(seasonDesigns = false) } }
        return g
    }

    private fun ComposeUiTest.start(g: AppGraph): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                app = a
                a.selectTab(Screen.Pos)
                val arroz = a.repo.products.value.first { it.code == VentaRapidaColmadoTest.ARROZ }
                a.addToCart(arroz)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun conTemporadaPuestaElCarritoSeViste() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(graph("temporada-puesta", listOf(season("navidad", -3, 10))))
        onNodeWithTag("carrito-temporada").assertExists()
        onNodeWithTag("temporada-ticket").assertExists()
        onNodeWithTag("temporada-talon").assertExists()
        onNodeWithTag("temporada-adorno").assertExists()
        // El botón y los atajos de siempre siguen ahí.
        onNodeWithTag("cobrar-panel").assertExists()
        onNodeWithTag("espera-boton").assertExists()
        // El negocio la apaga en Configuración → Ventas: vuelve el carrito de siempre al momento.
        runBlocking { app.repo.updateSettings { it.copy(seasonDesigns = false) } }
        settle()
        onNodeWithTag("carrito-temporada").assertDoesNotExist()
        onNodeWithTag("cobrar-panel").assertExists()
    }

    @Test
    fun fueraDeLasFechasSeVeComoSiempre() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(graph("temporada-futura", listOf(season("madres", 5, 11), season("black", -9, -2, id = 2))))
        onNodeWithTag("carrito-temporada").assertDoesNotExist()
        onNodeWithTag("temporada-talon").assertDoesNotExist()
        onNodeWithTag("cobrar-panel").assertExists()
        // Llega el día (la hora pasa con la app abierta): se pone sola; y al terminar el día de fin, se quita sola.
        app.seasonClock = Seasons.startMillis(Seasons.today().plus(5, DateTimeUnit.DAY))
        settle()
        onNodeWithTag("carrito-temporada").assertExists()
        app.seasonClock = Seasons.endMillis(Seasons.today().plus(11, DateTimeUnit.DAY))
        settle()
        onNodeWithTag("carrito-temporada").assertDoesNotExist()
    }

    @Test
    fun apagadoEnElNegocioNoSeViste() = runDesktopComposeUiTest(width = 1440, height = 900) {
        start(graph("temporada-apagada", listOf(season("navidad", -3, 10)), on = false))
        onNodeWithTag("carrito-temporada").assertDoesNotExist()
    }

    @Test
    fun enElCelularLaBarraDelCarritoTambien() = runDesktopComposeUiTest(width = 400, height = 800) {
        start(graph("temporada-cel", listOf(season("madres", 0, 6))))
        onNodeWithTag("barra-carrito").assertExists()
        // La barra es un solo botón: su temporada está adentro.
        onNodeWithTag("carrito-temporada", useUnmergedTree = true).assertExists()
        onNodeWithTag("espera-boton-cel").assertExists()
    }

    // ---------- Capturas: -Dscreenshots=carpeta ----------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) {
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(30) { sc.render(t).close(); t += 20_000_000L; Thread.sleep(15) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        for ((key, dark) in listOf("navidad" to false, "madres" to false, "navidad" to true, "independencia" to false, "black" to false, "" to false)) {
            val g = graph("temporada-shots-$key", if (key.isEmpty()) emptyList() else listOf(season(key, -2, 8).copy(message = "")))
            if (dark) runBlocking { g.repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
            val list = runBlocking { g.repo.products.first { l -> l.any { it.code == VentaRapidaColmadoTest.ARROZ } && l.any { it.name.startsWith("Aceite") } } }
            fun fill(a: AppState) {
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.clearCart(); a.selectTab(Screen.Pos)
                a.addToCart(list.first { it.code == VentaRapidaColmadoTest.ARROZ }, 2.0)
                a.addToCart(list.first { it.code == VentaRapidaColmadoTest.MENTA }, 3.0)
                a.addToCart(list.first { it.name.startsWith("Aceite") })
            }
            val name = "vender-" + key.ifEmpty { "sin-temporada" } + if (dark) "-oscuro" else ""
            shot(dir, "$name-pc", 1440, 900, 1.25f) { App(g) { a -> fill(a) } }
            if (!dark) shot(dir, "$name-cel", 411, 891, 2.625f) { App(g) { a -> fill(a) } }
        }
    }
}
