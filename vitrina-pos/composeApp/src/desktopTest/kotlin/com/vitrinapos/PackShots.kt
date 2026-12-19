package com.vitrinapos

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: presentaciones y ofertas por cantidad (ficha, vender rápido, carrito). */
class PackShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("packshots").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var menta = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Colmado Ana", onboarded = true, modTaller = false, currencySymbol = "RD$"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(0)
            menta = repo.saveProduct(ProductDraft(null, "Menta Halls", "MEN-1", null, null, 60, 300, 1245.0, 100.0, "und", true, true, null, "", packs = listOf(
                Pack(qty = 2.0, price = 500, deal = true), Pack(qty = 4.0, price = 1000, deal = true),
                Pack(name = "Funda", qty = 300.0, price = 25_000, code = "7460170303012"))))
            repo.saveProduct(ProductDraft(null, "Refresco Coca-Cola 20 oz", "7501031311309", null, null, 2800, 4500, 96.0, 12.0, "und", true, true, null, "", packs = listOf(
                Pack(name = "Paquete", qty = 24.0, price = 100_000, code = "7501031311316"))))
            repo.saveProduct(ProductDraft(null, "Arroz Campo 1 lb", "7460115100017", null, null, 2950, 3800, 250.0, 20.0, "und", true, true, null, ""))
            repo.products.first { it.size >= 3 }
        }
        fun user(app: AppState) { app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first() }
        scene(dir, "ficha-pc", 1280, 1500) { App(g) { user(it); it.open(Screen.ProductForm(menta)) } }
        scene(dir, "ficha-cel", 412, 1500) { App(g) { user(it); it.open(Screen.ProductForm(menta)) } }
        scene(dir, "carrito-pc", 1280, 800) {
            App(g) { app ->
                user(app)
                val p = app.repo.products.value.first { it.id == menta }
                app.addToCart(p, 7.0)
                com.vitrinapos.data.Packs.presentations(p).first().let { app.addPack(p, it) }
                app.selectTab(Screen.Pos)
            }
        }
        var holder: AppState? = null
        scene(dir, "tmp", 200, 200) { App(g) { holder = it; user(it) } }
        File(dir, "tmp.png").delete()
        val p = repo.products.value.first { it.id == menta }
        for ((name, w) in listOf("rapido-pc" to 520, "rapido-cel" to 380)) scene(dir, name, w, 420) {
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides holder!!) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { com.vitrinapos.ui.screens.PackPickerContent(p) {} }
                }
            }
        }
    }
}
