@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.Washes
import com.vitrinapos.db.WashTicket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

/** "Lleva 7 de 10 sellos" para el ticket y la ficha (null si los sellos están apagados). */
fun stampLine(app: AppState, history: List<WashTicket>): String? {
    val every = app.settingsNow.washStampsEvery
    if (every <= 0) return null
    val n = Washes.stamps(history, every)
    return if (n >= every - 1) "¡Su próximo lavado es gratis!" else "Lleva $n de ${every - 1} sellos: el lavado #$every es gratis"
}

/** Los sellos como puntos (llenos los que lleva). */
@Composable
fun StampDots(have: Int, every: Int) {
    val ex = AppTheme.extra
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (1 until every).forEach { i ->
            Box(Modifier.size(26.dp).clip(CircleShape).background(if (i <= have) MaterialTheme.colorScheme.primary else ex.line), contentAlignment = Alignment.Center) {
                if (i <= have) Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.size(26.dp).clip(CircleShape).background(if (have >= every - 1) ex.cta else ex.cta.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text("🎁", fontSize = 13.sp)
        }
    }
}

// ============================================================================
// Vehículos (por placa)
// ============================================================================

@Composable
fun WashVehiclesScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    var q by rememberSaveable { mutableStateOf("") }
    val board by remember { app.repo.washBoard() }.collectAsState(emptyList())
    var list by remember { mutableStateOf<List<com.vitrinapos.db.Vehicles>?>(null) }
    LaunchedEffect(board.size) { list = runCatching { app.repo.washVehicles() }.getOrDefault(emptyList()) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vehículos", subtitle = "Cada placa con sus visitas y lo que ha gastado", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        SearchBox(q, { q = it }, "Buscar por placa", Modifier.padding(horizontal = 14.dp).fillMaxWidth())
        val all = list
        if (all == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        val shown = all.filter { q.isBlank() || it.plate.contains(Washes.plate(q)) }
        if (all.isEmpty()) {
            EmptyState(Icons.Rounded.DirectionsCar, "Todavía no hay vehículos", "Cada placa que pase por el lavadero aparece aquí con su historial.")
            return@Column
        }
        TouchLazyColumn(Modifier.weight(1f).widthIn(max = 900.dp).align(Alignment.CenterHorizontally), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.plate }) { v ->
                AppCard(Modifier.fillMaxWidth(), onClick = { app.open(Screen.WashVehicle(v.plate)) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlateTag(v.plate)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${v.visits} ${if (v.visits == 1L) "visita" else "visitas"}", fontWeight = FontWeight.SemiBold)
                            Text("Última: ${v.lastAt?.let { Time.dayName(it) } ?: "—"}", fontSize = 13.sp, color = ex.muted)
                        }
                        Text(Money.format(v.spent ?: 0, sym), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun WashVehicleScreen(plate: String) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    var history by remember { mutableStateOf<List<WashTicket>?>(null) }
    LaunchedEffect(plate) { history = runCatching { app.repo.plateHistory(plate, 500) }.getOrDefault(emptyList()) }
    val h = history
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Vehículo", subtitle = plate, onBack = { app.back() }) {
            Button(onClick = { app.open(Screen.WashTicketForm(plate = plate)) }, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nuevo turno")
            }
        }
        if (h == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        val done = h.filter { it.status != WashStatus.CANCELLED }
        val last = h.maxByOrNull { it.createdAt }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp).widthIn(max = 900.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlateTag(plate, big = true)
                    Spacer(Modifier.width(12.dp))
                    Icon(vehicleIcon(last?.vehicleType ?: "CARRO"), null, tint = ex.muted, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(listOfNotNull(last?.let { VehicleType.of(it.vehicleType).label }, last?.model?.ifBlank { null }, last?.color?.ifBlank { null }?.lowercase())
                            .joinToString(" · "), fontWeight = FontWeight.SemiBold)
                        last?.let { l -> if (l.clientName.isNotBlank() || l.phone.isNotBlank()) Text(listOf(l.clientName, l.phone).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp, color = ex.muted) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Visitas" to done.size.toString(),
                        "Ha gastado" to Money.format(done.sumOf { it.total }, sym),
                        "Promedio" to Money.format(if (done.isEmpty()) 0 else done.sumOf { it.total } / done.size, sym),
                        "Primera vez" to (done.minOfOrNull { it.createdAt }?.let { Time.date(it) } ?: "—"),
                        "Última vez" to (last?.let { Time.dayName(it.createdAt) } ?: "—"),
                    ).forEach { (k, v) -> Column { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontWeight = FontWeight.Bold, fontSize = 17.sp) } }
                }
            }
            if (s.washStampsEvery > 0) AppCard(Modifier.fillMaxWidth()) {
                Text("Sellos", fontWeight = FontWeight.Bold)
                Text(stampLine(app, h) ?: "", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 8.dp))
                StampDots(Washes.stamps(h, s.washStampsEvery), s.washStampsEvery)
                val rewards = h.count { it.reward == 1L }
                if (rewards > 0) Text("Ya recibió $rewards ${if (rewards == 1) "lavado gratis" else "lavados gratis"}.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
            }
            val favorites = done.flatMap { WashItems.parse(it.items) }.groupingBy { it.name.substringBefore(" (gratis") }.eachCount().entries.sortedByDescending { it.value }.take(4)
            if (favorites.isNotEmpty()) AppCard(Modifier.fillMaxWidth()) {
                Text("Lo que más se hace", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    favorites.forEach { (name, n) -> com.vitrinapos.ui.components.Pill("$name · $n", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) }
                }
            }
            AppCard(Modifier.fillMaxWidth()) {
                Text("Historial", fontWeight = FontWeight.Bold)
                h.sortedByDescending { it.createdAt }.forEach { t ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.WashTicketDetail(t.id)) }.padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${Time.date(t.createdAt)} · ${Washes.turn(t.number)}" + (if (t.washer.isNotBlank()) " · ${t.washer}" else ""), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(WashItems.parse(t.items).joinToString(" + ") { it.name }, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (t.reward == 1L) com.vitrinapos.ui.components.Pill("🎁 sellos", ex.cta, ex.cta.copy(alpha = 0.12f), Modifier.padding(end = 8.dp))
                        Text(if (t.status == WashStatus.CANCELLED) "Cancelado" else Money.format(t.total, sym), fontSize = 14.sp,
                            color = if (t.status == WashStatus.CANCELLED) ex.danger else Color.Unspecified)
                    }
                }
            }
        }
    }
}

// ============================================================================
// Reportes del lavadero
// ============================================================================

@Composable
fun WashReportsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val now = remember { Time.now() }
    val today = Time.startOfDay(now)
    val periods = listOf(
        Triple("Hoy", today, Time.addDays(today, 1)),
        Triple("Ayer", Time.addDays(today, -1), today),
        Triple("7 días", Time.addDays(today, -6), Time.addDays(today, 1)),
        Triple("Este mes", Time.startOfMonth(now), Time.addDays(today, 1)),
        Triple("30 días", Time.addDays(today, -29), Time.addDays(today, 1)),
    )
    var period by rememberSaveable { mutableStateOf(2) }
    val (_, from, to) = periods[period]
    var list by remember { mutableStateOf<List<WashTicket>?>(null) }
    var before by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(period) {
        list = runCatching { app.repo.washesBetween(from, to) }.getOrDefault(emptyList()).filter { it.status != WashStatus.CANCELLED }
        // Placas que ya habían venido antes del período (para "nuevos" y "que vuelven").
        before = runCatching { app.repo.washesBetween(0, from) }.getOrDefault(emptyList()).map { it.plate }.filter { it.isNotBlank() }.toSet()
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Reportes del lavadero", subtitle = "Vehículos, servicios y horas", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            TextButton(onClick = { app.open(Screen.Reports) }) { Text("Ventas y ganancias") }
        }
        Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            periods.forEachIndexed { i, p -> FlatFilterChip(selected = period == i, onClick = { period = i }, label = { Text(p.first) }) }
        }
        val l = list
        if (l == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
        if (l.isEmpty()) { EmptyState(Icons.Rounded.BarChart, "Sin vehículos en este período", "Elige otro período."); return@Column }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val revenue = l.sumOf { it.total }
                val times = l.mapNotNull { t -> val a = t.startedAt; val b = t.readyAt; if (a != null && b != null && b > a) (b - a) / 60_000 else null }
                val waits = l.mapNotNull { t -> t.startedAt?.let { (it - t.createdAt) / 60_000 } }
                val plates = l.map { it.plate }.filter { it.isNotBlank() }.distinct()
                AppCard(Modifier.fillMaxWidth()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(
                            "Vehículos" to l.size.toString(),
                            "Vendido en lavados" to Money.format(revenue, sym),
                            "Promedio por vehículo" to Money.format(revenue / l.size, sym),
                            "Espera promedio" to (if (waits.isEmpty()) "—" else "${waits.average().toInt()} min"),
                            "Lavado promedio" to (if (times.isEmpty()) "—" else "${times.average().toInt()} min"),
                            "Clientes nuevos" to plates.count { it !in before }.toString(),
                            "Volvieron" to plates.count { it in before }.toString(),
                            "Gratis por sellos" to l.count { it.reward == 1L }.toString(),
                        ).forEach { (k, v) -> Column { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontWeight = FontWeight.Bold, fontSize = 19.sp) } }
                    }
                }
                val byService = l.flatMap { WashItems.parse(it.items) }.groupBy { it.name.substringBefore(" (gratis") }
                    .map { (k, v) -> Triple(k, v.sumOf { it.qty }.toInt(), v.sumOf { Math.round(it.price * it.qty) }) }.sortedByDescending { it.third }
                val byType = l.groupBy { VehicleType.of(it.vehicleType).label }.map { (k, v) -> Triple(k, v.size, v.sumOf { it.total }) }.sortedByDescending { it.second }
                val cards: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> ReportBars(m, "Por servicio", byService.map { Triple(it.first, it.second.toString(), it.third) }, sym) },
                    { m -> ReportBars(m, "Por tipo de vehículo", byType.map { Triple(it.first, it.second.toString(), it.third) }, sym) },
                )
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { cards.forEach { it(Modifier.weight(1f)) } } else cards.forEach { it(Modifier.fillMaxWidth()) }
                // Por hora del día (para saber cuándo hacen falta más lavadores) y por día.
                val byHour = l.groupingBy { Time.local(it.createdAt).hour }.eachCount()
                val hours = ((byHour.keys.minOrNull() ?: 8).coerceAtMost(8))..((byHour.keys.maxOrNull() ?: 18).coerceAtLeast(18))
                AppCard(Modifier.fillMaxWidth()) {
                    Text("Por hora del día", fontWeight = FontWeight.Bold)
                    Text("Vehículos que llegaron a cada hora", fontSize = 12.sp, color = ex.muted)
                    Spacer(Modifier.height(8.dp))
                    VBars(hours.map { h -> ((h + 11) % 12 + 1).toString() to (byHour[h] ?: 0) })
                }
                if (to - from > 86_400_000L) {
                    val byDay = l.groupingBy { Time.startOfDay(it.createdAt) }.eachCount()
                    val days = generateSequence(from) { Time.addDays(it, 1) }.takeWhile { it < to }.toList()
                    AppCard(Modifier.fillMaxWidth()) {
                        Text("Por día", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        VBars(days.map { d -> Time.local(d).dayOfMonth.toString() to (byDay[d] ?: 0) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportBars(modifier: Modifier, title: String, rows: List<Triple<String, String, Long>>, sym: String) {
    val ex = AppTheme.extra
    val max = (rows.maxOfOrNull { it.third } ?: 1).coerceAtLeast(1)
    AppCard(modifier) {
        Text(title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        rows.take(8).forEach { (name, count, amount) ->
            Column(Modifier.padding(vertical = 5.dp)) {
                Row { Text(name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    Text("$count · ${Money.format(amount, sym)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(ex.line)) {
                    Box(Modifier.fillMaxWidth(amount.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable
private fun VBars(values: List<Pair<String, Int>>) {
    val ex = AppTheme.extra
    val max = (values.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(140.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        values.forEach { (label, n) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                if (n > 0) Text(n.toString(), fontSize = 10.sp, color = ex.muted)
                Box(Modifier.fillMaxWidth().height((96f * n / max).coerceAtLeast(3f).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                    .background(if (n > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer))
                Text(label, fontSize = 10.sp, color = ex.muted, maxLines = 1)
            }
        }
    }
}
