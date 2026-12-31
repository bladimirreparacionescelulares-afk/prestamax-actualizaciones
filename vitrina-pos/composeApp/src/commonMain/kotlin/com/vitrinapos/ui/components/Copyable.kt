package com.vitrinapos.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.ui.theme.AppTheme
import kotlin.math.roundToInt

/** Copia [text] al portapapeles y avisa con [toast] ("IMEI copiado"); sin [toast] no avisa. */
@Composable
fun rememberCopy(): (text: String, toast: String?) -> Unit {
    val app = LocalAppState.current
    val clip = LocalClipboardManager.current
    return { text, toast ->
        runCatching { clip.setText(AnnotatedString(text)) }
            .onSuccess { if (toast != null) app.toastCopied(toast) }
            .onFailure { app.toast("No se pudo copiar") }
    }
}

/**
 * El botón de copiar: solo el icono de los dos cuadritos, pequeño y casi transparente (al pasar el mouse o tocarlo se
 * marca un círculo suave). Copia [text] y avisa "[toast]".
 */
@Composable
fun CopyIcon(text: String, toast: String, modifier: Modifier = Modifier, size: Dp = 16.dp, tint: Color = AppTheme.extra.muted) {
    val copy = rememberCopy()
    Box(
        modifier.size(size + 12.dp).clip(CircleShape).clickable { copy(text, toast) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.ContentCopy, "Copiar", tint = tint.copy(alpha = 0.7f), modifier = Modifier.size(size))
    }
}

/**
 * Un dato que se copia: el texto ([shown]) con el icono de copiar pegado al final de la última línea (si el texto baja de
 * línea, el icono va detrás de la última palabra, nunca solo en otra línea). Tocar el texto o el icono copia [text] (por
 * defecto lo mismo que se ve) y avisa "[toast]". Dentro de una tarjeta que se toca, este toque no abre la tarjeta.
 */
@Composable
fun CopyableText(
    shown: String,
    toast: String,
    modifier: Modifier = Modifier,
    text: String = shown,
    fontSize: TextUnit = 13.sp,
    color: Color = AppTheme.extra.muted,
) {
    val copy = rememberCopy()
    // Cómo quedó el texto (se llena al medirlo, en la misma pasada): dónde termina la última línea.
    val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            Text(shown, fontSize = fontSize, color = color, onTextLayout = { laid[0] = it })
            Icon(Icons.Rounded.ContentCopy, "Copiar", tint = color.copy(alpha = 0.7f), modifier = Modifier.padding(start = 3.dp).size(16.dp))
        },
        modifier = modifier.clip(RoundedCornerShape(6.dp)).clickable { copy(text, toast) }.padding(vertical = 2.dp),
    ) { parts, c ->
        val icon = parts[1].measure(Constraints())
        val maxText = if (c.hasBoundedWidth) (c.maxWidth - icon.width).coerceAtLeast(0) else Constraints.Infinity
        val body = parts[0].measure(Constraints(maxWidth = maxText))
        val tl = laid[0]
        val last = (tl?.lineCount ?: 1) - 1
        val end = tl?.getLineRight(last)?.roundToInt() ?: body.width
        val y = tl?.let { ((it.getLineTop(last) + it.getLineBottom(last)) / 2).roundToInt() - icon.height / 2 } ?: ((body.height - icon.height) / 2)
        layout(maxOf(body.width, end + icon.width), maxOf(body.height, y + icon.height)) {
            body.place(0, 0)
            icon.place(end, y.coerceAtLeast(0))
        }
    }
}
