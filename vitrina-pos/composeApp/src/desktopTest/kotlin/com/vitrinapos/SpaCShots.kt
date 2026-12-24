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
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.SpaScreen
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas del centro de masajes, fase C (reportes, recordatorios y regalos).
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.SpaCShots -Dscreenshots=/carpeta
 */
class SpaCShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("spa-c").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var giftPack = 0L; var relaxId = 0L; var lauraId = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", phone = "809-555-0100", onboarded = true, modSpa = true, modTaller = false,
                businessType = "SPA").copy(spaTherapists = "Ana:30;Carlos:25;Rosa:25"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(100_000)
            suspend fun product(name: String, sessions: Int, price: Long, days: Int) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "", isService = true, sessions = sessions, sessionDays = days)))!!
            val relax = product("Relajante 60 min", 10, 1_500_000, 180)
            val pareja = product("Masaje en pareja", 2, 650_000, 20)
            val descon = product("Descontracturante 60 min", 5, 900_000, 120)
            suspend fun client(name: String, phone: String) = repo.clientById(repo.saveClient(null, name, phone, "", "", "", ""))!!
            val laura = client("Laura Méndez", "829-555-0172"); val juan = client("Juan Pérez", "809-555-0101")
            val maria = client("María Gómez", "849-555-0190"); val carmen = client("Carmen Díaz", "809-555-0122"); val pedro = client("Pedro Rosario", "809-555-0133")
            suspend fun sell(p: com.vitrinapos.db.Product, c: com.vitrinapos.db.Client) = repo.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000_000, null)
            sell(relax, maria); sell(descon, juan); sell(pareja, carmen); sell(relax, pedro)
            repo.recordSale(listOf(CartLine.of(relax)), juan, 0, PaymentMethods.CASH, 10_000_000, null, giftClientId = laura.id, giftFrom = "Juan Pérez")
            giftPack = repo.packagesOfClient(laura.id).single().id
            fun pk(c: com.vitrinapos.db.Client) = runBlocking { repo.packagesOfClient(c.id).first() }
            repeat(4) { repo.useSession(pk(juan).id, "Carlos", "Cabina 1") }
            repeat(9) { repo.useSession(pk(maria).id, "Rosa", "Cabina 2") }
            repeat(3) { repo.useSession(pk(pedro).id, "Ana", "Cabina 2") }
            repo.useSession(pk(carmen).id, "Ana", "Cabina doble")
            repo.useSession(giftPack, "Ana", "Cabina 1")
            val tomorrow = Time.addDays(Time.startOfDay(), 1)
            suspend fun cita(c: com.vitrinapos.db.Client, p: com.vitrinapos.db.Product, h: Double, who: String, room: String, st: String = AppointmentStatus.PENDING) {
                val id = repo.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, p.id, p.name, pk(c).id, who, room, tomorrow + (h * 3_600_000).toLong(), 60))
                if (st != AppointmentStatus.PENDING) repo.setAppointmentStatus(id, st)
            }
            cita(laura, relax, 10.0, "Ana", "Cabina 1"); cita(maria, relax, 11.0, "Rosa", "Cabina 2", AppointmentStatus.CONFIRMED); cita(pedro, relax, 15.5, "Ana", "Cabina 2")
            val first = repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1)).first { it.clientName.startsWith("María") }
            repo.markReminded(first.id)
            relaxId = relax.id; lauraId = laura.id
        }
        scene(dir, "spac-01-reportes", 1500, 412) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { SpaScreen(initialTab = 3) }
                }
            }
        }
        shoot(dir, g, "spac-02-recordatorios", 900, 412) { it.selectTab(Screen.More); it.open(Screen.AgendaReminders) }
        shoot(dir, g, "spac-03-cobro-regalo", 1350, 412) { app ->
            app.cart.add(CartLine.of(app.repo.db.productQueries.selectById(relaxId).executeAsOne()))
            app.cartClient = app.repo.db.clientQueries.selectAll().executeAsList().first { it.name.startsWith("Juan") }
            app.selectTab(Screen.Pos); app.open(Screen.Checkout)
        }
        shoot(dir, g, "spac-04-tarjeta", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.GiftCard(giftPack)) }
        shoot(dir, g, "spac-05-ficha", 1100, 412) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(lauraId)) }
        repo.close()
    }
}
