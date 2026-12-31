package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.RepairBoard
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.data.daysReady
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.photoList
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Taller: el tablero de reparaciones (lista o tablero) =================

/** Dónde se recuerda en este equipo si el taller se ve en lista o en tablero. */
private const val VIEW_KEY = "taller.vista"

/** El azul de "Esperando pieza" y el naranja de "Sin retirar". */
private val PartsBlue = Color(0xFF3949AB)
private val LateOrange = Color(0xFFC2410C)

@Composable
private fun orangeSoft(): Pair<Color, Color> =
    if (AppTheme.extra.isDark) Color(0xFF3A2418) to Color(0xFF7A3F22) else Color(0xFFFFF6F1) to Color(0xFFF5BFA3)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TallerScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val repairs by app.repo.repairs.collectAsState()
    val lines by app.repo.repairLines.collectAsState()
    val openEvents by app.repo.repairOpenEvents.collectAsState()
    val users by app.repo.users.collectAsState()
    var chipId by rememberSaveable { mutableStateOf(RepairBoard.OPEN) }
    var query by rememberSaveable { mutableStateOf("") }
    var tech by rememberSaveable { mutableStateOf<String?>(null) }
    var deliveredDays by rememberSaveable { mutableStateOf(RepairBoard.DELIVERED_DAYS) }
    var board by rememberSaveable { mutableStateOf(runCatching { app.repo.metaGet(VIEW_KEY) }.getOrNull() == "tablero") }
    // Desde Inicio (En proceso, Atrasados, Listos): se abre con ese filtro, en lista.
    val fromHome = TallerNav.chip
    LaunchedEffect(fromHome) { if (fromHome != null) { chipId = fromHome; query = ""; board = false; TallerNav.chip = null } }
    var whatsappFor by remember { mutableStateOf<Pair<RepairOrder, String?>?>(null) }
    var viewerFor by remember { mutableStateOf<Pair<RepairOrder, Int>?>(null) }
    var readyPromptFor by remember { mutableStateOf<Long?>(null) }
    // "⏳ N días sin novedad · Enviar": la orden a la que se le manda la novedad.
    var newsFor by remember { mutableStateOf(RepairNewsPreview.listFor) }
    val scanner = rememberBarcodeScanner { code ->
        scope.launch { if (!app.openRepairByCode(code)) app.toast("Ese código no es de una orden del taller") }
    }
    // Lector USB o Bluetooth en el taller: el recibo (REP-0042 o el QR con el enlace de la orden) abre la orden sin tocar el
    // buscador. Si el cursor está en el buscador, lo toma el buscador (Enter).
    androidx.compose.runtime.DisposableEffect(Unit) {
        val stop = com.vitrinapos.ui.ScanWedge.listen { code ->
            if (com.vitrinapos.ui.TypingFocus.active || com.vitrinapos.data.parseRepairCode(code) == null) false
            else { scope.launch { app.openRepairByCode(code) }; true }
        }
        onDispose { stop() }
    }
    val now = Time.now()
    val defs = RepairStatus.defs
    val chips = remember(defs) { RepairBoard.chips(defs) }
    val chip = chips.firstOrNull { it.id == chipId } ?: chips.first()
    val readySince = remember(repairs, openEvents) { RepairBoard.readySince(repairs, openEvents) }
    val eventsByOrder = remember(openEvents) { openEvents.groupBy { it.repairId } }
    val linesByOrder = remember(lines) { lines.groupBy { it.repairId } }
    val kpis = remember(repairs, lines, readySince) { RepairBoard.kpis(repairs, lines, readySince, now) }
    // Cobrar juntos (85): cuántos equipos tiene en el taller el cliente de cada orden (solo si son 2 o más).
    val together = remember(repairs) { com.vitrinapos.data.RepairsTogether.counts(repairs) }
    val canWorkshop = app.can(com.vitrinapos.data.Permission.WORKSHOP)
    /** Días sin novedad (si ya toca recordarla): ni lista, ni entregada, ni "Nunca" en la configuración. */
    fun staleDays(r: RepairOrder): Int? =
        if (!canWorkshop) null else com.vitrinapos.data.RepairNews.staleDays(r, eventsByOrder[r.id].orEmpty(), s.repairNewsDays, now)
    fun notifiedAt(r: RepairOrder): Long? =
        if (RepairStatus.isReady(r.status)) RepairInfo.lastWhatsApp(eventsByOrder[r.id].orEmpty(), readySince[r.id] ?: r.updatedAt) else null
    val techs = remember(users, repairs) {
        (users.filter { it.active == 1L && (it.role == Roles.TECH || it.role == Roles.ADMIN) }.map { it.name.trim() } +
            repairs.map { it.technician.trim() }).filter { it.isNotBlank() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
    }
    val filtered = repairs.filter { RepairBoard.search(it, query) && RepairBoard.byTech(it, tech) }
    val deliveredFrom = Time.addDays(Time.startOfDay(now), -deliveredDays)
    val base = filtered.filter { RepairBoard.matches(chip, it, now) }
    val list = when (chip.id) {
        RepairBoard.READY -> base.sortedByDescending { it.daysReady(readySince[it.id], now) }
        RepairBoard.DELIVERED -> base.filter { (it.deliveredAt ?: it.updatedAt) >= deliveredFrom }.sortedByDescending { it.deliveredAt ?: it.updatedAt }
        else -> base
    }
    val moreDelivered = chip.id == RepairBoard.DELIVERED && base.size > list.size

    fun moveTo(r: RepairOrder, col: RepairBoard.Column) {
        val from = RepairBoard.column(r, defs, now)
        if (from == col) return
        if (from == RepairBoard.Column.DELIVERED) { app.toast("${r.code} ya se entregó"); return }
        if (col == RepairBoard.Column.DELIVERED) {
            if (RepairStatus.isReady(r.status)) app.startDelivery(r) else app.toast("Para entregar ${r.code}, primero pásalo a Listo")
            return
        }
        val st = RepairBoard.targetStatus(col, defs) ?: return
        scope.launch {
            runCatching { app.repo.setRepairStatus(r.id, st) }
                .onSuccess {
                    app.toast("${r.code}: ${RepairStatus.label(st)}")
                    if (RepairStatus.kind(st) == StatusKind.READY && canWhatsApp(r, s.whatsappCountry)) readyPromptFor = r.id
                }
                .onFailure { app.toast(it.message ?: "No se pudo cambiar el estado") }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val showBoard = wide && board
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Reparaciones", subtitle = "Taller") {
                if (wide) {
                    if (app.allows(Screen.WorkshopReport)) OutlinedButton(
                        onClick = { app.open(Screen.WorkshopReport) }, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, AppTheme.extra.line),
                        contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.height(44.dp),
                    ) { Text("📊 Reportes", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = { app.open(Screen.RepairReceive()) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp).testTag("recibir-equipo"),
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                    ) { Icon(Icons.Rounded.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text("Recibir equipo", fontWeight = FontWeight.Bold) }
                } else {
                    if (app.allows(Screen.WorkshopReport)) SquareIconButton(Icons.Rounded.BarChart, "Reportes del taller") { app.open(Screen.WorkshopReport) }
                    if (scanner != null) SquareIconButton(Icons.Rounded.QrCodeScanner, "Escanear etiqueta del equipo") { scanner() }
                    Surface(
                        onClick = { app.open(Screen.RepairReceive()) }, shape = RoundedCornerShape(12.dp), color = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta,
                        modifier = Modifier.size(44.dp).testTag("recibir-equipo"),
                    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, "Recibir equipo") } }
                }
            }
            TouchLazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "kpis") {
                    KpiCards(kpis, wide, s.currencySymbol) { id -> chipId = id; query = ""; board = false }
                }
                item(key = "filtros") {
                    AppCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SearchBox(
                                query, { query = it }, "Nombre, teléfono, IMEI o REP-…", Modifier.weight(1f),
                                onSubmit = { scope.launch { if (app.openRepairByCode(query)) query = "" } },
                            )
                            if (wide) {
                                TechFilter(tech, techs) { tech = it }
                                ViewToggle(board) { b ->
                                    board = b
                                    scope.launch { withContext(app.platform.io) { runCatching { app.repo.metaPut(VIEW_KEY, if (b) "tablero" else "lista") } } }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            chips.forEach { c ->
                                val n = if (c.id == RepairBoard.DELIVERED) null else filtered.count { RepairBoard.matches(c, it, now) }
                                // En el tablero, elegir un filtro muestra la lista con ese filtro.
                                StatusChip(c.label, n, c.id == chip.id, danger = c.id == RepairBoard.LATE) { chipId = c.id; board = false }
                            }
                        }
                    }
                }
                if (repairs.isEmpty()) {
                    item(key = "vacio") {
                        EmptyState(Icons.Rounded.Build, "Todavía no hay equipos en el taller", "Toca \"Recibir equipo\" cuando un cliente te deje un teléfono o una computadora.")
                    }
                } else if (showBoard) {
                    item(key = "tablero") {
                        Board(filtered, readySince, now, onOpen = { app.open(Screen.RepairDetail(it.id)) }, onMove = ::moveTo,
                            onPhoto = { r -> viewerFor = r to 0 }, due = { r -> RepairInfo.due(r, linesByOrder[r.id].orEmpty()) },
                            together = together, stale = ::staleDays, onNews = { r -> newsFor = r.id })
                    }
                } else {
                    if (list.isEmpty()) item(key = "nada") {
                        when {
                            query.isNotBlank() -> EmptyState(Icons.Rounded.SearchOff, "No se encontró \"${query.trim()}\"", "Busca por el nombre, el teléfono, el IMEI o el código REP-…")
                            chip.id == RepairBoard.LATE -> EmptyState(Icons.Rounded.Build, "🎉 Nada atrasado", "Ningún equipo pasó su fecha de entrega.")
                            chip.id == RepairBoard.READY -> EmptyState(Icons.Rounded.Build, "No hay equipos listos", "Cuando un equipo esté listo, sale aquí para avisarle al cliente y entregarlo.")
                            else -> EmptyState(Icons.Rounded.Build, "No hay equipos aquí", "Elige otro filtro arriba para ver los demás.")
                        }
                    }
                    items(list, key = { it.id }) { r ->
                        val days = r.daysReady(readySince[r.id], now)
                        TallerRow(
                            r, wide, readySince[r.id], notifiedAt(r), days, RepairInfo.due(r, linesByOrder[r.id].orEmpty()), s.currencySymbol, now,
                            onOpen = { app.open(Screen.RepairDetail(r.id)) },
                            onPhoto = { viewerFor = r to 0 },
                            onWhatsApp = { prefer -> whatsappFor = r to prefer },
                            onDeliver = { app.startDelivery(r) },
                            together = together[r.id] ?: 0,
                            staleDays = staleDays(r), onNews = { newsFor = r.id },
                        )
                    }
                    if (moreDelivered) item(key = "mas") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { deliveredDays += RepairBoard.DELIVERED_DAYS }) { Text("Ver más (los de antes de ${Time.date(deliveredFrom)})", fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }
    }
    whatsappFor?.let { (r, prefer) -> WhatsAppDialog(r, onDismiss = { whatsappFor = null }, prefer = prefer) }
    viewerFor?.let { (r, i) ->
        PhotoViewer(r.photoList, i, onDismiss = { viewerFor = null }, subtitle = "${r.code} · ${r.deviceName} · ${r.clientName}", fileBase = r.code)
    }
    readyPromptFor?.let { id -> repairs.firstOrNull { it.id == id }?.let { r -> ReadyWhatsAppDialog(r) { readyPromptFor = null } } ?: run { readyPromptFor = null } }
    newsFor?.let { id -> repairs.firstOrNull { it.id == id }?.let { r -> RepairNewsSheet(r, onDismiss = { newsFor = null; RepairNewsPreview.listFor = null }) } ?: run { newsFor = null } }
}

/** Los números de arriba (computadora: 5 en fila; celular: 4 en dos filas, sin "Cobrado este mes"). Tocar uno filtra. */
@Composable
private fun KpiCards(k: RepairBoard.Kpis, wide: Boolean, sym: String, onFilter: (String) -> Unit) {
    val ex = AppTheme.extra
    val partsChip = "st:" + RepairStatus.PARTS
    val cards: List<@Composable (Modifier) -> Unit> = listOfNotNull(
        { m -> Kpi("En el taller", k.inShop.toString(), MaterialTheme.colorScheme.onSurface, if (k.inDiagnosis > 0) "${k.inDiagnosis} en diagnóstico" else null, m) { onFilter(RepairBoard.OPEN) } },
        { m -> Kpi("Listos para entregar", k.ready.toString(), ex.ok, if (k.readyDue > 0) "por cobrar ${Money.whole(k.readyDue, sym)}" else if (k.ready > 0) "todo pagado" else null, m) { onFilter(RepairBoard.READY) } },
        { m -> Kpi("Esperando pieza", k.waitingPart.toString(), if (AppTheme.extra.isDark) Color(0xFF9FA8F5) else PartsBlue, null, m) { onFilter(partsChip) } },
        { m ->
            val late = k.notPicked > 0
            Kpi("Sin retirar +${RepairInfo.REMIND_DAYS} días", k.notPicked.toString(), if (late) (if (ex.isDark) ex.cta else LateOrange) else ex.muted,
                k.notPickedFirst?.let { (name, d) -> "$name · $d días" }, m, orange = late) { onFilter(RepairBoard.READY) }
        },
        if (wide) ({ m -> Kpi("Cobrado este mes", Money.whole(k.collectedMonth, sym), MaterialTheme.colorScheme.onSurface,
            "${k.deliveredMonth} ${if (k.deliveredMonth == 1) "entregado" else "entregados"}", m) { onFilter(RepairBoard.DELIVERED) } }) else null,
    )
    if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
    } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
    }
}

@Composable
private fun Kpi(label: String, value: String, color: Color, sub: String?, modifier: Modifier, orange: Boolean = false, onClick: () -> Unit) {
    val (bg, border) = orangeSoft()
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = if (orange) bg else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (orange) border else AppTheme.extra.line), modifier = modifier.testTag("kpi-$label"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(label, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = color, maxLines = 1)
            if (sub != null) Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Un filtro de estado: "Listos  3" (con su cuenta); el elegido en verde. */
@Composable
private fun StatusChip(label: String, count: Int?, selected: Boolean, danger: Boolean = false, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    val fg = when { danger -> ex.danger; selected -> primary; else -> MaterialTheme.colorScheme.onSurface }
    Surface(
        onClick = onClick, shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) primary else ex.line),
        modifier = Modifier.heightIn(min = 34.dp).testTag("chip-$label"),
    ) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = fg, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1)
            if (count != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    count.toString(), color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (selected) MaterialTheme.colorScheme.surface.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/** "👤 Técnico: Todos ▾": todos, uno o los que no tienen técnico. */
@Composable
private fun TechFilter(tech: String?, techs: List<String>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
            modifier = Modifier.height(48.dp).testTag("filtro-tecnico"),
        ) {
            Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                Text("👤 Técnico: ${when (tech) { null -> "Todos"; "" -> "Sin asignar"; else -> tech }} ▾", fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            }
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Todos") }, onClick = { open = false; onPick(null) })
            techs.forEach { t -> DropdownMenuItem(text = { Text(t) }, onClick = { open = false; onPick(t) }) }
            DropdownMenuItem(text = { Text("Sin asignar") }, onClick = { open = false; onPick("") })
        }
    }
}

/** "☰ Lista | ▦ Tablero" (solo en la computadora). */
@Composable
private fun ViewToggle(board: Boolean, onChange: (Boolean) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
        .then(Modifier.padding(0.dp))) {
        listOf(false to "☰ Lista", true to "▦ Tablero").forEachIndexed { i, (b, t) ->
            val on = board == b
            Box(
                Modifier.fillMaxHeight().clip(RoundedCornerShape(topStart = if (i == 0) 12.dp else 0.dp, bottomStart = if (i == 0) 12.dp else 0.dp,
                    topEnd = if (i == 1) 12.dp else 0.dp, bottomEnd = if (i == 1) 12.dp else 0.dp))
                    .background(if (on) primary else MaterialTheme.colorScheme.surfaceContainer).clickable { onChange(b) }.padding(horizontal = 16.dp)
                    .testTag(if (b) "vista-tablero" else "vista-lista"),
                contentAlignment = Alignment.Center,
            ) { Text(t, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp) }
        }
    }
}

/** La foto del equipo (tocarla la abre en grande) o el icono del tipo de equipo si no tiene. */
@Composable
private fun RowThumb(r: RepairOrder, size: androidx.compose.ui.unit.Dp, onPhoto: () -> Unit) {
    val first = r.photoList.firstOrNull()
    if (first != null) PhotoThumb(first, Modifier.size(size).testTag("miniatura-${r.code}"), RoundedCornerShape(12.dp), lens = size >= 50.dp, maxSide = 240, onClick = onPhoto)
    else Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(deviceIcon(r.deviceType), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size * 0.48f))
    }
}

/** El estado en su color; listo hace una semana o más, en naranja: "Listo · hace 9 días". */
@Composable
private fun RowStatusPill(r: RepairOrder, days: Int) {
    if (RepairStatus.isReady(r.status) && RepairStatus.kind(r.status) == StatusKind.READY && days >= RepairInfo.REMIND_DAYS) {
        val (bg, _) = orangeSoft()
        com.vitrinapos.ui.components.Pill("Listo · hace $days días", if (AppTheme.extra.isDark) AppTheme.extra.cta else LateOrange, if (AppTheme.extra.isDark) bg else Color(0xFFFDE3D6))
    } else RepairStatusPill(r.status)
}

/** Lo que debe ("RD$3,500 / debe"), "Pagado" o, entregado, lo cobrado. */
@Composable
private fun DueText(r: RepairOrder, due: RepairDue, sym: String, big: Boolean) {
    val (amount, label) = when {
        RepairStatus.isClosed(r.status) -> Money.whole(r.total, sym) to "cobrado"
        due.kind == RepairDue.Kind.OWES || due.kind == RepairDue.Kind.NOT_REPAIRED -> Money.whole(due.amount, sym) to "debe"
        due.kind == RepairDue.Kind.PAID -> "Pagado" to null
        else -> null to null
    }
    if (amount == null) return
    Column(horizontalAlignment = Alignment.End) {
        Text(amount, fontWeight = FontWeight.ExtraBold, fontSize = if (big) 18.sp else 16.sp, maxLines = 1)
        if (label != null) Text(label, fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/**
 * Una orden en la lista: la foto (o el icono), el equipo, "cliente · falla", el estado, el código y cuándo; a la derecha lo
 * que debe y, en la computadora, 💬 WhatsApp ("Avisar" o "Recordar" si está lista) y "Entregar".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TallerRow(
    r: RepairOrder, wide: Boolean, readySince: Long?, notifiedAt: Long?, days: Int, due: RepairDue, sym: String, now: Long,
    onOpen: () -> Unit, onPhoto: () -> Unit, onWhatsApp: (String?) -> Unit, onDeliver: () -> Unit, together: Int = 0,
    staleDays: Int? = null, onNews: () -> Unit = {},
) {
    val ex = AppTheme.extra
    val w = RepairBoard.whenLine(r, readySince, notifiedAt, now)
    val ready = RepairStatus.isReady(r.status)
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (w.late) ex.danger.copy(alpha = 0.45f) else ex.line), modifier = Modifier.fillMaxWidth().testTag("orden-${r.code}"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RowThumb(r, if (wide) 60.dp else 54.dp, onPhoto)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(r.deviceName, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (r.notes.isNotBlank()) RepairNoteLine(r.notes)
                Text(listOf(r.clientName, r.problem).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.5.sp, color = ex.muted,
                    maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    RowStatusPill(r, days)
                    if (r.returnKind.isNotBlank()) ReturnChip(r.returnKind, Modifier.align(Alignment.CenterVertically))
                    Text(r.code, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = ex.muted, modifier = Modifier.align(Alignment.CenterVertically))
                    Text("· ${w.text}", fontSize = 13.sp, color = if (w.late) ex.danger else ex.muted, fontWeight = if (w.late) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.align(Alignment.CenterVertically))
                    if (together >= 2) TogetherChip(r, together, Modifier.align(Alignment.CenterVertically))
                    staleDays?.let { d -> RepairNewsChip(d, Modifier.align(Alignment.CenterVertically), onClick = onNews) }
                }
            }
            Spacer(Modifier.width(10.dp))
            DueText(r, due, sym, big = wide)
            if (wide) {
                Spacer(Modifier.width(12.dp))
                if (ready) {
                    val remind = days >= RepairInfo.REMIND_DAYS
                    if (notifiedAt == null || remind) OutlinedButton(
                        onClick = { onWhatsApp(if (remind) "Recordatorio para retirar" else com.vitrinapos.data.RepairMessages.READY_TITLE) },
                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, ex.line), contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(42.dp).testTag("avisar-${r.code}"),
                    ) { Text("💬 " + if (remind) "Recordar" else "Avisar", fontWeight = FontWeight.Bold) }
                    else ChatButton(r) { onWhatsApp(null) }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onDeliver, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.height(42.dp).testTag("entregar-${r.code}"),
                        colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
                    ) { Text("Entregar", fontWeight = FontWeight.Bold) }
                } else ChatButton(r) { onWhatsApp(null) }
            }
        }
    }
}

@Composable
private fun ChatButton(r: RepairOrder, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
        modifier = Modifier.size(42.dp).testTag("whatsapp-${r.code}"),
    ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Rounded.Chat, "WhatsApp", Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurface) } }
}

/** Lo que se arrastra en el tablero: la orden, dónde estaba la tarjeta (en la ventana), su tamaño y cuánto se movió. */
private data class Drag(val r: RepairOrder, val start: Offset, val size: Size, val delta: Offset = Offset.Zero)

/**
 * El tablero (computadora): Diagnóstico, En proceso (trabajo y espera), Listos y Entregados hoy. Se arrastra una tarjeta a
 * otra columna para cambiarle el estado; soltarla en "Entregados hoy" abre "Entregar y cobrar".
 */
@Composable
private fun Board(
    repairs: List<RepairOrder>, readySince: Map<Long, Long?>, now: Long,
    onOpen: (RepairOrder) -> Unit, onMove: (RepairOrder, RepairBoard.Column) -> Unit, onPhoto: (RepairOrder) -> Unit, due: (RepairOrder) -> RepairDue,
    together: Map<Long, Int> = emptyMap(),
    stale: (RepairOrder) -> Int? = { null }, onNews: (RepairOrder) -> Unit = {},
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val density = LocalDensity.current
    val cols = remember { mutableStateMapOf<RepairBoard.Column, Rect>() }
    val cards = remember { mutableStateMapOf<Long, Rect>() }
    var drag by remember { mutableStateOf<Drag?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val byCol = RepairBoard.Column.entries.associateWith { c -> repairs.filter { RepairBoard.column(it, RepairStatus.defs, now) == c } }
    val over = drag?.let { d -> val c = d.start + d.delta + Offset(d.size.width / 2, d.size.height / 2); cols.entries.firstOrNull { it.value.contains(c) }?.key }
    Column {
        Box(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RepairBoard.Column.entries.forEach { c ->
                    val items = byCol[c].orEmpty()
                    val target = over == c && drag != null && RepairBoard.column(drag!!.r, RepairStatus.defs, now) != c
                    Column(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 380.dp).clip(RoundedCornerShape(18.dp))
                            .background(if (target) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                            .onGloballyPositioned { cols[c] = it.boundsInRoot() }.padding(12.dp).testTag("columna-${c.title}"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${c.icon} ${c.title}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            Text(items.size.toString(), fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, fontSize = 14.sp)
                        }
                        if (items.isEmpty()) Text(if (c == RepairBoard.Column.DELIVERED) "Nada entregado hoy" else "Sin equipos", color = AppTheme.extra.muted, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp))
                        items.forEach { r ->
                            val dragging = drag?.r?.id == r.id
                            BoardCard(
                                r, r.daysReady(readySince[r.id], now), readySince[r.id], due(r), sym, now,
                                Modifier.alpha(if (dragging) 0.35f else 1f)
                                    .onGloballyPositioned { cards[r.id] = it.boundsInRoot() }
                                    .then(if (c == RepairBoard.Column.DELIVERED) Modifier else Modifier.pointerInput(r.id) {
                                        detectDragGestures(
                                            onDragStart = { cards[r.id]?.let { b -> drag = Drag(r, b.topLeft, b.size) } },
                                            onDrag = { change, amount -> change.consume(); drag = drag?.let { it.copy(delta = it.delta + amount) } },
                                            onDragEnd = {
                                                val d = drag
                                                drag = null
                                                if (d != null) {
                                                    val center = d.start + d.delta + Offset(d.size.width / 2, d.size.height / 2)
                                                    cols.entries.firstOrNull { it.value.contains(center) }?.key?.let { onMove(d.r, it) }
                                                }
                                            },
                                            onDragCancel = { drag = null },
                                        )
                                    }),
                                onOpen = { onOpen(r) }, onPhoto = { onPhoto(r) }, together = together[r.id] ?: 0, staleDays = stale(r), onNews = { onNews(r) },
                            )
                        }
                    }
                }
            }
            // La tarjeta que se arrastra, encima de todo.
            drag?.let { d ->
                val p = d.start + d.delta - origin
                Box(Modifier.offset { IntOffset(p.x.roundToInt(), p.y.roundToInt()) }.width(with(density) { d.size.width.toDp() }).zIndex(10f).alpha(0.95f)) {
                    BoardCard(d.r, d.r.daysReady(readySince[d.r.id], now), readySince[d.r.id], due(d.r), sym, now, Modifier, onOpen = {}, onPhoto = {}, lifted = true)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("En la computadora puedes arrastrar una tarjeta a otra columna para cambiarle el estado.", fontSize = 13.sp, color = AppTheme.extra.muted)
    }
}

/** Una tarjeta del tablero: la foto, el equipo, el cliente, en qué va o cuándo, y lo que debe. */
@Composable
private fun BoardCard(
    r: RepairOrder, days: Int, readySince: Long?, due: RepairDue, sym: String, now: Long, modifier: Modifier,
    onOpen: () -> Unit, onPhoto: () -> Unit, lifted: Boolean = false, together: Int = 0, staleDays: Int? = null, onNews: () -> Unit = {},
) {
    val ex = AppTheme.extra
    val ready = RepairStatus.isReady(r.status)
    val stale = ready && days >= RepairInfo.REMIND_DAYS
    val (obg, oborder) = orangeSoft()
    val line = when {
        stale -> "⚠ hace $days días"
        com.vitrinapos.data.RepairMessages.isPartsWait(r.status) -> "⏳ ${RepairStatus.label(r.status)}"
        RepairStatus.isPending(r.status) && r.estimatedAt != null -> "${RepairStatus.short(r.status)} · ${RepairBoard.whenLine(r, readySince, null, now).text}"
        else -> RepairBoard.whenLine(r, readySince, null, now).text.removePrefix("entregado ").removePrefix("recibido ")
    }
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(14.dp), color = if (stale) obg else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (stale) oborder else ex.line), shadowElevation = if (lifted) 10.dp else 0.dp,
        modifier = modifier.fillMaxWidth().testTag("tarjeta-${r.code}"),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            RowThumb(r, 42.dp, onPhoto)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val amount = when {
                    RepairStatus.isClosed(r.status) -> Money.whole(r.total, sym)
                    due.kind == RepairDue.Kind.OWES || due.kind == RepairDue.Kind.NOT_REPAIRED -> Money.whole(due.amount, sym)
                    due.kind == RepairDue.Kind.PAID -> "Pagado"
                    else -> "—"
                }
                // El equipo con lo que debe al lado; el cliente y en qué va, a todo lo ancho.
                Row(verticalAlignment = Alignment.Top) {
                    Text(r.deviceName, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    Text(amount, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
                }
                Text(r.clientName, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(line, fontSize = 13.sp, color = if (stale) (if (ex.isDark) ex.cta else LateOrange) else ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (together >= 2) TogetherChip(r, together, Modifier.padding(top = 4.dp))
                staleDays?.let { d -> Spacer(Modifier.height(5.dp)); RepairNewsChip(d, onClick = onNews) }
            }
        }
    }
}
