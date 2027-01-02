package com.vitrinapos.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.ui.theme.AppTheme

/**
 * Lo que el sistema pone encima de la hoja: la barra de estado arriba, la barra de gestos (o los botones) abajo y el
 * teclado. En el celular salen de Android; en la computadora son cero. Las pruebas ponen otros para simular un teléfono.
 */
class SheetInsets(val top: WindowInsets, val nav: WindowInsets, val ime: WindowInsets)

/** null = los del sistema. */
val LocalSheetInsets = staticCompositionLocalOf<SheetInsets?> { null }

@Composable
internal fun sheetInsets(): SheetInsets = LocalSheetInsets.current
    ?: SheetInsets(WindowInsets.statusBars, WindowInsets.navigationBars.union(WindowInsets(bottom = activityNavBottom())), WindowInsets.ime)

/**
 * La barra de gestos (o de botones) medida en la ventana de la app, no en la de la hoja: en algunos celulares la ventana de
 * la hoja la da en cero y los botones quedaban debajo de la barra. En la computadora, cero.
 */
@Composable
internal expect fun activityNavBottom(): Dp

/** Lo mínimo que queda debajo del último botón de una hoja (aparte de la barra de gestos). */
val SheetBottomGap = 20.dp

/**
 * Cómo se abre la ventana de [AdaptiveSheet]. En Android la ventana va de borde a borde (detrás de las barras del
 * sistema) para que la hoja sepa cuánto tapan y se corra hacia arriba; en la computadora, como siempre.
 */
internal expect fun sheetDialogProperties(): DialogProperties

/** Dentro de la ventana: en Android la pega abajo y la deja del tamaño de la pantalla (y que el teclado no la empuje). */
@Composable
internal expect fun SheetWindowSetup()

/**
 * Una hoja que sube desde abajo, con la misma ventana que [AdaptiveSheet]: en Android de borde a borde, así que respeta
 * la barra de estado, la barra de gestos y el teclado (el fondo pasa por debajo de la barra de gestos, lo de adentro no,
 * y con el teclado abierto la hoja entera queda encima de él). Como mucho el 90 % del alto.
 *
 * Lo de [content] se desliza si no cabe; lo de [footer] (el botón principal) queda fijo abajo y siempre se ve completo.
 * Con [centerWhenWide], en una pantalla ancha (computadora, tableta) es una ventana al centro de [wideWidth] de ancho;
 * si no, también ahí es una hoja de abajo de ese ancho como mucho.
 *
 * [phoneHeight] / [wideHeight]: alto fijo (una parte del alto disponible) en vez de "lo que mida, hasta el 90 %".
 */
@Composable
fun SheetDialog(
    onDismiss: () -> Unit,
    centerWhenWide: Boolean = false,
    wideWidth: Dp = 600.dp,
    corner: Dp = 26.dp,
    handle: Boolean = true,
    scroll: Boolean = true,
    spacing: Dp = 10.dp,
    padding: PaddingValues = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
    phoneHeight: Float? = null,
    wideHeight: Float? = null,
    dismissOutside: Boolean = true,
    tag: String? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.(phone: Boolean) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = sheetDialogProperties()) {
        val keys = androidx.compose.runtime.remember { DialogKeys() }
        androidx.compose.runtime.CompositionLocalProvider(LocalDialogKeys provides keys) {
        SheetWindowSetup()
        val insets = sheetInsets()
        BoxWithConstraints(
            // Enter hace lo del botón principal del pie ([EnterButton]) y Esc cierra.
            Modifier.fillMaxSize().dialogKeys(keys, onDismiss)
                .then(if (dismissOutside) Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } } else Modifier)
                .windowInsetsPadding(insets.top.only(WindowInsetsSides.Top).union(insets.ime.only(WindowInsetsSides.Bottom))),
        ) {
            val phone = maxWidth < 600.dp
            val bottom = phone || !centerWhenWide
            val fixed = if (phone) phoneHeight else wideHeight
            val box = if (bottom) Modifier.align(Alignment.BottomCenter).widthIn(max = wideWidth).fillMaxWidth()
            else Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = wideWidth).fillMaxWidth()
            val height = when {
                fixed != null -> Modifier.height(maxHeight * fixed)
                bottom -> Modifier.heightIn(max = maxHeight * 0.9f)
                else -> Modifier.heightIn(max = maxHeight - 48.dp)
            }
            val shape = if (bottom) RoundedCornerShape(topStart = corner, topEnd = corner) else RoundedCornerShape(corner)
            val dir = LocalLayoutDirection.current
            val start = padding.calculateStartPadding(dir)
            val end = padding.calculateEndPadding(dir)
            Column(
                box.then(height).clip(shape).background(MaterialTheme.colorScheme.surface)
                    // Tocar dentro no cierra (sin volverlo un botón: lo de adentro se sigue leyendo por separado).
                    .pointerInput(Unit) { detectTapGestures { } }
                    .let { m -> tag?.let { m.testTag(it) } ?: m }
                    // La barra de gestos: el fondo pasa por debajo, lo de adentro no (con el teclado abierto ya se
                    // descontó arriba, así que aquí no suma).
                    .then(if (bottom) Modifier.windowInsetsPadding(insets.nav.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)) else Modifier),
            ) {
                val state = rememberScrollState()
                Column(
                    Modifier.weight(1f, fill = fixed != null).then(if (scroll) Modifier.touchVerticalScroll(state) else Modifier)
                        .let { m -> tag?.let { m.testTag("$it-cuerpo") } ?: m }
                        .padding(start = start, end = end, top = padding.calculateTopPadding(), bottom = if (footer != null) 0.dp else padding.calculateBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    if (handle && bottom) Box(Modifier.align(Alignment.CenterHorizontally).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                    content(phone)
                }
                if (footer != null) {
                    // Una rayita cuando hay más arriba o abajo: se nota que lo de arriba se desliza y el botón se queda.
                    val more = scroll && (state.canScrollForward || state.canScrollBackward)
                    Box(Modifier.fillMaxWidth().padding(top = if (more) 0.dp else spacing).height(1.dp)
                        .background(if (more) AppTheme.extra.line else Color.Transparent))
                    Column(
                        Modifier.fillMaxWidth().padding(start = start, end = end, top = if (more) spacing else 0.dp, bottom = padding.calculateBottomPadding())
                            .let { m -> tag?.let { m.testTag("$it-pie") } ?: m },
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) { footer() }
                }
            }
        }
        }
    }
}
