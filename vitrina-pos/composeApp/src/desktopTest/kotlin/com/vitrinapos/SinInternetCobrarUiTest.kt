package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Roles
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PointsPreview
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Sin internet (nivel 40), en la pantalla: Cobrar con saldo a favor o con puntos dice "Sin internet: se confirma al
 * conectarse" y la venta queda en la cola; "Nuevo fiado" dice que necesita internet (el cobro de cuotas sí funciona).
 * En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class SinInternetCobrarUiTest {
    /** La red cortada: todo lo que va a la nube falla y la app ya lo sabe. */
    private object SinRed : RemoteGateway {
        override val knownOffline = true
        override suspend fun execute(op: Op, opId: String): JsonElement = throw OfflineException("Sin internet")
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private class Sample(val g: AppGraph, val cart: List<CartLine>, val maria: com.vitrinapos.db.Client)

    private fun sample(name: String): Sample {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            r.updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true))) }
            val arroz = r.productById(r.saveProduct(ProductDraft(null, "Arroz Selecto 10 lb", "", null, null, 29_500, 59_000, 100.0, 1.0, "und", true, true, null, "")))!!
            val maria = r.clientById(r.saveClient(null, "María Pérez", "809-555-0142", "", "", "", ""))!!
            r.giveClientCredit(maria.id, 20_000, "Devolución")
            r.adjustPoints(maria.id, 500, "Puntos de antes")
            r.remote = SinRed
            Sample(g, listOf(CartLine.of(arroz, 1.0)), maria)
        }
    }

    @Test
    fun saldoAFavorSinInternet() {
        val s = sample("saldo-sin-internet")
        PointsPreview.reset()
        for (phone in listOf(false, true)) app(s, phone) {
            waitFor { has("Cobrar venta") }
            onNodeWithTag("cobro-saldo").assertExists()
            assertTrue(onAllNodesWithTag("saldo-sin-internet").fetchSemanticsNodes().isEmpty())
            onNode(hasText("Usar")).tap(); settle()
            waitFor { has("Paga con saldo a favor") }
            onNodeWithTag("saldo-sin-internet").assertExists()
            assertTrue(has(OfflineQueue.CONFIRM_TEXT))
        }
        // Cobrar: RD$200 con saldo y RD$390 en efectivo; la venta queda pendiente y el saldo de aquí baja a 0.
        app(s, false) {
            waitFor { has("Cobrar venta") }
            onNode(hasText("Usar")).tap(); settle()
            waitFor { has("Cobrar · RD$390.00", substring = true) }
            onNode(hasText("Cobrar · RD$390.00", substring = true)).tap()
            waitFor { s.g.repo.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().isNotEmpty() }
        }
        val r = s.g.repo
        val sale = r.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().single()
        assertTrue(sale.number < 0, "venta pendiente")
        assertEquals(20_000, sale.creditPaid)
        assertEquals(0, r.db.clientCreditQueries.balanceOf(s.maria.id).executeAsOne())
        assertEquals(1, r.db.syncQueries.outboxAll().executeAsList().size)
        r.remote = null
        r.close()
    }

    @Test
    fun puntosSinInternet() {
        val s = sample("puntos-sin-internet")
        for (phone in listOf(false, true)) {
            PointsPreview.reset(); PointsPreview.on = true; PointsPreview.wanted = 300
            app(s, phone) {
                waitFor { has("Cobrar venta") }
                waitFor { onAllNodesWithTag("puntos-sin-internet").fetchSemanticsNodes().isNotEmpty() }
                assertTrue(has(OfflineQueue.CONFIRM_TEXT))
            }
        }
        PointsPreview.reset()
        s.g.repo.remote = null
        s.g.repo.close()
    }

    @Test
    fun nuevoFiadoSinInternetDiceQueNecesitaInternet() {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("fiado-sin-internet").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, themeMode = "LIGHT"))
            r.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
            r.saveUser(null, "Bladimir", "1357", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            r.remote = SinRed
        }
        for (phone in listOf(false, true)) {
            var state: AppState? = null
            val (w, h) = if (phone) 412 to 1900 else 1440 to 1300
            SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
                mainClock.autoAdvance = false
                setContent {
                    App(g) { app ->
                        app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                        app.selectTab(Screen.Fiados); state = app
                    }
                }
                settle()
                waitFor { onAllNodesWithTag("nuevo-fiado").fetchSemanticsNodes().isNotEmpty() }
                onNode(hasTestTag("nuevo-fiado")).tap(); settle()
                assertEquals(Fiados.NEW_OFFLINE_TEXT, state!!.lastToast)
                assertEquals("Necesita internet para crear el fiado (el cobro de cuotas sí funciona sin internet)", state!!.lastToast)
                assertTrue(state!!.current !is Screen.FiadoNew, "no abre el formulario")
            }
        }
        g.repo.remote = null
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(s: Sample, phone: Boolean, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1800 else 1280 to 1400
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(s.g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.clearCart()
                    s.cart.forEach { app.cart.add(it) }
                    app.cartClient = s.maria
                    app.selectTab(Screen.Pos); app.open(Screen.Checkout)
                    state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
