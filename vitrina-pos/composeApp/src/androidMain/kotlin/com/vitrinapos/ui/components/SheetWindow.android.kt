package com.vitrinapos.ui.components

import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Sin [DialogProperties.decorFitsSystemWindows] la ventana se comía las barras: la hoja no se enteraba de la barra de
 * gestos y además Compose la medía con el alto de toda la pantalla (Android 15), así que "Agregar" quedaba cortado abajo.
 */
internal actual fun sheetDialogProperties(): DialogProperties =
    DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@Composable
internal actual fun SheetWindowSetup() {
    val view = LocalView.current
    SideEffect {
        val provider = view.parent as? DialogWindowProvider ?: return@SideEffect
        val window = provider.window
        // La ventana ocupa toda la pantalla (también detrás de la barra de estado y la de gestos) …
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val a = window.attributes
            if (a.fitInsetsTypes != 0) { a.fitInsetsTypes = 0; window.attributes = a }
        }
        // … el teclado no la empuja: la hoja se sube sola con su espacio (imePadding) …
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // … y lo de adentro va pegado abajo (si Android lo mide más bajito que la ventana, no queda un hueco abajo).
        (provider as? android.view.View)?.let { v ->
            val bottom = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            (v.layoutParams as? FrameLayout.LayoutParams)?.takeIf { it.gravity != bottom }?.let { it.gravity = bottom; v.layoutParams = it }
        }
    }
}

/** La barra de gestos de la ventana de la actividad (la de la hoja a veces la da en cero). */
@Composable
internal actual fun activityNavBottom(): androidx.compose.ui.unit.Dp {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val activity = androidx.compose.runtime.remember(ctx) {
        generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
    }
    val px = activity?.window?.decorView?.rootWindowInsets?.let { wi ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wi.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
        else @Suppress("DEPRECATION") wi.systemWindowInsetBottom
    } ?: 0
    return with(density) { px.toDp() }
}
