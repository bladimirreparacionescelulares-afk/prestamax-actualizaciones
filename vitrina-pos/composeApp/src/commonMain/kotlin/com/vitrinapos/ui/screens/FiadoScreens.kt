@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.cancelFiado
import com.vitrinapos.data.collectFiado
import com.vitrinapos.data.decideFiadoProof
import com.vitrinapos.data.fiadoReport
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.fiadoRows
import com.vitrinapos.data.fiadoSummary
import com.vitrinapos.data.logFiado
import com.vitrinapos.data.rescheduleFiado
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.data.signFiado
import com.vitrinapos.data.waiveFiadoFees
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.BigAction
import com.vitrinapos.ui.components.CarteraBar
import com.vitrinapos.ui.components.ContractCard
import com.vitrinapos.ui.components.CuotaTimeline
import com.vitrinapos.ui.components.CuotasRing
import com.vitrinapos.ui.components.DatePickerField
import com.vitrinapos.ui.components.DeviceThumb
import com.vitrinapos.ui.components.FiadoColors
import com.vitrinapos.ui.components.FiadoHero
import com.vitrinapos.ui.components.FiadoPanel
import com.vitrinapos.ui.components.FiadoSegment
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.HeroStat
import com.vitrinapos.ui.components.InitialsBubble
import com.vitrinapos.ui.components.LockCard
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.OptionCard
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SheetDialog
import com.vitrinapos.ui.components.StatTile
import com.vitrinapos.ui.components.StatusChip
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

// ================= Fiados de equipos (88): tablero, ficha, cobrar, reportes y configuración =================
// El diseño es el de la maqueta aprobada (las piezas están en ui/components/FiadoKit.kt). Hacer un fiado nuevo, en FiadoNew.kt.

/** Para las capturas y las pruebas de pantalla: abrir la hoja de cobrar, el aviso de los recordatorios o un filtro. */
object FiadoPreview {
    var collectFor: Long? = null
    /** Abrir la hoja de "Saldar el fiado" (Más → Saldar). */
    var payoffFor: Long? = null
    var remindQueue = false
    var filter: String? = null
    fun reset() { collectFor = null; payoffFor = null; remindQueue = false; filter = null }
}

/**
 * Si el módulo se ve (la regla única): encendido en Configuración donde le corresponde al negocio, o ya hay fiados (lo que se
 * usa nunca se esconde). Un spa con el interruptor encendido de antes y sin fiados no lo ve.
 */
fun AppState.fiadosShown(): Boolean = sees(com.vitrinapos.data.Feature.FIADOS) || repo.fiadosVersion.value > 0

/** La página del cliente (null sin nube o si todavía no llegó la llave de los enlaces). */
fun AppState.fiadoLink(number: Long): String? {
    val key = settingsNow.repairKey
    if (!graph.inCloud || !com.vitrinapos.data.RepairLink.usable(key)) return null
    val biz = graph.cloudBusinessId ?: return null
    return Fiados.url(graph.cloudUrl, biz, key, number)
}

/** En la nube, si falta la llave de los enlaces (la misma del taller), se pide una vez. */
suspend fun AppState.ensureFiadoKey() {
    val cloud = graph.cloud ?: return
    if (!repo.fiadoConf.value.on || com.vitrinapos.data.RepairLink.usable(settingsNow.repairKey) || repairKeyAsked) return
    repairKeyAsked = true
    runCatching { cloud.ensureRepairKey() }.onFailure { repairKeyAsked = false }
}

/** Abre WhatsApp con el mensaje (o lo copia para pegarlo si no tiene teléfono) y lo anota en el fiado. */
fun AppState.fiadoWhatsApp(r: Fiados.Row, text: String, log: String) {
    val number = whatsappNumber(r.f.clientPhone, settingsNow.whatsappCountry)
    if (number == null) { platform.shareText(text, "Mensaje"); toast("${r.firstName} no tiene teléfono: el mensaje se copió para pegarlo") }
    else {
        val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        if (!platform.openUrl(url)) { platform.shareText(text, "Mensaje"); toast("No se pudo abrir WhatsApp: el mensaje se copió") }
    }
    scope.launch { runCatching { repo.logFiado(r.f.id, Fiados.EV_WHATSAPP, log) } }
}

/** "Recordar": el mensaje que toca (atrasada, hoy, mañana o la próxima) por WhatsApp. */
fun AppState.remindFiado(r: Fiados.Row) {
    val s = settingsNow
    val today = Time.local(Time.now()).date
    val kind = when {
        r.lateDays > 0 -> Fiados.Remind.LATE
        r.next?.c?.due == today -> Fiados.Remind.DAY
        r.next?.c?.due == today.plus(kotlinx.datetime.DatePeriod(days = 1)) -> Fiados.Remind.BEFORE
        else -> Fiados.Remind.GENERIC
    }
    val text = Fiados.reminderText(kind, r, s.businessName, s.currencySymbol, fiadoLink(r.f.number).orEmpty())
    fiadoWhatsApp(r, text, "\"" + text.substringAfter(", ").substringBefore(".").replaceFirstChar { it.uppercase() }.take(60) + "\"")
}

/** WhatsApp automático: ¿este fiado recibe el recordatorio solo? (en la nube, conectado, plantilla aprobada y encendida, y el cliente aceptó). */
fun AppState.waAutoFor(r: Fiados.Row, t: com.vitrinapos.data.WhatsAppAuto.Tpl? = null): Boolean {
    if (graph.cloud == null || !r.active) return false
    val tpl = t ?: com.vitrinapos.data.WhatsAppAuto.reminder(r, settingsNow.currencySymbol, "").first
    return com.vitrinapos.data.WhatsAppAuto.willSend(repo.waConf.value, tpl, repo.clients.value.firstOrNull { it.id == r.f.clientId }, settingsNow.whatsappCountry)
}

/**
 * "Recordar" con WhatsApp automático: la nube manda solos los de [rows] que pueden recibirlo y devuelve los que quedan para
 * hacerlo a mano (como siempre). Sin internet o si Meta no contesta, todos quedan a mano.
 */
suspend fun AppState.remindAuto(rows: List<Fiados.Row>): List<Fiados.Row> {
    val cloud = graph.cloud ?: return rows
    val auto = rows.filter { waAutoFor(it) }
    if (auto.isEmpty()) return rows
    val res = runCatching { cloud.waRemind(auto.map { it.f.id }).results }.getOrElse { toast("WhatsApp automático no contestó: va a mano"); return rows }
    val sent = res.filter { it.sent }.map { it.fiadoId }.toSet()
    if (sent.isNotEmpty()) toast(if (sent.size == 1) "💬 El recordatorio salió solo por WhatsApp" else "💬 ${sent.size} recordatorios salieron solos por WhatsApp")
    return rows.filter { it.f.id !in sent }
}

/** "Recordar" de un fiado: solo por WhatsApp automático si puede; si no, abre WhatsApp con el mensaje listo. */
fun AppState.remindFiadoSmart(r: Fiados.Row) {
    if (!waAutoFor(r)) { remindFiado(r); return }
    scope.launch { if (remindAuto(listOf(r)).isNotEmpty()) remindFiado(r) }
}

// ================= Tablero =================

private class Board(val rows: List<Fiados.Row>, val summary: com.vitrinapos.data.FiadoSummary)

@Composable
fun FiadosScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val version by app.repo.fiadosVersion.collectAsState()
    val credits by app.repo.recentCreditPayments.collectAsState()
    val board by produceState<Board?>(null, version, credits) {
        val rows = app.repo.fiadoRows()
        value = Board(rows, app.repo.fiadoSummary(rows))
    }
    var filter by rememberSaveable { mutableStateOf(FiadoPreview.filter ?: FiadoNav.take() ?: "todos") }
    var query by rememberSaveable { mutableStateOf("") }
    var collect by remember { mutableStateOf<Long?>(FiadoPreview.collectFor) }
    var queue by remember { mutableStateOf(FiadoPreview.remindQueue) }
    // Los que quedan para "Recordar" a mano (null = todos los de hoy): los demás salieron solos por WhatsApp automático.
    var manual by remember { mutableStateOf<Set<Long>?>(null) }
    val canNew = app.can(Permission.FIADOS)
    val canCollect = app.can(Permission.COLLECT)
    val today = Time.local(Time.now()).date
    collect?.let { id -> FiadoCollectSheet(id) { collect = null } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val phone = maxWidth < 600.dp
        val b = board
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(if (phone) 14.dp else 22.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (b == null) return@Column
            val rows = b.rows
            val s = b.summary
            val month = DatePick.monthLong(today.monthNumber)
            FiadoHero(
                "Fiados de equipos", "${s.active} ${if (s.active == 1) "activo" else "activos"} · ${s.paid} ${if (s.paid == 1) "saldado" else "saldados"}",
                "Te deben", Money.whole(s.owed, sym),
                listOf(
                    HeroStat("Cobrado en $month", Money.whole(s.collectedMonth, sym), tag = "cobrado-mes"),
                    HeroStat("Vencen esta semana", "${s.weekCount} · ${Money.whole(s.weekAmount, sym)}", Color(0xFFFFC94D)),
                    HeroStat("Atrasados", "${s.lateCount} · ${Money.whole(s.lateAmount, sym)}", Color(0xFFFF8A73)),
                ), phone,
                action = if (!canNew) null else ({
                    Surface(onClick = { openNewFiado(app) }, shape = RoundedCornerShape(14.dp), color = Color.White, shadowElevation = 6.dp,
                        modifier = Modifier.testTag("nuevo-fiado")) {
                        Text(if (phone) "＋" else "＋ Nuevo fiado", Modifier.padding(horizontal = 16.dp, vertical = 11.dp), color = FiadoColors.greenDark,
                            fontWeight = FontWeight.Black, fontSize = if (phone) 18.sp else 14.sp)
                    }
                }),
            )
            val act = rows.filter { it.active }
            val counts = mapOf(
                "todos" to act.size, "cobrar" to act.count { it.chip == Fiados.Chip.TODAY || it.lateDays > 0 },
                "hoy" to act.count { it.chip == Fiados.Chip.TODAY }, "atrasados" to act.count { it.chip == Fiados.Chip.LATE },
                "aldia" to act.count { it.chip == Fiados.Chip.OK || it.chip == Fiados.Chip.FEES }, "saldados" to rows.count { it.f.status == Fiados.PAID },
                "anulados" to rows.count { it.f.status == Fiados.CANCELLED },
            )
            val q = query.trim().lowercase()
            val shown = rows.filter { r ->
                when (filter) {
                    "cobrar" -> r.active && (r.chip == Fiados.Chip.TODAY || r.lateDays > 0)
                    "hoy" -> r.active && r.chip == Fiados.Chip.TODAY
                    "atrasados" -> r.active && r.chip == Fiados.Chip.LATE
                    "aldia" -> r.active && (r.chip == Fiados.Chip.OK || r.chip == Fiados.Chip.FEES)
                    "saldados" -> r.f.status == Fiados.PAID
                    "anulados" -> r.f.status == Fiados.CANCELLED
                    else -> r.active
                }
            }.filter { r -> q.isEmpty() || r.f.clientName.lowercase().contains(q) || r.f.imei.contains(q) || r.code.lowercase().contains(q) ||
                Fiados.parseCode(q)?.let { it == r.f.number } == true || r.f.device.lowercase().contains(q) }
                .sortedWith(compareByDescending<Fiados.Row> { it.lateDays }.thenBy { it.next?.c?.due ?: LocalDate(9999, 1, 1) }.thenByDescending { it.f.createdAt })
            val options = listOfNotNull(
                Triple("todos", "Todos", counts["todos"]), Triple("cobrar", "Para cobrar hoy", counts["cobrar"]).takeIf { filter == "cobrar" }, Triple("hoy", "Hoy", counts["hoy"]), Triple("atrasados", "Atrasados", counts["atrasados"]),
                Triple("aldia", "Al día", counts["aldia"]), Triple("saldados", "Saldados", counts["saldados"]),
                Triple("anulados", "Anulados", counts["anulados"]).takeIf { (counts["anulados"] ?: 0) > 0 },
            )
            val list: @Composable ColumnScope.() -> Unit = {
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    FiadoSegment(options, filter, Modifier.weight(1f, fill = false)) { filter = it }
                    Spacer(Modifier.width(12.dp))
                    SearchBox(query, { query = it }, "Cliente, IMEI o F-0012", Modifier.width(240.dp))
                } else {
                    FiadoSegment(options, filter, Modifier.fillMaxWidth()) { filter = it }
                    if (rows.size > 4) SearchBox(query, { query = it }, "Buscar cliente, IMEI o F-0012", Modifier.fillMaxWidth())
                }
                if (rows.isEmpty()) FiadosEmpty(canNew) { openNewFiado(app) }
                else if (shown.isEmpty()) Text(if (q.isNotEmpty()) "Ninguno con \"$query\"." else "No hay fiados aquí.", color = AppTheme.extra.muted, modifier = Modifier.padding(16.dp))
                shown.forEach { r ->
                    ContractCard(r, sym, phone, onClick = { app.open(Screen.FiadoDetail(r.f.id)) }, onRemind = { app.remindFiadoSmart(r) },
                        onCollect = if (canCollect) ({ collect = r.f.id }) else null)
                }
            }
            val side: @Composable ColumnScope.() -> Unit = {
                TodayPanel(act.filter { it.chip == Fiados.Chip.TODAY || it.lateDays > 0 }, sym, onOpen = { app.open(Screen.FiadoDetail(it)) }, onQueue = {
                    val today0 = act.filter { it.chip == Fiados.Chip.TODAY || it.lateDays > 0 }
                    app.scope.launch { val left = app.remindAuto(today0); manual = left.map { it.f.id }.toSet(); queue = left.isNotEmpty() }
                })
                if (act.any { it.dueNow > 0 || it.feesDue > 0 } && canCollect) OutlinedButton(onClick = { app.open(Screen.FiadoRoute) },
                    modifier = Modifier.fillMaxWidth().height(46.dp).testTag("abrir-ruta"), shape = RoundedCornerShape(14.dp)) { Text("🛵 Ruta de cobro de hoy", fontWeight = FontWeight.Bold) }
                CarteraPanel(s, sym)
                ProofsPanel(rows)
                if (app.allows(Screen.FiadoReports)) OutlinedButton(onClick = { app.open(Screen.FiadoReports) }, modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp)) { Text("📊 Reportes de fiados", fontWeight = FontWeight.Bold) }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = list)
                Column(Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = side)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = list)
                if (rows.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(14.dp), content = side)
            }
        }
    }
    if (queue) board?.let { b -> RemindQueueDialog(b.rows.filter { it.active && (it.chip == Fiados.Chip.TODAY || it.lateDays > 0) && (manual?.contains(it.f.id) ?: true) }) { queue = false; manual = null } }
}

/**
 * "Nuevo fiado": sin internet no se abre (el fiado necesita su número, el enlace del cliente y revisar al cliente en la nube);
 * se dice por qué y que cobrar cuotas sí funciona sin internet.
 */
internal fun openNewFiado(app: com.vitrinapos.AppState, productId: Long? = null) {
    if (app.repo.offlineNow) app.toastError(Fiados.NEW_OFFLINE_TEXT) else app.open(Screen.FiadoNew(productId))
}

@Composable
private fun FiadosEmpty(canNew: Boolean, onNew: () -> Unit) {
    FiadoPanel(Modifier.fillMaxWidth().testTag("fiados-vacio")) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DeviceThumb(Fiados.SAMSUNG)
            Text("Todavía no hay fiados", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            Text("Fíale un celular a un cliente: el equipo sale del inventario, el inicial entra a la caja y las cuotas se cobran aquí, con recordatorios por WhatsApp y correo.",
                fontSize = 13.5.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 460.dp))
            if (canNew) Button(onClick = onNew, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
                Text("＋ Nuevo fiado", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/** "Para cobrar hoy": los que vencen hoy y los atrasados, con "Recordar a los N". */
@Composable
private fun TodayPanel(rows: List<Fiados.Row>, sym: String, onOpen: (Long) -> Unit, onQueue: () -> Unit) {
    var all by remember { mutableStateOf(false) }
    FiadoPanel(Modifier.fillMaxWidth().testTag("para-cobrar-hoy")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Para cobrar hoy", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (rows.size > 4) Text(if (all) "Ver menos" else "Ver todo", color = FiadoColors.green, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { all = !all }.padding(4.dp))
        }
        if (rows.isEmpty()) Text("Nadie para hoy. ✅", fontSize = 13.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
        val list = rows.sortedByDescending { it.lateDays }
        (if (all) list else list.take(4)).forEachIndexed { i, r ->
            if (i > 0) com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().clickable { onOpen(r.f.id) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                InitialsBubble(r.f.clientName)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.f.clientName, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r.lateDays > 0) Text("${r.lateDays} ${if (r.lateDays == 1) "día" else "días"} de atraso", fontSize = 12.sp, color = FiadoColors.red)
                    else Text("${r.f.device.substringBefore(" ").let { r.f.device.split(' ').take(2).joinToString(" ") }} · cuota ${r.next?.c?.n ?: 0} de ${r.cuotas.size}",
                        fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                Text(Money.whole(r.oneCuota, sym), fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp)
            }
        }
        if (rows.isNotEmpty()) Button(onClick = onQueue, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(48.dp).testTag("recordar-a-todos"),
            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
            Text("💬 Recordar a ${if (rows.size == 1) "1" else "los ${rows.size}"}", fontWeight = FontWeight.Black)
        }
        val app = LocalAppState.current
        val auto = rows.count { app.waAutoFor(it) }
        if (auto > 0) Text(if (auto == rows.size) "💬 Les llega solo por WhatsApp automático" else "💬 $auto ${if (auto == 1) "sale solo" else "salen solos"} por WhatsApp automático; los demás, uno por uno",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).testTag("recordar-automatico"), textAlign = TextAlign.Center)
    }
}

@Composable
private fun CarteraPanel(s: com.vitrinapos.data.FiadoSummary, sym: String) {
    val total = (s.okAmount + s.weekAmount + s.lateAmount).coerceAtLeast(1)
    FiadoPanel(Modifier.fillMaxWidth().testTag("cartera")) {
        Text("Cartera", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        CarteraBar("Al día", Fiados.Chip.OK, Money.whole(s.okAmount, sym), s.okAmount.toFloat() / total, FiadoColors.green)
        CarteraBar("Vence esta semana", Fiados.Chip.TODAY, Money.whole(s.weekAmount, sym), s.weekAmount.toFloat() / total, FiadoColors.barAmber)
        CarteraBar("Atrasado", Fiados.Chip.LATE, Money.whole(s.lateAmount, sym), s.lateAmount.toFloat() / total, FiadoColors.barRed)
    }
}

/** Los comprobantes de transferencia que subieron los clientes y esperan a que se revisen. */
@Composable
private fun ProofsPanel(rows: List<Fiados.Row>) {
    val app = LocalAppState.current
    val pending = rows.flatMap { r -> r.pendingProofs.map { r to it } }
    if (pending.isEmpty() || !app.can(Permission.FIADOS)) return
    val sym = app.settings.currencySymbol
    FiadoPanel(Modifier.fillMaxWidth().testTag("comprobantes")) {
        Text("Comprobantes por revisar", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        pending.forEach { (r, p) ->
            Row(Modifier.fillMaxWidth().clickable { app.open(Screen.FiadoDetail(r.f.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("🏦", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.f.clientName, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    Text("Transferencia · ${Time.relativeDay(p.createdAt)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(Money.whole(p.amount, sym), fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

/** "Recordar a los N": uno por uno, abre WhatsApp con su mensaje; "Siguiente" pasa al otro. */
@Composable
private fun RemindQueueDialog(rows: List<Fiados.Row>, onDone: () -> Unit) {
    val app = LocalAppState.current
    var i by remember { mutableIntStateOf(0) }
    val sym = app.settings.currencySymbol
    if (rows.isEmpty()) { onDone(); return }
    val r = rows[i.coerceIn(0, rows.size - 1)]
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Recordar · ${i + 1} de ${rows.size}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("cola-recordar")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InitialsBubble(r.f.clientName, 40.dp); Spacer(Modifier.width(10.dp))
                    Column {
                        Text(r.f.clientName, fontWeight = FontWeight.Bold)
                        Text(Fiados.cardLine(r, sym), fontSize = 13.sp, color = if (r.lateDays > 0) FiadoColors.red else AppTheme.extra.muted)
                    }
                }
                Text("Se abre WhatsApp con el mensaje listo; envíalo y vuelve aquí para el siguiente.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            Button(onClick = { app.remindFiado(r); if (i < rows.size - 1) i++ else onDone() }, colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
                Text(if (i < rows.size - 1) "💬 Enviar y seguir" else "💬 Enviar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = { if (i < rows.size - 1) i++ else onDone() }) { Text(if (i < rows.size - 1) "Saltar" else "Listo") } },
    )
}

// ================= Ficha =================

@Composable
fun FiadoDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val version by app.repo.fiadosVersion.collectAsState()
    val credits by app.repo.recentCreditPayments.collectAsState()
    val row by produceState<Fiados.Row?>(null, id, version, credits) { value = app.repo.fiadoRow(id) }
    var collect by remember { mutableStateOf(FiadoPreview.collectFor == id || FiadoPreview.payoffFor == id) }
    var payoff by remember { mutableStateOf(FiadoPreview.payoffFor == id) }
    var dialog by remember { mutableStateOf(FiadoMorePreview.sheet) }
    var photo by remember { mutableStateOf<Int?>(null) }
    var showAll by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Fiados de equipos", subtitle = row?.let { "${it.code} · ${it.f.clientName}" }, onBack = { app.back() })
        val r = row ?: return@Column
        if (collect) FiadoCollectSheet(id, payoff) { collect = false; payoff = false }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            val phone = maxWidth < 600.dp
            val canCollect = app.can(Permission.COLLECT) && (r.active || r.f.status == Fiados.RECOVERED) && r.owed > 0
            val head: @Composable ColumnScope.() -> Unit = {
                FiadoPanel(Modifier.fillMaxWidth(), padding = 18.dp) {
                    if (phone) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        CuotasRing(r.paidCount, r.cuotas.size, 110.dp)
                        Spacer(Modifier.height(10.dp))
                        HeadText(r, sym, true)
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        CuotasRing(r.paidCount, r.cuotas.size)
                        Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f)) { HeadText(r, sym, false) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigAction("💵", "Cobrar", true, Modifier.weight(1f), "accion-cobrar", canCollect) { collect = true }
                    BigAction("💬", "Recordar", false, Modifier.weight(1f), "accion-recordar", r.active) { app.remindFiadoSmart(r) }
                    BigAction("📄", "Contrato", false, Modifier.weight(1f), "accion-contrato") {
                        scope.launch { runCatching { app.openPdf(app.fiadoContractPdf(r), "Contrato ${r.code}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    }
                    BigAction("🔗", "Enlace", false, Modifier.weight(1f), "accion-enlace") {
                        val link = app.fiadoLink(r.f.number)
                        if (link == null) app.toast(if (app.graph.inCloud) "La página del cliente estará lista en unos segundos (falta la llave de los enlaces)" else "La página del cliente necesita la cuenta en la nube")
                        else app.fiadoWhatsApp(r, Fiados.linkMessage(r, s.businessName, link), "Enlace de su página")
                    }
                }
                FiadoPanel(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Cuotas", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (r.feesDue > 0) Text("Recargo: ${Money.whole(r.feesDue, sym)}", color = FiadoColors.red, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    val open = r.states.indexOfFirst { it.status != Debts.Status.PAID }.let { if (it < 0) r.states.size else it }
                    val from = if (showAll) 0 else (open - 2).coerceAtLeast(0)
                    val list = if (showAll) r.states else r.states.drop(from).take(5)
                    val today = Time.local(Time.now()).date
                    CuotaTimeline(list, sym, compact = phone) { st -> if (st.status == Debts.Status.LATE) Fiados.cuotaFee(st.c, null, today, r.f.lateFee, r.f.graceDays.toInt()) else 0L }
                    if (!showAll && r.states.size > list.size) TextButton(onClick = { showAll = true }) { Text("Ver las ${r.states.size} cuotas", fontWeight = FontWeight.Bold, color = FiadoColors.green) }
                }
            }
            val side: @Composable ColumnScope.() -> Unit = {
                ClientCard(r) { photo = it }
                ClientRiskCard(r)
                LockCard(if (r.f.lockProvider.isBlank()) "Bloqueo: no conectado" else "Bloqueo: ${r.f.lockState}", "Fase 2 · Samsung Knox Guard")
                ProofsOf(r)
                MessagesCard(r)
                MoreActions(r) { if (it == "saldar") { payoff = true; collect = true } else dialog = it }
            }
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = if (phone) 14.dp else 22.dp, vertical = 6.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp), content = head)
                    Column(Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = side)
                } else { head(); side() }
            }
        }
        val photos = listOf(r.f.photoFront, r.f.photoBack, r.f.photoFace).filter { it.isNotBlank() }
        photo?.let { start -> PhotoViewer(photos, start, onDismiss = { photo = null }, label = "Fotos del cliente", subtitle = r.f.clientName, fileBase = "fiado-${r.code}") }
        when (dialog) {
            "reprogramar" -> RescheduleDialog(r) { dialog = null }
            "perdonar" -> WaiveDialog(r) { dialog = null }
            "anular" -> CancelKeepSheet(r) { dialog = null }
            "firmar" -> SignContractDialog(r) { dialog = null }
            "recuperar" -> RecoverSheet(r) { dialog = null }
            "cobrador" -> CollectorDialog(r) { dialog = null }
            "estado" -> StatementSheet(r) { dialog = null }
        }
    }
}

@Composable
private fun HeadText(r: Fiados.Row, sym: String, center: Boolean) {
    val align = if (center) Alignment.CenterHorizontally else Alignment.Start
    Column(horizontalAlignment = align, modifier = if (center) Modifier.fillMaxWidth() else Modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, if (center) Alignment.CenterHorizontally else Alignment.Start), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.f.device, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
            StatusChip(r.chip, Modifier.align(Alignment.CenterVertically))
        }
        Text("${r.f.clientName} · Fiado ${r.code} · desde ${DatePick.dayMonth(Time.local(r.f.createdAt).date)}", fontSize = 13.sp, color = AppTheme.extra.muted,
            textAlign = if (center) TextAlign.Center else TextAlign.Start)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Column(horizontalAlignment = align) {
                Text("Debe", fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(Money.whole(r.owed, sym), fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.testTag("debe"))
            }
            val n = r.next
            if (r.active && n != null) Column(horizontalAlignment = align) {
                Text(if (n.status == Debts.Status.LATE) "Atrasada" else "Próxima", fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(Money.whole(n.left, sym), fontSize = 24.sp, fontWeight = FontWeight.Black)
                Text(DatePick.dayShort(n.c.due), color = if (n.status == Debts.Status.LATE) FiadoColors.red else FiadoColors.blue, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun ClientCard(r: Fiados.Row, onPhoto: (Int) -> Unit) {
    FiadoPanel(Modifier.fillMaxWidth().testTag("ficha-cliente")) {
        Text("Cliente", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            InitialsBubble(r.f.clientName, 42.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(r.f.clientName, fontWeight = FontWeight.Bold)
                Text(listOf(r.f.clientPhone, r.f.clientDoc).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                if (r.f.clientEmail.isNotBlank()) Text(r.f.clientEmail, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        val photos = listOf(r.f.photoFront to "🪪", r.f.photoBack to "🪪", r.f.photoFace to "🤳").filter { it.first.isNotBlank() }
        if (photos.isNotEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            photos.forEachIndexed { i, (name, icon) -> PhotoThumb(name, icon) { onPhoto(i) } }
        }
        if (r.f.refName.isNotBlank()) Text("Referencia: ${r.f.refName}" + if (r.f.refPhone.isNotBlank()) " · ${r.f.refPhone}" else "", fontSize = 12.5.sp,
            color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
        Text("Equipo: ${r.f.device}" + if (r.f.imei.isNotBlank()) " · IMEI ···${r.f.imei.takeLast(6)}" else "", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Una foto chiquita (cédula o cliente); sin foto todavía, el dibujito. */
@Composable
internal fun PhotoThumb(name: String, icon: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val app = LocalAppState.current
    val file = remember(name) { app.repo.imageFile(name.takeIf { it.isNotBlank() }) }
    val bmp = com.vitrinapos.ui.components.rememberImage(file, 240)
    Surface(onClick = onClick, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
        modifier = modifier.size(62.dp, 46.dp)) {
        Box(contentAlignment = Alignment.Center) {
            if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            else Text(icon, fontSize = 19.sp)
        }
    }
}

@Composable
private fun MessagesCard(r: Fiados.Row) {
    val msgs = Fiados.messages(r.f.events)
    FiadoPanel(Modifier.fillMaxWidth().testTag("mensajes")) {
        Text("Mensajes", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        if (msgs.isEmpty()) Text("Todavía no se le ha mandado nada.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        // Lo que escribió el cliente por WhatsApp (90), arriba de lo que se le mandó.
        ClientMsgsOf(r)
        msgs.take(8).forEach { e ->
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (e.kind == Fiados.EV_EMAIL) "✉️" else "💬", fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                Text(e.text.removePrefix("[antes] ").removePrefix("[dia] ").removePrefix("[atraso] "), fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(DatePick.dayMonth(Time.local(e.at).date), fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

@Composable
private fun ProofsOf(r: Fiados.Row) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var view by remember { mutableStateOf<String?>(null) }
    var reject by remember { mutableStateOf<Long?>(null) }
    var why by remember { mutableStateOf("") }
    val list = r.pendingProofs
    if (list.isEmpty()) return
    FiadoPanel(Modifier.fillMaxWidth().testTag("comprobantes-fiado")) {
        Text("Comprobante de transferencia", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        list.forEach { p ->
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PhotoThumb(p.photo, "🏦") { view = p.photo }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(Money.whole(p.amount, sym), fontWeight = FontWeight.ExtraBold)
                    Text("Lo subió el cliente · ${Time.relativeDay(p.createdAt)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
            }
            if (app.can(Permission.FIADOS)) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch { runCatching { app.repo.decideFiadoProof(p.id, true, null, "") }.onSuccess { app.toast("Aprobado: se cobró como transferencia") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Aprobar", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = { reject = p.id; why = "" }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("No llegó", color = FiadoColors.red) }
            }
        }
    }
    view?.let { PhotoViewer(listOf(it), 0, onDismiss = { view = null }, label = "Comprobante", subtitle = r.f.clientName, fileBase = "comprobante") }
    reject?.let { pid ->
        com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = { reject = null }, title = { Text("No aprobar el comprobante") },
            text = { TextInput(why, { why = it }, "¿Por qué? (no llegó, monto distinto…)") },
            confirmButton = { TextButton(enabled = why.isNotBlank(), onClick = {
                scope.launch { runCatching { app.repo.decideFiadoProof(pid, false, null, why) }.onSuccess { reject = null }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("No aprobar", color = FiadoColors.red) } },
            dismissButton = { TextButton(onClick = { reject = null }) { Text("Cancelar") } })
    }
}

@Composable
private fun MoreActions(r: Fiados.Row, onPick: (String) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val can = app.can(Permission.FIADOS)
    FiadoPanel(Modifier.fillMaxWidth()) {
        Text("Más", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        @Composable fun item(icon: String, text: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp).testTag(tag),
                verticalAlignment = Alignment.CenterVertically) {
                Text(icon, fontSize = 16.sp); Spacer(Modifier.width(10.dp))
                Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
            }
        }
        if (r.active && r.balance > 0) item("💰", "Saldar el fiado (paga todo hoy)", "mas-saldar", app.can(Permission.COLLECT)) { onPick("saldar") }
        if (r.f.signClient.isBlank() || r.f.signSeller.isBlank()) item("✍️", "Firmar el contrato", "mas-firmar", can) { onPick("firmar") }
        if (r.active && r.balance > 0) item("📅", "Reprogramar las cuotas", "mas-reprogramar", can) { onPick("reprogramar") }
        if (r.feesDue > 0) item("🤝", "Perdonar recargo (${Money.whole(r.feesDue, sym)})", "mas-perdonar", can) { onPick("perdonar") }
        item("📄", "Estado de cuenta (PDF)", "mas-estado") { onPick("estado") }
        if (r.active && com.vitrinapos.data.Hr.loginUsers(app.repo.users.value).isNotEmpty())
            item("🛵", "Cobrador: " + r.f.collectorName.ifBlank { "ninguno" }, "mas-cobrador", can) { onPick("cobrador") }
        r.f.saleId?.let { sid -> item("🧾", "Ver la venta del equipo", "mas-venta") { app.open(Screen.SaleDetail(sid)) } }
        if (r.active && r.balance > 0) item("📦", "Recuperar el equipo", "mas-recuperar", can) { onPick("recuperar") }
        if (r.active) item("↩️", "Anular y devolver el equipo", "mas-anular", can && app.can(Permission.VOID_SALES)) { onPick("anular") }
    }
}

// ================= Cobrar =================

private class CollectDone(val payId: Long, val amount: Long, val fee: Long)

/** Una línea del desglose (Saldar el fiado): el texto (con su explicación chiquita) y el monto. */
@Composable
private fun BreakLine(label: String, value: String, color: Color = Color.Unspecified, sub: String? = null, strong: Boolean = false, tag: String? = null,
                      top: Boolean = false, extra: (@Composable () -> Unit)? = null) {
    if (top) com.vitrinapos.ui.components.Divider()
    Row(Modifier.fillMaxWidth().padding(vertical = if (strong) 9.dp else 5.dp).let { m -> tag?.let { m.testTag(it) } ?: m }, verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(label, color = color, fontSize = if (strong) 16.sp else 14.sp, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Normal)
            sub?.let { Text(it, fontSize = 11.5.sp, color = AppTheme.extra.muted) }
            extra?.invoke()
        }
        Text(value, color = color, fontSize = if (strong) 16.sp else 14.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/**
 * La hoja de cobrar: 1 cuota, todo el saldo u otro monto (primero el recargo), cómo pagó y "Cobrar". Con "Todo el saldo" (o
 * desde Más → Saldar, [payoff]) es "Saldar el fiado": lo que falta, el recargo, el descuento por saldar antes (si está
 * encendido; quien maneja los fiados lo puede bajar o quitar) y el total.
 */
@Composable
fun FiadoCollectSheet(id: Long, payoff: Boolean = false, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    val row by produceState<Fiados.Row?>(null, id) { value = app.repo.fiadoRow(id) }
    val r = row ?: return
    var choice by remember { mutableStateOf(if (payoff) "todo" else "una") }
    var other by remember { mutableStateOf<Long?>(r.oneCuota) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<CollectDone?>(null) }
    // El descuento por saldar antes: null = el de la configuración; se puede bajar o quitar (permiso de fiados).
    var discountSet by remember { mutableStateOf<Long?>(null) }
    var editDiscount by remember { mutableStateOf(false) }
    val settle = choice == "todo"
    val maxDisc = Fiados.earlyDiscount(r, conf.cfg)
    val disc = if (settle) (discountSet ?: maxDisc).coerceIn(0, maxDisc) else 0L
    val amount = when (choice) { "una" -> r.oneCuota; "todo" -> r.owed - disc; else -> other ?: 0L }
    val split = Fiados.allocate(amount, r.feesDue, r.balance)
    done?.let { d -> CollectDoneSheet(r, d, onDismiss); return }
    val n = r.next
    SheetDialog(onDismiss = onDismiss, centerWhenWide = true, wideWidth = 460.dp, tag = "hoja-cobrar", footer = {
        Button(onClick = {
            if (busy || split == null) return@Button
            busy = true
            scope.launch {
                runCatching { app.repo.collectFiado(id, amount, split.fee, method, discount = disc) }
                    .onSuccess { done = CollectDone(it, amount, split.fee) }
                    .onFailure { app.toast(it.message ?: "No se pudo cobrar") }
                busy = false
            }
        }, enabled = split != null && !busy, modifier = Modifier.fillMaxWidth().height(54.dp).testTag("cobrar-fiado"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
            Text(if (busy) "Cobrando…" else if (settle) "Cobrar y saldar ${Money.whole(amount, sym)}" else "Cobrar ${Money.whole(amount, sym)}", fontWeight = FontWeight.Black, fontSize = 16.sp)
        }
        Text(if (settle) "El equipo queda pagado y se libera" else "Se imprime el recibo y se lo mandas por WhatsApp", fontSize = 12.sp, color = AppTheme.extra.muted,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }) { _ ->
        if (settle) {
            Text("Saldar el fiado", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text("${r.firstName} paga todo lo que falta hoy", fontSize = 13.sp, color = AppTheme.extra.muted)
        } else {
            Text(if (n != null) "Cobrar cuota ${n.c.n}" else "Cobrar recargo", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            Text("${r.f.clientName} · ${r.f.device}", fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        if (!payoff) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionCard(if (r.feesDue > 0) "1 cuota + recargo" else "1 cuota", Money.whole(r.oneCuota, sym), choice == "una", Modifier.weight(1f), tag = "opcion-una") { choice = "una" }
                OptionCard("Todo el saldo", Money.whole(r.owed - maxDisc, sym), choice == "todo", Modifier.weight(1f), tag = "opcion-todo") { choice = "todo" }
            }
            if (!settle) MoneyInput(if (choice == "otro") other else amount, { other = it; choice = "otro" }, "Otro monto",
                error = if (choice == "otro" && (other ?: 0) > r.owed) "Debe ${Money.whole(r.owed, sym)}" else null)
        }
        if (settle) {
            val left = r.states.count { it.status != Debts.Status.PAID }
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
                modifier = Modifier.fillMaxWidth().testTag("desglose-saldar")) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    BreakLine("Lo que falta ($left ${if (left == 1) "cuota" else "cuotas"})", Money.whole(r.balance, sym))
                    if (r.feesDue > 0) BreakLine("Recargo por atraso", Money.whole(r.feesDue, sym), FiadoColors.red)
                    if (maxDisc > 0) {
                        val can = app.can(Permission.FIADOS)
                        val sub = when {
                            disc == maxDisc -> "${conf.cfg.earlyPct} % del interés que falta"
                            disc == 0L -> "Quitado en este cobro (era ${Money.whole(maxDisc, sym)})"
                            else -> "Bajado en este cobro (hasta ${Money.whole(maxDisc, sym)})"
                        }
                        BreakLine("Descuento por saldar antes", if (disc > 0) "−${Money.whole(disc, sym)}" else Money.whole(0, sym), FiadoColors.green, sub, tag = "linea-descuento", extra = {
                            if (can) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 2.dp)) {
                                Text(if (editDiscount) "Listo" else "Cambiar", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = FiadoColors.green,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { editDiscount = !editDiscount }.testTag("cambiar-descuento"))
                                if (disc > 0) Text("Quitar", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { discountSet = 0; editDiscount = false }.testTag("quitar-descuento"))
                                else Text("Ponerlo otra vez", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = AppTheme.extra.muted,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { discountSet = null }.testTag("poner-descuento"))
                            }
                        })
                        if (editDiscount && can) MoneyInput(disc, { discountSet = (it ?: 0).coerceIn(0, maxDisc) }, "Descuento (hasta ${Money.whole(maxDisc, sym)})",
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag("monto-descuento"))
                    }
                    BreakLine("Total a cobrar", Money.whole(amount, sym), strong = true, top = true, tag = "total-saldar")
                }
            }
        } else if (r.feesDue > 0 && split != null) Text("De esto, ${Money.whole(split.fee, sym)} es recargo por atraso (se cobra primero, aparte) y ${Money.whole(split.cuota, sym)} va a las cuotas.",
            fontSize = 12.5.sp, color = FiadoColors.red, fontWeight = FontWeight.SemiBold)
        Text("¿Cómo pagó?", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(PaymentMethods.CASH, "💵", "Efectivo"), Triple(PaymentMethods.TRANSFER, "🏦", "Transferencia"), Triple(PaymentMethods.CARD, "💳", "Tarjeta")).forEach { (m, ic, l) ->
                OptionCard(l, null, method == m, Modifier.weight(1f), icon = ic, tag = "pago-$l") { method = m }
            }
        }
    }
}

/** Después de cobrar: el recibo (imprimir y WhatsApp). */
@Composable
private fun CollectDoneSheet(r0: Fiados.Row, d: CollectDone, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val row by produceState<Fiados.Row?>(null, d.payId) { value = app.repo.fiadoRow(r0.f.id) }
    val r = row ?: r0
    val pay = r.pays.firstOrNull { it.id == d.payId }
    suspend fun ticket(): Ticket? {
        val n = pay?.creditNumber ?: return null
        val rows = app.repo.creditReceipt(n)
        val sale = r.f.saleId?.let { app.repo.saleById(it) } ?: return null
        if (rows.isEmpty()) return null
        return Ticket.forCreditPayment(s, rows, r.f.clientName, mapOf(sale.id to sale.number), sale.balance, sale.balance + rows.sumOf { it.amount })
    }
    SheetDialog(onDismiss = onDismiss, centerWhenWide = true, wideWidth = 460.dp, tag = "cobro-listo", footer = {
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Listo", fontWeight = FontWeight.Bold) }
    }) { _ ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✅", fontSize = 40.sp)
            Text("Cobrado ${Money.whole(d.amount, sym)}", fontWeight = FontWeight.Black, fontSize = 20.sp)
            Text(if (r.owed <= 0) "¡${r.f.clientName} saldó su fiado!" else "Le falta ${Money.whole(r.owed, sym)}", color = AppTheme.extra.muted)
        }
        // WhatsApp automático: el recibo le llega solo (lo manda la nube al anotarse el cobro).
        if (app.waAutoFor(r0, com.vitrinapos.data.WhatsAppAuto.Tpl.RECEIPT)) Text("💬 El recibo le llega solo por WhatsApp", fontSize = 13.sp, color = FiadoColors.green,
            fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().testTag("recibo-automatico"), textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { scope.launch { ticket()?.let { app.print(it) } ?: app.toast("Este cobro fue solo de recargo: su ticket está en Ventas") } },
                modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("🖨️ Imprimir", fontWeight = FontWeight.Bold) }
            OutlinedButton(onClick = {
                app.fiadoWhatsApp(r, Fiados.receiptText(r, s.businessName, d.amount, d.fee, pay?.createdAt ?: Time.now(), pay?.creditNumber, sym, r.owed) +
                    (app.fiadoLink(r.f.number)?.let { "\nTus cuotas: $it" } ?: ""), "Recibo de ${Money.whole(d.amount, sym)}")
            }, modifier = Modifier.weight(1f).height(50.dp).testTag("recibo-whatsapp"), shape = RoundedCornerShape(14.dp)) { Text("💬 WhatsApp", fontWeight = FontWeight.Bold) }
        }
    }
}

// ================= Reprogramar, perdonar, anular y firmar =================

@Composable
private fun RescheduleDialog(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val today = Time.local(Time.now()).date
    var count by remember { mutableIntStateOf(r.cuotas.size - r.paidCount) }
    var freq by remember { mutableStateOf(r.f.freq) }
    var day by remember { mutableIntStateOf(r.f.freqDay.toInt()) }
    var first by remember { mutableStateOf(DatePick.format(Fiados.firstDue(today, r.f.freq, r.f.freqDay.toInt()))) }
    var reason by remember { mutableStateOf("") }
    val date = DatePick.parse(first)
    val split = Fiados.split(r.balance, count.coerceAtLeast(1))
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 520.dp, tag = "reprogramar", footer = {
        Button(onClick = {
            val d = date ?: return@Button
            scope.launch { runCatching { app.repo.rescheduleFiado(r.f.id, count, freq, day, d, reason) }.onSuccess { app.toast("Reprogramado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
        }, enabled = date != null && reason.isNotBlank() && count > 0, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Reprogramar", fontWeight = FontWeight.Black) }
    }) { _ ->
        Text("Reprogramar las cuotas", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("Lo que falta (${Money.whole(r.balance, sym)}) se reparte en un plan nuevo, sin interés nuevo. El recargo de hasta hoy se queda.", fontSize = 13.sp, color = AppTheme.extra.muted)
        FreqPicker(freq, day, { f, d -> freq = f; day = d; first = DatePick.format(Fiados.firstDue(today, f, d)) })
        com.vitrinapos.ui.components.QtyInput(count.toDouble(), { count = (it ?: 1.0).toInt().coerceIn(1, Fiados.MAX_CUOTAS) }, "Cuántas cuotas")
        DatePickerField(first, { first = it }, "Primera cuota", future = true, min = today)
        Text("${count} cuotas de ${Money.whole(split.first(), sym)}" + if (split.last() != split.first()) " (la última de ${Money.whole(split.last(), sym)})" else "",
            fontWeight = FontWeight.Bold, color = FiadoColors.green)
        TextInput(reason, { reason = it }, "¿Por qué? (queda en el historial)")
    }
}

@Composable
private fun WaiveDialog(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var amount by remember { mutableStateOf<Long?>(r.feesDue) }
    var reason by remember { mutableStateOf("") }
    com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = onDone, title = { Text("Perdonar recargo") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MoneyInput(amount, { amount = it }, "Cuánto se perdona")
            TextInput(reason, { reason = it }, "¿Por qué?")
        }
    }, confirmButton = {
        TextButton(enabled = (amount ?: 0) > 0 && reason.isNotBlank(), onClick = {
            scope.launch { runCatching { app.repo.waiveFiadoFees(r.f.id, amount ?: 0, reason) }.onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
        }) { Text("Perdonar") }
    }, dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } })
}

@Composable
private fun CancelDialog(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val paid = r.credits.sumOf { it.amount }
    var reason by remember { mutableStateOf("") }
    var restock by remember { mutableStateOf(true) }
    var refund by remember { mutableStateOf(false) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 520.dp, tag = "anular-fiado", footer = {
        Button(onClick = {
            scope.launch { runCatching { app.repo.cancelFiado(r.f.id, reason, refund, method, restock) }.onSuccess { app.toast("Fiado anulado"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
        }, enabled = reason.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.red, contentColor = Color.White)) { Text("Anular el fiado", fontWeight = FontWeight.Black) }
    }) { _ ->
        Text("Anular y devolver el equipo", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("Lo que falta (${Money.whole(r.balance, sym)}) deja de deberse. Es una devolución de la venta del equipo.", fontSize = 13.sp, color = AppTheme.extra.muted)
        Text("¿El equipo volvió?", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionCard("Sí", "vuelve al inventario", restock, Modifier.weight(1f)) { restock = true }
            OptionCard("No", "dañado o perdido", !restock, Modifier.weight(1f)) { restock = false }
        }
        Text("Lo que ya pagó (${Money.whole(paid, sym)})", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionCard("Se queda", "en el negocio", !refund, Modifier.weight(1f)) { refund = false }
            OptionCard("Se le devuelve", null, refund, Modifier.weight(1f)) { refund = true }
        }
        if (refund) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(PaymentMethods.CASH to "Efectivo", PaymentMethods.TRANSFER to "Transferencia", PaymentMethods.SALDO to "Saldo a favor").forEach { (m, l) ->
                OptionCard(l, null, method == m, Modifier.weight(1f)) { method = m }
            }
        }
        TextInput(reason, { reason = it }, "Motivo (queda en el historial)")
    }
}

@Composable
private fun SignContractDialog(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var who by remember { mutableStateOf(if (r.f.signClient.isBlank()) "cliente" else "negocio") }
    com.vitrinapos.ui.components.SignatureDialog(
        if (who == "cliente") "Firma del cliente" else "Firma del negocio",
        if (who == "cliente") r.f.clientName else app.settingsNow.businessName,
        landscape = !app.platform.isDesktop,
        onSave = { strokes ->
            scope.launch {
                runCatching { app.repo.signFiadoAs(r.f.id, who, strokes) }.onFailure { app.toast(it.message ?: "No se pudo") }
                if (who == "cliente" && r.f.signSeller.isBlank()) who = "negocio" else onDone()
            }
        },
        onDismiss = onDone,
    )
}

private suspend fun com.vitrinapos.data.Repository.signFiadoAs(id: Long, who: String, strokes: String) =
    signFiado(id, if (who == "cliente") strokes else "", if (who == "cliente") "" else strokes)

/** Frecuencia: semanal (con el día), quincenal (15 y 30) o mensual (con el día del mes). */
@Composable
internal fun FreqPicker(freq: String, day: Int, onChange: (String, Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OptionCard("Semanal", if (freq == Fiados.WEEKLY) Fiados.freqText(Fiados.WEEKLY, day) else "cada semana", freq == Fiados.WEEKLY, Modifier.weight(1f), tag = "frecuencia-semanal") {
            onChange(Fiados.WEEKLY, if (freq == Fiados.WEEKLY) day else 5)
        }
        OptionCard("Quincenal", "15 y 30", freq == Fiados.BIWEEKLY, Modifier.weight(1f), tag = "frecuencia-quincenal") { onChange(Fiados.BIWEEKLY, 0) }
        OptionCard("Mensual", if (freq == Fiados.MONTHLY && day in 1..31) "día $day" else "cada mes", freq == Fiados.MONTHLY, Modifier.weight(1f), tag = "frecuencia-mensual") {
            onChange(Fiados.MONTHLY, if (freq == Fiados.MONTHLY && day in 1..31) day else Time.local(Time.now()).date.dayOfMonth.coerceAtMost(28))
        }
    }
    if (freq == Fiados.WEEKLY) Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("L", "M", "M", "J", "V", "S", "D").forEachIndexed { i, l ->
            val on = day == i + 1
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).background(if (on) FiadoColors.green else MaterialTheme.colorScheme.surfaceVariant)
                .clickable { onChange(Fiados.WEEKLY, i + 1) }, contentAlignment = Alignment.Center) {
                Text(l, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = if (on) Color.White else AppTheme.extra.muted)
            }
        }
    }
    if (freq == Fiados.MONTHLY) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Día del mes", fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { onChange(Fiados.MONTHLY, (day - 1).let { if (it < 1) 31 else it }) }) { Text("−", fontSize = 18.sp) }
        Text("$day", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        TextButton(onClick = { onChange(Fiados.MONTHLY, (day % 31) + 1) }) { Text("+", fontSize = 18.sp) }
    }
}

// ================= Reportes =================

@Composable
fun FiadoReportsScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    var monthShift by remember { mutableIntStateOf(0) }
    val today = Time.local(Time.now()).date
    val (y, m) = DatePick.shiftMonth(today.year, today.monthNumber, monthShift)
    val from = Time.startOfDay(LocalDate(y, m, 1))
    val (y2, m2) = DatePick.shiftMonth(y, m, 1)
    val to = Time.startOfDay(LocalDate(y2, m2, 1))
    val version by app.repo.fiadosVersion.collectAsState()
    val rep by produceState<com.vitrinapos.data.FiadoReport?>(null, from, version) { value = app.repo.fiadoReport(from, to) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Reportes · Fiados", subtitle = DatePick.monthTitle(y, m).replaceFirstChar { it.uppercase() }, onBack = { app.back() }) {
            TextButton(onClick = { monthShift-- }) { Text("‹", fontSize = 20.sp) }
            TextButton(onClick = { if (monthShift < 0) monthShift++ }, enabled = monthShift < 0) { Text("›", fontSize = 20.sp) }
            FiadoExportButton()
        }
        val r = rep ?: return@Column
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 6.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val tiles = listOf<@Composable (Modifier) -> Unit>(
                    { StatTile("Por cobrar", Money.whole(r.owed, sym), "${r.active} activos", it) },
                    { StatTile("Cobrado", Money.whole(r.collected, sym), if (monthShift == 0) "este mes" else "en el mes", it, FiadoColors.green) },
                    { StatTile("En atraso", Money.whole(r.lateAmount, sym), "${r.lateClients} ${if (r.lateClients == 1) "cliente" else "clientes"}", it, if (r.lateAmount > 0) FiadoColors.red else Color.Unspecified) },
                    { StatTile("Ganancia por interés", Money.whole(Math.round(r.interestEarned / 100.0) * 100, sym), "+ ${Money.whole(r.feesEarned, sym)} de recargos", it) },
                )
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { tiles.forEach { t -> t(Modifier.weight(1f)) } }
                else { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { tiles[0](Modifier.weight(1f)); tiles[1](Modifier.weight(1f)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { tiles[2](Modifier.weight(1f)); tiles[3](Modifier.weight(1f)) } }
                val late: @Composable (Modifier) -> Unit = { mod ->
                    FiadoPanel(mod.testTag("atraso-por-dias")) {
                        Text("Atraso por días", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        Fiados.bucketNames.forEachIndexed { i, name ->
                            if (i > 0) com.vitrinapos.ui.components.Divider()
                            val (n, a) = r.buckets[i]
                            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                                Text(name, Modifier.weight(1f), fontSize = 14.5.sp)
                                Text(if (n == 0) "0" else "$n · ${Money.whole(a, sym)}", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = if (i == 2 && n > 0) FiadoColors.red else Color.Unspecified)
                            }
                        }
                        com.vitrinapos.ui.components.Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                            Text("Saldados en el mes", Modifier.weight(1f), fontSize = 14.5.sp)
                            Text("${r.settledCount}", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = FiadoColors.green)
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text("Fiados nuevos en el mes", Modifier.weight(1f), fontSize = 14.5.sp)
                            Text("${r.newCount} · ${Money.whole(r.newAmount, sym)}", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                        }
                    }
                }
                val reminders: @Composable (Modifier) -> Unit = { mod ->
                    FiadoPanel(mod.testTag("recordatorios"), onClick = if (app.allows(Screen.FiadoSettings)) ({ app.open(Screen.FiadoSettings) }) else null) {
                        Text("Recordatorios automáticos", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        val c = conf.cfg
                        Text("Salen cada día a las ${Fiados.hourText(c.remindHour)}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        listOf(Triple("💬", "1 día antes", c.remindBefore), Triple("💬", "El día del pago", c.remindDay),
                            Triple("💬", "Cada ${c.lateEvery} ${if (c.lateEvery == 1) "día" else "días"} de atraso", c.remindLate), Triple("✉️", "Recibo por correo al pagar", c.receiptMail),
                        ).forEachIndexed { i, (ic, l, on) ->
                            if (i > 0) com.vitrinapos.ui.components.Divider()
                            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                                Text("$ic  $l", Modifier.weight(1f), fontSize = 14.5.sp)
                                Text(if (on) "Encendido" else "Apagado", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = if (on) FiadoColors.green else AppTheme.extra.muted)
                            }
                        }
                        Text("Los correos (y el WhatsApp automático, si está conectado) los manda la nube cada mañana; si no, el WhatsApp sale con \"Recordar\" en el tablero.",
                            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { late(Modifier.weight(1.15f)); reminders(Modifier.weight(1f)) }
                else { late(Modifier.fillMaxWidth()); reminders(Modifier.fillMaxWidth()) }
                // Mejoras (90): las comisiones de los vendedores, los pagos de más por devolver y los mensajes de los clientes.
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { CommissionsPanel(from, to, Modifier.weight(1f)); RefundsMessagesPanel(Modifier.weight(1f)) }
                else { CommissionsPanel(from, to, Modifier.fillMaxWidth()); RefundsMessagesPanel(Modifier.fillMaxWidth()) }
            }
        }
    }
}

// ================= Configuración =================

@Composable
fun FiadoSettingsScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    var c by remember(conf) { mutableStateOf(conf.cfg) }
    var on by remember(conf) { mutableStateOf(conf.on) }
    var rate by remember(conf) { mutableStateOf(Debts.pct(conf.cfg.rate).removeSuffix(" %")) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Fiados de equipos", subtitle = "Configuración", onBack = { app.back() })
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp).widthIn(max = 1100.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FiadoPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Fiados de equipos", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        Text("Fiar celulares en cuotas con contrato, recordatorios y la página del cliente", fontSize = 13.sp, color = AppTheme.extra.muted)
                    }
                    Switch(on, { on = it }, modifier = Modifier.testTag("modulo-fiados"))
                }
            }
            FiadoPanel(Modifier.fillMaxWidth()) {
                Text("Lo que sale de entrada en un fiado nuevo", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(rate, { rate = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) }, "Interés (% de lo financiado)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
                    MoneyInput(c.lateFee, { c = c.copy(lateFee = it ?: 0) }, "Recargo por día de atraso", Modifier.weight(1f))
                }
                com.vitrinapos.ui.components.QtyInput(c.graceDays.toDouble(), { c = c.copy(graceDays = (it ?: 0.0).toInt().coerceIn(0, 30)) }, "Días de gracia antes del recargo")
                Spacer(Modifier.height(8.dp))
                FreqPicker(c.freq, if (c.freq == Fiados.WEEKLY) c.weekday else c.monthDay) { f, d ->
                    c = when (f) { Fiados.WEEKLY -> c.copy(freq = f, weekday = d); Fiados.MONTHLY -> c.copy(freq = f, monthDay = d); else -> c.copy(freq = f) }
                }
            }
            // Saldar antes y Recordatorios: lado a lado en la computadora, una debajo de otra en el celular.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val early: @Composable (Modifier) -> Unit = { m -> EarlyPanel(c, sym, m) { c = it } }
                val remind: @Composable (Modifier) -> Unit = { m -> RemindPanel(c, m) { c = it } }
                if (maxWidth >= 900.dp) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { early(Modifier.weight(1f)); remind(Modifier.weight(1f)) }
                else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { early(Modifier.fillMaxWidth()); remind(Modifier.fillMaxWidth()) }
            }
            // Mejoras (90): revisar al cliente, las reglas por tipo de equipo, la comisión, el valor de lo recuperado y el resumen del dueño.
            CheckClientPanel(c, Modifier.fillMaxWidth()) { c = it }
            DeviceRulesPanel(c, sym, Modifier.fillMaxWidth()) { c = it }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val com1: @Composable (Modifier) -> Unit = { m -> CommissionRecoverPanel(c, m) { c = it } }
                val sum1: @Composable (Modifier) -> Unit = { m -> DailySummaryPanel(c, m) { c = it } }
                if (maxWidth >= 900.dp) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { com1(Modifier.weight(1f)); sum1(Modifier.weight(1f)) }
                else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { com1(Modifier.fillMaxWidth()); sum1(Modifier.fillMaxWidth()) }
            }
            FiadoPanel(Modifier.fillMaxWidth()) {
                Text("Página del cliente", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("\"Pagar mi cuota\" usa los enlaces de pago del negocio (Más → Cobros en línea). Con transferencia, el cliente sube la foto del comprobante y tú lo apruebas aquí.",
                    fontSize = 12.5.sp, color = AppTheme.extra.muted)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("🏦 \"Pagué por transferencia\"", Modifier.weight(1f), fontSize = 14.5.sp); Switch(c.transfer, { c = c.copy(transfer = it) })
                }
                if (c.transfer) TextInput(c.transferInfo, { c = c.copy(transferInfo = it.take(300)) }, "A dónde transferir (banco, cuenta y a nombre de quién)", singleLine = false, minLines = 2)
            }
            FiadoPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cláusulas del contrato", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { c = c.copy(clauses = Fiados.DEFAULT_CLAUSES) }) { Text("Las de siempre") }
                }
                Text("Una por línea. {recargo} y {gracia} se llenan solos con los números de cada fiado.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                TextInput(c.clauses, { c = c.copy(clauses = it.take(4_000)) }, "Cláusulas", singleLine = false, minLines = 6)
                Text("Vista: " + Fiados.clauses(c.clauses, c.lateFee, c.graceDays, sym, Fiados.earlyOf(c)).getOrNull(2).orEmpty(), fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        Surface(shadowElevation = 8.dp) {
            Button(onClick = {
                val parsed = rate.toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0
                scope.launch { runCatching { app.repo.saveFiadoConf(c.copy(rate = parsed), on) }.onSuccess { app.toast("Guardado"); app.back() }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
            }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp).testTag("guardar-config-fiados"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Guardar", fontWeight = FontWeight.Black) }
        }
    }
}

/** Una fila de la configuración: el título (con su explicación chiquita) y su control a la derecha; raya fina arriba. */
@Composable
private fun CfgRow(title: String, sub: String? = null, first: Boolean = false, control: @Composable () -> Unit) {
    if (!first) com.vitrinapos.ui.components.Divider()
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            sub?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.muted) }
        }
        control()
    }
}

/** Saldar antes: el descuento (apagado de entrada) y cuánto del interés que falta se rebaja. */
@Composable
private fun EarlyPanel(c: Fiados.Config, sym: String, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    FiadoPanel(modifier.testTag("config-saldar")) {
        Text("Saldar antes", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        CfgRow("Descuento por saldar antes", "Si el cliente paga todo de una vez, se rebaja parte del interés que falta", first = true) {
            Switch(c.earlyDiscount, { onChange(c.copy(earlyDiscount = it)) }, modifier = Modifier.testTag("descuento-saldar"))
        }
        if (c.earlyDiscount) {
            val pcts: @Composable () -> Unit = { FiadoSegment(Fiados.earlyPcts.map { Triple("$it", "$it %", null) }, "${c.earlyPct}") { onChange(c.copy(earlyPct = it.toInt())) } }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // En el celular, las opciones debajo del texto (no caben al lado).
                if (maxWidth >= 440.dp) Column { CfgRow("Cuánto del interés que falta", control = pcts) }
                else Column {
                    com.vitrinapos.ui.components.Divider()
                    Text("Cuánto del interés que falta", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp))
                    pcts()
                }
            }
            Text(Fiados.earlyExample(c.earlyPct, sym), fontSize = 13.sp, color = FiadoColors.green, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FiadoColors.green.copy(alpha = 0.1f)).padding(horizontal = 12.dp, vertical = 10.dp))
            Text("Cuenta solo el interés de las cuotas que todavía no han vencido. La cláusula del contrato lo dice sola.", fontSize = 12.sp, color = AppTheme.extra.muted,
                modifier = Modifier.padding(top = 8.dp))
        } else Text("Apagado: si paga todo antes, paga lo que falta completo (como dice el contrato).", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Recordatorios: la hora a la que salen, cuáles se mandan y el recibo por correo. */
@Composable
private fun RemindPanel(c: Fiados.Config, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    FiadoPanel(modifier.testTag("config-recordatorios")) {
        Text("Recordatorios", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        CfgRow("Hora de los recordatorios", "Los correos salen cada día a esta hora (la del negocio)", first = true) {
            com.vitrinapos.ui.components.PillSelect(Fiados.hourText(c.remindHour), Fiados.remindHours.toList(), Fiados::hourText, "hora-recordatorios") { onChange(c.copy(remindHour = it)) }
        }
        CfgRow("1 día antes") { Switch(c.remindBefore, { onChange(c.copy(remindBefore = it)) }) }
        CfgRow("El día del pago") { Switch(c.remindDay, { onChange(c.copy(remindDay = it)) }) }
        CfgRow("Cada ${c.lateEvery} ${if (c.lateEvery == 1) "día" else "días"} de atraso", if (c.remindLate) "Toca − o + para cambiar cada cuántos días" else null) {
            if (c.remindLate) Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onChange(c.copy(lateEvery = (c.lateEvery - 1).coerceAtLeast(1))) }) { Text("−", fontSize = 18.sp) }
                TextButton(onClick = { onChange(c.copy(lateEvery = (c.lateEvery + 1).coerceAtMost(30))) }) { Text("+", fontSize = 18.sp) }
            }
            Switch(c.remindLate, { onChange(c.copy(remindLate = it)) })
        }
        CfgRow("Recibo por correo al cobrar") { Switch(c.receiptMail, { onChange(c.copy(receiptMail = it)) }) }
        com.vitrinapos.ui.components.Divider()
        WaAutoRow(Modifier.padding(top = 4.dp))
    }
}

/** La tarjeta de Reportes que lleva a Reportes · Fiados. */
@Composable
fun FiadoReportCard() {
    val app = LocalAppState.current
    if (!app.fiadosShown() || !app.allows(Screen.FiadoReports)) return
    com.vitrinapos.ui.components.AppCard(onClick = { app.open(Screen.FiadoReports) }, padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), modifier = Modifier.testTag("tarjeta-reporte-fiados")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📱", fontSize = 20.sp); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Fiados de equipos", fontWeight = FontWeight.Bold)
                Text("Cartera, cobrado, atrasos y ganancia por interés", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text("›", fontSize = 20.sp, color = AppTheme.extra.muted)
        }
    }
}

/**
 * La fila de Configuración → Módulos: encender o apagar Fiados de equipos (se guarda al tocarla) y "Configurar". Sale en las
 * tiendas de celulares, los talleres y "Otro", si está encendido o ya hay fiados, o si el panel lo activó como extra.
 */
@Composable
fun FiadoModuleRow(businessType: String, extras: Collection<String>?, planModules: Collection<String>?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val conf by app.repo.fiadoConf.collectAsState()
    val used = app.repo.fiadosVersion.collectAsState().value > 0
    if (!Fiados.rowShown(businessType, conf.on, used, extras)) return
    if (planModules != null && com.vitrinapos.data.PlanModules.FIADOS !in planModules && !conf.on) {
        LockedSwitchRow("Fiados de equipos", "Celulares en cuotas con contrato, recordatorios y la página del cliente", "Pide que lo activen") { app.open(Screen.MyPlan) }
        return
    }
    SwitchRow("Fiados de equipos", if (!conf.on && used) "Hay fiados: se esconden de los menús, no se borran" else "Celulares en cuotas con contrato, recordatorios y la página del cliente", conf.on) { on ->
        scope.launch { runCatching { app.repo.saveFiadoConf(conf.cfg, on) }.onFailure { app.toast(it.message ?: "No se pudo") } }
    }
    if (conf.on && app.allows(Screen.FiadoSettings)) TextButton(onClick = { app.open(Screen.FiadoSettings) }, modifier = Modifier.testTag("configurar-fiados")) {
        Text("Configurar fiados (interés, recargo, recordatorios y contrato) ›", fontWeight = FontWeight.Bold)
    }
}
