package com.vitrinapos.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Time
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.datetime.LocalDate

/**
 * Un campo de fecha: se puede escribir (21/12/2026, se revisa) o tocar el botón 📅 de al lado, que abre un calendario
 * pequeño ([DatePickerDialog]). [future]: los atajos son para fechas que vienen (Hoy · En 15 días · En 1 mes); si no, para
 * las que ya pasaron (Hoy · Ayer · Hace 1 semana). [min] / [max]: los días que se pueden elegir. [error]: el aviso propio
 * (si no se da, el campo avisa solo cuando lo escrito no es una fecha). [tag]: el del campo (las pruebas lo buscan); el
 * botón lleva "calendario-…" y la ventana "calendario".
 */
@Composable
fun DatePickerField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    future: Boolean = false,
    min: LocalDate? = null,
    max: LocalDate? = null,
    error: String? = null,
    hint: String? = null,
    placeholder: String? = null,
    format: DatePick.Format = DatePick.Format.DAY,
    tag: String? = null,
    /** El título del calendario (si no, el del campo). */
    title: String = label,
    visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    /** Un botón más en el calendario para dejarlo sin fecha (vacío). */
    noneLabel: String? = null,
) {
    val today = Time.local(Time.now()).date
    var open by remember { mutableStateOf(DatePickerPreview.open != null && DatePickerPreview.open == (tag ?: label)) }
    val own = error ?: DatePick.problem(value, format, min, max, today)
    Row(modifier, verticalAlignment = Alignment.Top) {
        TextInput(value, { onChange(DatePick.typed(it, format)) }, label, Modifier.weight(1f).let { m -> tag?.let { m.testTag(it) } ?: m },
            keyboard = KeyboardType.Number, error = own, hint = hint, placeholder = placeholder ?: format.placeholder, visual = visual)
        Spacer(Modifier.width(8.dp))
        CalendarButton(Modifier.padding(top = 8.dp).testTag("calendario-${tag ?: label}")) { open = true }
    }
    if (open) DatePickerDialog(
        title, DatePick.parse(value, format, today.year), onDismiss = { open = false }, future = future, min = min, max = max, format = format,
        noneLabel = noneLabel, onNone = { onChange(""); open = false },
    ) { d -> onChange(DatePick.format(d, format)); open = false }
}

/** Para las capturas: el campo (por su etiqueta de prueba o su título) que sale con el calendario abierto. */
object DatePickerPreview { var open: String? = null }

/** El botón 📅 (verde suave, del alto de un campo). */
@Composable
fun CalendarButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(14.dp), color = AppTheme.extra.okSoft,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)), modifier = modifier.size(52.dp, 56.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Text("📅", fontSize = 21.sp) }
    }
}

/**
 * El calendario pequeño (unos 340 dp, al centro también en el celular): arriba qué fecha es ("lunes 21 dic 2026"), los
 * atajos, el mes con ‹ › y la cuadrícula que empieza en domingo. Cancelar / Listo (Enter = Listo, Esc = Cancelar, tocar fuera
 * cierra). [chips]: atajos propios en vez de los de siempre. [noneLabel]: un botón más para dejarlo sin fecha ([onNone]).
 */
@Composable
fun DatePickerDialog(
    title: String,
    initial: LocalDate?,
    onDismiss: () -> Unit,
    future: Boolean = false,
    min: LocalDate? = null,
    max: LocalDate? = null,
    format: DatePick.Format = DatePick.Format.DAY,
    chips: List<Pair<String, LocalDate>>? = null,
    noneLabel: String? = null,
    onNone: (() -> Unit)? = null,
    onPick: (LocalDate) -> Unit,
) {
    val today = Time.local(Time.now()).date
    val start = initial?.takeIf { DatePick.allowed(it, min, max) } ?: today.takeIf { DatePick.allowed(it, min, max) } ?: min ?: max ?: today
    var picked by remember { mutableStateOf(start) }
    var shown by remember { mutableStateOf(start.year to start.monthNumber) }
    val month = format == DatePick.Format.MONTH
    // Tocar el nombre del mes: se eligen el año y el mes (para fechas lejanas, como un nacimiento).
    var years by remember { mutableStateOf(false) }
    val byYear = month || years
    fun choose(d: LocalDate) { picked = d; shown = d.year to d.monthNumber }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Tocar fuera cierra (con un gesto, no un botón: así lo de adentro se lee por separado).
        DialogKeysBox(onEsc = onDismiss, modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }) {
            Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 14.dp,
                    border = BorderStroke(1.dp, AppTheme.extra.line),
                    modifier = Modifier.widthIn(max = 344.dp).fillMaxWidth().heightIn(max = 640.dp).testTag("calendario")
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp)) {
                        Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, maxLines = 1)
                        Text(DatePick.big(picked, format), fontSize = 20.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 2.dp).testTag("calendario-fecha"))
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp).touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (chips ?: DatePick.quick(today, future, format)).forEach { (l, d) ->
                                val ok = DatePick.allowed(d, min, max) || month
                                val on = if (month) d.year == picked.year && d.monthNumber == picked.monthNumber else d == picked
                                QuickChip(l, on, ok, "calendario-atajo-$l") { choose(if (month) LocalDate(d.year, d.monthNumber, 1) else d) }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (byYear) shown.first.toString() else DatePick.monthTitle(shown.first, shown.second) + "  ▾",
                                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).noFocus().clickable(enabled = !month) { years = !years }.padding(vertical = 4.dp).testTag("calendario-mes"),
                                fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
                            NavButton("‹", "calendario-antes") { shown = if (byYear) (shown.first - 1) to shown.second else DatePick.shiftMonth(shown.first, shown.second, -1) }
                            Spacer(Modifier.width(6.dp))
                            NavButton("›", "calendario-despues") { shown = if (byYear) (shown.first + 1) to shown.second else DatePick.shiftMonth(shown.first, shown.second, 1) }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (month) MonthGrid(shown.first, picked, min, max) { choose(it) }
                        else if (years) MonthGrid(shown.first, LocalDate(shown.first, shown.second, 1), null, null) { shown = it.year to it.monthNumber; years = false }
                        else DayGrid(shown.first, shown.second, picked, today, min, max) { choose(it) }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (noneLabel != null && onNone != null) TextButton(onClick = onNone, contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.testTag("calendario-sin")) {
                                Text(noneLabel, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.weight(1f))
                            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(46.dp).testTag("calendario-cancelar")) {
                                Text("Cancelar", fontWeight = FontWeight.Bold)
                            }
                            EnterButton(onClick = { onPick(picked) }, enabled = month || DatePick.allowed(picked, min, max), shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.height(46.dp).testTag("calendario-listo")) { Text("Listo", fontWeight = FontWeight.ExtraBold) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickChip(text: String, on: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Text(
        text,
        Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) primary else Color.Transparent)
            .border(1.dp, if (on) primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
            .noFocus().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp).testTag(tag),
        fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        color = when { on -> MaterialTheme.colorScheme.onPrimary; enabled -> MaterialTheme.colorScheme.onSurface; else -> AppTheme.extra.muted.copy(alpha = 0.5f) },
    )
}

@Composable
private fun NavButton(text: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).border(1.dp, AppTheme.extra.line, CircleShape).noFocus().clickable(onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.Black) }
}

@Composable
private fun DayGrid(year: Int, month: Int, picked: LocalDate, today: LocalDate, min: LocalDate?, max: LocalDate?, onPick: (LocalDate) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        DatePick.weekLetters.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted) }
    }
    Spacer(Modifier.height(4.dp))
    DatePick.weeks(year, month).forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            week.forEach { d ->
                Box(Modifier.weight(1f).aspectRatio(1.15f).padding(2.dp), contentAlignment = Alignment.Center) {
                    if (d != null) {
                        val ok = DatePick.allowed(d, min, max)
                        val on = d == picked
                        val shape = RoundedCornerShape(11.dp)
                        Box(
                            Modifier.fillMaxSize().clip(shape).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .then(if (!on && d == today) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), shape) else Modifier)
                                .noFocus().clickable(enabled = ok) { onPick(d) }.testTag("calendario-dia-${d.dayOfMonth}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(d.dayOfMonth.toString(), fontSize = 14.sp, fontWeight = if (on) FontWeight.Black else FontWeight.SemiBold,
                                color = when { on -> MaterialTheme.colorScheme.onPrimary; ok -> MaterialTheme.colorScheme.onSurface; else -> AppTheme.extra.muted.copy(alpha = 0.45f) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(year: Int, picked: LocalDate, min: LocalDate?, max: LocalDate?, onPick: (LocalDate) -> Unit) {
    (1..12).chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { m ->
                val d = LocalDate(year, m, 1)
                val on = picked.year == year && picked.monthNumber == m
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.weight(1f).height(46.dp).padding(3.dp).clip(shape).background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .noFocus().clickable { onPick(d) }.testTag("calendario-mes-$m"), contentAlignment = Alignment.Center) {
                    Text(DatePick.monthShort(m), fontWeight = if (on) FontWeight.Black else FontWeight.SemiBold,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** Los días, los atajos y las flechas no se quedan con el cursor: así Enter sigue siendo "Listo" después de tocarlos. */
private fun Modifier.noFocus(): Modifier = focusProperties { canFocus = false }
