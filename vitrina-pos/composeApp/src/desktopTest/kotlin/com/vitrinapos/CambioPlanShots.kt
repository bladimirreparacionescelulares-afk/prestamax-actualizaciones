package com.vitrinapos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PlanChangeView
import com.vitrinapos.net.PlanOffer
import com.vitrinapos.net.PlanQuote
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.screens.ChangePlanBody
import com.vitrinapos.ui.screens.defaultPlanChoice
import com.vitrinapos.ui.screens.planFeatures
import com.vitrinapos.ui.screens.shortPlanName
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Cambiar de plan (frame D): la pantalla al subir, al bajar y Mi plan con el cambio programado, en celular y computadora (con -Dscreenshots=DIR). */
class CambioPlanShots {
    private val day = 86_400_000L
    private val basic = PlanOffer("masajes-basico", "Masajes Básico", "", 100_000, 1_000_000, 1, 2, 1, listOf("ventas", "spa"), current = true)
    private val mid = PlanOffer("spa", "Masajes", "", 190_000, 1_900_000, 3, 6, 1, listOf("ventas", "spa", "reservas"), recommended = true)
    private val pro = PlanOffer("masajes-pro", "Masajes Pro", "", 290_000, 2_900_000, 99, 0, 0, listOf("ventas", "spa", "reservas", "facturacion"))

    @Test
    fun lasAyudasDeLaPantalla() {
        assertEquals("1 equipo · 2 usuarios", planFeatures(basic))
        assertEquals("3 equipos · 6 usuarios · reservas en línea", planFeatures(mid))
        assertEquals("Sin límite de equipos · sucursales · e-CF", planFeatures(pro))
        assertEquals("Básico", shortPlanName("Masajes Básico", "Masajes"))
        assertEquals("Esencial", shortPlanName("Esencial", "Negocio"))
        assertEquals("Masajes", shortPlanName("Masajes", "Masajes Pro"))
        val v = PlanChangeView("masajes-basico", "Masajes Básico", "ACTIVE", plans = listOf(basic, mid, pro))
        assertEquals("spa", defaultPlanChoice(v))
        assertEquals("masajes-pro", defaultPlanChoice(v.copy(plans = listOf(basic, mid.copy(recommended = false), pro.copy(recommended = true)))))
        assertEquals("masajes-pro", defaultPlanChoice(v.copy(plans = listOf(basic.copy(current = false, recommended = true), mid.copy(current = true, recommended = false), pro))))
        assertEquals("masajes-pro", defaultPlanChoice(v.copy(plans = listOf(basic.copy(current = false), mid, pro.copy(current = true)))))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun cambiarDePlan() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("cambio-plan-shots").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true, currencySymbol = "RD$"))
            g.repo.saveUser(null, "Daniela", "2468", Roles.ADMIN, true)
        }
        val a = AppState(g, kotlinx.coroutines.MainScope())
        a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }

        val now = Time.now()
        val until = now + 18 * day
        fun quotes(): List<PlanQuote> = listOf(1, 3, 12).flatMap { m ->
            val price = { p: PlanOffer -> if (m == 12) p.yearly else p.monthly * m }
            listOf(
                PlanQuote(basic.id, basic.name, m, "mismo", price(basic), toPay = price(basic), from = now, until = until + m * 30 * day),
                PlanQuote(mid.id, mid.name, m, "subir", price(mid), 60_000, 18, basic.name, price(mid) - 60_000, from = now, until = now + m * 30 * day),
                PlanQuote(pro.id, pro.name, m, "subir", price(pro), 60_000, 18, basic.name, price(pro) - 60_000, from = now, until = now + m * 30 * day),
            )
        }
        val up = PlanChangeView("masajes-basico", "Masajes Básico", "ACTIVE", until, listOf(basic, mid, pro), quotes(), methods = listOf("tarjeta", "paypal", "transferencia"))
        // Bajar: tiene Masajes Pro y elige el Básico, con 3 equipos.
        val down = up.copy(plan = "masajes-pro", planName = "Masajes Pro", plans = listOf(basic.copy(current = false), mid, pro.copy(current = true)),
            quotes = listOf(PlanQuote(basic.id, basic.name, 1, "bajar", 100_000, toPay = 0, from = until,
                warnings = listOf("Masajes Básico permite 1 equipo y tienes 3: tendrás que quitar 2 en Más → Equipos."))))

        fun frame(title: String, body: @Composable () -> Unit): @Composable () -> Unit = {
            CompositionLocalProvider(LocalAppState provides a) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize()) {
                            ScreenHeader(title, subtitle = "Spa Armonía", onBack = {})
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) { body() }
                        }
                    }
                }
            }
        }
        val subir = frame("Cambiar de plan") { ChangePlanBody(up, "spa", 1, false, {}, {}, {}, {}, {}) }
        val bajar = frame("Cambiar de plan") { ChangePlanBody(down, "masajes-basico", 1, false, {}, {}, {}, {}, {}) }
        shot(dir, "cambiar-plan-subir-cel", 412, 1180, subir)
        shot(dir, "cambiar-plan-subir-pc", 1280, 1100, subir)
        shot(dir, "cambiar-plan-bajar-cel", 412, 1100, bajar)
        shot(dir, "cambiar-plan-bajar-pc", 1280, 1000, bajar)

        // Mi plan con la bajada programada: "Cambia a Masajes Básico el …  Cancelar" y el botón "Cambiar de plan".
        val plan = Entitlements("masajes-pro", "Masajes Pro", "ACTIVE", until, listOf("ventas", "spa", "reservas", "facturacion"), 99, 0, 0,
            scheduledPlan = "masajes-basico", scheduledPlanName = "Masajes Básico", scheduledFrom = until)
        val billing = BillingView("masajes-pro", "Masajes Pro", "ACTIVE", until, 290_000, 290_000, methods = listOf("tarjeta"))
        val miPlan = frame("Mi plan") { com.vitrinapos.ui.screens.MyPlanBody(plan, billing, 3, 2, 1, "https://api.ejemplo.com", "dueno@correo.com") }
        shot(dir, "miplan-cambio-programado-cel", 412, 1300, miPlan)
        shot(dir, "miplan-cambio-programado-pc", 1280, 1200, miPlan)
        g.repo.close()
    }
}
