package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.net.ErrorCodes
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.ui.components.DialogKeysBox
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.typingField
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

/** Tocó "‹ Volver" en "Escribe el código": quien pidió el ingreso no muestra ningún error (queda donde estaba). */
class SecondStepCancelled : kotlinx.coroutines.CancellationException("Volvió sin escribir el código")

/** Lo que se está pidiendo en la pantalla del código (maqueta S6). */
class SecondStepAsk internal constructor(
    /** "app" (app de códigos) o "correo". */
    val method: String,
    /** El correo tapado ("eld•••••@gmail.com"). */
    val email: String,
    /** El negocio donde entra (para la tarjeta de la computadora), si se sabe. */
    val business: String?,
    /** true: no es entrar en un equipo nuevo sino confirmar algo (cambiar la contraseña o de negocio). */
    val confirm: Boolean,
) {
    var busy by mutableStateOf(false); internal set
    var error by mutableStateOf<String?>(null); internal set
    /** Cuándo se mandó el último código por correo (para "Mandarlo otra vez (en 45 s)"). */
    var sentAt by mutableLongStateOf(System.currentTimeMillis()); internal set
    /** Sube cada vez que el código no sirvió: la pantalla borra las cajas. */
    var wrongCount by mutableIntStateOf(0); internal set
    internal val answers = Channel<Answer>(Channel.UNLIMITED)

    internal sealed class Answer {
        object Back : Answer()
        object Resend : Answer()
        class Code(val code: String, val backup: Boolean) : Answer()
    }

    fun submit(code: String, backup: Boolean) { if (!busy) { busy = true; answers.trySend(Answer.Code(code, backup)) } }
    fun back() { if (!busy) answers.trySend(Answer.Back) }
    fun resend() { if (!busy) { busy = true; answers.trySend(Answer.Resend) } }
}

/**
 * La verificación en dos pasos al entrar con el correo del dueño (maqueta S6). Cualquier pedido a la nube con el correo y
 * la contraseña del dueño pasa por [run]: si la nube contesta que falta el código, se abre "Escribe el código" encima de
 * todo, se espera lo que escriba y se repite el mismo pedido con el código. El pase de 10 minutos que llega con el código
 * bueno lo guarda [com.vitrinapos.net.StepTickets]: los pedidos que siguen del mismo ingreso ya no lo piden.
 */
object SecondStepGate {
    /** Lo que se está pidiendo ahora (lo muestra [SecondStepHost]). */
    var ask by mutableStateOf<SecondStepAsk?>(null); private set

    suspend fun <T> run(business: String? = null, confirm: Boolean = false, block: suspend (code: String, backup: Boolean) -> T): T {
        val first = try { return block("", false) } catch (e: HttpStatusException) { if (e.errorCode != ErrorCodes.TWO_STEP) throw e; e }
        val a = SecondStepAsk(first.method ?: "app", first.email.orEmpty(), business?.takeIf { it.isNotBlank() }, confirm)
        ask = a
        try {
            while (true) {
                val answer = a.answers.receive()
                if (answer is SecondStepAsk.Answer.Back) throw SecondStepCancelled()
                val code = (answer as? SecondStepAsk.Answer.Code)
                a.error = null
                try {
                    return block(code?.code.orEmpty(), code?.backup == true)
                } catch (e: HttpStatusException) {
                    // Otro error (el plan sin lugar para otro equipo…): se cierra esto y lo muestra quien pidió el ingreso.
                    if (!e.secondStep) throw e
                    if (code == null) a.sentAt = System.currentTimeMillis()
                    else { a.error = if (e.errorCode == ErrorCodes.TWO_STEP) "Escribe el código otra vez." else e.message; a.wrongCount++ }
                } catch (e: java.io.IOException) {
                    a.error = cloudError(e)
                } finally { a.busy = false }
            }
        } finally { if (ask === a) ask = null }
    }
}

/** Pone "Escribe el código" encima de todo cuando [SecondStepGate] lo pide (va una vez, en la raíz de la app). */
@Composable
fun SecondStepHost() {
    val a = SecondStepGate.ask ?: return
    Dialog(onDismissRequest = { a.back() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        SecondStepScreen(a)
    }
}

private val DeepGreen = Color(0xFF0D3D33)

/** La pantalla del código: en la computadora, una tarjeta en el medio sobre el verde oscuro; en el celular, toda la pantalla. */
@Composable
fun SecondStepScreen(a: SecondStepAsk) {
    var backup by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf(TextFieldValue("")) }
    var backupCode by remember { mutableStateOf("") }
    LaunchedEffect(a.wrongCount) { if (a.wrongCount > 0) { code = TextFieldValue(""); backupCode = "" } }
    val ready = if (backup) backupCode.count { it.isLetterOrDigit() } == 8 else code.text.length == 6
    fun send() { if (ready && !a.busy) a.submit(if (backup) backupCode else code.text, backup) }

    // En una ventana aparte no hay Surface que ponga el color del texto (en modo oscuro saldría negro).
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    DialogKeysBox(onEsc = { a.back() }, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 600.dp
            val body: @Composable () -> Unit = {
                SecondStepBody(a, wide, backup, code, backupCode,
                    onCode = { v ->
                        val digits = v.text.filter(Char::isDigit).take(6)
                        val before = code.text
                        code = TextFieldValue(digits, TextRange(digits.length))
                        // Al volver a escribir, el error de antes se quita (las cajas dejan de estar en rojo).
                        if (digits.isNotEmpty() && digits != before) a.error = null
                        // Al llegar al sexto número (escrito o pegado) entra solo.
                        if (digits.length == 6 && before.length != 6 && !a.busy) a.submit(digits, false)
                    },
                    onBackupCode = { backupCode = formatBackup(it); if (backupCode.isNotEmpty()) a.error = null },
                    onToggle = { backup = !backup; a.error = null; code = TextFieldValue(""); backupCode = "" },
                    onSend = ::send, ready = ready)
            }
            if (wide) Box(Modifier.fillMaxSize().background(DeepGreen).windowInsetsPadding(WindowInsets.safeDrawing).touchVerticalScroll(rememberScrollState()).padding(24.dp),
                contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp,
                    modifier = Modifier.width(480.dp).testTag("segundo-paso")) {
                    Column(Modifier.padding(horizontal = 32.dp, vertical = 30.dp)) { body() }
                }
            } else Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("segundo-paso")) {
                Row(Modifier.fillMaxWidth().background(DeepGreen).windowInsetsPadding(WindowInsets.safeDrawing).height(58.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { a.back() }, enabled = !a.busy) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White) }
                    Text(if (a.confirm) "Confirma que eres tú" else "Entrar", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 22.dp)) { body() }
            }
        }
    }
    }
}

/** Los enlaces de abajo, alineados con el borde de las cajas (sin el margen de un TextButton). */
private val LinkPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 8.dp)

/** ABCD1234 → "ABCD-1234" mientras se escribe. */
internal fun formatBackup(s: String): String {
    val raw = s.uppercase().filter { it.isLetterOrDigit() }.take(8)
    return if (raw.length > 4) raw.take(4) + "-" + raw.drop(4) else raw
}

/** Iniciales del negocio para el cuadro de la tarjeta ("Bladi Tech Celular" → "BT"). */
internal fun initialsOf(name: String): String =
    name.split(' ', '-', '.').filter { it.isNotBlank() && it.first().isLetterOrDigit() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "V" }

@Composable
private fun SecondStepBody(
    a: SecondStepAsk, wide: Boolean, backup: Boolean, code: TextFieldValue, backupCode: String,
    onCode: (TextFieldValue) -> Unit, onBackupCode: (String) -> Unit, onToggle: () -> Unit, onSend: () -> Unit, ready: Boolean,
) {
    val muted = AppTheme.extra.muted
    val link = MaterialTheme.colorScheme.primary
    if (wide) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 22.dp)) {
            if (a.business != null) Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).background(DeepGreen), contentAlignment = Alignment.Center) {
                Text(initialsOf(a.business), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            } else com.vitrinapos.ui.components.VitrinaLogo(48.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(a.business ?: "Vitrina POS", fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
                Text(if (a.confirm) "Confirma que eres tú" else "Entrar en este equipo", color = muted, fontSize = 14.sp)
            }
        }
    }
    Text(
        when { backup -> "Escribe un código de respaldo"; a.method == "correo" -> "Escribe el código del correo"; else -> "Escribe el código de tu app" },
        fontWeight = FontWeight.Bold, fontSize = if (wide) 21.sp else 20.sp, lineHeight = 26.sp,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        when {
            backup -> "Uno de los 10 códigos que guardaste al encender la verificación. Cada uno sirve una sola vez."
            a.method == "correo" -> "Te mandamos 6 números a ${a.email.ifBlank { "tu correo" }}. Vencen en 10 minutos."
            else -> "Los 6 números de Vitrina POS en tu app de códigos."
        } + if (a.confirm || backup) "" else " Este equipo queda autorizado: no lo pide otra vez.",
        color = muted, fontSize = 14.sp, lineHeight = 20.sp,
    )
    Spacer(Modifier.height(20.dp))
    if (backup) BackupField(backupCode, onBackupCode, a.error != null, !a.busy)
    else CodeBoxes(code, onCode, a.error != null, !a.busy)
    // El error va debajo de las cajas, en un lugar que siempre está (así nada salta al aparecer).
    Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(top = 8.dp, bottom = 12.dp)) {
        a.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.testTag("segundo-paso-error")) }
    }
    EnterButton(onClick = onSend, enabled = ready && !a.busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
        if (a.busy) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(10.dp)); Text("Revisando…", fontSize = 16.sp)
        } else Text("Entrar", fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(10.dp))
    val toggle = when { !backup -> "Usar un código de respaldo"; a.method == "correo" -> "Usar el código del correo"; else -> "Usar el código de la app" }
    if (wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onToggle, enabled = !a.busy, contentPadding = LinkPadding, modifier = Modifier.testTag("segundo-paso-cambiar")) { Text(toggle, color = link, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { a.back() }, enabled = !a.busy, contentPadding = LinkPadding) { Text("‹ Volver", color = link, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
    } else TextButton(onClick = onToggle, enabled = !a.busy, contentPadding = LinkPadding, modifier = Modifier.testTag("segundo-paso-cambiar")) { Text(toggle, color = link, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
    if (a.method == "correo" && !backup) Resend(a)
}

/** "Mandarlo otra vez (en 45 s)": la cuenta regresiva desde el último código que se mandó. */
@Composable
private fun Resend(a: SecondStepAsk) {
    // Los segundos desde el último código que se mandó, con el reloj de verdad (fuera del de la pantalla).
    fun calc() = ((45_000 - (System.currentTimeMillis() - a.sentAt) + 999) / 1000).toInt().coerceIn(0, 45)
    var left by remember(a.sentAt) { mutableIntStateOf(calc()) }
    LaunchedEffect(a.sentAt) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { while (true) { val l = calc(); left = l; if (l <= 0) break; delay(250) } }
    }
    TextButton(onClick = { a.resend() }, enabled = left == 0 && !a.busy, contentPadding = LinkPadding, modifier = Modifier.testTag("segundo-paso-reenviar")) {
        Text(if (left > 0) "Mandarlo otra vez (en $left s)" else "Mandarlo otra vez", fontWeight = FontWeight.Bold, fontSize = 15.sp,
            color = if (left > 0) AppTheme.extra.muted else MaterialTheme.colorScheme.primary)
    }
}

/** Las 6 cajas: un solo campo por debajo (escribir avanza solo, borrar retrocede y pegar llena todas). */
@Composable
private fun CodeBoxes(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, error: Boolean, enabled: Boolean) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val line = AppTheme.extra.line
    val primary = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error
    BasicTextField(
        value = value, onValueChange = onChange, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        textStyle = TextStyle(color = Color.Transparent), cursorBrush = SolidColor(Color.Transparent),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.typingField().testTag("segundo-paso-codigo"),
        decorationBox = { inner ->
            Box {
                Box(Modifier.size(1.dp)) { inner() }
                Row(Modifier.fillMaxWidth().widthIn(max = 400.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(6) { i ->
                        val ch = value.text.getOrNull(i)
                        val active = focused && enabled && i == value.text.length.coerceAtMost(5)
                        val border = when { error -> errorColor; active -> primary; else -> line }
                        Box(
                            Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                                .border(BorderStroke(if (active || error) 2.dp else 1.5.dp, border), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(ch?.toString() ?: "", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun BackupField(value: String, onChange: (String) -> Unit, error: Boolean, enabled: Boolean) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.compose.material3.OutlinedTextField(
        value, onChange, enabled = enabled, singleLine = true, isError = error,
        placeholder = { Text("ABCD-1234", fontSize = 22.sp, letterSpacing = 2.sp, color = AppTheme.extra.muted.copy(alpha = 0.6f)) },
        textStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().height(60.dp).focusRequester(focus).typingField().testTag("segundo-paso-respaldo"),
    )
}
