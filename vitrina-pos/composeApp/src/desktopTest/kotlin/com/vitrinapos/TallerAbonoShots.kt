package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDeposits
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.RepairReceivePreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * El abono que ya estaba en la caja y la nota de la orden (la maqueta aprobada), en la computadora (1440×900) y el celular
 * (412×892): recibir con "Ya está en la caja", la orden con la nota y su historial, la venta de la entrega y el reporte del
 * taller. Una en modo oscuro.
 *   ./gradlew :composeApp:desktopTest --tests '*TallerAbonoShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class TallerAbonoShots {
    private val left = Time.local(Time.now()).date.minus(DatePeriod(days = 2))

    private class Data(val g: AppGraph, val ready: Long, val delivered: Long, val sale: Long)

    private fun setup(): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-abono-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.openCashSession(1_500_000)
            suspend fun p(n: String, cost: Long, price: Long) = r.productById(r.saveProduct(ProductDraft(null, n, "", null, null, cost, price, 10.0, 0.0, "und", true, true, null, "")))!!
            val battery = p("Batería iPhone 12 Pro Max", 65_000, 130_000)
            val cover = p("Tapa trasera 12 Pro Max", 50_000, 100_000)
            val screen13 = p("Pantalla iPhone 13", 260_000, 450_000)
            val note = "Dejó el abono el ${RepairDeposits.short(left)} antes de registrar el equipo. Lleva batería y tapa trasera."
            suspend fun iphone12(): Long {
                val id = r.saveRepair(RepairDraft(clientName = "Juan Pérez", clientPhone = "8095550143", brand = "Apple", model = "iPhone 12 Pro Max", serial = "356712098765432",
                    problem = "Batería y tapa trasera", estimate = 230_000, deposit = 200_000), PaymentMethods.IN_DRAWER, left)
                r.setRepairNote(id, note)
                r.addRepairLine(id, battery.id, 1.0, 130_000)
                r.addRepairLine(id, cover.id, 1.0, 100_000)
                r.setRepairStatus(id, RepairStatus.READY)
                return id
            }
            // Otros entregados del mes (para el reporte).
            val a = r.saveRepair(RepairDraft(clientName = "María Gómez", brand = "", model = "iPhone 13", problem = "Pantalla", estimate = 550_000))
            r.addRepairLine(a, screen13.id, 1.0, 450_000)
            r.setRepairStatus(a, RepairStatus.READY)
            r.deliverRepair(a, listOf(CartLine(null, "Mano de obra", "", 1.0, 100_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 550_000)
            val b = r.saveRepair(RepairDraft(clientName = "Pedro Ruiz", brand = "Samsung", model = "A15", problem = "No carga", estimate = 620_000))
            r.setRepairStatus(b, RepairStatus.READY)
            r.deliverRepair(b, listOf(CartLine(null, "Mano de obra", "", 1.0, 620_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 620_000)
            // La del caso real, entregada (cobró RD$300), y otra igual lista para entregar.
            val delivered = iphone12()
            val sale = r.deliverRepair(delivered, emptyList(), true, PaymentMethods.CASH, 30_000)
            val ready = iphone12()
            Data(g, ready, delivered, sale)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                if (screen !is Screen.WorkshopReport && screen !is Screen.SaleDetail) app.selectTab(Screen.Taller)
                app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(70) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    private fun reset() { RepairReceivePreview.draft = null; RepairReceivePreview.step = 0; RepairReceivePreview.depositMethod = null; RepairReceivePreview.leftOn = null }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup()
        val g = d.g
        // El caso real: la orden lista debe RD$300 y la venta de la entrega cobró RD$300.
        assertEquals(30_000, runBlocking { g.repo.saleById(d.sale) }!!.total)
        assertEquals(200_000, runBlocking { g.repo.repairById(d.ready) }!!.deposit)
        val receive: () -> Unit = {
            RepairReceivePreview.draft = RepairDraft(clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12 Pro Max", problem = "Batería y tapa trasera",
                estimate = 230_000, deposit = 200_000, notes = "Dejó el abono el ${RepairDeposits.short(left)} antes de registrar el equipo. Lleva batería y tapa trasera.")
            RepairReceivePreview.step = 2
            RepairReceivePreview.depositMethod = PaymentMethods.IN_DRAWER
            RepairReceivePreview.leftOn = RepairDeposits.dmy(left)
        }
        val list = listOf<Triple<String, Screen, () -> Unit>>(
            Triple("1-recibir-abono", Screen.RepairReceive(), receive),
            Triple("2-orden-nota", Screen.RepairDetail(d.ready)) { },
            Triple("3-venta-nota", Screen.SaleDetail(d.sale)) { },
            Triple("4-reporte-taller", Screen.WorkshopReport) { },
        )
        try {
            for ((name, screen, pre) in list) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                reset(); pre()
                if (dir != null) shot(g, size.first, size.second, if (suffix == "pc") 1.4f else 2f, screen) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                // La guía (a 1 punto por dp).
                val guideName = when ("$name-$suffix") {
                    "1-recibir-abono-pc" -> "taller-abono-en-caja-pc"; "2-orden-nota-pc" -> "taller-nota-orden-pc"
                    "3-venta-nota-cel" -> "taller-venta-nota-celular"; "4-reporte-taller-pc" -> "taller-reporte-nota-pc"; else -> null
                }
                if (guia != null && guideName != null) shot(g, size.first, size.second, 1f, screen) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$guideName.webp").writeBytes(it.bytes) }
                }
            }
            // Una en modo oscuro: la orden con la nota en el celular.
            if (dir != null) {
                reset()
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                shot(g, 412, 892, 2f, Screen.RepairDetail(d.ready)) { img -> File(dir, "2-orden-nota-cel-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            reset()
            g.repo.close()
        }
    }
}
