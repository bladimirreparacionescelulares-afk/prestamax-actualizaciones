package com.vitrinapos.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.GiftCardInfo
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.GiftPay
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Time
import com.vitrinapos.pdf.GiftPdf
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ClientPickerDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberImage
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.gift.GiftTemplate
import com.vitrinapos.ui.gift.GiftTemplates
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ================= Tarjetas de regalo en lote =================

/** La tarjeta como se imprime (3.5 × 2 pulgadas), del ancho que se le dé. */
@Composable
fun GiftCardFace(
    t: GiftTemplate, title: String, what: String, code: String, expires: Long?, width: Dp,
    background: ImageBitmap? = null, modifier: Modifier = Modifier,
) {
    val app = LocalAppState.current
    val s = app.settings
    val logo = rememberImage(app.repo.imageFile(s.logoPath), 160)
    val k = width.value / GiftTemplates.W
    Box(modifier.width(width).aspectRatio(GiftTemplates.W / GiftTemplates.H).shadow((6 * k).dp, RoundedCornerShape((12 * k).dp)).clip(RoundedCornerShape((12 * k).dp))) {
        Canvas(Modifier.fillMaxSize()) { t.draw(this, background) }
        val left = ((16 + t.inset) * k).dp
        Row(Modifier.padding(start = left, top = (14 * k).dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size((26 * k).dp).clip(RoundedCornerShape((7 * k).dp)).background(if (logo != null) Color.White else t.logoBg), contentAlignment = Alignment.Center) {
                if (logo != null) androidx.compose.foundation.Image(logo, null, Modifier.fillMaxSize().padding((2 * k).dp))
                else Text(s.businessName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "V" },
                    color = t.logoFg, fontWeight = FontWeight.ExtraBold, fontSize = (11 * k).sp)
            }
            Spacer(Modifier.width((8 * k).dp))
            Text(s.businessName, color = t.ink, fontWeight = FontWeight.Bold, fontSize = (12.5f * k).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = (190 * k).dp))
        }
        Column(Modifier.padding(start = left, top = (52 * k).dp).width(((336 - 110 - t.inset) * k).dp)) {
            Text(title.uppercase(), color = t.accent, fontWeight = FontWeight.Bold, fontSize = (10.5f * k).sp, letterSpacing = (2.5f * k).sp, maxLines = 1)
            Text(what, color = t.ink, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, fontSize = (20 * k).sp, lineHeight = (23 * k).sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(top = (48 * k).dp, end = (16 * k).dp).size((72 * k).dp).clip(RoundedCornerShape((8 * k).dp)).background(Color.White).padding((4 * k).dp)) {
            QrCodeImage(code.ifBlank { "VITRINA" }, Modifier.fillMaxSize())
        }
        Row(Modifier.align(Alignment.BottomStart).padding(start = left, bottom = (36 * k).dp), verticalAlignment = Alignment.Bottom) {
            Text("Para:", color = t.ink, fontSize = (10 * k).sp)
            Box(Modifier.padding(start = (4 * k).dp, end = (10 * k).dp).width((80 * k).dp).height((1 * k).dp).background(t.lines))
            Text("De:", color = t.ink, fontSize = (10 * k).sp)
            Box(Modifier.padding(start = (4 * k).dp).width((80 * k).dp).height((1 * k).dp).background(t.lines))
        }
        Text(code, Modifier.align(Alignment.BottomStart).padding(start = left, bottom = (12 * k).dp), color = t.ink, fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold, fontSize = (11 * k).sp, letterSpacing = (1 * k).sp)
        expires?.takeIf { it > 0 }?.let {
            Text("Vence ${Time.date(it)}", Modifier.align(Alignment.BottomEnd).padding(end = (16 * k).dp, bottom = (12 * k).dp), color = t.ink, fontSize = (9.5f * k).sp)
        }
    }
}

private fun batchWhat(b: com.vitrinapos.db.GiftBatch, sym: String) = if (b.kind == GiftCards.AMOUNT) Money.format(b.amount, sym) else b.productName

@Composable
private fun statusPill(status: String) {
    val ex = AppTheme.extra
    val (fg, bg) = when (status) {
        GiftCards.ACTIVE -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        GiftCards.USED -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
        GiftCards.VOID -> ex.danger to ex.dangerSoft
        else -> ex.warn to ex.warnSoft
    }
    Pill(GiftCards.statusLabel(status), fg, bg)
}

/** Control: lo activo, lo cobrado por dar, lo canjeado y los lotes. */
@Composable
fun GiftCardsScreen() {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val batches by app.repo.giftBatches.collectAsState()
    val tick by app.repo.giftTick.collectAsState()
    val stats by produceState(emptyList<com.vitrinapos.data.GiftBatchStats>(), batches, tick) { value = app.repo.giftStats() }
    val canMake = app.can(Permission.CATALOG_EDIT) || app.can(Permission.SETTINGS)
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Tarjetas de regalo", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            TextButton(onClick = { app.open(Screen.GiftRedeem()) }) { Text("Canjear") }
            if (canMake) SquareIconButton(Icons.Rounded.Add, "Nuevo lote", primary = true) { app.open(Screen.GiftBatchForm()) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 1100.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (stats.isEmpty()) {
                EmptyState(Icons.Rounded.CardGiftcard, "Todavía no hay tarjetas", "Crea un lote para vender o regalar: de un monto, de un servicio o de un paquete. Las imprimes 10 por hoja, con su código y su QR.") {
                    if (canMake) Button(onClick = { app.open(Screen.GiftBatchForm()) }) { Text("Nuevo lote") }
                }
                return@Column
            }
            val now = Time.now()
            BoxWithConstraints {
                val cols = if (maxWidth > 700.dp) 4 else 2
                val tiles = listOf(
                    "Activas sin usar" to "${stats.sumOf { it.active }}",
                    "Por dar (ya cobrado)" to Money.format(stats.sumOf { it.pendingValue }, sym),
                    "Canjeadas" to "${stats.sumOf { it.used }}",
                    "Vencen en 30 días" to "${stats.filter { s -> (s.batch.expiresAt ?: 0) in now..(now + 30 * 86_400_000L) }.sumOf { it.active }}",
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    tiles.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (k, v) ->
                                AppCard(Modifier.weight(1f)) {
                                    Text(k, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(v, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            SectionTitle("Lotes")
            stats.forEach { st ->
                val b = st.batch
                val t = GiftTemplates.of(b.template)
                val expired = (b.expiresAt ?: 0) in 1 until now
                AppCard(onClick = { app.open(Screen.GiftBatchDetail(b.id)) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(64.dp).aspectRatio(GiftTemplates.W / GiftTemplates.H).clip(RoundedCornerShape(6.dp))) { Canvas(Modifier.fillMaxSize()) { t.draw(this, null) } }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(b.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(batchWhat(b, sym) + " · " + (if (b.sold == 1L) "se venden a ${Money.format(b.price, sym)}" else "de regalo"),
                                fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${st.made} hechas" + (if (b.sold == 1L) " · ${st.sold} vendidas" else "") + " · ${st.used} canjeadas" +
                                (b.expiresAt?.takeIf { it > 0 }?.let { if (expired) " · venció" else " · vence ${Time.shortDate(it)}" } ?: ""),
                                fontSize = 12.sp, color = if (expired) AppTheme.extra.danger else AppTheme.extra.muted)
                        }
                    }
                }
            }
            Text("Cada tarjeta tiene su código único: no se canjea dos veces ni se usa una que no se cobró. Al anular una venta, su tarjeta vuelve a quedar sin vender.",
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

/** Nuevo lote (qué regala, cuántas, si se venden) o cambiar el diseño de uno. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GiftBatchFormScreen(id: Long?) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val s = app.settings
    val sym = s.currencySymbol
    val products by app.repo.products.collectAsState()
    val services = products.filter { it.isService == 1L && it.active == 1L }
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(if (s.modSpa) "service" else "amount") }
    var amount by remember { mutableStateOf<Long?>(200_000) }
    var productId by remember { mutableStateOf<Long?>(null) }
    var qty by remember { mutableStateOf("20") }
    var months by remember { mutableStateOf(6) }
    var sold by remember { mutableStateOf(true) }
    var price by remember { mutableStateOf<Long?>(null) }
    var template by remember { mutableStateOf(if (Time.local(Time.now()).monthNumber >= 11) "nav" else if (s.modSpa) "zen" else "eleg") }
    var title by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var background by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        val b = id?.let { app.repo.giftBatch(it) } ?: return@LaunchedEffect
        name = b.name; template = b.template; title = b.title; message = b.message; background = b.background
    }
    val editing = id != null
    val t = GiftTemplates.of(template)
    val bg = rememberImage(app.repo.imageFile(background), 1000)
    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val stored = app.repo.importImage(temp, "g")
            temp.delete()
            if (stored != null) { background = stored; template = "custom" } else app.toast("No se pudo leer la imagen")
        }
    }
    var search by remember { mutableStateOf("") }
    val goods = products.filter { it.isService != 1L && it.active == 1L }
    val fullList = when (kind) { "package" -> services.filter { it.sessions > 0 }; "service" -> services.filter { it.sessions == 0L }; "product" -> goods; else -> emptyList() }
    val kindList = fullList.filter { search.isBlank() || it.name.contains(search.trim(), true) || it.code.contains(search.trim(), true) }
        .sortedByDescending { it.id == productId }.take(12)
    val product = products.firstOrNull { it.id == productId && it.active == 1L }
    LaunchedEffect(productId) { if (!editing && product != null && price == null) price = product.price }
    LaunchedEffect(amount, kind) { if (!editing && kind == "amount") price = amount }
    val n = qty.toIntOrNull() ?: 0
    val what = when { kind == "amount" -> Money.format(amount ?: 0, sym); product != null -> product.name; kind == "product" -> "Elige el producto"; kind == "package" -> "Elige el paquete"; else -> "Elige el servicio" }
    // Lo que falta para poder guardar (el botón lo dice).
    val missing = buildList {
        if (name.isBlank()) add("el nombre del lote")
        if (!editing) {
            if (kind == "amount" && (amount ?: 0) <= 0) add("el monto")
            if (kind != "amount" && product == null) add(when (kind) { "product" -> "el producto"; "package" -> "el paquete"; else -> "el servicio" })
            if (n !in 1..GiftCards.MAX_BATCH) add("cuántas (1 a ${GiftCards.MAX_BATCH})")
            if (sold && (price ?: 0) <= 0) add("el precio de venta")
        }
    }
    val ok = !busy && missing.isEmpty()
    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching {
                if (editing) { app.repo.updateGiftBatch(id!!, name, template, title.ifBlank { t.title }, message, background); id }
                else app.repo.createGiftBatch(
                    name, if (kind == "amount") GiftCards.AMOUNT else GiftCards.PRODUCT, amount ?: 0, productId.takeIf { kind != "amount" }, if (sold) price ?: 0 else 0, sold, n,
                    if (months > 0) Time.addDays(Time.startOfDay(), months * 30) + 86_399_000L else null, template, title.ifBlank { t.title }, message, background,
                )
            }.onSuccess { newId -> app.toast(if (editing) "Lote guardado" else "Se crearon $n tarjetas"); app.back(); if (!editing) app.open(Screen.GiftBatchDetail(newId)) }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (editing) "Cambiar el diseño" else "Nuevo lote", onBack = { app.back() }) {
            TextButton(enabled = ok, onClick = ::save) { Text("Guardar") }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth > 960.dp
            Column(Modifier.fillMaxSize()) {
            // La vista previa queda fija arriba mientras se llena el formulario.
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                GiftCardFace(t, title.ifBlank { t.title }, what, "${GiftCards.prefix(name.ifBlank { "Regalo" })}-7K3P-9QX2", if (months > 0) Time.addDays(Time.startOfDay(), months * 30) else null,
                    if (wide) 380.dp else 250.dp, bg)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 1180.dp).align(Alignment.CenterHorizontally)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppCard {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                TextInput(name, { name = it }, "Nombre del lote", placeholder = "Navidad 2026")
                                if (!editing) {
                                    Text("¿Qué regala la tarjeta?", fontWeight = FontWeight.Bold)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("amount" to "Un monto", "service" to "Un servicio", "package" to "Un paquete", "product" to "Un producto").forEach { (k, l) ->
                                            FilterChip(selected = kind == k, onClick = { kind = k; productId = null; price = null; search = "" }, label = { Text(l) }, shape = RoundedCornerShape(10.dp))
                                        }
                                    }
                                    if (kind != "amount" && fullList.size > 6) com.vitrinapos.ui.components.SearchBox(search, { search = it },
                                        when (kind) { "product" -> "Buscar producto"; "package" -> "Buscar paquete"; else -> "Buscar servicio" }, Modifier.fillMaxWidth())
                                    if (kind == "amount") MoneyInput(amount, { amount = it }, "Monto de la tarjeta")
                                    else if (fullList.isEmpty()) Text(when (kind) {
                                        "package" -> "No hay paquetes de sesiones: créalos en Catálogo (un servicio con “Paquete de sesiones”)."
                                        "product" -> "No hay productos: créalos en Catálogo."
                                        else -> "No hay servicios: créalos en Catálogo."
                                    }, fontSize = 13.sp, color = AppTheme.extra.warn)
                                    else if (kindList.isEmpty()) Text("Nada con “${search.trim()}”.", fontSize = 13.sp, color = AppTheme.extra.muted)
                                    else FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        kindList.forEach { p ->
                                            FilterChip(selected = productId == p.id, onClick = { productId = p.id; price = p.price },
                                                label = { Text("${p.name} · ${Money.format(p.price, sym)}") }, shape = RoundedCornerShape(10.dp))
                                        }
                                    }
                                    TextInput(qty, { qty = it.filter(Char::isDigit).take(3) }, "Cuántas", Modifier.width(140.dp), keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
                                        error = if (n !in 1..GiftCards.MAX_BATCH) "1 a ${GiftCards.MAX_BATCH}" else null)
                                    Text("Vencen en", fontWeight = FontWeight.Bold)
                                    run {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            listOf(3 to "3 meses", 6 to "6 meses", 12 to "1 año", 0 to "No vence").forEach { (m, l) ->
                                                FilterChip(selected = months == m, onClick = { months = m }, label = { Text(l) }, shape = RoundedCornerShape(10.dp))
                                            }
                                        }
                                    }
                                    Text("¿Se venden o se regalan?", fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(selected = sold, onClick = { sold = true }, label = { Text("Se venden") }, shape = RoundedCornerShape(10.dp))
                                        FilterChip(selected = !sold, onClick = { sold = false }, label = { Text("Se regalan (promoción)") }, shape = RoundedCornerShape(10.dp))
                                    }
                                    if (sold) MoneyInput(price, { price = it }, "Precio de venta")
                                    Text(if (sold) "Se activan al cobrarlas en Vender (escaneando el QR o escribiendo el código)." else "Ya salen activas: el cliente las usa sin pagarlas.",
                                        fontSize = 12.sp, color = AppTheme.extra.muted)
                                    if (kind == "product") Text("Al canjearla se entrega el producto: sale del inventario y queda en el kárdex.", fontSize = 12.sp, color = AppTheme.extra.muted)
                                }
                            }
                        }
                        AppCard {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                TextInput(title, { title = it }, "Frase de arriba", placeholder = t.title)
                                TextInput(message, { message = it }, "Mensaje de atrás (opcional)", singleLine = false, minLines = 2, placeholder = "¡Feliz Navidad! Un momento para ti.")
                                Text("Atrás de la tarjeta van el mensaje, las condiciones y la dirección del negocio.", fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                        if (!wide) TemplatePicker(template, bg, { template = it }, { picker.pickFromGallery() }, 2)
                        // Resumen de lo que se va a crear.
                        if (!editing && missing.isEmpty()) AppCard(color = androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer) {
                            Text("Se van a crear", fontWeight = FontWeight.Bold)
                            Text("$n tarjetas de $what · " + (if (sold) "se venden a ${Money.format(price ?: 0, sym)}" else "de regalo") +
                                (if (months > 0) " · vencen el ${Time.date(Time.addDays(Time.startOfDay(), months * 30))}" else " · no vencen") +
                                " · diseño ${t.name} · ${GiftPdf.pages(n)} ${if (GiftPdf.pages(n) == 1) "hoja" else "hojas"} para imprimir", fontSize = 13.sp)
                        }
                        if (missing.isNotEmpty()) Text("Falta: ${missing.joinToString(", ")}", fontSize = 13.sp, color = AppTheme.extra.warn)
                        Button(enabled = ok, onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                            Text(if (busy) "Guardando…" else if (editing) "Guardar" else "Crear $n tarjetas", fontWeight = FontWeight.Bold)
                        }
                    }
                    if (wide) Column(Modifier.weight(1.25f)) { TemplatePicker(template, bg, { template = it }, { picker.pickFromGallery() }, 3) }
                }
            }
            }
        }
    }
}

/** Galería de diseños (y "Tu propio fondo"). */
@Composable
private fun TemplatePicker(selected: String, bg: ImageBitmap?, onPick: (String) -> Unit, onUpload: () -> Unit, cols: Int) {
    SectionTitle("Diseño")
    BoxWithConstraints {
        val w = (maxWidth - 12.dp * (cols - 1)) / cols
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GiftTemplates.all.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { t ->
                        Column(Modifier.width(w).clickable { if (t.id == "custom" && bg == null) onUpload() else onPick(t.id) }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(GiftTemplates.W / GiftTemplates.H).clip(RoundedCornerShape(10.dp))
                                .then(if (selected == t.id) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier)) {
                                Canvas(Modifier.fillMaxSize()) { t.draw(this, if (t.id == "custom") bg else null) }
                                Text(t.title.uppercase(), Modifier.padding(10.dp), color = t.accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, maxLines = 1)
                                if (t.id == "custom" && bg == null) Text("+ Subir imagen", Modifier.align(Alignment.Center), color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(t.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                                if (t.id == "custom" && bg != null) Text("Cambiar", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable(onClick = onUpload))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** El PDF de un lote: hoja carta, 10 por hoja (y la de atrás si se pide). */
suspend fun AppState.giftPdf(batchId: Long, back: Boolean, onlyNew: Boolean = false): File? {
    val b = repo.giftBatch(batchId) ?: return null
    val cards = repo.giftCardsOfBatch(batchId).filter { it.status != GiftCards.VOID && (!onlyNew || it.status != GiftCards.USED) }
    if (cards.isEmpty()) return null
    val s = settingsNow
    val t = GiftTemplates.of(b.template)
    return withContext(platform.io) {
        val bgImage = if (t.id == "custom") repo.imageFile(b.background)?.let { platform.decodeImage(it, 1400) } else null
        val bgFile = File(repo.docsDir, "tarjeta-fondo-${t.id}-${b.id}.png")
        platform.writePng(GiftTemplates.render(t, 1008, 576, bgImage), bgFile)
        val file = File(repo.docsDir, "Tarjetas ${b.name.replace(Regex("[^\\p{L}\\p{N} ]"), "")}.pdf")
        platform.writePdf(file, GiftPdf.PAGE_W, GiftPdf.PAGE_H) { c -> GiftPdf.draw(c, s, b, cards, t, bgFile, repo.imageFile(s.logoPath), back) }
        bgFile.delete()
        file
    }
}

/** Un lote: sus tarjetas, imprimir la hoja o una por una, vender, anular. */
@Composable
fun GiftBatchDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val tick by app.repo.giftTick.collectAsState()
    val batches by app.repo.giftBatches.collectAsState()
    val b = batches.firstOrNull { it.id == id }
    val cards by produceState(emptyList<com.vitrinapos.db.GiftCard>(), id, tick) { value = app.repo.giftCardsOfBatch(id) }
    val bg = rememberImage(app.repo.imageFile(b?.background), 1000)
    var back by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var voiding by remember { mutableStateOf<String?>(null) }
    var reason by remember { mutableStateOf("") }
    fun print() {
        if (busy) return
        busy = true
        scope.launch {
            val f = runCatching { app.giftPdf(id, back) }.getOrNull()
            busy = false
            if (f == null) app.toast("No se pudo hacer el PDF") else app.open(Screen.PdfViewer(f.path, "Tarjetas · ${b?.name ?: ""}"))
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(b?.name ?: "Lote", subtitle = b?.let { "${batchWhat(it, sym)} · ${cards.size} tarjetas" }, onBack = { app.back() }) {
            if (b != null && (app.can(Permission.CATALOG_EDIT) || app.can(Permission.SETTINGS))) TextButton(onClick = { app.open(Screen.GiftBatchForm(id)) }) { Text("Cambiar diseño") }
        }
        val x = b ?: return@Column
        val t = GiftTemplates.of(x.template)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).widthIn(max = 900.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                GiftCardFace(t, x.title.ifBlank { t.title }, batchWhat(x, sym), cards.firstOrNull()?.code ?: "", x.expiresAt, 320.dp, bg)
            }
            AppCard {
                Text("Imprimir", fontWeight = FontWeight.Bold)
                Text("Hoja carta con 10 tarjetas (${GiftPdf.pages(cards.count { it.status != GiftCards.VOID })} hojas), con marcas de corte. Sirve el papel precortado para tarjetas de presentación.",
                    fontSize = 13.sp, color = AppTheme.extra.muted)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Con la parte de atrás (mensaje y condiciones)", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = back, onCheckedChange = { back = it })
                }
                Button(enabled = !busy, onClick = ::print, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(8.dp)); Text(if (busy) "Preparando…" else "Ver e imprimir la hoja")
                }
            }
            SectionTitle("Tarjetas")
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                cards.forEachIndexed { i, c ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                            val detail = listOfNotNull(
                                c.soldAt?.let { "vendida ${Time.shortDate(it)}" },
                                if (x.kind == GiftCards.AMOUNT && c.status == GiftCards.ACTIVE && c.balance < x.amount) "le quedan ${Money.format(c.balance, sym)}" else null,
                                c.usedAt?.let { "${if (c.status == GiftCards.VOID) "anulada" else "usada"} ${Time.shortDate(it)}" },
                            )
                            if (detail.isNotEmpty()) Text(detail.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        statusPill(c.status)
                        if (c.status == GiftCards.NEW && app.can(Permission.SELL)) TextButton(onClick = {
                            scope.launch { app.repo.giftCard(c.code)?.let { sellGift(app, it) } }
                        }) { Text("Vender", fontSize = 13.sp) }
                        if (c.status != GiftCards.VOID && c.status != GiftCards.USED) TextButton(onClick = {
                            scope.launch { app.repo.giftCard(c.code)?.let { app.print(Ticket.forGiftCard(app.settingsNow, it)) { app.open(Screen.Settings) } } }
                        }) { Text("Ticket", fontSize = 13.sp) }
                        if ((c.status == GiftCards.NEW || c.status == GiftCards.ACTIVE) && app.can(Permission.VOID_SALES)) TextButton(onClick = { voiding = c.code; reason = "" }) {
                            Text("Anular", fontSize = 13.sp, color = AppTheme.extra.danger)
                        }
                    }
                }
            }
        }
    }
    voiding?.let { code ->
        AlertDialog(
            onDismissRequest = { voiding = null },
            title = { Text("Anular $code") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Ya no se podrá vender ni usar.", fontSize = 13.sp); TextInput(reason, { reason = it }, "Motivo", placeholder = "Se perdió") } },
            confirmButton = {
                TextButton(enabled = reason.isNotBlank(), onClick = {
                    scope.launch { runCatching { app.repo.voidGift(code, reason) }.onSuccess { voiding = null; app.toast("Tarjeta anulada") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }) { Text("Anular", color = AppTheme.extra.danger) }
            },
            dismissButton = { TextButton(onClick = { voiding = null }) { Text("Cancelar") } },
        )
    }
}

/** Pone la tarjeta en el carrito para cobrarla. */
private fun sellGift(app: AppState, g: GiftCardInfo) {
    if (app.cart.any { it.giftCode == g.card.code }) { app.toast("Esa tarjeta ya está en el carrito"); return }
    app.cart.add(app.repo.giftCartLine(g))
    app.toast("Tarjeta en el carrito")
    app.selectTab(Screen.Pos)
}

/** Canjear: se escanea o se escribe el código y se ve qué hacer con la tarjeta. */
@Composable
fun GiftRedeemScreen(initial: String) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var code by remember { mutableStateOf(initial) }
    val tick by app.repo.giftTick.collectAsState()
    val normalized = GiftCards.normalize(code)
    val info by produceState<GiftCardInfo?>(null, normalized, tick) { value = if (GiftCards.looksLikeCode(normalized)) app.repo.giftCard(normalized) else null }
    val scanner = rememberBarcodeScanner { code = it }
    var pick by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val clients by app.repo.clients.collectAsState()
    fun redeem(clientId: Long?, then: String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.redeemGift(normalized, clientId) }
                .onSuccess { pack ->
                    busy = false; app.toast("Tarjeta canjeada")
                    when {
                        then == "agenda" && clientId != null -> app.open(Screen.AppointmentForm(clientId = clientId, packageId = pack.takeIf { it > 0 }))
                        clientId != null -> app.open(Screen.ClientDetail(clientId))
                    }
                }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Canjear tarjeta", onBack = { app.back() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (scanner != null) OutlinedButton(onClick = scanner, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Escanear el QR con la cámara") }
                    TextInput(code, { code = it }, if (scanner != null) "O escribe el código" else "Código (o escanéalo con el lector)", placeholder = "NAV-7K3P-9QX2",
                        error = if (code.isNotBlank() && GiftCards.looksLikeCode(normalized) && info == null) "No hay ninguna tarjeta con ese código" else null)
                }
            }
            val g = info ?: return@Column
            val b = g.batch
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(g.what(sym), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    if (g.expired && g.card.status != GiftCards.USED) Pill("Vencida", AppTheme.extra.danger, AppTheme.extra.dangerSoft) else statusPill(g.card.status)
                }
                Text(listOfNotNull("Lote ${b.name}", g.card.soldAt?.let { "vendida el ${Time.date(it)}" }, b.expiresAt?.takeIf { it > 0 }?.let { "vence el ${Time.date(it)}" }).joinToString(" · "),
                    fontSize = 13.sp, color = AppTheme.extra.muted)
                if (b.kind == GiftCards.AMOUNT && g.card.status == GiftCards.ACTIVE) Text("Le quedan ${Money.format(g.card.balance, sym)}", fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                if (g.card.fromName.isNotBlank()) Text("De parte de: ${g.card.fromName}", fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                val ok = !busy && !g.expired
                when {
                    g.card.status == GiftCards.NEW -> Button(enabled = ok, onClick = { sellGift(app, g) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Venderla · ${Money.format(b.price, sym)}")
                    }
                    g.card.status == GiftCards.ACTIVE && b.kind == GiftCards.AMOUNT -> Button(enabled = ok, onClick = {
                        if (app.cartGiftPays.none { it.code == g.card.code }) app.cartGiftPays.add(GiftPay(g.card.code, g.card.balance))
                        app.toast("Se usará al cobrar"); app.selectTab(Screen.Pos)
                    }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Usarla para pagar en Vender") }
                    g.card.status == GiftCards.ACTIVE && b.productId != null && app.repo.products.value.firstOrNull { it.id == b.productId }?.isService == 0L ->
                        Button(enabled = ok, onClick = { redeem(null, "") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                            Text("Entregar el producto")
                        }
                    g.card.status == GiftCards.ACTIVE && app.settings.modSpa -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = ok, onClick = { pick = "agenda" }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Agendar la cita") }
                        OutlinedButton(enabled = ok, onClick = { pick = "ficha" }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Usarla ahora") }
                        Text("Queda como paquete en la ficha del cliente.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    g.card.status == GiftCards.ACTIVE -> Button(enabled = ok, onClick = { redeem(null, "") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Text("Marcar como entregada")
                    }
                }
            }
        }
    }
    pick?.let { then ->
        ClientPickerDialog(clients, onPick = { c -> pick = null; if (c != null) redeem(c.id, then) }, onNew = { pick = null; app.open(Screen.ClientForm()) }, onDismiss = { pick = null })
    }
}

/** En Cobrar: pagar con tarjetas de regalo de monto. */
@Composable
fun CheckoutGiftCards(due: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    var adding by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val scanner = rememberBarcodeScanner { code = it }
    if (app.cartGiftPays.isNotEmpty()) AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Text("Tarjetas de regalo", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        app.cartGiftPays.toList().forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.code, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                Text("− ${Money.format(p.amount, sym)}", fontWeight = FontWeight.Bold)
                TextButton(onClick = { app.cartGiftPays.remove(p) }) { Text("✕") }
            }
        }
    }
    TextButton(onClick = { adding = true; code = "" }) { Icon(Icons.Rounded.CardGiftcard, null); Spacer(Modifier.width(6.dp)); Text("Pagar con tarjeta de regalo") }
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Tarjeta de regalo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (scanner != null) OutlinedButton(onClick = scanner, modifier = Modifier.fillMaxWidth()) { Text("Escanear el QR") }
                TextInput(code, { code = it }, "Código", placeholder = "NAV-7K3P-9QX2")
            }
        },
        confirmButton = {
            TextButton(enabled = !checking && GiftCards.looksLikeCode(code), onClick = {
                checking = true
                scope.launch {
                    val g = app.repo.giftCard(code)
                    checking = false
                    val err = when {
                        g == null -> "No hay ninguna tarjeta con ese código"
                        g.batch.kind != GiftCards.AMOUNT -> "Es de un servicio: se canjea en Tarjetas de regalo"
                        g.card.status != GiftCards.ACTIVE -> "Esta tarjeta está ${GiftCards.statusLabel(g.card.status).lowercase()}"
                        g.expired -> "Esta tarjeta venció"
                        app.cartGiftPays.any { it.code == g.card.code } -> "Ya está en esta venta"
                        due <= 0 -> "Ya no falta nada por cobrar"
                        else -> null
                    }
                    if (err != null) app.toast(err) else {
                        app.cartGiftPays.add(GiftPay(g!!.card.code, minOf(g.card.balance, due)))
                        adding = false
                    }
                }
            }) { Text("Usar") }
        },
        dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } },
    )
}
