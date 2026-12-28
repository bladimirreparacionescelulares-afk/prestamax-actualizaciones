package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftItem
import com.vitrinapos.data.GiftItems
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.pdf.GiftPdf
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberImage
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.gift.GiftTemplate
import com.vitrinapos.ui.gift.GiftTemplates
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Nuevo lote de tarjetas (2.8c) =================
// Tres bloques: qué regala (monto, servicio, paquete o uno o varios productos), cuántas y hasta cuándo, y el diseño.
// En la computadora la tarjeta y el resumen quedan fijos a la derecha; en el celular se llena por pasos.

private data class Kind(val key: String, val label: String, val hint: String, val icon: ImageVector)

private val kinds = listOf(
    Kind("amount", "Un monto", "Dinero para gastar", Icons.Rounded.Payments),
    Kind("service", "Un servicio", "Masaje, corte…", Icons.Rounded.Spa),
    Kind("package", "Un paquete", "Varias sesiones", Icons.Rounded.ConfirmationNumber),
    Kind("product", "Productos", "Uno o varios", Icons.Rounded.Inventory2),
)

private fun kindNoun(kind: String) = when (kind) { "package" -> "el paquete"; "service" -> "el servicio"; else -> "el producto" }

/** Nuevo lote (qué regala, cuántas, si se venden) o cambiar el diseño de uno. */
@Composable
fun GiftBatchFormScreen(id: Long?, from: Long? = null) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val products by app.repo.products.collectAsState()
    val editing = id != null

    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(if (app.sees(com.vitrinapos.data.Feature.SPA, s)) "service" else "product") }
    var amount by remember { mutableStateOf<Long?>(200_000) }
    var picked by remember { mutableStateOf<Long?>(null) }
    val items = remember { mutableStateListOf<GiftItem>() }
    var n by remember { mutableStateOf(20) }
    var months by remember { mutableStateOf(6) }
    var sold by remember { mutableStateOf(true) }
    var price by remember { mutableStateOf<Long?>(null) }
    var priceTouched by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf(if (Time.local(Time.now()).monthNumber >= 11) "nav" else if (app.sees(com.vitrinapos.data.Feature.SPA, s)) "zen" else "eleg") }
    var title by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var background by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf(1) }
    LaunchedEffect(id, from) {
        val b = (id ?: from)?.let { app.repo.giftBatch(it) } ?: return@LaunchedEffect
        name = b.name; template = b.template; title = b.title; message = b.message; background = b.background
        if (id == null) {
            // Otro lote igual: lo mismo que regala, el precio y la vigencia de antes.
            name = b.name + " (2)"
            if (b.kind == GiftCards.AMOUNT) { kind = "amount"; amount = b.amount } else {
                val first = b.productId?.let { app.repo.productById(it) }
                kind = when { first == null || first.isService != 1L -> "product"; first.sessions > 0 -> "package"; else -> "service" }
                if (kind == "product") { items.clear(); items.addAll(GiftItems.of(b)) } else picked = first?.id
            }
            n = b.qty.toInt(); sold = b.sold == 1L
            if (b.sold == 1L) { price = b.price; priceTouched = true }
            months = b.expiresAt?.let { e -> listOf(3, 6, 12).minByOrNull { m -> kotlin.math.abs(e - (b.createdAt + m * 30 * 86_400_000L)) } } ?: 0
        }
    }
    val t = GiftTemplates.of(template)
    val bg = rememberImage(app.repo.imageFile(background), 1000)
    val imagePicker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val stored = app.repo.importImage(temp, "g")
            temp.delete()
            if (stored != null) { background = stored; template = "custom" } else app.toast("No se pudo leer la imagen")
        }
    }

    // Lo elegido, con sus datos al día.
    val byId = remember(products) { products.associateBy { it.id } }
    val chosen = items.mapNotNull { i -> byId[i.productId]?.takeIf { it.active == 1L }?.let { it to i.qty } }
    val single = picked?.let { byId[it] }?.takeIf { it.active == 1L }
    val what = when {
        kind == "amount" -> Money.format(amount ?: 0, sym)
        kind == "product" && chosen.size == 1 && chosen[0].second == 1.0 -> chosen[0].first.fullName
        kind == "product" && chosen.isNotEmpty() -> GiftItems.describe(chosen.map { it.first.fullName to it.second })
        kind == "product" -> "Elige los productos"
        single != null -> single.fullName
        else -> "Elige ${kindNoun(kind)}"
    }
    // El precio sugerido: el monto, la suma de los productos o el precio del servicio. Si lo cambian a mano, se respeta.
    val suggested = when (kind) {
        "amount" -> amount ?: 0
        "product" -> chosen.sumOf { (p, q) -> (p.price * q).toLong() }
        else -> single?.price ?: 0
    }
    LaunchedEffect(suggested) { if (!priceTouched) price = suggested.takeIf { it > 0 } }
    val expires = if (months > 0) Time.addDays(Time.startOfDay(), months * 30) + 86_399_000L else null
    // Existencia: cada tarjeta, al canjearse, saca sus productos del inventario.
    val short = chosen.filter { (p, q) -> p.trackStock == 1L && p.isService != 1L && p.stock < q * n - 1e-9 }

    val okWhat = when (kind) { "amount" -> (amount ?: 0) > 0; "product" -> chosen.isNotEmpty(); else -> single != null }
    val okCount = n in 1..GiftCards.MAX_BATCH && (!sold || (price ?: 0) > 0)
    val missing = buildList {
        if (name.isBlank()) add("el nombre del lote")
        if (!editing) {
            if (!okWhat) add(if (kind == "amount") "el monto" else if (kind == "product") "los productos" else kindNoun(kind))
            if (n !in 1..GiftCards.MAX_BATCH) add("cuántas (1 a ${GiftCards.MAX_BATCH})")
            if (sold && (price ?: 0) <= 0) add("el precio de venta")
        }
    }
    val ok = !busy && missing.isEmpty()
    fun save() {
        if (busy || !ok) return
        busy = true
        scope.launch {
            runCatching {
                if (editing) { app.repo.updateGiftBatch(id!!, name, template, title.ifBlank { t.title }, message, background); id }
                else app.repo.createGiftBatch(
                    name, if (kind == "amount") GiftCards.AMOUNT else GiftCards.PRODUCT, amount ?: 0,
                    when (kind) { "amount" -> null; "product" -> chosen.firstOrNull()?.first?.id; else -> single?.id },
                    if (sold) price ?: 0 else 0, sold, n, expires, template, title.ifBlank { t.title }, message, background,
                    items = if (kind == "product") chosen.map { GiftItem(it.first.id, it.second) } else emptyList(),
                )
            }.onSuccess { newId -> app.toast(if (editing) "Lote guardado" else "Se crearon $n tarjetas"); app.back(); if (!editing) app.open(Screen.GiftBatchDetail(newId)) }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }

    if (picking) GiftPickerDialog(
        kind = kind, chosenIds = if (kind == "product") chosen.map { it.first.id }.toSet() else setOfNotNull(single?.id),
        onPick = { p ->
            if (kind == "product") {
                val i = items.indexOfFirst { it.productId == p.id }
                if (i >= 0) items.removeAt(i) else items.add(GiftItem(p.id, 1.0))
            } else { picked = p.id; picking = false }
        },
        onDismiss = { picking = false },
    )

    // ---------- Bloques ----------
    val nameField: @Composable () -> Unit = {
        TextInput(name, { name = it }, "Nombre del lote", Modifier.fillMaxWidth(), placeholder = "Navidad 2026")
    }
    val section1: @Composable (Boolean) -> Unit = { wide ->
        GiftSection(1, "¿Qué regala la tarjeta?") {
            nameField()
            Spacer(Modifier.height(12.dp))
            // Solo lo que el negocio puede regalar (la regla única): "Un paquete" con masajes; "Un servicio" si tiene servicios, con
            // el ejemplo de su negocio (un spa: masaje; un taller: cambio de pantalla).
            val spaOn = app.sees(com.vitrinapos.data.Feature.SPA, s)
            val hasServices = products.any { it.active == 1L && it.isService == 1L && it.sessions == 0L }
            val shownKinds = kinds.filter { k ->
                k.key == kind || when (k.key) {
                    "package" -> spaOn
                    "service" -> spaOn || hasServices
                    else -> true
                }
            }.map { k -> if (k.key == "service") k.copy(hint = com.vitrinapos.data.BusinessCopy.giftServiceExample(s), icon = if (spaOn) Icons.Rounded.Spa else Icons.Rounded.Sell) else k }
            val rows = if (wide) listOf(shownKinds) else shownKinds.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            KindCard(k, kind == k.key, Modifier.weight(1f)) {
                                if (kind != k.key) { kind = k.key; picked = null; items.clear(); priceTouched = false }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            when (kind) {
                "amount" -> MoneyInput(amount, { amount = it }, "Monto de la tarjeta")
                "product" -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        chosen.forEach { (p, q) ->
                            PickedRow(p, sym, qty = q, onQty = { v ->
                                val i = items.indexOfFirst { it.productId == p.id }
                                if (i >= 0) { if (v <= 0) items.removeAt(i) else items[i] = GiftItem(p.id, v) }
                            }, onRemove = { items.removeAll { it.productId == p.id } })
                        }
                        if (chosen.isEmpty()) EmptyPick("Elige los productos que regala la tarjeta", "Puedes poner uno o varios, cada uno con su cantidad.") { picking = true }
                        else OutlinedButton(onClick = { picking = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(46.dp)) {
                            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Agregar otro producto", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                else -> if (single != null) PickedRow(single, sym, onChange = { picking = true })
                    else EmptyPick("Elige ${kindNoun(kind)}", if (kind == "package") "Un servicio con sesiones (por ejemplo, 10 masajes)." else "Lo que recibe quien use la tarjeta.") { picking = true }
            }
            if (kind != "amount") {
                Spacer(Modifier.height(10.dp))
                InfoNote(when (kind) {
                    "product" -> "Al canjearla se entregan los productos: salen del inventario y quedan en el kárdex."
                    "package" -> "Al canjearla, el paquete queda en la ficha del cliente con sus sesiones."
                    else -> "Al canjearla queda registrado el servicio para el cliente."
                })
            }
        }
    }
    val section2: @Composable (Boolean) -> Unit = { wide ->
        GiftSection(2, "Cuántas y hasta cuándo") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stepper(n, { n = it.coerceIn(1, GiftCards.MAX_BATCH) })
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 20, 50, 100).forEach { v -> Chip("$v", n == v) { n = v } }
                }
            }
            Text("Vencen en", fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3 to "3 meses", 6 to "6 meses", 12 to "1 año", 0 to "No vence").forEach { (m, l) -> Chip(l, months == m) { months = m } }
            }
            Text("¿Se venden o se regalan?", fontSize = 12.5.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OptionCard("Se venden", "Se activan al cobrarlas en Vender", sold, Modifier.weight(1f)) { sold = true }
                OptionCard("Se regalan", "Promoción: salen activas, sin pagar", !sold, Modifier.weight(1f)) { sold = false }
            }
            if (sold) {
                Spacer(Modifier.height(10.dp))
                MoneyInput(price, { price = it; priceTouched = true }, "Precio de venta de cada una")
                if (priceTouched && suggested > 0 && price != suggested) Text("Precio normal: ${Money.format(suggested, sym)} · ",
                    fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
    val section3: @Composable () -> Unit = {
        GiftSection(3, "Diseño y mensaje") {
            Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GiftTemplates.all.forEach { tp ->
                    DesignThumb(tp, template == tp.id, if (tp.id == "custom") bg else null) {
                        if (tp.id == "custom" && bg == null) imagePicker.pickFromGallery() else template = tp.id
                    }
                }
            }
            if (template == "custom" && bg != null) TextButton(onClick = { imagePicker.pickFromGallery() }) { Text("Cambiar la imagen de fondo") }
            Spacer(Modifier.height(12.dp))
            if (editing) { nameField(); Spacer(Modifier.height(10.dp)) }
            TextInput(title, { title = it }, "Frase de arriba", Modifier.fillMaxWidth(), placeholder = t.title)
            Spacer(Modifier.height(10.dp))
            TextInput(message, { message = it }, "Mensaje de atrás (opcional)", Modifier.fillMaxWidth(), singleLine = false, minLines = 2, placeholder = "¡Feliz Navidad! Un momento para ti.")
            Text("Atrás de la tarjeta van el mensaje, las condiciones y la dirección del negocio.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
    val face: @Composable (Dp) -> Unit = { w ->
        GiftCardFace(t, title.ifBlank { t.title }, GiftItems.short(what), "${GiftCards.prefix(name.ifBlank { "Regalo" })}-7K3P-9QX2", expires, w, bg)
    }
    val summary: @Composable () -> Unit = {
        if (!editing) {
            SummaryRow("Tarjetas", "$n")
            SummaryRow("Regala", what)
            SummaryRow(if (sold) "Precio de cada una" else "Se regalan", if (sold) Money.format(price ?: 0, sym) else "Sin cobrar")
            SummaryRow("Vencen", expires?.let { Time.date(it) } ?: "No vencen")
            SummaryRow("Para imprimir", "${GiftPdf.pages(n)} ${if (GiftPdf.pages(n) == 1) "hoja" else "hojas"} (10 por hoja)")
            if (sold && (price ?: 0) > 0) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(AppTheme.extra.line))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Si se venden todas", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(Money.format((price ?: 0) * n, sym), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                }
            }
            short.forEach { (p, q) ->
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.Warning, null, tint = AppTheme.extra.warn, modifier = Modifier.size(16.dp).padding(top = 1.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Hay ${p.stock.fmtQty()} de ${p.fullName} y para $n tarjetas hacen falta ${(q * n).fmtQty()}.", fontSize = 12.5.sp, color = AppTheme.extra.warn)
                }
            }
        }
        if (missing.isNotEmpty()) Text("Falta: ${missing.joinToString(", ")}", fontSize = 12.5.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(top = 8.dp))
    }
    val createButton: @Composable (Modifier) -> Unit = { m ->
        Button(enabled = ok, onClick = ::save, modifier = m.height(52.dp), shape = RoundedCornerShape(14.dp)) {
            Text(if (busy) "Guardando…" else if (editing) "Guardar" else "Crear $n tarjetas", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize()) {
                ScreenHeader(if (editing) "Cambiar el diseño" else if (wide) "Nuevo lote de tarjetas" else "Nuevo lote", onBack = { if (!wide && !editing && step > 1) step-- else app.back() }) {
                    if (wide && !editing) StepPills(listOf("Qué regala" to okWhat, "Cuántas" to okCount, "Diseño" to name.isNotBlank()))
                    else if (!editing) Text("$step de 3", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 12.dp))
                }
                if (wide) {
                    Row(Modifier.weight(1f).fillMaxWidth().widthIn(max = 1400.dp).align(Alignment.CenterHorizontally).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (!editing) { section1(true); section2(true) }
                            section3()
                        }
                        Column(Modifier.width(420.dp).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                                Column(Modifier.padding(20.dp)) {
                                    var back by remember { mutableStateOf(false) }
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        if (back) GiftCardBack(t, message, expires, kind == "amount", 378.dp, GiftItems.contents(what)) else face(378.dp)
                                    }
                                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.Center) {
                                        Chip("Frente", !back, dark = true) { back = false }
                                        Spacer(Modifier.width(8.dp))
                                        Chip("Atrás", back, dark = true) { back = true }
                                    }
                                    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(AppTheme.extra.line))
                                    summary()
                                    Spacer(Modifier.height(14.dp))
                                    createButton(Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // La tarjeta en pequeño, con lo esencial.
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                face(170.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    if (!editing) {
                                        Text("$n tarjetas", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                        Text(if (sold) "${Money.format(price ?: 0, sym)} c/u" else "De regalo", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(expires?.let { "Vencen ${Time.date(it)}" } ?: "No vencen", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                                    } else Text(name, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        when {
                            editing -> section3()
                            step == 1 -> section1(false)
                            step == 2 -> section2(false)
                            else -> { section3(); Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) { Column(Modifier.padding(16.dp)) { summary() } } }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (editing || step == 3) createButton(Modifier.fillMaxWidth())
                            else {
                                Column(Modifier.weight(1f)) {
                                    Text("Paso $step de 3", fontSize = 12.sp, color = AppTheme.extra.muted)
                                    Text(if (step == 1) "Qué regala" else "Cuántas y hasta cuándo", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                }
                                Button(enabled = if (step == 1) okWhat && name.isNotBlank() else okCount, onClick = { step++ }, shape = RoundedCornerShape(14.dp), modifier = Modifier.height(50.dp)) {
                                    Text("Siguiente  →", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------- Piezas ----------

@Composable
private fun GiftSection(num: Int, title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 14.dp)) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text("$num", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 16.5.sp)
            }
            content()
        }
    }
}

@Composable
private fun StepPills(steps: List<Pair<String, Boolean>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(end = 12.dp)) {
        steps.forEachIndexed { i, (label, done) ->
            Surface(shape = RoundedCornerShape(50), color = if (done) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, if (done) MaterialTheme.colorScheme.primaryContainer else AppTheme.extra.line)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                        if (done) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(13.dp))
                        else Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (done) MaterialTheme.colorScheme.onPrimaryContainer else AppTheme.extra.muted)
                }
            }
        }
    }
}

@Composable
private fun KindCard(k: Kind, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp),
        color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) pc else AppTheme.extra.line)) {
        Column(Modifier.padding(12.dp)) {
            Icon(k.icon, null, tint = if (on) pc else AppTheme.extra.muted, modifier = Modifier.size(22.dp))
            Text(k.label, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp), maxLines = 1)
            Text(k.hint, fontSize = 11.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PickedRow(p: Product, sym: String, qty: Double? = null, onQty: ((Double) -> Unit)? = null, onRemove: (() -> Unit)? = null, onChange: (() -> Unit)? = null) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line)) {
        BoxWithConstraints {
            // En el celular la cantidad va en su propia línea, para que el nombre y la existencia se lean completos.
            val narrow = maxWidth < 480.dp && onQty != null
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProductImage(p.imagePath, p.name, Modifier.size(46.dp), RoundedCornerShape(10.dp), maxSide = 160, textSize = 15)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.fullName, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(Money.format(p.price, sym), stockText(p)).joinToString(" · "), fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1)
                    }
                    if (!narrow && onQty != null && qty != null) {
                        Stepper(qty.toInt(), { onQty(it.toDouble()) }, small = true)
                        Spacer(Modifier.width(4.dp))
                    }
                    onRemove?.let { IconButton(onClick = it) { Icon(Icons.Rounded.Close, "Quitar", tint = AppTheme.extra.muted) } }
                    onChange?.let { OutlinedButton(onClick = it, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Cambiar", fontWeight = FontWeight.Bold) } }
                }
                if (narrow && qty != null) Row(Modifier.fillMaxWidth().padding(start = 58.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Cantidad por tarjeta", fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
                    Stepper(qty.toInt(), { onQty!!(it.toDouble()) }, small = true)
                }
            }
        }
    }
}

private fun stockText(p: Product): String? = if (p.isService == 1L || p.trackStock != 1L) null else "Quedan ${p.stock.fmtQty()}"

@Composable
private fun EmptyPick(title: String, hint: String, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f), border = BorderStroke(1.5.dp, pc.copy(alpha = 0.5f))) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(pc), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.onPrimary) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, color = pc)
                Text(hint, fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

@Composable
private fun InfoNote(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)) {
        Text(text, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp))
    }
}

@Composable
private fun Stepper(value: Int, onChange: (Int) -> Unit, small: Boolean = false) {
    val h = if (small) 36.dp else 46.dp
    var text by remember(value) { mutableStateOf("$value") }
    Row(Modifier.height(h).clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (small) 32.dp else 42.dp).fillMaxHeight().clickable { onChange(value - 1) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Remove, "Menos", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(AppTheme.extra.line))
        androidx.compose.foundation.text.BasicTextField(
            text, { v -> text = v.filter(Char::isDigit).take(3); text.toIntOrNull()?.let(onChange) },
            Modifier.width(if (small) 36.dp else 56.dp),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = if (small) 15.sp else 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(AppTheme.extra.line))
        Box(Modifier.width(if (small) 32.dp else 42.dp).fillMaxHeight().clickable { onChange(value + 1) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Add, "Más", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, dark: Boolean = false, onClick: () -> Unit) {
    val bg = when { on && dark -> MaterialTheme.colorScheme.onSurface; on -> MaterialTheme.colorScheme.primaryContainer; else -> MaterialTheme.colorScheme.surface }
    val fg = when { on && dark -> MaterialTheme.colorScheme.surface; on -> MaterialTheme.colorScheme.onPrimaryContainer; else -> MaterialTheme.colorScheme.onSurface }
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = bg, border = BorderStroke(1.dp, if (on) bg else AppTheme.extra.line)) {
        Text(label, fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = fg, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

@Composable
private fun OptionCard(title: String, hint: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp),
        color = if (on) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) pc else AppTheme.extra.line)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(hint, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

@Composable
private fun SummaryRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(k, fontSize = 13.5.sp, color = AppTheme.extra.muted, modifier = Modifier.width(140.dp))
        Text(v, fontSize = 13.5.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DesignThumb(tp: GiftTemplate, on: Boolean, bg: ImageBitmap?, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    Column(Modifier.width(112.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(GiftTemplates.W / GiftTemplates.H).clip(RoundedCornerShape(10.dp))
            .then(if (on) Modifier.border(3.dp, pc, RoundedCornerShape(10.dp)) else Modifier.border(1.dp, AppTheme.extra.line, RoundedCornerShape(10.dp)))) {
            Canvas(Modifier.fillMaxSize()) { tp.draw(this, bg) }
            if (tp.id == "custom" && bg == null) Text("+ Tu fondo", Modifier.align(Alignment.Center), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Text(tp.name, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Atrás de la tarjeta (como sale impresa): el negocio, el mensaje, las condiciones y la dirección. */
@Composable
fun GiftCardBack(t: GiftTemplate, message: String, expires: Long?, amount: Boolean, width: Dp, contents: String? = null) {
    val s = LocalAppState.current.settings
    val k = width.value / GiftTemplates.W
    Surface(Modifier.width(width).aspectRatio(GiftTemplates.W / GiftTemplates.H), shape = RoundedCornerShape((12 * k).dp), color = Color.White, shadowElevation = (6 * k).dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height((6 * k).dp).background(if (t.id == "eleg" || t.id == "custom") Color(0xFF8F7434) else t.accent))
            Spacer(Modifier.height((16 * k).dp))
            Text(s.businessName, fontWeight = FontWeight.Bold, fontSize = (13 * k).sp, color = Color(0xFF17201D))
            if (message.isNotBlank()) Text(message, fontSize = (11.5f * k).sp, color = Color(0xFF17201D), textAlign = TextAlign.Center, maxLines = 2,
                modifier = Modifier.padding(horizontal = (20 * k).dp, vertical = (8 * k).dp))
            contents?.let { Text("Incluye: $it", fontSize = (10 * k).sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF17201D), textAlign = TextAlign.Center, maxLines = 2,
                modifier = Modifier.padding(horizontal = (20 * k).dp, vertical = (2 * k).dp)) }
            val terms = listOfNotNull(expires?.let { "Válida hasta el ${Time.date(it)}." }, "No se cambia por efectivo. Preséntela al usarla.",
                if (amount) "Si sobra saldo, queda para la próxima." else null).joinToString(" ")
            Text(terms, fontSize = (9.5f * k).sp, color = Color(0xFF6B7873), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = (24 * k).dp, vertical = (4 * k).dp))
            Spacer(Modifier.weight(1f))
            Text(listOf(s.address, s.phone).filter { it.isNotBlank() }.joinToString(" · "), fontSize = (9 * k).sp, color = Color(0xFF6B7873), maxLines = 1,
                modifier = Modifier.padding(bottom = (12 * k).dp))
        }
    }
}

// ---------- Buscador de productos, servicios y paquetes ----------

/** Lo que se puede poner en una tarjeta de este tipo. */
internal fun giftChoices(kind: String, products: List<Product>): List<Product> = products.filter { p ->
    p.active == 1L && when (kind) {
        "package" -> p.isService == 1L && p.sessions > 0
        "service" -> p.isService == 1L && p.sessions == 0L
        else -> p.isService != 1L
    }
}.sortedBy { it.fullName.lowercase() }

@Composable
private fun GiftPickerDialog(kind: String, chosenIds: Set<Long>, onPick: (Product) -> Unit, onDismiss: () -> Unit) {
    // En el celular, hoja de abajo encima de la barra de gestos y del teclado ("Listo" siempre a la vista); en la
    // computadora, ventana al centro.
    com.vitrinapos.ui.components.SheetDialog(
        onDismiss, centerWhenWide = true, wideWidth = 760.dp, corner = 22.dp, handle = false, scroll = false, spacing = 0.dp,
        padding = androidx.compose.foundation.layout.PaddingValues(0.dp), phoneHeight = 0.9f, wideHeight = 0.85f, dismissOutside = false, tag = "ventana-regalo",
    ) { phone -> GiftPickerContent(kind, chosenIds, onPick, onDismiss, phone) }
}

/** El buscador: busca por nombre o código (o escaneando), filtra por categoría y muestra los más vendidos. */
@Composable
fun GiftPickerContent(kind: String, chosenIds: Set<Long>, onPick: (Product) -> Unit, onDismiss: () -> Unit, phone: Boolean, initialQuery: String = "") {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val products by app.repo.products.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val multi = kind == "product"
    val all = remember(products, kind) { giftChoices(kind, products) }
    var q by remember { mutableStateOf(initialQuery) }
    var cat by remember { mutableStateOf<Long?>(null) }
    var hi by remember { mutableStateOf(0) }
    val top by produceState(emptyList<Product>(), all) {
        val names = runCatching { app.repo.topProducts(Time.now() - 90 * 86_400_000L, Time.now(), null, 8) }.getOrDefault(emptyList()).map { it.first }
        value = names.mapNotNull { n -> all.firstOrNull { it.fullName == n || it.name == n } }.take(5)
    }
    val query = q.trim()
    val list = all.filter { p -> (cat == null || p.categoryId == cat) && (query.isEmpty() || p.fullName.contains(query, true) || p.code.contains(query, true)) }
    val usedCats = categories.filter { c -> all.any { it.categoryId == c.id } }
    val scanner = rememberBarcodeScanner { code -> app.repo.productForCode(code, all)?.let(onPick) ?: app.toast("No hay nada con el código $code") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(query, cat) { hi = 0 }
    val listState = rememberLazyListState()
    val pad = if (phone) 14.dp else 22.dp
    Column(Modifier.fillMaxSize()) {
        if (phone) Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(44.dp).height(5.dp).clip(RoundedCornerShape(9.dp)).background(AppTheme.extra.line))
        }
        Row(Modifier.fillMaxWidth().padding(start = pad, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when (kind) { "package" -> "Elige el paquete"; "service" -> "Elige el servicio"; else -> "Elige los productos" }, fontWeight = FontWeight.Bold, fontSize = 19.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Cerrar") }
        }
        Row(Modifier.padding(horizontal = pad), verticalAlignment = Alignment.CenterVertically) {
            SearchBox(q, { q = it }, "Buscar por nombre o código", Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> { hi = (hi + 1).coerceAtMost((list.size - 1).coerceAtLeast(0)); true }
                    Key.DirectionUp -> { hi = (hi - 1).coerceAtLeast(0); true }
                    Key.Enter, Key.NumPadEnter -> { list.getOrNull(hi)?.let(onPick); true }
                    else -> false
                }
            }, onSubmit = { (all.firstOrNull { it.code.equals(query, true) } ?: list.getOrNull(hi))?.let(onPick) })
            if (scanner != null) IconButton(onClick = scanner) { Icon(Icons.Rounded.QrCodeScanner, "Escanear", tint = MaterialTheme.colorScheme.primary) }
        }
        if (usedCats.isNotEmpty()) Row(Modifier.touchHorizontalScroll(rememberScrollState()).padding(horizontal = pad, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Todos · ${all.size}", cat == null) { cat = null }
            usedCats.forEach { c -> Chip(c.name, cat == c.id) { cat = if (cat == c.id) null else c.id } }
        } else Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
        LaunchedEffect(hi) { if (hi in list.indices) runCatching { listState.animateScrollToItem(hi + 1) } }
        TouchLazyColumn(Modifier.weight(1f), state = listState) {
            item {
                Text(if (query.isEmpty()) (if (cat == null) "Todos (${list.size})" else "${list.size} en esta categoría") else "${list.size} ${if (list.size == 1) "resultado" else "resultados"} para “$query”",
                    fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, letterSpacing = 0.6.sp, modifier = Modifier.padding(start = pad, top = 12.dp, bottom = 4.dp))
            }
            itemsIndexedSafe(list) { i, p -> PickerRow(p, sym, query, p.id in chosenIds, i == hi && !phone, pad) { onPick(p) } }
            if (list.isEmpty()) item {
                Text(if (all.isEmpty()) when (kind) {
                    "package" -> "No hay paquetes de sesiones: créalos en Catálogo (un servicio con “Paquete de sesiones”)."
                    "service" -> "No hay servicios: créalos en Catálogo."
                    else -> "No hay productos: créalos en Catálogo."
                } else "Nada con “$query”. Prueba con otra palabra o con el código.", color = AppTheme.extra.muted, fontSize = 13.5.sp, modifier = Modifier.padding(pad))
            }
            if (query.isEmpty() && cat == null && top.isNotEmpty()) {
                item { Text("MÁS VENDIDOS", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, letterSpacing = 0.8.sp, modifier = Modifier.padding(start = pad, top = 14.dp, bottom = 4.dp)) }
                items(top, key = { "top" + it.id }) { p -> PickerRow(p, sym, "", p.id in chosenIds, false, pad) { onPick(p) } }
            }
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = pad, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (multi) (if (chosenIds.isEmpty()) "Toca los productos que lleva la tarjeta." else "${chosenIds.size} ${if (chosenIds.size == 1) "producto elegido" else "productos elegidos"}")
                else if (phone) "Busca por nombre o código." else "Flechas ↑ ↓ para moverte · Enter para elegir",
                fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f))
            if (multi) Button(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text(if (chosenIds.isEmpty()) "Cerrar" else "Listo", fontWeight = FontWeight.Bold) }
        }
    }
}

private fun <T> androidx.compose.foundation.lazy.LazyListScope.itemsIndexedSafe(list: List<T>, content: @Composable (Int, T) -> Unit) {
    items(list.size) { i -> content(i, list[i]) }
}

@Composable
private fun PickerRow(p: Product, sym: String, query: String, chosen: Boolean, highlighted: Boolean, pad: Dp, onClick: () -> Unit) {
    val pc = MaterialTheme.colorScheme.primary
    val selBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    Row(
        Modifier.fillMaxWidth().background(if (chosen || highlighted) selBg else Color.Transparent).clickable(onClick = onClick).padding(horizontal = pad, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(40.dp).background(if (highlighted) pc else Color.Transparent))
        Spacer(Modifier.width(6.dp))
        ProductImage(p.imagePath, p.name, Modifier.size(44.dp), RoundedCornerShape(10.dp), maxSide = 140, textSize = 14)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val mark = Color(0xFFFDE9A8)
            Text(buildAnnotatedString {
                val name = p.fullName
                val at = if (query.isEmpty()) -1 else name.indexOf(query, ignoreCase = true)
                if (at < 0) append(name) else {
                    append(name.substring(0, at))
                    withStyle(SpanStyle(background = mark, color = Color(0xFF17201D))) { append(name.substring(at, at + query.length)) }
                    append(name.substring(at + query.length))
                }
            }, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(p.code, if (p.sessions > 0) "${p.sessions} sesiones" else "").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Money.format(p.price, sym), fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
            stockText(p)?.let { st ->
                val low = p.stock <= maxOf(p.minStock, 2.0)
                Text(st, fontSize = 11.sp, color = if (low) AppTheme.extra.warn else MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(50)).background(if (low) AppTheme.extra.warnSoft else MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        Box(Modifier.width(36.dp), contentAlignment = Alignment.CenterEnd) {
            if (chosen) Icon(Icons.Rounded.Check, "Elegido", tint = pc)
        }
    }
}
