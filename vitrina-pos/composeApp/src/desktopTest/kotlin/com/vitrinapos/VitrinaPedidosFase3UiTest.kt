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
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.deliveryById
import com.vitrinapos.data.moveDelivery
import com.vitrinapos.data.placeShopOrder
import com.vitrinapos.data.shopLinkOf
import com.vitrinapos.data.shopOrderOf
import com.vitrinapos.data.shopQuote
import com.vitrinapos.ui.screens.DeliveryPreview
import com.vitrinapos.ui.screens.ShopPreview
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Vitrina Pedidos, fase 3 en la pantalla: vincular la cuenta de Vitrina Pedidos con el cliente (desde el pedido y desde la
 * ficha del cliente, y desvincular) y el pedido pagado con "Tarjeta ahora" que se entrega sin cobrar (la venta va con tarjeta).
 */
@OptIn(ExperimentalTestApi::class)
class VitrinaPedidosFase3UiTest {
    @AfterTest fun off() { DeliveryPreview.reset(); ShopPreview.reset() }

    companion object {
        /** Un pedido de la app hecho con la cuenta 12 (María, mismo teléfono que su ficha). */
        fun accountOrder(sh: DeliveryUiTest.Shop, malta: Long, customer: Long = 12, pay: String = Shop.PAY_CASH, paymentId: Long? = null): Long = runBlocking {
            sh.g.repo.placeShopOrder(Op.PlaceShopOrder(Shop.newCode { (Math.random() * it).toInt() }, listOf(ShopItemReq(sh.arroz, 2.0), ShopItemReq(malta, 3.0)), "María Pérez",
                "809-555-0142", "Calle 5 #12, Los Mina", "casa verde", zone = "Los Mina", pay = pay, customerId = customer, verified = true, paymentId = paymentId))
        }

        /** El cobro de "Tarjeta ahora" aprobado (la práctica de la pasarela). */
        fun approvedPayment(sh: DeliveryUiTest.Shop, amount: Long): Long {
            val r = sh.g.repo
            val pid = r.applyLocal(Op.StartPayment(Payments.SHOP, Payments.PRACTICE, Payments.PRACTICE, "V" + System.nanoTime(), clientName = "María Pérez",
                concept = "Pedido Vitrina Pedidos", amount = amount)).toString().trim('"').toLong()
            r.applyLocal(Op.SetPaymentResult(pid, Payments.APPROVED, "PR1234", "Visa ••1111"))
            return pid
        }
    }

    @Test
    fun vincularDesdeElPedidoYDesdeLaFicha() {
        val (sh, malta) = VitrinaPedidosUiTest.shop("vincular-app")
        val r = sh.g.repo
        runBlocking { r.saveClient(sh.maria, "María Pérez", "809-555-0142", "", "", "", "") }
        val id = accountOrder(sh, malta)
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #1") }
            onNodeWithText("Pidió con su cuenta de Vitrina Pedidos").assertExists()
            onNode(hasTestTag("vincular-app")).tap(); settle()
            waitFor { has("Vincular con su cuenta de Vitrina Pedidos") && has("mismo teléfono") }
            onNode(hasTestTag("vincular-${sh.maria}")).tap()
            waitFor { r.shopLinkOf(12)?.clientId == sh.maria }
            waitFor { has("🔗 Vinculado con el cliente María Pérez") }
        }
        assertEquals(12L, r.shopOrderOf(id)!!.customerId)
        // En la ficha del cliente: vinculada; desvincular y volver a vincular (pidió con su teléfono).
        app(sh.g, phone = true, { it.selectTab(Screen.More); it.open(Screen.Clients); it.open(Screen.ClientDetail(sh.maria)) }) {
            waitFor { has("🔗 Su cuenta está vinculada") }
            onNode(hasTestTag("ficha-desvincular")).tap(); settle()
            waitFor { has("Desvincular la cuenta") }
            onAllNodesWithText("Desvincular").fetchSemanticsNodes().size.let { assertEquals(2, it) }
            onAllNodesWithText("Desvincular")[1].tap()
            waitFor { r.shopLinkOf(12) == null }
            waitFor { has("Pidió por la app con su teléfono") }
            // (La misma operación de hace un momento se toma como un toque repetido: se espera un poco.)
            Thread.sleep(2_600)
            onNode(hasTestTag("ficha-vincular")).tap()
            waitFor { r.shopLinkOf(12)?.clientId == sh.maria }
        }
        assertNull(r.shopLinkOf(99))
    }

    @Test
    fun pedidoPagadoConTarjetaSeEntregaYLaVentaVaConTarjeta() {
        val (sh, malta) = VitrinaPedidosUiTest.shop("tarjeta-app")
        val r = sh.g.repo
        runBlocking { r.updateSettings { it.copy(payPractice = true).copy(shopConfig = Shop.encode(VitrinaPedidosUiTest.allDay.copy(cardNow = true, cardProvider = Payments.PRACTICE))) } }
        val total = r.shopQuote(listOf(ShopItemReq(sh.arroz, 2.0), ShopItemReq(malta, 3.0)), "Los Mina").total
        val pid = approvedPayment(sh, total)
        val id = accountOrder(sh, malta, pay = Shop.PAY_CARD_NOW, paymentId = pid)
        assertEquals(DeliveryPay.ONLINE, r.deliveryById(id)!!.pay)
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("🔔 Pedido nuevo de la app · #1") }
            waitFor { has("Pagado · tarjeta ✓ Visa ••1111") }
            onNode(hasTestTag("aceptar-app")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.PREP }
        }
        runBlocking { r.moveDelivery(id, DeliveryStatus.OUT, sh.junior) }
        // La tienda lo entrega: no hay nada que cobrar.
        DeliveryPreview.detailId = id
        app(sh.g, phone = false, { it.selectTab(Screen.Deliveries) }) {
            waitFor { has("Llegó · cobrar aquí") }
            onNode(hasTestTag("cobrar-tienda")).tap(); settle()
            waitFor { has("💳 Ya pagó con tarjeta en la app: no cobres nada.") }
            onNodeWithText("RD$0.00").assertExists()
            onNode(hasTestTag("entregado-cobrado")).tap()
            waitFor { r.deliveryById(id)!!.status == DeliveryStatus.DONE }
        }
        val d = r.deliveryById(id)!!
        val sale = r.db.saleQueries.selectById(d.saleId!!).executeAsOne()
        assertEquals(PaymentMethods.CARD, sale.paymentMethod)
        assertEquals(total, sale.total)
        assertEquals(sale.id, r.db.paymentQueries.byId(pid).executeAsOne().saleId)
        assertTrue(r.db.saleQueries.selectById(sale.id).executeAsOne().balance == 0L)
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

