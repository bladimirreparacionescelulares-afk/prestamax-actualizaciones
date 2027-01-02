package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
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
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas del centro de masajes, fase B (agenda y terapeutas).
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.AgendaShots -Dscreenshots=/carpeta
 */
class AgendaShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("agenda").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        var detail = 0L
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA").copy(
                spaTherapists = "Ana:30;Carlos:25;Rosa:25"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(100_000)
            suspend fun product(name: String, sessions: Int, price: Long) =
                repo.productById(repo.saveProduct(ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false, null, "", isService = true, sessions = sessions, sessionDays = 180)))!!
            val relax = product("Relajante 60 min", 10, 1_500_000)
            val descon = product("Descontracturante 60 min", 5, 900_000)
            val piedras = product("Piedras calientes 90", 0, 260_000)
            val reflexo = product("Reflexología 45", 0, 150_000)
            suspend fun client(name: String, phone: String, health: String = "") = repo.clientById(repo.saveClient(null, name, phone, "", "", "", "", healthNotes = health))!!
            val laura = client("Laura Méndez", "829-555-0172", "Alergia al aceite de almendra · evitar presión fuerte en la espalda baja.")
            val juan = client("Juan Pérez", "809-555-0101")
            val maria = client("María Gómez", "849-555-0190")
            val pedro = client("Pedro Rosario", "809-555-0133")
            val jose = client("José Martínez", "829-555-0144")
            suspend fun sell(p: com.vitrinapos.db.Product, c: com.vitrinapos.db.Client) = repo.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000_000, null)
            sell(relax, laura); sell(descon, juan); sell(relax, maria)
            fun pk(c: com.vitrinapos.db.Client) = runBlocking { repo.packagesOfClient(c.id).first() }
            val day = Time.startOfDay()
            suspend fun cita(c: com.vitrinapos.db.Client, p: com.vitrinapos.db.Product, pack: Long?, h: Double, min: Int, who: String, room: String, status: String): Long {
                val id = repo.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, p.id, p.name, pack, who, room, day + (h * 3_600_000).toLong(), min))
                if (status == AppointmentStatus.DONE) repo.setAppointmentStatus(id, AppointmentStatus.DONE)
                else if (status != AppointmentStatus.PENDING) repo.setAppointmentStatus(id, status)
                return id
            }
            cita(juan, descon, pk(juan).id, 9.0, 60, "Carlos", "Cabina 1", AppointmentStatus.DONE)
            detail = cita(laura, relax, pk(laura).id, 10.0, 60, "Ana", "Cabina 2", AppointmentStatus.ARRIVED)
            cita(pedro, piedras, null, 10.5, 90, "Rosa", "Cabina 3", AppointmentStatus.CONFIRMED)
            cita(maria, relax, pk(maria).id, 14.0, 60, "Rosa", "Cabina 2", AppointmentStatus.PENDING)
            cita(jose, reflexo, null, 16.5, 45, "Carlos", "Cabina 1", AppointmentStatus.NO_SHOW)
            cita(maria, relax, pk(maria).id, 12.0, 60, "Ana", "Cabina 1", AppointmentStatus.CONFIRMED)
            repo.useSession(pk(laura).id, "Ana", "Cabina 2"); repo.useSession(pk(maria).id, "Rosa", "Cabina 2")
        }
        shoot(dir, g, "agenda-01-dia", 1150, 412) { it.selectTab(Screen.More); it.open(Screen.Agenda) }
        shoot(dir, g, "agenda-02-cita", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.AppointmentDetail(detail)) }
        val laura = repo.db.clientQueries.selectAll().executeAsList().first { it.name.startsWith("Laura") }
        shoot(dir, g, "agenda-03-nueva", 1350, 412) { it.selectTab(Screen.More); it.open(Screen.AppointmentForm(clientId = laura.id, day = Time.addDays(Time.startOfDay(), 1))) }
        scene(dir, "agenda-04-terapeutas", 900, 412) {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val app = androidx.compose.runtime.remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first() } }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                        com.vitrinapos.ui.screens.SpaScreen(initialTab = 2)
                    }
                }
            }
        }
        shoot(dir, g, "agenda-05-inicio", 900, 412) { }
        shoot(dir, g, "agenda-pc-01-dia", 800, 1280) { it.open(Screen.Agenda) }
        repo.close()
    }
}
