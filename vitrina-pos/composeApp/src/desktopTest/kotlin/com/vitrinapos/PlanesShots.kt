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
import com.vitrinapos.ui.theme.VitrinaTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Crear la cuenta eligiendo el plan: pantallas de celular y computadora (con -Dscreenshots=DIR) y el plan sugerido. */
class PlanesShots {
    private val offer = PublicPlans(14, listOf(
        PublicPlan("esencial", "Esencial", "Para empezar: vender, cobrar e imprimir etiquetas en un equipo.", 99_000, 990_000, 1, 2, 1, listOf("ventas", "etiquetas")),
        PublicPlan("negocio", "Negocio", "Tienda con inventario, cotizaciones y variantes, en varios equipos.", 169_000, 1_690_000, 3, 6, 2,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo")),
        PublicPlan("pro", "Pro", "Todo: taller, IMEI, facturación electrónica y sucursales sin límite.", 299_000, 2_990_000, 10, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "variantes", "actividad", "multiequipo", "imei", "taller", "facturacion")),
        PublicPlan("farmacia-basica", "Farmacia Básica", "Para empezar en un solo equipo: lotes, vencimientos y libro de controlados.", 120_000, 1_200_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "farmacia"), "PHARMACY"),
        PublicPlan("farmacia", "Farmacia", "Con seguros (ARS) y pedido sugerido.", 190_000, 1_900_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "farmacia", "seguros", "pedido"), "PHARMACY", recommended = true),
        PublicPlan("farmacia-pro", "Farmacia Pro", "Sucursales y facturación electrónica, sin límite de equipos.", 320_000, 3_200_000, 99, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "farmacia", "seguros", "pedido", "facturacion", "actividad"), "PHARMACY"),
        PublicPlan("masajes-basico", "Masajes Básico", "Agenda, paquetes de sesiones y terapeutas en un equipo.", 100_000, 1_000_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "spa"), "SPA"),
        PublicPlan("spa", "Masajes", "Paquetes de sesiones, agenda, terapeutas, cabinas y comisiones.", 170_000, 1_700_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "spa", "reservas", "membresias", "comisiones"), "SPA", recommended = true),
        PublicPlan("masajes-pro", "Masajes Pro", "Sucursales y facturación electrónica, sin límite de equipos.", 290_000, 2_900_000, 99, 0, 0,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "multiequipo", "spa", "reservas", "membresias", "comisiones", "facturacion", "actividad"), "SPA"),
        PublicPlan("lavadero-basico", "Lavadero Básico", "Turnos con ticket, lavadores y caja en un equipo.", 100_000, 1_000_000, 1, 2, 1,
            listOf("ventas", "etiquetas", "inventario", "carwash"), "CARWASH"),
        PublicPlan("lavadero", "Lavadero", "Reservas en línea y membresías.", 170_000, 1_700_000, 3, 6, 1,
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
        // Cada tipo ve solo sus planes: una farmacia, los 3 de farmacia; una tienda, los generales.
        assertEquals(listOf("farmacia-basica", "farmacia", "farmacia-pro"), plansFor(BusinessType.PHARMACY, offer.plans).map { it.id })
        assertEquals(listOf("esencial", "negocio", "pro"), plansFor(BusinessType.CLOTHES, offer.plans).map { it.id })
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
        http.stop(0); graph.repo.close()
    }
}
