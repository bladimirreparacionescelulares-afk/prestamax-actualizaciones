package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.collectFiado
import com.vitrinapos.data.createFiado
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.fiadoContractPdf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fiados de equipos en la pantalla (maqueta aprobada): el tablero con la tarjeta grande, los filtros, "Para cobrar hoy" y la
 * cartera; el nuevo fiado en 4 pasos de punta a punta (sale del inventario y queda en Por cobrar); la ficha con sus cuotas;
 * cobrar una cuota desde la hoja; y el contrato en PDF.
 */
@OptIn(ExperimentalTestApi::class)
class FiadosUiTest {
    class Shop(val g: AppGraph, val a15: Long, val maria: Long, val jose: Long, val ana: Long, val luis: Long)

    companion object {
        private val today get() = Time.local(Time.now()).date

        /** Una tienda de celulares como la de la maqueta: 4 fiados (al día, vence hoy, atrasado y casi saldado) y uno saldado. */
        fun shop(name: String): Shop {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            return runBlocking {
                val r = g.repo
                r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = "", phone = "8095550100"))
                r.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
                r.saveUser(null, "Bladimir", "1357", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                fun phone(n: String, code: String, price: Long, cost: Long) =
                    ProductDraft(null, n, code, null, null, cost, price, 0.0, 1.0, "und", true, true, null, "").copy(serialized = true)
                val a15 = r.saveProduct(phone("Galaxy A15 128 GB", "A15", 2_250_000, 1_500_000)); r.addUnits(a15, listOf("356789012345678", "356789012345679", "356789012345680"))
                val ip12 = r.saveProduct(phone("iPhone 12 64 GB", "IP12", 3_300_000, 2_400_000)); r.addUnits(ip12, listOf("353912110000011", "353912110000012"))
                val a05 = r.saveProduct(phone("Galaxy A05", "A05", 1_250_000, 800_000)); r.addUnits(a05, listOf("351234560000021", "351234560000022"))
                val s21 = r.saveProduct(phone("Galaxy S21 FE", "S21FE", 2_760_000, 2_000_000)); r.addUnits(s21, listOf("357111220000031", "357111220000032"))
                val maria = make(g, a15, "356789012345678", "María Pérez", "809-555-0142", 450_000, 16, 10.0, paid = 6, nextIn = 2)
                val jose = make(g, ip12, "353912110000011", "José Rodríguez", "809-555-0177", 500_000, 10, 0.0, paid = 3, nextIn = 0)
                val ana = make(g, a05, "351234560000021", "Ana Gómez", "829-555-0110", 250_000, 6, 0.0, paid = 1, nextIn = -4)
                val luis = make(g, s21, "357111220000031", "Luis Martínez", "849-555-0133", 600_000, 12, 0.0, paid = 9, nextIn = 9)
                val pedro = make(g, s21, "357111220000032", "Pedro Almonte", "809-555-0155", 760_000, 4, 0.0, paid = 3, nextIn = 3)
                r.fiadoRow(pedro)!!.let { r.collectFiado(pedro, it.owed, 0, PaymentMethods.CASH) }
                Shop(g, a15, maria, jose, ana, luis)
            }
        }

        /** Un fiado semanal cuya cuota [paid] + 1 vence en [nextIn] días (negativo = atrasada), con las anteriores pagadas a tiempo. */
        suspend fun make(g: AppGraph, pid: Long, serial: String, name: String, phone: String, down: Long, count: Int, rate: Double, paid: Int, nextIn: Int): Long {
            val r = g.repo
            val p = r.productById(pid)!!
            val id = r.createFiado(Op.SaveFiado(Op.FiadoClient(null, name, phone, name.lowercase().substringBefore(' ').replace("í", "i").replace("é", "e") + "@correo.do",
                "001-${(1000000..9999999).random()}-${(0..9).random()}", "Pedro ${name.substringAfter(' ')}", "829-555-0199"),
                pid, serial, p.price, down, PaymentMethods.CASH, rate = rate, count = count, freq = Fiados.WEEKLY, freqDay = 5,
                first = Fiados.firstDue(today, Fiados.WEEKLY, 5).toString(), lateFee = 5_000, graceDays = 1))
            val f = r.db.fiadoQueries.byId(id).executeAsOne()
            val first = today.plus(DatePeriod(days = nextIn - 7 * paid))
            val dates = Fiados.dueDates(first, Fiados.WEEKLY, 0, count)
            val cuotas = Debts.decode(f.cuotas).mapIndexed { i, c -> c.copy(due = dates[i]) }
            r.db.fiadoQueries.setPlan(f.freq, f.freqDay, Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
            // El fiado empezó una semana antes de la primera cuota: la venta, el inicial y el fiado con esa fecha.
            val start = Time.startOfDay(first.plus(DatePeriod(days = -7))) + 11 * 3_600_000L
            r.sql("UPDATE sale SET createdAt = $start WHERE id = ${f.saleId}")
            r.sql("UPDATE creditPayment SET createdAt = $start WHERE saleId = ${f.saleId}")
            r.sql("UPDATE fiado SET createdAt = $start WHERE id = $id")
            // Las cuotas pagadas, cada una el día que vencía.
            for (k in 0 until paid) {
                // Como cobrado a su hora (sin revisar el recargo de hoy): después se le pone la fecha en que se pagó.
                val payId = (r.applyLocal(Op.CollectFiado(id, cuotas[k].amount, 0, PaymentMethods.CASH, deviceId = r.deviceId, user = "Bladimir", offline = true))
                    as kotlinx.serialization.json.JsonPrimitive).content.toLong()
                val at = Time.startOfDay(cuotas[k].due) + 10 * 3_600_000L
                val pay = r.db.fiadoQueries.payById(payId).executeAsOne()
                r.sql("UPDATE creditPayment SET createdAt = $at WHERE number = ${pay.creditNumber}")
                r.sql("UPDATE fiadoPay SET createdAt = $at WHERE id = $payId")
            }
            return id
        }

        private fun com.vitrinapos.data.Repository.sql(q: String) { driver.execute(null, q, 0) }
    }

    @Test
    fun elTableroComoLaMaqueta() {
        val sh = shop("fiados-tablero")
        val g = sh.g
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.Fiados) }) {
            waitFor { has("Te deben") }
            onNode(hasTestTag("fiado-hero")).assertExists()
            assertTrue(has("Fiados de equipos"))
            waitFor { has("Galaxy A15 128 GB") }
            onNodeWithText("iPhone 12 64 GB").assertExists()
            // Los estados de la maqueta: al día, vence hoy y atrasado (con su recargo).
            assertTrue(has("Vence hoy")); assertTrue(has("Atrasado")); assertTrue(has("Al día"))
            assertTrue(has("de recargo", substring = true))
            onNode(hasTestTag("para-cobrar-hoy")).assertExists()
            onNode(hasTestTag("cartera")).assertExists()
            // Los filtros: Atrasados solo deja a Ana.
            onNode(hasTestTag("filtro-atrasados")).tap(); settle()
            waitFor { !has("Galaxy A15 128 GB") }
            assertTrue(has("Galaxy A05"))
            onNode(hasTestTag("filtro-saldados")).tap(); settle()
            waitFor { has("Pedro Almonte", substring = true) }
            onNode(hasTestTag("filtro-todos")).tap(); settle()
        }
        g.repo.close()
    }

    @Test
    fun nuevoFiadoEnCuatroPasos() {
        val sh = shop("fiados-nuevo")
        val g = sh.g
        val before = g.repo.db.fiadoQueries.listAll().executeAsList().size
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("¿A quién le fías?") }
            onNode(hasTestTag("fiado-cliente")).performTextReplacement("Carla Núñez"); settle()
            onNode(hasTestTag("fiado-telefono")).performTextReplacement("8095550160"); settle()
            onNode(hasTestTag("fiado-cedula")).performTextReplacement("001-7654321-0"); settle()
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("¿Qué equipo se lleva?") }
            onNode(hasTestTag("fiado-imei")).performTextReplacement("356789012345679"); settle()
            onNodeWithText("Buscar").tap()
            // "¿Qué se lleva?" (90): el equipo con su IMEI, los productos de más y el total.
            waitFor { has("¿Qué se lleva?") && has("IMEI ···12345679") }
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("¿Cómo va a pagar?") }
            // El resumen oscuro siempre a la vista (computadora); 16 cuotas como en la maqueta.
            onNode(hasTestTag("resumen-fiado")).assertExists()
            onNode(hasTestTag("cuotas-16")).tap(); settle()
            waitFor { has("16 cuotas", substring = true) }
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("Contrato de venta a crédito") }
            assertTrue(has("Carla Núñez · Cédula 001-7654321-0", substring = true))
            assertTrue(has("(Fase 2, cuando se active)", substring = true))
            onNode(hasTestTag("seguir-fiado")).tap()
            waitFor { g.repo.db.fiadoQueries.listAll().executeAsList().size == before + 1 }
            waitFor { has("Cuotas") && has("Contrato") }
        }
        val f = g.repo.db.fiadoQueries.listAll().executeAsList().first()
        assertEquals("Carla Núñez", f.clientName)
        assertEquals(16, Debts.decode(f.cuotas).size)
        assertTrue(g.repo.db.inventoryQueries.unitBySerial("356789012345679").executeAsList().single().status != com.vitrinapos.data.UnitStatus.AVAILABLE)
        assertTrue(runBlocking { g.repo.receivables() }.any { it.id == f.saleId })
        g.repo.close()
    }

    @Test
    fun laFichaYCobrarUnaCuota() {
        val sh = shop("fiados-ficha")
        val g = sh.g
        val owed = runBlocking { g.repo.fiadoRow(sh.maria)!!.owed }
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoDetail(sh.maria)) }) {
            waitFor { has("6/16") }
            onNode(hasTestTag("anillo-cuotas")).assertExists()
            assertTrue(has("Cuota 7", substring = true))
            assertTrue(has("Próxima"))
            onNode(hasTestTag("bloqueo-fase2")).assertExists()
            onNode(hasTestTag("accion-cobrar")).tap(); settle()
            waitFor { has("Cobrar cuota 7") }
            onNode(hasTestTag("cobrar-fiado")).tap()
            waitFor { has("Cobrado", substring = true) }
        }
        val r = runBlocking { g.repo.fiadoRow(sh.maria)!! }
        assertEquals(7, r.paidCount)
        assertEquals(owed - r.cuotas[6].amount, r.owed)
        g.repo.close()
    }

    @Test
    fun laConfiguracionDeSaldarAntesYLaHora() {
        val sh = shop("fiados-config")
        val g = sh.g
        app(g, false, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoSettings) }) {
            waitFor { has("Saldar antes") }
            assertTrue(has("Hora de los recordatorios"))
            assertTrue(has("9:00 a. m. ▾"))
            // El descuento viene apagado; al encenderlo sale cuánto y el ejemplo.
            assertTrue(!has("Cuánto del interés que falta"))
            onNode(hasTestTag("descuento-saldar")).tap(); settle()
            waitFor { has("Cuánto del interés que falta") }
            assertTrue(has("se rebajan RD$563", substring = true))
            onNode(hasTestTag("filtro-100")).tap(); settle()
            waitFor { has("se rebajan RD$1,125", substring = true) }
            // La hora: 3:00 p. m.
            onNode(hasTestTag("hora-recordatorios")).tap(); settle()
            waitFor { has("3:00 p. m.") }
            onNode(hasTestTag("hora-recordatorios-3:00 p. m.")).tap(); settle()
            waitFor { has("3:00 p. m. ▾") }
            onNode(hasTestTag("guardar-config-fiados")).tap()
            waitFor { g.repo.fiadoConfNow().cfg.remindHour == 15 }
        }
        val cfg = g.repo.fiadoConfNow().cfg
        assertTrue(cfg.earlyDiscount); assertEquals(100, cfg.earlyPct); assertEquals(15, cfg.remindHour)
        g.repo.close()
    }

    @Test
    fun saldarConElDescuento() {
        val sh = shop("fiados-saldar")
        val g = sh.g
        runBlocking { g.repo.saveFiadoConf(Fiados.Config(earlyDiscount = true, earlyPct = 50)) }
        val sale = runBlocking { g.repo.fiadoRow(sh.maria)!!.f.saleId!! }
        app(g, true, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoDetail(sh.maria)) }) {
            waitFor { has("6/16") }
            onNode(hasTestTag("mas-saldar")).tap(); settle()
            waitFor { has("Saldar el fiado") }
            // Lo que falta (10 cuotas, RD$12,372) − el 50 % del interés que falta (RD$562) = RD$11,810.
            assertTrue(has("Lo que falta (10 cuotas)"))
            onNode(hasTestTag("linea-descuento")).assertExists()
            assertTrue(has("−RD$562")); assertTrue(has("50 % del interés que falta"))
            assertTrue(has("Cobrar y saldar RD$11,810"))
            // Quien maneja los fiados lo puede quitar (y volver a poner) en este cobro.
            onNode(hasTestTag("quitar-descuento")).tap(); settle()
            waitFor { has("Cobrar y saldar RD$12,372") }
            onNode(hasTestTag("poner-descuento")).tap(); settle()
            waitFor { has("Cobrar y saldar RD$11,810") }
            onNode(hasTestTag("cobrar-fiado")).tap()
            waitFor { has("Cobrado", substring = true) }
        }
        val r = runBlocking { g.repo.fiadoRow(sh.maria)!! }
        assertEquals(Fiados.PAID, r.f.status)
        assertEquals(56_200, g.repo.db.inventoryQueries.returnsBySale(sale).executeAsList().single().total)
        g.repo.close()
    }

    @Test
    fun elContratoEnPdf() {
        val sh = shop("fiados-pdf")
        val g = sh.g
        app(g, false, { it.selectTab(Screen.Fiados) }) { app ->
            val file = runBlocking { app.fiadoContractPdf(app.repo.fiadoRow(sh.maria)!!) }
            assertTrue(file.length() > 1_000)
            val text = org.apache.pdfbox.Loader.loadPDF(file).use { org.apache.pdfbox.text.PDFTextStripper().getText(it) }
            assertTrue(text.contains("Contrato de venta a crédito"), text)
            assertTrue(text.contains("María Pérez"), text)
            assertTrue(text.contains("Calendario de pagos"), text)
            assertTrue(text.contains("Cliente") && text.contains("Negocio"), text)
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
        FiadoPreview.reset(); FiadoNewPreview.reset()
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
