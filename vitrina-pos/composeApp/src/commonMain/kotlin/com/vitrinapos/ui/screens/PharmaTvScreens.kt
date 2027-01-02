package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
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
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

/**
 * Lo que se edita antes de tocar "Guardar" (los videos y fotos se guardan al momento). La farmacia usa sus opciones de
 * siempre (seguros, farmacéutico, turnos…); los demás negocios, las tarjetas de su tipo ([cards], [extra], [priced]).
 */
private data class TvDraft(
    val template: Int, val sound: Boolean, val liveCart: Boolean, val offers: Boolean, val offerIds: List<Long>, val insurers: Boolean,
    val whatsapp: Boolean, val turns: Boolean, val ticker: String, val hours: List<CustomerTv.Hours>, val services: List<CustomerTv.Service>,
    val pharmacist: String,
    val kind: String = CustomerTv.PHARMACY, val cards: List<Pair<CustomerTv.Card, Boolean>> = emptyList(), val extra: CustomerTv.Extra = CustomerTv.Extra(),
    val priced: List<CustomerTv.Priced> = emptyList(),
    /** Solo video: el logo y la hora pequeños en la esquina. */
    val corner: Boolean = false,
) {
    val pharmacy: Boolean get() = kind == CustomerTv.PHARMACY
    fun on(c: CustomerTv.Card) = cards.any { it.first == c && it.second }

    /** Otro tipo de negocio: sus tarjetas sugeridas (lo escrito en cada tarjeta se queda). */
    fun withKind(k: String) = copy(kind = k, cards = CustomerTv.cards(com.vitrinapos.data.AppSettings().copy(tvCards = ""), k))

    companion object {
        fun of(s: com.vitrinapos.data.AppSettings) = TvDraft(
            s.tvTemplate, s.tvSound, s.tvLiveCart, s.tvOffers, s.tvOfferIds.split(',').mapNotNull { it.trim().toLongOrNull() }, s.tvInsurers,
            s.tvWhatsapp, s.tvTurns, s.tvTicker, CustomerTv.parseHours(s.tvHours), CustomerTv.parseServices(s.tvServices), s.tvPharmacist,
            CustomerTv.kindOf(s), CustomerTv.cards(s), CustomerTv.parseExtra(s.tvExtra), CustomerTv.parsePriced(s.tvServices),
            s.tvCorner,
        )
    }
    fun apply(s: com.vitrinapos.data.AppSettings): com.vitrinapos.data.AppSettings {
        val base = CustomerTv.kindFor(s.businessType, s.modPharma)
        val suggested = CustomerTv.cards(s.copy(tvCards = ""), kind)
        return s.copy(
            tvTemplate = template, tvSound = sound, tvCorner = corner, tvOfferIds = offerIds.joinToString(","),
            tvTicker = ticker.lines().joinToString("\n") { it.trimEnd() }.trim(), tvHours = CustomerTv.formatHours(hours),
            tvKind = if (kind == base) "" else kind,
            tvExtra = CustomerTv.formatExtra(extra),
        ).let {
            if (pharmacy) it.copy(
                tvLiveCart = liveCart, tvOffers = offers, tvInsurers = insurers, tvWhatsapp = whatsapp, tvTurns = turns,
                tvServices = CustomerTv.formatServices(services), tvPharmacist = pharmacist.trim(),
            ) else it.copy(
                // La caja manda la compra (y el peso) solo si alguna de las dos tarjetas está encendida.
                tvLiveCart = on(CustomerTv.Card.LIVE) || on(CustomerTv.Card.SCALE),
                tvCards = if (cards == suggested) "" else CustomerTv.formatCards(cards),
                tvServices = CustomerTv.formatPriced(priced),
            )
        }
    }
}

/** Un video o una foto que se está subiendo. */
private class Upload(val title: String) { var progress by mutableStateOf(0f) }

private val Green = Color(0xFF0E7C66)

/** Qué productos se están eligiendo. */
private enum class Pick { OFFERS, HIGHLIGHTS, STAR, PRICES }

/**
 * Pantalla para clientes: cómo abrirla en la TV (dirección + código) o en el segundo monitor, el tipo de negocio, el
 * diseño, los videos y fotos que se repiten y las tarjetas que salen al lado del video. Solo el administrador.
 * [preview]: para las capturas (como si el negocio estuviera en la nube con ese código).
 */
@Composable
fun PharmaTvScreen(preview: CustomerTv.Link? = null, previewDesktop: Boolean? = null, previewOpen: CustomerTv.Card? = null) {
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
    var picking by remember { mutableStateOf<Pick?>(null) }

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
            val kinds: @Composable ColumnScope.() -> Unit = {
                KindChips(draft.kind) { k -> if (k != draft.kind) draft = draft.withKind(k) }
                // Áreas del negocio: qué área muestra la TV (o todo), y el enlace de cada área para tener una TV en cada una.
                if (app.areasOn(s)) TvAreaPicker(link)
            }
            val design: @Composable ColumnScope.() -> Unit = {
                Title("Diseño")
                TemplatePicker(draft.template) { draft = draft.copy(template = it) }
                if (draft.template == CustomerTv.FULL) {
                    Text(
                        "La TV muestra solo los videos y fotos, a pantalla completa: sin tarjetas, sin letrero y sin la compra en vivo. " +
                            "Lo demás queda guardado para cuando elijas otro diseño.",
                        fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(horizontal = 4.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Logo y hora en la esquina", fontWeight = FontWeight.SemiBold)
                            Text("Pequeños, arriba a la derecha.", fontSize = 12.sp, color = ex.muted)
                        }
                        Switch(draft.corner, { draft = draft.copy(corner = it) })
                    }
                }
                if (draft.template == CustomerTv.PRICES) PricesEditor(draft.extra, onChange = { draft = draft.copy(extra = it) }, onPick = { picking = Pick.PRICES })
            }
            val open: @Composable ColumnScope.() -> Unit = {
                OpenCard(planOk, inCloud, link, busy, previewDesktop ?: app.platform.isDesktop,
                    onTurnOn = { changeLink(false) }, onRenew = { askRenew = true }, onOff = { askOff = true },
                    onSecond = { link?.url?.let { u -> app.platform.openOnSecondScreen(u)?.let { app.toast(it) } } })
            }
            val videos: @Composable ColumnScope.() -> Unit = {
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
            // La farmacia: sus opciones de siempre.
            val pharmacySide: @Composable ColumnScope.() -> Unit = {
                Label("Al lado del video")
                SideOptions(draft, onChange = { draft = it }, onPickOffers = { picking = Pick.OFFERS })
                Label("Horario")
                HoursEditor(draft.hours) { draft = draft.copy(hours = it) }
                Label("Servicios con precio")
                ServicesEditor(draft.services) { draft = draft.copy(services = it) }
                Label("Farmacéutico de turno")
                TextInput(draft.pharmacist, { draft = draft.copy(pharmacist = it.take(60)) }, "Nombre (vacío = no sale)", placeholder = "Lic. María Gómez")
                Label("Letrero de abajo")
                TextInput(draft.ticker, { draft = draft.copy(ticker = it.take(2_000)) }, "Un mensaje por línea", singleLine = false, minLines = 3,
                    placeholder = "2x1 en vitaminas infantiles")
            }
            // Los demás negocios: las tarjetas de su tipo.
            val cardsSide: @Composable ColumnScope.() -> Unit = {
                Title("Tarjetas (para ${CustomerTv.kindTitle(draft.kind).lowercase()})")
                if (draft.template == CustomerTv.FULL || draft.template == CustomerTv.PRICES) Text(
                    if (draft.template == CustomerTv.FULL) "Con la pantalla completa no salen las tarjetas: quedan guardadas para cuando elijas otro diseño."
                    else "Con «Precios a la vista» solo salen los precios y el letrero de abajo: las demás tarjetas quedan guardadas para otro diseño.",
                    fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(horizontal = 4.dp))
                CardsEditor(draft, onChange = { draft = it }, onPick = { picking = it }, previewOpen = previewOpen)
            }
            val saveBtn: @Composable ColumnScope.() -> Unit = {
                Button(
                    onClick = { scope.launch { app.repo.updateSettings { draft.apply(it) }; app.toast("Pantalla guardada: la TV se pone al día en un minuto") } },
                    enabled = dirty, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
                ) { Text("Guardar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                if (dirty) TextButton(onClick = { draft = saved }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Deshacer los cambios") }
            }
            if (wide) Row(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    kinds(); if (draft.pharmacy) { open(); design(); videos() } else { design(); cardsSide() }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (draft.pharmacy) pharmacySide() else { open(); videos() }
                    saveBtn()
                }
            } else Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                kinds()
                if (draft.pharmacy) { open(); design(); videos(); pharmacySide() } else { design(); cardsSide(); open(); videos() }
                saveBtn()
                Spacer(Modifier.height(12.dp))
            }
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
    when (picking) {
        Pick.OFFERS -> ProductsPicker(CustomerTv.offersTitle(draft.extra, draft.kind), "Salen en la TV con su foto y su precio.", draft.offerIds, CustomerTv.MAX_OFFERS,
            onDone = { draft = draft.copy(offerIds = it, offers = it.isNotEmpty() || draft.offers); picking = null }, onDismiss = { picking = null })
        Pick.HIGHLIGHTS -> ProductsPicker("Productos destacados", "Salen en la TV con su foto y su precio.", draft.extra.highlights, CustomerTv.MAX_HIGHLIGHTS,
            onDone = { draft = draft.copy(extra = draft.extra.copy(highlights = it)); picking = null }, onDismiss = { picking = null })
        Pick.STAR -> ProductsPicker("Producto estrella", "Uno solo: sale en grande en el cuadro del video cuando no hay videos.", listOfNotNull(draft.extra.star.takeIf { it > 0 }), 1,
            onDone = { draft = draft.copy(extra = draft.extra.copy(star = it.lastOrNull() ?: 0)); picking = null }, onDismiss = { picking = null })
        Pick.PRICES -> ProductsPicker("Precios a la vista", "Salen en grande con su precio de la caja: 8 a la vez y, si eliges más, se turnan.", draft.extra.prices, CustomerTv.MAX_PRICES,
            onDone = { draft = draft.copy(extra = draft.extra.copy(prices = it)); picking = null }, onDismiss = { picking = null })
        null -> {}
    }
}

/** Título de un grupo (como en las maquetas: negrita, sin mayúsculas). */
@Composable
private fun Title(text: String) {
    Text(text, Modifier.padding(start = 4.dp, top = 6.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold)
}

/** El tipo de negocio: al cambiarlo cambian las tarjetas sugeridas. */
@Composable
private fun KindChips(selected: String, onPick: (String) -> Unit) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Solo el tipo de su negocio y "Tienda" (y el que ya eligió); con tipo Otro o sin elegir, todos.
        val app = LocalAppState.current
        val st = app.settings
        val bt = com.vitrinapos.data.BusinessType.of(st.businessType)
        val mine = CustomerTv.kindFor(st.businessType, app.pharmaOn(st))
        CustomerTv.kinds.filter { k -> bt == null || bt == com.vitrinapos.data.BusinessType.OTHER || k.key == selected || k.key == mine || k.key == CustomerTv.STORE }.forEach { k ->
            val on = k.key == selected
            Surface(
                shape = RoundedCornerShape(14.dp), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else ex.line),
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { onPick(k.key) },
            ) {
                Text("${k.emoji} ${k.title}", Modifier.padding(horizontal = 13.dp, vertical = 9.dp), fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            }
        }
    }
}

/** Lo que dice cada tarjeta debajo de su nombre: lo que ya tiene o un ejemplo. */
private fun cardSub(c: CustomerTv.Card, d: TvDraft, phone: String): String {
    val e = d.extra
    fun names(l: List<String>) = l.take(3).joinToString(", ") + if (l.size > 3) "…" else ""
    return when (c) {
        CustomerTv.Card.OFFERS -> if (d.offerIds.isEmpty()) c.hint else "${d.offerIds.size} ${if (d.offerIds.size == 1) "producto" else "productos"} con foto y precio"
        CustomerTv.Card.HIGHLIGHTS -> if (e.highlights.isEmpty()) c.hint else "${e.highlights.size} ${if (e.highlights.size == 1) "producto" else "productos"} con foto y precio"
        CustomerTv.Card.SERVICES -> d.priced.filter { it.name.isNotBlank() }.map { it.name }.takeIf { it.isNotEmpty() }?.let(::names) ?: CustomerTv.servicesHint(d.kind)
        CustomerTv.Card.REPAIRS -> CustomerTv.parsePriced(e.repairs).map { it.name }.takeIf { it.isNotEmpty() }?.let(::names) ?: "Pantalla, batería, puerto de carga…"
        CustomerTv.Card.RECHARGE -> CustomerTv.lines(e.recharges, 8).takeIf { it.isNotEmpty() }?.let(::names) ?: c.hint
        CustomerTv.Card.BRANDS -> CustomerTv.lines(e.brands, 16).takeIf { it.isNotEmpty() }?.let(::names) ?: c.hint
        CustomerTv.Card.DELIVERY -> listOf(e.deliveryTitle, e.deliveryNote).filter { it.isNotBlank() }.joinToString(" ").ifBlank { phone.ifBlank { "Pon el teléfono del negocio en Configuración" } }
        CustomerTv.Card.QUOTE -> e.quotePhone.ifBlank { phone.ifBlank { "Pon el teléfono del negocio en Configuración" } }
        CustomerTv.Card.CREDIT -> e.credit.ifBlank { c.hint }
        CustomerTv.Card.WARRANTY -> e.warranty.ifBlank { c.hint }
        CustomerTv.Card.STAR -> c.hint
        CustomerTv.Card.HOURS -> if (d.hours.isEmpty()) c.hint else d.hours.joinToString(" · ") { "${it.short} ${CustomerTv.rangeText(it, short = true)}" }
        CustomerTv.Card.TICKER -> CustomerTv.tickerLines(d.ticker).firstOrNull() ?: c.hint
        CustomerTv.Card.TURNS -> c.hint
        else -> c.hint
    }
}

/** Las tarjetas del tipo de negocio, con su color, su interruptor y (al tocarlas) lo que se escribe en cada una. */
@Composable
private fun CardsEditor(d: TvDraft, onChange: (TvDraft) -> Unit, onPick: (Pick) -> Unit, previewOpen: CustomerTv.Card? = null) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    var open by remember { mutableStateOf(previewOpen) }
    var more by remember { mutableStateOf(false) }
    val suggested = CustomerTv.suggestedCards(d.kind).map { it.first }.toSet()
    // Las tarjetas de otros negocios no salen (la regla única): las del taller con el taller, la báscula donde se pesa, las
    // cotizaciones con cotizaciones y el crédito a maestros en la ferretería. Una que ya está puesta sale siempre.
    val bt = com.vitrinapos.data.BusinessType.of(app.settings.businessType)
    fun allowed(c: CustomerTv.Card) = when (c) {
        CustomerTv.Card.REPAIRS, CustomerTv.Card.REPAIR_STATUS -> app.sees(com.vitrinapos.data.Feature.TALLER)
        CustomerTv.Card.SCALE -> app.scaleShown()
        CustomerTv.Card.QUOTE -> app.sees(com.vitrinapos.data.Feature.QUOTES)
        CustomerTv.Card.CREDIT -> bt == null || bt == com.vitrinapos.data.BusinessType.HARDWARE || bt == com.vitrinapos.data.BusinessType.OTHER
        else -> true
    }
    val cards = d.cards.filter { allowed(it.first) || it.second }
    val main = cards.filter { it.first in suggested || it.second }
    val rest = cards.filter { it !in main }
    fun set(c: CustomerTv.Card, v: Boolean) = onChange(d.copy(cards = d.cards.map { if (it.first == c) c to v else it }))
    /** Sube ([by] = -1) o baja (1) la tarjeta en la lista: la TV las muestra en ese orden. */
    fun move(c: CustomerTv.Card, by: Int) = onChange(d.copy(cards = CustomerTv.moveCard(d.cards, main.map { it.first }, c, by)))
    @Composable fun arrow(icon: androidx.compose.ui.graphics.vector.ImageVector, what: String, enabled: Boolean, onClick: () -> Unit) =
        Box(Modifier.size(28.dp, 22.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, what, tint = if (enabled) MaterialTheme.colorScheme.onSurface else ex.line, modifier = Modifier.size(17.dp))
        }
    @Composable fun row(c: CustomerTv.Card, on: Boolean, index: Int? = null) {
        val title = if (c == CustomerTv.Card.OFFERS) CustomerTv.offersTitle(d.extra, d.kind) else c.title
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line), modifier = Modifier.fillMaxWidth()) {
            Column {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == c) null else c }.padding(start = if (index != null) 4.dp else 12.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (index != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            arrow(Icons.Rounded.ArrowUpward, "Subir", index > 0) { move(c, -1) }
                            arrow(Icons.Rounded.ArrowDownward, "Bajar", index < main.size - 1) { move(c, 1) }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Box(Modifier.size(9.dp, 34.dp).clip(RoundedCornerShape(5.dp)).background(Color(c.color)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(cardSub(c, d, app.settings.phone), fontSize = 12.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(if (open == c) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = ex.muted, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Switch(on, { set(c, it) })
                }
                if (open == c) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardEditor(c, d, onChange, onPick)
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Con las flechas cambias el orden: la TV las muestra en ese orden.", fontSize = 12.5.sp, color = ex.muted)
        main.forEachIndexed { i, (c, on) -> key(c) { row(c, on, i) } }
        if (rest.isNotEmpty()) {
            TextButton(onClick = { more = !more }) {
                Text(if (more) "Menos tarjetas" else "Más tarjetas (${rest.size})"); Icon(if (more) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null)
            }
            if (more) rest.forEach { (c, on) -> row(c, on) }
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Text("💡 Las ofertas, precios y fotos salen de tu catálogo: si cambias un precio en la caja, la TV lo cambia sola.",
                Modifier.padding(12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** Lo que se escribe o se elige en cada tarjeta. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardEditor(c: CustomerTv.Card, d: TvDraft, onChange: (TvDraft) -> Unit, onPick: (Pick) -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val e = d.extra
    fun extra(x: CustomerTv.Extra) = onChange(d.copy(extra = x))
    @Composable fun note(text: String) = Text(text, fontSize = 12.5.sp, color = ex.muted)
    @Composable fun pickButton(text: String, p: Pick) = OutlinedButton(onClick = { onPick(p) }, shape = RoundedCornerShape(12.dp)) { Text(text) }
    when (c) {
        CustomerTv.Card.OFFERS -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CustomerTv.offersTitles.forEach { t ->
                    com.vitrinapos.ui.components.FlatFilterChip(CustomerTv.offersTitle(e, d.kind) == t, { extra(e.copy(offersTitle = t)) }, label = { Text(t) })
                }
            }
            pickButton(if (d.offerIds.isEmpty()) "Elegir productos" else "Cambiar productos (${d.offerIds.size})", Pick.OFFERS)
            note("Hasta ${CustomerTv.MAX_OFFERS}. Con una oferta por cantidad (2 por RD$ 200) sale el precio normal tachado.")
        }
        CustomerTv.Card.HIGHLIGHTS -> pickButton(if (e.highlights.isEmpty()) "Elegir productos" else "Cambiar productos (${e.highlights.size})", Pick.HIGHLIGHTS)
        CustomerTv.Card.STAR -> {
            val p = app.repo.products.collectAsState().value.firstOrNull { it.id == e.star }
            pickButton(p?.name ?: "Elegir el producto", Pick.STAR)
            TextInput(e.starNote, { extra(e.copy(starNote = it.take(60))) }, "Nota corta (opcional)", placeholder = "con 2 baterías")
        }
        CustomerTv.Card.LIVE -> note("Lo que se está cobrando en la caja, sin el nombre del cliente. Al terminar de cobrar vuelven las ofertas.")
        CustomerTv.Card.SCALE -> note("Sale en \"Su compra\" mientras pesas. En cada caja: Configuración → Báscula de esta caja → Mostrar el peso en la TV del cliente.")
        CustomerTv.Card.HOURS -> HoursEditor(d.hours) { onChange(d.copy(hours = it)) }
        CustomerTv.Card.DELIVERY -> {
            TextInput(e.deliveryTitle, { extra(e.copy(deliveryTitle = it.take(40))) }, "Título", placeholder = "Delivery gratis")
            TextInput(e.deliveryNote, { extra(e.copy(deliveryNote = it.take(60))) }, "Nota (opcional)", placeholder = "desde RD$ 500")
            note(if (app.settings.phone.isBlank()) "Pon el teléfono del negocio en Configuración: el QR abre tu WhatsApp." else "El QR abre tu WhatsApp: ${app.settings.phone}")
        }
        CustomerTv.Card.QUOTE -> {
            TextInput(e.quoteNote, { extra(e.copy(quoteNote = it.take(80))) }, "Texto", placeholder = "Envía tu lista y te la tenemos lista")
            TextInput(e.quotePhone, { extra(e.copy(quotePhone = it.take(20))) }, "Otro WhatsApp (opcional)", keyboard = androidx.compose.ui.text.input.KeyboardType.Phone,
                placeholder = app.settings.phone.ifBlank { "809-555-0177" })
        }
        CustomerTv.Card.PAY -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                com.vitrinapos.data.PaymentMethods.all.forEach { m ->
                    val on = e.pay.isEmpty() || m in e.pay
                    com.vitrinapos.ui.components.FlatFilterChip(on, {
                        val now = if (e.pay.isEmpty()) com.vitrinapos.data.PaymentMethods.all else e.pay
                        val next = if (on) now - m else now + m
                        if (next.isNotEmpty()) extra(e.copy(pay = if (next.size == com.vitrinapos.data.PaymentMethods.all.size) emptyList() else com.vitrinapos.data.PaymentMethods.all.filter { it in next }))
                    }, label = { Text("${CustomerTv.payIcons[m].orEmpty()} $m") })
                }
            }
            TextInput(e.payNote, { extra(e.copy(payNote = it.take(80))) }, "Nota (opcional)", placeholder = "Fiamos a clientes de la casa")
        }
        CustomerTv.Card.RECHARGE -> TextInput(e.recharges, { extra(e.copy(recharges = it.take(600))) }, "Una por línea", singleLine = false, minLines = 3,
            placeholder = "Recargas Claro · Altice · Viva\nPago de luz y agua")
        CustomerTv.Card.SERVICES -> PricedEditor(d.priced, CustomerTv.servicesHint(d.kind)) { onChange(d.copy(priced = it)) }
        CustomerTv.Card.REPAIRS -> PricedEditor(CustomerTv.parsePriced(e.repairs), "Cambio de pantalla, batería, puerto de carga") { extra(e.copy(repairs = CustomerTv.formatPriced(it))) }
        CustomerTv.Card.BRANDS -> {
            TextInput(e.brands, { extra(e.copy(brands = it.take(800))) }, "Una por línea", singleLine = false, minLines = 3, placeholder = "DeWalt\nTruper\nTropical")
            note("Vacío: salen las marcas (o laboratorios) que tienen tus productos.")
        }
        CustomerTv.Card.CREDIT -> TextInput(e.credit, { extra(e.copy(credit = it.take(160))) }, "Texto corto", singleLine = false, minLines = 2,
            placeholder = "Maestros constructores y plomeros: compra hoy y paga a fin de mes.")
        CustomerTv.Card.REPAIR_STATUS -> note("Tus clientes escanean el QR de la TV y escriben (o escanean) el código de su ticket de reparación, por ejemplo REP-0012. " +
            "Solo ven el estado y la fecha: ni su nombre, ni su teléfono, ni el equipo.")
        CustomerTv.Card.WARRANTY -> TextInput(e.warranty, { extra(e.copy(warranty = it.take(120))) }, "Texto corto", placeholder = "90 días en reparaciones · 30 días en accesorios")
        CustomerTv.Card.TURNS -> TurnSettings()
        CustomerTv.Card.TICKER -> TextInput(d.ticker, { onChange(d.copy(ticker = it.take(2_000))) }, "Un mensaje por línea", singleLine = false, minLines = 3,
            placeholder = "🛵 Llevamos a tu casa en 20 minutos")
    }
}

/** Servicios o reparaciones con su precio; "desde" para los que varían. */
@Composable
private fun PricedEditor(rows: List<CustomerTv.Priced>, hint: String, onChange: (List<CustomerTv.Priced>) -> Unit) {
    val ex = AppTheme.extra
    Text(if (rows.isEmpty()) "Por ejemplo: $hint." else "Sin precio sale como “Gratis”. Marca “desde” si el precio varía.", fontSize = 12.5.sp, color = ex.muted)
    rows.forEachIndexed { i, sv ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextInput(sv.name, { t -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(name = t.take(50)) else r }) }, "Nombre", Modifier.weight(1.5f))
            Spacer(Modifier.width(6.dp))
            MoneyInput(sv.price.takeIf { it > 0 }, { c -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(price = c ?: 0) else r }) }, "Precio", Modifier.weight(1f))
            IconButton(onClick = { onChange(rows.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Rounded.Close, "Quitar") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .clickable { onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(from = !r.from) else r }) }.padding(end = 8.dp)) {
            Checkbox(sv.from, { v -> onChange(rows.mapIndexed { j, r -> if (j == i) r.copy(from = v) else r }) })
            Text("Desde (el precio puede subir)", fontSize = 13.sp)
        }
    }
    TextButton(onClick = { onChange(rows + CustomerTv.Priced("", 0, false)) }, enabled = rows.size < 8) {
        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Agregar")
    }
}

/** "Precios a la vista": los productos que salen (hasta 16) y una nota corta para cada uno. */
@Composable
private fun PricesEditor(e: CustomerTv.Extra, onChange: (CustomerTv.Extra) -> Unit, onPick: () -> Unit) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val products by app.repo.products.collectAsState()
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
        Text("Precios a la vista", fontWeight = FontWeight.Bold)
        Text("Los precios salen de tu catálogo y se actualizan solos. Sin nota, sale la unidad (la libra, la unidad) y la oferta por cantidad.",
            fontSize = 12.5.sp, color = ex.muted)
        Spacer(Modifier.height(6.dp))
        e.prices.forEach { id ->
            val p = products.firstOrNull { it.id == id } ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                ProductImage(p.imagePath, p.name, Modifier.size(40.dp), textSize = 12)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 17.sp)
                    Text(Money.format(p.price, app.settings.currencySymbol), fontSize = 12.sp, color = ex.muted)
                }
                Spacer(Modifier.width(6.dp))
                TextInput(e.priceNotes[id.toString()].orEmpty(), { t -> onChange(e.copy(priceNotes = e.priceNotes + (id.toString() to t.take(30)))) }, "Nota",
                    Modifier.width(112.dp), placeholder = "bien fría")
                IconButton(onClick = { onChange(e.copy(prices = e.prices - id, priceNotes = e.priceNotes - id.toString())) }) { Icon(Icons.Rounded.Close, "Quitar") }
            }
        }
        OutlinedButton(onClick = onPick, shape = RoundedCornerShape(12.dp)) {
            Text(if (e.prices.isEmpty()) "Elegir productos" else "Cambiar productos (${e.prices.size} de ${CustomerTv.MAX_PRICES})")
        }
    }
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
                    Button(onClick = { app.open(Screen.ChangePlan) }, shape = RoundedCornerShape(12.dp)) { Text("Ver precio y activar") }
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

/** Los 5 diseños en una fila, con su miniatura y un nombre corto; debajo, el nombre completo del elegido. */
@Composable
private fun TemplatePicker(selected: Int, onPick: (Int) -> Unit) {
    val short = mapOf(1 to "Oscura", 2 to "Clara", 3 to "Fila", 4 to "Solo video", 5 to "Precios")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CustomerTv.templates.forEach { (n, _) ->
                val on = n == selected
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { onPick(n) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(3.dp)) {
                        TemplateThumb(n, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(short.getValue(n), fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                        color = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                }
            }
        }
        CustomerTv.templates.firstOrNull { it.first == selected }?.let { (n, label) ->
            Text("$n · $label", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/** Miniatura de una plantilla: el video en azul, las tarjetas, las ofertas y el letrero con los colores de la TV. */
@Composable
private fun TemplateThumb(n: Int, modifier: Modifier) {
    val dark = n == 1 || n == 5
    val bg = when (n) { 1 -> Color(0xFF0F2027); 4 -> Color.Black; 5 -> Color(0xFF0D1416); else -> Color(0xFFF1F5F4) }
    val cardC = if (dark) Color(0xFF1C343B) else Color.White
    val line = if (dark) Color(0x33FFFFFF) else Color(0x1A000000)
    val amber = Color(0xFFFFD166); val green = Color(0xFF0E7C66); val orange = Color(0xFFFF6B35)
    val video = Brush.linearGradient(listOf(Color(0xFF0B1A3A), Color(0xFF1F3B8A), Color(0xFF6B2FA3)))
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(if (n == 4) 0.dp else 3.dp)) {
        @Composable fun card(m: Modifier) = Box(m.clip(RoundedCornerShape(3.dp)).background(cardC).border(0.5.dp, line, RoundedCornerShape(3.dp)))
        /** La tarjeta de ofertas: rayitas de colores (los cuadritos) y el precio. */
        @Composable fun offers(m: Modifier) = Column(m.clip(RoundedCornerShape(3.dp)).background(cardC).padding(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(Color(0xFFC0393B), Color(0xFF3B4CC0), Color(0xFF556677), Color(0xFF1C8F6A)).forEach { c ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(1.dp)).background(c))
                    Box(Modifier.weight(1f).height(2.dp).background(line))
                    Box(Modifier.width(5.dp).height(2.dp).background(if (dark) amber else green))
                }
            }
        }
        @Composable fun screen(m: Modifier) = Box(m.clip(RoundedCornerShape(3.dp)).background(video), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.fillMaxSize(0.4f))
        }
        @Composable fun ticker(c: Color, m: Modifier) = Box(m.clip(RoundedCornerShape(2.dp)).background(c))
        when (n) {
            // Marca, hora y ofertas a la izquierda; el video y debajo tres tarjetas; letrero amarillo.
            1 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().weight(0.92f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Column(Modifier.weight(0.29f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        card(Modifier.fillMaxWidth().weight(0.16f)); card(Modifier.fillMaxWidth().weight(0.16f)); offers(Modifier.fillMaxWidth().weight(0.68f))
                    }
                    Column(Modifier.weight(0.71f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        screen(Modifier.fillMaxWidth().weight(0.77f))
                        Row(Modifier.fillMaxWidth().weight(0.23f), horizontalArrangement = Arrangement.spacedBy(2.dp)) { repeat(3) { card(Modifier.weight(1f).fillMaxHeight()) } }
                    }
                }
                ticker(amber, Modifier.fillMaxWidth().weight(0.07f))
            }
            // Barra blanca arriba, el video grande y la columna a la derecha; letrero verde.
            2 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                card(Modifier.fillMaxWidth().weight(0.11f))
                Row(Modifier.fillMaxWidth().weight(0.81f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    screen(Modifier.weight(0.67f).fillMaxHeight())
                    Column(Modifier.weight(0.33f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        offers(Modifier.fillMaxWidth().weight(0.55f)); card(Modifier.fillMaxWidth().weight(0.22f)); card(Modifier.fillMaxWidth().weight(0.23f))
                    }
                }
                ticker(green, Modifier.fillMaxWidth().weight(0.07f))
            }
            // El video con la marca y las ofertas a la derecha; abajo cuatro tarjetas; letrero amarillo.
            3 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().weight(0.66f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    screen(Modifier.weight(0.67f).fillMaxHeight())
                    Column(Modifier.weight(0.33f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        card(Modifier.fillMaxWidth().weight(0.2f)); offers(Modifier.fillMaxWidth().weight(0.8f))
                    }
                }
                Row(Modifier.fillMaxWidth().weight(0.25f), horizontalArrangement = Arrangement.spacedBy(2.dp)) { repeat(4) { card(Modifier.weight(1f).fillMaxHeight()) } }
                ticker(amber, Modifier.fillMaxWidth().weight(0.07f))
            }
            // Precios a la vista: tres columnas por categoría, con su barra de color; letrero naranja.
            5 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.fillMaxWidth().weight(0.12f))
                Row(Modifier.fillMaxWidth().weight(0.8f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(Color(0xFF2563C9), Color(0xFF7A4FD1), green).forEach { c ->
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Box(Modifier.fillMaxWidth().weight(0.16f).clip(RoundedCornerShape(2.dp)).background(c))
                            repeat(5) {
                                Row(Modifier.fillMaxWidth().weight(0.12f), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.fillMaxHeight().aspectRatio(1f).clip(RoundedCornerShape(1.dp)).background(c.copy(alpha = 0.45f)))
                                    Box(Modifier.weight(1f).height(2.dp).background(line))
                                    Box(Modifier.width(5.dp).height(3.dp).background(if (it == 0) amber else Color.White))
                                }
                            }
                        }
                    }
                }
                ticker(orange, Modifier.fillMaxWidth().weight(0.08f))
            }
            // Solo el video, de borde a borde.
            else -> Box(Modifier.fillMaxSize().background(video), contentAlignment = Alignment.Center) {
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

/** Elegir productos del catálogo (hasta [max]; con 1, tocar otro lo cambia). Salen con su precio de la caja. */
@Composable
private fun ProductsPicker(title: String, sub: String, selected: List<Long>, max: Int, onDone: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val products by app.repo.products.collectAsState()
    var q by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(selected) }
    PickerDialog(title, onDismiss) {
        Text(if (max == 1) sub else "Elige hasta $max productos. $sub", fontSize = 13.sp, color = AppTheme.extra.muted,
            modifier = Modifier.padding(horizontal = 20.dp))
        SearchBox(q, { q = it }, "Buscar por nombre o código", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        val list = products.filter { it.matches(q) }.sortedByDescending { it.id in chosen }
        TouchLazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.id }) { p ->
                val on = p.id in chosen
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                    chosen = when {
                        on -> chosen - p.id
                        max == 1 -> listOf(p.id)
                        chosen.size < max -> chosen + p.id
                        else -> { app.toast("Hasta $max productos"); chosen }
                    }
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


/** Pantalla para clientes con áreas: "Todo el negocio · Colmado · Ferretería" y el enlace de la TV de cada área. */
@Composable
private fun TvAreaPicker(link: CustomerTv.Link?) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val areas = app.activeAreas()
    Title("Qué área muestra")
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AreaChip(null, "Todo el negocio", s.tvArea == 0L || areas.none { it.id == s.tvArea }) { scope.launch { app.repo.updateSettings { it.copy(tvArea = 0) } } }
        areas.forEach { a -> AreaChip(a, a.name, s.tvArea == a.id) { scope.launch { app.repo.updateSettings { it.copy(tvArea = a.id) } } } }
    }
    Text("La TV muestra las ofertas, los precios y los productos de esa área, con su nombre debajo del nombre del negocio.",
        fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 4.dp))
    val url = link?.url?.takeIf { it.isNotBlank() }
    if (url != null && areas.size > 1) {
        Text("Una TV en cada área: abre en cada TV el enlace de su área.", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
        areas.forEach { a ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AreaDot(a, 9.dp); Spacer(Modifier.width(8.dp))
                Text("${a.name}: ", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("$url.a${a.id}", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}
