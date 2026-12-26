@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.FiadoDevice
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Signature
import com.vitrinapos.data.Time
import com.vitrinapos.data.createFiado
import com.vitrinapos.data.fiadoDeviceBySerial
import com.vitrinapos.data.fiadoDevices
import com.vitrinapos.data.fiadoHistory
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.CalendarCell
import com.vitrinapos.ui.components.DatePickerField
import com.vitrinapos.ui.components.DeviceThumb
import com.vitrinapos.ui.components.FactBox
import com.vitrinapos.ui.components.FiadoColors
import com.vitrinapos.ui.components.FiadoPanel
import com.vitrinapos.ui.components.LockCard
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.OptionCard
import com.vitrinapos.ui.components.StepBar
import com.vitrinapos.ui.components.Stepper
import com.vitrinapos.ui.components.SummaryLine
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.darkSummary
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Fiados de equipos: nuevo fiado en 4 pasos (Cliente → Equipo → Cuotas → Contrato) =================
// En el celular, un paso por pantalla con la raya de avance; en la computadora, los pasos arriba y el resumen oscuro siempre
// a la vista (maqueta aprobada). Al terminar: la venta a crédito del equipo, el inicial a la caja y el contrato firmado.

/** Lo que se va llenando en los 4 pasos. */
data class FiadoDraft(
    val clientId: Long? = null, val name: String = "", val phone: String = "", val email: String = "", val doc: String = "",
    val refName: String = "", val refPhone: String = "", val front: String = "", val back: String = "", val face: String = "",
    val productId: Long? = null, val device: String = "", val serialized: Boolean = false, val serial: String = "",
    val price: Long? = null, val down: Long? = null, val downMethod: String = PaymentMethods.CASH,
    val freq: String = Fiados.WEEKLY, val day: Int = 5, val count: Int = 12, val rate: String = "10", val lateFee: Long = 5_000, val grace: Int = 1,
    val first: String = "", val signClient: String = "", val signSeller: String = "",
    /** WhatsApp automático: "Acepta recibir avisos por WhatsApp" (queda en el cliente). */
    val waOptIn: Boolean = false,
    /** Mejoras (90): los productos de más, el vendedor y quién permitió fiar fuera de las reglas (PIN o carnet). */
    val extras: List<FiadoExtraLine> = emptyList(),
    val sellerId: Long? = null, val sellerName: String = "",
    val authorizedBy: String = "",
)

/** Un producto de más en el fiado nuevo (accesorio del inventario, sin IMEI). */
data class FiadoExtraLine(val productId: Long, val name: String, val qty: Double, val price: Long) {
    val amount get() = Math.round(qty * price)
}

/** Lo de todos los productos de más. */
val FiadoDraft.extrasTotal get() = extras.sumOf { it.amount }

/** Para las capturas y las pruebas: el paso en que abre y lo que trae escrito. */
object FiadoNewPreview {
    var step: Int? = null
    var draft: FiadoDraft? = null
    fun reset() { step = null; draft = null }
}

private val STEPS = listOf("Cliente", "Equipo", "Cuotas", "Contrato")

@Composable
fun FiadoNewScreen(productId: Long? = null) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    val today = Time.local(Time.now()).date
    var step by remember { mutableIntStateOf(FiadoNewPreview.step ?: 0) }
    var d by remember {
        val c = conf.cfg
        val day = if (c.freq == Fiados.WEEKLY) c.weekday else if (c.freq == Fiados.MONTHLY) c.monthDay.takeIf { it > 0 } ?: today.dayOfMonth.coerceAtMost(28) else 0
        mutableStateOf(FiadoNewPreview.draft ?: FiadoDraft(freq = c.freq, day = day, count = c.counts.getOrElse(1) { c.counts.first() }, rate = Debts.pct(c.rate).removeSuffix(" %"),
            lateFee = c.lateFee, grace = c.graceDays, first = DatePick.format(Fiados.firstDue(today, c.freq, day))))
    }
    var busy by remember { mutableStateOf(false) }
    val devices by produceState(emptyList<FiadoDevice>()) { value = app.repo.fiadoDevices() }
    // Desde la ficha de un producto: el equipo ya elegido.
    androidx.compose.runtime.LaunchedEffect(productId, devices) {
        if (productId != null && d.productId == null) devices.firstOrNull { it.product.id == productId }?.let { dv -> d = d.withDevice(dv, dv.serials.firstOrNull().orEmpty()) }
    }
    val rate = d.rate.replace(',', '.').toDoubleOrNull() ?: -1.0
    val plan = Fiados.plan((d.price ?: 0) + d.extrasTotal, d.down ?: 0, rate, d.count, d.freq, d.day, DatePick.parse(d.first))
    // Revisar al cliente (90): su historial con el negocio; "No fiar" no deja seguir sin el permiso del dueño.
    val history by produceState<Fiados.History?>(null, d.clientId, d.phone.filter(Char::isDigit).takeLast(10), conf.cfg.checkClient) {
        value = if (!conf.cfg.checkClient || (d.clientId == null && d.phone.count { it.isDigit() } < 7)) null else app.repo.fiadoHistory(d.clientId, d.phone)
    }
    val blockedClient = history?.risk == Fiados.Risk.NO && d.authorizedBy.isBlank()
    // La regla del tipo de equipo: inicial mínima y cuotas máximas (sin permiso del dueño).
    val rule = Fiados.ruleFor(conf.cfg.rules, d.device, d.price ?: 0)
    val ruleProblem = Fiados.ruleProblem(rule, (d.price ?: 0) + d.extrasTotal, d.down ?: 0, d.count, sym)
    val blockedRule = ruleProblem != null && d.authorizedBy.isBlank()
    var authorizing by remember { mutableStateOf(false) }
    val ok = listOf(
        d.name.isNotBlank() && d.phone.count { it.isDigit() } >= 7 && !blockedClient,
        d.productId != null && (!d.serialized || d.serial.isNotBlank()),
        plan.error == null && !blockedRule,
        true,
    )
    val blockHint = when {
        step == 0 && blockedClient -> "No fiar: pide permiso al dueño"
        step == 2 && blockedRule && plan.error == null -> "Sube la inicial o pide permiso al dueño"
        else -> null
    }
    if (authorizing) com.vitrinapos.ui.components.AdminAuthDialog("Fiar fuera de las reglas",
        if (step == 0) "${d.name.ifBlank { "Este cliente" }} está marcado \"No fiar\"." else (ruleProblem ?: "Fuera de la regla del equipo") + ".",
        com.vitrinapos.data.AuthAction.FIADO_RULES, "${d.name} · ${d.device}".trim(' ', '·'),
        onAuthorized = { who -> authorizing = false; d = d.copy(authorizedBy = who.ifBlank { (app.repo.currentUser.value?.name ?: "Dueño") }) }, onDismiss = { authorizing = false })
    fun save() {
        if (busy) return
        busy = true
        val contract = contractText(app, d, plan)
        scope.launch {
            runCatching {
                app.repo.createFiado(Op.SaveFiado(
                    Op.FiadoClient(d.clientId, d.name.trim(), d.phone.trim(), d.email.trim(), d.doc.trim(), d.refName.trim(), d.refPhone.trim(), d.front, d.back, d.face, waOptIn = d.waOptIn),
                    d.productId!!, d.serial.trim(), d.price ?: 0, d.down ?: 0, d.downMethod, rate = rate, count = d.count, freq = d.freq, freqDay = d.day,
                    first = DatePick.parse(d.first)!!.toString(), lateFee = d.lateFee, graceDays = d.grace, contract = contract, signClient = d.signClient, signSeller = d.signSeller,
                    extras = d.extras.map { Op.FiadoExtra(it.productId, it.qty, it.price) }, sellerId = d.sellerId, sellerName = d.sellerName, authorizedBy = d.authorizedBy,
                ))
            }.onSuccess { id -> app.toast("Fiado listo: el equipo salió del inventario y el inicial entró a la caja"); app.replace(Screen.FiadoDetail(id)) }
                .onFailure { app.toast(it.message ?: "No se pudo guardar el fiado") }
            busy = false
        }
    }
    val next: () -> Unit = { if (step < 3) step++ else save() }
    val nextLabel = when (step) { 0 -> "Seguir: equipo →"; 1 -> "Seguir: cuotas →"; 2 -> "Seguir: contrato →"; else -> if (busy) "Guardando…" else "Guardar fiado" + if ((d.down ?: 0) > 0) " y cobrar inicial" else "" }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val phone = maxWidth < 600.dp
        val form: @Composable ColumnScope.() -> Unit = {
            FiadoPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
                when (step) {
                    0 -> ClientStep(d, history, onAuthorize = { authorizing = true }) { d = it }
                    1 -> DeviceStep(d, devices, sym, conf.cfg.commissionPct) { d = it }
                    2 -> CuotasStep(d, plan, conf.cfg.counts, sym, rule, ruleProblem, onAuthorize = { authorizing = true }) { d = it }
                    else -> ContractStep(d, plan, sym) { d = it }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            // Arriba: volver, el título y los pasos (en la computadora) o "1 de 4" y la raya (en el celular).
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 18.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (step > 0) step-- else app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                Column(Modifier.weight(1f)) {
                    Text("Nuevo fiado", fontWeight = FontWeight.Black, fontSize = if (phone) 19.sp else 22.sp)
                    if (!phone) Text("Paso ${step + 1} de 4", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                if (phone) Text("${step + 1} de 4", fontSize = 13.sp, color = AppTheme.extra.muted)
                else Stepper(STEPS, step, onPick = { step = it })
            }
            if (phone) StepBar(step + 1, 4, Modifier.padding(horizontal = 14.dp))
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = if (phone) 14.dp else 22.dp, vertical = 12.dp).padding(bottom = 20.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        form()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                            if (step > 0) OutlinedButton(onClick = { step-- }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(52.dp)) { Text("← Atrás", fontWeight = FontWeight.ExtraBold) }
                            Button(onClick = next, enabled = ok[step] && !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(52.dp).widthIn(min = 240.dp).testTag("seguir-fiado"),
                                colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text(nextLabel, fontWeight = FontWeight.Black, fontSize = 15.sp) }
                        }
                        blockHint?.let { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.align(Alignment.End).testTag("aviso-bloqueo")) }
                    }
                    Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { Summary(d, plan, sym) }
                } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    form()
                    if (step >= 2 && plan.error == null) Column(Modifier.fillMaxWidth().darkSummary()) { SummaryTop(d, plan, sym) }
                }
            }
            if (!wide) Surface(shadowElevation = 8.dp) {
                Column {
                    Button(onClick = next, enabled = ok[step] && !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(14.dp).height(54.dp).testTag("seguir-fiado"),
                        colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text(nextLabel, fontWeight = FontWeight.Black, fontSize = 15.sp) }
                    blockHint?.let { Text(it, fontSize = 12.5.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("aviso-bloqueo")) }
                }
            }
        }
    }
}

private fun FiadoDraft.withDevice(dv: FiadoDevice, serial: String) = copy(
    productId = dv.product.id, device = dv.product.name + (dv.product.variantName.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""),
    serialized = dv.product.serialized == 1L, serial = serial, price = price ?: dv.product.price,
    down = down ?: (dv.product.price * 20 / 100 / 100 * 100),
)

/** El resumen oscuro (computadora): la cuota, el calendario, financiado, interés, primera y última, total; el equipo y el bloqueo. */
@Composable
private fun Summary(d: FiadoDraft, plan: Fiados.Plan, sym: String) {
    Column(Modifier.fillMaxWidth().darkSummary().testTag("resumen-fiado")) {
        if (plan.error == null) SummaryTop(d, plan, sym)
        else {
            Text("Cuota", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
            Text("—", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text(if (d.productId == null) "Elige el equipo y cómo va a pagar" else plan.error.orEmpty(), color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
        }
    }
    if (d.productId != null) FiadoPanel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeviceThumb(Fiados.brandOf(d.device), width = 44.dp, height = 54.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(d.device, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(d.serial.takeIf { it.isNotBlank() }?.let { "IMEI ···${it.takeLast(8)}" }, d.name.takeIf { it.isNotBlank() }).joinToString(" · "),
                    fontSize = 12.sp, color = AppTheme.extra.muted)
                if (d.extras.isNotEmpty()) Text("+ " + d.extras.joinToString(", ") { it.name }, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
            }
        }
    }
    LockCard("Bloqueo automático (Fase 2)", "Se activa cuando conectemos Samsung Knox Guard.")
}

@Composable
private fun SummaryTop(d: FiadoDraft, plan: Fiados.Plan, sym: String) {
    Text("Cuota", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
    Text(Money.whole(plan.each, sym), color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black, modifier = Modifier.testTag("resumen-cuota"))
    Text("${Fiados.freqText(d.freq, d.day)} · ${plan.cuotas.size} cuotas" + if (plan.cuotas.lastOrNull()?.amount != plan.each) " (la última ${Money.whole(plan.cuotas.last().amount, sym)})" else "",
        color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        plan.cuotas.take(40).forEach { CalendarCell(it.n, it.n == 1) }
    }
    Spacer(Modifier.height(12.dp))
    SummaryLine("Financiado", Money.whole(plan.financed, sym))
    SummaryLine("Interés", Money.whole(plan.interest, sym))
    SummaryLine("Primera · última", "${plan.first?.let(DatePick::dayMonth)} · ${plan.last?.let(DatePick::dayMonth)}")
    SummaryLine("Total a pagar", Money.whole(plan.grand, sym), strong = true)
}

// ---------------- Paso 1: Cliente ----------------

@Composable
private fun ClientStep(d: FiadoDraft, history: Fiados.History?, onAuthorize: () -> Unit, onChange: (FiadoDraft) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val clients by app.repo.clients.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var slot by remember { mutableStateOf("") }
    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val name = app.repo.importImage(temp, "f")
            temp.delete()
            if (name != null) onChange(when (slot) { "front" -> d.copy(front = name); "back" -> d.copy(back = name); else -> d.copy(face = name) })
        }
    }
    Text("¿A quién le fías?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Spacer(Modifier.height(6.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextInput(d.name, { onChange(d.copy(name = it, clientId = null, authorizedBy = "")) }, "Cliente", Modifier.weight(1f).testTag("fiado-cliente"),
                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words)
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { picking = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(56.dp).padding(top = 6.dp)) { Text("👥 Elegir") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(d.phone, { onChange(d.copy(phone = it, authorizedBy = if (d.clientId == null) "" else d.authorizedBy)) }, "Teléfono (WhatsApp)", Modifier.weight(1f).testTag("fiado-telefono"), keyboard = KeyboardType.Phone)
            TextInput(d.doc, { onChange(d.copy(doc = it)) }, "Cédula", Modifier.weight(1f).testTag("fiado-cedula"), keyboard = KeyboardType.Number)
        }
        // Revisar al cliente (90): su historial con el negocio y la etiqueta; "No fiar" pide el permiso del dueño.
        history?.let { h ->
            com.vitrinapos.ui.components.RiskCard(h)
            if (h.risk == Fiados.Risk.NO) {
                if (d.authorizedBy.isBlank()) OutlinedButton(onClick = onAuthorize, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("permitir-fiar")) {
                    Text("🔑 Permitir con PIN o carnet del dueño", fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                } else Text("✓ Lo permitió ${d.authorizedBy}", color = FiadoColors.green, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.testTag("permitido"))
            }
        }
        // WhatsApp automático: solo a quien acepta le llegan los avisos solos (queda en el cliente, con la fecha).
        WaOptInBox(d.waOptIn) { onChange(d.copy(waOptIn = it)) }
        TextInput(d.email, { onChange(d.copy(email = it.trim())) }, "Correo (para los recordatorios y el recibo)", keyboard = KeyboardType.Email)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.5.dp, Color(0xFFC5CFCB), RoundedCornerShape(16.dp)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Triple("front", "🪪", d.front), Triple("back", "🪪", d.back), Triple("face", "🤳", d.face)).forEach { (k, icon, name) ->
                PhotoThumb(name, icon, Modifier.testTag("foto-$k")) { slot = k; if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }
            }
        }
        Text("Cédula de frente y reverso, y una foto del cliente", fontSize = 12.sp, color = AppTheme.extra.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(d.refName, { onChange(d.copy(refName = it)) }, "Referencia (nombre)", Modifier.weight(1f))
            TextInput(d.refPhone, { onChange(d.copy(refPhone = it)) }, "Su teléfono", Modifier.weight(1f), keyboard = KeyboardType.Phone)
        }
    }
    if (picking) com.vitrinapos.ui.components.ClientPickerDialog(clients.filter { it.archived == 0L }, onPick = { c ->
        picking = false
        if (c != null) onChange(d.copy(clientId = c.id, name = c.name, phone = c.phone.ifBlank { d.phone }, email = c.email.ifBlank { d.email }, doc = c.docId.ifBlank { d.doc },
            waOptIn = c.waOptIn == 1L, authorizedBy = ""))
    }, onNew = { picking = false }, onDismiss = { picking = false })
}

// ---------------- Paso 2: Equipo ----------------

@Composable
private fun DeviceStep(d: FiadoDraft, devices: List<FiadoDevice>, sym: String, commissionPct: Double, onChange: (FiadoDraft) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var imei by remember { mutableStateOf(d.serial) }
    var query by remember { mutableStateOf("") }
    var changing by remember { mutableStateOf(d.productId == null) }
    var adding by remember { mutableStateOf(false) }
    fun find(code: String) {
        imei = code.trim()
        scope.launch {
            val dv = app.repo.fiadoDeviceBySerial(code)
            if (dv == null) app.toast("Ese IMEI no está disponible en el inventario") else { onChange(d.withDevice(dv, dv.serials.first()).copy(price = dv.product.price)); changing = false }
        }
    }
    val scanner = rememberBarcodeScanner { find(it) }
    if (d.productId != null && !changing) {
        // "¿Qué se lleva?": el equipo con su IMEI, los productos de más (accesorios) y el total (maqueta aprobada).
        Text("¿Qué se lleva?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("linea-equipo"), verticalAlignment = Alignment.CenterVertically) {
            DeviceThumb(Fiados.brandOf(d.device), width = 44.dp, height = 54.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.device, fontWeight = FontWeight.ExtraBold)
                Text(if (d.serial.isNotBlank()) "IMEI ···${d.serial.takeLast(8)}" else "Sin IMEI (por existencia)", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Text(Money.whole(d.price ?: 0, sym), fontWeight = FontWeight.ExtraBold)
        }
        d.extras.forEachIndexed { i, x ->
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("linea-extra-$i"), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text(extraIcon(x.name), fontSize = 20.sp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(x.name, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("accesorio", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        Spacer(Modifier.width(8.dp))
                        Text("−", Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                            onChange(d.copy(extras = if (x.qty <= 1.0) d.extras.filterIndexed { k, _ -> k != i } else d.extras.mapIndexed { k, e -> if (k == i) e.copy(qty = e.qty - 1) else e }))
                        }.padding(horizontal = 8.dp).testTag("menos-extra-$i"), fontWeight = FontWeight.Black, color = FiadoColors.green)
                        Text("${x.qty.toInt()}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("+", Modifier.clip(RoundedCornerShape(6.dp)).clickable { onChange(d.copy(extras = d.extras.mapIndexed { k, e -> if (k == i) e.copy(qty = e.qty + 1) else e })) }
                            .padding(horizontal = 8.dp).testTag("mas-extra-$i"), fontWeight = FontWeight.Black, color = FiadoColors.green)
                    }
                }
                Text(Money.whole(x.amount, sym), fontWeight = FontWeight.ExtraBold)
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { adding = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(48.dp).testTag("agregar-producto")) {
            Text("+ Agregar otro producto", fontWeight = FontWeight.ExtraBold)
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Total", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Text(Money.whole((d.price ?: 0) + d.extrasTotal, sym), fontWeight = FontWeight.Black, fontSize = 18.sp, modifier = Modifier.testTag("total-productos"))
        }
        TextButton(onClick = { changing = true }) { Text("Cambiar el equipo", color = FiadoColors.green, fontWeight = FontWeight.Bold) }
        SellerPicker(d, commissionPct, onChange)
        if (adding) ExtraPicker(d, sym, onDismiss = { adding = false }) { p ->
            adding = false
            val i = d.extras.indexOfFirst { it.productId == p.id }
            onChange(d.copy(extras = if (i >= 0) d.extras.mapIndexed { k, e -> if (k == i) e.copy(qty = e.qty + 1) else e }
                else d.extras + FiadoExtraLine(p.id, p.name + (p.variantName.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""), 1.0, p.price)))
        }
        return
    }
    Text("¿Qué equipo se lleva?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text("Escanea o escribe el IMEI, o búscalo en el inventario. Sale del inventario como una venta.", fontSize = 13.sp, color = AppTheme.extra.muted)
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextInput(imei, { imei = it.filter { c -> c.isLetterOrDigit() } }, "IMEI", Modifier.weight(1f).testTag("fiado-imei"), keyboard = KeyboardType.Number)
        Spacer(Modifier.width(8.dp))
        Button(onClick = { find(imei) }, enabled = imei.length >= 4, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(56.dp).padding(top = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Buscar") }
        if (scanner != null) { Spacer(Modifier.width(6.dp)); OutlinedButton(onClick = scanner, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(56.dp).padding(top = 6.dp)) { Text("📷") } }
    }
    Spacer(Modifier.height(10.dp))
    val q = query.trim().lowercase()
    if (devices.size > 6) com.vitrinapos.ui.components.SearchBox(query, { query = it }, "Buscar en el inventario", Modifier.fillMaxWidth())
    val list = devices.filter { q.isEmpty() || it.product.name.lowercase().contains(q) || it.product.code.lowercase().contains(q) || it.serials.any { s -> s.contains(q) } }
    if (devices.isEmpty()) Text("No hay equipos disponibles en el inventario de esta sucursal.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
    list.take(12).forEach { dv ->
        val chosen = dv.product.id == d.productId
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, if (chosen) FiadoColors.green else AppTheme.extra.line, RoundedCornerShape(14.dp)).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dv.product.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(Money.whole(dv.product.price, sym), fontWeight = FontWeight.Bold)
            }
            if (dv.serials.isEmpty()) TextButton(onClick = { onChange(d.withDevice(dv, "").copy(price = dv.product.price)); changing = false }) { Text("Elegir este equipo", color = FiadoColors.green, fontWeight = FontWeight.Bold) }
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                dv.serials.take(8).forEach { sn ->
                    val on = chosen && sn == d.serial
                    Surface(onClick = { imei = sn; onChange(d.withDevice(dv, sn).copy(price = dv.product.price)); changing = false }, shape = RoundedCornerShape(10.dp),
                        color = if (on) FiadoColors.green else MaterialTheme.colorScheme.surfaceVariant) {
                        Text("···" + sn.takeLast(6), Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

/** El dibujito de un accesorio por su nombre (cargador, protector, forro, audífonos…). */
private fun extraIcon(name: String): String {
    val n = name.lowercase()
    return when {
        listOf("cargador", "cable", "adaptador").any { it in n } -> "🔌"
        listOf("protector", "mica", "cristal", "vidrio").any { it in n } -> "🛡️"
        listOf("forro", "funda", "case", "estuche").any { it in n } -> "📱"
        listOf("audífono", "audifono", "auricular", "airpods", "buds").any { it in n } -> "🎧"
        listOf("memoria", "micro sd", "usb").any { it in n } -> "💾"
        else -> "📦"
    }
}

/** El vendedor del fiado (su comisión sale al saldarse): de entrada quien lo está haciendo. Sin usuarios no sale. */
@Composable
private fun SellerPicker(d: FiadoDraft, pct: Double, onChange: (FiadoDraft) -> Unit) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val people = com.vitrinapos.data.Hr.loginUsers(users).filter { it.active == 1L }
    if (people.isEmpty()) return
    val me = app.repo.currentUser.value
    val chosen = people.firstOrNull { it.id == d.sellerId } ?: people.firstOrNull { it.id == me?.id } ?: people.first()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("vendedor")) {
        Text("Vendedor" + if (pct > 0) " (comisión ${Debts.pct(pct)} al saldarse)" else "", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(chosen.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (people.size > 1) com.vitrinapos.ui.components.PillSelect("Cambiar", people, { it.name }, "elegir-vendedor") { u -> onChange(d.copy(sellerId = u.id, sellerName = u.name)) }
        }
    }
}

/** "+ Agregar otro producto": los accesorios del inventario (sin IMEI, que no sean servicios). */
@Composable
private fun ExtraPicker(d: FiadoDraft, sym: String, onDismiss: () -> Unit, onPick: (com.vitrinapos.db.Product) -> Unit) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    var q by remember { mutableStateOf("") }
    val list = products.filter { it.active == 1L && it.isService == 0L && it.serialized == 0L && it.id != d.productId && (it.trackStock == 0L || it.stock >= 1.0) }
        .filter { q.isBlank() || it.name.contains(q.trim(), ignoreCase = true) || it.code.contains(q.trim(), ignoreCase = true) }
    com.vitrinapos.ui.components.SheetDialog(onDismiss = onDismiss, centerWhenWide = true, wideWidth = 460.dp, tag = "elegir-producto") { _ ->
        Text("Agregar otro producto", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("Accesorios del inventario: van en la misma venta a crédito.", fontSize = 13.sp, color = AppTheme.extra.muted)
        com.vitrinapos.ui.components.SearchBox(q, { q = it }, "Buscar protector, cargador, forro…", Modifier.fillMaxWidth())
        if (list.isEmpty()) Text("No hay productos con existencia.", fontSize = 13.sp, color = AppTheme.extra.muted)
        list.take(30).forEach { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(p) }.padding(vertical = 10.dp, horizontal = 4.dp).testTag("producto-${p.code}"),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold)
                    if (p.trackStock == 1L) Text("Quedan ${p.stock.toInt()}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(Money.whole(p.price, sym), fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

// ---------------- Paso 3: Cuotas ----------------

@Composable
private fun CuotasStep(d: FiadoDraft, plan: Fiados.Plan, counts0: List<Int>, sym: String, rule: Fiados.DeviceRule?, problem: String?, onAuthorize: () -> Unit,
                       onChange: (FiadoDraft) -> Unit) {
    val today = Time.local(Time.now()).date
    val rate = d.rate.replace(',', '.').toDoubleOrNull() ?: 0.0
    // La regla del equipo (90): las tarjetas de cuotas no pasan de las cuotas máximas (con permiso del dueño, cualquiera).
    val max = rule?.maxCuotas?.takeIf { it > 0 && d.authorizedBy.isBlank() }
    val counts = if (max == null) counts0 else counts0.filter { it <= max }.ifEmpty { listOf(max) }
    var custom by remember { mutableStateOf(d.count !in counts) }
    Text("¿Cómo va a pagar?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Spacer(Modifier.height(4.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MoneyInput(d.price, { onChange(d.copy(price = it)) }, if (d.extras.isEmpty()) "Precio del equipo" else "Precio del equipo (+${Money.whole(d.extrasTotal, sym)} de lo demás)", Modifier.weight(1f))
            MoneyInput(d.down, { onChange(d.copy(down = it)) }, "Inicial (hoy)", Modifier.weight(1f).testTag("fiado-inicial"),
                error = if (problem != null && d.authorizedBy.isBlank() && problem.startsWith("La inicial")) problem else null)
        }
        rule?.let { r ->
            Text(Fiados.ruleBanner(r, (d.price ?: 0) + d.extrasTotal, sym), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = FiadoColors.amber,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FiadoColors.amberSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("regla-equipo"))
        }
        if (problem != null) {
            if (d.authorizedBy.isBlank()) OutlinedButton(onClick = onAuthorize, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("permitir-regla")) {
                Text("🔑 Permitir con PIN o carnet del dueño", fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            } else Text("✓ Fuera de la regla: lo permitió ${d.authorizedBy}", color = FiadoColors.green, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        if ((d.down ?: 0) > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(PaymentMethods.CASH, "💵", "Efectivo"), Triple(PaymentMethods.TRANSFER, "🏦", "Transferencia"), Triple(PaymentMethods.CARD, "💳", "Tarjeta")).forEach { (m, ic, l) ->
                OptionCard("Inicial: $l", null, d.downMethod == m, Modifier.weight(1f), icon = ic) { onChange(d.copy(downMethod = m)) }
            }
        }
        Text("Frecuencia", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        FreqPicker(d.freq, d.day) { f, day -> onChange(d.copy(freq = f, day = day, first = DatePick.format(Fiados.firstDue(today, f, day)))) }
        Text("Cuotas", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        val quick = Fiados.quick(d.price ?: 0, d.down ?: 0, rate, counts)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (quick.isEmpty()) counts.map { it to 0L } else quick).forEach { (n, each) ->
                OptionCard("$n", if (each > 0) Money.whole(each, sym) else "cuotas", !custom && d.count == n, Modifier.weight(1f), tag = "cuotas-$n") { custom = false; onChange(d.copy(count = n)) }
            }
            OptionCard("Otra", if (custom) "${d.count}" else "cantidad", custom, Modifier.weight(1f), tag = "cuotas-otra") { custom = true }
        }
        if (custom) com.vitrinapos.ui.components.QtyInput(d.count.toDouble(), { onChange(d.copy(count = (it ?: 1.0).toInt().coerceIn(1, max ?: Fiados.MAX_CUOTAS))) },
            if (max != null) "Cuántas cuotas (hasta $max)" else "Cuántas cuotas")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(d.rate, { onChange(d.copy(rate = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(5))) }, "Interés (% del saldo)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
            MoneyInput(d.lateFee, { onChange(d.copy(lateFee = it ?: 0)) }, "Recargo por atraso (por día)", Modifier.weight(1f))
        }
        DatePickerField(d.first, { onChange(d.copy(first = it)) }, "Primera cuota", future = true, min = today,
            hint = if (d.grace > 0 && d.lateFee > 0) "Recargo desde el día ${d.grace + 1} de atraso" else null)
        plan.error?.takeIf { d.productId != null && (d.price ?: 0) > 0 }?.let { Text(it, color = FiadoColors.red, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
    }
}

// ---------------- Paso 4: Contrato ----------------

/** El contrato en texto (lo que se guarda en el fiado y sale en el PDF): los datos y las cláusulas numeradas. */
private fun contractText(app: AppState, d: FiadoDraft, plan: Fiados.Plan): String {
    val sym = app.settingsNow.currencySymbol
    val cfg = app.repo.fiadoConf.value.cfg
    val facts = Fiados.contractFacts(d.name, d.doc, d.device, d.serial, plan, d.freq, d.lateFee, d.grace, d.rate.replace(',', '.').toDoubleOrNull() ?: 0.0, sym, d.extras.map { it.name })
    val clauses = Fiados.clauses(cfg.clauses, d.lateFee, d.grace, sym, Fiados.earlyOf(cfg))
    return (facts.map { "${it.first}: ${it.second}" } + "" + clauses.mapIndexed { i, c -> "${i + 1}. $c" }).joinToString("\n")
}

@Composable
private fun ContractStep(d: FiadoDraft, plan: Fiados.Plan, sym: String, onChange: (FiadoDraft) -> Unit) {
    val app = LocalAppState.current
    var signing by remember { mutableStateOf<String?>(null) }
    val text = contractText(app, d, plan)
    Text("Contrato de venta a crédito", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
    Text("${app.settings.businessName} · ${Fiados.cuotasText(plan.cuotas, d.freq, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
    Spacer(Modifier.height(10.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).padding(14.dp).testTag("contrato-texto")) {
        text.lines().forEach { l ->
            if (l.isBlank()) Spacer(Modifier.height(8.dp))
            else if (l.contains(": ") && !l.first().isDigit()) Text(androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append(l.substringBefore(": ") + ": "); pop(); append(l.substringAfter(": "))
            }, fontSize = 13.5.sp, lineHeight = 19.sp)
            else Text(l, fontSize = 13.5.sp, lineHeight = 19.sp, color = if (l.contains("(Fase 2")) AppTheme.extra.muted else Color.Unspecified)
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SignBox("Cliente", d.name, d.signClient, Modifier.weight(1f).testTag("firma-cliente")) { signing = "cliente" }
        SignBox("Negocio", app.settings.businessName, d.signSeller, Modifier.weight(1f).testTag("firma-negocio")) { signing = "negocio" }
    }
    Text("Se firma con el dedo, un lápiz o el mouse. También se puede firmar después desde la ficha.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
    signing?.let { who ->
        com.vitrinapos.ui.components.SignatureDialog(if (who == "cliente") "Firma del cliente" else "Firma del negocio", if (who == "cliente") d.name else app.settings.businessName,
            landscape = !app.platform.isDesktop, onSave = { st -> onChange(if (who == "cliente") d.copy(signClient = st) else d.copy(signSeller = st)); signing = null },
            onDismiss = { signing = null })
    }
}

@Composable
private fun SignBox(role: String, name: String, strokes: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(70.dp), contentAlignment = Alignment.Center) {
                if (strokes.isNotBlank()) com.vitrinapos.ui.components.SignatureView(strokes, Modifier.fillMaxSize())
                else Text("✍️ Tocar para firmar", color = FiadoColors.green, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)))
            Text(name.ifBlank { role }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp), maxLines = 1)
            Text(role, fontSize = 11.5.sp, color = AppTheme.extra.muted)
        }
    }
}

// ================= El contrato en PDF =================

/** El contrato firmado en PDF (A4): el negocio, los datos, las cláusulas, el calendario de cuotas y las dos firmas. */
suspend fun AppState.fiadoContractPdf(r: Fiados.Row): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val f = r.f
    val logo = repo.imageFile(s.logoPath)
    return withContext(platform.io) {
        val safe = java.text.Normalizer.normalize(f.clientName, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 ._-]"), "").trim()
        val file = java.io.File(repo.docsDir, "Contrato ${r.code} $safe.pdf")
        platform.writePdf(file) { p ->
            val w = p.pageWidth
            val m = 56f
            var y = 64f
            fun para(text: String, size: Float = 10.5f, bold: Boolean = false, color: Long = 0xFF1B1F1E, indent: Float = 0f) {
                var line = ""
                for (word in text.split(' ')) {
                    val next = if (line.isEmpty()) word else "$line $word"
                    if (p.textWidth(next, size, bold) > w - 2 * m - indent && line.isNotEmpty()) { p.text(m + indent, y, line, size, bold = bold, color = color); y += size * 1.55f; line = word } else line = next
                }
                if (line.isNotEmpty()) { p.text(m + indent, y, line, size, bold = bold, color = color); y += size * 1.55f }
            }
            p.text(m, y, "Contrato de venta a crédito", 17f, bold = true); y += 18f
            p.text(m, y, "${s.businessName} · Fiado ${r.code} · ${Time.longDate(f.createdAt)}", 10f, color = 0xFF6B7471)
            if (logo != null && logo.exists()) runCatching { p.image(logo, w - m - 50f, 40f, 50f, 50f) }
            else {
                p.rect(w - m - 48f, 40f, 48f, 48f, 0xFFE3F3EE)
                p.text(w - m - 24f, 70f, s.businessName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(), 15f, bold = true, color = 0xFF0F7A69, align = PdfCanvas.TextAlign.Center)
            }
            y += 16f
            p.line(m, y, w - m, y, 0xFFE2E6E4, 0.8f); y += 22f
            // Los datos ("Cliente: …") salen siempre de lo que tiene el fiado (en negrita la etiqueta); las cláusulas, las que se
            // firmaron (numeradas) o, si no se guardaron, las de Configuración.
            val plan = Fiados.Plan(f.price, f.down, f.price - f.down, f.interest, f.total, r.cuotas)
            val facts = Fiados.contractFacts(f.clientName, f.clientDoc, f.device, f.imei, plan, f.freq, f.lateFee, f.graceDays.toInt(), f.rate, sym, Fiados.extras(f.extras).map { it.name })
            val signed = f.contract.lines().map { it.trim() }.filter { it.isNotEmpty() && it.first().isDigit() }
            val clauses = signed.ifEmpty { Fiados.clauses(repo.fiadoConf.value.cfg.clauses, f.lateFee, f.graceDays.toInt(), sym, Fiados.earlyOf(repo.fiadoConf.value.cfg)).mapIndexed { i, c -> "${i + 1}. $c" } }
            for (l in facts.map { "${it.first}: ${it.second}" } + "" + clauses) {
                if (l.isBlank()) { y += 8f; continue }
                if (!l.first().isDigit() && l.contains(": ")) {
                    val label = l.substringBefore(": ") + ": "
                    p.text(m, y, label, 10.5f, bold = true)
                    val lw = p.textWidth(label, 10.5f, true)
                    val rest = l.substringAfter(": ")
                    var line = ""; var first = true
                    for (word in rest.split(' ')) {
                        val next = if (line.isEmpty()) word else "$line $word"
                        val room = w - 2 * m - if (first) lw else 0f
                        if (p.textWidth(next, 10.5f) > room && line.isNotEmpty()) { p.text(m + if (first) lw else 0f, y, line, 10.5f); y += 16f; line = word; first = false } else line = next
                    }
                    if (line.isNotEmpty()) { p.text(m + if (first) lw else 0f, y, line, 10.5f); y += 16f }
                } else para(l, color = if (l.contains("(Fase 2")) 0xFF55605C else 0xFF1B1F1E)
            }
            // El calendario de las cuotas (en columnas, hasta 48).
            y += 10f
            p.text(m, y, "Calendario de pagos", 11.5f, bold = true); y += 16f
            val cols = 3; val colW = (w - 2 * m) / cols
            r.cuotas.take(48).chunked(cols).forEach { row ->
                row.forEachIndexed { i, c ->
                    p.text(m + i * colW, y, "${c.n}. ${DatePick.format(c.due)}", 9.5f)
                    p.text(m + (i + 1) * colW - 12f, y, Money.whole(c.amount, sym), 9.5f, bold = true, align = PdfCanvas.TextAlign.Right)
                }
                y += 14f
            }
            if (r.cuotas.size > 48) { para("… y ${r.cuotas.size - 48} cuotas más.", 9.5f) }
            // Las firmas.
            y = maxOf(y + 70f, 640f).coerceAtMost(p.pageHeight - 90f)
            val half = (w - 2 * m - 40f) / 2
            listOf(Triple(m, f.signClient, f.clientName), Triple(m + half + 40f, f.signSeller, s.businessName)).forEachIndexed { i, (x, sig, name) ->
                if (sig.isNotBlank()) for (st in Signature.fit(sig, x + 20f, y - 58f, half - 40f, 52f)) for (k in 1 until st.size) p.line(st[k - 1].x, st[k - 1].y, st[k].x, st[k].y, 0xFF1B2A6B, 1.3f)
                p.line(x, y, x + half, y, 0xFF1B2421)
                p.text(x + half / 2, y + 16f, name, 11f, align = PdfCanvas.TextAlign.Center)
                p.text(x + half / 2, y + 30f, if (i == 0) "Cliente" else "Negocio", 9.5f, color = 0xFF55605C, align = PdfCanvas.TextAlign.Center)
            }
            f.signedAt?.let { p.text(w / 2, y + 52f, "Firmado en Vitrina POS · ${Time.dateTime(it)}", 8f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center) }
        }
        file
    }
}
