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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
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
    /** En la computadora: lo que queda siempre a la vista abajo (el plan: "Compara los planes" y seguir), fuera de lo que se desliza. */
    wideBottom: (@Composable ColumnScope.() -> Unit)? = null,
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
            if (wideBottom == null) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 28.dp).widthIn(max = 1100.dp)) {
                    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                    content(true)
                }
            } else Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 36.dp).padding(top = 28.dp, bottom = 8.dp).widthIn(max = 1100.dp)) {
                    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                    content(true)
                }
                Column(Modifier.padding(horizontal = 36.dp).padding(top = 4.dp, bottom = 18.dp).widthIn(max = 1100.dp).fillMaxWidth(), content = wideBottom)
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

/** Los planes del más barato al más caro (así se muestran, no el recomendado primero). */
fun plansByPrice(plans: List<PublicPlan>): List<PublicPlan> = plans.sortedBy { it.monthly }

/**
 * Nombre corto del plan para su tarjeta: sin la palabra del tipo ("Farmacia Esencial" → "Esencial"). Si el nombre es solo
 * esa palabra ("Farmacia"), queda tal cual. Mi plan, los recibos y lo demás siguen con el nombre completo.
 */
fun planShortName(name: String): String {
    val n = name.trim()
    val word = listOf("Farmacia", "Masajes", "Lavadero").firstOrNull { n.startsWith("$it ", ignoreCase = true) } ?: return n
    return n.substring(word.length).trim().ifEmpty { n }
}

/** Los mismos nombres de cada módulo que la página de precios (sitio/precios.js, NAMES), para que se vea igual que en la web. */
private val MODULE_NAMES = mapOf(
    "ventas" to "Ventas, caja y reportes", "inventario" to "Inventario", "cotizaciones" to "Cotizaciones", "etiquetas" to "Etiquetas con código de barras",
    "escanear" to "Escanear y crear productos", "facturacion" to "Facturación electrónica (e-CF)", "bancos" to "Caja y bancos", "areas" to "Áreas del negocio",
    "cobrarcaja" to "Vender y cobrar en caja", "bascula" to "Báscula conectada", "variantes" to "Variantes (talla, color)", "multiequipo" to "Varios equipos",
    "actividad" to "Actividad de empleados", "taller" to "Taller de reparación", "imei" to "IMEI y número de serie", "fiados" to "Fiados de equipos",
    "spa" to "Agenda, paquetes y terapeutas", "carwash" to "Turnos, bahías y lavadores", "farmacia" to "Lotes, vencimientos y controlados",
    "seguros" to "Ventas con seguro (ARS)", "pedido" to "Pedido sugerido", "reservas" to "Reservas en línea", "membresias" to "Membresías",
    "pantalla" to "Pantalla en la TV", "comisiones" to "Comisiones", "ponchador" to "Ponchador en la entrada", "rrhh" to "Recursos Humanos y nómina",
)

/** El orden en que se nombran (como precios.js, ORDER). */
private val MODULE_ORDER = listOf("ventas", "inventario", "cotizaciones", "etiquetas", "escanear", "variantes", "facturacion", "bancos", "areas", "cobrarcaja",
    "bascula", "multiequipo", "farmacia", "seguros", "pedido", "spa", "carwash", "reservas", "membresias", "pantalla", "taller", "imei", "fiados",
    "actividad", "comisiones", "ponchador", "rrhh")

/** Grupo de la tabla para comparar: 0 vender y cobrar, 1 lo de su tipo de negocio, 2 empleados (como precios.js, GROUP). */
private fun moduleGroup(k: String): Int = when (k) {
    "farmacia", "seguros", "pedido", "spa", "carwash", "reservas", "membresias", "pantalla", "taller", "imei", "fiados" -> 1
    "actividad", "comisiones", "ponchador", "rrhh" -> 2
    else -> 0
}

private fun planModuleName(k: String): String = MODULE_NAMES[k] ?: k.replaceFirstChar { it.uppercase() }

private fun sortedModules(keys: Collection<String>): List<String> =
    keys.distinct().sortedBy { MODULE_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } }

/** Los módulos del plan que le tocan a su tipo de negocio (una tienda de ropa no ve el taller ni el IMEI). */
private fun planKeys(p: PublicPlan, type: BusinessType?): List<String> =
    com.vitrinapos.data.BusinessFeatures.planIncludes(type ?: BusinessType.of(p.kind), p.modules).distinct()

/**
 * Lo que dice la lista de la tarjeta: [base] es el plan más barato que cabe entero en este ("Todo lo de Esencial, más:"),
 * [adds] lo que trae (o lo que suma a la base) y [missing] hasta 3 cosas que traen los otros planes de la lista y este no.
 */
data class PlanList(val base: PublicPlan?, val adds: List<String>, val missing: List<String>)

fun planList(p: PublicPlan, plans: List<PublicPlan>, type: BusinessType?): PlanList {
    val keys = plans.associate { it.id to planKeys(it, type) }
    val mine = keys[p.id] ?: planKeys(p, type)
    val base = plans.filter { b ->
        val bm = keys.getValue(b.id)
        b.id != p.id && b.monthly < p.monthly && bm.isNotEmpty() && bm.size < mine.size && mine.containsAll(bm)
    }.maxByOrNull { keys.getValue(it.id).size }
    val own = sortedModules(mine)
    val adds = if (base == null) own else own.filter { it !in keys.getValue(base.id) }
    val missing = sortedModules(keys.values.flatten()).filter { it !in mine }.take(3)
    return PlanList(base, adds.map(::planModuleName), missing.map(::planModuleName))
}

/** Meses gratis al pagar el año (el menor de los planes, 12 − anual/mensual), o 0 (sin precio anual no sale el selector). */
fun planFreeMonths(plans: List<PublicPlan>): Int = plans.filter { it.monthly > 0 && it.yearly > 0 }
    .minOfOrNull { kotlin.math.floor(12 - it.yearly.toDouble() / it.monthly + 0.5).toInt() }?.coerceAtLeast(0) ?: 0

/** Pesos con comas y sin centavos si son redondos: 189000 → "1,890". */
private fun pesos(cents: Long): String = Money.format(cents, "").removeSuffix(".00")

/** Lo que sale al mes: con Anual, el año entre 12 en pesos redondos. */
fun planPerMonth(p: PublicPlan, annual: Boolean): Long =
    if (annual && p.yearly > 0) kotlin.math.floor(p.yearly / 1200.0 + 0.5).toLong() * 100 else p.monthly

/** La línea debajo del precio: "o RD$18,900 al año" o, con Anual, "RD$18,900 al año" y lo que se ahorra. */
fun planYearLine(p: PublicPlan, annual: Boolean): Pair<String, String?>? {
    if (p.yearly <= 0) return null
    val save = p.monthly * 12 - p.yearly
    return if (annual) "RD$${pesos(p.yearly)} al año" to (if (save > 0) "ahorras RD$${pesos(save)}" else null)
    else "o RD$${pesos(p.yearly)} al año" to null
}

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

/** Mensual / Anual, con la etiqueta amarilla "N meses gratis" (solo si algún plan tiene precio anual). */
@Composable
fun PeriodSwitch(annual: Boolean, freeMonths: Int, onChange: (Boolean) -> Unit) {
    val ex = AppTheme.extra
    val on = if (ex.isDark) MaterialTheme.colorScheme.primary else Color(0xFF0D3D33)
    Row(
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surface).border(1.dp, ex.line, CircleShape).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(false to "Mensual", true to "Anual").forEach { (v, label) ->
            Surface(onClick = { onChange(v) }, shape = CircleShape, color = if (annual == v) on else Color.Transparent) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (annual == v) Color.White else ex.muted)
                    if (v && freeMonths > 0) Text(
                        if (freeMonths == 1) "1 mes gratis" else "$freeMonths meses gratis", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF2B1D00), maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFC83D)).padding(horizontal = 8.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/** Equipos, usuarios o sucursales: "Sin límite" cuando es 0 o 99 o más. */
private fun limitText(n: Int, one: String, many: String) = if (n == 0 || n >= 99) "Sin límite" else "$n ${if (n == 1) one else many}"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LimitPills(p: PublicPlan) {
    val ex = AppTheme.extra
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 14.dp, bottom = 12.dp)) {
        listOf(
            Icons.Rounded.Devices to limitText(p.maxDevices, "equipo", "equipos"),
            Icons.Rounded.Group to limitText(p.maxUsers, "usuario", "usuarios"),
            Icons.Rounded.Store to limitText(p.maxBranches, "sucursal", "sucursales"),
        ).forEach { (icon, text) ->
            Row(
                Modifier.clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).border(1.dp, ex.line, RoundedCornerShape(9.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = ex.muted, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp))
                Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Una línea de la lista: ✓ verde (lo que trae) o ✕ gris (lo que no trae). */
@Composable
private fun PlanListItem(text: String, has: Boolean) {
    val ex = AppTheme.extra
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.padding(top = 1.dp).size(18.dp).clip(CircleShape).background(if (has) MaterialTheme.colorScheme.primaryContainer else ex.line.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (has) Icons.Rounded.Check else Icons.Rounded.Close, null, modifier = Modifier.size(12.dp),
                tint = if (has) MaterialTheme.colorScheme.primary else ex.muted.copy(alpha = 0.6f))
        }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 13.5.sp, lineHeight = 18.sp, color = if (has) MaterialTheme.colorScheme.onSurface else ex.muted.copy(alpha = 0.65f))
    }
}

/**
 * Tarjeta de un plan como en una página de precios: nombre corto, para quién es, precio grande, equipos/usuarios/sucursales,
 * el botón ("Elegir Esencial" o, el marcado, "✓ Elegido") y lo que trae y lo que no. El recomendado lleva borde verde
 * (la cinta "El más elegido" la pone [PlanPicker]).
 */
@Composable
fun PlanPriceCard(
    p: PublicPlan, plans: List<PublicPlan>, type: BusinessType?, annual: Boolean, trialDays: Int, selected: Boolean, recommended: Boolean,
    modifier: Modifier = Modifier,
    /** Lado a lado: alto mínimo de la descripción (las líneas de la más larga) y cuántas líneas ocupó esta, para que los precios queden parejos. */
    descMinLines: Int = 1, onDescLines: (Int) -> Unit = {}, onPick: () -> Unit,
) {
    val ex = AppTheme.extra
    val c = MaterialTheme.colorScheme
    val short = planShortName(p.name)
    val list = planList(p, plans, type)
    Surface(
        onClick = onPick, shape = RoundedCornerShape(20.dp), color = c.surface, modifier = modifier,
        border = BorderStroke(if (recommended) 2.dp else 1.dp, if (recommended) c.primary else ex.line), shadowElevation = if (recommended) 6.dp else 1.dp,
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 20.dp)) {
            Text(short.uppercase(), color = c.primary, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            Text(p.description, color = ex.muted, fontSize = 13.5.sp, lineHeight = 19.sp, minLines = descMinLines,
                onTextLayout = { onDescLines(it.lineCount) }, modifier = Modifier.padding(top = 4.dp))
            val per = planPerMonth(p, annual)
            if (per > 0) Row(Modifier.padding(top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                Text("RD$", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = ex.muted, modifier = Modifier.alignByBaseline())
                Spacer(Modifier.width(4.dp))
                // Alto justo del número (sin el aire de la letra) para que "o RD$… al año" quede pegado debajo.
                Text(pesos(per), fontSize = 40.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, maxLines = 1, softWrap = false,
                    style = androidx.compose.material3.LocalTextStyle.current.copy(lineHeight = 40.sp, lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                        androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)),
                    modifier = Modifier.alignByBaseline())
                Spacer(Modifier.width(4.dp))
                Text("/mes", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ex.muted, modifier = Modifier.alignByBaseline())
            } else Text("$trialDays días gratis", fontSize = 28.sp, fontWeight = FontWeight.Black, color = c.primary, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
            val year = planYearLine(p, annual)
            Text(
                if (year == null) AnnotatedString(" ") else buildAnnotatedString {
                    append(year.first)
                    year.second?.let { s -> append(" · "); withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = c.primary)) { append(s) } }
                },
                fontSize = 12.5.sp, color = ex.muted,
            )
            LimitPills(p)
            Surface(
                onClick = onPick, shape = RoundedCornerShape(12.dp), color = if (selected) c.primary else c.surface,
                border = if (selected) null else BorderStroke(1.5.dp, c.primary), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            ) {
                Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (selected) { Icon(Icons.Rounded.Check, null, tint = c.onPrimary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
                    Text(if (selected) "Elegido" else "Elegir $short", color = if (selected) c.onPrimary else c.primary, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(list.base?.let { "Todo lo de ${planShortName(it.name)}, más:" } ?: "Incluye", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(top = 2.dp))
                list.adds.forEach { PlanListItem(it, true) }
                list.missing.forEach { PlanListItem(it, false) }
            }
        }
    }
}

/** La cinta "⭐ El más elegido" encima del recomendado. */
@Composable
private fun PopularRibbon(modifier: Modifier) {
    Row(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Star, null, tint = Color(0xFFFFC83D), modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp))
        Text("El más elegido", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
    }
}

/**
 * El paso "Elige tu plan": los planes de su tipo del más barato al más caro. En la computadora, uno al lado del otro del
 * mismo alto; en el celular, uno debajo del otro, completos.
 */
@Composable
fun PlanPicker(plans: List<PublicPlan>, type: BusinessType?, rec: PublicPlan?, selectedId: String?, annual: Boolean, trialDays: Int, wide: Boolean, onPick: (String) -> Unit) {
    val list = plansByPrice(plans)
    var descLines by androidx.compose.runtime.remember(list) { androidx.compose.runtime.mutableIntStateOf(2) }
    @Composable fun card(p: PublicPlan, m: Modifier) = Box(m) {
        PlanPriceCard(p, list, type, annual, trialDays, selected = p.id == selectedId, recommended = p.id == rec?.id,
            modifier = Modifier.padding(top = 14.dp).fillMaxSize(), descMinLines = if (wide) descLines else 1,
            onDescLines = { n -> if (wide && n > descLines) descLines = n }) { onPick(p.id) }
        if (p.id == rec?.id) PopularRibbon(Modifier.align(Alignment.TopCenter))
    }
    if (wide) Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        list.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { p -> card(p, Modifier.weight(1f).fillMaxHeight()) }
                repeat(minOf(3, list.size) - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        list.forEach { p -> card(p, Modifier.fillMaxWidth()) }
    }
}

/** Los planes lado a lado: tamaño (equipos, usuarios, sucursales) y cada cosa con ✓ o —, agrupadas como en la página de precios. */
@Composable
fun ComparePlansDialog(plans: List<PublicPlan>, type: BusinessType?, recommendedId: String?, onDismiss: () -> Unit) {
    val ex = AppTheme.extra
    val c = MaterialTheme.colorScheme
    val list = plansByPrice(plans)
    val keys = list.associate { it.id to planKeys(it, type) }
    val all = sortedModules(keys.values.flatten())
    val kindTitle = when (list.firstOrNull()?.kind) { "PHARMACY" -> "Tu farmacia"; "CARWASH" -> "Tu lavadero"; "SPA" -> "Tu centro de masajes"; else -> "Lo de tu negocio" }
    val pop = c.primaryContainer.copy(alpha = 0.45f)
    // Anchos de la tabla: los da el espacio que hay (en el celular caben los 3 planes sin deslizar de lado).
    var labelW = 170.dp
    var colW = 92.dp
    var small = false
    @Composable fun row(label: String, value: (PublicPlan) -> String) {
        HorizontalDivider(color = ex.line)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(labelW).padding(vertical = 9.dp, horizontal = if (small) 4.dp else 8.dp), fontSize = if (small) 12.sp else 13.sp, lineHeight = 16.sp)
            list.forEach { p ->
                val v = value(p)
                Box(Modifier.width(colW).background(if (p.id == recommendedId) pop else Color.Transparent).padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                    Text(v, textAlign = TextAlign.Center, fontSize = if (small) 12.sp else 13.sp, lineHeight = 15.sp,
                        color = if (v == "✓") c.primary else if (v == "—") ex.muted.copy(alpha = 0.6f) else c.onSurface,
                        fontWeight = if (v == "✓") FontWeight.Black else FontWeight.Normal)
                }
            }
        }
    }
    @Composable fun group(t: String) {
        HorizontalDivider(color = ex.line)
        Text(t.uppercase(), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp, color = ex.muted,
            modifier = Modifier.width(labelW + colW * list.size).background(c.surfaceContainerLow).padding(horizontal = 8.dp, vertical = 8.dp))
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Compara los planes")
                Text("Todo lo que trae cada uno, lado a lado", fontSize = 13.sp, color = ex.muted, fontWeight = FontWeight.Normal)
            }
        },
        text = { BoxWithConstraints {
            if (maxWidth < labelW + colW * list.size) {
                small = true
                colW = ((maxWidth - 100.dp) / list.size.coerceAtLeast(1)).coerceIn(54.dp, 92.dp)
                labelW = (maxWidth - colW * list.size).coerceAtLeast(100.dp)
            }
            Column(Modifier.touchHorizontalScroll(rememberScrollState()).touchVerticalScroll(rememberScrollState())) {
                Row(Modifier.background(c.surfaceContainerLow), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(labelW))
                    list.forEach { p ->
                        Row(Modifier.width(colW).background(if (p.id == recommendedId) c.primaryContainer else Color.Transparent).padding(vertical = 10.dp, horizontal = if (small) 1.dp else 4.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            Text(planShortName(p.name), fontWeight = FontWeight.Bold, fontSize = if (small) 11.5.sp else 13.sp, textAlign = TextAlign.Center,
                                color = if (p.id == recommendedId) c.onPrimaryContainer else c.onSurface)
                            if (p.id == recommendedId && !small) { Spacer(Modifier.width(3.dp)); Icon(Icons.Rounded.Star, null, tint = Color(0xFFE0A100), modifier = Modifier.size(14.dp)) }
                        }
                    }
                }
                group("Tamaño")
                row("Equipos") { limitText(it.maxDevices, "", "").trim() }
                row("Usuarios") { limitText(it.maxUsers, "", "").trim() }
                row("Sucursales") { limitText(it.maxBranches, "", "").trim() }
                listOf(0 to "Vender y cobrar", 1 to kindTitle, 2 to "Empleados").forEach { (g, title) ->
                    val ks = all.filter { moduleGroup(it) == g }
                    if (ks.isNotEmpty()) {
                        group(title)
                        ks.forEach { k -> row(planModuleName(k)) { p -> if (k in keys.getValue(p.id)) "✓" else "—" } }
                    }
                }
            }
        } },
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

