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
        PublicPlan("spa", "Centro de masajes", "Paquetes de sesiones, agenda, terapeutas, cabinas y comisiones.", 189_000, 1_890_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "actividad", "multiequipo", "spa")),
        PublicPlan("lavadero", "Lavadero", "Turnos, bahías, lavadores, reservas en línea, membresías y pantalla de turnos.", 189_000, 1_890_000, 3, 6, 1,
            listOf("ventas", "etiquetas", "inventario", "cotizaciones", "actividad", "multiequipo", "carwash")),
    ))

    @Test
    fun planSugeridoSegunElNegocio() {
        assertEquals("spa", recommendedPlan(BusinessType.SPA, offer.plans)?.id)
        assertEquals("pro", recommendedPlan(BusinessType.PHONES, offer.plans)?.id)
        assertEquals("negocio", recommendedPlan(BusinessType.CLOTHES, offer.plans)?.id)
        assertEquals("esencial", recommendedPlan(BusinessType.COLMADO, offer.plans)?.id)
        assertEquals("lavadero", recommendedPlan(BusinessType.CARWASH, offer.plans)?.id)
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
                repeat(40) { sc.render(t); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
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
