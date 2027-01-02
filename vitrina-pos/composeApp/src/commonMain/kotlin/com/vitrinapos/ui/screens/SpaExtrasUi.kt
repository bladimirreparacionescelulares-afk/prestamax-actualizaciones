package com.vitrinapos.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.ApptExtra
import com.vitrinapos.data.Money
import com.vitrinapos.data.SpaExtra
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.data.saveSpaExtra
import com.vitrinapos.data.spaExtrasFlow
import com.vitrinapos.db.Appointment
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AdaptiveSheet
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.MoneyInput
import com.vitrinapos.ui.components.QtyInput
import com.vitrinapos.ui.components.SheetButtons
import com.vitrinapos.ui.components.SheetTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// Masajes: extras dentro de la cita (maqueta aprobada, 95). "Extras de este servicio" en la ficha del servicio, las casillas
// con el total en Nueva cita, la línea "+ Piedras calientes, 15 min más" en la agenda y cobrar cada extra como su línea.

/** Los extras del negocio, al día. */
@Composable
fun rememberSpaExtras(): List<SpaExtra> {
    val app = LocalAppState.current
    val flow = remember(app.repo) { app.repo.spaExtrasFlow() }
    return flow.collectAsState(remember(app.repo) { SpaExtras.all(app.repo) }).value
}

/** Los servicios de masajes (también los paquetes, para las citas con paquete; no los lavados): donde se pueden poner extras. */
private fun spaServices(products: List<Product>) =
    products.filter { it.isService == 1L && it.active == 1L && it.washPrices.isBlank() }

/** "Extras de este servicio" en la ficha del servicio [productId] (ya guardado): la lista, "Cambiar" y "＋ Agregar extra". */
@Composable
fun SpaServiceExtrasCard(productId: Long, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val mine = SpaExtras.forService(rememberSpaExtras(), productId)
    var editing by remember { mutableStateOf<SpaExtra?>(null) }
    var adding by remember { mutableStateOf(false) }
    AppCard(modifier.fillMaxWidth().testTag("extras-servicio")) {
        Text("Extras de este servicio", fontWeight = FontWeight.Bold)
        mine.forEachIndexed { i, e ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, fontSize = 14.sp)
                    Text(SpaExtras.detail(e, sym), fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                LinkText("Cambiar") { editing = e }
            }
        }
        LinkText("＋ Agregar extra", Modifier.padding(top = 6.dp)) { adding = true }
        Text("Un extra se puede poner en varios servicios a la vez.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 2.dp))
    }
    if (adding || editing != null) SpaExtraSheet(editing, productId) { adding = false; editing = null }
}

@Composable
private fun LinkText(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 4.dp))
}

/** Nuevo extra o cambiar uno: nombre, precio, minutos extra (0 = sin tiempo extra) y en qué servicios va. */
@Composable
fun SpaExtraSheet(extra: SpaExtra?, productId: Long, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val services = spaServices(products)
    var name by remember { mutableStateOf(extra?.name ?: "") }
    var price by remember { mutableStateOf(extra?.price) }
    var minutes by remember { mutableStateOf<Double?>(extra?.minutes?.toDouble() ?: 0.0) }
    var picked by remember { mutableStateOf(extra?.services?.toSet() ?: setOf(productId)) }
    var busy by remember { mutableStateOf(false) }
    val mins = minutes?.toInt() ?: 0
    val ok = !busy && name.isNotBlank() && (price ?: -1) >= 0 && mins in 0..SpaExtras.MAX_MINUTES && picked.isNotEmpty()
    fun save(remove: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.saveSpaExtra(SpaExtra(extra?.id ?: SpaExtras.newId(), name.trim(), price ?: 0, mins, picked.toList()), remove) }
                .onSuccess { app.toast(if (remove) "Extra quitado" else "Extra guardado"); onDismiss() }
                .onFailure { busy = false; app.toast(it.message ?: "No se pudo guardar") }
        }
    }
    AdaptiveSheet(onDismiss = onDismiss, width = 480.dp, maxHeight = 640.dp, tag = "hoja-extra") { phone ->
        SheetTitle(if (extra == null) "Nuevo extra" else "Cambiar extra", onDismiss, subtitle = "Suma al precio y, si lleva tiempo, alarga la cita")
        Column(Modifier.weight(1f, fill = false).touchVerticalScroll(rememberScrollState()).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(name, { name = it.take(60) }, "Nombre", placeholder = "Ej.: Piedras calientes")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MoneyInput(price, { price = it }, "Precio (+${app.settings.currencySymbol})", Modifier.weight(1f))
                QtyInput(minutes, { minutes = it }, "Minutos extra", Modifier.weight(1f))
            }
            Text(if (mins > 0) "La cita dura $mins min más" else "0 = sin tiempo extra (la cita dura lo mismo)", fontSize = 12.sp, color = AppTheme.extra.muted)
            Text("En qué servicios", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            services.forEach { p ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picked = if (p.id in picked) picked - p.id else picked + p.id }.testTag("extra-servicio-${p.id}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(p.id in picked, { picked = if (it) picked + p.id else picked - p.id })
                    Text(p.name, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.whole(p.price, app.settings.currencySymbol), fontSize = 13.sp, color = AppTheme.extra.muted)
                }
            }
        }
        SheetButtons(phone, secondary = if (extra != null) { m -> OutlinedButton(enabled = !busy, onClick = { save(true) }, modifier = m, shape = RoundedCornerShape(12.dp)) {
            Text("Quitar", color = AppTheme.extra.danger)
        } } else null) { m ->
            Button(enabled = ok, onClick = { save(false) }, modifier = m.testTag("guardar-extra"), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold) }
        }
    }
}

/**
 * Nueva cita: las casillas de los extras del servicio elegido ([defs], y los que ya tenía la cita, [had]) con el total y la
 * duración (servicio + extras). [basePrice]: lo que se cobra del servicio (0 con paquete: la sesión lo cubre).
 */
@Composable
fun ApptExtrasPicker(defs: List<SpaExtra>, had: List<ApptExtra>, picked: Set<Long>, onPick: (Set<Long>) -> Unit, baseMinutes: Int, basePrice: Long, pack: Boolean) {
    val app = LocalAppState.current
    val sym = app.settings.currencySymbol
    val rows = defs.map { SpaExtras.snapshot(it) }.map { d -> had.firstOrNull { it.id == d.id } ?: d } + had.filter { h -> defs.none { it.id == h.id } }
    if (rows.isEmpty()) return
    val chosen = rows.filter { it.id in picked }
    Column(Modifier.fillMaxWidth().testTag("extras-cita")) {
        Text("Extras", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        rows.forEachIndexed { i, e ->
            if (i > 0) Divider()
            val on = e.id in picked
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(if (on) picked - e.id else picked + e.id) }.testTag("extra-${e.id}"),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(on, { onPick(if (it) picked + e.id else picked - e.id) })
                Text(e.name, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(SpaExtras.pickText(e.price, e.minutes, sym), fontSize = 13.sp)
            }
        }
        Divider()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Total · ${baseMinutes + SpaExtras.minutes(chosen)} min", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(Money.whole(basePrice + SpaExtras.price(chosen), sym), fontWeight = FontWeight.Bold)
        }
        if (pack && chosen.isNotEmpty()) Text("Con el paquete: la sesión cubre el servicio y los extras se cobran al terminar.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

/** "+ Piedras calientes, 15 min más" debajo de la cita (nada si no lleva extras). */
@Composable
fun ApptExtrasLine(a: Appointment, size: TextUnit = 12.sp, color: androidx.compose.ui.graphics.Color = AppTheme.extra.muted) {
    val text = SpaExtras.agendaText(a)
    if (text.isNotEmpty()) Text(text, fontSize = size, lineHeight = size * 1.25f, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Lo que dice el botón de terminar una cita con extras ("Terminar y cobrar RD$3,500" o "…usar la sesión y cobrar extras RD$400"). */
fun apptFinishText(a: Appointment, product: Product?, sym: String): String? {
    val extras = SpaExtras.price(a)
    if (SpaExtras.of(a).isEmpty()) return null
    return if (a.packageId != null) "Terminar, usar la sesión y cobrar extras ${Money.format(extras, sym)}"
    else "Terminar y cobrar ${Money.format((product?.price ?: 0) + extras, sym)}"
}

/** Cobrar la cita en Vender: el servicio (sin paquete) y cada extra como su propia línea. */
fun chargeAppointment(app: AppState, a: Appointment, product: Product?, client: Client?) {
    val lines = SpaExtras.cartLines(a, product)
    if (lines.isEmpty()) return
    lines.forEach { app.cart.add(it) }
    app.cartClient = client
    app.selectTab(Screen.Pos)
    app.open(Screen.Checkout)
}
