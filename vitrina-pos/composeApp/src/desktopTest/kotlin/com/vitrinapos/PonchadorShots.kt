package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.Op
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.printCarnet
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.data.setPunchPin
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.KioskCamera
import com.vitrinapos.platform.KioskCameras
import com.vitrinapos.ui.screens.EmployeesPreview
import com.vitrinapos.ui.screens.KioskState
import com.vitrinapos.ui.screens.PonchadorPreview
import com.vitrinapos.ui.screens.PonchadorScreensPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import java.awt.BasicStroke
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test

/** Una cámara de mentira para las pruebas y las capturas: siempre lista, con la imagen de una persona dibujada. */
class FakeKioskCamera(private val image: BufferedImage, ready: Boolean = true, why: String = "") : KioskCamera {
    override val status = MutableStateFlow(if (ready) KioskCamera.Status.READY else KioskCamera.Status.UNAVAILABLE)
    override val problem = MutableStateFlow(why)
    override val frame = MutableStateFlow<ImageBitmap?>(if (ready) image.toComposeImageBitmap() else null)
    override var preview: Boolean = false
    var shots = 0
    override suspend fun capture(): ByteArray? {
        if (status.value != KioskCamera.Status.READY) return null
        shots++
        return PonchadorShots.jpeg(image)
    }
}

/**
 * Capturas del modo ponchador con los datos de la maqueta (Colmado La Esquina): la tableta esperando, entrada, salida,
 * ya marcó hace poco, PIN de nadie, sin cámara, la cuenta 3-2-1, Configuración → Ponchador, la ficha (PIN y carnet) y
 * Revisar fotos. Con -Dscreenshots=<carpeta>.
 */
class PonchadorShots {
    class Sample(val g: AppGraph, val ana: Long, val luis: Long, val pedro: Long, val rosa: Long)

    companion object {
        /** Una persona dibujada (la "foto" de la cámara de mentira). [shirt] y [skin] cambian a la persona. */
        fun face(w: Int = 480, h: Int = 560, shirt: Color = Color(0x1E, 0x63, 0xC6), skin: Color = Color(0xC6, 0x8B, 0x5E), hair: Color = Color(0x2B, 0x1B, 0x12), long: Boolean = false): BufferedImage {
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.paint = GradientPaint(0f, 0f, Color(0xD8, 0xE2, 0xDF), 0f, h.toFloat(), Color(0x9E, 0xB1, 0xAC)); g.fillRect(0, 0, w, h)
            // Una puerta y una pared de fondo.
            g.color = Color(0xB9, 0xC7, 0xC3); g.fillRect((w * 0.68).toInt(), (h * 0.08).toInt(), (w * 0.26).toInt(), (h * 0.8).toInt())
            val cx = w / 2.0
            g.color = shirt; g.fill(Ellipse2D.Double(cx - w * 0.42, h * 0.72, w * 0.84, h * 0.6))
            g.color = skin.darker(); g.fillRect((cx - w * 0.07).toInt(), (h * 0.55).toInt(), (w * 0.14).toInt(), (h * 0.2).toInt())
            if (long) { g.color = hair; g.fill(Ellipse2D.Double(cx - w * 0.25, h * 0.14, w * 0.5, h * 0.62)) }
            g.color = skin; g.fill(Ellipse2D.Double(cx - w * 0.19, h * 0.2, w * 0.38, h * 0.46))
            g.color = hair; g.fill(Ellipse2D.Double(cx - w * 0.2, h * 0.15, w * 0.4, h * 0.18))
            g.color = Color(0x22, 0x22, 0x22)
            g.fill(Ellipse2D.Double(cx - w * 0.095, h * 0.38, w * 0.04, h * 0.035)); g.fill(Ellipse2D.Double(cx + w * 0.055, h * 0.38, w * 0.04, h * 0.035))
            g.stroke = BasicStroke(w * 0.012f); g.color = Color(0x7A, 0x2E, 0x2E)
            g.drawArc((cx - w * 0.07).toInt(), (h * 0.47).toInt(), (w * 0.14).toInt(), (h * 0.07).toInt(), 200, 140)
            g.dispose()
            return img
        }

        fun jpeg(img: BufferedImage, side: Int = KioskCameras.PHOTO_SIDE): ByteArray {
            val f = side.toDouble() / maxOf(img.width, img.height)
            val out = BufferedImage((img.width * f).toInt(), (img.height * f).toInt(), BufferedImage.TYPE_INT_RGB)
            out.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); drawImage(img, 0, 0, out.width, out.height, null); dispose() }
            return ByteArrayOutputStream().also { ImageIO.write(out, "jpg", it) }.toByteArray()
        }

        val anaFace by lazy { face(shirt = Color(0x11, 0x79, 0x6A), skin = Color(0xD9, 0xA0, 0x74), long = true) }
        val luisFace by lazy { face(shirt = Color(0x7B, 0x1F, 0xA2), skin = Color(0xB0, 0x78, 0x50)) }
        val pedroFace by lazy { face(shirt = Color(0xB8, 0x6E, 0x00), skin = Color(0x8D, 0x5A, 0x3C)) }
        /** Otra persona (un compañero que poncha por Luis). */
        val otherFace by lazy { face(shirt = Color(0xC0, 0x39, 0x2B), skin = Color(0xE3, 0xB5, 0x8E), hair = Color(0x6B, 0x4A, 0x2A)) }

        /** El colmado de la maqueta con su tableta de ponchador ("Entrada principal") y las marcas de hoy. */
        fun sample(tag: String = "ponchador-shots"): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            var ana = 0L; var luis = 0L; var pedro = 0L; var rosa = 0L
            runBlocking {
                r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false))
                r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                ana = r.saveEmployee(EmployeeDraft(null, "Ana Pérez", jobTitle = "Cajera", usesApp = true, role = Roles.CASHIER), "1357")
                luis = r.saveEmployee(EmployeeDraft(null, "Luis Méndez", jobTitle = "Vendedor"))
                pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez", jobTitle = "Delivery"))
                rosa = r.saveEmployee(EmployeeDraft(null, "Rosa Martínez", jobTitle = "Limpieza"))
                val week = WorkSchedule((1..7).toSet(), 8 * 60, 17 * 60, 60, 10)
                listOf(ana, luis, pedro, rosa).forEach { r.setUserWork(it, week, true, 0.0) }
                r.setPunchPin(ana, "1593"); r.setPunchPin(luis, "2604"); r.setPunchPin(pedro, "4821"); r.setPunchPin(rosa, "7315")
                r.printCarnet(pedro)
                // La foto de la ficha de Ana y de Luis (para comparar con la de la marca).
                File(r.imagesDir, "u_ana.jpg").writeBytes(jpeg(anaFace, 240)); File(r.imagesDir, "u_luis.jpg").writeBytes(jpeg(luisFace, 240))
                r.db.appUserQueries.setEmployee("Ana Pérez", "", "", "", "", "Cajera", null, 0, "FIJO", "", "", "u_ana.jpg", ana)
                r.db.appUserQueries.setEmployee("Luis Méndez", "", "", "", "", "Vendedor", null, 0, "FIJO", "", "", "u_luis.jpg", luis)
                r.applyLocal(Op.SetPonchador(r.deviceId, "Entrada principal", true, pinOn = true, qrOn = true, photo = true, by = "Bladimir Sánchez"))
            }
            // Las marcas de hoy (directo en la base: la hora de la maqueta aunque la prueba corra de madrugada).
            val d = Time.local(Time.now()).date
            fun at(h: Int, m: Int) = Time.startOfDay(d) + (h * 60 + m) * 60_000L
            fun photo(name: String, img: BufferedImage) = name.also { File(r.imagesDir, it).writeBytes(jpeg(img)) }
            fun put(u: Long, name: String, kind: String, ms: Long, ph: String, method: String = Ponchador.PIN, allowed: String = "", station: String = "Entrada principal") =
                r.db.timeClockQueries.insertKiosk(u, name, kind, ms, d.toString(), r.deviceId, ms, ph, station, method, allowed)
            put(ana, "Ana Pérez", Attendance.IN, at(7, 41), photo("pc_${at(7, 41)}_1.jpg", anaFace))
            put(luis, "Luis Méndez", Attendance.IN, at(7, 52), photo("pc_${at(7, 52)}_2.jpg", otherFace))
            put(pedro, "Pedro Gómez", Attendance.IN, at(7, 55), photo("pc_${at(7, 55)}_3.jpg", pedroFace), Ponchador.QR)
            put(rosa, "Rosa Martínez", Attendance.IN, at(6, 58), "", Ponchador.ADMIN, "Bladimir Sánchez", "Puerta de atrás")
            put(rosa, "Rosa Martínez", Attendance.OUT, at(7, 30), photo("pc_${at(7, 30)}_4.jpg", face(shirt = Color(0x45, 0x5A, 0x64), skin = Color(0xC9, 0x93, 0x6B), long = true)), station = "Puerta de atrás")
            // Una marca anulada (la foto no era de él).
            put(luis, "Luis Méndez", Attendance.OUT, at(7, 49), photo("pc_${at(7, 49)}_5.jpg", otherFace))
            val last = r.db.timeClockQueries.reviewBetween(0, Long.MAX_VALUE).executeAsList().first { it.userId == luis && it.kind == Attendance.OUT }
            r.db.timeClockQueries.voidOne("La foto es de otra persona", "Bladimir Sánchez", at(8, 2), last.id)
            // La semana de Pedro (para su ficha): lunes y martes.
            val monday = d.minus(kotlinx.datetime.DatePeriod(days = d.dayOfWeek.ordinal))
            if (monday < d) {
                fun day(off: Int, h1: Int, m1: Int, h2: Int, m2: Int) {
                    val x = monday.plus(kotlinx.datetime.DatePeriod(days = off))
                    if (x >= d) return
                    val a = Time.startOfDay(x) + (h1 * 60 + m1) * 60_000L; val b = Time.startOfDay(x) + (h2 * 60 + m2) * 60_000L
                    r.db.timeClockQueries.insertKiosk(pedro, "Pedro Gómez", Attendance.IN, a, x.toString(), r.deviceId, a, "", "Entrada principal", Ponchador.QR, "")
                    r.db.timeClockQueries.insertKiosk(pedro, "Pedro Gómez", Attendance.OUT, b, x.toString(), r.deviceId, b, "", "Entrada principal", Ponchador.QR, "")
                }
                day(0, 7, 55, 17, 31); day(1, 8, 17, 17, 2); day(2, 7, 58, 17, 5)
            }
            return Sample(g, ana, luis, pedro, rosa)
        }

        fun todayAt(h: Int, m: Int) = Time.startOfDay(Time.local(Time.now()).date) + (h * 60 + m) * 60_000L
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        val g = s.g
        val r = g.repo
        fun u(id: Long) = r.db.appUserQueries.selectById(id).executeAsOne()
        val bmpAna = anaFace.toComposeImageBitmap()
        val bmpPedro = pedroFace.toComposeImageBitmap()
        val entry = Ponchador.result(u(s.ana), Attendance.IN, todayAt(7, 58), emptyList())
        val lateEntry = Ponchador.result(u(s.ana), Attendance.IN, todayAt(8, 17), emptyList())
        val pedroToday = r.db.timeClockQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.userId == s.pedro && it.day == Attendance.dayOf(todayAt(12, 0)) }
        val exit = Ponchador.result(u(s.pedro), Attendance.OUT, todayAt(17, 31), pedroToday, todayAt(17, 31))
        val luisIn = r.db.timeClockQueries.between(0, Long.MAX_VALUE).executeAsList().first { it.userId == s.luis && it.kind == Attendance.IN }
        data class Shot(val name: String, val w: Int, val h: Int, val kiosk: Boolean, val state: KioskState? = null, val camera: Boolean = true, val exit: Boolean = false, val toast: Int = 0, val act: (AppState) -> Unit = {})
        val owner = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        val shots = listOf(
            Shot("1-esperando-tableta", 1280, 800, true),
            Shot("1-esperando-celular", 412, 915, true),
            Shot("1-esperando-pc", 1440, 900, true),
            Shot("2-entrada-tableta", 1280, 800, true, KioskState.Done(u(s.ana), entry, bmpAna)),
            Shot("2-entrada-tarde-celular", 412, 915, true, KioskState.Done(u(s.ana), lateEntry, bmpAna)),
            Shot("3-salida-tableta", 1280, 800, true, KioskState.Done(u(s.pedro), exit, bmpPedro)),
            Shot("3-salida-celular", 412, 915, true, KioskState.Done(u(s.pedro), exit, bmpPedro)),
            Shot("4-reciente-tableta", 1280, 800, true, KioskState.Recent(u(s.luis), luisIn.copy(at = todayAt(7, 56)), Ponchador.PIN, "")),
            Shot("4-reciente-celular", 412, 915, true, KioskState.Recent(u(s.luis), luisIn.copy(at = todayAt(7, 56)), Ponchador.PIN, "")),
            Shot("4b-pin-de-nadie-tableta", 1280, 800, true, KioskState.Unknown(3)),
            Shot("4b-pin-de-nadie-celular", 412, 915, true, KioskState.Unknown(2)),
            Shot("4c-pausa-tableta", 1280, 800, true, KioskState.Paused(todayAt(7, 58) + 42_000)),
            // Salir: el PIN del administrador en el teclado (con y sin "Ponchar"). Cerrar la ventana en la computadora pide el PIN;
            // en Android la app se fija (los avisos de abajo).
            Shot("8-admin-salir-pc", 1440, 900, true, KioskState.Admin(owner, canPunch = false)),
            Shot("8-admin-salir-o-ponchar-tableta", 1280, 800, true, KioskState.Admin(owner, canPunch = true)),
            Shot("8-admin-salir-o-ponchar-celular", 412, 915, true, KioskState.Admin(owner, canPunch = true)),
            Shot("9-cerrar-ventana-pc", 1440, 900, true, exit = true),
            Shot("9-fijada-tableta", 1280, 800, true, toast = 1),
            Shot("9-no-se-puede-salir-tableta", 1280, 800, true, toast = 2),
            Shot("4d-sin-camara-tableta", 1280, 800, true, KioskState.NoCamera(u(s.pedro), Attendance.IN, Ponchador.PIN, "", "No se encontró una cámara en esta computadora"), camera = false),
            Shot("4d-sin-camara-celular", 412, 915, true, KioskState.NoCamera(u(s.pedro), Attendance.IN, Ponchador.PIN, "", "No hay permiso para usar la cámara"), camera = false),
            Shot("camara-tableta", 1280, 800, true, KioskState.Camera(u(s.ana), Attendance.IN, Ponchador.PIN, "", 2)),
            Shot("camara-celular", 412, 915, true, KioskState.Camera(u(s.ana), Attendance.IN, Ponchador.PIN, "", 3)),
            Shot("camara-pc", 1440, 900, true, KioskState.Camera(u(s.pedro), Attendance.OUT, Ponchador.QR, "", 1)),
            Shot("5-configuracion-celular", 412, 1560, false) { PonchadorScreensPreview.android = true; it.open(Screen.Settings); it.open(Screen.PonchadorSettings) },
            Shot("5-configuracion-pc", 1440, 900, false) { PonchadorScreensPreview.android = null; it.open(Screen.Settings); it.open(Screen.PonchadorSettings) },
            Shot("6-ficha-ponchado-celular", 412, 1100, false) { EmployeesPreview.tab = 0; it.open(Screen.Employees); it.open(Screen.EmployeeFile(s.pedro, 5)) },
            Shot("6-ficha-ponchado-pc", 1440, 900, false) { it.open(Screen.Employees); it.open(Screen.EmployeeFile(s.pedro, 5)) },
            Shot("7-revisar-fotos-celular", 412, 1100, false) { EmployeesPreview.tab = 1; it.open(Screen.Employees); it.open(Screen.PunchPhotos) },
            Shot("7-revisar-fotos-pc", 1440, 900, false) { EmployeesPreview.tab = 1; it.open(Screen.Employees); it.open(Screen.PunchPhotos) },
            Shot("7-anular-celular", 412, 1000, false) { PonchadorScreensPreview.voidDialog = luisIn.id; it.open(Screen.Employees); it.open(Screen.PunchPhotos) },
            Shot("7-asistencia-pc", 1440, 900, false) { EmployeesPreview.tab = 1; it.open(Screen.Employees) },
        )
        // -Dponchador.solo=1,2,camara: solo las que empiezan así (para hacerlas por partes).
        val only = System.getProperty("ponchador.solo")?.split(',')?.filter { it.isNotBlank() }
        for (sh in shots.filter { sh -> only == null || only.any { sh.name.startsWith(it) } }) {
            PonchadorPreview.state = sh.state
            PonchadorPreview.now = todayAt(7, 58)
            PonchadorPreview.pin = if (sh.state == null) "48" else ""
            PonchadorPreview.closeDialog = sh.exit
            PonchadorPreview.pinToast = sh.toast
            KioskCameras.fake = { _ -> FakeKioskCamera(anaFace, ready = sh.camera, why = "No se encontró una cámara") }
            // El celular a 2x; la tableta y la computadora a 1.5x (menos memoria).
            val dens = if (sh.w < 600) 2f else 1.5f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.kiosk = sh.kiosk
                    if (!sh.kiosk) app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        PonchadorPreview.state = null; PonchadorPreview.now = null; PonchadorPreview.pin = ""; PonchadorPreview.closeDialog = false; PonchadorPreview.pinToast = 0; PonchadorScreensPreview.android = null; KioskCameras.fake = null
        r.close()
    }
}
