package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.DialogKeysBox
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.TouchLazyRow
import com.vitrinapos.ui.components.ZoomPanState
import com.vitrinapos.ui.components.rememberImage
import com.vitrinapos.ui.components.zoomGestures
import java.io.File

/** Solo para las capturas: abre el visor de fotos de una orden en esa foto (null = como siempre). */
object PhotoViewerPreview {
    var openFor: Long? = null
    var index = 0
}

private val ViewerBg = Color(0xFF0B0F0E)
private val ViewerChip = Color(0xFF242A28)
private val ViewerMuted = Color(0xFFB9C2BF)

/**
 * Visor de fotos a pantalla completa: la foto grande (sin recortar), "Foto · 2 de 5" arriba con [subtitle], acercar con
 * dos dedos, doble toque, la rueda del ratón o + / −, moverse arrastrando, ‹ › (o las flechas ← →, o deslizar) para pasar
 * de foto y las miniaturas abajo. Esc o ✕ cierra. Compartir (en el celular), Guardar y, si se puede, Quitar (pregunta antes;
 * Enter no la quita).
 */
@Composable
fun PhotoViewer(
    photos: List<String>,
    start: Int,
    onDismiss: () -> Unit,
    label: String = "Foto",
    subtitle: String? = null,
    fileBase: String = "foto",
    onRemove: ((String) -> Unit)? = null,
) {
    val app = LocalAppState.current
    val files = rememberFileExchange()
    var index by remember { mutableIntStateOf(start.coerceIn(0, (photos.size - 1).coerceAtLeast(0))) }
    var askRemove by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(photos.size) {
        if (photos.isEmpty()) onDismiss() else if (index > photos.lastIndex) index = photos.lastIndex
    }
    if (photos.isEmpty()) return
    val i = index.coerceIn(0, photos.lastIndex)
    val name = photos[i]
    val zoom = remember(name) { ZoomPanState() }
    fun go(d: Int) { if (photos.size > 1) index = (i + d + photos.size) % photos.size }
    val file = app.repo.imageFile(name)
    val canShare = !app.platform.isDesktop && file != null
    fun share() {
        val f = file ?: return
        // Se comparte una copia con un nombre claro (la carpeta de fotos de la app no se comparte).
        val copy = File(app.repo.docsDir, "$fileBase-${i + 1}.jpg")
        runCatching { f.copyTo(copy, overwrite = true) }.onSuccess { app.platform.shareFile(copy, "image/jpeg", "$label ${i + 1} de ${photos.size}") }
            .onFailure { app.toast("No se pudo compartir la foto") }
    }
    fun save() {
        val f = file ?: return app.toast("La foto todavía no llega a este equipo")
        files.saveAs("$fileBase-${i + 1}.jpg", "image/jpeg", { out -> f.inputStream().use { it.copyTo(out) } }) { ok -> if (ok) app.toast("Foto guardada") }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        DialogKeysBox(
            onEsc = onDismiss,
            modifier = Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                when {
                    e.type != KeyEventType.KeyDown -> e.key == Key.DirectionLeft || e.key == Key.DirectionRight
                    e.key == Key.DirectionLeft -> { go(-1); true }
                    e.key == Key.DirectionRight -> { go(1); true }
                    e.key == Key.Plus || e.key == Key.Equals || e.key == Key.NumPadAdd -> { zoom.zoomBy(1.25f); true }
                    e.key == Key.Minus || e.key == Key.NumPadSubtract -> { zoom.zoomBy(1 / 1.25f); true }
                    else -> false
                }
            },
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().background(ViewerBg).testTag("visor-fotos")) {
                val wide = maxWidth >= 700.dp
                Column(Modifier.fillMaxSize()) {
                    // Arriba: cerrar, "Foto · 2 de 5" y las acciones.
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onDismiss).testTag("visor-cerrar"),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.Close, "Cerrar", tint = Color.White, modifier = Modifier.size(26.dp)) }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("$label · ${i + 1} de ${photos.size}", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (subtitle != null) Text(subtitle, color = ViewerMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (wide) {
                                Row(Modifier.clip(RoundedCornerShape(10.dp)).background(ViewerChip), verticalAlignment = Alignment.CenterVertically) {
                                    ViewerIcon(Icons.Rounded.ZoomOut, "Alejar") { zoom.zoomBy(1 / 1.25f) }
                                    ViewerIcon(Icons.Rounded.ZoomIn, "Acercar") { zoom.zoomBy(1.25f) }
                                }
                                if (canShare) ViewerAction(Icons.Rounded.Share, "Compartir") { share() }
                                ViewerAction(Icons.Rounded.Download, "Guardar") { save() }
                                if (onRemove != null) ViewerAction(Icons.Rounded.Delete, "Quitar", Color(0xFFFF9A8A)) { askRemove = name }
                            } else {
                                if (canShare) ViewerAction(Icons.Rounded.Share, "Compartir") { share() }
                                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(ViewerChip)) { ViewerIcon(Icons.Rounded.Download, "Guardar") { save() } }
                                if (onRemove != null) Box(Modifier.clip(RoundedCornerShape(10.dp)).background(ViewerChip)) {
                                    ViewerIcon(Icons.Rounded.Delete, "Quitar", Color(0xFFFF9A8A)) { askRemove = name }
                                }
                            }
                        }
                    }
                    // La foto: ajustada (sin recortar), se acerca y se mueve.
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (wide) 72.dp else 8.dp, vertical = 8.dp)) {
                        PhotoStage(name, zoom, Modifier.fillMaxSize(), onSwipe = { go(it) })
                    }
                    Text(
                        if (app.platform.isDesktop) "Rueda del ratón o doble clic para acercar · arrastra para mover · ← → cambia de foto · Esc cierra"
                        else "Pellizca para acercar · doble toque · desliza para la siguiente",
                        color = ViewerMuted, fontSize = 12.5.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                    if (photos.size > 1) {
                        val list = rememberLazyListState()
                        LaunchedEffect(i) { runCatching { list.scrollToItem((i - 2).coerceAtLeast(0)) } }
                        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
                            TouchLazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                                itemsIndexed(photos) { k, ph ->
                                    val on = k == i
                                    ProductImage(
                                        ph, "Foto ${k + 1}",
                                        Modifier.size(if (wide) 72.dp else 60.dp, if (wide) 54.dp else 46.dp).border(BorderStroke(if (on) 2.5.dp else 0.dp, if (on) Color.White else Color.Transparent), RoundedCornerShape(10.dp))
                                            .clip(RoundedCornerShape(10.dp)).clickable { index = k }.testTag("visor-miniatura-$k"),
                                        RoundedCornerShape(10.dp), maxSide = 200, textSize = 12,
                                    )
                                }
                            }
                        }
                    } else Spacer(Modifier.height(8.dp))
                }
                // ‹ › a los lados.
                if (photos.size > 1) {
                    ArrowButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Foto anterior", Modifier.align(Alignment.CenterStart).padding(start = if (wide) 14.dp else 4.dp).testTag("visor-anterior")) { go(-1) }
                    ArrowButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Foto siguiente", Modifier.align(Alignment.CenterEnd).padding(end = if (wide) 14.dp else 4.dp).testTag("visor-siguiente")) { go(1) }
                }
            }
        }
    }
    askRemove?.let { ph ->
        // Quitar no se hace con Enter: hay que tocar el botón.
        AppAlertDialog(
            onDismissRequest = { askRemove = null },
            title = { Text("¿Quitar esta foto?") },
            text = { Text("Se quita de la orden. Queda en el historial que se quitó una foto.") },
            confirmButton = {
                TextButton(onClick = { askRemove = null; onRemove?.invoke(ph) }) { Text("Quitar", color = Color(0xFFC2412D), fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { askRemove = null }) { Text("Cancelar") } },
        )
    }
}

/** La foto en grande, ajustada al cuadro; se acerca y se mueve con [zoom]. */
@Composable
private fun PhotoStage(name: String, zoom: ZoomPanState, modifier: Modifier, onSwipe: (Int) -> Unit) {
    val app = LocalAppState.current
    val density = LocalDensity.current
    val swipe = with(density) { 80.dp.toPx() }
    // La foto completa (no la miniatura de la lista).
    val bmp = rememberImage(app.repo.imageFile(name), 2400)
    Box(
        modifier.clipToBounds().onSizeChanged { zoom.viewport = it }.zoomGestures(zoom, wheelZooms = true, swipeThresholdPx = swipe, onSwipe = onSwipe),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bmp, "Foto",
                Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = zoom.scale; scaleY = zoom.scale
                    translationX = zoom.offset.x; translationY = zoom.offset.y
                },
                contentScale = ContentScale.Fit,
            )
        } else if (app.repo.imageFile(name) == null) {
            Text("La foto todavía no llega a este equipo", color = ViewerMuted, fontSize = 14.sp)
        } else CircularProgressIndicator(color = Color.White)
    }
}

@Composable
private fun ViewerIcon(icon: ImageVector, description: String, tint: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, tint: Color = Color.White, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(ViewerChip).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp).testTag("visor-$label"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

@Composable
private fun ArrowButton(icon: ImageVector, description: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(Color(0xCC2A302E)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = Color.White, modifier = Modifier.size(30.dp)) }
}

/** Una miniatura que abre el visor: la foto recortada con una lupa en la esquina. */
@Composable
fun PhotoThumb(name: String, modifier: Modifier, shape: RoundedCornerShape = RoundedCornerShape(12.dp), lens: Boolean = true, maxSide: Int = 480, onClick: () -> Unit) {
    Box(modifier.clip(shape).clickable(onClick = onClick)) {
        ProductImage(name, "Foto", Modifier.fillMaxSize(), shape, maxSide = maxSide, textSize = 14)
        if (lens) Box(
            Modifier.align(Alignment.BottomEnd).padding(5.dp).size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f)),
            contentAlignment = Alignment.Center,
        ) { Text("🔍", fontSize = 11.sp) }
    }
}
