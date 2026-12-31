package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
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
import com.vitrinapos.data.code
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Taller: el abono que "ya está en la caja" al recibir el equipo (sin pedir la caja abierta, con el día en que lo dejó y
 * sin sumarse a la caja), "+ Abono" en la orden, la nota de la orden (cambiarla y su historial), la nota y el abono
 * anterior en la venta de la entrega y "Solo las que tienen nota" en el reporte del taller. En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class TallerAbonoTest {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val left: LocalDate get() = Time.local(Time.now()).date.minus(DatePeriod(days = 2))

    private fun graph(requireCash: Boolean): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-abono").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = requireCash, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    @Test
    fun recibirConElAbonoQueYaEstaEnLaCaja() {
        val g = graph(requireCash = true)
        for (phone in listOf(true, false)) app(g, phone, { it.open(Screen.RepairReceive()) }) {
            fillBasics()
            field("Presupuesto").performTextReplacement("2300")
            field("Abono (opcional)").performTextReplacement("2000"); settle()
            // Con la caja cerrada, en efectivo pide abrirla…
            onNodeWithText("Para cobrar el abono abre la caja primero.", substring = true).assertExists()
            onNodeWithText("¿Cómo pagó el abono?").assertExists()
            // …pero lo que ya está en la caja no: ya se contó al abrirla.
            onNode(hasTestTag("abono-forma-Ya está en la caja")).tap(); settle()
            assertTrue(onAllNodesWithText("Para cobrar el abono abre la caja primero.", substring = true).fetchSemanticsNodes().isEmpty())
            onNode(hasTestTag("abono-en-caja-aviso")).assertExists()
            onNodeWithText("no se suma a la caja", substring = true).assertExists()
            field("¿Qué día lo dejó?").assertExists()
            onNodeWithText(Time.date(Time.now())).assertExists()
            onNodeWithText("Elige Efectivo", substring = true, ignoreCase = true).assertExists()
            field("¿Qué día lo dejó?").performTextReplacement(RepairDeposits.dmy(left)); settle()
            field("Nota (la ven en la venta y en el reporte del taller)").performTextReplacement("Dejó el abono antes de registrar el equipo"); settle()
            // El resumen dice cómo pagó.
            onNode(hasTestTag("recibir-resumen")).assertExists()
            assertTrue(onAllNodesWithText("Ya está en la caja").fetchSemanticsNodes().size >= 2)
            shot("abono-recibir-" + if (phone) "celular" else "pc")
            if (phone) {
                onNode(hasText("Recibir equipo") and hasClickAction()).tap()
                waitFor { runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.isNotEmpty() }
            }
        }
        val o = runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.single()
        assertEquals(200_000, o.deposit)
        assertEquals("Dejó el abono antes de registrar el equipo", o.notes)
        val d = runBlocking { g.repo.repairDeposits(o) }.single()
        assertEquals(PaymentMethods.IN_DRAWER, d.method)
        assertEquals(left, d.leftOn)
        // Sin caja abierta y sin sumarse a ninguna.
        assertEquals(null, g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOneOrNull())
        g.repo.close()
    }

    @Test
    fun laNotaYUnAbonoMasEnLaOrden() {
        val g = graph(requireCash = false)
        val id = runBlocking {
            g.repo.saveRepair(RepairDraft(clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12 Pro Max", problem = "Batería y tapa", estimate = 230_000,
                notes = "Dejó el abono antes de registrar el equipo."))
        }
        for (phone in listOf(false, true)) app(g, phone, { it.open(Screen.RepairDetail(id)) }) {
            waitFor { has("Dejó el abono antes de registrar el equipo.", substring = true) }
            onNodeWithText("Cambiar", substring = true).assertExists()
            onNode(hasTestTag("agregar-abono")).assertExists()
        }
        app(g, false, { it.open(Screen.RepairDetail(id)) }) {
            waitFor { has("Dejó el abono antes de registrar el equipo.", substring = true) }
            // Cambiar la nota: queda en el historial.
            onNode(hasTestTag("nota-orden")).tap(); settle()
            onNodeWithText("Cambiar la nota").assertExists()
            field("Nota de").performTextReplacement("Dejó el abono antes de registrar el equipo. Lleva batería y tapa trasera."); settle()
            onNode(hasText("Guardar") and hasClickAction()).tap()
            waitFor { runBlocking { g.repo.repairById(id) }!!.notes.endsWith("tapa trasera.") }
            waitFor { has("Nota cambiada") }
            // + Abono: el que ya estaba en la caja.
            onNode(hasTestTag("agregar-abono")).tap(); settle()
            field("Monto del abono").performTextReplacement("2000"); settle()
            onNode(hasTestTag("abono-forma-Ya está en la caja")).tap(); settle()
            field("¿Qué día lo dejó?").performTextReplacement(RepairDeposits.dmy(left)); settle()
            onNode(hasText("Registrar abono") and hasClickAction()).tap()
            waitFor { runBlocking { g.repo.repairById(id) }!!.deposit == 200_000L }
            waitFor { has("Abonado (ya estaba en la caja · ${RepairDeposits.short(left)})") }
            waitFor { has("ya estaba en la caja, lo dejó el ${RepairDeposits.short(left)}", substring = true) }
            shot("abono-orden-pc")
        }
        // Quitar la nota (vacía).
        runBlocking { g.repo.setRepairNote(id, "") }
        app(g, true, { it.open(Screen.RepairDetail(id)) }) {
            waitFor { has("Nota quitada") }
            onNode(hasTestTag("agregar-nota")).assertExists()
        }
        g.repo.close()
    }

    @Test
    fun laVentaDeLaEntregaYElReporte() {
        val g = graph(requireCash = false)
        val r = g.repo
        val (first, other, saleId) = runBlocking {
            val p = r.productById(r.saveProduct(ProductDraft(null, "Batería iPhone 12 Pro Max", "", null, null, 65_000, 130_000, 5.0, 0.0, "und", true, true, null, "")))!!
            val a = r.saveRepair(RepairDraft(clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12 Pro Max", problem = "Batería", estimate = 130_000, deposit = 100_000,
                notes = "Dejó el abono antes de registrar el equipo."), PaymentMethods.IN_DRAWER, left)
            r.addRepairLine(a, p.id, 1.0, 130_000)
            r.setRepairStatus(a, RepairStatus.READY)
            val sale = r.deliverRepair(a, emptyList(), true, PaymentMethods.CASH, 30_000)
            val b = r.saveRepair(RepairDraft(clientName = "María Gómez", brand = "Apple", model = "iPhone 13", problem = "Pantalla"))
            r.setRepairStatus(b, RepairStatus.READY)
            r.deliverRepair(b, listOf(CartLine(null, "Mano de obra", "", 1.0, 550_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 550_000)
            Triple(r.repairById(a)!!, r.repairById(b)!!, sale)
        }
        for (phone in listOf(false, true)) {
            app(g, phone, { it.open(Screen.SaleDetail(saleId)) }) {
                waitFor { has("Abono anterior (${RepairDeposits.short(left)} · ya estaba en la caja)") }
                onNodeWithText("Dejó el abono antes de registrar el equipo.", substring = true).assertExists()
                onNodeWithText("Total de la reparación").assertExists()
                onNodeWithText("Cobrado hoy · Efectivo").assertExists()
                // En la computadora, el historial de la orden al lado.
                assertEquals(!phone, has("Historial de ${first.code}"))
                shot("abono-venta-" + if (phone) "celular" else "pc")
            }
            app(g, phone, { it.open(Screen.WorkshopReport) }) {
                waitFor { has(other.code) && has("Apple iPhone 13") }
                // Celular: "cliente · cobrado RD$1,300 (1,000 + 300) · fecha"; computadora: RD$1,300 y debajo "1,000 + 300".
                if (phone) onNodeWithText("cobrado RD$1,300 (1,000 + 300)", substring = true).assertExists()
                else onNodeWithText("1,000 + 300").assertExists()
                onNode(hasTestTag("solo-con-nota")).tap(); settle()
                waitFor { !has(other.code) }
                onNodeWithText(first.code).assertExists()
                onNodeWithText("Apple iPhone 12 Pro Max").assertExists()
                shot("abono-reporte-" + if (phone) "celular" else "pc")
            }
        }
        // La lista del taller: la nota debajo del equipo.
        app(g, true, { it.selectTab(Screen.Taller) }) {
            onNodeWithText("Entregados").tap(); settle()
            waitFor { has("Dejó el abono antes de registrar el equipo.") }
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SkikoComposeUiTest.fillBasics() {
        field("Nombre del dueño *").performTextReplacement("Juan Pérez")
        field("Modelo").performTextReplacement("iPhone 12 Pro Max"); settle()
        next()
        field("Falla que reporta el cliente *").performTextReplacement("Batería y tapa trasera"); settle()
        next()
        onNodeWithText("Etiqueta para el equipo").tap(); settle()
    }

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.next() { onNodeWithText("Siguiente").tap(); settle() }

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** La app completa con [setup] y luego [block], en celular (412 x 1100) o computadora (1280 x 860). */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1100 else 1280 to 860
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
