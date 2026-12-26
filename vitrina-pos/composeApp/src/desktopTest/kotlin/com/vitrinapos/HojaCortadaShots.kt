package com.vitrinapos

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.Roles
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test

/**
 * Capturas de "Vender rápido" en un celular (oscuro): con la barra de estado, la barra de gestos y el teclado pintados
 * encima, como se ven en el teléfono. -Dscreenshots=carpeta
 */
class HojaCortadaShots {
    private val statusDp = 24
    private val gestureDp = 24
    private val keyboardDp = 270

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, d: Float, keyboard: Boolean, content: @Composable () -> Unit) {
        val pw = (w * d).toInt(); val ph = (h * d).toInt()
        val img = ImageComposeScene(pw, ph, Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(20) }
            sc.render(t)
        }
        // Lo que el sistema pinta encima de la app.
        val s = Surface.makeRasterN32Premul(pw, ph)
        val c = s.canvas
        c.drawImage(img, 0f, 0f)
        c.drawRect(Rect.makeXYWH(0f, 0f, pw.toFloat(), statusDp * d), Paint().apply { color = 0x66000000 })
        if (keyboard) {
            val top = ph - (keyboardDp + gestureDp) * d
            c.drawRect(Rect.makeXYWH(0f, top, pw.toFloat(), ph - top), Paint().apply { color = 0xF0303438.toInt() })
            val key = Paint().apply { color = 0xFF4A4F55.toInt() }
            for (row in 0 until 4) for (col in 0 until 10) {
                val kw = pw / 10f
                c.drawRRect(RRect.makeXYWH(col * kw + 3 * d, top + 12 * d + row * 58 * d, kw - 6 * d, 48 * d, 6 * d), key)
            }
        }
        c.drawRect(Rect.makeXYWH(0f, ph - gestureDp * d, pw.toFloat(), gestureDp * d), Paint().apply { color = 0x33000000 })
        c.drawRRect(RRect.makeXYWH(pw / 2f - 54 * d, ph - gestureDp * d / 2 - 2.5f * d, 108 * d, 5 * d, 2.5f * d), Paint().apply { color = 0xFFE0E0E0.toInt() })
        File(dir, "$name.png").writeBytes(s.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val prefix = "hoja"
        val g = VentaRapidaColmadoTest.sample("hoja-cortada")
        kotlinx.coroutines.runBlocking { g.repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
        val menta = kotlinx.coroutines.runBlocking { g.repo.products.first { l -> l.any { it.code == VentaRapidaColmadoTest.MENTA } } }
            .first { it.code == VentaRapidaColmadoTest.MENTA }.id
        for ((size, dims) in listOf("360x640" to Triple(360, 640, 3f), "411x891" to Triple(411, 891, 2.625f))) for (kb in listOf(false, true)) {
            shot(dir, "$prefix-$size" + if (kb) "-teclado" else "", dims.first, dims.second, dims.third, kb) {
                // Lo mismo que se pinta encima: la hoja se corre para que nada la tape.
                val insets = com.vitrinapos.ui.components.SheetInsets(WindowInsets(top = statusDp.dp), WindowInsets(bottom = gestureDp.dp),
                    WindowInsets(bottom = if (kb) (keyboardDp + gestureDp).dp else 0.dp))
                CompositionLocalProvider(com.vitrinapos.ui.components.LocalSheetInsets provides insets) {
                    App(g) { a ->
                        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                        a.selectTab(Screen.Pos); a.packPicker = menta
                    }
                }
            }
        }
    }
}
