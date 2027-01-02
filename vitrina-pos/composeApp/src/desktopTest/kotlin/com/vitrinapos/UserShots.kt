package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ficha del usuario como empleado: foto, contacto y datos básicos; capturas en celular y computadora. */
class UserShots {
    private fun graph(dir: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(dir).toString())
        return AppGraph(DesktopPlatform())
    }

    /** Un retrato sencillo dibujado (para no depender de fotos reales). */
    private fun portrait(f: File, bg: Color, skin: Color, hair: Color) {
        val img = BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = bg; g.fillRect(0, 0, 400, 400)
        g.color = Color(40, 70, 120); g.fillOval(70, 270, 260, 260)
        g.color = skin; g.fillRect(170, 220, 60, 70); g.fillOval(120, 90, 160, 190)
        g.color = hair; g.fillArc(110, 70, 180, 150, 0, 180); g.fillRect(110, 140, 25, 110); g.fillRect(265, 140, 25, 110)
        g.dispose()
        ImageIO.write(img, "jpg", f)
    }

    private fun setup(name: String): AppGraph {
        val g = graph(name)
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Lavadero Bladi", onboarded = true, currencySymbol = "RD$", requireCash = false))
            val admin = r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            val maria = r.saveUser(null, "María Pérez", "1357", Roles.SELLER, true)
            val pedro = r.saveUser(null, "Pedro López", "8642", Roles.TECH, true)
            val yan = r.saveUser(null, "Yanelis Rodríguez", "9753", Roles.SELLER, true)
            portrait(File(r.imagesDir, "u_maria.jpg"), Color(246, 214, 190), Color(196, 140, 105), Color(50, 30, 20))
            portrait(File(r.imagesDir, "u_pedro.jpg"), Color(200, 225, 240), Color(150, 100, 70), Color(20, 20, 20))
            val day = Time.startOfDay(kotlinx.datetime.LocalDate(2025, 3, 15))
            r.setUserProfile(Op.SetUserProfile(maria, "u_maria.jpg", "809-555-0101", "00112345678", "Cajera", day, "C/ Duarte 12, Santiago",
                "Rosa Pérez (madre)", "809-555-0199", "Turno de la mañana"))
            r.setUserProfile(Op.SetUserProfile(admin, jobTitle = "Dueño"))
            r.setUserProfile(Op.SetUserProfile(pedro, "u_pedro.jpg", "829-555-0144", jobTitle = "Lavador"))
            r.setUserProfile(Op.SetUserProfile(yan, phone = "849-555-0177", jobTitle = "Terapeuta", hiredAt = Time.startOfDay(kotlinx.datetime.LocalDate(2026, 1, 8))))
            r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        }
        return g
    }

    @Test
    fun fichaDelEmpleado() = runBlocking {
        val g = setup("ficha")
        val r = g.repo
        val maria = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "María Pérez" }
        assertEquals("001-1234567-8", maria.cedula, "la cédula se guarda con guiones")
        assertEquals("Cajera", maria.jobTitle)
        assertEquals("u_maria.jpg", maria.photo)
        // Cambiar nombre, rol o PIN no borra la ficha.
        r.saveUser(maria.id, "María Pérez", "2580", Roles.SELLER, true)
        assertEquals("809-555-0101", r.db.appUserQueries.selectById(maria.id).executeAsOne().phone)
        // Lo que no cuadra se rechaza.
        assertFailsWith<RuleException> { r.setUserProfile(Op.SetUserProfile(maria.id, cedula = "0011234567")) }
        assertFailsWith<RuleException> { r.setUserProfile(Op.SetUserProfile(maria.id, phone = "12")) }
        assertFailsWith<RuleException> { r.setUserProfile(Op.SetUserProfile(maria.id, photo = "../x.jpg")) }
        assertFailsWith<RuleException> { r.setUserProfile(Op.SetUserProfile(999, phone = "8095550101")) }
        // La actividad dice quién, sin los datos personales.
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.action == "Cambió la ficha de un usuario" }
        assertTrue(log.isNotEmpty())
        assertFalse(log.any { "1234567" in it.detail || "Duarte" in it.detail })
        // Los datos viajan a los otros equipos.
        val row = com.vitrinapos.net.RowCodec.read(r.driver, "appUser", maria.id.toString())
        assertEquals("Cajera", row?.get("jobTitle")?.toString()?.trim('"'))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("ficha-shots")
        val maria = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "María Pérez" }.id
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("usuarios-pc", 1440 to 900) { it.open(Screen.Users) },
            Triple("usuarios-cel", 412 to 880) { it.open(Screen.Users) },
            Triple("ficha-cel", 412 to 880) { it.open(Screen.Users); it.open(Screen.UserDetail(maria)) },
            Triple("ficha-pc-sola", 1100 to 800) { it.open(Screen.Users); it.open(Screen.UserDetail(maria)) },
        )
        for ((name, size, act) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; act(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // La pantalla del PIN con su foto.
        ImageComposeScene(1440, 900, Density(1f)) {
            App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectById(maria).executeAsOne(); app.lockNow() }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "pin-foto.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
