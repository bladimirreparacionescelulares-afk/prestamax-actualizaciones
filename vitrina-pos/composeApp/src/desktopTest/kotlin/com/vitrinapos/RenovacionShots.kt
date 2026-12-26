package com.vitrinapos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.AutoRenewInfo
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.components.ScreenHeader
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Cobros 2 · A: Mi plan con la renovación automática (normal y con el cobro fallido), en celular y computadora (con -Dscreenshots=DIR). */
class RenovacionShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun miPlanConRenovacion() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("renovacion-shots").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$"))
            g.repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        }
        val a = AppState(g, kotlinx.coroutines.MainScope())
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }

        val day = 86_400_000L
        val until = Time.now() + 27 * day
        val plan = Entitlements("pro", "Pro", "ACTIVE", until, listOf("ventas", "inventario", "facturacion", "actividad", "multiequipo", "cotizaciones"), 5, 10, 3)
        val pays = listOf(
            PaymentInfo(3, 1, "Colmado", "pro", 1, 199000, "tarjeta-azul", "", "aprobado", false, "", until, Time.now() - 3 * day, Time.now() - 3 * day, card = "Visa ••4021", auto = true),
            PaymentInfo(2, 1, "Colmado", "pro", 1, 199000, "tarjeta-azul", "", "aprobado", false, "", until - 31 * day, Time.now() - 34 * day, Time.now() - 34 * day, card = "Visa ••4021"),
        )
        val auto = AutoRenewInfo(on = true, brand = "Visa", last4 = "4021", expires = "08/28", provider = "Azul", months = 1, nextAt = until, nextAmount = 199000)
        val billing = BillingView("pro", "Pro", "ACTIVE", until, 199000, 199000, options = listOf(PayOption(1, 199000, until + 31 * day)),
            methods = listOf("tarjeta", "paypal", "transferencia"), payments = pays, autoRenew = auto, autoAvailable = true, cardChange = "sin-cobro")
        val failedUntil = Time.now() - 2 * 3_600_000L
        val failed = billing.copy(state = "GRACE", until = failedUntil, autoRenew = auto.copy(nextAt = failedUntil, failed = "Fondos insuficientes",
            retryAt = failedUntil + 2 * day, graceUntil = failedUntil + 5 * day), payments = pays.drop(1))
        val failedPlan = plan.copy(state = "GRACE", until = failedUntil)

        fun screen(w: Int, p: Entitlements, b: BillingView): @Composable () -> Unit = {
            CompositionLocalProvider(LocalAppState provides a) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize()) {
                            ScreenHeader("Mi plan", subtitle = "Colmado La Esquina", onBack = {})
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                com.vitrinapos.ui.screens.MyPlanBody(p, b, 2, 3, 1, "https://api.ejemplo.com", "dueno@correo.com")
                            }
                        }
                    }
                }
            }
        }
        shot(dir, "miplan-renovacion-cel", 412, 1500, screen(412, plan, billing))
        shot(dir, "miplan-cobro-fallido-cel", 412, 1500, screen(412, failedPlan, failed))
        shot(dir, "miplan-renovacion-pc", 1280, 1400, screen(1280, plan, billing))
        shot(dir, "miplan-cobro-fallido-pc", 1280, 1400, screen(1280, failedPlan, failed))
        // Apagada por el dueño y tarjeta vencida.
        shot(dir, "miplan-renovacion-apagada-cel", 412, 1500, screen(412, plan, billing.copy(autoRenew = auto.copy(on = false, offNote = "La apagaste en Mi plan"))))
        shot(dir, "miplan-tarjeta-vencida-cel", 412, 1500, screen(412, plan, billing.copy(autoRenew = auto.copy(on = false, expired = true, expires = "11/26", offNote = "La tarjeta está vencida"))))
        g.repo.close()
    }
}
