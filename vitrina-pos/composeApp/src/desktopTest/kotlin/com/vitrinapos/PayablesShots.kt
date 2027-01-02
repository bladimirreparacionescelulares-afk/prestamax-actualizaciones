package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas de cuentas por pagar. ./gradlew :composeApp:desktopTest --tests com.vitrinapos.PayablesShots -Dscreenshots=/carpeta */
class PayablesShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, h: Int, w: Int, setup: (AppState) -> Unit) = scene(dir, name, h, w) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("pagar").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var first = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Celulares RD", onboarded = true))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(1_000_000)
            val pid = repo.saveProduct(ProductDraft(null, "Cargador 20W", "CRG-20", null, null, 40_000, 95_000, 0.0, 1.0, "und", true, true, null, ""))
            val day = Time.startOfDay()
            repo.savePurchase(null, "Distribuidora Caribe", "", "B0100000231", Time.addDays(day, -33), listOf(PurchaseLine(pid, 50.0, 50_000)), 0, PaymentMethods.CREDIT, "",
                dueAt = Time.addDays(day, -3) + 86_399_000L)
            repo.savePurchase(null, "Accesorios del Cibao", "", "B0100004512", Time.addDays(day, -26), listOf(PurchaseLine(pid, 60.0, 50_000)), 0, PaymentMethods.CREDIT, "",
                dueAt = Time.addDays(day, 4) + 86_399_000L)
            repo.savePurchase(null, "Importadora Santiago", "", "", Time.addDays(day, -40), listOf(PurchaseLine(pid, 12.0, 50_000)), 0, PaymentMethods.CREDIT, "",
                dueAt = Time.addDays(day, -10) + 86_399_000L)
            repo.savePayable(null, Payables.EXPENSE, null, "Edesur", "Luz", "", 680_000, Time.addDays(day, 5) + 86_399_000L, Payables.MONTHLY, "")
            repo.savePayable(null, Payables.EXPENSE, null, "Dueño del local", "Alquiler del local", "", 3_500_000, Time.addDays(day, 10) + 86_399_000L, Payables.MONTHLY, "")
            repo.savePayable(null, Payables.EXPENSE, null, "Claro", "Internet", "", 250_000, Time.addDays(day, 12) + 86_399_000L, Payables.MONTHLY, "")
            val open = kotlinx.coroutines.withTimeout(5_000) { repo.openPayables.first { it.size >= 6 } }
            first = open.first { it.supplierName == "Distribuidora Caribe" }.id
            repo.payPayable(first, 1_250_000, PaymentMethods.CASH, "Abono")
        }
        shoot(dir, g, "pagar-pc-01-lista", 800, 1280) { it.open(Screen.Payables) }
        shoot(dir, g, "pagar-01-lista", 1100, 412) { it.selectTab(Screen.More); it.open(Screen.Payables) }
        shoot(dir, g, "pagar-02-cuenta", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.PayableDetail(first)) }
        shoot(dir, g, "pagar-03-nueva", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.PayableForm()) }
        shoot(dir, g, "pagar-04-inicio", 900, 412) { }
        repo.close()
    }
}
