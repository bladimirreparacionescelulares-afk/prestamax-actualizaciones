package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairMessages
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PhotoViewerPreview
import com.vitrinapos.ui.screens.ReadyPromptPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * El taller nuevo (las maquetas aprobadas), en la computadora (1440×900) y el celular (412×892): el tablero en lista y en
 * columnas, la orden con las fotos, el diagnóstico del técnico y el presupuesto aprobado, "¿Le aviso por WhatsApp?" al
 * marcar listo y el visor de fotos.
 *   ./gradlew :composeApp:desktopTest --tests '*TallerTableroShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class TallerTableroShots {
    class Data(val g: AppGraph, val lenovo: Long, val iphone: Long)

    companion object {
        /** Una foto de prueba: un fondo con un celular dibujado y un letrero. */
        fun photo(dir: File, label: String, hue: Int): File {
            val img = BufferedImage(1200, 900, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.paint = GradientPaint(0f, 0f, Color.getHSBColor(hue / 360f, 0.12f, 0.86f), 1200f, 900f, Color.getHSBColor(hue / 360f, 0.18f, 0.62f))
            g.fillRect(0, 0, 1200, 900)
            g.color = Color(30, 34, 33); g.fillRoundRect(450, 130, 300, 600, 60, 60)
            g.color = Color(70, 110, 160); g.fillRoundRect(470, 170, 260, 500, 30, 30)
            g.color = Color(255, 255, 255, 200); g.stroke = BasicStroke(6f); g.drawLine(500, 240, 640, 520); g.drawLine(640, 260, 560, 600)
            g.color = Color.WHITE; g.font = Font(Font.SANS_SERIF, Font.BOLD, 64); g.drawString(label, 60, 840)
            g.dispose()
            return File(dir, "$label.png").also { ImageIO.write(img, "png", it) }
        }

        /** El taller de las maquetas: en reparación, listos (uno hace 9 días, ya pagado), esperando pieza, en diagnóstico y entregados. */
        fun seed(name: String): Data {
            val tmp = Files.createTempDirectory(name)
            System.setProperty("vitrina.dataDir", tmp.toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            return runBlocking {
                r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
                r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                val day = 86_400_000L
                val today = Time.startOfDay()
                fun at(daysAgo: Int, h: Int, m: Int) = today - daysAgo * day + (h * 60L + m) * 60_000L
                suspend fun photos(vararg names: Pair<String, Int>) = names.mapNotNull { (n, hue) -> r.importImage(photo(tmp.toFile(), n, hue), "r") }
                fun times(id: Long, vararg t: Long) {
                    r.db.repairQueries.eventsByRepair(id).executeAsList().sortedBy { it.id }.forEachIndexed { i, e ->
                        r.driver.execute(null, "UPDATE repairEvent SET createdAt = ${t.getOrElse(i) { t.last() }} WHERE id = ${e.id}", 0)
                    }
                }
                fun created(id: Long, ms: Long, updated: Long = ms) = r.driver.execute(null, "UPDATE repairOrder SET createdAt = $ms, updatedAt = $updated WHERE id = $id", 0)
                suspend fun deliver(id: Long, total: Long, whenMs: Long) {
                    r.setRepairStatus(id, RepairStatus.READY)
                    r.deliverRepair(id, listOf(CartLine(null, "Mano de obra", "", 1.0, total, 0, false, null, false, service = true)), true, PaymentMethods.CASH, total)
                    r.driver.execute(null, "UPDATE repairOrder SET deliveredAt = $whenMs WHERE id = $id", 0)
                }
                // REP-0001 y 0002: entregados este mes (para "Cobrado este mes").
                for ((i, t) in listOf(1_200_000L, 950_000L).withIndex()) {
                    val id = r.saveRepair(RepairDraft(clientName = listOf("Carlos Méndez", "Ana Castillo")[i], model = listOf("Redmi Note 12", "Galaxy A15")[i], brand = listOf("Xiaomi", "Samsung")[i],
                        problem = "Pantalla", estimate = t))
                    deliver(id, t, at(3 + i, 11, 0))
                }
                // REP-0003: en diagnóstico (hoy 10:20 a. m.).
                val xiaomi = r.saveRepair(RepairDraft(clientName = "José Peña", clientPhone = "8095551122", brand = "Xiaomi", model = "Redmi 12", problem = "No enciende", technician = "Bladimir"))
                r.setRepairStatus(xiaomi, RepairStatus.DIAGNOSIS)
                created(xiaomi, at(0, 10, 20)); times(xiaomi, at(0, 10, 20), at(0, 10, 25))
                // REP-0004: en reparación, entrega hoy 6:00 p. m., debe RD$3,500.
                val iphone = r.saveRepair(RepairDraft(clientName = "Meris Serrano", clientPhone = "8295553344", brand = "Apple", model = "iPhone 13 Pro Max", problem = "Cambio de pantalla",
                    estimate = 350_000, estimatedAt = today + 18 * 3_600_000L, technician = "Bladimir", photos = photos("Frente" to 200, "Pantalla" to 210).joinToString(",")))
                r.setRepairStatus(iphone, RepairStatus.REPAIRING)
                created(iphone, at(1, 9, 30)); times(iphone, at(1, 9, 30), at(0, 9, 0))
                // REP-0005: esperando pieza.
                val moto = r.saveRepair(RepairDraft(clientName = "Pedro Ruiz", clientPhone = "8495556677", brand = "Moto", model = "G 5G", problem = "Pin de carga", estimate = 100_000))
                r.setRepairStatus(moto, RepairStatus.PARTS, "Se pidió el pin de carga")
                created(moto, at(2, 15, 0)); times(moto, at(2, 15, 0), at(1, 10, 0))
                // REP-0006: la tablet de Nano, lista hace 9 días, ya pagada con un abono, avisada ayer, con fotos, diagnóstico y presupuesto aprobado.
                val lenovo = r.saveRepair(RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", deviceType = com.vitrinapos.data.DeviceTypes.TABLET, brand = "Lenovo",
                    model = "Tab M10 FHD Plus", color = "Gris", problem = "No carga", estimate = 200_000, diagnosisFee = 30_000, technician = "Bladimir Rodríguez Sánchez",
                    estimatedAt = today - 7 * day, photos = photos("Frente" to 160, "Atrás" to 240).joinToString(",")))
                r.addRepairDeposit(lenovo, 200_000, PaymentMethods.CASH)
                r.setRepairStatus(lenovo, RepairStatus.REPAIRING)
                r.setRepairApproval(lenovo, RepairInfo.WHATSAPP)
                r.setRepairDiagnosis(lenovo, "Puerto de carga sulfatado; se limpió y se cambió el flex.")
                r.setRepairStatus(lenovo, RepairStatus.READY)
                r.setRepairStatus(lenovo, RepairStatus.READY, RepairReturns.whatsAppNote(RepairMessages.READY_TITLE))
                r.setRepairPhotos(lenovo, r.repairById(lenovo)!!.photos.split(',') + photos("Golpe" to 20))
                created(lenovo, at(10, 15, 10), at(0, 9, 5))
                times(lenovo, at(10, 15, 10), at(10, 15, 10), at(10, 17, 49), at(10, 18, 2), at(10, 18, 10), at(9, 17, 49), at(1, 17, 50), at(0, 9, 5))
                r.db.repairQueries.setApproval(at(10, 18, 2), RepairInfo.WHATSAPP, lenovo)
                // REP-0007: Samsung lista hoy 4:10 p. m., sin avisar.
                val samsung = r.saveRepair(RepairDraft(clientName = "María Gómez", clientPhone = "8095559988", brand = "Samsung", model = "A54", problem = "Batería", estimate = 180_000,
                    photos = photos("Batería" to 120).joinToString(",")))
                r.setRepairStatus(samsung, RepairStatus.READY)
                created(samsung, at(1, 12, 0)); times(samsung, at(1, 12, 0), at(0, 16, 10))
                // REP-0008: iPhone 11 listo ayer.
                val i11 = r.saveRepair(RepairDraft(clientName = "Ana Díaz", clientPhone = "8095554433", brand = "", model = "iPhone 11", problem = "Cámara", estimate = 300_000))
                r.setRepairStatus(i11, RepairStatus.READY)
                created(i11, at(2, 12, 0)); times(i11, at(2, 12, 0), at(1, 11, 0))
                // REP-0009 y 0010: entregados hoy.
                val d1 = r.saveRepair(RepairDraft(clientName = "Nano Reyes", model = "iPhone 12 Pro Max", problem = "Tapa trasera", estimate = 30_000))
                deliver(d1, 30_000, at(0, 17, 19))
                val d2 = r.saveRepair(RepairDraft(clientName = "Luis Mena", brand = "Samsung", model = "Galaxy S21", problem = "Batería", estimate = 220_000))
                deliver(d2, 220_000, at(0, 14, 5))
                // Que las listas lean las fechas puestas a mano.
                r.driver.notifyListeners("repairOrder", "repairEvent")
                Data(g, lenovo, iphone)
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.Taller)
                if (screen != Screen.Taller) app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    private fun reset(r: Repository) {
        PhotoViewerPreview.openFor = null; PhotoViewerPreview.index = 0; ReadyPromptPreview.openFor = null
        r.metaPut("taller.vista", "lista")
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = seed("taller-tablero-shots")
        val g = d.g
        data class S(val name: String, val screen: Screen, val sizes: List<String>, val pre: () -> Unit)
        val list = listOf(
            S("1-dashboard-lista", Screen.Taller, listOf("pc", "cel")) {},
            S("2-dashboard-tablero", Screen.Taller, listOf("pc")) { g.repo.metaPut("taller.vista", "tablero") },
            S("3-perfil-con-agregados", Screen.RepairDetail(d.lenovo), listOf("pc", "cel")) {},
            S("4-listo-whatsapp", Screen.RepairDetail(d.lenovo), listOf("pc", "cel")) { ReadyPromptPreview.openFor = d.lenovo },
            S("5-visor-fotos", Screen.RepairDetail(d.lenovo), listOf("pc", "cel")) { PhotoViewerPreview.openFor = d.lenovo; PhotoViewerPreview.index = 1 },
        )
        val guide = mapOf(
            "1-dashboard-lista-pc" to "taller-tablero-lista-pc", "1-dashboard-lista-cel" to "taller-tablero-celular",
            "2-dashboard-tablero-pc" to "taller-tablero-columnas-pc", "3-perfil-con-agregados-pc" to "taller-orden-fotos-pc",
            "4-listo-whatsapp-cel" to "taller-listo-whatsapp-celular", "5-visor-fotos-pc" to "taller-visor-fotos-pc", "5-visor-fotos-cel" to "taller-visor-fotos-celular",
        )
        try {
            for (s in list) for (suffix in s.sizes) {
                val (w, h) = if (suffix == "pc") 1440 to 900 else 412 to 892
                reset(g.repo); s.pre()
                if (dir != null) shot(g, w, h, if (suffix == "pc") 1.4f else 2f, s.screen) { img ->
                    File(dir, "${s.name}-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gname = guide["${s.name}-$suffix"]
                if (guia != null && gname != null) {
                    reset(g.repo); s.pre()
                    shot(g, w, h, 1f, s.screen) { img -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gname.webp").writeBytes(it.bytes) } }
                }
            }
            // La orden completa en el celular (alta), para revisar todo lo agregado.
            if (dir != null) {
                reset(g.repo)
                shot(g, 412, 2000, 2f, Screen.RepairDetail(d.lenovo)) { img -> File(dir, "3-perfil-completo-cel.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
                shot(g, 1440, 1300, 1.4f, Screen.RepairDetail(d.lenovo)) { img -> File(dir, "3-perfil-completo-pc.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            reset(g.repo)
            g.repo.close()
        }
    }
}
