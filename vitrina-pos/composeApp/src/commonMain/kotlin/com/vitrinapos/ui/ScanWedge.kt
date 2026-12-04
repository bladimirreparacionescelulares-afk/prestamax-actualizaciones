package com.vitrinapos.ui

/**
 * Lector de códigos USB o Bluetooth: escribe como un teclado, pero muy rápido y termina con Enter.
 * Aquí se reconocen esas ráfagas en cualquier pantalla, sin tocar "Escanear": si una pantalla está escuchando
 * y el código es suyo (por ejemplo el ticket de un turno del lavadero), lo recibe.
 *
 * Una persona escribe con más de [GAP_MS] entre teclas; un lector, con unos pocos milisegundos.
 */
object ScanWedge {
    const val GAP_MS = 60L
    const val MIN_LENGTH = 6

    private val buffer = StringBuilder()
    private var lastAt = 0L
    private val listeners = mutableListOf<(String) -> Boolean>()

    /** Escucha los códigos (el último en llegar tiene prioridad). Devuelve con qué dejar de escuchar. */
    fun listen(onCode: (String) -> Boolean): () -> Unit {
        listeners += onCode
        return { listeners -= onCode }
    }

    /** Una letra escrita en [at] (milisegundos). */
    fun char(c: Char, at: Long) {
        if (c.isISOControl()) return
        if (at - lastAt > GAP_MS) buffer.clear()
        lastAt = at
        if (buffer.length < 64) buffer.append(c)
    }

    /** Se presionó Enter en [at]: true si era un código leído por el lector y alguien lo recibió (el Enter ya no hace nada más). */
    fun enter(at: Long): Boolean {
        val code = buffer.toString().trim()
        val fast = at - lastAt <= GAP_MS * 2
        buffer.clear()
        if (!fast || code.length < MIN_LENGTH) return false
        return listeners.asReversed().any { runCatching { it(code) }.getOrDefault(false) }
    }

    /** Para las pruebas. */
    fun reset() { buffer.clear(); lastAt = 0L; listeners.clear() }
}
