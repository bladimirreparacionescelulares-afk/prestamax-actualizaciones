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

    /**
     * Báscula que escribe como teclado: recibe primero cada ráfaga (aunque sea corta, "1.250") y dice si era un peso.
     * Null = no hay báscula así.
     */
    var weight: ((String) -> Boolean)? = null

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
        if (fast && code.length >= 3 && weight?.let { runCatching { it(code) }.getOrDefault(false) } == true) return true
        if (!fast || code.length < MIN_LENGTH) return false
        return listeners.asReversed().any { runCatching { it(code) }.getOrDefault(false) }
    }

    /** Para las pruebas. */
    fun reset() { buffer.clear(); lastAt = 0L; listeners.clear(); weight = null }
}

/**
 * Teclas de función de la computadora y de las tabletas con teclado (F8, F9, F10, F12): las recibe la pantalla que está a
 * la vista (Vender). La ventana (o la actividad en Android) las manda aquí antes que a nada. No escriben letras, así que el
 * lector de códigos ([ScanWedge]) no las ve.
 */
object FunctionKeys {
    /** Las que se usan: F8 escribir peso, F9 tara, F10 cero y F12 cobrar. */
    val used = setOf(8, 9, 10, 12)

    /** La tecla de Android (KeyEvent.KEYCODE_F1 = 131 … KEYCODE_F12 = 142) como número de F; 0 si no es una de las que se usan. */
    fun fromAndroid(keyCode: Int): Int = (keyCode - 130).takeIf { keyCode in 131..142 && it in used } ?: 0

    private val handlers = mutableListOf<(Int) -> Boolean>()

    fun listen(onKey: (Int) -> Boolean): () -> Unit {
        handlers += onKey
        return { handlers -= onKey }
    }

    /** Se presionó F[n]: true si alguien la usó. */
    fun press(n: Int): Boolean = handlers.asReversed().any { runCatching { it(n) }.getOrDefault(false) }
}
