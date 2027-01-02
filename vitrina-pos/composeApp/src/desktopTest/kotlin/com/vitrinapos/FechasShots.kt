package com.vitrinapos

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.components.DatePickerPreview
import com.vitrinapos.ui.components.LocalSheetInsets
import com.vitrinapos.ui.components.SheetInsets
import com.vitrinapos.ui.screens.RepairReceivePreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * El calendario 📅 en otras pantallas con fecha: la cuenta por pagar (vence), la ficha del empleado (entró el), el abono del
 * taller que ya estaba en la caja y la entrega estimada del taller (📅 Otro día). Computadora 1440×900 y celular 412×892.
 *   ./gradlew :composeApp:desktopTest --tests '*FechasShots*' -Dscreenshots=CARPETA
 */
class FechasShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, tab: Screen, screen: Screen, file: File, webp: Boolean = false) {
        val phone = w < 600
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            val insets = if (phone) SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 20.dp), WindowInsets(0, 0, 0, 0)) else null
            CompositionLocalProvider(LocalSheetInsets provides insets) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.selectTab(tab)
                    if (screen != tab) app.open(screen)
                }
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use { img ->
                if (webp) img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { file.writeBytes(it.bytes) } else file.writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }

    private fun shop(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("fechas-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.openCashSession(1_000_000)
        }
        return g
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        if (dir == null) return
        val g = shop()
        try {
            // La cuenta por pagar: "Vence" con el calendario de fechas que vienen.
            DatePickerPreview.open = "Vence (día/mes/año)"
            dir?.let { shot(g, 1440, 900, 1.4f, Screen.More, Screen.PayableForm(), File(it, "f1-por-pagar-vence-pc.png")) }
            dir?.let { shot(g, 412, 892, 2f, Screen.More, Screen.PayableForm(), File(it, "f1-por-pagar-vence-cel.png")) }
            DatePickerPreview.open = null
            dir?.let { shot(g, 412, 892, 2f, Screen.More, Screen.PayableForm(), File(it, "f1b-por-pagar-campo-cel.png")) }
            // El taller: el abono que ya estaba en la caja (¿qué día lo dejó?) y la entrega estimada con "📅 Otro día".
            RepairReceivePreview.draft = RepairDraft(clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12 Pro Max", problem = "Batería y tapa trasera",
                estimate = 230_000, deposit = 200_000)
            RepairReceivePreview.step = 2
            RepairReceivePreview.depositMethod = PaymentMethods.IN_DRAWER
            dir?.let { shot(g, 1440, 1180, 1.4f, Screen.Taller, Screen.RepairReceive(), File(it, "f3-taller-abono-y-entrega-pc.png")) }
            DatePickerPreview.open = "dia-que-lo-dejo"
            dir?.let { shot(g, 412, 892, 2f, Screen.Taller, Screen.RepairReceive(), File(it, "f3b-taller-que-dia-lo-dejo-cel.png")) }
            DatePickerPreview.open = null
            RepairReceivePreview.draft = null; RepairReceivePreview.step = 0; RepairReceivePreview.depositMethod = null
        } finally {
            DatePickerPreview.open = null
            g.repo.close()
        }
        // La ficha del empleado: "Entró el" con su calendario.
        val s = HrShots.sample()
        try {
            DatePickerPreview.open = "Entró el"
            dir?.let { shot(s.g, 412, 892, 2f, Screen.More, Screen.EmployeeForm(s.carla), File(it, "f2-empleado-entro-el-cel.png")) }
            dir?.let { shot(s.g, 1440, 900, 1.4f, Screen.More, Screen.EmployeeForm(s.carla), File(it, "f2-empleado-entro-el-pc.png")) }
            runBlocking { s.g.repo.updateSettings { it.copy(themeMode = "DARK") } }
            dir?.let { shot(s.g, 412, 892, 2f, Screen.More, Screen.EmployeeForm(s.carla), File(it, "f2-empleado-entro-el-cel-oscuro.png")) }
        } finally {
            DatePickerPreview.open = null
            s.g.repo.close()
        }
    }
}
