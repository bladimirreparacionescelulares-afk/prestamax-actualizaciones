package com.vitrinapos.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged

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
        // 256: el QR del recibo del taller lleva el enlace completo de la orden (unas 75 letras); con 64 se cortaba y no se encontraba.
        if (buffer.length < 256) buffer.append(c)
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
 * Si hay un campo de texto con el cursor (el nombre del cliente, la nota…). Vender toma lo que escribe el lector de códigos
 * en cualquier parte, pero nunca si la persona está escribiendo en otro campo: eso es de ese campo.
 */
object TypingFocus {
    private val tokens = HashSet<Any>()
    /** Cuántos campos tienen el cursor (0 o 1; se ve en la pantalla: "Listo para escanear"). */
    var count by mutableIntStateOf(0)
        private set

    val active: Boolean get() = count > 0

    @Synchronized fun got(token: Any) { if (tokens.add(token)) count = tokens.size }
    @Synchronized fun lost(token: Any) { if (tokens.remove(token)) count = tokens.size }
    /** Para las pruebas. */
    @Synchronized fun reset() { tokens.clear(); count = 0 }
}

/** Marca un campo de texto: mientras tiene el cursor, lo que escribe el lector es suyo ([TypingFocus]). */
fun Modifier.typingField(): Modifier = composed {
    val token = remember { Any() }
    // Dentro de una ventana: Enter guarda desde este campo ([com.vitrinapos.ui.components.DialogKeys]).
    val keys = com.vitrinapos.ui.components.LocalDialogKeys.current
    DisposableEffect(token, keys) { onDispose { TypingFocus.lost(token); keys?.typing?.remove(token) } }
    onFocusChanged {
        if (it.isFocused) { TypingFocus.got(token); keys?.typing?.add(token) } else { TypingFocus.lost(token); keys?.typing?.remove(token) }
    }
}

/**
 * Teclas de función de la computadora y de las tabletas con teclado (F7, F8, F9, F10, F12): las recibe la pantalla que está a
 * la vista (Vender). La ventana (o la actividad en Android) las manda aquí antes que a nada. No escriben letras, así que el
 * lector de códigos ([ScanWedge]) no las ve.
 */
object FunctionKeys {
    /** Las que se usan: F7 escribir peso, F8 poner en espera, F9 tara, F10 cero y F12 cobrar. */
    val used = setOf(7, 8, 9, 10, 12)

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
