package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.ui.screens.FiadoDraft
import com.vitrinapos.ui.screens.FiadoMorePreview
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.FiadoRoutePreview
import com.vitrinapos.ui.screens.fiadoStatementPdf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fiados de equipos, mejoras (90) en la pantalla (maqueta aprobada): revisar al cliente en el paso 1 (etiqueta, "No fiar" que
 * no deja seguir y el permiso del dueño), la tabla de reglas por tipo de equipo y su aviso en el paso 3, varios productos y el
 * vendedor en el paso 2, recuperar el equipo, anular quedándose una parte, la tarjeta de Inicio, la ruta de cobro, los
 * reportes nuevos (Excel, comisiones, pagos de más y mensajes) y el estado de cuenta en PDF.
 */
@OptIn(ExperimentalTestApi::class)
class FiadosMejorasUiTest {
    private val today get() = Time.local(Time.now()).date

    companion object {
        /** Pone la primera cuota pendiente de un fiado [daysAgo] días atrás. */
        fun lateBy(g: AppGraph, id: Long, daysAgo: Int) {
            val f = g.repo.db.fiadoQueries.byId(id).executeAsOne()
            val r = runBlocking { g.repo.fiadoRow(id)!! }
            val open = r.states.indexOfFirst { it.status != Debts.Status.PAID }
            val dates = Fiados.dueDates(Time.local(Time.now()).date.plus(DatePeriod(days = -daysAgo - 7 * open)), Fiados.WEEKLY, 0, r.cuotas.size)
            g.repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, Debts.encode(r.cuotas.mapIndexed { i, c -> c.copy(due = dates[i]) }), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        }

        /** Un protector y un cargador en el inventario (para "Agregar otro producto"). */
        fun accessories(g: AppGraph) = runBlocking {
            g.repo.saveProduct(ProductDraft(null, "Protector 9H", "P9H", null, null, 8_000, 25_000, 20.0, 0.0, "und", true, true, null, ""))
            g.repo.saveProduct(ProductDraft(null, "Cargador 25W", "C25", null, null, 9_000, 27_500, 15.0, 0.0, "und", true, true, null, ""))
        }
    }

    @Test
    fun paso1RevisaAlClienteYNoFiarPidePermiso() {
        val sh = FiadosUiTest.shop("fiados-revisar-ui")
        val g = sh.g
        val ana = g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne()
        lateBy(g, sh.ana, 12)
        // Ana: 12 días atrasada → "No fiar"; no deja seguir hasta que el dueño lo permita.
        FiadoNewPreview.step = 0
        FiadoNewPreview.draft = FiadoDraft(clientId = ana.clientId, name = "Ana Gómez", phone = ana.clientPhone)
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("Historial con nosotros") }
            waitFor { has("⛔ No fiar") }
            assertTrue(has("12 días atrasado", substring = true))
            assertTrue(has("No se puede hacer un fiado nuevo mientras tenga uno atrasado."))
            onNode(hasTestTag("seguir-fiado")).assertIsNotEnabled()
            onNode(hasTestTag("aviso-bloqueo")).assertExists()
            onNode(hasTestTag("permitir-fiar")).tap(); settle()
            waitFor { has("✓ Lo permitió Bladimir") }
            onNode(hasTestTag("seguir-fiado")).assertIsEnabled()
        }
        // María: paga a tiempo → "Buen pagador".
        val maria = g.repo.db.fiadoQueries.byId(sh.maria).executeAsOne()
        FiadoNewPreview.step = 0
        FiadoNewPreview.draft = FiadoDraft(clientId = maria.clientId, name = "María Pérez", phone = maria.clientPhone)
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("👍 Buen pagador") }
            assertTrue(has("6 de 6 (100 %)"))
            onNode(hasTestTag("seguir-fiado")).assertIsEnabled()
        }
        g.repo.close()
    }

    @Test
    fun lasReglasPorTipoDeEquipo() {
        val sh = FiadosUiTest.shop("fiados-reglas-ui")
        val g = sh.g
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoSettings) }) {
            waitFor { has("Inicial mínima y cuotas máximas") }
            onNode(hasTestTag("agregar-regla")).tap(); settle()
            waitFor { has("Agregar regla") }
            onNode(hasTestTag("regla-inicial")).performTextReplacement("40"); settle()
            onNode(hasTestTag("regla-cuotas")).performTextReplacement("12"); settle()
            onNode(hasTestTag("guardar-regla")).tap(); settle()
            waitFor { has("iPhone (todas las de marca Apple)") }
            onNode(hasTestTag("guardar-config-fiados")).tap()
            waitFor { g.repo.fiadoConfNow().cfg.rules.isNotEmpty() }
        }
        assertEquals(listOf(Fiados.DeviceRule(Fiados.IPHONE, 0, 40, 12)), g.repo.fiadoConfNow().cfg.rules)
        // Paso 3 con un iPhone: el aviso de la regla, las cuotas hasta 12 y "Seguir" bloqueado con poca inicial.
        val ip = g.repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("iPhone") }
        FiadoNewPreview.step = 2
        FiadoNewPreview.draft = FiadoDraft(name = "Carla Núñez", phone = "8095550160", productId = ip.id, device = ip.name, serialized = true, serial = "353912110000012",
            price = 4_500_000, down = 1_000_000, count = 12, first = DatePick.format(Fiados.firstDue(today, Fiados.WEEKLY, 5)))
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("iPhone: inicial mínima 40 % (RD$18,000) y máximo 12 cuotas.") }
            assertTrue(onAllNodes(hasTestTag("cuotas-16")).fetchSemanticsNodes().isEmpty(), "16 cuotas pasa la regla")
            onNode(hasTestTag("seguir-fiado")).assertIsNotEnabled()
            assertTrue(has("Sube la inicial o pide permiso al dueño"))
            onNode(hasTestTag("fiado-inicial")).performTextReplacement("18000"); settle()
            waitFor { runCatching { onNode(hasTestTag("seguir-fiado")).assertIsEnabled(); true }.getOrDefault(false) }
        }
        g.repo.close()
    }

    @Test
    fun paso2VariosProductosYElVendedor() {
        val sh = FiadosUiTest.shop("fiados-varios-ui")
        val g = sh.g
        accessories(g)
        runBlocking { g.repo.saveFiadoConf(g.repo.fiadoConfNow().cfg.copy(commissionPct = 3.0)) }
        FiadoNewPreview.step = 1
        FiadoNewPreview.draft = FiadoDraft(name = "Carla Núñez", phone = "8095550160", productId = sh.a15, device = "Galaxy A15 128 GB", serialized = true,
            serial = "356789012345679", price = 2_250_000, down = 450_000)
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("¿Qué se lleva?") }
            assertTrue(has("RD$22,500"))
            onNode(hasTestTag("agregar-producto")).tap(); settle()
            waitFor { has("Agregar otro producto") && has("Protector 9H") }
            onNode(hasTestTag("producto-P9H")).tap(); settle()
            onNode(hasTestTag("agregar-producto")).tap(); settle()
            waitFor { has("Cargador 25W") }
            onNode(hasTestTag("producto-C25")).tap(); settle()
            waitFor { has("RD$23,025") }
            onNode(hasTestTag("vendedor")).assertExists()
            assertTrue(has("Vendedor (comisión 3 % al saldarse)"))
            onNode(hasTestTag("menos-extra-1")).tap(); settle()
            waitFor { has("RD$22,750") }
        }
        g.repo.close()
    }

    @Test
    fun recuperarElEquipoDesdeLaFicha() {
        val sh = FiadosUiTest.shop("fiados-recuperar-ui")
        val g = sh.g
        FiadoMorePreview.sheet = "recuperar"
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoDetail(sh.ana)) }) {
            waitFor { has("Recuperar el equipo") && has("¿Cómo está?") }
            onNode(hasTestTag("le-queda")).assertExists()
            assertTrue(has("Cobrar lo que falta")); assertTrue(has("Perdonarlo"))
            onNode(hasTestTag("estado-REGULAR")).tap(); settle()
            onNode(hasTestTag("confirmar-recuperar")).tap()
            waitFor { g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne().status == Fiados.RECOVERED }
        }
        FiadoMorePreview.reset()
        val f = g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne()
        assertEquals(Fiados.FAIR_COND, f.recoverCond)
        assertEquals(500_000, f.recoverValue) // 40 % de RD$12,500
        assertTrue(g.repo.db.productQueries.selectActive().executeAsList().any { it.name == "Galaxy A05 · Usado" && it.stock == 1.0 })
        g.repo.close()
    }

    @Test
    fun anularQuedandoseUnaParte() {
        val sh = FiadosUiTest.shop("fiados-anular-ui")
        val g = sh.g
        val paid = runBlocking { g.repo.fiadoRow(sh.luis)!!.credits.sumOf { it.amount } }
        FiadoMorePreview.sheet = "anular"
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoDetail(sh.luis)) }) {
            waitFor { has("Anular y devolver el equipo") && has("Se queda el negocio por el uso") }
            onNode(hasTestTag("se-queda")).performTextReplacement("3000"); settle()
            waitFor { has(com.vitrinapos.data.Money.whole(paid - 300_000, "RD$")) }
            onNode(hasTestTag("motivo-anular")).performTextReplacement("Lo devolvió"); settle()
            onNode(hasTestTag("devolver-Transferencia")).tap(); settle()
            onNode(hasTestTag("confirmar-anular")).tap()
            waitFor { g.repo.db.fiadoQueries.byId(sh.luis).executeAsOne().status == Fiados.CANCELLED }
        }
        FiadoMorePreview.reset()
        assertTrue(Fiados.events(g.repo.db.fiadoQueries.byId(sh.luis).executeAsOne().events).last().text.contains("se queda RD$3,000 por el uso"))
        g.repo.close()
    }

    @Test
    fun laTarjetaDeInicioYLaRuta() {
        val sh = FiadosUiTest.shop("fiados-inicio-ui")
        val g = sh.g
        app(g, true, { it.selectTab(Screen.Home) }) { a ->
            waitFor { has("Fiados para cobrar hoy", substring = true) }
            onNode(hasTestTag("inicio-fiados-monto"), useUnmergedTree = true).assertExists()
            assertTrue(has("2 clientes · 1 atrasado"))
            onNode(hasTestTag("inicio-fiados")).tap(); settle()
            waitFor { a.current == Screen.Fiados && has("Para cobrar hoy", substring = true) }
            waitFor { has("Galaxy A05") && !has("Galaxy A15 128 GB") }
        }
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoRoute) }) {
            waitFor { has("Ruta de cobro") }
            onNode(hasTestTag("parada-1")).assertExists()
            onNode(hasTestTag("parada-2")).assertExists()
            // Primero el atrasado (Ana), después el de hoy (José).
            assertTrue(has("Ana Gómez")); assertTrue(has("Atrasado"))
            onNode(hasTestTag("ruta-cobrado")).assertExists()
            onNode(hasTestTag("cerrar-ruta")).tap(); settle()
            waitFor { has("Cierre de la ruta") }
        }
        g.repo.close()
    }

    @Test
    fun losReportesNuevosYElEstadoDeCuenta() {
        val sh = FiadosUiTest.shop("fiados-reportes-ui")
        val g = sh.g
        val ana = g.repo.db.fiadoQueries.byId(sh.ana).executeAsOne()
        g.repo.applyLocal(Op.SaveClientMsg(ana.clientId, ana.id, "18295550110", "¿Puedo pagar el viernes?"))
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoReports) }) {
            waitFor { has("Comisiones de vendedores") && has("Por devolver y mensajes") }
            onNode(hasTestTag("exportar-excel")).assertExists()
            waitFor { has("\"¿Puedo pagar el viernes?\"", substring = true) }
            onNode(hasTestTag("responder")).tap(); settle()
            waitFor { has("Responder a Ana Gómez") }
        }
        assertEquals(Fiados.MSG_SEEN, g.repo.db.fiadoQueries.msgsAll().executeAsList().single().status)
        app(g, false, { it.selectTab(Screen.Fiados) }) { a ->
            val file = runBlocking { a.fiadoStatementPdf(a.repo.fiadoRow(sh.maria)!!) }
            val text = org.apache.pdfbox.Loader.loadPDF(file).use { org.apache.pdfbox.text.PDFTextStripper().getText(it) }
            assertTrue(text.contains("Estado de cuenta"), text)
            assertTrue(text.contains("María Pérez"), text)
            assertTrue(text.contains("Inicial") && text.contains("Cuota 1"), text)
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

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1900 else 1440 to 1300
        var state: AppState? = null
        FiadoPreview.reset(); FiadoRoutePreview.reset()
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
        FiadoNewPreview.reset()
    }
}
