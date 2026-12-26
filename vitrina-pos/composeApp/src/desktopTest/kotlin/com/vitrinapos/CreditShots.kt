package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ClientDetailScreen
import com.vitrinapos.ui.screens.CreditPaymentDialog
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas de las ventas a crédito.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.CreditShots -Dscreenshots=/carpeta
 */
class CreditShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("credito").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val day = 86_400_000L
        var juanId = 0L; var mariaId = 0L; var saleJuan = 0L; var receipt = 0L
        runBlocking {
            SampleData.load(repo)
            repo.saveSettings(repo.settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true))
            repo.saveUser(null, "María", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(200_000)
            val products = repo.db.productQueries.selectActive().executeAsList()
            fun p(i: Int) = products[i % products.size]
            suspend fun client(name: String, phone: String, limit: Long): com.vitrinapos.db.Client {
                val id = repo.saveClient(null, name, phone, "", "", "", "")
                val c = repo.db.clientQueries.selectById(id).executeAsOne()
                if (limit > 0) repo.setCreditLimit(c, limit)
                return repo.db.clientQueries.selectById(id).executeAsOne()
            }
            suspend fun credit(c: com.vitrinapos.db.Client, items: List<Pair<Int, Double>>, down: Long, ago: Int, dueIn: Int): Long {
                val id = repo.recordSale(items.map { (i, q) -> CartLine.of(p(i), q) }, c, 0, PaymentMethods.CREDIT, down, null, downMethod = PaymentMethods.CASH)
                val at = Time.now() - ago * day
                repo.driver.execute(null, "UPDATE sale SET createdAt = ?, dueAt = ? WHERE id = ?", 3) { bindLong(0, at); bindLong(1, at + (ago + dueIn) * day); bindLong(2, id) }
                repo.driver.execute(null, "UPDATE creditPayment SET createdAt = ? WHERE saleId = ?", 2) { bindLong(0, at); bindLong(1, id) }
                return id
            }
            val juan = client("Juan Pérez", "809-555-0101", 2_500_000)
            val ferre = client("Ferretería La Esquina SRL", "809-555-0144", 5_000_000)
            val maria = client("María Gómez", "829-555-0190", 1_500_000)
            client("Pedro Rosario", "849-555-0111", 0)
            saleJuan = credit(juan, listOf(0 to 1.0, 1 to 2.0), 50_000, 20, -8)
            credit(juan, listOf(2 to 1.0), 0, 6, 9)
            credit(ferre, listOf(3 to 3.0, 4 to 1.0), 0, 45, -12)
            credit(ferre, listOf(5 to 2.0), 100_000, 10, 20)
            credit(maria, listOf(6 to 1.0), 0, 2, 3)
            receipt = repo.receiveCreditPayment(juan.id, null, 150_000, PaymentMethods.CASH, "Abono quincenal")
            juanId = juan.id; mariaId = maria.id
        }
        shoot(dir, g, "credito-01-por-cobrar", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.Receivables) }
        shoot(dir, g, "credito-02-cliente", 1500, 412) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(juanId)) }
        shoot(dir, g, "credito-03-cobrar-a-credito", 1250, 412) { app ->
            val products = app.repo.db.productQueries.selectActive().executeAsList()
            app.cart.add(CartLine.of(products[7 % products.size])); app.cart.add(CartLine.of(products[8 % products.size], 2.0))
            app.cartClient = app.repo.db.clientQueries.selectById(mariaId).executeAsOne()
            app.cartPayMethod = PaymentMethods.CREDIT
            app.selectTab(Screen.Pos); app.open(Screen.Checkout)
        }
        shoot(dir, g, "credito-04-venta", 1500, 412) { it.selectTab(Screen.More); it.open(Screen.SaleDetail(saleJuan)) }
        shoot(dir, g, "credito-05-recibo", 1200, 412) { it.selectTab(Screen.More); it.open(Screen.CreditReceipt(receipt)) }
        val juan = repo.db.clientQueries.selectById(juanId).executeAsOne()
        val owed = repo.db.saleQueries.balanceOfClient(juanId).executeAsOne()
        scene(dir, "credito-06-abono", 1000, 412) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        ClientDetailScreen(juanId)
                        CreditPaymentDialog(juan.id, juan.name, null, owed) {}
                    }
                }
            }
        }
        shoot(dir, g, "credito-07-inicio", 1000, 412) { }
        shoot(dir, g, "credito-pc-01-por-cobrar", 800, 1280) { it.open(Screen.Receivables) }
        shoot(dir, g, "credito-pc-02-cliente", 800, 1280) { it.open(Screen.ClientDetail(juanId)) }
        repo.close()
    }
}
