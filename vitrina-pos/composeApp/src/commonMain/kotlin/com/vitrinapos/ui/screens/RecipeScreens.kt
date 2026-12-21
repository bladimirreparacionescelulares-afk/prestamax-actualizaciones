package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductionRow
import com.vitrinapos.data.RecipeLineIn
import com.vitrinapos.data.Recipes
import com.vitrinapos.data.Time
import com.vitrinapos.data.allRecipes
import com.vitrinapos.data.batchRecipes
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.data.parseQty
import com.vitrinapos.data.produce
import com.vitrinapos.data.productionDay
import com.vitrinapos.data.productionUses
import com.vitrinapos.data.recipeIngs
import com.vitrinapos.data.recipeLinesOf
import com.vitrinapos.data.recipeOf
import com.vitrinapos.data.recipesVersion
import com.vitrinapos.data.saveRecipe
import com.vitrinapos.data.voidProduction
import com.vitrinapos.db.Product
import com.vitrinapos.db.Recipe
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SheetDialog
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Recetas y producción (77): la receta en la ficha del producto (sin receta / por tandas / al venderlo) y la pantalla
// Producción con "+ Producir".

/** Para las capturas de la guía: Producir ya abierto con ese producto y esas tandas. */
object ProductionPreview {
    var batches = ""
    var madeBy = ""
    fun reset() { batches = ""; madeBy = "" }
}

// ---------------- En la ficha del producto ----------------

/** Una línea de la receta mientras se escribe. */
class RecipeLineDraft(ingredientId: Long, qty: Double?, unit: String) {
    var ingredientId by mutableStateOf(ingredientId)
    var qty by mutableStateOf(qty)
    var unit by mutableStateOf(unit)
    fun input() = RecipeLineIn(ingredientId, qty ?: 0.0, unit)
}

/** La receta del producto mientras se edita (se guarda después del producto). */
class RecipeFormState {
    var mode by mutableStateOf("")
    var yieldQty by mutableStateOf<Double?>(null)
    var yieldUnit by mutableStateOf("")
    var hours by mutableStateOf<Double?>(null)
    var extraOn by mutableStateOf(false)
    var extraName by mutableStateOf("Gas y luz (aprox.)")
    var extraCost by mutableStateOf<Long?>(null)
    val lines = mutableStateListOf<RecipeLineDraft>()
    var loadedMode = ""
    private var original: List<Any?> by mutableStateOf(key())

    val active: Boolean get() = mode.isNotBlank()

    /** Si cambió desde que se cargó (para "¿salir sin guardar?"; la receta llega después que el producto). */
    fun dirty(): Boolean = key() != original

    /** Todo lo que cambia la receta (para saber si hay que guardarla y para "¿salir sin guardar?"). */
    fun key(): List<Any?> = listOf(mode, if (mode == Recipes.BATCH) yieldQty else null, yieldUnit.trim(), hours, extraOn, extraName.trim(), extraCost,
        lines.map { Triple(it.ingredientId, it.qty, it.unit) })

    fun load(r: Recipe?, ls: List<com.vitrinapos.db.RecipeLine>) {
        mode = r?.mode ?: ""; loadedMode = mode
        yieldQty = r?.yieldQty?.takeIf { r.mode == Recipes.BATCH }
        yieldUnit = r?.yieldUnit ?: ""
        hours = r?.minutes?.takeIf { it > 0 }?.let { Math.round(it / 60.0 * 100) / 100.0 }
        extraOn = (r?.extraCost ?: 0L) > 0 || !r?.extraName.isNullOrBlank()
        extraName = r?.extraName?.ifBlank { null } ?: "Gas y luz (aprox.)"
        extraCost = r?.extraCost?.takeIf { it > 0 }
        lines.clear(); ls.forEach { lines += RecipeLineDraft(it.ingredientId, it.qty, it.unit) }
        original = key()
    }

    val inputs: List<RecipeLineIn> get() = lines.filter { (it.qty ?: 0.0) > 0 }.map { it.input() }
    val extra: Long get() = if (extraOn) extraCost ?: 0 else 0
    val perBatch: Double get() = if (mode == Recipes.BATCH) yieldQty ?: 0.0 else 1.0

    /** Lo que falta para poder guardarla (null si está bien). */
    fun problem(): String? = when {
        !active -> null
        lines.isEmpty() -> "Agrega lo que lleva (por lo menos un ingrediente)"
        lines.any { (it.qty ?: 0.0) <= 0 } -> "Escribe la cantidad de cada ingrediente"
        mode == Recipes.BATCH && (yieldQty ?: 0.0) <= 0 -> "Escribe cuánto rinde cada tanda"
        else -> null
    }

    /** El costo del producto mientras tiene receta (null sin receta: queda el que se escribió). */
    fun cost(ings: Map<Long, Recipes.Ing>): Long? = if (!active || lines.isEmpty()) null else Recipes.costing(inputs, ings, extra, perBatch).perUnit

    /** Controlar existencias: por tandas sí; al venderlo no (no tiene existencia propia). */
    fun trackStock(current: Boolean): Boolean = when (mode) { Recipes.BATCH -> true; Recipes.ON_SALE -> false; else -> current }

    /** Después de guardar el producto: si cambió la receta, se guarda. Devuelve el error, si no se pudo. */
    suspend fun saveIfChanged(app: AppState, productId: Long): String? {
        val now = key()
        if (now == original) return null
        if (!active && loadedMode.isBlank()) { original = now; return null }
        return runCatching {
            app.repo.saveRecipe(productId, mode, perBatch, yieldUnit.trim(), Math.round((hours ?: 0.0) * 60).toInt(), inputs,
                if (extraOn) extraName.trim() else "", extra)
        }.fold({ original = now; loadedMode = mode; null }, { it.message ?: "No se pudo" })
    }
}

@Composable
fun rememberRecipeForm(productId: Long?): RecipeFormState {
    val app = LocalAppState.current
    val st = remember { RecipeFormState() }
    LaunchedEffect(productId) {
        if (productId != null) {
            val (r, ls) = withContext(app.platform.io) { app.repo.recipeOf(productId) to app.repo.recipeLinesOf(productId) }
            st.load(r, ls)
        }
    }
    return st
}

/** Los ingredientes de la receta que se está escribiendo (costo y existencia), al día con el catálogo. */
@Composable
fun rememberRecipeIngs(st: RecipeFormState): Map<Long, Recipes.Ing> {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    val ids = st.lines.map { it.ingredientId }
    return remember(ids, products) { app.repo.recipeIngs(ids.map { RecipeLineIn(it, 1.0) }) }
}

/** Si en este negocio se ofrece la receta (comida, colmado, súper u otro) o el producto ya tiene una. */
fun AppState.recipesShown(st: RecipeFormState): Boolean {
    val t = com.vitrinapos.data.BusinessType.of(settingsNow.businessType)
    return st.active || st.loadedMode.isNotBlank() || t == null || t in setOf(com.vitrinapos.data.BusinessType.COLMADO, com.vitrinapos.data.BusinessType.SUPER, com.vitrinapos.data.BusinessType.OTHER)
}

/** El costo en el paso del precio cuando sale de la receta: "RD$15.00 · sale de la receta". */
@Composable
fun RecipeCostField(cost: Long, modifier: Modifier) {
    val sym = LocalAppState.current.settings.currencySymbol
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, com.vitrinapos.ui.components.formLine(), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp).testTag("costo-receta"),
    ) {
        Text("Costo", fontSize = 12.sp, color = AppTheme.extra.muted)
        Text(buildAnnotatedString {
            append(Money.format(cost, sym))
            withStyle(SpanStyle(color = AppTheme.extra.muted, fontSize = 13.sp)) { append(" · sale de la receta") }
        }, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** El recuadro con su etiqueta y un número que se escribe ("Cada tanda rinde  40 panes", "Tandas  5"). */
@Composable
private fun NumberBox(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier, tag: String,
    word: String = "", onWord: ((String) -> Unit)? = null, wordHint: String = "", focus: FocusRequester? = null, accent: Boolean = false,
) {
    val color = if (accent) MaterialTheme.colorScheme.primary else AppTheme.extra.line
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).border(if (accent) 1.5.dp else 1.dp, color, RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val style = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
            BasicTextField(
                value, { t -> onChange(t.filter { it.isDigit() || it == '.' || it == ',' }.take(7)) }, singleLine = true, textStyle = style,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width((value.length.coerceAtLeast(1) * 12 + 6).dp).let { m -> if (focus != null) m.focusRequester(focus) else m }.testTag(tag),
                decorationBox = { inner -> Box { if (value.isEmpty()) Text("0", style = style.copy(color = AppTheme.extra.muted)); inner() } },
            )
            if (onWord != null) {
                Spacer(Modifier.width(6.dp))
                val ws = TextStyle(fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                BasicTextField(
                    word, { onWord(it.take(30)) }, singleLine = true, textStyle = ws, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f).testTag("$tag-palabra"),
                    decorationBox = { inner -> Box { if (word.isEmpty()) Text(wordHint, style = ws.copy(color = AppTheme.extra.muted), maxLines = 1); inner() } },
                )
            } else if (word.isNotBlank()) Text(" $word", fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Un campo chico para la cantidad de un ingrediente, dentro de la tabla. */
@Composable
private fun MiniQty(value: Double?, onChange: (Double?) -> Unit, tag: String, width: androidx.compose.ui.unit.Dp = 52.dp) {
    var text by remember { mutableStateOf(value?.fmtQty() ?: "") }
    LaunchedEffect(value) { if (parseQty(text) != value) text = value?.fmtQty() ?: "" }
    val style = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        text, { t -> val c = t.filter { it.isDigit() || it == '.' || it == ',' }.take(7); text = c; onChange(parseQty(c)) }, singleLine = true, textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.width(width).testTag(tag),
        decorationBox = { inner ->
            Box(Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, if (value == null || value <= 0) AppTheme.extra.danger else AppTheme.extra.line, RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 5.dp)) {
                if (text.isEmpty()) Text("0", style = style.copy(color = AppTheme.extra.muted)); inner()
            }
        },
    )
}

/** La unidad de la línea: en lo que se pesa se elige (lb, oz, kg); en lo demás es la del producto. */
@Composable
private fun UnitPick(unit: String, options: List<String>, onPick: (String) -> Unit, tag: String) {
    if (options.size <= 1) {
        Text(com.vitrinapos.data.SupplierOrders.unitWord(options.firstOrNull() ?: unit, 2.0), fontSize = 15.sp, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Text("$unit ▾", fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = true }.padding(horizontal = 6.dp, vertical = 4.dp).testTag(tag))
        DropdownMenu(open, { open = false }) {
            options.forEach { u -> DropdownMenuItem({ Text(com.vitrinapos.data.Scale.unitName(u) + " ($u)") }, { open = false; onPick(u) }) }
        }
    }
}

/** La tarjeta "Receta · lo que lleva para hacerlo" en la ficha del producto. */
@Composable
fun ProductRecipeSection(st: RecipeFormState, productId: Long?, price: Long?, costSee: Boolean, showErrors: Boolean, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val ings = rememberRecipeIngs(st)
    var picking by remember { mutableStateOf(false) }
    val canEdit = app.can(Permission.CATALOG_EDIT)
    BoxWithConstraints(modifier) {
    // En el celular las columnas se aprietan: la cantidad más angosta y el costo se achica para caber entero.
    val narrow = maxWidth < 480.dp
    val wName = if (narrow) 2f else 2.4f
    val wQty = if (narrow) 1.75f else 1.6f
    val wCost = if (narrow) 1.45f else 1.3f
    AppCard(Modifier.fillMaxWidth().testTag("producto-receta"), padding = PaddingValues(horizontal = if (narrow) 14.dp else 18.dp, vertical = 16.dp)) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)) { append("Receta") }
            withStyle(SpanStyle(color = AppTheme.extra.muted, fontSize = 14.sp)) { append(" · lo que lleva para hacerlo") }
        })
        Spacer(Modifier.height(10.dp))
        // Sin receta / Se produce por tandas / Se prepara al venderlo.
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))) {
            listOf("" to "Sin receta", Recipes.BATCH to "Se produce por tandas", Recipes.ON_SALE to "Se prepara al venderlo").forEachIndexed { i, (m, label) ->
                if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(AppTheme.extra.line))
                val on = st.mode == m
                Box(
                    Modifier.weight(1f).fillMaxHeight().background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                        .clickable(enabled = canEdit) { st.mode = m }
                        .padding(horizontal = 6.dp, vertical = 10.dp).testTag("receta-modo-${m.ifBlank { "no" }}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (!st.active) {
            Spacer(Modifier.height(8.dp))
            Text("Ponle receta si lo haces tú: pan, bizcocho, jugos, sándwiches… Vitrina rebaja lo que lleva y saca el costo solo.",
                fontSize = 13.sp, color = AppTheme.extra.muted)
            return@AppCard
        }
        Spacer(Modifier.height(12.dp))
        if (st.mode == Recipes.BATCH) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            var y by remember { mutableStateOf(st.yieldQty?.fmtQty() ?: "") }
            LaunchedEffect(st.yieldQty) { if (parseQty(y) != st.yieldQty) y = st.yieldQty?.fmtQty() ?: "" }
            NumberBox("Cada tanda rinde", y, { y = it; st.yieldQty = parseQty(it) }, Modifier.weight(1f), "receta-rinde",
                word = st.yieldUnit, onWord = { st.yieldUnit = it }, wordHint = "panes", accent = showErrors && (st.yieldQty ?: 0.0) <= 0)
            var h by remember { mutableStateOf(st.hours?.fmtQty() ?: "") }
            LaunchedEffect(st.hours) { if (parseQty(h) != st.hours) h = st.hours?.fmtQty() ?: "" }
            NumberBox("Tiempo", h, { h = it; st.hours = parseQty(it) }, Modifier.weight(1f), "receta-tiempo", word = if ((st.hours ?: 0.0) == 1.0) "hora" else "horas")
        } else Text("Lo que lleva cada uno. Al venderlo se rebaja eso del inventario: no hay que producirlo antes.", fontSize = 13.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(10.dp))
        // La tabla: Ingrediente · Cantidad · Costo · ✕
        val head = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text("Ingrediente", style = head, modifier = Modifier.weight(wName))
            Text("Cantidad", style = head, modifier = Modifier.weight(wQty))
            if (costSee) Text("Costo", style = head, modifier = Modifier.weight(wCost))
            Spacer(Modifier.width(28.dp))
        }
        HorizontalDivider(color = AppTheme.extra.line)
        st.lines.forEachIndexed { i, l ->
            val ing = ings[l.ingredientId]
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 4.dp).testTag("receta-linea-$i"), verticalAlignment = Alignment.CenterVertically) {
                Text(ing?.name ?: "…", fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(wName).padding(end = 6.dp))
                Row(Modifier.weight(wQty), verticalAlignment = Alignment.CenterVertically) {
                    MiniQty(l.qty, { l.qty = it }, "receta-cantidad-$i", if (narrow) 42.dp else 52.dp)
                    UnitPick(Recipes.lineUnit(l.unit, ing?.unit ?: l.unit), Recipes.unitsFor(ing?.unit ?: l.unit), { l.unit = it }, "receta-unidad-$i")
                }
                if (costSee) com.vitrinapos.ui.components.FitText(ing?.let { Money.format(Recipes.lineCost(l.qty ?: 0.0, Recipes.lineUnit(l.unit, it.unit), it), sym) } ?: "—",
                    15.sp, Modifier.weight(wCost), minSize = 11.sp)
                RemoveX("Quitar ${ing?.name ?: "ingrediente"}", "receta-quitar-$i") { st.lines.removeAt(i) }
            }
            HorizontalDivider(color = AppTheme.extra.line)
        }
        if (st.extraOn) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val ws = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                BasicTextField(st.extraName, { st.extraName = it.take(40) }, singleLine = true, textStyle = ws, cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(wName).padding(end = 6.dp).testTag("receta-fijo-nombre"))
                Text("—", fontSize = 15.sp, modifier = Modifier.weight(wQty))
                Box(Modifier.weight(if (costSee) wCost else 0.01f)) { if (costSee) MiniMoney(st.extraCost, { st.extraCost = it }, "receta-fijo-costo") }
                RemoveX("Quitar el costo fijo", "receta-fijo-quitar") { st.extraOn = false; st.extraCost = null }
            }
            HorizontalDivider(color = AppTheme.extra.line)
        }
        if (canEdit) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("+ Agregar ingrediente", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 16.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { picking = true }.padding(vertical = 6.dp).testTag("receta-agregar"))
            if (!st.extraOn && costSee) Text("+ Gas y luz", fontWeight = FontWeight.SemiBold, color = AppTheme.extra.muted, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { st.extraOn = true }.padding(vertical = 6.dp).testTag("receta-agregar-fijo"))
        }
        val problem = st.problem()
        if (showErrors && problem != null) Text(problem, color = AppTheme.extra.danger, fontSize = 13.sp, modifier = Modifier.testTag("receta-error"))
        if (costSee && st.lines.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val c = Recipes.costing(st.inputs, ings, st.extra, st.perBatch)
            Text(
                Recipes.summaryText(st.mode, c, st.yieldUnit, price ?: 0, sym),
                fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 20.sp, color = AppTheme.extra.ok,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 16.dp, vertical = 10.dp).testTag("receta-cuenta"),
            )
        }
        if (st.mode == Recipes.BATCH && st.loadedMode == Recipes.BATCH && productId != null && app.can(Permission.ADJUST_STOCK)) {
            Text("Producir ahora ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
                modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { app.open(Screen.Production(productId)) }.padding(vertical = 4.dp).testTag("receta-producir"))
        }
    }
    }
    if (picking) ProductPickerDialog(
        products.filter { it.active == 1L && it.isService == 0L && it.serialized == 0L && it.id != productId && st.lines.none { l -> l.ingredientId == it.id } },
        onPick = { p -> st.lines += RecipeLineDraft(p.id, null, Recipes.unitsFor(p.unit).first().let { if (com.vitrinapos.data.Scale.isWeight(p.unit)) com.vitrinapos.data.Scale.norm(p.unit) else it }); picking = false },
        onDismiss = { picking = false }, title = "Agregar ingrediente",
    )
}

@Composable
private fun RemoveX(label: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = label, onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text("✕", color = AppTheme.extra.muted, fontSize = 14.sp)
    }
}

@Composable
private fun MiniMoney(cents: Long?, onChange: (Long?) -> Unit, tag: String) {
    var text by remember { mutableStateOf(cents?.let { Money.toInput(it) } ?: "") }
    LaunchedEffect(cents) { if (Money.parse(text) != cents) text = cents?.let { Money.toInput(it) } ?: "" }
    val style = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(
        text, { t -> val c = t.filter { it.isDigit() || it == '.' || it == ',' }.take(9); text = c; onChange(Money.parse(c)) }, singleLine = true, textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.width(84.dp).testTag(tag),
        decorationBox = { inner ->
            Row(Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 5.dp)) {
                Text(LocalAppState.current.settings.currencySymbol, style = style.copy(color = AppTheme.extra.muted))
                Box { if (text.isEmpty()) Text("0", style = style.copy(color = AppTheme.extra.muted)); inner() }
            }
        },
    )
}

// ---------------- La pantalla Producción ----------------

private fun Double.thousands(): String = if (this == Math.floor(this) && kotlin.math.abs(this) < 1e12) "%,d".format(this.toLong()) else this.fmtQty()

@Composable
private fun ProdKpi(label: String, value: String, sub: String?, modifier: Modifier, warn: Boolean = false) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier.testTag("kpi-$label")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(label, fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 2)
            Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, color = if (warn) AppTheme.extra.warn else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ProductionScreen(produceFirst: Long? = null) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val flow = remember(app.repo) { app.repo.recipesVersion() }
    val version by flow.collectAsState(-1L)
    val products by app.repo.products.collectAsState()
    val today = Time.startOfDay(Time.now())
    val day by produceState<com.vitrinapos.data.ProductionDay?>(null, version, products) { value = app.repo.productionDay(today, today + 86_400_000L) }
    val batch by produceState<List<Pair<Product, Recipe>>>(emptyList(), version, products) { value = app.repo.batchRecipes() }
    var producing by remember { mutableStateOf<Long?>(null) }
    var pick by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<ProductionRow?>(null) }
    val canProduce = app.can(Permission.ADJUST_STOCK)
    LaunchedEffect(produceFirst) { if (produceFirst != null) producing = produceFirst }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Producción", subtitle = if (wide) "Panadería y cocina · hoy" else "Hoy", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (canProduce && batch.isNotEmpty()) Button(
                    onClick = { if (batch.size == 1) producing = batch.first().first.id else pick = true },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp).testTag("producir-nuevo"),
                ) { Text("+ Producir", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val d = day?.day
                val cards: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> ProdKpi("Producido hoy", (d?.produced ?: 0.0).thousands(), d?.let { "${it.products} ${if (it.products == 1) "producto" else "productos"}" }, m) },
                    { m -> ProdKpi("Vendido hoy", (d?.sold ?: 0.0).thousands(), null, m) },
                    { m -> ProdKpi("Sobró / merma", (d?.lost ?: 0.0).thousands(), d?.let { if (it.lost > 0) "${Money.whole(it.lostMoney, sym)} al costo" else "Anótala en Inventario → Merma" }, m, warn = (d?.lost ?: 0.0) > 0) },
                    { m -> ProdKpi("Costo de lo producido", Money.whole(d?.cost ?: 0, sym), null, m) },
                )
                if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
                else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.chunked(2).forEach { row -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } } }
                }
                AppCard(Modifier.fillMaxWidth().testTag("produccion-hoy"), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
                    Text("Producción de hoy", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                    val rows = day?.rows.orEmpty()
                    if (rows.isEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (batch.isEmpty()) "Para producir, ponle la receta al producto: Catálogo → el producto → Receta → Se produce por tandas."
                            else "Todavía no se ha producido nada hoy. Toca + Producir cuando salga una tanda.",
                            fontSize = 14.sp, color = AppTheme.extra.muted,
                        )
                    }
                    rows.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                        val voided = r.row.status != Recipes.OK
                        Row(Modifier.fillMaxWidth().clickable { viewing = r }.padding(vertical = 10.dp).testTag("produccion-fila-$i"), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(buildAnnotatedString {
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(r.product?.fullName ?: "Producto") }
                                    append(" · " + Recipes.yieldText(r.row.qty, r.yieldUnit))
                                }, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    textDecoration = if (voided) TextDecoration.LineThrough else null, color = if (voided) AppTheme.extra.muted else Color.Unspecified)
                                Text(listOfNotNull(Time.time(r.row.createdAt), r.row.madeBy.ifBlank { null }, if (voided) "Anulada" else null).joinToString(" · "),
                                    fontSize = 14.sp, color = AppTheme.extra.muted)
                            }
                            Text("Ver", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
    if (pick) com.vitrinapos.ui.components.PickerDialog("¿Qué vas a producir?", { pick = false }) {
        Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            batch.forEach { (p, r) ->
                AppCard(Modifier.fillMaxWidth().testTag("producir-elegir-${p.id}"), onClick = { pick = false; producing = p.id }) {
                    Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Cada tanda rinde ${Recipes.yieldText(r.yieldQty, r.yieldUnit)}", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
            }
        }
    }
    producing?.let { pid -> ProduceSheet(pid) { producing = null } }
    viewing?.let { r -> ProductionDetailSheet(r) { viewing = null } }
}

/** "Producir · Pan sobao": tandas, lo que sale, lo que se rebaja del inventario y quién lo hizo. */
@Composable
fun ProduceSheet(productId: Long, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val users by app.repo.users.collectAsState()
    val product = products.firstOrNull { it.id == productId }
    val data by produceState<Pair<Recipe?, List<RecipeLineIn>>?>(null, productId) {
        value = withContext(app.platform.io) { app.repo.recipeOf(productId) to app.repo.recipeLinesOf(productId).map { RecipeLineIn(it.ingredientId, it.qty, it.unit) } }
    }
    var batches by remember { mutableStateOf(ProductionPreview.batches.ifBlank { "1" }) }
    val me = app.repo.currentUser.value?.name ?: ""
    var madeBy by remember { mutableStateOf(ProductionPreview.madeBy.ifBlank { me }) }
    var saving by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val n = parseQty(batches) ?: 0.0
    val recipe = data?.first
    val lines = data?.second.orEmpty()
    val ings = remember(lines, products) { app.repo.recipeIngs(lines) }
    val uses = remember(lines, ings, n) { if (n > 0) Recipes.uses(lines, ings, n) else Recipes.uses(lines, ings, 0.0) }
    val out = n * (recipe?.yieldQty ?: 0.0)
    val outText = Recipes.yieldText(out, recipe?.yieldUnit ?: "")
    val costSee = app.can(Permission.COST_EDIT) || app.can(Permission.REPORTS)
    fun go() {
        if (saving || n <= 0 || recipe == null) return
        saving = true
        scope.launch {
            try {
                app.repo.produce(productId, n, madeBy)
                app.toast("Listo: ${product?.fullName ?: ""} · $outText")
                onDismiss()
            } catch (e: Exception) { app.toast(e.message ?: "No se pudo") } finally { saving = false }
        }
    }
    LaunchedEffect(recipe) { if (recipe != null) runCatching { focus.requestFocus() } }
    SheetDialog(onDismiss, centerWhenWide = true, wideWidth = 540.dp, spacing = 12.dp, tag = "hoja-producir", footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            EnterButton(onClick = ::go, enabled = !saving && n > 0 && recipe != null, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp).testTag("producir-confirmar")) {
                Text(if (saving) "Guardando…" else "Producir $outText", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
            }
        }
    }) {
        Text("Producir · ${product?.fullName ?: ""}", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (data != null && recipe?.mode != Recipes.BATCH) {
            Text("Este producto no tiene receta por tandas.", color = AppTheme.extra.danger)
            return@SheetDialog
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberBox("Tandas", batches, { batches = it }, Modifier.weight(1f), "producir-tandas", focus = focus, accent = true)
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Salen", fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(Math.round(out * 1000).div(1000.0).fmtQty()) }
                    append(" " + (recipe?.yieldUnit?.ifBlank { null } ?: "unidades"))
                }, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("producir-salen"))
            }
        }
        AppCard(Modifier.fillMaxWidth().testTag("producir-rebaja"), padding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
            Text("Se rebaja del inventario", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            Spacer(Modifier.height(4.dp))
            uses.forEachIndexed { i, u ->
                if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(u.ing.name, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Text(buildAnnotatedString {
                        append(Recipes.qtyText(u.qty, u.unit))
                        if (u.ing.tracked) {
                            val bad = u.low || u.short
                            withStyle(SpanStyle(color = if (bad) AppTheme.extra.danger else AppTheme.extra.muted, fontSize = 13.5.sp)) {
                                append(" · " + (if (u.short) "faltan ${Recipes.qtyText(-u.left, u.unit)}" else "quedan ${Recipes.qtyText(u.left, u.unit)}") + if (bad) " ⚠" else "")
                            }
                        }
                    }, fontSize = 15.sp, maxLines = 1, modifier = Modifier.testTag("producir-uso-$i"))
                }
            }
        }
        Recipes.lowText(uses)?.let { t ->
            Text(t, fontSize = 14.sp, color = if (AppTheme.extra.isDark) AppTheme.extra.warn else Color(0xFF6B4500),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 14.dp, vertical = 10.dp).testTag("producir-aviso"))
        }
        if (uses.any { it.short }) Text("No alcanza lo que hay: si de verdad lo hiciste, revisa las existencias después con un conteo.", fontSize = 13.sp, color = AppTheme.extra.danger)
        val names = (listOf(me) + users.filter { it.active == 1L }.map { it.name }).filter { it.isNotBlank() }.distinct()
        DropdownField("Lo hizo", madeBy.ifBlank { null }, names, { it }, { madeBy = it ?: "" }, Modifier.fillMaxWidth(), noneLabel = null)
        if (costSee && recipe != null && n > 0) {
            val cost = Recipes.produceCost(uses, recipe.extraCost, n)
            Text("Cuesta ${Money.whole(cost, sym)}" + (if (out > 0) " · ${Money.format(Math.round(cost / out), sym)} cada ${Recipes.singular(recipe.yieldUnit.ifBlank { "unidades" })}" else ""),
                fontSize = 13.sp, color = AppTheme.extra.muted)
        }
    }
}

/** "Ver" una producción: lo que se rebajó, lo que costó y "Anular". */
@Composable
private fun ProductionDetailSheet(r: ProductionRow, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val uses by produceState(emptyList<com.vitrinapos.db.ProductionUse>(), r.row.id) { value = withContext(app.platform.io) { app.repo.productionUses(r.row.id) } }
    var confirm by remember { mutableStateOf(false) }
    val costSee = app.can(Permission.COST_EDIT) || app.can(Permission.REPORTS)
    val ok = r.row.status == Recipes.OK
    SheetDialog(onDismiss, centerWhenWide = true, wideWidth = 520.dp, spacing = 10.dp, tag = "hoja-produccion", footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            if (ok && app.can(Permission.ADJUST_STOCK)) TextButton(onClick = { confirm = true }, modifier = Modifier.testTag("produccion-anular")) {
                Text("Anular producción", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
            EnterButton(onClick = onDismiss, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp)) { Text("Listo", fontWeight = FontWeight.Bold) }
        }
    }) {
        Text("${r.product?.fullName ?: "Producto"} · ${Recipes.yieldText(r.row.qty, r.yieldUnit)}", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text(listOfNotNull(Time.time(r.row.createdAt), r.row.madeBy.ifBlank { null }, "${r.row.batches.fmtQty()} ${if (r.row.batches == 1.0) "tanda" else "tandas"}",
            if (!ok) "Anulada" else null).joinToString(" · "), color = AppTheme.extra.muted, fontSize = 14.sp)
        AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
            Text("Se rebajó del inventario", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            uses.forEachIndexed { i, u ->
                if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
                val p = products.firstOrNull { it.id == u.ingredientId }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(p?.fullName ?: "Producto", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(Recipes.qtyText(u.qty, p?.unit ?: "und") + if (costSee) " · " + Money.format(u.cost, sym) else "", fontSize = 15.sp)
                }
            }
        }
        if (costSee) Text("Costó ${Money.whole(r.row.cost, sym)}" + (if (r.row.qty > 0) " · ${Money.format(Math.round(r.row.cost / r.row.qty), sym)} cada ${Recipes.singular(r.yieldUnit.ifBlank { "unidades" })}" else ""),
            fontWeight = FontWeight.Bold)
    }
    if (confirm) ConfirmDialog("¿Anular esta producción?", "Vuelve al inventario lo que se usó y salen las ${Recipes.yieldText(r.row.qty, r.yieldUnit)} que entraron.", "Anular",
        onConfirm = { scope.launch { runCatching { app.repo.voidProduction(r.row.id) }.onSuccess { app.toast("Producción anulada"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo") } } },
        onDismiss = { confirm = false }, destructive = true)
}

/** Si hay productos que se producen por tandas (para mostrar Producción en Inventario, Catálogo y Más). */
@Composable
fun rememberHasBatchRecipes(): Boolean {
    val app = LocalAppState.current
    val flow = remember(app.repo) { app.repo.recipesVersion() }
    val version by flow.collectAsState(-1L)
    val has by produceState(false, version) { value = withContext(app.platform.io) { app.repo.allRecipes().any { it.mode == Recipes.BATCH } } }
    return has
}
