package com.vitrinapos.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties

/**
 * Teclado en las ventanas que se abren encima (diálogos y hojas): **Enter** hace lo del botón principal (Guardar, Aceptar,
 * Registrar…) si está activo, igual que tocarlo; **Esc** cierra como "Cancelar". En una nota de varias líneas, Enter
 * también guarda y **Shift+Enter** baja de línea.
 *
 * El botón principal se marca usando [EnterButton] o [EnterTextButton] en vez de Button o TextButton. Las ventanas que
 * borran o anulan algo (y las que salen solas al escanear) no lo marcan: ahí Enter no hace nada y hay que tocar el botón.
 * Las pantallas completas (Nuevo producto, cliente, usuario, recibir equipo) no tienen esto: ahí Enter nunca guarda.
 */
class DialogKeys {
    internal var action: (() -> Unit)? = null
    internal var enabled = false
    /** Campos de texto de esta ventana con el cursor ([com.vitrinapos.ui.typingField]). */
    internal val typing = HashSet<Any>()
    /** La ventana misma tiene el foco (ningún campo ni botón con el cursor). */
    internal var selfFocused = false
    internal var hasFocus = false

    /** Hay un botón principal (activo o no): Enter es de la ventana y no baja de línea en las notas. */
    val hasPrimary: Boolean get() = action != null

    /** Hace lo del botón principal si está activo. true si había botón principal (aunque estuviera apagado). */
    fun enter(): Boolean {
        val a = action ?: return false
        if (enabled) a()
        return true
    }

    /** Enter con el cursor en un campo o en la ventana (no en otro botón elegido con Tab, que hace lo suyo). */
    internal val enterIsMine: Boolean get() = selfFocused || typing.isNotEmpty()
}

/** Las teclas de la ventana abierta (null fuera de una ventana). */
val LocalDialogKeys = compositionLocalOf<DialogKeys?> { null }

/** Si [e] es el Enter que guarda (sin Shift, Ctrl, Alt ni Cmd). */
fun isPlainEnter(e: KeyEvent): Boolean =
    (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed

/**
 * Pone las teclas en lo de adentro de una ventana: Enter → botón principal, Esc → [onEsc] (null = Esc no cierra, por
 * ejemplo mientras se guarda). Al abrir, si ningún campo pide el cursor, la ventana lo toma para recibir las teclas.
 */
fun Modifier.dialogKeys(keys: DialogKeys, onEsc: (() -> Unit)?): Modifier = composed {
    val focus = remember { FocusRequester() }
    val esc by rememberUpdatedState(onEsc)
    LaunchedEffect(Unit) { if (!keys.hasFocus) runCatching { focus.requestFocus() } }
    onPreviewKeyEvent { e ->
        when {
            e.key == Key.Escape -> {
                // Se toma al bajar y al soltar: así el Esc no le llega también a la pantalla de atrás.
                val f = esc
                if (f != null && e.type == KeyEventType.KeyDown) f()
                f != null
            }
            (e.key == Key.Enter || e.key == Key.NumPadEnter) && keys.hasPrimary && keys.enterIsMine -> when {
                e.type != KeyEventType.KeyDown -> isPlainEnter(e)
                isPlainEnter(e) -> { keys.enter(); true }
                // Shift+Enter: lo recibe el campo (en una nota baja de línea).
                else -> false
            }
            else -> false
        }
    }
        .onFocusChanged { keys.hasFocus = it.hasFocus; keys.selfFocused = it.isFocused }
        .focusRequester(focus)
        .focusable()
}

/**
 * Lo de adentro de un Dialog propio con las teclas de [DialogKeys]: Enter con el botón principal ([EnterButton]) y Esc con
 * [onEsc]. Las de [AppAlertDialog], [SheetDialog], [AdaptiveSheet] y [PickerDialog] ya lo traen.
 */
@Composable
fun DialogKeysBox(onEsc: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val keys = remember { DialogKeys() }
    CompositionLocalProvider(LocalDialogKeys provides keys) {
        Box(modifier.dialogKeys(keys, onEsc), propagateMinConstraints = true, content = content)
    }
}

/** Marca [onClick] como lo que hace Enter en la ventana abierta (mientras esto esté a la vista). */
@Composable
fun RegisterEnter(enabled: Boolean, onClick: () -> Unit) {
    val keys = LocalDialogKeys.current ?: return
    val latest by rememberUpdatedState(onClick)
    val run = remember(keys) { { latest() } }
    SideEffect { keys.action = run; keys.enabled = enabled }
    DisposableEffect(keys) { onDispose { if (keys.action === run) { keys.action = null; keys.enabled = false } } }
}

/** Button que además se activa con Enter en la ventana abierta (el botón principal: Guardar, Registrar…). */
@Composable
fun EnterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    RegisterEnter(enabled, onClick)
    Button(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)
}

/** TextButton que además se activa con Enter en la ventana abierta (el botón principal: Guardar, Aceptar…). */
@Composable
fun EnterTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    RegisterEnter(enabled, onClick)
    TextButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)
}

/**
 * AlertDialog con las teclas de [DialogKeys]: Esc cierra (como tocar fuera o "Cancelar") y Enter hace lo del botón
 * principal si se marcó con [EnterButton] / [EnterTextButton]. Mismos parámetros que el de Material.
 */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    val keys = remember { DialogKeys() }
    CompositionLocalProvider(LocalDialogKeys provides keys) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = confirmButton,
            modifier = modifier.dialogKeys(keys, if (properties.dismissOnBackPress) onDismissRequest else null),
            dismissButton = dismissButton, icon = icon, title = title, text = text, shape = shape,
            containerColor = containerColor, iconContentColor = iconContentColor, titleContentColor = titleContentColor,
            textContentColor = textContentColor, tonalElevation = tonalElevation, properties = properties,
        )
    }
}
