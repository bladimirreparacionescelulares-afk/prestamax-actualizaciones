package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.TasaDolar
import com.vitrinapos.data.Time
import com.vitrinapos.net.DollarRateInfo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PayPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tasa del dólar sola cada día en Cobros en línea → PayPal Business (maqueta, frame C): lo que guarda la app y las capturas. */
class TasaDolarShots {
    private fun setup(name: String, auto: Boolean = true, pend: Long = 0): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(BusinessType.CARWASH.apply(repo.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true, currencySymbol = "RD$",
                requireCash = false).copy(washSetupDone = true, payAccounts = "AZUL:REAL:0035;PAYPAL:REAL:7Q2K", payPaypalRate = 6249, payDepositPaypal = true)))
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            val seven = Time.startOfDay() + 7 * 3_600_000L
            if (auto) repo.applyLocal(Op.SaveSettings(mapOf(TasaDolar.AUTO_KEY to TasaDolar.encodeAuto(TasaDolar.Auto(true, 2)),
                TasaDolar.CLOUD_KEY to TasaDolar.encodeCloud(TasaDolar.Cloud(6126, TasaDolar.BC, seven, pend, if (pend > 0) seven else 0)))))
        }
        return g
    }

    @Test
    fun laAppGuardaSolaCadaDiaEnUnaOperacion() {
        val g = setup("tasa-guardar", auto = false)
        val repo = g.repo
        runBlocking {
            assertEquals(TasaDolar.Auto(), repo.payRateAuto.value)
            repo.savePayRate(TasaDolar.Auto(true, 2), TasaDolar.Cloud(6126, TasaDolar.BC, 1_000), TasaDolar.final(6126, 2))
            assertEquals(6249, repo.currentSettings().payPaypalRate)
            val values = repo.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content }
            assertEquals(TasaDolar.Auto(true, 2), TasaDolar.auto(values))
            assertEquals(6126, TasaDolar.cloud(values).base)
            // "Seguir con…": solo se quita lo pendiente, la tasa no cambia.
            repo.savePayRate(cloud = TasaDolar.Cloud(6126, TasaDolar.BC, 1_000, pend = 0))
            assertEquals(6249, repo.currentSettings().payPaypalRate)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        PayPreview.on = true
        PayPreview.reading = DollarRateInfo(6126, TasaDolar.BC, Time.startOfDay() + 7 * 3_600_000L)
        val shots = listOf(
            Triple("tasa-cobros-cel", 412 to 1300, Pair(0L, false)),
            Triple("tasa-hoja-cel", 412 to 1300, Pair(0L, true)),
            Triple("tasa-cobros-pc", 1440 to 900, Pair(0L, false)),
            Triple("tasa-hoja-pc", 1440 to 900, Pair(0L, true)),
            Triple("tasa-salto-cel", 412 to 1300, Pair(6506L, false)),
        )
        for ((name, size, opt) in shots) {
            val (pend, sheet) = opt
            val g = setup("tasa-$name", pend = pend)
            val (w, h) = size
            PayPreview.rateSheet = sheet
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.open(Screen.PayOnline) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        PayPreview.rateSheet = false; PayPreview.on = false; PayPreview.reading = null
    }
}
