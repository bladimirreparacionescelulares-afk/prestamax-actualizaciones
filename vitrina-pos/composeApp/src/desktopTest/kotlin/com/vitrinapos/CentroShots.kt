package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SpaPreset
import com.vitrinapos.data.Therapist
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Capturas del centro de masajes más completo (v1.36): "Prepara tu centro", agenda con horarios y panel del día,
 * ficha del cliente e inicio.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.CentroShots -Dscreenshots=/carpeta
 */
class CentroShots {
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
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("centro").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, modSpa = true, modTaller = false, businessType = "SPA"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
        }
        // Recién creada la cuenta: "Prepara tu centro".
        shoot(dir, g, "centro-01-prepara", 1000, 412) { it.selectTab(Screen.More); it.open(Screen.SpaSetup) }
        shoot(dir, g, "centro-pc-01-prepara", 820, 1280) { it.open(Screen.SpaSetup) }
        var laura = 0L
        runBlocking {
            repo.setupSpa(SpaPreset.defaults, listOf("Cabina 1", "Cabina 2", "Cabina 3"), listOf(
                Therapist("Ana", 30, 9 * 60, 17 * 60, 13 * 60), Therapist("Carlos", 25, 9 * 60, 17 * 60, 12 * 60),
                Therapist("María", 25, 9 * 60, 18 * 60, 14 * 60), Therapist("Luisa", 25, 12 * 60, 19 * 60, 15 * 60),
            ), "09:00", "19:00", 10)
            repo.settings.first { it.spaSetupDone }
            repo.openCashSession(100_000)
            val ps = repo.products.first { l -> l.count { it.isService == 1L } == 6 }.associateBy { it.name.substringBefore(' ') }
            val relax = ps.getValue("Masaje"); val pack = ps.getValue("Paquete"); val member = ps.getValue("Membresía")
            val piedras = ps.getValue("Piedras"); val facial = ps.getValue("Limpieza")
            val descon = repo.products.value.first { it.name.startsWith("Masaje descontracturante") }
            fun bday(days: Int) = Time.local(Time.addDays(Time.startOfDay(), days)).date.let { "${it.dayOfMonth}/${it.monthNumber}" }
            suspend fun client(name: String, phone: String, health: String = "", birthday: String = "") =
                repo.clientById(repo.saveClient(null, name, phone, "", "", "", "", healthNotes = health, birthday = birthday))!!
            val l = client("Laura Méndez", "829-555-0172", "Alergia al aceite de almendra. Presión media. Evitar zona lumbar (hernia).", bday(4))
            laura = l.id
            val pedro = client("Pedro Gómez", "809-555-0101", birthday = bday(6))
            val rosa = client("Rosa Díaz", "849-555-0190")
            val jose = client("José Peña", "809-555-0133")
            val marta = client("Marta Rodríguez", "829-555-0144")
            repo.saveSpaFile(l, l.birthday, l.healthNotes, "Embarazo: no · Presión alta: no · Corazón o circulación: no · Medicamentos: ninguno · Alergias: aceite de almendra · Lesiones: hernia lumbar")
            suspend fun sell(p: com.vitrinapos.db.Product, c: com.vitrinapos.db.Client) = repo.recordSale(listOf(CartLine.of(p)), c, 0, PaymentMethods.CASH, 10_000_000, null)
            sell(pack, l); sell(member, l); sell(member, pedro)
            val lp = repo.packagesOfClient(l.id).first { it.membership == 0L }
            val lm = repo.packagesOfClient(l.id).first { it.membership == 1L }
            val pm = repo.packagesOfClient(pedro.id).first()
            repo.useSession(lp.id, "Ana", "Cabina 1", "Bien. Prefiere música suave y luz baja.")
            repo.useSession(lp.id, "Ana", "Cabina 1", "Tensión en hombros; sugerir descontracturante.", tip = 30_000)
            repo.useSession(lp.id, "Ana", "Cabina 2", "")
            repo.useSession(lm.id, "Carlos", "Cabina 2", "Descontracturante: mejoró la espalda alta.")
            repo.useSession(lm.id, "Ana", "Cabina 1", "")
            repo.useSession(pm.id, "María", "Cabina 3", "")
            val day = Time.startOfDay()
            suspend fun cita(c: com.vitrinapos.db.Client, p: com.vitrinapos.db.Product, packId: Long?, h: Int, m: Int, min: Int, who: String, room: String, status: String) {
                val id = repo.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, p.id, p.name, packId, who, room, day + (h * 60L + m) * 60_000L, min))
                if (status != AppointmentStatus.PENDING) repo.setAppointmentStatus(id, status)
            }
            cita(l, relax, lp.id, 9, 0, 60, "Ana", "Cabina 1", AppointmentStatus.CONFIRMED)
            cita(jose, facial, null, 9, 0, 45, "María", "Cabina 3", AppointmentStatus.CONFIRMED)
            cita(rosa, piedras, null, 10, 0, 90, "Carlos", "Cabina 2", AppointmentStatus.ARRIVED)
            cita(marta, relax, null, 11, 0, 60, "Ana", "Cabina 1", AppointmentStatus.PENDING)
            cita(pedro, descon, pm.id, 11, 0, 60, "María", "Cabina 3", AppointmentStatus.CONFIRMED)
            cita(rosa, facial, null, 14, 0, 45, "Ana", "Cabina 2", AppointmentStatus.PENDING)
            cita(jose, relax, null, 16, 0, 60, "Luisa", "Cabina 1", AppointmentStatus.PENDING)
            val tomorrow = Time.addDays(day, 1)
            listOf(marta, rosa, jose).forEachIndexed { i, c ->
                repo.saveAppointment(Op.SaveAppointment(null, c.id, c.name, c.phone, relax.id, relax.name, null, "Ana", "Cabina 1", tomorrow + ((10 + i * 2) * 60L) * 60_000L, 60))
            }
        }
        shoot(dir, g, "centro-pc-02-agenda", 860, 1440) { it.open(Screen.Agenda) }
        shoot(dir, g, "centro-02-agenda", 1100, 412) { it.selectTab(Screen.More); it.open(Screen.Agenda) }
        shoot(dir, g, "centro-03-ficha", 1900, 412) { it.selectTab(Screen.More); it.open(Screen.ClientDetail(laura)) }
        shoot(dir, g, "centro-04-inicio", 1000, 412) { }
        repo.close()
    }
}
