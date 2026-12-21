package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PointsPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Puntos para clientes, como en la maqueta: la configuración, cobrar con los puntos de María, el carrito de la computadora,
 * el ticket y la ficha de la clienta. Computadora 1440 × 900 (×1.4) y celular 412 × 892 (×2), más el celular completo
 * (-largo). Solo corre con -Dscreenshots=CARPETA.
 */
class PuntosShots {
    private lateinit var dir: File

    private class Sample(val g: AppGraph, val cart: List<CartLine>, val maria: com.vitrinapos.db.Client, val saleId: Long)

    /** Súper La Esquina: recargas, cigarrillos y gas no dan puntos, los miércoles son dobles y María tiene 1,240 puntos. */
    private fun sample(): Sample {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("puntos-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            val recargas = r.saveCategory(null, "Recargas", 0xFF607D8B)
            val cig = r.saveCategory(null, "Cigarrillos", 0xFF795548)
            val gas = r.saveCategory(null, "Gas", 0xFFE65100)
            r.saveCategory(null, "Víveres", 0xFF2E7D32)
            r.updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true, excluded = setOf(recargas, cig, gas), doubleDays = setOf(3), whatsapp = true))) }
            suspend fun p(n: String, price: Long, cat: Long? = null) =
                r.productById(r.saveProduct(ProductDraft(null, n, "", cat, null, price / 2, price, 100.0, 1.0, "und", true, true, null, "")))!!
            val cart = listOf(CartLine.of(p("Arroz Selecto 10 lb", 59_000), 2.0), CartLine.of(p("Aceite Crisol 1 gl", 69_500)),
                CartLine.of(p("Leche Rica 1 L", 9_500), 3.0), CartLine.of(p("Recarga Claro", 20_000, recargas)))
            val maria = r.clientById(r.saveClient(null, "María Pérez", "809-555-0142", "", "", "", ""))!!
            r.recordSale(listOf(CartLine.of(p("Café Santo Domingo 1 lb", 32_000), 3.0)), maria, 0, PaymentMethods.CASH, 96_000, null)
            r.adjustPoints(maria.id, 1_231, "Compensación")
            // La venta del ticket: 1,000 puntos y el resto en efectivo (queda con lo que tenía al empezar).
            val sale = r.recordSale(cart, maria, 0, PaymentMethods.CASH, 136_000, null, pointsUsed = 1_000, pointsPay = 100_000)
            val now = r.db.pointMoveQueries.balanceOf(maria.id).executeAsOne()
            r.adjustPoints(maria.id, 1_240 - now, "Regalo")
            Sample(g, cart, maria, sale)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) =
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("Captura: $name")
        }

    private fun shoot(s: Sample, name: String, long: Int = 2000, setup: (AppState, Boolean) -> Unit) {
        val app = @Composable { phone: Boolean ->
            App(s.g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(a, phone) }
        }
        scene("$name-pc", 1440, 900, 1.4f) { app(false) }
        scene("$name-cel", 412, 892, 2f) { app(true) }
        scene("$name-cel-largo", 412, long, 2f) { app(true) }
    }

    private fun cart(s: Sample, a: AppState) {
        a.clearCart(); s.cart.forEach { a.cart.add(it) }; a.cartClient = s.maria
    }

    @Test
    fun capturas() {
        dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        try {
            shoot(s, "1a-puntos-configuracion", 1500) { a, _ -> a.selectTab(Screen.Home); a.open(Screen.LoyaltySettings) }
            PointsPreview.on = true; PointsPreview.wanted = 1_000
            shoot(s, "1b-puntos-en-la-caja", 2400) { a, _ -> cart(s, a); a.selectTab(Screen.Pos); a.open(Screen.Checkout) }
            PointsPreview.reset()
            shoot(s, "1c-vender-con-cliente") { a, _ -> cart(s, a); a.selectTab(Screen.Pos) }
            shoot(s, "1d-ticket-con-puntos", 2400) { a, _ -> a.clearCart(); a.selectTab(Screen.Home); a.open(Screen.SaleDetail(s.saleId)) }
            shoot(s, "1e-ficha-cliente-puntos", 2600) { a, _ -> a.clearCart(); a.selectTab(Screen.Home); a.open(Screen.ClientDetail(s.maria.id)) }
        } finally {
            PointsPreview.reset()
            s.g.repo.close()
        }
    }
}
