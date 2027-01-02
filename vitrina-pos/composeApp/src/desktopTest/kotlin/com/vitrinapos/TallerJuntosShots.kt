package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairHandoff
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.code
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** El taller de la maqueta: Milicen Ramos con 3 equipos (2 listos), Andrés con uno y Bebelo con otro. */
internal class JuntosData(val g: AppGraph, val iphone: Long, val oukitel: Long, val lenovo: Long, val samsung: Long, val lg: Long)

internal fun juntosSetup(name: String): JuntosData {
    System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
    val g = AppGraph(DesktopPlatform())
    val r = g.repo
    return runBlocking {
        r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", address = "Calle principal Angelina", phone = "849-409-8756",
            taxId = "1-31-12345-6", onboarded = true, currencySymbol = "RD$", requireCash = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = ""))
        r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        fun part(n: String, cost: Long, price: Long) = runBlocking { r.saveProduct(ProductDraft(null, n, "", null, null, cost, price, 4.0, 0.0, "und", true, true, null, "")) }
        val pOuk = part("Pantalla OUKITEL C61", 45_000, 80_000)
        val pLen = part("Pantalla Lenovo K10", 90_000, 150_000)
        val milicen = r.saveClient(null, "Milicen Ramos", "809-555-0142", "", "", "", "")
        val samsung = r.saveRepair(RepairDraft(clientId = milicen, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "Samsung", model = "A10",
            problem = "No enciende", diagnosisFee = 30_000))
        r.setRepairStatus(samsung, RepairStatus.DIAGNOSIS)
        val lg = r.saveRepair(RepairDraft(clientName = "Bebelo", clientPhone = "809-777-1212", brand = "LG", model = "V60 ThinQ", problem = "Revisión para diagnóstico"))
        r.setRepairStatus(lg, RepairStatus.DIAGNOSIS)
        val lenovo = r.saveRepair(RepairDraft(clientId = milicen, clientName = "Milicen Ramos", clientPhone = "809-555-0142", deviceType = com.vitrinapos.data.DeviceTypes.TABLET,
            brand = "Lenovo", model = "Tab K10", problem = "Cambio de pantalla", estimate = 230_000, deposit = 50_000))
        r.addRepairLine(lenovo, pLen, 1.0, 150_000)
        r.setRepairStatus(lenovo, RepairStatus.READY)
        val oukitel = r.saveRepair(RepairDraft(clientId = milicen, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61 Pro",
            problem = "Cambio de pantalla", estimate = 130_000))
        r.addRepairLine(oukitel, pOuk, 1.0, 80_000)
        r.setRepairStatus(oukitel, RepairStatus.READY)
        val iphone = r.saveRepair(RepairDraft(clientName = "Andrés Núñez", clientPhone = "809-333-4455", brand = "iPhone", model = "XS max", problem = "Cambio de pantalla", estimate = 160_000))
        r.setRepairStatus(iphone, RepairStatus.PARTS)
        JuntosData(g, iphone, oukitel, lenovo, samsung, lg)
    }
}

/** La mano de obra de cada orden, como la pone la pantalla. */
internal fun juntosHandoffs(d: JuntosData): List<RepairHandoff> = runBlocking {
    val r = d.g.repo
    listOf(d.oukitel to 50_000L, d.lenovo to 80_000L).map { (id, labor) ->
        val o = r.repairById(id)!!
        RepairHandoff(id, listOf(CartLine(null, "Reparación ${o.brand} ${o.model} (${o.code})", o.code, 1.0, labor, 0, true, null, false)), true)
    }
}

/**
 * Cobrar juntos varios equipos (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): el aviso azul
 * en la lista, la pregunta al tocar Entregar, la entrega de los 2 equipos con su cobro y el ticket único (58 y 80 mm).
 *   ./gradlew :composeApp:desktopTest --tests '*TallerJuntosShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class TallerJuntosShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, setup: (AppState) -> Unit, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.Taller)
                setup(app)
            }
        }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun ticketShot(t: Ticket, paper: Int, file: File) {
        ImageComposeScene(if (paper == 80) 760 else 560, 2200, Density(2f)) {
            Surface(Modifier.fillMaxSize(), color = Color(0xFF3B3F3E)) {
                Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.wrapContentSize().background(Color.White).padding(horizontal = 6.dp, vertical = 12.dp)) { TicketPreview(t) }
                }
            }
        }.use { sc -> file.writeBytes(sc.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = juntosSetup("taller-juntos-shots")
        val g = d.g
        val list = listOf<Pair<String, (AppState) -> Unit>>(
            "1-lista" to { _ -> },
            "2-preguntar" to { app -> app.deliverAsk = d.oukitel },
            "3-entregar-juntos" to { app -> app.open(Screen.RepairDeliverMany(listOf(d.oukitel, d.lenovo))) },
        )
        try {
            for ((name, setup) in list) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                if (dir != null) shot(g, size.first, size.second, if (suffix == "pc") 1.4f else 2f, setup) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val guideName = when ("$name-$suffix") {
                    "2-preguntar-pc" -> "taller-juntos-preguntar-pc"
                    "3-entregar-juntos-pc" -> "taller-juntos-entregar-pc"; else -> null
                }
                if (guia != null && guideName != null) shot(g, size.first, size.second, 1f, setup) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$guideName.webp").writeBytes(it.bytes) }
                }
            }
            if (dir != null) {
                // El celular entero (más alto), para ver el cobro debajo de los equipos.
                shot(g, 412, 1900, 2f, { app -> app.open(Screen.RepairDeliverMany(listOf(d.oukitel, d.lenovo))) }) { img ->
                    File(dir, "4-cobro-cel-completo.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                // El ticket único de la entrega, en 80 y 58 mm.
                val r = g.repo
                val saleId = runBlocking { r.deliverRepairs(juntosHandoffs(d), PaymentMethods.CASH, 350_000) }
                for (paper in listOf(80, 58)) {
                    val s = r.settings.value.copy(paperWidthMm = paper)
                    val t = runBlocking {
                        val orders = r.repairsOfSale(saleId)
                        Ticket.forSale(s, r.saleById(saleId)!!, r.saleItems(saleId), repair = orders.first(), repairs = orders,
                            deposits = orders.filter { it.deposit > 0 }.associate { it.id to r.repairDeposits(it) })
                    }
                    ticketShot(t, paper, File(dir, "5-ticket-$paper.png"))
                }
                // Después de cobrar: la lista sin el aviso (al Samsung ya no lo acompaña nadie).
                shot(g, 1440, 900, 1.4f, { }) { img -> File(dir, "6-lista-despues-pc.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            g.repo.close()
        }
    }
}
