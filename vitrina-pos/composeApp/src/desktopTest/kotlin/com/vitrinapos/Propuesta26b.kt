package com.vitrinapos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.vitrinapos.print.LogoRaster
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maquetas 2.6 (segunda vuelta): dos diseños del ticket (80 y 58 mm), dibujados como los imprime la térmica,
 * y el visor de PDF dentro de la app.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta26b -Dscreenshots=/carpeta -Dlogo=/ruta/logo.png
 */
class Propuesta26b {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, bg: Color? = null, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            VitrinaTheme(dark = false) { Surface(Modifier.fillMaxSize(), color = bg ?: MaterialTheme.colorScheme.background) { content() } }
        }.use { sc ->
            var t = 0L
            repeat(10) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    private fun matrix(text: String, format: BarcodeFormat, w: Int, h: Int): ImageBitmap {
        val m = MultiFormatWriter().encode(text, format, w, h)
        val img = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (y in 0 until m.height) for (x in 0 until m.width) img.setRGB(x, y, if (m[x, y]) 0x111111 else 0xFFFFFF)
        return img.toComposeImageBitmap()
    }

    @Test
    fun maquetas() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        val logoFile = System.getProperty("logo")?.let(::File) ?: return
        dir.mkdirs()
        val img = javax.imageio.ImageIO.read(logoFile)
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        fun mono(paper: Int): ImageBitmap {
            val m = LogoRaster.fromArgb(px, img.width, img.height, LogoRaster.logoDots(paper) * 2 / 3, LogoRaster.logoDots(paper) * 2 / 3)
            val out = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until m.height) for (x in 0 until m.width) out.setRGB(x, y, if (m[x, y]) 0x111111 else 0xFFFFFF)
            return out.toComposeImageBitmap()
        }
        val qr = matrix("https://ecf.dgii.gov.do/ecf/ConsultaTimbreFC?RncEmisor=101010632&ENCF=E320000000131&MontoTotal=1450.00&FechaFirma=29-11-2026%2015:10:44&CodigoSeguridad=Ab3xY9", BarcodeFormat.QR_CODE, 200, 200)
        val bar = matrix("V0123", BarcodeFormat.CODE_128, 360, 60)
        val color = img.toComposeImageBitmap()
        val bgPaper = Color(0xFF3B3F3E)
        shot(dir, "t-a-80", 360, 1180, bgPaper) { Paper { DesignA(80, mono(80), qr, bar) } }
        shot(dir, "t-a-58", 260, 1260, bgPaper) { Paper { DesignA(58, mono(58), qr, bar) } }
        shot(dir, "t-b-80", 360, 1180, bgPaper) { Paper { DesignB(80, mono(80), qr, bar) } }
        shot(dir, "t-b-58", 260, 1260, bgPaper) { Paper { DesignB(58, mono(58), qr, bar) } }
        shot(dir, "pdf-cel", 412, 900) { PdfPhone(color) }
        shot(dir, "pdf-cel-zoom", 412, 900) { PdfPhone(color, zoomed = true) }
        shot(dir, "pdf-pc", 1280, 800) { PdfDesk(color) }
    }
}

// ---------------- Dibujo "como la térmica" ----------------

/** Papel térmico: 80 mm = 576 puntos (48 caracteres), 58 mm = 384 puntos (32 caracteres). */
private class Thermal(val mm: Int) {
    val cols = if (mm >= 80) 48 else 32
    val widthDp = if (mm >= 80) 288 else 192
    val fontSp = widthDp / cols / 0.665f
}

@Composable
private fun Paper(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopCenter) {
    Box(Modifier.shadow(6.dp).background(Color.White).padding(vertical = 14.dp, horizontal = 0.dp)) { content() }
}

@Composable
private fun Thermal.Line(text: String, bold: Boolean = false, big: Boolean = false, inverse: Boolean = false, center: Boolean = false, right: Boolean = false) {
    val c = if (big) cols / 2 else cols
    val t = text.take(c)
    val padded = when { center -> " ".repeat((c - t.length) / 2) + t; right -> t.padStart(c); else -> t }.padEnd(c)
    Text(
        padded, fontFamily = FontFamily.Monospace, fontSize = (if (big) fontSp * 2 else fontSp).sp, lineHeight = (if (big) fontSp * 2.3f else fontSp * 1.25f).sp,
        fontWeight = if (bold || big) FontWeight.Bold else FontWeight.Normal, color = if (inverse) Color.White else Color(0xFF111111),
        softWrap = false, maxLines = 1, modifier = Modifier.width(widthDp.dp).then(if (inverse) Modifier.background(Color(0xFF111111)) else Modifier),
    )
}

private fun Thermal.pair(a: String, b: String, big: Boolean = false): String {
    val c = if (big) cols / 2 else cols
    return a.take(c - b.length - 1).padEnd(c - b.length) + b
}

@Composable
private fun Thermal.Img(bmp: ImageBitmap, widthDp: Int) = Box(Modifier.width(this.widthDp.dp), contentAlignment = Alignment.Center) {
    Image(bmp, null, Modifier.width(widthDp.dp), contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.None)
}

/** Nombre en letra grande: si no cabe (58 mm = 16 letras grandes), se parte por palabras en varias líneas. */
@Composable
private fun Thermal.BigName(name: String) {
    val max = cols / 2
    val lines = mutableListOf("")
    name.split(" ").forEach { w -> if (lines.last().isEmpty()) lines[lines.size - 1] = w else if (lines.last().length + 1 + w.length <= max) lines[lines.size - 1] += " $w" else lines += w }
    lines.forEach { Line(it, big = true, center = true) }
}

@Composable
private fun Thermal.Gap(h: Int = 6) = Spacer(Modifier.height(h.dp))

private val items = listOf(Triple("Cargador USB-C 20 W", "CRG-020", 1 to 850.00), Triple("Cable USB-C a USB-C 1 m", "CBL-002", 2 to 300.00), Triple("Mica cristal A54", "MIC-054", 1 to 250.00))
private fun m(v: Double) = "%,.2f".format(java.util.Locale.US, v)

// ---------------- Diseño A: "Ordenado" (columnas) ----------------

@Composable
private fun DesignA(mm: Int, logo: ImageBitmap, qr: ImageBitmap, bar: ImageBitmap) = with(Thermal(mm)) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Img(logo, if (mm >= 80) 96 else 72)
        Gap()
        BigName("REPUESTOS SANCHEZ")
        Line("Av. Duarte #45, Santo Domingo", center = true)
        Line(if (mm >= 80) "Tel. 809-555-0100  ·  RNC 1-01-01063-2" else "Tel. 809-555-0100", center = true)
        if (mm < 80) Line("RNC 1-01-01063-2", center = true)
        Line("=".repeat(cols))
        Line("FACTURA DE CONSUMO ELECTRONICA", bold = true, center = true)
        Line("e-NCF E320000000131", bold = true, center = true)
        Line("-".repeat(cols))
        Line(pair("Venta #0123", if (mm >= 80) "29/11/2026 3:10 p. m." else "29/11/26 15:10"))
        Line("Cliente: Consumidor final")
        Line("Atendio: Maria")
        Line("-".repeat(cols))
        if (mm >= 80) {
            Line(pair("CANT DESCRIPCION", "IMPORTE"), bold = true)
            items.forEach { (n, code, qp) ->
                Line(pair(" ${qp.first}   $n", m(qp.first * qp.second)))
                Line("     $code · ${m(qp.second)} c/u")
            }
        } else {
            Line(pair("DESCRIPCION", "IMPORTE"), bold = true)
            items.forEach { (n, _, qp) ->
                Line(n)
                Line(pair("  ${qp.first} x ${m(qp.second)}", m(qp.first * qp.second)))
            }
        }
        Line("-".repeat(cols))
        val ind = if (mm >= 80) 18 else 8
        fun right(a: String, b: String) = " ".repeat(ind) + a.padEnd(cols - ind - b.length) + b
        Line(right("Subtotal", "1,228.81"))
        Line(right("ITBIS 18%", "221.19"))
        Gap(2)
        if (mm >= 80) Line(pair("TOTAL", "RD$ 1,450.00", big = true), big = true, inverse = true)
        else { Line(pair(" TOTAL A PAGAR", "RD$ "), bold = true, inverse = true); Line("1,450.00", big = true, inverse = true, right = true) }
        Gap(2)
        Line(pair("Efectivo", "2,000.00"))
        Line(pair("Cambio", "550.00"), bold = true)
        Line(pair("Articulos", "4"))
        Line("=".repeat(cols))
        Gap()
        Img(qr, if (mm >= 80) 110 else 96)
        Line("Codigo de seguridad: Ab3xY9", center = true)
        Line("Firma: 29-11-2026 15:10:44", center = true)
        Gap()
        Img(bar, if (mm >= 80) 200 else 150)
        Line("V0123", center = true)
        Gap()
        Line("¡Gracias por su compra!", bold = true, center = true)
        Line(if (mm >= 80) "Cambios en 30 dias presentando este ticket" else "Cambios en 30 dias con ticket", center = true)
        Line("@repuestossanchez", center = true)
    }
}

// ---------------- Diseño B: "Moderno" (franjas y bloques) ----------------

@Composable
private fun DesignB(mm: Int, logo: ImageBitmap, qr: ImageBitmap, bar: ImageBitmap) = with(Thermal(mm)) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Img(logo, if (mm >= 80) 96 else 72)
        Gap()
        BigName("REPUESTOS SANCHEZ")
        if (mm >= 80) Line("Av. Duarte #45 · Tel. 809-555-0100", center = true)
        else { Line("Av. Duarte #45", center = true); Line("Tel. 809-555-0100", center = true) }
        Line("RNC 1-01-01063-2", center = true)
        Gap(4)
        Line(" FACTURA DE CONSUMO ELECTRONICA ", bold = true, inverse = true, center = true)
        Line("e-NCF  E320000000131", bold = true, center = true)
        Gap(4)
        Line(pair("Venta", "#0123")); Line(pair("Fecha", "29/11/2026 3:10 p. m.".take(cols - 7)))
        Line(pair("Cliente", "Consumidor final")); Line(pair("Atendio", "Maria"))
        Gap(4)
        Line(" ARTICULOS ", bold = true, inverse = true)
        items.forEach { (n, _, qp) ->
            Line(n, bold = true)
            Line(pair("  ${qp.first} x ${m(qp.second)}", m(qp.first * qp.second)))
        }
        Line(".".repeat(cols))
        Line(pair("Subtotal", "1,228.81"))
        Line(pair("ITBIS 18%", "221.19"))
        Gap(3)
        Line("TOTAL A PAGAR", bold = true, center = true)
        Line("RD$ 1,450.00", big = true, center = true)
        Gap(3)
        Line(pair("Pago en efectivo", "2,000.00"))
        Line(pair("Su cambio", "550.00"), bold = true)
        Gap(4)
        Line(" COMPROBANTE FISCAL ", bold = true, inverse = true, center = true)
        Gap(4)
        Img(qr, if (mm >= 80) 110 else 96)
        Line("Codigo de seguridad  Ab3xY9", center = true)
        Line("Firma 29-11-2026 15:10:44", center = true)
        Gap(6)
        Line("¡GRACIAS POR SU COMPRA!", bold = true, center = true)
        Line("Cambios: 30 dias con este ticket", center = true)
        Gap(4)
        Img(bar, if (mm >= 80) 200 else 150)
    }
}

// ---------------- Visor de PDF ----------------

@Composable
private fun PdfPage(logo: ImageBitmap, scale: Float) {
    val d = { v: Int -> (v * scale).dp }
    val s = { v: Int -> (v * scale).sp }
    Column(Modifier.width(d(595)).height(d(842)).background(Color.White).padding(d(36))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(logo, null, Modifier.size(d(60)))
            Spacer(Modifier.width(d(12)))
            Column(Modifier.weight(1f)) {
                Text("REPUESTOS SÁNCHEZ SRL", fontSize = s(16), fontWeight = FontWeight.Bold, color = Color.Black)
                Text("RNC 1-01-01063-2 · Av. Duarte #45 · 809-555-0100", fontSize = s(8), color = Color.DarkGray)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("COTIZACIÓN", fontSize = s(14), fontWeight = FontWeight.Bold, color = Color(0xFF0E7C66))
                Text("No. 0042 · 29/11/2026", fontSize = s(8), color = Color.DarkGray)
            }
        }
        Spacer(Modifier.height(d(18)))
        Row(Modifier.fillMaxWidth().background(Color(0xFF0E7C66)).padding(d(6))) {
            listOf("Descripción" to 3f, "Cant." to 1f, "Precio" to 1.2f, "Importe" to 1.3f).forEach { (t, w) -> Text(t, Modifier.weight(w), fontSize = s(8), color = Color.White, fontWeight = FontWeight.Bold) }
        }
        repeat(9) { i ->
            Row(Modifier.fillMaxWidth().background(if (i % 2 == 1) Color(0xFFF2F5F4) else Color.White).padding(d(6))) {
                listOf("Pantalla iPhone 13 original" to 3f, "${i + 1}" to 1f, "4,500.00" to 1.2f, "%,d.00".format((i + 1) * 4500) to 1.3f).forEach { (t, w) -> Text(t, Modifier.weight(w), fontSize = s(8), color = Color.Black) }
            }
        }
        Spacer(Modifier.weight(1f))
        Text("TOTAL RD$ 202,500.00", fontSize = s(13), fontWeight = FontWeight.Bold, color = Color.Black, modifier = Modifier.align(Alignment.End))
    }
}

@Composable
private fun ToolBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String? = null) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, label, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        if (label != null) { Spacer(Modifier.width(6.dp)); Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun PdfPhone(logo: ImageBitmap, zoomed: Boolean = false) = Column(Modifier.fillMaxSize()) {
    ScreenHeader("Cotización 0042.pdf", subtitle = "2 páginas · A4", onBack = {}) {
        IconButton(onClick = {}) { Icon(Icons.Rounded.Share, "Compartir") }
        IconButton(onClick = {}) { Icon(Icons.Rounded.MoreVert, "Más") }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF8A8F8D)).clip(RoundedCornerShape(0.dp))) {
        Box(Modifier.align(if (zoomed) Alignment.TopStart else Alignment.TopCenter).padding(top = 12.dp).offset(x = if (zoomed) (-90).dp else 0.dp, y = if (zoomed) (-40).dp else 0.dp).shadow(4.dp)) {
            PdfPage(logo, if (zoomed) 1.05f else 0.62f)
        }
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xE6202423)).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {}) { Icon(Icons.Rounded.ZoomOut, "Alejar", tint = Color.White) }
            Text(if (zoomed) "170 %" else "Ajustado", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            IconButton(onClick = {}) { Icon(Icons.Rounded.ZoomIn, "Acercar", tint = Color.White) }
            Box(Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.3f)))
            Text("  Pág. 1 / 2  ", color = Color.White, fontSize = 13.sp)
        }
        if (zoomed) Text("Pellizca para acercar · doble toque: ajustar", color = Color.White, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3202423)).padding(horizontal = 8.dp, vertical = 4.dp))
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Icons.Rounded.Share to "Compartir", Icons.Rounded.Print to "Imprimir", Icons.Rounded.Download to "Guardar").forEach { (i, l) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp)).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(i, null, tint = MaterialTheme.colorScheme.primary); Text(l, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PdfDesk(logo: ImageBitmap) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = {}) { Icon(Icons.Rounded.ArrowBack, "Volver") }
        Column(Modifier.weight(1f)) { Text("Cotización 0042.pdf", fontWeight = FontWeight.Bold, fontSize = 17.sp); Text("2 páginas · A4", fontSize = 12.sp, color = AppTheme.extra.muted) }
        ToolBtn(Icons.Rounded.ZoomOut); Text("100 %", fontWeight = FontWeight.Bold); ToolBtn(Icons.Rounded.ZoomIn)
        ToolBtn(Icons.Rounded.FitScreen, "Ajustar al ancho"); ToolBtn(Icons.Rounded.RotateRight)
        Box(Modifier.width(1.dp).height(28.dp).background(AppTheme.extra.line))
        ToolBtn(Icons.Rounded.Print, "Imprimir"); ToolBtn(Icons.Rounded.Download, "Guardar"); ToolBtn(Icons.Rounded.Share, "Compartir")
    }
    Row(Modifier.weight(1f)) {
        Column(Modifier.width(150.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            listOf(1, 2).forEach { p ->
                Box(Modifier.border(BorderStroke(if (p == 1) 3.dp else 1.dp, if (p == 1) MaterialTheme.colorScheme.primary else AppTheme.extra.line))) { PdfPage(logo, 0.17f) }
                Text("$p", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF8A8F8D)), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.padding(top = 16.dp).shadow(6.dp)) { PdfPage(logo, 1.0f) }
            Text("Ctrl + rueda del ratón para acercar · arrastra para moverte", color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3202423)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}
