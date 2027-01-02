package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.net.PublicPlan
import com.vitrinapos.net.PublicPlans
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.CloudAccountScreen
import com.vitrinapos.ui.screens.CloudMode
import com.vitrinapos.ui.screens.recommendedPlan
import com.vitrinapos.ui.screens.plansFor
import com.vitrinapos.ui.screens.PlanPicker
import com.vitrinapos.ui.screens.ComparePlansDialog
import com.vitrinapos.ui.screens.planFreeMonths
import com.vitrinapos.ui.screens.planList
import com.vitrinapos.ui.screens.planPerMonth
import com.vitrinapos.ui.screens.planShortName
import com.vitrinapos.ui.screens.planYearLine
import com.vitrinapos.ui.screens.plansByPrice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.ui.theme.VitrinaTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Crear la cuenta eligiendo el plan (diseño de página de precios): el plan sugerido, el orden por precio, el nombre corto,
 * lo que trae cada tarjeta, elegir un plan y las pantallas de celular y computadora (con -Dscreenshots=DIR).
 */
class PlanesShots {
    private val pro = PublicPlan("pro", "Pro", "Todo, para crecer con taller, nómina y sucursales.", 349_000, 3_490_000, 10, 0, 0,
        listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear", "variantes", "facturacion", "bancos", "areas", "cobrarcaja", "bascula",
            "multiequipo", "actividad", "ponchador", "taller", "imei", "fiados", "rrhh"))
    private val esencial = PublicPlan("esencial", "Esencial", "Para empezar a vender con orden, en un solo equipo.", 99_000, 990_000, 1, 2, 1,
        listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear"))
    private val negocio = PublicPlan("negocio", "Negocio", "Para la tienda que factura con e-CF y tiene varios equipos.", 189_000, 1_890_000, 3, 6, 2,
        listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear", "variantes", "facturacion", "bancos", "areas", "cobrarcaja", "bascula",
            "multiequipo", "actividad", "ponchador"))
    private val offer = PublicPlans(14, listOf(
        esencial, negocio, pro,
        PublicPlan("farmacia-basica", "Farmacia Esencial", "Para empezar en un solo equipo: lotes, vencimientos y libro de controlados.", 120_000, 1_200_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "farmacia"), "PHARMACY"),
        PublicPlan("farmacia", "Farmacia Negocio", "Con seguros (ARS) y pedido sugerido.", 190_000, 1_900_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "farmacia", "seguros", "pedido"), "PHARMACY", recommended = true),
        PublicPlan("farmacia-pro", "Farmacia Pro", "Sucursales y facturación electrónica, sin límite de equipos.", 320_000, 3_200_000, 99, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "farmacia", "seguros", "pedido", "facturacion", "actividad"), "PHARMACY"),
        PublicPlan("masajes-basico", "Masajes Esencial", "Agenda, paquetes de sesiones y terapeutas en un equipo.", 100_000, 1_000_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "spa"), "SPA"),
        PublicPlan("spa", "Masajes Negocio", "Paquetes de sesiones, agenda, terapeutas, cabinas y comisiones.", 170_000, 1_700_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "spa", "reservas", "membresias", "comisiones"), "SPA", recommended = true),
        PublicPlan("masajes-pro", "Masajes Pro", "Sucursales y facturación electrónica, sin límite de equipos.", 290_000, 2_900_000, 99, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "spa", "reservas", "membresias", "comisiones", "facturacion", "actividad"), "SPA"),
        PublicPlan("lavadero-basico", "Lavadero Esencial", "Turnos con ticket, lavadores y caja en un equipo.", 100_000, 1_000_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "carwash"), "CARWASH"),
        PublicPlan("lavadero", "Lavadero Negocio", "Reservas en línea y membresías.", 170_000, 1_700_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "carwash", "reservas", "membresias", "pantalla"), "CARWASH", recommended = true),
        PublicPlan("lavadero-pro", "Lavadero Pro", "Sucursales y facturación electrónica, sin límite de equipos.", 290_000, 2_900_000, 99, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "carwash", "reservas", "membresias", "pantalla", "facturacion", "actividad"), "CARWASH"),
    ))

    @Test
    fun planSugeridoSegunElNegocio() {
        fun rec(t: BusinessType) = recommendedPlan(t, plansFor(t, offer.plans))?.id
        assertEquals("spa", rec(BusinessType.SPA))
        assertEquals("pro", rec(BusinessType.PHONES))
        assertEquals("negocio", rec(BusinessType.CLOTHES))
        assertEquals("esencial", rec(BusinessType.COLMADO))
        assertEquals("lavadero", rec(BusinessType.CARWASH))
        assertEquals("farmacia", rec(BusinessType.PHARMACY))
        // Cada tipo ve solo sus planes, del más barato al más caro (no el recomendado primero).
        assertEquals(listOf("farmacia-basica", "farmacia", "farmacia-pro"), plansByPrice(plansFor(BusinessType.PHARMACY, offer.plans)).map { it.id })
        assertEquals(listOf("esencial", "negocio", "pro"), plansByPrice(plansFor(BusinessType.CLOTHES, offer.plans)).map { it.id })
        assertEquals(listOf("esencial", "negocio", "pro"), plansByPrice(listOf(pro, negocio, esencial)).map { it.id })
    }

    @Test
    fun nombreCortoEnLaTarjeta() {
        assertEquals("Esencial", planShortName("Farmacia Esencial"))
        assertEquals("Negocio", planShortName("Masajes Negocio"))
        assertEquals("Pro", planShortName("Lavadero Pro"))
        assertEquals("pro", planShortName("farmacia pro"))
        // Si el nombre es solo la palabra del tipo, o es un plan general, queda tal cual.
        assertEquals("Farmacia", planShortName("Farmacia"))
        assertEquals("Lavadero", planShortName("Lavadero "))
        assertEquals("Negocio", planShortName("Negocio"))
        assertEquals("Farmacéutico Plus", planShortName("Farmacéutico Plus"))
    }

    @Test
    fun precioMesAnoYLoQueTrae() {
        val generales = plansByPrice(plansFor(BusinessType.CLOTHES, offer.plans))
        // 12 − 9,900/990 = 2 meses gratis (el menor de los tres); sin precio anual no hay selector.
        assertEquals(2, planFreeMonths(generales))
        assertEquals(0, planFreeMonths(generales.map { it.copy(yearly = 0) }))
        assertEquals(189_000, planPerMonth(negocio, annual = false))
        assertEquals(157_500, planPerMonth(negocio, annual = true)) // 18,900 / 12 = 1,575 en pesos redondos
        assertEquals("o RD$18,900 al año" to null, planYearLine(negocio, annual = false))
        assertEquals("RD$18,900 al año" to "ahorras RD$3,780", planYearLine(negocio, annual = true))
        assertEquals(null, planYearLine(negocio.copy(yearly = 0), annual = true))

        // Tienda de ropa: Esencial dice lo que trae y 3 cosas que no; Negocio y Pro, "Todo lo de …, más:".
        val e = planList(esencial, generales, BusinessType.CLOTHES)
        assertEquals(null, e.base)
        assertEquals(listOf("Ventas, caja y reportes", "Inventario", "Cotizaciones", "Etiquetas con código de barras", "Escanear y crear productos"), e.adds)
        assertEquals(listOf("Variantes (talla, color)", "Facturación electrónica (e-CF)", "Caja y bancos"), e.missing)
        val n = planList(negocio, generales, BusinessType.CLOTHES)
        assertEquals("esencial", n.base?.id)
        assertEquals("Variantes (talla, color)", n.adds.first())
        assertEquals(listOf("Recursos Humanos y nómina"), n.missing)
        val p = planList(pro, generales, BusinessType.CLOTHES)
        assertEquals("negocio", p.base?.id)
        assertEquals(listOf("Recursos Humanos y nómina"), p.adds) // la ropa no ve el taller, el IMEI ni los fiados
        assertEquals(emptyList(), p.missing)
        // Celulares sí ven el taller, el IMEI y los fiados en Pro.
        assertEquals(listOf("Taller de reparación", "IMEI y número de serie", "Fiados de equipos", "Recursos Humanos y nómina"),
            planList(pro, generales, BusinessType.PHONES).adds)
        // Farmacia: "Todo lo de Esencial" con el nombre corto.
        val farmacias = plansByPrice(plansFor(BusinessType.PHARMACY, offer.plans))
        assertEquals("Esencial", planShortName(planList(farmacias[1], farmacias, BusinessType.PHARMACY).base!!.name))
    }

    /** Tocar "Elegir Pro" lo marca: su botón pasa a "Elegido" y solo uno queda elegido. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun elegirUnPlan() = runDesktopComposeUiTest(1280, 1400) {
        var selected by mutableStateOf("negocio")
        val generales = plansFor(BusinessType.CLOTHES, offer.plans)
        setContent {
            VitrinaTheme(dark = false) {
                PlanPicker(generales, BusinessType.CLOTHES, negocio, selected, annual = false, trialDays = 14, wide = true) { selected = it }
            }
        }
        onNodeWithText("El más elegido").assertExists()
        onNodeWithText("ESENCIAL").assertExists()
        onAllNodesWithText("Elegido").assertCountEquals(1)
        onNodeWithText("Elegir Esencial").assertExists()
        onNodeWithText("Elegir Pro").performClick()
        waitForIdle()
        assertEquals("pro", selected)
        onAllNodesWithText("Elegido").assertCountEquals(1)
        onNodeWithText("Elegir Negocio").assertExists()
        onAllNodesWithText("Elegir Pro").assertCountEquals(0)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun crearCuentaConPlan() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val body = Json.encodeToString(PublicPlans.serializer(), offer).toByteArray()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/planes") { ex -> ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
            start()
        }
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-planes").toString())
        val graph = AppGraph(DesktopPlatform())
        fun shot(name: String, w: Int, h: Int, type: BusinessType?, step: Int, business: String = "") {
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(graph, scope) }
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides app) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                            CloudAccountScreen(CloudMode.SIGNUP, initialType = type, initialBusiness = business, initialStep = step) {}
                        }
                    }
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        shot("2f-celular-plan-farmacia", 412, 1100, BusinessType.PHARMACY, 1, "Farmacia Los Ángeles")
        shot("5f-pc-plan-farmacia", 1280, 900, BusinessType.PHARMACY, 1, "Farmacia Los Ángeles")
        shot("1-celular-negocio", 412, 900, BusinessType.SPA, 0, "Spa Armonía")
        shot("2-celular-plan", 412, 1000, BusinessType.SPA, 1, "Spa Armonía")
        shot("3-celular-cuenta", 412, 900, BusinessType.SPA, 2, "Spa Armonía")
        shot("2b-celular-plan-lavadero", 412, 880, BusinessType.CARWASH, 1, "Lavadero Bladi")
        shot("2c-celular-plan-tienda", 412, 880, BusinessType.CLOTHES, 1, "Boutique Ana")
        shot("5b-pc-plan-lavadero", 1280, 860, BusinessType.CARWASH, 1, "Lavadero Bladi")
        shot("4-pc-negocio", 1280, 800, BusinessType.PHONES, 0, "Cell Center RD")
        shot("5-pc-plan", 1280, 820, BusinessType.PHONES, 1, "Cell Center RD")
        shot("6-pc-cuenta", 1280, 800, BusinessType.PHONES, 2, "Cell Center RD")
        // Completas (todo lo que se desliza), para revisarlas contra la maqueta.
        shot("5t-pc-plan-completa", 1280, 1500, BusinessType.PHONES, 1, "Cell Center RD")
        shot("2t-celular-plan-tienda-completa", 412, 2900, BusinessType.CLOTHES, 1, "Boutique Ana")
        shot("2u-celular-plan-farmacia-completa", 412, 2700, BusinessType.PHARMACY, 1, "Farmacia Los Ángeles")
        // "Compara los planes".
        fun compare(name: String, w: Int, h: Int, t: BusinessType) = ImageComposeScene(w * 2, h * 2, Density(2f)) {
            VitrinaTheme(dark = false) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    val mine = plansFor(t, offer.plans)
                    ComparePlansDialog(mine, t, recommendedPlan(t, mine)?.id) {}
                }
            }
        }.use { sc ->
            var tt = 0L
            repeat(20) { sc.render(tt).close(); tt += 50_000_000L; Thread.sleep(20) }
            File(dir, "$name.png").writeBytes(sc.render(tt).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        compare("7-pc-comparar", 1280, 900, BusinessType.PHONES)
        compare("7b-celular-comparar-farmacia", 412, 900, BusinessType.PHARMACY)
        http.stop(0); graph.repo.close()
    }
}
