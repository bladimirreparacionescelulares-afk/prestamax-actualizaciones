package com.vitrinapos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maquetas (solo imágenes) de la propuesta 2.5: modo oscuro de verdad e íconos con su color.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta25Oscuro -Dscreenshots=/carpeta
 */
class Propuesta25Oscuro {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(10) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun maquetas() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        dir.mkdirs()
        shot(dir, "o-01-inicio-antes", 412, 900) { Pal.OLD.Frame { PhoneHome(Pal.OLD) } }
        shot(dir, "o-02-inicio-nuevo", 412, 900) { Pal.NEW.Frame { PhoneHome(Pal.NEW) } }
        shot(dir, "o-03-vender-antes", 412, 900) { Pal.OLD.Frame { PhoneSell(Pal.OLD) } }
        shot(dir, "o-04-vender-nuevo", 412, 900) { Pal.NEW.Frame { PhoneSell(Pal.NEW) } }
        shot(dir, "o-05-mas-nuevo", 412, 900) { Pal.NEW.Frame { PhoneMore(Pal.NEW) } }
        shot(dir, "o-06-mas-claro", 412, 900) { Pal.LIGHT.Frame { PhoneMore(Pal.LIGHT) } }
        shot(dir, "pc-o-01-inicio", 1280, 760) { Pal.NEW.Frame { DeskFrame(Pal.NEW, "Inicio") { DeskHome(Pal.NEW) } } }
        shot(dir, "pc-o-02-vender", 1280, 760) { Pal.NEW.Frame { DeskFrame(Pal.NEW, "Vender") { PhoneSell(Pal.NEW, columns = 5) } } }
        shot(dir, "pc-o-03-inicio-claro", 1280, 760) { Pal.LIGHT.Frame { DeskFrame(Pal.LIGHT, "Inicio") { DeskHome(Pal.LIGHT) } } }
    }
}

/** Paleta de cada maqueta: la de hoy (OLD), la oscura nueva (NEW) y la clara con íconos de color (LIGHT). */
private enum class Pal(
    val dark: Boolean, val bg: Color, val surface: Color, val raised: Color, val line: Color, val ink: Color, val muted: Color,
    val accent: Color, val accentSoft: Color, val coloredIcons: Boolean,
) {
    OLD(true, Color(0xFF0F1513), Color(0xFF17201D), Color(0xFF212B28), Color(0xFF2A3632), Color(0xFFE6EEEB), Color(0xFF9AA8A3), Color(0xFF4CC9A8), Color(0xFF16352D), false),
    NEW(true, Color(0xFF121413), Color(0xFF1A1D1C), Color(0xFF232726), Color(0xFF303533), Color(0xFFECEFEE), Color(0xFF9BA4A1), Color(0xFF4CC9A8), Color(0xFF1F2A27), true),
    LIGHT(false, Color(0xFFF6F8F7), Color(0xFFFFFFFF), Color(0xFFF2F5F4), Color(0xFFE3E9E6), Color(0xFF13201C), Color(0xFF6B7873), Color(0xFF0E7C66), Color(0xFFE0F3ED), true);

    @Composable
    fun Frame(content: @Composable () -> Unit) {
        VitrinaTheme(dark = dark) {
            Surface(Modifier.fillMaxSize(), color = bg) { content() }
        }
    }

    /** Color natural de cada ícono (un poco más claro en oscuro). */
    fun icon(kind: String): Color {
        if (!coloredIcons) return accent
        val c = when (kind) {
            "inicio" -> 0xFFE07A3F; "vender" -> 0xFF3B82F6; "catalogo" -> 0xFF8B5CF6; "inventario" -> 0xFFC68A3E
            "taller" -> 0xFF64748B; "clientes" -> 0xFF0EA5E9; "cotizacion" -> 0xFF94A3B8; "proveedores" -> 0xFFF97316
            "ventas" -> 0xFF14B8A6; "etiquetas" -> 0xFF475569; "caja" -> 0xFF16A34A; "red" -> 0xFF6366F1
            "config" -> 0xFF78868F; "producto" -> 0xFF16A34A; else -> 0xFF78868F
        }
        val base = Color(c)
        return if (dark) Color(
            red = base.red + (1 - base.red) * 0.25f, green = base.green + (1 - base.green) * 0.25f, blue = base.blue + (1 - base.blue) * 0.25f,
        ) else base
    }
}

/** Reportes: tres barras de colores. */
@Composable
private fun BarsIcon(p: Pal, size: Int = 22) {
    val colors = if (p.coloredIcons) listOf(Color(0xFF22C55E), Color(0xFFF59E0B), Color(0xFF3B82F6)) else List(3) { p.accent }
    Canvas(Modifier.size(size.dp)) {
        val w = this.size.width / 5f
        listOf(0.45f, 0.95f, 0.7f).forEachIndexed { i, hf ->
            val h = this.size.height * hf * 0.85f
            drawRoundRect(colors[i], Offset(w * (0.5f + i * 1.6f), this.size.height * 0.92f - h), Size(w, h), CornerRadius(w / 3))
        }
    }
}

@Composable
private fun TileIcon(p: Pal, icon: ImageVector?, kind: String, box: Int = 40) {
    Box(
        Modifier.size(box.dp).clip(RoundedCornerShape(12.dp)).background(
            if (p.coloredIcons) p.icon(kind).copy(alpha = if (p.dark) 0.16f else 0.12f) else p.accentSoft,
        ),
        contentAlignment = Alignment.Center,
    ) { if (icon == null) BarsIcon(p) else Icon(icon, null, tint = p.icon(kind), modifier = Modifier.size(22.dp)) }
}

/** Tarjeta "Ventas de hoy": verde intenso (hoy) o gris oscuro con un toque de luz (nuevo). */
@Composable
private fun SalesCard(p: Pal) {
    val green = p == Pal.OLD || p == Pal.LIGHT
    val shape = RoundedCornerShape(22.dp)
    val mod = if (green) Modifier.background(Brush.linearGradient(listOf(Color(0xFF0E7C66), Color(0xFF0A5E4E))))
    else Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A2F2D), Color(0xFF202423)))).border(BorderStroke(1.dp, Color(0xFF3A403E)), shape)
    val title = if (green) Color.White.copy(alpha = 0.85f) else p.muted
    val ink = if (green) Color.White else p.ink
    Box(Modifier.fillMaxWidth().clip(shape).then(mod).padding(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!green) Box(Modifier.size(8.dp).clip(CircleShape).background(p.accent)).also { Spacer(Modifier.width(8.dp)) }
                if (!green) Spacer(Modifier.width(8.dp))
                Text("Ventas de hoy", color = title, modifier = Modifier.weight(1f))
                Text(
                    "+12 % vs ayer", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    color = if (green) Color.White else Color(0xFF7FE0C4),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (green) Color.White.copy(alpha = 0.18f) else Color(0xFF1F3A32)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Text("RD$ 18,450.00", color = ink, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("Ventas" to "23", "Ganancia" to "RD$ 6,120.00").forEach { (l, v) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (green) Color.White.copy(alpha = 0.14f) else Color(0xFF2C3130)).padding(12.dp),
                    ) { Text(l, color = title, fontSize = 12.sp); Text(v, color = ink, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
                }
            }
        }
    }
}

@Composable
private fun Card(p: Pal, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(16.dp)).padding(14.dp), content = content)
}

@Composable
private fun PhoneHome(p: Pal) = Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Spacer(Modifier.height(4.dp))
    Text("Hola, María", color = p.muted)
    Text("Repuestos Sánchez", color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    SalesCard(p)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Triple(Icons.Rounded.AddBox, "Nuevo producto", "producto"), Triple(Icons.Rounded.Description, "Cotización", "cotizacion"),
            Triple(Icons.Rounded.Build, "Recibir equipo", "taller"), Triple(null, "Reportes", "reportes")).forEach { (i, l, k) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(16.dp)).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                TileIcon(p, i, k); Spacer(Modifier.height(6.dp)); Text(l, color = p.ink, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
    Card(p) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TileIcon(p, Icons.Rounded.PointOfSale, "caja"); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text("Caja abierta", color = p.ink, fontWeight = FontWeight.SemiBold); Text("Desde hoy a las 8:02 a. m. · inicial RD$ 2,000.00", color = p.muted, fontSize = 12.sp) }
        }
    }
    Card(p) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TileIcon(p, Icons.Rounded.Build, "taller"); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text("Taller", color = p.ink, fontWeight = FontWeight.SemiBold); Text("3 en reparación · 2 listos para entregar", color = p.muted, fontSize = 12.sp) }
        }
    }
}

private val products = listOf("Audífonos Bluetooth Pro", "Bocina portátil mini", "Cable Lightning 1 m", "Cable USB-C a USB-C", "Cargador de carro", "Cargador USB-C 20 W",
    "Funda antigolpe iPhone 13", "Funda silicona A54", "Mica cristal A54", "Mica cristal iPhone 13", "Power bank 10 000", "Soporte de carro")
private val palette = listOf(0xFF0E7C66, 0xFF2563EB, 0xFFB45309, 0xFF7C3AED, 0xFF0891B2, 0xFFDB2777)

@Composable
private fun PhoneSell(p: Pal, columns: Int = 3) = Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = p.muted); Spacer(Modifier.width(8.dp)); Text("Buscar o escanear código", color = p.muted)
    }
    products.chunked(columns).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEachIndexed { i, name ->
                val c = Color(palette[(name.length + i) % palette.size])
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(14.dp)).padding(6.dp)) {
                    // Sin foto: hoy un bloque de color fuerte; en el nuevo oscuro, un gris con las iniciales en su color suave.
                    val tile = when (p) {
                        Pal.OLD -> Modifier.background(Brush.linearGradient(listOf(c.copy(alpha = 0.55f), c.copy(alpha = 0.85f))))
                        Pal.NEW -> Modifier.background(Color(0xFF262A29))
                        Pal.LIGHT -> Modifier.background(Brush.linearGradient(listOf(c.copy(alpha = 0.10f), c.copy(alpha = 0.20f))))
                    }
                    val ini = when (p) { Pal.OLD -> Color.White.copy(alpha = 0.9f); Pal.NEW -> c.copy(alpha = 1f).let { Color(it.red * 0.55f + 0.45f, it.green * 0.55f + 0.45f, it.blue * 0.55f + 0.45f) }; Pal.LIGHT -> c }
                    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).clip(RoundedCornerShape(10.dp)).then(tile), contentAlignment = Alignment.Center) {
                        Text(name.split(' ').take(2).joinToString("") { it.first().uppercase() }, color = ini, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(name, color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("RD$ " + ((name.length * 37) % 900 + 250), color = p.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(if (p == Pal.NEW) Color(0xFF2C3130) else p.accent), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Add, null, tint = if (p == Pal.NEW) p.accent else Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

private val moreItems = listOf(
    Triple(Icons.Rounded.Inventory2, "Inventario", "inventario"), Triple(Icons.Rounded.Build, "Taller", "taller"),
    Triple(Icons.Rounded.People, "Clientes", "clientes"), Triple(Icons.Rounded.Description, "Cotizaciones", "cotizacion"),
    Triple(Icons.Rounded.LocalShipping, "Proveedores", "proveedores"), Triple(Icons.Rounded.ReceiptLong, "Ventas", "ventas"),
    Triple(null, "Reportes", "reportes"), Triple(Icons.Rounded.QrCode2, "Etiquetas", "etiquetas"),
    Triple(Icons.Rounded.PointOfSale, "Caja", "caja"), Triple(Icons.Rounded.Hub, "Trabajo en red", "red"),
    Triple(Icons.Rounded.Settings, "Configuración", "config"), Triple(Icons.Rounded.Store, "Sucursales", "inicio"),
)

@Composable
private fun PhoneMore(p: Pal) = Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("Más", color = p.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    moreItems.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { (i, l, k) ->
                Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(16.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TileIcon(p, i, k); Spacer(Modifier.width(10.dp)); Text(l, color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun DeskFrame(p: Pal, selected: String, content: @Composable () -> Unit) = Row(Modifier.fillMaxSize()) {
    Column(Modifier.width(240.dp).fillMaxHeight().background(p.surface).padding(12.dp)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(p.accentSoft), contentAlignment = Alignment.Center) { Text("RS", color = p.accent, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column { Text("Repuestos Sánchez", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp); Text("● Nube · en línea", color = p.accent, fontSize = 11.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f)) {
            listOf(Triple(Icons.Rounded.Home, "Inicio", "inicio"), Triple(Icons.Rounded.ShoppingCart, "Vender", "vender"), Triple(Icons.Rounded.GridView, "Catálogo", "catalogo"),
                Triple(Icons.Rounded.Inventory2, "Inventario", "inventario"), Triple(Icons.Rounded.Build, "Taller", "taller"), Triple(Icons.Rounded.People, "Clientes", "clientes"),
                Triple(null, "Reportes", "reportes"), Triple(Icons.Rounded.PointOfSale, "Caja", "caja"), Triple(Icons.Rounded.Settings, "Configuración", "config"),
                Triple(Icons.Rounded.MoreHoriz, "Más", "mas")).forEach { (i, t, k) ->
                val sel = t == selected
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sel) (if (p.dark) Color(0xFF262B2A) else p.accentSoft) else Color.Transparent).padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (i == null) BarsIcon(p, 20) else Icon(i, null, tint = p.icon(k), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(t, color = if (sel) p.ink else p.muted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        // Selector de tema (Sistema · Claro · Oscuro).
        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Text("Tema", fontSize = 11.sp, color = p.muted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.raised).padding(3.dp)) {
                listOf(Icons.Rounded.DesktopWindows to "Sistema", Icons.Rounded.LightMode to "Claro", Icons.Rounded.DarkMode to "Oscuro").forEachIndexed { idx, (ic, l) ->
                    val on = if (p.dark) idx == 2 else idx == 1
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) p.surface else Color.Transparent).padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(ic, l, modifier = Modifier.size(18.dp), tint = if (on) p.accent else p.muted)
                        Text(l, fontSize = 11.sp, color = if (on) p.ink else p.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.raised).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(p.accentSoft), contentAlignment = Alignment.Center) { Text("M", color = p.accent, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column { Text("María", color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp); Text("Administradora", color = p.muted, fontSize = 11.sp) }
        }
    }
    Box(Modifier.weight(1f).fillMaxHeight().background(p.bg)) { content() }
}

@Composable
private fun DeskHome(p: Pal) = Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("Hola, María", color = p.muted)
    Text("Repuestos Sánchez", color = p.ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    Box(Modifier.widthIn(max = 640.dp)) { SalesCard(p) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.widthIn(max = 640.dp)) {
        listOf(Triple(Icons.Rounded.AddBox, "Nuevo producto", "producto"), Triple(Icons.Rounded.Description, "Cotización", "cotizacion"),
            Triple(Icons.Rounded.Build, "Recibir equipo", "taller"), Triple(null, "Reportes", "reportes")).forEach { (i, l, k) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(p.surface).border(BorderStroke(1.dp, p.line), RoundedCornerShape(16.dp)).padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                TileIcon(p, i, k); Spacer(Modifier.height(6.dp)); Text(l, color = p.ink, fontSize = 13.sp)
            }
        }
    }
}
