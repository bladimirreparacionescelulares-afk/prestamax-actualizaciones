package com.vitrinapos.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

/**
 * Algo que se acerca y se mueve con los dedos o el ratón: las hojas del visor de PDF y la foto del visor de fotos.
 * Los gestos son los mismos en los dos ([zoomGestures]).
 */
interface Zoomable {
    val scale: Float
    /** Acerca o aleja manteniendo quieto el punto [focus] de la pantalla. */
    fun zoomAt(focus: Offset, factor: Float)
    fun pan(d: Offset)
    /** Vuelve a ajustar (sin acercar). */
    fun fit()
}

/**
 * Pellizcar o Ctrl + rueda para acercar, arrastrar para moverse y doble toque (o doble clic) para acercar ahí o volver a
 * ajustar. [wheelZooms]: la rueda sola también acerca (la foto); si no, mueve (las hojas del PDF).
 * [onSwipe]: sin acercar, deslizar a un lado pasa a la foto de al lado (-1 la de antes, +1 la siguiente).
 */
fun Modifier.zoomGestures(z: Zoomable, wheelZooms: Boolean = false, swipeThresholdPx: Float = 120f, onSwipe: ((Int) -> Unit)? = null): Modifier = this
    .pointerInput(z, onSwipe) {
        if (onSwipe == null) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                if (zoom != 1f) z.zoomAt(centroid, zoom)
                z.pan(pan)
            }
        } else {
            // Como detectTransformGestures, pero sin acercar el arrastre de lado no mueve: pasa de foto al soltar.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var swipe = 0f
                var travel = 0f
                var moved = false
                do {
                    val e = awaitPointerEvent()
                    val zoom = e.calculateZoom()
                    val pan = e.calculatePan()
                    val pressed = e.changes.count { it.pressed }
                    travel += abs(pan.x) + abs(pan.y)
                    if (!moved && (travel > viewConfiguration.touchSlop || zoom != 1f)) moved = true
                    if (moved) {
                        if (pressed > 1 || z.scale > 1.01f) {
                            if (zoom != 1f) z.zoomAt(e.calculateCentroid(), zoom)
                            z.pan(pan)
                        } else swipe += pan.x
                        e.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (e.changes.any { it.pressed })
                if (z.scale <= 1.01f && abs(swipe) > swipeThresholdPx) onSwipe(if (swipe < 0) 1 else -1)
            }
        }
    }
    .pointerInput(z) {
        detectTapGestures(onDoubleTap = { p -> if (z.scale > 1.01f) z.fit() else z.zoomAt(p, 2.5f) })
    }
    .pointerInput(z, wheelZooms) {
        // Rueda del ratón: con Ctrl (o siempre, en la foto) acerca o aleja donde está el puntero; si no, mueve.
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type != PointerEventType.Scroll) continue
                val change = e.changes.firstOrNull() ?: continue
                val d = change.scrollDelta
                if (wheelZooms || e.keyboardModifiers.isCtrlPressed || e.keyboardModifiers.isMetaPressed) z.zoomAt(change.position, if (d.y < 0) 1.15f else 1 / 1.15f)
                else z.pan(Offset(-d.x * 60f, -d.y * 60f))
                change.consume()
            }
        }
    }

/**
 * Una sola cosa que llena el cuadro (la foto, ajustada): se acerca hasta [maxZoom] veces y no se sale del cuadro.
 */
class ZoomPanState(private val maxZoom: Float = 5f) : Zoomable {
    override var scale by mutableStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var viewport by mutableStateOf(IntSize.Zero)

    fun clamp(o: Offset, s: Float): Offset {
        val w = viewport.width * s
        val h = viewport.height * s
        val x = if (w <= viewport.width) (viewport.width - w) / 2 else o.x.coerceIn(viewport.width - w, 0f)
        val y = if (h <= viewport.height) (viewport.height - h) / 2 else o.y.coerceIn(viewport.height - h, 0f)
        return Offset(x, y)
    }

    override fun zoomAt(focus: Offset, factor: Float) {
        val s = (scale * factor).coerceIn(1f, maxZoom)
        val o = (offset - focus) * (s / scale) + focus
        scale = s
        offset = clamp(o, s)
    }

    fun zoomBy(factor: Float) = zoomAt(Offset(viewport.width / 2f, viewport.height / 2f), factor)
    override fun pan(d: Offset) { offset = clamp(offset + d, scale) }
    override fun fit() { scale = 1f; offset = Offset.Zero }
}
