package com.vitrinapos.platform

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * El lector de códigos USB en la ventana de la computadora: cada tecla pasa por aquí antes que por la pantalla
 * ([com.vitrinapos.ui.ScanWedge]). true si el Enter era el final de un código leído y alguien lo tomó (ya no hace nada más).
 */
object DesktopWedge {
    fun key(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        // La tecla de AWT (con su letra y su hora). Ojo: nativeKeyEvent ya no es el evento de AWT (por eso el lector no se veía).
        val awt = e.awtEventOrNull
        val enter = e.key == Key.Enter || e.key == Key.NumPadEnter
        if (!enter) {
            if (awt != null && awt.keyChar != java.awt.event.KeyEvent.CHAR_UNDEFINED) com.vitrinapos.ui.ScanWedge.char(awt.keyChar, awt.`when`)
            return false
        }
        return com.vitrinapos.ui.ScanWedge.enter(awt?.`when` ?: System.currentTimeMillis())
    }
}
