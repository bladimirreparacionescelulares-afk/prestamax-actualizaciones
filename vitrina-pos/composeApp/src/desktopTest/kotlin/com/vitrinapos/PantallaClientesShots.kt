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

/** Pantalla para clientes: la configuración en celular y computadora, en la farmacia y en los demás negocios (con -Dscreenshots=DIR). */
class PantallaClientesShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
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
                businessType = "PHARMACY", modPharma = true, modInsurance = true).copy(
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

    /** Colmado y ferretería: el tipo de negocio, los 5 diseños y las tarjetas de su tipo. */
    @Test
    fun configuracionTodos() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("pantalla-todos").toString())
        val g = AppGraph(DesktopPlatform())
        val ids = runBlocking {
            val ids = listOf("Arroz Campo 5 lb" to 19500L, "Pollo entero" to 9500L, "Leche Rica 1 L" to 8500L, "Aceite Crisol 32 oz" to 24500L, "Fab 2 kg" to 29900L, "Refresco 2 L" to 11000L)
                .map { (n, p) -> g.repo.saveProduct(com.vitrinapos.data.ProductDraft(null, n, "", null, null, p / 2, p, 20.0, 1.0, "und", false, true, null, "")) }
            g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", phone = "809-555-0123",
                businessType = "COLMADO", modTaller = false).copy(tvTemplate = 3, tvOfferIds = ids.joinToString(","), tvCode = "4821", tvKey = "x",
                tvServices = "Hielo en funda=6000\nGas propano (libra)=14500\nAgua 5 galones=9000",
                tvExtra = CustomerTv.formatExtra(CustomerTv.Extra(payNote = "Fiamos a clientes de la casa", recharges = "Recargas Claro · Altice · Viva\nPago de luz y agua",
                    deliveryTitle = "Gratis", deliveryNote = "desde RD$ 500")),
                tvMedia = CustomerTv.formatMedia(listOf(CustomerTv.Media("combodesayuno0001.jpg", "Combo desayuno", CustomerTv.PHOTO, 20, 380_000)))))
            g.repo.saveUser(null, "Dueño", "2468", Roles.ADMIN, true)
            ids
        }
        val a = AppState(g, kotlinx.coroutines.MainScope())
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        val link = CustomerTv.Link("4821", "facturaprord.online/tv", "https://api.facturaprord.online/tv/ver#1.x")
        fun screen(desktop: Boolean, open: CustomerTv.Card? = null): @Composable () -> Unit = {
            CompositionLocalProvider(LocalAppState provides a) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        com.vitrinapos.ui.screens.PharmaTvScreen(preview = link, previewDesktop = desktop, previewOpen = open)
                    }
                }
            }
        }
        shot(dir, "app-colmado-celular", 412, 1900, screen(false))
        shot(dir, "app-colmado-computadora", 1280, 1100, screen(true))
        shot(dir, "app-colmado-servicios-celular", 412, 1500, screen(false, CustomerTv.Card.SERVICES))
        // Ferretería: otro tipo, otras tarjetas.
        runBlocking { g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Ferretería Los Pinos", businessType = "HARDWARE").copy(tvTemplate = 2,
            tvOfferIds = ids.take(4).joinToString(","), tvServices = "Copia de llave=7500\nMezcla de pintura=0\nCorte de vidrio=15000+",
            tvExtra = CustomerTv.formatExtra(CustomerTv.Extra(quotePhone = "809-555-0177", credit = "Compra hoy y paga a fin de mes.")))) }
        shot(dir, "app-ferreteria-celular", 412, 1300, screen(false))
        // Precios a la vista.
        runBlocking { g.repo.saveSettings(g.repo.settings.value.copy(businessType = "COLMADO", businessName = "Colmado La Esquina").copy(tvTemplate = 5,
            tvExtra = CustomerTv.formatExtra(CustomerTv.Extra(prices = ids, priceNotes = mapOf(ids[1].toString() to "la libra"))))) }
        shot(dir, "app-precios-celular", 412, 1300, screen(false))
        g.repo.close()
    }

    /** El turno en Vender y en Por cobrar ("Turno 12 · Repetir · Llamar siguiente"), en celular y computadora. */
    @Test
    fun turnoEnVender() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("pantalla-turno").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            listOf("Acetaminofén 500 mg" to 18500L, "Vitamina C 1000 mg" to 45000L, "Suero oral 500 ml" to 9500L, "Losartán 50 mg" to 65000L)
                .forEach { (n, p) -> g.repo.saveProduct(com.vitrinapos.data.ProductDraft(null, n, "", null, null, p / 2, p, 20.0, 1.0, "und", false, true, null, "")) }
            g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Farmacia Los Ángeles", onboarded = true, currencySymbol = "RD$", businessType = "PHARMACY",
                modPharma = true).copy(tvTurns = true, tvTemplate = 1, tvCode = "4821", tvKey = "x"))
            g.repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            g.repo.metaPut("tv.turn", "12")
        }
        fun app(tab: Screen): @Composable () -> Unit = {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; a.selectTab(tab) }
        }
        shot(dir, "turno-vender-celular", 412, 560, app(Screen.Pos))
        shot(dir, "turno-vender-computadora", 1280, 560, app(Screen.Pos))
        g.repo.close()
    }
}
