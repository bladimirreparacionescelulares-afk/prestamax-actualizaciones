package com.vitrinapos

import androidx.compose.foundation.layout.Box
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
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftItem
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: el nuevo "Nuevo lote" con varios productos y el buscador. */
class GiftFormShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("lote").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var batch = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Bladi Tech Celular", onboarded = true, modTaller = false, address = "Calle Duarte 12, Santiago", phone = "809-555-0101"))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(0)
            val carg = repo.saveCategory(null, "Cargadores", 0xFF2E7D32)
            val fund = repo.saveCategory(null, "Fundas", 0xFF6A1B9A)
            val audio = repo.saveCategory(null, "Audio", 0xFF1565C0)
            suspend fun p(n: String, code: String, cat: Long, price: Long, stock: Double) =
                repo.saveProduct(ProductDraft(null, n, code, cat, null, price / 3, price, stock, 2.0, "und", true, true, null, ""))
            val c20 = p("Cargador USB-C 20 W", "CRG-020", carg, 85_000, 14.0)
            p("Cargador de carro doble USB", "CRG-CAR", carg, 60_000, 2.0)
            p("Cargador inalámbrico 15 W", "CRG-INA", carg, 135_000, 6.0)
            val f54 = p("Funda silicona A54", "FUN-A54", fund, 30_000, 25.0)
            p("Funda iPhone 13 transparente", "FUN-I13", fund, 35_000, 12.0)
            val aud = p("Audífonos Bluetooth Pro", "AUD-PRO", audio, 120_000, 9.0)
            p("Bocina portátil mini", "BOC-MIN", audio, 110_000, 4.0)
            val mica = p("Mica cristal A54", "MIC-A54", fund, 25_000, 30.0)
            p("Power bank 10 000 mAh", "PWB-10K", carg, 145_000, 5.0)
            repo.products.first { it.size >= 9 }
            repeat(3) { repo.recordSale(listOf(CartLine.of(repo.productById(aud)!!)), null, 0, PaymentMethods.CASH, 200_000, null) }
            repo.recordSale(listOf(CartLine.of(repo.productById(c20)!!)), null, 0, PaymentMethods.CASH, 100_000, null)
            batch = repo.createGiftBatch("Combo Navidad", GiftCards.PRODUCT, 0, c20, 160_000, true, 20, com.vitrinapos.data.Time.addDays(com.vitrinapos.data.Time.startOfDay(), 180),
                "nav", "Feliz Navidad", "¡Feliz Navidad! Un regalo para ti.", null, listOf(GiftItem(c20, 1.0), GiftItem(f54, 2.0), GiftItem(mica, 1.0)))
        }
        fun open(app: AppState) {
            app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
            app.open(Screen.GiftBatchForm(from = batch))
        }
        scene(dir, "lote-pc", 1400, 900) { App(g) { open(it) } }
        scene(dir, "lote-cel", 412, 900) { App(g) { open(it) } }
        // El buscador (en la app va dentro de una ventana encima).
        val chosen = runBlocking { repo.giftBatch(batch)!!.let { com.vitrinapos.data.GiftItems.of(it).map { it.productId }.toSet() } }
        var holder: AppState? = null
        scene(dir, "lote-pc-0", 300, 200) { App(g) { holder = it } }
        val app = holder!!
        for ((name, w, phone) in listOf(Triple("buscador-pc", 760, false), Triple("buscador-cel", 412, true))) scene(dir, name, w, 760) {
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        com.vitrinapos.ui.screens.GiftPickerContent("product", chosen, {}, {}, phone = phone, initialQuery = if (phone) "" else "carg")
                    }
                }
            }
        }
        File(dir, "lote-pc-0.png").delete()
    }
}
