package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.SalesHistoryScreen
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** 2.7f: en un equipo conectado, "Ventas → Todo" dice que guarda 90 días y trae las anteriores de la nube (con -Dscreenshots=DIR). */
class HistorialShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun ventasAnteriores(): Unit = runBlocking {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return@runBlocking
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-historial").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        repo.openCashSession(0)
        val pid = repo.saveProduct(ProductDraft(null, "Cargador 20W", "CRG-20", null, null, 40_000, 95_000, 50.0, 1.0, "und", true, true, null, ""))
        repeat(4) { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!)), null, 0, PaymentMethods.CASH, 100_000, null) }
        // Equipo conectado a la nube (para la pantalla basta con que tenga a quién pedir).
        repo.metaPut("role", NetRole.CLOUD)
        repo.remote = object : RemoteGateway {
            override suspend fun execute(op: Op, opId: String): JsonElement = error("sin red")
            override suspend fun uploadImage(name: String, file: File) {}
        }
        ImageComposeScene(412 * 2, 760 * 2, Density(2f)) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope) }
            VitrinaTheme(dark = false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { SalesHistoryScreen(initialRange = 3) }
                }
            }
        }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "historial-celular.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        repo.remote = null
        repo.close()
    }
}
