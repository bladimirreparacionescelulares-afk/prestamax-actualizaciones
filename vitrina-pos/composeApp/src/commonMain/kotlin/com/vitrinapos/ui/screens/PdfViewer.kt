package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.platform.PdfPages
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.EmptyState
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import com.vitrinapos.ui.components.TouchLazyColumn

/** Abre un PDF en el visor de la app (2.6): cotizaciones, facturas A4 y etiquetas en hoja. */
fun AppState.openPdf(file: File, title: String = file.nameWithoutExtension) = open(Screen.PdfViewer(file.path, title))

private const val MAX_ZOOM = 5f
private val PAGE_GAP = 12.dp
private val MAX_PAGE_WIDTH = 860.dp

/** Tamaño de papel conocido para el subtítulo: A4, Carta u otro (en milímetros). */
private fun paperName(w: Float, h: Float): String {
    fun near(a: Float, b: Float) = kotlin.math.abs(a - b) < 4f
    val (s, l) = minOf(w, h) to maxOf(w, h)
    return when {
        near(s, 595f) && near(l, 842f) -> "A4"
        near(s, 612f) && near(l, 792f) -> "Carta"
        else -> "${(w / 72f * 25.4f).roundToInt()} × ${(h / 72f * 25.4f).roundToInt()} mm"
    }
}

/**
 * Visor de PDF dentro de la app: las hojas ajustadas al ancho, acercar con dos dedos o Ctrl + rueda del ratón,
 * moverse arrastrando, doble toque para volver a ajustar, y Compartir, Imprimir y Guardar (iguales en el celular y en la PC).
 */
@Composable
fun PdfViewerScreen(path: String, title: String) {
    val app = LocalAppState.current
    val file = remember(path) { File(path) }
    val doc = remember(path) { app.platform.openPdf(file) }
    DisposableEffect(doc) { onDispose { runCatching { doc?.close() } } }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val files = rememberFileExchange()
    val pdfTitle = if (title.endsWith(".pdf", true)) title else "$title.pdf"

    fun share() = app.platform.shareFile(file, "application/pdf", title)
    fun print() { scope.launch { app.platform.printPdf(file, title)?.let { app.toast(it) } } }
    fun save() = files.saveAs(pdfTitle, "application/pdf", { out -> file.inputStream().use { it.copyTo(out) } }) { ok -> if (ok) app.toast("PDF guardado") }

    if (doc == null || doc.count == 0) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(pdfTitle, onBack = { app.back() })
            EmptyState(Icons.Rounded.PictureAsPdf, "No se pudo abrir el PDF", "El archivo no existe o está dañado.")
        }
        return
    }
    val (pw, ph) = doc.size(0)
    val subtitle = "${doc.count} ${if (doc.count == 1) "página" else "páginas"} · ${paperName(pw, ph)}"
    val view = remember(doc) { PdfViewState(doc) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            if (wide) {
                // Computadora: todo arriba, en una sola barra.
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                    Column(Modifier.weight(1f)) {
                        Text(pdfTitle, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                        Text(subtitle, fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    ToolButton(Icons.Rounded.ZoomOut, "Alejar") { view.zoomBy(1 / 1.25f) }
                    Text(view.zoomLabel(), fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    ToolButton(Icons.Rounded.ZoomIn, "Acercar") { view.zoomBy(1.25f) }
                    ToolButton(Icons.Rounded.FitScreen, "Ajustar al ancho", label = "Ajustar") { view.fit() }
                    Box(Modifier.width(1.dp).height(28.dp).background(AppTheme.extra.line))
                    ToolButton(Icons.Rounded.Print, "Imprimir", label = "Imprimir") { print() }
                    ToolButton(Icons.Rounded.Download, "Guardar", label = "Guardar") { save() }
                    ToolButton(Icons.Rounded.Share, "Compartir", label = "Compartir") { share() }
                }
            } else {
                ScreenHeader(pdfTitle, subtitle = subtitle, onBack = { app.back() }) {
                    IconButton(onClick = ::share) { Icon(Icons.Rounded.Share, "Compartir") }
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide && doc.count > 1) Thumbnails(doc, view)
                Pages(doc, view, wide, Modifier.weight(1f).fillMaxHeight())
            }
            if (!wide) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BottomAction(Icons.Rounded.Share, "Compartir", Modifier.weight(1f), ::share)
                    BottomAction(Icons.Rounded.Print, "Imprimir", Modifier.weight(1f), ::print)
                    BottomAction(Icons.Rounded.Download, "Guardar", Modifier.weight(1f), ::save)
                }
            }
        }
    }
}

/** Dónde se mira: el acercamiento y el desplazamiento, con las hojas ajustadas al ancho de la pantalla. */
private class PdfViewState(val doc: PdfPages) {
    var scale by mutableStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var viewport by mutableStateOf(IntSize.Zero)
    /** Alto y ancho de cada hoja (en píxeles, sin acercar) y dónde empieza cada una. */
    var pageW = 0f
    var tops = FloatArray(0)
    var heights = FloatArray(0)
    var contentW = 0f
    var contentH = 0f
    var gap = 0f

    fun layout(viewport: IntSize, maxPage: Float, gap: Float) {
        this.gap = gap
        pageW = minOf(viewport.width - gap * 2, maxPage).coerceAtLeast(1f)
        heights = FloatArray(doc.count) { i -> val (w, h) = doc.size(i); pageW * h / w }
        tops = FloatArray(doc.count)
        var y = gap
        for (i in 0 until doc.count) { tops[i] = y; y += heights[i] + gap }
        contentW = viewport.width.toFloat()
        contentH = y
        this.viewport = viewport
        offset = clamp(offset, scale)
    }

    fun clamp(o: Offset, s: Float): Offset {
        val w = contentW * s
        val h = contentH * s
        val x = if (w <= viewport.width) (viewport.width - w) / 2 else o.x.coerceIn(viewport.width - w, 0f)
        val y = if (h <= viewport.height) 0f else o.y.coerceIn(viewport.height - h, 0f)
        return Offset(x, y)
    }

    /** Acerca o aleja manteniendo quieto el punto [focus] de la pantalla. */
    fun zoomAt(focus: Offset, factor: Float) {
        val s = (scale * factor).coerceIn(1f, MAX_ZOOM)
        val o = (offset - focus) * (s / scale) + focus
        scale = s
        offset = clamp(o, s)
    }

    fun zoomBy(factor: Float) = zoomAt(Offset(viewport.width / 2f, viewport.height / 2f), factor)
    fun fit() { scale = 1f; offset = clamp(Offset(0f, offset.y / scale), 1f) }
    fun pan(d: Offset) { offset = clamp(offset + d, scale) }
    fun zoomLabel() = if (scale < 1.01f) "Ajustado" else "${(scale * 100).roundToInt()} %"

    /** La hoja que ocupa la parte de arriba de la pantalla. */
    fun currentPage(): Int {
        val y = (-offset.y + viewport.height / 3f) / scale
        var p = 0
        for (i in tops.indices) if (tops[i] <= y) p = i
        return p
    }

    fun goTo(page: Int) { offset = clamp(Offset(offset.x, -(tops.getOrElse(page) { 0f } - gap) * scale), scale) }

    fun visible(page: Int): Boolean {
        if (page !in tops.indices) return false
        val top = tops[page] * scale + offset.y
        val bottom = top + heights[page] * scale
        return bottom > -viewport.height * 0.5f && top < viewport.height * 1.5f
    }
}

@Composable
private fun Pages(doc: PdfPages, view: PdfViewState, wide: Boolean, modifier: Modifier) {
    val app = LocalAppState.current
    val density = LocalDensity.current
    val gap = with(density) { PAGE_GAP.toPx() }
    val maxPage = with(density) { MAX_PAGE_WIDTH.toPx() }
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(4_000); hint = false }
    Box(
        modifier.background(Color(0xFF8A8F8D)).clipToBounds()
            .onSizeChanged { view.layout(it, maxPage, gap) }
            .pointerInput(view) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    if (zoom != 1f) view.zoomAt(centroid, zoom)
                    view.pan(pan)
                }
            }
            .pointerInput(view) {
                detectTapGestures(onDoubleTap = { p -> if (view.scale > 1.01f) view.fit() else view.zoomAt(p, 2.5f) })
            }
            .pointerInput(view) {
                // Rueda del ratón: mueve la hoja; con Ctrl, acerca o aleja donde está el puntero.
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val change = e.changes.firstOrNull() ?: continue
                        val d = change.scrollDelta
                        if (e.keyboardModifiers.isCtrlPressed || e.keyboardModifiers.isMetaPressed) view.zoomAt(change.position, if (d.y < 0) 1.15f else 1 / 1.15f)
                        else view.pan(Offset(-d.x * 60f, -d.y * 60f))
                        change.consume()
                    }
                }
            }
            .semantics { contentDescription = "Hojas del PDF" },
    ) {
        if (view.viewport != IntSize.Zero && view.tops.size == doc.count) {
            val quality = when { view.scale < 1.5f -> 1; view.scale < 2.6f -> 2; else -> 3 }
            Box(
                Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .requiredSize(with(density) { view.contentW.toDp() }, with(density) { view.contentH.toDp() })
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = view.scale; scaleY = view.scale
                        translationX = view.offset.x; translationY = view.offset.y
                    },
            ) {
                for (i in 0 until doc.count) {
                    PageImage(doc, i, view, quality, Modifier
                        .offset(with(density) { ((view.contentW - view.pageW) / 2).toDp() }, with(density) { view.tops[i].toDp() })
                        .size(with(density) { view.pageW.toDp() }, with(density) { view.heights[i].toDp() }))
                }
            }
        }
        // Barra flotante: acercar, alejar y la hoja en la que se está.
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xE6202423)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!wide) {
                IconButton(onClick = { view.zoomBy(1 / 1.25f) }) { Icon(Icons.Rounded.ZoomOut, "Alejar", tint = Color.White) }
                Text(view.zoomLabel(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                IconButton(onClick = { view.zoomBy(1.25f) }) { Icon(Icons.Rounded.ZoomIn, "Acercar", tint = Color.White) }
                Box(Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.3f)))
            }
            Text("  Pág. ${view.currentPage() + 1} / ${doc.count}  ", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
        }
        if (hint) {
            Text(
                if (app.platform.isDesktop) "Ctrl + rueda del ratón para acercar · arrastra para moverte" else "Pellizca para acercar · doble toque para ajustar",
                color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3202423)).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/** Una hoja: se dibuja solo si está a la vista, más nítida cuanto más se acerca. */
@Composable
private fun PageImage(doc: PdfPages, page: Int, view: PdfViewState, quality: Int, modifier: Modifier) {
    val app = LocalAppState.current
    val visible = view.visible(page)
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    val widthPx = (view.pageW * quality).roundToInt().coerceIn(200, 3000)
    LaunchedEffect(visible, widthPx) {
        if (!visible) { bitmap = null; return@LaunchedEffect }
        if ((bitmap?.width ?: 0) == widthPx) return@LaunchedEffect
        bitmap = withContext(app.platform.io) { runCatching { doc.render(page, widthPx) }.getOrNull() } ?: bitmap
    }
    Box(modifier.shadow(4.dp).background(Color.White)) {
        bitmap?.let { Image(it, "Página ${page + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
    }
}

/** Miniaturas de las hojas (computadora): un clic lleva a esa hoja. */
@Composable
private fun Thumbnails(doc: PdfPages, view: PdfViewState) {
    val app = LocalAppState.current
    val current = view.currentPage()
    TouchLazyColumn(Modifier.width(150.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer),
        contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        items(doc.count) { i ->
            val thumb by produceState<ImageBitmap?>(null, i) { value = withContext(app.platform.io) { runCatching { doc.render(i, 220) }.getOrNull() } }
            val (w, h) = doc.size(i)
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { view.goTo(i) }) {
                Box(Modifier.width(110.dp).aspectRatio(w / h).background(Color.White)
                    .border(BorderStroke(if (i == current) 3.dp else 1.dp, if (i == current) MaterialTheme.colorScheme.primary else AppTheme.extra.line))) {
                    thumb?.let { Image(it, "Miniatura de la página ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                }
                Text("${i + 1}", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, description: String, label: String? = null, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, description, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        if (label != null) { Spacer(Modifier.width(6.dp)); Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun BottomAction(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.dp, AppTheme.extra.line), RoundedCornerShape(14.dp)).clickable(onClick = onClick)
        .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
