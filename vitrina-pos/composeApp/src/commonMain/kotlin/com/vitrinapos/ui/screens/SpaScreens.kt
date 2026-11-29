package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.SpaStatus
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.db.ClientPackage
import com.vitrinapos.db.SessionUse
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Centro de masajes: paquetes de sesiones =================

/** Color del módulo (lila), con su fondo suave según el tema. */
private val SpaColor @Composable get() = if (AppTheme.extra.isDark) Color(0xFFB9A6F0) else Color(0xFF7B61C9)
private val SpaSoft @Composable get() = if (AppTheme.extra.isDark) Color(0xFF2E2840) else Color(0xFFEDE7FB)

private fun ClientPackage.left() = (sessions - used).coerceAtLeast(0)
private fun ClientPackage.expired(now: Long = Time.now()) = (expiresAt ?: 0) in 1 until now

/** Pantalla del módulo: clientes con sesiones por usar y los paquetes que se venden. */
@Composable
fun SpaScreen(initialTab: Int = 0) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val active by app.repo.activePackages.collectAsState()
    val products by app.repo.products.collectAsState()
    val clients by app.repo.clients.collectAsState()
    var tab by remember { mutableStateOf(initialTab) }
    var query by remember { mutableStateOf("") }
    val packs = products.filter { it.sessions > 0 }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Masajes", subtitle = "Paquetes de sesiones", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (app.can(Permission.CATALOG_EDIT)) SquareIconButton(Icons.Rounded.Add, "Nuevo paquete", primary = true) { app.open(Screen.ProductForm()) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Clientes · ${active.size}") }, shape = RoundedCornerShape(10.dp))
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Paquetes · ${packs.size}") }, shape = RoundedCornerShape(10.dp))
            FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Terapeutas") }, shape = RoundedCornerShape(10.dp))
        }
        if (tab == 0) SearchBox(query, { query = it }, "Buscar cliente", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        LazyColumn(
            Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (tab == 0) {
                val byId = clients.associateBy { it.id }
                val list = active.filter { query.isBlank() || byId[it.clientId]?.name?.contains(query.trim(), true) == true || it.name.contains(query.trim(), true) }
                    .sortedWith(compareBy<ClientPackage> { it.left() }.thenBy { it.expiresAt ?: Long.MAX_VALUE })
                if (list.isEmpty()) item {
                    EmptyState(Icons.Rounded.Spa, "Nadie tiene sesiones por usar", "Al vender un paquete (en Vender, con el cliente elegido) sus sesiones aparecen aquí.")
                }
                items(list, key = { it.id }) { p ->
                    val c = byId[p.clientId]
                    AppCard(onClick = { app.open(Screen.ClientDetail(p.clientId)) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.vitrinapos.ui.components.Avatar(c?.name ?: "?", 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c?.name ?: "Cliente", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.name, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                p.expiresAt?.takeIf { it > 0 }?.let {
                                    Text(if (p.expired()) "Venció el ${Time.date(it)}" else "Vence el ${Time.date(it)}", fontSize = 12.sp,
                                        color = if (p.expired()) AppTheme.extra.danger else AppTheme.extra.muted)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${p.left()}", fontWeight = FontWeight.Bold, fontSize = 22.sp, color = SpaColor)
                                Text("de ${p.sessions}", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                        if (c?.healthNotes?.isNotBlank() == true) Text("⚠ ${c.healthNotes}", fontSize = 12.sp, color = AppTheme.extra.warn, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                }
            } else if (tab == 2) {
                item { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { TherapistsSection() } }
            } else {
                if (packs.isEmpty()) item {
                    EmptyState(Icons.Rounded.Spa, "Todavía no hay paquetes", "Crea un servicio y llena “Paquete de sesiones”: por ejemplo, Relajante 60 min · 10 sesiones.") {
                        if (app.can(Permission.CATALOG_EDIT)) Button(onClick = { app.open(Screen.ProductForm()) }) { Text("Nuevo paquete") }
                    }
                }
                items(packs, key = { it.id }) { p ->
                    val n = active.count { it.productId == p.id }
                    AppCard(onClick = { if (app.can(Permission.CATALOG_EDIT)) app.open(Screen.ProductForm(p.id)) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(SpaSoft), contentAlignment = Alignment.Center) {
                                Text("${p.sessions}", color = SpaColor, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.Bold)
                                Text("${p.sessions} sesiones · ${Money.format(p.price / p.sessions, sym)} c/u" +
                                    if (p.sessionDays > 0) " · vence a los ${p.sessionDays} días" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Money.format(p.price, sym), fontWeight = FontWeight.Bold)
                                if (n > 0) Pill("$n activos", SpaColor, SpaSoft)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Paquetes, notas de salud y sesiones del cliente (en su ficha). */
@Composable
fun ClientSpaSection(client: Client) {
    val app = LocalAppState.current
    if (!app.settings.modSpa) return
    val sym = app.settings.currencySymbol
    val uses by app.repo.recentSessionUses.collectAsState()
    val active by app.repo.activePackages.collectAsState()
    val packs by produceState(emptyList<ClientPackage>(), client.id, uses, active) { value = app.repo.packagesOfClient(client.id) }
    val history by produceState(emptyList<SessionUse>(), client.id, uses) { value = app.repo.sessionsOfClient(client.id) }
    var using by remember { mutableStateOf<ClientPackage?>(null) }
    if (client.healthNotes.isNotBlank()) AppCard(color = AppTheme.extra.warnSoft) {
        Row {
            Icon(Icons.Rounded.WarningAmber, null, tint = AppTheme.extra.warn)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Antes de empezar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                Text(client.healthNotes, fontSize = 13.sp)
            }
        }
    }
    // Primero los que tienen sesiones por usar; luego los agotados o vencidos (para renovar).
    val shown = packs.filter { it.status == SpaStatus.OK }.sortedWith(compareBy<ClientPackage> { it.left() == 0L || it.expired() }.thenByDescending { it.createdAt })
    if (shown.isEmpty()) return
    SectionTitle("Paquetes")
    shown.forEach { p ->
        val left = p.left()
        val expired = p.expired()
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold)
                    Text("Comprado ${Time.date(p.createdAt)}" + (p.expiresAt?.takeIf { it > 0 }?.let { if (expired) " · venció ${Time.date(it)}" else " · vence ${Time.date(it)}" } ?: ""),
                        fontSize = 12.sp, color = if (expired) AppTheme.extra.danger else AppTheme.extra.muted)
                }
                if (left > 0 && !expired) Column(horizontalAlignment = Alignment.End) {
                    Text("$left", fontWeight = FontWeight.Bold, fontSize = 28.sp, color = SpaColor)
                    Text(if (left == 1L) "disponible" else "disponibles", fontSize = 12.sp, color = AppTheme.extra.muted)
                } else Pill(if (expired && left > 0) "Vencido" else "Agotado", AppTheme.extra.muted, MaterialTheme.colorScheme.surfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { if (p.sessions == 0L) 0f else p.used.toFloat() / p.sessions }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = SpaColor, trackColor = SpaSoft)
            Text("${p.used} usadas de ${p.sessions}", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            if (left > 0 && !expired && app.can(Permission.SELL)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { using = p }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Usar 1 sesión") }
                OutlinedButton(onClick = { app.open(Screen.AppointmentForm(clientId = client.id, packageId = p.id)) }, modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(14.dp)) { Text("Agendar") }
            }
            val product = p.productId?.let { id -> app.repo.products.collectAsState().value.firstOrNull { it.id == id && it.active == 1L } }
            if ((left <= 1 || expired) && product != null && app.can(Permission.SELL)) OutlinedButton(
                onClick = { app.cart.add(CartLine.of(product)); app.cartClient = client; app.selectTab(Screen.Pos) },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp), shape = RoundedCornerShape(14.dp),
            ) { Text("Comprar otro igual · ${Money.format(product.price, sym)}") }
        }
    }
    ClientAppointments(client.id)
    if (history.isNotEmpty()) {
        SectionTitle("Sesiones")
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            val byId = packs.associateBy { it.id }
            history.take(10).forEachIndexed { i, u ->
                if (i > 0) Divider()
                val p = byId[u.packageId]
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p?.name ?: "Paquete"} · sesión ${u.number} de ${p?.sessions ?: "?"}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(listOf(Time.dateTime(u.createdAt), u.therapist, u.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (u.status == SpaStatus.VOID) Pill("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    else TextButton(onClick = { app.open(Screen.SessionTicket(u.id)) }) { Text("Ticket", fontSize = 12.sp) }
                }
            }
        }
    }
    using?.let { p -> UseSessionDialog(p, client) { id -> using = null; if (id != null) app.open(Screen.SessionTicket(id)) } }
}

/** Usar una sesión: terapeuta, cabina y nota. [onDone] recibe el id del uso (para el ticket) o null. */
@Composable
fun UseSessionDialog(pack: ClientPackage, client: Client, onDone: (Long?) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val names = remember(users, app.settings.spaTherapists) { app.repo.therapists().map { it.name } }
    var therapist by remember { mutableStateOf(app.repo.currentUser.value?.name?.takeIf { it in names } ?: "") }
    val rooms = app.settings.spaRooms.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    var room by remember { mutableStateOf(rooms.firstOrNull() ?: "") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val left = pack.left()
    AlertDialog(
        onDismissRequest = { if (!busy) onDone(null) },
        title = { Text("Usar 1 sesión") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${client.name} · ${pack.name}", fontWeight = FontWeight.SemiBold)
                Text("Le quedan $left. Después de esta: ${left - 1}.", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (client.healthNotes.isNotBlank()) Surface(color = AppTheme.extra.warnSoft, shape = RoundedCornerShape(10.dp)) {
                    Text("⚠ ${client.healthNotes}", fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(10.dp))
                }
                if (names.isNotEmpty()) {
                    Text("Terapeuta", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEach { n -> FilterChip(selected = therapist == n, onClick = { therapist = n }, label = { Text(n) }, shape = RoundedCornerShape(10.dp)) }
                    }
                } else TextInput(therapist, { therapist = it }, "Terapeuta")
                if (rooms.isNotEmpty()) {
                    Text("Cabina", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rooms.forEach { r -> FilterChip(selected = room == r, onClick = { room = r }, label = { Text(r) }, shape = RoundedCornerShape(10.dp)) }
                    }
                }
                TextInput(note, { note = it }, "Nota de la sesión (opcional)", placeholder = "Presión media, aceite de lavanda…")
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.useSession(pack.id, therapist, room, note) }
                        .onSuccess { id ->
                            // El ticket sale solo si hay impresora y se imprime al cobrar.
                            onDone(id)
                        }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
                }
            }) { Text(if (busy) "Guardando…" else "Usar sesión") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(null) }) { Text("Cancelar") } },
    )
}

/** Ticket de una sesión usada: vista, imprimir y anular. */
@Composable
fun SessionTicketScreen(id: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val uses by app.repo.recentSessionUses.collectAsState()
    data class D(val use: SessionUse, val pack: ClientPackage, val client: String)
    val data by produceState<D?>(null, id, uses) {
        val u = app.repo.sessionUse(id) ?: return@produceState
        val p = app.repo.packageById(u.packageId) ?: return@produceState
        value = D(u, p, app.repo.clientById(u.clientId)?.name ?: "Cliente")
    }
    var askVoid by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Ticket de la sesión", subtitle = data?.let { "${it.client} · ${Time.dateTime(it.use.createdAt)}" }, onBack = { app.back() })
        val d = data ?: return@Column
        val ticket = Ticket.forSession(s, d.use, d.pack, d.client, app.repo.thisBranch)
        val voided = d.use.status == SpaStatus.VOID
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (voided) AppCard(color = AppTheme.extra.dangerSoft) { Text("Esta sesión está anulada: volvió al paquete.", color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold) }
            Surface(shape = RoundedCornerShape(8.dp), color = Color.White, shadowElevation = 2.dp, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                TicketPreview(ticket, Modifier.padding(horizontal = 14.dp, vertical = 16.dp), rememberTicketLogo(s))
            }
        }
        Surface(shadowElevation = 8.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { app.print(ticket) { app.open(Screen.Settings) } }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(6.dp)); Text("Imprimir")
                }
                OutlinedButton(onClick = { app.platform.shareText(ticket.preview(), "Sesión de ${d.client}") }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Compartir")
                }
            }
        }
        if (!voided && app.can(Permission.VOID_SALES)) TextButton(onClick = { askVoid = true }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp)) {
            Text("Anular esta sesión", color = AppTheme.extra.danger)
        }
    }
    if (askVoid) AlertDialog(
        onDismissRequest = { askVoid = false },
        title = { Text("Anular la sesión") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("La sesión vuelve al paquete del cliente.", fontSize = 13.sp)
                TextInput(reason, { reason = it }, "Motivo")
            }
        },
        confirmButton = {
            TextButton(enabled = reason.isNotBlank(), onClick = {
                scope.launch { runCatching { app.repo.voidSessionUse(id, reason) }.onSuccess { askVoid = false; app.toast("Sesión anulada") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("Anular", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = { askVoid = false }) { Text("Cancelar") } },
    )
}
