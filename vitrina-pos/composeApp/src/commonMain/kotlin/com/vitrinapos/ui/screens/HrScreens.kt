package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.roleDescription
import com.vitrinapos.rolesFor
import com.vitrinapos.Screen
import com.vitrinapos.data.*
import com.vitrinapos.db.Advance
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Vacation
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Recursos Humanos =================
// Empleados (con o sin entrada al programa), su ficha, permisos y vacaciones, préstamos, aumentos, documentos y volantes.
// Asistencia, comisiones, nómina y regalía son las pantallas de siempre, dentro de sus pestañas.

object HrPreview {
    /** Para las capturas: abrir un diálogo al entrar, el empleado, la ficha nueva ya escrita y el monto del préstamo. */
    var dialog: String? = null
    var user: Long? = null
    var prefill: EmployeeDraft? = null
    var amount: String? = null
}

private val monthsLong = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

// ---------- Colores de la maqueta ----------

private val G = Color(0xFF11796A)
private val B = Color(0xFF1E63C6)
private val W = Color(0xFFB86E00)
private val R = Color(0xFFC0392B)
private val M = Color(0xFF5F6B68)
private val P = Color(0xFF7B1FA2)

/** Letra y fondo de cada tono (en modo oscuro el fondo es el mismo color, suave). */
@Composable
private fun tone(t: Hr.Tone): Pair<Color, Color> {
    val dark = AppTheme.extra.isDark
    fun soft(c: Color, light: Long) = if (dark) c.copy(alpha = 0.2f) else Color(light)
    return when (t) {
        Hr.Tone.OK -> (if (dark) Color(0xFF6FD8B9) else G) to soft(G, 0xFFE2F3EE)
        Hr.Tone.WARN -> (if (dark) Color(0xFFF2B649) else W) to soft(W, 0xFFFFF4DC)
        Hr.Tone.DANGER -> (if (dark) Color(0xFFFF8D7A) else R) to soft(R, 0xFFFDE8E6)
        Hr.Tone.INFO -> (if (dark) Color(0xFF8DB6F5) else B) to soft(B, 0xFFE6EFFC)
        Hr.Tone.MUTED -> AppTheme.extra.muted to (if (dark) Color(0xFF2C3130) else Color(0xFFEEF1F0))
    }
}

@Composable
private fun Tag(text: String, t: Hr.Tone) {
    val (fg, bg) = tone(t)
    Text(text, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Avatar con las iniciales (o la foto) en los colores de la maqueta. */
@Composable
private fun Initials(u: AppUser, size: Dp, square: Boolean = false) {
    if (u.photo.isNotBlank()) { UserAvatar(u.name, u.photo, size); return }
    val palette = listOf(Hr.Tone.INFO, Hr.Tone.DANGER, Hr.Tone.OK, null, Hr.Tone.WARN)
    val t = palette[(u.id % palette.size).toInt()]
    val (fg, bg) = if (t == null) (if (AppTheme.extra.isDark) Color(0xFFD59BE3) else P) to (if (AppTheme.extra.isDark) P.copy(alpha = 0.25f) else Color(0xFFF3E5F5)) else tone(t)
    Box(Modifier.size(size).clip(if (square) RoundedCornerShape(11.dp) else CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(Hr.initials(u.name), color = fg, fontWeight = FontWeight.Black, fontSize = (size.value * 0.3f).sp)
    }
}

/** Una cifra de arriba (como en la maqueta): título, valor grande y lo de abajo. */
@Composable
private fun Stat(label: String, value: String, sub: String, t: Hr.Tone? = null, modifier: Modifier = Modifier, big: Boolean = false, onClick: (() -> Unit)? = null) {
    val ex = AppTheme.extra
    val (fg, bg) = if (t != null) tone(t) else MaterialTheme.colorScheme.onSurface to MaterialTheme.colorScheme.surface
    val border = if (t != null) fg.copy(alpha = 0.22f) else ex.line
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(bg).border(1.dp, border, RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, fontSize = 12.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        com.vitrinapos.ui.components.FitText(value, if (big) 26.sp else 22.sp, Modifier.fillMaxWidth().padding(top = 2.dp), fontWeight = FontWeight.Black, color = if (t != null) fg else MaterialTheme.colorScheme.onSurface, minSize = 14.sp)
        Text(sub, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Botón verde de la maqueta ("+ Nuevo empleado", "Guardar"). */
@Composable
private fun GreenButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, small: Boolean = false, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.height(if (small) 38.dp else 44.dp), shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = if (small) 12.dp else 18.dp)) {
        Text(text, fontWeight = FontWeight.ExtraBold, fontSize = if (small) 13.sp else 15.sp, maxLines = 1)
    }
}

/** Botón blanco con letras verdes ("Dar permiso", "Préstamo", "Aumento"). */
@Composable
private fun LightButton(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, small: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(if (small) 36.dp else 42.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, softWrap = false) }
}

/** Pestañas redondas (Empleados, Asistencia… / Resumen, Pagos…). */
@Composable
internal fun PillTabs(tabs: List<Pair<Int, String>>, selected: Int, modifier: Modifier = Modifier, wrap: Boolean = false, onSelect: (Int) -> Unit) {
    @Composable fun one(i: Int, t: String) {
        val on = i == selected
        Box(
            Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
                .clickable { onSelect(i) }.padding(horizontal = 13.dp, vertical = 7.dp),
        ) { Text(t, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, softWrap = false, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
    }
    if (wrap) {
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { tabs.forEach { (i, t) -> one(i, t) } }
    } else Row(modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { tabs.forEach { (i, t) -> one(i, t) } }
}

// ---------- Campos de la ficha (como en la maqueta: la etiqueta arriba y el campo pequeño) ----------

@Composable
private fun FieldLabel(text: String) = Text(text, fontSize = 11.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))

@Composable
private fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", keyboard: KeyboardType = KeyboardType.Text,
    bold: Boolean = false, prefix: String = "", visual: VisualTransformation = VisualTransformation.None, enabled: Boolean = true,
) {
    if (visual is androidx.compose.ui.text.input.PasswordVisualTransformation) com.vitrinapos.platform.SecureWindow()
    Column(modifier) {
        FieldLabel(label)
        val color = MaterialTheme.colorScheme.onSurface
        BasicTextField(
            value, onChange, enabled = enabled, singleLine = true, visualTransformation = visual,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            textStyle = TextStyle(fontSize = 14.sp, color = color, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                        .border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (prefix.isNotEmpty()) Text(prefix + " ", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color)
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, fontSize = 14.sp, color = AppTheme.extra.muted, maxLines = 1)
                        inner()
                    }
                }
            },
        )
    }
}

/** Un campo que se elige de una lista (Área ▾, Contrato ▾, AFP ▾). [free]: también se puede escribir otro. */
@Composable
private fun SelectField(label: String, value: String, options: List<String>, modifier: Modifier = Modifier, placeholder: String = "Elegir", onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        FieldLabel(label)
        Box {
            Row(
                Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp)).clickable { open = true }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(value.ifBlank { placeholder }, fontSize = 14.sp, color = if (value.isBlank()) AppTheme.extra.muted else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(" ▾", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            DropdownMenu(open, { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { open = false; onSelect(o) }) }
            }
        }
    }
}

/** Botones pegados de la maqueta (Semanal | Quincenal | Mensual). */
@Composable
private fun Seg(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(10.dp)).border(1.5.dp, ex.line, RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)) {
        options.forEachIndexed { i, (k, l) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(ex.line))
            val on = k == selected
            Box(Modifier.weight(1f).fillMaxHeight().background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).clickable { onSelect(k) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center) {
                Text(l, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun SectionHead(text: String) = Text(text, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))

@Composable
private fun Two(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) }
}

private fun dayText(d: LocalDate?) = d?.let { "${it.dayOfMonth.toString().padStart(2, '0')}/${it.monthNumber.toString().padStart(2, '0')}/${it.year}" } ?: ""
private fun dayOf(ms: Long) = if (ms > 0) dayText(Time.local(ms).date) else ""
private fun parseDate(t: String) = Payroll.parseDay(t)
private fun dateInput(t: String) = t.filter { it.isDigit() || it == '/' }.take(10)

/** Un campo de fecha de estas pantallas (se escribe o se elige en el calendario con el botón 📅 de al lado). */
@Composable
private fun DateField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, future: Boolean = false, min: LocalDate? = null, title: String = label) {
    var open by remember { mutableStateOf(com.vitrinapos.ui.components.DatePickerPreview.open == label) }
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Field(label, value, { onChange(dateInput(it)) }, Modifier.weight(1f), "dd/mm/aaaa", KeyboardType.Number)
        Spacer(Modifier.width(6.dp))
        com.vitrinapos.ui.components.CalendarButton(Modifier.size(42.dp, 40.dp).testTag("calendario-$label")) { open = true }
    }
    if (open) com.vitrinapos.ui.components.DatePickerDialog(title, parseDate(value), { open = false }, future = future, min = min) { d -> onChange(dayText(d)); open = false }
}
private fun today() = Time.local(Time.now()).date

// ---------- Quién puede qué ----------

// 1.87: salarios, nómina, préstamos, permisos y vacaciones son del módulo rrhh; la lista de empleados, su ficha y la
// asistencia siguen en todos los planes.
internal fun AppState.hrPay() = planHas(com.vitrinapos.data.PlanModules.HR) && (can(Permission.HR_PAY) || can(Permission.USERS))
internal fun AppState.hrStaff() = can(Permission.HR_STAFF) || can(Permission.USERS)
internal fun AppState.hrLeave() = planHas(com.vitrinapos.data.PlanModules.HR) && (can(Permission.HR_LEAVE) || can(Permission.USERS))

// ---------- Pedidos por aprobar (el número en el menú) ----------

private val pendingCache = java.util.WeakHashMap<Repository, StateFlow<Int>>()

private fun pendingFlow(app: AppState): StateFlow<Int> = synchronized(pendingCache) {
    pendingCache.getOrPut(app.repo) {
        app.repo.db.payrollQueries.leaves().asFlow().mapToList(app.platform.io).map { l -> l.count { it.status == Hr.REQUESTED } }.stateIn(app.scope, SharingStarted.Eagerly, 0)
    }
}

/** Los pedidos de permisos y vacaciones por aprobar (0 para quien no los aprueba). */
@Composable
fun pendingLeaves(app: AppState): Int = if (app.hrLeave()) pendingFlow(app).collectAsState().value else 0
fun pendingLeavesNow(app: AppState): Int = if (app.hrLeave()) pendingFlow(app).value else 0

// ================= Pestaña Empleados =================

@Composable
fun HrEmployeesTab(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val users by app.repo.users.collectAsState()
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    val payrolls by remember { app.repo.payrollsFlow }.collectAsState(emptyList())
    val areas by app.repo.areas.collectAsState()
    var showInactive by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    val now = Time.now()
    val td = today()
    // El dueño (administrador sin salario, cargo ni fecha de entrada) no es un empleado: no sale aquí.
    val staff = users.filter { !(it.role == Roles.ADMIN && it.salary == 0L && it.hiredAt == 0L && it.jobTitle.isBlank()) }
    val active = staff.filter { it.active == 1L }
    val people = (if (showInactive) staff else active).filter { q.isBlank() || it.name.contains(q.trim(), ignoreCase = true) || it.jobTitle.contains(q.trim(), ignoreCase = true) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Las cifras de arriba.
            val out = active.mapNotNull { u -> Hr.leaveOn(u.id, leaves, td)?.takeIf { it.kind != Hr.PERSONAL }?.let { u to it } }
            val bdays = active.mapNotNull { u -> Hr.birthdayDay(u)?.takeIf { it.first == td.monthNumber }?.let { u to it.second } }.sortedBy { it.second }
            val monthStart = Time.startOfMonth(now)
            val paidMonth = payrolls.filter { it.paidAt >= monthStart }
            val monthly = active.sumOf { it.salary }
            data class K(val label: String, val value: String, val sub: String, val tone: Hr.Tone?)
            val stats = listOfNotNull(
                K("Empleados activos", active.size.toString(), "${active.count { it.usesApp == 1L }} usan el programa", null),
                if (app.hrPay()) K("Nómina de este mes", Money.format(monthly, sym).substringBefore('.'),
                    if (paidMonth.isEmpty()) "salarios del mes · sin pagar todavía" else "${paidMonth.size} ${if (paidMonth.size == 1) "pago hecho" else "pagos hechos"}", Hr.Tone.INFO) else null,
                K(if (wide) "De vacaciones o licencia" else "Vacaciones o licencia", out.size.toString(), out.firstOrNull()?.let { (u, l) -> "${u.name.substringBefore(' ')} " +
                    if (l.kind == Hr.VACATION) "vuelve el ${LocalDate.parse(l.toDay).plus(DatePeriod(days = 1)).dayOfMonth}" else "hasta el ${LocalDate.parse(l.toDay).dayOfMonth}" } ?: "nadie hoy", Hr.Tone.WARN),
                K("Cumpleaños este mes", "🎂 ${bdays.size}", bdays.joinToString(" · ") { (u, d) -> "${u.name.substringBefore(' ')} ($d)" }.ifBlank { "ninguno" }, null),
            )
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { stats.forEach { k -> Stat(k.label, k.value, k.sub, k.tone, Modifier.weight(1f), big = true) } }
            else stats.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { k -> Stat(k.label, k.value, k.sub, k.tone, Modifier.weight(1f)) }; if (row.size == 1) Spacer(Modifier.weight(1f)) }
            }
            if (users.size > 9) com.vitrinapos.ui.components.SearchBox(q, { q = it }, "Buscar empleado o cargo")
            if (people.isEmpty()) AppCard {
                Text("Todavía no hay empleados", fontWeight = FontWeight.Bold)
                Text("Toca \"+ Nuevo empleado\" para registrar a quien trabaja contigo, use o no el programa.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            val cols = if (wide) 3 else 1
            people.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { u -> EmployeeCard(u, leaves, areas, Modifier.weight(1f).fillMaxHeight()) { app.open(Screen.EmployeeFile(u.id)) } }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            val inactive = staff.count { it.active == 0L }
            if (inactive > 0) TextButton(onClick = { showInactive = !showInactive }) { Text(if (showInactive) "Ocultar los inactivos" else "Ver los inactivos ($inactive)") }
        }
    }
}

@Composable
private fun EmployeeCard(u: AppUser, leaves: List<Vacation>, areas: List<com.vitrinapos.db.Area>, modifier: Modifier, onClick: () -> Unit) {
    val st = Hr.status(u, leaves)
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initials(u, 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(u.name, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val area = u.workArea?.let { a -> areas.firstOrNull { it.id == a }?.name }
            Text(listOfNotNull(u.jobTitle.ifBlank { if (u.usesApp == 1L) Roles.label(u.role) else "" }.takeIf { it.isNotBlank() }, area, Hr.seniority(u.hiredAt).takeIf { it.isNotBlank() })
                .joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Tag(st.label, st.tone)
            Text(st.note, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

// ================= Nuevo empleado / Editar =================

private fun emergencyText(name: String, phone: String) = listOf(name.trim(), phone.trim()).filter { it.isNotBlank() }.joinToString(" · ")
private fun splitEmergency(t: String): Pair<String, String> {
    val phone = Regex("[+\\d][\\d\\s()-]{6,}$").find(t.trim())?.value?.trim().orEmpty()
    val name = t.trim().removeSuffix(phone).trim().trimEnd('·', '-', ',').trim()
    return name to phone
}

@Composable
fun EmployeeFormScreen(id: Long?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val areas by app.repo.areas.collectAsState()
    val old = id?.let { i -> users.firstOrNull { it.id == i } }
    if (id != null && old == null) { Column { ScreenHeader("Empleado", onBack = { app.back() }) }; return }
    val seed = remember { if (id == null) HrPreview.prefill.also { HrPreview.prefill = null } else null }
    val pay = app.hrPay()
    val canAccess = app.can(Permission.USERS)
    var photo by remember { mutableStateOf(old?.photo.orEmpty()) }
    var name by remember { mutableStateOf(old?.name ?: seed?.name.orEmpty()) }
    var cedula by remember { mutableStateOf(old?.cedula ?: seed?.pay?.cedula.orEmpty()) }
    var birth by remember { mutableStateOf((old?.birthday ?: seed?.birthday)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let(::dayText).orEmpty()) }
    var phone by remember { mutableStateOf(old?.phone ?: seed?.phone.orEmpty()) }
    var email by remember { mutableStateOf(old?.email ?: seed?.email.orEmpty()) }
    var job by remember { mutableStateOf(old?.jobTitle ?: seed?.jobTitle.orEmpty()) }
    var area by remember { mutableStateOf(old?.workArea ?: seed?.workArea) }
    var hired by remember { mutableStateOf(old?.let { dayOf(it.hiredAt) } ?: seed?.hiredAt?.takeIf { it > 0 }?.let(::dayOf) ?: dayText(today())) }
    var contract by remember { mutableStateOf(old?.contract ?: seed?.contract ?: Hr.FIXED) }
    var salary by remember { mutableStateOf((old?.salary ?: seed?.pay?.salary)?.takeIf { it > 0 }?.let { Money.toInput(it) }.orEmpty()) }
    var pct by remember { mutableStateOf(old?.salesPct?.takeIf { it > 0 }?.toString()?.removeSuffix(".0") ?: "0") }
    var freq by remember { mutableStateOf(old?.payFreq ?: seed?.pay?.payFreq ?: Bonus.FORTNIGHTLY) }
    var method by remember { mutableStateOf(old?.payMethod ?: seed?.pay?.payMethod ?: Hr.CASH) }
    var bankName by remember { mutableStateOf(old?.bankName ?: seed?.pay?.bankName.orEmpty()) }
    var account by remember { mutableStateOf(old?.bankAccount ?: seed?.pay?.bankAccount.orEmpty()) }
    var accountOpen by remember { mutableStateOf(account.isBlank()) }
    var nss by remember { mutableStateOf(old?.nss ?: seed?.pay?.nss.orEmpty()) }
    var afp by remember { mutableStateOf(old?.afp ?: seed?.pay?.afp.orEmpty()) }
    var ars by remember { mutableStateOf(old?.ars ?: seed?.pay?.ars.orEmpty()) }
    var emergency by remember { mutableStateOf(old?.let { emergencyText(it.emergencyName, it.emergencyPhone) } ?: seed?.let { emergencyText(it.emergencyName, it.emergencyPhone) }.orEmpty()) }
    var usesApp by remember { mutableStateOf(old?.usesApp == 1L) }
    var role by remember { mutableStateOf(old?.role?.takeIf { old.usesApp == 1L } ?: Roles.SELLER) }
    var pin by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(old?.active != 0L) }
    var saving by remember { mutableStateOf(false) }
    var photoBusy by remember { mutableStateOf(false) }
    val picker = com.vitrinapos.platform.rememberImagePicker { temp ->
        if (temp == null) return@rememberImagePicker
        photoBusy = true
        scope.launch {
            runCatching { app.repo.importImage(temp, "u") }.getOrNull()?.let { photo = it } ?: app.toast("No se pudo guardar la foto")
            temp.delete(); photoBusy = false
        }
    }
    val birthDate = parseDate(birth)
    val hiredDate = parseDate(hired)
    val (emName, emPhone) = splitEmergency(emergency)
    val needsPin = usesApp && (old == null || old.usesApp == 0L || old.pinHash.isBlank())
    fun draft() = EmployeeDraft(
        id, name, phone, birthDate?.toString().orEmpty(), email, job, area, hiredDate?.let { Time.startOfDay(it) } ?: 0L, contract, emName, emPhone, photo,
        if (pay) EmployeePay(Money.parse(salary) ?: 0, pct.replace(',', '.').toDoubleOrNull() ?: 0.0, freq, method, bankName, account, cedula, nss, afp, ars) else null,
        usesApp, role, active,
    )
    val problem = when {
        birth.isNotBlank() && birthDate == null -> "Escribe la fecha de nacimiento como día/mes/año"
        hired.isNotBlank() && hiredDate == null -> "Escribe la fecha de entrada como día/mes/año"
        needsPin && pin.length !in 4..6 -> "Ponle un PIN de 4 a 6 números"
        pin.isNotEmpty() && pin.length !in 4..6 -> "El PIN lleva de 4 a 6 números"
        else -> Hr.problem(draft())
    }
    fun save() {
        if (saving) return
        problem?.let { app.toast(it); return }
        saving = true
        scope.launch {
            runCatching { app.repo.saveEmployee(draft(), pin.ifBlank { null }) }
                .onSuccess { newId -> app.toast(if (id == null) "Empleado registrado" else "Ficha guardada"); app.back(); if (id == null) app.open(Screen.EmployeeFile(newId)) }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            saving = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { app.back() }) { Text("←", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
            Text(if (id == null) "Nuevo empleado" else "Editar ficha", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            GreenButton(if (saving) "Guardando…" else "Guardar", enabled = !saving) { save() }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
                SectionHead("DATOS PERSONALES")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(58.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).clickable(enabled = !photoBusy) { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() },
                        contentAlignment = Alignment.Center) {
                        if (photo.isNotBlank()) UserAvatar(name.ifBlank { "?" }, photo, 58.dp) else Text(if (photoBusy) "…" else "📷", fontSize = 24.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Field("Nombre completo", name, { name = it.take(60) }, Modifier.weight(1f), "Nombre y apellidos")
                }
                Spacer(Modifier.height(8.dp))
                if (pay) Two({ m -> Field("Cédula", cedula, { cedula = it.filter { c -> c.isDigit() || c == '-' }.take(13) }, m, "001-1234567-8", KeyboardType.Number) },
                    { m -> DateField("Nacimiento", birth, { birth = it }, m, title = "Fecha de nacimiento") })
                else Two({ m -> DateField("Nacimiento", birth, { birth = it }, m, title = "Fecha de nacimiento") }, { m -> Spacer(m) })
                Two({ m -> Field("Teléfono", phone, { phone = it.filter { c -> c.isDigit() || c in "+-() " }.take(20) }, m, "809-555-0101", KeyboardType.Phone) },
                    { m -> Field("Correo (opcional)", email, { email = it.trim().take(80) }, m, "—", KeyboardType.Email) })
                SectionHead("TRABAJO")
                val activeAreas = areas.filter { it.active == 1L }
                Two({ m -> Field("Cargo", job, { job = it.take(40) }, m, "Cajera, delivery…") },
                    { m -> if (activeAreas.isNotEmpty()) SelectField("Área", activeAreas.firstOrNull { it.id == area }?.name ?: "Todas", listOf("Todas") + activeAreas.map { it.name }, m) { n -> area = activeAreas.firstOrNull { it.name == n }?.id }
                        else SelectField("Contrato", Hr.contractLabel(contract), Hr.contracts.map(Hr::contractLabel), m) { l -> contract = Hr.contracts.first { Hr.contractLabel(it) == l } } })
                Two({ m -> DateField("Entró el", hired, { hired = it }, m, title = "¿Cuándo entró a trabajar?") },
                    { m -> if (activeAreas.isNotEmpty()) SelectField("Contrato", Hr.contractLabel(contract), Hr.contracts.map(Hr::contractLabel), m) { l -> contract = Hr.contracts.first { Hr.contractLabel(it) == l } } else Spacer(m) })
                if (pay) {
                    SectionHead("PAGO")
                    Two({ m -> Field("Salario mensual", salary, { salary = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, m, "0.00", KeyboardType.Decimal, bold = true, prefix = app.settings.currencySymbol) },
                        { m -> Field("Comisión por ventas", pct, { pct = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, m, "0", KeyboardType.Decimal, visual = SuffixTransformation(" %")) })
                    FieldLabel("Se le paga")
                    Seg(Hr.payFreqs.map { it to Hr.payFreqLabel(it) }, freq) { freq = it }
                    Spacer(Modifier.height(8.dp))
                    FieldLabel("Cómo cobra")
                    Seg(listOf(Hr.CASH to "Efectivo", Hr.TRANSFER to "Transferencia"), method) { method = it }
                    if (method == Hr.TRANSFER) {
                        Spacer(Modifier.height(8.dp))
                        Two({ m -> Field("Banco", bankName, { bankName = it.take(40) }, m, "Banreservas") },
                            { m ->
                                if (accountOpen) Field("Cuenta", account, { account = it.filter { c -> c.isLetterOrDigit() || c == '-' }.take(30) }, m, "Número de cuenta", KeyboardType.Number)
                                else Column(m) {
                                    FieldLabel("Cuenta")
                                    Row(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(10.dp))
                                        .clickable { accountOpen = true; account = "" }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(Hr.mask(account), fontSize = 14.sp, modifier = Modifier.weight(1f))
                                        Text("Cambiar", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    }
                                }
                            })
                    }
                    SectionHead("SEGURIDAD SOCIAL")
                    Two({ m -> Field("NSS", nss, { nss = it.filter(Char::isDigit).take(15) }, m, "Número de la TSS", KeyboardType.Number) },
                        { m -> SelectField("AFP", afp, Hr.afps, m) { afp = it } })
                    Two({ m -> SelectField("ARS", ars, Hr.arss, m) { ars = it } },
                        { m -> Field("Emergencia", emergency, { emergency = it.take(80) }, m, "Rosa · 829-555-0101") })
                } else {
                    SectionHead("EN EMERGENCIA")
                    Field("Avisar a", emergency, { emergency = it.take(80) }, Modifier.fillMaxWidth(), "Rosa · 829-555-0101")
                    Text("El salario, la cédula y la cuenta los ve y los cambia quien maneja los salarios.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
                }
                // Usa el programa: apagado de entrada. Encenderlo (rol y PIN) es de quien maneja los usuarios.
                Row(
                    Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, AppTheme.extra.line, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Usa el programa", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                        Text(if (canAccess) "Si lo enciendes, eliges su rol y su PIN" else "Lo enciende quien maneja Usuarios y permisos", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    }
                    Switch(usesApp, { usesApp = it }, enabled = canAccess)
                }
                if (usesApp) {
                    Spacer(Modifier.height(8.dp))
                    // Solo los roles de su negocio (Técnico con el taller, Mensajero con pedidos a domicilio); el que ya tiene, siempre.
                    val roles = app.rolesFor(app.settings, old?.role)
                    Two({ m -> SelectField("Rol en el programa", Roles.label(role), roles.map(Roles::label), m) { l -> role = roles.first { Roles.label(it) == l } } },
                        { m -> Field(if (needsPin) "PIN (4 a 6 números)" else "PIN nuevo (opcional)", pin, { pin = it.filter(Char::isDigit).take(6) }, m, "••••", KeyboardType.NumberPassword, visual = PasswordVisualTransformation()) })
                    Text(app.roleDescription(role, app.settings), fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text("Sin entrada al programa igual tiene asistencia, nómina, vacaciones y todo lo demás.", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp))
                if (old != null) {
                    Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Activo", fontWeight = FontWeight.Bold)
                            Text("Apagado ya no sale en la lista ni en la nómina", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Switch(active, { active = it })
                    }
                }
                if (problem != null && name.isNotBlank()) Text(problem, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** "0" → "0 %" al mostrar (sin cambiar lo que se escribe). */
private class SuffixTransformation(val suffix: String) : VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val out = androidx.compose.ui.text.AnnotatedString(text.text + suffix)
        val map = object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(text.length)
        }
        return androidx.compose.ui.text.input.TransformedText(out, map)
    }
}

// ================= Ficha del empleado =================

@Composable
fun EmployeeFileScreen(id: Long, startTab: Int = 0) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == id }
    if (u == null) { Column { ScreenHeader("Empleado", onBack = { app.back() }) }; return }
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    val advances by remember { app.repo.advancesFlow }.collectAsState(emptyList())
    val payrolls by remember { app.repo.payrollsFlow }.collectAsState(emptyList())
    val events by remember(id) { app.repo.hrEventsFlow(id) }.collectAsState(emptyList())
    val docs by remember(id) { app.repo.docsFlow(id) }.collectAsState(emptyList())
    val overtime by remember(id) { app.repo.overtimeFlow(id) }.collectAsState(emptyList())
    var tab by remember { mutableIntStateOf(startTab) }
    var dialog by remember { mutableStateOf(HrPreview.dialog.also { HrPreview.dialog = null }) }
    var slip by remember { mutableStateOf<Pair<com.vitrinapos.db.Payroll, PayLine>?>(null) }
    val pay = app.hrPay()
    val mine = leaves.filter { it.userId == id }
    val st = Hr.status(u, leaves)
    val now = Time.now()
    val myPays = payrolls.mapNotNull { p -> Payroll.decodeLines(p.lines).firstOrNull { it.userId == id }?.let { p to it } }.sortedByDescending { it.first.fromAt }
    val myLoans = advances.filter { it.userId == id }
    val openLoans = myLoans.filter { it.amount > it.paidBack }
    // Horas extras de este período (la quincena, o la semana si cobra semanal): las anotadas y las del ponchado.
    val period = if (u.payFreq == Hr.WEEKLY) Hr.week(now) else Attendance.fortnight(now)
    val manualMin = overtime.filter { it.day >= period.first.toString() && it.day <= period.second.toString() }.sumOf { it.minutes }.toInt()
    val clockMin by produceState(0, id, period) {
        val e = app.repo.clockEntries(Time.startOfDay(period.first), Time.startOfDay(period.second.plus(DatePeriod(days = 1)))).filter { it.userId == id }
        value = Attendance.summary(Attendance.days(e, WorkSchedule.parse(u.schedule), period.first, minOf(period.second, today()), Time.now())).extra
    }
    val otMin = manualMin + clockMin
    val unit = if (u.payFreq == Hr.WEEKLY) "esta semana" else if (u.payFreq == Bonus.MONTHLY) "este mes" else "esta quincena"
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { app.back() }) { Text("←", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
            Text(u.name, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (app.hrStaff()) Text("Editar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.EmployeeForm(id)) }.padding(8.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Initials(u, 56.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(u.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(u.jobTitle.takeIf { it.isNotBlank() }, Hr.seniorityLong(u.hiredAt).takeIf { it.isNotBlank() }, Hr.payFreqLabel(u.payFreq).takeIf { pay })
                                .joinToString(" · "), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
                        }
                        Spacer(Modifier.width(8.dp))
                        Tag(st.label, st.tone)
                    }
                }
                // Modo ponchador (60): "Ponchado" con el PIN de ponchar y el carnet (para quien maneja Recursos Humanos).
                val hrPlan = app.planHas(com.vitrinapos.data.PlanModules.HR)
                PillTabs(listOf(0 to "Resumen", 1 to "Pagos", 2 to "Permisos", 5 to "Ponchado", 3 to "Documentos", 4 to "Historial")
                    .filter { (pay || it.first != 1) && (app.hrStaff() || it.first != 5) }, tab, wrap = true) { tab = it }
                when (tab) {
                    0 -> {
                        val bal = Hr.vacationBalance(u.hiredAt, mine)
                        val lastRaise = events.firstOrNull { it.kind == Hr.EV_RAISE }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Stat("Vacaciones", if (bal.entitled > 0) "${bal.left} días" else "—",
                                when { u.hiredAt <= 0 -> "falta la fecha de entrada"; bal.entitled > 0 -> "le quedan de ${bal.entitled}"; else -> "desde el ${bal.nextFrom?.let(::dayText)}" },
                                modifier = Modifier.weight(1f)) { tab = 2 }
                            if (pay) Stat("Salario", Money.format(u.salary, sym).substringBefore('.'), lastRaise?.let { "aumento " + Hr.ago(it.createdAt) } ?: Hr.payFreqLabel(u.payFreq).lowercase(), Hr.Tone.INFO, Modifier.weight(1f)) { dialog = "aumento" }
                            else Stat("Horas extras", Attendance.hours(otMin).removeSuffix(" 00").replace(" h 00", " h"), unit, modifier = Modifier.weight(1f)) { dialog = "horas" }
                        }
                        if (pay) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val bal2 = openLoans.sumOf { it.amount - it.paidBack }
                            val each = openLoans.firstOrNull()?.let { Hr.installmentOf(it.amount, it.installments) } ?: 0L
                            Stat("Préstamo", if (bal2 > 0) Money.format(bal2, sym).substringBefore('.') else "—",
                                if (bal2 > 0) "${openLoans.sumOf { Hr.leftInstallments(it) }} cuotas de ${Money.plain(each).substringBefore('.')}" else "no debe nada", Hr.Tone.WARN, Modifier.weight(1f)) { dialog = "prestamo" }
                            Stat("Horas extras", hoursText(otMin), unit, modifier = Modifier.weight(1f)) { dialog = "horas" }
                        }
                        if (pay) AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            Text("Últimos pagos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                            if (myPays.isEmpty()) Text("Todavía no se le ha pagado una nómina en Vitrina.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                            myPays.take(2).forEachIndexed { i, (p, l) ->
                                if (i > 0) Divider()
                                PayRow(app, p, l, u, events) { slip = p to l }
                            }
                        }
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            Row(Modifier.padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Documentos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.weight(1f))
                                if (app.hrStaff()) Text("+ Agregar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.clickable { dialog = "documento" })
                            }
                            if (docs.isEmpty()) Text("Cédula, contrato, licencias médicas… (foto o PDF)", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                            docs.take(3).forEachIndexed { i, d -> if (i > 0) Divider(); DocRow(app, d) }
                            if (docs.size > 3) TextButton(onClick = { tab = 3 }) { Text("Ver los ${docs.size}") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (app.hrLeave()) LightButton("Dar permiso", Modifier.weight(1f)) { dialog = "permiso" }
                            if (pay) LightButton("Préstamo", Modifier.weight(1f)) { dialog = "prestamo" }
                            if (pay) LightButton("Aumento", Modifier.weight(1f)) { dialog = "aumento" }
                        }
                        DataCard(app, u, pay)
                        // Carnet de permisos (87): también desde Recursos Humanos.
                        StaffCardSection(u, wide = false)
                    }
                    1 -> {
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            Text("Pagos de nómina", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                            if (myPays.isEmpty()) Text("Todavía no hay pagos.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                            myPays.take(24).forEachIndexed { i, (p, l) -> if (i > 0) Divider(); PayRow(app, p, l, u, events) { slip = p to l } }
                        }
                        LoansCard(app, myLoans, onNew = { dialog = "prestamo" })
                    }
                    2 -> if (!hrPlan) PlanLockedCard(com.vitrinapos.data.PlanModules.HR, title = "Permisos y vacaciones") else {
                        val bal = Hr.vacationBalance(u.hiredAt, mine)
                        AppCard {
                            Text("Vacaciones", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
                            Text(when {
                                u.hiredAt <= 0 -> "Ponle la fecha de entrada en su ficha para saber cuántos días le tocan."
                                bal.entitled == 0 -> "Le tocan desde el ${bal.nextFrom?.let(::dayText)} (al cumplir un año): 14 días laborables."
                                else -> "Le tocan ${bal.entitled} días este año de trabajo · tomó ${bal.taken} · le quedan ${bal.left}."
                            }, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))
                            Text("Ley: 14 días laborables al cumplir un año y 18 a partir de 5 años.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                        }
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            Text("Permisos y vacaciones", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                            if (mine.isEmpty()) Text("No tiene permisos ni vacaciones anotados.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                            mine.forEachIndexed { i, l -> if (i > 0) Divider(); LeaveRow(app, l, null) }
                        }
                        if (app.hrLeave()) GreenButton("+ Dar permiso", Modifier.fillMaxWidth()) { dialog = "permiso" }
                    }
                    3 -> {
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            Text("Documentos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                            if (docs.isEmpty()) Text("Todavía no hay documentos. Puedes guardar la cédula (los 2 lados), el contrato firmado y las licencias médicas.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                            docs.forEachIndexed { i, d -> if (i > 0) Divider(); DocRow(app, d, canRemove = app.hrStaff()) }
                        }
                        if (app.hrStaff()) GreenButton("+ Agregar documento", Modifier.fillMaxWidth()) { dialog = "documento" }
                        Text("Se guardan en la nube (o en el equipo principal) y se bajan solo al verlos.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    5 -> if (app.planHas(com.vitrinapos.data.PlanModules.PONCHADOR)) PunchSection(u)
                        else PlanLockedCard(com.vitrinapos.data.PlanModules.PONCHADOR, title = "PIN de ponchar y carnet")
                    else -> AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        Text("Historial", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                        val shown = events.filter { pay || (it.kind != Hr.EV_RAISE && it.kind != Hr.EV_LOAN && it.kind != Hr.EV_REPAY && it.kind != Hr.EV_PAYSLIP) }
                        if (shown.isEmpty()) Text("Aquí salen los aumentos, permisos, préstamos y cambios.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                        shown.forEachIndexed { i, e ->
                            if (i > 0) Divider()
                            Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
                                Text(eventIcon(e.kind), fontSize = 16.sp, modifier = Modifier.width(28.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text(listOf(e.detail, "${Time.date(e.createdAt)} · ${e.byUser}").filter { it.isNotBlank() }.joinToString("\n"), fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    when (dialog) {
        "permiso" -> LeaveDialog(fixedUser = u.id, request = false) { dialog = null }
        "prestamo" -> LoanDialog(u.id) { dialog = null }
        "aumento" -> RaiseDialog(u) { dialog = null }
        "horas" -> OvertimeDialog(u, overtime) { dialog = null }
        "documento" -> DocDialog(u) { dialog = null }
    }
    slip?.let { (p, l) -> PayslipViewDialog(l, p.fromAt, p.toAt, p.paidAt, u) { slip = null } }
}

/** El último pago en que se descuenta un préstamo de [n] cuotas que empieza en el período de hoy ("2da quincena de marzo"). */
private fun loanEnd(freq: String?, n: Int): String {
    val now = Time.now()
    return when (freq) {
        Hr.WEEKLY -> Hr.week(now).first.plus(DatePeriod(days = 7 * (n - 1))).let { "la semana del ${it.dayOfMonth} de ${monthsLong[it.monthNumber - 1]}" }
        Bonus.MONTHLY -> Time.local(now).date.plus(DatePeriod(months = n - 1)).let { "en ${monthsLong[it.monthNumber - 1]} ${it.year}" }
        else -> {
            var a = Attendance.fortnight(now).first
            repeat(n - 1) { a = Attendance.fortnight(Time.startOfDay(a.plus(DatePeriod(days = 16)))).first }
            (if (a.dayOfMonth == 1) "la 1ra" else "la 2da") + " quincena de ${monthsLong[a.monthNumber - 1]}" + if (a.year != Time.local(now).date.year) " ${a.year}" else ""
        }
    }
}

private fun hoursText(min: Int): String = if (min % 60 == 0) "${min / 60} h" else Attendance.hours(min)

private fun eventIcon(k: String) = when (k) {
    Hr.EV_HIRED -> "🟢"; Hr.EV_RAISE -> "📈"; Hr.EV_LEAVE -> "🏖"; Hr.EV_LOAN -> "💵"; Hr.EV_REPAY -> "✅"; Hr.EV_DOC -> "📎"; Hr.EV_PAYSLIP -> "📨"; else -> "•"
}

@Composable
private fun PayRow(app: AppState, p: com.vitrinapos.db.Payroll, l: PayLine, u: AppUser, events: List<com.vitrinapos.db.HrEvent>, onClick: () -> Unit) {
    val sent = events.any { it.kind == Hr.EV_PAYSLIP && it.detail == Hr.periodLabel(p.fromAt, p.toAt) }
    val how = if (u.payMethod == Hr.TRANSFER && u.bankName.isNotBlank()) "Pagado por ${u.bankName}" else if (p.fromCash == 1L) "Pagado en efectivo" else "Pagado"
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(Hr.periodLabel(p.fromAt, p.toAt).replace(Regex(" \\d{4}$"), ""), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(how + if (sent) " · volante enviado" else "", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Text(Money.format(l.net, app.settings.currencySymbol).substringBefore('.'), fontWeight = FontWeight.Black, fontSize = 14.5.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun DocRow(app: AppState, d: com.vitrinapos.db.HrDoc, canRemove: Boolean = false) {
    val scope = rememberSafeScope()
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${Hr.docIcon(d.kind)} ${d.name}", fontSize = 14.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (canRemove) Text("Quitar", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            modifier = Modifier.clickable { scope.launch { runCatching { app.repo.voidHrDoc(d.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } }.padding(horizontal = 10.dp))
        Text("Ver", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.clickable {
            scope.launch {
                val f = runCatching { app.repo.hrFile(d.file_) }.getOrElse { app.toast(it.message ?: "No se pudo abrir"); return@launch }
                if (f == null) { app.toast("Ese archivo no está en este equipo ni en la nube"); return@launch }
                if (f.name.endsWith(".pdf")) app.openPdf(f, d.name) else app.platform.openFile(f)
            }
        }.padding(start = 6.dp))
    }
}

/** Los datos de la ficha (los privados, solo para quien ve los salarios). */
@Composable
private fun DataCard(app: AppState, u: AppUser, pay: Boolean) {
    val rows = buildList {
        if (u.phone.isNotBlank()) add("Teléfono" to u.phone)
        if (u.email.isNotBlank()) add("Correo" to u.email)
        Hr.birthdayDay(u)?.let { (m, d) -> add("Cumpleaños" to "$d de ${monthsLong[m - 1]}") }
        if (u.hiredAt > 0) add("Entró el" to Time.date(u.hiredAt))
        add("Contrato" to Hr.contractLabel(u.contract))
        if (pay) {
            if (u.cedula.isNotBlank()) add("Cédula" to u.cedula)
            add("Cobra" to if (u.payMethod == Hr.TRANSFER) "Transferencia · ${u.bankName} ${Hr.mask(u.bankAccount)}".trim() else "Efectivo")
            if (u.nss.isNotBlank()) add("NSS" to u.nss)
            listOf(u.afp.takeIf { it.isNotBlank() }?.let { "AFP $it" }, u.ars.takeIf { it.isNotBlank() }?.let { "ARS $it" }).filterNotNull().joinToString(" · ").takeIf { it.isNotBlank() }?.let { add("AFP y ARS" to it) }
        }
        emergencyText(u.emergencyName, u.emergencyPhone).takeIf { it.isNotBlank() }?.let { add("Emergencia" to it) }
        add("Programa" to if (u.usesApp == 1L) "Entra con su PIN · ${Roles.label(u.role)}" else "Sin entrada al programa")
    }
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
        Text("Datos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
        rows.forEachIndexed { i, (a, b) ->
            if (i > 0) Divider()
            Row(Modifier.padding(vertical = 7.dp)) {
                Text(a, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.width(120.dp))
                Text(b, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
        if (u.phone.isNotBlank()) whatsappNumber(u.phone, app.settings.whatsappCountry)?.let { n ->
            TextButton(onClick = { if (!app.platform.openUrl("https://wa.me/$n")) app.toast("No se pudo abrir WhatsApp") }) { Text("Escribirle por WhatsApp") }
        }
    }
}

// ================= Permisos y vacaciones =================

@Composable
fun LeavesTab(wide: Boolean) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    val td = today()
    var month by remember { mutableStateOf(LocalDate(td.year, td.monthNumber, 1)) }
    var half by remember { mutableIntStateOf(if (td.dayOfMonth <= 15) 0 else 1) }
    var giving by remember { mutableStateOf(HrPreview.dialog == "permiso") }
    LaunchedEffect(Unit) { if (HrPreview.dialog == "permiso") HrPreview.dialog = null }
    val last = month.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).dayOfMonth
    val days = if (wide) (1..last).toList() else if (half == 0) (1..15).toList() else (16..last).toList()
    val names = users.associateBy { it.id }
    val pending = leaves.filter { it.status == Hr.REQUESTED }
    val inMonth = leaves.filter { it.status == Hr.APPROVED && it.toDay >= month.toString() && it.fromDay <= LocalDate(month.year, month.monthNumber, last).toString() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { month = month.plus(DatePeriod(months = -1)) }) { Text("‹", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                Text((if (wide) "Permisos y vacaciones · " else "") + monthsLong[month.monthNumber - 1].let { if (wide) it else it.replaceFirstChar { c -> c.uppercase() } } + if (month.year != td.year) " ${month.year}" else "",
                    fontWeight = FontWeight.ExtraBold, fontSize = if (wide) 22.sp else 17.sp, maxLines = 1, softWrap = false)
                IconButton(onClick = { month = month.plus(DatePeriod(months = 1)) }) { Text("›", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.weight(1f))
                if (app.hrLeave()) GreenButton(if (wide) "+ Dar permiso" else "+ Permiso", small = !wide) { giving = true }
            }
            if (!wide) PillTabs(listOf(0 to "1 – 15", 1 to "16 – $last"), half) { half = it }
            AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                val nameW = if (wide) 140.dp else 70.dp
                Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(nameW))
                    days.forEach { d ->
                        val isToday = month.year == td.year && month.monthNumber == td.monthNumber && d == td.dayOfMonth
                        Text("$d", Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = if (wide) 11.sp else 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp,
                            color = if (isToday) MaterialTheme.colorScheme.primary else AppTheme.extra.muted, maxLines = 1, softWrap = false)
                    }
                }
                val rows = inMonth.groupBy { it.userId }
                if (rows.isEmpty()) Text("Nadie tiene permisos ni vacaciones en estos días.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                rows.forEach { (uid, ls) ->
                    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(names[uid]?.name?.split(' ')?.let { p -> if (wide) p.take(2).joinToString(" ") else p.first() + (p.getOrNull(1)?.let { " ${it.first()}." } ?: "") } ?: "—", Modifier.width(nameW), fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val cell = maxWidth / days.size
                                ls.forEach { l ->
                                    val a = LocalDate.parse(l.fromDay); val b = LocalDate.parse(l.toDay)
                                    val start = if (a < month) 1 else a.dayOfMonth
                                    val end = if (b.monthNumber != month.monthNumber || b.year != month.year) last else b.dayOfMonth
                                    val s = maxOf(start, days.first()); val e = minOf(end, days.last())
                                    if (s <= e) {
                                        val color = when (l.kind) { Hr.VACATION -> W; Hr.SICK -> R; else -> Color(0xFF2563C9) }
                                        // El texto según lo que cabe en la barra: completo con las fechas, el nombre o solo la letra.
                                        val w = cell * (e - s + 1)
                                        val full = when (l.kind) { Hr.VACATION -> "Vacaciones"; Hr.SICK -> "Licencia médica"; else -> "Personal" }
                                        val label = when {
                                            w >= 170.dp && a != b -> "$full · ${a.dayOfMonth} al ${b.dayOfMonth}"
                                            w >= 62.dp -> full
                                            w >= 34.dp -> when (l.kind) { Hr.VACATION -> "Vac."; Hr.SICK -> "Lic."; else -> "Pers." }
                                            else -> full.take(1)
                                        }
                                        Box(Modifier.offset(x = cell * (s - days.first())).width(w).fillMaxHeight().padding(vertical = 2.dp, horizontal = 1.dp)
                                            .clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = if (w < 34.dp) 0.dp else 6.dp),
                                            contentAlignment = if (w < 34.dp) Alignment.Center else Alignment.CenterStart) {
                                            Text(label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Pedidos por aprobar · ${pending.size}", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                if (pending.isEmpty()) Text("No hay pedidos. Quien usa el programa puede pedir sus vacaciones o un permiso desde su sesión (Más → Mis vacaciones y permisos).",
                    fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                pending.forEachIndexed { i, l -> if (i > 0) Divider(); LeaveRow(app, l, names[l.userId], decide = app.hrLeave()) }
            }
            // Lo que le queda de vacaciones a cada uno.
            val people = users.filter { it.active == 1L && it.hiredAt > 0 }
            if (people.isNotEmpty()) AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Vacaciones de cada empleado", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                people.forEachIndexed { i, u ->
                    if (i > 0) Divider()
                    val bal = Hr.vacationBalance(u.hiredAt, leaves.filter { it.userId == u.id })
                    Row(Modifier.fillMaxWidth().clickable { app.open(Screen.EmployeeFile(u.id, 2)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Initials(u, 32.dp); Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(u.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (bal.entitled > 0) "Le tocan ${bal.entitled} · tomó ${bal.taken}" else "Desde el ${bal.nextFrom?.let(::dayText)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        if (bal.entitled > 0) Text("Le quedan ${bal.left}", fontWeight = FontWeight.Black, fontSize = 13.5.sp)
                    }
                }
            }
        }
    }
    if (giving) LeaveDialog(fixedUser = null, request = false) { giving = false }
}

@Composable
private fun LeaveRow(app: AppState, l: Vacation, u: AppUser?, decide: Boolean = false) {
    val scope = rememberSafeScope()
    val a = LocalDate.parse(l.fromDay); val b = LocalDate.parse(l.toDay)
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    val range = if (a == b) "${listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")[a.dayOfWeek.ordinal]} ${a.dayOfMonth}" +
        (if (l.halfDay == 1L) " · medio día" else "")
    else "${a.dayOfMonth}" + (if (a.month != b.month) " de ${monthsLong[a.monthNumber - 1]}" else "") + " al ${b.dayOfMonth} de ${monthsLong[b.monthNumber - 1]}"
    val user = u ?: app.repo.users.value.firstOrNull { it.id == l.userId }
    val extra = if (l.kind == Hr.VACATION && user != null) " · le quedan ${Hr.vacationBalance(user.hiredAt, leaves.filter { it.userId == user.id }).left} días" else if (l.halfDay == 0L && a != b) " · ${l.days} días" else ""
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LightButton("No", color = MaterialTheme.colorScheme.error, small = true) { scope.launch { runCatching { app.repo.decideLeave(l.id, false) }.onFailure { app.toast(it.message ?: "No se pudo") } } }
            GreenButton("Aprobar", small = true) { scope.launch { runCatching { app.repo.decideLeave(l.id, true) }.onSuccess { app.toast("Aprobado") }.onFailure { app.toast(it.message ?: "No se pudo") } } }
        }
    }
    val text: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text((if (u != null) "${u.name.split(' ').take(2).joinToString(" ")} · " else "") + Hr.leaveLabel(l.kind), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(range + extra + if (l.note.isNotBlank()) " · ${l.note}" else "", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    if (decide && l.status == Hr.REQUESTED && maxWidth < 520.dp) Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        text(Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.CenterEnd) { buttons() }
    } else Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        text(Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        when {
            decide && l.status == Hr.REQUESTED -> buttons()
            l.status == Hr.REQUESTED -> Tag("Por aprobar", Hr.Tone.WARN)
            l.status == Hr.DENIED -> Tag("No aprobado", Hr.Tone.MUTED)
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Tag(Hr.leaveShort(l.kind), when (l.kind) { Hr.VACATION -> Hr.Tone.WARN; Hr.SICK -> Hr.Tone.DANGER; else -> Hr.Tone.INFO })
                if (app.hrLeave() && u == null) Text("Quitar", color = MaterialTheme.colorScheme.error, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { scope.launch { runCatching { app.repo.voidLeave(l.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } }.padding(start = 8.dp))
            }
        }
    }
    }
}

/** Dar permiso (o, con [request], pedirlo uno mismo). */
@Composable
fun LeaveDialog(fixedUser: Long?, request: Boolean, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    val people = users.filter { it.active == 1L }
    var who by remember { mutableStateOf(fixedUser ?: HrPreview.user ?: people.firstOrNull()?.id) }
    var kind by remember { mutableStateOf(Hr.VACATION) }
    val td = today()
    var fromT by remember { mutableStateOf(dayText(td)) }
    var toT by remember { mutableStateOf(dayText(td)) }
    var half by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val u = people.firstOrNull { it.id == who }
    val a = parseDate(fromT); val b = parseDate(toT)
    val days = if (a != null && b != null && b >= a && u != null) Hr.leaveDays(a, b, WorkSchedule.parse(u.schedule)) else 0
    val bal = u?.let { Hr.vacationBalance(it.hiredAt, leaves.filter { l -> l.userId == it.id }) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (request) "Pedir vacaciones o permiso" else "Dar permiso", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fixedUser == null && !request) SelectField("Empleado", u?.name.orEmpty(), people.map { it.name }, Modifier.fillMaxWidth()) { n -> who = people.firstOrNull { it.name == n }?.id }
                else u?.let { Text(it.name, fontWeight = FontWeight.Bold) }
                Seg(listOf(Hr.VACATION to "Vacaciones", Hr.SICK to "Licencia", Hr.PERSONAL to "Personal"), kind) { kind = it; if (it != Hr.PERSONAL) half = false }
                Two({ m -> DateField("Desde", fromT, { fromT = it; if (parseDate(toT)?.let { t -> parseDate(fromT)?.let { f -> t < f } } == true) toT = fromT }, m, future = true) },
                    { m -> DateField("Hasta", toT, { toT = it }, m, future = true, min = parseDate(fromT)) })
                if (kind == Hr.PERSONAL && a != null && a == b) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Medio día", Modifier.weight(1f)); Switch(half, { half = it })
                }
                Field("Nota (opcional)", note, { note = it.take(120) }, Modifier.fillMaxWidth(), if (kind == Hr.SICK) "Dr. Pérez · trae el certificado" else "")
                Text(when {
                    days == 0 -> "Revisa las fechas."
                    kind == Hr.VACATION && bal != null && bal.entitled == 0 -> "Todavía no le tocan vacaciones (desde el ${bal.nextFrom?.let(::dayText)})."
                    kind == Hr.VACATION && bal != null -> "$days día${if (days > 1) "s" else ""} laborable${if (days > 1) "s" else ""} · le quedan ${bal.left} de ${bal.entitled}"
                    half -> "Medio día"
                    else -> "$days día${if (days > 1) "s" else ""} laborable${if (days > 1) "s" else ""}. En la asistencia no salen como falta."
                }, fontSize = 13.sp, color = if (kind == Hr.VACATION && bal != null && days > bal.left) MaterialTheme.colorScheme.error else AppTheme.extra.muted)
                if (request) Text("Le llega a quien aprueba los permisos. Te avisamos aquí cuando lo aprueben.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(onClick = {
                val id = who ?: return@EnterButton
                if (busy || a == null || b == null) return@EnterButton
                busy = true
                scope.launch {
                    runCatching { app.repo.saveLeave(id, kind, a, b, days.coerceAtLeast(1), half, note, request) }
                        .onSuccess { app.toast(if (request) "Pedido enviado" else "Permiso guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = !busy && days > 0 && u != null, shape = RoundedCornerShape(12.dp)) { Text(if (request) "Pedir" else "Guardar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

/** Lo que ve el empleado: sus días de vacaciones, sus permisos y pedir uno nuevo. */
@Composable
fun MyLeaveScreen() {
    val app = LocalAppState.current
    val me = app.user
    val users by app.repo.users.collectAsState()
    val leaves by remember { app.repo.leavesFlow }.collectAsState(emptyList())
    var asking by remember { mutableStateOf(false) }
    val u = me?.let { m -> users.firstOrNull { it.id == m.id } }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Mis vacaciones y permisos", onBack = { app.back() })
        if (u == null) { Text("Entra con tu usuario para ver tus vacaciones.", Modifier.padding(16.dp)); return@Column }
        val mine = leaves.filter { it.userId == u.id }
        val bal = Hr.vacationBalance(u.hiredAt, mine)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("Vacaciones", if (bal.entitled > 0) "${bal.left} días" else "—", if (bal.entitled > 0) "te quedan de ${bal.entitled}" else bal.nextFrom?.let { "desde el ${dayText(it)}" } ?: "falta tu fecha de entrada", modifier = Modifier.weight(1f))
                    Stat("Por aprobar", mine.count { it.status == Hr.REQUESTED }.toString(), "pedidos", Hr.Tone.WARN, Modifier.weight(1f))
                }
                GreenButton("Pedir vacaciones o permiso", Modifier.fillMaxWidth()) { asking = true }
                AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("Lo tuyo", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                    if (mine.isEmpty()) Text("Todavía no has pedido días.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
                    mine.forEachIndexed { i, l -> if (i > 0) Divider(); LeaveRow(app, l, null) }
                }
            }
        }
    }
    if (asking && u != null) LeaveDialog(fixedUser = u.id, request = true) { asking = false }
}

// ================= Préstamos =================

@Composable
fun LoansTab(wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val list by remember { app.repo.advancesFlow }.collectAsState(emptyList())
    var newLoan by remember { mutableStateOf(HrPreview.dialog == "prestamo") }
    LaunchedEffect(Unit) { if (HrPreview.dialog == "prestamo") HrPreview.dialog = null }
    val open = list.filter { it.amount > it.paidBack }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Stat("Te deben", Money.format(open.sumOf { it.amount - it.paidBack }, sym).substringBefore('.'), "${open.size} ${if (open.size == 1) "préstamo o avance" else "préstamos y avances"}", Hr.Tone.WARN, Modifier.weight(1f))
                Stat("Se descuenta en la próxima nómina", Money.format(open.sumOf { Payroll.installment(it.amount, it.installments, it.paidBack) }, sym).substringBefore('.'), "en cuotas", modifier = Modifier.weight(1f))
                if (wide) GreenButton("+ Nuevo préstamo") { newLoan = true }
            }
            if (!wide) GreenButton("+ Nuevo préstamo", Modifier.fillMaxWidth()) { newLoan = true }
            LoansCard(app, list, null)
            Text("Cada cuota se descuenta sola en la nómina y sale en el volante (\"Préstamo (cuota 2 de 6)\"). Si el empleado paga antes, toca \"Abonar o saldar\".",
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
    if (newLoan) LoanDialog(null) { newLoan = false }
}

@Composable
private fun LoansCard(app: AppState, list: List<Advance>, onNew: (() -> Unit)?) {
    val sym = app.settings.currencySymbol
    var repay by remember { mutableStateOf<Advance?>(null) }
    var showPaid by remember { mutableStateOf(false) }
    val open = list.filter { it.amount > it.paidBack }
    val paid = list.filter { it.amount <= it.paidBack }
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Préstamos y avances", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.weight(1f))
            if (onNew != null) Text("+ Nuevo", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.clickable { onNew() })
        }
        if (open.isEmpty()) Text("Nadie debe préstamos ni avances.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 8.dp))
        (open + if (showPaid) paid else emptyList()).forEachIndexed { i, a ->
            if (i > 0) Divider()
            val each = Hr.installmentOf(a.amount, a.installments)
            val done = Hr.paidInstallments(a)
            Column(Modifier.padding(vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${a.userName} · ${if (a.kind == Hr.LOAN) "Préstamo" else "Avance"}", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Money.format(a.amount, sym).substringBefore('.')} en ${a.installments} cuota${if (a.installments > 1) "s" else ""} de ${Money.plain(each).substringBefore('.')} · ${Time.shortDate(a.createdAt)}" +
                            if (a.note.isNotBlank()) " · ${a.note}" else "", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (a.amount > a.paidBack) Money.format(a.amount - a.paidBack, sym).substringBefore('.') else "Pagado", fontWeight = FontWeight.Black, fontSize = 14.5.sp, maxLines = 1, softWrap = false)
                        Text(if (a.amount > a.paidBack) "debe" else "", fontSize = 11.sp, color = AppTheme.extra.muted)
                    }
                }
                // Cuotas: cuántas ya se pagaron.
                Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(a.installments.toInt().coerceAtMost(48)) { k ->
                        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(if (k < done || a.amount <= a.paidBack) MaterialTheme.colorScheme.primary else AppTheme.extra.line))
                    }
                }
                if (a.amount > a.paidBack) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (done == 0) "Ninguna cuota pagada todavía" else "$done de ${a.installments} cuotas pagadas", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                    if (app.hrPay()) Text("Abonar o saldar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.clickable { repay = a }.padding(4.dp))
                }
            }
        }
        if (paid.isNotEmpty()) TextButton(onClick = { showPaid = !showPaid }) { Text(if (showPaid) "Ocultar los pagados" else "Ver los pagados (${paid.size})") }
    }
    repay?.let { a -> RepayDialog(a) { repay = null } }
}

/** El préstamo (lo que más le gustó al dueño): monto, cuotas, la cuota de cada pago y de dónde sale. */
@Composable
fun LoanDialog(fixedUser: Long?, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val cash by app.repo.openCash.collectAsState()
    val people = users.filter { it.active == 1L }
    var who by remember { mutableStateOf(fixedUser ?: HrPreview.user ?: people.firstOrNull()?.id) }
    var amount by remember { mutableStateOf(HrPreview.amount.also { HrPreview.amount = null }.orEmpty()) }
    var cuotas by remember { mutableStateOf("6") }
    var note by remember { mutableStateOf("") }
    var choice by rememberPayChoice(preferCash = true)
    var busy by remember { mutableStateOf(false) }
    val u = people.firstOrNull { it.id == who }
    val total = Money.parse(amount) ?: 0L
    val n = cuotas.toIntOrNull() ?: 0
    val each = if (n > 0) Hr.installmentOf(total, n.toLong()) else 0L
    val per = when (u?.payFreq) { Hr.WEEKLY -> "semana"; Bonus.MONTHLY -> "mes"; else -> "quincena" }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Préstamo" + (u?.let { " a ${it.name.substringBefore(' ')}" } ?: ""), fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fixedUser == null) SelectField("Empleado", u?.name.orEmpty(), people.map { it.name }, Modifier.fillMaxWidth()) { nm -> who = people.firstOrNull { it.name == nm }?.id }
                Two({ m -> Field("Monto", amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, m, "0.00", KeyboardType.Decimal, bold = true, prefix = sym) },
                    { m -> Field("Cuotas", cuotas, { cuotas = it.filter(Char::isDigit).take(2) }, m, "6", KeyboardType.Number) })
                // La cuota grande y clara.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(tone(Hr.Tone.WARN).second).padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text("Cuota de cada $per", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    Text(if (each > 0) Money.format(each, sym) else "—", fontWeight = FontWeight.Black, fontSize = 24.sp, color = tone(Hr.Tone.WARN).first, maxLines = 1)
                    if (n > 0 && total > 0) Text("$n cuota${if (n > 1) "s" else ""} · se descuentan solas en la nómina · termina " + loanEnd(u?.payFreq, n),
                        fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                if (u != null && each > 0 && u.salary > 0) {
                    val part = when (u.payFreq) { Hr.WEEKLY -> u.salary * 12 / 52; Bonus.MONTHLY -> u.salary; else -> u.salary / 2 }
                    if (each > part / 2) Text("La cuota es más de la mitad de lo que gana cada $per (${Money.format(part, sym)}): si no alcanza, lo que falta se descuenta en el próximo pago.", fontSize = 12.sp, color = AppTheme.extra.warn)
                }
                Field("Nota (opcional)", note, { note = it.take(80) }, Modifier.fillMaxWidth(), "Para la inscripción del niño")
                PayFromPicker(total, choice, { choice = it }, title = "¿De dónde sale?", otherLabel = "Por fuera")
            }
        },
        confirmButton = {
            Button(onClick = {
                val id = who ?: return@Button
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.giveLoan(id, total, n, note, choice.fromCash && cash != null, choice.bank) }
                        .onSuccess { app.toast("Préstamo guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = !busy && u != null && total > 0 && n in 1..48 && (!choice.fromCash || cash != null), shape = RoundedCornerShape(12.dp)) { Text("Dar préstamo") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

@Composable
private fun RepayDialog(a: Advance, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val left = a.amount - a.paidBack
    var amount by remember { mutableStateOf(Money.toInput(left)) }
    val cash by app.repo.openCash.collectAsState()
    val banks = if (app.can(Permission.BANKS)) app.repo.bankAccounts.collectAsState().value.filter { it.kind == Banks.BANK && it.active == 1L } else emptyList()
    var where by remember { mutableStateOf(if (cash != null) "caja" else "fuera") }
    var bank by remember { mutableStateOf(banks.firstOrNull()?.id) }
    var busy by remember { mutableStateOf(false) }
    val v = Money.parse(amount) ?: 0L
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Abonar o saldar", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${a.userName} debe ${Money.format(left, sym)}", fontWeight = FontWeight.Bold)
                Field("Paga ahora", amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, Modifier.fillMaxWidth(), "0.00", KeyboardType.Decimal, bold = true, prefix = sym)
                FieldLabel("¿A dónde entra?")
                Seg(listOfNotNull("caja" to "Caja", ("banco" to "Banco").takeIf { banks.isNotEmpty() }, "fuera" to "Por fuera"), where) { where = it }
                if (where == "banco") SelectField("Banco", banks.firstOrNull { it.id == bank }?.let { Banks.short(it) }.orEmpty(), banks.map { Banks.short(it) }, Modifier.fillMaxWidth()) { nm -> bank = banks.firstOrNull { Banks.short(it) == nm }?.id }
                if (where == "caja" && cash == null) Text("La caja de este equipo está cerrada.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                Text(if (v >= left) "Queda saldado: ya no se le descuenta nada." else "Le quedan ${Money.format((left - v).coerceAtLeast(0), sym)}: las cuotas siguen igual hasta saldarlo.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(onClick = {
                if (busy) return@EnterButton
                busy = true
                scope.launch {
                    runCatching { app.repo.repayAdvance(a.id, v, where == "caja", if (where == "banco") bank?.let { PayFrom(it) } else null) }
                        .onSuccess { app.toast("Pago guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                    busy = false
                }
            }, enabled = !busy && v in 1..left && (where != "caja" || cash != null) && (where != "banco" || bank != null), shape = RoundedCornerShape(12.dp)) { Text("Guardar pago") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

// ================= Aumento, horas extras y documentos =================

@Composable
private fun RaiseDialog(u: AppUser, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf("") }
    var day by remember { mutableStateOf(dayText(today())) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val v = Money.parse(amount) ?: 0L
    val d = parseDate(day)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Aumento a ${u.name.substringBefore(' ')}", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Salario de ahora: ${Money.format(u.salary, sym)} al mes", color = AppTheme.extra.muted, fontSize = 13.sp)
                Two({ m -> Field("Salario nuevo (mensual)", amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) }, m, "0.00", KeyboardType.Decimal, bold = true, prefix = sym) },
                    { m -> DateField("Desde el", day, { day = it }, m, future = true, title = "¿Desde cuándo el aumento?") })
                if (v > 0 && u.salary > 0) Text((if (v >= u.salary) "+" else "") + "${Money.format(v - u.salary, sym)} (${Math.round((v - u.salary) * 1000.0 / u.salary) / 10.0} %)",
                    fontWeight = FontWeight.Bold, color = if (v >= u.salary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                Field("Nota (opcional)", note, { note = it.take(120) }, Modifier.fillMaxWidth(), "Por su buen trabajo")
                Text("Queda en su historial. La nómina usa el salario nuevo desde ahora.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (busy || d == null) return@Button
                busy = true
                scope.launch { runCatching { app.repo.giveRaise(u.id, v, d, note) }.onSuccess { app.toast("Salario guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }; busy = false }
            }, enabled = !busy && v > 0 && d != null, shape = RoundedCornerShape(12.dp)) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

@Composable
private fun OvertimeDialog(u: AppUser, list: List<com.vitrinapos.db.HrOvertime>, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var day by remember { mutableStateOf(dayText(today())) }
    var hours by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val d = parseDate(day)
    val min = ((hours.replace(',', '.').toDoubleOrNull() ?: 0.0) * 60).toInt()
    val r = PayrollRates.parse(app.settings.payrollRates)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Horas extras", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Las del ponchado se cuentan solas. Aquí anotas las que no salen ahí.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                if (app.hrStaff()) {
                    Two({ m -> DateField("Día", day, { day = it }, m, title = "¿Qué día?") },
                        { m -> Field("Horas", hours, { hours = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5) }, m, "2", KeyboardType.Decimal) })
                    Field("Nota (opcional)", note, { note = it.take(80) }, Modifier.fillMaxWidth(), "Inventario")
                    if (min > 0 && u.salary > 0 && app.hrPay()) Text("Se le pagan ${Money.format(Hr.overtimePay(u.salary, min, r), sym)} (su hora con ${r.overtime.toString().removeSuffix(".0")} % de recargo)",
                        fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                if (list.isNotEmpty()) {
                    Text("Anotadas", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    list.take(12).forEach { o ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${dayText(LocalDate.parse(o.day))} · ${hoursText(o.minutes.toInt())}" + if (o.note.isNotBlank()) " · ${o.note}" else "", fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (app.hrStaff()) TextButton(onClick = { scope.launch { runCatching { app.repo.voidOvertime(o.id) }.onFailure { app.toast(it.message ?: "No se pudo") } } }) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (app.hrStaff()) com.vitrinapos.ui.components.EnterButton(onClick = {
                if (busy || d == null) return@EnterButton
                busy = true
                scope.launch { runCatching { app.repo.saveOvertime(u.id, d, min, note) }.onSuccess { app.toast("Horas extras anotadas"); hours = ""; note = "" }.onFailure { app.toast(it.message ?: "No se pudo") }; busy = false }
            }, enabled = !busy && d != null && min > 0, shape = RoundedCornerShape(12.dp)) { Text("Anotar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

@Composable
private fun DocDialog(u: AppUser, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val files = com.vitrinapos.platform.rememberFileExchange()
    var kind by remember { mutableStateOf(Hr.DOC_ID) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun add(file: String?) {
        if (file == null) { app.toast("No se pudo guardar el archivo"); busy = false; return }
        scope.launch {
            runCatching { app.repo.saveHrDoc(u.id, kind, name.ifBlank { Hr.docLabel(kind) + if (kind == Hr.DOC_SICK) " ${dayText(today()).take(5)}" else "" }, file) }
                .onSuccess { app.toast("Documento guardado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
            busy = false
        }
    }
    val picker = com.vitrinapos.platform.rememberImagePicker { temp ->
        if (temp == null) { busy = false; return@rememberImagePicker }
        scope.launch { val f = runCatching { app.repo.importHrFile(temp, pdf = false) }.getOrNull(); temp.delete(); add(f) }
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Agregar documento", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SelectField("Qué es", Hr.docLabel(kind), Hr.docKinds.map(Hr::docLabel), Modifier.fillMaxWidth()) { l -> kind = Hr.docKinds.first { Hr.docLabel(it) == l } }
                Field("Nombre (opcional)", name, { name = it.take(60) }, Modifier.fillMaxWidth(), if (kind == Hr.DOC_ID) "Cédula (2 lados)" else Hr.docLabel(kind))
                Text("Una foto (tómala con la cámara o elígela) o un PDF.", fontSize = 12.sp, color = AppTheme.extra.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LightButton(if (picker.canTakePhoto) "📷 Foto" else "🖼 Imagen", Modifier.weight(1f)) { busy = true; if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }
                    LightButton("📄 PDF", Modifier.weight(1f)) {
                        busy = true
                        files.open(arrayOf("application/pdf"), { input ->
                            val temp = java.io.File.createTempFile("doc", ".pdf")
                            temp.outputStream().use { input.copyTo(it) }
                            scope.launch { val f = runCatching { app.repo.importHrFile(temp, pdf = true) }.onFailure { app.toast(it.message ?: "No se pudo") }.getOrNull(); temp.delete(); if (f != null) add(f) else busy = false }
                        }) { ok -> if (!ok) busy = false }
                    }
                }
                if (busy) Text("Guardando…", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

// ================= Volante de pago =================

/** El volante como en la maqueta: la cabecera verde, ingresos, descuentos, el neto y cómo se pagó. */
@Composable
fun PayslipCard(slip: Hr.Payslip, sym: String, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, ex.line, RoundedCornerShape(14.dp))) {
        Column(Modifier.fillMaxWidth().background(if (ex.isDark) G.copy(alpha = 0.6f) else G).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("VOLANTE DE PAGO", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            Text(slip.name + if (slip.job.isNotBlank()) " · ${slip.job}" else "", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(slip.period, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
        }
        @Composable fun head(t: String) = Text(t, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = ex.muted, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
        val ink = MaterialTheme.colorScheme.onSurface
        @Composable fun line(a: String, v: String, bold: Boolean) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(a, fontSize = 12.5.sp, color = ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(v, fontSize = 12.5.sp, color = ink, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false)
        }
        head("INGRESOS")
        slip.income.forEach { (a, v) -> line(a, Money.plain(v), true) }
        head("DESCUENTOS")
        slip.deductions.forEach { (a, v) -> line(a, "−" + Money.plain(v), false) }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(1.dp).background(ex.line))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Neto a pagar", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                com.vitrinapos.ui.components.FitText(Money.format(slip.net, sym), 16.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, minSize = 11.sp)
            }
        }
        Text(slip.paidHow, fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp))
    }
}

/** Ver el volante pagado de un empleado y enviárselo (WhatsApp o PDF). */
@Composable
private fun PayslipViewDialog(l: PayLine, from: Long, to: Long, paidAt: Long?, u: AppUser, onDone: () -> Unit) {
    val app = LocalAppState.current
    val slip = Hr.payslip(l, from, to, PayrollRates.parse(app.settings.payrollRates), u, paidAt != null)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PayslipCard(slip, app.settings.currencySymbol, Modifier.fillMaxWidth())
                SendPayslipButtons(l, from, to, paidAt, u)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

/** WhatsApp (el volante en texto, directo a su número) y PDF (para compartir o imprimir). */
@Composable
fun SendPayslipButtons(l: PayLine, from: Long, to: Long, paidAt: Long?, u: AppUser?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val number = u?.phone?.let { whatsappNumber(it, s.whatsappCountry) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (number != null) LightButton("WhatsApp", Modifier.weight(1f)) {
            val slip = Hr.payslip(l, from, to, PayrollRates.parse(s.payrollRates), u, paidAt != null)
            val text = java.net.URLEncoder.encode(Hr.payslipText(slip, s.businessName, s.currencySymbol), "UTF-8").replace("+", "%20")
            if (app.platform.openUrl("https://wa.me/$number?text=$text")) {
                if (paidAt != null && app.hrPay()) scope.launch { runCatching { app.repo.markPayslipSent(l.userId, from, to, "WhatsApp") } }
            } else app.toast("No se pudo abrir WhatsApp")
        }
        LightButton("PDF", Modifier.weight(1f)) {
            scope.launch {
                runCatching { app.payslipsPdf(listOf(l), from, to, paidAt) }.onSuccess { f -> app.openPdf(f, "Volante ${l.name}") }.onFailure { app.toast(it.message ?: "No se pudo") }
            }
        }
    }
    if (u != null && u.email.isNotBlank() && app.graph.cloud != null) Text("Por correo le llega solo al pagar la nómina (${u.email}).", fontSize = 12.sp, color = AppTheme.extra.muted)
}

/** Después de pagar la nómina: enviar cada volante a un toque (los que tienen correo ya lo reciben solos desde la nube). */
@Composable
fun SendPayslipsDialog(lines: List<PayLine>, from: Long, to: Long, paidAt: Long, onDone: () -> Unit) {
    val app = LocalAppState.current
    val people = app.repo.users.collectAsState().value.associateBy { it.id }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Enviar los volantes", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val mail = lines.count { people[it.userId]?.email?.isNotBlank() == true }
                if (app.graph.cloud != null && mail > 0) Text("$mail ${if (mail == 1) "empleado lo recibe" else "empleados lo reciben"} por correo, solo. A los demás, envíaselo por WhatsApp:", fontSize = 13.sp, color = AppTheme.extra.muted)
                else Text("Envíale a cada uno su volante por WhatsApp o en PDF:", fontSize = 13.sp, color = AppTheme.extra.muted)
                lines.forEach { l ->
                    Text("${l.name} · ${Money.format(l.net, app.settings.currencySymbol)}", fontWeight = FontWeight.Bold)
                    SendPayslipButtons(l, from, to, paidAt, people[l.userId])
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDone) { Text("Listo") } },
    )
}

/** Volantes de pago (A4, uno por página), con el diseño de la pantalla. */
suspend fun AppState.payslipsPdf(lines: List<PayLine>, from: Long, to: Long, paidAt: Long?): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val rates = PayrollRates.parse(s.payrollRates)
    val people = repo.users.value.associateBy { it.id }
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, if (lines.size == 1) com.vitrinapos.ui.components.safeFileName("Volante ${lines[0].name}") + ".pdf" else "Volantes ${Time.date(from).replace('/', '-')}.pdf")
        platform.writePdf(f) { p ->
            lines.forEachIndexed { i, l ->
                if (i > 0) p.newPage()
                val u = people[l.userId]
                val slip = Hr.payslip(l, from, to, rates, u, paidAt != null)
                val w = p.pageWidth
                var y = 56f
                p.text(48f, y, s.businessName, 15f, bold = true); y += 14f
                if (s.taxId.isNotBlank()) { p.text(48f, y, "RNC ${s.taxId}", 9f, color = 0xFF55605C); y += 12f }
                y += 12f
                p.rect(48f, y, w - 96f, 62f, 0xFF11796A, 8f)
                p.text(62f, y + 17f, "VOLANTE DE PAGO", 8.5f, bold = true, color = 0xFFCFE9E2)
                p.text(62f, y + 34f, slip.name + if (slip.job.isNotBlank()) " · ${slip.job}" else "", 13f, bold = true, color = 0xFFFFFFFF)
                p.text(62f, y + 50f, slip.period, 9.5f, color = 0xFFCFE9E2)
                y += 82f
                listOfNotNull(u?.cedula?.takeIf { it.isNotBlank() }?.let { "Cédula: $it" }, u?.nss?.takeIf { it.isNotBlank() }?.let { "NSS: $it" },
                    u?.hiredAt?.takeIf { it > 0 }?.let { "Entró: ${Time.date(it)}" }).joinToString(" · ").takeIf { it.isNotBlank() }?.let { p.text(48f, y, it, 9.5f, color = 0xFF55605C); y += 20f }
                fun row(a: String, v: String, bold: Boolean = false) {
                    p.text(60f, y, a, 10f, bold = bold); p.text(w - 60f, y, v, 10f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 7f
                    p.line(60f, y, w - 60f, y, 0xFFE1E7E5, 0.5f); y += 12f
                }
                p.text(48f, y, "INGRESOS", 9f, bold = true, color = 0xFF5F6B68); y += 15f
                slip.income.forEach { (a, v) -> row(a, Money.plain(v)) }
                row("Total devengado", Money.format(slip.gross, sym), bold = true)
                y += 8f
                p.text(48f, y, "DESCUENTOS", 9f, bold = true, color = 0xFF5F6B68); y += 15f
                slip.deductions.forEach { (a, v) -> row(a, "−" + Money.plain(v)) }
                row("Total de descuentos", "−" + Money.format(slip.gross - slip.net, sym), bold = true)
                y += 8f
                p.rect(48f, y - 4f, w - 96f, 30f, 0xFFE2F3EE, 6f)
                p.text(62f, y + 15f, "NETO A PAGAR", 11f, bold = true); p.text(w - 62f, y + 15f, Money.format(slip.net, sym), 13f, bold = true, color = 0xFF11796A, align = PdfCanvas.TextAlign.Right)
                y += 46f
                p.text(48f, y, slip.paidHow + (paidAt?.let { " · ${Time.longDate(it)}" } ?: ""), 9.5f, color = 0xFF55605C)
                y += 80f
                p.line(48f, y, 250f, y, 0xFF1B2421); p.line(w - 250f, y, w - 48f, y, 0xFF1B2421); y += 14f
                p.text(48f, y, "Recibí conforme: ${l.name}", 9.5f); p.text(w - 250f, y, "Entregado por", 9.5f)
            }
        }
        f
    }
}
