@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Insurance
import com.vitrinapos.data.InsuranceGloss
import com.vitrinapos.data.InsuranceStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.db.InsuranceAuth
import com.vitrinapos.db.InsuranceClaim
import com.vitrinapos.db.Insurer
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Farmacia, fase 1 (1.72): ventas con seguro (ARS). La autorización se pide en el portal de la ARS y se copia aquí;
 * el cliente paga el copago, lo que cubre la ARS queda por cobrar hasta su reclamación, su pago y sus glosas.
 */

private val Blue: Color @Composable get() = if (AppTheme.extra.isDark) Color(0xFF8AB4F8) else Color(0xFF1E63C6)
private val BlueSoft: Color @Composable get() = Blue.copy(alpha = 0.13f)

private val avatarColors = listOf(Color(0xFF1E63C6), Color(0xFFC0392B), Color(0xFF11796A), Color(0xFF7B1FA2), Color(0xFFB86E00), Color(0xFF00838F))

/** Las ARS conocidas con su color de siempre; las demás, uno según su nombre. */
private fun avatarColor(name: String): Color {
    val n = name.lowercase()
    return when {
        "humano" in n -> avatarColors[0]
        "universal" in n -> avatarColors[1]
        "senasa" in n -> avatarColors[2]
        "palic" in n -> avatarColors[3]
        "mapfre" in n -> avatarColors[4]
        else -> avatarColors[(n.hashCode() and 0x7fffffff) % avatarColors.size]
    }
}

@Composable
internal fun InsurerAvatar(name: String, id: Long, size: Int = 42) {
    val c = avatarColor(name)
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Text(Insurance.initials(name), color = c, fontWeight = FontWeight.Black, fontSize = (size / 3).sp)
    }
}

@Composable
private fun Tag(text: String, fg: Color, bg: Color) {
    Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun money(c: Long) = Money.format(c, LocalAppState.current.settings.currencySymbol)

// ================= Cobrar con seguro =================

/**
 * En Cobrar: "Sin seguro / Con seguro". Con seguro se ve cuánto cubre la ARS y cuánto paga el cliente.
 * [blocked]: la venta tiene tarjetas de regalo o pagos en línea (no se combinan con el seguro).
 */
@Composable
internal fun CheckoutInsurance(total: Long, blocked: Boolean, part: Int = 0) {
    val app = LocalAppState.current
    var sheet by remember { mutableStateOf(false) }
    val ins = app.cartInsurance
    // Arriba (part 0): el reparto entre la ARS y el cliente. Abajo (part 1): lo que pasa al cobrar.
    if (part == 1) {
        if (ins != null) AppCard(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Text("Al cobrar:", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            val copay = total - ins.covered.coerceAtMost(total)
            Text("• El cliente recibe su comprobante por ${money(copay)}.\n• Los ${money(ins.covered.coerceAtMost(total))} quedan en Seguros por cobrar → ${ins.insurerName} para la reclamación.\n• La autorización ${ins.authCode} no se puede usar dos veces.",
                fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 18.sp)
        }
        return
    }
    if (ins != null) {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Total de la venta", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                Text(money(total), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(10.dp))
            SplitBoxes(ins.insurerName, ins.covered.coerceAtMost(total), total - ins.covered.coerceAtMost(total), "Aut. ${ins.authCode}")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Afiliado ${ins.affiliate}" + (if (ins.rx) " · receta ${ins.doctor.ifBlank { "recibida" }}" else " · sin receta"), fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                TextButton(onClick = { sheet = true }) { Text("Editar", fontWeight = FontWeight.Bold) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(false, true).forEach { on ->
            val selected = (ins != null) == on
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { if (on) { if (blocked) app.toast("Quita las tarjetas de regalo o el pago en línea para cobrar con seguro") else sheet = true } else app.cartInsurance = null }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (on) { Icon(Icons.Rounded.HealthAndSafety, null, Modifier.size(16.dp), tint = Blue); Spacer(Modifier.width(5.dp)) }
                    Text(if (on) "Con seguro" else "Sin seguro", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (on) Blue else if (selected) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
                }
            }
        }
    }
    if (sheet) InsuranceSheet(total, onDismiss = { sheet = false })
}

@Composable
private fun SplitBoxes(insurer: String, covered: Long, copay: Long, note: String? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(BlueSoft).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("Cubre $insurer", color = Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(money(covered), color = Blue, fontSize = 19.sp, fontWeight = FontWeight.Black)
            if (note != null) Text(note, color = Blue, fontSize = 11.5.sp, maxLines = 1)
        }
        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.cta.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("Paga el cliente", color = AppTheme.extra.cta, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(money(copay), color = AppTheme.extra.cta, fontSize = 19.sp, fontWeight = FontWeight.Black)
            if (note != null) Text("copago", color = AppTheme.extra.cta, fontSize = 11.5.sp)
        }
    }
}

/** Hoja para escribir lo que dio la ARS: afiliado, autorización, lo que cubre y la receta. */
@Composable
internal fun InsuranceSheet(total: Long, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val insurers by app.repo.insurers.collectAsState()
    val active = insurers.filter { it.active == 1L }
    val old = app.cartInsurance
    var insurer by remember { mutableStateOf(active.firstOrNull { it.id == old?.insurerId } ?: active.singleOrNull()) }
    var affiliate by remember { mutableStateOf(old?.affiliate ?: "") }
    var auth by remember { mutableStateOf(old?.authCode ?: "") }
    var covered by remember { mutableStateOf(old?.covered) }
    var edited by remember { mutableStateOf(old != null) }
    var rx by remember { mutableStateOf(old?.rx ?: false) }
    var doctor by remember { mutableStateOf(old?.doctor ?: "") }
    val meds = Insurance.medicines(app.cart, app.cartDiscount)
    val suggested = insurer?.let { Insurance.suggested(app.cart, app.cartDiscount, it.coveragePct.toInt()) } ?: 0L
    LaunchedEffect(insurer?.id) { if (!edited && insurer != null) covered = suggested }
    val cov = (covered ?: 0L)
    val error = when {
        insurer == null -> null
        cov > total -> "No puede pasar del total (${money(total)})"
        else -> null
    }
    val needRx = insurer?.requireRx == 1L && !rx
    val ok = insurer != null && affiliate.isNotBlank() && auth.isNotBlank() && cov in 1..total && !needRx

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 600.dp).clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(MaterialTheme.colorScheme.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(44.dp, 5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
                Text("Venta con seguro", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("Pide la autorización en el portal de la ARS y copia aquí lo que te dio.", fontSize = 13.sp, color = AppTheme.extra.muted)
                if (active.isEmpty()) {
                    Text("Todavía no hay ARS. Agrégalas en Configuración → Seguros (ARS).", color = AppTheme.extra.warn, fontWeight = FontWeight.SemiBold)
                    if (app.can(com.vitrinapos.data.Permission.SETTINGS)) Button(onClick = { onDismiss(); app.open(Screen.SettingsSection("seguros")) }, Modifier.fillMaxWidth()) { Text("Agregar ARS") }
                    return@Column
                }
                Text("ARS del cliente", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    active.forEach { i ->
                        val sel = insurer?.id == i.id
                        Surface(
                            onClick = { insurer = i; edited = false }, shape = RoundedCornerShape(12.dp),
                            color = if (sel) BlueSoft else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, if (sel) Blue else AppTheme.extra.line),
                        ) { Text(i.name, Modifier.padding(horizontal = 12.dp, vertical = 9.dp), fontWeight = FontWeight.Bold, color = if (sel) Blue else MaterialTheme.colorScheme.onSurface) }
                    }
                }
                insurer?.portalUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    TextButton(onClick = { if (!app.platform.openUrl(url)) app.toast("No se pudo abrir el portal") }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text("Abrir el portal de ${insurer?.name} ›", fontWeight = FontWeight.Bold)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(affiliate, { affiliate = it.take(30) }, "Afiliado", Modifier.weight(1f))
                    TextInput(auth, { auth = it.take(30) }, "Autorización", Modifier.weight(1f))
                }
                MoneyInput(covered, { covered = it; edited = true }, "Cubre la ARS (según la autorización)", error = error)
                if (insurer != null) Text(
                    if (meds > 0) "Sugerido: ${insurer!!.coveragePct} % de los medicamentos (${money(meds)}) = ${money(suggested)}." +
                        (if (meds < total) " Lo que paga ITBIS no lo suele cubrir el seguro." else "")
                    else "La venta no tiene medicamentos exentos de ITBIS: escribe lo que dice la autorización.",
                    fontSize = 12.5.sp, color = Blue, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BlueSoft).padding(10.dp),
                )
                SplitBoxes(insurer?.name ?: "la ARS", cov.coerceIn(0, total), (total - cov).coerceAtLeast(0))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { rx = !rx }) {
                    Checkbox(rx, { rx = it })
                    Text(if (rx) "📄 Receta recibida" + (doctor.trim().takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") else "Recibí la receta",
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
                if (rx) TextInput(doctor, { doctor = it.take(60) }, "Médico (opcional)")
                if (needRx) Text("${insurer?.name} pide la receta: márcala para cobrar.", fontSize = 12.5.sp, color = AppTheme.extra.warn)
                Button(
                    onClick = {
                        val i = insurer ?: return@Button
                        app.cartInsurance = SaleInsurance(i.id, i.name, affiliate.trim(), auth.trim(), cov, rx, doctor.trim(), app.cartClient?.name ?: "")
                        onDismiss()
                    },
                    enabled = ok, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Listo · el cliente paga ${money((total - cov).coerceAtLeast(0))}", fontWeight = FontWeight.Bold) }
                if (old != null) TextButton(onClick = { app.cartInsurance = null; onDismiss() }, Modifier.fillMaxWidth()) { Text("Quitar el seguro", color = AppTheme.extra.danger) }
            }
        }
    }
}

// ================= Configuración → Seguros (ARS) =================

@Composable
internal fun InsurersSettings() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val insurers by app.repo.insurers.collectAsState()
    var editing by remember { mutableStateOf<Insurer?>(null) }
    var adding by remember { mutableStateOf(false) }
    if (insurers.isNotEmpty()) AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
        insurers.forEachIndexed { i, ins ->
            if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.fillMaxWidth().clickable { editing = ins; adding = false }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                InsurerAvatar(ins.name, ins.id)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ins.name, fontWeight = FontWeight.Bold)
                    Text(if (ins.active == 1L) "Cubre ${ins.coveragePct} % · paga a ${ins.payDays} días" else "Desactivada", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                }
                Text("›", fontSize = 20.sp, color = AppTheme.extra.muted)
            }
        }
    }
    OutlinedButton(onClick = { adding = true; editing = null }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("＋ Agregar ARS", fontWeight = FontWeight.Bold) }
    // Solo la ARS que se tocó (o la primera, la primera vez): al guardar otra, el formulario no salta.
    var firstShown by remember { mutableStateOf(false) }
    val form = editing ?: insurers.firstOrNull().takeIf { !adding && !firstShown }
    if (adding || form != null) key2(form?.id ?: -1L) {
        InsurerForm(form, onSave = { id, name, rnc, pct, days, code, portal, rx, active ->
            scope.launch {
                app.repo.saveInsurer(id, name, rnc, pct, days, code, portal, rx, active)
                app.toast("ARS guardada"); adding = false; editing = null; firstShown = true
            }
        }, onCancel = { adding = false; editing = null; firstShown = true })
    }
}

@Composable
private fun key2(k: Long, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun InsurerForm(
    ins: Insurer?, onSave: (Long?, String, String, Int, Int, String, String, Boolean, Boolean) -> Unit, onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf(ins?.name ?: "") }
    var rnc by remember { mutableStateOf(ins?.rnc ?: "") }
    var pct by remember { mutableStateOf((ins?.coveragePct ?: 70L).toString()) }
    var days by remember { mutableStateOf((ins?.payDays ?: 45L).toString()) }
    var code by remember { mutableStateOf(ins?.pharmacyCode ?: "") }
    var portal by remember { mutableStateOf(ins?.portalUrl ?: "") }
    var rx by remember { mutableStateOf(ins?.requireRx != 0L) }
    var active by remember { mutableStateOf(ins?.active != 0L) }
    val pctN = pct.toIntOrNull()
    Text(ins?.name ?: "Nueva ARS", fontSize = 17.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 6.dp))
    TextInput(name, { name = it.take(50) }, "Nombre")
    TextInput(rnc, { rnc = it.filter { c -> c.isDigit() || c == '-' }.take(13) }, "RNC (para su reclamación)", keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TextInput(pct, { pct = it.filter(Char::isDigit).take(3) }, "Cobertura usual (%)", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
            error = if (pctN == null || pctN > 100) "De 0 a 100" else null)
        TextInput(days, { days = it.filter(Char::isDigit).take(3) }, "Paga a (días)", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Number)
    }
    TextInput(code, { code = it.take(30) }, "Código de tu farmacia en esta ARS")
    TextInput(portal, { portal = it.trim().take(200) }, "Portal de autorizaciones (para abrirlo desde la caja)", keyboard = androidx.compose.ui.text.input.KeyboardType.Uri)
    SwitchRow("Pedir la receta", "No deja cobrar sin marcar que se recibió", rx) { rx = it }
    if (ins != null) SwitchRow("Activa", "Si la apagas, no sale al cobrar (sus ventas se conservan)", active) { active = it }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onCancel, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Cancelar") }
        Button(
            onClick = { onSave(ins?.id, name, rnc, pctN ?: 0, days.toIntOrNull() ?: 0, code, portal, rx, active) },
            enabled = name.isNotBlank() && pctN != null && pctN <= 100, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
        ) { Text("Guardar", fontWeight = FontWeight.Bold) }
    }
}

// ================= Seguros por cobrar =================

/** Lo que se sabe de cada ARS para la lista: por reclamar, reclamado sin pagar y su estado. */
internal class InsurerSummary(val insurer: Insurer, val open: List<InsuranceAuth>, val waiting: List<InsuranceClaim>, val lastPaid: InsuranceClaim?) {
    val openTotal = open.sumOf { it.covered }
    val waitingTotal = waiting.sumOf { it.total - it.paid - it.gloss }
    val owed = openTotal + waitingTotal
}

internal fun insuranceSummaries(insurers: List<Insurer>, auths: List<InsuranceAuth>, claims: List<InsuranceClaim>): List<InsurerSummary> =
    insurers.map { i ->
        InsurerSummary(
            i, auths.filter { it.insurerId == i.id && it.status == InsuranceStatus.OPEN },
            claims.filter { it.insurerId == i.id && it.status == InsuranceStatus.CLAIMED },
            claims.filter { it.insurerId == i.id && it.status == InsuranceStatus.PAID }.maxByOrNull { it.paidAt ?: 0 },
        )
    }.filter { it.insurer.active == 1L || it.owed > 0 }.sortedByDescending { it.owed }

@Composable
fun InsuranceScreen() {
    val app = LocalAppState.current
    val insurers by app.repo.insurers.collectAsState()
    val auths by remember { app.repo.insuranceAuthsFlow() }.collectAsState(emptyList())
    val claims by remember { app.repo.insuranceClaimsFlow() }.collectAsState(emptyList())
    val rows = insuranceSummaries(insurers, auths, claims)
    var picked by remember { mutableStateOf<Long?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(320.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { app.back() }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("←", fontSize = 22.sp) }
                    Text("Seguros por cobrar", fontSize = 20.sp, fontWeight = FontWeight.Black)
                }
                Text("Te deben ${money(rows.sumOf { it.owed })}", fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(4.dp))
                val sel = picked ?: rows.firstOrNull()?.insurer?.id
                rows.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (r.insurer.id == sel) AppTheme.extra.okSoft else Color.Transparent)
                            .clickable { picked = r.insurer.id }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InsurerAvatar(r.insurer.name, r.insurer.id)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.insurer.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shortState(r), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                        }
                        Text(Money.plain(r.owed).substringBefore('.'), fontWeight = FontWeight.Bold)
                    }
                }
                if (rows.isEmpty()) Text("Todavía no hay ventas con seguro.", color = AppTheme.extra.muted)
                Spacer(Modifier.height(8.dp))
                if (app.can(com.vitrinapos.data.Permission.SETTINGS)) OutlinedButton(onClick = { app.open(Screen.SettingsSection("seguros")) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("Seguros (ARS)") }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(AppTheme.extra.line))
            val sel = picked ?: rows.firstOrNull()?.insurer?.id
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (sel == null) EmptyState(Icons.Rounded.HealthAndSafety, "Sin ventas con seguro", "Cuando cobres con seguro, lo que cubre cada ARS aparece aquí.")
                else androidx.compose.runtime.key(sel) { InsurerClaimsBody(sel, wide = true) }
            }
        } else Column(Modifier.fillMaxSize()) {
            ScreenHeader("Seguros por cobrar", "Lo que te deben las ARS", onBack = { app.back() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InsuranceOverview(rows, auths, claims)
            }
        }
    }
}

internal fun shortState(r: InsurerSummary): String = when {
    r.waiting.isNotEmpty() && r.open.isNotEmpty() -> "${r.open.size} por reclamar · esperando pago"
    r.waiting.isNotEmpty() -> "esperando pago"
    r.open.isNotEmpty() -> "${r.open.size} aut. · reclamar"
    r.lastPaid != null && r.lastPaid.gloss > 0 -> "pagó con glosas"
    else -> "al día"
}

@Composable
private fun ColumnScope.InsuranceOverview(rows: List<InsurerSummary>, auths: List<InsuranceAuth>, claims: List<InsuranceClaim>) {
    val app = LocalAppState.current
    var tab by remember { mutableStateOf(0) }
    val owed = rows.sumOf { it.owed }
    val oldest = rows.flatMap { it.open }.minOfOrNull { it.createdAt }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF0B5E4E), Color(0xFF14806A)))).padding(16.dp),
    ) {
        Text("Te deben en total", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
        Text(money(owed), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("${rows.sumOf { it.open.size }} autorizaciones por reclamar" + (oldest?.let { " · la más vieja del ${Time.shortDate(it)}" } ?: ""),
            color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        listOf("Por ARS", "Reclamaciones", "Glosas").forEachIndexed { i, t ->
            Column(Modifier.clickable { tab = i }.padding(top = 4.dp)) {
                Text(t, fontWeight = FontWeight.Bold, color = if (tab == i) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.height(3.dp).width(if (tab == i) 40.dp else 0.dp).background(MaterialTheme.colorScheme.primary))
            }
        }
    }
    when (tab) {
        0 -> {
            if (rows.isEmpty()) EmptyState(Icons.Rounded.HealthAndSafety, "Sin ventas con seguro", "Cuando cobres con seguro, lo que cubre cada ARS aparece aquí.")
            else AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                rows.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                    Row(Modifier.fillMaxWidth().clickable { app.open(Screen.InsurerClaims(r.insurer.id)) }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        InsurerAvatar(r.insurer.name, r.insurer.id)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.insurer.name, fontWeight = FontWeight.Bold)
                            Text(rowDetail(r), fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.plain(r.owed), fontWeight = FontWeight.Bold)
                            when {
                                r.open.isNotEmpty() -> Tag("Reclamar", AppTheme.extra.warn, AppTheme.extra.warnSoft)
                                r.waiting.isNotEmpty() -> Tag("Esperando pago", Blue, BlueSoft)
                                r.lastPaid != null && r.lastPaid.gloss > 0 -> Tag("Glosas", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
                                else -> Tag("Al día", AppTheme.extra.ok, AppTheme.extra.okSoft)
                            }
                        }
                    }
                }
            }
            val month = Time.startOfMonth()
            AppCard {
                Row { Text("Este mes", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)) }
                KeyRow("Vendido con seguro", money(auths.filter { it.createdAt >= month }.sumOf { it.covered }))
                val paidMonth = claims.filter { (it.paidAt ?: 0) >= month }
                KeyRow("Cobrado a las ARS", money(paidMonth.sumOf { it.paid }))
                val glossMonth = paidMonth.sumOf { it.gloss }
                val base = paidMonth.sumOf { it.paid + it.gloss }
                KeyRow("Glosado", money(glossMonth) + if (base > 0 && glossMonth > 0) " · ${"%.1f".format(glossMonth * 100.0 / base)} %" else "",
                    if (glossMonth > 0) AppTheme.extra.danger else Color.Unspecified)
            }
        }
        1 -> {
            if (claims.isEmpty()) Text("Todavía no has armado reclamaciones. Entra a una ARS y toca “Armar reclamación”.", color = AppTheme.extra.muted)
            claims.forEach { c -> ClaimRow(c) { app.open(Screen.InsuranceClaimDetail(c.id)) } }
        }
        else -> {
            val glossed = auths.filter { it.gloss > 0 }
            if (glossed.isEmpty()) Text("Ninguna ARS ha glosado. Cuando anotes un pago con glosas, salen aquí con su motivo.", color = AppTheme.extra.muted)
            else AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                glossed.forEachIndexed { i, a ->
                    if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${a.authCode} · ${a.insurerName}", fontWeight = FontWeight.SemiBold)
                            Text("${Time.shortDate(a.createdAt)} · ${a.patient} · ${a.glossReason}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                        }
                        Text(Money.plain(a.gloss), fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
                    }
                }
            }
        }
    }
}

private fun rowDetail(r: InsurerSummary): String = when {
    r.open.isNotEmpty() && r.waiting.isNotEmpty() -> "${r.open.size} por reclamar · reclamación #${r.waiting.first().number} esperando pago"
    r.waiting.isNotEmpty() -> r.waiting.first().let { "Reclamación del ${Time.shortDate(it.createdAt)} · ${ago(it.createdAt)}" }
    r.open.isNotEmpty() -> "${r.open.size} ${if (r.open.size == 1) "autorización" else "autorizaciones"} · por reclamar"
    r.lastPaid != null -> r.lastPaid.let { "Pagó el ${Time.shortDate(it.paidAt ?: it.updatedAt)}" + if (it.gloss > 0) " · glosó ${Money.plain(it.gloss)}" else "" }
    else -> "Sin ventas por cobrar"
}

private fun ago(ms: Long): String = ((Time.now() - ms) / 86_400_000L).let { if (it <= 0) "hoy" else if (it == 1L) "hace 1 día" else "hace $it días" }

@Composable
private fun KeyRow(label: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun ClaimRow(c: InsuranceClaim, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Reclamación #${c.number} · ${c.insurerName}", fontWeight = FontWeight.Bold)
                Text("${Time.shortDate(c.fromAt)} al ${Time.shortDate(c.toAt)} · ${c.count} aut. · entregada el ${Time.shortDate(c.createdAt)}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Money.plain(c.total), fontWeight = FontWeight.Bold)
                if (c.status == InsuranceStatus.PAID) Tag(if (c.gloss > 0) "Pagada · glosas" else "Pagada", AppTheme.extra.ok, AppTheme.extra.okSoft)
                else Tag(if (c.paid > 0) "Pago parcial" else "Esperando pago", Blue, BlueSoft)
            }
        }
    }
}

// ================= Una ARS: lo que falta por reclamar =================

@Composable
fun InsurerClaimsScreen(insurerId: Long) {
    val app = LocalAppState.current
    val insurer = app.repo.insurers.collectAsState().value.firstOrNull { it.id == insurerId }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(insurer?.name ?: "ARS", insurer?.let { insurerLine(it, code = false) }, onBack = { app.back() })
        Box(Modifier.weight(1f)) { InsurerClaimsBody(insurerId, wide = false) }
    }
}

private fun insurerLine(i: Insurer, code: Boolean = true) = listOfNotNull(i.rnc.takeIf { it.isNotBlank() }?.let { "RNC $it" }, i.pharmacyCode.takeIf { code && it.isNotBlank() }?.let { "código $it" },
    "cubre ${i.coveragePct} %", "paga a ${i.payDays} días").joinToString(" · ")

/** Períodos para la reclamación: todo lo pendiente, el mes pasado, este mes y las quincenas. */
private fun periods(): List<Triple<String, Long, Long>> {
    val now = Time.now()
    val month = Time.startOfMonth(now)
    val prev = Time.startOfMonth(month - 1)
    val d = Time.local(now).date
    val mid = Time.addDays(month, 15)
    val prevMid = Time.addDays(prev, 15)
    return listOfNotNull(
        Triple("Todo lo pendiente", 0L, now),
        Triple("Mes pasado", prev, month - 1),
        Triple("Este mes", month, now),
        Triple("1–15 ${Time.shortDate(month).substringAfter(' ')}", month, mid - 1).takeIf { d.dayOfMonth > 15 },
        Triple("16–fin ${Time.shortDate(prev).substringAfter(' ')}", prevMid, month - 1),
    )
}

@Composable
internal fun InsurerClaimsBody(insurerId: Long, wide: Boolean) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val insurer = app.repo.insurers.collectAsState().value.firstOrNull { it.id == insurerId } ?: return
    val auths by remember { app.repo.insuranceAuthsFlow() }.collectAsState(emptyList())
    val claims by remember { app.repo.insuranceClaimsFlow() }.collectAsState(emptyList())
    val options = remember { periods() }
    var period by remember { mutableStateOf(0) }
    val (_, from, to) = options[period.coerceIn(0, options.lastIndex)]
    val open = auths.filter { it.insurerId == insurerId && it.status == InsuranceStatus.OPEN }
    val inPeriod = open.filter { it.createdAt in from..to }.sortedBy { it.createdAt }
    val noRx = inPeriod.filter { it.rx == 0L }
    val waiting = claims.filter { it.insurerId == insurerId && it.status == InsuranceStatus.CLAIMED }
    val mine = claims.filter { it.insurerId == insurerId }
    val glossYear = mine.filter { (it.paidAt ?: 0) >= Time.startOfMonth(Time.now()) - 335L * 86_400_000L }
    var rxFor by remember { mutableStateOf<InsuranceAuth?>(null) }
    var busy by remember { mutableStateOf(false) }
    val saleNumbers by produceState(emptyMap<Long, Long>(), inPeriod.map { it.saleId }) {
        value = withContext(app.platform.io) { inPeriod.associate { it.saleId to (app.repo.db.saleQueries.selectById(it.saleId).executeAsOneOrNull()?.number ?: 0L) } }
    }

    fun build() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.createInsuranceClaim(insurerId, from, to) }
                .onSuccess { app.toast("Reclamación armada"); app.open(Screen.InsuranceClaimDetail(it)) }
                .onFailure { app.toast(it.message ?: "No se pudo armar") }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (wide) 22.dp else 16.dp, vertical = if (wide) 18.dp else 0.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(insurer.name, fontSize = 24.sp, fontWeight = FontWeight.Black)
                Text(insurerLine(insurer), fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Button(onClick = ::build, enabled = inPeriod.isNotEmpty() && !busy, shape = RoundedCornerShape(12.dp)) {
                Text("Armar reclamación · ${money(inPeriod.sumOf { it.covered })}", fontWeight = FontWeight.Bold)
            }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Por reclamar", money(open.sumOf { it.covered }), "${open.size} autorizaciones", Modifier.weight(1f))
            StatCard("Reclamado, esperando pago", money(waiting.sumOf { it.total - it.paid - it.gloss }), if (waiting.isEmpty()) "—" else "${waiting.size} reclamaciones", Modifier.weight(1f))
            val g = glossYear.sumOf { it.gloss }; val b = glossYear.sumOf { it.paid + it.gloss }
            StatCard("Glosas del último año", money(g), if (b > 0) "${"%.1f".format(g * 100.0 / b)} % de lo cobrado" else "—", Modifier.weight(1f), if (g > 0) AppTheme.extra.danger else Color.Unspecified)
        } else AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Por reclamar", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    Text(money(open.sumOf { it.covered }), fontSize = 26.sp, fontWeight = FontWeight.Black)
                }
                Tag("${open.size} aut.", AppTheme.extra.warn, AppTheme.extra.warnSoft)
            }
            if (waiting.isNotEmpty()) Text("Esperando pago: ${money(waiting.sumOf { it.total - it.paid - it.gloss })}", fontSize = 13.sp, color = Blue, fontWeight = FontWeight.SemiBold)
        }
        Text("Período de la reclamación", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, (label, _, _) ->
                FlatFilterChip(selected = period == i, onClick = { period = i }, label = { Text(label) }, shape = RoundedCornerShape(10.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DateBox("Desde", if (from == 0L) (inPeriod.firstOrNull()?.createdAt?.let(::dayYear) ?: "—") else dayYear(from), Modifier.weight(1f))
            DateBox("Hasta", dayYear(minOf(to, Time.now())), Modifier.weight(1f))
        }
        if (wide) RxWarning(noRx)
        if (inPeriod.isEmpty()) Text("No hay ventas por reclamar en ese período.", color = AppTheme.extra.muted)
        else AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            AuthHeader(wide)
            inPeriod.forEachIndexed { i, a ->
                if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                AuthRow(a, wide, saleNumbers[a.saleId]) { rxFor = a }
            }
            HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.padding(vertical = 9.dp)) {
                Text("${inPeriod.size} ${if (inPeriod.size == 1) "autorización" else "autorizaciones"}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(money(inPeriod.sumOf { it.covered }), fontWeight = FontWeight.Black)
            }
        }
        if (!wide) RxWarning(noRx)
        if (!wide) {
            Button(onClick = ::build, enabled = inPeriod.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Armar reclamación", fontWeight = FontWeight.Bold)
            }
            Text("Se arma la lista (PDF y Excel) para entregarla a ${insurer.name} con las recetas.", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.fillMaxWidth())
        }
        if (mine.isNotEmpty()) {
            Text("Reclamaciones", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            mine.take(12).forEach { c -> ClaimRow(c) { app.open(Screen.InsuranceClaimDetail(c.id)) } }
        }
    }
    rxFor?.let { a -> RxDialog(a) { rxFor = null } }
}

@Composable
private fun StatCard(label: String, value: String, sub: String, modifier: Modifier, color: Color = Color.Unspecified) {
    AppCard(modifier) {
        Text(label, fontSize = 12.5.sp, color = AppTheme.extra.muted)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, color = color)
        Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/** "1 nov 2026" */
private fun dayYear(ms: Long) = "${Time.shortDate(ms)} ${Time.local(ms).year}"

@Composable
private fun DateBox(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, fontSize = 11.5.sp, color = AppTheme.extra.muted)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RxWarning(noRx: List<InsuranceAuth>) {
    if (noRx.isEmpty()) return
    val list = noRx.take(4).joinToString(", ") { "${Time.shortDate(it.createdAt)} (${it.authCode})" }
    Text(
        "⚠ ${if (noRx.size == 1) "1 venta no tiene" else "${noRx.size} ventas no tienen"} la receta marcada como recibida: $list. Tócala en la lista para marcarla antes de enviar, para que no te la gloseen.",
        fontSize = 12.5.sp, color = AppTheme.extra.warn, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(10.dp),
    )
}

private val END = androidx.compose.ui.text.style.TextAlign.End
private val wideCols = listOf("Fecha" to 0.8f, "Venta" to 0.7f, "Autorización" to 1.1f, "Afiliado" to 1.35f, "Paciente" to 1.5f, "Receta" to 1.15f, "Total" to 1f, "Pagó cliente" to 1.1f, "Cubre ARS" to 1.05f)
private val phoneCols = listOf("Fecha" to 0.8f, "Autorización" to 1.25f, "Paciente" to 1.35f, "Cubre" to 1f)

@Composable
private fun AuthHeader(wide: Boolean) {
    val cols = if (wide) wideCols else phoneCols
    Row(Modifier.padding(vertical = 8.dp)) {
        cols.forEachIndexed { i, (t, w) ->
            Text(t, Modifier.weight(w), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, textAlign = if (i >= cols.size - (if (wide) 3 else 1)) END else null)
        }
    }
    HorizontalDivider(color = AppTheme.extra.line)
}

/** "Juan Martínez" → "J. Martínez" (para la tabla del celular). */
private fun shortName(n: String): String = n.trim().split(' ').filter { it.isNotBlank() }.let { if (it.size >= 2) "${it[0].first()}. ${it[1]}" else n.trim() }

@Composable
private fun AuthRow(a: InsuranceAuth, wide: Boolean, saleNumber: Long?, onClick: () -> Unit) {
    val rx = if (a.rx == 1L) "✓ ${a.doctor.ifBlank { "recibida" }}" else "⚠ falta"
    val rxColor = if (a.rx == 1L) Color.Unspecified else AppTheme.extra.warn
    val w = wideCols.map { it.second }
    if (wide) Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Time.shortDate(a.createdAt), Modifier.weight(w[0]), fontSize = 13.sp)
        Text(saleNumber?.let { if (it > 0) "#$it" else if (it < 0) "P${-it}" else "" } ?: "", Modifier.weight(w[1]), fontSize = 13.sp)
        Text(a.authCode, Modifier.weight(w[2]), fontSize = 13.sp)
        Text(a.affiliate, Modifier.weight(w[3]), fontSize = 13.sp, maxLines = 1)
        Text(a.patient, Modifier.weight(w[4]), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(rx, Modifier.weight(w[5]), fontSize = 13.sp, color = rxColor, maxLines = 1)
        Text(Money.plain(a.saleTotal), Modifier.weight(w[6]), fontSize = 13.sp, textAlign = END)
        Text(Money.plain(a.copay), Modifier.weight(w[7]), fontSize = 13.sp, textAlign = END)
        Text(Money.plain(a.covered), Modifier.weight(w[8]), fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = END)
    } else Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        val p = phoneCols.map { it.second }
        Text(Time.shortDate(a.createdAt), Modifier.weight(p[0]), fontSize = 13.sp)
        Text(a.authCode + if (a.rx == 1L) "" else " ⚠", Modifier.weight(p[1]), fontSize = 13.sp, color = rxColor, maxLines = 1)
        Text(shortName(a.patient), Modifier.weight(p[2]), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Money.plain(a.covered), Modifier.weight(p[3]), fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = END)
    }
}

/** Marca o corrige la receta de una venta con seguro. */
@Composable
private fun RxDialog(a: InsuranceAuth, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var rx by remember { mutableStateOf(a.rx == 1L) }
    var doctor by remember { mutableStateOf(a.doctor) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Receta de ${a.authCode}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${a.patient} · ${Time.shortDate(a.createdAt)} · cubre ${money(a.covered)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { rx = !rx }) { Checkbox(rx, { rx = it }); Text("Tengo la receta") }
                TextInput(doctor, { doctor = it.take(60) }, "Médico")
            }
        },
        confirmButton = { TextButton(onClick = { scope.launch { app.repo.setInsuranceRx(a.id, rx, doctor); onDismiss() } }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= Una reclamación: documentos, pago y glosas =================

@Composable
fun InsuranceClaimDetailScreen(claimId: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val claims by remember { app.repo.insuranceClaimsFlow() }.collectAsState(emptyList())
    val all by remember { app.repo.insuranceAuthsFlow() }.collectAsState(emptyList())
    val c = claims.firstOrNull { it.id == claimId } ?: produceState<InsuranceClaim?>(null, claimId) { value = app.repo.claimById(claimId) }.value
    val auths = all.filter { it.claimId == claimId }.sortedBy { it.createdAt }
    val insurer = app.repo.insurers.collectAsState().value.firstOrNull { it.id == c?.insurerId }
    var paid by remember { mutableStateOf<Long?>(null) }
    var method by remember { mutableStateOf("Transferencia") }
    val glosses = remember { mutableStateListOf<InsuranceGloss>() }
    var addGloss by remember { mutableStateOf(false) }
    var confirmVoid by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(c?.let { "Reclamación #${it.number}" } ?: "Reclamación", c?.let { "${it.insurerName} · ${Time.shortDate(it.fromAt)} al ${Time.shortDate(it.toAt)}" }, onBack = { app.back() })
        if (c == null) return@Column
        val pending = c.total - c.paid - c.gloss
        LaunchedEffect(c.id, pending, glosses.size) { paid = (pending - glosses.sumOf { it.amount }).coerceAtLeast(0) }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                KeyRow("Reclamado", money(c.total))
                KeyRow("Autorizaciones", c.count.toString())
                KeyRow("Entregada", "${Time.shortDate(c.createdAt)} · ${ago(c.createdAt)}")
                if (c.paid > 0 || c.gloss > 0) {
                    KeyRow("Pagado", money(c.paid), AppTheme.extra.ok)
                    if (c.gloss > 0) KeyRow("Glosado", money(c.gloss), AppTheme.extra.danger)
                    if (pending > 0) KeyRow("Falta por pagar", money(pending))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    scope.launch { runCatching { app.openPdf(claimPdf(app, c, auths, insurer), "Reclamación #${c.number} ${c.insurerName}") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📄 PDF", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = {
                    files.saveAs("Reclamación ${c.number} ${c.insurerName}.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        { it.write(Sheets.writeXlsx(listOf("Reclamación ${c.number}" to claimRows(c, auths)), numeric = setOf(7, 8, 9), widths = listOf(12, 14, 18, 26, 18, 22, 10, 12, 12, 12))) }) { ok ->
                        if (ok) app.toast("Excel guardado")
                    }
                }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📊 Excel", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching { app.platform.shareFile(claimPdf(app, c, auths, insurer), "application/pdf", "Reclamación #${c.number} ${c.insurerName}") }
                            .onFailure { app.toast(it.message ?: "No se pudo compartir") }
                    }
                }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("📤 Enviar", fontWeight = FontWeight.Bold) }
            }
            if (c.status == InsuranceStatus.CLAIMED) {
                Text("Registrar el pago", fontSize = 17.sp, fontWeight = FontWeight.Black)
                MoneyInput(paid, { paid = it }, "Pagó la ARS")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Transferencia", "Cheque", "Efectivo").forEach { m ->
                        FlatFilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, AppTheme.extra.danger.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Glosado: ${money(glosses.sumOf { it.amount })}", color = AppTheme.extra.danger, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { addGloss = true }) { Text("＋ Glosa", fontWeight = FontWeight.Bold) }
                    }
                    if (glosses.isEmpty()) Text("Si la ARS no pagó alguna autorización, agrégala aquí con su motivo.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    glosses.forEachIndexed { i, g ->
                        val a = auths.firstOrNull { it.id == g.authId }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${a?.authCode ?: ""} · ${g.reason}", Modifier.weight(1f), fontSize = 13.5.sp)
                            Text(Money.plain(g.amount), fontWeight = FontWeight.Bold)
                            TextButton(onClick = { glosses.removeAt(i) }) { Text("✕", color = AppTheme.extra.muted) }
                        }
                    }
                }
                val sum = (paid ?: 0L) + glosses.sumOf { it.amount }
                if (sum > pending) Text("Lo pagado más lo glosado (${money(sum)}) pasa de lo que falta (${money(pending)}).", fontSize = 12.5.sp, color = AppTheme.extra.danger)
                else if (sum in 1 until pending) Text("Quedan ${money(pending - sum)} por pagar: la reclamación sigue abierta hasta que llegue el resto.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { app.repo.payInsuranceClaim(c.id, paid ?: 0, method, glosses.toList()) }
                                .onSuccess { glosses.clear(); app.toast("Pago guardado") }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                            busy = false
                        }
                    },
                    enabled = !busy && sum in 1..pending, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Guardar pago", fontWeight = FontWeight.Bold) }
                if (c.paid == 0L && c.gloss == 0L) TextButton(onClick = { confirmVoid = true }, Modifier.fillMaxWidth()) { Text("Deshacer la reclamación", color = AppTheme.extra.danger) }
            }
            Text("Autorizaciones", fontWeight = FontWeight.Bold)
            AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                auths.forEachIndexed { i, a ->
                    if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${a.authCode} · ${a.patient}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${Time.shortDate(a.createdAt)} · afiliado ${a.affiliate}" + if (a.gloss > 0) " · glosa ${Money.plain(a.gloss)}: ${a.glossReason}" else "",
                                fontSize = 12.sp, color = if (a.gloss > 0) AppTheme.extra.danger else AppTheme.extra.muted)
                        }
                        Text(Money.plain(a.covered), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (addGloss) GlossDialog(auths.filter { a -> glosses.none { it.authId == a.id } && a.gloss < a.covered }, onDismiss = { addGloss = false }) { glosses.add(it); addGloss = false }
        if (confirmVoid) com.vitrinapos.ui.components.ConfirmDialog(
            "Deshacer la reclamación", "Sus ${c.count} autorizaciones vuelven a “por reclamar”. Hazlo solo si no la entregaste a la ARS.", "Deshacer",
            onConfirm = { confirmVoid = false; scope.launch { app.repo.voidInsuranceClaim(c.id); app.toast("Reclamación deshecha"); app.back() } },
            onDismiss = { confirmVoid = false }, destructive = true,
        )
    }
}

@Composable
private fun GlossDialog(auths: List<InsuranceAuth>, onDismiss: () -> Unit, onAdd: (InsuranceGloss) -> Unit) {
    var pick by remember { mutableStateOf<InsuranceAuth?>(null) }
    var amount by remember { mutableStateOf<Long?>(null) }
    var reason by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val reasons = listOf("Receta vencida", "Medicamento no cubierto", "Falta la firma", "Pasó el tope del plan", "Afiliado inactivo")
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Agregar glosa") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val p = pick
                if (p == null) {
                    TextInput(query, { query = it }, "Buscar autorización o paciente")
                    auths.filter { query.isBlank() || it.authCode.contains(query.trim(), true) || it.patient.contains(query.trim(), true) }.take(30).forEach { a ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { pick = a; amount = a.covered - a.gloss }.padding(8.dp)) {
                            Text("${a.authCode} · ${a.patient}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Money.plain(a.covered), fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Text("${p.authCode} · ${p.patient} · cubría ${Money.plain(p.covered)}", fontWeight = FontWeight.SemiBold)
                    MoneyInput(amount, { amount = it }, "No pagó", error = if ((amount ?: 0) > p.covered - p.gloss) "Cubría ${Money.plain(p.covered - p.gloss)}" else null)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        reasons.forEach { r -> FlatFilterChip(selected = reason == r, onClick = { reason = r }, label = { Text(r, fontSize = 12.sp) }, shape = RoundedCornerShape(10.dp)) }
                    }
                    TextInput(reason, { reason = it.take(100) }, "Motivo")
                }
            }
        },
        confirmButton = {
            val p = pick
            TextButton(
                onClick = { if (p != null) onAdd(InsuranceGloss(p.id, amount ?: 0, reason.trim())) },
                enabled = p != null && (amount ?: 0) in 1..(p.covered - p.gloss) && reason.isNotBlank(),
            ) { Text("Agregar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Filas del Excel de la reclamación. */
internal fun claimRows(c: InsuranceClaim, auths: List<InsuranceAuth>): List<List<String>> {
    val head = listOf("Fecha", "Autorización", "Afiliado", "Paciente", "Médico", "Receta", "Venta", "Total", "Pagó cliente", "Cubre ARS")
    val rows = auths.map { a ->
        listOf(Time.date(a.createdAt), a.authCode, a.affiliate, a.patient, a.doctor, if (a.rx == 1L) "Sí" else "No", a.saleId.toString(),
            Money.plain(a.saleTotal).replace(",", ""), Money.plain(a.copay).replace(",", ""), Money.plain(a.covered).replace(",", ""))
    }
    return listOf(listOf("Reclamación #${c.number} · ${c.insurerName} · ${Time.date(c.fromAt)} al ${Time.date(c.toAt)}")) + listOf(head) + rows +
        listOf(listOf("", "", "", "", "", "", "Total", "", "", Money.plain(c.total).replace(",", "")))
}

/** PDF de la reclamación: la ARS, el período y cada autorización con lo que cubre. */
internal suspend fun claimPdf(app: AppState, c: InsuranceClaim, auths: List<InsuranceAuth>, insurer: Insurer?): java.io.File {
    val s = app.settingsNow
    val sales = withContext(app.platform.io) { auths.associate { a -> a.saleId to app.repo.db.saleQueries.selectById(a.saleId).executeAsOneOrNull() } }
    val rows = auths.map { a ->
        val n = sales[a.saleId]?.number?.let { if (it > 0) "#$it" else "P${-it}" } ?: ""
        DocPdf.Row(a.authCode, "${Time.date(a.createdAt)} · ${a.patient} · afil. ${a.affiliate} · venta $n" + if (a.rx == 1L) "" else " · sin receta", 1.0, a.covered, a.covered, exempt = true)
    }
    val doc = DocPdf.Doc(
        title = "RECLAMACIÓN DE SERVICIOS", number = "No. ${c.number.toString().padStart(4, '0')}", shortTitle = "Reclamación No. ${c.number}",
        partyLabel = "ARS", partyName = c.insurerName,
        partyLines = listOfNotNull(insurer?.rnc?.takeIf { it.isNotBlank() }?.let { "RNC $it" }, insurer?.pharmacyCode?.takeIf { it.isNotBlank() }?.let { "Código de la farmacia: $it" }),
        meta = listOf(
            Triple("Período", "${Time.date(c.fromAt)} al ${Time.date(c.toAt)}", false),
            Triple("Autorizaciones", c.count.toString(), false),
            Triple("Fecha", Time.date(c.createdAt), false),
        ),
        rows = rows,
        amounts = listOf(DocPdf.Amount("Autorizaciones", c.count.toString())),
        total = Money.format(c.total, s.currencySymbol),
        notesTitle = "Entrega",
        notes = "Se anexan las recetas y los formularios de autorización firmados por los afiliados.",
        thanks = "Recibido por: ______________________   Fecha: ____________",
    )
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, "Reclamacion ${c.number} ${c.insurerName}.pdf".replace(Regex("[\\\\/:*?\"<>|]"), ""))
        app.platform.writePdf(file) { canvas -> DocPdf.draw(canvas, s, app.repo.imageFile(s.logoPath), doc) }
        file
    }
}
