package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.components.LocalSheetInsets
import com.vitrinapos.ui.components.SheetInsets
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test

/**
 * Capturas en un celular (360 × 640) de "Guardando…" arriba y de las hojas de abajo (pesar, seguro, depositar), con la
 * barra de estado, la barra de gestos y el teclado pintados encima. -Dscreenshots=carpeta
 */
class GuardandoHojasShots {
    private val statusDp = 24
    private val gestureDp = 24
    private val keyboardDp = 270

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, keyboard: Boolean, at: Int = 5, before: () -> Unit = {}, content: @Composable () -> Unit) {
        val w = 360; val h = 640; val d = 2f
        val pw = (w * d).toInt(); val ph = (h * d).toInt()
        val insets = SheetInsets(WindowInsets(top = statusDp.dp), WindowInsets(bottom = gestureDp.dp), WindowInsets(bottom = if (keyboard) (keyboardDp + gestureDp).dp else 0.dp))
        val img = ImageComposeScene(pw, ph, Density(d)) { CompositionLocalProvider(LocalSheetInsets provides insets) { content() } }.use { sc ->
            var t = 0L
            repeat(60) { i -> if (i == at) before(); sc.render(t); t += 50_000_000L; Thread.sleep(25) }
            sc.render(t)
        }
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

    private fun sheet(st: AppState, content: @Composable () -> Unit): @Composable () -> Unit = {
        CompositionLocalProvider(LocalAppState provides st) {
            com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = VentaRapidaColmadoTest.sample("guardando-hojas")
        runBlocking {
            g.repo.saveInsurer(null, "ARS Humano", "101-00000-0", 70, 45, "FAR-1", "https://portal.ejemplo.com", true, true)
            g.repo.saveInsurer(null, "SENASA", "", 80, 60, "", "", false, true)
            g.repo.saveBankAccount(null, com.vitrinapos.data.Banks.BANK, "Banco Popular", com.vitrinapos.data.Banks.CHECKING, "4521", 0, true, true)
            g.repo.openCashSession(500_000)
        }
        var app: AppState? = null
        fun app(act: (AppState) -> Unit): @Composable () -> Unit = {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                app = a; act(a)
            }
        }
        val arroz = { a: AppState -> a.repo.products.value.first { it.code == VentaRapidaColmadoTest.ARROZ } }
        // Vender con algo en el carrito: "Guardando…" arriba, la barra del carrito libre.
        shot(dir, "guardando-vender", false, before = { app?.repo?.working?.value = 1 }, content = app { a ->
            a.selectTab(Screen.Pos); a.addTimes(arroz(a), 2)
        })
        // Con un aviso a la vista: "Guardando…" va debajo.
        shot(dir, "guardando-con-aviso", false, at = 40, before = { app?.toast("Producto guardado"); app?.repo?.working?.value = 1 }, content = app { a ->
            a.repo.working.value = 0; a.selectTab(Screen.Catalog)
        })
        val jamon = g.repo.products.value.first { it.code == "JAM-1" }.id
        shot(dir, "hoja-pesar", false, content = app { a -> a.repo.working.value = 0; a.selectTab(Screen.Pos); a.weighing = jamon })
        val st = AppState(g, kotlinx.coroutines.MainScope())
        shot(dir, "hoja-seguro", false, content = sheet(st) { com.vitrinapos.ui.screens.InsuranceSheet(120_000) {} })
        shot(dir, "hoja-seguro-teclado", true, content = sheet(st) { com.vitrinapos.ui.screens.InsuranceSheet(120_000) {} })
        shot(dir, "hoja-depositar-teclado", true, content = sheet(st) { com.vitrinapos.ui.screens.DepositCashDialog(onDismiss = {}, onDone = {}) })
        shot(dir, "hoja-controlado", false, content = sheet(st) { com.vitrinapos.ui.screens.ControlledSheet("Clonazepam 2 mg · 1 und") {} })
    }
}
