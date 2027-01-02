package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.shopBlocks
import com.vitrinapos.data.savePromo
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.ui.screens.DeliveryPreview
import com.vitrinapos.ui.screens.ShopPreview
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Vitrina Pedidos en la pantalla: "Vender en la app" (el dueño lo configura y guarda) y aceptar o rechazar el pedido que llega de la app. */
@OptIn(ExperimentalTestApi::class)
class VitrinaPedidosUiTest {
    @AfterTest fun off() { DeliveryPreview.reset(); ShopPreview.reset() }

    companion object {
        val allDay = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, eta = "40-60", zoneTimes = mapOf("Los Mina" to "40-60", "Villa Duarte" to "40-60"))

        /** El súper de la maqueta con la página encendida, la malta 3x2 y el aceite en oferta. */
        fun shop(name: String): Pair<DeliveryUiTest.Shop, Long> {
            val sh = DeliveryUiTest.shop(name)
            val r = sh.g.repo
            val malta = runBlocking {
                r.updateSettings { it.copy(shopConfig = Shop.encode(allDay)).copy(bookingSlug = "super-la-esquina") }
                val m = r.saveProduct(com.vitrinapos.data.ProductDraft(null, "Malta Morena 12 oz", "MAL", null, null, 2_500, 4_500, 100.0, 0.0, "und", true, true, null, ""))
                r.db.productQueries.setOffer(69_500, "", sh.aceite)
                r.db.productQueries.setPrice(76_000, System.currentTimeMillis(), sh.aceite)
                r.savePromo(PromoDraft(name = "Malta 3x2", kind = Promotions.XY, productIds = listOf(m), buy = 3, pay = 2))
                m
            }
            return sh to malta
        }

        /** El pedido de la maqueta (#58) como si llegara de la página. */
        fun webOrder(sh: DeliveryUiTest.Shop, malta: Long, phone: String = "809-555-0142", name: String = "María Pérez"): Long = runBlocking {
            sh.g.repo.placeShopOrder(Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() },
                listOf(ShopItemReq(sh.arroz, 2.0), ShopItemReq(sh.aceite, 1.0), ShopItemReq(malta, 3.0), ShopItemReq(sh.pollo, 4.0)), name, phone,
                "Calle 5 #12, Los Mina", "casa verde, frente al colmado", "https://www.google.com/maps/search/?api=1&query=18.486100,-69.857200", "Los Mina",
                Shop.PAY_CASH, 300_000, Shop.SWAP, "El pollo picado en presas"))
        }
    }

    @Test
    fun elDuenoConfiguraVenderEnLaApp() {
        val (sh, _) = shop("vender-app")
        val r = sh.g.repo
        runBlocking { r.updateSettings { it.copy(shopConfig = "").copy(bookingSlug = "") } }
        ShopPreview.base = "https://reservas.vitrinapos.com"
        app(sh.g, phone = false, { it.selectTab(Screen.More); it.open(Screen.ShopSettings) }) {
            waitFor { has("Vender en la app") }
            onNodeWithText("Mi negocio aparece en Vitrina Pedidos").assertExists()
            onNodeWithText("Aparecer en el directorio").assertExists()
            onNode(hasTestTag("tienda-encendida")).tap(); settle()
            onNode(hasTestTag("tienda-enlace") and hasSetTextAction()).performTextReplacement("Súper La Esquina"); settle()
            onNode(hasTestTag("horario-domingo") and hasSetTextAction()).performTextReplacement("8:00 am - 1:00 pm"); settle()
            onNode(hasTestTag("tienda-solo")).tap(); settle()
            onNode(hasTestTag("tienda-productos-true")).tap(); settle()
            onNode(hasTestTag("tienda-minimo") and hasSetTextAction()).performTextReplacement("500"); settle()
            onNode(hasTestTag("pago-transferencia")).tap(); settle()
            onNode(hasTestTag("tienda-transferencia") and hasSetTextAction()).performTextReplacement("Banreservas 960-123456-7 a nombre de Súper La Esquina"); settle()
            // Fase 2: "Pedir sin cuenta" (encendido de entrada); apagado, solo con la cuenta de Vitrina Pedidos.
            onNodeWithText("Pedir sin cuenta").assertExists()
            onNode(hasTestTag("tienda-sin-cuenta")).tap(); settle()
            waitFor { has("El cliente entra con su cuenta de Vitrina Pedidos (correo confirmado) para pedir") }
            onNode(hasTestTag("tienda-guardar")).tap()
            waitFor { Shop.config(r.currentSettings()).on }
        }
        val s = r.currentSettings()
        val c = Shop.config(s)
        assertEquals("super-la-esquina", s.bookingSlug)
        assertTrue(c.autoAccept); assertTrue(c.onlyMarked); assertTrue(c.transfer); assertEquals(50_000, c.minimum); assertFalse(c.guest)
        assertEquals("07:00-21:00", c.hours[0]); assertEquals("08:00-13:00", c.hours[6])
        assertEquals("40-60", c.zoneTimes["Los Mina"])
        // Con el enlace guardado: Copiar y el QR para imprimir.
        app(sh.g, phone = false, { it.selectTab(Screen.More); it.open(Screen.ShopSettings) }) {
            waitFor { has("/t/super-la-esquina", substring = true) }
            onNode(hasTestTag("tienda-copiar")).assertExists(); onNode(hasTestTag("tienda-qr")).assertExists()
        }
    }

    @Test
    fun aceptarYRechazarElPedidoDeLaApp() {
        val (sh, malta) = shop("pedido-app")
        val r = sh.g.repo
        val id = webOrder(sh, malta)
        // En la computadora: el pedido nuevo de la app se abre solo, con lo de la maqueta.
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #1") }
            onNodeWithText("📱 Vitrina Pedidos").assertExists()
            onNodeWithText("María Pérez · 809-555-0142 · 1er pedido · cliente nuevo").assertExists()
            onNodeWithText("3 × Malta Morena 12 oz (3x2)").assertExists()
            onNodeWithText("1 × Aceite Crisol 1 gl (oferta)").assertExists()
            onNodeWithText("4 × Pollo entero · se pesa").assertExists()
            onNodeWithText("Cambiar por uno parecido").assertExists()
            onNodeWithText("Efectivo al recibir · cambio de RD$3,000").assertExists()
            onNode(hasTestTag("aceptar-app")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.PREP }
        }
        assertNotNull(r.shopOrderOf(id)!!.acceptedAt)
        assertEquals("40–60 min", r.shopOrderOf(id)!!.eta)
        // Otro pedido (otro teléfono): rechazar con el motivo, en el celular.
        val id2 = webOrder(sh, malta, phone = "829-555-0177", name = "José Díaz")
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.Deliveries); it.open(Screen.DeliveryDetail(id2)) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #2") }
            onNode(hasTestTag("rechazar-app")).tap(); settle()
            waitFor { has("¿Por qué no lo puedes tomar?") }
            onNodeWithText("No llegamos a esa zona").tap(); settle()
            onNodeWithText("Rechazar pedido").tap()
            waitFor { r.deliveryById(id2)!!.status == DeliveryStatus.VOID }
        }
        assertEquals("No llegamos a esa zona", r.shopOrderOf(id2)!!.rejectReason)
        assertEquals(DeliveryOrigin.APP, r.deliveryById(id2)!!.origin)
        assertTrue(Delivery.coordsIn(r.deliveryById(id)!!.mapLink) != null)
    }

    @Test
    fun clienteVerificadoConSuCuenta() {
        val (sh, malta) = shop("verificado")
        val r = sh.g.repo
        // Fase 2: el pedido hecho con la cuenta de Vitrina Pedidos (correo confirmado) sale "cliente verificado ✓".
        val id = runBlocking {
            r.placeShopOrder(Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() }, listOf(ShopItemReq(sh.arroz, 2.0), ShopItemReq(malta, 3.0)), "María Pérez",
                "809-555-0142", "Calle 5 #12, Los Mina", "casa verde", zone = "Los Mina", customerId = 12, verified = true))
        }
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #1") }
            onNodeWithText("María Pérez · 809-555-0142 · 1er pedido · cliente verificado ✓").assertExists()
            // Bloquearlo bloquea también su cuenta en este negocio.
            onNode(hasTestTag("bloquear-cliente")).tap(); settle()
            waitFor { has("El teléfono 809-555-0142 y su cuenta de Vitrina Pedidos ya no podrá pedir por la app. Puedes desbloquearlo en Vender en la app.") }
            onNodeWithText("Bloquear").tap()
            waitFor { r.shopBlocks().any { it.customerId == 12L } }
        }
        assertEquals(12L, r.shopOrderOf(id)!!.customerId)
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

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1900 else 1440 to 1300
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
