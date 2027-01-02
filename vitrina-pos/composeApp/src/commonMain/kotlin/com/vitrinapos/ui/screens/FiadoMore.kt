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
import androidx.compose.foundation.shape.CircleShape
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
import com.vitrinapos.Screen
import com.vitrinapos.data.AuthAction
import com.vitrinapos.data.Banks
import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.cancelFiado
import com.vitrinapos.data.clientMessages
import com.vitrinapos.data.fiadoCollectedToday
import com.vitrinapos.data.fiadoCommissions
import com.vitrinapos.data.fiadoHistory
import com.vitrinapos.data.fiadoOverpays
import com.vitrinapos.data.fiadoRoute
import com.vitrinapos.data.fiadoSheets
import com.vitrinapos.data.fiadoStatement
import com.vitrinapos.data.fiadoToday
import com.vitrinapos.data.recoverFiado
import com.vitrinapos.data.refundFiadoOverpay
import com.vitrinapos.data.setClientMsg
import com.vitrinapos.data.setFiadoCollector
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AdminAuthDialog
import com.vitrinapos.ui.components.FiadoColors
import com.vitrinapos.ui.components.FiadoPanel
import com.vitrinapos.ui.components.InitialsBubble
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.OptionCard
import com.vitrinapos.ui.components.PillSelect
import com.vitrinapos.ui.components.RiskCard
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SheetDialog
import com.vitrinapos.ui.components.DotChip
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Fiados de equipos, mejoras (90) =================
// Recuperar el equipo, anular quedándose una parte, el cobrador, el estado de cuenta en PDF, la ruta de cobro, la tarjeta de
// Inicio, los reportes nuevos (Excel, comisiones, pagos de más y mensajes de clientes) y su configuración (maqueta aprobada).

/** Para las capturas y las pruebas: abrir una de las hojas nuevas de la ficha. */
object FiadoMorePreview {
    var sheet: String? = null
    fun reset() { sheet = null }
}

/** "Ver" de la tarjeta de Inicio: el tablero abre con "Para cobrar hoy" (hoy y atrasados). */
object FiadoNav {
    var filter: String? = null
    fun take(): String? = filter.also { filter = null }
}

// ---------------- El historial del cliente en la ficha ----------------

/** Revisar al cliente (90) en la ficha: su historial con el negocio y la etiqueta (este fiado también cuenta). */
@Composable
internal fun ClientRiskCard(r: Fiados.Row) {
    val app = LocalAppState.current
    val conf by app.repo.fiadoConf.collectAsState()
    val version by app.repo.fiadosVersion.collectAsState()
    if (!conf.cfg.checkClient) return
    val h by produceState<Fiados.History?>(null, r.f.id, version) { value = app.repo.fiadoHistory(r.f.clientId, r.f.clientPhone) }
    h?.let { RiskCard(it, showReason = false) }
}

// ---------------- Recuperar el equipo ----------------

/**
 * "Recuperar el equipo": cómo está (bueno, regular, dañado), a cuánto vuelve al inventario como usado (de entrada el % de la
 * configuración, se puede cambiar), las cuentas (debía, valor del equipo, le queda) y qué pasa con lo que queda: se sigue
 * cobrando o se perdona (con el PIN o el carnet del dueño).
 */
@Composable
internal fun RecoverSheet(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    var cond by remember { mutableStateOf(Fiados.GOOD_COND) }
    var value by remember { mutableStateOf<Long?>(Fiados.recoverValue(r.f.price, Fiados.GOOD_COND, conf.cfg).coerceAtMost(r.balance)) }
    var edited by remember { mutableStateOf(false) }
    var forgive by remember { mutableStateOf(false) }
    var authorizing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val m = Fiados.recoverMath(r, value ?: 0)
    fun run(who: String) {
        busy = true
        scope.launch {
            runCatching { app.repo.recoverFiado(r.f.id, cond, m.value, forgive, "", who) }
                .onSuccess { app.toast("Equipo recuperado: volvió al inventario como usado"); onDone() }
                .onFailure { app.toast(it.message ?: "No se pudo") }
            busy = false
        }
    }
    if (authorizing) AdminAuthDialog("Perdonar lo que falta", "Se perdonan ${Money.whole(m.left, sym)} de ${r.f.clientName}.", AuthAction.FIADO_FORGIVE, "${r.code} · ${r.f.clientName}",
        onAuthorized = { who -> authorizing = false; run(who.ifBlank { (app.repo.currentUser.value?.name ?: "Dueño") }) }, onDismiss = { authorizing = false })
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 480.dp, tag = "recuperar-equipo", footer = {
        Button(onClick = { if (forgive && m.left > 0) authorizing = true else run("") }, enabled = !busy && (value ?: -1) >= 0 && (value ?: 0) <= r.balance,
            modifier = Modifier.fillMaxWidth().height(54.dp).testTag("confirmar-recuperar"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
            Text(if (busy) "Guardando…" else "Recuperar el equipo", fontWeight = FontWeight.Black, fontSize = 16.sp)
        }
    }) { _ ->
        Text("Recuperar el equipo", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text("El cliente devuelve el ${r.f.device}", fontSize = 13.sp, color = AppTheme.extra.muted)
        Text("¿Cómo está?", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.padding(top = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Fiados.conditions.forEach { c ->
                OptionCard(Fiados.conditionName(c), null, cond == c, Modifier.weight(1f), tag = "estado-$c") {
                    cond = c
                    if (!edited) value = Fiados.recoverValue(r.f.price, c, conf.cfg).coerceAtMost(r.balance)
                }
            }
        }
        MoneyInput(value, { value = it; edited = true }, "Vuelve al inventario como usado, a", Modifier.fillMaxWidth().testTag("valor-equipo"),
            error = if ((value ?: 0) > r.balance) "Hasta lo que falta (${Money.whole(r.balance, sym)})" else null)
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                MathLine("Debía", Money.whole(m.owed, sym))
                MathLine("Valor del equipo", "−" + Money.whole(m.value, sym))
                com.vitrinapos.ui.components.Divider()
                MathLine("Le queda por pagar", Money.whole(m.left, sym), strong = true, tag = "le-queda")
            }
        }
        if (m.left > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionCard("Cobrar lo que falta", "sigue en Por cobrar", !forgive, Modifier.weight(1f), tag = "cobrar-resto") { forgive = false }
            OptionCard("Perdonarlo", "pide PIN", forgive, Modifier.weight(1f), tag = "perdonar-resto") { forgive = true }
        }
    }
}

@Composable
private fun MathLine(label: String, value: String, strong: Boolean = false, tag: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (strong) 8.dp else 5.dp).let { m -> tag?.let { m.testTag(it) } ?: m }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = if (strong) 16.sp else 14.5.sp, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Text(value, fontSize = if (strong) 16.sp else 14.5.sp, fontWeight = FontWeight.ExtraBold)
    }
}

// ---------------- Anular y devolver el equipo ----------------

/**
 * "Anular y devolver el equipo": lo que pagó, lo que se queda el negocio por el uso (de entrada 0) y lo que se le devuelve,
 * cómo se le devuelve y si el equipo volvió. Con factura electrónica, la nota de crédito es por todo menos lo que se queda.
 */
@Composable
internal fun CancelKeepSheet(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val paid = r.credits.sumOf { it.amount }
    var keep by remember { mutableStateOf<Long?>(0) }
    var method by remember { mutableStateOf(PaymentMethods.CASH) }
    var restock by remember { mutableStateOf(true) }
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val k = (keep ?: 0).coerceIn(0, paid)
    val back = paid - k
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 500.dp, tag = "anular-fiado", footer = {
        Button(onClick = {
            busy = true
            scope.launch {
                runCatching { app.repo.cancelFiado(r.f.id, reason, back > 0, method, restock, k) }
                    .onSuccess { app.toast(if (back > 0) "Fiado anulado: se le devolvió ${Money.whole(back, sym)}" else "Fiado anulado"); onDone() }
                    .onFailure { app.toast(it.message ?: "No se pudo") }
                busy = false
            }
        }, enabled = reason.isNotBlank() && !busy && (keep ?: 0) <= paid, modifier = Modifier.fillMaxWidth().height(54.dp).testTag("confirmar-anular"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
            Text(if (busy) "Guardando…" else if (back > 0) "Anular y devolver ${Money.whole(back, sym)}" else "Anular el fiado", fontWeight = FontWeight.Black, fontSize = 16.sp)
        }
    }) { _ ->
        Text("Anular y devolver el equipo", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text("El cliente devuelve el equipo y se anula el fiado. Lo que falta (${Money.whole(r.balance, sym)}) deja de deberse.", fontSize = 13.sp, color = AppTheme.extra.muted)
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                MathLine("Pagó", Money.whole(paid, sym))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Se queda el negocio por el uso", fontSize = 14.5.sp)
                        if (app.settings.fiscalEnabled) Text("con factura electrónica: nota de crédito por el resto", fontSize = 11.5.sp, color = AppTheme.extra.muted)
                    }
                    MoneyInput(keep, { keep = it }, "Se queda", Modifier.width(150.dp).testTag("se-queda"), error = if ((keep ?: 0) > paid) "Hasta ${Money.whole(paid, sym)}" else null)
                }
                com.vitrinapos.ui.components.Divider()
                MathLine("Se le devuelve", Money.whole(back, sym), strong = true, tag = "se-devuelve")
            }
        }
        if (back > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(PaymentMethods.CASH, "💵", "Efectivo"), Triple(PaymentMethods.TRANSFER, "🏦", "Transferencia"), Triple(PaymentMethods.SALDO, "🪙", "Saldo a favor")).forEach { (m, ic, l) ->
                OptionCard(l, null, method == m, Modifier.weight(1f), icon = ic, tag = "devolver-$l") { method = m }
            }
        }
        Text("¿El equipo volvió?", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionCard("Sí", "vuelve al inventario", restock, Modifier.weight(1f)) { restock = true }
            OptionCard("No", "dañado o perdido", !restock, Modifier.weight(1f)) { restock = false }
        }
        TextInput(reason, { reason = it }, "Motivo (queda en el historial)", Modifier.fillMaxWidth().testTag("motivo-anular"))
    }
}

// ---------------- El cobrador ----------------

@Composable
internal fun CollectorDialog(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    val people = com.vitrinapos.data.Hr.loginUsers(users).filter { it.active == 1L }
    com.vitrinapos.ui.components.AppAlertDialog(onDismissRequest = onDone, title = { Text("¿Quién cobra este fiado en la ruta?") }, text = {
        Column {
            (listOf<com.vitrinapos.db.AppUser?>(null) + people).forEach { u ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                    scope.launch { runCatching { app.repo.setFiadoCollector(r.f.id, u?.id, u?.name.orEmpty()) }.onSuccess { onDone() }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }.padding(vertical = 12.dp, horizontal = 6.dp).testTag("cobrador-${u?.id ?: 0}"), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (u?.id == r.f.collectorId) "●" else "○", color = FiadoColors.green, fontWeight = FontWeight.Black)
                    Spacer(Modifier.width(10.dp))
                    Text(u?.name ?: "Ninguno (lo cobra la tienda)", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDone) { Text("Cerrar") } })
}

// ---------------- El estado de cuenta en PDF ----------------

/** El estado de cuenta (A4): el negocio y su logo, el cliente, el equipo, pagado / falta / próxima y la tabla de pagos. */
suspend fun AppState.fiadoStatementPdf(r: Fiados.Row): java.io.File {
    val s = settingsNow
    val sym = s.currencySymbol
    val f = r.f
    val logo = repo.imageFile(s.logoPath)
    val lines = repo.fiadoStatement(f)
    return withContext(platform.io) {
        val safe = java.text.Normalizer.normalize(f.clientName, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^A-Za-z0-9 ._-]"), "").trim()
        val file = java.io.File(repo.docsDir, "Estado de cuenta ${r.code} $safe.pdf")
        platform.writePdf(file) { p ->
            val w = p.pageWidth
            val m = 56f
            var y = 64f
            p.text(m, y, "Estado de cuenta", 18f, bold = true); y += 18f
            p.text(m, y, "${s.businessName} · ${r.code} · ${Time.longDate(Time.now())}", 10f, color = 0xFF6B7471)
            if (logo != null && logo.exists()) runCatching { p.image(logo, w - m - 50f, 40f, 50f, 50f) }
            else {
                p.rect(w - m - 48f, 40f, 48f, 48f, 0xFF1C2A44)
                p.text(w - m - 24f, 70f, s.businessName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(), 15f, bold = true,
                    color = 0xFFF5B83D, align = PdfCanvas.TextAlign.Center)
            }
            y += 26f
            p.text(m, y, f.clientName, 11.5f, bold = true)
            p.text(m + p.textWidth(f.clientName, 11.5f, true) + 6f, y, "· ${f.device}" + Fiados.extras(f.extras).joinToString("") { " + ${it.name}" }, 11.5f)
            y += 26f
            val next = r.next?.takeIf { r.active }
            listOf("Pagado" to Money.whole(r.credits.sumOf { it.amount }, sym), "Falta" to Money.whole(r.owed, sym),
                "Próxima" to (next?.let { "${DatePick.dayMonth(it.c.due)} · ${Money.whole(it.left, sym)}" } ?: "—")).forEachIndexed { i, (l, v) ->
                val x = m + i * 150f
                p.text(x, y, l, 9.5f, color = 0xFF6B7471)
                p.text(x, y + 16f, v, 13f, bold = true)
            }
            y += 44f
            p.text(m, y, "Fecha", 10f, bold = true, color = 0xFF55605C)
            p.text(m + 110f, y, "Detalle", 10f, bold = true, color = 0xFF55605C)
            p.text(w - m, y, "Monto", 10f, bold = true, color = 0xFF55605C, align = PdfCanvas.TextAlign.Right)
            y += 8f; p.line(m, y, w - m, y, 0xFFE2E6E4, 0.8f); y += 16f
            for (l in lines) {
                if (y > p.pageHeight - 70f) break
                p.text(m, y, DatePick.format(Time.local(l.at).date), 10.5f)
                p.text(m + 110f, y, l.detail, 10.5f)
                p.text(w - m, y, (if (l.amount < 0) "−" else "") + Money.whole(kotlin.math.abs(l.amount), sym), 10.5f, align = PdfCanvas.TextAlign.Right,
                    color = if (l.amount < 0) 0xFF0F7A69 else 0xFF1B1F1E)
                y += 8f; p.line(m, y, w - m, y, 0xFFEEF0EF, 0.6f); y += 16f
            }
            y += 6f
            p.text(m, y, "Total pagado", 11f, bold = true)
            p.text(w - m, y, Money.whole(r.credits.sumOf { it.amount } + r.pays.filter { it.status == Banks.OK }.sumOf { it.fee }, sym), 11f, bold = true, align = PdfCanvas.TextAlign.Right)
            p.text(w / 2, p.pageHeight - 40f, "Hecho con Vitrina POS · ${Time.dateTime(Time.now())}", 8f, color = 0xFF6B7572, align = PdfCanvas.TextAlign.Center)
        }
        file
    }
}

/** Abrir, compartir por WhatsApp o correo, o imprimir el estado de cuenta. */
@Composable
internal fun StatementSheet(r: Fiados.Row, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 440.dp, tag = "estado-cuenta") { _ ->
        Text("Estado de cuenta", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text("Lo pagado, lo que falta y cada pago (con recargos y descuentos), en PDF.", fontSize = 13.sp, color = AppTheme.extra.muted)
        @Composable fun act(icon: String, text: String, tag: String, go: suspend (java.io.File) -> Unit) {
            OutlinedButton(onClick = { scope.launch { runCatching { go(app.fiadoStatementPdf(r)) }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(50.dp).testTag(tag)) { Text("$icon  $text", fontWeight = FontWeight.Bold) }
        }
        act("📄", "Ver e imprimir", "estado-ver") { app.openPdf(it, "Estado de cuenta ${r.code}"); onDone() }
        act("💬", "Mandar por WhatsApp o correo", "estado-compartir") { app.platform.shareFile(it, "application/pdf", "Estado de cuenta ${r.code}") }
        app.fiadoLink(r.f.number)?.let { link ->
            Text("También lo puede ver y guardar desde su página: $link", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

// ---------------- Mensajes del cliente en la ficha ----------------

/** Lo que el cliente escribió por WhatsApp (90), en los mensajes de la ficha. */
@Composable
internal fun ClientMsgsOf(r: Fiados.Row) {
    val app = LocalAppState.current
    val v by app.repo.clientMsgVersion.collectAsState()
    val list by produceState(emptyList<com.vitrinapos.data.ClientMsgRow>(), r.f.id, v) { value = app.repo.clientMessages(r.f.id) }
    list.take(5).forEach { m ->
        com.vitrinapos.ui.components.Divider()
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp).testTag("mensaje-cliente"), verticalAlignment = Alignment.CenterVertically) {
            Text("🗨️", fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            Text("${r.firstName}: \"${m.m.text}\"", fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Text(DatePick.dayMonth(Time.local(m.m.createdAt).date), fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

// ---------------- Ruta de cobro ----------------

/**
 * Ruta de cobro (celular primero, también en la computadora): las visitas de hoy de un cobrador (o de todos), primero los
 * atrasados y después por dirección; cada una con su dirección, 🗺️ el mapa y 💵 cobrar. Arriba lo cobrado; "Cerrar la ruta"
 * da el resumen para imprimir o compartir. Cobrar funciona sin internet como los demás cobros.
 */
@Composable
fun FiadoRouteScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val users by app.repo.users.collectAsState()
    val version by app.repo.fiadosVersion.collectAsState()
    val credits by app.repo.recentCreditPayments.collectAsState()
    val people = com.vitrinapos.data.Hr.loginUsers(users).filter { it.active == 1L }
    val me = app.repo.currentUser.value
    // De entrada, la ruta de quien la abre si tiene fiados asignados; si no, la de todos.
    var who by remember { mutableStateOf<Long?>(FiadoRoutePreview.collector ?: me?.id) }
    val stops by produceState<List<com.vitrinapos.data.RouteStop>?>(null, who, version, credits) {
        val mine = app.repo.fiadoRoute(who)
        value = if (mine.isEmpty() && who != null && who == me?.id && FiadoRoutePreview.collector == null) { who = null; app.repo.fiadoRoute(null) } else mine
    }
    val collected by produceState(emptyList<Pair<com.vitrinapos.db.FiadoPay, com.vitrinapos.db.Fiado?>>(), version, credits) { value = app.repo.fiadoCollectedToday() }
    var collect by remember { mutableStateOf<Long?>(null) }
    var closing by remember { mutableStateOf(FiadoRoutePreview.closing) }
    collect?.let { id -> FiadoCollectSheet(id) { collect = null } }
    Column(Modifier.fillMaxSize()) {
        val name = people.firstOrNull { it.id == who }?.name
        ScreenHeader("Ruta de cobro", subtitle = "${DatePick.dayShort(Time.local(Time.now()).date).replaceFirstChar { it.uppercase() }} · ${name?.let { "$it (cobrador)" } ?: "todos"}",
            onBack = { app.back() }) {
            if (people.isNotEmpty()) PillSelect(name ?: "Todos", listOf<com.vitrinapos.db.AppUser?>(null) + people, { it?.name ?: "Todos" }, "ruta-cobrador") { who = it?.id }
        }
        val list = stops ?: return@Column
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val phone = maxWidth < 600.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = if (phone) 14.dp else 22.dp, vertical = 6.dp).padding(bottom = 24.dp)
                .widthIn(max = 760.dp).align(Alignment.TopCenter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FiadoPanel(Modifier.fillMaxWidth().testTag("ruta-lista")) {
                    if (list.isEmpty()) Text("No hay visitas para hoy: nadie debe nada que venza hoy. 🎉", fontSize = 14.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(8.dp))
                    list.forEachIndexed { i, st ->
                        if (i > 0) com.vitrinapos.ui.components.Divider()
                        RouteRow(i + 1, st, sym, onMap = {
                            val q = st.address.ifBlank { st.r.f.clientName }
                            if (!app.platform.openUrl(Fiados.mapsUrl(q))) app.toast("No se pudo abrir el mapa")
                        }, onCollect = if (app.can(Permission.COLLECT)) ({ collect = st.r.f.id }) else null) { app.open(Screen.FiadoDetail(st.r.f.id)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.weight(1f).height(52.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("Cobrado: ${Money.whole(collected.sumOf { it.first.amount }, sym)}", fontWeight = FontWeight.Black, fontSize = 15.sp, modifier = Modifier.testTag("ruta-cobrado"))
                        }
                    }
                    Button(onClick = { closing = true }, modifier = Modifier.weight(1f).height(52.dp).testTag("cerrar-ruta"), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Cerrar la ruta", fontWeight = FontWeight.Black) }
                }
            }
        }
    }
    if (closing) RouteCloseSheet(collected, sym) { closing = false }
}

/** Para las capturas y las pruebas de la ruta. */
object FiadoRoutePreview {
    var collector: Long? = null
    var closing = false
    fun reset() { collector = null; closing = false }
}

@Composable
private fun RouteRow(n: Int, st: com.vitrinapos.data.RouteStop, sym: String, onMap: () -> Unit, onCollect: (() -> Unit)?, onOpen: () -> Unit) {
    val r = st.r
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onOpen).padding(vertical = 10.dp).testTag("parada-$n"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Text("$n", fontWeight = FontWeight.Black, fontSize = 14.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.f.clientName, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("📍 " + st.address.ifBlank { "Sin dirección (ponla en la ficha del cliente)" }, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            if (r.lateDays > 0) DotChip("Atrasado", FiadoColors.red, FiadoColors.redSoft) else DotChip("Hoy", FiadoColors.amber, FiadoColors.amberSoft)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.whole(Fiados.routeAmount(r), sym), fontWeight = FontWeight.Black, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(onClick = onMap, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
                    modifier = Modifier.size(42.dp).testTag("mapa-$n")) { Box(contentAlignment = Alignment.Center) { Text("🗺️", fontSize = 18.sp) } }
                if (onCollect != null) Surface(onClick = onCollect, shape = RoundedCornerShape(12.dp), color = FiadoColors.green, modifier = Modifier.size(42.dp).testTag("cobrar-$n")) {
                    Box(contentAlignment = Alignment.Center) { Text("💵", fontSize = 18.sp) }
                }
            }
        }
    }
}

/** "Cerrar la ruta": lo que se cobró hoy (cada cobro y el total), para imprimir o compartir. */
@Composable
private fun RouteCloseSheet(list: List<Pair<com.vitrinapos.db.FiadoPay, com.vitrinapos.db.Fiado?>>, sym: String, onDone: () -> Unit) {
    val app = LocalAppState.current
    val total = list.sumOf { it.first.amount }
    val text = buildString {
        append("Ruta de cobro · ${app.settings.businessName}\n${Time.longDate(Time.now())}" + (app.repo.currentUser.value?.name?.let { " · $it" } ?: "") + "\n\n")
        list.forEach { (p, f) -> append("${Time.time(p.createdAt)}  ${f?.clientName ?: "Fiado"} · ${Money.whole(p.amount, sym)} (${p.method})\n") }
        append("\nTotal cobrado: ${Money.whole(total, sym)} en ${list.size} ${if (list.size == 1) "cobro" else "cobros"}")
        val cash = list.filter { it.first.method == PaymentMethods.CASH }.sumOf { it.first.amount }
        if (cash > 0) append("\nEn efectivo: ${Money.whole(cash, sym)}")
    }
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 460.dp, tag = "cierre-ruta", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { app.platform.shareText(text, "Ruta de cobro") }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("💬 Compartir", fontWeight = FontWeight.Bold)
            }
            Button(onClick = onDone, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Listo", fontWeight = FontWeight.Bold) }
        }
    }) { _ ->
        Text("Cierre de la ruta", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
        Text(Money.whole(total, sym), fontWeight = FontWeight.Black, fontSize = 30.sp, modifier = Modifier.testTag("total-ruta"))
        Text("${list.size} ${if (list.size == 1) "cobro" else "cobros"} hoy · lo entregas en la caja", fontSize = 13.sp, color = AppTheme.extra.muted)
        list.forEach { (p, f) ->
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                Text(Time.time(p.createdAt), fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.width(64.dp))
                Text(f?.clientName ?: "Fiado", fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Money.whole(p.amount, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            }
        }
    }
}

// ---------------- Inicio: "Fiados para cobrar hoy" ----------------

/** La tarjeta de Inicio (90): lo que vence hoy con lo atrasado, cuántos clientes y cuántos atrasados. Abre el tablero filtrado. */
@Composable
fun FiadoHomeCard() {
    val app = LocalAppState.current
    val conf by app.repo.fiadoConf.collectAsState()
    val version by app.repo.fiadosVersion.collectAsState()
    val credits by app.repo.recentCreditPayments.collectAsState()
    if (!conf.on || !app.allows(Screen.Fiados) || !(app.can(Permission.COLLECT) || app.can(Permission.FIADOS))) return
    val t by produceState<com.vitrinapos.data.FiadoToday?>(null, version, credits) { value = app.repo.fiadoToday() }
    val d = t ?: return
    if (d.amount <= 0) return
    val sym = app.settings.currencySymbol
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
        .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF1FA088), Color(0xFF0F7A69), Color(0xFF0A4F44))))
        .clickable { FiadoNav.filter = "cobrar"; app.open(Screen.Fiados) }.padding(18.dp).testTag("inicio-fiados")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📱  Fiados para cobrar hoy", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text("Ver ›", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Text(Money.whole(d.amount, sym), color = Color.White, fontWeight = FontWeight.Black, fontSize = 32.sp, modifier = Modifier.testTag("inicio-fiados-monto"))
            Text("${d.clients} ${if (d.clients == 1) "cliente" else "clientes"}" + if (d.late > 0) " · ${d.late} ${if (d.late == 1) "atrasado" else "atrasados"}" else "",
                color = Color.White.copy(alpha = 0.85f), fontSize = 13.5.sp)
        }
    }
}

// ---------------- Reportes nuevos ----------------

private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/** "📗 Exportar a Excel": los fiados, sus cuotas y los cobros (tres hojas). */
@Composable
internal fun FiadoExportButton() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    OutlinedButton(onClick = {
        scope.launch {
            runCatching {
                val b = Sheets.writeXlsx(app.repo.fiadoSheets(), widths = listOf(12, 18, 24, 16, 26, 18, 12, 12, 12, 12, 12, 12, 12, 10, 18, 12, 18))
                val name = "Fiados ${app.settingsNow.businessName} ${Time.local(Time.now()).date}".replace('/', '-')
                files.saveAs("$name.xlsx", XLSX_MIME, { it.write(b) }) { ok -> if (ok) app.toast("Excel guardado") }
            }.onFailure { app.toast(it.message ?: "No se pudo") }
        }
    }, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("exportar-excel")) { Text("📗 Exportar a Excel", fontWeight = FontWeight.Bold) }
}

/** "Comisiones de vendedores": los fiados saldados en el mes, por vendedor. */
@Composable
internal fun CommissionsPanel(from: Long, to: Long, modifier: Modifier) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val conf by app.repo.fiadoConf.collectAsState()
    val version by app.repo.fiadosVersion.collectAsState()
    val list by produceState(emptyList<com.vitrinapos.data.SellerCommission>(), from, version) { value = app.repo.fiadoCommissions(from, to) }
    FiadoPanel(modifier.testTag("comisiones")) {
        Text("Comisiones de vendedores", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        if (list.isEmpty()) Text(if (conf.cfg.commissionPct <= 0) "Apagado: se enciende en Configuración de fiados (Comisión del vendedor)." else "Ningún fiado saldado con comisión en el mes.",
            fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        list.forEachIndexed { i, c ->
            if (i > 0) com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.Bold)
                    Text("${c.count} ${if (c.count == 1) "fiado saldado" else "fiados saldados"}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                }
                Text(Money.whole(c.amount, sym), fontWeight = FontWeight.Black)
            }
        }
        if (list.isNotEmpty()) Text("Se pagan aparte (no entran solas en la nómina).", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
    }
}

/**
 * "Por devolver y mensajes": los pagos en línea de más (Devolver: de la caja o del banco, y se quita el aviso) y lo que
 * escribieron los clientes por WhatsApp (Responder: abre su chat o, conectado y dentro de las 24 horas, por WhatsApp automático).
 */
@Composable
internal fun RefundsMessagesPanel(modifier: Modifier) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val version by app.repo.fiadosVersion.collectAsState()
    val mv by app.repo.clientMsgVersion.collectAsState()
    val overs by produceState(emptyList<com.vitrinapos.data.FiadoOverpay>(), version) { value = app.repo.fiadoOverpays() }
    val msgs by produceState(emptyList<com.vitrinapos.data.ClientMsgRow>(), mv) { value = app.repo.clientMessages() }
    var refund by remember { mutableStateOf<com.vitrinapos.data.FiadoOverpay?>(null) }
    var reply by remember { mutableStateOf<com.vitrinapos.data.ClientMsgRow?>(null) }
    FiadoPanel(modifier.testTag("devolver-mensajes")) {
        Text("Por devolver y mensajes", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        if (overs.isEmpty() && msgs.isEmpty()) Text("Nada pendiente: ni pagos de más ni mensajes de clientes.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        overs.forEach { o ->
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("pago-de-mas"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pago de más · ${o.clientName}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("pagó en línea ${Money.whole(o.amount, sym)} de más" + if (o.code.isNotBlank()) " · ${o.code}" else "", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                }
                OutlinedButton(onClick = { refund = o }, enabled = app.can(Permission.FIADOS), shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("devolver")) {
                    Text("Devolver", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
        msgs.take(12).forEach { m ->
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("mensaje-cliente"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("💬 ${m.clientName} " + if (m.m.status == Fiados.MSG_ANSWERED) "· respondido" else "respondió", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (m.m.status == Fiados.MSG_NEW) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                    Text("\"${m.m.text}\" · WhatsApp · ${Time.relativeDay(m.m.createdAt)}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onClick = { reply = m }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("responder")) { Text("Responder", fontWeight = FontWeight.ExtraBold) }
            }
        }
    }
    refund?.let { o -> RefundOverpaySheet(o) { refund = null } }
    reply?.let { m ->
        ReplySheet(m) { reply = null }
        if (m.m.status == Fiados.MSG_NEW) androidx.compose.runtime.LaunchedEffect(m.m.id) { runCatching { app.repo.setClientMsg(m.m.id, Fiados.MSG_SEEN) } }
    }
}

/** Devolver un pago de más: de la caja (efectivo), de una cuenta (transferencia) o a la tarjeta. */
@Composable
private fun RefundOverpaySheet(o: com.vitrinapos.data.FiadoOverpay, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val accounts by app.repo.bankAccounts.collectAsState()
    val bank = accounts.filter { it.active == 1L && it.kind == Banks.BANK }.let { l -> l.firstOrNull { it.isDefault == 1L } ?: l.firstOrNull() }
    var method by remember { mutableStateOf(PaymentMethods.CARD) }
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 440.dp, tag = "devolver-de-mas", footer = {
        Button(onClick = {
            scope.launch {
                runCatching {
                    val pid = o.payId
                    if (pid != null) app.repo.refundFiadoOverpay(pid, method, if (method == PaymentMethods.TRANSFER) bank?.id else null)
                    else o.paymentId?.let { app.repo.refundPayment(it, "Devuelto ($method)") }
                }.onSuccess { app.toast("Devuelto: ${Money.whole(o.amount, sym)}"); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
            }
        }, enabled = method != PaymentMethods.TRANSFER || bank != null, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("confirmar-devolver"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Devolver ${Money.whole(o.amount, sym)}", fontWeight = FontWeight.Black) }
    }) { _ ->
        Text("Devolver lo que pagó de más", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("${o.clientName} pagó en línea ${Money.whole(o.amount, sym)} de más. Queda anotado y el aviso se quita.", fontSize = 13.sp, color = AppTheme.extra.muted)
        if (o.payId != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(PaymentMethods.CARD, "💳", "A su tarjeta"), Triple(PaymentMethods.CASH, "💵", "Efectivo"), Triple(PaymentMethods.TRANSFER, "🏦", "Transferencia")).forEach { (m, ic, l) ->
                OptionCard(l, null, method == m, Modifier.weight(1f), icon = ic, tag = "metodo-$m") { method = m }
            }
        } else Text("Se devuelve a su tarjeta (sale de \"Tarjetas por depositar\").", fontSize = 13.sp)
        if (method == PaymentMethods.TRANSFER) Text(bank?.let { "Sale de ${it.name}" } ?: "Agrega una cuenta de banco en Caja y bancos", fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/** Responder a un cliente: abre su chat de WhatsApp o, con WhatsApp automático y dentro de las 24 horas, lo manda la nube. */
@Composable
private fun ReplySheet(m: com.vitrinapos.data.ClientMsgRow, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var text by remember { mutableStateOf("") }
    val auto = app.graph.cloud != null && app.repo.waConf.value.on && Time.now() - m.m.createdAt < 24 * 3_600_000L
    fun openChat() {
        val n = whatsappNumber(m.phone, app.settingsNow.whatsappCountry) ?: m.m.phone.filter(Char::isDigit)
        val url = "https://wa.me/$n" + if (text.isNotBlank()) "?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20") else ""
        if (!app.platform.openUrl(url)) app.toast("No se pudo abrir WhatsApp")
        scope.launch { runCatching { app.repo.setClientMsg(m.m.id, Fiados.MSG_ANSWERED) } }
        onDone()
    }
    SheetDialog(onDismiss = onDone, centerWhenWide = true, wideWidth = 460.dp, tag = "responder-cliente", footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = ::openChat, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Abrir su WhatsApp", fontWeight = FontWeight.Bold) }
            if (auto) Button(onClick = {
                scope.launch {
                    runCatching { app.graph.cloud!!.waReply(m.m.id, text) }.onSuccess { app.toast(it.message); onDone() }.onFailure { app.toast(it.message ?: "No se pudo") }
                }
            }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Mandar", fontWeight = FontWeight.Bold) }
        }
    }) { _ ->
        Text("Responder a ${m.clientName}", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("\"${m.m.text}\"", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp))
        TextInput(text, { text = it.take(1_000) }, "Tu respuesta", Modifier.fillMaxWidth(), singleLine = false, minLines = 2)
        Text(if (auto) "\"Mandar\" la envía por WhatsApp automático (dentro de las 24 horas de su mensaje)." else "Se abre su chat de WhatsApp con tu respuesta lista.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

// ---------------- Configuración nueva ----------------

/** "Revisar al cliente antes de fiar" y sus reglas (No fiar / Cuidado). */
@Composable
internal fun CheckClientPanel(c: Fiados.Config, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    FiadoPanel(modifier.testTag("config-revisar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Revisar al cliente antes de fiar", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("\"No fiar\" si tiene un fiado atrasado más de ${c.noLateDays} días o le recuperamos un equipo", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Switch(c.checkClient, { onChange(c.copy(checkClient = it)) }, modifier = Modifier.testTag("revisar-cliente"))
        }
        if (c.checkClient) {
            @Composable fun stepper(label: String, value: Int, suffix: String, range: IntRange, step: Int, tag: String, set: (Int) -> Unit) {
                com.vitrinapos.ui.components.Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { set((value - step).coerceIn(range)) }) { Text("−", fontSize = 18.sp) }
                    Text("$value$suffix", fontWeight = FontWeight.ExtraBold, modifier = Modifier.testTag(tag))
                    TextButton(onClick = { set((value + step).coerceIn(range)) }) { Text("+", fontSize = 18.sp) }
                }
            }
            stepper("No fiar: atrasado más de", c.noLateDays, " días", 1..60, 1, "dias-no-fiar") { onChange(c.copy(noLateDays = it)) }
            stepper("Cuidado: pagó a tiempo menos del", c.carefulPct, " %", 50..100, 5, "pct-cuidado") { onChange(c.copy(carefulPct = it)) }
            stepper("Cuidado: se atrasó más de", c.carefulDays, " días", 1..90, 1, "dias-cuidado") { onChange(c.copy(carefulDays = it)) }
        }
    }
}

/** "Inicial mínima y cuotas máximas" por tipo de equipo (tabla con Editar y + Agregar regla). */
@Composable
internal fun DeviceRulesPanel(c: Fiados.Config, sym: String, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    FiadoPanel(modifier.testTag("config-reglas")) {
        Text("Inicial mínima y cuotas máximas", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Text("Por tipo de equipo. La primera que cuadra manda; sin reglas, no hay límites.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 620.dp
            Column {
                if (wide && c.rules.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                    Text("Equipos", Modifier.weight(2.4f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Text("Inicial mínima", Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Text("Cuotas máximas", Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Text("Precio desde", Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(88.dp))
                }
                c.rules.forEachIndexed { i, r ->
                    com.vitrinapos.ui.components.Divider()
                    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("regla-$i"), verticalAlignment = Alignment.CenterVertically) {
                        Text(Fiados.ruleLabel(r.copy(fromPrice = 0), sym), Modifier.weight(2.4f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${r.minDownPct} %", Modifier.weight(1f), fontSize = 14.sp)
                        Text(if (r.maxCuotas > 0) "${r.maxCuotas}" else "—", Modifier.weight(1f), fontSize = 14.sp)
                        Text(if (r.fromPrice > 0) Money.whole(r.fromPrice, sym) else "—", Modifier.weight(1f), fontSize = 14.sp)
                        TextButton(onClick = { editing = i }, modifier = Modifier.width(88.dp)) { Text("Editar", color = FiadoColors.green, fontWeight = FontWeight.ExtraBold) }
                    } else Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("regla-$i"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Fiados.ruleLabel(r, sym), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text("Inicial ${r.minDownPct} % · " + if (r.maxCuotas > 0) "hasta ${r.maxCuotas} cuotas" else "cuotas sin límite", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        }
                        TextButton(onClick = { editing = i }) { Text("Editar", color = FiadoColors.green, fontWeight = FontWeight.ExtraBold) }
                    }
                }
            }
        }
        OutlinedButton(onClick = { editing = -1 }, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(top = 10.dp).testTag("agregar-regla")) { Text("+ Agregar regla", fontWeight = FontWeight.ExtraBold) }
    }
    editing?.let { i ->
        RuleDialog(c.rules.getOrNull(i), sym, onDelete = if (i >= 0) ({ onChange(c.copy(rules = c.rules.filterIndexed { k, _ -> k != i })); editing = null }) else null,
            onUp = if (i > 0) ({ onChange(c.copy(rules = c.rules.toMutableList().apply { add(i - 1, removeAt(i)) })); editing = null }) else null,
            onDismiss = { editing = null }) { r -> onChange(c.copy(rules = if (i >= 0) c.rules.mapIndexed { k, x -> if (k == i) r else x } else c.rules + r)); editing = null }
    }
}

@Composable
private fun RuleDialog(rule: Fiados.DeviceRule?, sym: String, onDelete: (() -> Unit)?, onUp: (() -> Unit)?, onDismiss: () -> Unit, onSave: (Fiados.DeviceRule) -> Unit) {
    val kinds = listOf(Fiados.IPHONE to "iPhone (Apple)", Fiados.SAMSUNG to "Samsung", "" to "Los demás", "*" to "Otro nombre")
    var kind by remember { mutableStateOf(rule?.brand?.let { b -> if (b == Fiados.IPHONE || b == Fiados.SAMSUNG || b.isEmpty()) b else "*" } ?: Fiados.IPHONE) }
    var text by remember { mutableStateOf(rule?.brand?.takeIf { it != Fiados.IPHONE && it != Fiados.SAMSUNG }.orEmpty()) }
    var from by remember { mutableStateOf<Long?>(rule?.fromPrice?.takeIf { it > 0 }) }
    var pct by remember { mutableIntStateOf(rule?.minDownPct ?: 30) }
    var max by remember { mutableIntStateOf(rule?.maxCuotas ?: 12) }
    SheetDialog(onDismiss = onDismiss, centerWhenWide = true, wideWidth = 480.dp, tag = "regla-dialogo", footer = {
        Button(onClick = { onSave(Fiados.DeviceRule(if (kind == "*") text.trim() else kind, from ?: 0, pct, max)) }, enabled = kind != "*" || text.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("guardar-regla"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("Guardar la regla", fontWeight = FontWeight.Black) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            onUp?.let { TextButton(onClick = it) { Text("⬆ Subirla (manda antes)") } }
            onDelete?.let { TextButton(onClick = it, modifier = Modifier.testTag("borrar-regla")) { Text("Borrar", color = FiadoColors.red) } }
        }
    }) { _ ->
        Text(if (rule == null) "Agregar regla" else "Editar la regla", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("Equipos", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { (k, l) -> OptionCard(l, null, kind == k, Modifier.width(140.dp), tag = "tipo-${l.take(6)}") { kind = k } }
        }
        if (kind == "*") TextInput(text, { text = it.take(30) }, "Lo que dice el nombre (por ejemplo: Redmi)", Modifier.fillMaxWidth())
        MoneyInput(from, { from = it }, "Desde este precio (vacío = cualquiera)", Modifier.fillMaxWidth().testTag("regla-desde"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.vitrinapos.ui.components.QtyInput(pct.toDouble(), { pct = (it ?: 0.0).toInt().coerceIn(0, 99) }, "Inicial mínima (%)", Modifier.weight(1f).testTag("regla-inicial"))
            com.vitrinapos.ui.components.QtyInput(max.toDouble(), { max = (it ?: 0.0).toInt().coerceIn(0, Fiados.MAX_CUOTAS) }, "Cuotas máximas (0 = sin límite)", Modifier.weight(1f).testTag("regla-cuotas"))
        }
    }
}

/** Comisión del vendedor y el valor de los equipos recuperados. */
@Composable
internal fun CommissionRecoverPanel(c: Fiados.Config, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    var pct by remember(c.commissionPct) { mutableStateOf(if (c.commissionPct <= 0) "" else Debts.pct(c.commissionPct).removeSuffix(" %")) }
    FiadoPanel(modifier.testTag("config-comision")) {
        Text("Comisión del vendedor", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Text("% del precio de lo que se llevó (sin el interés). La gana cuando el fiado queda saldado. Vacío o 0 = apagado.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        TextInput(pct, { v -> pct = v.filter { it.isDigit() || it == '.' }.take(4); onChange(c.copy(commissionPct = pct.toDoubleOrNull()?.coerceIn(0.0, 50.0) ?: 0.0)) },
            "Comisión (%)", Modifier.fillMaxWidth().padding(top = 6.dp).testTag("comision-pct"), keyboard = KeyboardType.Decimal)
        Box(Modifier.padding(vertical = 10.dp)) { com.vitrinapos.ui.components.Divider() }
        Text("Equipo recuperado: vuelve al inventario a", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            Fiados.conditions.forEachIndexed { i, cond ->
                com.vitrinapos.ui.components.QtyInput(c.recoverPcts[i].toDouble(), { v -> onChange(c.copy(recoverPcts = c.recoverPcts.mapIndexed { k, x -> if (k == i) (v ?: 0.0).toInt().coerceIn(0, 100) else x })) },
                    "${Fiados.conditionName(cond)} (%)", Modifier.weight(1f))
            }
        }
        Text("Del precio que tenía. Se puede cambiar en cada caso.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/** El resumen de cada día para el dueño (correo y, si quiere, WhatsApp). */
@Composable
internal fun DailySummaryPanel(c: Fiados.Config, modifier: Modifier, onChange: (Fiados.Config) -> Unit) {
    val app = LocalAppState.current
    val wa by app.repo.waConf.collectAsState()
    FiadoPanel(modifier.testTag("config-resumen")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Resumen diario para el dueño", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("A las ${Fiados.hourText(c.remindHour)}: vencen hoy, atrasados, lo cobrado ayer y lo que hay que aprobar. Llega al correo de la cuenta.",
                    fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Switch(c.dailySummary, { onChange(c.copy(dailySummary = it)) }, modifier = Modifier.testTag("resumen-diario"))
        }
        if (c.dailySummary) {
            com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("También por WhatsApp", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (wa.on) "Con la plantilla \"Resumen diario\" (aprobada por Meta)" else "Necesita WhatsApp automático conectado", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Switch(c.summaryWhatsApp, { onChange(c.copy(summaryWhatsApp = it)) }, enabled = wa.on || c.summaryWhatsApp, modifier = Modifier.testTag("resumen-whatsapp"))
            }
            if (c.summaryWhatsApp) TextInput(c.summaryPhone, { onChange(c.copy(summaryPhone = it.filter { ch -> ch.isDigit() || ch == '+' || ch == '-' || ch == ' ' }.take(20))) },
                "Tu celular (el del dueño)", Modifier.fillMaxWidth().testTag("resumen-telefono"), keyboard = KeyboardType.Phone)
        }
    }
}
