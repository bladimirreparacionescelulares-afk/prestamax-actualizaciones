package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.Money
import com.vitrinapos.data.Offers
import com.vitrinapos.data.Permission
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Time
import com.vitrinapos.data.deletePromo
import com.vitrinapos.data.fullName
import com.vitrinapos.data.promoList
import com.vitrinapos.data.promoReport
import com.vitrinapos.data.savePromo
import com.vitrinapos.data.setPromoPaused
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.PickerDialog
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ProductPickerDialog
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.SelectField
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

// ================= Promociones (74) =================

/** Para las pruebas y las capturas: abrir la lista con "Nueva promoción" ya abierta. */
object PromoPreview {
    var formOpen = false
    /** Lo que trae ya escrito "Nueva promoción" (null = vacía). */
    var draft: PromoDraft? = null
    fun reset() { formOpen = false; draft = null }
}

/** Las pestañas del Catálogo: Productos · Promociones · Categorías ([selected] 0, 1 o 2). */
@Composable
fun CatalogTabs(selected: Int, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    Row(modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CatalogTab("Productos", selected == 0, "tab-productos") { if (selected != 0) app.back() }
        // Promociones: con el módulo encendido o si ya hay promociones (lo que se usa nunca se esconde).
        if (selected == 1 || app.extraShown(com.vitrinapos.data.ExtraModule.PROMOS)) CatalogTab("Promociones", selected == 1, "tab-promociones") { if (selected != 1) app.open(Screen.Promotions) }
        if (app.can(Permission.CATALOG_EDIT)) CatalogTab("Categorías", selected == 2, "tab-categorias") { app.open(Screen.Categories) }
    }
}

@Composable
private fun CatalogTab(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(999.dp), modifier = Modifier.testTag(tag),
        color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
    ) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 7.dp), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp,
            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/** El letrero del estado: Activa (verde), Hoy no (amarillo), Terminó (rojo), Pausada (gris). */
@Composable
private fun StatePill(st: Promotions.State) {
    val ex = AppTheme.extra
    val (fg, bg) = when (st) {
        Promotions.State.ACTIVE -> MaterialTheme.colorScheme.primary to ex.okSoft
        Promotions.State.NOT_TODAY, Promotions.State.LATER -> ex.warn to ex.warnSoft
        Promotions.State.ENDED -> ex.danger to ex.dangerSoft
        Promotions.State.PAUSED -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
    }
    Pill(st.label, fg, bg)
}

/** Catálogo → Promociones: la lista con su estado y cuántas veces se usó; crear, cambiar, pausar y borrar. */
@Composable
fun PromotionsScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val version by app.repo.promosVersion.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val catName = categories.associate { it.id to it.name }
    // La lista y lo de este mes se leen aquí (fuera de BoxWithConstraints): así se dibujan en cuanto llegan.
    val list = produceState<List<Promotions.Promo>?>(null, version) { value = app.repo.promoList() }.value
    // Lo de este mes de cada una (veces y lo rebajado, con las devoluciones), como en Reportes → Promociones.
    val recent by app.repo.recentSales.collectAsState()
    val month = produceState<com.vitrinapos.data.PromoReport.Result?>(null, version, recent) {
        val (f, t) = com.vitrinapos.data.PromoReport.range(com.vitrinapos.data.PromoReport.Period.MONTH, Time.now())
        value = app.repo.promoReport(f, t)
    }.value
    val canEdit = app.can(Permission.CATALOG_EDIT)
    var editing by remember { mutableStateOf<Promotions.Promo?>(null) }
    var creating by remember { mutableStateOf(PromoPreview.formOpen) }
    var deleting by remember { mutableStateOf<Promotions.Promo?>(null) }
    val scope = rememberSafeScope()
    val now = Time.now()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Catálogo", subtitle = "Promociones", onBack = { app.back() }) {
                if (canEdit) Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("nueva-promo"),
                    contentPadding = PaddingValues(horizontal = if (wide) 18.dp else 14.dp, vertical = 8.dp)) {
                    Text(if (wide) "+ Nueva promoción" else "+ Nueva", fontWeight = FontWeight.ExtraBold)
                }
            }
            CatalogTabs(1)
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val promos = list ?: return@Column
                if (promos.isEmpty()) {
                    AppCard {
                        EmptyState(Icons.Rounded.LocalOffer, "Todavía no hay promociones",
                            "Crea un 3x2, un combo, un descuento a una categoría, la segunda a mitad de precio, un cupón o una promoción por horario. La caja las aplica sola al vender.")
                    }
                    return@Column
                }
                AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    promos.forEachIndexed { i, p ->
                        if (i > 0) Divider()
                        PromoRow(p, Promotions.summary(p, sym, { catName[it] }, now), month?.row(p.id), sym, canEdit, onEdit = { editing = p },
                            onPause = { scope.launch { runCatching { app.repo.setPromoPaused(p.id, !p.paused) }
                                .onSuccess { app.toast(if (p.paused) "Promoción activa otra vez" else "Promoción pausada") }.onFailure { app.toast(it.message ?: "No se pudo") } } },
                            onDelete = { deleting = p })
                    }
                }
                Text("La caja aplica sola la que más le ahorra al cliente (nunca dos en el mismo producto). El cupón va encima, cuando el cliente lo dice.",
                    fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
    if (creating || editing != null) PromoFormSheet(editing, onDismiss = { creating = false; editing = null; PromoPreview.formOpen = false })
    deleting?.let { p ->
        ConfirmDialog("Borrar la promoción", "${p.name}: deja de aplicarse en la caja. Las ventas que ya la usaron no cambian.", "Borrar",
            onConfirm = { deleting = null; scope.launch { runCatching { app.repo.deletePromo(p.id) }.onSuccess { app.toast("Promoción borrada") }.onFailure { app.toast(it.message ?: "No se pudo borrar") } } },
            onDismiss = { deleting = null }, destructive = true)
    }
}

@Composable
private fun PromoRow(p: Promotions.Promo, summary: String, month: com.vitrinapos.data.PromoReport.Row?, sym: String, canEdit: Boolean, onEdit: () -> Unit, onPause: () -> Unit, onDelete: () -> Unit) {
    val st = Promotions.state(p, Time.now())
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = canEdit, onClick = onEdit).padding(vertical = 10.dp).testTag("promo-${p.id}"), verticalAlignment = Alignment.CenterVertically) {
        Text(Promotions.icon(p.kind, p.name), fontSize = 24.sp, modifier = Modifier.width(40.dp), textAlign = TextAlign.Center)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(summary, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // "Usada 48 veces · rebajó RD$1,042 este mes" (Reportes → Promociones tiene el detalle).
            val line = month?.let { com.vitrinapos.data.PromoReport.monthLine(it.times, it.saved, sym) }
            val orange = if (AppTheme.extra.isDark) Color(0xFFFF8A5C) else Color(0xFFC2410C)
            if (line != null) Text(androidx.compose.ui.text.buildAnnotatedString {
                append(line.first)
                pushStyle(androidx.compose.ui.text.SpanStyle(color = orange, fontWeight = FontWeight.Bold)); append(line.second); pop()
                append(" este mes")
            }, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp).testTag("promo-mes-${p.id}"), maxLines = 2)
            else Text(if (p.uses == 0) "Todavía no se ha usado" else "Este mes no se ha usado · ${if (p.uses == 1) "1 uso" else "${p.uses} usos"} en total",
                fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.width(8.dp))
        StatePill(st)
        if (canEdit) Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp).testTag("promo-menu-${p.id}")) { Icon(Icons.Rounded.MoreVert, "Más opciones", tint = AppTheme.extra.muted) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Editar") }, { menu = false; onEdit() })
                DropdownMenuItem({ Text(if (p.paused) "Volver a activar" else "Pausar") }, { menu = false; onPause() }, modifier = Modifier.testTag("promo-pausar"))
                DropdownMenuItem({ Text("Borrar", color = AppTheme.extra.danger) }, { menu = false; onDelete() }, modifier = Modifier.testTag("promo-borrar"))
            }
        }
    }
}

// ================= Nueva promoción =================

private fun posInt(text: String): Int? = text.filter { it.isDigit() }.take(5).toIntOrNull()

/**
 * "Nueva promoción" (o cambiar una): ¿Qué tipo?, lo de ese tipo, desde y hasta, los días, los máximos y el aviso con la
 * ganancia (naranja si queda debajo del costo). En la computadora es una ventana al centro; en el celular, una hoja de abajo.
 * Es un formulario largo: Enter no guarda (hay que tocar "Guardar promoción"); Esc cierra.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PromoFormSheet(edit: Promotions.Promo?, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val d0 = edit?.d ?: PromoPreview.draft
    var kind by remember { mutableStateOf(d0?.kind ?: Promotions.XY) }
    var name by remember { mutableStateOf(d0?.name ?: "") }
    var nameTouched by remember { mutableStateOf(edit != null) }
    val productIds = remember { mutableStateListOf<Long>().also { l -> d0?.productIds?.let(l::addAll) } }
    val items = remember { mutableStateListOf<ComboItem>().also { l -> d0?.items?.let(l::addAll) } }
    var categoryId by remember { mutableStateOf(d0?.categoryId) }
    var buy by remember { mutableStateOf((d0?.buy?.takeIf { it > 0 } ?: 3).toString()) }
    var pay by remember { mutableStateOf((d0?.pay?.takeIf { it > 0 } ?: 2).toString()) }
    var pct by remember { mutableStateOf(d0?.pct?.takeIf { it > 0 }?.toString() ?: "") }
    var amount by remember { mutableStateOf(d0?.amount?.takeIf { it > 0 }) }
    var code by remember { mutableStateOf(d0?.code ?: "") }
    var couponPct by remember { mutableStateOf(d0 == null || d0.amount == 0L) }
    var once by remember { mutableStateOf(d0?.oncePerClient ?: false) }
    var maxUses by remember { mutableStateOf(d0?.maxUses?.takeIf { it > 0 }?.toString() ?: "") }
    var maxClient by remember { mutableStateOf(d0?.maxPerClient?.takeIf { it > 0 }?.toString() ?: "") }
    var maxSale by remember { mutableStateOf(d0?.maxPerSale?.takeIf { it > 0 }?.toString() ?: "") }
    var start by remember { mutableStateOf(d0?.startOn?.let(Offers::day)) }
    var end by remember { mutableStateOf(d0?.endOn?.let(Offers::day)) }
    var days by remember { mutableStateOf(d0?.days ?: 0) }
    var from by remember { mutableStateOf(d0?.fromMin?.takeIf { it >= 0 }?.let(Promotions::hhmm) ?: "") }
    var to by remember { mutableStateOf(d0?.toMin?.takeIf { it >= 0 }?.let(Promotions::hhmm) ?: "") }
    var byCategory by remember { mutableStateOf(d0 != null && d0.kind == Promotions.HOURS && d0.productIds.isEmpty()) }
    var picking by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var askCost by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val byId = products.associateBy { it.id }
    val catName = categories.associate { it.id to it.name }
    fun short(p: Product?) = p?.fullName?.trim()?.split(' ')?.take(2)?.joinToString(" ").orEmpty()
    val suggested = when (kind) {
        Promotions.XY -> "${short(productIds.firstOrNull()?.let(byId::get)).ifBlank { "Promo" }}: lleva ${buy.ifBlank { "X" }}, paga ${pay.ifBlank { "Y" }}"
        Promotions.COMBO -> "Combo: " + items.mapNotNull { byId[it.productId]?.fullName?.trim()?.split(' ')?.first()?.lowercase() }.joinToString(" + ").ifBlank { "…" }
        Promotions.CATEGORY -> "${categoryId?.let(catName::get) ?: "Categoría"} −${pct.ifBlank { "N" }} %" + if (!Promotions.allDays(days)) " los ${Promotions.daysText(days)}" else ""
        Promotions.SECOND -> "${short(productIds.firstOrNull()?.let(byId::get)).ifBlank { "Promo" }}: 2da a −${pct.ifBlank { "50" }} %"
        Promotions.COUPON -> "Cupón ${Promotions.cleanCode(code).ifBlank { "…" }}: " + (if (couponPct) "${pct.ifBlank { "N" }} %" else Money.whole(amount ?: 0, sym)) + if (once) " (1 vez por cliente)" else ""
        else -> "${if (byCategory) categoryId?.let(catName::get) ?: "Categoría" else short(productIds.firstOrNull()?.let(byId::get)).ifBlank { "Promo" }} −${pct.ifBlank { "N" }} % de ${from.ifBlank { "…" }} a ${to.ifBlank { "…" }}"
    }
    val hoursOn = from.isNotBlank() || to.isNotBlank()
    val fromMin = Promotions.parseTime(from)
    val toMin = Promotions.parseTime(to)
    fun draft() = PromoDraft(
        id = edit?.id, name = (if (nameTouched) name else suggested).trim(), kind = kind,
        productIds = if (kind == Promotions.HOURS && byCategory) emptyList() else productIds.toList(), items = items.toList(),
        categoryId = if (kind == Promotions.HOURS && !byCategory) null else categoryId,
        buy = posInt(buy) ?: 0, pay = posInt(pay) ?: 0,
        pct = if (kind == Promotions.COUPON && !couponPct) 0 else posInt(pct) ?: if (kind == Promotions.SECOND) 50 else 0,
        amount = if (kind == Promotions.COMBO || (kind == Promotions.COUPON && !couponPct)) amount ?: 0 else 0,
        code = code, oncePerClient = once, maxUses = posInt(maxUses) ?: 0, maxPerClient = posInt(maxClient) ?: 0, maxPerSale = posInt(maxSale) ?: 0,
        startOn = start?.toString().orEmpty(), endOn = end?.toString().orEmpty(), days = days,
        fromMin = if (hoursOn) fromMin ?: -2 else -1, toMin = if (hoursOn) toMin ?: -2 else -1,
    )
    val d = draft()
    val priced = products.map { Promotions.Priced(it.id, it.fullName, it.price, it.cost, it.categoryId) }
    val preview = Promotions.preview(d, priced, sym)
    fun save() {
        val clean = Promotions.clean(d)
        val why = if (hoursOn && (fromMin == null || toMin == null)) "Escribe la hora así: 3:00 pm" else Promotions.problem(clean)
        if (why != null) { error = why; return }
        error = null
        saving = true
        scope.launch {
            runCatching { app.repo.savePromo(clean) }
                .onSuccess { app.toast(if (edit == null) "Promoción guardada: la caja la aplica sola" else "Promoción cambiada"); app.promoCart.refresh(); onDismiss() }
                .onFailure { error = it.message ?: "No se pudo guardar" }
            saving = false
        }
    }

    AdaptiveSheet(onDismiss = onDismiss, width = 840.dp, maxHeight = 1000.dp, tag = "promo-form") { phone ->
        SheetTitle(if (edit == null) "Nueva promoción" else "Cambiar promoción", onDismiss)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("¿Qué tipo?", fontSize = 13.sp, color = AppTheme.extra.muted)
            val cols = if (phone) 2 else 3
            // Colmado, ferretería y los demás: los 3 sencillos a la vista y los otros en "Más tipos" (en el súper, los 6).
            val s = app.settings
            val visible = com.vitrinapos.data.ExtraModules.visiblePromoKinds(s)
            val hidden = Promotions.kinds - visible.toSet()
            var more by remember { mutableStateOf(com.vitrinapos.data.ExtraModules.morePromosOpen(s, d0?.kind)) }
            (visible + if (more) hidden else emptyList()).chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { k -> KindCard(k, kind == k, Modifier.weight(1f)) { kind = k; error = null } }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (hidden.isNotEmpty()) TextButton(onClick = { more = !more; if (!more && kind in hidden) kind = visible.first() }, contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.testTag("promo-mas-tipos")) {
                Text(if (more) "Menos tipos ▴" else if (phone) "Más tipos: 2da a %, cupón, horario ▾" else "Más tipos: la segunda a %, cupón y por horario ▾", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            when (kind) {
                Promotions.XY -> {
                    ProductsField(productIds, byId) { picking = "productos" }
                    Pair2({ TextInput(buy, { buy = it.filter(Char::isDigit).take(2) }, "Lleva", it, keyboard = KeyboardType.Number) },
                        { TextInput(pay, { pay = it.filter(Char::isDigit).take(2) }, "Paga", it, keyboard = KeyboardType.Number) })
                }
                Promotions.COMBO -> {
                    ComboItems(items, byId, sym) { picking = "combo" }
                    MoneyInput(amount, { amount = it }, "Precio del combo", hint = items.sumOf { (byId[it.productId]?.price ?: 0) * it.qty }.takeIf { it > 0 }?.let { "Por separado: ${Money.format(it, sym)}" })
                }
                Promotions.CATEGORY -> Pair2({ SelectField("Categoría", categoryId?.let(catName::get) ?: "Elige la categoría", it, placeholder = categoryId == null) { picking = "categoria" } },
                    { TextInput(pct, { pct = it.filter(Char::isDigit).take(2) }, "Descuento (%)", it, keyboard = KeyboardType.Number, placeholder = "10") })
                Promotions.SECOND -> {
                    ProductsField(productIds, byId) { picking = "productos" }
                    TextInput(pct, { pct = it.filter(Char::isDigit).take(3) }, "Descuento de la segunda (%)", keyboard = KeyboardType.Number, placeholder = "50 (mitad de precio)")
                }
                Promotions.COUPON -> {
                    Pair2({ TextInput(code, { code = Promotions.cleanCode(it) }, "Código del cupón", it, placeholder = "BIENVENIDO") },
                        { m -> Row(m, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SmallChoice("%", couponPct, "cupon-pct") { couponPct = true }
                            SmallChoice(sym, !couponPct, "cupon-monto") { couponPct = false }
                            if (couponPct) TextInput(pct, { pct = it.filter(Char::isDigit).take(2) }, "Rebaja (%)", Modifier.weight(1f), keyboard = KeyboardType.Number)
                            else MoneyInput(amount, { amount = it }, "Rebaja", Modifier.weight(1f))
                        } })
                    Pair2({ SelectField("Para", categoryId?.let { "Solo ${catName[it] ?: "la categoría"}" } ?: "Toda la venta", it) { picking = "cupon-categoria" } },
                        { LimitField("Máximo de usos", maxUses, it, "veces en total") { v -> maxUses = v } })
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { once = !once }.testTag("cupon-una-vez"), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(once, { once = it })
                        Text("1 vez por cliente (hay que elegir el cliente al cobrar)", fontSize = 14.sp)
                    }
                }
                Promotions.HOURS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallChoice("Productos", !byCategory, "horario-productos") { byCategory = false }
                        SmallChoice("Una categoría", byCategory, "horario-categoria") { byCategory = true }
                    }
                    if (byCategory) SelectField("Categoría", categoryId?.let(catName::get) ?: "Elige la categoría", placeholder = categoryId == null) { picking = "categoria" }
                    else ProductsField(productIds, byId) { picking = "productos" }
                    TextInput(pct, { pct = it.filter(Char::isDigit).take(2) }, "Descuento (%)", keyboard = KeyboardType.Number, placeholder = "30")
                }
            }
            Pair2({ SelectField("Desde", start?.let { if (it == Promotions.today()) "Hoy" else Offers.dayText(it) } ?: "Hoy", it) { picking = "desde" } },
                { SelectField("Hasta", end?.let { Offers.dayText(it) } ?: "Sin fecha", it, placeholder = end == null) { picking = "hasta" } })
            Pair2({ SelectField("Días", Promotions.daysText(days), it) { picking = "dias" } },
                { LimitField("Máximo por cliente", maxClient, it, "veces por cliente (ventas con su nombre)") { v -> maxClient = v } })
            Pair2({ TextInput(from, { from = it.take(10) }, "Desde (hora)", it, placeholder = "3:00 pm",
                    error = if (from.isNotBlank() && fromMin == null) "Así: 3:00 pm" else null) },
                { TextInput(to, { to = it.take(10) }, "Hasta (hora)", it, placeholder = "7:00 pm",
                    error = if (to.isNotBlank() && toMin == null) "Así: 7:00 pm" else null) })
            Pair2({ TextInput(if (nameTouched) name else suggested, { name = it.take(80); nameTouched = true }, "Nombre (sale en la lista)", it) },
                { LimitField("Máximo por venta", maxSale, it, "veces en una venta") { v -> maxSale = v } })
            preview?.let { pv ->
                val ex = AppTheme.extra
                Text(pv.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (pv.belowCost) ex.warnSoft else ex.okSoft)
                    .padding(horizontal = 14.dp, vertical = 10.dp).testTag(if (pv.belowCost) "promo-aviso-costo" else "promo-aviso"),
                    color = if (pv.belowCost) ex.warn else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 19.sp)
            }
            error?.let { Text(it, color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.testTag("promo-error")) }
        }
        com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(14.dp), modifier = m) { Text("Cancelar", fontWeight = FontWeight.Bold) } }) { m ->
            // Formulario largo: Enter no guarda (Button, no EnterButton).
            Button(onClick = { if (preview?.belowCost == true && Promotions.problem(Promotions.clean(d)) == null) askCost = true else save() }, enabled = !saving,
                shape = RoundedCornerShape(14.dp), modifier = m.testTag("guardar-promo")) { Text("Guardar promoción", fontWeight = FontWeight.ExtraBold) }
        }
    }
    if (askCost) ConfirmDialog("¿Guardar debajo del costo?", "Con esta promoción vendes por debajo de lo que te cuesta. Puedes guardarla igual (por ejemplo, para salir de algo que se vence).",
        "Sí, guardar", onConfirm = { askCost = false; save() }, onDismiss = { askCost = false })
    when (picking) {
        "productos" -> ProductsPickDialog(products, productIds.toSet(), onDismiss = { picking = null }) { chosen -> productIds.clear(); productIds.addAll(chosen); picking = null }
        "combo" -> ProductPickerDialog(products, onPick = { p -> picking = null; val i = items.indexOfFirst { it.productId == p.id }; if (i >= 0) items[i] = items[i].copy(qty = items[i].qty + 1) else items.add(ComboItem(p.id)) },
            onDismiss = { picking = null }, title = "Agregar al combo")
        "categoria", "cupon-categoria" -> CategoryPick(categories.map { it.id to it.name }, categoryId, allowNone = picking == "cupon-categoria", onDismiss = { picking = null }) { categoryId = it; picking = null }
        "desde" -> DayPick("Desde", start, allowNone = false, onDismiss = { picking = null }) { start = it?.takeIf { d -> d != Promotions.today() }; picking = null }
        "hasta" -> DayPick("Hasta", end, allowNone = true, onDismiss = { picking = null }) { end = it; picking = null }
        "dias" -> DaysPick(days, onDismiss = { picking = null }) { days = it; picking = null }
    }
}

/** Un máximo: "Sin límite" o un número (se escribe en una ventana pequeña). */
@Composable
private fun LimitField(label: String, value: String, modifier: Modifier, unit: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SelectField(label, value.ifBlank { "Sin límite" }, modifier, placeholder = value.isBlank()) { open = true }
    if (open) {
        var text by remember { mutableStateOf(value) }
        AdaptiveSheet(onDismiss = { open = false }, width = 420.dp, maxHeight = 360.dp) { phone ->
            SheetTitle(label, { open = false })
            TextInput(text, { text = it.filter(Char::isDigit).take(5) }, "¿Cuántas $unit?", keyboard = KeyboardType.Number, placeholder = "Sin límite")
            com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = { onChange(""); open = false }, shape = RoundedCornerShape(14.dp), modifier = m) { Text("Sin límite", fontWeight = FontWeight.Bold) } }) { m ->
                EnterButton(onClick = { onChange(text.trimStart('0')); open = false }, shape = RoundedCornerShape(14.dp), modifier = m) { Text("Listo", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Dos campos lado a lado (también en el celular, como en la maqueta). */
@Composable
private fun Pair2(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) }
}

@Composable
private fun KindCard(kind: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(14.dp), modifier = modifier.heightIn(min = 70.dp).testTag("tipo-$kind"),
        color = if (on) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(Promotions.title(kind).let { if (kind == Promotions.COMBO) "Combo" else it }, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(Promotions.hint(kind), fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2)
        }
    }
}

@Composable
private fun SmallChoice(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(10.dp), modifier = Modifier.testTag(tag),
        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = if (on) null else BorderStroke(1.dp, AppTheme.extra.line),
    ) { Text(text, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, maxLines = 1) }
}

@Composable
private fun ProductsField(ids: List<Long>, byId: Map<Long, Product>, onClick: () -> Unit) {
    val names = ids.mapNotNull { byId[it]?.fullName }
    val shown = when (names.size) {
        0 -> "Elige los productos"
        1 -> names[0]
        2 -> "${names[0]} · y ${names[1]}"
        else -> "${names[0]} · y ${names.size - 1} más"
    }
    SelectField("Productos", shown, placeholder = names.isEmpty(), onClick = onClick)
}

@Composable
private fun ComboItems(items: MutableList<ComboItem>, byId: Map<Long, Product>, sym: String, onAdd: () -> Unit) {
    AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
        Text("Productos del combo", fontSize = 12.sp, color = AppTheme.extra.muted)
        items.forEachIndexed { i, it ->
            val p = byId[it.productId]
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p?.fullName ?: "Producto borrado", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Money.format((p?.price ?: 0) * it.qty, sym), fontSize = 12.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { if (it.qty > 1) items[i] = it.copy(qty = it.qty - 1) else items.removeAt(i) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(34.dp)) { Text("−", fontSize = 18.sp) }
                Text("${it.qty}", fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp), textAlign = TextAlign.Center)
                TextButton(onClick = { items[i] = it.copy(qty = it.qty + 1) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(34.dp)) { Text("+", fontSize = 18.sp) }
            }
        }
        TextButton(onClick = onAdd, contentPadding = PaddingValues(0.dp), modifier = Modifier.testTag("combo-agregar")) { Text("+ Agregar producto", fontWeight = FontWeight.Bold) }
    }
}

/** Elegir varios productos (con buscador): "Listo (2)". */
@Composable
private fun ProductsPickDialog(products: List<Product>, selected: Set<Long>, onDismiss: () -> Unit, onDone: (List<Long>) -> Unit) {
    var q by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<Long>().also { it.addAll(selected) } }
    PickerDialog("Productos de la promoción", onDismiss) {
        SearchBox(q, { q = it }, "Buscar por nombre o código", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        val list = products.filter { it.matches(q) }
        TouchLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            items(list, key = { it.id }) { p ->
                val on = p.id in chosen
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { if (on) chosen.remove(p.id) else chosen.add(p.id) }.padding(4.dp).testTag("elegir-${p.id}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on, { if (on) chosen.remove(p.id) else chosen.add(p.id) })
                    ProductImage(p.imagePath, p.name, Modifier.size(40.dp), textSize = 13)
                    Spacer(Modifier.width(10.dp))
                    Text(p.fullName, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            EnterButton(onClick = { onDone(chosen.toList()) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("productos-listo")) { Text("Listo (${chosen.size})", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun CategoryPick(cats: List<Pair<Long, String>>, selected: Long?, allowNone: Boolean, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    AdaptiveSheet(onDismiss = onDismiss, width = 440.dp, maxHeight = 560.dp) { _ ->
        SheetTitle(if (allowNone) "¿Para qué?" else "Categoría", onDismiss)
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState())) {
            if (allowNone) PickRow("Toda la venta", selected == null) { onPick(null) }
            cats.forEach { (id, n) -> PickRow(n, selected == id) { onPick(id) } }
            if (cats.isEmpty()) Text("No hay categorías: créalas en Catálogo → Categorías.", color = AppTheme.extra.muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PickRow(text: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp).testTag("elegir-$text"), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.primary else Color.Unspecified)
        if (on) Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
}

/** Elegir un día en el calendario, con los atajos de siempre (Hoy, En 7 días, Fin de mes, 31 dic) y, si se puede, "Sin fecha". */
@Composable
private fun DayPick(title: String, current: LocalDate?, allowNone: Boolean, onDismiss: () -> Unit, onPick: (LocalDate?) -> Unit) {
    val today = Promotions.today()
    val monthEnd = LocalDate(today.year, today.monthNumber, 1).plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
    val chips = listOfNotNull(
        if (!allowNone) "Hoy" to today else null,
        "En 7 días" to today.plus(DatePeriod(days = 7)),
        "Fin de mes" to monthEnd,
        "31 dic" to LocalDate(if (today.monthNumber == 12 && today.dayOfMonth == 31) today.year + 1 else today.year, 12, 31),
    )
    com.vitrinapos.ui.components.DatePickerDialog(title, current, onDismiss, future = true, min = today, chips = chips,
        noneLabel = if (allowNone) "Sin fecha" else null, onNone = { onPick(null) }) { onPick(it) }
}

/** Los días de la semana (L M X J V S D) o todos. */
@Composable
private fun DaysPick(current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var days by remember { mutableStateOf(if (Promotions.allDays(current)) Promotions.ALL_DAYS else current) }
    AdaptiveSheet(onDismiss = onDismiss, width = 480.dp, maxHeight = 420.dp) { phone ->
        SheetTitle("¿Qué días?", onDismiss, subtitle = Promotions.daysText(days))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (0..6).forEach { i ->
                val on = days and (1 shl i) != 0
                Surface(onClick = { days = days xor (1 shl i) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(46.dp).testTag("dia-$i"),
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    border = if (on) null else BorderStroke(1.dp, AppTheme.extra.line)) {
                    Box(contentAlignment = Alignment.Center) { Text(Promotions.dayLetter(i), fontWeight = FontWeight.ExtraBold, color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
        com.vitrinapos.ui.components.SheetButtons(phone, secondary = { m -> OutlinedButton(onClick = { days = Promotions.ALL_DAYS }, shape = RoundedCornerShape(14.dp), modifier = m) { Text("Todos", fontWeight = FontWeight.Bold) } }) { m ->
            EnterButton(onClick = { onPick(if (days == Promotions.ALL_DAYS) 0 else days) }, enabled = days != 0, shape = RoundedCornerShape(14.dp), modifier = m.testTag("dias-listo")) { Text("Listo", fontWeight = FontWeight.Bold) }
        }
    }
}

// ================= En la caja =================

/** Debajo de la línea del carrito: "🏷️ Lleva 3, paga 2 · −RD$45.00", "🥪 Combo desayuno" o, en gris, la que hoy no vale. */
@Composable
fun PromoLineNote(app: AppState, index: Int) {
    app.promoCart.observe()
    val r = app.promoCart.result
    val sym = app.settings.currencySymbol
    val on = r.on(index)
    val green = MaterialTheme.colorScheme.primary
    on.forEach { a ->
        val cut = a.cuts[index] ?: 0
        val text = when (a.promo.kind) {
            Promotions.COMBO -> "🥪 ${Promotions.label(a.promo.d)}" +
                if (index == a.cuts.keys.max()) " · ${Money.format(a.paid, sym)} (antes ${Money.plain(a.before)})" else ""
            Promotions.COUPON -> "🎟️ ${Promotions.label(a.promo.d)} · −${Money.format(cut, sym)}"
            else -> "🏷️ ${Promotions.label(a.promo.d)} · −${Money.format(cut, sym)}"
        }
        Text(text, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = green, maxLines = 3, modifier = Modifier.testTag("promo-linea-$index"))
    }
    if (on.isEmpty()) r.notToday[index]?.let { Text(it, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Encima de los totales: el aviso "💡 Le falta 1 Malta…" y el cupón ("Escribe o escanea el cupón…"). */
@Composable
fun PromoCartBlock(app: AppState, r: Promotions.Result, any: Boolean) {
    val pc = app.promoCart
    // Lo calculado llega como parámetro (se lee en la pantalla que lo llama): así se vuelve a dibujar con el carrito.
    val show = any && app.cart.isNotEmpty()
    val ex = AppTheme.extra
    if (show) r.hints.take(2).forEach { h ->
        Text(h, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("promo-aviso-falta"),
            color = ex.warn, fontSize = 13.5.sp, lineHeight = 18.sp)
    }
    if (show && pc.anyCoupon) CouponField(app, r.coupon)
}

@Composable
private fun CouponField(app: AppState, st: Promotions.CouponState?) {
    val pc = app.promoCart
    var text by remember { mutableStateOf(pc.coupon) }
    LaunchedEffect(pc.coupon) { if (pc.coupon.isEmpty()) text = "" }
    // Un código que existe se aplica solo (también al escanearlo).
    LaunchedEffect(text) {
        val c = Promotions.cleanCode(text)
        if (c.isNotEmpty() && pc.promos.any { it.kind == Promotions.COUPON && it.d.code.equals(c, ignoreCase = true) }) pc.coupon = c
    }
    TextInput(text, { text = it.take(24); if (it.isBlank()) pc.coupon = "" }, "Cupón", Modifier.fillMaxWidth().testTag("cupon"), placeholder = "Escribe o escanea el cupón…",
        error = st?.problem, hint = st?.takeIf { it.problem == null }?.let { "🎟️ ${it.code}: −${Money.format(it.saved, app.settings.currencySymbol)}" }, hintColor = MaterialTheme.colorScheme.primary,
        trailing = {
            if (pc.coupon.isNotEmpty()) IconButton(onClick = { pc.coupon = ""; text = "" }) { Icon(Icons.Rounded.Close, "Quitar el cupón") }
            else if (text.isNotBlank()) TextButton(onClick = { pc.coupon = Promotions.cleanCode(text) }) { Text("Aplicar") }
        })
}

/** Debajo del total: "Ahorró RD$110.00 en promociones". */
@Composable
fun PromoSaved(app: AppState, saved: Long) {
    if (saved > 0 && app.cart.isNotEmpty()) Text("Ahorró ${Money.format(saved, app.settings.currencySymbol)} en promociones", Modifier.fillMaxWidth().testTag("promo-ahorro"), textAlign = TextAlign.End,
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
}
