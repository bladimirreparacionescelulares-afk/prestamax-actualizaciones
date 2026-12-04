@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CardMembership
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashMembers
import com.vitrinapos.data.WashPlan
import com.vitrinapos.data.Washes
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.db.WashMember
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

/** Lo que dice un plan en una línea por renglón (para la tarjeta). */
private fun planLines(app: AppState, p: WashPlan, services: List<Product>): List<String> = buildList {
    val names = services.filter { it.id in p.services }.joinToString(" y ") { it.name.lowercase() }.ifBlank { "lavado" }
    add(if (p.washes == 0) "${names.replaceFirstChar { it.uppercase() }} ilimitado" else "${p.washes} ${if (p.washes == 1) "lavado" else "lavados"}${if (p.monthly) " al mes" else ""}: $names")
    add(if (p.sizes.isEmpty()) "Todos los tamaños" else VehicleType.entries.filter { it.name in p.sizes }.joinToString(", ") { it.label })
    add("${p.plates} ${if (p.plates == 1) "placa" else "placas"} por socio")
    if (p.perDay > 0) add("Máximo ${p.perDay} ${if (p.perDay == 1) "lavado" else "lavados"} por día")
    add(if (p.monthly) (if (p.rollover) "Lo que sobra pasa al otro mes" else "Lo que sobra no pasa al otro mes") else "Vence en ${p.days} días")
}

// ============================================================================
// Planes y paquetes
// ============================================================================

@Composable
fun WashPlansScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val products by app.repo.products.collectAsState()
    val plans = remember(products) { app.repo.washPlans(products) }
    val services = remember(products) { app.repo.washServices(products) }
    val members by remember { app.repo.washMembers() }.collectAsState(emptyList())
    var editing by remember { mutableStateOf<Product?>(null) }
    var creating by remember { mutableStateOf(false) }
    if (editing != null || creating) WashPlanDialog(app, editing, services) { editing = null; creating = false }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Planes y paquetes", subtitle = "Lo que vendes por adelantado: membresías mensuales y paquetes de lavados", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Nuevo plan") }
        }
        if (plans.isEmpty()) {
            EmptyState(Icons.Rounded.CardMembership, "Todavía no hay planes", "Crea una membresía mensual (por ejemplo, 4 lavados al mes) o un paquete prepagado (10 lavados) para vender por adelantado.") {
                Button(onClick = { creating = true }) { Text("Crear el primer plan") }
            }
            return@Column
        }
        FlowRow(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            plans.forEach { p ->
                val plan = WashPlan.parse(p.washPlan) ?: return@forEach
                val count = members.count { it.productId == p.id && WashMembers.state(it, Time.now()) != WashMembers.CANCELLED && it.paidUntil >= Time.now() }
                AppCard(Modifier.widthIn(min = 260.dp, max = 340.dp), onClick = { editing = p }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (plan.monthly) "MEMBRESÍA MENSUAL" else "PAQUETE PREPAGADO", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.weight(1f))
                        Pill("$count ${if (plan.monthly) "socios" else "activos"}", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                    }
                    Text(p.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Money.format(p.price, s.currencySymbol), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                        Text(if (plan.monthly) " / mes" else " una vez", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    planLines(app, plan, services).forEach { Text("✓ $it", fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
    }
}

@Composable
private fun WashPlanDialog(app: AppState, p: Product?, services: List<Product>, onDone: () -> Unit) {
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val old = p?.let { WashPlan.parse(it.washPlan) } ?: WashPlan(services = services.firstOrNull { it.name.contains("completo", true) }?.let { listOf(it.id) } ?: emptyList())
    var name by remember { mutableStateOf(p?.name ?: "") }
    var price by remember { mutableStateOf(p?.price) }
    var monthly by remember { mutableStateOf(old.monthly) }
    var washes by remember { mutableStateOf(old.washes.toString()) }
    var unlimited by remember { mutableStateOf(old.washes == 0) }
    val chosen = remember { mutableStateListOf<Long>().apply { addAll(old.services) } }
    val sizes = remember { mutableStateListOf<String>().apply { addAll(old.sizes) } }
    var plates by remember { mutableStateOf(old.plates) }
    var perDay by remember { mutableStateOf(old.perDay) }
    var rollover by remember { mutableStateOf(old.rollover) }
    var days by remember { mutableStateOf(old.days) }
    var busy by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && (price ?: 0) > 0 && chosen.isNotEmpty() && (unlimited || (washes.toIntOrNull() ?: 0) > 0)
    if (delete && p != null) ConfirmDialog("Quitar “${p.name}”", "Ya no se podrá vender. Los socios que ya lo tienen lo siguen usando hasta que venza.", "Quitar",
        onConfirm = { delete = false; scope.launch { runCatching { app.repo.deleteProduct(p.id) }.onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } } },
        onDismiss = { delete = false }, destructive = true)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (p == null) "Nuevo plan" else "Editar · ${p.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(name, { name = it }, "Nombre (por ejemplo, Club Oro)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = monthly, onClick = { monthly = true }, label = { Text("Membresía mensual") })
                    FlatFilterChip(selected = !monthly, onClick = { monthly = false }, label = { Text("Paquete prepagado") })
                }
                MoneyInput(price, { price = it }, if (monthly) "Precio al mes" else "Precio del paquete")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!unlimited) OutlinedTextField(washes, { washes = it.filter(Char::isDigit).take(3) }, label = { Text(if (monthly) "Lavados al mes" else "Lavados del paquete") },
                        singleLine = true, modifier = Modifier.width(170.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (monthly) FlatFilterChip(selected = unlimited, onClick = { unlimited = !unlimited }, label = { Text("Ilimitados") })
                }
                Text("Servicios que cubre", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    services.forEach { sv -> FlatFilterChip(selected = sv.id in chosen, onClick = { if (sv.id in chosen) chosen.remove(sv.id) else chosen.add(sv.id) }, label = { Text(sv.name) }) }
                }
                Text("Tamaños (ninguno marcado = todos)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleType.entries.forEach { v -> FlatFilterChip(selected = v.name in sizes, onClick = { if (v.name in sizes) sizes.remove(v.name) else sizes.add(v.name) }, label = { Text(v.label) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Placas por socio", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    (1..3).forEach { n -> FlatFilterChip(selected = plates == n, onClick = { plates = n }, label = { Text("$n") }, modifier = Modifier.padding(start = 6.dp)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Máximo por día", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    listOf(1 to "1", 2 to "2", 0 to "Sin máximo").forEach { (n, l) -> FlatFilterChip(selected = perDay == n, onClick = { perDay = n }, label = { Text(l) }, modifier = Modifier.padding(start = 6.dp)) }
                }
                if (monthly && !unlimited) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Lo que sobra al terminar el mes", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    FlatFilterChip(selected = !rollover, onClick = { rollover = false }, label = { Text("Se pierde") }, modifier = Modifier.padding(start = 6.dp))
                    FlatFilterChip(selected = rollover, onClick = { rollover = true }, label = { Text("Pasa") }, modifier = Modifier.padding(start = 6.dp))
                }
                if (!monthly) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Vence en", modifier = Modifier.weight(1f), fontSize = 14.sp)
                    listOf(30 to "1 mes", 90 to "3 meses", 180 to "6 meses", 365 to "1 año").forEach { (n, l) ->
                        FlatFilterChip(selected = days == n, onClick = { days = n }, label = { Text(l) }, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                Text("Se vende en Caja como cualquier venta, con su comprobante.", fontSize = 12.sp, color = ex.muted)
            }
        },
        confirmButton = {
            Button(enabled = ok && !busy, onClick = {
                busy = true
                val plan = WashPlan(monthly, if (unlimited && monthly) 0 else washes.toIntOrNull() ?: 0, chosen.toList(), sizes.toList(), plates, perDay, monthly && rollover, days)
                scope.launch {
                    runCatching {
                        app.repo.saveProduct(ProductDraft(p?.id, name.trim(), p?.code ?: "", p?.categoryId, p?.supplierId, 0, price ?: 0, 0.0, 0.0, "plan",
                            p?.let { it.taxable == 1L } ?: true, false, null, p?.description ?: "", isService = true, washPlan = plan))
                    }.onSuccess { app.toast("Plan guardado"); onDone() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("Guardar plan") }
        },
        dismissButton = {
            Row {
                if (p != null) TextButton(onClick = { delete = true }) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDone) { Text("Cancelar") }
            }
        },
    )
}

// ============================================================================
// Membresías (los socios)
// ============================================================================

@Composable
fun WashMembersScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val now = remember { Time.now() }
    val members by remember { app.repo.washMembers() }.collectAsState(emptyList())
    val products by app.repo.products.collectAsState()
    val plans = remember(products) { app.repo.washPlans(products) }
    var selling by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<WashMember?>(null) }
    var filter by remember { mutableStateOf("live") }
    if (selling) SellPlanDialog(app, plans) { selling = false }
    shown?.let { m -> MemberDialog(app, m) { shown = null } }
    val live = members.filter { it.status == WashMembers.ACTIVE }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Membresías", subtitle = "Socios, lo que han usado y cuándo renuevan", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide && app.allows(Screen.WashPlans)) OutlinedButton(onClick = { app.open(Screen.WashPlans) }, shape = RoundedCornerShape(12.dp)) { Text("Planes y paquetes") }
                Button(onClick = { if (plans.isEmpty()) app.open(Screen.WashPlans) else selling = true }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(if (wide) "Vender plan" else "Vender")
                }
            }
            if (members.isEmpty()) {
                EmptyState(Icons.Rounded.CardMembership, "Todavía no hay socios",
                    if (plans.isEmpty()) "Primero crea tus planes (membresías mensuales o paquetes de lavados)." else "Vende un plan a un cliente: queda como socio con su placa.") {
                    Button(onClick = { if (plans.isEmpty()) app.open(Screen.WashPlans) else selling = true }) { Text(if (plans.isEmpty()) "Crear planes" else "Vender plan") }
                }
                return@Column
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp).widthIn(max = 1100.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val ok = live.count { WashMembers.state(it, now) in setOf("OK", "SOON") }
                    listOf(
                        Triple("Socios al día", ok.toString(), Color.Unspecified),
                        Triple("Renuevan esta semana", live.count { it.monthly == 1L && it.paidUntil in now..(now + 7 * 86_400_000L) }.toString(), ex.warn),
                        Triple("Vencidas", live.count { WashMembers.state(it, now) == "EXPIRED" }.toString(), ex.danger),
                        Triple("Lavados usados", live.sumOf { it.used }.toString(), Color.Unspecified),
                    ).forEach { (k, v, c) -> AppCard(Modifier.widthIn(min = 160.dp)) { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c) } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = filter == "live", onClick = { filter = "live" }, label = { Text("Activas") })
                    FlatFilterChip(selected = filter == "due", onClick = { filter = "due" }, label = { Text("Por renovar y vencidas") })
                    FlatFilterChip(selected = filter == "all", onClick = { filter = "all" }, label = { Text("Todas") })
                }
                val list = members.filter { m ->
                    when (filter) {
                        "live" -> m.status == WashMembers.ACTIVE
                        "due" -> m.status == WashMembers.ACTIVE && WashMembers.state(m, now) in setOf("SOON", "EXPIRED")
                        else -> true
                    }
                }
                AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    if (list.isEmpty()) Text("Nada en esta lista.", color = ex.muted, modifier = Modifier.padding(12.dp))
                    list.forEach { m -> MemberRow(app, m, now, wide) { shown = m } }
                }
                Text("🔔 Cuando falten 3 días o menos para renovar, toca “WhatsApp” para avisarle. Si no renueva, la membresía queda vencida: sus turnos se cobran normal hasta que pague.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(12.dp))
            }
        }
    }
}

@Composable
private fun MemberRow(app: AppState, m: WashMember, now: Long, wide: Boolean, onOpen: () -> Unit) {
    val ex = AppTheme.extra
    val state = WashMembers.state(m, now)
    val (label, fg, bg) = when (state) {
        "OK" -> Triple("Al día", ex.ok, ex.okSoft)
        "SOON" -> Triple("Renueva en ${((m.paidUntil - now) / 86_400_000L).coerceAtLeast(0)} días", ex.warn, ex.warnSoft)
        "EXPIRED" -> Triple("Vencida", ex.danger, ex.dangerSoft)
        else -> Triple("Cancelada", ex.muted, MaterialTheme.colorScheme.surfaceVariant)
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1.3f)) {
            Text(m.clientName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (wide) m.phone else m.planName, fontSize = 12.sp, color = ex.muted, maxLines = 1)
        }
        if (wide) {
            Row(Modifier.weight(1.2f), horizontalArrangement = Arrangement.spacedBy(4.dp)) { WashMembers.platesOf(m).forEach { PlateTag(it) } }
            Text(m.planName, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.weight(1.2f), verticalAlignment = Alignment.CenterVertically) {
                if (m.washes > 0) {
                    Box(Modifier.width(80.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(ex.line)) {
                        Box(Modifier.fillMaxWidth((m.used.toFloat() / m.washes).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
                    }
                    Spacer(Modifier.width(6.dp)); Text("${m.used} de ${m.washes}", fontSize = 13.sp)
                } else Text("${m.used} lavados", fontSize = 13.sp)
            }
            Text((if (m.monthly == 1L) "" else "vence ") + Time.shortDate(m.paidUntil), modifier = Modifier.weight(0.8f), fontSize = 13.sp)
        }
        Pill(label, fg, bg)
    }
    HorizontalDivider(color = ex.line)
}

/** Vender un plan: cliente, placas y plan; se cobra en Caja. */
@Composable
private fun SellPlanDialog(app: AppState, plans: List<Product>, renew: WashMember? = null, onDone: () -> Unit) {
    val s = app.settings
    val clients by app.repo.clients.collectAsState()
    var client by remember { mutableStateOf<Client?>(null) }
    LaunchedEffect(renew) { renew?.let { client = app.repo.clientById(it.clientId) } }
    var pickClient by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf(plans.firstOrNull { it.id == renew?.productId } ?: plans.firstOrNull()) }
    val max = plan?.let { WashPlan.parse(it.washPlan)?.plates } ?: 1
    val plates = remember { mutableStateListOf<String>().apply { addAll(renew?.let { WashMembers.platesOf(it) } ?: listOf("")) } }
    if (pickClient) ClientPickerDialog(clients, onPick = { c -> if (c != null) client = c; pickClient = false },
        onNew = { pickClient = false; onDone(); app.open(Screen.ClientForm(null)) }, onDismiss = { pickClient = false })
    val ok = client != null && plan != null && plates.any { Washes.plate(it).length >= 3 }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (renew != null) "Renovar · ${renew.clientName}" else "Vender plan") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Cliente", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                OutlinedButton(onClick = { pickClient = true }, enabled = renew == null, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(client?.let { "${it.name} · ${it.phone}" } ?: "Elegir cliente", maxLines = 1)
                }
                Text("Placas (${max} en este plan)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                plates.toList().forEachIndexed { i, pl ->
                    TextInput(pl, { plates[i] = Washes.plate(it) }, "Placa ${i + 1}")
                }
                if (plates.size < max) TextButton(onClick = { plates += "" }) { Text("+ Otra placa") }
                Text("Plan", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    plans.forEach { p ->
                        val monthly = WashPlan.parse(p.washPlan)?.monthly == true
                        FlatFilterChip(selected = plan?.id == p.id, enabled = renew == null, onClick = { plan = p },
                            label = { Text("${p.name} · ${Money.format(p.price, s.currencySymbol)}${if (monthly) "/mes" else ""}") })
                    }
                }
                Text(if (renew != null) "El nuevo mes empieza donde termina lo pagado." else "Empieza hoy. Se cobra en Caja como una venta (con su comprobante).",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                onDone()
                app.sellWashPlan(plan!!, client!!, plates.map { Washes.plate(it) }.filter { it.length >= 3 }, renew?.id)
            }, colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta)) {
                Text("Cobrar ${plan?.let { Money.format(it.price, s.currencySymbol) } ?: ""}")
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

@Composable
private fun MemberDialog(app: AppState, m: WashMember, onDone: () -> Unit) {
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val plans = remember(products) { app.repo.washPlans(products) }
    var renew by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val now = Time.now()
    val state = WashMembers.state(m, now)
    if (renew) { SellPlanDialog(app, plans, m) { renew = false; onDone() }; return }
    if (cancel) ConfirmDialog("Cancelar la membresía de ${m.clientName}", "Ya no se podrá usar. Lo pagado no se devuelve aquí (si hace falta, anula la venta).", "Cancelar membresía",
        onConfirm = { cancel = false; scope.launch { runCatching { app.repo.cancelWashMember(m.id) }.onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } } },
        onDismiss = { cancel = false }, destructive = true)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(m.clientName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${m.planName} · ${if (m.monthly == 1L) "mensual" else "paquete"}", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { WashMembers.platesOf(m).forEach { PlateTag(it) } }
                Text(if (m.washes > 0) "Usó ${m.used} de ${m.washes} lavados${if (m.monthly == 1L) " de este mes" else ""}" else "Lavados ilimitados · usó ${m.used}")
                Text((if (m.monthly == 1L) "Pagado hasta " else "Vence el ") + Time.date(m.paidUntil) + when (state) { "EXPIRED" -> " · vencida"; "CANCELLED" -> " · cancelada"; else -> "" },
                    color = if (state == "EXPIRED") ex.danger else Color.Unspecified)
                Text(m.phone, color = ex.muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (m.status == WashMembers.ACTIVE && plans.any { it.id == m.productId }) Button(onClick = { renew = true }, shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta)) { Text(if (state == "EXPIRED") "Cobrar renovación" else "Renovar") }
                    whatsappNumber(m.phone, s.whatsappCountry)?.let { number ->
                        OutlinedButton(onClick = {
                            val price = products.firstOrNull { it.id == m.productId }?.let { Money.format(it.price, s.currencySymbol) } ?: ""
                            val text = "Hola ${m.clientName.substringBefore(' ')}, tu ${m.planName} en ${s.businessName} " +
                                (if (state == "EXPIRED") "venció el ${Time.date(m.paidUntil)}" else "se renueva el ${Time.date(m.paidUntil)}") +
                                (if (price.isNotBlank()) ": $price." else ".") + (if (m.washes > 0) " Usaste ${m.used} de tus ${m.washes} lavados." else "") + " ¡Gracias por ser socio!"
                            val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                            if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Membresía"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
                        }, shape = RoundedCornerShape(12.dp)) { Text("WhatsApp") }
                    }
                    WashMembers.platesOf(m).firstOrNull()?.let { pl -> OutlinedButton(onClick = { onDone(); app.open(Screen.WashVehicle(pl)) }, shape = RoundedCornerShape(12.dp)) { Text("Ver vehículo") } }
                    if (m.status == WashMembers.ACTIVE && app.can(com.vitrinapos.data.Permission.VOID_SALES)) TextButton(onClick = { cancel = true }) { Text("Cancelar", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Cerrar") } },
    )
}
