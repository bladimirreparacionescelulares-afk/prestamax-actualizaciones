package com.vitrinapos.ui.screens

import com.vitrinapos.data.mainEcf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.Accessories
import com.vitrinapos.data.Condition
import com.vitrinapos.data.RepairExtras
import com.vitrinapos.data.DeviceTypes
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.UnlockTypes
import com.vitrinapos.data.code
import com.vitrinapos.data.toDraft
import com.vitrinapos.data.due
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.Eta
import com.vitrinapos.data.Phones
import com.vitrinapos.data.daysLate
import com.vitrinapos.data.daysWaiting
import com.vitrinapos.data.daysReady
import com.vitrinapos.data.isAbandoned
import com.vitrinapos.data.warrantyUntil
import com.vitrinapos.data.StatusKind
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.automirrored.rounded.Chat
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.parseRepairCode
import com.vitrinapos.data.photoList
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.labels.LabelContent
import com.vitrinapos.labels.LabelOptions
import com.vitrinapos.labels.LabelPdf
import com.vitrinapos.labels.RepairLabel
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.CopyableText
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Ayudas =================

fun deviceIcon(type: String): ImageVector = when (type) {
    DeviceTypes.PHONE -> Icons.Rounded.PhoneAndroid
    DeviceTypes.TABLET -> Icons.Rounded.TabletAndroid
    DeviceTypes.LAPTOP -> Icons.Rounded.Computer
    DeviceTypes.PC -> Icons.Rounded.DesktopWindows
    else -> Icons.Rounded.Devices
}

@Composable
fun RepairStatusPill(status: String, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    val (fg, bg) = when (RepairStatus.kind(status)) {
        StatusKind.READY -> ex.ok to ex.okSoft
        StatusKind.DELIVERED -> ex.muted to MaterialTheme.colorScheme.surfaceContainer
        StatusKind.NOT_REPAIRED -> ex.danger to ex.dangerSoft
        StatusKind.WAIT -> ex.warn to ex.warnSoft
        StatusKind.WORK -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
    Pill(RepairStatus.label(status), fg, bg, modifier)
}

fun AppState.repairLabel(r: RepairOrder): LabelContent = LabelContent(
    name = r.clientName, price = "", code = r.code, store = settingsNow.businessName,
    repair = RepairLabel(
        code = r.code, owner = r.clientName, contact = r.clientPhone.ifBlank { r.clientEmail },
        device = r.deviceName, serial = r.serial, date = Time.shortDate(r.createdAt), problem = r.problem,
    ),
)

/** Etiqueta del equipo: en la etiquetadora si está configurada; si no, PDF del tamaño de la etiqueta. */
suspend fun AppState.printRepairLabel(r: RepairOrder, measurer: TextMeasurer, copies: Int = 1) {
    val s = settingsNow
    val o = LabelOptions(widthMm = s.labelOptions.widthMm, heightMm = s.labelOptions.heightMm)
    if (s.labelPrinterId.isNotBlank()) {
        printLabels(o, listOf(repairLabel(r) to copies), measurer)
        toast("Etiqueta de ${r.code} enviada")
    } else {
        val file = File(repo.docsDir, "${r.code}-etiqueta.pdf")
        withContext(platform.io) {
            val (w, h) = LabelPdf.pageSizePt(o)
            platform.writePdf(file, w, h) { c -> LabelPdf.drawRoll(c, o, List(copies) { repairLabel(r) }) }
        }
        openPdf(file, "Etiqueta ${r.code}")
        toast("No hay etiquetadora configurada: se creó el PDF de la etiqueta")
    }
}

fun AppState.printRepairReceipt(r: RepairOrder) = print(repairReceipt(r)) { open(Screen.Settings) }

/** El comprobante de recepción: con el enlace de la orden en el QR si el negocio está en la nube. */
fun AppState.repairReceipt(r: RepairOrder): Ticket = Ticket.forRepair(settingsNow, r, repo.branchById(r.branchId), repairStatusLink(r.number))

/** Abre la orden si el texto es un código REP-0042 o el enlace del QR del recibo. Devuelve true si lo era. */
suspend fun AppState.openRepairByCode(text: String): Boolean = findRepairByCode(text) { open(Screen.RepairDetail(it.id)) }

/**
 * Vender: el recibo escaneado (o REP-0042 escrito + Enter) muestra la tarjeta rápida de la orden en vez de abrirla; el
 * carrito se queda como estaba. Devuelve true si el texto era de una orden (mismos avisos que [openRepairByCode]).
 */
suspend fun AppState.showRepairByCode(text: String): Boolean = findRepairByCode(text) { scannedRepair = it.id }

/**
 * Si el texto es un código REP-0042 o el enlace del QR del recibo: busca la orden y se la da a [found]. El recibo de otro
 * negocio y el número que no existe se avisan. Devuelve true si el texto era de una orden.
 */
private suspend fun AppState.findRepairByCode(text: String, found: (RepairOrder) -> Unit): Boolean {
    if (!sees(com.vitrinapos.data.Feature.TALLER)) return false
    val n = parseRepairCode(text) ?: return false
    // El enlace dice de qué negocio es: el recibo de otro taller no abre una orden de este con el mismo número.
    val link = com.vitrinapos.data.RepairLink.parse(text)
    val mine = graph.cloudBusinessId
    if (link != null && mine != null && link.biz != mine) { toast("Ese recibo es de otro negocio"); return true }
    val r = repo.repairByNumber(n)
    if (r == null) toast("No existe la orden ${com.vitrinapos.data.repairCode(n)}") else found(r)
    return true
}

/**
 * Enlace público para que el cliente vea cómo va su orden (WhatsApp y QR del recibo). Null si el negocio no está en la
 * nube (sin nube no hay página pública), si apagó "Consulta en línea del estado", si el plan no trae el taller o si
 * todavía no llegó la llave de los enlaces.
 */
fun AppState.repairStatusLink(number: Long): String? {
    val s = settingsNow
    if (!graph.inCloud || !sees(com.vitrinapos.data.Feature.TALLER, s) || !s.repairOnline || !com.vitrinapos.data.RepairLink.usable(s.repairKey)) return null
    val biz = graph.cloudBusinessId ?: return null
    graph.cloud?.plan?.value?.modules?.let { if ("taller" !in it) return null }
    return com.vitrinapos.data.RepairLink.url(graph.cloudUrl, biz, s.repairKey, number)
}

/** En la nube, si falta la llave de los enlaces del taller, se pide (la crea la nube; una vez por apertura de la app). */
suspend fun AppState.ensureRepairKey() {
    val s = settingsNow
    val cloud = graph.cloud ?: return
    if (!sees(com.vitrinapos.data.Feature.TALLER, s) || !s.repairOnline || com.vitrinapos.data.RepairLink.usable(s.repairKey) || repairKeyAsked) return
    repairKeyAsked = true
    runCatching { cloud.ensureRepairKey() }.onFailure { repairKeyAsked = false }
}

/** Abre la venta si el texto es el código de barras de un ticket (V0123). Devuelve true si lo era. */
suspend fun AppState.openSaleByCode(text: String): Boolean {
    val n = Ticket.parseSaleCode(text) ?: return false
    val sale = repo.saleByNumber(n)
    if (sale == null) toast("No existe la venta ${text.trim()}") else open(Screen.SaleDetail(sale.id))
    return true
}

// ================= Lista del taller =================

@Composable
fun RepairRow(r: RepairOrder, onClick: () -> Unit) {
    val abandonDays = LocalAppState.current.settings.repairAbandonDays
    val waiting = r.daysWaiting()
    val abandoned = r.isAbandoned(abandonDays)
    val late = if (abandoned) waiting else r.daysLate()
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (late > 0) AppTheme.extra.danger.copy(alpha = 0.5f) else AppTheme.extra.line),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(deviceIcon(r.deviceType), null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.deviceName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(
                        when {
                            abandoned -> "Abandonado · $waiting días"
                            late > 0 -> "+$late ${if (late == 1) "día" else "días"}"
                            RepairStatus.isReady(r.status) && waiting > 0 -> "listo hace $waiting ${if (waiting == 1) "día" else "días"}"
                            RepairStatus.isClosed(r.status) -> Time.shortDate(r.deliveredAt ?: r.updatedAt)
                            else -> Time.relativeDay(r.createdAt).lowercase()
                        },
                        fontSize = 12.sp, fontWeight = if (late > 0) FontWeight.Bold else FontWeight.Normal,
                        color = if (late > 0) AppTheme.extra.danger else AppTheme.extra.muted,
                    )
                }
                // La nota de la orden, en ámbar debajo del equipo (por qué se cobró menos, qué lleva…).
                if (r.notes.isNotBlank()) RepairNoteLine(r.notes)
                Text("${r.clientName} · ${r.problem}", fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RepairStatusPill(r.status)
                    // Reingreso: "↻ Volvió" o "🛡️ Garantía".
                    if (r.returnKind.isNotBlank()) { Spacer(Modifier.width(6.dp)); ReturnChip(r.returnKind) }
                    Spacer(Modifier.width(8.dp))
                    Text(r.code, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.muted)
                }
            }
        }
    }
}

// ================= Recepción =================

/** Solo para las capturas de la guía: un equipo nuevo ya escrito y en qué paso empieza (null = como siempre). */
object RepairReceivePreview {
    var draft: RepairDraft? = null
    var step = 0
    /** Cómo pagó el abono y el día en que lo dejó ("16/12/2026"), para las capturas del abono que ya estaba en la caja. */
    var depositMethod: String? = null
    var leftOn: String? = null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepairReceiveScreen(editId: Long?, reentryOf: Long? = null, returnKind: String = "") {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    val users by app.repo.users.collectAsState()
    val measurer = rememberTextMeasurer()
    val preview = RepairReceivePreview.draft?.takeIf { editId == null && reentryOf == null }
    var step by remember { mutableIntStateOf(if (preview != null) RepairReceivePreview.step else 0) }
    var d by remember { mutableStateOf(preview ?: RepairDraft(diagnosisFee = s.repairDiagnosisFee, warrantyDays = s.repairWarrantyDays, technician = "")) }
    var loaded by remember { mutableStateOf(editId == null && reentryOf == null) }
    // Reingreso (70): la orden de la que vuelve, por qué y si llega igual que la vez pasada. "Cambiar" abre los campos.
    var prev by remember { mutableStateOf<RepairOrder?>(null) }
    val kind = com.vitrinapos.data.RepairReturns.clean(returnKind).ifEmpty { com.vitrinapos.data.RepairReturns.NEW }
    var sameArrival by remember { mutableStateOf(true) }
    var editClient by remember { mutableStateOf(false) }
    var editDevice by remember { mutableStateOf(false) }
    var historyOf by remember { mutableStateOf<List<RepairOrder>?>(null) }
    var depositMethod by remember { mutableStateOf(RepairReceivePreview.depositMethod?.takeIf { preview != null } ?: PaymentMethods.CASH) }
    // "Ya está en la caja": el día en que el cliente dejó el abono (hoy, si no se cambia).
    var leftOnText by remember { mutableStateOf(RepairReceivePreview.leftOn?.takeIf { preview != null } ?: Time.date(Time.now())) }
    var etaDays by remember { mutableStateOf<Int?>(2) }
    var etaCalendar by remember { mutableStateOf(false) }
    var printLabel by remember { mutableStateOf(true) }
    var printReceipt by remember { mutableStateOf(s.printerId.isNotBlank()) }
    var pickClient by remember { mutableStateOf(false) }
    var showErrors by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // "+ Otro": lo escrito en esta orden (se ve aunque siga sin revisar) y si se recuerda para los próximos equipos.
    val addedChecks = remember { mutableStateListOf<String>() }
    val addedAccessories = remember { mutableStateListOf<String>() }
    var rememberNew by remember { mutableStateOf(true) }
    // Nombre del cliente elegido: si se cambia, se pregunta si es el mismo (se corrige) o es otro (se crea).
    var askName by remember { mutableStateOf<String?>(null) } // el nombre de antes, mientras se pregunta
    var fixName by remember { mutableStateOf(false) }
    // Garantía: el campo puede quedar vacío (= sin garantía) sin saltar a 0.
    var warrantyText by remember { mutableStateOf<String?>(null) }
    var openCashAsk by remember { mutableStateOf(false) }
    val openCash by app.repo.openCash.collectAsState()
    fun saveExtras(change: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) {
        scope.launch {
            runCatching { app.repo.updateSettings(change) }.onFailure { app.toast("Se agregó a este equipo, pero no se pudo recordar: ${it.message}") }
        }
    }

    // La orden que se edita ya no existe (la borraron en otro equipo): se avisa y se vuelve, en vez de quedar en blanco.
    val repairs by app.repo.repairs.collectAsState()
    var gone by remember { mutableStateOf(false) }
    LaunchedEffect(editId, repairs) {
        if (editId != null && !gone && app.repo.repairById(editId) == null) {
            gone = true
            app.toast("Esta orden ya no existe")
            app.back()
        }
    }
    LaunchedEffect(editId) {
        if (editId != null) app.repo.repairById(editId)?.let { r ->
            d = r.toDraft().let { it.copy(clientPhone = phoneInput(it.clientPhone)) }
            etaDays = null
            loaded = true
        }
        // Reingreso: el cliente, el equipo, el IMEI, el color y el desbloqueo copiados; por garantía, sin costo.
        if (editId == null && reentryOf != null) {
            val r = app.repo.repairById(reentryOf)
            if (r == null) { app.toast("Esa orden ya no existe"); app.back() } else {
                prev = r
                d = com.vitrinapos.data.RepairReturns.prefill(r, d, kind).let { it.copy(clientPhone = phoneInput(it.clientPhone)) }
                    .let { ReentryPreview.draft?.invoke(it) ?: it }
                etaDays = 1
                loaded = true
            }
        }
    }
    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val name = app.repo.importImage(temp, "r")
            temp.delete()
            if (name != null) d = d.copy(photos = (d.photos.split(',').filter { it.isNotBlank() } + name).joinToString(","))
        }
    }
    val serialScanner = rememberBarcodeScanner { d = d.copy(serial = it) }
    val techs = users.filter { it.active == 1L && (it.role == Roles.TECH || it.role == Roles.ADMIN) }
    // El cliente registrado de la orden (para corregir su nombre).
    val pickedClient = d.clientId?.let { cid -> clients.firstOrNull { it.id == cid } }
    // Cobrar el abono pide la caja abierta, igual que una venta ("Exigir caja abierta para cobrar").
    // El abono que "ya está en la caja" no pide la caja abierta: ese dinero ya se contó al abrirla.
    val depositBlocked = editId == null && d.deposit > 0 && s.requireCash && openCash == null && depositMethod != PaymentMethods.IN_DRAWER
    val inDrawer = editId == null && d.deposit > 0 && depositMethod == PaymentMethods.IN_DRAWER
    val leftOnError = if (inDrawer) com.vitrinapos.data.RepairDeposits.leftOnError(leftOnText, Time.local(Time.now()).date) else null

    var baseline by remember { mutableStateOf<RepairDraft?>(null) }
    androidx.compose.runtime.SideEffect { if (loaded && baseline == null) baseline = d }
    com.vitrinapos.ui.components.TrackUnsaved(baseline != null && d != baseline && !busy)
    val step1Ok = d.clientName.isNotBlank() && (d.brand.isNotBlank() || d.model.isNotBlank())
    val step2Ok = d.problem.isNotBlank()

    fun save() {
        if (busy) return
        if (depositBlocked) { app.toast("Para cobrar el abono abre la caja primero (o deja el abono en cero)"); return }
        if (leftOnError != null) { app.toast("Revisa el día en que dejó el abono"); return }
        busy = true
        scope.launch {
            try {
                val eta = etaDays?.let { Time.addDays(Time.startOfDay(), it) + 18 * 3_600_000L } ?: d.estimatedAt
                // "Corregir su nombre": se cambia en la ficha del cliente (no se crea otro).
                val c = pickedClient
                val newName = d.clientName.trim()
                if (fixName && c != null && newName.isNotEmpty() && newName != c.name) {
                    app.repo.saveClient(c.id, newName, c.phone, c.email, c.docId, c.address, c.notes, was = com.vitrinapos.data.ClientWas.of(c))
                }
                val id = app.repo.saveRepair(d.copy(estimatedAt = eta, clientName = newName), depositMethod,
                    if (inDrawer) com.vitrinapos.data.Payroll.parseDay(leftOnText) else null)
                val r = app.repo.repairById(id) ?: return@launch
                if (editId == null) {
                    if (printLabel) runCatching { app.printRepairLabel(r, measurer) }.onFailure { app.toast("No se pudo imprimir la etiqueta: ${it.message}") }
                    if (printReceipt) app.printRepairReceipt(r)
                    app.toast("Equipo recibido: ${r.code}")
                } else app.toast("Orden ${r.code} actualizada")
                app.replace(Screen.RepairDetail(id))
            } finally { busy = false }
        }
    }

    // Cada paso empieza arriba.
    val stepScroll = rememberScrollState()
    LaunchedEffect(step) { stepScroll.scrollTo(0) }
    var confirmExit by remember { mutableStateOf(false) }
    fun goBack() {
        when {
            step > 0 -> step--
            // Reingreso: los datos copiados no cuentan; solo lo que se escribió de esta vez.
            prev != null -> if (baseline != null && d != baseline) confirmExit = true else app.back()
            editId == null && (d.clientName.isNotBlank() || d.problem.isNotBlank() || d.model.isNotBlank()) -> confirmExit = true
            else -> app.back()
        }
    }
    // El botón "atrás" del teléfono vuelve al paso anterior en vez de cerrar y perder lo escrito.
    com.vitrinapos.platform.PlatformBackHandler(enabled = true) { goBack() }
    if (confirmExit) com.vitrinapos.ui.components.ConfirmDialog(
        "¿Salir sin guardar?", "Se pierde lo que escribiste de este equipo.", "Salir",
        onConfirm = { confirmExit = false; app.back() }, onDismiss = { confirmExit = false }, destructive = true,
    )

    // Los campos del cliente, del equipo, de cómo llega y del abono: los usan los pasos de la recepción y el reingreso.
    val clientFields: @Composable () -> Unit = {
        SectionTitle("Cliente")
        AppCard(onClick = { pickClient = true }, padding = PaddingValues(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(if (d.clientId != null) "Cliente registrado · cambiar" else "Elegir un cliente registrado", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
        TextInput(
            d.clientName,
            { t ->
                val v = com.vitrinapos.data.Names.capitalize(t)
                val c = pickedClient
                // Cambió el nombre del cliente elegido: se pregunta una vez si es el mismo o es otro.
                if (c != null && !fixName && askName == null && v.trim() != c.name.trim()) askName = d.clientName
                d = d.copy(clientName = v)
            },
            if (pickedClient != null) "Nombre del dueño · cliente registrado" else "Nombre del dueño *",
            error = if (showErrors && d.clientName.isBlank()) "Escribe el nombre" else null,
            capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words,
            hint = if (fixName && pickedClient != null && d.clientName.trim() != pickedClient.name) "Al guardar se corrige el nombre de este cliente" else null,
            hintColor = AppTheme.extra.muted,
        )
        val phoneHint = com.vitrinapos.data.Phones.hint(d.clientPhone, s.whatsappCountry, withLink = app.graph.inCloud && s.repairOnline)
        val phoneTone = if (phoneHint.tone == com.vitrinapos.data.Hint.Tone.NOTE) null else hintColor(phoneHint.tone)
        TextInput(
            d.clientPhone, { d = d.copy(clientPhone = it.filter(Char::isDigit).take(15)) }, "Teléfono", keyboard = KeyboardType.Phone,
            visual = PhoneDashes, placeholder = "809-555-1234",
            hint = phoneHint.text.takeIf { phoneTone != null }, hintColor = phoneTone ?: Color.Unspecified,
            accent = phoneTone?.takeIf { d.clientPhone.isNotEmpty() },
        )
        if (phoneTone == null) WarnNote(phoneHint.text)
        TextInput(d.clientEmail, { d = d.copy(clientEmail = it) }, "Correo (opcional)", keyboard = KeyboardType.Email)
        if (d.clientId == null && d.clientName.isNotBlank()) Text("Se registrará como cliente nuevo.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
    val deviceFields: @Composable () -> Unit = {
        SectionTitle("Equipo")
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DeviceTypes.all.forEach { t ->
                val on = d.deviceType == t
                Surface(
                    onClick = { d = d.copy(deviceType = t) }, shape = RoundedCornerShape(14.dp),
                    color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
                ) {
                    Column(Modifier.width(76.dp).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(deviceIcon(t), null, tint = MaterialTheme.colorScheme.primary)
                        Text(DeviceTypes.label(t), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        TextInput(d.brand, { d = d.copy(brand = it) }, "Marca")
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DeviceTypes.brands[d.deviceType].orEmpty().forEach { b ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = d.brand == b, onClick = { d = d.copy(brand = b) }, label = { Text(b, fontSize = 12.sp) }, shape = RoundedCornerShape(10.dp))
            }
        }
        TextInput(d.model, { d = d.copy(model = it) }, "Modelo", error = if (showErrors && d.brand.isBlank() && d.model.isBlank()) "Escribe la marca o el modelo" else null)
        // Teléfono o tablet: cuenta los números del IMEI (son 15) y revisa que sea real. Solo avisa.
        val imeiDevice = d.deviceType == DeviceTypes.PHONE || d.deviceType == DeviceTypes.TABLET
        val imeiCount = if (imeiDevice) com.vitrinapos.data.Imei.count(d.serial) else null
        val imeiHint = if (imeiDevice) com.vitrinapos.data.Imei.hint(d.serial) else null
        TextInput(
            d.serial, { d = d.copy(serial = it) },
            if (imeiDevice) "IMEI o serie" + (imeiCount?.let { " · $it de ${com.vitrinapos.data.Imei.LENGTH}" } ?: "") else DeviceTypes.serialLabel(d.deviceType),
            placeholder = if (d.deviceType == DeviceTypes.PHONE) "Marca *#06# para verlo" else null,
            trailing = serialScanner?.let { sc -> {
                Text(
                    "Escanear", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.padding(end = 8.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable(onClick = sc).padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } },
            hint = imeiHint?.text, hintColor = imeiHint?.let { hintColor(it.tone) } ?: Color.Unspecified,
            accent = imeiHint?.let { hintColor(it.tone) },
        )
        // Un IMEI o serie que ya vino al taller: se avisa y se pueden usar sus datos (no traba nada).
        if (editId == null && prev == null) {
            val matches = remember(d.serial, repairs) { com.vitrinapos.data.RepairReturns.sameSerial(d.serial, repairs) }
            val latest = matches.firstOrNull()
            if (latest != null) {
                val history = remember(latest, repairs) { com.vitrinapos.data.RepairReturns.deviceHistory(latest, repairs) }
                if (d.prevId == latest.id) Text(
                    "✓ Con los datos de ${latest.code}: queda en el historial del equipo", fontSize = 12.5.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold,
                ) else SerialMatchNotice(history.size, onUse = {
                    d = com.vitrinapos.data.RepairReturns.useDataOf(latest, d).let { it.copy(clientPhone = phoneInput(it.clientPhone)) }
                    fixName = false
                }, onHistory = { historyOf = history })
            }
        }
        TextInput(d.color, { d = d.copy(color = it) }, "Color")
        SectionTitle("Desbloqueo (opcional, no sale impreso)")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(UnlockTypes.NONE, UnlockTypes.PIN, UnlockTypes.PATTERN, UnlockTypes.PASSWORD).forEachIndexed { i, t ->
                SegmentedButton(selected = d.unlockType == t, onClick = { d = d.copy(unlockType = t, unlockCode = "") }, shape = SegmentedButtonDefaults.itemShape(i, 4)) {
                    Text(UnlockTypes.label(t), fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        when (d.unlockType) {
            UnlockTypes.PIN -> TextInput(d.unlockCode, { d = d.copy(unlockCode = it.filter(Char::isDigit).take(12)) }, "PIN", keyboard = KeyboardType.Number)
            UnlockTypes.PASSWORD -> TextInput(d.unlockCode, { d = d.copy(unlockCode = it.take(40)) }, "Contraseña")
            UnlockTypes.PATTERN -> PatternInput(d.unlockCode) { d = d.copy(unlockCode = it) }
        }
    }
    val arrivalFields: @Composable () -> Unit = {
        SectionTitle("¿Llega con algún daño?")
        ArrivalChecks(
            d.conditionText, { d = d.copy(conditionText = it) }, RepairExtras.parse(s.repairCustomChecks), addedChecks,
            rememberNew, { rememberNew = it },
            onRemember = { t -> saveExtras { it.copy(repairCustomChecks = RepairExtras.remember(it.repairCustomChecks, t)) } },
            onForget = { t -> saveExtras { it.copy(repairCustomChecks = RepairExtras.forget(it.repairCustomChecks, t)) } },
        )
        SectionTitle("¿Qué funciona?")
        WorkingChecks(d.conditionText, { d = d.copy(conditionText = it) })
        SectionTitle("Accesorios que deja")
        AccessoryChips(
            d.accessories, { d = d.copy(accessories = it) }, RepairExtras.parse(s.repairCustomAccessories), addedAccessories,
            rememberNew, { rememberNew = it },
            onRemember = { t -> saveExtras { it.copy(repairCustomAccessories = RepairExtras.remember(it.repairCustomAccessories, t)) } },
            onForget = { t -> saveExtras { it.copy(repairCustomAccessories = RepairExtras.forget(it.repairCustomAccessories, t)) } },
        )
    }
    val depositExtras: @Composable () -> Unit = {
        if (d.deposit > 0) {
            DepositMethodPicker(depositMethod, { depositMethod = it }, leftOnText, { leftOnText = it })
            if (depositMethod == PaymentMethods.IN_DRAWER) {
                // La nota explica por qué solo se cobra el resto: la ven en la venta y en el reporte del taller.
                TextInput(d.notes, { d = d.copy(notes = it) }, "Nota (la ven en la venta y en el reporte del taller)", singleLine = false, minLines = 2,
                    placeholder = "Ej.: Dejó el abono el ${com.vitrinapos.data.Payroll.parseDay(leftOnText)?.let { com.vitrinapos.data.RepairDeposits.short(it) } ?: "16/12"} antes de registrar el equipo")
            } else Text("El abono se registra como cobro en Caja y en Ventas.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        if (depositBlocked) {
            WarnNote("Para cobrar el abono abre la caja primero.", action = "Abrir caja ›", onAction = { openCashAsk = true })
            TextButton(onClick = { d = d.copy(deposit = 0) }) { Text("Recibir sin abono") }
        }
    }

    val nextCode = com.vitrinapos.data.repairCode((repairs.maxOfOrNull { it.number } ?: 0L) + 1)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            if (editId != null) "Editar orden" else if (reentryOf != null) "Reingresar equipo" else "Recibir equipo",
            subtitle = if (reentryOf != null) "${com.vitrinapos.data.RepairReturns.title(kind)} · $nextCode" else "Paso ${step + 1} de 3",
            onBack = ::goBack,
        )
        if (!loaded) return@Column
        // Reingreso: una sola pantalla con lo que ya quedó puesto (y "Cambiar") y lo que tiene ahora. Enter no guarda.
        prev?.let { p ->
            ReentryForm(
                p, kind, d, { d = it }, repairs, showErrors, busy, sameArrival, nextCode, stepScroll,
                onSameArrival = { same ->
                    sameArrival = same
                    d = d.copy(conditionText = if (same) p.conditionText else "", accessories = if (same) p.accessories else "")
                },
                editClient = editClient, onEditClient = { editClient = true }, editDevice = editDevice, onEditDevice = { editDevice = true },
                clientFields = clientFields, deviceFields = deviceFields, arrivalFields = arrivalFields, depositExtras = depositExtras,
                techs = techs.map { it.name }, etaDays = etaDays, onEta = { etaDays = it },
                printLabel = printLabel, onPrintLabel = { printLabel = it }, printReceipt = printReceipt, onPrintReceipt = { printReceipt = it },
                canReceipt = s.printerId.isNotBlank(),
                onHistory = { historyOf = com.vitrinapos.data.RepairReturns.deviceHistory(p, repairs) },
                onCancel = ::goBack,
                onSave = { showErrors = true; if (step1Ok && step2Ok) save() else app.toast(if (!step1Ok) "Revisa el cliente y el equipo" else "Escribe la falla") },
            )
            return@Column
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Equipo", "Estado", "Confirmar").forEachIndexed { i, t ->
                val color = when {
                    i == step -> MaterialTheme.colorScheme.primary
                    i < step -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceContainer
                }
                Text(
                    (if (i < step) "✓ " else "${i + 1} ") + t,
                    color = if (i == step) MaterialTheme.colorScheme.onPrimary else if (i < step) MaterialTheme.colorScheme.onPrimaryContainer else AppTheme.extra.muted,
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(color).clickable(enabled = i < step) { step = i }.padding(vertical = 8.dp),
                )
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        // Paso 3 en la computadora: el presupuesto y el abono con el resumen al lado.
        val wideReceive = step == 2 && maxWidth >= 900.dp
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(stepScroll).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Column(Modifier.widthIn(max = if (wideReceive) 1180.dp else 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                0 -> {
                    clientFields()

                    deviceFields()
                }
                1 -> {
                    TextInput(
                        d.problem, { d = d.copy(problem = it) }, "Falla que reporta el cliente *", singleLine = false, minLines = 3,
                        error = if (showErrors && d.problem.isBlank()) "Describe la falla" else null,
                    )
                    arrivalFields()
                    SectionTitle("Fotos del equipo al recibirlo")
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.photos.split(',').filter { it.isNotBlank() }.forEach { ph ->
                            Box {
                                ProductImage(ph, "Foto", Modifier.size(84.dp), RoundedCornerShape(12.dp))
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape).background(Color(0xAA000000))
                                        .clickable { d = d.copy(photos = d.photos.split(',').filter { it.isNotBlank() && it != ph }.joinToString(",")) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Rounded.Close, "Quitar", tint = Color.White, modifier = Modifier.size(14.dp)) }
                            }
                        }
                        Box(
                            Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .clickable { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.CameraAlt, "Agregar foto", tint = MaterialTheme.colorScheme.primary) }
                    }
                    Text("Las fotos de golpes y rayones protegen al negocio si el cliente reclama después.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    TextInput(d.notes, { d = d.copy(notes = it) }, "Nota (la ven en la venta y en el reporte del taller)", singleLine = false, minLines = 2,
                        placeholder = "Opcional")
                }
                else -> {
                  // Computadora: el presupuesto y el abono a la izquierda y el resumen a la derecha. Celular: uno debajo del otro.
                  val money: @Composable () -> Unit = {
                    AppCard(Modifier.fillMaxWidth().testTag("recibir-presupuesto-abono")) {
                      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Presupuesto y abono", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MoneyInput(d.estimate.takeIf { it > 0 }, { d = d.copy(estimate = it ?: 0) }, "Presupuesto", Modifier.weight(1f))
                            MoneyInput(d.diagnosisFee, { d = d.copy(diagnosisFee = it ?: 0) }, "Diagnóstico", Modifier.weight(1f))
                        }
                        Text("El diagnóstico se cobra si el cliente no aprueba la reparación.", fontSize = 12.sp, color = AppTheme.extra.muted)
                        if (editId == null) {
                            // El abono pasa el presupuesto: se avisa (al entregar no se podría cobrar).
                            val over = if (d.estimate > 0 && d.deposit > d.estimate) d.deposit - d.estimate else 0
                            MoneyInput(
                                d.deposit.takeIf { it > 0 }, { d = d.copy(deposit = it ?: 0) }, "Abono (opcional)",
                                hint = if (over > 0) "El abono es mayor que el presupuesto (${Money.format(over, s.currencySymbol)} de más)" else null,
                                hintColor = AppTheme.extra.warn, accent = if (over > 0) AppTheme.extra.warn else null,
                            )
                            depositExtras()
                        }
                      }
                    }
                  }
                  val summary: @Composable () -> Unit = {
                    AppCard(Modifier.fillMaxWidth().testTag("recibir-resumen")) {
                        Text("Resumen", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        Spacer(Modifier.height(4.dp))
                        val device = listOf(d.brand, d.model).filter { it.isNotBlank() }.joinToString(" ")
                        if (device.isNotBlank()) KeyValue("Equipo", device, strong = false, valueColor = MaterialTheme.colorScheme.onSurface)
                        if (d.clientName.isNotBlank()) KeyValue("Cliente", d.clientName, valueColor = MaterialTheme.colorScheme.onSurface)
                        if (d.problem.isNotBlank()) Text(d.problem, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (d.estimate > 0) KeyValue("Presupuesto", Money.format(d.estimate, s.currencySymbol), valueColor = MaterialTheme.colorScheme.onSurface)
                        if (d.deposit > 0 && editId == null) {
                            KeyValue("Abono", Money.format(d.deposit, s.currencySymbol), valueColor = MaterialTheme.colorScheme.onSurface)
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Cómo pagó", color = AppTheme.extra.muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Pill(depositMethodLabel(depositMethod), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                            }
                            if (d.estimate > 0) KeyValue("Saldo", Money.format(com.vitrinapos.data.repairBalance(d.estimate, d.deposit), s.currencySymbol), strong = true, valueColor = AppTheme.extra.cta)
                        }
                    }
                  }
                  if (wideReceive) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                      Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp)) { money() }
                      Column(Modifier.weight(0.85f), verticalArrangement = Arrangement.spacedBy(12.dp)) { summary() }
                  } else money()
                    SectionTitle("Entrega estimada")
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val presets = listOf(0 to "Hoy", 1 to "Mañana", 2 to "2 días", 3 to "3 días", 7 to "1 semana", 15 to "15 días")
                        presets.forEach { (n, t) ->
                            com.vitrinapos.ui.components.FlatFilterChip(selected = etaDays == n, onClick = { etaDays = n }, label = { Text(t) }, shape = RoundedCornerShape(10.dp))
                        }
                        // Otro día: el calendario.
                        val other = etaDays?.takeIf { n -> presets.none { it.first == n } }
                        com.vitrinapos.ui.components.FlatFilterChip(selected = other != null, onClick = { etaCalendar = true }, shape = RoundedCornerShape(10.dp),
                            label = { Text(other?.let { "📅 " + com.vitrinapos.data.DatePick.dayShort(Time.local(Time.addDays(Time.startOfDay(), it)).date) } ?: "📅 Otro día") },
                            modifier = Modifier.testTag("calendario-entrega"))
                    }
                    if (etaCalendar) {
                        val today = Time.local(Time.now()).date
                        com.vitrinapos.ui.components.DatePickerDialog("Entrega estimada", etaDays?.let { Time.local(Time.addDays(Time.startOfDay(), it)).date } ?: d.estimatedAt?.let { Time.local(it).date },
                            { etaCalendar = false }, future = true, min = today) { day -> etaDays = (day.toEpochDays() - today.toEpochDays()).toInt(); etaCalendar = false }
                    }
                    val eta = etaDays?.let { Time.addDays(Time.startOfDay(), it) } ?: d.estimatedAt
                    eta?.let { Text("${Time.weekday(it).replaceFirstChar { c -> c.uppercase() }} ${Time.longDate(it)}", fontSize = 13.sp, color = AppTheme.extra.muted) }
                    SectionTitle("Técnico")
                    Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.vitrinapos.ui.components.FlatFilterChip(selected = d.technician.isBlank(), onClick = { d = d.copy(technician = "") }, label = { Text("Sin asignar") }, shape = RoundedCornerShape(10.dp))
                        techs.forEach { u -> com.vitrinapos.ui.components.FlatFilterChip(selected = d.technician == u.name, onClick = { d = d.copy(technician = u.name) }, label = { Text(u.name) }, shape = RoundedCornerShape(10.dp)) }
                        // Al editar: el técnico que ya no trabaja (o no está en la lista) sigue saliendo elegido.
                        if (techs.isNotEmpty() && d.technician.isNotBlank() && techs.none { it.name == d.technician }) {
                            val inactive = users.any { it.name == d.technician && it.active != 1L }
                            com.vitrinapos.ui.components.FlatFilterChip(
                                selected = true, onClick = {},
                                label = { Text(d.technician + if (inactive) " (inactivo)" else "") }, shape = RoundedCornerShape(10.dp),
                            )
                        }
                    }
                    if (techs.isEmpty()) TextInput(d.technician, { d = d.copy(technician = it) }, "Nombre del técnico (opcional)")
                    val wText = warrantyText ?: (if (d.warrantyDays > 0) d.warrantyDays.toString() else "")
                    TextInput(
                        wText, { t -> val v = t.filter(Char::isDigit).take(3); warrantyText = v; d = d.copy(warrantyDays = v.toIntOrNull() ?: 0) },
                        "Garantía de la reparación (días)", keyboard = KeyboardType.Number, placeholder = "Vacío = sin garantía",
                        hint = if (wText.isEmpty() || d.warrantyDays == 0) "Sin garantía" else null, hintColor = AppTheme.extra.muted,
                    )

                    if (!wideReceive) summary()
                    if (editId == null) {
                        SectionTitle("Al recibir, imprimir")
                        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth().clickable { printLabel = !printLabel }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Etiqueta para el equipo", fontWeight = FontWeight.SemiBold)
                                    Text(if (s.labelPrinterId.isNotBlank()) s.labelPrinterName else "Sin etiquetadora: se crea un PDF", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Switch(printLabel, { printLabel = it })
                            }
                            Divider()
                            Row(Modifier.fillMaxWidth().clickable { printReceipt = !printReceipt }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Comprobante para el cliente", fontWeight = FontWeight.SemiBold)
                                    Text(if (s.printerId.isNotBlank()) "En ${s.printerName}" else "Elige la impresora de tickets en Configuración", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                                Switch(printReceipt, { printReceipt = it }, enabled = s.printerId.isNotBlank())
                            }
                        }
                    }
                }
            }
        }
        }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Button(
                onClick = {
                    showErrors = true
                    when (step) {
                        0 -> if (step1Ok) { step = 1; showErrors = false }
                        1 -> if (step2Ok) { step = 2; showErrors = false }
                        else -> if (step1Ok && step2Ok) save()
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(16.dp).height(54.dp), shape = RoundedCornerShape(16.dp),
                colors = if (step == 2) ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta) else ButtonDefaults.buttonColors(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = AppTheme.extra.onCta)
                else Text(
                    when {
                        step < 2 -> "Siguiente"
                        editId != null -> "Guardar cambios"
                        printLabel || printReceipt -> "Recibir e imprimir"
                        else -> "Recibir equipo"
                    },
                    fontWeight = FontWeight.Bold, fontSize = 16.sp,
                )
            }
        }
    }
    if (pickClient) {
        ClientPickerDialog(clients, onPick = { c ->
            pickClient = false
            if (c != null) { d = d.copy(clientId = c.id, clientName = c.name, clientPhone = phoneInput(c.phone), clientEmail = c.email); fixName = false }
        }, onNew = { pickClient = false }, onDismiss = { pickClient = false })
    }
    askName?.let { before ->
        SameClientDialog(
            before = pickedClient?.name ?: before, after = d.clientName.trim(),
            onFix = { fixName = true; askName = null },
            // Otra persona: se registra como cliente nuevo, sin el teléfono ni el correo del otro.
            onNew = { d = d.copy(clientId = null, clientPhone = "", clientEmail = ""); fixName = false; askName = null },
            onDismiss = { d = d.copy(clientName = pickedClient?.name ?: before); askName = null },
        )
    }
    if (openCashAsk) OpenCashDialog(onDismiss = { openCashAsk = false }, onOpened = { openCashAsk = false })
    historyOf?.let { h -> DeviceHistoryDialog(h) { historyOf = null } }
}

/** El teléfono para el campo: solo los números (si el guardado trae algo raro, como dos números, queda como está). */
private fun phoneInput(stored: String): String =
    com.vitrinapos.data.Phones.digits(stored).takeIf { it.length <= 15 && stored.none(Char::isLetter) } ?: stored

/** Patrón de desbloqueo: se tocan los puntos en orden (1 a 9). */
@Composable
private fun PatternInput(value: String, onChange: (String) -> Unit) {
    val seq = value.split('-').mapNotNull { it.toIntOrNull() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            (0 until 3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    (1..3).forEach { col ->
                        val n = row * 3 + col
                        val idx = seq.indexOf(n)
                        Box(
                            Modifier.size(44.dp).clip(CircleShape)
                                .background(if (idx >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                                .clickable(enabled = idx < 0) { onChange((seq + n).joinToString("-")) },
                            contentAlignment = Alignment.Center,
                        ) { if (idx >= 0) Text("${idx + 1}", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text("Toca los puntos en el orden del patrón.", fontSize = 13.sp, color = AppTheme.extra.muted)
            if (seq.isNotEmpty()) TextButton(onClick = { onChange("") }) { Text("Borrar patrón") }
        }
    }
}

// ================= Orden =================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepairDetailScreen(id: Long) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val repairs by app.repo.repairs.collectAsState()
    val r = repairs.firstOrNull { it.id == id }
    val measurer = rememberTextMeasurer()
    // El historial se vuelve a leer cuando cambia la orden o llega algo nuevo a su historial (una novedad no cambia la orden).
    val openEvents by app.repo.repairOpenEvents.collectAsState()
    val lastEvent = openEvents.lastOrNull { it.repairId == id }?.id
    val events by produceState(emptyList<com.vitrinapos.db.RepairEvent>(), r, lastEvent) { value = app.repo.repairEvents(id) }
    // Reingreso (70): todas las órdenes del mismo equipo (por los reingresos y por el IMEI) y "¿Por qué vuelve?".
    val history = remember(r, repairs) { r?.let { com.vitrinapos.data.RepairReturns.deviceHistory(it, repairs) }.orEmpty() }
    var reentry by remember { mutableStateOf(ReentryPreview.openFor == id) }
    var changeStatus by remember { mutableStateOf(false) }
    var showUnlock by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf(false) }
    var whatsapp by remember { mutableStateOf(false) }
    var addPhone by remember { mutableStateOf(false) }
    var editNote by remember { mutableStateOf(false) }
    var addDeposit by remember { mutableStateOf(false) }
    // Fotos en grande, diagnóstico del técnico, presupuesto aprobado y "¿Le aviso por WhatsApp?" al marcar listo (73).
    var viewer by remember { mutableStateOf<Int?>(PhotoViewerPreview.index.takeIf { PhotoViewerPreview.openFor == id }) }
    var editDiagnosis by remember { mutableStateOf(false) }
    var approval by remember { mutableStateOf(false) }
    var readyPrompt by remember { mutableStateOf(ReadyPromptPreview.openFor == id) }
    // Novedad al cliente: el mensaje que ve en la página de su orden.
    var sendNews by remember { mutableStateOf(RepairNewsPreview.openFor == id) }
    val deposits = rememberRepairDeposits(r)
    val deliveryTicket by produceState<Ticket?>(null, r?.saleId, r?.status) {
        val sid = r?.saleId
        value = if (r != null && sid != null && RepairStatus.isClosed(r.status)) {
            // Cobrada junto con otros equipos (85): el ticket de todos, por equipo.
            val shared = app.repo.repairsOfSale(sid)
            if (shared.size >= 2) app.deliveryTicketOf(sid, shared)
            else app.repo.saleById(sid)?.let { Ticket.forSale(s, it, app.repo.saleItems(sid), repair = r, ecf = app.repo.ecfForSale(sid).mainEcf(), branch = app.repo.branchById(it.branchId)) }
        } else null
    }
    // Piezas y servicios de la orden (65).
    val allLines by app.repo.repairLines.collectAsState()
    val products by app.repo.products.collectAsState()
    if (r == null) {
        Column { ScreenHeader("Orden", onBack = { app.back() }) }
        return
    }
    val late = r.daysLate()
    val sym = s.currencySymbol
    val lines = allLines.filter { it.repairId == r.id }
    val charge = com.vitrinapos.data.RepairCharge.of(r.estimate, r.labor, lines)
    val due = r.due(charge.dueTotal.takeIf { RepairStatus.kind(r.status) != StatusKind.NOT_REPAIRED })
    // "Listo hace N días" desde que se marcó listo (un abono o una foto no lo reinician).
    val readyDays = r.daysReady(com.vitrinapos.data.RepairInfo.readySince(events, r.status))
    val abandoned = s.repairAbandonDays > 0 && readyDays >= s.repairAbandonDays
    val canWorkshop = app.can(com.vitrinapos.data.Permission.WORKSHOP)
    /** Cambia el estado y, si quedó listo y el cliente tiene teléfono, pregunta si se le avisa por WhatsApp. */
    fun changeTo(st: String, note: String = "") {
        scope.launch {
            app.repo.setRepairStatus(r.id, st, note)
            app.toast("${r.code}: ${RepairStatus.label(st)}")
            if (RepairStatus.kind(st) == StatusKind.READY && RepairStatus.kind(r.status) != StatusKind.READY && canWhatsApp(r, s.whatsappCountry)) readyPrompt = true
        }
    }

    // Celular: una columna. Computadora: el equipo, lo que debe pagar y en qué va a la izquierda; el dinero, los
    // botones y el historial a la derecha.
    val historyCard: @Composable () -> Unit = { if (history.size >= 2) DeviceHistoryCard(r.id, history) }
    // Entregado: lo cobrado, la garantía y "Reingresar". En el celular va justo debajo del equipo (con su historial).
    val closedCard: @Composable () -> Unit = {
        if (RepairStatus.isClosed(r.status)) AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
            r.deliveredAt?.let { KeyValue("Entregado", "${Time.shortDate(it)} · ${Time.time(it)}") }
            KeyValue("Total cobrado", Money.format(r.total, sym), strong = true)
            val until = r.warrantyUntil
            if (until != null) {
                val active = Time.now() <= until
                KeyValue("Garantía hasta", Time.longDate(until) + if (active) " · vigente" else " · vencida", valueColor = if (active) AppTheme.extra.ok else AppTheme.extra.danger)
            } else Text("Entregado sin garantía", fontSize = 13.sp, color = AppTheme.extra.muted)
            // Reingresar (por garantía, para otro arreglo o solo revisión): en toda orden entregada, también sin reparar.
            if (app.can(com.vitrinapos.data.Permission.WORKSHOP)) {
                Spacer(Modifier.height(10.dp))
                ReentryButton { reentry = true }
            }
            r.saleId?.let { sid -> TextButton(onClick = { app.open(Screen.SaleDetail(sid)) }) { Text("Ver la venta") } }
        }
    }
    val left: @Composable (Boolean) -> Unit = { wide ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(deviceIcon(r.deviceType), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.deviceName + if (r.color.isNotBlank()) " · ${r.color}" else "", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    // El IMEI o la serie con su icono de copiar y, si es un IMEI, "Consultar" (páginas gratis con el IMEI ya copiado).
                    // En el celular, si no cabe todo en una línea, "Consultar" baja a la siguiente (el número no se parte).
                    if (r.serial.isNotBlank()) FlowRow {
                        val isImei = r.deviceType == DeviceTypes.PHONE
                        CopyableText("${if (isImei) "IMEI" else "Serie"}\u00A0${r.serial.trim()}", if (isImei) "IMEI copiado" else "Serie copiada",
                            Modifier.align(Alignment.CenterVertically), text = r.serial.trim())
                        if (ImeiLookup.canLookUp(r.deviceType, r.serial)) ImeiLookupButton(r.serial, r.brand, r.model, Modifier.align(Alignment.CenterVertically))
                    }
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        RepairStatusPill(r.status)
                        if (late > 0) Pill("Atrasado $late ${if (late == 1) "día" else "días"}", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                        if (abandoned) Pill("Abandonado · $readyDays días", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                        ReturnChip(r.returnKind)
                        VisitPill(history.size - history.indexOfFirst { it.id == r.id })
                        // "⏳ 3 días sin novedad · Enviar": abre la ventana de la novedad.
                        if (canWorkshop) com.vitrinapos.data.RepairNews.staleDays(r, events, s.repairNewsDays)?.let { d -> RepairNewsChip(d) { sendNews = true } }
                    }
                }
            }
            // La nota de la orden: se cambia siempre (también entregada) y cada cambio queda en el historial.
            val canNote = app.can(com.vitrinapos.data.Permission.WORKSHOP)
            if (r.notes.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                RepairNoteBox(r.notes, onChange = if (canNote) ({ editNote = true }) else null)
            } else if (canNote) {
                Text(
                    "+ Agregar nota", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { editNote = true }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("agregar-nota"),
                )
            }
            // El diagnóstico del técnico: solo lo ve el taller (no sale en el recibo, la venta, la página del cliente ni el WhatsApp).
            if (r.diagnosis.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                RepairDiagnosisBox(r.diagnosis, onChange = if (canNote) ({ editDiagnosis = true }) else null)
            } else if (canNote) {
                Text(
                    "+ Agregar diagnóstico (solo el taller)", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(8.dp)).clickable { editDiagnosis = true }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("agregar-diagnostico"),
                )
            }
        }
        if (!wide) { closedCard(); historyCard() }
        RepairDueCard(due, sym, fromLines = charge.dueTotal != null)
        StatusTrack(r.status)
        if (RepairStatus.isReady(r.status)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { app.startDelivery(r) },
                    modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
                ) { Text("Entregar y cobrar", fontWeight = FontWeight.Bold, maxLines = 1) }
                OutlinedButton(onClick = { changeStatus = true }, modifier = Modifier.height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Otro estado") }
            }
        } else if (!RepairStatus.isClosed(r.status)) {
            val next = RepairStatus.next(r.status)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (next != null) Button(
                    onClick = { changeTo(next) },
                    modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Pasar a: ${RepairStatus.short(next)}", fontWeight = FontWeight.Bold, maxLines = 1) }
                OutlinedButton(onClick = { changeStatus = true }, modifier = Modifier.height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Otro estado") }
            }
        }
        // Novedad al cliente: mientras el equipo sigue en el taller (sale en la página de su orden).
        if (!RepairStatus.isClosed(r.status) && canWorkshop) RepairNewsButton { sendNews = true }
        // Las fotos: se agregan en cualquier momento (también entregada) y se ven en grande.
        RepairPhotosCard(r) { viewer = it }

        if (!RepairStatus.isClosed(r.status) || lines.isNotEmpty()) RepairLinesCard(r, lines, products, deposits)

        AppCard(onClick = r.clientId?.let { cid -> { app.open(Screen.ClientDetail(cid)) } }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.clientName, fontWeight = FontWeight.SemiBold)
                    // El teléfono y el correo, cada uno en su línea con su icono de copiar (copiar no abre el cliente).
                    val phone = r.clientPhone.takeIf { it.isNotBlank() }?.let { Phones.display(it, s.whatsappCountry) }
                    val email = r.clientEmail.trim().takeIf { it.isNotBlank() }
                    val contact = listOfNotNull(phone, email)
                    if (phone != null) CopyableText(phone, "Teléfono copiado")
                    // Un correo largo, si no cabe, baja después de la @ (no a mitad de palabra); se copia tal cual.
                    if (email != null) CopyableText(email.replace("@", "@\u200B"), "Correo copiado", text = email)
                    // Sin teléfono no se le puede avisar: aviso suave; al tocarlo se agrega el número.
                    if (r.clientPhone.isBlank() && !RepairStatus.isClosed(r.status)) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "⚠ Sin teléfono · agrégalo para avisarle", color = AppTheme.extra.warn, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.warnSoft)
                                .clickable(enabled = app.can(com.vitrinapos.data.Permission.WORKSHOP)) { addPhone = true }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    } else if (contact.isEmpty()) Text("Sin contacto", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                FilledTonalButton(onClick = { whatsapp = true }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Chat, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("WhatsApp")
                }
            }
        }

        if (wide) historyCard()

        AppCard(Modifier.fillMaxWidth()) {
            Text("Falla", fontSize = 12.sp, color = AppTheme.extra.muted)
            Text(r.problem, fontWeight = FontWeight.SemiBold)
            val arrival = Ticket.repairConditionLines(r.conditionText, r.accessories)
            if (arrival.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Cómo llegó", fontSize = 12.sp, color = AppTheme.extra.muted)
                arrival.forEach { line ->
                    Text(line, fontSize = 14.sp, color = if (line.startsWith("Llega con daño:")) AppTheme.extra.danger else Color.Unspecified)
                }
            }
            if (r.unlockType != UnlockTypes.NONE && r.unlockCode.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${UnlockTypes.label(r.unlockType)}: ${if (showUnlock) r.unlockCode else "••••"}", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        showUnlock = !showUnlock
                        if (showUnlock) scope.launch { app.repo.logEvent("Vio la clave de un equipo", "${r.code} · ${listOf(r.brand, r.model).filter { it.isNotBlank() }.joinToString(" ")}") }
                    }) { Icon(Icons.Rounded.Visibility, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(if (showUnlock) "Ocultar" else "Ver") }
                }
            }
        }
    }
    val right: @Composable (Boolean) -> Unit = { wide ->
        if (wide) closedCard()
        AppCard {
            // "Marcar aprobado" al lado del presupuesto mientras el equipo está en el taller (queda en el historial).
            if (r.estimate > 0 && r.approvedAt == null && RepairStatus.isPending(r.status) && canWorkshop) Row(verticalAlignment = Alignment.CenterVertically) {
                KeyValue("Presupuesto", Money.format(r.estimate, sym), Modifier.weight(1f))
                TextButton(onClick = { approval = true }, modifier = Modifier.testTag("marcar-aprobado")) { Text("✓ Marcar aprobado") }
            } else if (r.estimate > 0) KeyValue("Presupuesto", Money.format(r.estimate, sym))
            if (r.diagnosisFee > 0 && !RepairStatus.isClosed(r.status)) KeyValue("Diagnóstico", Money.format(r.diagnosisFee, sym))
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeyValue(if (r.deposit > 0) depositLine(deposits, "Abonado") else "Abonado", Money.format(r.deposit, sym), Modifier.weight(1f))
                // Un abono más (también el que ya estaba en la caja), mientras el equipo sigue en el taller.
                if (!RepairStatus.isClosed(r.status) && app.can(com.vitrinapos.data.Permission.WORKSHOP))
                    TextButton(onClick = { addDeposit = true }, modifier = Modifier.testTag("agregar-abono")) { Text("+ Abono") }
            }
            RepairApprovedRow(r, onChange = if (canWorkshop) ({ approval = true }) else null)
            r.estimatedAt?.let { EtaRow(it, RepairStatus.isPending(r.status)) }
            if (r.technician.isNotBlank()) KeyValue("Técnico", r.technician)
            if (r.receivedBy.isNotBlank()) KeyValue("Recibió", r.receivedBy)
            KeyValue("Garantía", if (r.warrantyDays > 0) "${r.warrantyDays} días" else "Sin garantía")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { app.printRepairLabel(r, measurer) } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Etiqueta")
            }
            OutlinedButton(onClick = { receipt = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Icon(Icons.Rounded.Receipt, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Recibo")
            }
            OutlinedButton(
                onClick = { app.platform.shareText((deliveryTicket ?: app.repairReceipt(r)).preview(), "${r.code} · ${r.clientName}") },
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Compartir") }
        }

        SectionTitle("Historial")
        RepairHistoryCard(events, photos = r.photoList.size)
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(r.code, subtitle = "Recibido ${Time.relativeDay(r.createdAt).lowercase()} · ${Time.time(r.createdAt)}", onBack = { app.back() }) {
            if (!RepairStatus.isClosed(r.status)) IconButton(onClick = { app.open(Screen.RepairReceive(r.id)) }) { Icon(Icons.Rounded.Edit, "Editar") }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(
                Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (wide) Row(Modifier.widthIn(max = 1180.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { left(true) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { right(true) }
                } else Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { left(false); right(false) }
            }
        }
    }
    if (whatsapp) WhatsAppDialog(r) { whatsapp = false }
    if (reentry) ReentryDialog(r, onDismiss = { reentry = false }) { kind ->
        reentry = false
        app.open(Screen.RepairReceive(reentryOf = r.id, returnKind = kind))
    }
    if (addPhone) AddPhoneDialog(r) { addPhone = false }
    if (editNote) RepairNoteDialog(r) { editNote = false }
    if (addDeposit) AddRepairDepositDialog(r, due.amount.takeIf { due.kind == RepairDue.Kind.OWES }) { addDeposit = false }
    if (changeStatus) StatusDialog(r.status, onDismiss = { changeStatus = false }) { st, note ->
        changeStatus = false
        changeTo(st, note)
    }
    viewer?.let { start ->
        PhotoViewer(
            r.photoList, start, onDismiss = { viewer = null; PhotoViewerPreview.openFor = null },
            subtitle = "${r.code} · recibido ${Time.relativeDay(r.createdAt).lowercase()} ${Time.time(r.createdAt)}", fileBase = r.code,
            onRemove = if (canWorkshop) ({ ph -> scope.launch { runCatching { app.repo.setRepairPhotos(r.id, (app.repo.repairById(r.id)?.photoList ?: r.photoList) - ph) }
                .onSuccess { app.toast("Foto quitada") }.onFailure { app.toast(it.message ?: "No se pudo quitar la foto") } } }) else null,
        )
    }
    if (editDiagnosis) RepairDiagnosisDialog(r) { editDiagnosis = false }
    if (approval) RepairApprovalDialog(r) { approval = false }
    if (readyPrompt) ReadyWhatsAppDialog(r) { readyPrompt = false; ReadyPromptPreview.openFor = null }
    if (sendNews) RepairNewsSheet(r, onDismiss = { sendNews = false; RepairNewsPreview.openFor = null })
    if (receipt) {
        TicketPreviewDialog(
            if (deliveryTicket != null) "Entrega ${r.code}" else "Comprobante ${r.code}",
            deliveryTicket ?: app.repairReceipt(r), rememberTicketLogo(s), onDismiss = { receipt = false },
            confirmButton = { TextButton(onClick = { receipt = false; deliveryTicket?.let { app.print(it) } ?: app.printRepairReceipt(r) }) { Icon(Icons.Rounded.Print, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Imprimir") } },
            dismissButton = { TextButton(onClick = { receipt = false }) { Text("Cerrar") } },
        )
    }
}

/**
 * "Debe pagar al retirar": grande y en naranja, lo que el cliente paga cuando retira el equipo; debajo, en pequeño, de
 * dónde sale y lo del diagnóstico si no se repara. Ya pagó todo: en verde. Entregado: lo que pagó, en gris.
 */
@Composable
fun RepairDueCard(due: RepairDue, sym: String, fromLines: Boolean = false) {
    val ex = AppTheme.extra
    val muted = ex.muted
    if (due.kind == RepairDue.Kind.DELIVERED) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Text("Entregado · pagó ${Money.format(due.amount, sym)}", fontWeight = FontWeight.SemiBold, color = muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
        return
    }
    val paid = due.kind == RepairDue.Kind.PAID
    val noEstimate = due.kind == RepairDue.Kind.NO_ESTIMATE
    val accent = when { paid -> ex.ok; noEstimate -> muted; else -> ex.cta }
    Surface(
        shape = RoundedCornerShape(16.dp), color = if (noEstimate) MaterialTheme.colorScheme.surface else accent.copy(alpha = 0.18f),
        border = BorderStroke(1.5.dp, if (noEstimate) ex.line else accent.copy(alpha = 0.75f)), modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(if (paid) "PAGADO" else "DEBE PAGAR AL RETIRAR", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
            Text(
                when { paid -> "Ya pagó todo"; noEstimate -> "Falta el presupuesto"; else -> Money.format(due.amount, sym) },
                fontWeight = FontWeight.Bold, fontSize = if (noEstimate) 20.sp else 30.sp, color = if (paid) ex.ok else MaterialTheme.colorScheme.onSurface,
            )
            val from = when (due.kind) {
                RepairDue.Kind.NOT_REPAIRED -> "No se reparó: diagnóstico ${Money.format(due.price, sym)} − abonado ${Money.format(due.deposit, sym)}"
                RepairDue.Kind.NO_ESTIMATE -> if (due.deposit > 0) "Abonado ${Money.format(due.deposit, sym)}" else null
                else -> (if (fromLines) "Piezas, servicios y mano de obra" else "Presupuesto") + " ${Money.format(due.price, sym)} − abonado ${Money.format(due.deposit, sym)}"
            }
            from?.let { Text(it, fontSize = 13.sp, color = muted) }
            if (due.diagnosisFee > 0 && due.kind != RepairDue.Kind.NOT_REPAIRED) Text("Si no se repara, solo el diagnóstico: ${Money.format(due.diagnosisFee, sym)}", fontSize = 13.sp, color = muted)
        }
    }
}

/** "Entrega estimada  22 dic · en 6 días" (en amarillo), o "atrasado 2 días" en rojo. Ya listo o entregado: solo la fecha. */
@Composable
private fun EtaRow(at: Long, pending: Boolean) {
    val eta = if (pending) Eta.of(at) else null
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Entrega estimada", color = AppTheme.extra.muted, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(Time.shortDate(at))
                if (eta != null) {
                    append(" · ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = if (eta.late) AppTheme.extra.danger else AppTheme.extra.warn))
                    append(eta.text); pop()
                }
            },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

/** Agregar el teléfono que le falta a la orden (y a la ficha del cliente si no tiene), para poder avisarle. */
@Composable
private fun AddPhoneDialog(r: RepairOrder, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var phone by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val hint = Phones.hint(phone, s.whatsappCountry, withLink = app.graph.inCloud && s.repairOnline)
    val tone = if (phone.isEmpty()) null else hintColor(hint.tone)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Teléfono de ${r.clientName}") },
        text = {
            TextInput(
                phone, { phone = it.filter(Char::isDigit).take(15) }, "Teléfono", keyboard = KeyboardType.Phone, visual = PhoneDashes,
                placeholder = "809-555-1234", hint = hint.text.takeIf { tone != null }, hintColor = tone ?: Color.Unspecified, accent = tone,
            )
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = phone.isNotEmpty() && !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        app.repo.saveRepair(r.toDraft().copy(clientPhone = phone))
                        r.clientId?.let { app.repo.clientById(it) }?.takeIf { it.phone.isBlank() }?.let { c ->
                            app.repo.saveClient(c.id, c.name, phone, c.email, c.docId, c.address, c.notes, was = com.vitrinapos.data.ClientWas.of(c))
                        }
                        app.toast("Teléfono guardado")
                        onDismiss()
                    } finally { busy = false }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun StatusTrack(status: String) {
    // Recibido → (estado de trabajo actual) → Listo → Entregado. Se adapta a los estados que el negocio haya creado.
    val kind = RepairStatus.kind(status)
    val middle = if (RepairStatus.isPending(status) && status != RepairStatus.RECEIVED) RepairStatus.short(status) else "En proceso"
    val steps = listOf("Recibido", middle, RepairStatus.short(if (kind == StatusKind.NOT_REPAIRED) status else RepairStatus.READY), RepairStatus.short(RepairStatus.DELIVERED))
    val position = when {
        status == RepairStatus.RECEIVED -> 0
        RepairStatus.isPending(status) -> 1
        RepairStatus.isReady(status) -> 2
        else -> 3
    }
    val waiting = RepairStatus.isWaiting(status)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        steps.forEachIndexed { i, st ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val current = if (waiting) AppTheme.extra.warn else if (kind == StatusKind.NOT_REPAIRED) AppTheme.extra.danger else AppTheme.extra.cta
                Box(
                    Modifier.size(16.dp).clip(CircleShape).background(
                        when {
                            i < position -> MaterialTheme.colorScheme.primary
                            i == position -> current
                            else -> AppTheme.extra.line
                        },
                    ),
                )
                Spacer(Modifier.height(4.dp))
                Text(st, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (i == position) current else AppTheme.extra.muted, fontWeight = if (i == position) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun StatusDialog(current: String, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var st by remember { mutableStateOf(current) }
    var note by remember { mutableStateOf("") }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cambiar estado") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState())) {
                // "Entregado" solo se pone con el botón "Entregar y cobrar".
                RepairStatus.all.filter { !RepairStatus.isClosed(it) }.forEach { s ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { st = s }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(st == s, { st = s })
                        Text(RepairStatus.label(s))
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextInput(note, { note = it }, "Nota (opcional)", singleLine = false)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave(st, note) }, enabled = st != current || note.isNotBlank()) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
