package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: Vender en el celular (cuadrícula y lista) con productos en el carrito, en oscuro. */
class PosTileShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("tiles").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Bladi Tech", onboarded = true, currencySymbol = "\$RD", themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK, requireCash = false))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            listOf(Triple("Audífonos Bluetooth Pro", "AUD-210", 120_000L), Triple("Bocina portátil mini", "AUD-305", 110_000L), Triple("Cable Lightning 1 m", "CBL-001", 30_000L),
                Triple("Cable USB-C a USB-C 1 m", "CBL-002", 30_000L), Triple("Cargador de carro doble USB", "CRG-110", 60_000L), Triple("Cargador USB-C 20 W", "CRG-020", 85_000L))
                .forEach { (n, c, p) -> repo.saveProduct(ProductDraft(null, n, c, null, null, p / 3, p, 8.0, 1.0, "und", true, true, null, "")) }
            repo.products.first { it.size >= 6 }
        }
        // El carrito con el zafacón rojo: en la computadora (al lado) y en el celular (Cobrar), claro y oscuro.
        for ((name, w, h, dark) in listOf(Quad("carrito-pc", 1280, 800, false), Quad("cobrar-cel", 412, 880, true), Quad("cobrar-cel-claro", 412, 880, false))) {
            runBlocking { repo.updateSettings { it.copy(posView = "GRID", themeMode = if (dark) com.vitrinapos.ui.theme.ThemeModes.DARK else com.vitrinapos.ui.theme.ThemeModes.LIGHT) } }
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    val ps = app.repo.products.value
                    app.addToCart(ps.first { it.code == "AUD-210" }); app.addToCart(ps.first { it.code == "AUD-305" }); app.addToCart(ps.first { it.code == "CBL-002" }, 2.0)
                    app.selectTab(Screen.Pos)
                    if (w < 600) app.open(Screen.Checkout)
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        runBlocking { repo.updateSettings { it.copy(themeMode = com.vitrinapos.ui.theme.ThemeModes.DARK) } }
        for (view in listOf("GRID", "LIST")) {
            runBlocking { repo.updateSettings { it.copy(posView = view) } }
            ImageComposeScene(412 * 2, 880 * 2, Density(2f)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    val ps = app.repo.products.value
                    app.addToCart(ps.first { it.code == "AUD-210" }); app.addToCart(ps.first { it.code == "AUD-305" })
                    app.selectTab(Screen.Pos)
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "vender-$view.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}

private data class Quad(val a: String, val b: Int, val c: Int, val d: Boolean)
