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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.vitrinapos.ui.components.Pill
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

/** Un paso del asistente para crear la cuenta: título y lo que se eligió (o qué falta). */
data class WizardStep(val title: String, val detail: String)

/**
 * Marco del asistente (crear cuenta, pasar datos, otro negocio): en el celular, barra de avance arriba;
 * en la computadora, la columna verde con los pasos a la izquierda.
 */
@Composable
fun WizardFrame(
    steps: List<WizardStep>, current: Int, onBack: (() -> Unit)?,
    /** En el celular: lo que queda fijo abajo (el botón de seguir), fuera de lo que se desliza. */
    phoneBottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.(wide: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val wide = maxWidth >= 900.dp
        if (wide) Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(320.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary).padding(horizontal = 32.dp, vertical = 36.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.vitrinapos.ui.components.VitrinaLogo(38.dp)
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
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 28.dp).widthIn(max = 1100.dp)) {
                    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                    content(true)
                }
            }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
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
            if (phoneBottom != null) Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 10.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 8.dp), content = phoneBottom)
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
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        types.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { t -> TypeTile(t, t == selected, Modifier.weight(1f).fillMaxHeight()) { onSelect(t) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Color de cada tipo de negocio (el ícono va en degradado de [first] a [second]). */
internal fun BusinessType.colors(): Pair<Color, Color> = when (this) {
    BusinessType.PHONES -> Color(0xFF3557C9) to Color(0xFF5B7CF0)
    BusinessType.REPAIR -> Color(0xFF6A4BD6) to Color(0xFF8F74F0)
    BusinessType.COLMADO -> Color(0xFFE0701B) to Color(0xFFF59A3F)
    BusinessType.SUPER -> Color(0xFF16855F) to Color(0xFF2FB383)
    BusinessType.HARDWARE -> Color(0xFFA35A12) to Color(0xFFCF8433)
    BusinessType.CLOTHES -> Color(0xFFCF3F6B) to Color(0xFFEF6D93)
    BusinessType.PHARMACY -> Color(0xFF0D8F78) to Color(0xFF21B59A)
    BusinessType.SPA -> Color(0xFF9A4677) to Color(0xFFC76AA0)
    BusinessType.CARWASH -> Color(0xFF0F7FA8) to Color(0xFF28A9D6)
    BusinessType.OTHER -> Color(0xFF5F6B68) to Color(0xFF87938F)
}

/** El tipo de negocio elegido, arriba de los planes, con "Cambiar" para volver al paso anterior. */
@Composable
fun BusinessTypeChip(t: BusinessType, business: String, modifier: Modifier = Modifier, onChange: () -> Unit) {
    val (c1, c2) = t.colors()
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onChange).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(c1, c2))), contentAlignment = Alignment.Center) {
            Icon(t.icon(), null, tint = Color.White, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (business.isNotBlank()) Text(business, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
        Text("Cambiar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

/** Tarjeta de un tipo de negocio: ícono con su color y un brillo suave arriba; la elegida, con borde de su color y ✓. */
@Composable
private fun TypeTile(t: BusinessType, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val (c1, c2) = t.colors()
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.then(if (selected) Modifier.border(4.dp, c1.copy(alpha = if (ex.isDark) 0.28f else 0.18f), RoundedCornerShape(21.dp)).padding(3.dp) else Modifier.padding(3.dp))
            .clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) c1 else ex.line, shape)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
            0f to c1.copy(alpha = if (ex.isDark) 0.22f else 0.12f), 0.55f to Color.Transparent)))
        Column(Modifier.padding(12.dp)) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(c1, c2))),
                contentAlignment = Alignment.Center,
            ) { Icon(t.icon(), null, tint = Color.White, modifier = Modifier.size(25.dp)) }
            Spacer(Modifier.height(10.dp))
            Text(t.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp)
            Text(t.detail, fontSize = 11.5.sp, color = ex.muted, lineHeight = 15.sp, modifier = Modifier.padding(top = 3.dp))
        }
        if (selected) Box(
            Modifier.align(Alignment.TopEnd).padding(10.dp).size(24.dp).clip(RoundedCornerShape(12.dp)).background(c1),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Check, "Elegido", tint = Color.White, modifier = Modifier.size(16.dp)) }
    }
}

// ---------- Paso 2: el plan ----------

/** Planes que ve al registrarse: los de su tipo de negocio (farmacia, lavadero, masajes) o los generales. */
fun plansFor(t: BusinessType?, plans: List<PublicPlan>): List<PublicPlan> {
    val kind = when (t) { BusinessType.PHARMACY, BusinessType.CARWASH, BusinessType.SPA -> t.name; else -> "GENERAL" }
    return plans.filter { it.kind == kind }.ifEmpty { plans.filter { it.kind == "GENERAL" } }.ifEmpty { plans }
}

/** Lo que trae un plan de farmacia, lavadero o masajes: el primero, lo básico del tipo; los demás, "Todo lo de …" y lo que suman. */
private fun familyFeatures(p: PublicPlan, plans: List<PublicPlan>): List<String> {
    val fam = plans.filter { it.kind == p.kind }
    val i = fam.indexOfFirst { it.id == p.id }
    if (i <= 0) return when (p.kind) {
        "PHARMACY" -> listOf("Ventas y caja", "Lotes y vencimientos", "Libro de controlados", "Equivalentes")
        "CARWASH" -> listOf("Turnos con ticket", "Lavadores y pagos", "Cobrar y caja", "Vehículos")
        else -> listOf("Agenda y terapeutas", "Paquetes de sesiones", "Cabinas", "Ventas y caja")
    } + p.modules.filter { it in setOf("seguros", "pedido", "reservas", "membresias", "pantalla", "comisiones", "facturacion", "escanear") }.mapNotNull { FAMILY_EXTRAS[it] }
    val prev = fam[i - 1]
    val added = p.modules.filter { it !in prev.modules }.sortedBy { FAMILY_ORDER.indexOf(it).let { x -> if (x < 0) 99 else x } }.mapNotNull { FAMILY_EXTRAS[it] }
    val branches = if (p.maxBranches != prev.maxBranches && (p.maxBranches == 0 || p.maxBranches > 1)) listOf("+ Sucursales") else emptyList()
    return listOf("Todo lo de ${prev.name}") + added.map { "+ $it" } + branches
}

private val FAMILY_EXTRAS = mapOf(
    "seguros" to "Ventas con seguro (ARS)", "pedido" to "Pedido sugerido", "reservas" to "Reservas en línea", "membresias" to "Membresías",
    "pantalla" to "Pantalla en la TV", "comisiones" to "Comisiones", "facturacion" to "Facturación electrónica", "actividad" to "Actividad",
    "inventario" to "Inventario y compras", "cotizaciones" to "Cotizaciones", "multiequipo" to "Varios equipos",
    // 1.87: módulos que separan los planes.
    "escanear" to "Escanear y crear productos", "bancos" to "Caja y bancos", "areas" to "Áreas del negocio", "cobrarcaja" to "Vender y cobrar en caja",
    "bascula" to "Báscula conectada", "ponchador" to "Ponchador en la entrada", "rrhh" to "Recursos Humanos y nómina",
)
private val FAMILY_ORDER = listOf("seguros", "pedido", "reservas", "membresias", "pantalla", "comisiones", "rrhh", "facturacion", "bancos", "cobrarcaja",
    "areas", "ponchador", "bascula", "escanear", "inventario", "cotizaciones", "multiequipo", "actividad")

/** Lo que trae cada módulo, como se lo decimos al cliente. */
private val FEATURES = mapOf(
    "ventas" to "Ventas y caja", "inventario" to "Inventario", "taller" to "Taller de reparación", "imei" to "IMEI y serie",
    "variantes" to "Variantes", "cotizaciones" to "Cotizaciones", "etiquetas" to "Etiquetas", "facturacion" to "Facturación electrónica",
    "actividad" to "Actividad", "multiequipo" to "Varios equipos", "spa" to "Paquetes y agenda", "carwash" to "Lavadero",
    "farmacia" to "Lotes, vencimientos y controlados", "seguros" to "Ventas con seguro (ARS)",
    "escanear" to "Escanear y crear productos", "bancos" to "Caja y bancos", "areas" to "Áreas del negocio", "cobrarcaja" to "Vender y cobrar en caja",
    "bascula" to "Báscula conectada", "ponchador" to "Ponchador en la entrada", "rrhh" to "Recursos Humanos y nómina",
)
private val FEATURE_ORDER = listOf("ventas", "seguros", "farmacia", "spa", "carwash", "rrhh", "taller", "imei", "facturacion", "bancos", "cobrarcaja", "areas",
    "ponchador", "bascula", "inventario", "cotizaciones", "escanear", "variantes", "multiequipo", "actividad", "etiquetas")

/**
 * Qué trae el plan, sin repetir: "Todo lo de Esencial, más: …" (el plan anterior más grande que cabe en este).
 * Devuelve el plan de base (o null) y la lista de lo que agrega.
 */
fun planIncludes(p: PublicPlan, plans: List<PublicPlan>): Pair<PublicPlan?, List<String>> {
    val before = plans.takeWhile { it.id != p.id }
    val base = before.filter { b -> b.modules.isNotEmpty() && p.modules.containsAll(b.modules) && b.modules.size < p.modules.size }.maxByOrNull { it.modules.size }
    // Solo lo que le corresponde al tipo de negocio del plan (los planes de masajes no nombran la báscula ni el taller).
    val fits = com.vitrinapos.data.BusinessFeatures.planIncludes(com.vitrinapos.data.BusinessType.of(p.kind), p.modules)
    val added = fits.filter { base == null || it !in base.modules }.sortedBy { FEATURE_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }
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
                    if (v && savingMonths > 0) Text("  −$savingMonths ${if (savingMonths == 1) "mes" else "meses"}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false)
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
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Comparar planes") },
        text = {
            Column(Modifier.touchHorizontalScroll(rememberScrollState()).touchVerticalScroll(rememberScrollState())) {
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
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDismiss) { Text("Cerrar") } },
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


// ---------- Planes: rediseño (celular primero) ----------

/** Plan para un tipo de negocio (masajes, lavadero); los demás son generales. */
fun isSpecialized(p: PublicPlan) = "spa" in p.modules || "carwash" in p.modules || "farmacia" in p.modules

/** Ícono y color de cada plan. */
private fun planLook(p: PublicPlan): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> = when {
    p.kind != "GENERAL" && "facturacion" in p.modules -> Icons.Rounded.RocketLaunch to (BusinessType.of(p.kind)?.colors()?.first ?: Color(0xFFE07B1F))
    "carwash" in p.modules -> Icons.Rounded.LocalCarWash to Color(0xFF1E88C7)
    "spa" in p.modules -> Icons.Rounded.Spa to Color(0xFFC2477E)
    "farmacia" in p.modules -> Icons.Rounded.LocalPharmacy to Color(0xFF0D8F78)
    "facturacion" in p.modules || "taller" in p.modules -> Icons.Rounded.RocketLaunch to Color(0xFFE07B1F)
    "inventario" in p.modules -> Icons.Rounded.Inventory2 to Color(0xFF0E7C66)
    else -> Icons.Rounded.Storefront to Color(0xFF3F6FD8)
}

/** Una frase corta para la fila cerrada. */
private fun planShort(p: PublicPlan): String = when {
    p.kind != "GENERAL" && p.description.isNotBlank() -> p.description
    "carwash" in p.modules -> "Turnos, bahías y lavadores"
    "spa" in p.modules -> "Paquetes, agenda y terapeutas"
    "farmacia" in p.modules -> "Seguros (ARS), lotes y controlados"
    "facturacion" in p.modules || "taller" in p.modules -> "Todo, con facturación DGII"
    "inventario" in p.modules -> "Inventario y varios equipos"
    p.maxDevices == 1 -> "Vender y cobrar en 1 equipo"
    else -> p.description
}

/** Lo que trae el plan, como se lo decimos al cliente. */
fun planFeatures(p: PublicPlan, plans: List<PublicPlan>): List<String> = when {
    p.kind != "GENERAL" -> familyFeatures(p, plans)
    "carwash" in p.modules -> listOf("Turnos y bahías", "Lavadores y comisiones", "Reservas en línea", "Membresías", "Pantalla de turnos", "Ventas, caja e inventario")
    "spa" in p.modules -> listOf("Paquetes de sesiones", "Agenda y terapeutas", "Cabinas", "Comisiones", "Reservas en línea", "Ventas, caja e inventario")
    "farmacia" in p.modules -> listOf("Ventas con seguro (ARS)", "Lotes y vencimientos", "Libro de controlados", "Equivalentes", "Pedido sugerido", "Facturación electrónica")
    else -> planIncludes(p, plans).let { (base, names) -> listOfNotNull(base?.let { "Todo lo de ${it.name}" }) + names }
}

@Composable
private fun PlanIcon(p: PublicPlan, size: androidx.compose.ui.unit.Dp = 44.dp, onDark: Boolean = false) {
    val (icon, color) = planLook(p)
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(if (onDark) Color.White.copy(alpha = 0.18f) else color.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (onDark) Color.White else color, modifier = Modifier.size(size * 0.52f))
    }
}

@Composable
private fun PriceLine(p: PublicPlan, annual: Boolean, trialDays: Int, big: Boolean) {
    val pt = priceText(p, annual)
    Text(
        if (pt != null) buildAnnotatedString {
            append(pt.first)
            withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = AppTheme.extra.muted)) { append(if (annual) " /año" else " /mes") }
        } else buildAnnotatedString { append("$trialDays días gratis") },
        fontWeight = FontWeight.ExtraBold, fontSize = if (big) 28.sp else 22.sp, maxLines = 1, softWrap = false,
    )
}

@Composable
private fun LimitChips(p: PublicPlan) {
    val items = listOf(
        Icons.Rounded.Devices to "${p.maxDevices} ${if (p.maxDevices == 1) "equipo" else "equipos"}",
        Icons.Rounded.Group to (if (p.maxUsers <= 0) "Usuarios sin límite" else "${p.maxUsers} usuarios"),
        Icons.Rounded.Store to (if (p.maxBranches <= 0) "Sucursales sin límite" else "${p.maxBranches} ${if (p.maxBranches == 1) "sucursal" else "sucursales"}"),
    )
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        items.forEach { (i, t) ->
            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(i, null, tint = AppTheme.extra.muted, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)); Text(t, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun FeatureGrid(items: List<String>, columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { n ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp).padding(top = 1.dp))
                        Spacer(Modifier.width(5.dp)); Text(n, fontSize = 13.sp)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Plan abierto (el elegido): con el recomendado, una franja verde arriba. */
@Composable
fun PlanOpenCard(p: PublicPlan, plans: List<PublicPlan>, annual: Boolean, trialDays: Int, recommended: Boolean, wide: Boolean = false, selected: Boolean = true,
                 modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit = {}) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else AppTheme.extra.line), shadowElevation = if (selected) 4.dp else 0.dp, modifier = modifier) {
        Column {
            if (recommended && !wide) Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF0E7C66), Color(0xFF0A5E4E))))
                .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                PlanIcon(p, 44.dp, onDark = true); Spacer(Modifier.width(12.dp))
                Column {
                    Text("RECOMENDADO PARA TU NEGOCIO", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp)
                    Text(p.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Column(Modifier.padding(16.dp)) {
                if (wide) Text(if (recommended) "Recomendado" else if (selected) "Elegido" else " ", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp).clip(CircleShape).background(if (recommended || selected) primary else Color.Transparent).padding(horizontal = 10.dp, vertical = 3.dp))
                if (!recommended || wide) Row(verticalAlignment = Alignment.CenterVertically) {
                    PlanIcon(p, 44.dp); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        if (!wide && selected) Text("Elegido", fontSize = 12.sp, color = primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(if (!recommended || wide) 8.dp else 0.dp))
                PriceLine(p, annual, trialDays, big = true)
                LimitChips(p)
                FeatureGrid(planFeatures(p, plans), 2)
            }
        }
    }
}

/** Plan cerrado: ícono, nombre, una frase y el precio. */
@Composable
fun PlanRow(p: PublicPlan, annual: Boolean, trialDays: Int, recommended: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            PlanIcon(p, 42.dp); Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (recommended) { Spacer(Modifier.width(6.dp)); Pill("Recomendado", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer) }
                }
                Text(planShort(p), fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            val pt = priceText(p, annual)
            Column(horizontalAlignment = Alignment.End) {
                Text(pt?.first ?: "$trialDays días", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1)
                Text(if (pt != null) (if (annual) "/año" else "/mes") else "gratis", fontSize = 11.sp, color = ex.muted)
            }
        }
    }
}

/** Computadora: plan cerrado en su cuadro (nombre, precio y lo principal). */
@Composable
fun PlanMiniCard(p: PublicPlan, annual: Boolean, trialDays: Int, selected: Boolean, recommended: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else ex.line), shadowElevation = if (selected) 3.dp else 0.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlanIcon(p, 34.dp); Spacer(Modifier.width(10.dp))
                Text(p.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                if (recommended) Pill("Recomendado", Color.White, primary) else if (selected) Pill("Elegido", primary, MaterialTheme.colorScheme.primaryContainer)
            }
            Spacer(Modifier.height(8.dp))
            PriceLine(p, annual, trialDays, big = false)
            Text(p.description, fontSize = 13.sp, color = ex.muted, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** El paso "Elige tu plan", celular o computadora. */
@Composable
fun PlanPicker(plans: List<PublicPlan>, rec: PublicPlan?, selectedId: String?, annual: Boolean, trialDays: Int, wide: Boolean, onPick: (String) -> Unit) {
    val ex = AppTheme.extra
    val specialized = plans.filter { isSpecialized(it) }
    val general = plans.filter { !isSpecialized(it) }
    val recFirst = rec != null && isSpecialized(rec)
    @Composable fun section(t: String) = Text(t, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = ex.muted, letterSpacing = 0.5.sp, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
    // Solo los planes de su tipo de negocio: en su orden (Básico, el del medio, Pro), sin grupos.
    if (plans.map { it.kind }.distinct().size == 1 && plans.first().kind != "GENERAL") {
        if (!wide) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            plans.forEach { p ->
                if (p.id == selectedId) PlanOpenCard(p, plans, annual, trialDays, recommended = p.id == rec?.id)
                else PlanRow(p, annual, trialDays, recommended = p.id == rec?.id) { onPick(p.id) }
            }
        } else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            plans.take(4).forEach { p ->
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    PlanOpenCard(p, plans, annual, trialDays, recommended = p.id == rec?.id, wide = true, selected = p.id == selectedId, modifier = Modifier.fillMaxSize()) { onPick(p.id) }
                }
            }
        }
        return
    }
    if (!wide) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun item(p: PublicPlan) {
            if (p.id == selectedId) PlanOpenCard(p, plans, annual, trialDays, recommended = p.id == rec?.id)
            else PlanRow(p, annual, trialDays, recommended = p.id == rec?.id) { onPick(p.id) }
        }
        if (recFirst) {
            item(rec!!)
            section("OTROS PLANES")
            (general + specialized.filter { it.id != rec.id }).forEach { item(it) }
        } else {
            if (specialized.isNotEmpty()) section("PLANES GENERALES")
            general.forEach { item(it) }
            if (specialized.isNotEmpty()) { section("PARA TU TIPO DE NEGOCIO"); specialized.forEach { item(it) } }
        }
    } else Column {
        // Primero el grupo del plan recomendado, abierto; el otro grupo, en cuadros cerrados.
        val groups = if (recFirst) listOf("PARA TU TIPO DE NEGOCIO" to specialized, "PLANES GENERALES" to general)
            else listOf("PLANES GENERALES" to general, "PARA TU TIPO DE NEGOCIO" to specialized)
        groups.filter { it.second.isNotEmpty() }.forEachIndexed { gi, (title, list0) ->
            section(title)
            val list = list0.sortedBy { if (it.id == rec?.id) 0 else 1 }
            val cols = if (gi == 0) list.size.coerceIn(1, 3) else list.size.coerceIn(1, 3)
            list.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { p ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (gi == 0 || p.id == selectedId) PlanOpenCard(p, plans, annual, trialDays, recommended = p.id == rec?.id, wide = true,
                                selected = p.id == selectedId, modifier = Modifier.fillMaxSize()) { onPick(p.id) }
                            else PlanMiniCard(p, annual, trialDays, false, p.id == rec?.id, Modifier.fillMaxSize()) { onPick(p.id) }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
