package com.vitrinapos.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.window.DialogProperties

/**
 * Lo que el sistema pone encima de la hoja: la barra de estado arriba, la barra de gestos (o los botones) abajo y el
 * teclado. En el celular salen de Android; en la computadora son cero. Las pruebas ponen otros para simular un teléfono.
 */
class SheetInsets(val top: WindowInsets, val nav: WindowInsets, val ime: WindowInsets)

/** null = los del sistema. */
val LocalSheetInsets = staticCompositionLocalOf<SheetInsets?> { null }

@Composable
internal fun sheetInsets(): SheetInsets = LocalSheetInsets.current ?: SheetInsets(WindowInsets.statusBars, WindowInsets.navigationBars, WindowInsets.ime)

/**
 * Cómo se abre la ventana de [AdaptiveSheet]. En Android la ventana va de borde a borde (detrás de las barras del
 * sistema) para que la hoja sepa cuánto tapan y se corra hacia arriba; en la computadora, como siempre.
 */
internal expect fun sheetDialogProperties(): DialogProperties

/** Dentro de la ventana: en Android la pega abajo y la deja del tamaño de la pantalla (y que el teclado no la empuje). */
@Composable
internal expect fun SheetWindowSetup()
