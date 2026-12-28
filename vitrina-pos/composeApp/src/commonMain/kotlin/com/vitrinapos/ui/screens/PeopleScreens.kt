package com.vitrinapos.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.waOptInText
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.db.Client
import com.vitrinapos.db.Sale
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.runtime.saveable.rememberSaveable

// ================= Clientes =================

@Composable
fun ClientsScreen() {
    val app = LocalAppState.current
    val all by app.repo.clients.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    // Archivados (67): no salen en la lista; "Ver archivados" los muestra para recuperarlos.
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val archived = all.filter { it.archived == 1L }
    if (archived.isEmpty() && showArchived) showArchived = false
    val clients = if (showArchived) archived else all.filter { it.archived == 0L }
    val list = clients.filter { c -> query.isBlank() || listOf(c.name, c.phone, c.docId, c.email).any { it.contains(query.trim(), true) } }
    // Resumen de compras por cliente (ventas recientes)
    val byClient = recent.filter { it.status == SaleStatus.OK && it.clientId != null }.groupBy { it.clientId }
    // Saldo a favor: lo que el negocio les debe a sus clientes (se les debe en mercancía o en efectivo).
    val balances by app.repo.creditBalances.collectAsState()
    val owed = balances.values.sum()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (showArchived) ScreenHeader("Clientes archivados", subtitle = "${archived.size} archivados · no salen al buscar en Vender", onBack = { showArchived = false })
            else ScreenHeader("Clientes", subtitle = "${clients.size} registrados" + if (owed > 0) " · les debes ${Money.format(owed, app.settings.currencySymbol)} en saldo a favor" else "",
                onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
            if (!showArchived && archived.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Archive, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 4.dp).width(16.dp))
                Text("Ver archivados (${archived.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showArchived = true; query = "" }.padding(horizontal = 2.dp, vertical = 2.dp)
                        .testTag("ver-archivados"))
            }
            if (showArchived) Text("Un archivado no sale al buscar en Vender ni al elegir cliente; sus ventas siguen con su nombre. Tócalo para recuperarlo.",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
            SearchBox(query, { query = it }, "Buscar por nombre, teléfono o documento", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            if (clients.isEmpty()) {
                EmptyState(Icons.Rounded.People, "Sin clientes todavía", "Registra a tus clientes para ver lo que compran y enviarles cotizaciones.")
            }
            TouchLazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { c ->
                    val sales = byClient[c.id].orEmpty()
                    PersonRow(
                        name = c.name,
                        sub = listOf(c.phone, when (sales.size) { 0 -> ""; 1 -> "1 compra"; else -> "${sales.size} compras" },
                            balances[c.id]?.let { "saldo a favor ${Money.format(it, app.settings.currencySymbol)}" } ?: "").filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin teléfono" },
                        trailing = if (sales.isNotEmpty()) Money.format(sales.sumOf { it.total }, app.settings.currencySymbol) else null,
                        badge = c.wholesale == 1L && app.settings.wholesaleOn,
                    ) { app.open(Screen.ClientDetail(c.id)) }
                }
            }
        }
        if (!showArchived) ExtendedFloatingActionButton(
            onClick = { app.open(Screen.ClientForm()) },
            containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta, shape = RoundedCornerShape(18.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("Cliente", fontWeight = FontWeight.Bold) },
        )
    }
}

@Composable
fun PersonRow(name: String, sub: String, trailing: String? = null, square: Boolean = false, badge: Boolean = false, onClick: () -> Unit) {
    AppCard(onClick = onClick, padding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, 44.dp, square)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // Venta al por mayor (85): el letrero "Por mayor" del cliente por mayor.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (badge) { Spacer(Modifier.width(6.dp)); WholesaleBadge() }
                }
                Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) Text(trailing, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.muted, fontSize = 13.sp)
            else Icon(Icons.AutoMirrored.Rounded.ArrowForwardIos, null, tint = AppTheme.extra.line, modifier = Modifier.padding(start = 6.dp).width(14.dp))
        }
    }
}

@Composable
fun ClientFormScreen(id: Long?) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var docId by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var health by remember { mutableStateOf("") }
    var birthday by remember { mutableStateOf("") }
    var wholesale by remember { mutableStateOf(false) }
    // WhatsApp automático: el permiso del cliente (se manda solo si cambió).
    var waOptIn by remember { mutableStateOf(false) }
    var waOptInWas by remember { mutableStateOf(false) }
    // Lo que se veía al abrir la ficha: al guardar solo cuenta lo que se cambió (lo que otro equipo cambió mientras tanto se queda).
    var was by remember { mutableStateOf<com.vitrinapos.data.ClientWas?>(null) }
    var showErrors by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Eliminar (67): solo quien nunca compró nada, sin saldo a favor ni deuda; lo demás se archiva desde su ficha.
    var deleteCheck by remember { mutableStateOf<ClientDeleteCheck?>(null) }
    LaunchedEffect(id) {
        if (id != null) app.repo.clientById(id)?.let { c ->
            name = c.name; phone = c.phone; email = c.email; docId = c.docId; address = c.address; notes = c.notes; health = c.healthNotes; birthday = com.vitrinapos.data.Birthday.input(c.birthday)
            wholesale = c.wholesale == 1L
            waOptIn = c.waOptIn == 1L; waOptInWas = waOptIn
            was = com.vitrinapos.data.ClientWas.of(c)
        }
    }
    fun save() {
        showErrors = true
        if (name.isBlank()) return
        val spa = app.sees(com.vitrinapos.data.Feature.SPA)
        if (spa && com.vitrinapos.data.Birthday.normalize(birthday) == null) return
        scope.launch {
            val newId = app.repo.saveClient(id, name, phone, email, docId, address, notes, healthNotes = if (spa) health else null, birthday = if (spa) birthday else null,
                wholesale = if (app.settingsNow.wholesaleOn) wholesale else null, waOptIn = waOptIn.takeIf { it != waOptInWas }, was = was)
            // Si venía del cobro sin cliente, lo deja elegido.
            if (id == null && app.cart.isNotEmpty() && app.cartClient == null) app.cartClient = app.repo.clientById(newId)
            app.toast("Cliente guardado")
            app.back()
        }
    }
    FormScaffold(if (id == null) "Nuevo cliente" else "Editar cliente", onSave = ::save, onDelete = if (id != null && app.can(com.vitrinapos.data.Permission.DELETE_RECORDS)) ({
        scope.launch { deleteCheck = clientDeleteCheck(app, id); confirmDelete = true }
    }) else null) {
        TextInput(name, { name = it }, "Nombre *", error = if (showErrors && name.isBlank()) "Escribe el nombre" else null)
        TextInput(phone, { phone = it }, "Teléfono", keyboard = KeyboardType.Phone)
        // Solo si al negocio le aplica alguna plantilla de WhatsApp automático, con lo que recibe en su negocio (un spa: sus citas).
        val waWhat = app.waOptInText(app.settings)
        if ((phone.count { it.isDigit() } >= 7 || waOptIn) && waWhat != null) WaOptInBox(waOptIn, what = waWhat) { waOptIn = it }
        val taxCheck = com.vitrinapos.fiscal.TaxId.check(docId)
        TextInput(
            docId, { docId = it }, "Cédula o RNC", keyboard = KeyboardType.Number,
            error = if (docId.isNotBlank() && !taxCheck.valid) taxCheck.message else null,
        )
        if (taxCheck.valid) Text("✓ ${taxCheck.message} · ${taxCheck.formatted}", fontSize = 12.sp, color = AppTheme.extra.ok)
        TextInput(email, { email = it }, "Correo", keyboard = KeyboardType.Email)
        TextInput(address, { address = it }, "Dirección")
        TextInput(notes, { notes = it }, "Notas", singleLine = false, minLines = 2)
        // Venta al por mayor (85): al escogerlo en Vender, toda la venta va a precio por mayor.
        if (app.settings.wholesaleOn) WholesaleClientSwitch(wholesale) { wholesale = it }
        if (app.sees(com.vitrinapos.data.Feature.SPA, app.settings)) {
            com.vitrinapos.ui.components.DatePickerField(birthday, { birthday = it }, "Cumpleaños (día/mes)", placeholder = "4/12", format = com.vitrinapos.data.DatePick.Format.DAY_MONTH,
                error = if (com.vitrinapos.data.Birthday.normalize(birthday) == null) "Escríbelo como día/mes: 4/12" else null, title = "Cumpleaños", noneLabel = "Sin cumpleaños")
            TextInput(health, { health = it }, "Notas de salud y preferencias", singleLine = false, minLines = 2,
                placeholder = "Alergias, lesiones, embarazo, presión preferida…")
            Text("Se muestran al terapeuta antes de cada sesión.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
    val check = deleteCheck
    if (confirmDelete && id != null && check != null) {
        val c = app.repo.clients.collectAsState().value.firstOrNull { it.id == id }
        when {
            c != null && check.block.blocked -> ClientBlockedDialog(c, check.block, deleting = true, onDismiss = { confirmDelete = false })
            check.history.isNotEmpty() -> com.vitrinapos.ui.components.AppAlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("No se puede eliminar") },
                text = { Text("\"$name\" ya tiene ${com.vitrinapos.data.Bajas.list(check.history)}. Archívalo desde su ficha (⋮): sale de las listas y sus ventas se quedan con su nombre.") },
                confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { confirmDelete = false }) { Text("Entendido") } },
            )
            else -> ConfirmDialog("Eliminar cliente", "Se borra \"$name\". Nunca compró nada, así que no se pierde ningún historial.", "Eliminar",
                onConfirm = { scope.launch { runCatching { app.repo.deleteClient(id) }.onSuccess { app.toast("Cliente eliminado"); while (app.stack.isNotEmpty() && app.stack.last() !is Screen.Clients) app.stack.removeAt(app.stack.lastIndex) }
                    .onFailure { app.toast(it.message ?: "No se pudo eliminar") } } },
                onDismiss = { confirmDelete = false }, destructive = true)
        }
    }
}

/** Lo que se revisa antes de archivar o eliminar un cliente: saldo y deuda (lo bloquean) y su historial (eliminar o archivar). */
internal data class ClientDeleteCheck(val block: com.vitrinapos.data.Bajas.ClientBlock, val history: List<String>)

internal suspend fun clientDeleteCheck(app: com.vitrinapos.AppState, id: Long) = ClientDeleteCheck(app.repo.clientBlock(id), app.repo.clientHistory(id))

/**
 * "No se puede archivar todavía": con saldo a favor, primero se devuelve en efectivo o se quita; con ventas a crédito
 * pendientes, primero se cobra.
 */
@Composable
internal fun ClientBlockedDialog(client: Client, block: com.vitrinapos.data.Bajas.ClientBlock, deleting: Boolean, onDismiss: () -> Unit,
                                 onCashOut: (() -> Unit)? = null, onRemove: (() -> Unit)? = null, onCollect: (() -> Unit)? = null) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val first = client.name.trim().substringBefore(' ')
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (deleting) "No se puede eliminar todavía" else "No se puede archivar todavía") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("cliente-bloqueado")) {
                if (block.credit > 0) {
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        append("$first tiene ")
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append("${Money.format(block.credit, sym)} de saldo a favor"); pop()
                        append(". Antes, devuélveselo o quítalo:")
                    }, fontSize = 15.sp, lineHeight = 21.sp)
                    if (onCashOut != null && onRemove != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onCashOut, modifier = Modifier.weight(1f).height(48.dp).testTag("bloqueo-devolver"), shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Devolver en efectivo", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok, maxLines = 2, lineHeight = 16.sp, fontSize = 14.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        OutlinedButton(onClick = onRemove, modifier = Modifier.weight(1f).height(48.dp).testTag("bloqueo-quitar"), shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Quitar saldo", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok, maxLines = 1, fontSize = 14.sp)
                        }
                    }
                }
                if (block.debt > 0) {
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        append("$first debe ")
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append("${Money.format(block.debt, sym)} en ventas a crédito"); pop()
                        append(". Primero se cobra.")
                    }, fontSize = 15.sp, lineHeight = 21.sp)
                    if (onCollect != null) OutlinedButton(onClick = onCollect, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Cobrar", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
                    }
                }
                if (block.debt == 0L) Text("Lo mismo si debe ventas a crédito: primero se cobra.", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (onCashOut == null) Text("Hazlo desde su ficha (Clientes → ${client.name}).", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
fun FormScaffold(title: String, onSave: () -> Unit, onDelete: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val app = LocalAppState.current
    val saving = com.vitrinapos.ui.components.rememberSaving()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, onBack = { app.back() }) {
            if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, "Eliminar", tint = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onSave, enabled = !saving) { Text("Guardar", fontWeight = FontWeight.Bold) }
        }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Button(onClick = { if (!saving) onSave() }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(54.dp), shape = RoundedCornerShape(16.dp)) {
                com.vitrinapos.ui.components.SavingLabel("Guardar", saving)
            }
        }
    }
}

@Composable
fun ClientDetailScreen(id: Long) {
    val app = LocalAppState.current
    val clients by app.repo.clients.collectAsState()
    val quotes by app.repo.quotes.collectAsState()
    val repairs by app.repo.repairs.collectAsState()
    val client = clients.firstOrNull { it.id == id }
    val sales by produceState(emptyList<Sale>(), id, client) { value = app.repo.salesByClient(id) }
    var shownSales by remember(id) { mutableStateOf(50) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    // Menú ⋮ (67): Editar, Archivar o Recuperar y Eliminar (solo si nunca compró nada).
    var menu by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf<com.vitrinapos.data.Bajas.ClientBlock?>(null) }
    var confirmArchive by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var cashOut by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val history by produceState<List<String>?>(null, id, client, sales.size) { value = app.repo.clientHistory(id) }
    if (client == null) {
        Column { ScreenHeader("Cliente", onBack = { app.back() }) }
        return
    }
    val ok = sales.filter { it.status == SaleStatus.OK }
    val s = app.settings
    val canDelete = app.can(com.vitrinapos.data.Permission.DELETE_RECORDS)
    val isArchived = client.archived == 1L
    fun archive() = scope.launch {
        val b = app.repo.clientBlock(id)
        if (b.blocked) blocked = b else confirmArchive = true
    }
    fun recover() = scope.launch {
        runCatching { app.repo.setClientArchived(id, false) }.onSuccess { app.toast("Cliente recuperado") }.onFailure { app.toast(it.message ?: "No se pudo recuperar") }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(client.name, subtitle = listOf(client.phone, when (ok.size) { 0 -> ""; 1 -> "1 compra"; else -> "${ok.size} compras" })
            .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }, onBack = { app.back() }) {
            Box(Modifier.testTag("cliente-menu")) {
                SquareIconButton(Icons.Rounded.MoreVert, "Más opciones") { menu = true }
                androidx.compose.material3.DropdownMenu(menu, onDismissRequest = { menu = false }, modifier = Modifier.widthIn(min = 260.dp)) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Editar") }, leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                        onClick = { menu = false; app.open(Screen.ClientForm(id)) })
                    if (canDelete || (isArchived && app.can(com.vitrinapos.data.Permission.CLIENTS))) {
                        HorizontalDivider(color = AppTheme.extra.line)
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (isArchived) "Recuperar cliente" else "Archivar cliente") },
                            leadingIcon = { Icon(if (isArchived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, null) },
                            onClick = { menu = false; if (isArchived) recover() else archive() },
                        )
                    }
                    if (canDelete) {
                        HorizontalDivider(color = AppTheme.extra.line)
                        val free = history?.isEmpty() == true
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Eliminar", Modifier.weight(1f))
                                    if (!free && history != null) Text("(tiene ${history!!.first()})", fontSize = 13.sp, color = AppTheme.extra.muted)
                                }
                            },
                            leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                            enabled = free,
                            onClick = {
                                menu = false
                                scope.launch { val b = app.repo.clientBlock(id); if (b.blocked) blocked = b else confirmDelete = true }
                            },
                        )
                    }
                }
            }
        }
        TouchLazyColumn(
            Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            state = listState,
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isArchived) item {
                AppCard(color = AppTheme.extra.warnSoft) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Cliente archivado", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                            Text("No sale en Clientes ni al elegir cliente en Vender. Sus ventas siguen con su nombre.", fontSize = 13.sp, color = AppTheme.extra.muted)
                        }
                        if (app.can(com.vitrinapos.data.Permission.CLIENTS) || canDelete) TextButton(onClick = { recover() }) { Text("Recuperar", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Compras", ok.size.toString(), Modifier.weight(1f))
                    StatCard("Total comprado", Money.format(ok.sumOf { it.total }, s.currencySymbol), Modifier.weight(1f))
                }
            }
            // Deudas: lo que le debe al negocio y (solo el dueño) lo que te debe a ti, con sus abonos.
            item(key = "deudas") { ClientDebtBoxes(client) }
            item {
                AppCard {
                    if (client.docId.isNotBlank()) KeyValue("Cédula / RNC", client.docId)
                    if (client.email.isNotBlank()) KeyValue("Correo", client.email)
                    if (client.address.isNotBlank()) KeyValue("Dirección", client.address)
                    KeyValue("Cliente desde", Time.date(client.createdAt))
                    // WhatsApp automático: si aceptó recibir avisos (o si se dio de baja respondiendo BAJA).
                    if ((client.phone.isNotBlank() && app.waOptInText(s) != null) || client.waOptAt != null) KeyValue("Avisos por WhatsApp", when {
                        client.waOptIn == 1L -> "Acepta" + (client.waOptAt?.let { " (desde el ${Time.date(it)})" } ?: "")
                        client.waOptAt != null -> "No (desde el ${Time.date(client.waOptAt!!)})"
                        else -> "No ha aceptado"
                    })
                    if (client.notes.isNotBlank()) { Spacer(Modifier.height(6.dp)); Text(client.notes, color = AppTheme.extra.muted) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { app.cartClient = client; app.selectTab(Screen.Pos) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.ShoppingCart, null); Spacer(Modifier.width(6.dp)); Text("Venderle")
                    }
                    // "Cotizar" solo con las cotizaciones (sin ellas el botón no llevaba a ningún lado).
                    if (app.allows(Screen.QuoteEditor(clientId = id))) OutlinedButton(onClick = { app.open(Screen.QuoteEditor(clientId = id)) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                        Text("Cotizar")
                    }
                }
            }
            item { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ClientSaldoSection(client) } }
            item(key = "puntos") { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ClientPointsSection(client) } }
            item(key = "vitrina") { ClientShopLinkSection(client) }
            item { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ClientSpaSection(client) } }
            item(key = "credito") { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { ClientCreditSection(client) } }
            val clientQuotes = quotes.filter { it.clientId == id }
            if (clientQuotes.isNotEmpty()) {
                item { SectionTitle("Cotizaciones") }
                items(clientQuotes, key = { "q${it.id}" }) { q -> QuoteRow(q) { app.open(Screen.QuoteEditor(q.id)) } }
            }
            val clientRepairs = repairs.filter { it.clientId == id }
            if (clientRepairs.isNotEmpty()) {
                item { SectionTitle("Equipos en el taller") }
                items(clientRepairs, key = { "r${it.id}" }) { r -> RepairRow(r) { app.open(Screen.RepairDetail(r.id)) } }
            }
            item { SectionTitle("Historial de compras") }
            if (sales.isEmpty()) item { Text("Todavía no tiene compras.", color = AppTheme.extra.muted) }
            // Por partes (un cliente con miles de compras abría lento): 50 y "Ver más".
            items(sales.take(shownSales), key = { "s${it.id}" }) { sale ->
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) { SaleRow(sale) { app.open(Screen.SaleDetail(sale.id)) } }
            }
            if (sales.size > shownSales) item {
                androidx.compose.material3.OutlinedButton(onClick = { shownSales += 50 }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("Ver más compras (${sales.size - shownSales})")
                }
            }
        }
    }
    blocked?.let { b ->
        ClientBlockedDialog(client, b, deleting = false, onDismiss = { blocked = null },
            onCashOut = { blocked = null; cashOut = true }, onRemove = { blocked = null; remove = true },
            onCollect = {
                blocked = null
                scope.launch {
                    val i = listState.layoutInfo.totalItemsCount
                    if (i > 0) listState.animateScrollToItem((if (isArchived) 6 else 5).coerceAtMost(i - 1))
                }
            })
    }
    val balance by produceState(0L, client.id, cashOut, remove) { value = app.repo.clientCreditBalance(client.id) }
    if (cashOut) SaldoDialog(client, balance, cash = true) { cashOut = false }
    if (remove) RemoveSaldoDialog(client, balance) { remove = false }
    if (confirmArchive) ConfirmDialog("¿Archivar a ${client.name}?",
        "Ya no sale en Clientes, al elegir cliente en Vender ni en las búsquedas. Sus ventas siguen con su nombre. Lo puedes recuperar en Clientes → Ver archivados.",
        "Archivar", onConfirm = {
            scope.launch {
                runCatching { app.repo.setClientArchived(id, true) }.onSuccess { app.toast("Cliente archivado"); app.back() }
                    .onFailure { app.toast(it.message ?: "No se pudo archivar") }
            }
        }, onDismiss = { confirmArchive = false })
    if (confirmDelete) ConfirmDialog("¿Eliminar a ${client.name}?", "Nunca compró nada, así que no se pierde ningún historial. Esto no se puede deshacer.", "Eliminar",
        onConfirm = {
            scope.launch {
                runCatching { app.repo.deleteClient(id) }.onSuccess { app.toast("Cliente eliminado"); app.back() }.onFailure { app.toast(it.message ?: "No se pudo eliminar") }
            }
        }, onDismiss = { confirmDelete = false }, destructive = true)
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    AppCard(modifier, padding = PaddingValues(14.dp), color = if (accent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        Text(value, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ================= Proveedores =================

@Composable
fun SuppliersScreen() {
    val app = LocalAppState.current
    val suppliers by app.repo.suppliers.collectAsState()
    val products by app.repo.products.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<Long?>(null) }
    val list = suppliers.filter { s -> query.isBlank() || listOf(s.name, s.contact, s.phone).any { it.contains(query.trim(), true) } }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Proveedores", subtitle = "${suppliers.size} registrados", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            // Envases retornables (74): cascos y botellas con depósito, el camión y el conteo.
            if (app.extraShown(com.vitrinapos.data.ExtraModule.ENVASES)) TextButton(onClick = { app.open(Screen.Envases) }, modifier = Modifier.testTag("abrir-envases")) { Text("🍺 Envases", fontWeight = FontWeight.Bold) }
            SquareIconButton(Icons.Rounded.Add, "Nuevo proveedor", primary = true) { app.open(Screen.SupplierForm()) }
        }
        SearchBox(query, { query = it }, "Buscar proveedor", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        if (suppliers.isEmpty()) {
            EmptyState(Icons.Rounded.LocalShipping, "Sin proveedores", "Registra a quién le compras para saber qué te surte cada uno.") {
                Button(onClick = { app.open(Screen.SupplierForm()) }) { Text("Nuevo proveedor") }
            }
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { sup ->
                val count = products.count { it.supplierId == sup.id }
                if (selected == sup.id) {
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(sup.name, 44.dp, square = true)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(sup.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(listOf(sup.contact, sup.phone).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Sin contacto" }, fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            IconButton(onClick = { app.open(Screen.SupplierForm(sup.id)) }) { Icon(Icons.Rounded.Edit, "Editar") }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatCard("Productos", count.toString(), Modifier.weight(1f))
                            StatCard("Documento", sup.docId.ifBlank { "—" }, Modifier.weight(1f))
                        }
                        if (sup.email.isNotBlank() || sup.address.isNotBlank() || sup.notes.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            if (sup.email.isNotBlank()) KeyValue("Correo", sup.email)
                            if (sup.address.isNotBlank()) KeyValue("Dirección", sup.address)
                            if (sup.notes.isNotBlank()) Text(sup.notes, color = AppTheme.extra.muted)
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { app.open(Screen.StockEntry(sup.id)) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Rounded.MoveToInbox, null); Spacer(Modifier.width(6.dp)); Text("Registrar entrada de mercancía")
                        }
                    }
                } else {
                    PersonRow(sup.name, listOf(sup.contact, "$count productos").filter { it.isNotBlank() }.joinToString(" · "), square = true) { selected = sup.id }
                }
            }
        }
    }
}

@Composable
fun SupplierFormScreen(id: Long?) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var name by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var docId by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var showErrors by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val suppliers by app.repo.suppliers.collectAsState()
    LaunchedEffect(id) {
        suppliers.firstOrNull { it.id == id }?.let { s ->
            name = s.name; contact = s.contact; phone = s.phone; email = s.email; docId = s.docId; address = s.address; notes = s.notes
        }
    }
    fun save() {
        showErrors = true
        if (name.isBlank()) return
        scope.launch { app.repo.saveSupplier(id, name, contact, phone, email, docId, address, notes); app.toast("Proveedor guardado"); app.back() }
    }
    FormScaffold(if (id == null) "Nuevo proveedor" else "Editar proveedor", onSave = ::save, onDelete = if (id != null && app.can(com.vitrinapos.data.Permission.DELETE_RECORDS)) ({ confirmDelete = true }) else null) {
        TextInput(name, { name = it }, "Nombre de la empresa *", error = if (showErrors && name.isBlank()) "Escribe el nombre" else null)
        TextInput(contact, { contact = it }, "Persona de contacto")
        TextInput(phone, { phone = it }, "Teléfono", keyboard = KeyboardType.Phone)
        TextInput(docId, { docId = it }, "RNC o documento")
        TextInput(email, { email = it }, "Correo", keyboard = KeyboardType.Email)
        TextInput(address, { address = it }, "Dirección")
        TextInput(notes, { notes = it }, "Notas (días de visita, condiciones de pago…)", singleLine = false, minLines = 2)
    }
    if (confirmDelete && id != null) {
        ConfirmDialog("Eliminar proveedor", "Los productos de \"$name\" quedarán sin proveedor.", "Eliminar",
            onConfirm = { scope.launch { app.repo.deleteSupplier(id); app.toast("Proveedor eliminado"); app.back() } },
            onDismiss = { confirmDelete = false }, destructive = true)
    }
}
