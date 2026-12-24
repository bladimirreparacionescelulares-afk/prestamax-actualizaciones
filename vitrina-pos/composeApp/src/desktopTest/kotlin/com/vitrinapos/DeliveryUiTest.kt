package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.chargeDelivery
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.liveDeliveries
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.DeliveryPreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pedidos a domicilio en la pantalla (la maqueta aprobada): el tablero de la tienda de punta a punta (pedido nuevo →
 * preparar → salió → el mensajero cobra en efectivo → el cajero lo recibe → la caja cuadra) y que el mensajero solo ve
 * Mis entregas y Mi cuadre.
 */
@OptIn(ExperimentalTestApi::class)
class DeliveryUiTest {
    class Shop(val g: AppGraph, val admin: Long, val junior: Long, val arroz: Long, val aceite: Long, val pollo: Long, val maria: Long)

    @AfterTest fun off() = DeliveryPreview.reset()

    companion object {
        /** El súper de la maqueta: Ana (dueña y cajera), Junior (mensajero), arroz, aceite, pollo por libra y María. */
        fun shop(name: String): Shop {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            return runBlocking {
                val r = g.repo
                r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = "").copy(deliveryZones = "Los Mina:10000;Villa Duarte:15000"))
                val admin = r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
                val junior = r.saveUser(null, "Junior Batista", "1357", Roles.COURIER, true)
                val arroz = r.saveProduct(ProductDraft(null, "Arroz Selecto 10 lb", "ARZ", null, null, 40_000, 59_000, 80.0, 0.0, "und", true, true, null, ""))
                val aceite = r.saveProduct(ProductDraft(null, "Aceite Crisol 1 gl", "ACE", null, null, 50_000, 69_500, 30.0, 0.0, "und", true, true, null, ""))
                val pollo = r.saveProduct(ProductDraft(null, "Pollo entero", "POL", null, null, 6_000, 9_500, 60.0, 0.0, "lb", true, true, null, ""))
                val maria = r.saveClient(null, "María Pérez", "", "", "", "", "")
                Shop(g, admin, junior, arroz, aceite, pollo, maria)
            }
        }

        /** Un pedido como el de la maqueta (#58): 2 arroz, 1 aceite y el pollo que se pesa al preparar. */
        fun order(sh: Shop, pay: String = DeliveryPay.CASH, changeFor: Long = 300_000, courier: Long? = sh.junior, name: String = "", client: Long? = sh.maria,
                  address: String = "Calle 5 #12, Los Mina", weigh: Boolean = true): Long = runBlocking {
            val r = sh.g.repo
            fun l(id: Long, q: Double) = CartLine.of(r.db.productQueries.selectById(id).executeAsOne(), q)
            r.saveDelivery(Op.SaveDelivery(null, "u-${System.nanoTime()}", client, name, address = address, reference = "casa verde, frente al colmado", zone = "Los Mina",
                lines = listOf(l(sh.arroz, 2.0), l(sh.aceite, 1.0), l(sh.pollo, 4.0)), weigh = if (weigh) listOf(2) else emptyList(), fee = 10_000, pay = pay,
                changeFor = changeFor, courierId = courier, origin = com.vitrinapos.data.DeliveryOrigin.WHATSAPP))
        }
    }

    @Test
    fun tableroDeLaTiendaDePuntaAPunta() {
        val sh = shop("delivery-tablero")
        val g = sh.g
        val r = g.repo
        runBlocking { r.openCashSession(100_000) }
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val before = runBlocking { r.expectedCash(session) }
        // 1) Pedido nuevo desde la pantalla (computadora).
        app(g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("Pedidos a domicilio") }
            onNodeWithText("🆕 Nuevos").assertExists(); onNodeWithText("🧺 Preparando").assertExists()
            onNodeWithText("🛵 En camino").assertExists(); onNodeWithText("✅ Entregados hoy").assertExists()
            onNode(hasTestTag("nuevo-pedido")).tap(); settle()
            waitFor { has("Pedido nuevo") }
            onNode(hasTestTag("cliente-nombre") and hasSetTextAction()).performTextReplacement("José Díaz"); settle()
            onNode(hasTestTag("direccion") and hasSetTextAction()).performTextReplacement("Res. Las Palmas, Apto 3B"); settle()
            onNodeWithText("Los Mina · RD$100").tap(); settle()
            onNode(hasTestTag("agregar-producto")).tap(); settle()
            waitFor { has("Arroz Selecto 10 lb") }
            onAllNodesWithText("Arroz Selecto 10 lb").onFirst().tap(); settle()
            onNode(hasTestTag("elige-mensajero-${sh.junior}")).tap(); settle()
            // 590 + 100 de envío.
            waitFor { has("RD$690.00") }
            onNode(hasTestTag("guardar-pedido")).tap()
            waitFor { r.liveDeliveries().any { it.clientName == "José Díaz" } }
        }
        val id = r.liveDeliveries().single { it.clientName == "José Díaz" }.id
        assertEquals(sh.junior, r.deliveryById(id)!!.courierId)
        // 2) En el tablero: el pedido → Empezar a preparar → Salió.
        app(g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("#1 · José Díaz") }
            onNodeWithText("Paga al recibir · efectivo").assertExists()
            onNode(hasTestTag("pedido-1")).tap(); settle()
            waitFor { has("Imprimir para preparar") }
            onNodeWithText("Al salir se le manda al cliente: ", substring = true).assertExists()
            onNode(hasTestTag("empezar")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.PREP }
            onNode(hasTestTag("salio")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.OUT }
        }
        // 3) El mensajero cobra en efectivo (su celular): le dan RD$1,000.
        r.currentUser.value = r.db.appUserQueries.selectById(sh.junior).executeAsOne()
        app(g, phone = true, {}, userId = sh.junior) {
            waitFor { has("Mis entregas") }
            onNode(hasTestTag("llegue-1")).tap(); settle()
            waitFor { has("¿Cómo pagó?") }
            onNode(hasTestTag("recibi") and hasSetTextAction()).performTextReplacement("1000"); settle()
            waitFor { has("Devuelve: RD$310.00") }
            onNode(hasTestTag("entregado-cobrado")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.DONE }
        }
        assertEquals(before, runBlocking { r.expectedCash(session) })
        // 4) El cajero recibe el efectivo del mensajero y la caja cuadra.
        r.currentUser.value = r.db.appUserQueries.selectById(sh.admin).executeAsOne()
        app(g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🛵 Junior · cuadre del día") }
            onNodeWithText("Debe entregar en caja").assertExists()
            onNode(hasTestTag("recibir-${sh.junior}")).tap(); settle()
            onNode(hasTestTag("recibir-confirmar")).tap()
            waitFor { runBlocking { r.expectedCash(session) } == before + 69_000 }
        }
        assertTrue(r.deliveryById(id)!!.handoverId != null)
        g.repo.close()
    }

    @Test
    fun celularPestanasYPesarAlPreparar() {
        val sh = shop("delivery-celular")
        val g = sh.g
        val r = g.repo
        val id = order(sh)
        app(g, phone = true, { it.selectTab(Screen.More); it.open(Screen.Deliveries) }) {
            waitFor { has("Nuevos 1") }
            onNodeWithText("Preparando 0").assertExists()
            onNode(hasTestTag("pedido-1")).assertExists()
            onNodeWithText("Empezar a preparar").tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.PREP }
        }
        app(g, phone = true, { it.selectTab(Screen.More); it.open(Screen.Deliveries); it.open(Screen.DeliveryDetail(id)) }) {
            waitFor { has("Pollo entero · se pesa al preparar") }
            onNode(hasTestTag("pesar-2")).tap(); settle()
            onNode(hasTestTag("peso") and hasSetTextAction()).performTextReplacement("4.5"); settle()
            onNode(hasTestTag("peso-guardar")).tap()
            waitFor { r.deliveryById(id)!!.weigh.isEmpty() }
        }
        assertEquals(4.5, com.vitrinapos.data.Delivery.items(r.deliveryById(id)!!.items)[2].qty)
        g.repo.close()
    }

    @Test
    fun elMensajeroSoloVeMisEntregas() {
        val sh = shop("delivery-mensajero")
        val g = sh.g
        val r = g.repo
        val a = order(sh, weigh = false)
        val b = order(sh, pay = DeliveryPay.PAID, changeFor = 0, weigh = false)
        runBlocking { r.moveDelivery(a, DeliveryStatus.OUT) }
        r.currentUser.value = r.db.appUserQueries.selectById(sh.junior).executeAsOne()
        for (phone in listOf(true, false)) app(g, phone, {}, userId = sh.junior) {
            waitFor { has("Mis entregas") }
            onNodeWithText("Hoy · 2 por llevar").assertExists()
            onNodeWithText("Por llevar 2").assertExists()
            onNode(hasTestTag("llegue-1")).assertExists()
            onNode(hasTestTag("salir-2")).assertExists()
            onNodeWithText("Cobrar · efectivo").assertExists(); onNodeWithText("Ya pagó").assertExists()
            assertTrue(has("📞 Llamar") && has("💬 WhatsApp") && has("🗺️ Mapa"))
            // Nada del resto del programa: ni vender, ni catálogo, ni reportes, ni costos.
            for (t in listOf("Vender", "Catálogo", "Reportes", "Caja y bancos", "Configuración", "Inventario")) assertFalse(has(t), "el mensajero no debe ver $t")
            onNode(hasTestTag("mensajero-tab-1")).tap(); settle()
            waitFor { has("Mi cuadre") }
            onNodeWithText("Efectivo en tu mano").assertExists()
            onNodeWithText("Pedidos a domicilio → Junior → Recibir", substring = true).assertExists()
            onNode(hasTestTag("mensajero-tab-0")).tap(); settle()
        }
        // "Salir con este" desde su celular.
        app(g, phone = true, {}, userId = sh.junior) {
            waitFor { has("Mis entregas") }
            onNode(hasTestTag("salir-2")).tap()
            waitFor { r.deliveryById(b)!!.status == DeliveryStatus.OUT }
        }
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

    /** La app completa en celular (412 × 1900) o computadora (1440 × 1300), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, userId: Long? = null, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1900 else 1440 to 1300
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    val users = app.repo.db.appUserQueries.selectAll().executeAsList()
                    app.repo.currentUser.value = userId?.let { id -> users.first { it.id == id } } ?: users.first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
