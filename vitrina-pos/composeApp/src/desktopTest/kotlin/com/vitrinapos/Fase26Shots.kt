package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SampleData
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.salePdf
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de la 2.6 con las pantallas de verdad: visor de PDF, compartir la venta, Vender en lista…
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Fase26Shots -Dscreenshots=/carpeta [-Dlogo=/ruta/logo.png]
 */
class Fase26Shots {
    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("f26").toString())
        val p = DesktopPlatform()
        Repository(p).apply {
            runBlocking {
                val logo = System.getProperty("logo")?.let(::File)?.let { importImage(it, "logo") }
                saveSettings(settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, address = "Av. Duarte #45, Santo Domingo",
                    phone = "809-555-0100", taxId = "1-01-01063-2", currencySymbol = "RD$", logoPath = logo, themeMode = "LIGHT"))
                saveUser(null, "María", "2468", Roles.ADMIN, true)
                SampleData.load(this@apply)
                openCashSession(200000)
                val products = db.productQueries.selectActive().executeAsList()
                recordSale(products.take(4).map { CartLine.of(it, 2.0) }, null, 0, PaymentMethods.CASH, 2_000_000, null)
            }
            close()
        }
        return AppGraph(p)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shoot(dir: File, g: AppGraph, name: String, w: Int = 412, h: Int = 900, go: suspend (AppState) -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                runBlocking { go(app) }
            }
        }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = graph()
        val saleId = g.repo.db.saleQueries.selectRecent(1).executeAsList().first().id
        shoot(dir, g, "26-01-visor-celular") { app -> app.salePdf(saleId)?.let { app.open(Screen.PdfViewer(it.path, "Factura V0001")) } }
        shoot(dir, g, "26-02-visor-pc", 1280, 800) { app -> app.salePdf(saleId)?.let { app.open(Screen.PdfViewer(it.path, "Factura V0001")) } }
        shoot(dir, g, "26-03-venta-celular") { app -> app.open(Screen.SaleDetail(saleId)) }
        shoot(dir, g, "26-04-vender-lista-celular") { app -> app.repo.updateSettings { it.copy(posView = "LIST") }; app.selectTab(Screen.Pos) }
        shoot(dir, g, "26-05-vender-lista-pc", 1280, 800) { app -> app.repo.updateSettings { it.copy(posView = "LIST") }; app.selectTab(Screen.Pos) }
        shoot(dir, g, "26-06-config-ticket", h = 2600) { app -> app.repo.updateSettings { it.copy(posView = "GRID", ticketDesign = "MODERN") }; app.open(Screen.Settings) }
        g.repo.close()
    }
}
