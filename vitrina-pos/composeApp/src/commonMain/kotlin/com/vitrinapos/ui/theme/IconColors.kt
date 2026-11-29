package com.vitrinapos.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Cada ícono con su color natural (2.5): la hoja de la cotización gris como papel, la llave del taller gris acero,
 * las barras de los reportes de colores… En oscuro, un poco más suaves para que no encandilen.
 */
object IconColors {
    private val base: Map<ImageVector, Long> by lazy {
        mapOf(
            Icons.Rounded.Home to 0xFFE07A3F, Icons.Rounded.ShoppingCart to 0xFF3B82F6, Icons.Rounded.GridView to 0xFF8B5CF6,
            Icons.Rounded.Inventory2 to 0xFFC68A3E, Icons.Rounded.Build to 0xFF64748B, Icons.Rounded.People to 0xFF0EA5E9,
            Icons.Rounded.Description to 0xFF94A3B8, Icons.Rounded.LocalShipping to 0xFFF97316, Icons.AutoMirrored.Rounded.ReceiptLong to 0xFF14B8A6,
            Icons.Rounded.QrCode2 to 0xFF475569, Icons.Rounded.PointOfSale to 0xFF16A34A, Icons.Rounded.Lan to 0xFF6366F1,
            Icons.Rounded.Settings to 0xFF78868F, Icons.Rounded.Store to 0xFFD9774B, Icons.Rounded.Category to 0xFFD946EF,
            Icons.Rounded.History to 0xFF6B7FA8, Icons.Rounded.Receipt to 0xFF0EA5A0, Icons.Rounded.Print to 0xFF64748B,
            Icons.Rounded.Badge to 0xFF2563EB, Icons.Rounded.CloudUpload to 0xFF3B82F6, Icons.Rounded.AddBox to 0xFF16A34A,
            Icons.Rounded.SwapHoriz to 0xFF0891B2, Icons.Rounded.MoveToInbox to 0xFFC68A3E,
        )
    }

    /** Color del ícono, o null si no tiene uno propio (se usa el de siempre). */
    fun of(icon: ImageVector, dark: Boolean): Color? {
        val c = Color(base[icon] ?: return null)
        // En oscuro se aclara un cuarto hacia el blanco; la hoja de la cotización, más clara todavía (papel).
        val k = if (icon == Icons.Rounded.Description) 0.45f else 0.25f
        return if (dark) Color(c.red + (1 - c.red) * k, c.green + (1 - c.green) * k, c.blue + (1 - c.blue) * k) else c
    }
}

/** Reportes: tres barras de colores (verde, amarillo y azul). */
@Composable
fun BarsIcon(modifier: Modifier = Modifier.size(22.dp)) {
    val colors = if (AppTheme.extra.isDark) listOf(Color(0xFF4ADE80), Color(0xFFFBBF24), Color(0xFF60A5FA)) else listOf(Color(0xFF22C55E), Color(0xFFF59E0B), Color(0xFF3B82F6))
    Canvas(modifier) {
        val w = size.width / 5f
        listOf(0.45f, 0.95f, 0.7f).forEachIndexed { i, hf ->
            val h = size.height * hf * 0.85f
            drawRoundRect(colors[i], Offset(w * (0.5f + i * 1.6f), size.height * 0.92f - h), Size(w, h), CornerRadius(w / 3))
        }
    }
}

/** Ícono con su color natural ([tint] lo cambia; si el ícono no tiene color propio se usa [fallback]). */
@Composable
fun AppIcon(icon: ImageVector, contentDescription: String?, size: Dp = 22.dp, fallback: Color = MaterialTheme.colorScheme.primary) {
    if (icon == Icons.Rounded.BarChart) BarsIcon(Modifier.size(size))
    else Icon(icon, contentDescription, tint = IconColors.of(icon, AppTheme.extra.isDark) ?: fallback, modifier = Modifier.size(size))
}

/** Ícono sobre un cuadrito con un tono suave de su color (Más, accesos rápidos, tarjetas de Inicio). */
@Composable
fun IconTile(icon: ImageVector, box: Dp = 40.dp, size: Dp = 22.dp) {
    val c = IconColors.of(icon, AppTheme.extra.isDark)
    val bg = when {
        icon == Icons.Rounded.BarChart -> if (AppTheme.extra.isDark) Color(0xFF2A2F2E) else Color(0xFFF1F3F5)
        c != null -> c.copy(alpha = if (AppTheme.extra.isDark) 0.16f else 0.12f)
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    Box(Modifier.size(box).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) { AppIcon(icon, null, size) }
}
