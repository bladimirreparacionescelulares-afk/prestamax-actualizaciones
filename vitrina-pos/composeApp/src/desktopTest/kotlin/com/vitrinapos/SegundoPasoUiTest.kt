package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.BusinessChoice
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.ErrorCodes
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.SecondStep
import com.vitrinapos.net.StepTickets
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.CloudAccountScreen
import com.vitrinapos.ui.screens.CloudMode
import com.vitrinapos.ui.screens.SecondStepHost
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Entrar en un equipo nuevo con la verificación en dos pasos (maqueta S6): después de la contraseña sale "Escribe el código
 * de tu app" (en la computadora, la tarjeta en el medio sobre el verde oscuro; en el celular, toda la pantalla), las 6 cajas
 * entran solas al llegar al sexto número, el error va debajo de las cajas, "Usar un código de respaldo" y "‹ Volver" (o Esc).
 * Por correo: el correo tapado y "Mandarlo otra vez (en 45 s)". Contra una nube de prueba.
 * Capturas: ./gradlew :composeApp:desktopTest --tests '*SegundoPasoUi*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class SegundoPasoUiTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
    private val day = 86_400_000L

    private inner class FakeCloud(val method: String = "app") {
        val logins = CopyOnWriteArrayList<LoginRequest>()
        val ent = Entitlements("pro", "Pro", "ACTIVE", System.currentTimeMillis() + 20 * day, listOf("ventas"), 3, 5, 1)
        val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun send(ex: HttpExchange, code: Int, body: String, headers: Map<String, String> = emptyMap()) {
                val b = body.toByteArray(); ex.responseHeaders.add("Content-Type", "application/json")
                headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
                ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            fun err(ex: HttpExchange, code: Int, e: ErrorBody) = send(ex, code, json.encodeToString(ErrorBody.serializer(), e))
            fun body(ex: HttpExchange) = ex.requestBody.use { String(it.readBytes()) }
            createContext("/v1/sesion/negocios") { send(it, 200, json.encodeToString(ListSerializer(BusinessChoice.serializer()), listOf(BusinessChoice(7, "Bladi Tech Celular", "Pro", "ACTIVE", 1)))) }
            createContext("/v1/sesion/sucursales") { send(it, 200, "[]") }
            createContext("/v1/sesion/equipo") { ex ->
                val r = json.decodeFromString(LoginRequest.serializer(), body(ex))
                logins += r
                val ok = r.ticket == "pase-bueno" || (!r.backup && r.code == "123456") || (r.backup && r.code == "ABCD-1234")
                when {
                    ok -> send(ex, 200, json.encodeToString(DeviceCredentials.serializer(), DeviceCredentials("eq_nuevo", "secreto", 7, "Bladi Tech Celular")),
                        mapOf(SecondStep.HEADER to "pase-bueno"))
                    r.code.isEmpty() -> err(ex, 401, ErrorBody(error = SecondStep.OLD_APP, code = ErrorCodes.TWO_STEP, method = method, email = "eld•••••@gmail.com"))
                    else -> err(ex, 401, ErrorBody(error = "El código no es correcto. Te quedan 4 intentos.", code = ErrorCodes.TWO_STEP_WRONG))
                }
            }
            createContext("/v1/sesion/ficha") { send(it, 200, json.encodeToString(TokenResponse.serializer(), TokenResponse("t", System.currentTimeMillis() + day, "e1", ent, "Laptop"))) }
            createContext("/v1/cambios") { Thread.sleep(200); send(it, 200, json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1", entitlements = ent))) }
            start()
        }
        val url get() = "http://127.0.0.1:${http.address.port}"
    }

    private fun graph(tag: String, cloud: FakeCloud): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        return AppGraph(DesktopPlatform()).also { it.setDeviceName("Laptop nueva"); it.repo.metaPut("cloud.url", cloud.url) }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            waitForIdle()
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(30)
        }
    }

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        waitForIdle()
        val img = org.jetbrains.skia.Image.makeFromBitmap((this as androidx.compose.ui.test.SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** Abre "Iniciar sesión", escribe el correo y la contraseña y toca Entrar: sale "Escribe el código". */
    private fun ComposeUiTest.start(g: AppGraph, email: String, dark: Boolean, onClose: () -> Unit) {
        setContent {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope) }
            VitrinaTheme(dark) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface { CloudAccountScreen(CloudMode.LOGIN, entry = true) { onClose() } }
                    SecondStepHost()
                }
            }
        }
        val fields = onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement(email)
        fields[1].performTextReplacement("Mostrador2026")
        onNodeWithText("Entrar").performClick()
        until("la pantalla del código") { has(hasTestTag("segundo-paso")) }
    }

    private fun flow(w: Int, h: Int, name: String, dark: Boolean = false) = runDesktopComposeUiTest(w, h) {
        val cloud = FakeCloud()
        val g = graph("dospasos-$name", cloud)
        var closed = false
        try {
            start(g, "eladio.$name@gmail.com", dark) { closed = true }
            assertTrue(has(hasText("Escribe el código de tu app")))
            assertTrue(has(hasText("Bladi Tech Celular")) || w < 600)
            assertTrue(has(hasText("Los 6 números de Vitrina POS en tu app de códigos. Este equipo queda autorizado: no lo pide otra vez.")))
            onNodeWithTag("segundo-paso-codigo").performTextReplacement("618")
            shot("s6-$name-1-codigo")
            // Un código malo: entra solo al sexto número y el error sale debajo de las cajas (se borran para escribir otro).
            onNodeWithTag("segundo-paso-codigo").performTextReplacement("618000")
            until("el error") { has(hasText("El código no es correcto. Te quedan 4 intentos.")) }
            shot("s6-$name-2-error")
            assertEquals(listOf("", "618000"), cloud.logins.map { it.code })
            // El bueno (pegado entero): entra y el equipo queda en la nube.
            onNodeWithTag("segundo-paso-codigo").performTextReplacement("123456")
            until("entró", 15_000) { closed }
            assertEquals("123456", cloud.logins.last().code)
            assertEquals("eq_nuevo", g.repo.metaGet("cloud.device"))
            assertEquals("pase-bueno", StepTickets.ticketFor("eladio.$name@gmail.com"), "guarda el pase para lo que sigue")
            assertFalse(has(hasTestTag("segundo-paso")))
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }

    @Test fun enLaComputadora() = flow(1280, 860, "pc")

    @Test fun enElCelular() = flow(412, 892, "celular")

    @Test fun enElCelularOscuro() = flow(412, 892, "celular-oscuro", dark = true)

    @Test fun enLaComputadoraOscuro() = flow(1280, 860, "pc-oscuro", dark = true)

    @Test
    fun conUnCodigoDeRespaldo() = runDesktopComposeUiTest(412, 892) {
        val cloud = FakeCloud()
        val g = graph("dospasos-respaldo", cloud)
        var closed = false
        try {
            start(g, "respaldo@gmail.com", false) { closed = true }
            onNodeWithTag("segundo-paso-cambiar").performClick()
            until("el campo de respaldo") { has(hasTestTag("segundo-paso-respaldo")) }
            assertTrue(has(hasText("Escribe un código de respaldo")))
            onNodeWithTag("segundo-paso-respaldo").performTextReplacement("abcd1234")
            assertTrue(has(hasText("ABCD-1234")))
            shot("s6-celular-3-respaldo")
            onNode(hasText("Entrar") and androidx.compose.ui.test.hasClickAction()).performClick()
            until("entró", 15_000) { closed }
            assertTrue(cloud.logins.last().backup)
            assertEquals("ABCD-1234", cloud.logins.last().code)
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }

    @Test
    fun porCorreoEnLaComputadora() = correo(1280, 860, "pc")

    @Test
    fun porCorreoEnElCelular() = correo(412, 892, "celular")

    private fun correo(w: Int, h: Int, name: String) = runDesktopComposeUiTest(w, h) {
        val cloud = FakeCloud(method = "correo")
        val g = graph("dospasos-correo-$name", cloud)
        try {
            start(g, "correo.$name@gmail.com", false) {}
            assertTrue(has(hasText("Escribe el código del correo")))
            assertTrue(has(hasText("Te mandamos 6 números a eld•••••@gmail.com. Vencen en 10 minutos. Este equipo queda autorizado: no lo pide otra vez.")))
            assertTrue(onAllNodes(hasTestTag("segundo-paso-reenviar"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue(has(hasText("Mandarlo otra vez (en 4", substring = true)))
            shot("s6-$name-4-correo")
            // Pasados los 45 s se puede pedir otro: la nube recibe el mismo pedido sin código (y manda otro correo).
            com.vitrinapos.ui.screens.SecondStepGate.ask!!.let { it.sentAt -= 46_000 }
            until("se puede mandar otra vez") { has(hasText("Mandarlo otra vez")) }
            onNodeWithTag("segundo-paso-reenviar").performClick()
            until("lo pidió otra vez") { cloud.logins.size == 2 }
            until("vuelve a contar") { has(hasText("Mandarlo otra vez (en 4", substring = true)) }
            assertEquals(listOf("", ""), cloud.logins.map { it.code })
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }

    @Test
    fun volverConEsc() = runDesktopComposeUiTest(1280, 860) {
        val cloud = FakeCloud()
        val g = graph("dospasos-volver", cloud)
        try {
            start(g, "volver@gmail.com", false) {}
            onNodeWithTag("segundo-paso-codigo").performKeyInput { pressKey(Key.Escape) }
            until("volvió a entrar") { !has(hasTestTag("segundo-paso")) }
            // Queda en "Iniciar sesión", sin ningún error y con lo escrito.
            assertTrue(has(hasText("Iniciar sesión")))
            assertFalse(has(hasText(SecondStep.OLD_APP)))
            assertEquals(1, cloud.logins.size)
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }
}
