package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.Washes
import com.vitrinapos.db.WashTicket
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.rememberSafeScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/**
 * Pantalla de turnos para la TV del lavadero (sin menús): lavando ahora, siguientes y listos para recoger.
 * Las placas salen tapadas y nunca el nombre del cliente. Se actualiza sola.
 */
@Composable
fun WashTvScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val now by produceState(Time.now()) { while (true) { delay(15_000); value = Time.now() } }
    val day = Washes.day(now)
    val flow = remember(day) { app.repo.washBoard(day) }
    val board by flow.collectAsState(emptyList())
    val open = board.filter { it.status in WashStatus.open }.sortedBy { it.createdAt }
    val (waits, _) = Washes.waits(open.map { Triple(it.status, it.minutes, it.startedAt) }, s.washBays, now)
    val queue = open.filter { it.status == WashStatus.QUEUE }
    var linkDialog by remember { mutableStateOf(false) }
    if (linkDialog) TvLinkDialog(app) { linkDialog = false }

    val bg = Color(0xFF0B1620)
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        val wide = maxWidth >= 760.dp
        val big = (maxWidth.value / 34f).coerceIn(26f, 72f)
        Column(Modifier.fillMaxSize().padding(if (wide) 28.dp else 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // En el celular, su flecha para volver a donde se estaba (en la TV no: ahí se queda puesta).
                if (app.narrow && app.hasUpArrow) {
                    androidx.compose.material3.IconButton(onClick = { app.back() }) {
                        Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White)
                    }
                }
                Icon(Icons.Rounded.LocalCarWash, null, tint = Color(0xFF36C2F0), modifier = Modifier.size((big * 0.9f).dp))
                Spacer(Modifier.width(12.dp))
                Text("${s.businessName} · Turnos", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = (big * 0.75f).sp, modifier = Modifier.weight(1f), maxLines = 1)
                Text(Time.time(now), color = Color.White, fontSize = (big * 0.75f).sp)
            }
            Spacer(Modifier.height(18.dp))
            val cols: List<@Composable (Modifier) -> Unit> = listOf(
                { m -> TvColumn("LAVANDO AHORA", Color(0xFF8FB3CF), Color(0xFF1C2E3D), m, big,
                    open.filter { it.status == WashStatus.WASHING || it.status == WashStatus.DETAIL }.map { t ->
                        val left = Washes.remaining(t.minutes, t.startedAt, now)
                        TvItem(t, listOfNotNull(t.bay.takeIf { it > 0 }?.let { "Bahía $it" }, if (t.status == WashStatus.DETAIL) "detalles" else null,
                            if (t.minutes > 0) (if (left > 0) "faltan $left min" else "casi listo") else null).joinToString(" · "))
                    }, "Nadie en las bahías") },
                { m -> TvColumn("SIGUIENTES", Color(0xFF8FB3CF), Color(0xFF1C2E3D), m, big,
                    queue.mapIndexed { i, t -> TvItem(t, if ((waits.getOrNull(i) ?: 0) <= 0) "es el siguiente" else "~ ${waits[i]} min") }, "No hay espera") },
                { m -> TvColumn("LISTOS · PASE A CAJA", Color(0xFF6FE0A5), Color(0xFF134A32), m, big,
                    open.filter { it.status == WashStatus.READY }.sortedBy { it.readyAt ?: it.updatedAt }.map { t ->
                        val ago = ((now - (t.readyAt ?: now)) / 60_000).toInt()
                        TvItem(t, if (ago <= 0) "¡Listo!" else "Listo hace $ago min")
                    }, "—") },
            )
            if (wide) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                cols.forEachIndexed { i, c -> c(Modifier.weight(if (i == 0) 1.15f else 1f).fillMaxHeight()) }
            } else Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cols.forEach { it(Modifier.fillMaxWidth()) }
            }
        }
        // Controles discretos (para salir o ponerla en una TV con el enlace).
        Row(Modifier.align(Alignment.BottomEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { linkDialog = true }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.55f))) {
                Icon(Icons.Rounded.Cast, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Poner en una TV")
            }
            TextButton(onClick = { app.back() }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.55f))) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Salir")
            }
        }
    }
}

private class TvItem(val t: WashTicket, val detail: String)

@Composable
private fun TvColumn(title: String, titleColor: Color, rowColor: Color, modifier: Modifier, big: Float, items: List<TvItem>, empty: String) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF13212D)).padding(16.dp)) {
        Text(title, color = titleColor, fontWeight = FontWeight.Bold, fontSize = (big * 0.36f).sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(12.dp))
        if (items.isEmpty()) Text(empty, color = Color(0xFF6C8396), fontSize = (big * 0.34f).sp)
        items.take(6).forEach { i ->
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(14.dp)).background(rowColor).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(Washes.turn(i.t.number), color = Color.White, fontWeight = FontWeight.Black, fontSize = big.sp, modifier = Modifier.widthIn(min = (big * 3.6f).dp))
                Column {
                    Text(Washes.maskPlate(i.t.plate), color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = (big * 0.45f).sp)
                    Text(i.detail, color = Color(0xFFA7BCCB), fontSize = (big * 0.32f).sp)
                }
            }
        }
        if (items.size > 6) Text("+ ${items.size - 6} más", color = Color(0xFF6C8396), fontSize = (big * 0.32f).sp)
    }
}

/** El enlace privado para abrir la pantalla en el navegador de una Smart TV (o en otra computadora). */
@Composable
private fun TvLinkDialog(app: AppState, onDone: () -> Unit) {
    val s = app.settings
    val scope = rememberSafeScope()
    val clipboard = LocalClipboardManager.current
    val canEdit = app.can(com.vitrinapos.data.Permission.SETTINGS)
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (app.bookingBaseUrl.isBlank()) app.loadBookingBase() }
    val link = app.washScreenLink()
    fun newKey(off: Boolean = false) {
        busy = true
        scope.launch {
            runCatching {
                app.repo.updateSettings { it.copy(washScreenKey = if (off) "" else Washes.newScreenKey(),
                    bookingSlug = it.bookingSlug.ifBlank { Bookings.slug(it.businessName).ifBlank { "mi-lavadero" } }) }
            }.onFailure { app.toast(it.message ?: "No se pudo") }
            busy = false
        }
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Poner la pantalla en una TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Dos formas:", fontWeight = FontWeight.SemiBold)
                Text("1. Conecta esta computadora (o una tableta) a la TV y deja esta pantalla abierta. En la computadora, F11 la pone a pantalla completa.", fontSize = 14.sp)
                if (app.graph.cloud == null) {
                    Text("2. Con un enlace en el navegador de una Smart TV: necesita que el negocio trabaje en la nube.", fontSize = 14.sp, color = com.vitrinapos.ui.theme.AppTheme.extra.muted)
                } else if (link == null) {
                    Text("2. Abre un enlace privado en el navegador de una Smart TV, sin instalar nada.", fontSize = 14.sp)
                    if (canEdit) Button(onClick = { newKey() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text("Crear el enlace para la TV") }
                    else Text("Pídele a quien tiene permiso de Configuración que cree el enlace.", fontSize = 13.sp)
                } else {
                    Text("2. Abre este enlace en el navegador de una Smart TV (o escanea el QR con un celular para enviarlo):", fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        QrCodeImage(link, Modifier.size(110.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(link.removePrefix("https://"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(link)); app.toastCopied("Enlace copiado") }, shape = RoundedCornerShape(10.dp)) { Text("Copiar") }
                                OutlinedButton(onClick = { app.platform.shareText(link, "Pantalla de turnos") }, shape = RoundedCornerShape(10.dp)) { Text("Compartir") }
                            }
                        }
                    }
                    Text("El enlace es privado: muestra los turnos con las placas tapadas, sin nombres. Si se comparte de más, cámbialo.", fontSize = 12.sp,
                        color = com.vitrinapos.ui.theme.AppTheme.extra.muted)
                    if (canEdit) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { newKey() }, enabled = !busy) { Text("Cambiar el enlace") }
                        TextButton(onClick = { newKey(off = true) }, enabled = !busy) { Text("Apagarlo", color = MaterialTheme.colorScheme.error) }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Avisar al marcar listo", fontWeight = FontWeight.SemiBold)
                        Text("Al pasar un vehículo a “Listo”, sale el botón para avisarle al cliente por WhatsApp.", fontSize = 12.sp, color = com.vitrinapos.ui.theme.AppTheme.extra.muted)
                    }
                    Switch(checked = s.washNotifyReady, enabled = canEdit && !busy, onCheckedChange = { on ->
                        scope.launch { runCatching { app.repo.updateSettings { it.copy(washNotifyReady = on) } }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    })
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDone) { Text("Listo") } },
    )
}
