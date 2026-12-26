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
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ReentryPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Reingresar un equipo (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): la orden entregada con
 * "↻ Reingresar este equipo" y el historial del equipo, "¿Por qué vuelve?" y la recepción del reingreso.
 *   ./gradlew :composeApp:desktopTest --tests '*TallerReingresoShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class TallerReingresoShots {
    private class Data(val g: AppGraph, val iphone: Long)

    private fun setup(): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-reingreso-shots").toString())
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
            suspend fun deliver(id: Long, total: Long) {
                r.setRepairStatus(id, RepairStatus.READY)
                r.deliverRepair(id, listOf(CartLine(null, "Mano de obra", "", 1.0, total, 0, false, null, false, service = true)), true, PaymentMethods.CASH, total)
            }
            fun dates(id: Long, created: Long, delivered: Long?) {
                r.driver.execute(null, "UPDATE repairOrder SET createdAt = $created, updatedAt = ${delivered ?: created}" +
                    (delivered?.let { ", deliveredAt = $it" } ?: "") + " WHERE id = $id", 0)
            }
            val imei = "350777735227521"
            // REP-0001: la primera vez del iPhone (pantalla, garantía vencida).
            val first = r.saveRepair(RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", brand = "", model = "iPhone 12 Pro Max", serial = imei, color = "Azul",
                problem = "Cambio de pantalla", estimate = 550_000, technician = "Bladimir"))
            deliver(first, 550_000)
            val firstCreated = Time.addDays(today, -47) + 10 * 3_600_000L
            dates(first, firstCreated, firstCreated + 2 * day)
            // REP-0002: otro cliente.
            val other = r.saveRepair(RepairDraft(clientName = "María Gómez", brand = "Samsung", model = "A15", problem = "No carga", estimate = 120_000))
            dates(other, at(5, 9, 10), null)
            // REP-0003: el iPhone otra vez (tapa trasera y batería), entregado ayer por RD$300 y avisado por WhatsApp.
            val iphone = r.saveRepair(RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", brand = "", model = "iPhone 12 Pro Max", serial = imei, color = "Azul",
                problem = "Tapa trasera y batería", conditionText = "Tapa trasera=mal;Batería=mal", estimate = 30_000, technician = "Bladimir",
                notes = "Solo se le cobró 300 pesos porque ya había dejado 2,000 antes de hacer la factura y no se registró el abono."))
            r.setRepairStatus(iphone, RepairStatus.REPAIRING)
            deliver(iphone, 30_000)
            r.setRepairStatus(iphone, RepairStatus.DELIVERED, RepairReturns.whatsAppNote("Gracias"))
            dates(iphone, at(1, 16, 56), at(1, 17, 19))
            // Las horas del historial de la orden (ayer en la tarde).
            val events = r.repairEvents(iphone).sortedBy { it.id }
            val times = listOf(at(1, 16, 56), at(1, 16, 56), at(1, 16, 57), at(1, 17, 19), at(1, 17, 21))
            events.forEachIndexed { i, e -> r.driver.execute(null, "UPDATE repairEvent SET createdAt = ${times.getOrElse(i) { times.last() }} WHERE id = ${e.id}", 0) }
            // Que las listas lean las fechas puestas a mano (el UPDATE directo no les avisa).
            r.db.repairQueries.setNotes("", first)
            // REP-0004: otro cliente.
            r.saveRepair(RepairDraft(clientName = "Pedro Ruiz", brand = "Motorola", model = "G24", problem = "Pantalla", estimate = 250_000))
            Data(g, iphone)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.Taller)
                app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    private fun reset() { ReentryPreview.openFor = null; ReentryPreview.draft = null }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup()
        val g = d.g
        val list = listOf<Triple<String, Screen, () -> Unit>>(
            Triple("1-orden-entregada", Screen.RepairDetail(d.iphone)) { },
            Triple("2-por-que-vuelve", Screen.RepairDetail(d.iphone)) { ReentryPreview.openFor = d.iphone },
            Triple("3-reingreso", Screen.RepairReceive(reentryOf = d.iphone, returnKind = RepairReturns.NEW)) {
                ReentryPreview.draft = { it.copy(problem = "No carga · cambiar pin de carga", estimate = 80_000) }
            },
        )
        try {
            for ((name, screen, pre) in list) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                reset(); pre()
                if (dir != null) shot(g, size.first, size.second, if (suffix == "pc") 1.4f else 2f, screen) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                // La guía (a 1 punto por dp).
                val guideName = when ("$name-$suffix") {
                    "1-orden-entregada-pc" -> "taller-reingresar-pc"; "2-por-que-vuelve-cel" -> "taller-reingresar-motivo-celular"
                    "3-reingreso-pc" -> "taller-reingreso-recepcion-pc"; else -> null
                }
                if (guia != null && guideName != null) shot(g, size.first, size.second, 1f, screen) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$guideName.webp").writeBytes(it.bytes) }
                }
            }
            // Una en modo oscuro: la recepción del reingreso en el celular.
            if (dir != null) {
                reset()
                ReentryPreview.draft = { it.copy(problem = "No carga · cambiar pin de carga", estimate = 80_000) }
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                shot(g, 412, 892, 2f, Screen.RepairReceive(reentryOf = d.iphone, returnKind = RepairReturns.NEW)) { img ->
                    File(dir, "3-reingreso-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        } finally {
            reset()
            g.repo.close()
        }
    }
}
