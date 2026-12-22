package com.vitrinapos.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CardMembership
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MemberRow
import com.vitrinapos.data.Memberships
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Membresías =================

/** Colores de cada cosa del centro de masajes: membresía (dorado), paquete (morado), tarjeta de regalo (rosado). */
object SpaKinds {
    val member = Color(0xFFC9922E); val memberSoft = Color(0xFFFBF1DE); val memberInk = Color(0xFF9A6B12)
    val pack = Color(0xFF7B61C9); val packSoft = Color(0xFFEDE7FB); val packInk = Color(0xFF5B43B0)
    val gift = Color(0xFFC2416B); val giftSoft = Color(0xFFFCE4EC); val giftInk = Color(0xFFA8325A)
}

/** Pone el plan con su cliente en el carrito y abre el cobro (inscribir o cobrar el mes). */
fun chargeMembership(app: AppState, plan: Product, client: Client) {
    app.clearCart()
    app.cart.add(CartLine.of(plan))
    app.cartClient = client
    app.selectTab(Screen.Pos)
    app.open(Screen.Checkout)
}

@Composable
fun MembershipsScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val tick by app.repo.membershipTick.collectAsState()
    val uses by app.repo.recentSessionUses.collectAsState()
    val products by app.repo.products.collectAsState()
    val clients by app.repo.clients.collectAsState()
    val rows by produceState(emptyList<MemberRow>(), tick, uses) { value = app.repo.memberships() }
    val plans = products.filter { it.membership == 1L && it.active == 1L }
    var tab by rememberSaveable { mutableStateOf(0) }
    var enrolling by remember { mutableStateOf(false) }
    var showPlans by remember { mutableStateOf(false) }
    var using by remember { mutableStateOf<MemberRow?>(null) }
    var pausing by remember { mutableStateOf<Pair<MemberRow, String>?>(null) }
    var autoFor by remember { mutableStateOf<MemberRow?>(null) }
    val autoPays by remember { app.repo.autoPaysFlow() }.collectAsState(emptyList())
    val auto = remember(autoPays) { autoPays.filter { it.kind == com.vitrinapos.data.Payments.AUTO_SPA }.associateBy { it.memberId } }
    val live = rows.filter { it.m.status != Memberships.CANCELLED }
    val active = live.filter { it.m.status == Memberships.ACTIVE }
    val tabs = listOf(
        "Todas · ${live.size}" to live,
        "Por cobrar · ${active.count { it.due }}" to active.filter { it.due },
        "Vencidas · ${active.count { it.overdue }}" to active.filter { it.overdue },
        "Pausadas · ${live.count { it.m.status == Memberships.PAUSED }}" to live.filter { it.m.status == Memberships.PAUSED },
        "Canceladas" to rows.filter { it.m.status == Memberships.CANCELLED },
    )
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Membresías", subtitle = "Clientes con plan mensual · cobros y sesiones del mes", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            TextButton(onClick = { showPlans = true }) { Text("Planes") }
            if (app.can(Permission.SELL)) com.vitrinapos.ui.components.SquareIconButton(Icons.Rounded.Add, "Inscribir cliente", primary = true) { enrolling = true }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 1000.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BoxWithConstraints {
                val cols = if (maxWidth > 700.dp) 4 else 2
                val now = Time.now()
                val week = active.filter { it.due }
                val tiles = listOf(
                    Triple("Miembros activos", "${active.count { it.upToDate }}", null),
                    Triple("Ingreso mensual fijo", Money.format(active.sumOf { it.plan?.price ?: 0 }, sym), MaterialTheme3.primary()),
                    Triple("Cobrar esta semana", "${week.size} · ${Money.format(week.sumOf { it.plan?.price ?: 0 }, sym)}", AppTheme.extra.warn),
                    Triple("Vencidas sin pagar", "${active.count { it.overdue }}", AppTheme.extra.danger),
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    tiles.chunked(cols).forEach { r ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            r.forEach { (k, v, c) ->
                                AppCard(Modifier.weight(1f)) {
                                    Text(k, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(v, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = c ?: androidx.compose.material3.MaterialTheme.colorScheme.onSurface, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                if (now < 0) Unit
            }
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { i, (l, _) -> com.vitrinapos.ui.components.FlatFilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(l) }, shape = RoundedCornerShape(10.dp)) }
            }
            val list = tabs[tab].second.sortedWith(compareBy<MemberRow> { !it.overdue }.thenBy { !it.due }.thenBy { it.client.name.lowercase() })
            if (list.isEmpty()) EmptyState(Icons.Rounded.CardMembership, if (rows.isEmpty()) "Todavía no hay miembros" else "Nadie aquí",
                if (plans.isEmpty()) "Primero crea un plan: un servicio con “Membresía mensual” (Planes → Nuevo plan)." else "Toca + para inscribir a un cliente en un plan; al cobrar, queda aquí con sus sesiones del mes.")
            else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                list.forEachIndexed { i, r ->
                    if (i > 0) Divider()
                    MemberRowView(r, sym, autoPayNote(auto[r.m.id], r.m.paidUntil)?.takeIf { r.m.status == Memberships.ACTIVE },
                        onAuto = if (app.planHas("membresias") && r.m.status == Memberships.ACTIVE) ({ autoFor = r }) else null,
                        onCharge = { r.plan?.let { chargeMembership(app, it, r.client) } ?: app.toast("El plan ya no existe") },
                        onUse = { using = r },
                        onPause = { pausing = r to Memberships.PAUSED },
                        onResume = { scope.launch { runCatching { app.repo.setMembership(r.m.id, Memberships.ACTIVE) }.onSuccess { app.toast("Membresía reanudada") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                        onCancel = { pausing = r to Memberships.CANCELLED },
                    )
                }
            }
            Text("Cobrar abre el cobro en Vender ya listo (plan + cliente); al pagar, se renueva el mes con sus sesiones. El recordatorio de cobro se envía por WhatsApp desde el menú ⋮ de cada cliente." +
                " En ⋮ → Cobro automático le mandas el enlace para guardar su tarjeta: la membresía se cobra sola el día que vence.",
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
    if (enrolling) EnrollDialog(plans, clients, onDone = { enrolling = false })
    if (showPlans) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { showPlans = false },
        title = { Text("Planes de membresía") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (plans.isEmpty()) Text("No hay planes. Un plan es un servicio con “Paquete de sesiones” y “Membresía mensual” encendido.", fontSize = 13.sp)
                plans.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { showPlans = false; app.open(Screen.ProductForm(p.id)) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Text("${p.sessions} sesiones al mes" + if (p.rollover == 1L) " · las que sobran pasan" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Text(Money.format(p.price, sym), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        confirmButton = { if (app.can(Permission.CATALOG_EDIT)) TextButton(onClick = { showPlans = false; app.open(Screen.ProductForm()) }) { Text("+ Nuevo plan") } },
        dismissButton = { TextButton(onClick = { showPlans = false }) { Text("Cerrar") } },
    )
    autoFor?.let { r ->
        AutoPayDialog(com.vitrinapos.data.Payments.AUTO_SPA, r.m.id, r.client.name, r.client.phone, r.plan?.name ?: "", Money.format(r.plan?.price ?: 0, sym),
            r.m.paidUntil, r.m.status == Memberships.ACTIVE) { autoFor = null }
    }
    using?.let { r ->
        val pk = r.pack
        if (pk == null || pk.used >= pk.sessions || (pk.expiresAt ?: Long.MAX_VALUE) < Time.now()) { using = null; app.toast("No le quedan sesiones este mes: cobra el mes para renovarlas") }
        else UseSessionDialog(pk, r.client) { id -> using = null; if (id != null) app.open(Screen.SessionTicket(id)) }
    }
    pausing?.let { (r, status) ->
        var note by remember { mutableStateOf("") }
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { pausing = null },
            title = { Text(if (status == Memberships.PAUSED) "Pausar la membresía" else "Cancelar la membresía") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (status == Memberships.PAUSED) "Lo pagado se congela: al reanudar, se corre la fecha de cobro por los días que estuvo pausada."
                        else "${r.client.name} sale de la lista de miembros. Puede volver a inscribirse cuando quiera.", fontSize = 13.sp)
                    TextInput(note, { note = it }, "Motivo (opcional)", placeholder = if (status == Memberships.PAUSED) "Viaje" else "")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { runCatching { app.repo.setMembership(r.m.id, status, note) }.onSuccess { pausing = null; app.toast("Listo") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text(if (status == Memberships.PAUSED) "Pausar" else "Cancelar membresía", color = if (status == Memberships.CANCELLED) AppTheme.extra.danger else Color.Unspecified) }
            },
            dismissButton = { TextButton(onClick = { pausing = null }) { Text("Volver") } },
        )
    }
}

private object MaterialTheme3 { @Composable fun primary() = androidx.compose.material3.MaterialTheme.colorScheme.primary }

@Composable
private fun MemberRowView(r: MemberRow, sym: String, auto: AutoPayNote?, onAuto: (() -> Unit)?, onCharge: () -> Unit, onUse: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onCancel: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    var menu by remember { mutableStateOf(false) }
    val pk = r.pack
    val days = r.daysLeft()
    BoxWithConstraints { val wide = maxWidth > 640.dp; Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { app.open(Screen.ClientDetail(r.client.id)) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.client.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // En el celular el plan va en la línea de abajo: al lado no le deja espacio al nombre.
                    if (wide) { Spacer(Modifier.width(6.dp)); Pill(r.plan?.name ?: "Plan", SpaKinds.memberInk, SpaKinds.memberSoft) }
                }
                Text(
                    when (r.m.status) {
                        Memberships.PAUSED -> "Pausada" + (r.m.note.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                        Memberships.CANCELLED -> "Cancelada" + (r.m.note.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                        else -> if (wide) "Miembro desde ${Time.shortDate(r.m.startedAt)} · se cobra el ${Time.local(r.m.paidUntil).dayOfMonth}"
                            else (r.plan?.name ?: "Plan") + " · " + Money.format(r.plan?.price ?: 0, sym)
                    }, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // Se cobra sola (o por qué no se pudo): se ve en "Por cobrar" sin abrirla.
                if (wide) auto?.let { n -> AutoPayNoteText(n, Modifier.clickable(enabled = onAuto != null) { onAuto?.invoke() }) }
                // En el celular, el estado va aquí (a la derecha no le deja espacio al nombre).
                if (!wide) Box(Modifier.padding(top = 4.dp)) { StatePill(r, days) }
                if (!wide && pk != null && r.m.status == Memberships.ACTIVE) SessionsBar(pk, r.upToDate, Modifier.padding(top = 4.dp).fillMaxWidth(0.8f))
            }
            if (wide) Box(Modifier.width(170.dp).padding(horizontal = 10.dp)) { if (pk != null && r.m.status == Memberships.ACTIVE) SessionsBar(pk, r.upToDate, Modifier.fillMaxWidth()) }
            if (wide) Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(horizontal = 8.dp)) {
                StatePill(r, days)
                Text(if (r.m.status == Memberships.ACTIVE && (r.due || r.overdue)) Money.format(r.plan?.price ?: 0, sym) else "próximo cobro ${Time.shortDate(r.m.paidUntil)}",
                    fontSize = 11.sp, color = ex.muted, maxLines = 1)
            } else Spacer(Modifier.width(8.dp))
            // Botón del tamaño de su texto (no se estira).
            when {
                r.m.status == Memberships.PAUSED -> OutlinedButton(onClick = onResume, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Reanudar", fontSize = 13.sp) }
                r.m.status == Memberships.CANCELLED -> OutlinedButton(onClick = onCharge, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Inscribir", fontSize = 13.sp) }
                (r.due || r.overdue) && auto?.ok == true -> OutlinedButton(onClick = onUse, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Usar sesión", fontSize = 13.sp) }
                r.due || r.overdue -> Button(onClick = onCharge, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Cobrar", fontSize = 13.sp) }
                else -> OutlinedButton(onClick = onUse, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Usar sesión", fontSize = 13.sp) }
            }
            if (r.m.status != Memberships.CANCELLED) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (r.m.status == Memberships.ACTIVE) {
                        DropdownMenuItem(text = { Text("Cobrar el mes") }, onClick = { menu = false; onCharge() })
                        DropdownMenuItem(text = { Text("Usar sesión") }, onClick = { menu = false; onUse() })
                        if (onAuto != null) DropdownMenuItem(text = { Text("Cobro automático (tarjeta)") }, onClick = { menu = false; onAuto() })
                        com.vitrinapos.data.whatsappNumber(r.client.phone, app.settings.whatsappCountry)?.let { num ->
                            DropdownMenuItem(text = { Text("Recordar el cobro por WhatsApp") }, onClick = {
                                menu = false
                                scope.launch {
                                    // Si su cobro automático falló, el aviso lleva un enlace para pagar (o cambiar la tarjeta).
                                    val text = "Hola ${r.client.name.substringBefore(' ')}, le recordamos que su membresía ${r.plan?.name ?: ""} en ${app.settingsNow.businessName} " +
                                        (if (r.overdue) "venció el ${Time.date(r.m.paidUntil)}" else "se renueva el ${Time.date(r.m.paidUntil)}") +
                                        " (${Money.format(r.plan?.price ?: 0, sym)}). ¡Le esperamos!" + app.autoPayRetryLine(com.vitrinapos.data.Payments.AUTO_SPA, r.m.id)
                                    val url = "https://wa.me/$num?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                                    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Recordatorio"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
                                }
                            })
                        }
                        DropdownMenuItem(text = { Text("Pausar") }, onClick = { menu = false; onPause() })
                    }
                    DropdownMenuItem(text = { Text("Cancelar membresía", color = ex.danger) }, onClick = { menu = false; onCancel() })
                }
            }
        }
        // En el celular, la nota del cobro automático va a lo ancho, debajo.
        if (!wide) auto?.let { n -> AutoPayNoteText(n, Modifier.padding(bottom = 8.dp).clickable(enabled = onAuto != null) { onAuto?.invoke() }) }
        }
    }
}

@Composable
private fun StatePill(r: MemberRow, days: Int) {
    val ex = AppTheme.extra
    when {
        r.m.status == Memberships.PAUSED -> Pill("Pausada", ex.muted, androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant)
        r.m.status == Memberships.CANCELLED -> Pill("Cancelada", ex.muted, androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant)
        r.overdue -> Pill(if (days == -1) "Venció ayer" else "Vencida hace ${-days} días", ex.danger, ex.dangerSoft)
        r.due -> Pill(if (days == 0) "Cobrar hoy" else "Cobrar en $days ${if (days == 1) "día" else "días"}", ex.warn, ex.warnSoft)
        else -> Pill("Al día", ex.ok, ex.okSoft)
    }
}

@Composable
private fun SessionsBar(pk: com.vitrinapos.db.ClientPackage, paid: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(if (paid) "Este mes: ${pk.used} de ${pk.sessions} sesiones" else "Mes sin pagar", fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
        LinearProgressIndicator(progress = { if (!paid || pk.sessions == 0L) 0f else pk.used.toFloat() / pk.sessions },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)), color = SpaKinds.member, trackColor = AppTheme.extra.line)
    }
}

/** Inscribir: el plan y el cliente; se cobra el primer mes en Vender. */
@Composable
private fun EnrollDialog(plans: List<Product>, clients: List<Client>, onDone: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    var plan by remember { mutableStateOf(plans.singleOrNull()) }
    var client by remember { mutableStateOf<Client?>(null) }
    var pick by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Inscribir cliente") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (plans.isEmpty()) Text("No hay planes: crea un servicio con “Membresía mensual” encendido (Planes → Nuevo plan).", fontSize = 13.sp)
                plans.forEach { p ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = plan?.id == p.id, onClick = { plan = p }, label = { Text("${p.name} · ${Money.format(p.price, sym)}") }, shape = RoundedCornerShape(10.dp))
                }
                OutlinedButton(onClick = { pick = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text(client?.name ?: "Elegir cliente") }
                Text("Se cobra el primer mes en Vender; al pagar, queda en Membresías con sus sesiones.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(enabled = plan != null && client != null, onClick = { onDone(); chargeMembership(app, plan!!, client!!) }) { Text("Cobrar ${plan?.let { Money.format(it.price, sym) } ?: ""}") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
    if (pick) ClientPickerDialog(clients, onPick = { c -> client = c; pick = false }, onNew = { pick = false; app.open(Screen.ClientForm()) }, onDismiss = { pick = false })
}
