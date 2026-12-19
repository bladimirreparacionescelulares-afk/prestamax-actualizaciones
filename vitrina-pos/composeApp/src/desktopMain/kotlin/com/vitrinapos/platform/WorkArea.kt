package com.vitrinapos.platform

import java.awt.Frame
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/**
 * La ventana nunca debe quedar por debajo de la barra de tareas de Windows (ni del Dock de la Mac): en algunas
 * computadoras la ventana maximizada o la de 1280 × 820 en una pantalla chica pasaba por debajo y tapaba lo de abajo
 * (el botón "+" del Catálogo, la tarjeta del usuario, botones de guardar). Fuera de pantalla completa (F11) se ajusta
 * al área útil de la pantalla donde está.
 */
object WorkArea {
    /** El área útil de la pantalla de la ventana: la pantalla menos la barra de tareas o el Dock. */
    fun of(w: Window): Rectangle? {
        val gc = w.graphicsConfiguration ?: return null
        val b = gc.bounds
        val i = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(gc) }.getOrNull() ?: return b
        return Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
    }

    /** Margen que se tolera: Windows deja unos píxeles de borde invisible fuera del área en una ventana maximizada. */
    private const val SLACK = 16

    /**
     * Dónde debe quedar la ventana [r] para caber en [area], o null si ya cabe. [maximized]: la ventana maximizada que
     * se pasa de la barra de tareas queda exactamente del tamaño del área. [move]: también se acomoda la posición
     * (al abrir); al cambiar de tamaño solo se achica, para no pelear con quien arrastra la ventana.
     */
    fun target(r: Rectangle, area: Rectangle, maximized: Boolean, move: Boolean): Rectangle? {
        if (area.width <= 0 || area.height <= 0) return null
        if (maximized) {
            val over = r.y + r.height > area.y + area.height + SLACK || r.x + r.width > area.x + area.width + SLACK ||
                r.y < area.y - SLACK || r.x < area.x - SLACK
            return if (over) Rectangle(area) else null
        }
        val w = minOf(r.width, area.width)
        val h = minOf(r.height, area.height)
        val x = if (move) r.x.coerceIn(area.x, area.x + area.width - w) else r.x
        val y = if (move) r.y.coerceIn(area.y, area.y + area.height - h) else r.y
        val out = Rectangle(x, y, w, h)
        return if (out == r) null else out
    }

    /** Ajusta la ventana ahora (fuera de pantalla completa). */
    fun fit(w: Window, move: Boolean, isFull: () -> Boolean) {
        if (isFull()) return
        val area = of(w) ?: return
        val f = w as? Frame
        val maximized = f != null && (f.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
        val t = target(w.bounds, area, maximized, move) ?: return
        if (maximized) {
            // Se deja "normal" con el tamaño exacto del área útil: se ve igual que maximizada, sin pasar por debajo.
            f!!.extendedState = Frame.NORMAL
        }
        w.bounds = t
    }

    /** Vigila la ventana: al abrirla, al cambiar de tamaño y al maximizarla. */
    fun keepInside(w: Window, isFull: () -> Boolean) {
        val timer = javax.swing.Timer(300) { fit(w, move = false, isFull = isFull) }.apply { isRepeats = false }
        w.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) { timer.restart() }
        })
        w.addWindowStateListener { timer.restart() }
        javax.swing.Timer(600) { fit(w, move = true, isFull = isFull) }.apply { isRepeats = false; start() }
    }
}
