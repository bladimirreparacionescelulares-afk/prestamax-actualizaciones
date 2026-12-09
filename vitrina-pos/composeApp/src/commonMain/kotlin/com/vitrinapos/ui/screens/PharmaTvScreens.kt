package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Clock
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Money
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.DropdownField
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.PickerDialog
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SearchBox
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.matches
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import java.io.File

/** Lo que se edita antes de tocar "Guardar" (los videos y fotos se guardan al momento). */
private data class TvDraft(
    val template: Int, val sound: Boolean, val liveCart: Boolean, val offers: Boolean, val offerIds: List<Long>, val insurers: Boolean,
    val whatsapp: Boolean, val turns: Boolean, val ticker: String, val hours: List<CustomerTv.Hours>, val services: List<CustomerTv.Service>,
    val pharmacist: String,
) {
    companion object {
        fun of(s: com.vitrinapos.data.AppSettings) = TvDraft(
            s.tvTemplate, s.tvSound, s.tvLiveCart, s.tvOffers, s.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }, s.tvInsurers,
            s.tvWhatsapp, s.tvTurns, s.tvTicker, CustomerTv.parseHours(s.tvHours), CustomerTv.parseServices(s.tvServices), s.tvPharmacist,
        )
    }
    fun apply(s: com.vitrinapos.data.AppSettings) = s.copy(
        tvTemplate = template, tvSound = sound, tvLiveCart = liveCart, tvOffers = offers, tvOfferIds = offerIds.joinToString(","), tvInsurers = insurers,
        tvWhatsapp = whatsapp, tvTurns = turns, tvTicker = ticker.lines().joinToString("\n") { it.trimEnd() }.trim(), tvHours = CustomerTv.formatHours(hours),
        tvServices = CustomerTv.formatServices(services), tvPharmacist = pharmacist.trim(),
    )
}

/** Un video o una foto que se está subiendo. */
private class Upload(val title: String) { var progress by mutableStateOf(0f) }

private val Green = Color(0xFF0E7C66)

/**
 * Farmacia → Pantalla para clientes: cómo abrirla en la TV (dirección + código) o en el segundo monitor, la plantilla,
 * los videos y fotos que se repiten y lo que sale al lado del video. Solo el administrador.
 * [preview]: para las capturas (como si el negocio estuviera en la nube con ese código).
 */
@Composable
fun PharmaTvScreen(preview: CustomerTv.Link? = null, previewDesktop: Boolean? = null) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val cloud = app.graph.cloud
    val inCloud = preview != null || cloud != null
    val planOk = preview != null || app.planHas("pantalla")
    var link by remember { mutableStateOf(preview) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(cloud, planOk, s.tvCode) {
        if (preview == null && cloud != null && planOk) runCatching { cloud.tvLink() }.onSuccess { link = it }
    }
    var draft by remember { mutableStateOf(TvDraft.of(s)) }
    val saved = TvDraft.of(s)
    val dirty = draft.apply(s) != s
    TrackUnsaved(dirty)
    val media = CustomerTv.parseMedia(s.tvMedia)
    val uploads = remember { mutableStateListOf<Upload>() }
    val fx = com.vitrinapos.platform.rememberFileExchange()
    var askOff by remember { mutableStateOf(false) }
    var askRenew by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CustomerTv.Media?>(null) }
    var pickOffers by remember { mutableStateOf(false) }

    fun saveMedia(list: List<CustomerTv.Media>) = scope.launch { app.repo.updateSettings { it.copy(tvMedia = CustomerTv.formatMedia(list)) } }

    fun changeLink(renew: Boolean) {
        val c = cloud ?: return
        busy = true
        scope.launch {
            runCatching { c.tvLink(create = true, renew = renew) }.onSuccess { link = it; if (renew) app.toast("Código nuevo: ${it.code}. El anterior ya no sirve.") }
                .onFailure { app.toast(it.message ?: "No se pudo") }
            busy = false
        }
    }

    fun addMedia() {
        val c = cloud ?: return app.toast("Para subir videos el negocio tiene que trabajar en la nube")
        if (media.size + uploads.size >= CustomerTv.MAX_ITEMS) return app.toast("La lista ya tiene ${CustomerTv.MAX_ITEMS} videos y fotos")
        val tmp = File(File(app.platform.dataDir, "tmp").apply { mkdirs() }, "pantalla-${System.currentTimeMillis()}")
        var name = ""
        var problem: String? = null
        fx.openNamed(arrayOf("video/mp4", "image/jpeg", "image/png", "image/webp"), { n, input ->
            name = n
            // Se copia aparte (sin pasar de 60 MB) para subirlo por partes y saber cuánto va.
            val max = CustomerTv.MAX_VIDEO_MB * 1_048_576L
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 16); var total = 0L
                while (true) { val r = input.read(buf); if (r < 0) break; total += r; if (total > max) { problem = "El archivo pesa más de ${CustomerTv.MAX_VIDEO_MB} MB. Usa un video más corto o más liviano."; break }; out.write(buf, 0, r) }
            }
        }) { ok ->
            if (!ok) { tmp.delete(); return@openNamed }
            val head = runCatching { tmp.inputStream().use { i -> ByteArray(16).also { i.read(it) } } }.getOrDefault(ByteArray(0))
            val ext = CustomerTv.sniff(head)
            if (problem == null && ext == null) problem = "Ese archivo no es un video MP4 ni una foto JPG, PNG o WebP."
            if (problem == null && ext != "mp4" && tmp.length() > CustomerTv.MAX_PHOTO_MB * 1_048_576L) problem = "La foto pesa más de ${CustomerTv.MAX_PHOTO_MB} MB."
            problem?.let { tmp.delete(); app.toast(it); return@openNamed }
            val kind = CustomerTv.kindOf(ext!!)
            val up = Upload(CustomerTv.titleFrom(name, kind, media.size + uploads.size + 1))
            uploads += up
            scope.launch {
                runCatching { c.tvUpload(tmp) { p -> up.progress = p } }.onSuccess { r ->
                    app.repo.updateSettings { st -> st.copy(tvMedia = CustomerTv.formatMedia(CustomerTv.parseMedia(st.tvMedia) + CustomerTv.Media(r.file, up.title, r.kind, 10, r.size))) }
                    app.toast("Listo: ${up.title} ya está en la pantalla")
                }.onFailure { app.toast(it.message ?: "No se pudo subir") }
                uploads -= up
                tmp.delete()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Pantalla para clientes", "Lo que ven tus clientes en la TV", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth >= 900.dp
            val left: @Composable ColumnScope.() -> Unit = {
                OpenCard(planOk, inCloud, link, busy, previewDesktop ?: app.platform.isDesktop,
                    onTurnOn = { changeLink(false) }, onRenew = { askRenew = true }, onOff = { askOff = true },
                    onSecond = { link?.url?.let { u -> app.platform.openOnSecondScreen(u)?.let { app.toast(it) } } })
                Label("Plantilla")
                TemplatePicker(draft.template) { draft = draft.copy(template = it) }
                if (draft.template == CustomerTv.FULL) Text(
                    "La TV muestra solo los videos y fotos, a pantalla completa: sin tarjetas, sin letrero y sin la compra en vivo. " +
                        "Lo demás queda guardado para cuando elijas otra plantilla.",
                    fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(horizontal = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Videos y fotos (se repiten en orden)", Modifier.weight(1f))
                    TextButton(onClick = { addMedia() }, enabled = planOk && inCloud) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar") }
                }
                MediaList(media, uploads, onMove = { i, d ->
                    val l = media.toMutableList(); val j = i + d
                    if (j in l.indices) { val t = l[i]; l[i] = l[j]; l[j] = t; saveMedia(l) }
                }, onSeconds = { i, sec -> saveMedia(media.mapIndexed { k, m -> if (k == i) m.copy(seconds = sec) else m }) }, onRemove = { removing = it })
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Con sonido", fontWeight = FontWeight.SemiBold)
                        Text("Las TV de tienda suelen ir sin sonido.", fontSize = 12.sp, color = ex.muted)
                    }
                    Switch(draft.sound, { draft = draft.copy(sound = it) })
                }
                Text("MP4, JPG, PNG o WebP · hasta ${CustomerTv.MAX_VIDEO_MB} MB por video. Se ven completos, sin cortarse: lo mejor son videos y fotos horizontales (16:9).",
                    fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(horizontal = 4.dp))
            }
            val right: @Composable ColumnScope.() -> Unit = {
                Label("Al lado del video")
                SideOptions(draft, onChange = { draft = it }, onPickOffers = { pickOffers = true })
                Label("Horario")
                HoursEditor(draft.hours) { draft = draft.copy(hours = it) }
                Label("Servicios con precio")
                ServicesEditor(draft.services) { draft = draft.copy(services = it) }
                Label("Farmacéutico de turno")
                TextInput(draft.pharmacist, { draft = draft.copy(pharmacist = it.take(60)) }, "Nombre (vacío = no sale)", placeholder = "Lic. María Gómez")
                Label("Letrero de abajo")
                TextInput(draft.ticker, { draft = draft.copy(ticker = it.take(2_000)) }, "Un mensaje por línea", singleLine = false, minLines = 3,
                    placeholder = "2x1 en vitaminas infantiles")
                Button(
                    onClick = { scope.launch { app.repo.updateSettings { draft.apply(it) }; app.toast("Pantalla guardada: la TV se pone al día en un minuto") } },
                    enabled = dirty, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
                ) { Text("Guardar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                if (dirty) TextButton(onClick = { draft = saved }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Deshacer los cambios") }
            }
            if (wide) Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = left)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = right)
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) { left(); right(); Spacer(Modifier.height(12.dp)) }
        }
    }

    if (askRenew) ConfirmDialog("¿Cambiar el código?", "La TV que la tenga abierta pedirá el código nuevo. Úsalo si el código se compartió de más.",
        "Cambiar", onConfirm = { changeLink(true) }, onDismiss = { askRenew = false })
    if (askOff) ConfirmDialog("¿Apagar la pantalla?", "La TV deja de mostrarla y el código deja de servir. Puedes volver a encenderla cuando quieras.",
        "Apagar", destructive = true, onConfirm = {
            val c = cloud ?: return@ConfirmDialog
            busy = true
            scope.launch { runCatching { c.tvOff() }.onSuccess { link = CustomerTv.Link() }.onFailure { app.toast(it.message ?: "No se pudo") }; busy = false }
        }, onDismiss = { askOff = false })
    removing?.let { m ->
        ConfirmDialog("¿Quitar “${m.title}”?", "Deja de salir en la pantalla.", "Quitar", destructive = true, onConfirm = {
            scope.launch {
                app.repo.updateSettings { st -> st.copy(tvMedia = CustomerTv.formatMedia(CustomerTv.parseMedia(st.tvMedia).filter { it.file != m.file })) }
                runCatching { cloud?.tvRemove(m.file) }
            }
        }, onDismiss = { removing = null })
    }
    if (pickOffers) OffersPicker(draft.offerIds, onDone = { draft = draft.copy(offerIds = it, offers = it.isNotEmpty() || draft.offers); pickOffers = false }, onDismiss = { pickOffers = false })
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier.padding(start = 4.dp, top = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
        color = AppTheme.extra.muted)
}

/** "Para abrirla en la TV": la dirección, el código y el segundo monitor (o el candado, o encenderla). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenCard(planOk: Boolean, inCloud: Boolean, link: CustomerTv.Link?, busy: Boolean, desktop: Boolean,
                     onTurnOn: () -> Unit, onRenew: () -> Unit, onOff: () -> Unit, onSecond: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val dark = ex.muted.luminanceLike() > 0.5f
    val bg = if (dark) Color(0xFF15302A) else Color(0xFFE3F3EE)
    val line = if (dark) Color(0xFF2A5A4F) else Color(0xFFB9DDD2)
    val accent = if (dark) Color(0xFF5FD0B3) else Green
    Surface(shape = RoundedCornerShape(20.dp), color = bg, border = BorderStroke(1.dp, line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                !planOk -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, null, tint = ex.muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                        Text("No viene en tu plan", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text("La pantalla para clientes no está incluida en tu plan. Puedes ver cuánto cuesta y activarla cuando quieras.", fontSize = 14.sp)
                    Button(onClick = { app.open(Screen.PayPlan) }, shape = RoundedCornerShape(12.dp)) { Text("Ver precio y activar") }
                }
                !inCloud -> {
                    Text("Para ponerla en una TV", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("La pantalla se abre por internet: el negocio tiene que trabajar en la nube (Más → Trabajar en la nube).", fontSize = 14.sp)
                }
                link == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Buscando el código…", color = ex.muted)
                }
                link.code.isBlank() -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tv, null, tint = accent, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                        Text("La pantalla está apagada", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text("Al encenderla te damos un código de 4 números para abrirla en el navegador de la TV.", fontSize = 14.sp)
                    Button(onClick = onTurnOn, enabled = !busy, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                        Text("Encender la pantalla")
                    }
                }
                else -> {
                    Text("Para abrirla en la TV", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("En el navegador de la TV (o un TV Box) entra a:", fontSize = 14.sp)
                    Text(link.address, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    Text("y escribe el código", fontSize = 14.sp)
                    Text(link.code.toCharArray().joinToString(" "), fontWeight = FontWeight.Black, fontSize = 42.sp, color = accent, letterSpacing = 4.sp)
                    Text(if (desktop) "En esta computadora también se abre en el segundo monitor." else "En la computadora de la caja también se abre en el segundo monitor.",
                        fontSize = 13.sp, color = ex.muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        if (desktop) Button(onClick = onSecond, shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                            Text("Abrir en el segundo monitor")
                        }
                        OutlinedButton(onClick = onRenew, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("Cambiar el código") }
                        TextButton(onClick = onOff, enabled = !busy) { Text("Apagar", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}

/** Para saber si el tema es oscuro sin depender de cómo se llama en el tema de la app. */
private fun Color.luminanceLike(): Float = 0.299f * red + 0.587f * green + 0.114f * blue

/** Las 4 plantillas, con una miniatura de cada una: en fila en la computadora y de dos en dos en el celular. */
@Composable
private fun TemplatePicker(selected: Int, onPick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val perRow = if (maxWidth >= 520.dp) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CustomerTv.templates.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                    row.forEach { (n, label) ->
                        val on = n == selected
                        Column(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                                .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface).clickable { onPick(n) }.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            TemplateThumb(n, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                            Spacer(Modifier.height(6.dp))
                            Text("$n · ${label.substringBefore(" (")}", fontSize = 12.5.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                lineHeight = 16.sp, textAlign = TextAlign.Center,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

/** Miniatura de una plantilla: el video (16:9) en gris oscuro y las tarjetas con sus colores. */
@Composable
private fun TemplateThumb(n: Int, modifier: Modifier) {
    val green = Color(0xFF0E7C66); val blue = Color(0xFF2563C9); val violet = Color(0xFF7A4FD1); val orange = Color(0xFFD9702A)
    val teal = Color(0xFF0B7F95); val pink = Color(0xFFC0336B)
    val light = n != 2 && n != 4
    val tint: (Color) -> Color = { c -> if (light) c.copy(alpha = 0.18f) else c.copy(alpha = 0.32f) }
    val video = Color(0xFF2B3134)
    val ticker = if (light) Color(0xFF1D2A27) else Color(0xFF0B0F11)
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(if (n == 4) Color.Black else if (light) Color(0xFFF1F3F2) else Color(0xFF15191B)).padding(if (n == 4) 0.dp else 3.dp)) {
        @Composable fun card(c: Color, m: Modifier) = Box(m.clip(RoundedCornerShape(3.dp)).background(tint(c)).border(0.6.dp, c.copy(alpha = 0.6f), RoundedCornerShape(3.dp)))
        @Composable fun screen(m: Modifier) = Box(m.clip(RoundedCornerShape(3.dp)).background(video))
        when (n) {
            1 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.fillMaxWidth().weight(0.13f).clip(RoundedCornerShape(2.dp)).background(Color.White))
                Row(Modifier.fillMaxWidth().weight(0.75f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    screen(Modifier.weight(0.7f).fillMaxHeight())
                    Column(Modifier.weight(0.3f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) { listOf(green, blue, violet, orange).forEach { card(it, Modifier.fillMaxWidth().weight(1f)) } }
                }
                Box(Modifier.fillMaxWidth().weight(0.08f).clip(RoundedCornerShape(2.dp)).background(ticker))
            }
            // Marca, hora, horario, farmacéutico y ofertas a la izquierda; el video y debajo tres tarjetas.
            2 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().weight(0.92f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Column(Modifier.weight(0.25f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(teal to 0.8f, teal to 1f, green to 1.1f, teal to 0.8f, pink to 1.9f).forEach { (c, w) -> card(c, Modifier.fillMaxWidth().weight(w)) }
                    }
                    Column(Modifier.weight(0.75f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        screen(Modifier.fillMaxWidth().weight(0.78f))
                        Row(Modifier.fillMaxWidth().weight(0.22f), horizontalArrangement = Arrangement.spacedBy(2.dp)) { listOf(blue, violet, orange).forEach { card(it, Modifier.weight(1f).fillMaxHeight()) } }
                    }
                }
                Box(Modifier.fillMaxWidth().weight(0.07f).clip(RoundedCornerShape(2.dp)).background(ticker))
            }
            // El video con la marca y las ofertas a la derecha; abajo cuatro tarjetas.
            3 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().weight(0.68f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    screen(Modifier.weight(0.67f).fillMaxHeight())
                    Column(Modifier.weight(0.33f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        card(teal, Modifier.fillMaxWidth().weight(0.28f)); card(pink, Modifier.fillMaxWidth().weight(0.72f))
                    }
                }
                Row(Modifier.fillMaxWidth().weight(0.24f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(green, blue, violet, orange).forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
                }
                Box(Modifier.fillMaxWidth().weight(0.07f).clip(RoundedCornerShape(2.dp)).background(ticker))
            }
            // Solo el video, de borde a borde.
            else -> Box(Modifier.fillMaxSize().background(Color(0xFF30383C)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.fillMaxSize(0.38f))
            }
        }
    }
}

@Composable
private fun MediaList(media: List<CustomerTv.Media>, uploads: List<Upload>, onMove: (Int, Int) -> Unit, onSeconds: (Int, Int) -> Unit, onRemove: (CustomerTv.Media) -> Unit) {
    val ex = AppTheme.extra
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp, horizontal = 10.dp)) {
        if (media.isEmpty() && uploads.isEmpty()) Text("Todavía no hay videos ni fotos. Mientras tanto, la TV muestra el nombre y el logo del negocio.",
            fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(8.dp))
        media.forEachIndexed { i, m ->
            if (i > 0) HorizontalDivider(color = ex.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val video = m.kind == CustomerTv.VIDEO
                val c = if (video) Green else Color(0xFF7A4FD1)
                Box(Modifier.size(52.dp, 36.dp).clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(if (video) Icons.Rounded.PlayArrow else Icons.Rounded.Image, null, tint = c, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                    if (video) Text("Video" + (if (m.size > 0) " · " + CustomerTv.sizeText(m.size) else ""), fontSize = 12.sp, color = ex.muted)
                    else {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            Text("Foto · ${m.seconds} s ▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = true }.padding(vertical = 2.dp))
                            DropdownMenu(open, { open = false }) {
                                CustomerTv.photoSeconds.forEach { sec -> DropdownMenuItem(text = { Text("$sec segundos") }, onClick = { open = false; onSeconds(i, sec) }) }
                            }
                        }
                    }
                }
                IconButton(onClick = { onMove(i, -1) }, enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Subir") }
                IconButton(onClick = { onMove(i, 1) }, enabled = i < media.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Bajar") }
                IconButton(onClick = { onRemove(m) }) { Icon(Icons.Rounded.DeleteOutline, "Quitar", tint = MaterialTheme.colorScheme.error) }
            }
        }
        uploads.forEach { u ->
            if (media.isNotEmpty() || uploads.first() != u) HorizontalDivider(color = ex.line)
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp)) {
                Row { Text(u.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("Subiendo ${(u.progress * 100).toInt()} %", fontSize = 12.sp, color = ex.muted) }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
            }
        }
    }
}

@Composable
private fun SideOptions(d: TvDraft, onChange: (TvDraft) -> Unit, onPickOffers: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val insurers by app.repo.insurers.collectAsState()
    val names = insurers.filter { it.active == 1L }.map { it.name }
    val phone = app.settings.phone
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        @Composable fun row(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit, extra: (@Composable () -> Unit)? = null, last: Boolean = false) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    Text(sub, fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    extra?.invoke()
                }
                Spacer(Modifier.width(8.dp))
                Switch(on, set)
            }
            if (!last) HorizontalDivider(color = ex.line)
        }
        row("Su compra en vivo", "Lo que se está cobrando y lo que cubre el seguro (sin nombre ni cédula)", d.liveCart, { onChange(d.copy(liveCart = it)) })
        row("Ofertas de la semana", if (d.offerIds.isEmpty()) "Elige los productos" else "${d.offerIds.size} ${if (d.offerIds.size == 1) "producto elegido" else "productos elegidos"}",
            d.offers, { onChange(d.copy(offers = it)); if (it && d.offerIds.isEmpty()) onPickOffers() }, extra = {
                Text("Elegir productos", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onPickOffers).padding(vertical = 2.dp))
            })
        row("Seguros que aceptamos", if (names.isEmpty()) "Agrega tus ARS en Seguros por cobrar" else "Sale de tus ARS: " + names.take(4).joinToString(", ") + if (names.size > 4) "…" else "",
            d.insurers, { onChange(d.copy(insurers = it)) })
        row("Pide por WhatsApp (QR)", phone.ifBlank { "Pon el teléfono del negocio en Configuración" }, d.whatsapp, { onChange(d.copy(whatsapp = it)) })
        row("Turnos", "\"Ahora atendemos: Turno ${app.tvLive.turn.coerceAtLeast(1)}\"", d.turns, { onChange(d.copy(turns = it)) }, extra = if (!d.turns) null else ({
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                OutlinedButton(onClick = { app.tvLive.callTurn(0) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reiniciar") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { app.tvLive.callTurn(app.tvLive.turn + 1) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text("Llamar el ${app.tvLive.turn + 1}")
                }
            }
        }), last = true)
    }
}

private val dayOptions = CustomerTv.dayGroups.map { it.first }

@Composable
private fun HoursEditor(rows: List<CustomerTv.Hours>, onChange: (List<CustomerTv.Hours>) -> Unit) {
    val ex = AppTheme.extra
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        if (rows.isEmpty()) Text("Sin horario: la tarjeta no sale.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // En el celular los días van arriba y las horas debajo (en una sola fila no caben).
            val narrow = maxWidth < 480.dp
            Column {
                rows.forEachIndexed { i, h ->
                    if (i > 0 && narrow) HorizontalDivider(color = ex.line, modifier = Modifier.padding(bottom = 8.dp))
                    val days: @Composable (Modifier) -> Unit = { m ->
                        DropdownField("Días", h.days, dayOptions, { k -> CustomerTv.dayGroups.first { it.first == k }.second },
                            { k -> if (k != null) onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(days = k) else r }) }, m, noneLabel = null)
                    }
                    if (narrow) days(Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(bottom = 8.dp)) {
                        if (!narrow) { days(Modifier.weight(1.3f).padding(top = 8.dp)); Spacer(Modifier.width(6.dp)) }
                        TimeField("Abre", h.open, Modifier.weight(1f)) { m -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(open = m) else r }) }
                        Spacer(Modifier.width(6.dp))
                        TimeField("Cierra", h.close, Modifier.weight(1f)) { m -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(close = m) else r }) }
                        IconButton(onClick = { onChange(rows.filterIndexed { j, _ -> j != i }) }, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.Rounded.Close, "Quitar") }
                    }
                }
            }
        }
        TextButton(onClick = { onChange(rows + CustomerTv.Hours(if (rows.isEmpty()) "123456" else "7", 8 * 60, if (rows.isEmpty()) 22 * 60 else 18 * 60)) }, enabled = rows.size < 7) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar días")
        }
    }
}

/** Una hora: "8:00", "20:30", "8 pm"… Se ve como 8:00 a. m. debajo. */
@Composable
private fun TimeField(label: String, minutes: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    var text by remember(minutes) { mutableStateOf(Clock.format(minutes)) }
    val parsed = Clock.parse(text)
    Column(modifier) {
        TextInput(text, { t -> text = t.take(8); Clock.parse(t)?.let(onChange) }, label, error = if (parsed == null) "Ej.: 8:00" else null)
        if (parsed != null) Text(CustomerTv.timeText(parsed), fontSize = 11.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun ServicesEditor(rows: List<CustomerTv.Service>, onChange: (List<CustomerTv.Service>) -> Unit) {
    val ex = AppTheme.extra
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        Text(if (rows.isEmpty()) "Por ejemplo: toma de presión gratis, prueba de glucosa, inyecciones." else "Sin precio sale como “Gratis”.",
            fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(bottom = 6.dp))
        rows.forEachIndexed { i, sv ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                TextInput(sv.name, { t -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(name = t.take(50)) else r }) }, "Servicio", Modifier.weight(1.6f))
                Spacer(Modifier.width(6.dp))
                MoneyInput(sv.price.takeIf { it > 0 }, { c -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(price = c ?: 0) else r }) }, "Precio", Modifier.weight(1f))
                IconButton(onClick = { onChange(rows.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Rounded.Close, "Quitar") }
            }
        }
        TextButton(onClick = { onChange(rows + CustomerTv.Service("", 0)) }, enabled = rows.size < 8) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar servicio")
        }
    }
}

/** Elegir hasta 6 productos del catálogo para "Ofertas de la semana" (salen con su precio). */
@Composable
private fun OffersPicker(selected: List<Long>, onDone: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    var q by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(selected) }
    PickerDialog("Ofertas de la semana", onDismiss) {
        Text("Elige hasta ${CustomerTv.MAX_OFFERS} productos. Salen en la TV con su foto y su precio.", fontSize = 13.sp, color = AppTheme.extra.muted,
            modifier = Modifier.padding(horizontal = 20.dp))
        SearchBox(q, { q = it }, "Buscar por nombre o código", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        val list = products.filter { it.matches(q) }.sortedByDescending { it.id in chosen }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.id }) { p ->
                val on = p.id in chosen
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                    chosen = if (on) chosen - p.id else if (chosen.size < CustomerTv.MAX_OFFERS) chosen + p.id else { app.toast("Hasta ${CustomerTv.MAX_OFFERS} productos"); chosen }
                }.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on, null)
                    ProductImage(p.imagePath, p.name, Modifier.size(44.dp), textSize = 13)
                    Spacer(Modifier.width(10.dp))
                    Text(p.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(Money.format(p.price, app.settings.currencySymbol), fontWeight = FontWeight.Bold)
                }
            }
        }
        Button(onClick = { onDone(chosen) }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(50.dp), shape = RoundedCornerShape(14.dp)) {
            Text(if (chosen.isEmpty()) "Ninguno" else "Listo (${chosen.size})", fontWeight = FontWeight.Bold)
        }
    }
}
