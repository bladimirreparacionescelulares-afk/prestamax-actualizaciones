package com.vitrinapos.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Deslizar con el dedo en las computadoras con pantalla táctil (Windows).
 *
 * En la computadora el toque llega como si fuera el mouse (Windows lo convierte y Compose Desktop 1.7 lo entrega siempre
 * como mouse, con el botón izquierdo), y las listas de Compose no se mueven arrastrando con el mouse: solo con la rueda.
 * En el celular y la tableta el toque llega como toque y ya se desliza solo.
 *
 * Con esto encendido, arrastrar con el botón izquierdo (o el dedo) dentro de una lista la mueve, con impulso al soltar.
 * Un toque corto sigue siendo un toque (hay que moverse un poco antes de que cuente como arrastre), y lo que ya usa el
 * arrastre se queda con él: escribir o seleccionar en un campo, la firma, los deslizadores.
 */
object TouchScroll {
    /** Lo pone la app según "Pantalla táctil" (Configuración → Más): Automático, Sí o No. */
    var enabled by mutableStateOf(false)

    /** Automático: si este equipo tiene pantalla táctil. */
    fun resolve(mode: String, hasTouchScreen: Boolean): Boolean = when (mode) {
        MODE_ON -> true
        MODE_OFF -> false
        else -> hasTouchScreen
    }

    const val MODE_AUTO = "AUTO"
    const val MODE_ON = "ON"
    const val MODE_OFF = "OFF"
}

/**
 * Arrastrar para deslizar [state] (el de la lista o el del verticalScroll) cuando el toque llega como mouse. Va por
 * FUERA del scroll (antes de verticalScroll en la cadena o en el modifier de la LazyColumn): así ve el toque donde está y
 * no donde quedó el contenido. Lo de adentro (botones, campos, firma) recibe el toque primero.
 */
fun Modifier.dragScroll(state: ScrollableState, orientation: Orientation, reverse: Boolean = false, enabled: Boolean = true): Modifier = composed {
    if (!enabled || !TouchScroll.enabled) return@composed this
    val scope = rememberCoroutineScope()
    val fling by rememberUpdatedState(ScrollableDefaults.flingBehavior())
    val vertical = orientation == Orientation.Vertical
    fun Offset.main() = if (vertical) y else x
    fun Offset.cross() = if (vertical) x else y
    pointerInput(state, orientation, reverse) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // El toque de verdad (Android, o Compose que algún día lo entregue como toque) ya lo desliza la lista.
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            if (state.isScrollInProgress) scope.launch { state.stopScroll() }
            val slop = viewConfiguration.touchSlop
            val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            var main = 0f
            var cross = 0f
            var dragging = false
            while (true) {
                val event = awaitPointerEvent()
                val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                if (ch.changedToUpIgnoreConsumed() || !ch.pressed) {
                    if (dragging) {
                        ch.consume()
                        tracker.addPosition(ch.uptimeMillis, ch.position)
                        val v = tracker.calculateVelocity().let { if (vertical) it.y else it.x }
                        val speed = if (reverse) v else -v
                        if (abs(speed) > 1f) scope.launch { state.scroll { with(fling) { performFling(speed) } } }
                    }
                    break
                }
                val d = ch.positionChangeIgnoreConsumed()
                tracker.addPosition(ch.uptimeMillis, ch.position)
                if (!dragging) {
                    // Lo de adentro ya lo usó (seleccionar texto, firmar, un deslizador, otra lista): es suyo.
                    if (ch.isConsumed) break
                    main += d.main()
                    cross += d.cross()
                    if (abs(main) > slop && abs(main) >= abs(cross)) {
                        dragging = true
                        ch.consume()
                        // Lo que pasó de la tolerancia ya mueve la lista (sin salto).
                        val extra = main - (if (main > 0) slop else -slop)
                        state.dispatchRawDelta(if (reverse) extra else -extra)
                    } else if (abs(cross) > slop) break // va para el otro lado: es de otra lista (o de nadie)
                } else {
                    ch.consume()
                    val m = d.main()
                    if (m != 0f) state.dispatchRawDelta(if (reverse) m else -m)
                }
            }
        }
    }
}

/** verticalScroll que además se desliza arrastrando con el dedo en la computadora táctil ([dragScroll]). */
fun Modifier.touchVerticalScroll(
    state: ScrollState,
    enabled: Boolean = true,
    flingBehavior: FlingBehavior? = null,
    reverseScrolling: Boolean = false,
): Modifier = dragScroll(state, Orientation.Vertical, reverseScrolling, enabled)
    .verticalScroll(state, enabled, flingBehavior, reverseScrolling)

/** horizontalScroll que además se desliza arrastrando con el dedo en la computadora táctil ([dragScroll]). */
fun Modifier.touchHorizontalScroll(
    state: ScrollState,
    enabled: Boolean = true,
    flingBehavior: FlingBehavior? = null,
    reverseScrolling: Boolean = false,
): Modifier = dragScroll(state, Orientation.Horizontal, reverseScrolling, enabled)
    .horizontalScroll(state, enabled, flingBehavior, reverseScrolling)

/** LazyColumn que además se desliza arrastrando con el dedo en la computadora táctil ([dragScroll]). Mismos parámetros. */
@Composable
fun TouchLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    verticalArrangement: Arrangement.Vertical = if (!reverseLayout) Arrangement.Top else Arrangement.Bottom,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior(),
    userScrollEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) = androidx.compose.foundation.lazy.LazyColumn(
    modifier.dragScroll(state, Orientation.Vertical, reverseLayout, userScrollEnabled), state, contentPadding, reverseLayout,
    verticalArrangement, horizontalAlignment, flingBehavior, userScrollEnabled, content,
)

/** LazyRow que además se desliza arrastrando con el dedo en la computadora táctil ([dragScroll]). Mismos parámetros. */
@Composable
fun TouchLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    horizontalArrangement: Arrangement.Horizontal = if (!reverseLayout) Arrangement.Start else Arrangement.End,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior(),
    userScrollEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) = androidx.compose.foundation.lazy.LazyRow(
    modifier.dragScroll(state, Orientation.Horizontal, reverseLayout, userScrollEnabled), state, contentPadding, reverseLayout,
    horizontalArrangement, verticalAlignment, flingBehavior, userScrollEnabled, content,
)

/** LazyVerticalGrid que además se desliza arrastrando con el dedo en la computadora táctil ([dragScroll]). Mismos parámetros. */
@Composable
fun TouchLazyVerticalGrid(
    columns: GridCells,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    verticalArrangement: Arrangement.Vertical = if (!reverseLayout) Arrangement.Top else Arrangement.Bottom,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior(),
    userScrollEnabled: Boolean = true,
    content: LazyGridScope.() -> Unit,
) = androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
    columns, modifier.dragScroll(state, Orientation.Vertical, reverseLayout, userScrollEnabled), state, contentPadding, reverseLayout,
    verticalArrangement, horizontalArrangement, flingBehavior, userScrollEnabled, content,
)
