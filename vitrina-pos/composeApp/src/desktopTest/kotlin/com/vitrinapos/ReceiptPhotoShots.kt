package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.DesktopPlatform
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

/** Captura: la foto del comprobante elegida, antes de enviarla (Pagar tu plan → Transferencia). */
class ReceiptPhotoShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        // La foto de prueba se pone en la carpeta de las capturas (comprobante.jpg).
        val photo = File(dir, "comprobante.jpg").takeIf { it.exists() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("recibo").toString())
        val g = AppGraph(DesktopPlatform())
        for ((name, w) in listOf("comprobante-cel" to 412, "comprobante-pc" to 640)) {
            ImageComposeScene(w * 2, 470 * 2, Density(2f)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAppState provides AppState(g, kotlinx.coroutines.MainScope())) {
                    com.vitrinapos.ui.theme.VitrinaTheme(dark = true) {
                        androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
                                com.vitrinapos.ui.screens.ReceiptPhotoBox(photo, true, {}, {}, {})
                            }
                        }
                    }
                }
            }.use { sc ->
                var t = 0L
                repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
