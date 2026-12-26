package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.BankAccount
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** 1.70: Configuración en lista, Más sin ajustes repetidos, Mi plan, pago por transferencia y Datos y respaldo. */
class SettingsShots {
    @Test
    fun cuentasDelBanco() {
        assertEquals(BankAccount("Banreservas", "9605028886", "Ahorros · Bladimir Rodríguez"), BankAccount.parse("Banreservas · Ahorros · 9605028886 · A nombre de Bladimir Rodríguez"))
        assertEquals(BankAccount("Banco Popular", "807867833", "Corriente"), BankAccount.parse("Banco Popular · Corriente · 807867833"))
        assertEquals("BR", BankAccount.initials("Banreservas")); assertEquals("BP", BankAccount.initials("Banco Popular"))
        assertEquals("", BankAccount.parse("Escríbenos por WhatsApp").number)
    }

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", taxId = "131-00000-1", phone = "809-555-0123",
                printerName = "XP-80C", printerId = "XP-80C", paperWidthMm = 80, modTaller = true).copy(scaleOn = true, liveScaleOn = true))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.saveUser(null, "Ana", "1357", Roles.SELLER, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        }
        return g
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("config-shots")
        fun app(act: (AppState) -> Unit): @Composable () -> Unit = {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; act(a) }
        }
        shot(dir, "config-cel", 412, 1500, app { it.open(Screen.Settings) })
        shot(dir, "config-impresora-cel", 412, 1400, app { it.open(Screen.SettingsSection("impresora")) })
        shot(dir, "config-datos-cel", 412, 800, app { it.open(Screen.SettingsSection("datos")) })
        shot(dir, "config-pc", 1440, 900, app { it.open(Screen.Settings) })
        shot(dir, "mas-cel", 412, 1500, app { it.selectTab(Screen.More) })
        // 1.71: un cambio hecho sin internet que la nube no aceptó.
        val notices = g.repo.offlineNotices.value
        g.repo.offlineNotices.value = listOf(com.vitrinapos.data.OfflineNotice(Time.now(), "Creó el producto: Refresco (REF-1)", "El código REF-1 ya lo tiene \"Refresco rojo\""))
        shot(dir, "aviso-sin-internet-cel", 412, 900, app { it.selectTab(Screen.Home) })
        g.repo.offlineNotices.value = notices

        // Lo que depende de la nube, con datos de ejemplo.
        val day = 86_400_000L
        val plan = Entitlements("pro", "Pro", "TRIAL", Time.now() + 9 * day + 3_600_000, listOf("ventas", "inventario", "facturacion", "taller", "imei", "actividad", "multiequipo", "cotizaciones"), 5, 10, 3)
        val pays = listOf(
            PaymentInfo(2, 1, "Colmado", "pro", 1, 349000, "transferencia", "4587123", "pendiente", true, "", null, Time.now() - day, null),
            PaymentInfo(1, 1, "Colmado", "pro", 1, 349000, "tarjeta-azul", "", "aprobado", false, "", Time.now() + 9 * day, Time.now() - 30 * day, Time.now() - 30 * day, card = "Visa ••4021"),
        )
        val billing = BillingView("pro", "Pro", "TRIAL", plan.until, 349000, 349000, options = listOf(PayOption(1, 349000, Time.now() + 40 * day), PayOption(12, 3490000, Time.now() + 375 * day, saving = 698000)),
            methods = listOf("tarjeta", "transferencia"), accounts = "Banreservas · Ahorros · 9605028886 · A nombre de Bladimir Rodríguez\nBanco Popular · Corriente · 807867833 · A nombre de Bladimir Rodríguez", payments = pays)
        val a = AppState(g, kotlinx.coroutines.MainScope())
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        fun themed(w: Int, body: @Composable () -> Unit): @Composable () -> Unit = {
            androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides a) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        androidx.compose.foundation.layout.Column(Modifier.width(w.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) { body() }
                    }
                }
            }
        }
        shot(dir, "plan-cel", 412, 1250, themed(412) { com.vitrinapos.ui.screens.MyPlanBody(plan, billing, 2, 3, 1, "https://api.ejemplo.com", "dueno@correo.com") })
        shot(dir, "transferencia-cel", 412, 1180, themed(412) {
            com.vitrinapos.ui.screens.TransferBody(billing.options[0], billing.accounts, null, true, "", {}, false, {}, {}, {}, {}, {})
        })
        val photo = File(dir, "comprobante.jpg")
        if (photo.exists()) shot(dir, "transferencia-foto-cel", 412, 1200, themed(412) {
            com.vitrinapos.ui.screens.TransferBody(billing.options[0], billing.accounts, photo, true, "4587123", {}, false, {}, {}, {}, {}, {})
        })
        shot(dir, "foto-hoja-cel", 412, 880, themed(412) { com.vitrinapos.ui.screens.PhotoSourceSheet({}, {}, {}) })
        shot(dir, "datos-nube-cel", 412, 760, themed(412) { com.vitrinapos.ui.screens.DataAndBackup(g.repo.settings.value, {}, {}, {}, cloudPreview = true) })
    }
}
