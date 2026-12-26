package com.vitrinapos

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.LocalSeasons
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Seasons
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * El mouse encima de "Cobrar" (computadora, sobre todo en la Mac): no debe salir un rectángulo más oscuro adentro del botón
 * redondo (se veía con el diseño de Navidad). Si el botón cambia al pasar el mouse, cambia parejo, siguiendo su forma.
 * Se revisa con cada diseño de temporada y sin temporada, en claro y oscuro. Capturas (antes y con el mouse encima):
 *   ./gradlew :composeApp:desktopTest --tests '*HoverCobrar*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class HoverCobrarTest {
    private fun ComposeUiTest.settle(n: Int = 8) { repeat(n) { mainClock.advanceTimeBy(100) } }

    private fun graph(tag: String, key: String, dark: Boolean): AppGraph {
        val g = VentaRapidaColmadoTest.sample(tag)
        val today = Seasons.today()
        LocalSeasons.save(g.repo, if (key.isEmpty()) emptyList() else listOf(Seasons.resolve(1, key, today.plus(-2, DateTimeUnit.DAY), today.plus(8, DateTimeUnit.DAY)).copy(message = "")))
        if (dark) runBlocking { g.repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
        return g
    }

    private fun luma(pm: PixelMap, x: Int, y: Int): Float = pm[x, y].let { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue } * 255f

    /** Cuánto cambia (en promedio, de 0 a 255) un recuadro del botón al pasar el mouse. */
    private fun change(a: PixelMap, b: PixelMap, x0: Float, x1: Float, y0: Float, y1: Float): Float {
        var sum = 0f; var n = 0
        for (x in (a.width * x0).toInt() until (a.width * x1).toInt()) for (y in (a.height * y0).toInt() until (a.height * y1).toInt()) {
            sum += luma(b, x, y) - luma(a, x, y); n++
        }
        return if (n == 0) 0f else sum / n
    }

    private fun save(img: ImageBitmap, name: String) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        File(dir, "$name.png").writeBytes(Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun check(key: String, dark: Boolean) = runDesktopComposeUiTest(width = 1440, height = 900) {
        val name = "cobrar-" + key.ifEmpty { "sin-temporada" } + if (dark) "-oscuro" else ""
        val g = graph("hover-$name", key, dark)
        val list = runBlocking { g.repo.products.first { l -> l.any { it.code == VentaRapidaColmadoTest.ARROZ } } }
        ScanWedge.reset(); TypingFocus.reset()
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.Pos)
                a.addToCart(list.first { it.code == VentaRapidaColmadoTest.ARROZ }, 3.0)
            }
        }
        settle(20)
        val button = onNodeWithTag("cobrar-panel")
        val zone = if (key.isEmpty()) button else onNodeWithTag("carrito-temporada")
        val before = button.captureToImage()
        save(zone.captureToImage(), "$name-quieto")
        button.performMouseInput { enter(center); moveTo(center) }
        settle(12)
        val after = button.captureToImage()
        save(zone.captureToImage(), "$name-encima")
        val a = before.toPixelMap(); val b = after.toPixelMap()
        // El centro del botón contra las orillas de adentro (los lados y la última línea de abajo, sin las esquinas redondas).
        // La sombra que el botón levanta con el mouse encima, recortada por su forma, se ve justo ahí: más oscura que el
        // centro (en la Mac se ve como un rectángulo oscuro adentro del botón).
        val px = 1f / b.height
        val center = change(a, b, 0.35f, 0.65f, 0.35f, 0.65f)
        val sides = (change(a, b, 0.08f, 0.14f, 0.3f, 0.7f) + change(a, b, 0.86f, 0.92f, 0.3f, 0.7f)) / 2
        val bottom = change(a, b, 0.3f, 0.7f, 1f - px, 1f)
        println("Mouse encima de Cobrar · $name: centro ${"%.1f".format(center)}, lados ${"%.1f".format(sides)}, abajo ${"%.1f".format(bottom)}")
        assertTrue(abs(center - sides) < 4f && abs(sides - bottom) < 4f,
            "$name: el sombreado no es parejo (centro $center, lados $sides, abajo $bottom): se ve una sombra adentro del botón")
        assertTrue(abs(center) < 14f, "$name: el botón cambia demasiado con el mouse encima ($center)")
        g.repo.close()
    }

    @Test fun sinTemporada() { check("", false); check("", true) }
    @Test fun navidad() { check("navidad", false); check("navidad", true) }
    /** Todos los diseños de temporada (los que trae la app), en claro. */
    @Test fun otrasTemporadas() { Seasons.TEMPLATES.map { it.key }.filter { it != "navidad" }.forEach { check(it, false) } }
}
