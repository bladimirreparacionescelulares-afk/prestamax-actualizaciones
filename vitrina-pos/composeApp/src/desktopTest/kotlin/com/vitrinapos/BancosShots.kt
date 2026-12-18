package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.CashScreen
import com.vitrinapos.ui.screens.DepositCashDialog
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Caja y bancos (Fase 1): cobro combinado, Caja y bancos, una cuenta, depositar y el ticket. Con -Dscreenshots=DIR. */
class BancosShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(dir, name, w, h) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); setup(app) }
    }

    /** Una pantalla suelta (con su hoja encima), sin el menú. */
    private fun bare(dir: File, g: AppGraph, name: String, w: Int, h: Int, content: @Composable () -> Unit) = scene(dir, name, w, h) {
        val scope = rememberCoroutineScope()
        val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
        VitrinaTheme(dark = false) {
            CompositionLocalProvider(LocalAppState provides app) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("bancos").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var popular = 0L
        var combinedSale = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, taxRate = 18.0, pricesIncludeTax = true))
            repo.metaPut("deviceName", "Caja Principal")
            repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(1_000_000)
            popular = repo.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 7_725_000, true, true)
            val reservas = repo.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "0012", 5_120_000, true, false)
            suspend fun p(name: String, code: String, price: Long) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, code, null, null, price / 2, price, 50.0, 2.0, "und", true, true, null, "")))!!
            val bomba = p("Bomba de gasolina Toyota", "BOM-01", 195_000)
            val filtro = p("Filtro de aceite", "FIL-02", 75_000)
            val bujia = p("Bujía NGK", "BUJ-03", 37_500)
            val maria = repo.saveClient(null, "María Peña", "809-555-0101", "", "", "", "")
            val taller = repo.saveClient(null, "Taller Méndez", "809-555-0199", "", "", "", "")
            // Ventas del día: efectivo, tarjeta y transferencias (algunas por confirmar).
            repo.recordSale(listOf(CartLine.of(filtro, 4.0)), null, 0, PaymentMethods.CASH, 300_000, null)
            repo.recordSale(listOf(CartLine.of(bomba, 2.0), CartLine.of(bujia, 4.0)), null, 0, PaymentMethods.CARD, 0, null)
            repo.recordSale(listOf(CartLine.of(bujia, 4.0)), null, 0, PaymentMethods.CASH, 150_000, null)
            val confirmed = repo.recordSale(listOf(CartLine.of(filtro, 1.0)), null, 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 75_000, accountId = popular)))
            repo.db.bankQueries.movesBySale(confirmed).executeAsList().forEach { repo.checkTransfer(it.id, Banks.CONFIRMED) }
            repo.recordSale(listOf(CartLine.of(bomba, 1.0), CartLine.of(filtro, 1.0)), repo.clientById(taller), 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 270_000, accountId = reservas)))
            repo.recordSale(listOf(CartLine.of(bomba, 1.0), CartLine.of(filtro, 1.0), CartLine.of(bujia, 1.0)), repo.clientById(maria), 0, PaymentMethods.TRANSFER, 0, null,
                pays = listOf(PayPart(PaymentMethods.TRANSFER, 307_500, accountId = popular, ref = "556120")))
            combinedSale = repo.recordSale(listOf(CartLine.of(bomba, 1.0), CartLine.of(filtro, 2.0)), null, 0, PaymentMethods.CASH, 0, null,
                pays = listOf(PayPart(PaymentMethods.CASH, 150_000, received = 200_000), PayPart(PaymentMethods.TRANSFER, 195_000, accountId = popular, ref = "778812")))
            repo.depositCash(popular, 500_000, "00451")
            repo.moveMoney(popular, reservas, 1_000_000, "")
        }
        val ps = repo.products.value
        fun cart(app: AppState) {
            app.clearCart()
            app.cart += CartLine.of(ps.first { it.code == "BOM-01" }, 1.0)
            app.cart += CartLine.of(ps.first { it.code == "FIL-02" }, 2.0)
            app.cartPayMethod = PaymentMethods.COMBINED
            app.cartPays += PayPart(PaymentMethods.CASH, 150_000, received = 200_000)
            app.cartPays += PayPart(PaymentMethods.TRANSFER, 195_000, accountId = popular)
        }
        // 1 · Cobrar con pago combinado.
        shoot(dir, g, "01-cobrar-combinado-celular", 412, 1300) { cart(it); it.selectTab(Screen.Pos); it.open(Screen.Checkout) }
        shoot(dir, g, "01-cobrar-combinado-pc", 1280, 1000) { cart(it); it.selectTab(Screen.Pos); it.open(Screen.Checkout) }
        // 2 · Caja y bancos.
        shoot(dir, g, "02-caja-y-bancos-celular", 412, 1300) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Banks) }
        shoot(dir, g, "02-caja-y-bancos-pc", 1280, 1150) { it.clearCart(); it.selectTab(Screen.Banks) }
        // 3 · Una cuenta: movimientos y confirmar.
        shoot(dir, g, "03-cuenta-celular", 412, 1000) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Banks); it.open(Screen.BankAccount(popular)) }
        shoot(dir, g, "03-cuenta-pc", 1280, 860) { it.clearCart(); it.selectTab(Screen.Banks); it.open(Screen.BankAccount(popular)) }
        // 4 · Depositar el efectivo (desde la caja).
        bare(dir, g, "04-depositar-celular", 412, 900) { Box(Modifier.fillMaxSize()) { CashScreen(); DepositCashDialog({}, {}) } }
        bare(dir, g, "04-depositar-pc", 1280, 860) { Box(Modifier.fillMaxSize()) { CashScreen(); DepositCashDialog({}, {}) } }
        // 5 · Venta combinada: detalle y ticket.
        shoot(dir, g, "05-venta-combinada-celular", 412, 1400) { it.clearCart(); it.selectTab(Screen.Home); it.open(Screen.SaleDetail(combinedSale)) }
        val sale = runBlocking { repo.saleById(combinedSale)!! }
        val ticket = runBlocking { Ticket.forSale(repo.settings.value, sale, repo.saleItems(combinedSale), pays = repo.salePays(combinedSale)) }
        File(dir, "05-ticket-combinado.txt").writeText(ticket.preview())
        bare(dir, g, "05-ticket-combinado", 360, 760) { Box(Modifier.padding(12.dp)) { TicketPreview(ticket) } }
        repo.close()
    }
}
