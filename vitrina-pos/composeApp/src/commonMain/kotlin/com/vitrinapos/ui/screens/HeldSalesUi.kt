package com.vitrinapos.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.vitrinapos.AppState
import com.vitrinapos.data.HeldSale
import com.vitrinapos.data.HeldSales
import com.vitrinapos.data.Money
import com.vitrinapos.data.Permission
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.typingField
import com.vitrinapos.ui.components.TouchLazyRow

/** "RD$165" (sin los .00), como en la maqueta de las ventas en espera. */
private fun shortMoney(cents: Long, sym: String) = Money.format(cents, sym).removeSuffix(".00")

/** La hora para "hace 4 min": se pone al día cada 20 segundos (y al cambiar las ventas en espera). */
@Composable
fun rememberHeldNow(app: AppState): Long {
    val now by produceState(app.clock(), app.heldSales.size) {
        while (true) { value = app.clock(); kotlinx.coroutines.delay(20_000) }
    }
    return now
}

/** Un cuadro de ventana con el estilo de las maquetas (blanco, bordes redondos y sin los botones de AlertDialog). */
@Composable
private fun HeldDialogCard(onDismiss: () -> Unit, tag: String, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, modifier = Modifier.widthIn(max = 460.dp).testTag(tag)) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

/** Los atajos de nombre: "Mesa 1", "Mesa 2", "Delivery" y el cliente elegido. */
@Composable
private fun QuickName(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else AppTheme.extra.line),
    ) { Text(text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** "Poner en espera": nombre corto opcional (o un atajo) y Enter guarda. El carrito queda listo para el siguiente. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HoldDialog(app: AppState) {
    val s = app.settings
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val total = app.repo.totalsFor(app.cart, app.cartDiscount, s).total
    val fallback = HeldSales.nextName(app.heldSales)
    fun save() {
        if (app.cart.isEmpty()) { app.holdAsk = false; return }
        val held = app.holdCart(name)
        app.holdAsk = false
        held?.let { app.toast("En espera: ${it.name}. Listo para el siguiente") }
    }
    HeldDialogCard({ app.holdAsk = false }, "espera-dialogo") {
        Column {
            Text("Poner en espera", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            Text("${HeldSales.countText(app.cart.size)} · ${Money.format(total, s.currencySymbol)}", fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it.replace("\n", "").take(40) },
            placeholder = { Text("Nombre (opcional)") }, singleLine = true, shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).typingField().testTag("espera-nombre")
                .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { save(); true } else false },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val quick = listOf("Mesa 1", "Mesa 2", "Delivery")
            quick.forEach { q -> QuickName(q, name == q) { name = q } }
            app.cartClient?.name?.takeIf { it.isNotBlank() }?.let { c -> QuickName("Cliente: $c", name == c) { name = c } }
        }
        Text("Vacío = \"$fallback\"", fontSize = 13.sp, color = AppTheme.extra.muted)
        Button(
            onClick = { save() }, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("espera-guardar"), shape = RoundedCornerShape(14.dp),
        ) { Text("Guardar y atender al siguiente", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(50); runCatching { focus.requestFocus() } }
}

/** Menú de una venta en espera (mantener presionado o clic derecho): quién la guardó, retomarla o borrarla. */
@Composable
private fun HeldMenu(app: AppState, sale: HeldSale, now: Long, open: Boolean, onClose: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val sym = app.settings.currencySymbol
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).widthIn(max = 260.dp)) {
            Text(sale.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(sale.userName.takeIf { it.isNotBlank() }?.let { "Guardada por $it" }, "hace ${HeldSales.ageText(sale, now)}").joinToString(" · "),
                fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.testTag("espera-quien"),
            )
            Text("${HeldSales.countText(sale.count)} · ${Money.format(app.heldTotal(sale), sym)}", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text("Retomar") }, onClick = { onClose(); app.resumeHeld(sale.id) })
        DropdownMenuItem(text = { Text("Borrar…", color = AppTheme.extra.danger) }, onClick = { onClose(); confirm = true }, modifier = Modifier.testTag("espera-borrar"))
    }
    if (confirm) com.vitrinapos.ui.components.ConfirmDialog(
        "Borrar la venta en espera",
        "Se borra \"${sale.name}\" (${HeldSales.countText(sale.count)}, ${Money.format(app.heldTotal(sale), sym)}). Queda anotado en la Actividad.",
        "Borrar", onConfirm = { confirm = false; app.deleteHeld(sale.id) }, onDismiss = { confirm = false }, destructive = true,
    )
}

/** Clic derecho (computadora): abre el menú de la venta en espera. */
private fun Modifier.onRightClick(action: () -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) { e.changes.forEach { it.consume() }; action() }
        }
    }
}

/** Una pastilla de venta en espera: "Juan · 3 · 4 min" (en amarillo si lleva 30 minutos o más). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeldPill(app: AppState, sale: HeldSale, now: Long, phone: Boolean) {
    var menu by remember { mutableStateOf(false) }
    val ex = AppTheme.extra
    val stale = HeldSales.stale(sale, now)
    val fg = if (stale) ex.warn else MaterialTheme.colorScheme.onSurface
    Box {
        Row(
            Modifier.then(if (phone) Modifier.shadow(3.dp, RoundedCornerShape(50)) else Modifier).clip(RoundedCornerShape(50))
                .background(if (stale) ex.warnSoft else MaterialTheme.colorScheme.surface)
                .border(if (stale) 1.5.dp else 1.dp, if (stale) ex.warn else ex.line, RoundedCornerShape(50))
                .onRightClick { menu = true }
                .combinedClickable(onClickLabel = "Retomar ${sale.name}", onLongClick = { menu = true }) { app.resumeHeld(sale.id) }
                .heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag(if (stale) "espera-tab-vieja" else "espera-tab"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (phone) { Icon(Icons.Rounded.Pause, null, tint = fg, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 14.sp)) { append(sale.name) }
                    withStyle(SpanStyle(fontSize = if (phone) 14.sp else 12.sp, fontWeight = if (phone) FontWeight.Bold else FontWeight.Normal, color = if (stale) ex.warn else if (phone) fg else ex.muted)) {
                        append(" · ${sale.count}")
                        if (!phone) append(" · ${HeldSales.ageText(sale, now)}")
                    }
                },
                color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = if (phone) 170.dp else 200.dp),
            )
        }
        HeldMenu(app, sale, now, menu) { menu = false }
    }
}

/** Computadora: las pestañas arriba del carrito ("Actual · 2", "Juan · 3 · 4 min", "+ Nueva"). Se acomodan en filas. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HeldTabs(app: AppState) {
    val now = rememberHeldNow(app)
    val primary = MaterialTheme.colorScheme.primary
    FlowRow(Modifier.fillMaxWidth().testTag("espera-pestanas"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(primary).heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp).testTag("espera-actual"),
            contentAlignment = Alignment.Center,
        ) {
            Text("Actual" + if (app.cart.isNotEmpty()) " · ${app.cart.size}" else "", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        app.heldSales.forEach { sale -> androidx.compose.runtime.key(sale.id) { HeldPill(app, sale, now, phone = false) } }
        Box(
            Modifier.clip(RoundedCornerShape(50))
                .drawBehind {
                    drawRoundRect(primary.copy(alpha = 0.55f), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))), cornerRadius = CornerRadius(size.height / 2))
                }
                .clickable(onClickLabel = "Nueva venta") { app.newSale() }
                .heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp).testTag("espera-nueva"),
            contentAlignment = Alignment.Center,
        ) { Text("+ Nueva", color = primary, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
    }
}

/** Celular: las ventas en espera en una fila que se desliza, justo arriba de la barra del carrito ("⏸ Juan · 3"). */
@Composable
fun HeldChips(app: AppState, modifier: Modifier = Modifier) {
    val now = rememberHeldNow(app)
    TouchLazyRow(modifier.fillMaxWidth().testTag("espera-chips"), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(app.heldSales, key = { it.id }) { sale -> HeldPill(app, sale, now, phone = true) }
    }
}

/** Al retomar con precios que cambiaron: "Juan · en espera hace 4 min" y el precio nuevo (o el de antes, con permiso). */
@Composable
fun HeldResumeDialog(app: AppState) {
    val r = app.heldResume ?: return
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val canKeep = app.can(Permission.CHANGE_PRICES)
    val minutes = HeldSales.ageText(r.sale, app.clock())
    HeldDialogCard({ app.heldResume = null }, "espera-precios") {
        Text("${r.sale.name} · en espera hace $minutes", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.warnSoft).padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(HeldSales.changesTitle(r.changes.size), fontWeight = FontWeight.Bold, color = ex.warn, fontSize = 14.sp)
            r.changes.forEach { c ->
                Text(
                    buildAnnotatedString {
                        append("${c.name}: ${shortMoney(c.old, sym)} → ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(shortMoney(c.new, sym)) }
                    },
                    fontSize = 14.sp, color = ex.warn,
                )
            }
            if (r.missing.isNotEmpty()) Text(HeldSales.missingText(r.missing), fontSize = 13.sp, color = ex.danger, modifier = Modifier.padding(top = 4.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (canKeep) OutlinedButton(
                onClick = { app.keepHeldPrices() }, modifier = Modifier.weight(1f).height(56.dp).testTag("espera-precio-antes"), shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) { Text("Dejar el precio de antes", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 17.sp) }
            Button(
                onClick = { app.heldResume = null }, modifier = Modifier.weight(if (canKeep) 1.4f else 1f).height(56.dp).testTag("espera-precio-nuevo"), shape = RoundedCornerShape(14.dp),
            ) { Text("Usar el precio nuevo", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
        }
    }
}

/**
 * Al cerrar la caja con ventas en espera en este equipo: no deja cerrar sin decidir. "Ir a cobrarlas" lleva a Vender;
 * "Borrarlas y cerrar" sigue con el cierre y las borra (queda en la Actividad).
 */
@Composable
fun HeldCloseDialog(app: AppState, onCharge: () -> Unit, onDeleteAndClose: () -> Unit, onDismiss: () -> Unit) {
    val sym = app.settings.currencySymbol
    val ex = AppTheme.extra
    val now = rememberHeldNow(app)
    val n = app.heldSales.size
    HeldDialogCard(onDismiss, "espera-cierre") {
        Text("Tienes $n " + if (n == 1) "venta en espera" else "ventas en espera", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        Column {
            app.heldSales.forEachIndexed { i, sale ->
                if (i > 0) HorizontalDivider(color = ex.line)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${sale.name} · ${HeldSales.countText(sale.count)}", fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(sale.userName.takeIf { it.isNotBlank() }, "hace ${HeldSales.ageText(sale, now)}").joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(Money.format(app.heldTotal(sale), sym), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
        Text(
            "Si cierras así, se borran. ¿Las cobras primero?", color = ex.danger, fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.dangerSoft).padding(horizontal = 14.dp, vertical = 12.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = onCharge, modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("espera-ir-cobrar"), shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) { Text("Ir a cobrarlas", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 17.sp) }
            OutlinedButton(
                onClick = onDeleteAndClose, modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("espera-borrar-cerrar"), shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ex.danger),
            ) { Text("Borrarlas y cerrar", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 17.sp) }
        }
    }
}
