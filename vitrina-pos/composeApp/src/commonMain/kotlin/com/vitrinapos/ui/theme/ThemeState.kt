package com.vitrinapos.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** El tema que está usando la app ahora mismo (para la barra de título de la ventana en Windows y Mac). */
object ThemeState {
    var dark by mutableStateOf(false)
}

object ThemeModes {
    const val SYSTEM = "SYSTEM"
    const val LIGHT = "LIGHT"
    const val DARK = "DARK"
}
