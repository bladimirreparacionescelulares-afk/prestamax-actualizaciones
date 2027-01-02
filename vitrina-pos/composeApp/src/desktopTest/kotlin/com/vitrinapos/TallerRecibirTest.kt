package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Condition
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Taller: la ficha de la orden ("Debe pagar al retirar", sin teléfono, entrega estimada) y las mejoras de Recibir equipo
 * (nombre del cliente, teléfono, IMEI, dinero con la caja, garantía vacía, técnico inactivo y orden borrada).
 * Con -Dscreenshots=carpeta guarda las capturas (celular y computadora).
 */
@OptIn(ExperimentalTestApi::class)
class TallerRecibirTest {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val sym = "RD$"
    private fun m(c: Long) = Money.format(c, sym)

    private fun graph(requireCash: Boolean = false, dark: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-recibir").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = sym,
                requireCash = requireCash, themeMode = if (dark) "DARK" else "LIGHT"))
            r.saveUser(null, "Bladimir Rodriguez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    private val base = RepairDraft(
        clientName = "Andrés Nuñez", brand = "Apple", model = "XS Max", color = "Dorado", problem = "Batería mala (realizar cambio)",
        conditionText = Condition.format(linkedMapOf("Pantalla" to "mal", "Enciende" to "ok", "Táctil" to "ok", "Carga" to "ok")), accessories = "SIM",
        estimate = 120_000, diagnosisFee = 15_000, technician = "Bladimir Rodriguez", warrantyDays = 30,
    )

    private fun order(g: AppGraph, d: RepairDraft = base, inDays: Int = 6): Long = runBlocking {
        g.repo.saveRepair(d.copy(estimatedAt = Time.addDays(Time.startOfDay(), inDays) + 18 * 3_600_000L))
    }

    // ---------------- La ficha de la orden ----------------

    @Test
    fun debePagarAlRetirar() {
        val g = graph(dark = true)
        val id = order(g)
        for (phone in listOf(true, false)) app(g, phone, { it.open(Screen.RepairDetail(id)) }) {
            onNodeWithText("DEBE PAGAR AL RETIRAR").assertExists()
            // El monto grande (y el presupuesto, que es el mismo, más abajo).
            onAllNodesWithText(m(120_000)).assertCountEquals(2)
            onNodeWithText("Presupuesto ${m(120_000)} − abonado ${m(0)}").assertExists()
            onNodeWithText("Si no se repara, solo el diagnóstico: ${m(15_000)}").assertExists()
            // Sin teléfono: el aviso suave; entrega estimada en palabras.
            onNodeWithText("⚠ Sin teléfono · agrégalo para avisarle").assertExists()
            onNodeWithText("en 6 días", substring = true).assertExists()
            onNodeWithText("Llega con daño: Pantalla").assertExists()
            shot("detalle-" + if (phone) "celular" else "pc")
        }
        g.repo.close()
    }

    @Test
    fun debePagarSinDiagnosticoPagadoYEntregado() {
        val g = graph()
        // Sin diagnóstico y con abono: el presupuesto menos el abono, sin la línea del diagnóstico. Atrasado en rojo.
        val a = order(g, base.copy(diagnosisFee = 0, deposit = 20_000, clientPhone = "8095551234"), inDays = -2)
        app(g, true, { it.open(Screen.RepairDetail(a)) }) {
            onNodeWithText(m(100_000)).assertExists()
            onNodeWithText("Presupuesto ${m(120_000)} − abonado ${m(20_000)}").assertExists()
            assertTrue(onAllNodesWithText("Si no se repara", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodesWithText("Sin teléfono", substring = true).fetchSemanticsNodes().isEmpty())
            onNodeWithText("809-555-1234").assertExists()
            onNodeWithText("atrasado 2 días", substring = true).assertExists()
            shot("detalle-atrasado-celular")
        }
        // Abonó todo: "Ya pagó todo".
        val b = order(g, base.copy(deposit = 120_000, clientPhone = "8095551234"))
        app(g, true, { it.open(Screen.RepairDetail(b)) }) {
            onNodeWithText("Ya pagó todo").assertExists()
            shot("detalle-pagado-celular")
        }
        // Entregado: lo que pagó, en gris.
        val c = order(g, base.copy(clientPhone = "8095551234"))
        runBlocking {
            g.repo.setRepairStatus(c, RepairStatus.READY)
            val line = CartLine(null, "Reparación", "REP", 1.0, 120_000, 0, false, null, false)
            g.repo.deliverRepair(c, listOf(line), true, PaymentMethods.CASH, 120_000)
        }
        app(g, false, { it.open(Screen.RepairDetail(c)) }) {
            onNodeWithText("Entregado · pagó ${m(120_000)}").assertExists()
            assertTrue(onAllNodesWithText("DEBE PAGAR AL RETIRAR").fetchSemanticsNodes().isEmpty())
            shot("detalle-entregado-pc")
        }
        g.repo.close()
    }

    @Test
    fun agregarElTelefonoDesdeLaFicha() {
        val g = graph()
        val id = order(g)
        app(g, true, { it.open(Screen.RepairDetail(id)) }) {
            onNodeWithText("⚠ Sin teléfono · agrégalo para avisarle").performClick(); settle()
            field("Teléfono").performTextReplacement("8095550199"); settle()
            onNodeWithText("✓ Le llegará el WhatsApp").assertExists()
            onNodeWithText("Guardar").performClick()
            waitFor { runBlocking { g.repo.repairById(id)!! }.clientPhone == "8095550199" }
            val r = runBlocking { g.repo.repairById(id)!! }
            waitFor { runBlocking { g.repo.clientById(r.clientId!!)!! }.phone == "8095550199" }
        }
        g.repo.close()
    }

    // ---------------- Recibir equipo ----------------

    @Test
    fun corregirElNombreDelClienteOCrearOtro() {
        val g = graph()
        val id = order(g, base.copy(clientPhone = "8095551234"))
        val clientId = runBlocking { g.repo.repairById(id)!! }.clientId!!
        // Corregir su nombre: se cambia en la ficha del cliente, sin crear otro.
        app(g, true, { it.open(Screen.RepairReceive(id)) }) {
            field("Nombre del dueño · cliente registrado").performTextReplacement("Andrés Nuñes"); settle()
            onNodeWithText("¿Es el mismo cliente?").assertExists()
            onNodeWithText("Cambiaste \"Andrés Nuñez\" por \"Andrés Nuñes\".").assertExists()
            shot("recibir-mismo-cliente-celular")
            onNodeWithText("Corregir su nombre").performClick(); settle()
            onNodeWithText("Al guardar se corrige el nombre de este cliente").assertExists()
            next(); next()
            onNodeWithText("Guardar cambios").performClick()
            waitFor { runBlocking { g.repo.clientById(clientId)!! }.name == "Andrés Nuñes" }
        }
        val clients = runBlocking { g.repo.db.clientQueries.selectAll().executeAsList() }
        assertEquals(1, clients.size)
        assertEquals(clientId, runBlocking { g.repo.repairById(id)!! }.clientId)
        assertEquals("Andrés Nuñes", runBlocking { g.repo.repairById(id)!! }.clientName)

        // Es otro cliente: se crea uno nuevo (sin el teléfono del otro) y el de antes queda igual.
        app(g, false, { it.open(Screen.RepairReceive(id)) }) {
            field("Nombre del dueño · cliente registrado").performTextReplacement("Pedro Nuñes"); settle()
            onNodeWithText("Es otro cliente (crear nuevo)").performClick(); settle()
            onNodeWithText("Se registrará como cliente nuevo.").assertExists()
            next(); next()
            onNodeWithText("Guardar cambios").performClick()
            waitFor { runBlocking { g.repo.repairById(id)!! }.clientName == "Pedro Nuñes" }
        }
        val after = runBlocking { g.repo.repairById(id)!! }
        assertNotEquals(clientId, after.clientId)
        assertEquals("", after.clientPhone)
        assertEquals("Andrés Nuñes", runBlocking { g.repo.clientById(clientId)!! }.name)
        assertEquals(2, runBlocking { g.repo.db.clientQueries.selectAll().executeAsList() }.size)

        // Cerrar la pregunta sin elegir deja el nombre como estaba.
        app(g, true, { it.open(Screen.RepairReceive(id)) }) {
            field("Nombre del dueño · cliente registrado").performTextReplacement("Pedro Nuñez"); settle()
            onNodeWithText("¿Es el mismo cliente?").assertExists()
        }
        g.repo.close()
    }

    @Test
    fun telefonoEImeiAvisan() {
        val g = graph(dark = true)
        for (phone in listOf(true, false)) app(g, phone, { it.open(Screen.RepairReceive()) }) {
            field("Nombre del dueño *").performTextReplacement("andrés nuñez"); settle()
            onNodeWithText("Andrés Nuñez").assertExists()
            // Vacío: la nota amarilla (no impide seguir).
            onNodeWithText("Sin teléfono no se le puede avisar por WhatsApp cuando esté listo. Puedes seguir sin él.").assertExists()
            field("Teléfono").performTextReplacement("80955512"); settle()
            onNodeWithText("Faltan 2 números (son 10)").assertExists()
            field("Teléfono").performTextReplacement("809-555-1234"); settle()
            onNodeWithText("✓ Le llegará el WhatsApp").assertExists()
            // IMEI: el contador, el Luhn y la serie con letras.
            field("IMEI o serie").performTextReplacement("35721609123456"); settle()
            onNodeWithText("IMEI o serie · 14 de 15").assertExists()
            onNodeWithText("Al IMEI le falta 1 número").assertExists()
            shot("recibir-telefono-imei-" + if (phone) "celular" else "pc")
            field("IMEI o serie").performTextReplacement("357216091234568"); settle()
            onNodeWithText("✓ IMEI válido").assertExists()
            field("IMEI o serie").performTextReplacement("357216091234567"); settle()
            onNodeWithText("Este IMEI no parece válido, revísalo").assertExists()
            field("IMEI o serie").performTextReplacement("C02XK1ABJG5H"); settle()
            assertTrue(onAllNodesWithText("Al IMEI", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodesWithText("IMEI o serie ·", substring = true).fetchSemanticsNodes().isEmpty())
            // En la computadora no hay cámara para escanear: no sale el botón.
            assertTrue(onAllNodesWithText("Escanear").fetchSemanticsNodes().isEmpty())
            // Nada de esto impide seguir.
            field("Marca").performTextReplacement("Apple")
            next()
            onNodeWithText("¿Llega con algún daño?").assertExists()
            onNodeWithText("Pantalla").performClick(); settle()
            onNodeWithText("✓ Pantalla").assertExists()
            onNodeWithText("Enciende").performClick(); settle()
            shot("recibir-danos-" + if (phone) "celular" else "pc")
        }
        // El teléfono se guarda solo con los números.
        app(g, true, { it.open(Screen.RepairReceive()) }) {
            fillBasics("8095551234")
            onNode(hasText("Recibir equipo") and hasClickAction()).performClick()
            waitFor { runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.isNotEmpty() }
        }
        assertEquals("8095551234", runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.single().clientPhone)
        g.repo.close()
    }

    @Test
    fun abonoMayorQueElPresupuestoYCajaCerrada() {
        val g = graph(requireCash = true, dark = true)
        for (phone in listOf(true, false)) app(g, phone, { it.open(Screen.RepairReceive()) }) {
            fillBasics("")
            field("Presupuesto").performTextReplacement("1200"); settle()
            field("Abono (opcional)").performTextReplacement("1500"); settle()
            onNodeWithText("El abono es mayor que el presupuesto (${m(30_000)} de más)").assertExists()
            onNodeWithText("Para cobrar el abono abre la caja primero.", substring = true).assertExists()
            shot("recibir-dinero-" + if (phone) "celular" else "pc")
        }
        // Caja cerrada: el abono no se cobra (no se guarda la orden) hasta abrir la caja o quitar el abono.
        app(g, true, { it.open(Screen.RepairReceive()) }) {
            fillBasics("")
            field("Presupuesto").performTextReplacement("1200"); settle()
            field("Abono (opcional)").performTextReplacement("200"); settle()
            onNode(hasText("Recibir equipo") and hasClickAction()).tap(); settle()
            assertTrue(runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.isEmpty())
            // "Abrir caja ›" abre la caja sin salir; luego se cobra.
            onNodeWithText("Para cobrar el abono abre la caja primero.", substring = true).tap(); settle()
            onNodeWithText("Abrir la caja").performClick()
            waitFor { g.repo.openCash.value != null }
            settle()
            assertTrue(onAllNodesWithText("Para cobrar el abono abre la caja primero.", substring = true).fetchSemanticsNodes().isEmpty())
            onNode(hasText("Recibir equipo") and hasClickAction()).tap()
            waitFor { runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.isNotEmpty() }
        }
        assertEquals(20_000, runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.single().deposit)
        g.repo.close()

        // "Recibir sin abono": se recibe con abono cero aunque la caja siga cerrada.
        val g2 = graph(requireCash = true)
        app(g2, false, { it.open(Screen.RepairReceive()) }) {
            fillBasics("")
            field("Abono (opcional)").performTextReplacement("200"); settle()
            onNodeWithText("Recibir sin abono").tap(); settle()
            onNode(hasText("Recibir equipo") and hasClickAction()).tap()
            waitFor { runBlocking { g2.repo.db.repairQueries.selectAll().executeAsList() }.isNotEmpty() }
        }
        assertEquals(0, runBlocking { g2.repo.db.repairQueries.selectAll().executeAsList() }.single().deposit)
        g2.repo.close()
    }

    @Test
    fun garantiaVaciaYTecnicoInactivo() {
        val g = graph()
        val luis = runBlocking { g.repo.saveUser(null, "Luis Técnico", "1357", Roles.TECH, true) }
        val id = order(g, base.copy(technician = "Luis Técnico", clientPhone = "8095551234"))
        runBlocking { g.repo.saveUser(luis, "Luis Técnico", null, Roles.TECH, false) }
        for (phone in listOf(true, false)) app(g, phone, { it.open(Screen.RepairReceive(id)) }) {
            next(); next()
            onNodeWithText("Luis Técnico (inactivo)").assertExists()
            field("Garantía de la reparación (días)").performTextReplacement(""); settle()
            onNodeWithText("Sin garantía").assertExists()
            shot("recibir-garantia-tecnico-" + if (phone) "celular" else "pc")
            if (!phone) {
                onNodeWithText("Guardar cambios").performClick()
                waitFor { runBlocking { g.repo.repairById(id)!! }.warrantyDays == 0L }
            }
        }
        val r = runBlocking { g.repo.repairById(id)!! }
        assertEquals("Luis Técnico", r.technician)
        assertEquals(0L, r.warrantyDays)
        app(g, true, { it.open(Screen.RepairDetail(id)) }) { onNodeWithText("Sin garantía").assertExists() }
        g.repo.close()
    }

    @Test
    fun laOrdenQueSeEditaYaNoExiste() {
        val g = graph()
        val id = order(g)
        app(g, true, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(id)); it.open(Screen.RepairReceive(id)) }) { app ->
            onNodeWithText("Editar orden").assertExists()
            g.repo.driver.execute(null, "DELETE FROM repairOrder WHERE id = $id", 0)
            g.repo.driver.notifyListeners("repairOrder")
            waitFor { app.stack.none { it is Screen.RepairReceive } }
            waitFor { app.snackbar.currentSnackbarData?.visuals?.message == "Esta orden ya no existe" }
        }
        // Abrirla cuando ya no existe: igual, se avisa y se vuelve.
        app(g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairReceive(id)) }) { app ->
            waitFor { app.stack.none { it is Screen.RepairReceive } }
        }
        g.repo.close()
    }


    // ---------- Ayudas ----------

    /** Nombre, marca y falla para poder llegar al paso de Confirmar. Sin imprimir la etiqueta. */
    private fun SkikoComposeUiTest.fillBasics(phone: String) {
        field("Nombre del dueño *").performTextReplacement("Andrés Nuñez")
        if (phone.isNotEmpty()) field("Teléfono").performTextReplacement(phone)
        field("Marca").performTextReplacement("Apple")
        field("Modelo").performTextReplacement("XS Max"); settle()
        next()
        field("Falla que reporta el cliente *").performTextReplacement("Batería mala"); settle()
        next()
        onNodeWithText("Etiqueta para el equipo").tap(); settle()
    }

    /**
     * Tocar sin tener que desplazarse hasta el elemento (desplazarse es animado y la app tiene relojes que no paran:
     * con el reloj de la prueba detenido no se terminaría nunca).
     */
    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun SkikoComposeUiTest.next() { onNodeWithText("Siguiente").performClick(); settle() }

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(80) { if (ok()) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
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
