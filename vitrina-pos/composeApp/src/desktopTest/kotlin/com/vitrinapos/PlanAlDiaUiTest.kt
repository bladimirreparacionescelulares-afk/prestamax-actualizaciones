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
 * El plan se pone al día sin cerrar la app (la maqueta aprobada): con el plan vencido Inicio dice "El plan venció"; en cuanto
 * la nube manda el plan pagado sale "¡Pago recibido!" en verde y Mi plan dice "Plan Pro · pagado por 1 año". Contra una nube
 * de prueba. Capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*PlanAlDiaUi*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class PlanAlDiaUiTest {
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val json = Json { encodeDefaults = true }

    /** La nube de prueba: [state] es lo que manda (vencido, pagado por un año, en gracia o de prueba). */
    private inner class FakeCloud {
        @Volatile var state = "READ_ONLY"
        @Volatile var rev = 0L
        val modules = listOf("ventas", "inventario", "taller", "cotizaciones")
        fun until() = when (state) {
            "ACTIVE" -> now + 360 * day
            "GRACE" -> now - 2 * day
            "TRIAL" -> now + 9 * day
            else -> now - 5 * day
        }
        fun ent() = Entitlements("pro", "Pro", state, until(), modules, 10, 0, 0)
        val month = PaymentInfo(1, 1, "Bladi Tech Celular", "pro", 1, 349000, "transferencia", "88123", "aprobado", true, "", now - 5 * day, now - 36 * day, now - 35 * day)
        val year = PaymentInfo(2, 1, "Bladi Tech Celular", "pro", 12, 3490000, "transferencia", "45210", "aprobado", true, "", now + 360 * day, now - 4 * 3_600_000L, now - 3_600_000L)
        fun view() = BillingView("pro", "Pro", state, until(), 349000, 349000, emptyList(),
            listOf(PayOption(1, 349000, until().coerceAtLeast(now) + 31 * day), PayOption(3, 1047000, until().coerceAtLeast(now) + 92 * day),
                PayOption(12, 3490000, until().coerceAtLeast(now) + 365 * day, saving = 698000)),
            listOf("transferencia"), "Banco Popular · Ahorros · 812-345678-9 · Vitrina POS", 5,
            when (state) { "ACTIVE" -> listOf(year, month); "TRIAL" -> emptyList(); else -> listOf(month) }, entitlements = ent())
        val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun reply(path: String, body: () -> String) = createContext(path) { ex ->
                val b = body().toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            reply("/v1/sesion/ficha") { json.encodeToString(TokenResponse.serializer(), TokenResponse("t", now + day, "e1", ent(), "PC")) }
            reply("/v1/cambios") { Thread.sleep(250); json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1", entitlements = ent(), planRev = rev)) }
            reply("/v1/cobro") { json.encodeToString(BillingView.serializer(), view()) }
            start()
        }
        fun pay() { state = "ACTIVE"; rev++ }
    }

    private fun graph(tag: String, cloud: FakeCloud): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
        val platform = DesktopPlatform()
        // El negocio y su dueño (antes de conectarlo: así no hay nada que mandar a la nube).
        Repository(platform).apply {
            runBlocking {
                saveSettings(settings.value.copy(businessName = "Bladi Tech Celular", businessType = BusinessType.PHONES.name, onboarded = true, currencySymbol = "RD$", requireCash = false))
                saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            }
            metaPut("role", NetRole.CLOUD); metaPut("cloud.url", "http://127.0.0.1:${cloud.http.address.port}"); metaPut("cloud.device", "eq_1")
            metaPut("cloud.secret", Crypto.hex(platform.protect("s".toByteArray()))); metaPut("epoch", "e1"); metaPut("deviceName", "Caja 1")
            close()
        }
        return AppGraph(platform)
    }

    private fun owner(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first()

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

    @Test
    fun elAvisoRojoSeVaAlPagarSinCerrarLaApp() = runDesktopComposeUiTest(1280, 900) {
        val cloud = FakeCloud()
        val g = graph("plan-al-dia-ui", cloud)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home) } }
            until("aviso rojo") { has(hasText("El plan venció: puedes consultar", substring = true)) }
            assertFalse(has(hasText("Pago recibido", substring = true)))
            // Se aprueba el pago en la nube (el panel o la transferencia): sin cerrar la app.
            cloud.pay()
            until("aviso verde") { has(hasTestTag("aviso-pago-recibido")) }
            assertTrue(has(hasText("¡Pago recibido! Tu plan está al día hasta el", substring = true)))
            assertFalse(has(hasText("El plan venció", substring = true)), "el aviso rojo ya no está")
            assertEquals("ACTIVE", g.cloud!!.plan.value?.state)
            // Al tocarlo se quita (y si no, se quita solo).
            onNodeWithTag("aviso-pago-recibido").performClick()
            until("se quitó") { !has(hasTestTag("aviso-pago-recibido")) }
            assertFalse(has(hasText("El plan venció", substring = true)))
        } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
    }

    @Test
    fun miPlanDicePagadoPorUnAno() = runDesktopComposeUiTest(1280, 1100) {
        val cloud = FakeCloud().apply { pay() }
        val g = graph("plan-mi-plan-ui", cloud)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.open(Screen.PayPlan) } }
            until("tarjeta del plan") { has(hasTestTag("plan-estado-active")) }
            assertTrue(has(hasText("Plan Pro · pagado por 1 año")))
            assertTrue(has(hasText("● AL DÍA")))
            assertTrue(has(hasText("¿Quieres adelantar tu próximo pago?")))
            assertTrue(has(hasText("2 MESES GRATIS")))
            // Sale marcado 1 año y el resumen lo dice; al elegir 1 mes cambia.
            assertTrue(has(hasText("Plan Pro · 1 año")))
            onNodeWithTag("periodo-1").performClick()
            until("1 mes") { has(hasText("Plan Pro · 1 mes")) }
            assertTrue(has(hasText("Pagar por transferencia")))
        } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
    }

    @Test
    fun miPlanVencido() = runDesktopComposeUiTest(412, 1000) {
        val cloud = FakeCloud()
        val g = graph("plan-vencido-ui", cloud)
        try {
            mainClock.autoAdvance = false
            setContent { App(g) { a -> a.repo.currentUser.value = owner(g); a.selectTab(Screen.Home); a.open(Screen.PayPlan) } }
            until("tarjeta roja") { has(hasTestTag("plan-estado-read_only")) }
            assertTrue(has(hasText("VENCIDO")))
            assertTrue(has(hasText("puedes consultar, pero no vender", substring = true)))
            assertTrue(has(hasText("¿Por cuánto tiempo vas a pagar?")))
            assertTrue(has(hasText("Pagar para seguir")))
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
    private val forGuide = setOf("plan-mi-plan-pc", "plan-vencido-celular", "plan-pago-recibido-pc")

    @Test
    fun capturas() {
        if (System.getProperty("screenshots") == null) return
        val cloud = FakeCloud()
        val g = graph("plan-shots", cloud)
        val who = owner(g)
        fun shot(name: String, w: Int, h: Int, d: Float, setup: (AppState) -> Unit) = scene(name, w, h, d) { App(g) { a -> a.repo.currentUser.value = who; setup(a) } }
        try {
            waitFor("plan vencido") { g.cloud?.plan?.value?.state == "READ_ONLY" }
            shot("plan-vencido-inicio-pc", 1440, 620, 1.4f) { it.selectTab(Screen.Home) }
            shot("plan-vencido-celular", 412, 1120, 2f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            shot("plan-vencido-pc", 1440, 1000, 1.4f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            cloud.state = "GRACE"; cloud.rev++
            waitFor("en gracia") { g.cloud?.plan?.value?.state == "GRACE" }
            shot("plan-gracia-celular", 412, 1120, 2f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            cloud.state = "TRIAL"; cloud.rev++
            waitFor("prueba") { g.cloud?.plan?.value?.state == "TRIAL" }
            shot("plan-prueba-celular", 412, 1120, 2f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            cloud.state = "READ_ONLY"; cloud.rev++
            waitFor("vencido otra vez") { g.cloud?.plan?.value?.state == "READ_ONLY" }
            // Se aprueba el pago con la app abierta.
            cloud.pay()
            waitFor("pago recibido") { g.cloud?.paidNotice?.value != null }
            shot("plan-pago-recibido-pc", 1440, 620, 1.4f) { it.selectTab(Screen.Home) }
            shot("plan-pago-recibido-celular", 412, 900, 2f) { it.selectTab(Screen.Home) }
            shot("plan-mi-plan-pc", 1440, 1000, 1.4f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            shot("plan-mi-plan-celular", 412, 1220, 2f) { it.selectTab(Screen.Home); it.open(Screen.PayPlan) }
            shot("plan-detalle-celular", 412, 1100, 2f) { it.selectTab(Screen.Home); it.open(Screen.MyPlan) }
        } finally { g.cloud?.stop(); g.repo.close(); cloud.http.stop(0) }
    }
}
