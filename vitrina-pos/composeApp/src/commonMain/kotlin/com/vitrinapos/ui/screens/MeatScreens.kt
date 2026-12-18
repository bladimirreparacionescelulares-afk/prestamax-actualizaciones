package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Butcher
import com.vitrinapos.data.CutLine
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Time
import com.vitrinapos.data.Units
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToLong

// ================= Carnicería (Fase 1): comprar por kilo, vender por libra, recibir la carne y despiezar =================

private val WEIGHT_UNITS = listOf("lb", "kg", "oz")

/** "RD$16,800" sin centavos cuando son cero; "16,800" sin símbolo. */
private fun whole(c: Long, sym: String) = Money.whole(c, sym)

/** Una cantidad de peso con dos decimales como mucho: "22.05", "80", "176.37". */
internal fun kg2(x: Double): String = (Math.round(x * 100) / 100.0).fmtQty()

/** Con una decimal, siempre con punto: "40.0", "9.3". */
private fun one(x: Double): String = String.format(java.util.Locale.US, "%.1f", x)

/** "lb", "kg"… para mostrar junto a un número. */
private fun short(u: String) = Scale.norm(u)

/** La etiqueta de color de una línea: "Para despiezar" (ámbar) o "Corte listo" (verde). */
@Composable
internal fun MeatTag(text: String, warn: Boolean) {
    val ex = AppTheme.extra
    val fg = if (warn) ex.warn else ex.ok
    Text(
        text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (warn) ex.warnSoft else ex.okSoft)
            .border(1.dp, fg, RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

// ---------------- 1 · En la ficha: "La vendo por" / "La compro por" ----------------

/**
 * En "¿Cómo lo vendes?" → Por peso: "La vendo por" y "La compro por" (Libra, Kilo u Onza). Una pieza para despiezar se
 * compra y se guarda por la misma ("La compro y la guardo por").
 */
@Composable
fun MeatUnitFields(unit: String, onUnit: (String) -> Unit, buyUnit: String, onBuyUnit: (String) -> Unit, carcass: Boolean) {
    val sell = Scale.norm(unit)
    val buy = if (carcass) sell else Butcher.buyUnitOf(sell, buyUnit)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        DropdownField(if (carcass) "La compro y la guardo por" else "La vendo por", sell, WEIGHT_UNITS, { Units.label(it) }, { it?.let(onUnit) }, Modifier.weight(1f).testTag("vendo-por"), noneLabel = null)
        if (!carcass) DropdownField("La compro por", buy, WEIGHT_UNITS, { Units.label(it) }, { onBuyUnit(if (it == null || it == sell) "" else it) }, Modifier.weight(1f).testTag("compro-por"), noneLabel = null)
    }
}

/** "Es una pieza para despiezar" (cerdo entero, cuarto de res…): entra en su unidad de compra y se despieza después. */
@Composable
fun MeatCarcassSwitch(unit: String, buyUnit: String, carcass: Boolean, onCarcass: (Boolean) -> Unit) {
    val ex = AppTheme.extra
    val sell = Scale.norm(unit)
    val buyName = Scale.unitName(if (carcass) sell else Butcher.buyUnitOf(sell, buyUnit))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, ex.line, RoundedCornerShape(14.dp)).clickable { onCarcass(!carcass) }
            .padding(horizontal = 14.dp, vertical = 6.dp).testTag("pieza-despiezar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Es una pieza para despiezar", fontWeight = FontWeight.SemiBold)
            Text("Cerdo entero, cuarto de res…: entra en ${buyName}s y en Inventario → Recibir carne se despieza en sus cortes.", fontSize = 12.sp, color = ex.muted)
        }
        Switch(carcass, { onCarcass(it) })
    }
}

/**
 * El precio de un producto por peso en la ficha (③ Precio por libra): el costo por la unidad de compra ("Me cuesta el
 * kilo") y el precio por la de venta ("Precio por libra"). Si son distintas se ve lo que sale la de venta ("Te sale a
 * RD$190.51 la libra"). El costo que se guarda es siempre por la unidad de venta. La ganancia y el precio sugerido con
 * 20, 30 y 40 %.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeatPriceFields(
    unit: String, buyUnit: String, carcass: Boolean,
    cost: Long?, onCost: (Long?) -> Unit,
    price: Long?, onPrice: (Long?) -> Unit,
    costEdit: Boolean, costSee: Boolean, priceError: String?,
) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val sell = Scale.norm(unit)
    val buy = if (carcass) sell else Butcher.buyUnitOf(sell, buyUnit)
    val differs = buy != sell
    val sellName = Scale.unitName(sell)
    // Lo escrito en "Me cuesta el kilo" (así no se reescribe mientras se teclea); el costo guardado es por la unidad de venta.
    var typed by remember { mutableStateOf<Long?>(cost?.let { if (differs) Butcher.buyCost(it, buy, sell) else it }) }
    var units by remember { mutableStateOf(buy to sell) }
    LaunchedEffect(buy, sell) {
        // Al cambiar una unidad, lo que se escribió sigue siendo el precio de compra: se recalcula el de venta (al abrir, no).
        if (units == (buy to sell)) return@LaunchedEffect
        units = buy to sell
        typed?.let { onCost(if (differs) Butcher.sellCost(it, buy, sell) else it) }
    }
    val stored = if (differs) typed?.let { Butcher.sellCost(it, buy, sell) } else cost
    val per = if (sell == "kg") "el kilo" else "la $sellName"
    val priceLabel = if (carcass) "Precio si la vendes entera, por $sellName *" else "Precio por $sellName *"
    val costField: @Composable (Modifier) -> Unit = { m ->
        if (costEdit) MoneyInput(
            if (differs) typed else cost,
            { v -> typed = v; onCost(if (differs) v?.let { Butcher.sellCost(it, buy, sell) } else v) },
            "Me cuesta ${if (buy == "lb") "la libra" else if (buy == "oz") "la onza" else "el kilo"}",
            m.testTag("costo-compra"),
            accent = if (differs) MaterialTheme.colorScheme.primary else null,
        ) else if (costSee) Column(m.clip(RoundedCornerShape(14.dp)).background(ex.line.copy(alpha = 0.35f)).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text("Costo por $sellName", fontSize = 12.sp, color = ex.muted)
            Text(Money.format(cost ?: 0, sym), fontWeight = FontWeight.Bold)
            Text("Sin permiso para cambiarlo", fontSize = 11.sp, color = ex.muted)
        }
    }
    val priceField: @Composable (Modifier) -> Unit = { m -> MoneyInput(price, onPrice, priceLabel, m.testTag("precio-venta"), error = priceError) }
    // El costo y el precio lado a lado (como en la maqueta); el de la pieza entera lleva un título largo y va debajo.
    if (carcass || !costSee) { costField(Modifier.fillMaxWidth()); priceField(Modifier.fillMaxWidth()) }
    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) { costField(Modifier.weight(1f)); priceField(Modifier.weight(1f)) }
    if (costSee && differs && (stored ?: 0) > 0) {
        val (fg, bg) = infoColors()
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 16.dp, vertical = 11.dp).testTag("te-sale-a"), verticalAlignment = Alignment.CenterVertically) {
            Text("Te sale a", color = fg, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text("${Money.format(stored ?: 0, sym)} $per", color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        }
        Text(Butcher.factorText(buy, sell), fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(start = 2.dp))
    }
    val c = if (costSee) stored ?: 0 else 0
    val p = price ?: 0
    if (c > 0 && p > 0) {
        val gain = p - c
        val pct = Butcher.gainPct(c, p)
        val good = gain >= 0
        Text(
            if (good) "Ganas ${Money.format(gain, sym)} por $sellName" + (pct?.let { " ($it %)" } ?: "")
            else "Pierdes ${Money.format(-gain, sym)} por $sellName: el precio está por debajo del costo",
            color = if (good) ex.ok else ex.danger, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (good) ex.okSoft else ex.dangerSoft).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
    if (c > 0) {
        Text("Precio sugerido por $sellName", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
        val chosen = price?.let { Butcher.suggestedPct(c, it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Butcher.SUGGESTED.forEach { pct ->
                val on = chosen == pct
                val sp = Butcher.suggested(c, pct)
                Text(
                    "$pct % · ${whole(sp, sym)}", fontWeight = FontWeight.Bold, fontSize = 13.5.sp,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) ex.okSoft else MaterialTheme.colorScheme.surface)
                        .border(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else ex.line, RoundedCornerShape(50))
                        .clickable { onPrice(sp) }.padding(horizontal = 14.dp, vertical = 7.dp).testTag("sugerido-$pct"),
                )
            }
        }
    }
}

// ---------------- La báscula conectada: pesar una carne o un corte ----------------

/**
 * Pesar en la báscula conectada: el peso en [unit] (kilos de la pieza o libras del corte), "Quieto" y "Usar este peso".
 * Si la báscula no responde, se puede escribir.
 */
@Composable
fun MeatWeighDialog(title: String, unit: String, onDismiss: () -> Unit, onWeight: (Double) -> Unit) {
    val app = LocalAppState.current
    DisposableEffect(Unit) {
        app.liveScale.acquire(app.settingsNow)
        onDispose { app.liveScale.release() }
    }
    val ui by app.liveScale.state.collectAsState()
    var manual by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf<Double?>(null) }
    val r = ui.shown?.takeIf { ui.live }
    val w = r?.let { Scale.round3(Scale.convert(it.weight, it.unit, unit)) }
    val stable = r != null && r.state == LiveScale.State.STABLE && (w ?: 0.0) > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (manual) QtyInput(typed, { typed = it }, "Peso en ${Scale.unitName(unit)}s")
                else {
                    Text(if (w != null) "${Scale.fmt3(w)} ${short(unit)}" else "—", fontSize = 44.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Text(
                        when {
                            ui.status == com.vitrinapos.LiveScaleService.Status.CONNECTING -> "Conectando con la báscula…"
                            ui.status == com.vitrinapos.LiveScaleService.Status.NO_ANSWER || ui.status == com.vitrinapos.LiveScaleService.Status.ERROR -> "La báscula no responde: escribe el peso."
                            stable -> "Quieto · toca Usar este peso"
                            r?.state == LiveScale.State.MOTION -> "Moviéndose… espera"
                            else -> "Pon la carne en la báscula"
                        },
                        color = if (stable) AppTheme.extra.ok else AppTheme.extra.warn, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { (if (manual) typed else w)?.takeIf { it > 0 }?.let(onWeight) }, enabled = if (manual) (typed ?: 0.0) > 0 else stable) { Text("Usar este peso") }
        },
        dismissButton = { TextButton(onClick = { manual = !manual }) { Text(if (manual) "Usar báscula" else "Escribir peso") } },
    )
}

// ---------------- 2 · Recibir carne ----------------

/** Una línea de "Recibir carne": la carne, cuánto llegó y a cuánto, en su unidad de compra (kilos). */
private data class IntakeLine(val product: Product, val qty: Double?, val cost: Long?) {
    val buy: String get() = Butcher.buyUnitOf(product)
    val sell: String get() = Scale.norm(product.unit)
    val piece: Boolean get() = product.carcass == 1L
    val total: Long get() = Math.round((qty ?: 0.0) * (cost ?: 0))
    /** Lo que entra al inventario en la unidad de venta (22.05 lb). */
    val entering: Double get() = Butcher.sellQty(qty ?: 0.0, buy, sell)
    fun purchaseLine() = PurchaseLine(product.id, entering, Butcher.sellCost(cost ?: 0, buy, sell), buyQty = qty ?: 0.0, buyUnit = buy, buyCost = cost ?: 0)
}

/**
 * "Recibir carne" (Inventario y Compras): el día que llegue (diario, cada 2 días o semanal). Las carnes con sus kilos
 * (escritos o pesados en la báscula) y el precio del kilo; los cortes listos entran convertidos a libras y las piezas
 * ("Para despiezar") quedan en kilos hasta despiezarlas. Se guarda como una compra normal (cuentas por pagar, 606, costo).
 */
@Composable
fun MeatIntakeScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val suppliers by app.repo.suppliers.collectAsState()
    val all by app.repo.products.collectAsState()
    val areas by app.repo.areas.collectAsState()
    val area = app.reportArea(s)
    val meats = remember(all, area, areas, s) { Butcher.meats(app.repo.inArea(all, area, s)) }
    var supplier by remember { mutableStateOf<com.vitrinapos.db.Supplier?>(null) }
    var payment by remember { mutableStateOf("Contado") }
    var creditDays by remember { mutableStateOf(7) }
    val now = remember { Time.now() }
    var date by remember { mutableStateOf(meatDateText(now)) }
    var ncf by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<IntakeLine>() }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true = para pesar
    var editing by remember { mutableStateOf<Int?>(null) }
    var weighFor by remember { mutableStateOf<Product?>(null) }
    var review by remember { mutableStateOf<IntakeLine?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Lo que costó la última entrada de cada carne (por kilo): para el precio de ahora y el aviso de que subió.
    val before = remember { mutableStateMapOf<Long, Long?>() }
    LaunchedEffect(lines.map { it.product.id }) {
        lines.map { it.product }.filter { it.id !in before }.forEach { p -> before[p.id] = app.repo.lastBuyCost(p) }
    }
    val docDate = parseMeatDate(date)
    val ncfError = com.vitrinapos.data.ncfProblem(ncf)
    val total = lines.sumOf { it.total }
    val scaleOn = app.scaleLiveOn(s)
    val pending = (Butcher.pending(all).map { it.id } + lines.filter { it.piece && (it.qty ?: 0.0) > 0 }.map { it.product.id }).toSet().size
    com.vitrinapos.ui.components.TrackUnsaved(lines.isNotEmpty())

    fun add(p: Product, qty: Double? = null) {
        val i = lines.indexOfFirst { it.product.id == p.id }
        if (i >= 0) {
            if (qty != null) lines[i] = lines[i].copy(qty = (lines[i].qty ?: 0.0) + qty)
            editing = i
        } else {
            val buy = Butcher.buyUnitOf(p)
            val last = before[p.id]
            lines += IntakeLine(p, qty, last ?: Butcher.buyCost(p.cost, buy, p.unit).takeIf { it > 0 })
            editing = lines.lastIndex
            if (p.id !in before) scope.launch {
                val c = app.repo.lastBuyCost(p)
                before[p.id] = c
                val j = lines.indexOfFirst { it.product.id == p.id }
                if (j >= 0 && c != null && lines[j].cost == Butcher.buyCost(p.cost, buy, p.unit).takeIf { it > 0 }) lines[j] = lines[j].copy(cost = c)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val areaName = area?.let { id -> areas.firstOrNull { it.id == id }?.name }
        ScreenHeader("Recibir carne", subtitle = listOfNotNull(
            if (docDate != null && Time.startOfDay(docDate) == Time.startOfDay(now)) "Hoy ${Time.time(now)}" else date, areaName?.let { "Área $it" },
        ).joinToString(" · "), onBack = { app.back() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AreaSelector(allLabel = "Todas las áreas")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DropdownField("Suplidor", supplier, suppliers, { it.name }, { supplier = it }, Modifier.weight(1f), noneLabel = "Sin suplidor")
                DropdownField("Pago", payment, listOf("Contado", PaymentMethods.CREDIT, PaymentMethods.TRANSFER, PaymentMethods.CARD), { it }, { payment = it ?: "Contado" }, Modifier.weight(1f), noneLabel = null)
            }
            if (payment == PaymentMethods.CREDIT) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Vence en", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                listOf(7, 15, 30).forEach { d ->
                    com.vitrinapos.ui.components.FlatFilterChip(selected = creditDays == d, onClick = { creditDays = d }, label = { Text("$d días") }, shape = RoundedCornerShape(10.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(date, { date = it.filter { c -> c.isDigit() || c == '/' }.take(10) }, "Fecha", Modifier.weight(1f),
                    error = if (docDate == null) "Usa día/mes/año" else null, placeholder = "dd/mm/aaaa")
                TextInput(ncf, { ncf = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(13) }, "NCF (si te lo dan)", Modifier.weight(1f),
                    error = if (ncf.isNotBlank()) ncfError else null, placeholder = "B0100000123")
            }
            if (lines.isEmpty()) {
                AppCard(padding = PaddingValues(16.dp)) {
                    Text("¿Qué llegó hoy?", fontWeight = FontWeight.Bold)
                    Text(
                        if (meats.isEmpty()) "Primero crea tus carnes en Productos: «La vendo por» Libra (y «La compro por» Kilo si la compras así). Para las piezas enteras (cerdo, cuarto de res), marca «Es una pieza para despiezar»."
                        else "Agrega cada carne con sus kilos y el precio del kilo. Los cortes listos entran en libras; las piezas enteras quedan para despiezar.",
                        fontSize = 13.sp, color = ex.muted,
                    )
                }
            } else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                lines.forEachIndexed { i, l ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().clickable { editing = i }.padding(vertical = 10.dp).testTag("linea-carne-$i"), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(l.product.fullName, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                MeatTag(if (l.piece) "Para despiezar" else "Corte listo", l.piece)
                            }
                            val q = l.qty
                            Text(
                                if (q == null || q <= 0) "Toca para escribir los ${Scale.unitName(l.buy)}s"
                                else "${kg2(q)} ${short(l.buy)} × ${whole(l.cost ?: 0, sym)}" +
                                    (if (!l.piece && l.buy != l.sell) " · entran ${kg2(l.entering)} ${short(l.sell)}" else ""),
                                fontSize = 13.sp, color = if (q == null || q <= 0) ex.warn else ex.muted,
                            )
                        }
                        Text(Money.whole(l.total, ""), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { picking = false }, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.line),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("+ Agregar carne", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { if (scaleOn) picking = true else app.toast("Para pesar aquí, conecta la báscula en Configuración → Báscula de esta caja") },
                    modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.line), contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = if (scaleOn) MaterialTheme.colorScheme.primary else ex.muted),
                ) { Text("⚖ Pesar en la báscula", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            // El aviso de que subió: lo de ahora contra la última entrada de esa carne.
            lines.forEach { l ->
                val old = Butcher.rose(before[l.product.id], l.cost ?: 0) ?: return@forEach
                Text(
                    Butcher.roseText(l.product.fullName, old, l.buy, sym) + if (l.piece) " ¿Revisar los precios de sus cortes?" else " ¿Revisar su precio de venta?",
                    color = ex.warn, fontWeight = FontWeight.Bold, fontSize = 13.5.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).clickable { review = l }.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Total", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Text(whole(total, sym), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val ok = lines.filter { (it.qty ?: 0.0) > 0 }
                        if (saving || ok.isEmpty() || docDate == null || (ncf.isNotBlank() && ncfError != null)) return@Button
                        if (ok.any { (it.cost ?: 0) <= 0 }) { app.toast("Escribe el precio del kilo de cada carne"); return@Button }
                        saving = true
                        scope.launch {
                            runCatching {
                                app.repo.savePurchase(
                                    supplier, supplier?.name ?: "", supplier?.docId ?: "", ncf, docDate, ok.map { it.purchaseLine() }, 0, payment, "Recibir carne",
                                    dueAt = if (payment == PaymentMethods.CREDIT) Time.addDays(Time.startOfDay(docDate), creditDays) + 86_399_000L else null,
                                )
                            }.onSuccess {
                                app.unsaved = null
                                // Las que ya esperaban y las que acaban de llegar (la lista de productos se actualiza un momento después).
                                val left = pending
                                if (left > 0) { app.toast("Entrada guardada · ${Butcher.pendingText(left).replaceFirstChar { it.lowercase() }}"); app.replace(Screen.MeatPieces) }
                                else { app.toast("Entrada guardada"); app.back() }
                            }.onFailure { app.toast(it.message ?: "No se pudo guardar"); saving = false }
                        }
                    },
                    enabled = !saving && lines.any { (it.qty ?: 0.0) > 0 },
                    modifier = Modifier.fillMaxWidth().height(52.dp).testTag("guardar-entrada"), shape = RoundedCornerShape(14.dp),
                ) { Text(if (saving) "Guardando…" else "Guardar entrada", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                if (pending > 0) Text(
                    Butcher.pendingText(pending), fontSize = 13.sp, color = ex.muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
            }
        }
    }

    picking?.let { weigh ->
        ProductPickerDialog(meats, onPick = { p -> picking = null; if (weigh) weighFor = p else add(p) }, onDismiss = { picking = null },
            title = if (weigh) "¿Qué vas a pesar?" else "Agregar carne")
    }
    weighFor?.let { p ->
        MeatWeighDialog("Pesar · ${p.fullName}", Butcher.buyUnitOf(p), onDismiss = { weighFor = null }) { w -> weighFor = null; add(p, w) }
    }
    editing?.let { i ->
        val l = lines.getOrNull(i)
        if (l == null) editing = null
        else IntakeLineDialog(l, scaleOn, onDismiss = { editing = null }, onRemove = { lines.removeAt(i); editing = null }) { lines[i] = it; editing = null }
    }
    review?.let { l -> ReviewPricesDialog(l.product, l.cost ?: 0) { review = null } }
}

/** Cambiar una línea de "Recibir carne": kilos (escritos o pesados) y el precio del kilo. */
@Composable
private fun IntakeLineDialog(line: IntakeLine, scaleOn: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit, onDone: (IntakeLine) -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    var qty by remember { mutableStateOf(line.qty) }
    var cost by remember { mutableStateOf(line.cost) }
    var weigh by remember { mutableStateOf(false) }
    val l = line.copy(qty = qty, cost = cost)
    val unitName = Scale.unitName(l.buy)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(line.product.fullName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MeatTag(if (l.piece) "Para despiezar" else "Corte listo", l.piece)
                    Text(if (l.piece) "Queda en ${unitName}s hasta despiezarla" else "Se vende por ${Scale.unitName(l.sell)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    QtyInput(qty, { qty = it }, "${unitName.replaceFirstChar { it.uppercase() }}s", Modifier.weight(1f).testTag("kilos"))
                    if (scaleOn) OutlinedButton(onClick = { weigh = true }, modifier = Modifier.height(56.dp), shape = RoundedCornerShape(14.dp)) { Text("⚖ Pesar") }
                }
                MoneyInput(cost, { cost = it }, "Precio del $unitName", Modifier.fillMaxWidth().testTag("precio-kilo"))
                if ((qty ?: 0.0) > 0 && (cost ?: 0) > 0) Text(
                    "Total ${whole(l.total, sym)}" + if (!l.piece && l.buy != l.sell) " · entran ${kg2(l.entering)} ${short(l.sell)} a ${Money.format(Butcher.sellCost(cost ?: 0, l.buy, l.sell), sym)} la ${Scale.unitName(l.sell)}" else "",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        },
        confirmButton = { Button(onClick = { onDone(l) }, enabled = (qty ?: 0.0) > 0, modifier = Modifier.testTag("linea-listo")) { Text("Listo") } },
        dismissButton = { TextButton(onClick = onRemove) { Text("Quitar", color = AppTheme.extra.danger) } },
    )
    if (weigh) MeatWeighDialog("Pesar · ${line.product.fullName}", l.buy, onDismiss = { weigh = false }) { w -> qty = w; weigh = false }
}

/**
 * "¿Revisar los precios?": subió la carne. De una pieza, sus cortes (los de su último despiece) con lo que costarán
 * ahora; de un corte listo, su precio. Se cambian ahí mismo.
 */
@Composable
private fun ReviewPricesDialog(p: Product, newBuyCost: Long, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val all by app.repo.products.collectAsState()
    // Producto, costo estimado por su unidad de venta.
    var rows by remember { mutableStateOf<List<Pair<Product, Long>>?>(null) }
    val prices = remember { mutableStateMapOf<Long, Long?>() }
    LaunchedEffect(p.id) {
        rows = if (p.carcass == 1L) {
            val last = app.repo.breakdownsOf(p.id, 1).firstOrNull()
            val oldKg = last?.let { if (it.weight > 0) Math.round(it.cost / it.weight) else 0L } ?: 0L
            Butcher.cutsOf(last?.cuts ?: "").mapNotNull { c ->
                val prod = all.firstOrNull { it.id == c.productId && it.active == 1L } ?: return@mapNotNull null
                prod to if (oldKg > 0) Math.round(c.unitCost * newBuyCost.toDouble() / oldKg) else c.unitCost
            }
        } else listOf(p to Butcher.sellCost(newBuyCost, Butcher.buyUnitOf(p), p.unit))
        rows?.forEach { (prod, _) -> prices[prod.id] = prod.price }
    }
    val canPrice = app.can(Permission.CATALOG_EDIT)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (p.carcass == 1L) "Precios de los cortes" else "Precio de ${p.fullName}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val list = rows
                when {
                    list == null -> Text("Cargando…")
                    list.isEmpty() -> Text("Todavía no has despiezado ${p.fullName}. Después del primer despiece, aquí salen sus cortes con lo que cuestan.", fontSize = 13.sp)
                    else -> {
                        Text("Lo que costará cada ${if (p.carcass == 1L) "corte" else "libra"} con el precio de hoy:", fontSize = 13.sp, color = AppTheme.extra.muted)
                        list.forEach { (prod, c) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(prod.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val pr = prices[prod.id] ?: 0
                                    Text("cuesta ~${Money.format(c, sym)}/${short(prod.unit)}" + (Butcher.gainPct(c, pr)?.let { " · ganas $it %" } ?: ""), fontSize = 12.sp,
                                        color = if (pr in 1 until c) AppTheme.extra.danger else AppTheme.extra.muted)
                                }
                                if (canPrice) MoneyInput(prices[prod.id], { prices[prod.id] = it }, "Vendes a", Modifier.width(118.dp))
                                else Text(Money.format(prod.price, sym), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val changes = rows.orEmpty().mapNotNull { (prod, _) -> prices[prod.id]?.takeIf { it > 0 && it != prod.price }?.let { PriceChange(prod.id, it) } }
            if (canPrice && changes.isNotEmpty()) Button(onClick = {
                scope.launch { runCatching { app.repo.setPrices(changes) }.onSuccess { app.toast("Precios guardados"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
            }) { Text("Guardar precios") } else TextButton(onClick = onDismiss) { Text("Cerrar") }
        },
        dismissButton = {
            val changed = rows.orEmpty().any { (prod, _) -> prices[prod.id]?.let { it > 0 && it != prod.price } == true }
            if (canPrice && changed) TextButton(onClick = onDismiss) { Text("Ahora no") }
        },
    )
}

private fun meatDateText(ms: Long): String {
    val d = Time.local(ms).date
    return "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year}"
}

private fun parseMeatDate(t: String): Long? {
    val m = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(t.trim()) ?: return null
    val (d, mo, y) = m.destructured
    val day = runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y.toInt(), mo.toInt(), d.toInt())) }.getOrNull() ?: return null
    // Hoy: con la hora de ahora (la entrada sale "Hoy 8:40 a. m."); otro día, a su comienzo (como una compra).
    return if (day == Time.startOfDay(Time.now())) Time.now() else day
}

// ---------------- Piezas por despiezar ----------------

/** Las piezas que quedan por despiezar (con lo que hay y lo que costó) y los últimos despieces. */
@Composable
fun MeatPiecesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val all by app.repo.products.collectAsState()
    val pending = remember(all) { Butcher.pending(all) }
    var recent by remember { mutableStateOf<List<com.vitrinapos.db.Breakdown>>(emptyList()) }
    LaunchedEffect(all) { recent = app.repo.recentBreakdowns(15) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Piezas por despiezar", subtitle = if (pending.isEmpty()) "Todo despiezado" else Butcher.pendingText(pending.size), onBack = { app.back() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (pending.isEmpty()) AppCard(padding = PaddingValues(16.dp)) {
                Text("No hay piezas por despiezar", fontWeight = FontWeight.Bold)
                Text("Cuando llegue un cerdo entero o un cuarto de res, regístralo en Recibir carne y aquí sale para despiezarlo.", fontSize = 13.sp, color = ex.muted)
                if (app.can(Permission.PURCHASES)) TextButton(onClick = { app.open(Screen.MeatIntake) }, contentPadding = PaddingValues(0.dp)) { Text("Recibir carne ›", fontWeight = FontWeight.Bold) }
            }
            pending.forEach { p ->
                val u = short(p.unit)
                AppCard(onClick = { app.open(Screen.MeatBreakdown(p.id)) }, padding = PaddingValues(14.dp)) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        MeatTag("Para despiezar", true)
                    }
                    Text((if (u != "lb") "${kg2(p.stock)} $u = ${kg2(Scale.convert(p.stock, u, "lb"))} lb" else "${kg2(p.stock)} lb") +
                        " · ${whole(p.cost, sym)} el ${Scale.unitName(u)} · costó ${whole(Math.round(p.stock * p.cost), sym)}", fontSize = 13.sp, color = ex.muted)
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        Text("Despiezar", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (recent.isNotEmpty()) {
                SectionTitle("Despieces anteriores")
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                    recent.forEachIndexed { i, b ->
                        if (i > 0) Divider()
                        val cuts = Butcher.cutsOf(b.cuts)
                        val lossPct = if (b.weight > 0) b.lossQty * 100 / b.weight else 0.0
                        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(b.pieceName, fontWeight = FontWeight.SemiBold)
                                Text("${Time.relativeDay(b.createdAt)} ${Time.time(b.createdAt)} · ${kg2(b.weight)} ${short(b.unit)} · ${cuts.size} cortes · merma ${one(lossPct)} %" +
                                    (if (b.userName.isNotBlank()) " · ${b.userName}" else ""), fontSize = 12.sp, color = ex.muted)
                            }
                            Text(whole(b.cost, sym), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// ---------------- 3 · Despiezar ----------------

/** Un corte en la tabla de despiezar: cuánto salió (en su unidad) y a cuánto se vende (null = su precio de ahora). */
private data class CutRow(val product: Product, val qty: Double?, val price: Long?)

/** Una celda que se escribe (libras o precio), pequeña para que la tabla quepa en el celular. */
@Composable
private fun Cell(value: String, onChange: (String) -> Unit, modifier: Modifier, bold: Boolean = false, tag: String? = null) {
    val ex = AppTheme.extra
    BasicTextField(
        value, { v -> onChange(v.filter { it.isDigit() || it == '.' || it == ',' }.take(9)) },
        singleLine = true,
        textStyle = TextStyle(fontSize = 14.5.sp, textAlign = TextAlign.End, fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Normal, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.height(38.dp).clip(RoundedCornerShape(9.dp)).border(1.dp, ex.line, RoundedCornerShape(9.dp)).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        decorationBox = { inner -> Box(Modifier.fillMaxSize().padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) { inner() } },
    )
}

/**
 * Despiezar una pieza: lo que se despieza (kilos), "Como la última vez" (los cortes en la misma proporción), la tabla de
 * cortes (libras, cuesta/lb y vendes a), el hueso y la grasa como merma, vendible/merma, lo que se gana si se vende todo
 * y "Guardar y pasar al inventario".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeatBreakdownScreen(pieceId: Long) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val all by app.repo.products.collectAsState()
    val piece = all.firstOrNull { it.id == pieceId }
    if (piece == null) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Despiezar", onBack = { app.back() })
            EmptyState(Icons.Rounded.Scale, "Esa pieza ya no existe", "")
        }
        return
    }
    val unit = Scale.norm(piece.unit)
    var weight by remember { mutableStateOf<Double?>(null) }
    var history by remember { mutableStateOf<List<com.vitrinapos.db.Breakdown>?>(null) }
    // Qué despiece se usa de modelo: 0 = la última vez, 1 = la anterior…, -1 = en blanco.
    var template by remember { mutableStateOf(0) }
    val rows = remember { mutableStateListOf<CutRow>() }
    val texts = remember { mutableStateMapOf<String, String>() }
    var touched by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var weighRow by remember { mutableStateOf<Int?>(null) }
    var removeRow by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }

    fun fill(list: List<com.vitrinapos.db.Breakdown>, which: Int, w: Double) {
        rows.clear(); texts.clear()
        val b = list.getOrNull(which) ?: return
        Butcher.prefill(b, w, unit).forEach { (c, q) ->
            val prod = all.firstOrNull { it.id == c.productId && it.active == 1L } ?: return@forEach
            rows += CutRow(prod, q, null)
        }
    }
    LaunchedEffect(pieceId) {
        val h = app.repo.breakdownsOf(pieceId)
        // Lo que llegó la última vez, si hay al menos eso; si no, todo lo que hay.
        val lastIn = app.repo.lastBuy(piece)?.let { if (it.buyQty > 0 && Scale.norm(it.buyUnit) == unit) it.buyQty else it.qty }
        val w = Scale.round3(lastIn?.takeIf { it > 0 && it <= piece.stock + 0.0005 } ?: piece.stock.coerceAtLeast(0.0))
        weight = w
        history = h
        if (h.isEmpty()) template = -1 else fill(h, 0, w)
    }
    val w = weight ?: 0.0
    val pieceCost = Math.round(w * piece.cost)
    val inputs = rows.map { r ->
        Butcher.CutInput(r.product.id, r.product.fullName, r.qty ?: 0.0, Scale.norm(r.product.unit), r.price ?: r.product.price)
    }
    val plan = Butcher.plan(pieceCost, w, unit, inputs)
    val byId = plan.cuts.associateBy { it.cut.productId }
    val show = plan.show
    val canPrice = app.can(Permission.CATALOG_EDIT)
    val scaleOn = app.scaleLiveOn()
    com.vitrinapos.ui.components.TrackUnsaved(touched)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            "Despiezar · ${piece.fullName}",
            subtitle = "${kg2(w)} $unit" + (if (unit != show) " = ${kg2(Scale.convert(w, unit, show))} $show" else "") + " · costó ${whole(pieceCost, sym)}",
            onBack = { app.back() },
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .widthIn(max = 760.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(0.8f)) {
                    QtyInput(weight, { v -> weight = v; if (!touched && template >= 0) history?.let { h -> fill(h, template, v ?: 0.0) } }, "${Scale.unitName(unit).replaceFirstChar { it.uppercase() }}s a despiezar")
                    Text("Hay ${kg2(piece.stock)} $unit", fontSize = 12.sp, color = if (w > piece.stock + 0.0005) ex.danger else ex.muted, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                }
                val h = history.orEmpty()
                val options = h.indices.toList() + (-1)
                DropdownField(
                    "Cortes", template, options,
                    { i -> if (i < 0) "En blanco" else if (i == 0) "Como la última vez" else "Como el ${Time.shortDate(h[i].createdAt)}" },
                    { i -> template = i ?: -1; touched = false; if (template >= 0) fill(h, template, w) else { rows.clear(); texts.clear() } },
                    Modifier.weight(1.2f), noneLabel = null,
                )
            }
            if (rows.isEmpty()) AppCard(padding = PaddingValues(14.dp)) {
                Text(if (history.orEmpty().isEmpty()) "Primera vez que despiezas ${piece.fullName}" else "Sin cortes", fontWeight = FontWeight.Bold)
                Text("Agrega los cortes que salen (chuleta, masita, costilla…) y pesa cada uno. La próxima vez, Vitrina los pone como esta vez y solo ajustas.",
                    fontSize = 13.sp, color = ex.muted)
            } else AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                BoxWithConstraints {
                    val narrow = maxWidth < 420.dp
                    val qW = if (narrow) 60.dp else 84.dp
                    val cW = if (narrow) 66.dp else 90.dp
                    val pW = if (narrow) 62.dp else 90.dp
                    Column {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Corte", fontSize = 12.sp, color = ex.muted, modifier = Modifier.weight(1f))
                            Text(if (show == "lb") "Libras" else Scale.unitName(show).replaceFirstChar { it.uppercase() } + "s", fontSize = 12.sp, color = ex.muted, modifier = Modifier.width(qW), textAlign = TextAlign.End)
                            Text("cuesta/$show", fontSize = 12.sp, color = ex.muted, modifier = Modifier.width(cW), textAlign = TextAlign.End, maxLines = 1, softWrap = false)
                            Text("vendes a", fontSize = 12.sp, color = ex.muted, modifier = Modifier.width(pW), textAlign = TextAlign.End)
                        }
                        Divider()
                        rows.forEachIndexed { i, r ->
                            val cc = byId[r.product.id]
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).clickable { removeRow = i }, verticalAlignment = Alignment.CenterVertically) {
                                    Text(r.product.fullName, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                }
                                if (scaleOn) Icon(Icons.Rounded.Scale, "Pesar", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable { weighRow = i }.padding(4.dp))
                                Spacer(Modifier.width(4.dp))
                                val qKey = "q${r.product.id}"
                                Cell(texts[qKey] ?: r.qty?.let { one(it) } ?: "", { v -> texts[qKey] = v; touched = true; rows[i] = r.copy(qty = v.replace(',', '.').toDoubleOrNull()) },
                                    Modifier.width(qW), tag = "libras-$i")
                                Text(cc?.let { Money.plain(it.unitCost) } ?: "—", fontSize = 14.5.sp, modifier = Modifier.width(cW), textAlign = TextAlign.End)
                                val pKey = "p${r.product.id}"
                                if (canPrice) Box(Modifier.width(pW).padding(start = 6.dp)) {
                                    Cell(texts[pKey] ?: Money.toInput(r.price ?: r.product.price), { v -> texts[pKey] = v; touched = true; rows[i] = r.copy(price = Money.parse(v)?.takeIf { it > 0 }) },
                                        Modifier.fillMaxWidth(), bold = true, tag = "precio-$i")
                                } else Text(Money.whole(r.product.price, ""), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, modifier = Modifier.width(pW), textAlign = TextAlign.End)
                            }
                            Divider()
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Hueso y grasa (merma)", color = ex.danger, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, modifier = Modifier.weight(1f))
                            Text("${kg2(plan.lossShown.coerceAtLeast(0.0))} $show", color = ex.danger, fontSize = 14.5.sp, textAlign = TextAlign.End)
                        }
                    }
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.line)) {
                Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("Agregar corte", fontWeight = FontWeight.Bold)
            }
            if (plan.cuts.isNotEmpty() && w > 0) {
                if (plan.over) Text("Los cortes pesan más que la pieza (${kg2(plan.pieceShown)} $show): revisa los pesos.", color = ex.danger, fontWeight = FontWeight.Bold, fontSize = 13.5.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.dangerSoft).padding(12.dp))
                else {
                    val f = (plan.sellablePct / 100.0).toFloat().coerceIn(0.001f, 1f)
                    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50))) {
                        Box(Modifier.weight(f).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        if (f < 1f) Box(Modifier.weight(1f - f).fillMaxHeight().background(ex.danger))
                    }
                    Row {
                        Text("Vendible ${kg2(plan.sellableShown)} $show (${one(plan.sellablePct)} %)", fontSize = 13.sp, color = ex.muted, modifier = Modifier.weight(1f))
                        Text("Merma ${one(plan.lossPct)} %", fontSize = 13.sp, color = ex.muted)
                    }
                }
                val good = plan.gain >= 0
                Text(
                    "Si lo vendes todo: ${whole(plan.value, sym)} · " + if (good) "ganas ${whole(plan.gain, sym)}" else "pierdes ${whole(-plan.gain, sym)}",
                    color = if (good) ex.ok else ex.danger, fontWeight = FontWeight.Bold, fontSize = 14.5.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (good) ex.okSoft else ex.dangerSoft).padding(horizontal = 14.dp, vertical = 10.dp),
                )
                val sorted = plan.cuts.sortedByDescending { it.unitCost }
                Text(
                    "El costo se reparte según lo que vale cada corte" + if (sorted.size >= 2) ": ${sorted.first().cut.name.lowercase()} carga más costo que ${sorted.last().cut.name.lowercase()}." else ".",
                    fontSize = 13.sp, color = ex.muted,
                )
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Button(
                    onClick = {
                        if (saving) return@Button
                        if (w <= 0 || w > piece.stock + 0.0005) { app.toast("Revisa los ${Scale.unitName(unit)}s a despiezar: hay ${kg2(piece.stock)} $unit"); return@Button }
                        if (plan.over) { app.toast("Los cortes pesan más que la pieza"); return@Button }
                        val cuts = rows.filter { (it.qty ?: 0.0) > 0 }.map { r -> CutLine(r.product.id, r.qty ?: 0.0, r.price?.takeIf { it != r.product.price } ?: 0) }
                        if (cuts.isEmpty()) { app.toast("Escribe las libras de cada corte"); return@Button }
                        saving = true
                        scope.launch {
                            runCatching { app.repo.breakDown(piece.id, w, cuts) }
                                .onSuccess {
                                    touched = false; app.unsaved = null
                                    app.toast("Despiece guardado · ${cuts.size} cortes al inventario")
                                    // Quedan otras piezas (o lo que sobró de esta): a la lista; si no, de vuelta.
                                    val more = Butcher.pending(all).any { it.id != piece.id } || piece.stock - w > 0.0005
                                    if (more) app.replace(Screen.MeatPieces) else app.back()
                                }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar"); saving = false }
                        }
                    },
                    enabled = !saving && rows.any { (it.qty ?: 0.0) > 0 },
                    modifier = Modifier.widthIn(max = 728.dp).fillMaxWidth().height(52.dp).testTag("guardar-despiece"), shape = RoundedCornerShape(14.dp),
                ) { Text(if (saving) "Guardando…" else "Guardar y pasar al inventario", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
        }
    }

    if (picking) ProductPickerDialog(Butcher.cutsFor(piece, all).filter { p -> rows.none { it.product.id == p.id } },
        onPick = { p -> rows += CutRow(p, null, null); picking = false; touched = true }, onDismiss = { picking = false }, title = "Agregar corte")
    weighRow?.let { i ->
        val r = rows.getOrNull(i)
        if (r == null) weighRow = null
        else MeatWeighDialog("Pesar · ${r.product.fullName}", r.product.unit, onDismiss = { weighRow = null }) { v ->
            rows[i] = r.copy(qty = v); texts.remove("q${r.product.id}"); touched = true; weighRow = null
        }
    }
    removeRow?.let { i ->
        val r = rows.getOrNull(i)
        if (r == null) removeRow = null
        else com.vitrinapos.ui.components.ConfirmDialog("Quitar ${r.product.fullName}", "No sale de este despiece (lo que pesaba queda como merma si no lo pones en otro corte).", "Quitar",
            onConfirm = { rows.removeAt(i); texts.remove("q${r.product.id}"); texts.remove("p${r.product.id}"); touched = true; removeRow = null },
            onDismiss = { removeRow = null })
    }
}
