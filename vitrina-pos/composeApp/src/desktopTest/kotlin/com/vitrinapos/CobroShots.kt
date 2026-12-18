package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.NetRole
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PayPlanScreen
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test

/** 2.8: «Pagar tu plan» contra una nube de prueba (con -Dscreenshots=DIR). */
class CobroShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun pagarElPlan() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val now = System.currentTimeMillis(); val day = 86_400_000L
        val json = Json { encodeDefaults = true }
        val ent = Entitlements("negocio", "Negocio", "TRIAL", now + 3 * day, listOf("ventas", "inventario"), 3, 6, 2)
        val view = BillingView("negocio", "Negocio", "TRIAL", now + 3 * day, 239000, 189000, listOf("Centro de masajes" to 50000),
            listOf(PayOption(1, 239000, now + 33 * day, usd = 4027), PayOption(3, 717000, now + 94 * day, usd = 12081), PayOption(12, 2390000, now + 368 * day, saving = 478000, usd = 40270)),
            listOf("tarjeta", "paypal", "transferencia"), "Banco Popular · Ahorros · 812-345678-9 · Bladimir Reparaciones\nBanreservas · Corriente · 960-112233-4 · Bladimir Reparaciones", 5,
            listOf(PaymentInfo(2, 1, "Boutique Ana", "negocio", 1, 239000, "transferencia", "458812", "pendiente", true, "", null, now - 2 * 3_600_000L, null),
                PaymentInfo(1, 1, "Boutique Ana", "negocio", 1, 189000, "tarjeta-azul", "", "aprobado", false, "", now - 2 * day, now - 32 * day, now - 31 * day, card = "Visa ••4021")),
            rate = 5935, cardBy = "Azul")
        var paypalFirst = false
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun reply(path: String, body: () -> String) = createContext(path) { ex ->
                val b = body().toByteArray(); ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
            }
            reply("/v1/sesion/ficha") { json.encodeToString(TokenResponse.serializer(), TokenResponse("t", now + day, "e1", ent, "PC")) }
            reply("/v1/cambios") { Thread.sleep(800); json.encodeToString(ApiResponse.serializer(), ApiResponse(epoch = "e1")) }
            reply("/v1/cobro") { json.encodeToString(BillingView.serializer(), if (paypalFirst) view.copy(methods = listOf("paypal", "tarjeta", "transferencia")) else view) }
            start()
        }
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-cobro").toString())
        val platform = DesktopPlatform()
        // Equipo ya conectado a la nube de prueba.
        com.vitrinapos.data.Repository(platform).apply {
            metaPut("role", NetRole.CLOUD); metaPut("cloud.url", "http://127.0.0.1:${http.address.port}"); metaPut("cloud.device", "eq_1")
            metaPut("cloud.secret", Crypto.hex(platform.protect("s".toByteArray()))); metaPut("epoch", "e1"); close()
        }
        val g = AppGraph(platform)
        fun shot(name: String, w: Int, h: Int, transfer: Boolean) {
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                val scope = rememberCoroutineScope()
                val app = remember { AppState(g, scope) }
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalAppState provides app) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { PayPlanScreen(startTransfer = transfer) }
                    }
                }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        shot("pagar-celular", 412, 1150, false)
        shot("pagar-transferencia-celular", 412, 980, true)
        paypalFirst = true
        shot("pagar-paypal-celular", 412, 1150, false)
        paypalFirst = false
        shot("pagar-pc", 1280, 1000, false)
        g.cloud?.stop(); g.repo.close(); http.stop(0)
    }
}
