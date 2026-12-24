package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.WaStatus
import com.vitrinapos.net.WaTemplateInfo
import com.vitrinapos.ui.screens.FiadoNewPreview
import com.vitrinapos.ui.screens.FiadoPreview
import com.vitrinapos.ui.screens.WhatsAppPreview
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * WhatsApp automático en la pantalla (maqueta aprobada): Configuración → WhatsApp automático sin conectar y conectado (la
 * clave nunca se ve: "Guardada •••• · Cambiar"), y el permiso del cliente en el nuevo fiado y en la ficha del cliente.
 */
@OptIn(ExperimentalTestApi::class)
class WhatsAppUiTest {
    companion object {
        /** Conectado, como en la maqueta: 312 mensajes este mes, dos plantillas aprobadas, una en revisión y la del taller sin crear. */
        fun connected() = WaStatus(
            on = true, number = "+1 809-555-0100", name = "Bladi Tech Celular", phoneNumberId = "109876543210", wabaId = "201234567890123", tokenSaved = true,
            appSecretSaved = true, webhookUrl = "https://api.vitrinapos.com/v1/whatsapp/webhook/12", verifyToken = "vitrina-3f9a1c0e7b2d4a6f8e1c5b09",
            month = 312, cost = WhatsAppAuto.cost(312, WhatsAppAuto.DEFAULT_RATE), rate = WhatsAppAuto.DEFAULT_RATE,
            templates = listOf(
                WaTemplateInfo("recordatorio", "Recordatorio de cuota", WhatsAppAuto.Tpl.REMINDER.preview, true, WhatsAppAuto.APPROVED),
                WaTemplateInfo("atrasada", "Cuota atrasada", WhatsAppAuto.Tpl.LATE.preview, true, WhatsAppAuto.APPROVED),
                WaTemplateInfo("recibo", "Recibo de pago", WhatsAppAuto.Tpl.RECEIPT.preview, true, WhatsAppAuto.PENDING),
                WaTemplateInfo("listo", "Equipo listo (Taller)", WhatsAppAuto.Tpl.REPAIR_READY.preview, false, WhatsAppAuto.NONE),
            ),
        )
    }

    @Test
    fun configuracionSinConectar() {
        val sh = FiadosUiTest.shop("wa-sin-conectar")
        val g = sh.g
        for (phone in listOf(false, true)) app(g, phone, { WhatsAppPreview.cloud = true }, { it.open(Screen.WhatsAppSettings) }) {
            waitFor { has("Conectar con Meta (una sola vez)") }
            onNode(hasTestTag("whatsapp-hero")).assertExists()
            assertTrue(has("Sin conectar"))
            assertTrue(has("Mensajes que se mandan solos"))
            assertTrue(has("Meta Business", substring = true))
            // Sin conectar: probar y las plantillas apagadas; las 4 plantillas "No creada".
            onNode(hasTestTag("wa-probar")).assertIsNotEnabled()
            onNode(hasTestTag("wa-guardar")).assertIsNotEnabled()
            assertEquals(4, onAllNodesWithText("No creada").fetchSemanticsNodes().size)
            onNode(hasTestTag("switch-recordatorio")).assertIsNotEnabled()
            // Al escribir los datos, Guardar se puede tocar (la clave se escribe, no hay una guardada).
            onNode(hasTestTag("wa-phone-id")).performTextReplacement("109876543210"); settle()
            onNode(hasTestTag("wa-waba-id")).performTextReplacement("201234567890123"); settle()
            onNode(hasTestTag("wa-token")).performTextReplacement("EAAGm0PX4ZCpsBAKZBZCtokenDePrueba123"); settle()
            onNode(hasTestTag("wa-guardar")).assertExists()
            assertTrue(!has("312 mensajes"))
        }
        g.repo.close()
    }

    @Test
    fun configuracionConectada() {
        val sh = FiadosUiTest.shop("wa-conectado")
        val g = sh.g
        for (phone in listOf(false, true)) app(g, phone, { WhatsAppPreview.cloud = true; WhatsAppPreview.status = connected() }, { it.open(Screen.WhatsAppSettings) }) {
            waitFor { has("Conectado") }
            assertTrue(has("809-555-0100"))
            assertTrue(has("312 mensajes"))
            assertTrue(has("US$3.53"))
            // La clave nunca se ve: "Guardada •••••••• · Cambiar" (al tocarla se escribe una nueva).
            onNode(hasTestTag("wa-token-guardada")).assertExists()
            assertTrue(has("Guardada •••••••• · Cambiar"))
            assertTrue(!has("EAAG", substring = true))
            assertEquals(2, onAllNodesWithText("Aprobada").fetchSemanticsNodes().size)
            assertTrue(has("En revisión")); assertTrue(has("No creada"))
            onNode(hasTestTag("whatsapp-webhook")).assertExists()
            assertTrue(has("vitrina-3f9a1c0e7b2d4a6f8e1c5b09"))
            onNode(hasTestTag("wa-token-guardada")).tap(); settle()
            waitFor { runCatching { onNode(hasTestTag("wa-token")).assertExists() }.isSuccess }
        }
        g.repo.close()
    }

    @Test
    fun laFilaEnConfiguracion() {
        val sh = FiadosUiTest.shop("wa-fila")
        val g = sh.g
        app(g, true, {}, { it.open(Screen.Settings) }) {
            waitFor { has("MENSAJES") }
            assertTrue(has("WhatsApp automático"))
            assertTrue(has("Sin conectar: \"Recordar\" abre WhatsApp"))
        }
        g.repo.close()
    }

    @Test
    fun elPermisoEnElNuevoFiado() {
        val sh = FiadosUiTest.shop("wa-fiado")
        val g = sh.g
        val before = g.repo.db.fiadoQueries.listAll().executeAsList().size
        app(g, false, {}, { it.selectTab(Screen.Fiados); it.open(Screen.FiadoNew()) }) {
            waitFor { has("¿A quién le fías?") }
            assertTrue(has("Acepta recibir avisos por WhatsApp"))
            assertTrue(has("Teléfono (WhatsApp)"))
            onNode(hasTestTag("fiado-cliente")).performTextReplacement("Carla Núñez"); settle()
            onNode(hasTestTag("fiado-telefono")).performTextReplacement("8095550160"); settle()
            onNode(hasTestTag("acepta-whatsapp")).tap(); settle()
            waitFor { has("✓") }
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("¿Qué equipo se lleva?") }
            onNode(hasTestTag("fiado-imei")).performTextReplacement("356789012345679"); settle()
            onAllNodesWithText("Buscar").onFirst().tap()
            waitFor { has("IMEI 356789012345679") }
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("¿Cómo va a pagar?") }
            onNode(hasTestTag("seguir-fiado")).tap(); settle()
            waitFor { has("Contrato de venta a crédito") }
            onNode(hasTestTag("seguir-fiado")).tap()
            waitFor { g.repo.db.fiadoQueries.listAll().executeAsList().size == before + 1 }
        }
        val c = g.repo.db.clientQueries.selectAll().executeAsList().single { it.name == "Carla Núñez" }
        assertEquals(1L, c.waOptIn); assertNotNull(c.waOptAt)
        g.repo.close()
    }

    @Test
    fun elPermisoEnLaFichaDelCliente() {
        val sh = FiadosUiTest.shop("wa-cliente")
        val g = sh.g
        val maria = g.repo.db.clientQueries.selectAll().executeAsList().single { it.name == "María Pérez" }
        assertEquals(0L, maria.waOptIn)
        app(g, true, {}, { it.open(Screen.ClientForm(maria.id)) }) {
            waitFor { has("Acepta recibir avisos por WhatsApp") }
            onNode(hasTestTag("acepta-whatsapp")).tap(); settle()
            onAllNodesWithText("Guardar").onFirst().tap()
            waitFor { g.repo.db.clientQueries.selectById(maria.id).executeAsOne().waOptIn == 1L }
        }
        app(g, true, {}, { it.open(Screen.ClientDetail(maria.id)) }) {
            waitFor { has("Avisos por WhatsApp") }
            assertTrue(has("Acepta (desde el", substring = true))
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirst() = this[0]
    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, pre: () -> Unit, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2400 else 1440 to 1500
        var state: AppState? = null
        FiadoPreview.reset(); FiadoNewPreview.reset(); WhatsAppPreview.reset(); pre()
        try {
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
        } finally { WhatsAppPreview.reset() }
    }
}
