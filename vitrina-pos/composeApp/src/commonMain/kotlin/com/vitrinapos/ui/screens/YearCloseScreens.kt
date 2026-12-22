package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AssetRow
import com.vitrinapos.data.LoanRow
import com.vitrinapos.data.Money
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.YearEnd
import com.vitrinapos.data.YearReport
import com.vitrinapos.data.sheets
import com.vitrinapos.data.yearReport
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Cierre del año (68) =================

/** Para las capturas: el año y la hoja que se abre sola. */
object YearClosePreview {
    var year: Int? = null
    /** "asset" (Nuevo equipo), "draw" (Anotar un retiro), "pay" (Pagar cuota), "close" (¿Cerrar el año?). */
    var sheet: String? = null
    /** Lo que se escribe solo en la hoja (para que la captura se parezca a la maqueta). */
    var assetDraft: Triple<String, String, Long>? = null
}

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private val MONTHS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
private val MONTHS_LONG = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

private fun monthYear(iso: String) = runCatching { LocalDate.parse(iso) }.getOrNull()?.let { MONTHS[it.monthNumber - 1].replaceFirstChar(Char::uppercase) + " " + it.year } ?: iso
private fun dayMonth(ms: Long) = Time.local(ms).date.let { "${it.dayOfMonth} ${MONTHS[it.monthNumber - 1]}" }
private fun dmy(d: LocalDate) = "${d.dayOfMonth}/${d.monthNumber}/${d.year}"

/** El dueño: un administrador (o el negocio sin usuarios). Solo él cierra y reabre el año. */
private fun AppState.isOwner(): Boolean = repo.currentUser.value.let { it == null || it.role == Roles.ADMIN }

// ---------- Piezas ----------

@Composable
private fun YLine(a: String, b: String, bold: Boolean = false, color: Color = Color.Unspecified, last: Boolean = false, valueBold: Boolean = bold, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(a, Modifier.weight(1f), fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.width(10.dp))
        Text(b, fontSize = 14.sp, fontWeight = if (valueBold) FontWeight.ExtraBold else FontWeight.Normal, color = color, maxLines = 1)
    }
    if (!last) Divider()
}

@Composable
private fun YTotal(a: String, b: String, color: Color = Color.Unspecified) {
    Box(Modifier.fillMaxWidth().padding(top = 2.dp).height(2.dp).background(MaterialTheme.colorScheme.onSurface))
    Row(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 3.dp)) {
        Text(a, Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
        Text(b, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = color)
    }
}

@Composable
private fun YTitle(t: String, modifier: Modifier = Modifier) = Text(t, modifier.padding(bottom = 4.dp), fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)

@Composable
private fun YSection(t: String) = Text(t, Modifier.padding(top = 10.dp), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted, letterSpacing = 0.4.sp)

@Composable
private fun YNote(text: AnnotatedString, fg: Color, bg: Color, modifier: Modifier = Modifier, bold: Boolean = false) {
    Text(text, modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 12.dp, vertical = 9.dp),
        color = fg, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Normal)
}

@Composable private fun YNote(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier, bold: Boolean = false) = YNote(AnnotatedString(text), fg, bg, modifier, bold)
@Composable private fun warnNote(text: AnnotatedString) = YNote(text, AppTheme.extra.warn, AppTheme.extra.warnSoft)
@Composable private fun okNote(text: String) = YNote(text, AppTheme.extra.ok, AppTheme.extra.okSoft, bold = true)
@Composable private fun infoNote(text: AnnotatedString) { val (fg, bg) = infoColors(); YNote(text, fg, bg) }

/** "Se anota como **retiro del dueño**. No cuenta como gasto." */
private fun rich(vararg parts: Pair<String, Boolean>) = buildAnnotatedString {
    parts.forEach { (t, b) -> if (b) withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(t) } else append(t) }
}

/** Opciones una al lado de otra; la elegida en verde. [selected] -1 = ninguna. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, tag: String? = null, fontSize: androidx.compose.ui.unit.TextUnit = 13.5.sp, onSelect: (Int) -> Unit) {
    val line = AppTheme.extra.line
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).border(1.5.dp, line, RoundedCornerShape(12.dp))) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            if (i > 0) Box(Modifier.width(1.5.dp).fillMaxHeight().background(line))
            Box(
                Modifier.weight(1f).fillMaxHeight().background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                    .clickable { onSelect(i) }.then(if (tag != null) Modifier.testTag("$tag-$i") else Modifier).padding(horizontal = 6.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, fontWeight = FontWeight.ExtraBold, fontSize = fontSize, textAlign = TextAlign.Center,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun IconBox(icon: String) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Text(icon, fontSize = 18.sp)
    }
}

@Composable
private fun Link(text: String, color: Color = MaterialTheme.colorScheme.primary, tag: String? = null, onClick: () -> Unit) {
    Text(text, Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(horizontal = 4.dp, vertical = 4.dp),
        color = color, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
}

@Composable
private fun TwoButtons(left: String, right: String?, leftEnabled: Boolean = true, rightEnabled: Boolean = true, rightTag: String? = null, onLeft: () -> Unit, onRight: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onLeft, enabled = leftEnabled, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) {
            Text(left, fontWeight = FontWeight.ExtraBold, maxLines = 2, textAlign = TextAlign.Center)
        }
        if (right != null) Button(onClick = onRight, enabled = rightEnabled, modifier = Modifier.weight(1f).height(48.dp).then(if (rightTag != null) Modifier.testTag(rightTag) else Modifier),
            shape = RoundedCornerShape(12.dp)) { Text(right, fontWeight = FontWeight.ExtraBold, maxLines = 2, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun YScroll(wide: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.then(if (wide) Modifier else Modifier.widthIn(max = 720.dp)).fillMaxSize().touchVerticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Dos columnas en la computadora (la de la izquierda un poco más ancha), una debajo de otra en el celular. */
@Composable
private fun TwoCols(wide: Boolean, left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp), content = left)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), content = right)
    } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { left(); right() }
}

/** El informe del año (se vuelve a calcular con [refresh]). */
@Composable
private fun rememberYearReport(year: Int, refresh: Int): YearReport? {
    val app = LocalAppState.current
    val r by produceState<YearReport?>(null, year, refresh, app.settings.openingCapital, app.settings.taxAdvances, app.settings.taxpayerKind) {
        value = runCatching { app.repo.yearReport(year) }.getOrNull()
    }
    return r
}

// ---------- La pestaña "Cierre del año" ----------

@Composable
fun YearCloseTab(year: Int, wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    var refresh by remember { mutableIntStateOf(0) }
    var closing by remember { mutableStateOf(YearClosePreview.sheet == "close") }
    var reopening by remember { mutableStateOf(false) }
    val r = rememberYearReport(year, refresh)
    if (r == null) { YScroll(wide) { Text("Calculando…", color = AppTheme.extra.muted) }; return }
    val nm = r.numbers
    fun p(c: Long) = YearEnd.pesos(c, sym)
    val steps = r.steps
    val checklist: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("cierre-lista"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cierre del año $year", fontWeight = FontWeight.ExtraBold, fontSize = 16.5.sp)
                    Text(if (r.closed) "Cerrado: nadie puede cambiar lo de $year" else "Te faltan ${r.missing} de 7 pasos · ${YearEnd.dueText(r.kind, year)}",
                        fontSize = 12.5.sp, color = AppTheme.extra.muted)
                }
                Spacer(Modifier.width(8.dp))
                if (r.closed) com.vitrinapos.ui.components.Pill("Cerrado", AppTheme.extra.ok, AppTheme.extra.okSoft)
                else com.vitrinapos.ui.components.Pill("Abierto", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer)
            }
            Spacer(Modifier.height(4.dp))
            val loans = r.loans.size
            val list = listOf(
                Triple("Meses al día", if (r.current && !steps[0]) "El año no ha terminado · ${r.monthsDone} meses con movimiento" else "Ventas y gastos de los ${r.monthsExpected} meses", 1),
                Triple("Equipos del negocio", if (r.assets.isEmpty()) "Computadoras, vitrinas, aires… (anota los que tienes)" else "${r.assets.size} equipo${if (r.assets.size == 1) "" else "s"} · desgaste ${p(nm.wear)}", 2),
                Triple("Préstamos y lo que sacas para ti",
                    if (loans == 0 && r.draws.isEmpty()) "Anota lo que debes y lo que sacas para ti"
                    else "$loans préstamo${if (loans == 1) "" else "s"} · ${p(nm.draws)} retirados", 3),
                Triple(if (wide) "Contar el inventario al 31/12" else "Contar el inventario", r.count?.let { "Contado el ${dayMonth(it.createdAt)} · conteo #${it.number}" } ?: "Usa el conteo de Inventario", 4),
                Triple("Balance general", if (r.balance.balances) "Cuadra ✓" else "No cuadra por ${p(kotlin.math.abs(r.balance.diff))}", 5),
                Triple("Ayuda para la declaración", "IR-1 (persona) o IR-2 (empresa) y anticipos", 6),
                Triple("Cerrar el año", r.close?.takeIf { r.closed }?.let { "Cerrado el ${dayMonth(it.closedAt ?: 0)} por ${it.closedBy}" } ?: "Bloquea $year para que nadie lo cambie", 7),
            )
            list.forEachIndexed { i, (title, sub, n) ->
                if (i > 0) Divider()
                val done = steps[i]
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("paso-$n"), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary), contentAlignment = Alignment.Center) {
                        Text(if (done) "✓" else "$n", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = if (wide) 14.5.sp else 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(sub, fontSize = if (wide) 12.5.sp else 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    when (n) {
                        1 -> Text("${r.monthsDone} de ${r.monthsExpected}", Modifier.clip(RoundedCornerShape(99.dp)).background(if (done) AppTheme.extra.okSoft else MaterialTheme.colorScheme.tertiaryContainer)
                            .clickable { app.open(Screen.DgiiReports) }.padding(horizontal = 10.dp, vertical = 3.dp),
                            color = if (done) AppTheme.extra.ok else MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                        4 -> Link(if (done) "Ver ›" else "Contar ›") {
                            if (app.can(Permission.ADJUST_STOCK)) app.open(if (done) Screen.StockCountDetail(r.count!!.id) else Screen.StockCount)
                            else app.toast("Contar el inventario pide el permiso de Inventario")
                        }
                        7 -> if (r.closed) Link("Reabrir", tag = "cierre-reabrir") {
                            if (app.isOwner()) reopening = true else app.toast("Solo el dueño puede reabrir el año")
                        } else Link("Cerrar", AppTheme.extra.muted, tag = "cierre-cerrar") {
                            if (app.isOwner()) closing = true else app.toast("Solo el dueño puede cerrar el año")
                        }
                        else -> Link("Ver ›", tag = "ver-$n") { app.open(Screen.YearClose(year, n)) }
                    }
                }
            }
        }
    }
    val numbers: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("El año $year en números")
            YLine("Ventas (sin ITBIS)", p(nm.sales), valueBold = true)
            if (nm.otherIncome != 0L) YLine("Otros ingresos (intereses de préstamos)", p(nm.otherIncome))
            YLine(if (nm.profit < 0) "Pérdida del año" else "Ganancia del año", p(nm.profit), valueBold = true, color = if (nm.profit < 0) MaterialTheme.colorScheme.error else AppTheme.extra.ok)
            YLine("Desgaste de equipos", p(nm.wear))
            YLine("Lo que sacaste para ti", p(nm.draws))
            YLine("Lo que tiene el negocio (capital)", p(r.balance.capital), valueBold = true, last = true)
            if (r.current) Text("El año no ha terminado: los números van al día de hoy.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Para el contador (una vez al año)")
            val name = "Cierre del año $year · ${app.settings.businessName}".replace('/', '-')
            suspend fun bytes() = Sheets.writeXlsx(YearEnd.sheets(r, app.settingsNow.businessName))
            YLine("📊 Excel: balance, resultados, equipos y préstamos", "✓", color = AppTheme.extra.ok)
            YLine("📄 PDF: estados para firmar", "✓", color = AppTheme.extra.ok, onClick = {
                scope.launch { runCatching { app.openPdf(app.yearPdf(r, statements = true), "Estados $year") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            })
            YLine("🧾 606 de cada mes (en Reportes DGII)", "✓", color = AppTheme.extra.ok, last = true, onClick = { app.open(Screen.DgiiReports) })
            TwoButtons("Descargar", "📧 Enviar al contador", onLeft = {
                scope.launch {
                    runCatching { val b = bytes(); files.saveAs("$name.xlsx", XLSX, { it.write(b) }) { ok -> if (ok) app.toast("Excel guardado") } }
                        .onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, onRight = {
                scope.launch {
                    runCatching {
                        val b = bytes()
                        val f = withContext(app.platform.io) { java.io.File(app.repo.docsDir, "$name.xlsx").also { it.writeBytes(b) } }
                        val email = app.settingsNow.accountantEmail
                        app.platform.shareFile(f, XLSX, "Cierre del año $year" + if (email.isNotBlank()) " para $email" else "")
                    }.onFailure { app.toast(it.message ?: "No se pudo") }
                }
            })
        }
    }
    YScroll(wide) { TwoCols(wide, checklist, numbers) }
    if (closing) CloseYearSheet(r, onDismiss = { closing = false; YearClosePreview.sheet = null }) { closing = false; YearClosePreview.sheet = null; refresh++ }
    if (reopening) {
        var reason by remember { mutableStateOf("") }
        AdaptiveSheet(onDismiss = { reopening = false }, width = 460.dp) {
            Text("¿Reabrir el año $year?", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text("Lo de $year se podrá cambiar otra vez. Queda anotado en la actividad, con tu nombre.", fontSize = 13.5.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(8.dp))
            TextInput(reason, { reason = it.take(120) }, "¿Por qué? (opcional)")
            TwoButtons("Todavía no", "Reabrir $year", onLeft = { reopening = false }, onRight = {
                scope.launch {
                    runCatching { app.repo.reopenYear(year, reason) }.onSuccess { app.toast("El año $year está abierto otra vez"); reopening = false; refresh++ }
                        .onFailure { app.toast(it.message ?: "No se pudo") }
                }
            })
        }
    }
}

@Composable
private fun CloseYearSheet(r: YearReport, onDismiss: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val y = r.year
    var busy by remember { mutableStateOf(false) }
    val names = listOf("los meses al día", "los equipos del negocio", "los préstamos y retiros", "contar el inventario", "que cuadre el balance", "la ayuda para la declaración")
    val missing = r.steps.take(6).mapIndexedNotNull { i, ok -> if (ok) null else "${names[i]} (paso ${i + 1})" }
    AdaptiveSheet(onDismiss = onDismiss, width = 470.dp, tag = "cerrar-hoja") {
        Text("¿Cerrar el año $y?", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(
                rich("• Ventas, compras, gastos y caja de $y quedan " to false, "bloqueados" to true, "." to false),
                rich("• El inventario contado queda como inicio de ${y + 1}." to false),
                rich("• Lo que debes y te deben pasa a ${y + 1}." to false),
                rich("• Solo el dueño puede reabrirlo, y queda anotado." to false),
            ).forEach { Text(it, fontSize = 14.sp, lineHeight = 21.sp) }
        }
        if (missing.isNotEmpty()) warnNote(AnnotatedString("Te falta: " + missing.joinToString(", ") + "."))
        TwoButtons("Todavía no", "Cerrar $y", rightEnabled = !busy, rightTag = "cerrar-ok", onLeft = onDismiss, onRight = {
            busy = true
            scope.launch {
                runCatching { app.repo.closeYear(y) }.onSuccess { app.toast("Año $y cerrado"); onDone() }
                    .onFailure { busy = false; app.toast(it.message ?: "No se pudo cerrar") }
            }
        })
    }
}

// ---------- Las pantallas de cada paso ----------

@Composable
fun YearCloseScreen(year: Int, part: Int) {
    val app = LocalAppState.current
    var refresh by remember { mutableIntStateOf(0) }
    val r = rememberYearReport(year, refresh)
    var sheet by remember { mutableStateOf(YearClosePreview.sheet) }
    var editAsset by remember { mutableStateOf<AssetRow?>(null) }
    var newAsset by remember { mutableStateOf(YearClosePreview.sheet == "asset") }
    val title = when (part) { 2 -> "Equipos del negocio"; 3 -> "Préstamos y lo que sacas para ti"; 5 -> "Balance general"; else -> "Ayuda para la declaración" }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 900.dp
            val shortTitle = if (!wide && part == 3) "Préstamos y retiros" else if (!wide && part == 6) "Declaración" else if (!wide && part == 2) "Equipos" else title
            Column(Modifier.fillMaxSize()) {
                ScreenHeader(shortTitle, subtitle = "Cierre del año $year · paso $part", onBack = { app.back() }) {
                    if (part == 2 && wide) Button(onClick = { editAsset = null; newAsset = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("agregar-equipo")) {
                        Text("+ Agregar equipo", fontWeight = FontWeight.ExtraBold)
                    }
                }
                if (r == null) { YScroll(wide) { Text("Calculando…", color = AppTheme.extra.muted) }; return@Column }
                Box(Modifier.weight(1f)) {
                    when (part) {
                        2 -> AssetsPart(r, wide, editing = newAsset || editAsset != null, form = {
                            AssetForm(editAsset, onDone = { saved -> newAsset = false; editAsset = null; YearClosePreview.sheet = null; if (saved) refresh++ })
                        }, onNew = { editAsset = null; newAsset = true }, onEdit = { editAsset = it; newAsset = false })
                        3 -> LoansPart(r, wide, sheet, { sheet = it }) { refresh++ }
                        5 -> BalancePart(r, wide) { refresh++ }
                        else -> TaxPart(r, wide)
                    }
                }
            }
        }
    }
}

// ---------- Paso 2: equipos ----------

@Composable
private fun AssetsPart(r: YearReport, wide: Boolean, editing: Boolean, form: @Composable () -> Unit, onNew: () -> Unit, onEdit: (AssetRow) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val list: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("equipos-lista"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle(if (r.assets.isEmpty()) "Ningún equipo todavía" else "${r.assets.size} equipo${if (r.assets.size == 1) "" else "s"}")
            if (r.assets.isEmpty()) Text("Anota lo que compraste para trabajar y dura años: la computadora, la vitrina, el aire, el carro. No es gasto de una vez: se desgasta un poco cada año.",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            r.assets.forEachIndexed { i, a ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { onEdit(a) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBox(a.kind.icon)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.a.name, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${monthYear(a.a.boughtOn)} · ${if (wide) "categoría" else "cat."} ${a.a.category} · ${YearEnd.ratePct(a.a.category.toInt())} %", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(YearEnd.pesos(a.a.cost, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                        Text((if (r.current) "vale hoy " else "vale al 31/12 ") + YearEnd.plain(a.value), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    }
                }
            }
            if (r.assets.isNotEmpty()) YTotal("Desgaste de ${r.year} (cuenta como gasto)", YearEnd.pesos(r.numbers.wear, sym), MaterialTheme.colorScheme.tertiary)
            if (!wide) OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp).testTag("agregar-equipo"), shape = RoundedCornerShape(12.dp)) {
                Text("+ Agregar equipo", fontWeight = FontWeight.ExtraBold)
            }
        }
        infoNote(rich("💡 Si pagas un equipo con el efectivo de la caja, en " to false, "Caja → Gasto" to true,
            " marca \"¿Esto es un equipo del negocio?\" y Vitrina lo pone aquí solo." to false).let { it })
    }
    if (wide) YScroll(true) {
        TwoCols(true, list) {
            if (editing) form()
            else AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
                YTitle("¿Qué es un equipo del negocio?")
                Text("Lo que compras para trabajar y te dura años. La DGII no deja ponerlo como gasto de una vez: cada año se desgasta un por ciento según su categoría, y ese desgaste sí es gasto.",
                    fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 19.sp)
                Spacer(Modifier.height(6.dp))
                listOf(1, 2, 3).forEach { c ->
                    YLine("Categoría $c · " + when (c) { 1 -> "edificios"; 2 -> "computadoras, muebles y vehículos"; else -> "otros equipos y máquinas" }, "${YearEnd.ratePct(c)} %", last = c == 3)
                }
            }
        }
    } else {
        YScroll(false) { list() }
        if (editing) AdaptiveSheet(onDismiss = { }, maxHeight = 720.dp, tag = "equipo-hoja") { _ ->
            androidx.compose.runtime.CompositionLocalProvider(LocalInSheet provides true) {
                Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) { form() }
            }
        }
    }
}

/** Equipo nuevo o cambiado: en la computadora es la tarjeta de la derecha; en el celular, una hoja de abajo. */
@Composable
private fun AssetForm(row: AssetRow?, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val draft = YearClosePreview.assetDraft.takeIf { row == null }
    var name by remember(row) { mutableStateOf(row?.a?.name ?: draft?.first ?: "") }
    var date by remember(row) { mutableStateOf(row?.a?.boughtOn?.let { runCatching { dmy(LocalDate.parse(it)) }.getOrNull() } ?: draft?.second ?: Time.date(Time.now())) }
    var cost by remember(row) { mutableStateOf(row?.a?.cost ?: draft?.third) }
    var kind by remember(row) { mutableStateOf(YearEnd.kind(row?.a?.kind ?: "computadoras")) }
    var gone by remember(row) { mutableStateOf(row?.a?.disposedOn?.let { runCatching { dmy(LocalDate.parse(it)) }.getOrNull() } ?: "") }
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val day = Payroll.parseDay(date)
    val goneDay = gone.takeIf { it.isNotBlank() }?.let { Payroll.parseDay(it) }
    val content: @Composable ColumnScope.() -> Unit = {
        Text(if (row == null) "Nuevo equipo" else "Cambiar equipo", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(6.dp))
        TextInput(name, { name = it.take(80) }, "Nombre", placeholder = "Computadora de la caja")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.vitrinapos.ui.components.DatePickerField(date, { date = it }, "Fecha de compra", Modifier.weight(1f), error = if (day == null) "Ej.: 10/12/2026" else null)
            MoneyInput(cost, { cost = it }, "Costo (sin ITBIS)", Modifier.weight(1f))
        }
        DropdownField("Tipo", kind, YearEnd.kinds, { it.label }, { k -> if (k != null) kind = k }, noneLabel = null)
        if (row != null) com.vitrinapos.ui.components.DatePickerField(gone, { gone = it }, "Salió del negocio (vendido o botado) · opcional", error = if (gone.isNotBlank() && goneDay == null) "Ej.: 30/6/2026" else null,
            title = "¿Cuándo salió del negocio?", noneLabel = "Sigue en el negocio")
        okNote(YearEnd.rateText(kind.category))
        TwoButtons("Cancelar", "✓ Guardar", rightEnabled = !busy && name.isNotBlank() && day != null && (cost ?: 0) > 0, rightTag = "equipo-guardar", onLeft = { onDone(false) }, onRight = {
            busy = true
            scope.launch {
                runCatching { app.repo.saveAsset(row?.a?.id, name, kind.key, day!!, cost ?: 0, goneDay) }
                    .onSuccess { app.toast(if (row == null) "Equipo anotado" else "Equipo cambiado"); onDone(true) }
                    .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
            }
        })
        if (row != null) TextButton(onClick = { asking = true }, modifier = Modifier.fillMaxWidth()) { Text("Quitar este equipo", color = MaterialTheme.colorScheme.error) }
    }
    if (LocalInSheet.current) Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    else AppCard(Modifier.fillMaxWidth().testTag("equipo-form"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
    if (asking) com.vitrinapos.ui.components.ConfirmDialog(
        title = "¿Quitar ${row?.a?.name}?", message = "Sale de la lista y del balance. Si lo vendiste o lo botaste, mejor pon la fecha en que salió.",
        confirm = "Quitar", destructive = true,
        onConfirm = {
            asking = false
            scope.launch { runCatching { app.repo.deleteAsset(row!!.a.id) }.onSuccess { app.toast("Equipo quitado"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") } }
        },
        onDismiss = { asking = false },
    )
}

/** El formulario va dentro de la hoja del celular (sin el borde de tarjeta). */
private val LocalInSheet = androidx.compose.runtime.compositionLocalOf { false }

// ---------- Paso 3: préstamos y retiros ----------

@Composable
private fun LoansPart(r: YearReport, wide: Boolean, sheet: String?, setSheet: (String?) -> Unit, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var paying by remember { mutableStateOf<LoanRow?>(if (sheet == "pay") r.loans.firstOrNull() else null) }
    var editing by remember { mutableStateOf<LoanRow?>(null) }
    var newLoan by remember { mutableStateOf(false) }
    var drawing by remember { mutableStateOf(sheet == "draw") }
    var voiding by remember { mutableStateOf<com.vitrinapos.db.OwnerDraw?>(null) }
    var all by remember { mutableStateOf(false) }
    fun p(c: Long) = YearEnd.pesos(c, sym)
    val loans: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("prestamos"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Préstamos")
            if (r.loans.isEmpty()) Text("No tienes préstamos anotados. Si el negocio le debe a un banco, a una cooperativa o a una persona, anótalo aquí.",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            r.loans.forEachIndexed { i, l ->
                if (i > 0) Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().clickable { editing = l }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBox("🏦")
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(l.l.lender, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(
                            "Cuota ${p(l.l.installment)}" + (if (l.l.dueDay > 0) " el día ${l.l.dueDay}" else ""),
                            l.left?.takeIf { it > 0 && l.balance > 0 }?.let { "faltan $it cuota${if (it == 1) "" else "s"}" },
                            "pagado".takeIf { l.balance <= 0 },
                        ).joinToString(" · "), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(p(l.balance), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                        Text("debes", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    }
                }
                Divider()
                if (l.balance > 0) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l.next?.let { "Próxima cuota · ${it.dayOfMonth} de ${MONTHS_LONG[it.monthNumber - 1]}" } ?: "Cuota", Modifier.weight(1f), fontSize = 14.sp)
                    Link("Pagar cuota ›", tag = "pagar-cuota") { paying = l }
                }
                if (l.balance > 0) Divider()
            }
            infoNote(rich("Al pagar la cuota, Vitrina separa el " to false, "interés" to true, " (es gasto) del " to false, "capital" to true, " (solo baja la deuda)." to false))
            OutlinedButton(onClick = { newLoan = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp), shape = RoundedCornerShape(12.dp)) {
                Text("+ Agregar préstamo", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
    val draws: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("retiros"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Lo que sacaste para ti · ${r.year}")
            if (r.draws.isEmpty()) Text("Todavía no hay retiros en ${r.year}. Cuando saques dinero de la caja, elige \"Es para mí\"; si lo sacas del banco, anótalo aquí.",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            val shown = if (all) r.draws else r.draws.take(3)
            shown.forEachIndexed { i, d ->
                YLine("${dayMonth(d.drawnAt)} · ${YearEnd.sourceLabel(d.source)}" + if (d.note.isNotBlank()) " · ${d.note}" else "", p(d.amount), valueBold = true,
                    last = i == shown.lastIndex && r.draws.size <= 3, onClick = { voiding = d })
            }
            if (r.draws.size > 3 && !all) Row(Modifier.fillMaxWidth().clickable { all = true }.padding(vertical = 8.dp)) {
                Text("… ${r.draws.size - 3} retiro${if (r.draws.size - 3 == 1) "" else "s"} más", color = AppTheme.extra.muted, fontSize = 13.sp)
            }
            if (r.draws.isNotEmpty()) YTotal("Total retirado", p(r.numbers.draws))
            warnNote(AnnotatedString("No es gasto del negocio: no baja la ganancia, baja lo que es tuyo (capital)."))
            OutlinedButton(onClick = { drawing = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(46.dp).testTag("anotar-retiro"), shape = RoundedCornerShape(12.dp)) {
                Text("+ Anotar un retiro", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
    YScroll(wide) { TwoCols(wide, loans, draws) }
    paying?.let { l -> PayLoanSheet(l, onDone = { ok -> paying = null; setSheet(null); YearClosePreview.sheet = null; if (ok) onChanged() }) }
    if (newLoan || editing != null) LoanSheet(editing, onDone = { ok -> newLoan = false; editing = null; if (ok) onChanged() })
    if (drawing) DrawSheet(onDone = { ok -> drawing = false; setSheet(null); YearClosePreview.sheet = null; if (ok) onChanged() })
    voiding?.let { d ->
        com.vitrinapos.ui.components.ConfirmDialog(
            title = "¿Anular este retiro?", message = "${dayMonth(d.drawnAt)} · ${Money.format(d.amount, sym)}" + if (d.source == YearEnd.CASH) ". El efectivo vuelve a la caja de este equipo." else ".",
            confirm = "Anular", destructive = true,
            onConfirm = {
                voiding = null
                scope.launch { runCatching { app.repo.voidOwnerDraw(d.id) }.onSuccess { app.toast("Retiro anulado"); onChanged() }.onFailure { app.toast(it.message ?: "No se pudo") } }
            },
            onDismiss = { voiding = null },
        )
    }
}

@Composable
private fun PayLoanSheet(l: LoanRow, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val (i0, c0) = YearEnd.split(l.balance, l.l.rate, l.l.installment)
    var interest by remember { mutableStateOf<Long?>(i0) }
    var capital by remember { mutableStateOf<Long?>(c0) }
    var dateText by remember { mutableStateOf(Time.date(Time.now())) }
    var choice by rememberPayChoice(preferCash = false)
    var busy by remember { mutableStateOf(false) }
    val day = Payroll.parseDay(dateText)
    val total = (interest ?: 0) + (capital ?: 0)
    AdaptiveSheet(onDismiss = { onDone(false) }, width = 500.dp, maxHeight = 760.dp, tag = "cuota-hoja") {
        Text("Pagar cuota · ${l.l.lender}", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
        Text("Debes ${Money.format(l.balance, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(interest, { interest = it }, "Interés (es gasto)", Modifier.weight(1f))
                MoneyInput(capital, { capital = it }, "Capital (baja la deuda)", Modifier.weight(1f))
            }
            if (l.l.rate <= 0) Text("Mira en el recibo del banco cuánto fue de interés y cuánto de capital.", fontSize = 12.sp, color = AppTheme.extra.muted)
            com.vitrinapos.ui.components.DatePickerField(dateText, { dateText = it }, "Fecha (día/mes/año)", error = if (day == null) "Ej.: 5/12/2026" else null, title = "Fecha del pago")
            PayFromPicker(total, choice, { choice = it }, title = "¿De dónde salió el dinero?", otherLabel = "Por fuera de Vitrina")
        }
        TwoButtons("Cancelar", "Pagar ${YearEnd.pesos(total, sym)}", rightEnabled = !busy && day != null && total > 0 && (capital ?: 0) <= l.balance, rightTag = "cuota-ok",
            onLeft = { onDone(false) }, onRight = {
                busy = true
                val source = when (choice.kind) { PayChoice.CASH -> YearEnd.CASH; PayChoice.BANK -> YearEnd.BANK; else -> YearEnd.OTHER }
                scope.launch {
                    runCatching { app.repo.payLoan(l.l.id, interest ?: 0, capital ?: 0, source, choice.bank, Time.startOfDay(day!!) + 12 * 3_600_000L) }
                        .onSuccess { app.toast("Cuota pagada"); onDone(true) }.onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            })
    }
}

@Composable
private fun LoanSheet(row: LoanRow?, onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var lender by remember { mutableStateOf(row?.l?.lender ?: "") }
    var principal by remember { mutableStateOf(row?.l?.principal) }
    var rate by remember { mutableStateOf(row?.l?.rate?.takeIf { it > 0 }?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var installment by remember { mutableStateOf(row?.l?.installment) }
    var dueDay by remember { mutableStateOf(row?.l?.dueDay?.takeIf { it > 0 }?.toString() ?: "") }
    var start by remember { mutableStateOf(row?.l?.startOn?.let { runCatching { dmy(LocalDate.parse(it)) }.getOrNull() } ?: Time.date(Time.now())) }
    var busy by remember { mutableStateOf(false) }
    var voidPay by remember { mutableStateOf<com.vitrinapos.db.LoanPayment?>(null) }
    val day = Payroll.parseDay(start)
    val rateV = rate.replace(',', '.').toDoubleOrNull() ?: if (rate.isBlank()) 0.0 else null
    val dueV = dueDay.toIntOrNull() ?: if (dueDay.isBlank()) 0 else null
    AdaptiveSheet(onDismiss = { onDone(false) }, width = 500.dp, maxHeight = 760.dp, tag = "prestamo-hoja") {
        Text(if (row == null) "Nuevo préstamo" else "Préstamo", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            TextInput(lender, { lender = it.take(80) }, "¿A quién le debes?", placeholder = "Banco · capital de trabajo")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(principal, { principal = it }, "Lo que debías", Modifier.weight(1f))
                com.vitrinapos.ui.components.DatePickerField(start, { start = it }, "Desde (día/mes/año)", Modifier.weight(1f), error = if (day == null) "Ej.: 5/1/2026" else null, title = "¿Desde cuándo debes?")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(installment, { installment = it }, "Cuota", Modifier.weight(1f))
                TextInput(dueDay, { dueDay = it.filter(Char::isDigit).take(2) }, "Día de pago", Modifier.weight(0.7f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
                TextInput(rate, { rate = it.take(6) }, "Tasa al año %", Modifier.weight(0.8f), keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal)
            }
            Text("Si ya venías pagándolo, pon lo que debías el día que empiezas a anotarlo. La tasa es opcional: con ella Vitrina calcula el interés de cada cuota.",
                fontSize = 12.sp, color = AppTheme.extra.muted)
            val pays = row?.pays?.filter { it.status == com.vitrinapos.data.Banks.OK }.orEmpty()
            if (pays.isNotEmpty()) {
                YSection("CUOTAS PAGADAS")
                pays.take(12).forEachIndexed { i, p ->
                    YLine("${dayMonth(p.paidAt)} ${Time.local(p.paidAt).date.year} · interés ${YearEnd.plain(p.interest)} · capital ${YearEnd.plain(p.capital)}", "Anular",
                        color = MaterialTheme.colorScheme.error, last = i == minOf(pays.size, 12) - 1, onClick = { voidPay = p })
                }
            }
        }
        TwoButtons("Cancelar", "✓ Guardar", rightEnabled = !busy && lender.isNotBlank() && (principal ?: 0) > 0 && day != null && rateV != null && dueV != null && dueV in 0..31,
            onLeft = { onDone(false) }, onRight = {
                busy = true
                scope.launch {
                    runCatching { app.repo.saveLoan(row?.l?.id, lender, principal ?: 0, rateV ?: 0.0, installment ?: 0, dueV ?: 0, day!!) }
                        .onSuccess { app.toast("Préstamo guardado"); onDone(true) }.onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            })
        if (row != null && row.pays.none { it.status == com.vitrinapos.data.Banks.OK }) TextButton(onClick = {
            scope.launch { runCatching { app.repo.deleteLoan(row.l.id) }.onSuccess { app.toast("Préstamo quitado"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") } }
        }, modifier = Modifier.fillMaxWidth()) { Text("Quitar este préstamo", color = MaterialTheme.colorScheme.error) }
    }
    voidPay?.let { p ->
        com.vitrinapos.ui.components.ConfirmDialog(
            title = "¿Anular esta cuota?", message = "${Time.date(p.paidAt)} · ${Money.format(p.interest + p.capital, sym)}" + if (p.source == YearEnd.CASH) ". El efectivo vuelve a la caja de este equipo." else ".",
            confirm = "Anular", destructive = true,
            onConfirm = {
                voidPay = null
                scope.launch { runCatching { app.repo.voidLoanPayment(p.id) }.onSuccess { app.toast("Cuota anulada"); onDone(true) }.onFailure { app.toast(it.message ?: "No se pudo") } }
            },
            onDismiss = { voidPay = null },
        )
    }
}

/** Anotar un retiro del dueño: de la caja de este equipo o de un banco. */
@Composable
private fun DrawSheet(onDone: (Boolean) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(null) }
    var note by remember { mutableStateOf("") }
    var choice by rememberPayChoice(preferCash = false, allowOther = false)
    var busy by remember { mutableStateOf(false) }
    AdaptiveSheet(onDismiss = { onDone(false) }, width = 480.dp, maxHeight = 700.dp, tag = "retiro-hoja") {
        Text("Anotar un retiro", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.height(4.dp))
            MoneyInput(amount, { amount = it }, "Monto")
            PayFromPicker(amount ?: 0, choice, { choice = it }, title = "¿De dónde salió?", allowOther = false)
            TextInput(note, { note = it.take(120) }, "Nota (opcional)", placeholder = "Para la casa")
            warnNote(rich("Se anota como " to false, "retiro del dueño" to true, ". No cuenta como gasto." to false))
        }
        TwoButtons("Cancelar", "Anotar ${YearEnd.pesos(amount ?: 0, sym)}", rightEnabled = !busy && (amount ?: 0) > 0 && (choice.fromCash || choice.bank != null), rightTag = "retiro-ok",
            onLeft = { onDone(false) }, onRight = {
                busy = true
                scope.launch {
                    runCatching { app.repo.addOwnerDraw(amount ?: 0, if (choice.fromCash) YearEnd.CASH else YearEnd.BANK, choice.bank, note) }
                        .onSuccess { app.toast("Retiro anotado"); onDone(true) }.onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            })
    }
}

// ---------- Paso 5: balance general ----------

@Composable
private fun BalancePart(r: YearReport, wide: Boolean, onChanged: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val b = r.balance
    var editStart by remember { mutableStateOf(false) }
    fun p(c: Long) = YearEnd.pesos(c, sym)
    val left: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("balance"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Balance al 31 de diciembre de ${r.year}")
            YSection("LO QUE TIENES (ACTIVOS)")
            YLine("Efectivo y bancos", p(b.cashAndBanks)); YLine("Te deben (por cobrar)", p(b.receivable))
            YLine("Inventario al costo", p(b.inventory)); YLine("Equipos (lo que valen hoy)", p(b.equipment), last = true)
            YTotal("Total", p(b.assets))
            Spacer(Modifier.height(4.dp))
            YSection("LO QUE DEBES (PASIVOS)")
            YLine("Suplidores por pagar", p(b.payables)); YLine(if (r.loans.size > 1) "Préstamos" else "Préstamo", p(b.loans))
            YLine("ITBIS, TSS e IR-3 por pagar", p(b.taxes), last = true)
            YTotal("Total", p(b.liabilities))
            Text(if (r.current) "El año no ha terminado: el efectivo, los bancos, lo que te deben y el inventario son los de hoy."
                else "El efectivo de las cajas, lo que te deben y lo que debes a suplidores son los de hoy" + if (r.count == null) "; el inventario también (no hay conteo del 31/12)." else ".",
                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
        }
    }
    val right: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("capital"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Lo tuyo (capital)")
            Row(Modifier.fillMaxWidth().clickable { editStart = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Lo que tenías al empezar", fontSize = 14.sp)
                    if (b.startComputed) Text("calculado · toca para escribirlo", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(p(b.start), fontSize = 14.sp)
            }
            Divider()
            YLine("+ Ganancia del año", p(b.profit)); YLine("− Lo que sacaste para ti", p(b.draws), last = true)
            YTotal("Total", p(b.capital))
            if (b.balances) okNote("✓ Cuadra: ${YearEnd.plain(b.assets)} = ${YearEnd.plain(b.liabilities)} + ${YearEnd.plain(b.capital)}")
            else warnNote(AnnotatedString("No cuadra por ${p(kotlin.math.abs(b.diff))}: revisa lo que tenías al empezar, el efectivo y lo que debes."))
        }
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("¿Para qué sirve?")
            Text("La DGII lo pide en la declaración del año y el banco te lo pide para un préstamo. Vitrina lo arma solo con lo que ya está anotado.",
                fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 21.sp)
            TwoButtons("📄 PDF", null, onLeft = {
                scope.launch { runCatching { app.openPdf(app.yearPdf(r, statements = true), "Balance ${r.year}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }, onRight = {})
            OutlinedButton(onClick = {
                scope.launch {
                    runCatching { val bytes = Sheets.writeXlsx(YearEnd.sheets(r, app.settingsNow.businessName)); files.saveAs("Balance ${r.year}.xlsx", XLSX, { it.write(bytes) }) { ok -> if (ok) app.toast("Excel guardado") } }
                        .onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("📊 Excel", fontWeight = FontWeight.ExtraBold) }
        }
    }
    YScroll(wide) { TwoCols(wide, left, right) }
    if (editStart) YearMoneySheet("Lo que tenías al empezar ${r.year}",
        "Lo que era tuyo en el negocio el 1 de enero: lo que tenía menos lo que debía. Si no lo sabes, déjalo vacío y Vitrina lo calcula para que cuadre.",
        YearEnd.perYear(app.settings.openingCapital)[r.year], onDismiss = { editStart = false }) { v ->
        app.repo.updateSettings { it.copy(openingCapital = YearEnd.withYear(it.openingCapital, r.year, v)) }
        editStart = false; onChanged()
    }
}

/** Escribir un monto del año (lo que tenías al empezar o los anticipos). Vacío = quitarlo. */
@Composable
private fun YearMoneySheet(title: String, help: String, value: Long?, onDismiss: () -> Unit, onSave: suspend (Long?) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var v by remember { mutableStateOf(value) }
    AdaptiveSheet(onDismiss = onDismiss, width = 440.dp) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text(help, fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        MoneyInput(v, { v = it }, "Monto")
        TwoButtons("Cancelar", "✓ Guardar", onLeft = onDismiss, onRight = {
            scope.launch { runCatching { onSave(v) }.onFailure { app.toast(it.message ?: "No se pudo") } }
        })
    }
}

// ---------- Paso 6: ayuda para la declaración ----------

@Composable
private fun TaxPart(r: YearReport, wide: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val nm = r.numbers
    var editAdv by remember { mutableStateOf(false) }
    fun p(c: Long) = YearEnd.pesos(c, sym)
    val company = r.kind == YearEnd.COMPANY
    val left: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth().testTag("declaracion"), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Declaración del año ${r.year}")
            Segmented(listOf("Persona física · IR-1", "Empresa · IR-2"), if (company) 1 else 0, tag = "tipo", fontSize = if (wide) 13.5.sp else 12.sp) { i ->
                scope.launch { runCatching { app.repo.updateSettings { it.copy(taxpayerKind = if (i == 1) YearEnd.COMPANY else YearEnd.PERSON) } }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }
            Spacer(Modifier.height(4.dp))
            YLine("Ventas del año (sin ITBIS)", p(nm.sales)); YLine("− Costo de lo vendido", p(nm.cost))
            YLine("− Gastos del negocio", p(nm.expenses)); YLine("− Desgaste de equipos", p(nm.wear), last = true)
            YTotal(if (nm.profit < 0) "Pérdida del año" else "Ganancia que se declara", p(nm.profit))
            Spacer(Modifier.height(4.dp))
            YLine("Impuesto estimado", p(r.tax), valueBold = true, color = if (r.tax == 0L) AppTheme.extra.ok else Color.Unspecified, last = true)
            Text(when {
                company -> "El 27 % de la ganancia (impuesto de las empresas)."
                r.tax == 0L -> "Está por debajo de lo exento para personas físicas."
                else -> "Con la escala de las personas físicas de ${YearEnd.Ir1Scale.YEAR}."
            }, fontSize = 12.sp, color = AppTheme.extra.muted)
            Divider()
            Row(Modifier.fillMaxWidth().clickable { editAdv = true }.padding(vertical = 8.dp).testTag("anticipos"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Anticipos que ya pagaste", fontSize = 14.sp)
                    if (r.advances == null) Text("toca para escribirlos (0 si no pagaste)", fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
                }
                Text(p(r.advances ?: 0), fontSize = 14.sp)
            }
            val adv = r.advances
            if (adv != null && (r.tax > 0 || adv > 0)) {
                Divider()
                val left = r.tax - adv
                YLine(if (left >= 0) "A pagar (estimado)" else "Saldo a favor (estimado)", p(kotlin.math.abs(left)), valueBold = true, last = true,
                    color = if (left < 0) AppTheme.extra.ok else Color.Unspecified)
            }
            Text("Para la DGII cuentan los gastos con comprobante (NCF): revísalos en el 606 de cada mes.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
    val right: @Composable ColumnScope.() -> Unit = {
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
            YTitle("Lo que vas a poner en la Oficina Virtual")
            YLine("Ingresos por ventas", YearEnd.plain(nm.sales), valueBold = true); YLine("Costo de ventas", YearEnd.plain(nm.cost), valueBold = true)
            YLine("Gastos del negocio", YearEnd.plain(nm.expenses), valueBold = true); YLine("Depreciación", YearEnd.plain(nm.wear), valueBold = true, last = true)
            warnNote(rich("${YearEnd.dueText(r.kind, r.year, long = true)}." to true, " Es un estimado para ayudarte. Si tu negocio es SRL, los estados los firma un contador (CPA)." to false))
            TwoButtons("📄 Hoja para imprimir", "Abrir Oficina Virtual", onLeft = {
                scope.launch { runCatching { app.openPdf(app.yearPdf(r, statements = false), "Declaración ${r.year}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }, onRight = {
                if (!app.platform.openUrl("https://dgii.gov.do/ofv")) app.toast("Abre dgii.gov.do/ofv en el navegador")
            })
        }
    }
    YScroll(wide) { TwoCols(wide, left, right) }
    if (editAdv) YearMoneySheet("Anticipos de ${r.year}", "Lo que ya le pagaste a la DGII por adelantado del impuesto de ${r.year} (los anticipos de cada mes). Si no pagaste, pon 0.",
        r.advances, onDismiss = { editAdv = false }) { v ->
        app.repo.updateSettings { it.copy(taxAdvances = YearEnd.withYear(it.taxAdvances, r.year, v)) }
        editAdv = false
    }
}

// ---------- Hojas para imprimir ----------

/** Los estados (balance y resultados) para firmar, o la hoja de la declaración. */
suspend fun AppState.yearPdf(r: YearReport, statements: Boolean): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, (if (statements) "Estados ${r.year}" else "Declaración ${r.year}") + ".pdf")
        platform.writePdf(f) { pdf ->
            val w = pdf.pageWidth
            var y = 64f
            fun head(t: String, sub: String) {
                pdf.text(48f, y, s.businessName, 16f, bold = true); y += 16f
                if (s.taxId.isNotBlank()) { pdf.text(48f, y, "RNC ${s.taxId}", 9.5f, color = 0xFF55605C); y += 14f }
                y += 14f
                pdf.text(48f, y, t, 13.5f, bold = true); y += 15f
                pdf.text(48f, y, sub, 9.5f, color = 0xFF55605C); y += 22f
            }
            fun row(a: String, b: Long, bold: Boolean = false) {
                pdf.text(48f, y, a, 10.5f, bold = bold); pdf.text(w - 48f, y, YearEnd.pesos(b, sym), 10.5f, bold = bold, align = PdfCanvas.TextAlign.Right); y += 7f
                pdf.line(48f, y, w - 48f, y, if (bold) 0xFF1B2421 else 0xFFCCD3D0, if (bold) 1.2f else 0.5f); y += 14f
            }
            fun section(t: String) { y += 6f; pdf.text(48f, y, t, 9f, bold = true, color = 0xFF55605C); y += 14f }
            val b = r.balance
            val nm = r.numbers
            if (statements) {
                head("Balance general al 31 de diciembre de ${r.year}", if (r.current) "Preparado el ${Time.longDate(Time.now())} (el año no ha terminado)" else "Preparado el ${Time.longDate(Time.now())}")
                section("ACTIVOS")
                row("Efectivo y bancos", b.cashAndBanks); row("Cuentas por cobrar", b.receivable); row("Inventario al costo", b.inventory)
                row("Equipos (valor en libros)", b.equipment); row("Total de activos", b.assets, true)
                section("PASIVOS")
                row("Suplidores y cuentas por pagar", b.payables); row("Préstamos", b.loans); row("ITBIS, TSS e IR-3 por pagar", b.taxes); row("Total de pasivos", b.liabilities, true)
                section("CAPITAL")
                row("Capital al empezar" + if (b.startComputed) " (calculado)" else "", b.start); row("Ganancia del año", b.profit); row("Retiros del dueño", -b.draws)
                row("Total de capital", b.capital, true)
                y += 18f
                head("Estado de resultados de ${r.year}", "Del 1 de enero al 31 de diciembre de ${r.year}")
                row("Ventas (sin ITBIS)", nm.sales); row("Costo de lo vendido", -nm.cost); row("Ganancia bruta", nm.gross, true)
                if (nm.otherIncome != 0L) row("Otros ingresos (intereses de préstamos a clientes)", nm.otherIncome)
                row("Gastos del negocio (con los intereses)", -nm.expenses); row("Desgaste de equipos (depreciación)", -nm.wear)
                row(if (nm.profit < 0) "Pérdida del año" else "Ganancia del año", nm.profit, true)
                y += 60f
                pdf.line(48f, y, 250f, y, 0xFF1B2421); pdf.line(w - 250f, y, w - 48f, y, 0xFF1B2421); y += 14f
                pdf.text(48f, y, "El dueño", 9.5f); pdf.text(w - 250f, y, "Contador (CPA)", 9.5f)
            } else {
                head("Ayuda para la declaración del año ${r.year} · " + if (r.kind == YearEnd.COMPANY) "IR-2 (empresa)" else "IR-1 (persona física)",
                    "${YearEnd.dueText(r.kind, r.year, long = true)}. Es un estimado: revísalo con tu contador.")
                row("Ingresos por ventas (sin ITBIS)", nm.sales); row("Costo de ventas", nm.cost); row("Gastos del negocio", nm.expenses)
                if (nm.otherIncome != 0L) row("Otros ingresos (intereses)", nm.otherIncome)
                row("Depreciación (desgaste de equipos)", nm.wear); row("Ganancia que se declara", nm.profit, true)
                row("Impuesto estimado", r.tax); row("Anticipos que ya pagaste", r.advances ?: 0)
                row(if (r.tax - (r.advances ?: 0) >= 0) "A pagar (estimado)" else "Saldo a favor (estimado)", kotlin.math.abs(r.tax - (r.advances ?: 0)), true)
                y += 10f
                pdf.text(48f, y, "Para la DGII solo cuentan los gastos con comprobante (NCF). Oficina Virtual: dgii.gov.do/ofv", 9f, color = 0xFF55605C)
            }
        }
        f
    }
}

// ---------- Caja: sacar dinero ----------

/** Para las capturas: lo que sale escrito y elegido en "Sacar dinero de la caja". */
object CashOutPreview { var open = false; var amount: Long? = null; var choice: Int = -1 }

/**
 * Sacar dinero de la caja: ¿Para qué es? "Gasto del negocio" (va al gasto con su categoría), "Es para mí" (retiro del
 * dueño: no es gasto, baja su capital) o "Depósito al banco" (abre el depósito). Sin elegir, es un retiro de la caja como
 * siempre, con su motivo.
 */
@Composable
internal fun CashOutSheet(hasBanks: Boolean, onDismiss: () -> Unit, onExpense: () -> Unit, onDeposit: () -> Unit, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf(CashOutPreview.amount) }
    var choice by remember { mutableIntStateOf(CashOutPreview.choice) }
    var why by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val canDraw = app.can(Permission.REPORTS)
    AdaptiveSheet(onDismiss = onDismiss, width = 460.dp, maxHeight = 640.dp, tag = "sacar-hoja") {
        Text("Sacar dinero de la caja", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Spacer(Modifier.height(4.dp))
            MoneyInput(amount, { amount = it }, "Monto")
            Text("¿Para qué es?", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.padding(top = 6.dp))
            Segmented(listOf("Gasto del negocio", "Es para mí", "Depósito al banco"), choice, tag = "para") { i ->
                when (i) {
                    0 -> onExpense()
                    2 -> if (hasBanks) onDeposit() else choice = 2
                    else -> choice = if (choice == i) -1 else i
                }
            }
            when (choice) {
                1 -> {
                    if (canDraw) warnNote(rich("Se anota como " to false, "retiro del dueño" to true, ". No cuenta como gasto." to false))
                    else warnNote(AnnotatedString("Anotar un retiro del dueño pide el permiso de Reportes y ganancias: pídeselo al dueño."))
                    TextInput(why, { why = it.take(120) }, "Nota (opcional)", placeholder = "Para la casa")
                }
                2 -> warnNote(AnnotatedString("Primero agrega tu banco en Caja y bancos para depositar el efectivo."))
                else -> TextInput(why, { why = it.take(120) }, "Motivo * (cambio para otra caja, préstamo a un empleado…)")
            }
        }
        val a = amount ?: 0
        TwoButtons("Cancelar", "Sacar ${YearEnd.pesos(a, sym)}", rightTag = "sacar-ok",
            rightEnabled = !busy && a > 0 && when (choice) { 1 -> canDraw; 2 -> false; else -> why.isNotBlank() },
            onLeft = onDismiss, onRight = {
                busy = true
                scope.launch {
                    runCatching {
                        if (choice == 1) app.repo.addOwnerDraw(a, YearEnd.CASH, note = why)
                        else app.repo.cashMove(com.vitrinapos.data.CashMoveType.OUT, a, why)
                    }.onSuccess { app.toast(if (choice == 1) "Retiro del dueño anotado" else "Movimiento guardado"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            })
    }
}
