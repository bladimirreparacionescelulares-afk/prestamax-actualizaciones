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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Money
import com.vitrinapos.data.Offers
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.data.Wholesale
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Venta al por mayor (85) =================
// Configuración → Venta al por mayor, la línea y la ventana de la ficha del producto, "Cliente por mayor", el botón
// "Por mayor" del carrito con el PIN del encargado, las etiquetas de las líneas, "Ahorra…", "Poner precio por mayor a
// varios" y la lista de precios en PDF. Las cuentas están en core (Wholesale).

/** El azul de la venta al por mayor (el de la maqueta) y su fondo suave. */
@Composable
internal fun wholesaleBlue(): Pair<Color, Color> = if (AppTheme.extra.isDark) Color(0xFF8DB8F2) to Color(0xFF1B2A3D) else Color(0xFF1E4FA8) to Color(0xFFE8F0FC)

private fun m(v: Long, sym: String) = if (v % 100 == 0L) Money.whole(v, sym) else Money.format(v, sym)

/** Para las capturas: abre la ventana "Precio por mayor" de la ficha al entrar. */
object WholesalePreview {
    var productDialog = false
    var bulkDialog = false
}

// ---------------- Configuración ----------------

/** Una fila de la tarjeta: título, nota gris y lo que va a la derecha. */
@Composable
private fun MayorRow(title: String, note: String?, tag: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 19.sp)
            if (note != null) Text(note, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

@Composable
private fun MayorLink(text: String, tag: String, onClick: () -> Unit) {
    Text("$text ›", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 4.dp).testTag(tag))
}

/** "Al peso · De 5 en 5 · De 10 en 10": el elegido en verde suave. */
@Composable
private fun RoundChoice(step: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp))) {
        Wholesale.ROUNDS.forEach { r ->
            val on = r == step
            Box(Modifier.weight(1f).heightIn(min = 46.dp).background(if (on) primary.copy(alpha = 0.12f) else Color.Transparent).clickable { onChange(r) }
                .padding(horizontal = 6.dp, vertical = 6.dp).testTag("mayor-redondeo-$r"), contentAlignment = Alignment.Center) {
                Text(Wholesale.roundLabel(r), fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                    color = if (on) primary else AppTheme.extra.muted)
            }
        }
    }
}

/** El campo del por ciento de la maqueta: "10 %" en grande con su borde. */
@Composable
private fun PctBox(text: String, onChange: (String) -> Unit, error: Boolean, narrow: Boolean = false) {
    val style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
    Row(Modifier.width(if (narrow) 88.dp else 104.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, if (error) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(text, { t -> onChange(t.filter { it.isDigit() }.take(2)) }, singleLine = true, textStyle = style,
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).testTag("mayor-pct"))
        Text(" %", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** Configuración → Venta al por mayor. "Guardar" arriba; con el interruptor apagado no cambia nada en ningún lado. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WholesaleSettingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val sym = s.currencySymbol
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val start = remember { app.settingsNow }
    var on by remember { mutableStateOf(start.wholesaleOn) }
    var pctText by remember { mutableStateOf(start.wholesalePct.toString()) }
    var round by remember { mutableStateOf(start.wholesaleRound) }
    var busy by remember { mutableStateOf(false) }
    var bulk by remember { mutableStateOf(WholesalePreview.bulkDialog) }
    var making by remember { mutableStateOf(false) }
    val products by app.repo.products.collectAsState()
    val pct = pctText.toIntOrNull() ?: 0
    val pctOk = pct in 1..Wholesale.MAX_PCT
    val cfg = Wholesale.Config(true, if (pctOk) pct else start.wholesalePct, round)
    val counts = remember(products) { Wholesale.counts(products) }
    val below = remember(products, cfg) { Wholesale.belowCost(products, cfg) }
    val dirty = on != start.wholesaleOn || pct != start.wholesalePct || round != start.wholesaleRound
    com.vitrinapos.ui.components.TrackUnsaved(dirty)
    fun save(after: (() -> Unit)? = null) {
        if (busy) return
        if (!pctOk) { app.toast("El por ciento va del 1 al ${Wholesale.MAX_PCT}"); return }
        busy = true
        scope.launch {
            runCatching { app.repo.updateSettings { it.copy(wholesaleOn = on, wholesalePct = pct, wholesaleRound = round) } }
                .onSuccess { if (after == null) app.toast(if (on) "Venta al por mayor guardada" else "Venta al por mayor apagada"); after?.invoke() }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    fun priceList() {
        if (making) return
        making = true
        scope.launch {
            runCatching { app.openPdf(wholesalePriceListPdf(app, cfg), "Lista de precios por mayor") }.onFailure { app.toast(it.message ?: "No se pudo hacer la lista") }
            making = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Venta al por mayor", subtitle = "Configuración · Vender", onBack = { app.back() }) {
            Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(end = 8.dp).testTag("mayor-guardar"),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                com.vitrinapos.ui.components.SavingLabel("Guardar", busy)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 700.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                AppCard(Modifier.widthIn(max = 720.dp).fillMaxWidth().testTag("mayor-tarjeta"), padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                    MayorRow("Venta al por mayor", "Precios más bajos para quien compra en cantidad", onClick = { on = !on }) {
                        Switch(on, { on = it }, Modifier.testTag("mayor-encender"))
                    }
                    if (!on) {
                        HorizontalDivider(color = ex.line)
                        Text("Apagada, nada cambia: Vender, los tickets y los clientes quedan como siempre. Enciéndela para darles precio por mayor a los que compran en cantidad.",
                            fontSize = 13.sp, color = ex.muted, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 12.dp))
                        return@AppCard
                    }
                    HorizontalDivider(color = ex.line)
                    MayorRow("Precio por mayor", "Se calcula solo en todos los productos") {
                        Text("precio normal −", fontSize = if (wide) 16.sp else 14.sp, maxLines = 1)
                        Spacer(Modifier.width(if (wide) 10.dp else 6.dp))
                        PctBox(pctText, { pctText = it }, !pctOk, narrow = !wide)
                    }
                    HorizontalDivider(color = ex.line)
                    if (wide) MayorRow("Redondear el precio", null) { RoundChoice(round, Modifier.width(340.dp)) { round = it } }
                    else Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Redondear el precio", fontSize = 15.sp, lineHeight = 19.sp, modifier = Modifier.width(96.dp))
                        Spacer(Modifier.width(10.dp))
                        RoundChoice(round, Modifier.weight(1f)) { round = it }
                    }
                    Spacer(Modifier.height(4.dp))
                    val (_, soft) = MaterialTheme.colorScheme.primary to ex.okSoft
                    val example = Wholesale.generalPrice(5_000, 0, cfg) ?: 5_000
                    Text(buildAnnotatedString {
                        append("Ejemplo: un producto de "); withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(m(5_000, sym)) }
                        append(" sale a "); withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(m(example, sym)) }
                        append(" por mayor. Nunca queda por debajo del costo.")
                    }, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(soft)
                        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("mayor-ejemplo"))
                    Spacer(Modifier.height(4.dp))
                    MayorRow("Productos por mayor", Wholesale.countsText(counts), tag = "mayor-cuantos") {
                        MayorLink("Ver", "mayor-ver") { app.catalogPreset = if (counts.fixed > 0 || counts.none == 0) "w-fixed" else "w-none"; app.selectTab(Screen.Catalog) }
                    }
                    HorizontalDivider(color = ex.line)
                    MayorRow("Quién puede usar el botón \"Por mayor\"", "Dueño y Administrador · los demás piden permiso") {
                        if (app.allows(Screen.Users)) MayorLink("Cambiar", "mayor-permiso") { app.open(Screen.Users) }
                    }
                    HorizontalDivider(color = ex.line)
                    MayorRow("Puntos", "Las ventas por mayor no acumulan puntos", null) {}
                    HorizontalDivider(color = ex.line)
                    Spacer(Modifier.height(12.dp))
                    val bulkButton: @Composable (Modifier) -> Unit = { mod ->
                        OutlinedButton(onClick = { bulk = true }, enabled = app.can(Permission.CATALOG_EDIT), modifier = mod.heightIn(min = 48.dp).testTag("mayor-varios"),
                            shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Text("🏷️ Poner precio por mayor a varios", fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
                        }
                    }
                    val listButton: @Composable (Modifier) -> Unit = { mod ->
                        OutlinedButton(onClick = ::priceList, enabled = !making, modifier = mod.heightIn(min = 48.dp).testTag("mayor-lista"),
                            shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Text(if (making) "Haciendo la lista…" else "📄 Lista de precios por mayor", fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
                        }
                    }
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { bulkButton(Modifier.weight(1f)); listButton(Modifier.weight(1f)) }
                    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { bulkButton(Modifier.fillMaxWidth()); listButton(Modifier.fillMaxWidth()) }
                    Wholesale.belowCostText(below.size, cfg)?.let { t ->
                        Spacer(Modifier.height(12.dp))
                        Text(buildAnnotatedString {
                            append("⚠️ ${t.removeSuffix(".")}. ")
                            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Ver cuáles") }
                        }, fontSize = 14.sp, lineHeight = 19.sp, color = ex.warn,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft)
                                .clickable { app.catalogPreset = "w-below"; app.selectTab(Screen.Catalog) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("mayor-debajo"))
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
    if (bulk) {
        val categories by app.repo.categories.collectAsState()
        WholesaleBulkDialog(products.filter { it.active == 1L }, categories.map { it.id to it.name }, null, cfg, onDismiss = { bulk = false }) { ids, mode, price, min ->
            bulk = false
            // Lo de la pantalla se guarda primero (el % y el redondeo con que se calcula).
            val go = {
                scope.launch {
                    runCatching { app.repo.setProductsWholesale(ids, mode, price, min) }
                        .onSuccess { r -> app.toast(wholesaleBatchText(r.done, mode, r.skipped)) }
                        .onFailure { app.toast(it.message ?: "No se pudo poner el precio por mayor") }
                }
                Unit
            }
            if (dirty) save(go) else go()
        }
    }
}

internal fun wholesaleBatchText(done: Int, mode: Int, skipped: List<String>): String {
    val n = if (done == 1) "1 producto" else "$done productos"
    return when (mode) {
        Wholesale.FIXED -> "Precio fijo por mayor puesto a $n"
        Wholesale.NONE -> "$n ya no se ${if (done == 1) "vende" else "venden"} por mayor"
        else -> "$n con el % general"
    } + if (skipped.isNotEmpty()) ". No se le puso a ${skipped.joinToString(", ")} (debajo del costo)" else ""
}

/** La lista de precios por mayor en PDF (A4), por categoría. */
internal suspend fun wholesalePriceListPdf(app: AppState, cfg: Wholesale.Config = app.wholesaleCfg()): java.io.File {
    val s = app.settingsNow
    val cats = app.repo.categories.value.associate { it.id to it.name }
    val groups = Wholesale.priceList(app.repo.products.value, cats, cfg.copy(on = true))
    val date = Offers.dayText(Time.local(Time.now()).date)
    return withContext(app.platform.io) {
        val file = java.io.File(app.repo.docsDir, com.vitrinapos.ui.components.safeFileName("Lista de precios por mayor ${s.businessName}") + ".pdf")
        app.platform.writePdf(file) { c -> com.vitrinapos.pdf.WholesalePdf.draw(c, s, app.repo.imageFile(s.logoPath), groups, date) }
        file
    }
}

// ---------------- Poner precio por mayor a varios ----------------

/**
 * "Poner precio por mayor a varios": a todos, a una categoría o a los elegidos en el catálogo ([chosen]); el % general, un
 * precio fijo o que no se vendan por mayor, y "desde N unidades" (vacío = no se cambia). Con precio fijo, los que quedarían
 * debajo del costo no se tocan; con el %, se venden a su costo (se avisa).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WholesaleBulkDialog(
    products: List<Product>, categories: List<Pair<Long, String>>, chosen: List<Product>?, cfg: Wholesale.Config, onDismiss: () -> Unit,
    onConfirm: (ids: List<Long>, mode: Int, price: Long, min: Double?) -> Unit,
) {
    val ex = AppTheme.extra
    var category by remember { mutableStateOf<Long?>(null) }
    var mode by remember { mutableStateOf(Wholesale.GENERAL) }
    var price by remember { mutableStateOf<Long?>(null) }
    var minText by remember { mutableStateOf("") }
    val list = chosen ?: products.filter { category == null || it.categoryId == category }
    val plan = remember(list, mode, price, cfg) { Wholesale.plan(list, mode, price ?: 0, cfg) }
    val min = minText.replace(',', '.').toDoubleOrNull()
    fun prods(k: Int) = "$k ${if (k == 1) "producto" else "productos"}"
    val ready = plan.apply.isNotEmpty() && (mode != Wholesale.FIXED || (price ?: 0) > 0) && (minText.isBlank() || (min != null && min >= 0))
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Poner precio por mayor", fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                Text(if (chosen != null) "${prods(chosen.size)} elegidos en el catálogo" else "A todos o a una categoría", fontSize = 14.sp, color = ex.muted)
            }
        },
        text = {
            Column(Modifier.heightIn(max = 520.dp).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (chosen == null) {
                    Text("¿A cuáles?", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CutChip("Todos", category == null, "mayor-lote-todos") { category = null }
                        categories.forEach { (id, name) -> CutChip(name, category == id, "mayor-lote-cat-$id") { category = id } }
                    }
                }
                Text("¿Cómo se venden por mayor?", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CutChip("Usar el % general (${cfg.pct} %)", mode == Wholesale.GENERAL, "mayor-lote-general") { mode = Wholesale.GENERAL }
                    CutChip("Precio fijo", mode == Wholesale.FIXED, "mayor-lote-fijo") { mode = Wholesale.FIXED }
                    CutChip("No se venden por mayor", mode == Wholesale.NONE, "mayor-lote-no") { mode = Wholesale.NONE }
                }
                if (mode == Wholesale.FIXED) MoneyInput(price, { price = it }, "Precio fijo por mayor (a todos)", Modifier.fillMaxWidth().testTag("mayor-lote-precio"))
                if (mode != Wholesale.NONE) TextInput(minText, { t -> minText = t.filter { it.isDigit() || it == '.' || it == ',' }.take(6) }, "Por mayor desde (unidades, opcional)",
                    Modifier.fillMaxWidth().testTag("mayor-lote-desde"), keyboard = KeyboardType.Decimal, hint = "Vacío = no se cambia · 0 = se quita")
                val warn = when {
                    plan.belowCost.isEmpty() -> null
                    mode == Wholesale.FIXED -> "${plan.belowCost.size} ${if (plan.belowCost.size == 1) "quedaría" else "quedarían"} debajo del costo y no se ${if (plan.belowCost.size == 1) "le pone" else "les pone"}: " +
                        plan.belowCost.take(6).joinToString(", ") { it.fullName } + (if (plan.belowCost.size > 6) "…" else "") + "."
                    else -> (Wholesale.belowCostText(plan.belowCost.size, cfg) ?: "")
                }
                if (warn != null) BelowCostNote(warn, "mayor-lote-aviso")
                if (list.isEmpty()) Text("No hay productos en esa categoría.", fontSize = 13.sp, color = ex.muted)
            }
        },
        confirmButton = {
            EnterButton(onClick = { if (ready) onConfirm(plan.apply.map { it.id }, mode, price ?: 0, if (minText.isBlank() || mode == Wholesale.NONE) (if (mode == Wholesale.NONE) 0.0 else null) else min) },
                enabled = ready, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("mayor-lote-poner")) {
                Text(if (mode == Wholesale.FIXED && (price ?: 0) <= 0) "Escribe el precio" else "Poner a ${prods(plan.apply.size)}", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar", fontWeight = FontWeight.Bold) } },
    )
}

// ---------------- Ficha del producto ----------------

/**
 * En la tarjeta "Precio" de la ficha: "Por mayor: RD$45 (10 % menos · ganas RD$7)" y debajo "Desde 12 unidades, o a
 * clientes por mayor", con "Cambiar" (abre la ventana). Solo con la venta al por mayor encendida.
 */
@Composable
fun WholesaleProductLine(price: Long?, cost: Long?, info: WholesaleInfo, onClick: () -> Unit) {
    val app = LocalAppState.current
    val cfg = app.wholesaleCfg(app.settings)
    val sym = app.settings.currencySymbol
    val (a, b) = Wholesale.summary(price ?: 0, cost, info, cfg, sym)
    val bold = a.substringBefore(" (")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f))
        .border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag("ficha-mayor"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(buildAnnotatedString {
                val label = bold.substringBefore(": ") + ": "
                append(label)
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(bold.removePrefix(label)) }
                if (a.length > bold.length) withStyle(SpanStyle(color = AppTheme.extra.muted, fontSize = 13.sp)) { append(a.substring(bold.length)) }
            }, fontSize = 15.sp, lineHeight = 19.sp)
            Text(b, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text("Cambiar", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
    }
}

/** Una de las tres opciones de la ventana, con su círculo. */
@Composable
private fun ModeOption(title: String, note: String, on: Boolean, tag: String, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) primary.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surface)
        .border(if (on) 1.5.dp else 1.dp, if (on) primary else AppTheme.extra.line, RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (on) primary else AppTheme.extra.line, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(11.dp).clip(CircleShape).background(primary))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(note, fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        }
    }
}

/**
 * Una ventana como la de la maqueta: en la computadora en el centro; en el celular sube desde abajo (como una hoja).
 */
@Composable
internal fun MayorSheet(onDismiss: () -> Unit, tag: String, content: @Composable (wide: Boolean) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onDismiss)) {
            val wide = maxWidth >= 640.dp
            Surface(
                shape = if (wide) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp,
                modifier = Modifier.align(if (wide) Alignment.Center else Alignment.BottomCenter).then(if (wide) Modifier.widthIn(max = 560.dp).padding(24.dp) else Modifier.fillMaxWidth())
                    .imePadding().clickable(interactionSource = null, indication = null) {}.testTag(tag),
            ) {
                Column(Modifier.heightIn(max = maxHeight * 0.92f).touchVerticalScroll(rememberScrollState()).padding(horizontal = if (wide) 24.dp else 18.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) { content(wide) }
            }
        }
    }
}

/**
 * "Precio por mayor · Arroz Selecto 5 lb": usar el % general (lo normal), un precio fijo o "No se vende por mayor", "Por
 * mayor desde N unidades" y cómo quedan sus presentaciones. [onDone] devuelve lo elegido (se guarda con la ficha).
 */
@Composable
fun WholesaleProductDialog(name: String, price: Long?, cost: Long?, packs: List<com.vitrinapos.data.Pack>, start: WholesaleInfo, onDismiss: () -> Unit, onDone: (WholesaleInfo) -> Unit) {
    val app = LocalAppState.current
    val cfg = app.wholesaleCfg(app.settings)
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    var mode by remember(start) { mutableStateOf(start.mode) }
    var fixed by remember(start) { mutableStateOf(start.price.takeIf { it > 0 }) }
    var minText by remember(start) { mutableStateOf(start.min.takeIf { it > 0 }?.fmtQty() ?: "") }
    val p = price ?: 0
    val general = Wholesale.generalPrice(p, cost ?: 0, cfg)
    val min = minText.replace(',', '.').toDoubleOrNull() ?: 0.0
    val info = WholesaleInfo(mode, if (mode == Wholesale.FIXED) fixed ?: 0 else 0, if (mode == Wholesale.NONE) 0.0 else min)
    val problem = Wholesale.problem(p, info)
    val belowCost = mode == Wholesale.FIXED && (fixed ?: 0) > 0 && Offers.belowCost(fixed ?: 0, cost ?: 0)
    MayorSheet(onDismiss, "mayor-ficha-ventana") { wide ->
        Text("Precio por mayor · $name", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ModeOption("Usar el % general (${cfg.pct} %)", (general?.let { "${m(it, sym)} · " } ?: "") + "cambia solo si cambias el precio o el %", mode == Wholesale.GENERAL, "mayor-modo-general") { mode = Wholesale.GENERAL }
        ModeOption("Precio fijo por mayor", "Escribe el precio de este producto", mode == Wholesale.FIXED, "mayor-modo-fijo") { mode = Wholesale.FIXED }
        if (mode == Wholesale.FIXED) MoneyInput(fixed, { fixed = it }, "Precio fijo por mayor", Modifier.fillMaxWidth().testTag("mayor-fijo-precio"),
            error = problem?.takeIf { (fixed ?: 0) > 0 })
        if (belowCost) BelowCostNote(Offers.belowCostText(fixed ?: 0, cost ?: 0, sym).replace("con la oferta", "por mayor"), "mayor-fijo-costo")
        ModeOption("No se vende por mayor", "Siempre a ${m(p, sym)}", mode == Wholesale.NONE, "mayor-modo-no") { mode = Wholesale.NONE }
        if (mode != Wholesale.NONE) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Por mayor desde", fontSize = 16.sp)
                    Text("Al llevar esta cantidad baja solo · vacío = solo clientes por mayor o el botón", fontSize = 12.5.sp, color = ex.muted, lineHeight = 16.sp)
                }
                Spacer(Modifier.width(10.dp))
                val style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                BasicTextField(minText, { t -> minText = t.filter { it.isDigit() || it == '.' || it == ',' }.take(6) }, singleLine = true, textStyle = style,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(84.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                        .padding(vertical = 10.dp).testTag("mayor-desde"))
                Spacer(Modifier.width(10.dp))
                Text("unidades", fontSize = 14.sp, color = ex.muted)
            }
            // Las presentaciones bajan con el % general (también con precio fijo: el fijo es por unidad).
            val product = remember(packs, cost) { packs.filter { !it.deal && it.price > 0 } }
            product.forEach { k ->
                val w = Wholesale.generalPrice(k.price, Math.round((cost ?: 0) * k.qty), cfg)
                HorizontalDivider(color = ex.line)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${k.name.ifBlank { "Paquete" }} (${k.qty.fmtQty()} unidades)", fontSize = 15.sp)
                        Text("Presentación · ${if (w != null) "también baja ${cfg.pct} %" else "queda igual (llegaría al costo)"}", fontSize = 12.5.sp, color = ex.muted)
                    }
                    Text(m(w ?: k.price, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                }
            }
        }
        HorizontalDivider(color = ex.line)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
            Button(onClick = { if (problem == null) onDone(info) else app.toast(problem) }, modifier = Modifier.weight(1f).height(48.dp).testTag("mayor-listo"),
                shape = RoundedCornerShape(12.dp)) { Text("Listo", fontWeight = FontWeight.Bold) }
        }
    }
}

// ---------------- Clientes ----------------

/** En la ficha del cliente: "Cliente por mayor · Al escogerlo en Vender, todo baja a precio por mayor". */
@Composable
fun WholesaleClientSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).clickable { onChange(!on) }
        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("cliente-mayor"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Cliente por mayor", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Al escogerlo en Vender, todo baja a precio por mayor", fontSize = 13.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(on, onChange, Modifier.testTag("cliente-mayor-switch"))
    }
}

/** El letrero azul "Por mayor" de un cliente en las listas y al elegirlo. */
@Composable
fun WholesaleBadge(modifier: Modifier = Modifier, text: String = "Por mayor") {
    val (blue, soft) = wholesaleBlue()
    Text(text, color = blue, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(soft).padding(horizontal = 7.dp, vertical = 1.dp))
}

// ---------------- Vender ----------------

/** El botón "🏷️ Por mayor" del carrito: encendido en azul con borde. Solo con la venta al por mayor encendida. */
@Composable
fun WholesaleChip(app: AppState, modifier: Modifier = Modifier) {
    if (!app.wholesaleOn(app.settings)) return
    WholesaleChipView(app.cartWholesale, modifier) { app.toggleWholesale() }
}

/** El botón "🏷️ Por mayor" (encendido en azul con borde). Lo usan el carrito, la cotización y el pedido a domicilio. */
@Composable
fun WholesaleChipView(on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val (blue, soft) = wholesaleBlue()
    Row(modifier.clip(RoundedCornerShape(50)).background(if (on) soft else MaterialTheme.colorScheme.surface)
        .border(if (on) 2.dp else 1.dp, if (on) blue else AppTheme.extra.line, RoundedCornerShape(50)).clickable(onClickLabel = "Por mayor", onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 6.dp).testTag(if (on) "chip-mayor-on" else "chip-mayor"), verticalAlignment = Alignment.CenterVertically) {
        Text("🏷️", fontSize = 13.sp)
        Spacer(Modifier.width(5.dp))
        Text("Por mayor", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (on) blue else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** Arriba del carrito: el cliente ("Cliente por mayor · RNC …") y el botón "Por mayor". */
@Composable
fun WholesaleCartHeader(app: AppState) {
    if (!app.wholesaleOn(app.settings)) return
    val c = app.cartClient
    Row(Modifier.fillMaxWidth().testTag("carrito-mayor"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (c != null && c.wholesale == 1L) Text(listOfNotNull("Cliente por mayor", c.docId.takeIf { it.isNotBlank() }?.let { "RNC $it" }).joinToString(" · "),
                fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
            else if (app.cartWholesale && app.cartWholesaleBy.isNotBlank()) Text("Por mayor · lo dejó ${app.cartWholesaleBy}", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
            else if (app.cartWholesale) Text("Toda la venta a precio por mayor", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
            else if (app.cart.any { it.wholesale > 0 }) Text("Lo que llega a \"desde N\" baja solo", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
            else Text("Precios de detalle", fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
        WholesaleChip(app)
    }
}

/** La etiqueta de una línea: "Por mayor" o "Precio fijo" (azul), o "· no se vende por mayor". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WholesaleLineTag(app: AppState, line: CartLine, wholeSale: Boolean = app.cartWholesale) {
    if (!app.wholesaleOn(app.settings)) return
    val sym = app.settings.currencySymbol
    if (line.wholesale > 0) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 2.dp).testTag("linea-mayor")) {
            WholesaleBadge(Modifier.align(Alignment.CenterVertically), text = if (line.wholesale == Wholesale.FIXED_LINE) "Precio fijo" else "Por mayor")
            Text(m(Math.round(line.retailPrice * line.qty), sym), fontSize = 12.sp, color = AppTheme.extra.muted,
                style = TextStyle(textDecoration = TextDecoration.LineThrough), maxLines = 1, softWrap = false, modifier = Modifier.align(Alignment.CenterVertically))
        }
    } else if (wholeSale) {
        val p = line.productId?.let { id -> app.repo.products.value.firstOrNull { it.id == id } }
        if (Wholesale.notSold(line, p, true, app.wholesaleCfg(app.settings)))
            Text("No se vende por mayor", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp).testTag("linea-no-mayor"))
    }
}

/** "Ahorra RD$1,160 por comprar al por mayor" (azul, con borde punteado como en la maqueta: aquí, un borde fino). */
@Composable
fun WholesaleSavingBar(app: AppState) {
    if (!app.wholesaleOn(app.settings)) return
    val saved = Wholesale.saving(app.cart)
    if (saved <= 0) return
    val (blue, soft) = wholesaleBlue()
    Text("Ahorra ${m(saved, app.settings.currencySymbol)} por comprar al por mayor", color = blue, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(soft).border(1.dp, blue.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp).testTag("carrito-ahorra-mayor"))
}

/** En los productos de Vender, mientras la venta va por mayor: "· mayor RD$45". */
@Composable
fun WholesaleTileHint(app: AppState, p: Product, size: androidx.compose.ui.unit.TextUnit = 12.sp, own: Boolean = false) {
    if (!app.cartWholesale || !app.wholesaleOn(app.settings)) return
    val w = Wholesale.unitPrice(p, app.wholesaleCfg(app.settings)) ?: return
    // En la cuadrícula va en su propia línea, debajo del precio (así el precio no se corta).
    Text((if (own) "Por mayor " else " · mayor ") + m(w, app.settings.currencySymbol), fontSize = size, color = wholesaleBlue().first, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("mayor-${p.id}"))
}

/** "Vender al por mayor": quien vende no tiene el permiso; un encargado pone su PIN. */
@Composable
fun WholesaleAuthDialog(app: AppState) {
    if (!app.wholesaleAsk) return
    WholesalePinSheet(app, onDismiss = { app.wholesaleAsk = false }) { app.wholesaleAuthorized(it) }
}

/** La ventana del PIN del encargado (con el permiso "Vender al por mayor"). [title]: "Vender al por mayor" o "Cotizar al por mayor". */
@Composable
fun WholesalePinSheet(app: AppState, title: String = "Vender al por mayor", onDismiss: () -> Unit, onAuthorized: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberSafeScope()
    MayorSheet(onDismiss, "mayor-pin") { _ ->
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        Text("Tú no tienes permiso. Pide a un encargado que ponga su PIN.", fontSize = 14.sp, color = AppTheme.extra.muted, lineHeight = 19.sp)
        TextInput(pin, { pin = it.filter(Char::isDigit).take(8); error = null }, "PIN del encargado", Modifier.fillMaxWidth().testTag("mayor-pin-campo"),
            keyboard = KeyboardType.NumberPassword, visual = PasswordVisualTransformation(), error = error)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
            Button(onClick = {
                scope.launch {
                    val (r, name) = app.repo.authorizeFor(pin, Permission.WHOLESALE)
                    when (r) {
                        is com.vitrinapos.data.Repository.PinResult.Ok -> { app.toast("Autorizado por $name"); onAuthorized(name?.ifBlank { null } ?: "Encargado") }
                        is com.vitrinapos.data.Repository.PinResult.Locked -> { error = "Demasiados intentos. Espera unos minutos."; pin = "" }
                        is com.vitrinapos.data.Repository.PinResult.Wrong -> { error = "PIN incorrecto. Quedan ${r.attemptsLeft} intentos."; pin = "" }
                    }
                }
            }, enabled = pin.length >= 4, modifier = Modifier.weight(1f).height(48.dp).testTag("mayor-pin-aceptar"), shape = RoundedCornerShape(12.dp)) {
                Text("Aceptar", fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---------------- Cotizaciones y pedidos a domicilio ----------------

/**
 * La venta al por mayor fuera del carrito (cotizaciones y pedidos a domicilio, 86): toda la lista por mayor y quién lo dejó.
 * Funciona igual que el carrito: el botón con su permiso (o el PIN del encargado), el cliente por mayor lo enciende solo y
 * "desde N" baja solo esa línea. Cada línea queda como se puso (sin repartir en ofertas ni presentaciones).
 */
@androidx.compose.runtime.Stable
class WholesaleEdit internal constructor(private val onState: androidx.compose.runtime.MutableState<Boolean>, private val byState: androidx.compose.runtime.MutableState<String>,
                                         private val askState: androidx.compose.runtime.MutableState<Boolean>) {
    var on: Boolean get() = onState.value; set(v) { onState.value = v }
    var by: String get() = byState.value; set(v) { byState.value = v }
    internal var ask: Boolean get() = askState.value; set(v) { askState.value = v }
    /** Carga lo guardado (la cotización o el pedido que se abre). */
    fun load(on: Boolean, by: String) { this.on = on; this.by = if (on) by else "" }
}

/** [on]/[by]: con lo que abre (un pedido guardado por mayor). */
@Composable
fun rememberWholesaleEdit(on: Boolean = false, by: String = ""): WholesaleEdit = remember {
    WholesaleEdit(mutableStateOf(on), mutableStateOf(if (on) by else ""), mutableStateOf(false))
}

/**
 * La fila "🏷️ Por mayor" de una cotización o un pedido a domicilio, y lo que hace sola: pone o quita los precios por mayor
 * de [lines] cada vez que cambian, sigue al cliente por mayor y pide el PIN si hace falta. Sin la venta al por mayor
 * encendida no se ve ni cambia nada. [enabled] = false (una cotización ya vendida): solo se ve.
 */
@Composable
fun WholesaleEditBar(app: AppState, edit: WholesaleEdit, client: com.vitrinapos.db.Client?, lines: androidx.compose.runtime.snapshots.SnapshotStateList<CartLine>,
                     what: String = "cotización", enabled: Boolean = true, pinTitle: String = "Cotizar al por mayor") {
    val s = app.settings
    if (!s.wholesaleOn) return
    // El cliente por mayor lo enciende solo (sin permiso: el dueño lo marcó); al cambiarlo por otro, se apaga.
    var seen by remember { mutableStateOf<Pair<Long?, Boolean>?>(null) }
    androidx.compose.runtime.LaunchedEffect(client?.id, client?.wholesale) {
        val key = client?.id to (client?.wholesale == 1L)
        val first = seen == null
        seen = key
        if (!enabled) return@LaunchedEffect
        if (client?.wholesale == 1L) { edit.on = true; edit.by = Wholesale.BY_CLIENT }
        else if (!first && edit.by == Wholesale.BY_CLIENT) { edit.on = false; edit.by = "" }
    }
    // Los precios: lo mismo que hace el carrito, sin repartir las sueltas.
    androidx.compose.runtime.LaunchedEffect(lines, edit, enabled) {
        if (!enabled) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { lines.toList() to edit.on }.collect { (now, on) ->
            val cfg = app.wholesaleCfg()
            val next = Wholesale.reprice(now, app.repo.products.value.associateBy { it.id }, cfg, on, app.settingsNow.currencySymbol, regroup = false)
            if (next !== now && lines.toList() == now) {
                if (next.size == now.size) next.forEachIndexed { i, l -> if (lines[i] != l) lines[i] = l } else { lines.clear(); lines.addAll(next) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().testTag("editor-mayor"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(when {
                client?.wholesale == 1L && edit.on -> listOfNotNull("Cliente por mayor", client.docId.takeIf { it.isNotBlank() }?.let { "RNC $it" }).joinToString(" · ")
                edit.on && edit.by.isNotBlank() && edit.by != Wholesale.BY_CLIENT -> "${what.replaceFirstChar { it.uppercase() }} por mayor · lo dejó ${edit.by}"
                edit.on -> "${what.replaceFirstChar { it.uppercase() }} por mayor"
                lines.any { it.wholesale > 0 } -> "Lo que llega a \"desde N\" baja solo"
                else -> "Precios de detalle"
            }, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2)
        }
        WholesaleChipView(edit.on) {
            if (!enabled) return@WholesaleChipView
            when {
                edit.on -> { edit.on = false; edit.by = "" }
                app.can(Permission.WHOLESALE) -> { edit.on = true; edit.by = "" }
                else -> edit.ask = true
            }
        }
    }
    if (edit.ask) WholesalePinSheet(app, pinTitle, onDismiss = { edit.ask = false }) { who -> edit.ask = false; edit.on = true; edit.by = who }
}

// ---------------- Reportes ----------------

/** Reportes → Ventas: "Por detalle" y "Por mayor", cada uno con su ganancia (con la venta al por mayor encendida o si hubo). */
@Composable
fun WholesaleReportCards(from: Long, to: Long, branch: Long?, refresh: Any?, wide: Boolean, area: Long? = null) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val split by androidx.compose.runtime.produceState<Pair<Wholesale.Part, Wholesale.Part>?>(null, from, to, branch, refresh, area) { value = app.repo.wholesaleSplit(from, to, branch, area) }
    val (detail, mayor) = split ?: return
    if (!app.wholesaleOn(app.settings) && mayor.sold == 0L) return
    val profits = app.can(Permission.REPORTS)
    val card: @Composable (String, Wholesale.Part, Modifier, String) -> Unit = { title, part, mod, tag ->
        AppCard(mod.testTag(tag), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, fontSize = 13.sp, color = AppTheme.extra.muted)
            Text(m(part.sold, sym), fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, maxLines = 1)
            Text(listOfNotNull(if (profits) "ganancia ${m(part.profit, sym)}" else null, "${part.sales} ${if (part.sales == 1) "venta" else "ventas"}").joinToString(" · "),
                fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 10.dp)) {
        card("Por detalle", detail, Modifier.weight(1f), "reporte-detalle")
        card("Por mayor", mayor, Modifier.weight(1f), "reporte-mayor")
    }
}

/** Para el catálogo: los filtros de la venta al por mayor ("w-fixed", "w-none", "w-below"). */
internal fun wholesaleFilter(filter: String, p: Product, cfg: Wholesale.Config): Boolean = when (filter) {
    "w-fixed" -> p.wholesaleMode.toInt() == Wholesale.FIXED && p.wholesalePrice > 0
    "w-none" -> p.wholesaleMode.toInt() == Wholesale.NONE
    "w-below" -> Wholesale.belowCost(listOf(p), cfg).isNotEmpty()
    else -> true
}

internal fun wholesaleFilterLabel(filter: String): String = when (filter) {
    "w-fixed" -> "Precio fijo por mayor"
    "w-none" -> "No se venden por mayor"
    "w-below" -> "Debajo del costo por mayor"
    else -> ""
}

/** Presentaciones de la ficha para la ventana (las que no son ofertas por cantidad). */
internal fun presentationsOf(packs: List<com.vitrinapos.data.Pack>): List<com.vitrinapos.data.Pack> = packs.filter { !it.deal }
