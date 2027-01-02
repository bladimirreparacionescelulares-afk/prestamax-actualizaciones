package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Op
import com.vitrinapos.data.OrderStation
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.CashCountPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Caja (contar el dinero, "Volver a contar", "Anotar conteo (sin cerrar)") y Caja y bancos (las cajas de cada equipo y las
 * que se quedaron abiertas), como en la maqueta: computadora 1440 × 900 (×1.4) y celular 412 × 892 (×2), más el celular
 * completo (-largo). Solo corre con -Dscreenshots=CARPETA.
 */
class CajaContarShots {
    companion object {
        /** El dueño, como en la maqueta. */
        const val OWNER = "Bladimir Rodríguez Sánchez"

        /** Hoy a las [h]:[m] (o un rato antes de ahora, si todavía no es esa hora). */
        fun todayAt(h: Int, m: Int): Long {
            val at = Time.startOfDay() + (h * 60L + m) * 60_000L
            if (at < Time.now() - 60_000L) return at
            // Todavía no es esa hora: un rato antes de ahora, pero siempre hoy (de madrugada no puede caer en ayer).
            return maxOf(Time.startOfDay() + 60_000L, Time.now() - (14 * 60L - h * 60L - m).coerceAtLeast(5) * 60_000L)
        }

        /**
         * Bladi Tech Celular en "imac-de-bladi": la caja abierta hoy a las 10:14 con RD$0, RD$2,095 en ventas en efectivo
         * (RD$1,250 con tarjeta y RD$800 por transferencia), un gasto de comida de RD$100 y un conteo de prueba a las 11:40
         * que cuadraba. Con [others], las cajas de otros 4 equipos que siguen abiertas de otros días.
         */
        fun sample(name: String, others: Boolean = true): AppGraph {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            runBlocking {
                r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 0.0, themeMode = "LIGHT", modTaller = false))
                r.metaPut("deviceName", "imac-de-bladi")
                r.saveUser(null, OWNER, "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                suspend fun p(n: String, price: Long) = r.productById(r.saveProduct(ProductDraft(null, n, "", null, null, price / 2, price, 50.0, 0.0, "und", true, true, null, "")))!!
                val mica = p("Mica de cristal", 30_000)
                val cover = p("Forro de silicón", 45_000)
                val charger = p("Cargador tipo C", 89_500)
                val cable = p("Cable lightning", 40_000)
                r.applyLocal(Op.OpenCash(0, r.deviceId, OWNER, at = todayAt(10, 14)))
                suspend fun sell(l: CartLine, method: String) = r.recordSale(listOf(l), null, 0, method, Math.round(l.qty * l.price), null)
                sell(CartLine.of(mica, 4.0), PaymentMethods.CASH) // 1,200
                r.applyLocal(Op.CashCount(r.deviceId, 120_000, "", OWNER, at = todayAt(11, 40)))
                sell(CartLine.of(charger, 1.0), PaymentMethods.CASH) // 895
                r.applyLocal(Op.CashMove(r.deviceId, CashMoveType.EXPENSE, 10_000, "comida", OWNER, at = todayAt(12, 59)))
                sell(CartLine.of(cover, 2.0).copy(price = 62_500), PaymentMethods.CARD) // 1,250
                sell(CartLine.of(cable, 2.0), PaymentMethods.TRANSFER) // 800
                if (others) {
                    val list = listOf(
                        Triple("celular-bladimir", "Celular de Bladimir", Pair(Time.addDays(Time.startOfDay(), -5) + (8 * 60 + 30) * 60_000L, 815_000L)),
                        Triple("tableta-mostrador", "Tableta del mostrador", Pair(Time.addDays(Time.startOfDay(), -4) + 9 * 3_600_000L, 450_000L)),
                        Triple("celular-viejo", "Celular viejo", Pair(Time.addDays(Time.startOfDay(), -9) + 10 * 3_600_000L, 400_000L)),
                        Triple("laptop", "Laptop", Pair(Time.addDays(Time.startOfDay(), -1) + (9 * 60 + 5) * 60_000L, 20_000L)),
                    )
                    list.forEach { (id, _, v) -> r.db.cashSessionQueries.open(v.first, v.second, id, OWNER) }
                    r.updateSettings { it.copy(orderStations = Orders.encodeStations(list.map { (id, n, _) -> OrderStation(id, n, "Celular", sells = true, charges = true) })) }
                }
            }
            return g
        }
    }

    private lateinit var dir: File

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) =
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            println("Captura: $name")
        }

    /** [setup] recibe si es el celular (en la computadora, Caja y bancos está en el menú de la izquierda). */
    private fun shoot(g: AppGraph, name: String, setup: (AppState, Boolean) -> Unit) {
        val app = @Composable { phone: Boolean -> App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(a, phone) } }
        scene("$name-pc", 1440, 900, 1.4f) { app(false) }
        scene("$name-cel", 412, 892, 2f) { app(true) }
        scene("$name-cel-largo", 412, 2300, 2f) { app(true) }
    }

    private fun banks(a: AppState, phone: Boolean) { if (phone) { a.selectTab(Screen.More); a.open(Screen.Banks) } else a.selectTab(Screen.Banks) }

    @Test
    fun capturas() {
        dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = sample("caja-contar-shots")
        try {
            CashCountPreview.bills = mapOf(100_000L to 1, 50_000L to 1, 10_000L to 4, 2_500L to 1, 1_000L to 2)
            shoot(g, "1-caja-contando") { a, phone -> banks(a, phone); a.open(Screen.Cash) }
            CashCountPreview.bills = emptyMap()
            shoot(g, "2-volver-a-contar") { a, phone -> banks(a, phone); a.open(Screen.Cash); a.toastAction("Todo quedó en 0 para volver a contar", "Deshacer", 60_000) {} }
            shoot(g, "3-caja-y-bancos") { a, phone -> banks(a, phone) }
        } finally {
            CashCountPreview.bills = emptyMap()
            g.repo.close()
        }
    }
}
