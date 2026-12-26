package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairBoard
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.RepairsTogether
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.data.deviceName
import com.vitrinapos.data.photoList
import com.vitrinapos.db.RepairOrder
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme

// ================= Vender: el recibo del taller escaneado =================

/** Los textos de la tarjeta rápida (sin pantalla, para probarlos). */
object RepairScanText {
    /** "✅ Listo para entregar", "🔍 Diagnóstico", "📦 Entregado el 22/12": el estado con su emoji, como en el tablero. */
    fun status(r: RepairOrder): String {
        if (RepairStatus.isClosed(r.status)) return "📦 Entregado" + ((r.deliveredAt ?: r.updatedAt).let { " el " + Time.date(it).take(5) })
        val emoji = when (RepairStatus.kind(r.status)) {
            StatusKind.READY -> "✅"
            StatusKind.NOT_REPAIRED -> "↩️"
            StatusKind.WAIT -> "⏳"
            StatusKind.DELIVERED -> "📦"
            StatusKind.WORK -> if (RepairBoard.column(r) == RepairBoard.Column.CHECK) "🔍" else "🛠️"
        }
        return "$emoji ${RepairStatus.label(r.status)}"
    }

    /** Lo que debe, como en la lista del taller: "RD$1,800", "Pagado" o "—"; entregada, lo cobrado. */
    fun due(r: RepairOrder, d: RepairDue, sym: String): String = when {
        RepairStatus.isClosed(r.status) -> Money.whole(r.total, sym)
        d.kind == RepairDue.Kind.OWES || d.kind == RepairDue.Kind.NOT_REPAIRED -> Money.whole(d.amount, sym)
        d.kind == RepairDue.Kind.PAID -> "Pagado"
        else -> "—"
    }

    /** "(abonó 500)" detrás de lo que debe, si dejó abono y todavía debe algo. */
    fun deposit(r: RepairOrder, d: RepairDue): String? =
        if (r.deposit > 0 && !RepairStatus.isClosed(r.status) && (d.kind == RepairDue.Kind.OWES || d.kind == RepairDue.Kind.NOT_REPAIRED)) "(abonó ${Money.whole(r.deposit, "")})" else null

    /**
     * El aviso azul cuando el cliente tiene otros equipos en el taller: lo en negrita ("Milicen tiene otro equipo listo:") y
     * lo demás ("OUKITEL C61 Pro (REP-0009) · RD$1,300. Al entregar te pregunta si los cobras juntos."). Null si no tiene otros.
     * [canDeliver]: la orden escaneada está lista para entregar (si no, no se habla de la pregunta).
     */
    fun together(r: RepairOrder, others: List<RepairOrder>, dueOf: (RepairOrder) -> String, canDeliver: Boolean): Pair<String, String>? {
        if (others.isEmpty()) return null
        val name = RepairsTogether.firstName(r.clientName)
        val allReady = others.all { RepairStatus.isReady(it.status) }
        val head = when {
            others.size == 1 && allReady -> "$name tiene otro equipo listo:"
            others.size == 1 -> "$name tiene otro equipo en el taller:"
            allReady -> "$name tiene ${others.size} equipos más listos:"
            else -> "$name tiene ${others.size} equipos más en el taller:"
        }
        val list = others.joinToString(", ") { o ->
            "${o.deviceName} (${o.code}) · " + if (RepairStatus.isReady(o.status)) dueOf(o) else RepairStatus.short(o.status) + " (todavía no está listo)"
        }
        val tail = if (canDeliver) ". Al entregar te pregunta si los cobras juntos." else "."
        return head to " $list$tail"
    }
}

/**
 * Vender: la tarjeta rápida del recibo del taller escaneado (en la computadora una ventana; en el celular una hoja desde
 * abajo). El equipo con su foto, el cliente, en qué va y lo que debe; si el cliente tiene otros equipos, el aviso azul de
 * "cobrar juntos". "Entregar y cobrar" (la misma entrada del taller: pregunta si se cobran juntos), "Ver la orden" y
 * "Enviar novedad". El carrito no se toca: al entregar se vuelve a Vender con lo que tenía. Esc, tocar fuera o atrás cierra.
 */
@Composable
fun RepairScanCardHost() {
    val app = LocalAppState.current
    // Al salir de Vender la tarjeta no se queda pendiente para la próxima vez.
    DisposableEffect(Unit) { onDispose { app.scannedRepair = null } }
    var newsFor by remember { mutableStateOf<Long?>(null) }
    val repairs by app.repo.repairs.collectAsState()
    newsFor?.let { id ->
        val r = repairs.firstOrNull { it.id == id }
        if (r == null) LaunchedEffect(id) { newsFor = null } else RepairNewsSheet(r, onDismiss = { newsFor = null })
    }
    val id = app.scannedRepair ?: return
    val lines by app.repo.repairLines.collectAsState()
    // La orden recién escaneada puede no estar todavía en la lista en vivo: se busca en la base.
    var loaded by remember(id) { mutableStateOf<RepairOrder?>(null) }
    LaunchedEffect(id) { if (repairs.none { it.id == id }) loaded = app.repo.repairById(id) }
    val r = repairs.firstOrNull { it.id == id } ?: loaded ?: return
    val s = app.settings
    val sym = s.currencySymbol
    val ex = AppTheme.extra
    val open = !RepairStatus.isClosed(r.status)
    val ready = RepairStatus.isReady(r.status)
    val due = RepairInfo.due(r, lines)
    val canDeliver = open && ready && app.can(Permission.WORKSHOP_DELIVER)
    val canNews = open && app.can(Permission.WORKSHOP)
    val others = if (open) RepairsTogether.openOf(r, repairs).drop(1) else emptyList()
    val note = RepairScanText.together(r, others, { o -> RepairScanText.due(o, RepairInfo.due(o, lines), sym) }, canDeliver)
    fun close() { app.scannedRepair = null }

    AdaptiveSheet(::close, width = 640.dp, maxHeight = 760.dp, tag = "rep-escaneado") { phone ->
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            // "Recibo del taller escaneado", en verde.
            Row(
                Modifier.clip(RoundedCornerShape(999.dp)).background(ex.okSoft).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.QrCodeScanner, null, tint = ex.ok, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Recibo del taller escaneado", color = ex.ok, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.height(12.dp))
            // El equipo: la primera foto (o el icono del tipo de equipo), el nombre, el cliente con su teléfono y el código.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val thumb = if (phone) 56.dp else 60.dp
                val first = r.photoList.firstOrNull()
                if (first != null) ProductImage(first, "Foto", Modifier.size(thumb), RoundedCornerShape(14.dp), maxSide = 240, textSize = 14)
                else Box(Modifier.size(thumb).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(deviceIcon(r.deviceType), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(thumb * 0.48f))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.deviceName, fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 19.sp else 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val who = listOf(r.clientName.trim(), r.clientPhone.trim()).filter { it.isNotBlank() }.joinToString(" · ")
                    if (who.isNotBlank()) Text(who, fontSize = 14.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    r.code, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = ex.muted, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            // Estado y lo que debe (entregada: lo cobrado).
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val (fg, _) = statusColors(r.status)
                InfoBox("Estado", Modifier.weight(1f).fillMaxHeight().testTag("rep-escaneado-estado")) {
                    Text(RepairScanText.status(r), color = fg, fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 16.sp else 17.sp)
                }
                InfoBox(if (open) "Por cobrar" else "Cobrado", Modifier.weight(1f).fillMaxHeight().testTag("rep-escaneado-debe")) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 17.sp else 18.sp)) { append(RepairScanText.due(r, due, sym)) }
                            RepairScanText.deposit(r, due)?.let { d -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ex.muted)) { append(" $d") } }
                        },
                    )
                }
            }
            // El cliente tiene otros equipos en el taller: el aviso azul de "cobrar juntos".
            note?.let { (head, rest) ->
                Spacer(Modifier.height(12.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("👥 $head") }
                        append(rest)
                    },
                    color = returnInk(), fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(returnSoft()).padding(horizontal = 14.dp, vertical = 10.dp).testTag("rep-escaneado-juntos"),
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (canDeliver) {
            Button(
                onClick = { close(); app.startDelivery(r) },
                modifier = Modifier.fillMaxWidth().height(if (phone) 52.dp else 50.dp).testTag("rep-escaneado-entregar"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
            ) { Text("Entregar y cobrar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            Spacer(Modifier.height(10.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { close(); app.open(Screen.RepairDetail(r.id)) },
                modifier = Modifier.weight(1f).height(48.dp).testTag("rep-escaneado-ver"), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.line),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("📋 Ver la orden", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary) }
            if (canNews) OutlinedButton(
                onClick = { close(); newsFor = r.id },
                modifier = Modifier.weight(1f).height(48.dp).testTag("rep-escaneado-novedad"), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.line),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("💬 Enviar novedad", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary) }
        }
        Spacer(Modifier.height(10.dp))
        Text("Lo que tienes en el carrito se queda ahí.", fontSize = 13.sp, color = ex.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

/** El color del estado (el mismo de la pastilla del estado en la lista). */
@Composable
private fun statusColors(status: String): Pair<Color, Color> {
    val ex = AppTheme.extra
    return when (RepairStatus.kind(status)) {
        StatusKind.READY -> ex.ok to ex.okSoft
        StatusKind.DELIVERED -> ex.muted to MaterialTheme.colorScheme.surfaceContainer
        StatusKind.NOT_REPAIRED -> ex.danger to ex.dangerSoft
        StatusKind.WAIT -> ex.warn to ex.warnSoft
        StatusKind.WORK -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
}

/** Una cajita con su título arriba ("Estado", "Por cobrar"). */
@Composable
private fun InfoBox(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, fontSize = 13.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}
