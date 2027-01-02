package com.vitrinapos

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maqueta 2.6 (tercera vuelta): cotización A4 compacta. Una línea por producto, sin rayas gruesas ni colores de fondo,
 * y los importes (sin ITBIS, descuento, ITBIS, total) solo una vez al final.
 * 1 dp = 1 punto de la hoja (A4 = 595 x 842).
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta26c -Dscreenshots=/carpeta -Dlogo=/ruta/logo.png
 */
class Propuesta26c {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, content: @Composable () -> Unit) {
        ImageComposeScene(595 * 2, 842 * 2, Density(2f)) { Surface(Modifier.fillMaxSize(), color = Color.White) { content() } }.use { sc ->
            File(dir, "$name.png").writeBytes(sc.render(0).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun maqueta() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        val logo = System.getProperty("logo")?.let(::File)?.let { javax.imageio.ImageIO.read(it).toComposeImageBitmap() } ?: return
        dir.mkdirs()
        val first = 42
        shot(dir, "cot-p1") { QuotePage(logo, 1, quoteItems.take(first), 1, last = false) }
        shot(dir, "cot-p2") { QuotePage(logo, 2, quoteItems.drop(first), first + 1, last = true) }
    }
}

private class QItem(val code: String, val name: String, val qty: Int, val price: Double, val exempt: Boolean = false)

private val quoteItems: List<QItem> = run {
    val names = listOf(
        "PNT-IP13" to "Pantalla iPhone 13 original", "PNT-IP12" to "Pantalla iPhone 12 OLED", "BAT-IP11" to "Batería iPhone 11 3110 mAh",
        "PNT-A54" to "Pantalla Samsung A54 con marco", "PNT-A34" to "Pantalla Samsung A34", "BAT-A32" to "Batería Samsung A32",
        "CRG-020" to "Cargador USB-C 20 W", "CRG-045" to "Cargador Samsung 45 W carga súper rápida", "CBL-002" to "Cable USB-C a USB-C 1 m",
        "CBL-LGT" to "Cable Lightning 1 m", "MIC-054" to "Mica cristal A54", "MIC-I13" to "Mica privacidad iPhone 13",
        "FUN-I13" to "Forro MagSafe iPhone 13 transparente", "FUN-A54" to "Forro antigolpes A54", "PIN-C01" to "Pin de carga tipo C (flex)",
        "TAP-I12" to "Tapa trasera iPhone 12 azul", "CAM-I11" to "Cámara trasera iPhone 11", "AUR-B01" to "Audífonos Bluetooth básicos",
        "MEM-064" to "Memoria microSD 64 GB", "MEM-128" to "Memoria microSD 128 GB", "SRV-DIA" to "Servicio de diagnóstico",
        "SRV-CAM" to "Servicio cambio de pantalla",
    )
    List(60) { i ->
        val (c, n) = names[i % names.size]
        val price = listOf(4500.0, 3800.0, 1250.0, 3200.0, 2900.0, 950.0, 850.0, 1450.0, 300.0, 350.0, 250.0, 400.0, 650.0, 500.0, 375.0, 1100.0, 1800.0, 900.0, 550.0, 850.0, 500.0, 1000.0)[i % names.size]
        QItem(if (i < names.size) c else "$c-${i / names.size + 1}", n, 1 + (i * 7 % 5), price, exempt = c.startsWith("SRV-DIA"))
    }
}

private fun money(v: Double) = "%,.2f".format(java.util.Locale.US, v)
private val Ink = Color(0xFF1B1F1E)
private val Soft = Color(0xFF6B7471)
private val Hair = Color(0xFFE2E6E4)
private val Brand = Color(0xFF0E7C66)

@Composable
private fun T(text: String, size: Float = 8f, bold: Boolean = false, color: Color = Ink, align: TextAlign = TextAlign.Start, modifier: Modifier = Modifier) =
    Text(text, modifier, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, color = color,
        textAlign = align, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false)

/** Columnas: # · Código · Descripción · Cant. · Precio · Importe. La descripción se lleva todo el espacio que sobra. */
@Composable
private fun RowScope.Cols(n: String, code: String, desc: String, qty: String, price: String, total: String, size: Float, bold: Boolean, color: Color = Ink) {
    T(n, size, bold, Soft, TextAlign.End, Modifier.width(18.dp)); Spacer(Modifier.width(8.dp))
    T(code, size, bold, if (bold) color else Soft, modifier = Modifier.width(62.dp))
    T(desc, size, bold, color, modifier = Modifier.weight(1f))
    T(qty, size, bold, color, TextAlign.End, Modifier.width(34.dp))
    T(price, size, bold, color, TextAlign.End, Modifier.width(70.dp))
    T(total, size, bold, color, TextAlign.End, Modifier.width(78.dp))
}

@Composable
private fun QuotePage(logo: ImageBitmap, page: Int, items: List<QItem>, startN: Int, last: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 30.dp)) {
        if (page == 1) {
            // Encabezado completo solo en la primera hoja.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(logo, null, Modifier.size(46.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    T("REPUESTOS SÁNCHEZ SRL", 12.5f, true)
                    T("RNC 1-01-01063-2  ·  Av. Duarte #45, Santo Domingo", 7.5f, color = Soft)
                    T("809-555-0100  ·  ventas@repuestossanchez.do", 7.5f, color = Soft)
                }
                Column(horizontalAlignment = Alignment.End) {
                    T("COTIZACIÓN", 15f, true, Brand)
                    T("No. 0042", 9f, true)
                }
            }
            Spacer(Modifier.height(12.dp))
            // Datos del cliente y de la cotización en una sola franja de dos columnas.
            Row(Modifier.fillMaxWidth().border(0.6.dp, Hair, RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                Column(Modifier.weight(1f)) {
                    T("CLIENTE", 6.5f, true, Soft)
                    T("Comercial Tecnológica del Este SRL", 9f, true)
                    T("RNC 1-31-88060-0  ·  809-555-2211", 7.5f, color = Soft)
                }
                Column(Modifier.width(150.dp)) {
                    Row { T("Fecha", 7.5f, color = Soft, modifier = Modifier.width(62.dp)); T("29/11/2026", 7.5f) }
                    Row { T("Válida hasta", 7.5f, color = Soft, modifier = Modifier.width(62.dp)); T("14/12/2026", 7.5f, true) }
                    Row { T("Atendió", 7.5f, color = Soft, modifier = Modifier.width(62.dp)); T("María Pérez", 7.5f) }
                }
            }
            Spacer(Modifier.height(10.dp))
        } else {
            // En las demás hojas, una línea fina: quién, qué número y qué hoja.
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("REPUESTOS SÁNCHEZ SRL", 8.5f, true, modifier = Modifier.weight(1f))
                T("Cotización No. 0042  ·  Comercial Tecnológica del Este SRL", 7.5f, color = Soft)
            }
            Spacer(Modifier.height(8.dp))
        }
        // Encabezado de la tabla: texto en negrita y una raya del color del negocio, sin bloque de color.
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Cols("#", "Código", "Descripción", "Cant.", "Precio", "Importe", 7f, true, Ink)
        }
        Box(Modifier.fillMaxWidth().height(1.2.dp).background(Brand))
        items.forEachIndexed { i, it ->
            Row(Modifier.fillMaxWidth().height(14.5.dp), verticalAlignment = Alignment.CenterVertically) {
                Cols("${startN + i}", it.code, it.name + if (it.exempt) "  (E)" else "", "${it.qty}", money(it.price), money(it.qty * it.price), 7.8f, false)
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Hair))
        }
        if (last) {
            Spacer(Modifier.height(10.dp))
            Totals()
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Hair))
        Spacer(Modifier.height(4.dp))
        Row {
            T(if (last) "Gracias por su preferencia." else "Continúa en la página siguiente →", 7f, color = Soft, modifier = Modifier.weight(1f))
            T("Página $page de 2", 7f, color = Soft)
        }
    }
}

@Composable
private fun Totals() {
    val all = quoteItems
    val gross = all.sumOf { it.qty * it.price }
    val exempt = all.filter { it.exempt }.sumOf { it.qty * it.price }
    val discount = 1500.0
    val taxedWithTax = gross - exempt - discount
    val base = taxedWithTax / 1.18
    val itbis = taxedWithTax - base
    val units = all.sumOf { it.qty }
    Row(Modifier.fillMaxWidth()) {
        // Izquierda: lo que el cliente debe saber, en letra pequeña.
        Column(Modifier.weight(1f).padding(end = 24.dp)) {
            T("${all.size} productos  ·  $units unidades", 8f, true)
            Spacer(Modifier.height(6.dp))
            T("CONDICIONES", 6.5f, true, Soft)
            T("Precios en RD$, con ITBIS incluido.", 7.5f)
            T("Cotización válida por 15 días o hasta agotar existencia.", 7.5f)
            T("Forma de pago: contado o transferencia.", 7.5f)
            T("(E) Exento de ITBIS.", 7.5f, color = Soft)
        }
        // Derecha: los importes, una sola vez, alineados y con el total destacado.
        Column(Modifier.width(210.dp)) {
            @Composable fun L(a: String, b: String, strong: Boolean = false, c: Color = Ink) = Row(Modifier.fillMaxWidth().padding(vertical = 1.5.dp)) {
                T(a, 8f, strong, if (strong) Ink else Soft, modifier = Modifier.weight(1f)); T(b, 8f, strong, c, TextAlign.End)
            }
            L("Subtotal", money(gross))
            L("Descuento", "−" + money(discount), c = Color(0xFFB3261E))
            Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(0.5.dp).background(Hair))
            L("Gravado (sin ITBIS)", money(base))
            L("Exento", money(exempt))
            L("ITBIS 18 %", money(itbis))
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth().background(Color(0xFFEFF6F3), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                T("TOTAL", 10f, true, Brand, modifier = Modifier.weight(1f)); T("RD$ " + money(gross - discount), 13f, true)
            }
        }
    }
}
