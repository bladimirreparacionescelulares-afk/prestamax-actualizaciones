package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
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
import com.vitrinapos.net.LoginDevice
import com.vitrinapos.net.LoginDevicesRequest
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.Message
import com.vitrinapos.net.RemoveLoginDeviceRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.CloudAccountScreen
import com.vitrinapos.ui.screens.CloudMode
import com.vitrinapos.ui.screens.changePlanUrl
import com.vitrinapos.ui.screens.usedAgo
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Llegó al límite de equipos al entrar en uno nuevo (maqueta aprobada, frame C): el mensaje sigue igual con "cambia de
 * plan" como enlace (abre Mi cuenta en la página con el correo puesto) y "Quitar un equipo" muestra "¿Cuál equipo
 * quitas?"; al quitar uno, la pantalla vuelve a entrar sola. Contra una nube de prueba, en el celular y la computadora.
 * Capturas: ./gradlew :composeApp:desktopTest --tests '*QuitarEquipoUi*' -Dscreenshots=CARPETA
 */
@OptIn(ExperimentalTestApi::class)
class QuitarEquipoUiTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false }
    private val day = 86_400_000L

    /** La nube de prueba: el plan permite 1 equipo y ya está DESKTOP-IHV6BPR, hasta que se quita. */
    private inner class FakeCloud(val employee: Boolean = false) {
        @Volatile var removed: RemoveLoginDeviceRequest? = null
        @Volatile var listAsked: LoginDevicesRequest? = null
        @Volatile var logins = 0
        val ent = Entitlements("masajes-basico", "Masajes Básico", "ACTIVE", System.currentTimeMillis() + 20 * day, listOf("ventas", "spa"), 1, 2, 1)
        val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun send(ex: HttpExchange, code: Int, body: String) {
                val b = body.toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            fun body(ex: HttpExchange) = ex.requestBody.use { String(it.readBytes()) }
            createContext("/v1/sesion/negocios") { send(it, 200, json.encodeToString(ListSerializer(BusinessChoice.serializer()), listOf(BusinessChoice(7, "Spa Armonía", "Masajes Básico", "ACTIVE", 1)))) }
            createContext("/v1/sesion/sucursales") { send(it, 200, "[]") }
            createContext("/v1/sesion/equipos/quitar") { ex ->
                removed = json.decodeFromString(RemoveLoginDeviceRequest.serializer(), body(ex))
                send(ex, 200, json.encodeToString(Message.serializer(), Message(message = "Listo")))
            }
            createContext("/v1/sesion/equipos") { ex ->
                listAsked = json.decodeFromString(LoginDevicesRequest.serializer(), body(ex))
                if (employee) send(ex, 403, json.encodeToString(ErrorBody.serializer(), ErrorBody(error = "Pídele al dueño del negocio que quite uno")))
                else send(ex, 200, json.encodeToString(ListSerializer(LoginDevice.serializer()), listOf(LoginDevice("eq_viejo", "DESKTOP-IHV6BPR", "Windows", "1.111.1", System.currentTimeMillis() - 3 * day))))
            }
            createContext("/v1/sesion/equipo") { ex ->
                val r = json.decodeFromString(LoginRequest.serializer(), body(ex))
                logins++
                if (removed == null) send(ex, 403, json.encodeToString(ErrorBody.serializer(), ErrorBody(error = "Tu plan permite 1 equipo. Quita uno en Más → Equipos o cambia de plan.", code = ErrorCodes.DEVICE_LIMIT)))
                else send(ex, 200, json.encodeToString(DeviceCredentials.serializer(), DeviceCredentials("eq_nuevo", "secreto", r.businessId ?: 7, "Spa Armonía")))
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
        val img = org.jetbrains.skia.Image.makeFromBitmap((this as androidx.compose.ui.test.SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun flow(w: Int, h: Int, name: String) = runDesktopComposeUiTest(w, h) {
        val cloud = FakeCloud()
        val g = graph("quitar-$name", cloud)
        var closed = false
        val opened = mutableListOf<String>()
        try {
            setContent {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(g, scope) }
                VitrinaTheme { CompositionLocalProvider(LocalAppState provides app) { androidx.compose.material3.Surface { CloudAccountScreen(CloudMode.LOGIN, entry = true) { closed = true } } } }
            }
            val fields = onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement("morontad01@correo.com")
            fields[1].performTextReplacement("Mostrador2026")
            onNodeWithText("Entrar").performClick()
            // El mensaje sigue igual; "cambia de plan" es un enlace y debajo, "Quitar un equipo".
            until("el límite de equipos") { has(hasTestTag("limite-equipos")) }
            assertTrue(has(hasText("Tu plan permite 1 equipo. Quita uno en Más → Equipos o cambia de plan.")))
            assertTrue(has(hasTestTag("quitar-un-equipo")))
            shot("frame-c-$name-1-limite")
            onNodeWithTag("quitar-un-equipo").performClick()
            until("la lista de equipos") { has(hasText("DESKTOP-IHV6BPR")) }
            assertTrue(has(hasText("¿Cuál equipo quitas?")) && has(hasText("Windows · 1.111.1 · usado hace 3 días")))
            assertEquals(LoginDevicesRequest("morontad01@correo.com", "Mostrador2026", 7), cloud.listAsked)
            shot("frame-c-$name-2-cual-quitas")
            onNodeWithTag("quitar-eq_viejo").performClick()
            // Quita el equipo viejo y vuelve a entrar sola en el mismo negocio.
            until("entró", 15_000) { closed }
            assertEquals(RemoveLoginDeviceRequest("morontad01@correo.com", "Mostrador2026", 7, "eq_viejo", "Laptop nueva"), cloud.removed)
            assertEquals(2, cloud.logins)
            assertEquals("eq_nuevo", g.repo.metaGet("cloud.device"))
            opened += changePlanUrl(cloud.url, "MorontaD01@correo.com")
            assertEquals(cloud.url + "/cuenta?correo=morontad01%40correo.com", opened.single())
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }

    @Test fun enElCelular() = flow(412, 892, "celular")

    @Test fun enLaComputadora() = flow(1280, 860, "pc")

    @Test
    fun unEmpleadoNoQuitaEquipos() = runDesktopComposeUiTest(412, 892) {
        val cloud = FakeCloud(employee = true)
        val g = graph("quitar-empleado", cloud)
        try {
            setContent {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(g, scope) }
                VitrinaTheme { CompositionLocalProvider(LocalAppState provides app) { androidx.compose.material3.Surface { CloudAccountScreen(CloudMode.LOGIN, entry = true) {} } } }
            }
            val fields = onAllNodes(hasSetTextAction())
            fields[0].performTextReplacement("ana@correo.com")
            fields[1].performTextReplacement("Mostrador2026")
            onNodeWithText("Entrar").performClick()
            until("el límite de equipos") { has(hasTestTag("quitar-un-equipo")) }
            onNodeWithTag("quitar-un-equipo").performClick()
            until("el aviso para el empleado") { has(hasText("Pídele al dueño del negocio que quite uno")) }
            assertEquals(null, cloud.removed)
        } finally { cloud.http.stop(0); runCatching { g.repo.close() } }
    }

    @Test
    fun cuandoSeUso() {
        val now = 10 * day
        assertEquals("usado hace 3 días", usedAgo(now - 3 * day, now))
        assertEquals("usado hace 5 minutos", usedAgo(now - 5 * 60_000, now))
        assertEquals("usado hace 1 hora", usedAgo(now - 61 * 60_000, now))
        assertEquals("usado ayer", usedAgo(now - 30 * 3_600_000L, now))
        assertEquals("sin usar todavía", usedAgo(null, now))
    }
}
