package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas: reportes con pérdidas, membresías, ficha con colores y nuevo lote de un producto. */
class RondaShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, h: Int, w: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private fun shoot(dir: File, g: AppGraph, name: String, h: Int, w: Int, setup: (AppState) -> Unit) = scene(dir, name, h, w) {
        App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.spaSetupLater = true; setup(app) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("ronda").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var yanelis = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA").copy(spaSetupDone = true))
            repo.saveUser(null, "Daniela", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(0)
            suspend fun svc(name: String, price: Long, sessions: Int = 0, days: Int = 0, member: Boolean = false) =
                repo.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "", isService = true, sessions = sessions, sessionDays = days, membership = member))
            val piedras = svc("Piedras Caliente", 2_000_000, 10, 90)
            val mensual = svc("Mensual · 4 sesiones", 600_000, 4, 30, true)
            val vip = svc("VIP · 8 sesiones", 1_000_000, 8, 30, true)
            svc("Masaje relajante 60 min", 180_000)
            val aceite = repo.saveProduct(ProductDraft(null, "Aceite de lavanda", "ACE-1", null, null, 100_000, 500_000, 20.0, 2.0, "und", true, true, null, ""))
            val cartera = repo.saveProduct(ProductDraft(null, "Cartera Cartier", "CAR-1", null, null, 500_000, 1_500_000, 5.0, 1.0, "und", true, true, null, ""))
            repo.products.first { it.size >= 6 }
            fun p(id: Long) = repo.products.value.first { it.id == id }
            suspend fun client(n: String, ph: String) = repo.clientById(repo.saveClient(null, n, ph, "", "", "", ""))!!
            val y = client("Yanelis Rodríguez", "849-621-9017"); yanelis = y.id
            val laura = client("Laura Méndez", "829-555-0172"); val pedro = client("Pedro Gómez", "809-555-0101"); val rosa = client("Rosa Díaz", "849-555-0190")
            suspend fun sell(pid: Long, c: com.vitrinapos.db.Client?, m: String = PaymentMethods.CASH) = repo.recordSale(listOf(CartLine.of(p(pid))), c, 0, m, p(pid).price, null)
            sell(piedras, y); sell(cartera, y); sell(mensual, y)
            repo.useSession(repo.packagesOfClient(y.id).first { it.membership == 0L }.id, "Daniela", "Cabina 1")
            repo.useSession(repo.packagesOfClient(y.id).first { it.membership == 1L }.id, "Daniela", "Cabina 1")
            sell(mensual, laura); sell(vip, pedro); sell(mensual, rosa)
            repeat(3) { sell(aceite, null, PaymentMethods.CARD) }
            // Estados: Laura por cobrar en 2 días, Pedro vencida, Rosa pausada.
            val day = 86_400_000L
            val ms = repo.memberships()
            fun setPaid(cid: Long, at: Long) = repo.driver.execute(null, "UPDATE membership SET paidUntil = ? WHERE clientId = ?", 2) { bindLong(0, at); bindLong(1, cid) }
            setPaid(laura.id, Time.now() + 2 * day); setPaid(pedro.id, Time.now() - 15 * day)
            repo.setMembership(ms.first { it.client.id == rosa.id }.m.id, com.vitrinapos.data.Memberships.PAUSED, "Viaje")
            // Pérdidas: una merma y una devolución.
            repo.stockLoss(aceite, 2.0, "Dañado", "Se derramó")
            val s = sell(aceite, laura)
            repo.returnSale(s, listOf(ReturnLine(repo.saleItems(s).first().id, 1.0)), "No le gustó", PaymentMethods.CASH)
        }
        shoot(dir, g, "ronda-pc-01-membresias", 820, 1280) { it.open(Screen.Memberships) }
        shoot(dir, g, "ronda-01-membresias", 1250, 412) { it.selectTab(Screen.More); it.open(Screen.Memberships) }
        shoot(dir, g, "ronda-02-ficha", 2000, 412) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(yanelis)) }
        shoot(dir, g, "ronda-pc-03-reportes", 1150, 1280) { it.open(Screen.Reports) }
        shoot(dir, g, "ronda-03-reportes", 1500, 412) { it.selectTab(Screen.More); it.open(Screen.Reports) }
        shoot(dir, g, "ronda-pc-04-lote", 1000, 1280) { it.open(Screen.GiftBatchForm()) }
        repo.close()
    }
}
