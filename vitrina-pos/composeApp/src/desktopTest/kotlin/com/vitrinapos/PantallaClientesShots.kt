package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Farmacia → Pantalla para clientes: la configuración en celular y computadora (con -Dscreenshots=DIR). */
class PantallaClientesShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun configuracion() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("pantalla-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val media = listOf(
            CustomerTv.Media("ofertavitaminac01.mp4", "Vitamina C · oferta", CustomerTv.VIDEO, size = 18_400_000),
            CustomerTv.Media("consejosalud00001.jpg", "Consejo de salud", CustomerTv.PHOTO, 10, 420_000),
            CustomerTv.Media("protectorsolar001.mp4", "Protector solar", CustomerTv.VIDEO, size = 9_700_000),
        )
        runBlocking {
            listOf("SENASA", "ARS Humano", "Universal", "Palic", "Mapfre Salud").forEach { g.repo.applyLocal(Op.SaveInsurer(null, it, "", 80, 30)) }
            g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Farmacia Los Ángeles", onboarded = true, currencySymbol = "RD$", phone = "809-555-0123",
                businessType = "PHARMACY", modPharma = true, modInsurance = true,
                tvMedia = CustomerTv.formatMedia(media), tvHours = "123456=08:00-22:00;7=09:00-18:00",
                tvServices = "Toma de presión=0\nPrueba de glucosa=15000\nAplicación de inyecciones=10000",
                tvPharmacist = "Lic. María Gómez", tvTicker = "2x1 en vitaminas infantiles\nToma tu presión gratis los sábados\nDelivery gratis a partir de RD$ 1,500",
                tvOffers = true, tvOfferIds = "1,2,3", tvTemplate = 4, tvTurns = true, tvCode = "4821", tvKey = "x"))
            g.repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        }
        val a = AppState(g, kotlinx.coroutines.MainScope())
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        val link = CustomerTv.Link("4821", "facturaprord.online/tv", "https://api.facturaprord.online/tv/ver#1.x")
        fun screen(desktop: Boolean, l: CustomerTv.Link = link): @Composable () -> Unit = {
            CompositionLocalProvider(LocalAppState provides a) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        com.vitrinapos.ui.screens.PharmaTvScreen(preview = l, previewDesktop = desktop)
                    }
                }
            }
        }
        shot(dir, "app-config-celular", 412, 3300, screen(false))
        shot(dir, "app-config-computadora", 1280, 1560, screen(true))
        shot(dir, "app-config-apagada-celular", 412, 900, screen(false, CustomerTv.Link()))
        g.repo.close()
    }
}
