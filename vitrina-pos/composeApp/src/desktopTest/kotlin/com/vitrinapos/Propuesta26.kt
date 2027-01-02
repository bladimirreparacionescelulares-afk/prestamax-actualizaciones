package com.vitrinapos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.automirrored.rounded.AssignmentReturn
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.print.LogoRaster
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.IconTile
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maquetas (solo imágenes) de la propuesta 2.6: logo en tickets y PDF, factura A4, cambiar de negocio,
 * entrar con la cuenta, pantalla completa y Vender en lista.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta26 -Dscreenshots=/carpeta -Dlogo=/ruta/logo.png
 */
class Propuesta26 {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int = 412, h: Int = 900, dark: Boolean = false, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            VitrinaTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } }
        }.use { sc ->
            var t = 0L
            repeat(10) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun maquetas() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        val logoFile = System.getProperty("logo")?.let(::File) ?: return
        dir.mkdirs()
        val img = javax.imageio.ImageIO.read(logoFile)
        val color = img.toComposeImageBitmap()
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        fun mono(paper: Int): ImageBitmap {
            val m = LogoRaster.fromArgb(px, img.width, img.height, LogoRaster.logoDots(paper), LogoRaster.logoDots(paper) / 2 + 40)
            val out = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until m.height) for (x in 0 until m.width) out.setRGB(x, y, if (m[x, y]) 0x111111 else 0xFFFFFF)
            return out.toComposeImageBitmap()
        }
        val l = Logos(color, mono(80), mono(58))
        shot(dir, "s-01-logo") { LogoSettings(l) }
        shot(dir, "s-02-ticket", h = 1000) { TicketsMock(l) }
        shot(dir, "s-03-compartir") { Dimmed({ SaleButtonsMock() }) { ShareSheet() } }
        shot(dir, "s-04-factura-a4", h = 1000) { A4Phone(l) }
        shot(dir, "s-05-cambiar-negocio") { Dimmed({ MoreHeader() }) { ChooseBusiness() } }
        shot(dir, "s-06-pin-entrar") { PinWithAccount() }
        shot(dir, "s-07-vender-lista", h = 1000) { SellList() }
        shot(dir, "s-08-botones-venta") { SaleButtonsMock() }
        shot(dir, "pc-s-01-vender-lista", 1280, 760) { Desk("Vender") { Row { Box(Modifier.weight(1.6f)) { SellList(pc = true) }; Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) { CartMock() } } } }
        shot(dir, "pc-s-02-factura-a4", 1280, 860) { Desk("Ventas") { A4Dialog(l) } }
        shot(dir, "pc-s-03-pantalla-completa", 1280, 760) { FullScreenMock() }
    }
}

private class Logos(val color: ImageBitmap, val mono80: ImageBitmap, val mono58: ImageBitmap)

@Composable
private fun Screen26(title: String, sub: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    ScreenHeader(title, subtitle = sub, onBack = {})
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

// ---------- Logo en Configuración ----------

@Composable
private fun LogoSettings(l: Logos) = Screen26("Datos del negocio", "Aparecen en tickets, facturas y cotizaciones") {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(l.color, null, Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Logo del negocio", fontWeight = FontWeight.Bold)
                Muted("Súbelo a color: la app lo prepara para cada lugar.", 12)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {}) { Text("Cambiar") }
                    TextButton(onClick = {}) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    SectionTitle("Así sale")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppCard(Modifier.weight(1f)) {
            Muted("Ticket térmico (blanco y negro)", 12)
            Box(Modifier.fillMaxWidth().height(120.dp).background(Color.White), contentAlignment = Alignment.Center) {
                Image(l.mono80, null, Modifier.height(104.dp), filterQuality = FilterQuality.None)
            }
        }
        AppCard(Modifier.weight(1f)) {
            Muted("Factura PDF y cotización (a color)", 12)
            Box(Modifier.fillMaxWidth().height(120.dp).background(Color.White), contentAlignment = Alignment.Center) {
                Image(l.color, null, Modifier.size(96.dp))
            }
        }
    }
    Muted("En el ticket se pasa a puntos negros con sombreado, para que la impresora de 58 u 80 mm lo imprima nítido.", 12)
    OutlinedTextField("Repuestos Sánchez", {}, label = { Text("Nombre del negocio") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
}

// ---------- Tickets con logo ----------

@Composable
private fun MonoLine(t: String, b: Boolean, center: Boolean = true) = Text(t, fontFamily = FontFamily.Monospace, fontSize = 8.sp, color = Color.Black,
    fontWeight = if (b) FontWeight.Bold else FontWeight.Normal, textAlign = if (center) TextAlign.Center else TextAlign.Start, softWrap = false, maxLines = 1,
    modifier = Modifier.fillMaxWidth())

@Composable
private fun TicketPaper(logo: ImageBitmap, width: Int, cols: Int) {
    val line = "-".repeat(cols)
    Column(Modifier.width(width.dp).background(Color.White).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(logo, null, Modifier.width((width * 0.55f).dp), contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None)
        Spacer(Modifier.height(4.dp))
        MonoLine("Repuestos Sánchez", true); MonoLine("809-555-0100", false); MonoLine(line, false)
        MonoLine("Venta #0123".padEnd(cols - 10) + "29/11/2026", false, false)
        MonoLine("Cargador USB-C 20 W", false, false); MonoLine("  1 x 850.00".padEnd(cols - 8) + "  850.00", false, false)
        MonoLine("Cable USB-C 1 m", false, false); MonoLine("  2 x 300.00".padEnd(cols - 8) + "  600.00", false, false)
        MonoLine(line, false); MonoLine("TOTAL".padEnd(cols - 12) + "RD$ 1,450.00", true, false); MonoLine("¡Gracias por su compra!", false)
    }
}

@Composable
private fun TicketsMock(l: Logos) = Screen26("Venta #0123", "Ticket con el logo") {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Muted("80 mm", 12); TicketPaper(l.mono80, 200, 34) }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Muted("58 mm", 12); TicketPaper(l.mono58, 150, 25) }
    }
    Muted("La impresora imprime el logo en puntos negros: los degradados salen como sombras, sin manchas.", 12)
}

// ---------- Compartir ----------

@Composable
private fun ShareSheet() {
    Text("Compartir la venta #0123", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    listOf(
        Triple(Icons.Rounded.PictureAsPdf, "Factura en PDF (A4)", "Formal, con tu logo a color. Ideal por WhatsApp o correo."),
        Triple(Icons.Rounded.Receipt, "Ticket (80 mm) como imagen", "Igual al que sale de la impresora."),
        Triple(Icons.Rounded.Sms, "Texto por WhatsApp", "Como hoy: un mensaje con el detalle."),
    ).forEachIndexed { i, (icon, t, s) ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (i == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (i == 0) Color(0xFFDC2626) else MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text(t, fontWeight = FontWeight.Bold); Muted(s, 12) }
        }
    }
}

// ---------- Factura A4 ----------

@Composable
private fun A4Page(l: Logos, scale: Float) {
    val s = { v: Int -> (v * scale).sp }
    val d = { v: Int -> (v * scale).dp }
    Column(Modifier.width(d(595)).height(d(842)).background(Color.White).padding(d(36))) {
        Row(verticalAlignment = Alignment.Top) {
            Image(l.color, null, Modifier.size(d(64)))
            Spacer(Modifier.width(d(12)))
            Column(Modifier.weight(1f)) {
                Text("REPUESTOS SÁNCHEZ SRL", fontSize = s(15), fontWeight = FontWeight.Bold, color = Color(0xFF13201C))
                Text("RNC 1-01-01063-2 · Av. Duarte #45, Santo Domingo · 809-555-0100", fontSize = s(8), color = Color(0xFF555555))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("Factura de Crédito Fiscal Electrónica", fontSize = s(9), fontWeight = FontWeight.Bold, color = Color(0xFF0E7C66))
                Text("e-NCF E310000000045", fontSize = s(10), fontWeight = FontWeight.Bold, color = Color.Black)
                Text("Fecha 29/11/2026 · Vence 31/12/2027", fontSize = s(8), color = Color(0xFF555555))
            }
        }
        Spacer(Modifier.height(d(14)))
        Column(Modifier.fillMaxWidth().background(Color(0xFFF2F5F4)).padding(d(8))) {
            Text("Cliente", fontSize = s(7), color = Color(0xFF777777))
            Text("FERRETERÍA LA ESQUINA SRL · RNC 1-31-00000-0", fontSize = s(9), fontWeight = FontWeight.Bold, color = Color.Black)
        }
        Spacer(Modifier.height(d(10)))
        Row(Modifier.fillMaxWidth().background(Color(0xFF0E7C66)).padding(d(6))) {
            listOf("Descripción" to 3f, "Cant." to 1f, "Precio" to 1.2f, "ITBIS" to 1.2f, "Importe" to 1.3f).forEach { (t, w) ->
                Text(t, Modifier.weight(w), fontSize = s(8), fontWeight = FontWeight.Bold, color = Color.White, textAlign = if (t == "Descripción") TextAlign.Start else TextAlign.End)
            }
        }
        listOf(
            listOf("Cargador USB-C 20 W", "10", "720.34", "1,296.61", "8,500.00"), listOf("Cable USB-C 1 m", "10", "254.24", "457.63", "3,000.00"),
            listOf("Mica cristal A54", "6", "211.86", "228.81", "1,500.00"),
        ).forEachIndexed { i, r ->
            Row(Modifier.fillMaxWidth().background(if (i % 2 == 1) Color(0xFFF7F9F8) else Color.White).padding(d(6))) {
                listOf(3f, 1f, 1.2f, 1.2f, 1.3f).forEachIndexed { j, w ->
                    Text(r[j], Modifier.weight(w), fontSize = s(8), color = Color.Black, textAlign = if (j == 0) TextAlign.Start else TextAlign.End)
                }
            }
        }
        Spacer(Modifier.height(d(10)))
        Row {
            Spacer(Modifier.weight(1f))
            Column(Modifier.width(d(200))) {
                listOf("Subtotal" to "11,000.00", "ITBIS 18 %" to "1,980.00").forEach { (a, b) ->
                    Row { Text(a, Modifier.weight(1f), fontSize = s(8), color = Color(0xFF555555)); Text(b, fontSize = s(8), color = Color.Black) }
                }
                Row(Modifier.padding(top = d(4))) { Text("TOTAL RD$", Modifier.weight(1f), fontSize = s(11), fontWeight = FontWeight.Bold, color = Color.Black); Text("12,980.00", fontSize = s(11), fontWeight = FontWeight.Bold, color = Color.Black) }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(d(70)).border(BorderStroke(d(1), Color.Black)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.QrCode2, null, tint = Color.Black, modifier = Modifier.size(d(62))) }
            Spacer(Modifier.width(d(10)))
            Column {
                Text("Código de seguridad: Ab3xY9", fontSize = s(8), color = Color.Black)
                Text("Fecha de firma: 29-11-2026 15:10:44", fontSize = s(8), color = Color.Black)
                Text("Consulta este comprobante en la DGII con el código QR.", fontSize = s(7), color = Color(0xFF777777))
            }
        }
    }
}

@Composable
private fun A4Phone(l: Logos) = Screen26("Factura PDF", "Tamaño A4 · para compartir") {
    Box(Modifier.fillMaxWidth().border(BorderStroke(1.dp, AppTheme.extra.line)), contentAlignment = Alignment.Center) { A4Page(l, 0.635f) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = {}, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Compartir") }
        OutlinedButton(onClick = {}, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Guardar") }
    }
}

@Composable
private fun A4Dialog(l: Logos) = Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.border(BorderStroke(1.dp, AppTheme.extra.line))) { A4Page(l, 0.9f) }
        Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Factura PDF", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Muted("Venta #0123 · E310000000045 · tamaño A4", 13)
            Big("Compartir", icon = Icons.Rounded.Share)
            OutlinedButton(onClick = {}, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Guardar PDF") }
            OutlinedButton(onClick = {}, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(6.dp)); Text("Imprimir en hoja") }
            Muted("Lleva tu logo a color, los datos del cliente, el detalle y, si es e-CF, el QR y el código de seguridad de la DGII.", 12)
        }
    }
}

// ---------- Botones del detalle de la venta ----------

@Composable
private fun SaleButtonsMock() = Column(Modifier.fillMaxSize()) {
    ScreenHeader("Venta #0123", subtitle = "29/11/2026 3:10 p. m. · María", onBack = {})
    Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppCard { KeyValue("Cliente", "Ferretería La Esquina SRL"); KeyValue("Total", "RD$ 12,980.00", strong = true) }
        AppCard { Muted("Ticket de 80 mm", 12); Spacer(Modifier.height(200.dp)) }
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Icons.Rounded.Print to "Imprimir", Icons.Rounded.Share to "Compartir", Icons.AutoMirrored.Rounded.AssignmentReturn to "Devolver", Icons.Rounded.Block to "Anular").forEachIndexed { i, (ic, t) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp)).padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(ic, null, tint = if (i == 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(t, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = if (i == 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Button(onClick = {}, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta)) { Text("Nueva venta", fontSize = 16.sp) }
    }
}

// ---------- Cambiar de negocio ----------

@Composable
private fun MoreHeader() = Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("Más", fontSize = 24.sp, fontWeight = FontWeight.Bold)
    AppCard {
        Text("María · Administradora", fontWeight = FontWeight.Bold)
        Muted("dueno@repuestossanchez.com", 12)
    }
}

@Composable
private fun ChooseBusiness() {
    Text("Cambiar de negocio", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Muted("Con la misma cuenta, sin escribir el correo otra vez.", 13)
    listOf(Triple("Repuestos Sánchez", "Plan Pro · Dueño · 3 equipos", true), Triple("Accesorios Sánchez Santiago", "Plan Negocio · Dueño · 1 equipo", false),
        Triple("Colmado La Esquina", "Plan Esencial · Empleado", false)).forEach { (n, s, here) ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (here) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.Store); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.Bold); Muted(s, 12) }
            if (here) Pill("Aquí", AppTheme.extra.ok, AppTheme.extra.okSoft)
        }
    }
    Muted("Al cambiar, este equipo envía lo pendiente, cierra la sesión de este negocio y entra en el otro con sus datos.", 12)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = {}) { Text("Cancelar") } }
}

// ---------- Pantalla de los PIN con "Entrar con la cuenta" ----------

@Composable
private fun PinWithAccount() = Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Spacer(Modifier.height(40.dp))
    IconTile(Icons.Rounded.Storefront, box = 56.dp, size = 30.dp)
    Text("¿Quién va a usar la app?", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Muted("Repuestos Sánchez · Cada persona entra con su PIN.", 14)
    listOf("María" to "Administradora", "José" to "Vendedor").forEach { (n, r) ->
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) { Text(n.take(1), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold, fontSize = 17.sp); Muted(r, 13) }
                Icon(Icons.Rounded.Lock, null, tint = AppTheme.extra.muted)
            }
        }
    }
    Spacer(Modifier.weight(1f))
    OutlinedButton(onClick = {}, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
        Icon(Icons.Rounded.Cloud, null); Spacer(Modifier.width(8.dp)); Text("Entrar con la cuenta de un negocio")
    }
    Muted("Este equipo trabaja solo. Con la cuenta, usa los datos de un negocio en la nube.", 12)
}

// ---------- Vender en lista ----------

private val sellRows = listOf(
    Triple("Audífonos Bluetooth Pro", "AUD-210 · 8 und", "RD$ 1,200.00"), Triple("Bocina portátil mini", "AUD-305 · 5 und", "RD$ 1,100.00"),
    Triple("Cable Lightning 1 m", "CBL-001 · 15 und", "RD$ 300.00"), Triple("Cable USB-C a USB-C 1 m", "CBL-002 · 18 und", "RD$ 300.00"),
    Triple("Cargador de carro doble USB", "CRG-110 · 9 und", "RD$ 600.00"), Triple("Cargador USB-C 20 W", "CRG-020 · 2 und", "RD$ 850.00"),
    Triple("Funda antigolpe iPhone 13", "FND-113 · 7 und", "RD$ 350.00"), Triple("Funda silicona A54", "FND-054 · 12 und", "RD$ 300.00"),
    Triple("Mica cristal A54", "MIC-054 · 20 und", "RD$ 250.00"), Triple("Power bank 10 000 mAh", "PWB-100 · 3 und", "RD$ 1,450.00"),
)

@Composable
private fun SellList(pc: Boolean = false) = Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = AppTheme.extra.muted); Spacer(Modifier.width(8.dp)); Text("cable", color = MaterialTheme.colorScheme.onSurface)
        }
        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(3.dp)) {
            listOf(Icons.Rounded.GridView to false, Icons.AutoMirrored.Rounded.ViewList to true).forEach { (ic, on) ->
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent), contentAlignment = Alignment.Center) {
                    Icon(ic, if (on) "Lista" else "Cuadrícula", tint = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                }
            }
        }
    }
    Muted(if (pc) "Vista de lista: más productos a la vista, ideal para buscar o escanear." else "Vista de lista · toca un producto para agregarlo", 12)
    sellRows.take(if (pc) 10 else 9).forEachIndexed { i, (n, code, price) ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(com.vitrinapos.ui.components.colorFor(n).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text(n.split(' ').take(2).joinToString("") { it.first().uppercase() }, color = com.vitrinapos.ui.components.colorFor(n), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold, maxLines = 1); Muted(code, 12) }
            Text(price, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = Color.White) }
        }
    }
}

@Composable
private fun CartMock() = Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("Venta actual", fontWeight = FontWeight.Bold, fontSize = 18.sp)
    listOf("Cable USB-C a USB-C 1 m" to "2 × RD$ 300.00", "Cargador USB-C 20 W" to "1 × RD$ 850.00").forEach { (n, q) ->
        Row { Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold); Muted(q, 12) } }
    }
    Spacer(Modifier.weight(1f))
    KeyValue("Total", "RD$ 1,450.00", strong = true)
    Button(onClick = {}, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("Cobrar RD$ 1,450.00", fontSize = 16.sp) }
}

// ---------- Pantalla completa ----------

@Composable
private fun FullScreenMock() = Box(Modifier.fillMaxSize()) {
    Desk("Inicio") { HomeMock() }
    Row(Modifier.align(Alignment.TopCenter).padding(top = 16.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xE6202423)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Fullscreen, null, tint = Color.White); Spacer(Modifier.width(8.dp))
        Text("Pantalla completa · F11 para salir", color = Color.White, fontWeight = FontWeight.SemiBold)
    }
}
