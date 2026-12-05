package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.net.TransferRequest
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun monthsText(m: Int) = if (m == 12) "1 año" else if (m == 1) "1 mes" else "$m meses"
private fun rd(c: Long) = Money.format(c, "RD$")

/** Estado de un pago, en palabras y colores. */
@Composable
fun PaymentStatePill(p: PaymentInfo) {
    val ex = AppTheme.extra
    when (p.state) {
        "aprobado" -> Pill("Pagado", ex.ok, ex.okSoft)
        "rechazado" -> Pill("Rechazado", ex.danger, ex.dangerSoft)
        else -> Pill("En revisión", ex.warn, ex.warnSoft)
    }
}

/**
 * Pagar el plan (2.8): 1 mes, 3 meses o 1 año, con las formas de pago que tenga activas Vitrina POS.
 * Por transferencia: las cuentas, la referencia y la foto del comprobante; queda en revisión y el plan se extiende al aprobarlo.
 */
@Composable
fun PayPlanScreen(startTransfer: Boolean = false) {
    val app = LocalAppState.current
    val cloud = app.graph.cloud
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var view by remember { mutableStateOf<BillingView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var months by remember { mutableIntStateOf(1) }
    var method by remember { mutableStateOf<String?>(null) }
    var transferStep by remember { mutableStateOf(startTransfer) }
    var reference by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<File?>(null) }
    // Foto que se está viendo en grande (la elegida o el comprobante de un pago ya enviado).
    var viewing by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    viewing?.let { ReceiptViewer(it) { viewing = null } }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    // Pago en línea abierto en el navegador: se revisa cada pocos segundos hasta que quede aprobado.
    var waitingId by remember { mutableStateOf<Long?>(null) }
    var paidOk by remember { mutableStateOf<PaymentInfo?>(null) }
    val ex = AppTheme.extra
    LaunchedEffect(waitingId) {
        val id = waitingId ?: return@LaunchedEffect
        repeat(200) {
            kotlinx.coroutines.delay(4_000)
            val v = runCatching { withContext(app.platform.io) { cloud!!.billing() } }.getOrNull() ?: return@repeat
            view = v
            v.payments.firstOrNull { it.id == id && it.state == "aprobado" }?.let { paidOk = it; waitingId = null; return@LaunchedEffect }
        }
        waitingId = null
    }
    fun payOnline() {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { withContext(app.platform.io) { cloud!!.payPlanOnline(months, method!!) } }
                .onSuccess { r -> waitingId = r.paymentId; paidOk = null; if (!app.platform.openUrl(r.url)) app.toast("Abre este enlace en el navegador: ${r.url}") }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }

    LaunchedEffect(reload) {
        if (cloud == null) { error = "Este equipo no está conectado a la nube."; return@LaunchedEffect }
        runCatching { withContext(app.platform.io) { cloud.billing() } }
            .onSuccess { v -> view = v; error = null; if (method == null) method = v.methods.firstOrNull() }
            .onFailure { error = cloudError(it) }
    }
    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            // Un nombre nuevo cada vez: así la vista previa muestra la foto nueva al cambiarla.
            photo?.delete()
            val dest = File(app.platform.updateDir.parentFile ?: app.platform.updateDir, "comprobante-${System.currentTimeMillis()}.jpg")
            val ok = withContext(app.platform.io) { app.platform.saveCompressedJpeg(temp, dest, 1600, 80) }
            temp.delete()
            if (ok) photo = dest else app.toast("No se pudo leer la foto")
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (transferStep) "Transferencia o depósito" else "Pagar tu plan", subtitle = view?.let { "Plan ${it.planName}" },
            onBack = { if (transferStep) transferStep = false else app.back() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val v = view
            when {
                error != null -> AppCard(color = ex.dangerSoft) {
                    Text(error!!, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { reload++ }) { Text("Intentar otra vez") }
                }
                v == null -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Cargando…") }
                !transferStep -> {
                    Text(
                        "${planStateLine(v)}", color = ex.muted, fontSize = 14.sp,
                    )
                    // Meses
                    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(4.dp)) {
                        v.options.forEach { o ->
                            val sel = months == o.months
                            Surface(onClick = { months = o.months }, shape = CircleShape, color = if (sel) MaterialTheme.colorScheme.surface else Color.Transparent, shadowElevation = if (sel) 1.dp else 0.dp) {
                                Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(monthsText(o.months), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = if (sel) MaterialTheme.colorScheme.onSurface else ex.muted)
                                    if (o.months == 12 && o.saving > 0) Text("  2 meses gratis", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    Text("¿Cómo vas a pagar?", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    if (v.methods.isEmpty()) AppCard(color = ex.warnSoft) { Text("Todavía no hay formas de pago en línea. Escríbenos para pagar tu plan.", fontSize = 14.sp) }
                    val opt = v.options.firstOrNull { it.months == months }
                    v.methods.forEach { m -> MethodOption(m, method == m, if (m == "paypal") opt?.usd ?: 0 else 0, v.cardBy) { method = m } }
                    paidOk?.let { p ->
                        AppCard(color = ex.okSoft) {
                            Text("¡Pago recibido!", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = ex.ok)
                            Text("Tu plan quedó pagado hasta el ${p.until?.let { Time.shortDate(it) }.orEmpty()}. Te llegó el recibo por correo.", fontSize = 14.sp)
                        }
                    }
                    if (opt != null) AppCard {
                        val planPart = opt.amount - v.extras.sumOf { it.second } * (if (months == 12) 10 else months)
                        SumRow("Plan ${v.planName} · ${monthsText(months)}", rd(planPart))
                        v.extras.forEach { (name, price) -> SumRow("$name (extra)", rd(price * (if (months == 12) 10 else months))) }
                        androidx.compose.material3.HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Total", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            Text(rd(opt.amount), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                        }
                        if (method == "paypal" && opt.usd > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Text("En dólares (tasa RD$${"%.2f".format(v.rate / 100.0)})", modifier = Modifier.weight(1f), color = ex.muted, fontSize = 14.sp)
                            Text(usdText(opt.usd), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        Text("Quedará pagado hasta el ${Time.shortDate(opt.until)}.${if (opt.saving > 0) " Ahorras ${rd(opt.saving)}." else ""}", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                    if ((method == "tarjeta" || method == "paypal") && opt != null) {
                        if (waitingId != null) AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                                Text("Termina el pago en el navegador. Cuando el ${if (method == "paypal") "PayPal" else "banco"} lo apruebe, tu plan se extiende aquí solo.", fontSize = 13.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        Button(onClick = { payOnline() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                            colors = if (method == "paypal") androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC439), contentColor = Color(0xFF111111))
                                else androidx.compose.material3.ButtonDefaults.buttonColors()) {
                            Text(if (method == "paypal") "Pagar ${usdText(opt.usd)} con PayPal" else "Pagar ${rd(opt.amount)}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Rounded.Lock, null, tint = ex.muted, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                            Text(if (method == "paypal") "Entras a tu cuenta de PayPal (o pagas con tarjeta ahí). PayPal cobra en dólares; tu banco puede aplicar su propia tasa."
                                else "Escribes tu tarjeta en la página segura del banco (${v.cardBy}). Vitrina POS nunca ve tus datos.", fontSize = 12.sp, color = ex.muted)
                        }
                    }
                    if (method == "transferencia" && opt != null) Button(onClick = { transferStep = true }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                        Text("Pagar por transferencia", fontSize = 16.sp)
                    }
                    PaymentHistory(v.payments) { p ->
                        // Baja la foto del comprobante que se mandó y la muestra en grande.
                        scope.launch {
                            runCatching {
                                withContext(app.platform.io) {
                                    val f = File(app.platform.updateDir.parentFile ?: app.platform.updateDir, "comprobante-enviado-${p.id}.jpg")
                                    f.writeBytes(cloud!!.paymentReceipt(p.id))
                                    app.platform.decodeImage(f, 1600).also { f.delete() }
                                }
                            }.onSuccess { if (it != null) viewing = it else app.toast("No se pudo abrir la foto") }.onFailure { app.toast(cloudError(it)) }
                        }
                    }
                }
                else -> {
                    val opt = v.options.first { it.months == months }
                    Text("Envía ${rd(opt.amount)} a una de estas cuentas y sube la foto del comprobante.", color = ex.muted)
                    val clipboard = LocalClipboardManager.current
                    v.accounts.lines().map { it.trim() }.filter { it.isNotBlank() }.forEach { line ->
                        AppCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(line, Modifier.weight(1f), fontSize = 14.sp)
                                TextButton(onClick = { clipboard.setText(AnnotatedString(line.substringAfterLast("·").trim().ifBlank { line })); app.toast("Copiado") }) { Text("Copiar") }
                            }
                        }
                    }
                    TextInput(reference, { reference = it.take(40) }, "Número de referencia (opcional)")
                    val chosen = photo
                    if (chosen != null) ReceiptPhotoBox(chosen, picker.canTakePhoto, onView = { viewing = it },
                        onChange = { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }, onGallery = { picker.pickFromGallery() })
                    else Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
                            .border(2.dp, ex.line, RoundedCornerShape(16.dp))
                            .clickable { if (picker.canTakePhoto) picker.takePhoto() else picker.pickFromGallery() }.padding(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(if (photo != null) Icons.Rounded.CheckCircle else Icons.Rounded.CameraAlt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                            Text(if (photo != null) "Foto lista · toca para cambiarla" else "Tomar o elegir la foto del comprobante", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                            if (picker.canTakePhoto) TextButton(onClick = { picker.pickFromGallery() }) { Text("Elegir de la galería") }
                        }
                    }
                    Button(
                        onClick = {
                            val f = photo ?: return@Button app.toast("Falta la foto del comprobante")
                            if (busy) return@Button
                            busy = true
                            scope.launch {
                                runCatching {
                                    withContext(app.platform.io) {
                                        cloud!!.payByTransfer(TransferRequest(months, reference.trim(), java.util.Base64.getEncoder().encodeToString(f.readBytes())))
                                    }
                                }.onSuccess {
                                    f.delete(); photo = null; transferStep = false; reload++
                                    app.toast("Comprobante enviado: te avisamos al aprobarlo")
                                }.onFailure { app.toast(cloudError(it)) }
                                busy = false
                            }
                        },
                        enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                    ) {
                        if (busy) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
                        Text(if (busy) "Enviando…" else "Enviar comprobante", fontSize = 16.sp)
                    }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(12.dp)) {
                        Icon(Icons.Rounded.Schedule, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Lo revisamos el mismo día. Mientras tanto sigues vendiendo normal; al aprobarlo, el plan se extiende solo y te llega el recibo por correo.",
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
        }
    }
}

private fun planStateLine(v: BillingView): String {
    val until = v.until?.let { Time.shortDate(it) }
    return when (v.state) {
        "TRIAL" -> "Prueba gratis" + (until?.let { " hasta el $it" } ?: "")
        "ACTIVE" -> "Pagado hasta el ${until.orEmpty()}"
        "GRACE" -> "Venció el ${until.orEmpty()}: tienes ${v.graceDays} días de gracia"
        "READ_ONLY" -> "Venció: paga para volver a vender"
        else -> ""
    } + " · ${rd(v.monthly)} al mes"
}

@Composable
private fun MethodOption(m: String, selected: Boolean, usd: Long = 0, cardBy: String = "", onClick: () -> Unit) {
    val (icon, title, detail) = when (m) {
        "azul", "tarjeta" -> Triple(Icons.Rounded.CreditCard, "Tarjeta de crédito o débito", "Visa, Mastercard o Amex · se activa al momento")
        "paypal" -> Triple(Icons.Rounded.AccountBalanceWallet, "PayPal", (if (usd > 0) "${usdText(usd)} · " else "") + "se cobra en dólares · se activa al momento")
        else -> Triple(Icons.Rounded.AccountBalance, "Transferencia o depósito", "Subes la foto del comprobante · se activa al aprobarlo")
    }
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else AppTheme.extra.line),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) primary else MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (selected) Color.White else MaterialTheme.colorScheme.secondary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(detail, fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

@Composable
private fun SumRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = AppTheme.extra.muted, fontSize = 14.sp)
        Text(value, color = AppTheme.extra.muted, fontSize = 14.sp)
    }
}

/** Pagos del plan, con su estado. */
@Composable
fun PaymentHistory(list: List<PaymentInfo>, onReceipt: ((PaymentInfo) -> Unit)? = null) {
    if (list.isEmpty()) return
    Text("Pagos", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
    AppCard {
        list.forEachIndexed { i, p ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(color = AppTheme.extra.line)
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${Time.shortDate(p.at)} · ${monthsText(p.months)}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        listOfNotNull(
                            when (p.method) { "azul", "tarjeta-azul", "tarjeta-cardnet" -> "Tarjeta"; "paypal" -> "PayPal"; "practica" -> "Práctica"; "manual" -> "Registrado"; else -> "Transferencia" },
                            p.card.takeIf { it.isNotBlank() && it != "PayPal" }, p.usd.takeIf { it > 0 }?.let { usdText(it) },
                            p.until?.let { "hasta el ${Time.shortDate(it)}" }, p.note.takeIf { it.isNotBlank() && p.state == "rechazado" },
                        ).joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted,
                    )
                    if (p.hasReceipt && onReceipt != null) Text("Ver comprobante", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onReceipt(p) }.padding(top = 4.dp))
                }
                Text(rd(p.amount), fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
                PaymentStatePill(p)
            }
        }
    }
}

/** US$ 31.85 */
internal fun usdText(cents: Long) = "US$" + String.format(java.util.Locale.US, "%,.2f", cents / 100.0)

/** Una foto en grande (el comprobante), sobre la pantalla; se cierra tocando Cerrar o afuera. */
@Composable
private fun ReceiptViewer(img: androidx.compose.ui.graphics.ImageBitmap, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(0.94f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Comprobante", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Cerrar") }
            }
            androidx.compose.foundation.Image(img, "Comprobante", Modifier.fillMaxWidth().heightIn(max = 620.dp).clip(RoundedCornerShape(12.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        }
    }
}

/** La foto del comprobante ya elegida: se ve antes de enviarla, se puede ampliar o cambiar. */
@Composable
fun ReceiptPhotoBox(chosen: File, canTakePhoto: Boolean, onView: (androidx.compose.ui.graphics.ImageBitmap?) -> Unit, onChange: () -> Unit, onGallery: () -> Unit) {
    val img = com.vitrinapos.ui.components.rememberImage(chosen, 1200)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0E1412)).clickable { onView(img) }, contentAlignment = Alignment.Center) {
            if (img != null) androidx.compose.foundation.Image(img, "Foto del comprobante", Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
            Text("Foto lista · revisa que se lea bien", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedButton(onClick = { onView(img) }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Ver grande") }
            androidx.compose.material3.OutlinedButton(onClick = onChange, Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Cambiar foto") }
        }
        if (canTakePhoto) TextButton(onClick = onGallery) { Text("Elegir otra de la galería") }
    }
}
