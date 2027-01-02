package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.OrderLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReceiveDraft
import com.vitrinapos.data.Receiving
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.data.saveReceiving
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ReceiveDone
import com.vitrinapos.ui.screens.ReceivePreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Recibir mercancía (la maqueta aprobada), en la computadora (1440×900) y el celular (412×892): el pedido a medio recibir
 * (completo, faltan, costo subió, sobran, no estaba en el pedido y no llegó) y "✅ Mercancía recibida". Una en modo oscuro.
 *   ./gradlew :composeApp:desktopTest --tests '*RecibirShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
class RecibirShots {
    private class Data(val g: AppGraph, val order: Long, val done: ReceiveDone)

    private fun setup(): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("recibir-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 18.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val sp = r.saveSupplier(null, "Distribuidora Del Caribe", "", "8095550101", "", "101555551", "", "")
            fun p(name: String, code: String, cost: Long, price: Long) =
                runBlocking { r.saveProduct(ProductDraft(null, name, code, null, sp, cost, price, 0.0, 0.0, "und", false, true, null, "")) }
            val leche = p("Leche Rica 1 L", "7460001000011", 8_200, 11_000)
            val arroz = p("Arroz Selecto 10 lb", "7460001000028", 54_000, 69_500)
            val aceite = p("Aceite Crisol 1 gl", "7460001000035", 58_500, 76_000)
            val malta = p("Malta Morena 12 oz", "7460001000066", 2_800, 4_000)
            val galletas = p("Galletas Guarina", "7460001000059", 4_500, 6_500)
            val salsa = p("Salsa Victorina", "7460001000042", 3_800, 5_500)
            val order = r.savePurchaseOrder(null, sp, "", listOf(OrderLine(leche, 48.0, 8_200), OrderLine(arroz, 20.0, 54_000), OrderLine(aceite, 12.0, 58_500),
                OrderLine(malta, 72.0, 2_800), OrderLine(salsa, 24.0, 3_800)))
            var lines = Receiving.fromOrder(SupplierOrders.parse(r.purchaseOrderById(order)!!.lines)) { r.db.productQueries.selectById(it).executeAsOneOrNull()?.cost }
            lines = lines.map {
                when (it.productId) {
                    leche -> it.copy(arrived = 48.0, checked = true)
                    arroz -> it.copy(arrived = 18.0, checked = true)
                    aceite -> it.copy(arrived = 12.0, cost = 61_200, checked = true)
                    malta -> it.copy(arrived = 84.0, checked = true)
                    salsa -> it.copy(checked = true)
                    else -> it
                }
            }
            lines = Receiving.scan(lines, galletas, 4_500, qty = 6.0).first
            // Galletas antes de la salsa, como en la maqueta.
            lines = lines.sortedBy { listOf(leche, arroz, aceite, malta, galletas, salsa).indexOf(it.productId) }
            r.saveReceiving(order, sp, "Distribuidora Del Caribe", ReceiveDraft(lines, "B0100004521", paymentMethod = PaymentMethods.CREDIT))
            val names = mapOf(arroz to "Arroz Selecto 10 lb", salsa to "Salsa Victorina")
            val done = ReceiveDone(0, "Distribuidora Del Caribe", "B0100004521", 5, 168.0, 2_362_200, true, Receiving.dueAt(Time.now()),
                listOf(r.productById(aceite)!! to 80_000L), Receiving.missing(lines), names, order, "8095550101")
            Data(g, order, done)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(g: AppGraph, w: Int, h: Int, density: Float, screen: Screen, out: (Image) -> Unit) {
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            App(g) { app ->
                app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                app.selectTab(Screen.More)
                app.open(Screen.Purchases)
                if (screen != Screen.Purchases) app.open(screen)
            }
        }.use { sc ->
            var t = 0L
            repeat(140) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            sc.render(t).use(out)
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val d = setup()
        val g = d.g
        val list = listOf<Triple<String, Screen, () -> Unit>>(
            Triple("4a-recibir-mercancia", Screen.ReceiveGoods(d.order)) { ReceivePreview.last = "Leche Rica 1 L" },
            Triple("4b-recibida-resumen", Screen.ReceiveGoods(d.order)) { ReceivePreview.done = d.done },
            Triple("4c-compras-recibiendo", Screen.Purchases) { },
        )
        val guideNames = mapOf("4a-recibir-mercancia-pc" to "recibir-mercancia-pc", "4a-recibir-mercancia-cel" to "recibir-mercancia-celular",
            "4b-recibida-resumen-cel" to "recibir-resumen-celular", "4c-compras-recibiendo-cel" to "recibir-compras-celular")
        try {
            for ((name, screen, pre) in list) for ((suffix, size) in listOf("pc" to (1440 to 900), "cel" to (412 to 892))) {
                ReceivePreview.reset(); pre()
                if (dir != null) shot(g, size.first, size.second, if (suffix == "pc") 1.4f else 2f, screen) { img ->
                    File(dir, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                val gn = guideNames["$name-$suffix"]
                if (guia != null && gn != null) { ReceivePreview.reset(); pre(); shot(g, size.first, size.second, 1f, screen) { img ->
                    img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(guia, "$gn.webp").writeBytes(it.bytes) }
                } }
            }
            if (dir != null) {
                ReceivePreview.reset()
                runBlocking { g.repo.updateSettings { it.copy(themeMode = "DARK") } }
                shot(g, 1440, 900, 1.4f, Screen.ReceiveGoods(d.order)) { img -> File(dir, "4a-recibir-mercancia-pc-oscuro.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            }
        } finally {
            ReceivePreview.reset()
            g.repo.close()
        }
    }
}
