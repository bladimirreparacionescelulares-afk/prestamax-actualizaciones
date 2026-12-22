@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WasherPay
import com.vitrinapos.data.Washes
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.initials
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

/** Períodos del reporte de lavadores: (nombre, desde, hasta). */
private fun washerPeriods(now: Long): List<Triple<String, Long, Long>> {
    val today = Time.startOfDay(now)
    val weekStart = Time.addDays(today, -Time.local(now).dayOfWeek.ordinal)
    val month = Time.startOfMonth(now)
    return listOf(
        Triple("Hoy", today, Time.addDays(today, 1)),
        Triple("Ayer", Time.addDays(today, -1), today),
        Triple("Esta semana", weekStart, Time.addDays(today, 1)),
        Triple("Semana pasada", Time.addDays(weekStart, -7), weekStart),
        Triple("Este mes", month, Time.addDays(today, 1)),
    )
}

/** Lavadores y pagos: lo que lavó cada uno, su comisión, sus propinas y el total a pagarle. */
@Composable
fun WashersScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val now = remember { Time.now() }
    val periods = remember { washerPeriods(now) }
    var period by rememberSaveable { mutableStateOf(0) }
    val (label, from, to) = periods[period]
    var rows by remember { mutableStateOf<List<WasherPay>?>(null) }
    // Al cambiar algo en el lavadero (un turno listo, una propina) se vuelve a sumar.
    val board by remember { app.repo.washBoard() }.collectAsState(emptyList())
    LaunchedEffect(period, board) { rows = runCatching { app.repo.washerReport(from, to) }.getOrDefault(emptyList()) }
    var open by remember { mutableStateOf<String?>(null) }
    val periodText = if (label == "Hoy" || label == "Ayer") "$label · ${Time.date(from)}" else "$label · ${Time.date(from)} al ${Time.date(to - 1)}"

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val phone = maxWidth < 600.dp
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Lavadores y pagos", subtitle = "Comisiones, propinas y tiempos", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (app.allows(Screen.WashSetup)) {
                if (phone) IconButton(onClick = { app.open(Screen.WashSetup) }) { Icon(Icons.Rounded.Groups, "Lavadores y comisión") }
                else OutlinedButton(onClick = { app.open(Screen.WashSetup) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Groups, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Lavadores y comisión")
                }
            }
        }
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            periods.forEachIndexed { i, p -> FlatFilterChip(selected = period == i, onClick = { period = i; open = null }, label = { Text(p.first) }) }
        }
        val list = rows
        if (list == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        if (list.isEmpty()) {
            EmptyState(Icons.Rounded.Groups, "Todavía no hay lavadores", "Agrégalos en “Bahías y lavadores” con su comisión. Al empezar a lavar cada vehículo se elige quién lo lava.") {
                if (app.allows(Screen.WashSetup)) Button(onClick = { app.open(Screen.WashSetup) }) { Text("Agregar lavadores") }
            }
            return@Column
        }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp).widthIn(max = 1000.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Totales del período
            AppCard(Modifier.fillMaxWidth()) {
                Text(periodText, color = ex.muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Lavados" to list.sumOf { it.washes }.toString(),
                        "Servicios" to Money.format(list.sumOf { it.services }, sym),
                        "Comisiones" to Money.format(list.sumOf { it.commission }, sym),
                        "Propinas" to Money.format(list.sumOf { it.tips }, sym),
                        "Total a pagar" to Money.format(list.sumOf { it.toPay }, sym),
                    ).forEach { (k, v) ->
                        Column { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            list.sortedByDescending { it.washes }.forEach { w ->
                val expanded = open == w.name
                AppCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { open = if (expanded) null else w.name }) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Text(initials(w.name), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(w.name, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text("${w.washes} ${if (w.washes == 1) "lavado" else "lavados"} · comisión ${w.pct} %" +
                                (if (w.avgMinutes > 0) " · ${w.avgMinutes} min promedio" else ""), fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.format(w.toPay, sym), fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                            Text("a pagar", fontSize = 12.sp, color = ex.muted)
                        }
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = ex.muted, modifier = Modifier.padding(start = 6.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("Servicios" to w.services, "Comisión" to w.commission, "Propinas" to w.tips).forEach { (k, v) ->
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                                Text(k, fontSize = 12.sp, color = ex.muted)
                                Text(Money.format(v, sym), fontWeight = FontWeight.Bold, fontSize = if (phone) 13.sp else 15.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    if (expanded) {
                        Spacer(Modifier.height(8.dp))
                        if (w.tickets.isEmpty()) Text("Sin lavados en este período.", color = ex.muted, fontSize = 13.sp)
                        w.tickets.forEach { t ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.WashTicketDetail(t.id)) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(Washes.turn(t.number), fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
                                PlateTag(t.plate); if (t.plate.isNotBlank()) Spacer(Modifier.width(8.dp))
                                Text("${Time.dayName(t.readyAt ?: t.createdAt)} ${Time.time(t.readyAt ?: t.createdAt)} · " +
                                    WashItems.parse(t.items).joinToString(" + ") { it.name }, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                if (t.tip > 0) Text("+${Money.format(t.tip, sym)}", fontSize = 13.sp, color = ex.ok, modifier = Modifier.padding(end = 8.dp))
                                Text(Money.format(t.total, sym), fontSize = 14.sp)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { app.print(Ticket.forWasherPay(app.settingsNow, w, periodText)) }, enabled = w.washes > 0) {
                            Icon(Icons.Rounded.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Imprimir su pago")
                        }
                    }
                }
            }
            Text("La comisión es sobre los servicios de lavado (no sobre productos como un ambientador), con el porcentaje que tenía el lavador ese día. " +
                "Las propinas se anotan en cada turno con “Propina”.", fontSize = 12.sp, color = ex.muted)
        }
    }
    }
}
