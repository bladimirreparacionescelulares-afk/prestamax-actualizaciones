@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EnvaseLinkIn
import com.vitrinapos.data.EnvaseQty
import com.vitrinapos.data.Envases
import com.vitrinapos.data.Money
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.Permission
import com.vitrinapos.data.adjustEnvases
import com.vitrinapos.data.envaseLinks
import com.vitrinapos.data.envaseLinksOf
import com.vitrinapos.data.envaseMovesOk
import com.vitrinapos.data.envaseSummary
import com.vitrinapos.data.envaseTruck
import com.vitrinapos.data.envaseTypes
import com.vitrinapos.data.envasesOfClient
import com.vitrinapos.data.envasesVersion
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.returnEnvases
import com.vitrinapos.data.saveEnvaseType
import com.vitrinapos.data.setProductEnvases
import com.vitrinapos.db.EnvaseLink
import com.vitrinapos.db.EnvaseType
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Envases retornables (74): la pantalla Envases (debajo de Proveedores), lo de la caja (las líneas del depósito, "¿Trajo
// envases?" y "Devolver envases") y "Lleva envase" en la ficha del producto.

/** Para las capturas de la guía: el camión ya escrito y "Devolver envases" abierta. */
object EnvasePreview {
    var given = ""
    var received = ""
    var returnOpen = false
    fun reset() { given = ""; received = ""; returnOpen = false }
}

/** Los tipos de envase y qué envase lleva cada producto (para la caja y la ficha del producto). */
class EnvaseCatalog(val types: List<EnvaseType>, val links: List<EnvaseLink>) {
    val byId: Map<Long, EnvaseType> = types.associateBy { it.id }
    val active: List<EnvaseType> = types.filter { it.active == 1L }
}

/** Se vuelve a leer cada vez que cambian los envases (aquí o en otro equipo). */
@Composable
fun rememberEnvaseCatalog(): EnvaseCatalog {
    val app = LocalAppState.current
    val flow = remember(app.repo) { app.repo.envasesVersion() }
    val version by flow.collectAsState(-1L)
    val cat by produceState(EnvaseCatalog(emptyList(), emptyList()), version) {
        value = withContext(app.platform.io) { EnvaseCatalog(app.repo.envaseTypes(), app.repo.envaseLinks()) }
    }
    return cat
}

/** La presentación de una línea del carrito ("Caja"), si es una (no las ofertas "3 por 5"). */
private fun AppState.packOf(line: CartLine): String? {
    if (line.packQty <= 1.0) return null
    val p = line.productId?.let { id -> repo.products.value.firstOrNull { it.id == id } } ?: return null
    return Packs.forLine(p, line.name)?.takeIf { !it.deal }?.name
}

/** Los envases de cada línea del carrito, en el mismo orden (vacío si no lleva). */
fun AppState.cartEnvaseLines(cat: EnvaseCatalog): List<List<Pair<EnvaseType, Int>>> =
    if (cat.links.isEmpty()) cart.map { emptyList() } else cart.map { Envases.forLine(it, packOf(it), cat.links, cat.byId) }

/** Los envases de toda la venta: los que salen con los productos y los que trajo el cliente. */
fun AppState.cartEnvases(cat: EnvaseCatalog): List<EnvaseQty> = Envases.forSale(cartEnvaseLines(cat), cartEnvBack, cat.byId)

/** "cascos", "botellas" o "envases" (para "48 cascos nuevos"). */
private fun unitWord(name: String): String = when (name.trim().substringBefore(' ').lowercase()) {
    "casco", "cascos" -> "cascos"
    "botella", "botellas" -> "botellas"
    "caja", "cajas", "huacal", "huacales" -> "cajas"
    else -> "envases"
}

private fun EnvaseType.label() = (if (emoji.isNotBlank()) "$emoji " else "") + name

// ---------------- En la caja ----------------

/** Debajo de un producto con envase: "↳ Envase Presidente 650 ml (depósito)" con su cantidad y su monto. */
@Composable
fun EnvaseChildRows(envs: List<Pair<EnvaseType, Int>>, sym: String, hint: Boolean) {
    envs.forEachIndexed { i, (t, q) ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 8.dp, vertical = 7.dp).testTag("envase-linea"),
            verticalAlignment = Alignment.Top,
        ) {
            Text(q.toString(), fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, fontSize = 14.sp, modifier = Modifier.width(34.dp))
            Column(Modifier.weight(1f)) {
                Text("↳ " + Envases.childLabel(t.name), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (hint && i == 0) Text("Se agrega solo con el producto", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text(Money.plain(q * t.deposit), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

/** La línea verde "El cliente trajo envases" (en negativo). */
@Composable
fun EnvaseBroughtRow(items: List<EnvaseQty>, cat: EnvaseCatalog, sym: String) {
    val n = items.sumOf { it.back }
    if (n <= 0) return
    val ex = AppTheme.extra
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ex.okSoft).padding(horizontal = 8.dp, vertical = 8.dp).testTag("envase-trajo"),
        verticalAlignment = Alignment.Top,
    ) {
        Text("−$n", fontWeight = FontWeight.Bold, color = ex.muted, fontSize = 14.sp, modifier = Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            Text("El cliente trajo envases", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(Envases.broughtText(items.filter { it.back > 0 }.map { (cat.byId[it.envaseId]?.name ?: "envases") to it.back }), fontSize = 12.sp, color = ex.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("−" + Money.plain(items.sumOf { it.back * it.deposit }), fontWeight = FontWeight.Bold, color = ex.ok, fontSize = 14.sp)
    }
}

/** Debajo del total de la venta: el depósito de los envases y lo que se cobra en total. */
@Composable
fun EnvaseTotalRows(saleTotal: Long, net: Long, sym: String) {
    if (net == 0L) return
    KeyValue(if (net > 0) "Depósito de envases (no es venta)" else "Envases que trajo (no es venta)", (if (net > 0) "+" else "−") + Money.format(kotlin.math.abs(net), sym),
        valueColor = if (net < 0) AppTheme.extra.ok else androidx.compose.ui.graphics.Color.Unspecified)
    KeyValue("Total a cobrar", Money.format(saleTotal + net, sym), strong = true, modifier = Modifier.testTag("envase-total"))
}

/** − cantidad + (como en la maqueta: botones redondos con borde y el número en grande). */
@Composable
private fun CountStepper(value: Int, onChange: (Int) -> Unit, tag: String, compact: Boolean = false) {
    val line = AppTheme.extra.line
    val primary = MaterialTheme.colorScheme.primary
    val bw = if (compact) 40.dp else 52.dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Box(
            Modifier.size(width = bw, height = 36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, line, RoundedCornerShape(18.dp))
                .clickable(enabled = value > 0, onClickLabel = "Menos") { onChange(value - 1) }.testTag("$tag-menos"),
            contentAlignment = Alignment.Center,
        ) { Text("−", color = primary, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        Text(value.toString(), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, modifier = Modifier.widthIn(min = 28.dp).testTag("$tag-n"),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Box(
            Modifier.size(width = bw, height = 36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, line, RoundedCornerShape(18.dp))
                .clickable(onClickLabel = "Más") { onChange(value + 1) }.testTag("$tag-mas"),
            contentAlignment = Alignment.Center,
        ) { Text("+", color = primary, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
    }
}

/** Las filas de envases con − y + (en "¿Trajo envases?" y en "Devolver envases"). */
@Composable
private fun EnvaseCounts(types: List<EnvaseType>, counts: Map<Long, Int>, sym: String, compact: Boolean = false, onChange: (Long, Int) -> Unit) {
    types.forEachIndexed { i, t ->
        if (i > 0) HorizontalDivider(color = AppTheme.extra.line)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.label(), fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Depósito ${Money.format(t.deposit, sym)}", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            Spacer(Modifier.width(6.dp))
            CountStepper(counts[t.id] ?: 0, { onChange(t.id, it.coerceAtLeast(0)) }, "envase-${t.id}", compact)
        }
    }
    HorizontalDivider(color = AppTheme.extra.line)
}

/** "¿Trajo envases?" en Cobrar: los que el cliente trae se descuentan de la venta (en verde). */
@Composable
fun TrajoEnvasesCard(app: AppState, cat: EnvaseCatalog) {
    if (cat.active.isEmpty()) return
    val sym = app.settings.currencySymbol
    AppCard(Modifier.testTag("trajo-envases")) {
        Text("¿Trajo envases?", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
        Text("Toca para descontar los que devuelve", fontSize = 13.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(4.dp))
        EnvaseCounts(cat.active, app.cartEnvBack, sym) { id, n -> if (n == 0) app.cartEnvBack.remove(id) else app.cartEnvBack[id] = n }
        Spacer(Modifier.height(10.dp))
        val (fg, bg) = creditBlue()
        Text(
            buildAnnotatedString {
                append("Si solo viene a devolver envases sin comprar: ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("\"Devolver envases\"") }
                append(" y le das el dinero de la caja.")
            },
            color = fg, fontSize = 13.5.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

/** "🍺 Devolver envases" (arriba en Vender): solo si el negocio tiene envases. */
@Composable
fun DevolverEnvasesButton(cat: EnvaseCatalog, modifier: Modifier = Modifier) {
    if (cat.active.isEmpty()) return
    var open by remember { mutableStateOf(EnvasePreview.returnOpen) }
    Surface(
        onClick = { open = true }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier.heightIn(min = 40.dp).testTag("devolver-envases"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("🍺 Devolver envases", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        }
    }
    if (open) ReturnEnvasesDialog(cat) { open = false }
}

/** "Devolver envases" sin comprar: se le da el depósito de la caja (queda como una devolución en la caja). */
@Composable
fun ReturnEnvasesDialog(cat: EnvaseCatalog, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val counts = remember { mutableStateMapOf<Long, Int>() }
    var client by remember { mutableStateOf(app.cartClient) }
    var pick by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val clients by app.repo.clients.collectAsState()
    val owed by produceState(emptyMap<Long, Int>(), client?.id) { value = client?.id?.let { id -> withContext(app.platform.io) { app.repo.envasesOfClient(id) } } ?: emptyMap() }
    val total = cat.active.sumOf { (counts[it.id] ?: 0) * it.deposit }
    fun give() {
        if (total <= 0 || busy) return
        busy = true
        scope.launch {
            runCatching {
                app.repo.returnEnvases(cat.active.mapNotNull { t -> (counts[t.id] ?: 0).takeIf { it > 0 }?.let { EnvaseQty(t.id, back = it, deposit = t.deposit) } }, client?.id, client?.name ?: "")
            }.onSuccess { app.toast("Le diste ${Money.format(it, sym)} de la caja"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🍺 Devolver envases") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState())) {
                Text("El cliente trae envases sin comprar: se le da el depósito de la caja.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextButton(onClick = { pick = true }, contentPadding = PaddingValues(0.dp)) { Text("Cliente: ${client?.name ?: "Consumidor final"} ▾") }
                if (owed.isNotEmpty()) Text("Tiene en la calle: " + owed.mapNotNull { (id, q) -> cat.byId[id]?.let { "$q ${it.name}" } }.joinToString(" · "),
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary)
                EnvaseCounts(cat.active, counts, sym, compact = true) { id, n -> counts[id] = n }
                Spacer(Modifier.height(10.dp))
                KeyValue("Le das de la caja", Money.format(total, sym), strong = true)
            }
        },
        confirmButton = { EnterButton(onClick = ::give, enabled = total > 0 && !busy, modifier = Modifier.testTag("devolver-dar")) { Text(if (total > 0) "Dar ${Money.format(total, sym)}" else "Dar el dinero") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (pick) ClientPickerDialog(clients, onPick = { client = it; pick = false }, onNew = { pick = false }, onDismiss = { pick = false })
}

// ---------------- La pantalla Envases ----------------

@Composable
private fun EnvKpi(label: String, value: String, sub: String?, modifier: Modifier, danger: Boolean = false) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line), modifier = modifier.testTag("kpi-$label")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(label, fontSize = 13.5.sp, color = AppTheme.extra.muted, maxLines = 2)
            Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, color = if (danger) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun EnvasesScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val cat = rememberEnvaseCatalog()
    val flow = remember(app.repo) { app.repo.envasesVersion() }
    val version by flow.collectAsState(-1L)
    val products by app.repo.products.collectAsState()
    val summary by produceState<Envases.Summary?>(null, version, products) { value = app.repo.envaseSummary() }
    val suppliers by app.repo.suppliers.collectAsState()
    var editing by remember { mutableStateOf<EnvaseType?>(null) }
    var adding by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(false) }
    val truckFocus = remember { FocusRequester() }
    val canTypes = app.can(Permission.CATALOG_EDIT) || app.can(Permission.SUPPLIERS)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Envases", subtitle = if (wide) "Control de cascos y botellas" else "Control de cascos", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
                if (wide && cat.types.isNotEmpty()) {
                    if (app.can(Permission.ADJUST_STOCK)) OutlinedButton(onClick = { adjust = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp).testTag("ajustar-conteo")) {
                        Text("Ajustar conteo", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    if (app.can(Permission.PURCHASES)) Button(onClick = { runCatching { truckFocus.requestFocus() } }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(48.dp).testTag("llego-camion")) {
                        Text("🚚 Llegó el camión", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
            Column(
                Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (cat.types.isEmpty()) {
                    AppCard {
                        Text("🍺 Envases con depósito", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        Text("Cascos, botellas y huacales que el cliente paga aparte y te devuelve. El depósito no es venta: no lleva ITBIS ni va en la factura; " +
                            "se cobra con la venta y se le devuelve cuando trae el envase.", fontSize = 13.5.sp, color = AppTheme.extra.muted)
                        Spacer(Modifier.height(10.dp))
                        if (canTypes) Button(onClick = { adding = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("envase-nuevo")) { Text("+ Agregar envase") }
                    }
                    return@Column
                }
                val s = summary
                val cards: List<@Composable (Modifier) -> Unit> = listOf(
                    { m -> EnvKpi("En la tienda (llenos y vacíos)", (s?.store ?: 0).fmtThousands(), null, m) },
                    { m -> EnvKpi("En la calle (clientes)", (s?.street ?: 0).fmtThousands(), s?.let { "${Money.whole(it.streetMoney, sym)} en depósitos" }, m) },
                    { m -> EnvKpi("Vacíos para devolver", (s?.empty ?: 0).fmtThousands(), s?.emptyCases, m) },
                    { m -> EnvKpi("Rotos o perdidos (mes)", (s?.lostQty ?: 0).toString(), s?.let { Money.whole(it.lostMoney, sym) }, m, danger = (s?.lostQty ?: 0) > 0) },
                )
                if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
                else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.chunked(2).forEach { row -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } } }
                }
                val table: @Composable (Modifier) -> Unit = { m ->
                    AppCard(m.testTag("envases-tabla"), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Por tipo de envase", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            if (wide && canTypes) TextButton(onClick = { adding = true }, modifier = Modifier.testTag("envase-nuevo")) { Text("+ Envase") }
                        }
                        // En el celular los botones van debajo del título (arriba no caben).
                        if (!wide) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (app.can(Permission.ADJUST_STOCK)) TextButton(onClick = { adjust = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Ajustar conteo") }
                            Spacer(Modifier.width(12.dp))
                            if (canTypes) TextButton(onClick = { adding = true }, modifier = Modifier.testTag("envase-nuevo")) { Text("+ Envase") }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text("Envase", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.weight(if (wide) 3.2f else 2.2f).padding(end = 8.dp))
                            Text("En calle", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                            Text("Vacíos", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                            if (wide) Text("Proveedor", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, modifier = Modifier.weight(2f))
                        }
                        HorizontalDivider(color = AppTheme.extra.line)
                        (s?.rows ?: emptyList()).sortedByDescending { it.street + it.empty }.forEach { r ->
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = canTypes) { editing = r.type }.padding(vertical = 12.dp).testTag("envase-fila-${r.type.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(r.type.label() + if (r.type.active == 0L) " (ya no se usa)" else "", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(if (wide) 3.2f else 2.2f).padding(end = 8.dp))
                                Text(r.street.toString(), fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Text(r.empty.toString(), fontSize = 15.sp, modifier = Modifier.weight(1f))
                                if (wide) Text(r.supplier.ifBlank { "—" }, fontSize = 14.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(2f))
                            }
                            HorizontalDivider(color = AppTheme.extra.line)
                        }
                    }
                }
                // El camión abre con el envase que más vacíos tiene para devolver.
                val truck: @Composable (Modifier) -> Unit = { m -> TruckCard(cat, suppliers, truckFocus, m, s?.rows?.filter { it.type.active == 1L }?.maxByOrNull { it.empty }?.type?.id) }
                if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
                    table(Modifier.weight(1.15f)); truck(Modifier.weight(1f))
                } else { table(Modifier.fillMaxWidth()); truck(Modifier.fillMaxWidth()) }
            }
        }
    }
    if (adding || editing != null) EnvaseTypeDialog(editing, suppliers) { adding = false; editing = null }
    if (adjust) AdjustEnvasesDialog(cat) { adjust = false }
}

private fun Long.fmtThousands(): String = "%,d".format(this)

/** Un número grande en un recuadro con su etiqueta ("Le doy vacíos  240 cascos · 10 cajas"). */
@Composable
private fun CountBox(label: String, value: String, onChange: (String) -> Unit, suffix: String, modifier: Modifier, focus: FocusRequester? = null, tag: String) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(label, fontSize = 13.sp, color = AppTheme.extra.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value, { t -> onChange(t.filter { it.isDigit() }.take(6)) }, singleLine = true,
                textStyle = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width((value.length.coerceAtLeast(1) * 12 + 4).dp).let { m -> if (focus != null) m.focusRequester(focus) else m }.testTag(tag),
                decorationBox = { inner -> Box { if (value.isEmpty()) Text("0", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = AppTheme.extra.muted); inner() } },
            )
            if (suffix.isNotBlank()) Text(" $suffix", fontSize = 18.sp, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/** "Cuando llega el camión": los vacíos que se le dan al proveedor y los llenos que trae; la diferencia va a su cuenta. */
@Composable
private fun TruckCard(cat: EnvaseCatalog, suppliers: List<com.vitrinapos.db.Supplier>, focus: FocusRequester, modifier: Modifier, first: Long? = null) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val types = cat.active
    var typeId by remember { mutableStateOf<Long?>(null) }
    val t = types.firstOrNull { it.id == typeId } ?: types.firstOrNull { it.id == first } ?: types.firstOrNull { it.supplierId != null } ?: types.firstOrNull() ?: return
    var given by remember(t.id) { mutableStateOf(EnvasePreview.given) }
    var received by remember(t.id) { mutableStateOf(EnvasePreview.received) }
    var supplierId by remember(t.id) { mutableStateOf(t.supplierId) }
    var busy by remember { mutableStateOf(false) }
    val g = given.toIntOrNull() ?: 0
    val r = received.toIntOrNull() ?: 0
    val diff = Envases.truckDiff(g, r, t.deposit)
    val word = unitWord(t.name)
    val nuevos = if (word == "cascos" || word == "envases") "nuevos" else "nuevas"
    val supplier = suppliers.firstOrNull { it.id == supplierId }
    AppCard(modifier.testTag("camion"), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Text("Cuando llega el camión", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text("Anota lo que le das al proveedor y lo que te trae", fontSize = 14.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(10.dp))
        if (types.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            types.forEach { x -> FlatFilterChip(selected = x.id == t.id, onClick = { typeId = x.id }, label = { Text(x.label(), fontSize = 13.sp) }, shape = RoundedCornerShape(10.dp)) }
        }
        if (t.supplierId == null || supplier == null) {
            Spacer(Modifier.height(6.dp))
            DropdownField("Proveedor", supplier, suppliers, { it.name }, { supplierId = it?.id }, noneLabel = "Sin proveedor")
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CountBox("Le doy vacíos", given, { given = it }, (if (g > 0) word else "") + Envases.casesText(g, t.perCase.toInt()).let { if (it.isNotBlank()) " · $it" else "" },
                Modifier.weight(1f), focus, "camion-doy")
            CountBox("Me trae llenos", received, { received = it }, Envases.casesText(r, t.perCase.toInt()).let { if (it.isNotBlank()) "· $it" else "" }, Modifier.weight(1f), tag = "camion-trae")
        }
        Spacer(Modifier.height(12.dp))
        val text = when {
            g == 0 && r == 0 -> null
            diff > 0 -> "Diferencia: ${r - g} $word $nuevos × ${Money.whole(t.deposit, sym)} = ${Money.whole(diff, sym)} de depósito que se suma a la factura del proveedor."
            diff < 0 -> "Diferencia: le das ${g - r} $word de más × ${Money.whole(t.deposit, sym)} = ${Money.whole(-diff, sym)} que bajan lo que le debes al proveedor (o quedan a tu favor)."
            else -> "Sin diferencia: la cuenta del proveedor no cambia."
        }
        if (text != null) Text(text, color = AppTheme.extra.ok, fontWeight = FontWeight.Bold, fontSize = 14.5.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 14.dp, vertical = 10.dp).testTag("camion-diferencia"))
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        runCatching { app.repo.envaseTruck(t.id, g, r, supplierId) }.onSuccess { pid ->
                            given = ""; received = ""
                            app.toast(if (pid > 0) "Entrega guardada: ${Money.whole(diff.coerceAtLeast(0), sym)} a la cuenta de ${supplier?.name ?: "el proveedor"}" else "Entrega guardada")
                        }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                        busy = false
                    }
                },
                enabled = (g > 0 || r > 0) && !busy && app.can(Permission.PURCHASES), shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp).testTag("camion-guardar"),
            ) { Text("Guardar entrega", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}

/** Nuevo envase o cambiarlo: nombre, emoji, depósito, cuántos van en una caja y el proveedor. */
@Composable
private fun EnvaseTypeDialog(type: EnvaseType?, suppliers: List<com.vitrinapos.db.Supplier>, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var name by remember { mutableStateOf(type?.name ?: "") }
    var emoji by remember { mutableStateOf(type?.emoji?.ifBlank { null } ?: Envases.emojis.first()) }
    var deposit by remember { mutableStateOf(type?.deposit) }
    var perCase by remember { mutableStateOf(type?.perCase?.takeIf { it > 0 }?.toDouble()) }
    var supplierId by remember { mutableStateOf(type?.supplierId) }
    var active by remember { mutableStateOf(type?.active != 0L) }
    var busy by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && (deposit ?: 0) > 0 && !busy
    fun save() {
        if (!ok) return
        busy = true
        scope.launch {
            runCatching { app.repo.saveEnvaseType(type?.id, name, emoji, deposit ?: 0, supplierId, (perCase ?: 0.0).toInt(), active) }
                .onSuccess { app.toast("Envase guardado"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (type == null) "Nuevo envase" else "Cambiar envase") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Envases.emojis.forEach { e -> FlatFilterChip(selected = emoji == e, onClick = { emoji = e }, label = { Text(e, fontSize = 18.sp) }, shape = RoundedCornerShape(10.dp)) }
                }
                TextInput(name, { name = it.take(60) }, "Nombre (Casco Presidente 650 ml)", modifier = Modifier.fillMaxWidth().testTag("envase-nombre"))
                MoneyInput(deposit, { deposit = it }, "Depósito de cada uno", modifier = Modifier.fillMaxWidth().testTag("envase-deposito"))
                QtyInput(perCase, { perCase = it }, "¿Cuántos van en una caja? (opcional)")
                DropdownField("Proveedor", suppliers.firstOrNull { it.id == supplierId }, suppliers, { it.name }, { supplierId = it?.id }, noneLabel = "Sin proveedor")
                if (type != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Se usa", fontWeight = FontWeight.Bold)
                        Text("Apagado ya no se cobra en la caja; lo que está en la calle se sigue contando.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(active, { active = it })
                }
            }
        },
        confirmButton = { EnterButton(onClick = ::save, enabled = ok, modifier = Modifier.testTag("envase-guardar")) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** "Ajustar conteo": cuántos vacíos hay (o cuántos están en la calle) y por qué cambió (roto, perdido o conteo). */
@Composable
private fun AdjustEnvasesDialog(cat: EnvaseCatalog, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var type by remember { mutableStateOf(cat.active.firstOrNull() ?: cat.types.firstOrNull()) }
    var target by remember { mutableStateOf(Envases.EMPTY) }
    var counted by remember { mutableStateOf<Double?>(null) }
    var reason by remember { mutableStateOf(Envases.BROKEN) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val bal by produceState(emptyMap<Long, Pair<Long, Long>>()) { value = withContext(app.platform.io) { Envases.balances(app.repo.envaseMovesOk()) } }
    val now0 = type?.let { bal[it.id] }?.let { if (target == Envases.EMPTY) it.first else it.second } ?: 0L
    val n = counted?.toInt()
    val ok = type != null && n != null && n >= 0 && n.toLong() != now0 && !busy && (n < now0 || reason == Envases.COUNT)
    fun save() {
        val t = type ?: return
        if (!ok) return
        busy = true
        scope.launch {
            runCatching { app.repo.adjustEnvases(t.id, target, n!!, reason, note) }.onSuccess { app.toast("Conteo guardado"); onDismiss() }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustar conteo") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DropdownField("Envase", type, cat.types, { it.label() }, { if (it != null) type = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlatFilterChip(selected = target == Envases.EMPTY, onClick = { target = Envases.EMPTY }, label = { Text("Vacíos en la tienda") }, shape = RoundedCornerShape(10.dp))
                    FlatFilterChip(selected = target == Envases.STREET, onClick = { target = Envases.STREET }, label = { Text("En la calle") }, shape = RoundedCornerShape(10.dp))
                }
                Text("El programa dice: $now0", fontSize = 13.sp, color = AppTheme.extra.muted)
                QtyInput(counted, { counted = it }, "Cuántos hay")
                Text("¿Por qué cambió?", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Envases.reasons.forEach { r -> FlatFilterChip(selected = reason == r, onClick = { reason = r }, label = { Text(Envases.reasonLabel(r)) }, shape = RoundedCornerShape(10.dp)) }
                }
                if (n != null && n > now0 && reason != Envases.COUNT) Text("Lo roto o perdido baja el conteo: para subirlo elige Conteo.", fontSize = 12.sp, color = AppTheme.extra.warn)
                TextInput(note, { note = it.take(200) }, "Nota (opcional)")
            }
        },
        confirmButton = { EnterButton(onClick = ::save, enabled = ok, modifier = Modifier.testTag("conteo-guardar")) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------------- En la ficha del producto ----------------

/** "Lleva envase" en la ficha del producto: el envase por unidad y, por cada presentación, lo que lleva además. */
class EnvaseFormState {
    var on by mutableStateOf(false)
    var envaseId by mutableStateOf<Long?>(null)
    var perUnit by mutableStateOf<Double?>(1.0)
    /** Presentación → (envase, cuántos). */
    val extra = mutableStateMapOf<String, Pair<Long, Double>>()
    var original: List<EnvaseLinkIn> = emptyList()

    fun load(links: List<EnvaseLink>) {
        original = links.map { EnvaseLinkIn(it.pack, it.envaseId, it.qty) }
        val unit = links.firstOrNull { it.pack.isEmpty() }
        on = links.isNotEmpty(); envaseId = unit?.envaseId; perUnit = unit?.qty ?: 1.0
        extra.clear(); links.filter { it.pack.isNotEmpty() }.forEach { extra[it.pack] = it.envaseId to it.qty }
    }

    fun links(packs: List<Pack>): List<EnvaseLinkIn> {
        if (!on) return emptyList()
        val names = packs.filter { !it.deal }.map { it.name.trim() }.toSet()
        return listOfNotNull(envaseId?.let { EnvaseLinkIn("", it, (perUnit ?: 1.0).coerceAtLeast(1.0)) }) +
            extra.filter { it.key in names }.map { (k, v) -> EnvaseLinkIn(k, v.first, v.second.coerceAtLeast(1.0)) }
    }

    /** Después de guardar el producto: si cambió lo que lleva, se guarda. */
    suspend fun saveIfChanged(app: AppState, productId: Long, packs: List<Pack>) {
        val now = links(packs)
        if (now.toSet() == original.toSet()) return
        runCatching { app.repo.setProductEnvases(productId, now) }.onSuccess { original = now }.onFailure { app.toast("Los envases no se guardaron: ${it.message}") }
    }
}

@Composable
fun rememberEnvaseForm(productId: Long?): EnvaseFormState {
    val app = LocalAppState.current
    val st = remember { EnvaseFormState() }
    androidx.compose.runtime.LaunchedEffect(productId) {
        if (productId != null) st.load(withContext(app.platform.io) { app.repo.envaseLinksOf(productId) })
    }
    return st
}

@Composable
fun ProductEnvaseSection(st: EnvaseFormState, packs: List<Pack>) {
    val app = LocalAppState.current
    val cat = rememberEnvaseCatalog()
    if (cat.active.isEmpty() && !st.on) return
    val sym = app.settings.currencySymbol
    AppCard(Modifier.testTag("producto-envase")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🍺 Lleva envase", fontWeight = FontWeight.Bold)
                Text("Al venderlo se cobra el depósito aparte (no es venta: sin ITBIS ni factura) y se devuelve cuando traiga el envase.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(st.on, { st.on = it; if (it && st.envaseId == null) st.envaseId = cat.active.firstOrNull()?.id }, modifier = Modifier.testTag("producto-envase-switch"))
        }
        if (st.on) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                DropdownField("Envase", cat.types.firstOrNull { it.id == st.envaseId }, cat.active, { it.label() + " · " + Money.format(it.deposit, sym) }, { st.envaseId = it?.id },
                    modifier = Modifier.weight(1.6f), noneLabel = "Solo en las presentaciones")
                QtyInput(st.perUnit, { st.perUnit = it }, "Por unidad", Modifier.weight(1f))
            }
            packs.filter { !it.deal && it.name.isNotBlank() }.forEach { k ->
                val cur = st.extra[k.name.trim()]
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    DropdownField("Además, cada ${k.label()} lleva", cat.types.firstOrNull { it.id == cur?.first }, cat.active, { it.label() },
                        { e -> if (e == null) st.extra.remove(k.name.trim()) else st.extra[k.name.trim()] = e.id to (cur?.second ?: 1.0) },
                        modifier = Modifier.weight(1.6f), noneLabel = "Nada más")
                    if (cur != null) QtyInput(cur.second, { q -> st.extra[k.name.trim()] = cur.first to (q ?: 1.0) }, "Cuántos", Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
            }
            st.envaseId?.let { cat.byId[it] }?.let { t ->
                Spacer(Modifier.height(6.dp))
                Text("Al vender 1 se cobran ${Money.format(Math.round((st.perUnit ?: 1.0) * t.deposit), sym)} de depósito.", fontSize = 12.sp, color = AppTheme.extra.ok)
            }
        }
    }
}
