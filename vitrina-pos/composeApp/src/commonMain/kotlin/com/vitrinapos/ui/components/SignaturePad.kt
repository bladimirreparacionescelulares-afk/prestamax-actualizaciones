package com.vitrinapos.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.data.Signature
import com.vitrinapos.ui.theme.AppTheme

/** Tinta de las firmas (azul oscuro, como un bolígrafo). */
val SignatureInk = Color(0xFF1B2A6B)

/**
 * Ventana para firmar con el dedo, un lápiz o el mouse. [landscape]: en el celular la pantalla se pone de lado.
 * [onSave] recibe los trazos (ver [Signature]).
 */
@Composable
fun SignatureDialog(title: String, subtitle: String, landscape: Boolean, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // Se decide al abrir: al ponerse de lado la pantalla cambia de ancho y no debe volver a decidirse (si no, gira sin parar).
    val lock = remember { landscape }
    if (lock) com.vitrinapos.platform.LockLandscape()
    val strokes = remember { mutableStateListOf<List<Signature.Pt>>() }
    val current = remember { mutableStateListOf<Signature.Pt>() }
    var padWidth by remember { mutableStateOf(0f) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // En la tableta y la PC, una ventana en el centro; en el celular, toda la pantalla.
            val big = maxWidth >= 700.dp && maxHeight >= 520.dp
            Surface(
                if (big) Modifier.widthIn(max = 780.dp).fillMaxWidth(0.92f) else Modifier.fillMaxSize(),
                shape = RoundedCornerShape(if (big) 20.dp else 0.dp), color = MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.padding(if (big) 20.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(subtitle, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                        }
                        OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Cancelar") }
                    }
                    Box(
                        Modifier.fillMaxWidth().then(if (big) Modifier.height(270.dp) else Modifier.weight(1f))
                            .clip(RoundedCornerShape(16.dp)).background(Color.White).border(1.dp, AppTheme.extra.line, RoundedCornerShape(16.dp))
                            .onSizeChanged { padWidth = it.width.toFloat() }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { current.clear(); current.add(Signature.Pt(it.x, it.y)) },
                                    onDrag = { change, _ -> change.consume(); current.add(Signature.Pt(change.position.x, change.position.y)) },
                                    onDragEnd = { if (current.size > 1) strokes.add(current.toList()); current.clear() },
                                    onDragCancel = { if (current.size > 1) strokes.add(current.toList()); current.clear() },
                                )
                            },
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            // La línea para firmar.
                            val y = size.height - 64.dp.toPx()
                            val pad = 36.dp.toPx()
                            drawLine(Color(0xFFC7CFCC), Offset(pad, y), Offset(size.width - pad, y), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                            val xs = 9.dp.toPx(); val xy = y - 14.dp.toPx()
                            drawLine(Color(0xFFC7CFCC), Offset(pad, xy - xs), Offset(pad + 2 * xs, xy + xs), 3.dp.toPx())
                            drawLine(Color(0xFFC7CFCC), Offset(pad, xy + xs), Offset(pad + 2 * xs, xy - xs), 3.dp.toPx())
                            for (s in strokes + listOf(current.toList())) {
                                if (s.size < 2) continue
                                val path = Path().apply { moveTo(s[0].x, s[0].y); for (i in 1 until s.size) lineTo(s[i].x, s[i].y) }
                                drawPath(path, SignatureInk, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                        Text(if (lock) "Firme con el dedo sobre la línea" else "Firme sobre la línea", fontSize = 13.sp, color = AppTheme.extra.muted,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { strokes.clear(); current.clear() }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Borrar") }
                        Button(onClick = { onSave(Signature.encode(strokes.toList(), padWidth)) }, Modifier.weight(1.8f).height(48.dp), shape = RoundedCornerShape(12.dp),
                            enabled = strokes.sumOf { it.size } >= 6) { Text("✓ Listo, guardar la firma", maxLines = 1) }
                    }
                }
            }
        }
    }
}

/** Una firma guardada, dibujada en pequeño (en la tarjeta de firmas). */
@Composable
fun SignatureView(strokes: String, modifier: Modifier) {
    Canvas(modifier) {
        val pad = 4.dp.toPx()
        for (s in Signature.fit(strokes, pad, pad, size.width - 2 * pad, size.height - 2 * pad)) {
            if (s.size < 2) continue
            val path = Path().apply { moveTo(s[0].x, s[0].y); for (i in 1 until s.size) lineTo(s[i].x, s[i].y) }
            drawPath(path, SignatureInk, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
