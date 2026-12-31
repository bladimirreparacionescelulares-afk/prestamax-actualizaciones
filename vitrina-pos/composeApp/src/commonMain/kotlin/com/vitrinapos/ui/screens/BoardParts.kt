package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.ui.theme.AppTheme

/** Un filtro redondo con su número ("Con nota 2"): verde lleno el elegido. */
@Composable
internal fun BoardChip(label: String, count: Int?, on: Boolean, tag: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(99.dp), color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line), modifier = Modifier.height(40.dp).testTag(tag)) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, maxLines = 1, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(count.toString(), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = if (on) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else AppTheme.extra.muted)
            }
        }
    }
}

/** El título de una columna de tabla (en mayúsculas, gris). */
@Composable
internal fun RowScope.BoardHead(text: String, weight: Float, end: Boolean = false) {
    Text(text.uppercase(), Modifier.weight(weight), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.6.sp,
        textAlign = if (end) TextAlign.End else TextAlign.Start, maxLines = 1)
}

/** Una barra horizontal con su parte llena (0..1). */
@Composable
internal fun MeterBar(fraction: Float, modifier: Modifier = Modifier, color: Color = AppTheme.extra.ok) {
    Box(modifier.height(7.dp).clip(RoundedCornerShape(9.dp)).background(if (AppTheme.extra.isDark) Color(0xFF2E3432) else Color(0xFFEDF1EF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(9.dp)).background(color))
    }
}

/** Un letrero pequeño redondeado ("REP-0012", "Al día", "Debe RD$22,000"). */
@Composable
internal fun SoftTag(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier) {
    Text(text, modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp), color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
}
