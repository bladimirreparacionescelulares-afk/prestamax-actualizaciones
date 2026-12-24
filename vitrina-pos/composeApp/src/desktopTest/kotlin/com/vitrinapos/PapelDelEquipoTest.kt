package com.vitrinapos

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.OrderStation
import com.vitrinapos.data.Orders
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Vender y cobrar en caja: lo que hace este equipo se ve estable en la pantalla de Vender. Un equipo que solo envía a la
 * caja nunca muestra "Cobrar" (ni en el primer cuadro), en el celular y en la computadora; si el administrador le cambia
 * el papel, la pantalla cambia sola. Y un equipo nuevo se anota solo en la lista al abrir la app, sin el permiso de
 * Configuración.
 */
@OptIn(ExperimentalTestApi::class)
class PapelDelEquipoTest {
    private lateinit var product: com.vitrinapos.db.Product

    private fun graph(stations: (String) -> List<OrderStation>): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("papel").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(r.settings.value.copy(businessName = "Ferretería Los Pinos", onboarded = true, modTaller = false, currencySymbol = "RD$",
                requireCash = false).copy(ordersOn = true))
            r.saveUser(null, "Ana", "1111", Roles.ADMIN, true)
            r.saveUser(null, "Luis", "2222", Roles.SELLER, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Ana" }
            product = r.productById(r.saveProduct(ProductDraft(null, "Taladro DeWalt 20 V", "TAL-20", null, null, 500_000, 895_000, 6.0, 1.0, "und", true, true, null, "")))!!
            r.updateSettings { it.copy(orderStations = Orders.encodeStations(stations(r.deviceId))) }
        }
        return g
    }

    /** Los textos de los botones de cobrar que se ven ("Cobrar", "Cobrar RD$ …"). */
    private fun SkikoComposeUiTest.chargeButtons(): List<String> =
        onAllNodesWithText("Cobrar", substring = true).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            .filter { it.startsWith("Cobrar") }

    private fun SkikoComposeUiTest.sendButtons(): Int = onAllNodesWithText("Enviar a caja", substring = true).fetchSemanticsNodes().size

    /** Avanza la pantalla (y deja trabajar a la base) hasta que [check] se cumpla, como mucho unos 6 segundos. */
    private fun SkikoComposeUiTest.until(what: String, check: () -> Boolean) {
        repeat(60) { if (check()) return; mainClock.advanceTimeBy(200); Thread.sleep(100) }
        assertTrue(check(), what)
    }

    private fun run(g: AppGraph, phone: Boolean, user: String, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 860 else 1280 to 800
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == user }
                    if (app.cart.isEmpty()) app.cart.add(CartLine.of(product, 1.0))
                    app.selectTab(Screen.Pos)
                    state = app
                }
            }
            block(state!!)
        }
    }

    @Test
    fun unEquipoQueSoloEnviaACajaNuncaMuestraCobrar() {
        val g = graph { me -> listOf(OrderStation(me, "Mostrador", "Computadora", sells = true, charges = false)) }
        for (phone in listOf(false, true)) run(g, phone, "Luis") { app ->
            // Desde el primer cuadro y mientras se acomoda la pantalla: "Enviar a caja", nunca "Cobrar".
            repeat(12) { i ->
                assertEquals(emptyList(), chargeButtons(), "cuadro $i (${if (phone) "celular" else "computadora"})")
                mainClock.advanceTimeBy(200)
            }
            assertTrue(sendButtons() > 0, "se ve Enviar a caja")
            // El administrador le pone que también cobra (desde otro equipo): la pantalla cambia sola.
            runBlocking { app.repo.updateSettings { s -> s.copy(orderStations = Orders.encodeStations(Orders.stations(s).map { it.copy(charges = true) })) } }
            until("aparece Cobrar") { chargeButtons().isNotEmpty() }
            // Y otra vez solo vende: "Cobrar" se va.
            runBlocking { app.repo.updateSettings { s -> s.copy(orderStations = Orders.encodeStations(Orders.stations(s).map { it.copy(charges = false) })) } }
            until("se va Cobrar") { chargeButtons().isEmpty() }
            repeat(5) { mainClock.advanceTimeBy(200); assertEquals(emptyList(), chargeButtons()) }
        }
        g.repo.close()
    }

    @Test
    fun unEquipoNuevoSeAnotaSoloSinElPermisoDeConfiguracion() {
        // Nadie anotó este equipo y quien abre la app es un vendedor (no tiene el permiso de Configuración).
        val g = graph { emptyList() }
        run(g, phone = false, user = "Luis") { app ->
            until("el equipo se anotó") { Orders.stations(app.repo.currentSettings()).isNotEmpty() }
            val st = Orders.stations(app.repo.currentSettings()).single()
            assertEquals(app.repo.deviceId, st.id)
            // Con su papel de fábrica: la computadora vende y cobra.
            assertTrue(st.sells && st.charges && !st.delivers)
            assertEquals("Computadora", st.kind)
        }
        g.repo.close()
    }
}
