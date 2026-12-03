package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Money
import com.vitrinapos.net.PublicPlan
import com.vitrinapos.ui.theme.AppTheme

/** Un paso del asistente para crear la cuenta: título y lo que se eligió (o qué falta). */
data class WizardStep(val title: String, val detail: String)

/**
 * Marco del asistente (crear cuenta, pasar datos, otro negocio): en el celular, barra de avance arriba;
 * en la computadora, la columna verde con los pasos a la izquierda.
 */
@Composable
fun WizardFrame(steps: List<WizardStep>, current: Int, onBack: (() -> Unit)?, content: @Composable ColumnScope.(wide: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val wide = maxWidth >= 900.dp
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(320.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary).padding(horizontal = 32.dp, vertical = 36.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                        Text("V", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("Vitrina POS", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                }
                Spacer(Modifier.height(56.dp))
                steps.forEachIndexed { i, s ->
                    val done = i < current
                    val on = i == current
                    Row(Modifier.padding(bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape)
                                .background(if (on) Color.White else if (done) Color.White.copy(alpha = 0.2f) else Color.Transparent)
                                .then(if (!on && !done) Modifier.border(2.dp, Color.White.copy(alpha = 0.6f), CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (done) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                            else Text("${i + 1}", color = if (on) MaterialTheme.colorScheme.primary else Color.White, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, color = Color.White.copy(alpha = if (on || done) 1f else 0.7f), fontWeight = FontWeight.Bold)
                            if (s.detail.isNotBlank()) Text(s.detail, color = Color.White.copy(alpha = if (on || done) 0.85f else 0.6f), fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("Funciona en celular, Windows y Mac. Si se va el internet, sigues vendiendo.", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 28.dp).widthIn(max = 1100.dp)) {
                    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                    content(true)
                }
            }
        } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                    IconButton(onClick = { onBack?.invoke() }, enabled = onBack != null, modifier = Modifier.offset(x = (-12).dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver")
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        steps.indices.forEach { i ->
                            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (i <= current) MaterialTheme.colorScheme.primary else AppTheme.extra.line))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("Paso ${current + 1} de ${steps.size}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.muted)
                }
                content(false)
            }
        }
    }
}

@Composable
fun WizardTitle(title: String, subtitle: String?, wide: Boolean) {
    Text(title, fontSize = if (wide) 30.sp else 26.sp, fontWeight = FontWeight.Bold, lineHeight = if (wide) 36.sp else 32.sp)
    if (!subtitle.isNullOrBlank()) Text(subtitle, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
    else Spacer(Modifier.height(16.dp))
}

// ---------- Paso 1: el negocio ----------

/** Tipos de negocio en tarjetas con ícono (2 columnas en el celular, 3 en la computadora). */
@Composable
fun BusinessTypeGrid(selected: BusinessType?, columns: Int, onSelect: (BusinessType) -> Unit) {
    val types = BusinessType.entries.filter { (it != BusinessType.SPA || com.vitrinapos.Features.SPA) && (it != BusinessType.CARWASH || com.vitrinapos.Features.CARWASH) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        types.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { t -> TypeTile(t, t == selected, Modifier.weight(1f).fillMaxHeight()) { onSelect(t) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TypeTile(t: BusinessType, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else ex.line),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(if (selected) primary else MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(t.icon(), null, tint = if (selected) Color.White else MaterialTheme.colorScheme.secondary, modifier = Modifier.size(21.dp)) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(t.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp)
                Text(t.detail, fontSize = 12.sp, color = ex.muted, lineHeight = 15.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

// ---------- Paso 2: el plan ----------

/** Lo que trae cada módulo, como se lo decimos al cliente. */
private val FEATURES = mapOf(
    "ventas" to "Ventas y caja", "inventario" to "Inventario", "taller" to "Taller de reparación", "imei" to "IMEI y serie",
    "variantes" to "Variantes", "cotizaciones" to "Cotizaciones", "etiquetas" to "Etiquetas", "facturacion" to "Facturación electrónica",
    "actividad" to "Actividad", "multiequipo" to "Varios equipos", "spa" to "Paquetes y agenda",
)
private val FEATURE_ORDER = listOf("ventas", "spa", "taller", "imei", "facturacion", "inventario", "cotizaciones", "variantes", "multiequipo", "actividad", "etiquetas")

/**
 * Qué trae el plan, sin repetir: "Todo lo de Esencial, más: …" (el plan anterior más grande que cabe en este).
 * Devuelve el plan de base (o null) y la lista de lo que agrega.
 */
fun planIncludes(p: PublicPlan, plans: List<PublicPlan>): Pair<PublicPlan?, List<String>> {
    val before = plans.takeWhile { it.id != p.id }
    val base = before.filter { b -> b.modules.isNotEmpty() && p.modules.containsAll(b.modules) && b.modules.size < p.modules.size }.maxByOrNull { it.modules.size }
    val added = p.modules.filter { base == null || it !in base.modules }.sortedBy { FEATURE_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }
    val names = added.mapNotNull { FEATURES[it] ?: it }.toMutableList()
    if (base == null && "ventas" in added) names.add(1.coerceAtMost(names.size), "Clientes y crédito")
    return base to names
}

/** Ahorro del pago anual en meses (el mayor de los planes), o 0. */
fun yearlySavingMonths(plans: List<PublicPlan>): Int = plans.filter { it.monthly > 0 && it.yearly > 0 }
    .maxOfOrNull { ((it.monthly * 12 - it.yearly).toDouble() / it.monthly).let { m -> kotlin.math.round(m).toInt() } }?.coerceAtLeast(0) ?: 0

@Composable
fun TrialBanner(days: Int, short: Boolean = false, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(c.tertiaryContainer).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CardGiftcard, null, tint = c.onTertiaryContainer, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = c.tertiary)) { append("$days días gratis") }
            append(if (short) ". Sin tarjeta." else " en cualquier plan. No pedimos tarjeta y puedes cambiar de plan cuando quieras.")
        }, fontSize = 13.sp, color = c.onTertiaryContainer)
    }
}

/** Mensual / Anual (solo si algún plan tiene precio anual). */
@Composable
fun PeriodSwitch(annual: Boolean, savingMonths: Int, onChange: (Boolean) -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(false to "Mensual", true to "Anual").forEach { (v, label) ->
            Surface(onClick = { onChange(v) }, shape = CircleShape, color = if (annual == v) MaterialTheme.colorScheme.surface else Color.Transparent, shadowElevation = if (annual == v) 1.dp else 0.dp) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (annual == v) MaterialTheme.colorScheme.onSurface else ex.muted)
                    if (v && savingMonths > 0) Text("  ${if (savingMonths == 1) "1 mes gratis" else "$savingMonths meses gratis"}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private fun priceText(p: PublicPlan, annual: Boolean): Pair<String, String>? {
    val v = if (annual) p.yearly else p.monthly
    return if (v <= 0) null else Money.format(v, "RD$").substringBeforeLast(".00") to (if (annual) "al año" else "al mes")
}

@Composable
private fun RadioDot(selected: Boolean) {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(if (selected) primary else Color.Transparent)
            .border(2.dp, if (selected) primary else AppTheme.extra.muted.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (selected) Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White)) }
}

@Composable
private fun Limits(p: PublicPlan, vertical: Boolean) {
    val items = listOf(
        Icons.Rounded.Devices to "${p.maxDevices} ${if (p.maxDevices == 1) "equipo" else "equipos"}",
        Icons.Rounded.Group to (if (p.maxUsers <= 0) "Usuarios sin límite" else "${p.maxUsers} usuarios"),
        Icons.Rounded.Store to (if (p.maxBranches <= 0) "Sucursales sin límite" else "${p.maxBranches} ${if (p.maxBranches == 1) "sucursal" else "sucursales"}"),
    )
    @Composable fun item(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = AppTheme.extra.muted, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text(text, fontSize = 12.5.sp)
    }
    if (vertical) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { items.forEach { (i, t) -> item(i, t) } }
    else Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { items.forEach { (i, t) -> item(i, t) } }
}

@Composable
private fun Includes(p: PublicPlan, plans: List<PublicPlan>, columns: Int) {
    val (base, names) = planIncludes(p, plans)
    HorizontalDivider(color = AppTheme.extra.line, modifier = Modifier.padding(vertical = 10.dp))
    Text(if (base != null) "Todo lo de ${base.name}, más:" else "Incluye:", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(bottom = 4.dp))
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        names.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { n ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp).padding(top = 1.dp))
                        Spacer(Modifier.width(6.dp)); Text(n, fontSize = 13.sp)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Tarjeta de un plan en el celular: el elegido se abre con lo que trae; los demás, cerrados. */
@Composable
fun PlanCard(p: PublicPlan, plans: List<PublicPlan>, selected: Boolean, ribbon: String?, annual: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().padding(top = if (ribbon != null) 10.dp else 0.dp)) {
        Surface(
            onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else ex.line),
            shadowElevation = if (selected) 3.dp else 0.dp,
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (ribbon != null) 18.dp else 14.dp, bottom = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioDot(selected); Spacer(Modifier.width(10.dp))
                    Text(p.name, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    priceText(p, annual)?.let { (v, per) ->
                        Column(horizontalAlignment = Alignment.End) { Text(v, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text(per, fontSize = 12.sp, color = ex.muted) }
                    }
                }
                Column(Modifier.padding(start = 32.dp)) {
                    if (p.description.isNotBlank()) Text(p.description, fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
                    if (selected) {
                        Spacer(Modifier.height(8.dp)); Limits(p, vertical = false)
                        Includes(p, plans, 2)
                    }
                }
            }
        }
        if (ribbon != null) Text(
            ribbon, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.offset(x = 14.dp, y = (-10).dp).clip(CircleShape).background(primary).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Columna de un plan en la computadora (todos abiertos, uno al lado del otro). */
@Composable
fun PlanColumn(p: PublicPlan, plans: List<PublicPlan>, selected: Boolean, recommended: Boolean, annual: Boolean, trialDays: Int, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Box(modifier.padding(top = 10.dp)) {
        Surface(
            onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else ex.line),
            shadowElevation = if (selected) 3.dp else 0.dp,
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioDot(selected); Spacer(Modifier.width(10.dp))
                    Text(p.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, lineHeight = 19.sp)
                }
                val pt = priceText(p, annual)
                Text(
                    if (pt != null) buildAnnotatedString {
                        append(pt.first)
                        withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = ex.muted)) { append(if (annual) " /año" else " /mes") }
                    } else buildAnnotatedString { append("$trialDays días gratis") },
                    fontWeight = FontWeight.Bold, fontSize = if (pt != null) 24.sp else 20.sp, color = if (pt != null) MaterialTheme.colorScheme.onSurface else primary,
                    maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                )
                if (p.description.isNotBlank()) Text(p.description, fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                Limits(p, vertical = true)
                Includes(p, plans, 1)
            }
        }
        if (recommended) Text(
            "Recomendado", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-10).dp).clip(CircleShape).background(primary).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Todos los planes lado a lado: límites y módulos. */
@Composable
fun ComparePlansDialog(plans: List<PublicPlan>, annual: Boolean, onDismiss: () -> Unit) {
    val ex = AppTheme.extra
    val modules = FEATURE_ORDER.filter { m -> plans.any { m in it.modules } }
    val rows: List<Pair<String, (PublicPlan) -> String>> = listOf<Pair<String, (PublicPlan) -> String>>(
        (if (annual) "Precio al año" else "Precio al mes") to { p -> priceText(p, annual)?.first ?: "—" },
        "Equipos" to { p -> "${p.maxDevices}" },
        "Usuarios" to { p -> if (p.maxUsers <= 0) "Sin límite" else "${p.maxUsers}" },
        "Sucursales" to { p -> if (p.maxBranches <= 0) "Sin límite" else "${p.maxBranches}" },
    ) + modules.map { m -> (FEATURES[m] ?: m) to { p: PublicPlan -> if (m in p.modules) "✓" else "—" } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Comparar planes") },
        text = {
            Column(Modifier.horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())) {
                Row { Spacer(Modifier.width(150.dp)); plans.forEach { Text(it.name, Modifier.width(96.dp), fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center) } }
                rows.forEach { (label, value) ->
                    HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.width(150.dp), fontSize = 13.sp)
                        plans.forEach { p ->
                            val v = value(p)
                            Text(v, Modifier.width(96.dp), textAlign = TextAlign.Center, fontSize = 13.sp,
                                color = if (v == "✓") MaterialTheme.colorScheme.primary else if (v == "—") ex.muted else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (v == "✓") FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

// ---------- Paso 3: resumen de lo elegido ----------

@Composable
fun SignupSummary(type: BusinessType?, business: String, planName: String?, trialDays: Int?, onChange: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon((type ?: BusinessType.OTHER).icon(), null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(business.ifBlank { "Tu negocio" }, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(planName?.let { "Plan $it" }, trialDays?.let { "$it días gratis" }).joinToString(" · ").ifBlank { type?.title.orEmpty() },
                    fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            TextButton(onClick = onChange) { Text("Cambiar", fontWeight = FontWeight.Bold) }
        }
    }
}
