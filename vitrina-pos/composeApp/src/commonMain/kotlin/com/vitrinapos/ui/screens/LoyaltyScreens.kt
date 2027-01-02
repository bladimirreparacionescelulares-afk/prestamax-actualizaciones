package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.data.clientPoints
import com.vitrinapos.data.pointBalancesFlow
import com.vitrinapos.data.pointsFlow
import com.vitrinapos.data.pointsOfSale
import com.vitrinapos.data.pointsToEarn
import com.vitrinapos.data.productGivesNoPoints
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Client
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Puntos para clientes (74) =================
// Configuración → Puntos para clientes, los puntos al cobrar (el chip del cliente, "Gana 21 puntos", "Usar puntos de
// María"), la ficha del cliente con su historial y el ajuste a mano. Las cuentas están en core (Loyalty).

/** El verde de los puntos (el de la marca) y su fondo suave. */
@Composable
private fun pointsGreen(): Pair<Color, Color> = MaterialTheme.colorScheme.primary to AppTheme.extra.okSoft

// ---------------- Configuración ----------------

/** Un campo como el de la maqueta: el título arriba y el número en negrita entre su texto ("RD$100 comprados"). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PointsField(label: String, value: String, onChange: (String) -> Unit, prefix: String, suffix: String, tag: String, modifier: Modifier = Modifier, decimal: Boolean = false) {
    val ex = AppTheme.extra
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.5.dp, ex.line, RoundedCornerShape(14.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
        // Cada palabra aparte: en el celular baja solo lo que no cabe ("a los 12 meses sin / comprar"). "RD$" va pegado al número.
        val words = prefix.trim().split(' ').filter { it.isNotEmpty() }
        val glued = prefix.isNotEmpty() && !prefix.endsWith(' ')
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.Center) {
            (if (glued) words.dropLast(1) else words).forEach { w -> Text(w, fontSize = 16.sp, modifier = Modifier.alignByBaseline()) }
            Row(Modifier.alignByBaseline()) {
                if (glued) Text(words.last(), fontSize = 16.sp, modifier = Modifier.alignByBaseline())
                // El campo mide lo que mide el número (en negrita), para que el texto de al lado quede pegado.
                val style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                val density = androidx.compose.ui.platform.LocalDensity.current
                val w = with(density) { measurer.measure(value.ifEmpty { "0" }, style).size.width.toDp() } + 3.dp
                BasicTextField(
                    value, { t -> onChange(t.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(9)) }, singleLine = true,
                    textStyle = style,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
                    modifier = Modifier.alignByBaseline().width(w.coerceIn(12.dp, 110.dp)).testTag(tag),
                )
            }
            suffix.split(' ').filter { it.isNotEmpty() }.forEach { w -> Text(w, fontSize = 16.sp, modifier = Modifier.alignByBaseline()) }
        }
    }
}

@Composable
private fun PointsSwitchRow(title: String, note: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            Text(note, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(on, onChange, Modifier.testTag(tag))
    }
}

/** Un chip redondo como los de la maqueta: verde suave con borde cuando está elegido. */
@Composable
private fun PointsChip(text: String, on: Boolean, modifier: Modifier = Modifier, hPad: Int = 14, onClick: () -> Unit) {
    val (green, soft) = pointsGreen()
    Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (on) green else MaterialTheme.colorScheme.onSurface, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(12.dp)).background(if (on) soft else MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (on) green else AppTheme.extra.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick)
            .padding(horizontal = hPad.dp, vertical = 7.dp), textAlign = TextAlign.Center)
}

/** Configuración → Puntos para clientes (también desde la ficha del cliente). "Guardar" arriba; Enter no guarda. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoyaltySettingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val start = remember { Loyalty.of(app.settingsNow) }
    var on by remember { mutableStateOf(start.on) }
    var per by remember { mutableStateOf(Money.toInput(start.perAmount)) }
    var worth by remember { mutableStateOf(Money.format(start.pointValue, "")) }
    var min by remember { mutableStateOf(start.minRedeem.toString()) }
    var months by remember { mutableStateOf(start.expireMonths.toString()) }
    var excluded by remember { mutableStateOf(start.excluded) }
    var days by remember { mutableStateOf(start.doubleDays) }
    var whatsapp by remember { mutableStateOf(start.whatsapp) }
    var pickCategory by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val categories by app.repo.categories.collectAsState()
    val draft = Loyalty.Config(on, Money.parse(per) ?: 0, Money.parse(worth) ?: 0, min.toLongOrNull() ?: 0, months.toIntOrNull() ?: -1, excluded, days, whatsapp)
    val problem = Loyalty.problem(draft)
    fun save() {
        if (busy) return
        problem?.let { app.toast(it); return }
        busy = true
        scope.launch {
            runCatching { app.repo.updateSettings { it.copy(loyalty = Loyalty.encode(draft)) } }
                .onSuccess { app.toast("Puntos guardados") }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    val rules: @Composable (Modifier) -> Unit = { m ->
        AppCard(m.testTag("puntos-reglas"), padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
            Text("Puntos para clientes", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.height(6.dp))
            PointsSwitchRow("Dar puntos en las ventas", "Solo a clientes con nombre en la venta", on, "puntos-encender") { on = it }
            HorizontalDivider(color = ex.line)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PointsField("Gana 1 punto por cada", per, { per = it }, sym, "comprados", "puntos-cada", Modifier.weight(1f), decimal = true)
                PointsField("Cada punto vale", worth, { worth = it }, sym, "al canjear", "puntos-vale", Modifier.weight(1f), decimal = true)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PointsField("Mínimo para canjear", min, { min = it }, "", "puntos", "puntos-minimo", Modifier.weight(1f))
                PointsField("Los puntos vencen", months, { months = it }, "a los ", if (months == "1") "mes sin comprar" else "meses sin comprar", "puntos-vencen", Modifier.weight(1f))
            }
            if (months == "0") Text("Con 0, los puntos no vencen nunca.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            val (green, soft) = pointsGreen()
            Text(problem ?: Loyalty.summary(draft, sym), fontSize = 14.sp, fontWeight = FontWeight.Bold, lineHeight = 19.sp,
                color = if (problem != null) ex.warn else green,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (problem != null) ex.warnSoft else soft).padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
    val extras: @Composable (Modifier) -> Unit = { m ->
        AppCard(m.testTag("puntos-extras"), padding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
            Text("No dan puntos", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Productos que casi no dejan ganancia", fontSize = 13.sp, color = ex.muted)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.filter { it.id in excluded }.forEach { c -> PointsChip("${c.name} ✕", true) { excluded = excluded - c.id } }
                PointsChip("+ Categoría", false, Modifier.testTag("puntos-agregar-categoria")) { pickCategory = true }
            }
            Spacer(Modifier.height(16.dp))
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp)) { append("Días dobles") }
                withStyle(SpanStyle(color = ex.muted, fontSize = 13.sp)) { append(" · opcional") }
            })
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Loyalty.dayLetters.forEachIndexed { i, l ->
                    val d = i + 1
                    PointsChip(l, d in days, Modifier.widthIn(min = 40.dp).testTag("puntos-dia-$d"), hPad = 9) { days = if (d in days) days - d else days + d }
                }
            }
            Text(Loyalty.doubleText(days), fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(6.dp))
            PointsSwitchRow("Decirle los puntos por WhatsApp",
                "\"" + Loyalty.whatsappText(draft, s.businessName.ifBlank { "tu negocio" }, 35, 0, 1_275, sym) + "\"", whatsapp, "puntos-whatsapp") { whatsapp = it }
        }
    }
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        ScreenHeader("Puntos para clientes", subtitle = "Configuración", onBack = { app.back() }) {
            Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(end = 8.dp).testTag("puntos-guardar"),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                com.vitrinapos.ui.components.SavingLabel("Guardar", busy)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    rules(Modifier.weight(1.15f))
                    extras(Modifier.weight(1f))
                } else {
                    rules(Modifier.fillMaxWidth())
                    extras(Modifier.fillMaxWidth())
                }
            }
        }
    }
    if (pickCategory) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { pickCategory = false },
        title = { Text("¿Qué categoría no da puntos?") },
        text = {
            val left = categories.filter { it.id !in excluded }
            Column(Modifier.heightIn(max = 420.dp).touchVerticalScroll(rememberScrollState())) {
                if (left.isEmpty()) Text("No hay más categorías. Créalas en Catálogo → Categorías.", fontSize = 13.sp, color = ex.muted)
                left.forEach { c ->
                    Text(c.name, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .clickable { excluded = excluded + c.id; pickCategory = false }.padding(horizontal = 8.dp, vertical = 12.dp).testTag("puntos-cat-${c.id}"))
                }
            }
        },
        confirmButton = { TextButton(onClick = { pickCategory = false }) { Text("Cerrar") } },
    )
}

// ---------------- Al vender y cobrar ----------------

/** Los puntos que tiene el cliente de la venta (0 si no tiene o si se le vencieron). */
@Composable
internal fun clientPointsNow(clientId: Long?): Long {
    val app = LocalAppState.current
    val balances by remember { app.repo.pointBalancesFlow() }.collectAsState(emptyMap())
    return clientId?.let { balances[it] } ?: 0L
}

/** Cobrar con puntos: lo que eligió el cajero ("Usar puntos de María", cuántos) y lo que vale. */
@Stable
class PointsPay internal constructor(val cfg: Loyalty.Config, val has: Long, val left: Long, private val onState: androidx.compose.runtime.MutableState<Boolean>,
    private val wantedState: androidx.compose.runtime.MutableState<Long?>) {
    var on: Boolean get() = onState.value; set(v) { onState.value = v }
    var wanted: Long? get() = wantedState.value; set(v) { wantedState.value = v }
    /** Los puntos que se usan (0 = no se usan). */
    val used: Long get() = if (on && cfg.on) (wanted ?: 0L).coerceAtLeast(0) else 0L
    /** Lo que se descuenta (centavos). */
    val pay: Long get() = if (problem == null) Loyalty.value(cfg, used) else 0L
    val max: Long get() = Loyalty.maxUsable(cfg, has, left)
    fun problemText(sym: String): String? = Loyalty.redeemProblem(cfg, used, has, left, sym)
    val problem: String? get() = problemText("RD$")
    /** Se puede cobrar: sin puntos, o con unos que se pueden usar. */
    val ok: Boolean get() = used == 0L || problem == null
    /** ¿Sale "Usar puntos de …"? (encendido, con cliente y con puntos). */
    val shown: Boolean get() = cfg.on && has > 0
}

/** Para las capturas: "Usar puntos" ya encendido con cuántos puntos. */
object PointsPreview {
    var on = false
    var wanted: Long? = null
    fun reset() { on = false; wanted = null }
}

/** El estado de "Usar puntos" para el cliente de la venta. [left]: lo que falta por pagar antes de los puntos. */
@Composable
fun rememberPointsPay(clientId: Long?, left: Long): PointsPay {
    val app = LocalAppState.current
    val cfg = Loyalty.of(app.settings)
    val has = clientPointsNow(clientId)
    val onState = remember(clientId) { mutableStateOf(PointsPreview.on) }
    val wanted = remember(clientId) { mutableStateOf(PointsPreview.wanted) }
    return PointsPay(cfg, has, left, onState, wanted)
}

/** Arriba de Cobrar: el cliente con su teléfono y el chip "⭐ 1,240 puntos = RD$1,240.00". */
@Composable
fun CheckoutClientPoints(client: Client?) {
    val app = LocalAppState.current
    val cfg = Loyalty.of(app.settings)
    if (client == null || !cfg.on) return
    val has = clientPointsNow(client.id)
    AppCard(Modifier.fillMaxWidth().testTag("cobro-cliente-puntos")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("👤 ${client.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (client.phone.isNotBlank()) Text(client.phone, fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            PointsBalanceChip(has, cfg)
        }
    }
}

/** "⭐ 1,240 puntos" con "= RD$1,240.00" debajo. */
@Composable
private fun PointsBalanceChip(has: Long, cfg: Loyalty.Config) {
    val (green, soft) = pointsGreen()
    val sym = LocalAppState.current.settings.currencySymbol
    Column(horizontalAlignment = Alignment.End) {
        Text("⭐ ${Loyalty.fmt(has)} puntos", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = green,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(soft).padding(horizontal = 12.dp, vertical = 4.dp).testTag("chip-puntos"))
        Text("= ${Money.format(Loyalty.value(cfg, has), sym)}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
    }
}

/** El carrito de la computadora: el chip de los puntos del cliente elegido (debajo de su nombre). */
@Composable
fun CartClientPoints(app: AppState) {
    val cfg = Loyalty.of(app.settings)
    val client = app.cartClient
    if (client == null || !cfg.on) return
    val has = clientPointsNow(client.id)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(client.phone, Modifier.weight(1f), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
        PointsBalanceChip(has, cfg)
    }
}

/** Debajo del total: "Gana 21 puntos con esta compra". [pointsPaid]: lo que se paga con puntos (no da puntos). */
@Composable
fun PointsEarnLine(app: AppState, total: Long, pointsPaid: Long = 0) {
    val s = app.settings
    if (app.cartClient == null || !Loyalty.of(s).on) return
    // Venta al por mayor (85): no gana puntos.
    if (app.cartWholesale && app.wholesaleOn(s)) {
        Text("Las ventas por mayor no acumulan puntos", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.testTag("mayor-sin-puntos"))
        return
    }
    val n = app.repo.pointsToEarn(app.cart, total, pointsPaid, s = s)
    val green = MaterialTheme.colorScheme.primary
    Text(buildAnnotatedString {
        append("Gana ")
        withStyle(SpanStyle(color = green, fontWeight = FontWeight.Bold)) { append("${Loyalty.fmt(n)} ${if (n == 1L) "punto" else "puntos"}") }
        append(" con esta compra")
        if (Loyalty.isDouble(Loyalty.of(s), Time.now())) append(" (día doble)")
    }, fontSize = 13.sp, color = AppTheme.extra.muted, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().testTag("gana-puntos"))
}

/** En la línea del carrito: "No da puntos" (su categoría no da puntos). */
@Composable
fun PointsLineHint(productId: Long?) {
    val app = LocalAppState.current
    if (app.cartClient == null || !app.repo.productGivesNoPoints(productId, app.settings)) return
    Text("No da puntos", fontSize = 11.sp, color = AppTheme.extra.muted)
}

/**
 * Cobrar: "⭐ Usar puntos de María · Tiene 1,240 = RD$1,240.00" con el interruptor; encendido, "Puntos a usar", "Se
 * descuenta" y los atajos 500 / 1,000 / Todos. Debajo, "Falta por pagar" ([due]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckoutPointsCard(p: PointsPay, client: Client?, due: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    if (client == null || !p.shown) return
    val (green, soft) = pointsGreen()
    val first = client.name.trim().substringBefore(' ')
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(soft).padding(horizontal = 16.dp, vertical = 12.dp).testTag("cobro-puntos"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val canUse = p.has >= p.cfg.minRedeem
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("⭐ Usar puntos de $first", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Tiene ${Loyalty.fmt(p.has)} = ${Money.format(Loyalty.value(p.cfg, p.has), sym)}" +
                    if (!canUse) " · se usan desde ${Loyalty.fmt(p.cfg.minRedeem)}" else "", fontSize = 13.sp, color = ex.muted)
            }
            Switch(p.on, { v -> p.on = v; if (v && p.wanted == null) p.wanted = p.max.takeIf { it >= p.cfg.minRedeem } }, enabled = canUse, modifier = Modifier.testTag("puntos-usar"))
        }
        if (p.on) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (p.problem != null && p.used > 0) ex.danger else green, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("Puntos a usar", fontSize = 12.sp, color = ex.muted)
                    BasicTextField(p.wanted?.let { Loyalty.fmt(it) } ?: "", { t -> p.wanted = t.filter { it.isDigit() }.take(9).toLongOrNull() }, singleLine = true,
                        textStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(green), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag("puntos-a-usar"))
                }
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, ex.line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("Se descuenta", fontSize = 12.sp, color = ex.muted)
                    Text(Money.format(p.pay, sym), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.testTag("puntos-descuento"))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(500L, 1_000L).filter { it < p.max && it >= p.cfg.minRedeem }.forEach { n ->
                    PointsChip(Loyalty.fmt(n), p.wanted == n, Modifier.testTag("puntos-chip-$n")) { p.wanted = n }
                }
                if (p.max >= p.cfg.minRedeem) PointsChip("Todos (${Loyalty.fmt(p.max)})", p.wanted == p.max, Modifier.testTag("puntos-chip-todos")) { p.wanted = p.max }
            }
            p.problemText(sym)?.takeIf { p.used > 0 }?.let { Text(it, fontSize = 13.sp, color = ex.danger, fontWeight = FontWeight.SemiBold) }
            // Sin internet se usan hasta los que este equipo sabe que tiene; la nube lo confirma al llegar la venta.
            if (p.pay > 0 && app.repo.offlineNow) Text(com.vitrinapos.data.OfflineQueue.CONFIRM_TEXT, fontSize = 12.sp, color = ex.warn,
                modifier = Modifier.testTag("puntos-sin-internet"))
        }
    }
    if (p.pay > 0) Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Falta por pagar", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(Money.format(due, sym), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.testTag("falta-por-pagar"))
    }
}

/**
 * Después de cobrar, con "Decirle los puntos por WhatsApp": abre WhatsApp con el mensaje de sus puntos (como los otros
 * avisos por WhatsApp). Sin teléfono o sin puntos en la venta, no hace nada.
 */
suspend fun sendPointsWhatsapp(app: AppState, saleId: Long, client: Client?) {
    val s = app.settingsNow
    val c = Loyalty.of(s)
    if (!c.on || !c.whatsapp || client == null) return
    val number = whatsappNumber(client.phone, s.whatsappCountry) ?: return
    val info = app.repo.pointsOfSale(saleId) ?: return
    val text = Loyalty.whatsappText(c, s.businessName, info.earned, info.used, info.balance, s.currencySymbol)
    val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!app.platform.openUrl(url)) { app.platform.shareText(text, "Puntos"); app.toast("No se pudo abrir WhatsApp: el mensaje se copió") }
}

// ---------------- La ficha del cliente ----------------

/**
 * Puntos en la ficha del cliente: cuántos tiene (y lo que valen), cuándo vencen, cada movimiento (ganó, usó, vencieron,
 * ajuste, devolución) y "Ajustar puntos" (con el permiso "Saldo a favor de clientes").
 */
@Composable
fun ClientPointsSection(client: Client) {
    val app = LocalAppState.current
    val s = app.settings
    val cfg = Loyalty.of(s)
    val sym = s.currencySymbol
    val ex = AppTheme.extra
    val history by remember(client.id) { app.repo.pointsFlow(client.id) }.collectAsState(emptyList())
    val now by produceState<com.vitrinapos.data.ClientPoints?>(null, client.id, history.size, s.loyalty) { value = app.repo.clientPoints(client.id) }
    val canManage = app.can(Permission.CLIENT_CREDIT)
    var adjust by remember { mutableStateOf(false) }
    var showAll by remember(client.id) { mutableStateOf(false) }
    if (!cfg.on && history.isEmpty()) return
    val (green, soft) = pointsGreen()
    val info = now
    AppCard(Modifier.testTag("ficha-puntos")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(soft).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("⭐ Puntos", color = green, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                if (info != null) Text("Valen ${Money.format(Loyalty.value(cfg, info.effective), sym)}", color = green, fontSize = 12.5.sp)
            }
            com.vitrinapos.ui.components.FitText(Loyalty.fmt(info?.effective ?: 0), 22.sp, fontWeight = FontWeight.ExtraBold, color = green, minSize = 15.sp)
        }
        when {
            info?.expired == true -> Text("Se le vencieron ${Loyalty.fmt(info.balance)} puntos por no comprar en ${cfg.expireMonths} meses. Se anotan al volver a comprar.",
                fontSize = 12.5.sp, color = ex.warn, modifier = Modifier.padding(top = 8.dp))
            info?.expiresAt != null -> Text("Vencen el ${Time.date(info.expiresAt ?: 0)} si no vuelve a comprar.", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        }
        if (!cfg.on) Text("Los puntos están apagados: no gana ni usa puntos al vender.", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
        if (history.isEmpty()) Text("Todavía no tiene puntos. Los gana al comprar con su nombre en la venta.",
            fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        val shown = if (showAll) history else history.take(8)
        shown.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = ex.line)
            Row(Modifier.fillMaxWidth().clickable(enabled = m.saleId != null && m.saleId!! > 0) { m.saleId?.let { app.open(Screen.SaleDetail(it)) } }
                .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(Loyalty.label(m.kind), m.saleNumber?.takeIf { it > 0 }?.let { "venta #$it" },
                        m.note.takeIf { m.kind == Loyalty.ADJUSTED && it.isNotBlank() }?.let { "“$it”" }).joinToString(" · "),
                        fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(Time.dateTime(m.createdAt), m.note.takeIf { m.kind != Loyalty.ADJUSTED && it.isNotBlank() }, m.userName.takeIf { it.isNotBlank() },
                        "quedan ${Loyalty.fmt(m.balance)}").joinToString(" · "), fontSize = 11.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text((if (m.points > 0) "+" else "−") + Loyalty.fmt(kotlin.math.abs(m.points)), fontWeight = FontWeight.Bold,
                    color = if (m.points > 0) ex.ok else ex.danger)
            }
        }
        if (history.size > 8 && !showAll) TextButton(onClick = { showAll = true }) { Text("Ver todo (${history.size})") }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canManage) OutlinedButton(onClick = { adjust = true }, modifier = Modifier.weight(1f).height(48.dp).testTag("puntos-ajustar"), shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("± Ajustar puntos", fontWeight = FontWeight.Bold, color = ex.ok, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (app.can(Permission.SETTINGS)) OutlinedButton(onClick = { app.open(Screen.LoyaltySettings) }, modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("Configurar puntos", fontWeight = FontWeight.Bold, color = ex.ok, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (adjust) AdjustPointsDialog(client, info?.effective ?: 0) { adjust = false }
}

/** "Ajustar puntos": dar o quitar (nunca más de los que tiene), con el motivo obligatorio. Queda en la actividad. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdjustPointsDialog(client: Client, balance: Long, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    var give by remember { mutableStateOf(true) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val n = amount.toLongOrNull() ?: 0L
    val tooMuch = !give && n > balance
    val ok = n > 0 && !tooMuch && note.isNotBlank() && !busy
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = {
            Column {
                Text("Ajustar puntos")
                Text("${client.name} · tiene ${Loyalty.fmt(balance)}", fontSize = 13.sp, color = ex.muted)
            }
        },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PointsChip("+ Dar", give, Modifier.testTag("ajuste-dar")) { give = true }
                    PointsChip("− Quitar", !give, Modifier.testTag("ajuste-quitar")) { give = false }
                }
                TextInput(amount, { t -> amount = t.filter { it.isDigit() }.take(9) }, "Cuántos puntos", Modifier.fillMaxWidth().testTag("ajuste-puntos"),
                    keyboard = KeyboardType.Number, error = if (tooMuch) "Solo tiene ${Loyalty.fmt(balance)}" else null)
                TextInput(note, { note = it.take(200) }, "Motivo (obligatorio)", Modifier.fillMaxWidth().testTag("ajuste-motivo"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Loyalty.adjustReasons.forEach { r -> PointsChip(r, note == r) { note = r } }
                }
                if (n > 0 && !tooMuch) Text("Tendrá ${Loyalty.fmt(if (give) balance + n else balance - n)} puntos. Queda anotado en su historial y en la actividad, con tu nombre.",
                    fontSize = 13.sp, color = ex.muted)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(enabled = ok, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.adjustPoints(client.id, if (give) n else -n, note) }
                        .onSuccess { app.toast("Puntos guardados"); onDone() }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
                }
            }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("ajuste-ok")) { com.vitrinapos.ui.components.SavingLabel(if (give) "Dar puntos" else "Quitar puntos", busy) }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text("Cancelar") } },
    )
}
