package com.vitrinapos.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.sellPrice
import com.vitrinapos.data.Money
import com.vitrinapos.data.Scale
import com.vitrinapos.data.Sheets
import com.vitrinapos.db.Product
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= Báscula: etiquetas de peso variable =================

/** Los avisos de la caja al escanear una etiqueta: la misma dos veces, o una que no cuadra. */
@Composable
fun ScaleDialogs() {
    val app = LocalAppState.current
    WeighDialog()
    app.scaleDup?.let { line ->
        val unit = app.repo.products.value.firstOrNull { it.id == line.productId }?.unit ?: "lb"
        AlertDialog(
            onDismissRequest = { app.scaleDup = null },
            title = { Text("Esta etiqueta ya se escaneó") },
            text = { Text("${line.name.substringBefore(" · ")} · ${Scale.fmt3(line.units)} $unit ya está en esta venta. ¿Es otro paquete igual?") },
            confirmButton = { Button(onClick = { app.scaleDup = null; app.addScaleLine(line, again = true) }, shape = RoundedCornerShape(12.dp)) { Text("Sí, es otro") } },
            dismissButton = { TextButton(onClick = { app.scaleDup = null }) { Text("No agregar") } },
        )
    }
    // Etiqueta de un producto que cuenta existencia y no tiene: lo mismo que con cualquier producto ("Vender sin existencias"),
    // explicado. El administrador puede permitirlo aquí mismo y la etiqueta entra.
    app.scaleNoStock?.let { line ->
        val scope = rememberSafeScope()
        val name = line.name.substringBefore(" · ")
        val prod = app.repo.products.value.firstOrNull { it.id == line.productId }
        val have = (prod?.stock ?: 0.0) - app.cart.filter { it.productId == line.productId }.sumOf { it.units }
        val unit = prod?.unit ?: "lb"
        val canAllow = app.sellerIsAdmin && app.can(com.vitrinapos.data.Permission.SETTINGS) && app.can(com.vitrinapos.data.Permission.SELL_NO_STOCK)
        AlertDialog(
            onDismissRequest = { app.scaleNoStock = null },
            title = { Text(if (have <= 0) "$name: no hay existencias" else "$name: solo quedan ${Scale.fmt3(have)} $unit") },
            text = { Text("La etiqueta dice ${Scale.fmt3(line.units)} $unit y Vitrina cuenta la existencia de este producto. " + app.noStockHelp()) },
            confirmButton = {
                if (canAllow) Button(onClick = {
                    app.scaleNoStock = null
                    scope.launch {
                        runCatching { app.repo.updateSettings { it.copy(adminNoStock = true) } }
                            .onSuccess { app.addScaleLine(line, again = true) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                    }
                }, shape = RoundedCornerShape(12.dp)) { Text("Permitir y agregar") }
                else Button(onClick = { app.scaleNoStock = null }, shape = RoundedCornerShape(12.dp)) { Text("Entendido") }
            },
            dismissButton = { if (canAllow) TextButton(onClick = { app.scaleNoStock = null }) { Text("Ahora no") } },
        )
    }
    app.scaleProblem?.let { msg ->
        AlertDialog(
            onDismissRequest = { app.scaleProblem = null },
            title = { Text("Etiqueta de báscula") },
            text = { Text(msg) },
            confirmButton = { Button(onClick = { app.scaleProblem = null }, shape = RoundedCornerShape(12.dp)) { Text("Entendido") } },
        )
    }
}

/** Línea del carrito que vino de una etiqueta: "2.350 lb × RD$ 67.00 · ⚖ etiqueta". */
fun scaleLineText(app: AppState, line: com.vitrinapos.data.CartLine): String {
    val p = app.repo.products.value.firstOrNull { it.id == line.productId }
    val unit = p?.unit ?: "lb"
    val sym = app.settingsNow.currencySymbol
    return if (line.packQty != 1.0) "${Scale.fmt3(line.units)} $unit · precio de la etiqueta · ⚖"
    else if (line.scale.startsWith("peso:")) "${Scale.fmt3(line.qty)} $unit × ${Money.plain(line.price)}/$unit"
    else "${Scale.fmt3(line.qty)} $unit × ${Money.format(line.price, sym)} · ⚖ etiqueta"
}

@Composable
internal fun Seg(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (key, label) ->
            val on = key == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .clickable { onSelect(key) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1) }
        }
    }
}

@Composable
internal fun Small(text: String) = Text(text, fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))

/** Productos que se venden por peso con código de báscula. */
private fun weighed(products: List<Product>) = products.filter { it.active == 1L && Scale.isWeight(it.unit) && it.scaleCode.isNotBlank() }
    .sortedBy { it.scaleCode.toIntOrNull() ?: Int.MAX_VALUE }


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScaleLabelsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val files = rememberFileExchange()
    var test by remember { mutableStateOf("") }
    val sentList by app.repo.scaleSent.collectAsState()
    val sent = remember(sentList) { sentList.associateBy { it.productId } }
    // Con la báscula conectada encendida, lo de etiquetas queda resumido (se abre con "Cambiar").
    var labelsOpen by remember { mutableStateOf(!s.liveScaleOn) }
    val scanner = rememberBarcodeScanner { test = it.trim() }

    fun save(change: (AppSettings) -> AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }
    val list = weighed(products)
    fun export() {
        val sym = s.currencySymbol
        val rows = listOf(listOf("Código de báscula", "Nombre", "Precio", "Unidad", "Días que dura", "Código de barras")) + list.map {
            listOf(it.scaleCode, it.name.take(40), String.format(java.util.Locale.US, "%.2f", it.price / 100.0), it.unit, if (it.shelfDays > 0) it.shelfDays.toString() else "", it.code)
        }
        files.saveAs("Productos para la báscula.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            { it.write(Sheets.writeXlsx(listOf("Báscula" to rows), numeric = setOf(2, 4), widths = listOf(16, 36, 12, 9, 13, 18))) }) { ok ->
            if (ok) app.toast("Exportados ${list.size} productos ($sym)")
        }
    }

    @Composable
    fun Settings() {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Leer etiquetas de báscula en la caja", fontWeight = FontWeight.Bold)
                    Text("Al escanear un código que empieza con estos números, Vitrina busca el producto por su código de báscula.", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Switch(s.scaleOn, { on -> save { it.copy(scaleOn = on) } })
            }
            Small("Empieza con")
            val pre = Scale.prefixes(s)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (20..29).map { it.toString() }.forEach { p ->
                    val on = p in pre
                    Box(
                        Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                            .clickable {
                                val next = if (on) pre - p else pre + p
                                if (next.isEmpty()) app.toast("Deja por lo menos uno") else save { it.copy(scalePrefixes = next.sorted().joinToString(",")) }
                            }.padding(horizontal = 12.dp, vertical = 5.dp),
                    ) { Text(p, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                }
            }
            Small("Trae por dentro")
            Seg(listOf(Scale.WEIGHT to "El peso", Scale.PRICE to "El precio total"), s.scaleMode, { m ->
                save { it.copy(scaleMode = m, scaleDecimals = if (m == Scale.PRICE) 2 else 3) }
            })
            Small("Código del producto")
            Seg(listOf("4" to "4 números", "5" to "5 números", "6" to "6 números"), s.scaleCodeLen.toString(), { v -> save { it.copy(scaleCodeLen = v.toInt()) } })
            if (s.scaleMode == Scale.WEIGHT) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Small("El peso viene en")
                        Seg(listOf("lb" to "Libras", "kg" to "Kilos"), s.scaleUnit, { v -> save { it.copy(scaleUnit = v) } })
                    }
                    Column(Modifier.weight(1f)) {
                        Small("Decimales del peso")
                        Seg(listOf("2" to "2", "3" to "3"), s.scaleDecimals.toString(), { v -> save { it.copy(scaleDecimals = v.toInt()) } })
                    }
                }
            } else {
                Small("Decimales del precio")
                Seg(listOf("0" to "Sin centavos", "2" to "Con centavos"), s.scaleDecimals.coerceAtMost(2).let { if (it == 2) "2" else "0" }, { v -> save { it.copy(scaleDecimals = v.toInt()) } })
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (s.scaleMode == Scale.WEIGHT) "Con el peso, Vitrina cobra con su propio precio: si la báscula tiene un precio viejo, se cobra el correcto."
                else "Con el precio, se cobra exactamente lo que dice la etiqueta (lo que vio el cliente). Las libras salen del precio de Vitrina para el inventario.",
                fontSize = 12.sp, color = AppTheme.extra.muted,
            )
        }
    }

    @Composable
    fun Tester() {
        AppCard {
            Text("Probar una etiqueta", fontWeight = FontWeight.Bold)
            Text("Escanea una etiqueta de tu báscula y te digo cómo la leo. ¿No sabes cómo la configuró el técnico? Aquí se ve si cuadra.", fontSize = 12.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(8.dp))
            TextInput(test, { test = it.filter(Char::isDigit).take(13) }, "Código escaneado", keyboard = KeyboardType.Number, placeholder = "2001234023504",
                trailing = scanner?.let { sc -> { TextButton(onClick = sc) { Text("Escanear") } } })
            if (test.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                val r = Scale.read(test, s.copy(scaleOn = true), products)
                val good = r is Scale.Read.Ok
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (good) AppTheme.extra.ok.copy(alpha = 0.12f) else MaterialTheme.colorScheme.errorContainer)
                        .padding(12.dp),
                ) {
                    when (r) {
                        is Scale.Read.Ok -> {
                            val u = r.product.unit
                            Text("✓ ${r.product.name} · ${Scale.fmt3(r.weight)} $u", fontWeight = FontWeight.Bold)
                            Text(
                                if (r.fromPrice) "Precio de la etiqueta: ${Money.format(r.amount, s.currencySymbol)}"
                                else "× ${Money.format(r.product.sellPrice, s.currencySymbol)} = ${Money.format(r.amount, s.currencySymbol)}",
                            )
                            Text("Prefijo ${test.take(2)} · producto ${r.item} · ${if (r.fromPrice) "precio" else "peso"} ${r.value}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        is Scale.Read.Bad -> {
                            Text("✕ " + r.message, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                            if (r.item.isNotEmpty()) Text("Ponle ese código al producto (Editar producto → Se vende por peso) o cambia el de la báscula.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                        Scale.Read.NotScale -> Text(
                            if (test.length != 13) "Las etiquetas de báscula tienen 13 números (este tiene ${test.length})."
                            else "Este código empieza con ${test.take(2)}: no es uno de los marcados en \"Empieza con\". Márcalo arriba si es de tu báscula.",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun ProductsCard() {
        AppCard {
            Text("Productos que se venden por peso", fontWeight = FontWeight.Bold)
            Text("Lo que tu báscula debe tener, con el mismo código y precio.", fontSize = 12.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(6.dp))
            if (list.isEmpty()) Text("Todavía no hay. En un producto, elige la unidad libra, kilo u onza y ponle su código de báscula.", fontSize = 13.sp, color = AppTheme.extra.muted)
            list.take(60).forEachIndexed { i, p ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { app.open(com.vitrinapos.Screen.ProductForm(p.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.scaleCode, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.width(64.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, maxLines = 1)
                        Text("${Money.format(p.sellPrice, s.currencySymbol)} / ${p.unit}" + if (p.shelfDays > 0) " · dura ${p.shelfDays} días" else "", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    val st = com.vitrinapos.data.ScaleSend.status(p, sent[p.id])
                    if (sent.isNotEmpty() && st == com.vitrinapos.data.ScaleSend.Status.NEW) Pill("Nuevo", AppTheme.extra.warn, AppTheme.extra.warn.copy(alpha = 0.14f))
                    else if (st == com.vitrinapos.data.ScaleSend.Status.PRICE) Pill("Precio cambió", AppTheme.extra.warn, AppTheme.extra.warn.copy(alpha = 0.14f))
                }
            }
            if (list.size > 60) Text("+ ${list.size - 60} más (todos van en el archivo)", fontSize = 13.sp, color = AppTheme.extra.muted)
            Spacer(Modifier.height(10.dp))
            Button(onClick = { app.open(com.vitrinapos.Screen.ScaleSend) }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) {
                Text("Enviar productos a la báscula ›", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { export() }, enabled = list.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(44.dp), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.FileDownload, null); Spacer(Modifier.width(6.dp)); Text("Exportar la lista a Excel")
            }
            Spacer(Modifier.height(6.dp))
            Text("Para la báscula Merkato MK-LPS1, Vitrina los manda directo por la red (con su IP) o prepara el archivo de MKPLU. Para otras básculas, usa el Excel o cópialo a mano. Si cambias un precio, aquí sale \"Precio cambió\".",
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }

    /** Etiquetas resumidas: "Activo · empieza con 20, 21 · trae el peso · código de 5 números" y "Cambiar". */
    @Composable
    fun LabelsSummary() {
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Leer etiquetas de báscula", fontWeight = FontWeight.Bold)
                    Text(
                        if (s.scaleOn) "Activo · empieza con ${Scale.prefixes(s).joinToString(", ")} · trae ${if (s.scaleMode == Scale.PRICE) "el precio" else "el peso"} · código de ${s.scaleCodeLen} números"
                        else "Apagado · para básculas que imprimen etiqueta con código de barras",
                        fontSize = 12.sp, color = AppTheme.extra.muted,
                    )
                }
                Switch(s.scaleOn, { on -> save { it.copy(scaleOn = on) } })
            }
            TextButton(onClick = { labelsOpen = true }, contentPadding = PaddingValues(0.dp)) { Text("Cambiar ajustes de etiquetas ›", fontWeight = FontWeight.Bold) }
        }
    }

    @Composable
    fun Labels() { if (labelsOpen) { Settings(); Tester() } else LabelsSummary() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Báscula", subtitle = "Etiquetas de báscula y báscula conectada a la caja", onBack = { app.back() })
        BoxWithConstraints(Modifier.weight(1f)) {
            if (maxWidth >= 900.dp) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(1.25f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        LiveScaleSummaryCard()
                        if (labelsOpen) Labels()
                        ScaleIpCard()
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!labelsOpen) LabelsSummary()
                        ProductsCard()
                    }
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { LiveScaleSummaryCard(); Labels(); ScaleIpCard(); ProductsCard() }
                }
            }
        }
    }
}

/**
 * En el producto: "Se vende por peso". Precio por libra o kilo, tara del envase, peso mínimo para vender, si sale en
 * "Pesables" (la fila de Vender) y, para las etiquetas de báscula, su código y los días que dura.
 */
@Composable
fun ProductScaleSection(
    unit: String, onUnit: (String) -> Unit,
    scaleCode: String, onScaleCode: (String) -> Unit,
    days: String, onDays: (String) -> Unit,
    otherProducts: List<Product>, price: Long?,
    weigh: com.vitrinapos.data.WeighInfo = com.vitrinapos.data.WeighInfo(), onWeigh: (com.vitrinapos.data.WeighInfo) -> Unit = {},
) {
    val app = LocalAppState.current
    val s = app.settings
    val byWeight = Scale.isWeight(unit)
    val u = Scale.norm(unit)
    val taken = scaleCode.toIntOrNull()?.let { n -> otherProducts.firstOrNull { it.active == 1L && it.scaleCode.toIntOrNull() == n } }
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Se vende por peso", fontWeight = FontWeight.ExtraBold)
                Text("El precio es por libra o por kilo", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(byWeight, { on ->
                if (on) {
                    onUnit(if (Scale.isWeight(unit)) Scale.norm(unit) else s.liveScaleUnit.takeIf { s.liveScaleOn } ?: s.scaleUnit)
                    if (scaleCode.isBlank()) onScaleCode(Scale.nextCode(otherProducts, s.scaleCodeLen))
                    onWeigh(weigh.copy(quick = true))
                } else { onUnit("und"); onScaleCode("") }
            })
        }
    }
    if (!byWeight) return
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        @Composable
        fun RowLine(label: String, last: Boolean = false, control: @Composable () -> Unit) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f)); Spacer(Modifier.width(8.dp)); control()
            }
            if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
        }
        RowLine("Precio por") { InlinePick(u, listOf("lb", "kg", "oz"), { when (it) { "kg" -> "Kilo"; "oz" -> "Onza"; else -> "Libra" } }, onUnit) }
        RowLine("Precio") {
            Text(if (price != null && price > 0) "${Money.format(price, s.currencySymbol)} / $u" else "Escríbelo arriba", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
                color = if (price != null && price > 0) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted)
        }
        RowLine("Tara del envase") { InlineNumber(weigh.tare, { onWeigh(weigh.copy(tare = it)) }, u) }
        RowLine("Peso mínimo para vender") { InlineNumber(weigh.min, { onWeigh(weigh.copy(min = it)) }, u) }
        RowLine("Mostrar en \"Pesables\"") { Switch(weigh.quick, { onWeigh(weigh.copy(quick = it)) }) }
        RowLine("Número en la báscula (PLU y tecla)") {
            InlineDigits(scaleCode, { onScaleCode(it.filter(Char::isDigit).take(6)) }, "Opcional")
        }
        RowLine("Días que dura (etiqueta)", last = true) { InlineDigits(days, { onDays(it.filter(Char::isDigit).take(3)) }, "—") }
    }
    taken?.let { Text("El número ${scaleCode.trimStart('0').ifEmpty { scaleCode }} ya lo tiene ${it.name}", fontSize = 12.sp, color = AppTheme.extra.danger) }
    val other = if (u == "kg") "libras" else "kilos"
    val mine = when (u) { "kg" -> "kilos"; "oz" -> "onzas"; else -> "libras" }
    Text("Si la báscula pesa en $other, la caja lo convierte sola a $mine.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
    // Con la báscula de etiquetas puesta (IP o etiquetas encendidas): lo que hay que hacer después de guardar.
    if (s.scaleOn || com.vitrinapos.data.ScaleSend.hasIp(s)) {
        val (fg, bg) = com.vitrinapos.ui.components.infoColors()
        Text("Al guardar, envíalo a la báscula desde Inventario → Báscula.", fontSize = 12.5.sp, color = fg,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

/** Un número corto que se escribe en el sitio (código de báscula, días). */
@Composable
private fun InlineDigits(value: String, onChange: (String) -> Unit, placeholder: String) {
    androidx.compose.foundation.text.BasicTextField(
        value, onChange, singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = androidx.compose.ui.text.TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End,
            color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.width(92.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterEnd) {
                if (value.isEmpty()) Text(placeholder, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = AppTheme.extra.muted)
                inner()
            }
        },
    )
}
