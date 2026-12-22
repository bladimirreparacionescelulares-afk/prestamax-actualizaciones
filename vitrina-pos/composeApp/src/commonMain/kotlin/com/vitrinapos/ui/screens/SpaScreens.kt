package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.ui.draw.drawWithContent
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
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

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
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var query by rememberSaveable { mutableStateOf("") }
    val packs = products.filter { it.sessions > 0 }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Masajes", subtitle = "Paquetes de sesiones", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (app.can(Permission.CATALOG_EDIT)) SquareIconButton(Icons.Rounded.Add, "Nuevo paquete", primary = true) { app.open(Screen.ProductForm()) }
        }
        Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Clientes · ${active.size}") }, shape = RoundedCornerShape(10.dp))
            com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Paquetes · ${packs.size}") }, shape = RoundedCornerShape(10.dp))
            com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Terapeutas") }, shape = RoundedCornerShape(10.dp))
            com.vitrinapos.ui.components.FlatFilterChip(selected = tab == 3, onClick = { tab = 3 }, label = { Text("Reportes") }, shape = RoundedCornerShape(10.dp))
        }
        if (tab == 0) SearchBox(query, { query = it }, "Buscar cliente", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        TouchLazyColumn(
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
            } else if (tab == 3) {
                item { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { SpaReportsSection() } }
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

/** Ficha del cliente en el centro de masajes: cumpleaños, salud y consentimiento, paquetes, membresía y sesiones. */
@Composable
fun ClientSpaSection(client: Client) {
    val app = LocalAppState.current
    if (!app.settings.modSpa) return
    val sym = app.settings.currencySymbol
    val uses by app.repo.recentSessionUses.collectAsState()
    val active by app.repo.activePackages.collectAsState()
    val version by app.repo.agendaVersion.collectAsState()
    val products by app.repo.products.collectAsState()
    val packs by produceState(emptyList<ClientPackage>(), client.id, uses, active) { value = app.repo.packagesOfClient(client.id) }
    val history by produceState(emptyList<SessionUse>(), client.id, uses) { value = app.repo.sessionsOfClient(client.id) }
    val visits by produceState(0, client.id, uses, version) {
        value = app.repo.sessionsOfClient(client.id, 500).count { it.status == SpaStatus.OK } +
            app.repo.appointmentsOfClient(client.id, 500).count { it.status == com.vitrinapos.data.AppointmentStatus.DONE && it.packageId == null }
    }
    var using by remember { mutableStateOf<ClientPackage?>(null) }
    var consent by remember { mutableStateOf(false) }
    val line = listOfNotNull(
        com.vitrinapos.data.Birthday.label(client.birthday).ifBlank { null }?.let { b ->
            val d = com.vitrinapos.data.Birthday.daysUntil(client.birthday)
            "🎂 cumple el $b" + when (d) { 0 -> " (¡hoy!)"; 1 -> " (mañana)"; in 2..7 -> " (en $d días)"; else -> "" }
        },
        if (visits > 0) "$visits ${if (visits == 1) "visita" else "visitas"}" else null,
    )
    if (line.isNotEmpty()) Text(line.joinToString(" · "), fontSize = 13.sp, color = AppTheme.extra.muted)
    if (client.healthNotes.isNotBlank()) AppCard(color = AppTheme.extra.dangerSoft) {
        Row {
            Icon(Icons.Rounded.WarningAmber, null, tint = AppTheme.extra.danger)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Antes de empezar", fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                Text(client.healthNotes, fontSize = 13.sp)
            }
        }
    }
    // Consentimiento y cuestionario de salud.
    AppCard(onClick = if (app.can(Permission.CLIENTS)) ({ consent = true }) else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Consentimiento y cuestionario de salud", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            val signed = client.consentAt
            if (signed != null) Pill("Firmado ${Time.shortDate(signed)}", AppTheme.extra.ok, AppTheme.extra.okSoft)
            else Pill("Falta", AppTheme.extra.warn, AppTheme.extra.warnSoft)
        }
        Text(client.consentNotes.ifBlank { "Toca para llenarlo con el cliente antes de su primera sesión." }, fontSize = 13.sp, color = AppTheme.extra.muted,
            modifier = Modifier.padding(top = 4.dp))
    }
    // Primero los que tienen sesiones por usar; luego los agotados o vencidos (para renovar).
    val shown = packs.filter { it.status == SpaStatus.OK }.sortedWith(compareBy<ClientPackage> { it.left() == 0L || it.expired() }.thenByDescending { it.createdAt })
    // De cada membresía, solo la más reciente (las anteriores ya se renovaron).
    val latestMembership = shown.filter { it.membership == 1L }.groupBy { it.productId }.mapValues { (_, l) -> l.maxOf { it.createdAt } }
    val visible = shown.filter { it.membership == 0L || latestMembership[it.productId] == it.createdAt }
    if (visible.isNotEmpty()) SectionTitle("Paquetes y membresía")
    visible.forEach { p ->
        val left = p.left()
        val expired = p.expired()
        val member = p.membership == 1L
        val product = p.productId?.let { id -> products.firstOrNull { it.id == id && it.active == 1L } }
        // Cada cosa con su color: membresía (dorado), paquete (morado), tarjeta de regalo (rosado).
        val gift = p.giftFrom.isNotBlank()
        val (stripe, soft, ink) = when {
            member -> Triple(SpaKinds.member, SpaKinds.memberSoft, SpaKinds.memberInk)
            gift -> Triple(SpaKinds.gift, SpaKinds.giftSoft, SpaKinds.giftInk)
            else -> Triple(SpaKinds.pack, SpaKinds.packSoft, SpaKinds.packInk)
        }
        AppCard(Modifier.clip(RoundedCornerShape(16.dp)).drawWithContent {
            drawContent(); drawRect(stripe, size = androidx.compose.ui.geometry.Size(5.dp.toPx(), size.height))
        }) {
            Pill(if (member) "MEMBRESÍA" else if (gift) "TARJETA DE REGALO" else "PAQUETE", ink, soft)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold)
                    if (p.giftFrom.isNotBlank()) Text("🎁 Regalo de ${p.giftFrom}", fontSize = 12.sp, color = SpaColor, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { app.open(Screen.GiftCard(p.id)) })
                    val until = p.expiresAt?.takeIf { it > 0 }
                    Text(
                        if (member && until != null) (if (expired) "Venció el ${Time.date(until)}: renuévala" else "Se renueva el ${Time.date(until)}") + (product?.let { " · ${Money.format(it.price, sym)}" } ?: "")
                        else "Comprado ${Time.date(p.createdAt)}" + (until?.let { if (expired) " · venció ${Time.date(it)}" else " · vence ${Time.date(it)}" } ?: ""),
                        fontSize = 12.sp, color = if (expired) AppTheme.extra.danger else AppTheme.extra.muted,
                    )
                }
                if (left > 0 && !expired) Column(horizontalAlignment = Alignment.End) {
                    Text(if (member) "${p.used} de ${p.sessions}" else "$left", fontWeight = FontWeight.Bold, fontSize = if (member) 20.sp else 28.sp, color = stripe)
                    Text(if (member) "usadas este mes" else if (left == 1L) "disponible" else "disponibles", fontSize = 12.sp, color = AppTheme.extra.muted)
                } else Pill(if (expired && left > 0) "Vencido" else "Agotado", AppTheme.extra.muted, MaterialTheme.colorScheme.surfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { if (p.sessions == 0L) 0f else p.used.toFloat() / p.sessions }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = stripe, trackColor = soft)
            if (!member) Text("${p.used} usadas de ${p.sessions}", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            if (left > 0 && !expired && app.can(Permission.SELL)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { using = p }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = if (member) SpaKinds.member else MaterialTheme.colorScheme.primary)) { Text("Usar 1 sesión") }
                OutlinedButton(onClick = { app.open(Screen.AppointmentForm(clientId = client.id, packageId = p.id)) }, modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(14.dp)) { Text("Agendar") }
            }
            if ((member || left <= 1 || expired) && product != null && app.can(Permission.SELL)) OutlinedButton(
                onClick = { app.cart.add(CartLine.of(product)); app.cartClient = client; app.selectTab(Screen.Pos) },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp), shape = RoundedCornerShape(14.dp),
            ) { Text((if (member) "Renovar membresía · " else "Comprar otro igual · ") + Money.format(product.price, sym)) }
            if (member) TextButton(onClick = { app.open(Screen.Memberships) }, modifier = Modifier.fillMaxWidth()) { Text("Ver en Membresías", color = SpaKinds.memberInk) }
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
                        Text(listOf(Time.shortDate(u.createdAt), p?.name?.substringBefore(" · ") ?: "Sesión", u.therapist).filter { it.isNotBlank() }.joinToString(" · "), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        val extra = listOfNotNull(u.note.ifBlank { null }, if (u.tip > 0) "Propina ${Money.format(u.tip, sym)}." else null)
                        Text(extra.joinToString(" ").ifBlank { "Sesión ${u.number} de ${p?.sessions ?: "?"}" + if (u.room.isNotBlank()) " · ${u.room}" else "" },
                            fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (u.status == SpaStatus.VOID) Pill("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                    else TextButton(onClick = { app.open(Screen.SessionTicket(u.id)) }) { Text("Ticket", fontSize = 12.sp) }
                }
            }
        }
    }
    if (app.can(Permission.SELL)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { app.open(Screen.AppointmentForm(clientId = client.id)) }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Agendar cita") }
        val usable = visible.firstOrNull { it.left() > 0 && !it.expired() }
        if (usable != null) OutlinedButton(onClick = { using = usable }, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Usar sesión") }
    }
    using?.let { p -> UseSessionDialog(p, client) { id -> using = null; if (id != null) app.open(Screen.SessionTicket(id)) } }
    if (consent) ConsentDialog(client) { consent = false }
}

/** Cuestionario de salud y consentimiento: se llena con el cliente y queda la fecha en que lo firmó. */
@Composable
private fun ConsentDialog(client: Client, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val old = client.consentNotes.split(" · ").associate { it.substringBefore(": ").trim() to it.substringAfter(": ", "").trim() }
    val yesNo = listOf("Embarazo", "Presión alta", "Corazón o circulación")
    val answers = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>().apply { yesNo.forEach { put(it, old[it] == "sí") } } }
    var meds by remember { mutableStateOf(old["Medicamentos"]?.takeIf { it != "ninguno" } ?: "") }
    var allergies by remember { mutableStateOf(old["Alergias"]?.takeIf { it != "ninguna" } ?: "") }
    var injuries by remember { mutableStateOf(old["Lesiones"]?.takeIf { it != "ninguna" } ?: "") }
    var signed by remember { mutableStateOf(client.consentAt != null) }
    var busy by remember { mutableStateOf(false) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text("Cuestionario de salud") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(client.name, fontWeight = FontWeight.SemiBold)
                yesNo.forEach { q ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(q, Modifier.weight(1f))
                        com.vitrinapos.ui.components.FlatFilterChip(selected = answers[q] == false, onClick = { answers[q] = false }, label = { Text("No") }, shape = RoundedCornerShape(10.dp))
                        Spacer(Modifier.width(6.dp))
                        com.vitrinapos.ui.components.FlatFilterChip(selected = answers[q] == true, onClick = { answers[q] = true }, label = { Text("Sí") }, shape = RoundedCornerShape(10.dp))
                    }
                }
                TextInput(meds, { meds = it }, "Medicamentos", placeholder = "Ninguno")
                TextInput(allergies, { allergies = it }, "Alergias (aceites, cremas…)", placeholder = "Ninguna")
                TextInput(injuries, { injuries = it }, "Lesiones o cirugías", placeholder = "Ninguna")
                Row(Modifier.clickable { signed = !signed }, verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = signed, onCheckedChange = { signed = it })
                    Text("El cliente leyó las respuestas y firmó el consentimiento", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = !busy && signed, onClick = {
                if (busy) return@EnterButton
                busy = true
                val notes = (yesNo.map { "$it: ${if (answers[it] == true) "sí" else "no"}" } + listOf(
                    "Medicamentos: ${meds.trim().ifBlank { "ninguno" }}", "Alergias: ${allergies.trim().ifBlank { "ninguna" }}", "Lesiones: ${injuries.trim().ifBlank { "ninguna" }}",
                )).joinToString(" · ") { it.replace(" · ", ", ") }
                // Lo importante pasa a las notas de salud (lo que ve el terapeuta antes de empezar), si no están ya.
                val alerts = yesNo.filter { answers[it] == true } + listOf(allergies, injuries).map { it.trim() }.filter { it.isNotEmpty() }
                val health = client.healthNotes.ifBlank { alerts.joinToString(". ") }
                scope.launch {
                    runCatching { app.repo.saveSpaFile(client, client.birthday, health, notes) }
                        .onSuccess { app.toast("Cuestionario guardado"); onDone() }.onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDone) { Text("Cancelar") } },
    )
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
    var tip by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    val left = pack.left()
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone(null) },
        title = { Text("Usar 1 sesión") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${client.name} · ${pack.name}", fontWeight = FontWeight.SemiBold)
                Text("Le quedan $left. Después de esta: ${left - 1}.", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (client.healthNotes.isNotBlank()) Surface(color = AppTheme.extra.warnSoft, shape = RoundedCornerShape(10.dp)) {
                    Text("⚠ ${client.healthNotes}", fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(10.dp))
                }
                if (names.isNotEmpty()) {
                    Text("Terapeuta", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        names.forEach { n -> com.vitrinapos.ui.components.FlatFilterChip(selected = therapist == n, onClick = { therapist = n }, label = { Text(n) }, shape = RoundedCornerShape(10.dp)) }
                    }
                } else TextInput(therapist, { therapist = it }, "Terapeuta")
                if (rooms.isNotEmpty()) {
                    Text("Cabina", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rooms.forEach { r -> com.vitrinapos.ui.components.FlatFilterChip(selected = room == r, onClick = { room = r }, label = { Text(r) }, shape = RoundedCornerShape(10.dp)) }
                    }
                }
                TextInput(note, { note = it }, "Nota de la sesión (opcional)", placeholder = "Presión media, aceite de lavanda…")
                com.vitrinapos.ui.components.MoneyInput(tip, { tip = it }, if (therapist.isNotBlank()) "Propina para $therapist (opcional)" else "Propina (opcional)")
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = !busy, onClick = {
                if (busy) return@EnterButton
                busy = true
                scope.launch {
                    runCatching { app.repo.useSession(pack.id, therapist, room, note, tip ?: 0) }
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
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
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
    if (askVoid) com.vitrinapos.ui.components.AppAlertDialog(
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

// ================= Fase C: reportes, regalos y recordatorios =================

/** Reportes del spa: el mes, lo prepagado por dar, lo que vence y a quién ofrecerle renovar. */
@Composable
fun SpaReportsSection() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val uses by app.repo.recentSessionUses.collectAsState()
    var month by remember { mutableStateOf(Time.startOfMonth()) }
    val next = Time.startOfMonth(Time.addDays(month, 32))
    val r by produceState<com.vitrinapos.data.SpaReport?>(null, month, uses) { value = app.repo.spaReport(month, next) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { month = Time.startOfMonth(month - 86_400_000L) }) { Text("‹ Anterior") }
        Text(Time.longDate(month).substringAfter(" de ").replaceFirstChar { it.uppercase() }, Modifier.weight(1f), fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        TextButton(enabled = next <= Time.now(), onClick = { month = next }) { Text("Siguiente ›") }
    }
    val x = r ?: return
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatCard("Sesiones dadas", x.sessions.toString(), Modifier.weight(1f), accent = true)
        StatCard(if (x.gifts > 0) "Paquetes · regalos" else "Paquetes vendidos", x.packagesSold.toString() + if (x.gifts > 0) " · ${x.gifts}" else "", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatCard("Valor de las sesiones", Money.format(x.sessionsValue, sym), Modifier.weight(1f))
        StatCard("Citas · no vinieron", "${x.appointmentsDone} · ${x.noShows}", Modifier.weight(1f))
    }
    AppCard(color = SpaSoft) {
        Text("Sesiones prepagadas por dar", fontWeight = FontWeight.Bold, color = SpaColor)
        Text(Money.format(x.prepaidValue, sym), fontWeight = FontWeight.Bold, fontSize = 26.sp, color = SpaColor)
        Text("${x.prepaidSessions} sesiones que los clientes ya pagaron y todavía no usan." +
            if (x.expiring.isNotEmpty()) " ${x.expiring.size} ${if (x.expiring.size == 1) "paquete vence" else "paquetes vencen"} en 30 días o menos: avísales." else "",
            fontSize = 13.sp)
    }
    if (x.expiring.isNotEmpty()) {
        SectionTitle("Vencen pronto")
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            x.expiring.forEachIndexed { i, (p, c) ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c?.name ?: "Cliente", fontWeight = FontWeight.SemiBold)
                        Text("${p.name} · quedan ${p.left()} · vence ${Time.date(p.expiresAt ?: 0)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    if (c != null) WhatsAppButton(c.phone, "Hola ${c.name.substringBefore(' ')}, le recordamos que su paquete ${p.name} en ${app.settings.businessName} " +
                        "vence el ${Time.date(p.expiresAt ?: 0)} y le quedan ${p.left()} sesiones. ¿Le agendamos una cita?")
                }
            }
        }
    }
    if (x.toRenew.isNotEmpty()) {
        SectionTitle("Para renovar")
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            x.toRenew.take(30).forEachIndexed { i, (c, left) ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { app.open(Screen.ClientDetail(c.id)) }) {
                        Text(c.name, fontWeight = FontWeight.SemiBold)
                        Text(if (left <= 0) "Se le acabaron las sesiones" else "Le queda 1 sesión", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    WhatsAppButton(c.phone, "Hola ${c.name.substringBefore(' ')}, gracias por visitarnos en ${app.settings.businessName}. " +
                        "Su paquete está por terminar: renuévelo y siga disfrutando de sus masajes. ¿Le reservamos su próxima sesión?")
                }
            }
        }
    }
}

/** Botón que abre WhatsApp con el mensaje (o lo copia si no se puede). */
@Composable
fun WhatsAppButton(phone: String, text: String, label: String = "WhatsApp", onSent: () -> Unit = {}) {
    val app = LocalAppState.current
    val number = com.vitrinapos.data.whatsappNumber(phone, app.settings.whatsappCountry) ?: return
    TextButton(onClick = {
        val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Mensaje"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
        onSent()
    }) { Text(label, fontSize = 13.sp) }
}

/** Tarjeta de regalo de un paquete: vista, imprimir y compartir. */
@Composable
fun GiftCardScreen(packageId: Long) {
    val app = LocalAppState.current
    val s = app.settings
    data class G(val pack: ClientPackage, val client: String)
    val g by produceState<G?>(null, packageId) {
        val p = app.repo.packageById(packageId) ?: return@produceState
        value = G(p, app.repo.clientById(p.clientId)?.name ?: "Cliente")
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Tarjeta de regalo", subtitle = g?.let { "Para ${it.client}" }, onBack = { app.back() })
        val x = g ?: return@Column
        val ticket = Ticket.forGift(s, x.pack, x.client, app.repo.thisBranch)
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = RoundedCornerShape(8.dp), color = Color.White, shadowElevation = 2.dp, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                TicketPreview(ticket, Modifier.padding(horizontal = 14.dp, vertical = 16.dp), rememberTicketLogo(s))
            }
        }
        Surface(shadowElevation = 8.dp) {
            Row(Modifier.fillMaxWidth().padding(16.dp).widthIn(max = 720.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { app.print(ticket) { app.open(Screen.Settings) } }, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(6.dp)); Text("Imprimir")
                }
                OutlinedButton(onClick = { app.platform.shareText(ticket.preview(), "Tarjeta de regalo para ${x.client}") }, modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(14.dp)) { Text("Compartir") }
            }
        }
    }
}

/** Paquetes de regalo de una venta (en su detalle). */
@Composable
fun SaleGiftCards(saleId: Long) {
    val app = LocalAppState.current
    if (!app.settings.modSpa) return
    val packs by produceState(emptyList<ClientPackage>(), saleId) { value = app.repo.packagesOfSale(saleId).filter { it.giftFrom.isNotBlank() } }
    val clients by app.repo.clients.collectAsState()
    packs.forEach { p ->
        AppCard(color = SpaSoft) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tarjeta de regalo", fontWeight = FontWeight.Bold, color = SpaColor)
                    Text("${p.name} para ${clients.firstOrNull { it.id == p.clientId }?.name ?: "el cliente"} · de parte de ${p.giftFrom}", fontSize = 13.sp)
                }
                TextButton(onClick = { app.open(Screen.GiftCard(p.id)) }) { Text("Ver e imprimir") }
            }
        }
    }
}

/** Recordatorios: las citas de mañana, con su mensaje de WhatsApp listo. */
@Composable
fun AgendaRemindersScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val version by app.repo.agendaVersion.collectAsState()
    val tomorrow = Time.addDays(Time.startOfDay(), 1)
    val list by produceState(emptyList<com.vitrinapos.db.Appointment>(), version) {
        value = app.repo.appointmentsBetween(tomorrow, Time.addDays(tomorrow, 1))
            .filter { it.status == com.vitrinapos.data.AppointmentStatus.PENDING || it.status == com.vitrinapos.data.AppointmentStatus.CONFIRMED }
    }
    val clients by app.repo.clients.collectAsState()
    val business = app.settings.businessName
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Recordatorios", subtitle = "Citas de mañana · ${Time.weekday(tomorrow)} ${Time.longDate(tomorrow)}", onBack = { app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (list.isEmpty()) EmptyState(Icons.Rounded.Spa, "Nada que recordar", "No hay citas por confirmar para mañana.")
            else Text("Toca WhatsApp en cada cita: el mensaje ya va escrito. Las que ya se avisaron quedan marcadas.", fontSize = 13.sp, color = AppTheme.extra.muted)
            list.forEach { a ->
                val phone = a.phone.ifBlank { clients.firstOrNull { it.id == a.clientId }?.phone ?: "" }
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${Time.time(a.startAt)} · ${a.clientName}", fontWeight = FontWeight.Bold)
                            Text(listOf(a.service, a.therapist, a.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                            a.remindedAt?.let { Text("✓ Avisado a las ${Time.time(it)}", fontSize = 12.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold) }
                            if (phone.isBlank()) Text("Sin teléfono", fontSize = 12.sp, color = AppTheme.extra.warn)
                        }
                        WhatsAppButton(phone, "Hola ${a.clientName.substringBefore(' ')}, le recordamos su cita de mañana en $business a las ${Time.time(a.startAt)}: " +
                            "${a.service}" + (if (a.therapist.isNotBlank()) " con ${a.therapist}" else "") + ". Por favor confírmenos. ¡Gracias!",
                            label = if (a.remindedAt != null) "Otra vez" else "WhatsApp") {
                            scope.launch { runCatching { app.repo.markReminded(a.id) } }
                        }
                    }
                }
            }
        }
    }
}
