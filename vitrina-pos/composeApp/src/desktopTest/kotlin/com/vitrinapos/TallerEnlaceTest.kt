package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Condition
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairExtras
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.parseRepairCode
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.data.RepairMessages
import com.vitrinapos.ui.screens.RepairPhone
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.screens.WhatsAppDialog
import com.vitrinapos.ui.screens.openRepairByCode
import com.vitrinapos.ui.screens.repairReceipt
import com.vitrinapos.ui.screens.repairStatusLink
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Taller: el enlace de cada orden (WhatsApp, QR del recibo y escanearlo en la app), el teléfono del aviso y "+ Otro" en
 * Recibir equipo. Con -Dscreenshots=carpeta guarda las capturas.
 */
@OptIn(ExperimentalTestApi::class)
class TallerEnlaceTest {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val key = "k3y0fthew0rksh0p1234567890abcdef"
    private val base = "https://api.facturaprord.online"

    /** WhatsApp "se abre" sin abrir el navegador de verdad. */
    private class SinNavegador(base: com.vitrinapos.platform.Platform) : com.vitrinapos.platform.Platform by base {
        val opened = mutableListOf<String>()
        override fun openUrl(url: String): Boolean { opened += url; return true }
    }

    /** Un taller; [cloud] = como un equipo en la nube (negocio 42) con la llave de los enlaces ya recibida. */
    private fun graph(cloud: Boolean): AppGraph {
        val data = Files.createTempDirectory("taller-enlace").toString()
        System.setProperty("vitrina.dataDir", data)
        if (cloud) {
            val g0 = AppGraph(DesktopPlatform())
            g0.repo.metaPut("role", NetRole.CLOUD); g0.repo.metaPut("cloud.business", "42"); g0.repo.metaPut("cloud.url", base)
            g0.repo.close()
        }
        val g = AppGraph(SinNavegador(DesktopPlatform()))
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, paperWidthMm = 80).copy(repairKey = if (cloud) key else ""))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    private fun order(g: AppGraph, eta: Long? = Time.addDays(Time.startOfDay(), 2) + 18 * 3_600_000L, phone: String = "809-555-0101") = runBlocking {
        val id = g.repo.saveRepair(RepairDraft(clientName = "María Pérez", clientPhone = phone, brand = "Apple", model = "iPhone XS Max", problem = "Batería mala",
            conditionText = Condition.format(linkedMapOf("Enciende" to "ok", "Pantalla" to "mal", "Face ID" to "ok", "Tapa trasera rayada" to "mal")),
            accessories = "SIM,Funda,Protector de pantalla", estimatedAt = eta))
        g.repo.repairById(id)!!
    }

    @Test
    fun mensajeConYSinEnlace() {
        val g = graph(cloud = false)
        val r = order(g)
        val s = g.repo.settings.value
        val date = Time.date(r.estimatedAt!!)
        // Sin enlace (sin nube): el texto de siempre, sin enlace ni QR.
        val plain = RepairMessages.options(s, r).first { it.title == "Recibimos tu equipo" }.text
        assertEquals("Hola María, te saluda Bladi Tech Celular. Recibimos tu Apple iPhone XS Max con la orden REP-0001. Te avisaremos cuando esté listo. Entrega estimada: $date.", plain)
        assertFalse("QR" in plain || "http" in plain)
        // Con enlace: exactamente el texto aprobado.
        val link = "https://api.facturaprord.online/equipo/42.abcdef0123/REP-0001.abcdef012345"
        val withLink = RepairMessages.options(s, r, link).first { it.title == "Recibimos tu equipo" }.text
        assertEquals(
            "Hola María, te saluda Bladi Tech Celular. Recibimos tu Apple iPhone XS Max con la orden REP-0001. Entrega estimada: $date.\n\n" +
                "📲 Mira cómo va tu reparación en cualquier momento:\n$link\n\n" +
                "También puedes escanear el código QR de tu recibo con la cámara del celular. Te avisaremos cuando esté listo.",
            withLink,
        )
        // Sin fecha: sin "Entrega estimada".
        val noDate = RepairMessages.received("María", "Bladi Tech Celular", "Apple iPhone XS Max", "REP-0001", null, link)
        assertTrue(noDate.startsWith("Hola María, te saluda Bladi Tech Celular. Recibimos tu Apple iPhone XS Max con la orden REP-0001.\n\n📲"))
        assertFalse("Entrega estimada" in noDate)
        // Los demás avisos llevan la línea del enlace donde sirve.
        runBlocking { g.repo.setRepairStatus(r.id, RepairStatus.READY) }
        val ready = runBlocking { g.repo.repairById(r.id)!! }
        val readyText = RepairMessages.options(s, ready, link).first { it.title == "Ya está listo" }.text
        assertTrue(readyText.endsWith("\n\n📲 Mira cómo va tu reparación: $link"), readyText)
        assertFalse("📲" in RepairMessages.options(s, ready).first { it.title == "Ya está listo" }.text)
        runBlocking { g.repo.setRepairStatus(r.id, RepairStatus.REPAIRING) }
        val working = runBlocking { g.repo.repairById(r.id)!! }
        assertTrue(RepairMessages.options(s, working, link).first { it.title == "Cómo va" }.text.contains("📲 Mira cómo va tu reparación: $link"))
        g.repo.close()
    }

    @Test
    fun qrDelReciboYEscanearElEnlace(): Unit = runBlocking {
        // En la nube: el QR del recibo es el enlace de la orden, con su línea debajo.
        val g = graph(cloud = true)
        val r = order(g)
        val app = AppState(g, CoroutineScope(Dispatchers.Default))
        val link = app.repairStatusLink(r.number)
        assertEquals(base + RepairLink.path(42, key, 1), link)
        assertTrue(Regex("""^https://api\.facturaprord\.online/equipo/42\.[0-9a-f]{10}/REP-0001\.[0-9a-f]{12}$""").matches(link!!), link)
        val t = app.repairReceipt(r)
        assertTrue(t.lines.any { it.qr == link })
        assertTrue("Escanea para ver cómo va tu equipo" in t.preview())
        // Lo que escribió el taller sale con lo demás: "Llega con daño", lo que funciona y lo que deja.
        val text = t.preview()
        assertTrue("Llega con daño: Pantalla, Tapa trasera rayada" in text, text)
        assertTrue("Funciona: Enciende, Face ID" in text, text)
        assertTrue("Deja: SIM, Funda, Protector de pantalla" in text, text)
        // En la impresora sale igual (ya no lleva la ✗, que la tabla de letras no tiene).
        val printed = String(t.escPos(ascii = false, openDrawer = false), charset("IBM850"))
        assertTrue("Llega con daño: Pantalla" in printed, printed)
        dir?.let { File(it, "recibo-texto.txt").writeText(text) }

        // Escanear el QR del recibo (o lo que escribe un lector con el teclado en español) abre la orden.
        assertEquals(1L, parseRepairCode(link))
        assertEquals(1L, parseRepairCode(link.replace("/", "-").replace(":", "Ñ")))
        assertEquals(1L, parseRepairCode("REP-0001"))
        // El lector de códigos escribe el enlace entero (unas 75 letras, más de las 64 que antes se guardaban) y se lee completo.
        com.vitrinapos.ui.ScanWedge.reset()
        var got: String? = null
        val stop = com.vitrinapos.ui.ScanWedge.listen { got = it; true }
        var at = 1_000_000L
        link.forEach { com.vitrinapos.ui.ScanWedge.char(it, at); at += 5 }
        assertTrue(com.vitrinapos.ui.ScanWedge.enter(at))
        stop()
        assertEquals(link, got)
        assertEquals(1L, parseRepairCode(got!!))
        assertNull(parseRepairCode("https://api.facturaprord.online/equipo/42.abc/REP-0001"))
        assertTrue(app.openRepairByCode(link))
        assertEquals(Screen.RepairDetail(r.id), app.stack.last())
        // El recibo de otro negocio no abre la orden con el mismo número.
        val other = base + RepairLink.path(77, "otra-llave-del-otro-negocio-00000", 1)
        val before = app.stack.size
        assertTrue(app.openRepairByCode(other))
        assertEquals(before, app.stack.size)

        // Apagada la consulta en línea, o sin la llave todavía: QR solo con el código.
        g.repo.updateSettings { it.copy(repairOnline = false) }
        settled(g) { !it.repairOnline }
        assertNull(app.repairStatusLink(r.number))
        assertTrue(app.repairReceipt(r).lines.any { it.qr == "REP-0001" })
        g.repo.updateSettings { it.copy(repairOnline = true, repairKey = "") }
        settled(g) { it.repairOnline && it.repairKey.isEmpty() }
        assertNull(app.repairStatusLink(r.number))
        app.scope.cancel()
        g.repo.close()

        // Un negocio sin nube: no hay página pública, el QR lleva el código y el WhatsApp el texto de siempre.
        val local = graph(cloud = false)
        local.repo.updateSettings { it.copy(repairKey = key) }
        settled(local) { it.repairKey == key }
        val lapp = AppState(local, CoroutineScope(Dispatchers.Default))
        val lr = order(local)
        assertNull(lapp.repairStatusLink(lr.number))
        assertTrue(lapp.repairReceipt(lr).lines.any { it.qr == "REP-0001" })
        assertFalse("Escanea para ver" in lapp.repairReceipt(lr).preview())
        lapp.scope.cancel()
        local.repo.close()
    }

    @Test
    fun telefonoDelAviso(): Unit = runBlocking {
        assertEquals("809-555-0101", RepairPhone.initial("809-555-0101", "829-555-0000"))
        assertEquals("829-555-0000", RepairPhone.initial("", "829-555-0000"))
        assertTrue(RepairPhone.askSave(true, "", "809 555 0199", "1"))
        assertFalse(RepairPhone.askSave(true, "809-555-0101", "809 555 0199", "1"), "ya tiene teléfono")
        assertFalse(RepairPhone.askSave(false, null, "809 555 0199", "1"), "sin cliente registrado")
        assertFalse(RepairPhone.askSave(true, "", "12", "1"), "número incompleto")

        // En el aviso: el cliente sin teléfono, se escribe uno y se guarda en su ficha al enviar.
        val g = graph(cloud = true)
        val r = order(g, phone = "")
        assertEquals("", g.repo.clientById(r.clientId!!)!!.phone)
        var sent: String? = null
        ui(g, phone = true, content = { WhatsAppDialog(r) {} }) { _ ->
            onNodeWithText("Escribe el número del cliente").assertExists()
            onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("Teléfono")).performTextInput("8095550199")
            settle()
            onNodeWithText("Guardar este número en María Pérez").assertExists()
            onNodeWithText("Mira cómo va tu reparación en cualquier momento", substring = true).assertExists()
            shot("whatsapp-aviso")
            onNodeWithText("Abrir WhatsApp").performClick()
            repeat(30) { settle(); Thread.sleep(30); if (runBlocking { g.repo.clientById(r.clientId!!)!!.phone }.isNotBlank()) return@repeat }
            sent = runBlocking { g.repo.clientById(r.clientId!!)!!.phone }
        }
        assertEquals("8095550199", sent)
        val opened = (g.platform as SinNavegador).opened.single()
        assertTrue(opened.startsWith("https://wa.me/18095550199?text="), opened)
        assertTrue(java.net.URLDecoder.decode(opened.substringAfter("text="), "UTF-8").contains(base + RepairLink.path(42, key, 1)))
        g.repo.close()
    }

    @Test
    fun otroEnRecibirEquipo() {
        val g = graph(cloud = false)
        val r = order(g)
        runBlocking { g.repo.updateSettings { it.copy(repairCustomChecks = "Face ID", repairCustomAccessories = "Protector de pantalla") } }
        for (phone in listOf(true, false)) {
            app(g, phone) { app ->
                app.open(Screen.RepairReceive(r.id))
            }.let { run ->
                run { app ->
                    onNodeWithText("Siguiente").performClick(); settle()
                    onNodeWithText("¿Llega con algún daño?").assertExists()
                    onNodeWithText("¿Qué funciona?").assertExists()
                    onNodeWithText("✓ Face ID").assertExists()
                    onNodeWithText("✓ Tapa trasera rayada").assertExists()
                    onNodeWithText("✓ Pantalla").assertExists()
                    onNodeWithText("Protector de pantalla").assertExists()
                    // "+ Otro": el campo con "Agregar" y "Recordar" encendido.
                    onAllNodesWithText("＋ Otro")[0].performClick(); settle()
                    onNode(isFocused()).performTextInput("Huella digital"); settle()
                    onNodeWithText("Recordar los que agregue para los próximos equipos").assertExists()
                    shot("recibir-paso2-otro-" + if (phone) "celular" else "pc")
                    if (!phone) {
                        // Lo que se agrega queda marcado como daño; se toca para desmarcarlo.
                        onNodeWithText("Agregar").performClick(); settle()
                        onNodeWithText("✓ Huella digital").assertExists()
                        onNodeWithText("✓ Huella digital").performClick(); settle()
                        onNodeWithText("Huella digital").assertExists()
                        onNodeWithText("Huella digital").performClick(); settle()
                        onNodeWithText("✓ Huella digital").assertExists()
                        waitFor { RepairExtras.parse(app.settingsNow.repairCustomChecks) == listOf("Face ID", "Huella digital") }
                        // Accesorio nuevo: queda marcado y se recuerda.
                        onAllNodesWithText("＋ Otro")[1].performClick(); settle()
                        onNode(isFocused()).performTextInput("Lápiz óptico"); settle()
                        onNodeWithText("Agregar").performClick(); settle()
                        waitFor { "Lápiz óptico" in RepairExtras.parse(app.settingsNow.repairCustomAccessories) }
                        // Quitar uno recordado: pregunta si también de la lista. En "¿Qué funciona?" sigue marcado.
                        onNodeWithContentDescription("Quitar Face ID").performClick(); settle()
                        onNodeWithText("¿Quitarlo también de la lista para los próximos equipos?").assertExists()
                        onNodeWithText("Sí, de la lista también").performClick(); settle()
                        waitFor { RepairExtras.parse(app.settingsNow.repairCustomChecks) == listOf("Huella digital") }
                        onNodeWithText("✓ Face ID").assertExists()
                        // Se guarda con la orden, como los de siempre.
                        onNodeWithText("Siguiente").performClick(); settle()
                        onNodeWithText("Guardar cambios").performClick()
                        waitFor { runBlocking { g.repo.repairById(r.id)!! }.conditionText.contains("Huella digital=mal") }
                        val saved = runBlocking { g.repo.repairById(r.id)!! }
                        assertTrue("Face ID=ok" in saved.conditionText)
                        assertTrue("Lápiz óptico" in saved.accessories.split(','))
                        assertTrue("Tapa trasera rayada=mal" in saved.conditionText)
                    }
                }
            }
        }
        g.repo.close()
    }

    @Test
    fun reciboConElQr() {
        val g = graph(cloud = true)
        val r = order(g)
        val app = AppState(g, CoroutineScope(Dispatchers.Default))
        val t = app.repairReceipt(r)
        val w = 400
        SkikoComposeUiTest(w * 2, 760 * 2, EmptyCoroutineContext, Density(2f)).runTest {
            setContent {
                VitrinaTheme(dark = false) {
                    Box(Modifier.fillMaxSize().background(Color(0xFFE9ECEB)), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.padding(12.dp).width((w - 24).dp).background(Color.White)) { TicketPreview(t, Modifier.padding(12.dp)) }
                    }
                }
            }
            repeat(6) { mainClock.advanceTimeBy(250) }
            shot("recibo-con-qr")
        }
        app.scope.cancel()
        g.repo.close()
    }

    // ---------- Ayudas ----------

    /** La configuración en memoria se pone al día un momento después de guardarla. */
    private suspend fun settled(g: AppGraph, ok: (com.vitrinapos.data.AppSettings) -> Boolean) {
        repeat(100) { if (ok(g.repo.settings.value)) return; kotlinx.coroutines.delay(20) }
        assertTrue(ok(g.repo.settings.value), "la configuración no se puso al día")
    }

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(60) { if (ok()) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** La app completa con [setup]; devuelve con qué seguir dentro de la misma prueba. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit): (SkikoComposeUiTest.(AppState) -> Unit) -> Unit = { block ->
        val (w, h) = if (phone) 412 to 1250 else 1280 to 900
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first()
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }

    /** Una ventana suelta (el aviso por WhatsApp) sobre la app. */
    private fun ui(g: AppGraph, phone: Boolean, content: @androidx.compose.runtime.Composable (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 900 else 1280 to 900
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first(); state = it } }
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides app) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                            content(app)
                        }
                    }
                }
            }
            settle()
            block(state!!)
        }
    }
}
