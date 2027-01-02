package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SuperReports
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ReportTab
import com.vitrinapos.ui.screens.ReportsPreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reportes de súper en la pantalla (la maqueta aprobada): Resumen con lo vendido, los clientes, el ticket promedio y el
 * dinero parado; la hora pico con el consejo; por cajero lo que faltó o sobró en la caja; por categoría la que más deja y la
 * que deja poco; No se mueven con "No volver a pedir" (sale del pedido sugerido) y "Poner descuento a los seleccionados".
 */
@OptIn(ExperimentalTestApi::class)
class ReportesSuperUiTest {
    class Shop(val g: AppGraph, val products: Map<String, Long>)

    companion object {
        private val hourWeights = listOf(18, 35, 42, 50, 62, 88, 70, 48, 40, 52, 78, 100, 92, 60, 30) // de 7 a. m. a 9 p. m.

        /** El súper de la maqueta: seis categorías, tres cajeros, una semana de ventas por hora y cinco productos parados. */
        fun shop(name: String, scale: Int = 3): Shop {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            return runBlocking {
                val r = g.repo
                r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = ""))
                r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
                r.saveUser(null, "Luis", "1357", Roles.CASHIER, true)
                r.saveUser(null, "Carmen", "1122", Roles.CASHIER, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val ids = LinkedHashMap<String, Long>()
                // Categoría → (producto, precio, ganancia que deja sin el ITBIS).
                val cats = listOf(
                    "Bebidas" to listOf(Triple("Refresco Country Club 2 L", 12_000L, 0.18), Triple("Cerveza Presidente 650 ml", 20_000L, 0.18)),
                    "Víveres" to listOf(Triple("Arroz Selecto 10 lb", 59_000L, 0.12), Triple("Aceite Crisol 1 gl", 69_500L, 0.12)),
                    "Carnes" to listOf(Triple("Pollo entero", 38_000L, 0.22), Triple("Salami Induveca", 21_000L, 0.22)),
                    "Lácteos" to listOf(Triple("Leche Rica 1 L", 7_500L, 0.15), Triple("Queso de freír", 18_000L, 0.15)),
                    "Limpieza" to listOf(Triple("Cloro Clorox 1 gl", 14_500L, 0.28), Triple("Jabón Lavador", 4_500L, 0.28)),
                    "Cigarrillos" to listOf(Triple("Marlboro 20", 30_000L, 0.06)),
                )
                val sellers = ArrayList<Long>()
                for ((cat, list) in cats) {
                    val c = r.saveCategory(null, cat, 0)
                    for ((n, price, pct) in list) {
                        val cost = Math.round(price * (1 / 1.18 - pct))
                        val id = r.saveProduct(ProductDraft(null, n, "", c, null, cost, price, 5_000.0, 0.0, "und", true, true, null, ""))
                        ids[n] = id; sellers += id
                    }
                }
                // Los parados: costo y cuántos hay.
                val stale = listOf(Triple("Salsa inglesa Lea & Perrins", 18_000L, 24.0), Triple("Avena Quaker 2 lb", 22_000L, 18.0), Triple("Vino Gato Negro 750 ml", 45_000L, 12.0),
                    Triple("Detergente Ace 4 kg", 75_000L, 9.0), Triple("Atún Bumble Bee", 9_000L, 36.0))
                val viveres = r.categories.value.firstOrNull { it.name == "Víveres" }?.id
                for ((n, cost, qty) in stale) ids[n] = r.saveProduct(ProductDraft(null, n, "", viveres, null, cost, Math.round(cost * 1.5), qty + 1, 0.0, "und", true, true, null, ""))
                val now = Time.now()
                val day = SuperReports.DAY
                fun exec(sql: String) = r.driver.execute(null, sql, 0)
                // Una semana de ventas, más en la tarde (la pico a las 6 p. m.), repartidas entre los tres cajeros.
                val rnd = Random(7)
                val today = Time.startOfDay()
                val products = r.products.value.associateBy { it.id }
                for (d in 0..6) for ((i, w) in hourWeights.withIndex()) {
                    val n = Math.round(w * scale / 25.0).toInt()
                    repeat(n) {
                        val lines = List(1 + rnd.nextInt(3)) { CartLine.of(products.getValue(sellers[rnd.nextInt(sellers.size)]), (1 + rnd.nextInt(2)).toDouble()) }
                        val id = r.recordSale(lines, null, 0, PaymentMethods.CASH, lines.sumOf { Math.round(it.qty * it.price) }, null)
                        val who = rnd.nextInt(100).let { x -> if (x < 45) "Ana" else if (x < 76) "Luis" else "Carmen" }
                        val at = Time.addDays(today, -d) + (7 + i) * 3_600_000L + rnd.nextInt(3_500_000)
                        exec("UPDATE sale SET createdAt = $at, userName = '$who' WHERE id = $id")
                    }
                }
                // La última venta de los parados (el detergente nunca se ha vendido) y cuándo llegaron.
                for ((n, ago) in listOf("Salsa inglesa Lea & Perrins" to 74, "Avena Quaker 2 lb" to 81, "Vino Gato Negro 750 ml" to 66, "Atún Bumble Bee" to 62)) {
                    val p = r.productById(ids.getValue(n))!!
                    val id = r.recordSale(listOf(CartLine.of(p, 1.0)), null, 0, PaymentMethods.CASH, p.price, null)
                    exec("UPDATE sale SET createdAt = ${now - ago * day}, userName = 'Ana' WHERE id = $id")
                }
                for ((n, _, _) in stale) {
                    val pid = ids.getValue(n)
                    val arrived = if (n.startsWith("Detergente")) now - 70 * day else now - 120 * day
                    exec("UPDATE product SET createdAt = $arrived WHERE id = $pid")
                    exec("UPDATE stockMove SET createdAt = $arrived WHERE productId = $pid AND qty > 0")
                }
                // Los cierres de caja de la semana: Ana cuadró, a Luis le faltaron RD$350 en dos veces y a Carmen le sobraron RD$20.
                for ((who, exp, counted, ago) in listOf(Q("Ana", 1_250_000, 1_250_000, 1), Q("Ana", 980_000, 980_000, 3), Q("Luis", 870_000, 850_000, 2),
                    Q("Luis", 640_000, 625_000, 4), Q("Luis", 700_000, 700_000, 5), Q("Carmen", 510_000, 512_000, 2))) {
                    val closed = Time.addDays(today, -ago) + 20 * 3_600_000L
                    exec("INSERT INTO cashSession(openedAt, openingAmount, closedAt, expectedAmount, countedAmount, deviceId, userName) " +
                        "VALUES (${closed - 12 * 3_600_000L}, 200000, $closed, $exp, $counted, 'otro', '$who')")
                }
                Shop(g, ids)
            }
        }

        data class Q(val who: String, val exp: Long, val counted: Long, val ago: Int)
    }

    @Test
    fun resumenPorHoraPorCajeroYPorCategoria() {
        val sh = shop("reportes-super-ui", scale = 1)
        val g = sh.g
        for (phone in listOf(false, true)) app(g, phone, { ReportsPreview.tab = ReportTab.SUMMARY; it.selectTab(Screen.More); it.open(Screen.Reports) }) {
            waitFor { has("Ticket promedio") }
            // En el celular las pestañas se deslizan: las del final no están dibujadas.
            listOf("Resumen", "Por hora", "Por cajero", "Por categoría", "No se mueven").take(if (phone) 2 else 5).forEach { assertTrue(has(it), it) }
            assertTrue(has("Clientes"), "Clientes")
            assertTrue(has("Dinero parado en productos que no se mueven"), "Dinero parado en productos que no se mueven")
            waitFor { has("Hora pico:", substring = true) }
            waitFor { has("Cuadró ✓") || phone }
            if (!phone) assertTrue(has("−RD$350 (2 veces)"), "−RD$350 (2 veces)")
            waitFor { has("la que más deja") || phone }
            waitFor { has("deja poco") }
            // Lo de siempre sigue en el Resumen.
            assertTrue(has("Ganancia neta"), "Ganancia neta")
            assertTrue(has("Por forma de pago"), "Por forma de pago")
            onNode(hasTestTag("reporte-pestana-${ReportTab.CASHIERS}")).tap(); settle()
            waitFor { has("−RD$350 (2 veces)", substring = true) }
            waitFor { has("+RD$20", substring = true) }
            onNode(hasTestTag("reporte-pestana-${ReportTab.HOURS}")).tap(); settle()
            waitFor { has("Cada hora") }
            if (!phone) {
                onNode(hasTestTag("reporte-pestana-${ReportTab.CATEGORIES}")).tap(); settle()
                waitFor { has("Cigarrillos") && has("Bebidas") && has("Ganancia") }
            }
        }
        ReportsPreview.tab = ReportTab.SUMMARY
        g.repo.close()
    }

    @Test
    fun noSeMuevenConDescuentoYNoVolverAPedir() {
        val sh = shop("reportes-super-parados", scale = 1)
        val g = sh.g
        val r = g.repo
        val salsa = sh.products.getValue("Salsa inglesa Lea & Perrins")
        val avena = sh.products.getValue("Avena Quaker 2 lb")
        app(g, false, { ReportsPreview.tab = ReportTab.STALE; it.selectTab(Screen.More); it.open(Screen.Reports) }) {
            waitFor { has("Detergente Ace 4 kg") }
            assertTrue(has("nunca (llegó hace 70 días)"), "nunca (llegó hace 70 días)")
            assertTrue(has("hace 74 días"), "hace 74 días")
            waitFor { has("5 productos sin venderse en 60 días = ", substring = true) }
            // 90 días: ninguno (la avena se vendió hace 81 días y el detergente llegó hace 70).
            onNode(hasTestTag("dias-90")).tap(); settle()
            waitFor { has("Todos los productos con existencia se han vendido", substring = true) }
            onNode(hasTestTag("dias-60")).tap(); settle()
            waitFor { has("Detergente Ace 4 kg") }
            // Sin elegir nada, avisa.
            onNode(hasTestTag("no-volver-a-pedir")).tap(); settle()
            onNode(hasTestTag("parado-$avena")).tap(); settle()
            onNode(hasTestTag("no-volver-a-pedir")).tap()
            waitFor { r.db.productQueries.selectById(avena).executeAsOne().noReorder == 1L }
            waitFor { has("No se vuelve a pedir") }
            onNode(hasTestTag("parado-$salsa")).tap(); settle()
            onNode(hasTestTag("descuento-seleccionados")).tap(); settle()
            waitFor { has("Poner descuento a 1 producto") }
            onNode(hasTestTag("lote-10")).tap(); settle()
            onNode(hasTestTag("lote-poner")).tap()
            waitFor { r.db.productQueries.selectById(salsa).executeAsOne().discountPct == 10L }
        }
        // El pedido sugerido ya no trae la avena y dice cuántos no se vuelven a pedir.
        assertTrue(runBlocking { r.reorderSuggestions(30) }.none { it.product.id == avena })
        app(g, true, { it.selectTab(Screen.More); it.open(Screen.Reorder) }) {
            waitFor { has("1 producto con “No volver a pedir” no sale aquí · Ver") }
            onNode(hasTestTag("no-pedir-nota")).tap(); settle()
            waitFor { has("Volver a pedir") }
            onNodeWithText("Volver a pedir").tap()
            waitFor { r.db.productQueries.selectById(avena).executeAsOne().noReorder == 0L }
        }
        assertEquals(0L, r.db.productQueries.selectById(avena).executeAsOne().noReorder)
        ReportsPreview.tab = ReportTab.SUMMARY
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        runCatching(ok).exceptionOrNull()?.let { println("DEBUG excepción: $it") }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa en celular (412 × 3200) o computadora (1440 × 2000), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 3200 else 1440 to 2000
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
