package com.vitrinapos.ui.screens

import com.vitrinapos.ui.typingField
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppState
import com.vitrinapos.LiveScaleService
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.LiveScale
import com.vitrinapos.data.Money
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Weigh
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Product
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Báscula conectada a la caja: cualquier conexión y venta por peso rápida =================

/** Colores de la franja oscura del peso (igual en claro y en oscuro). */
private val Navy = Color(0xFF0F2A3F)
private val DotOk = Color(0xFF3FD1B0)
private val DotWait = Color(0xFFF2B649)
private val DotBad = Color(0xFFFF8D7A)

/** Lo que dice la báscula, en pocas palabras, y el color de su punto. */
private fun stateText(ui: LiveScaleService.Ui): Pair<String, Color> {
    val r = ui.shown
    return when (ui.status) {
        LiveScaleService.Status.OK -> when (r?.state) {
            LiveScale.State.STABLE -> "quieto" to DotOk
            LiveScale.State.MOTION -> "moviéndose" to DotWait
            LiveScale.State.ZERO -> "en cero" to DotOk
            LiveScale.State.OVER -> "pasó la capacidad" to DotBad
            LiveScale.State.UNDER -> "bajo cero: toca Cero" to DotWait
            null -> (if (ui.keyboard) "pulsa enviar en la báscula" else "esperando el peso…") to DotWait
        }
        LiveScaleService.Status.CONNECTING -> "conectando…" to DotWait
        LiveScaleService.Status.OFF -> "apagada" to DotWait
        else -> "no responde" to DotBad
    }
}

@Composable
private fun Dot(color: Color, size: Dp = 9.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

/** Botón chiquito de la franja oscura ("Tara", "F10 Cero"). */
@Composable
private fun StripChip(text: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

/** El peso grande con su unidad ("1.250 lb"). Sin peso todavía ("—"), un guion suave y sin la unidad. */
@Composable
private fun BigWeight(weight: String, unit: String, size: Int, color: Color, unitAlpha: Float = 0.8f) {
    Row(verticalAlignment = Alignment.Bottom) {
        val none = weight == "—"
        Text(weight, fontWeight = if (none) FontWeight.Light else FontWeight.Black, fontSize = size.sp, color = if (none) color.copy(alpha = 0.45f) else color,
            maxLines = 1, lineHeight = (size * 1.05).sp)
        if (!none) Text(" $unit", fontWeight = FontWeight.Bold, fontSize = (size * 0.47).sp, color = color.copy(alpha = unitAlpha),
            modifier = Modifier.padding(bottom = (size * 0.12).dp))
    }
}

/**
 * En lugar del peso, cuando la báscula no responde: "Sin respuesta" en letra normal y lo que
 * hay que revisar debajo, sin el guion grande.
 */
@Composable
private fun NoWeight(title: String, hint: String, color: Color, size: Int = 20, center: Boolean = false) {
    Column(Modifier.padding(top = 4.dp), horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = size.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (hint.isNotBlank()) Text(hint, fontSize = 12.5.sp, color = color.copy(alpha = 0.75f), lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = if (center) TextAlign.Center else TextAlign.Start)
    }
}

/** ¿La báscula no responde o no se pudo abrir? */
private fun failing(ui: LiveScaleService.Ui) = ui.status == LiveScaleService.Status.NO_ANSWER || ui.status == LiveScaleService.Status.ERROR

/**
 * La franja oscura del peso arriba en Vender: el peso en vivo, si está quieto y los botones Tara y Cero
 * (en la computadora con sus teclas F9, F10 y F8 para escribir el peso).
 */
@Composable
fun ScaleStrip(wide: Boolean, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val s = app.settings
    val ui by app.liveScale.state.collectAsState()
    val typed = app.typedWeight
    val r = ui.shown
    val (state, dot) = if (typed != null) "escrito a mano · toca el producto" to DotOk else stateText(ui)
    val bad = typed == null && failing(ui)
    val brand = if (wide && ui.status == LiveScaleService.Status.OK && !ui.keyboard) "Báscula ${LiveScale.brandShort(if (LiveScale.isHidPort(s.liveScalePort)) LiveScale.HID else s.liveScaleProto)}" else "Báscula"
    val label = "$brand · $state" + if (ui.tare > 0 && typed == null) " · tara ${Scale.fmt3(ui.tare)}" else ""
    val weight = when {
        typed != null -> Scale.fmt3(typed)
        ui.live && r != null && !(r.state == LiveScale.State.MOTION && r.weight == 0.0) -> Scale.fmt3(r.weight.coerceAtLeast(0.0))
        else -> "—"
    }
    val unit = r?.unit ?: s.liveScaleUnit
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Navy).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(dot); Spacer(Modifier.width(6.dp))
                Text(label, color = Color.White.copy(alpha = 0.8f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (bad) NoWeight("Sin respuesta", ui.message.ifBlank { "Revisa el cable y que esté encendida." }, Color.White)
            else BigWeight(weight, unit, 34, Color.White)
        }
        if (typed != null) StripChip("✕ Quitar") { app.typedWeight = null }
        else if (bad) StripChip("⟳ Reintentar") { app.liveScale.restart(app.settingsNow) }
        else {
            StripChip((if (wide) "F9 " else "") + if (ui.tare > 0) "Quitar tara" else "Tara") { app.toast(app.liveScale.tareNow()) }
            StripChip((if (wide) "F10 " else "") + "Cero") { app.toast(app.liveScale.zeroNow()) }
        }
        if (wide) StripChip("F8 Escribir peso") { app.typingWeight = true }
    }
}

/** Productos por peso marcados "Mostrar en Pesables". */
fun pesables(products: List<Product>): List<Product> =
    products.filter { it.active == 1L && it.weighQuick == 1L && it.serialized != 1L && Scale.isWeight(it.unit) }

/** Un pesable: su foto (o su inicial) y el nombre. */
@Composable
private fun PesableTile(p: Product, inCart: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier,
        border = BorderStroke(if (inCart) 2.dp else 1.dp, if (inCart) AppTheme.extra.cta else AppTheme.extra.line),
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ProductImage(p.imagePath, p.name, Modifier.fillMaxWidth().height(46.dp), RoundedCornerShape(10.dp), textSize = 16)
            Spacer(Modifier.height(6.dp))
            // Hasta dos líneas (todas del mismo alto), para que "Pechuga de pollo" se lea completo. Una sola palabra larga
            // ("Habichuelas") no se parte: se achica un poco la letra.
            Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                if (' ' !in p.name.trim()) com.vitrinapos.ui.components.FitText(p.name.trim(), 12.sp, fontWeight = FontWeight.Bold, minSize = 9.5.sp)
                else Text(p.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, lineHeight = 14.sp, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * La fila "Pesables" de Vender: 4 en el celular y 6 en la computadora, con "Ver todos" si hay más.
 * Tocar uno lo agrega con el peso de la báscula (o abre la ventana de pesar si todavía no está quieto).
 */
@Composable
fun PesablesSection(wide: Boolean, products: List<Product>) {
    val app = LocalAppState.current
    val list = remember(products) { pesables(products) }
    var all by remember { mutableStateOf(false) }
    val per = if (wide) 6 else 4
    val hint = if (wide) "Toca uno o escanea su código: entra con el peso" else "Toca un producto y entra con el peso de la báscula. O escanea su código."
    if (list.isEmpty()) {
        if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT)) Text(
            "Para tener a mano lo que más pesas, abre el producto y marca \"Mostrar en Pesables\".",
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
        )
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pesables", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
            // En la computadora, la ayuda ocupa todo el espacio libre (a la derecha); en el celular va debajo.
            if (wide) Text(hint, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).padding(start = 12.dp))
            else Spacer(Modifier.weight(1f))
            if (list.size > per) Text("Ver todos", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { all = true }.padding(start = 10.dp, top = 2.dp, bottom = 2.dp, end = 2.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            list.take(per).forEach { p -> PesableTile(p, app.qtyInCart(p.id) > 0, Modifier.weight(1f)) { app.tapProduct(p) } }
            repeat(per - list.take(per).size) { Spacer(Modifier.weight(1f)) }
        }
        if (!wide) Text(hint, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp, modifier = Modifier.padding(top = 8.dp))
    }
    if (all) Dialog(onDismissRequest = { all = false }) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(18.dp).widthIn(max = 640.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pesables", fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { all = false }) { Text("Cerrar") }
                }
                LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.heightIn(max = 520.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.id }) { p -> PesableTile(p, app.qtyInCart(p.id) > 0) { all = false; app.tapProduct(p) } }
                }
            }
        }
    }
}

/** En el celular, debajo de los pesables: lo que va en la venta ("1.250 lb × RD$ 320.00/lb"). Tocar abre el cobro. */
@Composable
fun ScaleCartPreview() {
    val app = LocalAppState.current
    if (app.cart.isEmpty()) return
    val sym = app.settings.currencySymbol
    val shown = app.cart.takeLast(3)
    AppCard(onClick = { app.open(Screen.Checkout) }, padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        if (app.cart.size > shown.size) Text("+ ${app.cart.size - shown.size} más arriba", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        shown.forEachIndexed { i, l ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(lineDetail(app, l), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                Text(Money.format(l.amount, sym), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
            }
            if (i < shown.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
        }
    }
}

/** "1.250 lb × RD$ 320.00/lb" para lo pesado; "1 × RD$ 110.00" para lo demás. */
fun lineDetail(app: AppState, l: CartLine, withSymbol: Boolean = true): String {
    val sym = app.settingsNow.currencySymbol
    val unit = app.repo.products.value.firstOrNull { it.id == l.productId }?.unit?.let(Scale::norm)
    fun money(c: Long) = if (withSymbol) Money.format(c, sym) else Money.plain(c)
    return if (unit != null && Scale.isWeight(unit) && l.packQty == 1.0) "${Scale.fmt3(l.qty)} $unit × ${money(l.price)}" + (if (withSymbol) "/$unit" else "")
    else "${l.qty.fmtQty()} × ${money(l.price)}"
}

// ---------- La ventana de pesar ----------

/** Una fila del desglose: "Peso en la báscula · 1.270 lb". */
@Composable
private fun BreakRow(label: String, value: String, strong: Boolean = false, last: Boolean = false, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (strong) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Normal,
            modifier = Modifier.weight(1f), fontSize = 15.sp)
        Text(value, fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Normal, fontSize = 15.sp, color = color)
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
}

/**
 * La ventana de pesar ("tocar primero y pesar"): nombre y precio por libra, el peso grande, "Quieto · se agrega solo"
 * y el desglose peso en la báscula / tara / a cobrar. Se agrega sola cuando el peso nuevo se queda quieto.
 */
@Composable
fun WeighDialog() {
    val app = LocalAppState.current
    val id = app.weighing ?: return
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == id } ?: run { app.weighing = null; return }
    val s = app.settings
    DisposableEffect(id) {
        app.liveScale.acquire(app.settingsNow)
        onDispose { app.liveScale.release() }
    }
    val ui by app.liveScale.state.collectAsState()
    var manual by remember(id) { mutableStateOf(false) }
    var typed by remember(id) { mutableStateOf("") }
    val sym = s.currencySymbol
    val unit = Scale.norm(p.unit)
    val calc = app.weighCalc(p, ui)
    val verdict = calc?.let { Weigh.verdict(it, p.weighMin) }
    val failed = !manual && (ui.status == LiveScaleService.Status.NO_ANSWER || ui.status == LiveScaleService.Status.ERROR)
    val typedW = Weigh.typed(typed)
    val weight: Double? = if (manual) typedW else (verdict as? Weigh.Verdict.Ok)?.weight ?: calc?.net?.takeIf { it > 0 }
    val belowMin = p.weighMin > 0 && weight != null && weight + 1e-9 < p.weighMin
    val canAdd = if (manual) typedW != null && !belowMin else verdict is Weigh.Verdict.Ok
    val fresh = ui.settle != app.usedSettle
    fun close() { app.weighing = null }
    fun add() {
        val w = if (manual) typedW else (verdict as? Weigh.Verdict.Ok)?.weight
        if (!canAdd || w == null) return
        if (app.addWeighed(p, w, fromScale = !manual)) { if (!manual) app.usedSettle = ui.settle; close() }
    }
    // Se agrega sola cuando un peso nuevo se queda quieto (un momento, para que se vea).
    LaunchedEffect(ui.settle, canAdd, manual) {
        if (!manual && canAdd && fresh && ui.settle > 0) { kotlinx.coroutines.delay(app.weighAutoMs); add() }
    }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val phone = maxWidth < 600.dp
            Box(
                Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { close() },
                contentAlignment = if (phone) Alignment.BottomCenter else Alignment.Center,
            ) {
                Column(
                    Modifier.then(if (phone) Modifier.fillMaxWidth() else Modifier.width(460.dp))
                        .clip(if (phone) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .imePadding()
                        .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 22.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text("${Money.format(p.price, sym)}/$unit", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    }
                    if (manual) {
                        Spacer(Modifier.height(14.dp))
                        TextInput(typed, { v -> typed = v.filter { it.isDigit() || it == '.' || it == ',' }.take(8) }, "Peso en ${Scale.unitName(unit)}s",
                            keyboard = KeyboardType.Decimal, placeholder = "0.000")
                    } else {
                        val shown = when {
                            failed || calc == null -> "—"
                            calc.state == LiveScale.State.MOTION && calc.gross == 0.0 -> "—"
                            else -> Scale.fmt3(calc.net.coerceAtLeast(0.0))
                        }
                        Box(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 64.dp), contentAlignment = Alignment.Center) {
                            if (failed) NoWeight("Sin respuesta", "Revisa el cable y que esté encendida, o escribe el peso.", AppTheme.extra.muted, size = 24, center = true)
                            else BigWeight(shown, unit, if (phone) 60 else 64, if (canAdd) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, unitAlpha = 1f)
                        }
                    }
                    // Lo que pasa ahora, con su punto de color.
                    val ok = AppTheme.extra.ok
                    val (msg, color) = when {
                        manual -> (if (belowMin) "Mínimo ${Scale.fmt3(p.weighMin)} $unit para vender" else "Escribe el peso y toca Agregar") to (if (belowMin) AppTheme.extra.warn else AppTheme.extra.muted)
                        failed -> "La báscula no responde" to AppTheme.extra.danger
                        ui.status == LiveScaleService.Status.CONNECTING -> "Conectando con la báscula…" to AppTheme.extra.warn
                        ui.keyboard && ui.reading == null -> "Pon el producto y pulsa enviar en la báscula" to AppTheme.extra.warn
                        verdict is Weigh.Verdict.Ok -> (if (fresh) "Quieto · se agrega solo" else "Quieto · toca Agregar") to ok
                        verdict is Weigh.Verdict.Moving -> "Moviéndose… espera" to AppTheme.extra.warn
                        verdict is Weigh.Verdict.BelowMin -> "Mínimo ${Scale.fmt3(verdict.min)} $unit para vender" to AppTheme.extra.warn
                        verdict is Weigh.Verdict.Over -> "Pasó la capacidad de la báscula" to AppTheme.extra.danger
                        else -> "Pon el producto en la báscula" to AppTheme.extra.warn
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        if (!manual) { Dot(if (color == ok) DotOk else color); Spacer(Modifier.width(7.dp)) }
                        Text(msg, color = color, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(14.dp))
                    Surface(shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppTheme.extra.line), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            if (!manual && calc != null) {
                                BreakRow("Peso en la báscula", "${Scale.fmt3(calc.gross.coerceAtLeast(0.0))} $unit")
                                if (calc.tare > 0) {
                                    val what = when (calc.tareFrom) { Weigh.TareFrom.MANUAL -> "a mano"; Weigh.TareFrom.PRODUCT -> "funda"; else -> "envase" }
                                    BreakRow("Tara ($what)", "−${Scale.fmt3(calc.tare)} $unit")
                                }
                            } else if (manual && typedW != null) BreakRow("Peso escrito", "${Scale.fmt3(typedW)} $unit")
                            else BreakRow("Peso en la báscula", "—")
                            BreakRow("A cobrar", if (weight != null && weight > 0) Money.format(Weigh.price(weight, p.price), sym) else "—", strong = true, last = true)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val shape = RoundedCornerShape(14.dp)
                        val line = BorderStroke(1.5.dp, AppTheme.extra.line)
                        OutlinedButton(onClick = { manual = !manual }, shape = shape, border = line, modifier = Modifier.weight(1.25f).height(48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(if (manual) "Usar báscula" else "Escribir peso", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                        OutlinedButton(onClick = { app.toast(app.liveScale.tareNow()) }, enabled = !manual && ui.live, shape = shape, border = line,
                            modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(if (ui.tare > 0) "Sin tara" else "Tara", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                        Button(onClick = { add() }, enabled = canAdd, shape = shape, modifier = Modifier.weight(1f).height(48.dp), contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                            Text("Agregar", fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                    }
                    if (failed) TextButton(onClick = { app.liveScale.restart(app.settingsNow) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("⟳ Reintentar con la báscula") }
                }
            }
        }
    }
}

/** F8 "Escribir peso": el peso entra con el próximo producto que se toque o se escanee. */
@Composable
fun TypeWeightDialog() {
    val app = LocalAppState.current
    val unit = app.settings.liveScaleUnit
    var text by remember { mutableStateOf("") }
    val w = Weigh.typed(text)
    AlertDialog(
        onDismissRequest = { app.typingWeight = false },
        title = { Text("Escribir el peso") },
        text = {
            Column {
                TextInput(text, { v -> text = v.filter { it.isDigit() || it == '.' || it == ',' }.take(8) }, "Peso en ${Scale.unitName(unit)}s",
                    keyboard = KeyboardType.Decimal, placeholder = "0.000")
                Text("Después toca el producto (o escanea su código) y entra con este peso.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = { Button(onClick = { app.typedWeight = w; app.typingWeight = false }, enabled = w != null, shape = RoundedCornerShape(12.dp)) { Text("Usar este peso") } },
        dismissButton = { TextButton(onClick = { app.typingWeight = false }) { Text("Cancelar") } },
    )
}

// ---------- Ajustes → Báscula de esta caja ----------

/** Resumen en Ajustes → Báscula: abre "Báscula de esta caja". */
@Composable
fun LiveScaleSummaryCard() {
    val app = LocalAppState.current
    val s = app.settings
    AppCard(onClick = { app.open(Screen.ScaleDevice) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Báscula de esta caja", fontWeight = FontWeight.Bold)
                Text(if (s.liveScaleOn) "Conectada · " + app.liveScale.describe(s) else "Apagada · conéctala por USB, cable, Bluetooth, la red o como teclado",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text("›", fontSize = 24.sp, color = AppTheme.extra.muted)
        }
    }
}

/** Una de las formas de conectarla (tarjeta de la cuadrícula). */
@Composable
private fun ConnTile(icon: String, title: String, sub: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (on) pc else AppTheme.extra.line, RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("$icon $title", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2, lineHeight = 18.sp)
        Text(sub, fontSize = 11.5.sp, color = if (on) pc else AppTheme.extra.muted, lineHeight = 15.sp)
    }
}

/** Fila de la tarjeta de ajustes: texto a la izquierda y el control a la derecha. */
@Composable
private fun SetRow(label: String, sub: String? = null, last: Boolean = false, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp)
            if (sub != null) Text(sub, fontSize = 11.5.sp, color = AppTheme.extra.muted, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(10.dp))
        control()
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
}

/** Un número chiquito que se escribe en el sitio ("0.020 lb"), en negrita y a la derecha, como en la maqueta. */
@Composable
fun InlineNumber(value: Double, onChange: (Double) -> Unit, suffix: String, width: Dp = 92.dp, prefix: String = "") {
    var text by remember { mutableStateOf(if (value == 0.0) "" else Scale.fmt3(value)) }
    // Si cambia desde afuera, se pone el nuevo (mientras se escribe "0." no se toca lo escrito).
    LaunchedEffect(value) { if ((Weigh.typed(text) ?: 0.0) != value) text = if (value == 0.0) "" else Scale.fmt3(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (prefix.isNotEmpty()) Text(prefix, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
        BasicTextField(
            text, { v -> text = v.filter { it.isDigit() || it == '.' || it == ',' }.take(8); onChange(Weigh.typed(text) ?: 0.0) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.width(width).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                .padding(horizontal = 8.dp, vertical = 5.dp).typingField(),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterEnd) {
                    if (text.isEmpty()) Text("0.000", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = AppTheme.extra.muted)
                    inner()
                }
            },
        )
        Text(" $suffix", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
    }
}

/** Opción elegida con su menú ("Libras ▾"). */
@Composable
fun <T> InlinePick(selected: T, options: List<T>, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text("${label(selected)} ▾", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(horizontal = 4.dp, vertical = 4.dp))
        DropdownMenu(open, { open = false }) { options.forEach { o -> DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onPick(o) }) } }
    }
}

/** La franja oscura de Ajustes: "Conectada · Torrey por USB", el peso y "Quieto ✓". */
@Composable
private fun LivePanel(app: AppState, s: AppSettings, ui: LiveScaleService.Ui) {
    val r = ui.shown
    val bad = failing(ui)
    val head = when {
        ui.status == LiveScaleService.Status.OK -> "Conectada · " + app.liveScale.describe(s).replace("Báscula que escribe como teclado", "báscula de teclado")
        ui.status == LiveScaleService.Status.CONNECTING -> "Conectando · " + app.liveScale.describe(s)
        bad -> "No responde · " + app.liveScale.describe(s)
        else -> ui.message.ifBlank { "Sin conexión" }
    }
    val chip = when {
        bad -> "No responde"
        ui.status != LiveScaleService.Status.OK -> "Esperando…"
        r?.state == LiveScale.State.STABLE -> "Quieto ✓"
        r?.state == LiveScale.State.MOTION -> "Moviéndose"
        r?.state == LiveScale.State.ZERO -> "En cero"
        r?.state == LiveScale.State.OVER -> "Pasada"
        r?.state == LiveScale.State.UNDER -> "Bajo cero"
        else -> "Esperando…"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Navy).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (bad) DotBad else if (ui.status == LiveScaleService.Status.OK) DotOk else DotWait); Spacer(Modifier.width(6.dp))
                Text(head, color = Color.White.copy(alpha = 0.8f), fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (bad) NoWeight("Sin respuesta", ui.message.ifBlank { "Revisa el cable y que esté encendida." }, Color.White)
            else BigWeight(if (ui.live && r != null) Scale.fmt3(r.weight) else "—", r?.unit ?: s.liveScaleUnit, 34, Color.White)
        }
        Spacer(Modifier.width(8.dp))
        if (bad) StripChip("⟳ Reintentar") { app.liveScale.restart(app.settingsNow) }
        else Text(chip, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 7.dp))
    }
}

/** Ajustes → "Báscula de esta caja": cómo está conectada, la marca, el peso en vivo para probar y cómo se usa al vender. */
@Composable
fun ScaleDeviceScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val ui by app.liveScale.state.collectAsState()
    val link = LiveScale.linkOf(s.liveScaleLink)
    var ports by remember(link) { mutableStateOf<List<PrinterDevice>?>(null) }
    var detecting by remember { mutableStateOf<String?>(null) }
    var detectJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var advanced by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf<Int?>(null) }
    var net by remember { mutableStateOf(s.liveScaleNet) }
    val android = !app.platform.isDesktop

    fun refresh() = scope.launch {
        if (android && link == LiveScale.LINK_BT) app.requestPrinterPermission { scope.launch { ports = app.platform.scalePorts(link) } }
        else ports = app.platform.scalePorts(link)
    }
    LaunchedEffect(link) { if (link != LiveScale.LINK_NET && link != LiveScale.LINK_KEYB) refresh() }
    DisposableEffect(s.liveScaleOn) {
        if (s.liveScaleOn) app.liveScale.acquire(app.settingsNow)
        onDispose { if (s.liveScaleOn) app.liveScale.release() }
    }
    fun save(change: (AppSettings) -> AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
        app.liveScale.restart(app.settingsNow)
    }
    fun pick(d: PrinterDevice) = save { it.copy(liveScalePort = d.id, liveScalePortName = d.name) }
    fun setLink(l: String) = save { c ->
        val port = c.liveScalePort
        val bt = port.startsWith(LiveScale.BT_PREFIX)
        val hid = LiveScale.isHidPort(port)
        // Se queda con el puerto elegido solo si sirve para la nueva forma de conexión.
        val keep = when (l) {
            LiveScale.LINK_USB -> !bt
            LiveScale.LINK_SERIAL -> !bt && !hid
            LiveScale.LINK_BT -> if (android) bt else !hid && !bt
            else -> true
        }
        c.copy(liveScaleLink = l, liveScalePort = if (keep) port else "", liveScalePortName = if (keep) c.liveScalePortName else "")
    }
    // "Detectar sola": prueba cada puerto de esa conexión y cada idioma, sin trabar la pantalla (se puede parar).
    fun detect() {
        detecting = "Buscando la báscula…"
        detectJob = scope.launch {
            try {
                val cfg = app.settingsNow
                val candidates = when (link) {
                    LiveScale.LINK_NET -> listOf("")
                    else -> (listOfNotNull(cfg.liveScalePort.takeIf { it.isNotBlank() }) + app.platform.scalePorts(link).map { it.id }).distinct()
                }
                if (candidates.isEmpty()) { app.toast("No se ve ninguna báscula por ${LiveScale.linkName(link)}. Conéctala y vuelve a intentar."); return@launch }
                for (port in candidates) {
                    val name = ports.orEmpty().firstOrNull { it.id == port }?.name ?: port
                    val found = app.liveScale.detect(cfg, port) { msg -> detecting = (if (candidates.size > 1) "$name · " else "") + msg }
                    if (found != null) {
                        save { it.copy(liveScalePort = if (link == LiveScale.LINK_NET) it.liveScalePort else port, liveScalePortName = if (link == LiveScale.LINK_NET) it.liveScalePortName else name,
                            liveScaleProto = if (found.protocol == LiveScale.HID) it.liveScaleProto else found.protocol, liveScaleBaud = found.baud, liveScaleFormat = found.format) }
                        app.toast("¡Encontrada! ${LiveScale.brandName(found.protocol)}" + if (link == LiveScale.LINK_NET || found.protocol == LiveScale.HID) "" else " · ${found.baud} · ${found.format}")
                        return@launch
                    }
                }
                app.toast("La báscula no respondió. Revisa el cable, que esté encendida y la conexión.")
                app.liveScale.restart(app.settingsNow)
            } finally { detecting = null; detectJob = null }
        }
    }

    @Composable
    fun ColumnScope.Connection() {
        Text("¿Cómo está conectada?", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(bottom = 8.dp))
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnTile("🔌", "USB", "Se detecta sola (USB directo o USB-serie)", link == LiveScale.LINK_USB, Modifier.weight(1f).fillMaxHeight()) { setLink(LiveScale.LINK_USB) }
            ConnTile("🧷", "Cable serie (COM)", "RS-232, puerto COM", link == LiveScale.LINK_SERIAL, Modifier.weight(1f).fillMaxHeight()) { setLink(LiveScale.LINK_SERIAL) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnTile("🔵", "Bluetooth", "Báscula emparejada", link == LiveScale.LINK_BT, Modifier.weight(1f).fillMaxHeight()) { setLink(LiveScale.LINK_BT) }
            ConnTile("🌐", "En la red", "Wi-Fi o cable, por IP", link == LiveScale.LINK_NET, Modifier.weight(1f).fillMaxHeight()) { setLink(LiveScale.LINK_NET) }
        }
        Spacer(Modifier.height(8.dp))
        ConnTile("⌨️", "Escribe como teclado", "La báscula escribe el peso sola donde está el cursor", link == LiveScale.LINK_KEYB, Modifier.fillMaxWidth()) { setLink(LiveScale.LINK_KEYB) }
        Spacer(Modifier.height(4.dp))
        // Dónde está: el puerto, la dirección o nada (teclado).
        when (link) {
            LiveScale.LINK_NET -> {
                Small("Dirección de la báscula (IP y puerto)")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextInput(net, { net = it.filter { c -> !c.isWhitespace() }.take(60) }, "Dirección", Modifier.weight(1f), placeholder = "192.168.1.50:${LiveScale.NET_PORT}",
                        error = if (net.isNotBlank() && LiveScale.netAddress(net) == null) "Escríbela así: 192.168.1.50:4001" else null)
                    TextButton(onClick = { if (LiveScale.netAddress(net) != null) save { it.copy(liveScaleNet = net.trim()) } else app.toast("Revisa la dirección") }) { Text("Guardar") }
                }
                Note("La báscula (o su convertidor serie-red) debe estar en la misma red que esta caja. Si no dices el puerto, se usa el ${LiveScale.NET_PORT}.")
            }
            LiveScale.LINK_KEYB -> Note(
                "No hay nada que elegir: en Vender, pon el producto y pulsa el botón de enviar de la báscula. Lo que escribe va a la franja del peso, no al buscador." +
                    " Prueba aquí abajo: el peso debe salir en la franja oscura.",
            )
            else -> {
                Small(when (link) { LiveScale.LINK_USB -> "Báscula por USB"; LiveScale.LINK_BT -> "Báscula emparejada"; else -> "Puerto donde está conectada" })
                val list = ports.orEmpty()
                val current = list.firstOrNull { it.id == s.liveScalePort } ?: s.liveScalePort.takeIf { it.isNotBlank() }?.let { PrinterDevice(it, s.liveScalePortName.ifBlank { it }) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DropdownField("Báscula", current, (list + listOfNotNull(current)).distinctBy { it.id }, { it.name }, { d -> d?.let { pick(it) } },
                        modifier = Modifier.weight(1f), noneLabel = null)
                    TextButton(onClick = { refresh() }) { Text("Buscar ⟳") }
                }
                if (ports != null && list.isEmpty()) Text(
                    when (link) {
                        LiveScale.LINK_BT -> if (android) "No hay básculas emparejadas. Emparéjala en Ajustes del teléfono → Bluetooth y toca Buscar." else "No se ve ningún puerto. Empareja la báscula en Bluetooth del sistema y toca Buscar."
                        LiveScale.LINK_USB -> if (android) "No se ve ninguna báscula por USB. Conéctala con el cable OTG y toca Buscar. Android pedirá permiso: toca Aceptar." else "No se ve ninguna báscula por USB. Conéctala y toca Buscar."
                        else -> "No se ve ningún puerto. Conecta la báscula y toca Buscar."
                    }, fontSize = 12.sp, color = AppTheme.extra.warn,
                )
                when (link) {
                    LiveScale.LINK_BT -> Note(
                        (if (android) "Empareja la báscula primero en Ajustes del teléfono → Bluetooth. "
                        else "En la computadora, la báscula emparejada sale como un puerto COM (\"Serie estándar sobre Bluetooth\"): elige ese. ") +
                            "Las básculas Bluetooth \"de bajo consumo\" (BLE) todavía no se pueden: solo las que se emparejan como puerto serie.",
                    )
                    LiveScale.LINK_USB -> Note("USB directo: la caja la reconoce sola (no hace falta elegir marca). USB-serie: elige la marca o toca Detectar sola." +
                        if (android) " En el teléfono va con un cable OTG." else "")
                    else -> {}
                }
            }
        }
    }

    @Composable
    fun ColumnScope.Brand() {
        if (link == LiveScale.LINK_KEYB || (link == LiveScale.LINK_USB && LiveScale.isHidPort(s.liveScalePort))) return
        Small("Marca o modelo")
        Row(verticalAlignment = Alignment.CenterVertically) {
            DropdownField("Marca", s.liveScaleProto.takeIf { it in LiveScale.brands } ?: LiveScale.TOLEDO, LiveScale.brands, { LiveScale.brandName(it) },
                { v -> v?.let { p -> save { it.copy(liveScaleProto = p, liveScaleFormat = if (p == LiveScale.TOLEDO) it.liveScaleFormat else "8N1") } } },
                modifier = Modifier.weight(1f), noneLabel = null)
            Spacer(Modifier.width(6.dp))
            if (detecting == null) TextButton(onClick = { detect() }) { Text("o Detectar sola", fontWeight = FontWeight.Bold) }
            else TextButton(onClick = { detectJob?.cancel(); detecting = null; app.liveScale.restart(app.settingsNow) }) { Text("Parar") }
        }
        detecting?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp)) }
        if (s.liveScaleProto in LiveScale.toConfirm) Text(
            "${LiveScale.brandShort(s.liveScaleProto)}: el formato está por confirmar con una báscula real. Si no responde, toca Detectar sola o prueba Toledo.",
            fontSize = 12.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(top = 4.dp),
        )
        if (link != LiveScale.LINK_NET) {
            TextButton(onClick = { advanced = !advanced }, contentPadding = PaddingValues(0.dp)) {
                Text(if (advanced) "Menos ajustes ▴" else "Más ajustes (si no responde) ▾", fontWeight = FontWeight.Bold)
            }
            if (advanced) {
                Small("Velocidad")
                Seg(LiveScale.bauds.map { it.toString() to it.toString() }, s.liveScaleBaud.toString(), { v -> save { it.copy(liveScaleBaud = v.toInt()) } })
                Small("Datos")
                Seg(LiveScale.formats.map { it to it }, s.liveScaleFormat, { v -> save { it.copy(liveScaleFormat = v) } })
                Small("Decimales (si la báscula manda el peso sin punto)")
                Seg(listOf("0" to "Automático", "2" to "2", "3" to "3"), s.liveScaleDecimals.toString(), { v -> save { it.copy(liveScaleDecimals = v.toInt()) } })
                Note("Si el peso sale 10 veces más grande o más chico, cambia los decimales.")
            }
        }
    }

    @Composable
    fun ColumnScope.Live() {
        LivePanel(app, s, ui)
        Spacer(Modifier.height(12.dp))
        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            SetRow("Pesa en") {
                InlinePick(s.liveScaleUnit, listOf("lb", "kg"), { if (it == "kg") "Kilos" else "Libras" }) { v -> save { it.copy(liveScaleUnit = v) } }
            }
            SetRow("Tara (envase) por defecto") {
                InlineNumber(s.liveScaleTare, { v -> save { it.copy(liveScaleTare = v) } }, s.liveScaleUnit)
            }
            SetRow("Mostrar el peso en la pantalla de cobrar") { Switch(s.liveScaleBar, { on -> save { it.copy(liveScaleBar = on) } }) }
            SetRow("Mostrar el peso en la TV del cliente", sub = "Sale en \"Su compra\" de la Pantalla para clientes", last = true) {
                Switch(s.liveScaleTv, { on -> save { it.copy(liveScaleTv = on) } })
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { testing = ui.settle; app.liveScale.restart(app.settingsNow) },
            modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.5.dp, AppTheme.extra.line),
        ) { Text("Probar: poner algo en la báscula", fontWeight = FontWeight.ExtraBold) }
        testing?.let { start ->
            val r = ui.shown
            val done = ui.settle != start && r?.state == LiveScale.State.STABLE && r.weight > 0
            Text(
                if (done) "¡Funciona! Leyó ${Scale.fmt3(r!!.weight)} ${r.unit} quieto ✓" else "Pon algo en la báscula… el peso debe salir arriba y quedarse \"Quieto\".",
                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (done) AppTheme.extra.ok else AppTheme.extra.muted,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Báscula de esta caja", onBack = { app.back() }, actions = { Switch(s.liveScaleOn, { on -> save { it.copy(liveScaleOn = on) } }) })
        if (!s.liveScaleOn) {
            Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.TopCenter) {
                AppCard(Modifier.widthIn(max = 620.dp)) {
                    Text("Báscula conectada a la caja", fontWeight = FontWeight.Bold)
                    Text("Enciéndela arriba si esta caja tiene una báscula: por USB, cable serie, Bluetooth, la red o una que escribe como teclado. " +
                        "Al vender, el peso sale arriba y los productos por libra o kilo entran con el peso.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { save { it.copy(liveScaleOn = true) } }, shape = RoundedCornerShape(12.dp)) { Text("Encender la báscula") }
                }
            }
            return@Column
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            if (maxWidth >= 900.dp) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { Connection(); Brand() }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { Live() }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 620.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                        Connection(); Brand(); Spacer(Modifier.height(14.dp)); Live()
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, fontSize = 12.sp, color = AppTheme.extra.muted, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
