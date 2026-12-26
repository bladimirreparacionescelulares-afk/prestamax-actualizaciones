package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.MkpluFile
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Scale
import com.vitrinapos.data.RongtaNet
import com.vitrinapos.data.Rongta
import com.vitrinapos.data.ScaleBackup
import com.vitrinapos.data.ScaleBackups
import com.vitrinapos.data.ScaleMode
import com.vitrinapos.data.ScaleOutput
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.Time
import com.vitrinapos.data.Txp
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.infoColors
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Enviar productos a la báscula de etiquetas (Merkato MK-LPS1 / Rongta RLS1000) =================

/** Para las capturas: abrir "Traer de la báscula" con un archivo ya leído, la ventana de envío o la prueba de conexión. */
object ScaleSendPreview {
    var importFile: ByteArray? = null
    var job: ScaleJob? = null
    var ipResult: Pair<Boolean, String>? = null
    /** Los que se tocaron al abrir (cambia su marca: lo que se marca solo es lo que cambió, o todo sin IP). */
    var toggled: Set<Long>? = null
    /** Abrir con la pregunta "Vas a enviar 14 de 18…" a la vista (sin IP). */
    var confirm = false
    /** Abrir con la pregunta de "Reemplazar todo en la báscula" a la vista. */
    var replace = false
    /** Abrir con el menú ⋮ abierto (en el celular). */
    var menu = false
    /** Abrir con la ventana "Hoja del teclado" o "Lista de la báscula" a la vista. */
    var keyboard = false
    var list = false
    /** La ventana de "Enviando" de "Enviar ahora" (al guardar un producto). */
    var askJob: ScaleJob? = null
    /** Para las pruebas: una báscula de mentira en vez de la de la IP. */
    var link: com.vitrinapos.data.ScaleLink? = null
    /** Abrir "Traer de la báscula" con estos ya unidos ("Sí, unir"). */
    var importJoin: Map<Int, Long> = emptyMap()
    /** Abrir "Báscula en la red" con "Buscar en la red" así (buscando, encontró o no encontró). */
    var scan: ScaleScanState? = null
    /** Para las pruebas: las redes de este equipo y la búsqueda (en vez de las de verdad). */
    var scanNets: (() -> List<com.vitrinapos.data.ScaleScan.Subnet>)? = null
    var scanHosts: (suspend (List<String>, (Int, Int) -> Unit) -> List<String>)? = null
    /**
     * Para las pruebas: el puerto de una báscula de mentira en este equipo (con la IP 127.0.0.1). Este, [dotEveryMs] y
     * [dotCheck] no se borran con [reset] (la pantalla lo llama al cerrar sus ventanas): las pruebas los quitan al final.
     */
    var port: Int? = null
    /** Para las pruebas: cada cuánto se vuelve a probar la conexión (la bolita de la IP) y cómo (en vez de la red). */
    var dotEveryMs: Long? = null
    var dotCheck: (suspend (String) -> Boolean)? = null
    /** Abrir con "Copias de la báscula" a la vista (y con la pregunta de devolver la primera). */
    var backups = false
    var restoreAsk = false
    /** Abrir con "No pude leer la báscula para guardar una copia" a la vista. */
    var backupFailed = false
    fun reset() {
        importFile = null; job = null; ipResult = null; toggled = null; confirm = false; replace = false; menu = false; askJob = null; link = null; importJoin = emptyMap()
        keyboard = false; list = false
        scan = null; scanNets = null; scanHosts = null; backups = false; restoreAsk = false; backupFailed = false
    }
}

/**
 * La báscula hace una cosa a la vez: enviar, guardar una copia, devolverla o probar la conexión van de a uno ([lock]).
 * [sending]: cuántos envíos hay (o esperan): mientras tanto no se prueba la conexión en segundo plano.
 */
object ScaleBusy {
    val lock = kotlinx.coroutines.sync.Mutex()
    val sending = kotlinx.coroutines.flow.MutableStateFlow(0)

    suspend fun <T> run(block: suspend () -> T): T {
        sending.update { it + 1 }
        try { return lock.withLock { block() } } finally { sending.update { it - 1 } }
    }
}

/** La báscula de la IP guardada (o la de mentira de las pruebas, en [ScaleSendPreview.port]). */
fun com.vitrinapos.AppState.scaleNet(ip: String = settingsNow.scaleIp.trim(), timeoutMs: Int = 1000, retries: Int = 3): RongtaNet =
    RongtaNet(ip, ScaleSendPreview.port ?: Rongta.PORT, timeoutMs, retries)

/** Las copias de la báscula de este equipo (no van a la nube). */
fun com.vitrinapos.AppState.scaleBackups(): ScaleBackups = ScaleBackups(java.io.File(platform.dataDir, "bascula-copias"))

/**
 * Antes de "Reemplazar todo" (y de devolver una copia): lee la báscula tal cual y guarda la copia en este equipo (las
 * últimas 5). Con una báscula de mentira que no sabe copiar (pruebas viejas) no se guarda nada. Lanza un error si la
 * báscula no deja leer su tabla.
 */
suspend fun com.vitrinapos.AppState.backupScale(): ScaleBackup? {
    val fake = ScaleSendPreview.link
    if (fake != null && fake !is RongtaNet) return null
    return ScaleBusy.run {
        val b = ((fake as? RongtaNet) ?: scaleNet()).backup()
        withContext(platform.io) { scaleBackups().save(b) }
        b
    }
}

/**
 * "Devolver la báscula a como estaba": manda la copia [b] tal cual (reemplaza todo), comprueba y anota lo que quedó en la
 * báscula como enviado ([ScaleSend.restoredSent]); los productos de Vitrina no cambian.
 */
suspend fun com.vitrinapos.AppState.restoreScale(b: ScaleBackup, progress: (Int, Int) -> Unit): ScaleSend.SendNote {
    val out = ScaleBusy.run {
        val link = ScaleSendPreview.link as? RongtaNet ?: scaleNet()
        link.restore(b, progress)
    }
    val failed = (out as? ScaleOutput.Sent)?.failed.orEmpty().map { it.code }.toSet()
    val items = ScaleSend.restoredSent(b.rows().filter { it.code !in failed }, repo.products.value)
    if (items.isNotEmpty() || repo.scaleSent.value.isNotEmpty()) repo.markScaleSent(items, replace = true)
    val note = ScaleSend.sentNote(out, ScaleMode.REPLACE)
    return if (note.tone == ScaleSend.Tone.OK) note.copy(text = "Listo: la báscula quedó como estaba ${whenText(b.takenAt)}") else note
}

/** Lo que se está haciendo con la báscula por la red: "Enviando 14 productos… 6/14", y cómo terminó. */
/** [tone]: cómo terminó un envío ([result]): bien, sin poder comprobar o la báscula no guardó algo. */
/** [noFile]: si falla, no se ofrece el archivo para MKPLU (al guardar o devolver una copia no sirve). */
data class ScaleJob(val title: String, val done: Int = 0, val total: Int = 0, val result: String? = null, val error: String? = null, val reading: Boolean = false,
                    val tone: ScaleSend.Tone = ScaleSend.Tone.OK, val noFile: Boolean = false)

/**
 * "Buscar en la red": [running] mientras busca ([done] de [total] equipos), en qué redes ([nets], "192.168.1.x"; vacío al
 * terminar = este equipo no está en una red del local) y las básculas que encontró ([found], null mientras busca).
 */
data class ScaleScanState(val running: Boolean = true, val done: Int = 0, val total: Int = 254, val nets: List<String> = emptyList(), val found: List<String>? = null) {
    val netsText get() = nets.joinToString(", ").ifEmpty { "la red" }
}

/** Lo que se agrega al aviso cuando la caja se ajustó sola para leer las etiquetas de la báscula. */
const val LABELS_AUTO_TEXT = "La caja ya lee las etiquetas de esta báscula (empiezan con 22, peso con 2 decimales)"

/**
 * Después de hablar bien con la báscula (probar, enviar o traer): si la caja todavía no lee sus etiquetas y es seguro
 * cambiarlo ([ScaleSend.autoLabels]), se ajusta sola. Devuelve true si se ajustó (para decirlo en el aviso).
 */
suspend fun com.vitrinapos.AppState.autoScaleLabels(): Boolean {
    if (ScaleSend.autoLabels(settingsNow) == null || !can(Permission.SETTINGS)) return false
    return runCatching { repo.updateSettings { ScaleSend.autoLabels(it) ?: it } }.isSuccess
}

/** Sin la IP de la báscula, al guardar un producto por peso que cambió. */
const val REMIND_SCALE_TEXT = "Recuerda enviarlo a la báscula (Inventario → Báscula)"

/**
 * Al guardar un producto: qué toca con la báscula ([ScaleSend.afterSave]), si el plan trae la báscula y este usuario
 * puede enviarle productos.
 */
fun com.vitrinapos.AppState.scaleAfterSave(before: com.vitrinapos.db.Product?, after: com.vitrinapos.db.Product): ScaleSend.AfterSave =
    if (planLock(Screen.ScaleSend) != null || !allows(Screen.ScaleSend)) ScaleSend.AfterSave.NONE
    else ScaleSend.afterSave(before, after, settingsNow)

/**
 * Directo por la red: manda [items] a la báscula ([mode]: actualizar solo estos o reemplazar todo), comprueba que quedó,
 * anota lo que quedó ("Último envío") y ajusta la caja si hace falta. Devuelve cómo terminó, ya con el aviso de la caja.
 */
suspend fun com.vitrinapos.AppState.sendToScale(items: List<Pair<ScaleSend.Row, com.vitrinapos.data.ScaleItem>>, mode: ScaleMode, single: Boolean = false,
                                                progress: (Int, Int) -> Unit): ScaleSend.SendNote {
    val s = settingsNow
    // Una báscula de mentira (pruebas) no es la de la red: no espera su turno.
    val fake = ScaleSendPreview.link
    val out = if (fake != null && fake !is RongtaNet) ScaleSend.sendAndMark(repo, fake, items, ScaleSend.prefix(s), mode, progress)
    else ScaleBusy.run { ScaleSend.sendAndMark(repo, fake ?: scaleNet(), items, ScaleSend.prefix(s), mode, progress) }
    val note = ScaleSend.sentNote(out, mode, single)
    return if (autoScaleLabels()) note.copy(text = note.text + ".\n$LABELS_AUTO_TEXT.") else note
}

/**
 * Manda [ids] a la báscula sin abrir ninguna ventana (con "Actualizar": lo demás se queda igual) y dice cómo terminó en
 * una pastilla arriba. Lo usan el aviso de precio viejo en Vender, "Enviar solo al cambiar un precio" y "Editar en hoja".
 */
fun com.vitrinapos.AppState.sendToScaleQuietly(ids: Collection<Long>) {
    scope.launch {
        // Los recién guardados se leen de la base: la lista de productos se pone al día un momento después y tendría el precio de antes.
        val fresh = ids.mapNotNull { id -> runCatching { repo.productById(id) }.getOrNull() }.associateBy { it.id }
        val list = repo.products.value.map { fresh[it.id] ?: it } + fresh.values.filter { f -> repo.products.value.none { it.id == f.id } }
        val items = ScaleSend.itemsFor(list, ids.toSet(), settingsNow.scaleCodeLen)
        if (items.isEmpty()) { toastError("No se pudo enviar a la báscula: ese producto no se puede enviar"); return@launch }
        val what = if (items.size == 1) items.single().first.name else "${items.size} productos"
        runCatching { sendToScale(items, ScaleMode.UPDATE, single = items.size == 1) { _, _ -> } }
            .onSuccess { note ->
                when (note.tone) {
                    ScaleSend.Tone.OK -> toast("Listo: $what ya ${if (items.size == 1) "está" else "están"} en la báscula")
                    ScaleSend.Tone.WARN -> toastError("Se envió $what, pero no se pudo comprobar. Revísalo en la báscula")
                    ScaleSend.Tone.FAIL -> toastError(note.text.substringBefore(" Usa \"").substringBefore(" Prueba otra"))
                }
            }
            .onFailure { e ->
                toastError(if (e.message == null || e.message == RongtaNet.NO_ANSWER) "No se pudo enviar a la báscula: no responde. Revisa que esté encendida y en la misma red"
                    else "No se pudo enviar a la báscula: ${e.message}")
            }
    }
}

/** Se puede mandar a la báscula desde aquí: el plan la trae y este usuario puede enviarle productos. */
fun com.vitrinapos.AppState.canSendToScale(): Boolean = planLock(Screen.ScaleSend) == null && allows(Screen.ScaleSend)

/**
 * Después de guardar productos por peso que cambiaron (nombre, precio, días o número) sin la ficha, como en "Editar en
 * hoja": con la IP, "Enviar 3 cambios a la báscula" en la pastilla (o se mandan solos con "Enviar solo al cambiar un
 * precio"); sin IP y leyendo etiquetas, el recordatorio. [saved]: lo que se dice de lo guardado.
 */
fun com.vitrinapos.AppState.offerScaleSend(ids: List<Long>, saved: String) {
    val s = settingsNow
    if (ids.isEmpty() || !canSendToScale()) { toast(saved); return }
    when {
        ScaleSend.hasIp(s) && s.scaleAutoSend -> { toast(saved); sendToScaleQuietly(ids) }
        ScaleSend.hasIp(s) -> toastAction(saved, "Enviar ${ids.size} ${if (ids.size == 1) "cambio" else "cambios"} a la báscula", ms = 10_000) { sendToScaleQuietly(ids) }
        s.scaleOn -> toast("$saved. $REMIND_SCALE_TEXT", "Abrir") { if (current != Screen.ScaleSend) open(Screen.ScaleSend) }
        else -> toast(saved)
    }
}

/**
 * Los avisos de precio viejo en Vender: uno por producto cada [WINDOW_MS] (10 minutos), para no repetirlo con cada
 * etiqueta del mismo producto.
 */
object ScaleOldPriceAlerts {
    const val WINDOW_MS = 10 * 60_000L
    private val last = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    fun allow(productId: Long, now: Long): Boolean {
        val prev = last[productId]
        if (prev != null && now - prev < WINDOW_MS) return false
        last[productId] = now
        return true
    }
    fun reset() = last.clear()
}

/**
 * En Vender, al escanear una etiqueta de la báscula ([r], ya agregada y cobrada con el precio de Vitrina): si la báscula
 * tiene un precio viejo de ese producto ([ScaleSend.staleLabel]), "La báscula tiene un precio viejo en … · Actualizar".
 * Actualizar manda solo ese producto en segundo plano (sin IP, abre "Enviar a la báscula").
 */
fun com.vitrinapos.AppState.scaleOldPriceAlert(r: com.vitrinapos.data.Scale.Read.Ok) {
    val sent = repo.scaleSent.value.firstOrNull { it.productId == r.product.id }
    if (!ScaleSend.staleLabel(r, sent)) return
    if (!ScaleOldPriceAlerts.allow(r.product.id, Time.now())) return
    val name = r.product.fullNameText()
    if (!canSendToScale()) { toastError("La báscula tiene un precio viejo en $name. Se cobra el de Vitrina"); return }
    toastAction("La báscula tiene un precio viejo en $name", "Actualizar", ms = 8_000) {
        if (!ScaleSend.hasIp(settingsNow)) { if (current != Screen.ScaleSend) open(Screen.ScaleSend) } else sendToScaleQuietly(listOf(r.product.id))
    }
}

/** Lo que dice "Reemplazar todo en la báscula" debajo (en el menú y en su tarjeta). */
const val REPLACE_HINT = "Borra de la báscula lo que no esté aquí. Úsalo para dejarla igual a Vitrina."

/** "Precio cambió" ámbar, "Nuevo" azul, "Igual" gris. */
@Composable
private fun statusColors(st: ScaleSend.Status): Pair<Color, Color> = when (st) {
    ScaleSend.Status.PRICE, ScaleSend.Status.OTHER -> AppTheme.extra.warn to AppTheme.extra.warnSoft
    ScaleSend.Status.NEW -> infoColors()
    ScaleSend.Status.SAME -> AppTheme.extra.muted to MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
}

@Composable
private fun StatusTag(st: ScaleSend.Status, short: Boolean = false) {
    val (fg, bg) = statusColors(st)
    Pill(if (short && st == ScaleSend.Status.PRICE) "Cambió" else st.label, fg, bg)
}

/** El número de báscula en su cuadrito ("1", o "—" si todavía no tiene). */
@Composable
private fun CodeChip(code: String) {
    Box(
        Modifier.width(34.dp).clip(RoundedCornerShape(7.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) { Text(code.toIntOrNull()?.toString() ?: "—", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

private fun daysText(d: Long) = when { d <= 0 -> "—"; d == 1L -> "1 día"; else -> "$d días" }

/** "hoy 7:42 p. m.", "ayer 9:10 a. m." o "5 dic 7:42 p. m.". */
private fun whenText(ms: Long) = Time.relativeDay(ms).let { if (it == "Hoy" || it == "Ayer") it.lowercase() else it } + " " + Time.time(ms)

@Composable
private fun PriceText(r: ScaleSend.Row, big: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        r.oldPrice?.let {
            Text(if (big) Money.plain(it) else Money.plain(it).removeSuffix(".00"), fontSize = 11.5.sp, color = AppTheme.extra.muted,
                textDecoration = TextDecoration.LineThrough, maxLines = 1)
            Spacer(Modifier.width(5.dp))
        }
        Text(if (r.price > 0) Money.plain(r.price) else "Sin precio", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1,
            color = if (r.price > 0) MaterialTheme.colorScheme.onSurface else AppTheme.extra.danger)
    }
}

@Composable
private fun StatCardTone(title: String, value: String, sub: String, tone: Int?, modifier: Modifier) {
    val ex = AppTheme.extra
    val (ifg, ibg) = infoColors()
    val (fg, bg, border) = when (tone) {
        1 -> Triple(ex.warn, ex.warnSoft, ex.warn.copy(alpha = 0.35f))
        2 -> Triple(ifg, ibg, ifg.copy(alpha = 0.3f))
        else -> Triple(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.surface, ex.line)
    }
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = bg, border = BorderStroke(1.dp, border)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(title, fontSize = 13.sp, color = if (tone == null) ex.muted else fg.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            FitText(value, 26.sp, Modifier.fillMaxWidth(), fontWeight = FontWeight.ExtraBold, color = fg, minSize = 18.sp)
            if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = if (tone == null) ex.muted else fg.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ScaleSendScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val files = rememberFileExchange()
    val products by app.repo.products.collectAsState()
    val sentList by app.repo.scaleSent.collectAsState()
    val sent = remember(sentList) { sentList.associateBy { it.productId } }
    val rows = remember(products, sent) { ScaleSend.rows(products, sent) }
    val direct = ScaleSend.hasIp(s)
    // Lo que se marca solo: con la IP, lo que cambió desde el último envío (Nuevo, Precio cambió, Cambió), porque
    // "Actualizar" no borra nada; sin IP, todo (el archivo es para "Descargar PLU", que reemplaza todo). [toggled]: los que
    // la persona tocó (les cambia la marca). Vuelve a quedar así después de enviar.
    var toggled by remember { mutableStateOf(emptySet<Long>()) }
    val base = if (direct) ScaleSend.changedPicked(rows) else ScaleSend.defaultPicked(rows)
    val picked = ScaleSend.picked(rows, toggled, base)
    var saving by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<Txp.Parsed?>(null) }
    val prefix = ScaleSend.prefix(s)
    val canImport = app.can(Permission.CATALOG_EDIT)
    val lastSent = sentList.maxByOrNull { it.sentAt }
    val sendable = rows.filter { it.problem == null }
    val toSend = sendable.count { it.product.id in picked }
    val weighed = rows.count { it.weighed }
    val priceCount = rows.count { it.weighed && it.status == ScaleSend.Status.PRICE }
    val newCount = rows.count { it.weighed && it.status == ScaleSend.Status.NEW }
    val noCode = rows.count { it.weighed && it.code.isBlank() }
    val otherUnits = rows.any { it.weighed && Scale.norm(it.product.unit) != "lb" }
    var job by remember { mutableStateOf<ScaleJob?>(null) }
    // "Vas a enviar 14 de 18…": lo que dice y lo que se hace si sigue.
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    // "Reemplazar todo en la báscula": lo que se manda y lo que se borra.
    var replaceAsk by remember { mutableStateOf<String?>(null) }
    // "No pude leer la báscula para guardar una copia. ¿Reemplazar igual?": lo que se hace si sigue.
    var backupFailed by remember { mutableStateOf<(() -> Unit)?>(null) }
    // "Copias de la báscula" y la copia que se va a devolver (pregunta antes).
    var backupsOpen by remember { mutableStateOf(false) }
    var restoreAsk by remember { mutableStateOf<ScaleBackup?>(null) }
    val canEdit = app.can(Permission.CATALOG_EDIT)
    val openProduct: ((Long) -> Unit)? = if (canEdit) { id -> app.open(Screen.ProductForm(id)) } else null
    fun newProduct() = app.open(Screen.ProductForm(weighed = true))
    // La hoja del teclado y la lista: los productos con número, cada uno en su tecla (el número).
    val keyItems = remember(rows, s.scaleCodeLen) { com.vitrinapos.data.ScaleKeyboard.items(rows, s.scaleCodeLen) }
    var keyboardOpen by remember { mutableStateOf(ScaleSendPreview.keyboard) }
    var listOpen by remember { mutableStateOf(ScaleSendPreview.list) }

    LaunchedEffect(Unit) {
        ScaleSendPreview.importFile?.let { importing = Txp.parse(it) }
        ScaleSendPreview.job?.let { job = it }
        ScaleSendPreview.toggled?.let { ids -> toggled = ids }
        if (ScaleSendPreview.confirm) ScaleSend.dropWarning(rows, ScaleSend.picked(rows, toggled, base))?.let { confirm = it to {} }
        if (ScaleSendPreview.replace) replaceAsk = ScaleSend.replaceWarning(rows, sentList)
        if (ScaleSendPreview.backups) backupsOpen = true
        if (ScaleSendPreview.restoreAsk) restoreAsk = withContext(app.platform.io) { app.scaleBackups().list().firstOrNull() }
        if (ScaleSendPreview.backupFailed) backupFailed = {}
    }

    // Se lee lo marcado en el momento del toque (no lo que había al dibujar): Compose puede guardar el toque viejo de una
    // fila y, con la lista vieja, marcar uno desmarcaba el anterior.
    val rowsNow by rememberUpdatedState(rows)
    val baseNow by rememberUpdatedState(base)
    fun toggle(id: Long) { toggled = if (id in toggled) toggled - id else toggled + id }
    fun markAll() {
        val ids = ScaleSend.defaultPicked(rowsNow)
        val all = ids.isNotEmpty() && ScaleSend.picked(rowsNow, toggled, baseNow).containsAll(ids)
        // Marcar todos: se tocan los que no se marcan solos; desmarcar todos: los que sí.
        toggled = if (all) baseNow.intersect(ids) else ids - baseNow
    }

    /** Sin IP, el archivo es para "Descargar PLU" (reemplaza todo): si hay desmarcados, primero se avisa cuáles se borran. */
    fun guarded(action: () -> Unit) {
        val warning = if (direct) null else ScaleSend.dropWarning(rowsNow, ScaleSend.picked(rowsNow, toggled, baseNow))
        if (warning == null) action() else confirm = warning to action
    }

    /** Lo marcado, con número para los que no tenían (null si no hay nada que mandar). */
    fun picks(): List<Pair<ScaleSend.Row, com.vitrinapos.data.ScaleItem>>? {
        val items = ScaleSend.items(rows, picked, ScaleSend.assignCodes(rows, picked, products, s.scaleCodeLen))
        if (items.isEmpty()) { app.toast("Marca por lo menos un producto"); return null }
        return items
    }

    /**
     * Directo por la red. [ScaleMode.UPDATE] ("Actualizar en la báscula"): manda solo lo marcado y no borra nada.
     * [ScaleMode.REPLACE] ("Reemplazar todo en la báscula"): manda todo lo que se puede enviar y la báscula queda igual a Vitrina.
     */
    fun sendDirect(mode: ScaleMode) {
        if (saving) return
        val items = when (mode) {
            ScaleMode.REPLACE -> ScaleSend.allItems(products, s.scaleCodeLen).takeIf { it.isNotEmpty() } ?: run { app.toast("No hay productos por peso para enviar"); return }
            ScaleMode.UPDATE -> picks() ?: return
        }
        saving = true
        job = ScaleJob(if (items.size == 1) "Enviando 1 producto…" else "Enviando ${items.size} productos…", 0, items.size)
        scope.launch {
            runCatching {
                app.sendToScale(items, mode) { d, t -> job = job?.copy(done = d, total = t) }
            }.onSuccess { note ->
                job = job?.copy(done = items.size, result = note.text, tone = note.tone); toggled = emptySet()
            }.onFailure { job = job?.copy(error = it.message ?: RongtaNet.NO_ANSWER) }
            saving = false
        }
    }

    /**
     * Antes de reemplazar todo (o de devolver una copia): guarda una copia de lo que tiene la báscula en este equipo y
     * sigue con [then]. Si no puede leerla, pregunta "¿Reemplazar igual?".
     */
    fun backupThen(then: () -> Unit) {
        if (saving) return
        saving = true
        job = ScaleJob("Guardando una copia de la báscula…", reading = true, noFile = true)
        scope.launch {
            val ok = runCatching { app.backupScale() }.isSuccess
            saving = false
            job = null
            if (ok) then() else backupFailed = then
        }
    }

    /** "Devolver la báscula a como estaba": manda la copia tal cual y comprueba. */
    fun restore(b: ScaleBackup) {
        if (saving) return
        saving = true
        job = ScaleJob("Devolviendo la báscula a como estaba…", 0, b.rows().size, noFile = true)
        scope.launch {
            runCatching { app.restoreScale(b) { d, t -> job = job?.copy(done = d, total = t) } }
                .onSuccess { note -> job = job?.copy(done = job?.total ?: 0, result = note.text, tone = note.tone); toggled = emptySet() }
                .onFailure { job = job?.copy(error = it.message ?: RongtaNet.NO_ANSWER) }
            saving = false
        }
    }

    /**
     * Prepara el archivo para MKPLU: le pone número a los que no tienen, anota lo enviado y lo deja en Descargas (o lo
     * comparte). Sin IP lleva lo marcado (como siempre); con IP es el respaldo y lleva todo, como un archivo completo.
     */
    fun prepare(share: Boolean) {
        if (saving) return
        val items = (if (direct) ScaleSend.allItems(products, s.scaleCodeLen).takeIf { it.isNotEmpty() } else null) ?: picks() ?: return
        saving = true
        scope.launch {
            runCatching {
                val out = MkpluFile.send(items.map { it.second }, prefix)
                app.repo.markScaleSent(ScaleSend.sentItems(items))
                val auto = app.autoScaleLabels()
                when (out) {
                    is ScaleOutput.FileToOpen -> {
                        val dir = (if (share) null else app.platform.downloadsDir()) ?: app.repo.docsDir
                        val f = withContext(app.platform.io) { java.io.File(dir, out.name).also { it.writeBytes(out.bytes) } }
                        if (share || app.platform.downloadsDir() == null) {
                            app.platform.shareFile(f, out.mime, "Productos para la báscula")
                            "Listo: comparte ${out.name} y ábrelo en MKPLU"
                        } else "Listo: ${out.name} está en Descargas. Ábrelo en MKPLU"
                    }
                    is ScaleOutput.Sent -> "Listo: ${out.count} productos en la báscula"
                } + if (auto) ". $LABELS_AUTO_TEXT" else ""
            }.onSuccess { app.toast(it); toggled = emptySet() }.onFailure { app.toast(it.message ?: "No se pudo preparar el archivo") }
            saving = false
        }
    }

    fun pickFile() {
        var bytes: ByteArray? = null
        files.openNamed(arrayOf("application/x-txp", "text/plain", "*/*"), { _, input -> bytes = input.readBytes() }) { ok ->
            val b = bytes
            if (!ok || b == null) return@openNamed
            val parsed = Txp.parse(b)
            if (parsed.rows.isEmpty()) app.toast("Ese archivo no trae productos de la báscula (guárdalo desde MKPLU como .txp)") else importing = parsed
        }
    }

    /** "Traer de la báscula" directo: lee sus productos por la red. */
    fun readDirect() {
        if (saving) return
        saving = true
        job = ScaleJob("Leyendo los productos de la báscula…", reading = true)
        scope.launch {
            runCatching { ScaleBusy.run { app.scaleNet().read { n -> job = job?.copy(done = n) } } }
                .onSuccess { rows -> if (rows.isEmpty()) job = job?.copy(error = "La báscula no tiene productos") else { job = null; importing = Txp.Parsed(rows, 0) } }
                .onFailure { job = job?.copy(error = it.message ?: RongtaNet.NO_ANSWER) }
            saving = false
        }
    }

    fun bring() = if (direct) readDirect() else pickFile()

    if (keyboardOpen) ScaleKeyboardDialog(keyItems) { keyboardOpen = false; ScaleSendPreview.keyboard = false }
    if (listOpen) ScaleListDialog(keyItems) { listOpen = false; ScaleSendPreview.list = false }
    importing?.let { parsed ->
        ScaleImportDialog(parsed, onDismiss = { importing = null; ScaleSendPreview.reset() })
    }
    job?.let { j ->
        ScaleJobDialog(j, onClose = { job = null; ScaleSendPreview.reset() }, onFile = { job = null; if (j.reading) pickFile() else prepare(app.platform.downloadsDir() == null) },
            onReplace = { job = null; replaceAsk = ScaleSend.replaceWarning(rowsNow, sentList) })
    }
    if (backupsOpen) ScaleBackupsDialog(onDismiss = { backupsOpen = false; ScaleSendPreview.reset() }, onRestore = { b -> restoreAsk = b })
    restoreAsk?.let { b ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { restoreAsk = null },
            icon = { Icon(Icons.Rounded.Restore, null, tint = AppTheme.extra.warn) },
            title = { Text("Devolver la báscula a como estaba") },
            text = {
                Column {
                    Text("Copia de ${whenText(b.takenAt)}: la báscula vuelve a quedar con ${if (b.count == 1) "el producto" else "los ${b.count} productos"} y las teclas que tenía. " +
                        "Lo que tiene ahora se borra (antes se guarda una copia).", fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Los productos de Vitrina no cambian.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    Spacer(Modifier.height(10.dp))
                    Text("¿Seguir?", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Button(onClick = { restoreAsk = null; backupsOpen = false; backupThen { restore(b) } }, shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = AppTheme.extra.warn, contentColor = Color.White)) { Text("Sí, devolverla") }
            },
            dismissButton = { TextButton(onClick = { restoreAsk = null }) { Text("Cancelar") } },
        )
    }
    backupFailed?.let { then ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { backupFailed = null; ScaleSendPreview.reset() },
            icon = { Icon(Icons.Rounded.Scale, null, tint = AppTheme.extra.warn) },
            title = { Text("No se guardó la copia") },
            text = { Text("No pude leer la báscula para guardar una copia. ¿Reemplazar igual?", fontSize = 15.sp) },
            confirmButton = {
                Button(onClick = { backupFailed = null; then() }, shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = AppTheme.extra.warn, contentColor = Color.White)) { Text("Sí, reemplazar igual") }
            },
            dismissButton = { TextButton(onClick = { backupFailed = null; ScaleSendPreview.reset() }) { Text("Cancelar") } },
        )
    }
    confirm?.let { (text, action) ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { confirm = null; ScaleSendPreview.reset() },
            icon = { Icon(Icons.Rounded.Scale, null, tint = AppTheme.extra.warn) },
            title = { Text("Se borrarán de la báscula") },
            text = {
                Column {
                    Text(text, fontSize = 15.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("¿Seguir?", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { Button(onClick = { confirm = null; action() }, shape = RoundedCornerShape(12.dp)) { Text("Sí, enviar") } },
            dismissButton = { TextButton(onClick = { confirm = null; ScaleSendPreview.reset() }) { Text("Cancelar") } },
        )
    }
    replaceAsk?.let { text ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { replaceAsk = null; ScaleSendPreview.reset() },
            icon = { Icon(Icons.Rounded.Scale, null, tint = AppTheme.extra.warn) },
            title = { Text("Reemplazar todo en la báscula") },
            text = {
                Column {
                    Text(text, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Para cambiar solo unos productos, usa \"Actualizar en la báscula\": no borra nada.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    Spacer(Modifier.height(10.dp))
                    Text("¿Seguir?", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Button(onClick = { replaceAsk = null; backupThen { sendDirect(ScaleMode.REPLACE) } }, shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = AppTheme.extra.warn, contentColor = Color.White)) { Text("Sí, reemplazar todo") }
            },
            dismissButton = { TextButton(onClick = { replaceAsk = null; ScaleSendPreview.reset() }) { Text("Cancelar") } },
        )
    }

    /** "Reemplazar todo en la báscula": primero dice qué se manda y qué se borra. */
    fun askReplace() { if (!saving) replaceAsk = ScaleSend.replaceWarning(rowsNow, sentList) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val share = !wide || app.platform.downloadsDir() == null
        val label = (if (share) "Compartir archivo" else "Preparar archivo") + " ($toSend)"
        val sub = "Merkato MK-LPS1 · etiquetas que empiezan con $prefix · libras"
        val last = lastSent?.let { "Último envío: ${whenText(it.sentAt)}" }
        val lastBy = lastSent?.let { last + (if (it.byUser.isNotBlank()) " · ${it.byUser}" else "") }

        /** El botón principal: con IP, "Actualizar en la báscula" (solo lo marcado, no borra nada); sin IP, el archivo. */
        @Composable
        fun SendButton(modifier: Modifier) {
            Button(onClick = { if (direct) sendDirect(ScaleMode.UPDATE) else guarded { prepare(share) } }, enabled = !saving && toSend > 0, modifier = modifier, shape = RoundedCornerShape(12.dp)) {
                Icon(if (direct) Icons.Rounded.Scale else if (share) Icons.Rounded.Share else Icons.Rounded.Description, null, Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (direct) "Actualizar en la báscula ($toSend)" else label, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        /** Con IP, el archivo queda de respaldo: lleva todos los productos (un archivo completo para MKPLU). */
        @Composable
        fun FileButton() {
            OutlinedButton(onClick = { prepare(share) }, enabled = !saving && sendable.isNotEmpty(), shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp)) {
                Icon(if (share) Icons.Rounded.Share else Icons.Rounded.Description, null, Modifier.size(19.dp)); Spacer(Modifier.width(6.dp))
                Text(if (share) "Compartir archivo" else "Preparar archivo", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        /** "+ Nuevo producto para la báscula": la ficha ya viene por peso y con el siguiente número. */
        @Composable
        fun NewButton(modifier: Modifier = Modifier) {
            OutlinedButton(onClick = { newProduct() }, enabled = !saving, shape = RoundedCornerShape(12.dp), modifier = modifier.height(44.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(19.dp)); Spacer(Modifier.width(6.dp))
                Text("Nuevo producto para la báscula", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        @Composable
        fun ImportButton() {
            OutlinedButton(onClick = { bring() }, enabled = canImport && !saving, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp)) {
                Icon(Icons.Rounded.FileDownload, null, Modifier.size(19.dp)); Spacer(Modifier.width(6.dp)); Text("Traer de la báscula", fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        val replaceNote = when {
            !direct -> "Con \"Descargar PLU\" en MKPLU, la báscula queda solo con lo marcado aquí"
            toSend == 0 && sendable.isNotEmpty() -> "Nada cambió desde el último envío. Marca los que quieras mandar otra vez."
            else -> "Actualiza solo lo marcado; lo demás de la báscula se queda igual."
        }

        Column(Modifier.fillMaxSize()) {
            // Encabezado: Inventario › Báscula, el título y lo de la báscula; en la computadora, los botones al lado.
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = if (wide) 16.dp else 6.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                Column(Modifier.weight(1f)) {
                    Text("Inventario › Báscula", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                    FitText(if (wide) "Enviar productos a la báscula" else "Enviar a la báscula", if (wide) 24.sp else 21.sp, Modifier.fillMaxWidth(),
                        fontWeight = FontWeight.ExtraBold, minSize = 17.sp)
                    if (wide) Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    else if (last != null) Text(last, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                com.vitrinapos.ui.HelpButton()
                run {
                    var menu by remember { mutableStateOf(ScaleSendPreview.menu) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Más") }
                        DropdownMenu(menu, { menu = false }) {
                            // Imprimir lo de la báscula (en el celular y en la computadora).
                            DropdownMenuItem(text = { Text("Hoja del teclado") }, onClick = { menu = false; keyboardOpen = true },
                                leadingIcon = { Icon(Icons.Rounded.Keyboard, null) })
                            DropdownMenuItem(text = { Text("Imprimir lista") }, onClick = { menu = false; listOpen = true },
                                leadingIcon = { Icon(Icons.Rounded.Print, null) })
                            if (!wide) DropdownMenuItem(text = { Text("Traer de la báscula") }, enabled = canImport, onClick = { menu = false; bring() },
                                leadingIcon = { Icon(Icons.Rounded.FileDownload, null) })
                            if (direct && !wide) DropdownMenuItem(text = { Text("Traer de un archivo") }, enabled = canImport, onClick = { menu = false; pickFile() },
                                leadingIcon = { Icon(Icons.Rounded.Description, null) })
                            if (direct && !wide) DropdownMenuItem(text = { Text("Compartir archivo (MKPLU)") }, enabled = !saving && sendable.isNotEmpty(), onClick = { menu = false; prepare(true) },
                                leadingIcon = { Icon(Icons.Rounded.Share, null) })
                            if (direct && !wide) DropdownMenuItem(text = {
                                Column(Modifier.widthIn(max = 250.dp).padding(vertical = 4.dp)) {
                                    Text("Reemplazar todo en la báscula")
                                    Text(REPLACE_HINT, fontSize = 12.sp, fontWeight = FontWeight.Normal, color = AppTheme.extra.muted, lineHeight = 15.sp)
                                }
                            }, enabled = !saving && sendable.isNotEmpty(), onClick = { menu = false; askReplace() },
                                leadingIcon = { Icon(Icons.Rounded.Scale, null, tint = AppTheme.extra.warn) })
                            if (direct) DropdownMenuItem(text = { Text("Copias de la báscula") }, enabled = !saving, onClick = { menu = false; backupsOpen = true },
                                leadingIcon = { Icon(Icons.Rounded.Restore, null) })
                            if (!wide) DropdownMenuItem(text = { Text(if (sendable.isNotEmpty() && sendable.all { it.product.id in picked }) "Desmarcar todos" else "Marcar todos") },
                                onClick = { menu = false; markAll() }, leadingIcon = { Icon(Icons.Rounded.Check, null) })
                            DropdownMenuItem(text = { Text("Ajustes de etiquetas") }, onClick = { menu = false; app.open(Screen.ScaleLabels) },
                                leadingIcon = { Icon(Icons.Rounded.Scale, null) })
                        }
                    }
                }
            }

            // En la computadora, los botones debajo del título (así el título no se corta): el nuevo producto a la
            // izquierda y lo de enviar a la derecha.
            if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalAlignment = Alignment.Top) {
                if (canEdit) NewButton()
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ImportButton()
                        Spacer(Modifier.width(10.dp))
                        if (direct) { FileButton(); Spacer(Modifier.width(10.dp)) }
                        SendButton(Modifier.height(44.dp))
                    }
                    Text(replaceNote, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (wide) {
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    LabelsFixBanner(wide = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatCardTone("Productos por peso", weighed.toString(), "$toSend marcados para ${if (direct) "actualizar" else "enviar"}", null, Modifier.weight(1f))
                        StatCardTone("Precio cambió", priceCount.toString(), lastSent?.let { "desde el último envío (${Time.shortDate(it.sentAt)})" } ?: "todavía no se ha enviado", 1, Modifier.weight(1f))
                        StatCardTone("Nuevos", newCount.toString(), "nunca se han enviado", 2, Modifier.weight(1f))
                        StatCardTone("Sin número de báscula", noCode.toString(), "Vitrina les pone uno solo", null, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        DeskTable(rows, picked, prefix, lastBy, Modifier.weight(1.6f), ::toggle, ::markAll, openProduct)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ScaleIpCard()
                            if (direct) ReplaceCard(enabled = !saving && sendable.isNotEmpty(), onClick = ::askReplace, onBackups = { if (!saving) backupsOpen = true })
                            StepsCard(direct)
                            AlertSwitchCard(priceCount)
                            OtherUnitsNote(otherUnits)
                            TipCard(direct)
                        }
                    }
                }
            } else {
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LabelsFixBanner(wide = false)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatCardTone("Precio cambió", priceCount.toString(), "", 1, Modifier.weight(1f))
                        StatCardTone("Nuevos", newCount.toString(), "", 2, Modifier.weight(1f))
                    }
                    if (canEdit) NewButton(Modifier.fillMaxWidth())
                    PhoneList(rows, picked, ::toggle, openProduct)
                    ScaleIpCard()
                    OtherUnitsNote(otherUnits)
                    val (fg, bg) = AppTheme.extra.warn to AppTheme.extra.warnSoft
                    if (!direct) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).padding(14.dp)) {
                        Icon(Icons.Rounded.Computer, null, Modifier.size(18.dp).padding(top = 2.dp), tint = fg)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Sin la IP, la báscula se carga desde la computadora", fontWeight = FontWeight.Bold, color = fg, fontSize = 14.sp)
                            Text("Comparte el archivo por WhatsApp o correo y ábrelo en MKPLU. Con la IP de la báscula, este celular la manda directo (en el mismo Wi-Fi).",
                                fontSize = 13.sp, color = fg.copy(alpha = 0.9f))
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 6.dp)) {
                    SendButton(Modifier.fillMaxWidth().height(50.dp))
                    Text(replaceNote, fontSize = 12.sp, color = AppTheme.extra.muted, lineHeight = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun DeskTable(rows: List<ScaleSend.Row>, picked: Set<Long>, prefix: String, last: String?, modifier: Modifier, onToggle: (Long) -> Unit, onAll: () -> Unit,
                      onOpen: ((Long) -> Unit)?) {
    AppCard(modifier, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lo que va para la báscula", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, maxLines = 1)
                Text(last ?: "Todavía no se ha enviado nada desde Vitrina", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StatusTag(ScaleSend.Status.PRICE); Spacer(Modifier.width(6.dp))
            StatusTag(ScaleSend.Status.NEW); Spacer(Modifier.width(6.dp))
            StatusTag(ScaleSend.Status.SAME); Spacer(Modifier.width(8.dp))
            val all = rows.filter { it.problem == null }.let { l -> l.isNotEmpty() && l.all { it.product.id in picked } }
            TextButton(onClick = onAll, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(if (all) "Desmarcar todos" else "Marcar todos", fontWeight = FontWeight.Bold) }
        }
        if (rows.isEmpty()) {
            Text("Todavía no hay productos por peso. En la ficha de un producto, en \"¿Cómo lo vendes?\", toca \"Por peso\" (libra, kilo u onza).", fontSize = 13.sp, color = AppTheme.extra.muted,
                modifier = Modifier.padding(vertical = 12.dp))
            return@AppCard
        }
        @Composable fun h(t: String, m: Modifier) = Text(t, m, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, maxLines = 1)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(40.dp))
            h("N.º", Modifier.width(46.dp))
            h("Nombre en la báscula", Modifier.weight(1f))
            Box(Modifier.width(140.dp).padding(end = 12.dp), contentAlignment = Alignment.CenterEnd) { h("Precio / lb", Modifier) }
            h("Vence en", Modifier.width(76.dp))
            h("Estado", Modifier.width(112.dp))
            if (onOpen != null) Spacer(Modifier.width(24.dp))
        }
        Divider()
        rows.forEachIndexed { i, r ->
            if (i > 0) Divider()
            val can = r.problem == null
            // La casilla marca o desmarca; el resto de la fila abre el producto (la flecha › lo dice).
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = onOpen != null || can) { if (onOpen != null) onOpen(r.product.id) else onToggle(r.product.id) },
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp, 44.dp).clickable(enabled = can) { onToggle(r.product.id) }, contentAlignment = Alignment.CenterStart) {
                    Checkbox(r.product.id in picked && can, { onToggle(r.product.id) }, enabled = can)
                }
                Box(Modifier.width(46.dp)) { CodeChip(r.code) }
                Column(Modifier.weight(1f).padding(end = 8.dp, top = if (r.longName) 4.dp else 0.dp, bottom = if (r.longName) 4.dp else 0.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        (r.problem ?: ScaleSend.hotkeyText(r.codeNumber))?.let { Text(" · $it", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1) }
                    }
                    // Debajo del nombre, para no apretarlo.
                    if (r.longName) Box(Modifier.padding(top = 2.dp)) { LongNameTag() }
                }
                Box(Modifier.width(140.dp).padding(end = 12.dp), contentAlignment = Alignment.CenterEnd) { PriceText(r) }
                Text(daysText(r.product.shelfDays), Modifier.width(76.dp), fontSize = 13.5.sp, maxLines = 1)
                Box(Modifier.width(112.dp)) { StatusTag(r.status) }
                if (onOpen != null) Icon(Icons.Rounded.ChevronRight, "Editar", Modifier.size(24.dp), tint = AppTheme.extra.muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        val first = rows.firstOrNull { it.codeNumber != null }
        if (first != null) {
            val code = first.codeNumber!!.toString().padStart(5, '0')
            Text(buildAnnotatedString {
                append("El número es el que sale en la etiqueta: $prefix")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(code) }
                append(" = ${first.name}")
            }, fontSize = 12.5.sp, color = AppTheme.extra.muted)
        }
    }
}

@Composable
private fun PhoneList(rows: List<ScaleSend.Row>, picked: Set<Long>, onToggle: (Long) -> Unit, onOpen: ((Long) -> Unit)?) {
    // En el celular, lo que cambió primero.
    val order = remember(rows) { rows.sortedBy { when (it.status) { ScaleSend.Status.PRICE -> 0; ScaleSend.Status.NEW -> 1; ScaleSend.Status.OTHER -> 2; ScaleSend.Status.SAME -> 3 } } }
    AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        if (order.isEmpty()) Text("Todavía no hay productos por peso. En la ficha de un producto, en \"¿Cómo lo vendes?\", toca \"Por peso\".", fontSize = 13.sp, color = AppTheme.extra.muted,
            modifier = Modifier.padding(vertical = 12.dp))
        order.forEachIndexed { i, r ->
            if (i > 0) Divider()
            val can = r.problem == null
            // La casilla marca o desmarca; el resto de la fila abre el producto (la flecha › lo dice).
            Row(Modifier.fillMaxWidth().clickable(enabled = onOpen != null || can) { if (onOpen != null) onOpen(r.product.id) else onToggle(r.product.id) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(r.product.id in picked && can, { onToggle(r.product.id) }, enabled = can, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(4.dp))
                CodeChip(r.code)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Corto, para que quepa al lado del precio viejo tachado: "Tecla 1 · 15 días".
                    Text(r.problem ?: listOfNotNull(ScaleSend.hotkeyText(r.codeNumber),
                        if (r.product.shelfDays > 0) daysText(r.product.shelfDays) else "sin días").joinToString(" · ").replaceFirstChar { it.uppercase() },
                        fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Debajo, para no apretar el nombre.
                    if (r.longName) Box(Modifier.padding(top = 3.dp)) { LongNameTag() }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    PriceText(r, big = false)
                    Spacer(Modifier.height(2.dp))
                    StatusTag(r.status, short = true)
                }
                if (onOpen != null) Icon(Icons.Rounded.ChevronRight, "Editar", Modifier.padding(start = 2.dp).size(22.dp), tint = AppTheme.extra.muted)
            }
        }
    }
}

/** "Nombre largo": el nombre no cabe en la etiqueta y sale cortado (lo que cabe se ajusta en "Báscula en la red"). */
@Composable
private fun LongNameTag() = Pill("Nombre largo", AppTheme.extra.warn, AppTheme.extra.warnSoft)

/**
 * "Copias de la báscula": las copias que Vitrina guardó en este equipo antes de cada "Reemplazar todo" (las últimas 5),
 * cada una con cuándo y qué productos tenía, y "Devolver" (pregunta antes).
 */
@Composable
private fun ScaleBackupsDialog(onDismiss: () -> Unit, onRestore: (ScaleBackup) -> Unit) {
    val app = LocalAppState.current
    var list by remember { mutableStateOf<List<ScaleBackup>?>(null) }
    LaunchedEffect(Unit) { list = withContext(app.platform.io) { runCatching { app.scaleBackups().list() }.getOrDefault(emptyList()) } }
    val muted = AppTheme.extra.muted
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Restore, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Copias de la báscula") },
        text = {
            Column(Modifier.fillMaxWidth().touchVerticalScroll(rememberScrollState())) {
                Text("Antes de cada \"Reemplazar todo\", Vitrina guarda en este equipo lo que tenía la báscula (las últimas ${ScaleBackups.KEEP}).",
                    fontSize = 13.sp, color = muted)
                Spacer(Modifier.height(10.dp))
                val l = list
                when {
                    l == null -> {}
                    l.isEmpty() -> Text("Todavía no hay copias.", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(12.dp))
                    else -> AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                        l.forEachIndexed { i, b ->
                            if (i > 0) Divider()
                            val names = remember(b) { b.rows().map { it.name.ifBlank { "Producto ${it.code}" } } }
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(whenText(b.takenAt).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                                    Text((if (b.count == 1) "1 producto" else "${b.count} productos") + (if (names.isNotEmpty()) " · " + ScaleSend.namesText(names) else ""),
                                        fontSize = 12.sp, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = { onRestore(b) }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Devolver", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("\"Devolver\" deja la báscula como estaba en esa copia: sus productos y sus teclas. Los productos de Vitrina no cambian.",
                    fontSize = 12.5.sp, color = muted)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun StepsCard(direct: Boolean) {
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text(if (direct) "Con el archivo (si la red falla)" else "Después de preparar el archivo", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(8.dp))
        @Composable
        fun Step(n: Int, last: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text(n.toString(), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), content = content)
            }
            if (!last) Box(Modifier.fillMaxWidth().padding(start = 40.dp).height(1.dp).background(AppTheme.extra.line))
        }
        val muted = AppTheme.extra.muted
        Step(1) {
            Text("Abre MKPLU en esta computadora", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("El programa que vino con la báscula", fontSize = 12.5.sp, color = muted)
        }
        Step(2) {
            Text("ARCHIVO → ABRIR", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(buildAnnotatedString {
                append("Escoge ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)) { append(Txp.FILE_NAME) }
                append(" (en Descargas)")
            }, fontSize = 12.5.sp, color = muted)
        }
        Step(3, last = true) {
            Text("PLU Up and Down → Actualizar plu o Descargar PLU", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)) { append("Actualizar plu") }
                append(" agrega y cambia sin borrar nada. ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)) { append("Descargar PLU") }
                append(" reemplaza todo: la báscula queda solo con lo del archivo.")
            }, fontSize = 12.5.sp, color = muted)
        }
    }
}

/** En la computadora, con la IP: "Reemplazar todo en la báscula", aparte del botón principal (borra lo que no esté aquí). */
@Composable
private fun ReplaceCard(enabled: Boolean, onClick: () -> Unit, onBackups: () -> Unit) {
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text("Dejar la báscula igual a Vitrina", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Text(REPLACE_HINT + " Manda todos los productos por peso.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(42.dp),
            border = BorderStroke(1.dp, AppTheme.extra.warn.copy(alpha = if (enabled) 0.6f else 0.25f)),
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.extra.warn)) {
            Icon(Icons.Rounded.Scale, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("Reemplazar todo en la báscula", fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        // Antes de reemplazar se guarda una copia de lo que tenía la báscula (las últimas 5, en este equipo).
        TextButton(onClick = onBackups, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Icon(Icons.Rounded.Restore, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("Copias de la báscula", fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun AlertSwitchCard(priceCount: Int) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Avisarme cuando cambie un precio por peso", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Sale un aviso en Inicio: \"${when (priceCount) { 0 -> "Precios de báscula cambiaron"; 1 -> "1 precio de báscula cambió"; else -> "$priceCount precios de báscula cambiaron" }}\"",
                    fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Spacer(Modifier.width(10.dp))
            Switch(s.scaleAlertOn, { on ->
                scope.launch { runCatching { app.repo.updateSettings { it.copy(scaleAlertOn = on) } }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
            })
        }
    }
}

/**
 * Arriba de todo, si la caja todavía no lee bien las etiquetas de esta báscula (22 00001 00127 5 = 1.27 lb): qué no cuadra y
 * un botón para ajustarla. Sin esto, la etiqueta se lee mal (1.27 lb salía como 0.127) o no se lee.
 */
@Composable
private fun LabelsFixBanner(wide: Boolean) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    if (ScaleSend.readsLabels(s)) return
    val fg = AppTheme.extra.warn
    val canFix = app.can(Permission.SETTINGS)
    val fix: @Composable () -> Unit = {
        if (canFix) Button(onClick = {
            scope.launch { runCatching { app.repo.updateSettings { ScaleSend.labelSettings(it) } }.onSuccess { app.toast("Listo: la caja lee las etiquetas de esta báscula") }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") } }
        }, shape = RoundedCornerShape(12.dp), modifier = Modifier.height(44.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = fg, contentColor = Color.White)) {
            Icon(Icons.Rounded.Scale, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text("Ajustar la caja para esta báscula", fontWeight = FontWeight.Bold, maxLines = 1)
        } else Text("Pide al administrador que toque \"Ajustar la caja para esta báscula\".", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = fg)
    }
    val text: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text("La caja todavía no lee bien las etiquetas de esta báscula", fontWeight = FontWeight.ExtraBold, color = fg, fontSize = 15.sp)
            Text("Sus etiquetas traen el código de 5 números y el peso en libras con 2 decimales: ${ScaleSend.FACTORY_PREFIX} 00001 00127 5 = 1.27 lb. " +
                "Ahora: " + ScaleSend.labelsMismatch(s).joinToString(", ") + ".", fontSize = 13.sp, color = fg.copy(alpha = 0.92f))
        }
    }
    Surface(shape = RoundedCornerShape(16.dp), color = AppTheme.extra.warnSoft, border = BorderStroke(1.5.dp, fg.copy(alpha = 0.55f)), modifier = Modifier.fillMaxWidth()) {
        if (wide) Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Scale, null, Modifier.size(22.dp), tint = fg)
            Spacer(Modifier.width(12.dp))
            text(Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            fix()
        } else Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            text(Modifier.fillMaxWidth())
            fix()
        }
    }
}

/** La báscula pesa en libras: los productos por kilo u onza van con su precio por libra. */
@Composable
private fun OtherUnitsNote(otherUnits: Boolean) {
    if (!otherUnits) return
    val (fg, bg) = infoColors()
    Text("La báscula pesa en libras: los productos por kilo u onza van con su precio por libra.", fontSize = 12.5.sp, color = fg,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).padding(14.dp))
}

@Composable
private fun TipCard(direct: Boolean) {
    val fg = AppTheme.extra.warn
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AppTheme.extra.warnSoft).padding(14.dp)) {
        Icon(Icons.Rounded.Lightbulb, null, Modifier.size(18.dp), tint = fg)
        Spacer(Modifier.width(10.dp))
        Column {
            Text("\"Traer de la báscula\"", fontWeight = FontWeight.Bold, color = fg, fontSize = 14.sp)
            Text((if (direct) "Si la báscula ya tiene productos, Vitrina los lee directo de ella" else "Si la báscula ya tiene productos, Vitrina los lee del archivo que guardas en MKPLU") +
                ": crea los que faltan (listos para vender) y, si un número tiene otro nombre o precio en Vitrina, toma el de la báscula.",
                fontSize = 12.5.sp, color = fg.copy(alpha = 0.9f))
        }
    }
}

/** Colores de cada estado de "Traer de la báscula": nuevo azul, distinto ámbar, igual gris. */
@Composable
private fun importColors(k: ScaleSend.ImportKind): Pair<Color, Color> = when (k) {
    ScaleSend.ImportKind.NEW -> infoColors()
    ScaleSend.ImportKind.SAME -> AppTheme.extra.muted to MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    else -> AppTheme.extra.warn to AppTheme.extra.warnSoft
}

/**
 * "Traer de la báscula": lo que trae la báscula frente a Vitrina. Los nuevos se crean (sin contar existencia, para venderlos
 * enseguida); en los que tienen otro nombre, precio o días, "Usar lo de la báscula" viene marcado y Vitrina toma lo de ella.
 */
@Composable
private fun ScaleImportDialog(parsed: Txp.Parsed, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    // "¿Es el mismo producto?": los unidos (número de la báscula → producto de Vitrina) y los que son distintos.
    var join by remember { mutableStateOf(ScaleSendPreview.importJoin) }
    var apart by remember { mutableStateOf(emptySet<Int>()) }
    val plan = remember(parsed, products, join) { ScaleSend.importPlan(parsed.rows, products, join) }
    val asks = ScaleSend.unanswered(plan, join.keys + apart)
    // Lo que se deja como está en Vitrina (se quitó "Usar lo de la báscula"): así lo marcado sigue al día aunque cambie la lista.
    var keep by remember { mutableStateOf(emptySet<Int>()) }
    val useScale = ScaleSend.defaultUseScale(plan) - keep
    var sellNoStock by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    val news = plan.count { it.kind == ScaleSend.ImportKind.NEW && it.row.price > 0 }
    val noPrice = plan.count { it.kind == ScaleSend.ImportKind.NEW && it.row.price <= 0 }
    val updates = plan.count { it.differs && it.row.code in useScale }
    val blocked = plan.filter { it.noStock }
    val muted = AppTheme.extra.muted
    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxHeight(0.92f), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 660.dp).fillMaxWidth(0.94f), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(top = 18.dp)) {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Text("Traer de la báscula", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(ScaleSend.importSummary(plan), fontSize = 13.sp, color = muted)
                    if (parsed.bad > 0 || noPrice > 0) Text(
                        listOfNotNull(parsed.bad.takeIf { it > 0 }?.let { "$it líneas no se entendieron" }, noPrice.takeIf { it > 0 }?.let { "$it sin precio no se crean" }).joinToString(" · "),
                        fontSize = 12.5.sp, color = AppTheme.extra.warn,
                    )
                    if (news > 0) {
                        val (ifg, ibg) = infoColors()
                        Text("Los nuevos se venden sin contar existencia; puedes activarla en su ficha.", fontSize = 12.5.sp, color = ifg,
                            modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ibg).padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                // En el celular la etiqueta del estado va debajo del nombre (así "Nombre y precio distintos" no aprieta el nombre).
                val narrow = maxWidth < 520.dp
                Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                        plan.forEachIndexed { i, l ->
                            if (i > 0) Divider()
                            val vp = l.product
                            val (pfg, pbg) = importColors(l.kind)
                            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                Row(verticalAlignment = if (narrow) Alignment.Top else Alignment.CenterVertically) {
                                    CodeChip(l.row.code.toString())
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(l.row.name.ifBlank { "Producto ${l.row.code}" }, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            when {
                                                vp == null -> "Se crea por libra" + (if (l.row.shelfDays > 0) " · ${daysText(l.row.shelfDays.toLong())}" else "") + " · sin contar existencia"
                                                l.differs -> buildList {
                                                    add("En Vitrina: " + if (l.nameDiff) vp.name else "mismo nombre")
                                                    if (l.priceDiff) add(Money.plain(ScaleSend.lbPrice(vp)))
                                                    if (l.daysDiff) add(daysText(vp.shelfDays))
                                                }.joinToString(" · ")
                                                else -> "Ya está en Vitrina"
                                            } + if (l.noStock) " · sin existencia" else "",
                                            fontSize = 12.sp, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        )
                                        if (narrow) Pill(l.kind.label, pfg, pbg, Modifier.padding(top = 4.dp))
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(if (l.row.price > 0) Money.plain(l.row.price) else "Sin precio", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1)
                                        if (!narrow) Pill(l.kind.label, pfg, pbg)
                                    }
                                }
                                if (l.twin != null || l.joined) TwinQuestion(l, l.row.code in apart,
                                    onJoin = { id -> join = join + (l.row.code to id); apart = apart - l.row.code },
                                    onApart = { apart = apart + l.row.code; join = join - l.row.code },
                                    onUndo = { join = join - l.row.code; apart = apart - l.row.code })
                                if (l.differs) {
                                    val on = l.row.code in useScale
                                    val what = listOfNotNull("nombre".takeIf { l.nameDiff }, "precio".takeIf { l.priceDiff }, "días".takeIf { l.daysDiff })
                                    Row(Modifier.padding(start = 40.dp, top = 2.dp).clip(RoundedCornerShape(8.dp))
                                        .clickable { keep = if (on) keep + l.row.code else keep - l.row.code }.padding(end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(on, { keep = if (on) keep + l.row.code else keep - l.row.code }, Modifier.size(32.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(buildAnnotatedString {
                                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Usar lo de la báscula") }
                                            withStyle(SpanStyle(color = muted, fontSize = 12.5.sp)) { append(" · " + ScaleSend.namesText(what)) }
                                        }, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                }
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    if (blocked.isNotEmpty()) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { sellNoStock = !sellNoStock }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(sellNoStock, { sellNoStock = it })
                        Text("Vender sin contar existencia ${if (blocked.size == 1) "el que no tiene" else "los ${blocked.size} que no tienen"} (" +
                            ScaleSend.namesText(blocked.map { it.product!!.name }) + ")", fontSize = 13.5.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancelar") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = {
                            if (saving) return@Button
                            saving = true
                            scope.launch {
                                runCatching {
                                    val r = app.repo.importScaleItems(ScaleSend.importItems(plan, useScale, s.scaleCodeLen, sellNoStock))
                                    r to app.autoScaleLabels()
                                }.onSuccess { (r, auto) ->
                                    app.toast(ScaleSend.importDoneText(r) + if (auto) ". $LABELS_AUTO_TEXT" else "")
                                    onDismiss()
                                }.onFailure { saving = false; app.toast(it.message ?: "No se pudo traer de la báscula") }
                            }
                        }, enabled = !saving && plan.isNotEmpty() && asks.isEmpty(), shape = RoundedCornerShape(12.dp), modifier = Modifier.height(46.dp)) {
                            Text(when {
                                saving -> "Guardando…"
                                asks.isNotEmpty() -> if (asks.size == 1) "Contesta la pregunta" else "Contesta las ${asks.size} preguntas"
                                news > 0 && updates > 0 -> "Crear $news y actualizar $updates"
                                news > 0 -> "Crear $news y traer"
                                updates > 0 -> "Actualizar $updates"
                                else -> "Traer de la báscula"
                            }, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * "¿Es el mismo producto?": la báscula trae uno nuevo con el mismo nombre que uno de Vitrina de otro número (así se
 * duplicaban: "Queso de freir" 1 y "Queso de Freir" 4). "Sí, unir": el de Vitrina toma el número de la báscula (y se
 * compara con lo de ella). "No, son distintos": se crea aparte. Ya contestado, dice qué se hace y deja cambiarlo.
 */
@Composable
private fun TwinQuestion(l: ScaleSend.ImportLine, apart: Boolean, onJoin: (Long) -> Unit, onApart: () -> Unit, onUndo: () -> Unit) {
    val ex = AppTheme.extra
    val twin = l.twin ?: l.product ?: return
    val old = twin.scaleCode.toIntOrNull()?.let { "número $it" } ?: "sin número"
    val (fg, bg) = if (l.joined || apart) ex.muted to MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else ex.warn to ex.warnSoft
    Column(Modifier.padding(start = 40.dp, top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 12.dp, vertical = 8.dp)) {
        when {
            l.joined -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Se une con \"${twin.fullNameText()}\" de Vitrina ($old → ${l.row.code})", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = onUndo) { Text("Cambiar", fontSize = 13.sp) }
            }
            apart -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Se crea aparte de \"${twin.fullNameText()}\" ($old)", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                TextButton(onClick = onUndo) { Text("Cambiar", fontSize = 13.sp) }
            }
            else -> {
                Text("¿Es el mismo producto?", fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = fg)
                Text("En Vitrina ya está \"${twin.fullNameText()}\" con $old · ${Money.plain(ScaleSend.lbPrice(twin))}. Si es el mismo, toma el número ${l.row.code} de la báscula.",
                    fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onJoin(twin.id) }, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Sí, unir", fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                    OutlinedButton(onClick = onApart, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp)) { Text("No, son distintos", fontSize = 13.sp, maxLines = 1) }
                }
            }
        }
    }
}

/** Aviso en Inicio: "4 precios de báscula cambiaron — la báscula todavía imprime el precio viejo". Se quita al preparar el archivo. */
@Composable
fun ScaleAlertCard() {
    val app = LocalAppState.current
    val s = app.settings
    if (!s.scaleAlertOn || app.planLock(Screen.ScaleSend) != null || !app.allows(Screen.ScaleSend)) return
    val products by app.repo.products.collectAsState()
    val sentList by app.repo.scaleSent.collectAsState()
    val changed = remember(products, sentList) { ScaleSend.priceChanged(products, sentList.associateBy { it.productId }) }
    if (changed.isEmpty()) return
    val fg = AppTheme.extra.warn
    AppCard(onClick = { app.open(Screen.ScaleSend) }, color = AppTheme.extra.warnSoft) {
        Row {
            Icon(Icons.Rounded.Scale, null, Modifier.size(20.dp).padding(top = 1.dp), tint = fg)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (changed.size == 1) "1 precio de báscula cambió" else "${changed.size} precios de báscula cambiaron", fontWeight = FontWeight.Bold, color = fg)
                Text("${ScaleSend.namesText(changed.map { it.fullNameText() })}. La báscula todavía imprime el precio viejo.", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f))
                Spacer(Modifier.height(4.dp))
                Text("Enviar a la báscula ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            }
        }
    }
}

private fun com.vitrinapos.db.Product.fullNameText() = if (variantName.isBlank()) name else "$name · $variantName"

/**
 * La báscula en la red: su IP (de todo el negocio), "Probar conexión" (abre y cierra la sesión) y "Buscar en la red"
 * (pregunta a todos los equipos de la red del local y muestra las básculas que contestan, con "Usar esta"). Con la IP
 * puesta, los productos se mandan directo, sin MKPLU.
 */
@Composable
fun ScaleIpCard() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var ip by remember(s.scaleIp) { mutableStateOf(s.scaleIp) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(ScaleSendPreview.ipResult) }
    var scan by remember { mutableStateOf(ScaleSendPreview.scan) }
    val problem = ScaleSend.ipProblem(ip)
    val changed = ip.trim() != s.scaleIp
    val ex = AppTheme.extra
    val accent = MaterialTheme.colorScheme.primary

    // La bolita al lado de la IP: true = conectada, false = no responde, null = buscando. Se prueba sola al abrir y cada
    // 30 segundos mientras se ve (nunca mientras se envía), sin avisos de error.
    var dot by remember { mutableStateOf<Boolean?>(null) }
    val savedIp = s.scaleIp.trim().takeIf { ScaleSend.hasIp(s) }
    LaunchedEffect(savedIp) {
        dot = null
        if (savedIp == null) return@LaunchedEffect
        while (true) {
            if (ScaleBusy.sending.value == 0 && ScaleBusy.lock.tryLock()) {
                val ok = try {
                    ScaleSendPreview.dotCheck?.invoke(savedIp) ?: runCatching { app.scaleNet(savedIp, timeoutMs = ScaleDot.TIMEOUT_MS, retries = 1).test() }.isSuccess
                } finally { ScaleBusy.lock.unlock() }
                dot = ok
            }
            kotlinx.coroutines.delay(ScaleSendPreview.dotEveryMs ?: ScaleDot.EVERY_MS)
        }
    }

    fun test(target: String) {
        if (testing) return
        testing = true; result = null
        scope.launch {
            result = runCatching { ScaleBusy.run { app.scaleNet(target).test() } }.fold({ true to "✓ Báscula conectada" }, { false to (it.message ?: RongtaNet.NO_ANSWER) })
            if (target == s.scaleIp.trim()) dot = result?.first
            testing = false
            if (result?.first == true && app.autoScaleLabels()) app.toast(LABELS_AUTO_TEXT)
        }
    }

    /** Guarda la IP para todos los equipos (lo mismo que escribirla y tocar Guardar). */
    suspend fun save(value: String): Boolean = runCatching { app.repo.updateSettings { it.copy(scaleIp = value.trim()) } }
        .onSuccess { app.toast(if (value.isBlank()) "Sin IP: se usa el archivo para MKPLU" else "IP guardada") }
        .onFailure { app.toast(it.message ?: "No se pudo guardar") }.isSuccess

    fun search() {
        if (scan?.running == true) return
        result = null
        scope.launch {
            val nets = ScaleSendPreview.scanNets?.invoke() ?: withContext(app.platform.io) { com.vitrinapos.data.ScaleScan.localSubnets() }
            if (nets.isEmpty()) { scan = ScaleScanState(running = false, found = emptyList()); return@launch }
            val hosts = com.vitrinapos.data.ScaleScan.hostsOf(nets)
            scan = ScaleScanState(total = hosts.size, nets = nets.map { it.label })
            val found = runCatching {
                val progress: (Int, Int) -> Unit = { d, t -> scan = scan?.copy(done = d, total = t) }
                ScaleSendPreview.scanHosts?.invoke(hosts, progress) ?: com.vitrinapos.data.ScaleScan.scan(hosts, progress = progress)
            }.getOrDefault(emptyList())
            scan = scan?.copy(running = false, done = hosts.size, found = found)
        }
    }

    /** "Usar esta": pone la IP, la guarda y prueba la conexión. */
    fun use(found: String) {
        ip = found
        scope.launch { if (save(found)) test(found) }
    }

    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text("Báscula en la red", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Text("Con su IP, Vitrina le manda los productos directo, sin MKPLU. La báscula y este equipo deben estar en la misma red (192.168.1.x).",
            fontSize = 12.5.sp, color = ex.muted)
        // Las básculas que encontró, cada una con "Usar esta".
        scan?.found?.forEach { f ->
            Spacer(Modifier.height(10.dp))
            val inUse = s.scaleIp == f
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.okSoft).border(1.5.dp, accent, RoundedCornerShape(14.dp)).padding(12.dp)) {
                Text("✓ Encontré una báscula", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                Text("Merkato / Rongta · $f", fontSize = 12.5.sp, color = ex.muted)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { use(f) }, enabled = !inUse, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(42.dp)) {
                    Text(if (inUse) "En uso" else "Usar esta", fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // El campo de la IP resaltado (antes se perdía entre lo blanco de la tarjeta).
        Column(Modifier.fillMaxWidth().background(accent.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .border(2.dp, accent.copy(alpha = if (ip.isBlank()) 0.85f else 0.45f), RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text("IP de la báscula", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = accent)
            Text("Está en el menú de red de la báscula, o tócale \"Buscar en la red\". Ejemplo: 192.168.1.150", fontSize = 12.sp, color = ex.muted)
            Spacer(Modifier.height(6.dp))
            com.vitrinapos.ui.components.TextInput(ip, { v ->
                ip = v.filter { it.isDigit() || it == '.' }.take(15); result = null
                if (scan?.running == false && scan?.found.isNullOrEmpty()) scan = null
            }, "Escribe la IP aquí", keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal, placeholder = "192.168.1.150", error = problem,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp)))
            if (savedIp != null && !changed) {
                Spacer(Modifier.height(8.dp))
                ScaleDotRow(dot, onSearch = ::search)
            }
        }
        val st = scan
        val missed = st != null && !st.running && st.found.isNullOrEmpty()
        if (st != null && missed) {
            // No encontró: las causas más comunes, en palabras simples.
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(horizontal = 12.dp, vertical = 10.dp)) {
                val fg = ex.warn
                if (st.nets.isEmpty()) {
                    Text("Este equipo no está en una red Wi-Fi o de cable", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg)
                    Text("· Conéctalo al Wi-Fi del negocio (no a los datos) o al cable del router, y busca otra vez.", fontSize = 12.5.sp, color = fg, lineHeight = 18.sp)
                } else {
                    Text("No encontré ninguna báscula en ${st.netsText}.", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg)
                    listOf(
                        "¿Está encendida y conectada (cable o Wi-Fi)?",
                        "¿Este equipo está en el mismo Wi-Fi? (no en datos ni en la red de invitados)",
                        "Algunos routers no dejan que los equipos del Wi-Fi se hablen (\"aislamiento\"): pídele al técnico que lo quite.",
                        "Mira la IP en el menú de red de la báscula y escríbela arriba.",
                    ).forEach { Text("· $it", fontSize = 12.5.sp, color = fg, lineHeight = 18.sp) }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = ::search, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(42.dp)) {
                Text("Buscar otra vez", fontWeight = FontWeight.Bold)
            }
        }
        if (changed) {
            Spacer(Modifier.height(8.dp))
            Button(onClick = { scope.launch { save(ip) } }, enabled = problem == null, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(42.dp)) {
                Text("Guardar", fontWeight = FontWeight.Bold)
            }
        }
        if (!missed) {
            Spacer(Modifier.height(8.dp))
            val running = st?.running == true
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { test(ip.trim()) }, enabled = ip.isNotBlank() && problem == null && !testing && !running, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(42.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (testing) "Probando…" else "Probar conexión", fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (st?.found?.isNotEmpty() == true) OutlinedButton(onClick = ::search, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).height(42.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Buscar otra vez", fontWeight = FontWeight.Bold, maxLines = 1)
                } else Button(onClick = ::search, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(42.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (running) "Buscando…" else "Buscar en la red", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            if (st != null && running) {
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.LinearProgressIndicator(progress = { if (st.total > 0) st.done / st.total.toFloat() else 0f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(9.dp)))
                Spacer(Modifier.height(6.dp))
                Text("Buscando en ${st.netsText} · ${st.done} de ${st.total}", fontSize = 12.5.sp, color = ex.muted)
            }
        }
        result?.let { (ok, msg) ->
            Spacer(Modifier.height(8.dp))
            Text(msg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (ok) ex.ok else ex.danger,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (ok) ex.okSoft else ex.dangerSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp))
        }
        ScaleDeviceOptions()
    }
}

/** La bolita de la conexión: cada cuánto se prueba y cuánto se espera la respuesta (sin reintentos de más). */
object ScaleDot {
    const val EVERY_MS = 30_000L
    const val TIMEOUT_MS = 800
}

/** "● Conectada", "● Buscando…" o "● No responde · Buscar en la red" (lo último busca la báscula en la red). */
@Composable
private fun ScaleDotRow(dot: Boolean?, onSearch: () -> Unit) {
    val ex = AppTheme.extra
    val (color, text) = when (dot) {
        true -> ex.ok to "Conectada"
        false -> ex.danger to "No responde"
        null -> ex.muted to "Buscando…"
    }
    Row(Modifier.fillMaxWidth().testTagDot(dot), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (dot == null) ex.muted else color, maxLines = 1)
        if (dot == false) {
            Text(" · ", fontSize = 13.sp, color = ex.muted)
            Text("Buscar en la red", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onSearch).padding(horizontal = 2.dp, vertical = 4.dp))
        }
    }
}

private fun Modifier.testTagDot(dot: Boolean?) = testTag(when (dot) { true -> "bascula-conectada"; false -> "bascula-no-responde"; null -> "bascula-buscando" })

/**
 * Lo de este equipo en la tarjeta de la báscula: "Enviar solo al cambiar un precio (sin preguntar)" (con la IP) y
 * "Letras del nombre en la etiqueta" (cuántas caben; las que no, salen cortadas).
 */
@Composable
private fun ScaleDeviceOptions() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    fun save(change: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) {
        scope.launch { runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
    Spacer(Modifier.height(10.dp))
    Text("En este equipo", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ex.muted)
    val direct = ScaleSend.hasIp(s)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Enviar solo al cambiar un precio (sin preguntar)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(if (direct) "Al guardar un producto por peso con otro precio o nombre, se manda a la báscula y sale el resultado arriba."
                else "Necesita la IP de la báscula.", fontSize = 12.5.sp, color = ex.muted)
        }
        Spacer(Modifier.width(10.dp))
        Switch(s.scaleAutoSend && direct, { on -> save { it.copy(scaleAutoSend = on) } }, enabled = direct,
            modifier = Modifier.testTag("enviar-solo"))
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Letras del nombre en la etiqueta", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("Imprime una etiqueta de prueba y cuenta las letras que salen. Los nombres más largos se cortan.", fontSize = 12.5.sp, color = ex.muted)
        }
        Spacer(Modifier.width(8.dp))
        val n = s.scaleNameMax
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, ex.line, RoundedCornerShape(12.dp))) {
            TextButton(onClick = { save { it.copy(scaleNameMax = (n - 1).coerceAtLeast(Txp.NAME_MIN)) } }, enabled = n > Txp.NAME_MIN,
                contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("−", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Text(n.toString(), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.widthIn(min = 28.dp)
                .testTag("letras-etiqueta"), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            TextButton(onClick = { save { it.copy(scaleNameMax = (n + 1).coerceAtMost(Txp.NAME_FIELD)) } }, enabled = n < Txp.NAME_FIELD,
                contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("+", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/**
 * "Enviando 14 productos… 6/14" y cómo terminó; si falla, ofrece el archivo. Si la báscula no guardó algo ([ScaleJob.tone])
 * y hay [onReplace], ofrece "Reemplazar todo".
 */
@Composable
private fun ScaleJobDialog(job: ScaleJob, onClose: () -> Unit, onFile: () -> Unit, fileText: String? = null, onReplace: (() -> Unit)? = null) {
    val running = job.result == null && job.error == null
    val tone = if (job.result != null) job.tone else ScaleSend.Tone.OK
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!running) onClose() },
        icon = {
            Icon(Icons.Rounded.Scale, null, tint = when {
                job.error != null || tone == ScaleSend.Tone.FAIL -> AppTheme.extra.danger
                tone == ScaleSend.Tone.WARN -> AppTheme.extra.warn
                else -> MaterialTheme.colorScheme.primary
            })
        },
        title = {
            Text(job.result?.let {
                when (tone) { ScaleSend.Tone.OK -> "Listo"; ScaleSend.Tone.WARN -> "Enviado sin comprobar"; ScaleSend.Tone.FAIL -> "La báscula no guardó todo" }
            } ?: if (job.error != null) "No se pudo" else if (job.noFile) (if (job.reading) "Copia de la báscula" else "Devolver la báscula")
            else if (job.reading) "Traer de la báscula" else "Enviar a la báscula")
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when {
                    job.result != null -> Text(job.result, fontSize = 15.sp)
                    job.error != null -> {
                        Text(job.error, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        if (!job.noFile) Text(if (job.reading) "También puedes traerlos del archivo guardado en MKPLU." else "Mientras tanto, puedes usar el archivo para MKPLU.",
                            fontSize = 13.sp, color = AppTheme.extra.muted)
                    }
                    else -> {
                        Text(if (job.reading) job.title + (if (job.done > 0) " ${job.done}" else "") else "${job.title} ${job.done}/${job.total}", fontSize = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        if (job.total > 0) androidx.compose.material3.LinearProgressIndicator(progress = { job.done / job.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text("No apagues la báscula ni cierres esta pantalla.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
                    }
                }
            }
        },
        confirmButton = {
            if (!running) com.vitrinapos.ui.components.EnterButton(onClick = onClose, shape = RoundedCornerShape(12.dp)) { Text(if (job.result != null) "Entendido" else "Cerrar") }
        },
        dismissButton = {
            if (job.error != null && !job.noFile) TextButton(onClick = onFile) { Text(fileText ?: if (job.reading) "Abrir un archivo" else "Preparar archivo") }
            else if (tone == ScaleSend.Tone.FAIL && onReplace != null && job.result?.contains("Reemplazar todo") == true) TextButton(onClick = onReplace) { Text("Reemplazar todo…") }
        },
    )
}

/**
 * Al guardar un producto por peso que la báscula todavía no tiene así (y la báscula tiene IP): "¿Enviarlo a la báscula
 * ahora?". "Enviar ahora" manda solo ese producto con "Actualizar" (lo demás de la báscula se queda igual; si es nuevo,
 * va también su tecla), con la misma ventana de "Enviando…", y anota el envío. Siempre está puesta (en App) para que la ventana
 * de "Enviando" siga aunque se cambie de pantalla.
 */
@Composable
fun ScaleSendAskHost() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var job by remember { mutableStateOf<ScaleJob?>(ScaleSendPreview.askJob) }
    // Producto nuevo: después de enviar se pregunta lo de las etiquetas.
    var labelsAfter by remember { mutableStateOf<Long?>(null) }
    fun done() { job = null; ScaleSendPreview.askJob = null; labelsAfter?.let { app.labelPrompt = it }; labelsAfter = null }
    job?.let { j ->
        ScaleJobDialog(j, onClose = ::done, onFile = { done(); if (app.current != Screen.ScaleSend) app.open(Screen.ScaleSend) }, fileText = "Usar el archivo")
    }
    val ask = app.scaleAsk ?: return
    val products by app.repo.products.collectAsState()
    val p = products.firstOrNull { it.id == ask.productId }
    fun later() { app.scaleAsk = null; if (ask.thenLabels) app.labelPrompt = ask.productId }
    if (p == null) {
        // Puede tardar un instante en llegar a la lista; si no aparece, no se pregunta.
        LaunchedEffect(ask) { kotlinx.coroutines.delay(3000); if (app.scaleAsk == ask) later() }
        return
    }
    val s = app.settings
    val mine = remember(products, s.scaleCodeLen, p.id) { ScaleSend.oneItem(products, p.id, s.scaleCodeLen).firstOrNull() }
    fun sendNow() {
        val items = ScaleSend.oneItem(app.repo.products.value, ask.productId, app.settingsNow.scaleCodeLen)
        app.scaleAsk = null
        if (items.isEmpty()) { if (ask.thenLabels) app.labelPrompt = ask.productId; app.toast("Este producto no se puede enviar a la báscula"); return }
        labelsAfter = if (ask.thenLabels) ask.productId else null
        job = ScaleJob("Enviando ${items.single().first.name}…", 0, 1)
        scope.launch {
            runCatching { app.sendToScale(items, ScaleMode.UPDATE, single = true) { d, t -> job = job?.copy(done = d, total = t) } }
                .onSuccess { note -> job = job?.copy(done = 1, result = note.text, tone = note.tone) }
                .onFailure { job = job?.copy(error = it.message ?: RongtaNet.NO_ANSWER) }
        }
    }
    val muted = AppTheme.extra.muted
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = ::later,
        icon = { Icon(Icons.Rounded.Scale, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("¿Enviarlo a la báscula ahora?") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                // El producto como va a la báscula: número, nombre, precio por libra y su tecla.
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CodeChip(mine?.first?.code ?: p.scaleCode)
                    Spacer(Modifier.width(10.dp))
                    // En dos líneas, para que el nombre no se corte en el celular: "Queso de freir" y "275.00 / lb · tecla 1 · 15 días".
                    Column(Modifier.weight(1f)) {
                        Text(mine?.first?.name ?: ScaleSend.scaleName(p), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)) { append(Money.plain(ScaleSend.lbPrice(p)) + " / lb") }
                            listOfNotNull(ScaleSend.hotkeyText(mine?.second?.code), if (p.shelfDays > 0) daysText(p.shelfDays) else null).forEach { append(" · $it") }
                        }, fontSize = 12.5.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Se envía solo este producto. Lo demás de la báscula se queda igual.", fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text("Si no, la báscula sigue imprimiendo lo de antes hasta que envíes desde Inventario → Báscula.", fontSize = 12.5.sp, color = muted)
            }
        },
        confirmButton = { Button(onClick = ::sendNow, shape = RoundedCornerShape(12.dp)) { Text("Enviar ahora") } },
        dismissButton = { TextButton(onClick = ::later) { Text("Después") } },
    )
}
