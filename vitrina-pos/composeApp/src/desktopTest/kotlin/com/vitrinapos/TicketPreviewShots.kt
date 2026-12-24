package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Time
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.print.LogoRaster
import com.vitrinapos.print.MonoBitmap
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.screens.TicketPreviewCard
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Capturas de la vista previa del ticket (solo con -Dscreenshots=/carpeta): el comprobante del taller de la captura del
 * dueño en un celular de 360 dp (antes, cortado; después, completo), con la letra del teléfono en grande, en 58 mm y en
 * la computadora.
 */
class TicketPreviewShots {
    private val s = AppSettings().copy(
        businessName = "Bladi Tech Celular", businessTagline = "Tu solución Tecnológica en un solo Lugar", phone = "8494098756",
        currencySymbol = "RD$", paperWidthMm = 80, logoPath = "logo.png", ticketLogo = true, ticketFooter = "",
    )
    private val now = Time.now()
    private val r = RepairOrder(
        1, 3, null, "Andrés Nuñez", "", "", "TELEFONO", "Apple", "XS Max", "", "Dorado", "NONE", "", "Batería mala (realizar cambio)",
        "Pantalla=mal;Enciende=ok;Sin humedad=ok;Táctil=ok;Carga=ok;Cámara=ok;Audio=ok;Botones=ok;Señal / Wi-Fi=ok", "SIM", "",
        120_000, 0, 15_000, now + 6 * 86_400_000L, "Bladimir Rodriguez", "RECIBIDO", "", "Bladimir Rodriguez", 0, 30, null, null, now - 86_400_000L, now, 1L, null, null, "", "", null, "",
    )

    private fun logo(paper: Int): MonoBitmap {
        val img = java.awt.image.BufferedImage(300, 200, java.awt.image.BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply {
                color = java.awt.Color(0x0E7C66); fillRoundRect(0, 20, 300, 160, 60, 60)
                color = java.awt.Color.WHITE; font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.BOLD, 54); drawString("BladiTech", 22, 118)
                dispose()
            }
        }
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        return LogoRaster.fromArgb(px, img.width, img.height, LogoRaster.logoDots(paper), LogoRaster.logoDots(paper) * 2 / 3)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, wDp: Int, hDp: Int, density: Density, content: @Composable () -> Unit) {
        ImageComposeScene((wDp * density.density).toInt(), (hDp * density.density).toInt(), density) {
            VitrinaTheme(dark = true) { Surface(Modifier.fillMaxSize(), color = Color(0xFF141716)) { content() } }
        }.use { sc -> File(dir, "$name.png").writeBytes(sc.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    @Composable
    private fun buttons() = TextButton(onClick = {}) { Text("Imprimir") }

    /** Como se veía antes: ventana estándar (unos 300 dp en el celular) y el papel con la letra fija, cortado a la derecha. */
    @Composable
    private fun Before(t: Ticket, logo: MonoBitmap) {
        Box(Modifier.fillMaxSize().padding(vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
            Surface(Modifier.width(300.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(24.dp)) {
                    Text("Comprobante REP-0003", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth().height(560.dp).clip(RoundedCornerShape(6.dp)).background(Color.White).horizontalScroll(rememberScrollState())) {
                        OldTicketPreview(t, Modifier.padding(12.dp), logo)
                    }
                }
            }
        }
    }

    /** Copia de la vista previa de antes (letra fija de 10/12 sp), solo para la captura de "antes". */
    @Composable
    private fun OldTicketPreview(ticket: Ticket, modifier: Modifier, logo: MonoBitmap) {
        val base = if (ticket.width > 32) 10f else 12f
        val ink = Color(0xFF1B1B1B)
        val img = com.vitrinapos.ui.components.monoImage(logo.width, logo.height) { x, y -> logo[x, y] }
        Column(modifier.width((base * 0.6f * ticket.width).dp)) {
            ticket.lines.forEach { line ->
                when {
                    line.logo -> Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Image(img, null, Modifier.width((base * 0.6f / 12 * logo.width).dp).height((base * 0.6f / 12 * logo.height).dp))
                    }
                    line.qr != null -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        com.vitrinapos.ui.components.QrCodeImage(line.qr, Modifier.width(110.dp).height(110.dp))
                    }
                    else -> Text(
                        ticket.aligned(line), fontFamily = FontFamily.Monospace, fontSize = (if (line.style == Ticket.Style.Big) base * 2 else base).sp,
                        fontWeight = if (line.style == Ticket.Style.Normal) FontWeight.Normal else FontWeight.Bold, letterSpacing = 0.sp,
                        color = if (line.inverse) Color.White else ink, softWrap = false, maxLines = 1,
                    )
                }
            }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let { File(it) }?.also { it.mkdirs() } ?: return
        val phone = Density(3f)
        val t80 = Ticket.forRepair(s, r, statusLink = "https://vitrinapos.app/t/bladitech/REP-0003")
        val t58 = Ticket.forRepair(s.copy(paperWidthMm = 58), r, statusLink = "https://vitrinapos.app/t/bladitech/REP-0003")
        shot(dir, "antes-celular-360", 360, 720, phone) { Before(t80, logo(80)) }
        shot(dir, "despues-celular-360", 360, 720, phone) { TicketPreviewCard("Comprobante REP-0003", t80, logo(80), { buttons() }, { TextButton(onClick = {}) { Text("Cerrar") } }) }
        shot(dir, "despues-celular-360-letra-grande", 360, 720, Density(3f, fontScale = 1.3f)) {
            TicketPreviewCard("Comprobante REP-0003", t80, logo(80), { buttons() }, { TextButton(onClick = {}) { Text("Cerrar") } })
        }
        shot(dir, "despues-celular-360-58mm", 360, 720, phone) { TicketPreviewCard("Comprobante REP-0003", t58, logo(58), { buttons() }) }
        shot(dir, "despues-escritorio", 1100, 760, Density(1.25f)) {
            TicketPreviewCard("Comprobante REP-0003", t80, logo(80), { buttons() }, { TextButton(onClick = {}) { Text("Cerrar") } })
        }
    }
}
