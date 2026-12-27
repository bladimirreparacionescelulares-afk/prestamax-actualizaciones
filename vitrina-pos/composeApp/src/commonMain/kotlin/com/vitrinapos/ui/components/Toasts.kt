package com.vitrinapos.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import com.vitrinapos.ui.theme.AppTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** Qué clase de aviso es: va en verde (2 s), en rojo (4 s) o con su botón ("Deshacer", 5 s). */
enum class ToastKind(val ms: Long) { SUCCESS(2_000), ERROR(4_000), ACTION(5_000) }

/** Un aviso con su clase. Se muestra en [ToastHost], arriba y al centro. */
class ToastVisuals(
    override val message: String,
    val kind: ToastKind,
    override val actionLabel: String? = null,
) : SnackbarVisuals {
    override val withDismissAction: Boolean get() = false
    override val duration: SnackbarDuration get() = SnackbarDuration.Indefinite
}

object Toasts {
    private val errorStarts = listOf(
        "no ", "error", "falta", "solo quedan", "solo hay", "primero ", "termina primero", "pon el ", "pon la ", "ponle ", "escribe ",
        "esto necesita", "ya existe", "ya hay ", "necesitas ", "debes ", "revisa ", "sin permiso", "inválid", "ese archivo no", "el archivo no",
    )
    private val errorParts = listOf(
        "no se pudo", "no hay existencias", ": solo hay", "no alcanza", "no tiene permiso", "no tienes permiso", "no se encontró", "no es válid",
        "no se puede", "falló", "no respondió", "sin conexión",
    )

    /** La clase del aviso según lo que dice (los que no dicen la clase): "No se pudo…", "No hay…", "Falta…" son errores. */
    fun kindOf(msg: String): ToastKind {
        val m = msg.trim().lowercase()
        return if (errorStarts.any { m.startsWith(it) } || errorParts.any { it in m }) ToastKind.ERROR else ToastKind.SUCCESS
    }
}

/**
 * Los avisos: una pastilla pequeña arriba y al centro (debajo de la barra de estado y de la barra de arriba de la
 * pantalla). No tapa la barra de abajo ni "Cobrar", no oscurece nada y lo de alrededor se sigue tocando; se quita sola
 * o deslizándola hacia arriba o de lado.
 */
@Composable
fun ToastHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data -> ToastPill(data) }
}

@Composable
private fun ToastPill(data: SnackbarData) {
    val v = data.visuals
    val kind = (v as? ToastVisuals)?.kind ?: if (v.actionLabel != null) ToastKind.ACTION else Toasts.kindOf(v.message)
    val (bg, fg) = when (kind) {
        // Verde claro con letra verde: se ve igual en el tema claro y en el oscuro.
        ToastKind.SUCCESS -> Color(0xFFE0F3ED) to Color(0xFF0A5E4E)
        ToastKind.ERROR -> Color(0xFFC2412D) to Color.White
        ToastKind.ACTION -> MaterialTheme.colorScheme.inverseSurface to MaterialTheme.colorScheme.inverseOnSurface
    }
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    val dy = remember { Animatable(0f) }
    val w = remember { floatArrayOf(1f) }
    Surface(
        shape = RoundedCornerShape(99.dp), color = bg, contentColor = fg, shadowElevation = 6.dp,
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp)
            .offset { IntOffset(dx.value.roundToInt(), dy.value.coerceAtMost(0f).roundToInt()) }
            .alpha((1f - abs(dx.value) / (w[0] * 1.2f) - abs(dy.value.coerceAtMost(0f)) / 120f).coerceIn(0f, 1f))
            .onSizeChanged { w[0] = it.width.toFloat().coerceAtLeast(1f) }
            // Deslizar hacia arriba o de lado la quita.
            .pointerInput(data) {
                detectDragGestures(
                    onDragEnd = {
                        if (abs(dx.value) > w[0] * 0.3f || dy.value < -36.dp.toPx()) data.dismiss()
                        else scope.launch { launch { dx.animateTo(0f) }; dy.animateTo(0f) }
                    },
                    onDragCancel = { scope.launch { launch { dx.animateTo(0f) }; dy.animateTo(0f) } },
                ) { change, drag ->
                    change.consume()
                    scope.launch { dx.snapTo(dx.value + drag.x); dy.snapTo(dy.value + drag.y) }
                }
            }
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .testTag(
                when (kind) { ToastKind.SUCCESS -> "aviso"; ToastKind.ERROR -> "aviso-error"; ToastKind.ACTION -> "aviso-accion" },
            ),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = if (v.actionLabel != null) 6.dp else 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                // Un aviso que ya trae su marca ("✅ Vitrina POS se actualizó…") no lleva otra.
                (if (v.message.startsWith("✅")) "" else when (kind) { ToastKind.SUCCESS -> "✓ "; ToastKind.ERROR -> "! "; ToastKind.ACTION -> "" }) + v.message,
                fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false),
            )
            v.actionLabel?.let { label ->
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = { data.performAction() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }
}

/**
 * "Guardando…": una pastilla chiquita y neutra arriba al centro, debajo del aviso que haya (va en la misma columna que
 * [ToastHost]). Sale solo si guardar en la nube tarda más de [delayMs] (lo rápido nunca parpadea) y, una vez a la vista,
 * se queda un momento para que no titile. No recibe toques: lo de debajo se sigue tocando, y nunca tapa "Cobrar".
 */
@Composable
fun SavingPill(working: kotlinx.coroutines.flow.StateFlow<Int>, delayMs: Long = SAVING_DELAY_MS) {
    val n by working.collectAsState()
    val busy = n > 0
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) { if (!show) { kotlinx.coroutines.delay(delayMs); show = true } }
        else if (show) { kotlinx.coroutines.delay(400); show = false }
    }
    AnimatedVisibility(show, enter = fadeIn(tween(150)), exit = fadeOut(tween(200))) {
        val ex = AppTheme.extra
        // Sin Surface ni nada que se pueda tocar: así no se queda con los toques.
        Row(
            Modifier.padding(top = 6.dp).shadow(3.dp, RoundedCornerShape(99.dp)).clip(RoundedCornerShape(99.dp))
                .background(MaterialTheme.colorScheme.surface).border(1.dp, ex.line, RoundedCornerShape(99.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.testTag("guardando"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp, color = ex.muted)
            Spacer(Modifier.width(7.dp))
            Text("Guardando…", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ex.muted)
        }
    }
}

/** Lo que tiene que tardar algo en guardarse para que salga "Guardando…". */
const val SAVING_DELAY_MS = 600L
