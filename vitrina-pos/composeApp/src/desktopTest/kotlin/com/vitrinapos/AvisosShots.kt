package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.Roles
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** Capturas de los avisos nuevos (celular oscuro y computadora). -Dscreenshots=carpeta */
class AvisosShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, d: Float, frames: Int = 30, content: @Composable () -> Unit) {
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(frames) { sc.render(t).close(); t += 20_000_000L; Thread.sleep(15) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = VentaRapidaColmadoTest.sample("avisos-shots")
        runBlocking { g.repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
        val list = runBlocking { g.repo.products.first { l -> l.any { it.code == VentaRapidaColmadoTest.ARROZ } } }
        val arroz = list.first { it.code == VentaRapidaColmadoTest.ARROZ }
        val menta = list.first { it.code == VentaRapidaColmadoTest.MENTA }
        fun admin(a: AppState) { a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN } }
        for ((suffix, dims) in listOf("cel" to Triple(411, 891, 2.625f), "pc" to Triple(1280, 800, 1.5f))) {
            val (w, h, d) = dims
            // Vender: agregar no avisa; la barra del carrito brilla (captura a mitad del brillo).
            shot(dir, "vender-agregado-$suffix", w, h, d, frames = 8) {
                App(g) { a -> admin(a); a.clearCart(); a.selectTab(Screen.Pos); a.cartSeenCount = 0.0; a.addToCart(menta, 3.0); a.addToCart(arroz) }
            }
            // Vender: un problema sale arriba, en rojo.
            shot(dir, "vender-error-$suffix", w, h, d) {
                App(g) { a -> admin(a); a.clearCart(); a.selectTab(Screen.Pos); a.addToCart(arroz); a.addToCart(arroz, 60.0) }
            }
            // Otra pantalla: "Producto guardado" arriba, pequeño.
            shot(dir, "guardado-$suffix", w, h, d) {
                App(g) { a -> admin(a); a.clearCart(); a.selectTab(Screen.Catalog); a.toast("Producto guardado") }
            }
            // Con Deshacer.
            shot(dir, "deshacer-$suffix", w, h, d) {
                App(g) { a -> admin(a); a.clearCart(); a.selectTab(Screen.Catalog); a.toastAction("Se quitó Galletas Club Social", "Deshacer") {} }
            }
        }
    }
}
