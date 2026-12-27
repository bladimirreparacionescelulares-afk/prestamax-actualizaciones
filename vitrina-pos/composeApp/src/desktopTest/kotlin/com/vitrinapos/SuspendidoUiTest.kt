package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Negocio suspendido (maqueta aprobada, frames A, B y C): tarjeta roja en Mi plan y arriba en Inicio. Por falta de pago, el
 * dueño ve "Pagar y reactivar" (lleva a Pagar el plan) y un empleado "Avísale al dueño del negocio"; por otra razón,
 * "Escribir a Vitrina POS". Al aprobarse el pago, sin cerrar la app: "Tu negocio se reactivó y está pagado hasta el…".
 * Contra una nube de prueba, en la computadora y en el celular. Capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*SuspendidoUi*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class SuspendidoUiTest {
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val since = now - 7 * day
    private val json = Json { encodeDefaults = true }

    /** La nube de prueba: suspendido por [reason] ("pago" u "otra") hasta que se paga. */
    private inner class FakeCloud(@Volatile var reason: String = "pago") {
        @Volatile var state = "SUSPENDED"
        @Volatile var rev = 0L
        val modules = listOf("ventas", "inventario", "clientes")
        fun until() = if (state == "ACTIVE") now + 365 * day else now - 37 * day
        fun ent() = Entitlements("esencial", "Esencial", state, until(), modules, 1, 2, 1,
            suspendedReason = if (state == "SUSPENDED") reason else "", suspendedSince = since.takeIf { state == "SUSPENDED" })
        val month = PaymentInfo(1, 1, "Spa Armonía", "esencial", 1, 99000, "transferencia", "88123", "aprobado", true, "", now - 37 * day, now - 68 * day, now - 67 * day)
        val year = PaymentInfo(2, 1, "Spa Armonía", "esencial", 12, 990000, "paypal", "", "aprobado", false, "Pagado en línea · Reactivó el negocio", now + 365 * day, now - 60_000L, now - 30_000L)
        fun view() = BillingView("esencial", "Esencial", state, until(), 99000, 99000, emptyList(),
            listOf(PayOption(1, 99000, now + 31 * day), PayOption(3, 297000, now + 92 * day), PayOption(12, 990000, now + 365 * day, saving = 198000)),
            listOf("tarjeta", "paypal", "transferencia"), "Banco Popular · Ahorros · 812-345678-9 · Vitrina POS", 5,
            if (state == "ACTIVE") listOf(year, month) else listOf(month), rate = 5935, cardBy = "Azul", entitlements = ent())
        val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun reply(path: String, body: () -> String) = createContext(path) { ex ->
                val b = body().toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            reply("/v1/sesion/ficha") { json.encodeToString(TokenResponse.serializer(), TokenResponse("t", now + day, "e1", ent(), "PC")) }
            reply("/v1/cambios") { Thread.sleep(250); json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1", entitlements = ent(), planRev = rev)) }
            reply("/v1/cobro") { json.encodeToString(BillingView.serializer(), view()) }
            reply("/v1/equipos") { "[]" }
            start()
        }
        fun pay() { state = "ACTIVE"; rev++ }
    }

    private fun graph(tag: String, cloud: FakeCloud): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val platform = DesktopPlatform()
        Repository(platform).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Spa Armonía", businessType = BusinessType.PHONES.name, onboarded = true, currencySymbol = "RD$", requireCash = false))
                saveUser(null, "Daniela Pérez", "2468", Roles.ADMIN, true)
                saveUser(null, "Ana Rosario", "1357", Roles.SELLER, true)
            }
            metaPut("role", NetRole.CLOUD); metaPut("cloud.url", "http://127.0.0.1:${cloud.http.address.port}"); metaPut("cloud.device", "eq_1")
            metaPut("cloud.secret", Crypto.hex(platform.protect("s".toByteArray()))); metaPut("epoch", "e1"); metaPut("deviceName", "Caja 1")
            close()
        }
        return AppGraph(platform)
    }

    private fun owner(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun employee(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.SELLER }

    private fun waitFor(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { if (System.currentTimeMillis() > end) throw AssertionError("No pasó: $what"); Thread.sleep(30) }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) {
                System.getProperty("screenshots")?.let { File(it, "arbol-$what.txt").writeText(onRoot(useUnmergedTree = true).printToString()) }
                throw AssertionError("No salió: $what")
            }
            Thread.sleep(20)
        }
    }

    private val sinceText get() = "desde el ${Time.shortDate(since)}"

    @Test
    fun duenoEnLaComputadoraPorFaltaDePago() = runDesktopComposeUiTest(1280, 900) {
        val cloud = FakeCloud("pago")
        val g = graph("susp-pc", cloud)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
            // Inicio: la tarjeta roja con el botón al lado (en vez del aviso de antes).
            until("tarjeta roja de inicio") { has(hasText("Tu negocio está suspendido")) }
            assertTrue(has(hasText("Por falta de pago $sinceText. Puedes consultar, pero no vender ni registrar nada.")))
            assertFalse(has(hasText("Comunícate con Vitrina POS", substring = true)), "ya no sale el aviso de antes")
            // "Pagar y reactivar" lleva a la pantalla de pagar de siempre, con la tarjeta roja arriba.
            onNodeWithTag("inicio-pagar-y-reactivar").performClick()
            until("pagar el plan") { has(hasTestTag("plan-suspendido-pago")) }
            assertTrue(has(hasText("¿Por cuánto tiempo vas a pagar?")))
            assertTrue(has(hasText("Suspendido por falta de pago $sinceText · no se puede vender ni registrar nada")))
        } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
    }

    @Test
    fun miPlanPorFaltaDePagoEnComputadoraYCelular() {
        for ((w, wide) in listOf(1280 to true, 412 to false)) runDesktopComposeUiTest(w, 1100) {
            val cloud = FakeCloud("pago")
            val g = graph("susp-miplan-$w", cloud)
            try {
                mainClock.autoAdvance = false
                setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.open(Screen.MyPlan) } }
                until("tarjeta roja de mi plan $w") { has(hasTestTag("plan-suspendido-pago")) }
                assertTrue(has(hasText("SUSPENDIDO")))
                assertTrue(has(hasText("Plan Esencial")))
                assertTrue(has(hasText("Para seguir")) && has(hasText("Paga y se reactiva")))
                until("último pago $w") { has(hasText("Último pago")) }
                // El precio sale solo en la computadora (como la maqueta).
                assertEquals(wide, has(hasText("Precio")), "precio en $w")
                assertTrue(has(hasTestTag("pagar-y-reactivar")))
                assertTrue(has(hasText("Con tarjeta o PayPal se reactiva al momento. Por transferencia, cuando aprobemos el comprobante.")))
                assertFalse(has(hasText("Pagar el plan")))
                assertFalse(has(hasText("💬 Escribir a Vitrina POS")))
                onNodeWithTag("pagar-y-reactivar").performClick()
                until("pagar desde mi plan $w") { has(hasText("¿Por cuánto tiempo vas a pagar?")) }
            } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
        }
    }

    @Test
    fun inicioDelCelularYDelEmpleado() {
        for (w in listOf(412, 1280)) runDesktopComposeUiTest(w, 900) {
            val cloud = FakeCloud("pago")
            val g = graph("susp-empleado-$w", cloud)
            var app: AppState? = null
            try {
                mainClock.autoAdvance = false
                setContent { App(g) { a -> app = a; a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
                until("dueño $w") { has(hasText("Tu negocio está suspendido")) }
                assertTrue(has(hasTestTag("inicio-pagar-y-reactivar")))
                // Un empleado: sin botón, que le avise al dueño.
                app!!.repo.currentUser.value = employee(g)
                until("empleado $w") { has(hasText("El negocio está suspendido")) }
                assertTrue(has(hasText("No se puede vender ni registrar nada. Avísale al dueño del negocio.")))
                assertFalse(has(hasTestTag("inicio-pagar-y-reactivar")))
            } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
        }
    }

    @Test
    fun porOtraRazonEscribirAVitrina() {
        for ((w, wide) in listOf(412 to false, 1280 to true)) runDesktopComposeUiTest(w, 1000) {
            val cloud = FakeCloud("otra")
            val g = graph("susp-otra-$w", cloud)
            var app: AppState? = null
            try {
                mainClock.autoAdvance = false
                setContent { App(g) { a -> app = a; a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
                until("inicio otra razón $w") { has(hasText("Escríbele a Vitrina POS para reactivarlo.")) }
                assertTrue(has(hasText("Tu negocio está suspendido")))
                assertFalse(has(hasTestTag("inicio-pagar-y-reactivar")))
                app!!.open(Screen.MyPlan)
                until("mi plan otra razón $w") { has(hasTestTag("plan-suspendido-otra")) }
                assertTrue(has(hasText("Este negocio fue suspendido por Vitrina POS. Escríbenos para saber cómo reactivarlo.")))
                assertTrue(has(hasTestTag("escribir-a-vitrina")))
                assertFalse(has(hasTestTag("pagar-y-reactivar")))
                assertFalse(has(hasText("Paga y se reactiva")))
                assertFalse(has(hasText("Precio")), "sin precio por otra razón ($wide)")
            } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
        }
    }

    @Test
    fun alPagarSeReactivaSinCerrarLaApp() = runDesktopComposeUiTest(1280, 900) {
        val cloud = FakeCloud("pago")
        val g = graph("susp-pago", cloud)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
            until("suspendido") { has(hasText("Tu negocio está suspendido")) }
            cloud.pay()
            until("aviso verde") { has(hasTestTag("aviso-pago-recibido")) }
            assertTrue(has(hasText("✅ ¡Pago recibido! Tu negocio se reactivó y está pagado hasta el", substring = true)))
            assertFalse(has(hasText("Tu negocio está suspendido")))
            assertEquals("ACTIVE", g.cloud!!.plan.value?.state)
        } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
    }

    // ---------------- Capturas (como la maqueta: computadora y celular) ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            File(dir, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            if (name in forGuide) guia?.let { gd -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(gd, "$name.webp").writeBytes(it.bytes) } }
        }
    }

    /** Las que van en la Guía de uso (1.11 Mi plan y pagar el plan). */
    private val forGuide = setOf("plan-suspendido-celular", "plan-suspendido-inicio-pc")

    @Test
    fun capturas() {
        if (System.getProperty("screenshots") == null) return
        for (reason in listOf("pago", "otra")) {
            val cloud = FakeCloud(reason)
            val g = graph("susp-shots-$reason", cloud)
            fun shot(name: String, w: Int, h: Int, d: Float, who: () -> com.vitrinapos.db.AppUser, setup: (AppState) -> Unit) =
                scene(name, w, h, d) { App(g) { a -> a.repo.currentUser.value = who(); setup(a) } }
            try {
                waitFor("suspendido") { g.cloud?.plan?.value?.state == "SUSPENDED" }
                if (reason == "pago") {
                    shot("plan-suspendido-celular", 412, 900, 2f, { owner(g) }) { it.selectTab(Screen.Home); it.open(Screen.MyPlan) }
                    shot("plan-suspendido-pc", 1440, 820, 1.4f, { owner(g) }) { it.selectTab(Screen.Home); it.open(Screen.MyPlan) }
                    shot("plan-suspendido-pagar-celular", 412, 1000, 2f, { owner(g) }) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
                    shot("plan-suspendido-inicio-celular", 412, 820, 2f, { owner(g) }) { it.selectTab(Screen.Home) }
                    shot("plan-suspendido-inicio-pc", 1440, 620, 1.4f, { owner(g) }) { it.selectTab(Screen.Home) }
                    shot("plan-suspendido-inicio-empleado-celular", 412, 820, 2f, { employee(g) }) { it.selectTab(Screen.Home) }
                    cloud.pay()
                    waitFor("pago recibido") { g.cloud?.paidNotice?.value != null }
                    shot("plan-reactivado-inicio-pc", 1440, 620, 1.4f, { owner(g) }) { it.selectTab(Screen.Home) }
                } else {
                    shot("plan-suspendido-otra-celular", 412, 900, 2f, { owner(g) }) { it.selectTab(Screen.Home); it.open(Screen.MyPlan) }
                    shot("plan-suspendido-otra-inicio-celular", 412, 820, 2f, { owner(g) }) { it.selectTab(Screen.Home) }
                }
            } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
        }
    }
}
