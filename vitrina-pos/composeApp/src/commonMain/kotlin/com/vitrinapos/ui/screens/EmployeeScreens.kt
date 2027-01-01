package com.vitrinapos.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Clock
import com.vitrinapos.data.CommissionRow
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.TimeClock
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Empleados: ponchado, asistencia y comisiones =================

private const val SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private val dayNames = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
private val dayLetters = listOf("L", "M", "M", "J", "V", "S", "D")
private val monthNames = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

/** "7:58 a. m.", "8 am", "17:00" → minutos del día. */
private fun hour(t: String) = Clock.parse(t.replace("a. m.", "am").replace("p. m.", "pm").replace("a.m.", "am").replace("p.m.", "pm"))

private fun startMs(d: LocalDate) = Time.startOfDay(d)
private fun endMs(d: LocalDate) = Time.startOfDay(d.plus(DatePeriod(days = 1)))
private fun rangeTitle(r: Pair<LocalDate, LocalDate>) =
    "${r.first.dayOfMonth} – ${r.second.dayOfMonth} de ${monthNames[r.second.monthNumber - 1]}" + if (r.first.month != r.second.month) " (${monthNames[r.first.monthNumber - 1]})" else ""

/** Los colores de cada estado: dentro (verde), tarde (ámbar), no llegó (rojo), lo demás (gris). */
@Composable
private fun StatusChip(text: String, kind: Int) {
    val (fg, bg) = when (kind) {
        1 -> AppTheme.extra.ok to AppTheme.extra.ok.copy(alpha = 0.14f)
        2 -> AppTheme.extra.warn to AppTheme.extra.warn.copy(alpha = 0.16f)
        3 -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
        else -> AppTheme.extra.muted to MaterialTheme.colorScheme.surfaceContainer
    }
    Text(text, color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** 12 min · 1 h 05 */
private fun lateText(min: Int) = if (min < 60) "$min min" else Attendance.hours(min)

/** [public]: en la pantalla de entrada (la ve todo el mundo) no se muestran tardanzas. */
private fun statusChip(st: Attendance.Status, public: Boolean = false): Pair<String, Int> = when (st.kind) {
    Attendance.Kind.IN -> if (st.late > 0 && !public) "Tarde ${lateText(st.late)}" to 2 else "Dentro" to 1
    Attendance.Kind.LUNCH -> "Almuerzo" to 0
    Attendance.Kind.OUT -> "Salió" to 0
    Attendance.Kind.FREE -> "Libre" to 0
    Attendance.Kind.NOT_YET -> "Todavía no" to 0
    Attendance.Kind.MISSING -> if (public) "Todavía no" to 0 else "No ha llegado" to 3
}

/** Las marcas de hoy (se actualiza sola al ponchar en cualquier equipo y cada minuto). */
@Composable
private fun rememberToday(app: AppState): Pair<List<TimeClock>, Long> {
    val day = Time.startOfDay()
    val list by remember(day) { app.repo.clockFlow(day, Time.addDays(day, 1)) }.collectAsState(emptyList())
    var now by remember { mutableLongStateOf(Time.now()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = Time.now() } }
    return list to now
}

// ---------- Ponchar en "¿Quién va a usar la app?" ----------

/** Hay empleados con horario: sale la pestaña Ponchar. */
fun showsPunch(users: List<AppUser>) = users.any { com.vitrinapos.data.Hr.canEnter(it) && WorkSchedule.parse(it.schedule).isSet }

/** La lista para ponchar: cada empleado con su estado de hoy. Al tocarlo se elige qué marcar y luego pone su PIN. */
@Composable
fun PunchList(users: List<AppUser>, onPick: (AppUser, String) -> Unit) {
    val app = LocalAppState.current
    val (today, now) = rememberToday(app)
    var choose by remember { mutableStateOf<AppUser?>(null) }
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        users.forEachIndexed { i, u ->
            if (i > 0) Divider()
            val st = Attendance.status(today.filter { it.userId == u.id }, WorkSchedule.parse(u.schedule), now)
            Row(Modifier.fillMaxWidth().clickable {
                val kinds = Attendance.nextKinds(app.repo.lastClock(u.id), Time.now())
                if (kinds.size == 1) onPick(u, kinds.first()) else choose = u
            }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                UserAvatar(u.name, u.photo, 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(st.text, fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                val (t, k) = statusChip(st, public = true)
                StatusChip(t, k)
            }
        }
    }
    Text("Toca tu nombre y pon tu PIN. Sirve también para quien no usa la app (${com.vitrinapos.data.BusinessCopy.punchHelpers(LocalAppState.current.settings)}).", fontSize = 12.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center)
    choose?.let { u ->
        val kinds = Attendance.nextKinds(app.repo.lastClock(u.id), Time.now())
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { choose = null },
            title = { Text(u.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    kinds.forEach { k ->
                        val main = k == Attendance.OUT
                        if (main) Button(onClick = { choose = null; onPick(u, k) }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text(Attendance.label(k)) }
                        else OutlinedButton(onClick = { choose = null; onPick(u, k) }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text(Attendance.label(k)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choose = null }) { Text("Cancelar") } },
        )
    }
}

/** Marca y devuelve el mensaje para el empleado ("Entraste 7:58 a. m. · a tiempo"). */
suspend fun AppState.punch(u: AppUser, kind: String, pin: String? = null): String {
    repo.clock(u.id, kind, pin)
    val now = Time.now()
    val s = WorkSchedule.parse(u.schedule)
    return when (kind) {
        Attendance.IN -> {
            val late = if (s.isSet && s.works(Time.local(now).date) && s.start != null) Attendance.minuteOf(now) - (s.start ?: 0) else 0
            if (late > s.grace) "Llegas $late minutos tarde (tu hora es ${Clock.label(s.start!!)}). Queda anotado."
            else "Entraste ${Time.time(now)}. ¡Buen día!"
        }
        Attendance.LUNCH -> "Buen provecho. Saliste a almorzar ${Time.time(now)}."
        Attendance.BACK -> "Volviste del almuerzo ${Time.time(now)}."
        else -> {
            val day = Time.startOfDay()
            val d = Attendance.days(repo.clockEntries(day, Time.addDays(day, 1)).filter { it.userId == u.id }, s, Time.local(now).date, Time.local(now).date, now).firstOrNull()
            "Saliste ${Time.time(now)}." + (d?.let { " Hoy trabajaste ${Attendance.hours(it.worked)}." } ?: "")
        }
    }
}

// ---------- Inicio: tu turno de hoy ----------

@Composable
fun TodayShiftCard() {
    val app = LocalAppState.current
    val me = app.user ?: return
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == me.id } ?: return
    val s = WorkSchedule.parse(u.schedule)
    val (today, now) = rememberToday(app)
    val mine = today.filter { it.userId == u.id }
    if (!s.isSet && mine.isEmpty()) return
    val scope = rememberSafeScope()
    val st = Attendance.status(mine, s, now)
    val range = remember { Attendance.fortnight(Time.now()) }
    val fortnight by produceState<Attendance.Summary?>(null, today.size) {
        val e = app.repo.clockEntries(startMs(range.first), endMs(range.second)).filter { it.userId == u.id }
        value = Attendance.summary(Attendance.days(e, s, range.first, minOf(range.second, Time.local(Time.now()).date), Time.now()))
    }
    val sold by produceState(0L, today.size) {
        value = if (u.salesPct > 0) app.repo.salesBetween(startMs(range.first), endMs(range.second))
            .filter { (it.userId == u.id || it.userName == u.name) && it.status != com.vitrinapos.data.SaleStatus.VOID }.sumOf { it.total - it.tax } else 0L
    }
    fun mark(kind: String) = scope.launch { runCatching { app.toast(app.punch(u, kind)) }.onFailure { app.toast(it.message ?: "No se pudo") } }
    // Maqueta maq-inicio-reglas: tarjeta del Inicio, ícono de línea (sin emojis) y botones con borde: lo principal es la caja.
    InicioCard(null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                LineIcon(Icons.Outlined.Schedule)
            }
            Column(Modifier.weight(1f)) {
                Text("Tu turno de hoy", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 24.sp)
                val worked = Attendance.days(mine, s, Time.local(now).date, Time.local(now).date, now).firstOrNull()?.worked ?: 0
                Text(
                    when (st.kind) {
                        Attendance.Kind.IN -> "Entraste ${Time.time(st.since!!)} · llevas ${Attendance.hours(worked)}"
                        Attendance.Kind.LUNCH -> st.text
                        Attendance.Kind.OUT -> "${st.text} · trabajaste ${Attendance.hours(worked)}"
                        else -> st.text
                    }, fontSize = 12.sp, lineHeight = 16.sp, color = AppTheme.extra.muted,
                )
            }
        }
        val kinds = Attendance.nextKinds(mine.lastOrNull(), now)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { k ->
                val label = when (k) { Attendance.IN -> "Entrar a trabajar"; Attendance.LUNCH -> "Almuerzo"; Attendance.BACK -> "Volver"; else -> "Salir" }
                InicioButton(label, main = false, modifier = Modifier.weight(1f)) { mark(k) }
            }
        }
        fortnight?.let { f ->
            Column {
                Text("Esta quincena (${rangeTitle(range)})", fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 24.sp)
                Text(
                    "${f.days} días · ${Attendance.hours(f.worked)} · " + (if (f.lates == 0) "sin tardanzas" else "${f.lates} tardanza${if (f.lates > 1) "s" else ""} (${lateText(f.lateMin)})") +
                        if (u.salesPct > 0) " · comisión ${Money.format(Math.round(sold * u.salesPct / 100.0), app.settingsNow.currencySymbol)}" else "",
                    fontSize = 12.sp, lineHeight = 16.sp, color = AppTheme.extra.muted,
                )
            }
        }
    }
}

// ---------- Ficha: horario y comisión ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkSection(u: AppUser) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val saved = WorkSchedule.parse(u.schedule)
    var days by remember(u.id) { mutableStateOf(saved.days.ifEmpty { if (saved.isSet) emptySet() else setOf(1, 2, 3, 4, 5, 6) }) }
    var start by remember(u.id) { mutableStateOf(saved.start?.let { Clock.label(it) } ?: "") }
    var end by remember(u.id) { mutableStateOf(saved.end?.let { Clock.label(it) } ?: "") }
    var lunch by remember(u.id) { mutableStateOf(saved.lunch.toString()) }
    var grace by remember(u.id) { mutableStateOf(saved.grace.toString()) }
    var required by remember(u.id) { mutableStateOf(u.clockRequired == 1L) }
    var pct by remember(u.id) { mutableStateOf(if (u.salesPct > 0) u.salesPct.toString().removeSuffix(".0") else "") }
    var salary by remember(u.id) { mutableStateOf<Long?>(u.salary.takeIf { it > 0 }) }
    var freq by remember(u.id) { mutableStateOf(u.payFreq) }
    val washer = if (app.sees(com.vitrinapos.data.Feature.CARWASH, s)) app.repo.crewName(u, Therapists.parse(s.washers).map { it.name }) else null
    val therapist = if (app.sees(com.vitrinapos.data.Feature.SPA, s)) app.repo.crewName(u, Therapists.parse(s.spaTherapists).map { it.name }) else null
    val crewPct = (washer?.let { n -> Therapists.parse(s.washers).first { it.name == n } } ?: therapist?.let { n -> Therapists.parse(s.spaTherapists).first { it.name == n } })?.pct
    var service by remember(u.id, crewPct) { mutableStateOf(crewPct?.toString() ?: "") }
    var saving by remember { mutableStateOf(false) }

    val st = hour(start)
    val en = hour(end)
    val any = start.isNotBlank() || end.isNotBlank()
    val sched = if (any) WorkSchedule(days, st, en, lunch.toIntOrNull() ?: 60, grace.toIntOrNull() ?: 10) else WorkSchedule()
    val problem = when {
        any && (st == null || en == null) -> "Escribe la hora de entrada y la de salida (por ejemplo 8:00 am y 5:00 pm)"
        any && days.isEmpty() -> "Marca los días que trabaja"
        any && en!! <= st!! -> "La salida va después de la entrada"
        required && !any -> "Para que ponchar sea obligatorio, ponle su horario"
        (pct.toDoubleOrNull() ?: 0.0) !in 0.0..50.0 -> "La comisión por ventas va de 0 a 50 %"
        (service.toIntOrNull() ?: 0) !in 0..100 -> "La comisión por servicios va de 0 a 100 %"
        else -> null
    }
    val dirty = sched.format() != saved.format() || required != (u.clockRequired == 1L) || (pct.toDoubleOrNull() ?: 0.0) != u.salesPct ||
        (salary ?: 0L) != u.salary || freq != u.payFreq ||
        (crewPct != null && (service.toIntOrNull() ?: 0) != crewPct)

    AppCard(padding = PaddingValues(14.dp)) {
        Text("Horario y comisión", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("Para ponchar, la asistencia y lo que se le paga cada quincena.", fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(10.dp))
        Text("Días que trabaja", fontSize = 12.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..7).forEach { d ->
                val on = d in days
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                        .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clickable { days = if (on) days - d else days + d },
                    contentAlignment = Alignment.Center,
                ) { Text(dayLetters[d - 1], fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(start, { start = it.take(8) }, "Entra", Modifier.weight(1f), placeholder = "8:00 am")
            TextInput(end, { end = it.take(8) }, "Sale", Modifier.weight(1f), placeholder = "5:00 pm")
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(lunch, { lunch = it.filter(Char::isDigit).take(3) }, "Almuerzo (min)", Modifier.weight(1f), keyboard = KeyboardType.Number)
            TextInput(grace, { grace = it.filter(Char::isDigit).take(3) }, "Tolerancia (min)", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ponchar es obligatorio")
                Text("Al entrar a la app con su PIN, se le poncha la entrada sola", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(required, { required = it })
        }
        Spacer(Modifier.height(8.dp))
        Text("Salario", fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            com.vitrinapos.ui.components.MoneyInput(salary, { salary = it }, "Salario fijo mensual", Modifier.weight(1f))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(com.vitrinapos.data.Bonus.FORTNIGHTLY to "Quincenal", com.vitrinapos.data.Bonus.MONTHLY to "Mensual").forEach { (k, l) ->
                    val on = freq == k
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                        .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { freq = k }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(l, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        Text("Sirve para la regalía pascual y, más adelante, para la nómina. Si solo cobra comisión, déjelo vacío.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(pct, { pct = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, "Comisión por ventas (%)", Modifier.weight(1f), keyboard = KeyboardType.Decimal, placeholder = "0")
            if (crewPct != null) TextInput(service, { service = it.filter(Char::isDigit).take(3) }, if (washer != null) "Por lavados (%)" else "Por sesiones (%)", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        if (crewPct != null) Text("Es ${if (washer != null) "el lavador \"$washer\"" else "el terapeuta \"$therapist\""} de Configuración: su % se cambia aquí o allá, es el mismo.",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
        if (dirty && problem != null) Text(problem, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        if (dirty) Button(
            onClick = {
                if (saving) return@Button
                saving = true
                scope.launch {
                    runCatching {
                        app.repo.setUserWork(u.id, sched, required, pct.toDoubleOrNull() ?: 0.0, salary ?: 0L, freq)
                        val sp = service.toIntOrNull()
                        if (crewPct != null && sp != null && sp != crewPct) app.repo.updateSettings { cur ->
                            if (washer != null) cur.copy(washers = Therapists.format(Therapists.parse(cur.washers).map { if (it.name == washer) it.copy(pct = sp) else it }))
                            else cur.copy(spaTherapists = Therapists.format(Therapists.parse(cur.spaTherapists).map { if (it.name == therapist) it.copy(pct = sp) else it }))
                        }
                    }.onSuccess { app.toast("Horario y comisión guardados") }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    saving = false
                }
            },
            enabled = !saving && problem == null, modifier = Modifier.padding(top = 10.dp), shape = RoundedCornerShape(12.dp),
        ) { Text(if (saving) "Guardando…" else "Guardar horario y comisión") }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { app.open(Screen.EmployeeAttendance(u.id)) }) { Text("Ver su asistencia día por día →") }
    }
}

// ---------- Empleados: Asistencia y Comisiones ----------

private fun ranges(): List<Pair<String, Pair<LocalDate, LocalDate>>> {
    val now = Time.local(Time.now()).date
    val first = LocalDate(now.year, now.monthNumber, 1)
    val last = first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
    val cur = Attendance.fortnight(Time.now())
    val prev = Attendance.fortnight(Time.startOfDay(cur.first.plus(DatePeriod(days = -1))))
    return listOf("1 – 15" to (first to LocalDate(now.year, now.monthNumber, 15)), "16 – ${last.dayOfMonth}" to (LocalDate(now.year, now.monthNumber, 16) to last), "Anterior" to prev)
}

@Composable
private fun RangeChips(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ranges().forEachIndexed { i, (label, _) ->
            val on = i == selected
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .clickable { onSelect(i) }.padding(horizontal = 14.dp, vertical = 7.dp),
            ) { Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        }
    }
}

object EmployeesPreview { var tab = 0; var punch = false; var bonusOpen: Long? = null }

@Composable
fun EmployeesScreen() {
    val app = LocalAppState.current
    // Recursos Humanos: Empleados · Asistencia · Permisos y vacaciones · Comisiones · Nómina · Préstamos · Regalía.
    val pay = app.hrPay()
    // 1.87: sin el módulo rrhh quedan Empleados y Asistencia; lo demás (permisos, nómina, préstamos…) en una pestaña con candado.
    val hrPlan = app.planHas(com.vitrinapos.data.PlanModules.HR)
    val tabs = listOfNotNull(
        0 to "Empleados", (1 to "Asistencia").takeIf { app.hrStaff() }, (2 to "Permisos y vacaciones").takeIf { hrPlan },
        (3 to "Comisiones").takeIf { pay }, (4 to "Nómina").takeIf { pay }, (5 to "Préstamos").takeIf { pay }, (6 to "Regalía").takeIf { pay },
        (9 to "Nómina y permisos").takeIf { !hrPlan },
    )
    var tab by rememberSaveable { mutableIntStateOf(EmployeesPreview.tab.also { EmployeesPreview.tab = 0 }) }
    var range by remember { mutableIntStateOf(if (Time.local(Time.now()).date.dayOfMonth <= 15) 0 else 1) }
    val pending = pendingLeaves(app)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = if (wide) 14.dp else 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = { app.back() }) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                Text("Recursos Humanos", fontWeight = FontWeight.ExtraBold, fontSize = if (wide) 24.sp else 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (wide) com.vitrinapos.ui.HelpButton("8.1")
                if (app.hrStaff()) Button(onClick = { app.open(Screen.EmployeeForm()) }, modifier = Modifier.height(if (wide) 44.dp else 38.dp), shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = if (wide) 18.dp else 12.dp)) {
                    Text(if (wide) "+ Nuevo empleado" else "+ Nuevo", fontWeight = FontWeight.ExtraBold, fontSize = if (wide) 15.sp else 13.sp, maxLines = 1)
                }
            }
            PillTabs(tabs.map { (i, t) -> i to if (i == 2 && pending > 0) "$t · $pending" else t }, tab, Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 10.dp)) { tab = it }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    1 -> AttendanceTab(wide, range) { range = it }
                    2 -> LeavesTab(wide)
                    3 -> CommissionsTab(wide, range) { range = it }
                    4 -> PayrollTab(wide)
                    5 -> LoansTab(wide)
                    6 -> BonusTab(wide)
                    9 -> Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.TopCenter) {
                        PlanLockedCard(com.vitrinapos.data.PlanModules.HR, Modifier.widthIn(max = 560.dp).fillMaxWidth())
                    }
                    else -> HrEmployeesTab(wide)
                }
            }
        }
    }
}

@Composable
private fun AttendanceTab(wide: Boolean, range: Int, onRange: (Int) -> Unit) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val (today, now) = rememberToday(app)
    val r = ranges()[range].second
    val entries by remember(r) { app.repo.clockFlow(startMs(r.first), endMs(r.second)) }.collectAsState(emptyList())
    // Solo quien tiene horario o ponchó en el período (el dueño sin horario no sale con faltas).
    val people = users.filter { u -> u.active == 1L && app.repo.worksAt(u) && (WorkSchedule.parse(u.schedule).isSet || entries.any { it.userId == u.id } || today.any { it.userId == u.id }) }
    val todayDate = Time.local(now).date
    val vac by produceState(emptyMap<Long, Set<String>>()) { value = app.repo.vacationDays() }
    val rows = people.map { u -> u to Attendance.summary(Attendance.days(entries.filter { it.userId == u.id }, WorkSchedule.parse(u.schedule), r.first, minOf(r.second, todayDate), now, vac[u.id].orEmpty())) }
    val files = rememberFileExchange()

    @Composable
    fun Today() {
        // Modo ponchador (60): las fotos de las marcas de hoy, para ver quién ponchó de verdad.
        val withPhoto = today.count { it.photo.isNotBlank() || it.method == Ponchador.ADMIN }
        if (withPhoto > 0 || Ponchador.stations(app.settings.ponchadores).isNotEmpty()) AppCard(Modifier.fillMaxWidth().padding(bottom = 12.dp), onClick = { app.open(Screen.PunchPhotos) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Revisar fotos de hoy", fontWeight = FontWeight.Bold)
                    val noPhoto = today.count { it.method == Ponchador.ADMIN && it.voided == 0L }
                    Text("$withPhoto marca${if (withPhoto == 1) "" else "s"} del ponchador" + if (noPhoto > 0) " · $noPhoto sin foto" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text("›", fontSize = 22.sp, color = AppTheme.extra.muted)
            }
        }
        AppCard {
            Text("Hoy · ${Time.longDate(now).substringBefore(" de 20")}", fontWeight = FontWeight.Bold)
            val st = people.map { it to Attendance.status(today.filter { e -> e.userId == it.id }, WorkSchedule.parse(it.schedule), now) }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val dentro = st.count { it.second.kind == Attendance.Kind.IN || it.second.kind == Attendance.Kind.LUNCH }
                val tarde = st.count { it.second.kind == Attendance.Kind.IN && it.second.late > 0 }
                val falta = st.count { it.second.kind == Attendance.Kind.MISSING }
                val libre = st.count { it.second.kind == Attendance.Kind.FREE }
                StatusChip("$dentro dentro", 1)
                if (tarde > 0) StatusChip("$tarde tarde", 2)
                if (falta > 0) StatusChip("$falta no ha llegado", 3)
                if (libre > 0) StatusChip("$libre libre${if (libre > 1) "s" else ""}", 0)
            }
            st.forEachIndexed { i, (u, s) ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { app.open(Screen.EmployeeAttendance(u.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(u.name, u.photo, 40.dp); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(u.name, fontWeight = FontWeight.SemiBold, maxLines = 1); Text(s.text, fontSize = 12.sp, color = AppTheme.extra.muted) }
                    val (t, k) = statusChip(s); StatusChip(t, k)
                }
            }
            if (people.none { WorkSchedule.parse(it.schedule).isSet }) Text("Ponle su horario a cada empleado en Usuarios → su ficha → Horario y comisión. Con eso aparece \"Ponchar\" al entrar.",
                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }

    @Composable
    fun Fortnight() {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Quincena ${rangeTitle(r)}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (wide) RangeChips(range, onRange)
            }
            if (!wide) RangeChips(range, onRange, Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(6.dp))
            if (wide) {
                Row(Modifier.padding(vertical = 6.dp)) {
                    listOf("Empleado" to 2f, "Días" to 0.7f, "Horas" to 1f, "Tardanzas" to 1f, "Faltas" to 0.8f, "Extra" to 0.9f).forEachIndexed { i, (h, w) ->
                        Text(h, Modifier.weight(w), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, textAlign = if (i == 0) TextAlign.Start else TextAlign.End)
                    }
                }
                Divider()
            }
            rows.forEachIndexed { i, (u, s) ->
                if (i > 0) Divider()
                if (wide) Row(Modifier.fillMaxWidth().clickable { app.open(Screen.EmployeeAttendance(u.id)) }.padding(vertical = 10.dp)) {
                    Text(u.name, Modifier.weight(2f), fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("${s.days}", Modifier.weight(0.7f), textAlign = TextAlign.End)
                    Text(Attendance.hours(s.worked), Modifier.weight(1f), textAlign = TextAlign.End)
                    Text("${s.lates}", Modifier.weight(1f), textAlign = TextAlign.End, color = if (s.lates > 0) AppTheme.extra.warn else Color.Unspecified)
                    Text("${s.absences}", Modifier.weight(0.8f), textAlign = TextAlign.End, color = if (s.absences > 0) MaterialTheme.colorScheme.error else Color.Unspecified)
                    Text(if (s.extra > 0) Attendance.hours(s.extra) else "—", Modifier.weight(0.9f), textAlign = TextAlign.End)
                } else Row(Modifier.fillMaxWidth().clickable { app.open(Screen.EmployeeAttendance(u.id)) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(u.name, fontWeight = FontWeight.SemiBold)
                        Text("${s.days} días · ${Attendance.hours(s.worked)} · ${s.lates} tardanzas · ${s.absences} faltas" + if (s.extra > 0) " · extra ${Attendance.hours(s.extra)}" else "",
                            fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Text("›", fontSize = 20.sp, color = AppTheme.extra.muted)
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = {
                val head = listOf("Empleado", "Días", "Horas", "Minutos", "Tardanzas", "Minutos tarde", "Faltas", "Extra (min)", "Sin salida")
                val data = rows.map { (u, s) -> listOf(u.name, "${s.days}", Attendance.hours(s.worked), "${s.worked}", "${s.lates}", "${s.lateMin}", "${s.absences}", "${s.extra}", "${s.missingOuts}") }
                files.saveAs("Asistencia ${r.first} a ${r.second}.xlsx", SHEET, { it.write(Sheets.writeXlsx(listOf("Asistencia" to listOf(head) + data), numeric = setOf(1, 3, 4, 5, 6, 7, 8))) }) { ok ->
                    if (ok) app.toast("Asistencia exportada")
                }
            }, Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) { Text("Exportar (Excel)") }
            Text("Toca un empleado para ver día por día y corregir. \"Extra\" = lo trabajado después de su hora de salida.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }

    if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { Today() }
        Column(Modifier.weight(1.5f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { Fortnight() }
    } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) { Today(); Fortnight() }
    }
}

@Composable
private fun CommissionsTab(wide: Boolean, range: Int, onRange: (Int) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val r = ranges()[range].second
    var refresh by remember { mutableIntStateOf(0) }
    val rows by produceState<List<CommissionRow>?>(null, r, refresh) { value = app.repo.commissions(startMs(r.first), endMs(r.second)) }
    var open by remember { mutableStateOf<CommissionRow?>(null) }
    val files = rememberFileExchange()
    fun m(x: Long) = if (x == 0L) "—" else Money.format(x, sym)
    // Los servicios con comisión según el negocio: lavados en el lavadero, sesiones en masajes (un colmado no ve ninguno de los dos).
    val wash = app.sees(com.vitrinapos.data.Feature.CARWASH, app.settings)
    val spa = app.sees(com.vitrinapos.data.Feature.SPA, app.settings)
    val svcCol = when { wash && spa -> "Lavados / sesiones"; wash -> "Lavados"; spa -> "Sesiones"; else -> "Servicios" }
    val crew = when { wash && spa -> ", o el % de lavadores y terapeutas"; wash -> ", o el % de los lavadores"; spa -> ", o el % de los terapeutas"; else -> "" }

    val body: @Composable () -> Unit = {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Quincena ${rangeTitle(r)}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (wide) RangeChips(range, onRange)
            }
            if (!wide) RangeChips(range, onRange, Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(6.dp))
            val list = rows
            when {
                list == null -> Text("Calculando…", color = AppTheme.extra.muted)
                list.isEmpty() -> Text("No hay comisiones en esta quincena. Pon la comisión por ventas en la ficha de cada empleado$crew.",
                    fontSize = 13.sp, color = AppTheme.extra.muted)
                wide -> {
                    val cols = listOf("Empleado" to 2f, "Vendió" to 1.2f, "Comisión ventas" to 1.2f, svcCol to 1.8f, "Comisión servicios" to 1.2f, "Propinas" to 1f, "Total a pagar" to 1.2f, "" to 1.1f)
                    Row(Modifier.padding(vertical = 6.dp)) { cols.forEachIndexed { i, (h, w) -> Text(h, Modifier.weight(w), fontSize = 12.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, textAlign = if (i == 0) TextAlign.Start else TextAlign.End) } }
                    Divider()
                    list.forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clickable { open = c }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(2f)) {
                                Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(c.job + (if (c.salesPct > 0) " · ${c.salesPct.toString().removeSuffix(".0")} %" else if (c.servicePct > 0) " · ${c.servicePct} %" else ""), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Text(m(c.sold), Modifier.weight(1.2f), textAlign = TextAlign.End)
                            Text(m(c.salesCommission), Modifier.weight(1.2f), textAlign = TextAlign.End)
                            Text(if (c.services > 0) "${c.serviceLabel} · ${Money.format(c.serviceValue, sym)}" else "—", Modifier.weight(1.8f), textAlign = TextAlign.End, fontSize = 13.sp)
                            Text(m(c.serviceCommission), Modifier.weight(1.2f), textAlign = TextAlign.End)
                            Text(m(c.tips), Modifier.weight(1f), textAlign = TextAlign.End)
                            Text(Money.format(c.total, sym), Modifier.weight(1.2f), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
                            Box(Modifier.weight(1.1f), contentAlignment = Alignment.CenterEnd) {
                                if (c.paidAt != null) StatusChip("Pagado ${Time.shortDate(c.paidAt!!)}", 1) else StatusChip("Por pagar", 0)
                            }
                        }
                    }
                    Divider()
                    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Total", Modifier.weight(9.6f), textAlign = TextAlign.End, fontWeight = FontWeight.Bold)
                        Text(Money.format(list.sumOf { it.total }, sym), Modifier.weight(1.2f), textAlign = TextAlign.End, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Spacer(Modifier.weight(1.1f))
                    }
                }
                else -> {
                    list.forEachIndexed { i, c ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clickable { open = c }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.name, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(
                                    c.sold.takeIf { it > 0 }?.let { "vendió ${Money.format(it, sym)}" },
                                    c.serviceLabel.takeIf { it.isNotBlank() },
                                    c.tips.takeIf { it > 0 }?.let { "propinas ${Money.format(it, sym)}" },
                                ).joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                                Spacer(Modifier.height(3.dp))
                                if (c.paidAt != null) StatusChip("Pagado ${Time.shortDate(c.paidAt!!)}", 1) else StatusChip("Por pagar", 0)
                            }
                            Text(Money.format(c.total, sym), fontWeight = FontWeight.Bold)
                        }
                    }
                    Divider()
                    Row(Modifier.padding(vertical = 10.dp)) { Text("Total", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(Money.format(list.sumOf { it.total }, sym), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                val list = rows.orEmpty()
                val head = listOf("Empleado", "Puesto", "Vendió", "% ventas", "Comisión ventas", svcCol, "Valor servicios", "% servicios", "Comisión servicios", "Propinas", "Total a pagar", "Pagado")
                val data = list.map { c ->
                    listOf(c.name, c.job, Money.plain(c.sold), c.salesPct.toString(), Money.plain(c.salesCommission), c.serviceLabel, Money.plain(c.serviceValue), "${c.servicePct}",
                        Money.plain(c.serviceCommission), Money.plain(c.tips), Money.plain(c.total), c.paidAt?.let { Time.date(it) } ?: "")
                }
                files.saveAs("Comisiones ${r.first} a ${r.second}.xlsx", SHEET, { it.write(Sheets.writeXlsx(listOf("Comisiones" to listOf(head) + data))) }) { ok -> if (ok) app.toast("Comisiones exportadas") }
            }, Modifier.fillMaxWidth().height(46.dp), enabled = !rows.isNullOrEmpty(), shape = RoundedCornerShape(12.dp)) { Text("Exportar (Excel)") }
            Text("Toca un empleado para marcarlo como pagado o sacar su recibo para firmar. La nómina (TSS, ISR, regalía) queda para la fase siguiente.",
                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) { body() }
    }
    open?.let { c -> PayDialog(c, startMs(r.first), endMs(r.second), rangeTitle(r), onDone = { open = null; refresh++ }) }
}

@Composable
private fun PayDialog(c: CommissionRow, from: Long, to: Long, period: String, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val cash by app.repo.openCash.collectAsState()
    var choice by rememberPayChoice(preferCash = true)
    var busy by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text(c.name) },
        text = {
            Column(Modifier.touchVerticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Quincena $period", color = AppTheme.extra.muted, fontSize = 13.sp)
                @Composable fun line(a: String, b: Long) { if (b > 0) Row { Text(a, Modifier.weight(1f)); Text(Money.format(b, sym)) } }
                line("Comisión por ventas (${c.salesPct.toString().removeSuffix(".0")} % de ${Money.format(c.sold, sym)})", c.salesCommission)
                line("Comisión por ${c.serviceLabel.ifBlank { "servicios" }} (${c.servicePct} %)", c.serviceCommission)
                line("Propinas", c.tips)
                Divider()
                Row { Text("Total a pagar", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(Money.format(c.total, sym), fontWeight = FontWeight.Bold) }
                if (c.paidAt != null) Text("Ya se marcó como pagado el ${Time.date(c.paidAt!!)}.", color = AppTheme.extra.ok, fontSize = 13.sp)
                else if (c.total > 0) PayFromPicker(c.total, choice, { choice = it }, title = "¿De dónde sale?", otherLabel = "Por fuera (no sale de Vitrina)")
                TextButton(onClick = { scope.launch { runCatching { app.openPdf(app.commissionReceiptPdf(c, period), "Recibo ${c.name}") }.onFailure { app.toast(it.message ?: "No se pudo") } } }) {
                    Text("🧾 Recibo para firmar")
                }
            }
        },
        confirmButton = {
            if (c.paidAt == null && app.can(Permission.USERS)) Button(onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching {
                        app.repo.markCommissionPaid(c, from, to, when (choice.kind) { PayChoice.CASH -> "De la caja"; PayChoice.BANK -> "Del banco"; else -> "" },
                            fromCash = choice.fromCash && cash != null && c.total > 0, bank = choice.bank?.takeIf { c.total > 0 })
                    }.onSuccess { app.toast("Comisión de ${c.name} pagada"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, shape = RoundedCornerShape(12.dp)) { Text("Marcar como pagado") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

/** Recibo sencillo para que el empleado firme (A4). */
suspend fun AppState.commissionReceiptPdf(c: CommissionRow, period: String): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, com.vitrinapos.ui.components.safeFileName("Recibo comisión ${c.name}") + ".pdf")
        platform.writePdf(f) { p ->
            val w = p.pageWidth
            var y = 70f
            p.text(48f, y, s.businessName, 16f, bold = true); y += 16f
            if (s.taxId.isNotBlank()) { p.text(48f, y, "RNC ${s.taxId}", 9.5f, color = 0xFF55605C); y += 14f }
            y += 18f
            p.text(48f, y, "Recibo de pago de comisión", 14f, bold = true); y += 18f
            p.text(48f, y, "Quincena $period · ${Time.date(Time.now())}", 10f, color = 0xFF55605C); y += 30f
            p.text(48f, y, "Empleado: ${c.name}", 11f, bold = true); y += 15f
            p.text(48f, y, "Puesto: ${c.job}", 10f); y += 26f
            fun row(a: String, b: Long, bold: Boolean = false) {
                p.text(48f, y, a, 10.5f, bold = bold); p.text(w - 48f, y, Money.format(b, sym), 10.5f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 18f
            }
            p.line(48f, y - 12f, w - 48f, y - 12f, 0xFFCCD3D0)
            if (c.salesCommission > 0) row("Comisión por ventas (${c.salesPct.toString().removeSuffix(".0")} % de ${Money.format(c.sold, sym)})", c.salesCommission)
            if (c.serviceCommission > 0) row("Comisión por ${c.serviceLabel} (${c.servicePct} % de ${Money.format(c.serviceValue, sym)})", c.serviceCommission)
            if (c.tips > 0) row("Propinas", c.tips)
            p.line(48f, y - 10f, w - 48f, y - 10f, 0xFF1B2421)
            y += 4f
            row("Total recibido", c.total, bold = true)
            y += 70f
            p.line(48f, y, 250f, y, 0xFF1B2421); p.line(w - 250f, y, w - 48f, y, 0xFF1B2421); y += 14f
            p.text(48f, y, "Recibí conforme: ${c.name}", 9.5f); p.text(w - 250f, y, "Entregado por", 9.5f)
        }
        f
    }
}

// ---------- Asistencia de un empleado, día por día ----------

@Composable
fun EmployeeAttendanceScreen(id: Long) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == id }
    var range by remember { mutableIntStateOf(if (Time.local(Time.now()).date.dayOfMonth <= 15) 0 else 1) }
    var fix by remember { mutableStateOf<Attendance.Day?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(u?.let { "Asistencia de ${it.name.substringBefore(' ')}" } ?: "Asistencia", subtitle = u?.name, onBack = { app.back() })
        if (u == null) return@Column
        val r = ranges()[range].second
        val entries by remember(r) { app.repo.clockFlow(startMs(r.first), endMs(r.second)) }.collectAsState(emptyList())
        val now = Time.now()
        val s = WorkSchedule.parse(u.schedule)
        val vac by produceState(emptyMap<Long, Set<String>>()) { value = app.repo.vacationDays() }
        val days = Attendance.days(entries.filter { it.userId == id }, s, r.first, minOf(r.second, Time.local(now).date), now, vac[id].orEmpty()).reversed()
        val sum = Attendance.summary(days)
        val canFix = app.can(Permission.USERS)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RangeChips(range, { range = it })
                AppCard {
                    Row { Text("Total", Modifier.weight(1f)); Text("${sum.days} días · ${Attendance.hours(sum.worked)}", fontWeight = FontWeight.Bold) }
                    Row(Modifier.padding(top = 6.dp)) { Text("Tardanzas · faltas", Modifier.weight(1f)); Text("${sum.lates} · ${sum.absences}", fontWeight = FontWeight.Bold) }
                    if (sum.extra > 0) Row(Modifier.padding(top = 6.dp)) { Text("Extra", Modifier.weight(1f)); Text(Attendance.hours(sum.extra), fontWeight = FontWeight.Bold) }
                }
                if (!s.isSet) Text("${u.name} no tiene horario: las tardanzas y faltas se cuentan cuando se le pone (en su ficha).", fontSize = 12.sp, color = AppTheme.extra.muted)
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                    days.forEachIndexed { i, d ->
                        if (i > 0) Divider()
                        Row(Modifier.fillMaxWidth().clickable(enabled = canFix) { fix = d }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${dayNames[d.date.dayOfWeek.ordinal]} ${d.date.dayOfMonth}", fontWeight = FontWeight.Bold)
                                val detail = when {
                                    d.first != null -> Time.time(d.first!!) + " – " + (d.last?.let { Time.time(it) } ?: if (d.missingOut) "no ponchó la salida" else "trabajando")
                                    d.vacation -> "Vacaciones"
                                    d.absent -> "No vino"
                                    d.fixedBy.isNotBlank() -> "No trabajó"
                                    d.scheduled -> "—"
                                    else -> "Libre"
                                } + if (d.fixedBy.isNotBlank()) " · corregido por ${d.fixedBy}" else ""
                                Text(detail, fontSize = 12.sp, color = if (d.missingOut) MaterialTheme.colorScheme.error else AppTheme.extra.muted)
                            }
                            when {
                                d.missingOut && canFix -> Text("Corregir", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                d.absent -> StatusChip("Falta", 3)
                                d.late > 0 -> Column(horizontalAlignment = Alignment.End) { StatusChip("Tarde ${lateText(d.late)}", 2); Text(Attendance.hours(d.worked), fontSize = 12.sp) }
                                d.first != null -> Text(Attendance.hours(d.worked), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Text(if (canFix) "Toca un día para corregirlo (olvidó ponchar, vino sin ponchar…). La corrección pide el motivo y queda en la Actividad."
                    else "Las correcciones las hace el dueño o un administrador.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        fix?.let { d -> FixDialog(u, d, s) { fix = null } }
    }
}

@Composable
private fun FixDialog(u: AppUser, d: Attendance.Day, s: WorkSchedule, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var start by remember { mutableStateOf(d.first?.let { Time.time(it) } ?: s.start?.let { Clock.label(it) } ?: "") }
    var end by remember { mutableStateOf(d.last?.let { Time.time(it) } ?: s.end?.let { Clock.label(it) } ?: "") }
    var lunch by remember { mutableStateOf(s.lunch.toString()) }
    var reason by remember { mutableStateOf("") }
    var off by remember { mutableStateOf(false) }
    val st = hour(start)
    val en = hour(end)
    val base = Time.startOfDay(d.date)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("${dayNames[d.date.dayOfWeek.ordinal]} ${d.date.dayOfMonth} · ${u.name.substringBefore(' ')}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(off, { off = it }); Text("No trabajó ese día") }
                if (!off) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(start, { start = it.take(10) }, "Entró", Modifier.weight(1f), placeholder = "8:00 am")
                        TextInput(end, { end = it.take(10) }, "Salió", Modifier.weight(1f), placeholder = "5:00 pm")
                    }
                    TextInput(lunch, { lunch = it.filter(Char::isDigit).take(3) }, "Almuerzo (min)", keyboard = KeyboardType.Number)
                }
                TextInput(reason, { reason = it.take(120) }, "Motivo", placeholder = "Olvidó ponchar la salida")
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(onClick = {
                scope.launch {
                    runCatching {
                        if (off) app.repo.clockFix(u.id, d.date.toString(), null, null, 0, reason)
                        else app.repo.clockFix(u.id, d.date.toString(), base + st!! * 60_000L, en?.let { base + it * 60_000L }, lunch.toIntOrNull() ?: 0, reason)
                    }.onSuccess { app.toast("Asistencia corregida"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, enabled = reason.isNotBlank() && (off || (st != null && en != null)), shape = RoundedCornerShape(12.dp)) { Text("Guardar corrección") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}
