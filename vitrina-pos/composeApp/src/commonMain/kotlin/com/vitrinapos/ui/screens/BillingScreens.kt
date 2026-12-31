package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.PaddingValues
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
import com.vitrinapos.net.PayOption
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
import com.vitrinapos.ui.components.touchVerticalScroll

internal fun monthsText(m: Int) = if (m == 12) "1 año" else if (m == 1) "1 mes" else "$m meses"
internal fun rd(c: Long) = Money.format(c, "RD$")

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
    var months by remember { mutableIntStateOf(12) }
    var method by remember { mutableStateOf<String?>(null) }
    var transferStep by remember { mutableStateOf(startTransfer) }
    var reference by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<File?>(null) }
    // Ventana "¿Cámara o galería?" para la foto del comprobante.
    var askSource by remember { mutableStateOf(false) }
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
            .onSuccess { v ->
                view = v; error = null
                if (method == null) method = v.methods.firstOrNull()
                // Sale marcado 1 año (el que más ahorra); si no está, la primera opción.
                if (v.options.none { it.months == months }) months = v.options.firstOrNull()?.months ?: 1
            }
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

    if (askSource) PhotoSourceSheet(onDismiss = { askSource = false }, onCamera = { askSource = false; picker.takePhoto() }, onGallery = { askSource = false; picker.pickFromGallery() })
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(if (transferStep) "Transferencia o depósito" else "Mi plan",
            subtitle = if (transferStep) view?.let { "Plan ${it.planName} · ${monthsText(months)}" } else "Pagar el plan",
            onBack = { if (transferStep) transferStep = false else app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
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
                    // Arriba, cómo está el plan: al día (verde) o vencido (rojo), lo último que se pagó y cuánto falta.
                    PlanStatusCard(v)
                    Text(if (v.state == "ACTIVE") "¿Quieres adelantar tu próximo pago?" else "¿Por cuánto tiempo vas a pagar?",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
                    PeriodCards(v.options, months) { months = it }
                    Text("¿Cómo vas a pagar?", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
                    if (v.methods.isEmpty()) AppCard(color = ex.warnSoft) { Text("Todavía no hay formas de pago en línea. Escríbenos para pagar tu plan.", fontSize = 14.sp) }
                    val opt = v.options.firstOrNull { it.months == months }
                    v.methods.forEach { m -> MethodOption(m, method == m, if (m == "paypal") opt?.usd ?: 0 else 0, v.cardBy) { method = m } }
                    paidOk?.let { p ->
                        AppCard(color = ex.okSoft) {
                            Text("¡Pago recibido!", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = ex.ok)
                            Text((if (reactivatedBy(p)) "Tu negocio se reactivó y está pagado hasta el " else "Tu plan quedó pagado hasta el ") +
                                "${p.until?.let { planDate(it) }.orEmpty()}. Te llegó el recibo por correo.", fontSize = 14.sp)
                        }
                    }
                    if (opt != null) AppCard(modifier = Modifier.fillMaxWidth().testTag("resumen-pago")) {
                        val planPart = opt.amount - v.extras.sumOf { it.second } * (if (months == 12) 10 else months)
                        SumRow("Plan ${v.planName} · ${monthsText(months)}", rd(planPart), bold = true)
                        v.extras.forEach { (name, price) ->
                            androidx.compose.material3.HorizontalDivider(color = ex.line)
                            SumRow("$name (extra)", rd(price * (if (months == 12) 10 else months)))
                        }
                        androidx.compose.material3.HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Total", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            Text(rd(opt.amount), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                        }
                        if (method == "paypal" && opt.usd > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Text("En dólares (tasa RD$${"%.2f".format(v.rate / 100.0)})", modifier = Modifier.weight(1f), color = ex.muted, fontSize = 14.sp)
                            Text(usdText(opt.usd), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        Text("Quedará pagado hasta el ${planDate(opt.until)}" + (if (opt.saving > 0) " · ahorras ${Money.whole(opt.saving, "RD$")}" else ""),
                            fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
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
                            Text((if (method == "paypal") "Entras a tu cuenta de PayPal (o pagas con tarjeta ahí). PayPal cobra en dólares; tu banco puede aplicar su propia tasa."
                                else "Escribes tu tarjeta en la página segura del banco (${v.cardBy}). Vitrina POS nunca ve tus datos.") +
                                (if (v.autoAvailable && v.autoRenew == null) " Ahí puedes dejar marcada «Guardar la tarjeta y renovar sola»." else ""), fontSize = 12.sp, color = ex.muted)
                        }
                    }
                    if (method == "transferencia" && opt != null) Button(onClick = { transferStep = true }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                        Text("Pagar por transferencia", fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
                    TransferBody(
                        opt = opt, accounts = v.accounts, photo = photo, canTakePhoto = picker.canTakePhoto, reference = reference,
                        onReference = { reference = it.take(40) }, busy = busy,
                        onAddPhoto = { if (picker.canTakePhoto) askSource = true else picker.pickFromGallery() },
                        onGallery = { picker.pickFromGallery() }, onView = { viewing = it }, onRemove = { photo?.delete(); photo = null },
                        onSend = {
                            val f = photo ?: return@TransferBody app.toast("Falta la foto del comprobante")
                            if (busy) return@TransferBody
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
                    )
                }
            }
        }
    }
}

@Composable
internal fun MethodOption(m: String, selected: Boolean, usd: Long = 0, cardBy: String = "", onClick: () -> Unit) {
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
            if (selected) Icon(Icons.Rounded.Check, null, tint = primary, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        }
    }
}

@Composable
private fun SumRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Text(value, fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
    }
}

/** "18 dic 2027" (con el año: el plan se puede pagar por un año). */
internal fun planDate(ms: Long) = "${Time.shortDate(ms)} ${Time.local(ms).year}"

/** Cómo se hizo un pago, en una o dos palabras (para "Cómo" en la tarjeta del plan). */
internal fun payMethodShort(p: PaymentInfo) = when {
    p.auto -> "Automático"
    else -> when (p.method) {
        "azul", "tarjeta-azul", "tarjeta-cardnet" -> "Tarjeta"
        "paypal" -> "PayPal"
        "practica" -> "Práctica"
        "manual" -> "Pago directo"
        else -> "Transferencia"
    }
}

/** El último pago aprobado (el que dice "pagado por 1 año"); null si todavía no hay. */
internal fun lastApproved(payments: List<PaymentInfo>): PaymentInfo? =
    payments.filter { it.state == "aprobado" }.maxByOrNull { it.resolvedAt ?: it.at }

/**
 * La tarjeta de arriba de Mi plan (la maqueta aprobada): verde "AL DÍA" con lo pagado y los días que quedan, roja "VENCIDO"
 * cuando ya no se puede vender, ámbar en los días de gracia y la de la prueba gratis.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PlanStatusCard(v: BillingView) {
    // Suspendido: la tarjeta roja con la razón (maqueta aprobada del negocio suspendido).
    if (v.state == "SUSPENDED") return SuspendedPlanCard(v.planName, v.entitlements?.suspendedReason.orEmpty(), v.entitlements?.suspendedSince, v)
    val last = lastApproved(v.payments)
    val until = v.until
    val left = daysLeft(until)
    val white = Color.White
    val (colors, pill) = when (v.state) {
        "ACTIVE" -> listOf(Color(0xFF0B4A40), Color(0xFF136E5F), Color(0xFF1C9682)) to Triple("● AL DÍA", Color(0xFF3DDC97), Color(0xFF07382E))
        "TRIAL" -> listOf(Color(0xFF0B4A40), Color(0xFF136E5F), Color(0xFF1C9682)) to Triple("PRUEBA GRATIS", white.copy(alpha = 0.2f), white)
        "GRACE" -> listOf(Color(0xFF7A3E06), Color(0xFFB8620C), Color(0xFFDB8A1F)) to Triple("VENCIDO · DÍAS DE GRACIA", white, Color(0xFF9A4F08))
        "SUSPENDED" -> listOf(Color(0xFF33373D), Color(0xFF4B5058), Color(0xFF666C75)) to Triple("SUSPENDIDO", white, Color(0xFF33373D))
        else -> listOf(Color(0xFF6E1A12), Color(0xFFB8321F), Color(0xFFDD6340)) to Triple("VENCIDO", white, Color(0xFFB8321F))
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(colors))
            .padding(horizontal = 20.dp, vertical = 18.dp).testTag("plan-estado-${v.state.lowercase()}"),
    ) {
        Text(pill.first, color = pill.third, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp,
            modifier = Modifier.clip(CircleShape).background(pill.second).padding(horizontal = 10.dp, vertical = 3.dp))
        val title = "Plan ${v.planName}" + when {
            v.state == "ACTIVE" && last != null -> " · pagado por ${monthsText(last.months)}"
            v.state == "TRIAL" -> " · prueba gratis"
            else -> ""
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            // En el celular, más pequeño: "Plan Pro · pagado por 1 año" cabe en una línea.
            val big = if (maxWidth < 420.dp) 20.sp else 24.sp
            Text(title, color = white, fontSize = big, fontWeight = FontWeight.ExtraBold, lineHeight = big * 1.2f, modifier = Modifier.padding(top = 8.dp))
        }
        val bold = androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)
        val days = if (left == 1) "te queda 1 día" else "te quedan $left días"
        val line = androidx.compose.ui.text.buildAnnotatedString {
            when (v.state) {
                "ACTIVE" -> { append("Pagado hasta el "); until?.let { withStyle(bold) { append(planDate(it)) } }; append(" · $days") }
                "TRIAL" -> { append("Termina el "); until?.let { withStyle(bold) { append(planDate(it)) } }; append(" · $days") }
                "GRACE" -> {
                    append("Venció el "); until?.let { withStyle(bold) { append(planDate(it)) } }
                    append(" · puedes vender hasta el "); until?.let { withStyle(bold) { append(planDate(it + v.graceDays * 86_400_000L)) } }
                }
                "SUSPENDED" -> append("Este negocio está suspendido. Comunícate con Vitrina POS.")
                else -> { append("Venció"); until?.let { append(" el "); withStyle(bold) { append(planDate(it)) } }; append(" · puedes consultar, pero no vender") }
            }
        }
        Text(line, color = white.copy(alpha = 0.92f), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
        if (v.state == "ACTIVE" || v.state == "TRIAL") {
            // La barra: lo que queda de lo último pagado (o de los 14 días de prueba).
            val total = when {
                v.state == "TRIAL" -> 14f
                last != null -> (last.months * 30.44f).coerceAtLeast(1f)
                else -> 31f
            }
            Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(white.copy(alpha = 0.22f))) {
                Box(Modifier.fillMaxWidth((left / total).coerceIn(0.03f, 1f)).height(8.dp).clip(CircleShape).background(white))
            }
        }
        if (v.state != "SUSPENDED") androidx.compose.foundation.layout.FlowRow(
            Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            @Composable fun fact(label: String, value: String) = Column {
                Text(label, color = white.copy(alpha = 0.85f), fontSize = 13.sp)
                Text(value, color = white, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (last != null) fact("Último pago", "${monthsText(last.months)} · ${if (v.state == "ACTIVE") planDate(last.resolvedAt ?: last.at) else Time.shortDate(last.resolvedAt ?: last.at)}")
            when (v.state) {
                "ACTIVE" -> if (last != null) { fact("Monto", Money.whole(last.amount, "RD$")); fact("Cómo", payMethodShort(last)) }
                "TRIAL" -> fact("Después", "${Money.whole(v.monthly, "RD$")} al mes")
                else -> fact("Te faltan", "Pagar para seguir")
            }
        }
    }
}

/** 1 mes · 3 meses · 1 año, en tarjetas con el precio, lo que sale al mes y "2 MESES GRATIS" en la del año. */
@Composable
internal fun PeriodCards(options: List<PayOption>, selected: Int, onPick: (Int) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { o ->
            val sel = o.months == selected
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                // En el celular las tarjetas son angostas: el precio se achica para que se vea completo (RD$34,900).
                val price = when { maxWidth < 112.dp -> 15.sp; maxWidth < 130.dp -> 16.5.sp; else -> 19.sp }
                Surface(
                    onClick = { onPick(o.months) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().testTag("periodo-${o.months}"),
                    color = if (sel) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (sel) 2.dp else 1.dp, if (sel) primary else ex.line),
                ) {
                    Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 18.dp, bottom = 14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(monthsText(o.months), fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
                        Text(Money.whole(o.amount, "RD$"), fontWeight = FontWeight.ExtraBold, fontSize = price, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(top = 2.dp), textAlign = TextAlign.Center)
                        Text("${Money.whole(o.amount / o.months.coerceAtLeast(1) / 100 * 100, "RD$")} al mes", fontSize = 12.sp, color = ex.muted, textAlign = TextAlign.Center,
                            lineHeight = 15.sp)
                    }
                }
                if (o.saving > 0) Text(
                    if (o.months == 12) "2 MESES GRATIS" else "AHORRAS ${Money.whole(o.saving, "RD$")}",
                    color = Color(0xFF3A2A00), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
                    modifier = Modifier.align(Alignment.TopCenter).offset(y = (-10).dp).clip(CircleShape).background(Color(0xFFF2B705)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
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
                            if (p.auto) "Automático" else when (p.method) { "azul", "tarjeta-azul", "tarjeta-cardnet" -> "Tarjeta"; "paypal" -> "PayPal"; "practica" -> "Práctica"; "manual" -> "Registrado"; else -> "Transferencia" },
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
fun ReceiptPhotoBox(chosen: File, canTakePhoto: Boolean, onView: (androidx.compose.ui.graphics.ImageBitmap?) -> Unit, onChange: () -> Unit, onGallery: () -> Unit,
    onRemove: (() -> Unit)? = null) {
    val img = com.vitrinapos.ui.components.rememberImage(chosen, 1200)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF0E1412)).clickable { onView(img) }, contentAlignment = Alignment.Center) {
            if (img != null) androidx.compose.foundation.Image(img, "Foto del comprobante", Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
            Text("Foto lista · revisa que se lea bien", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pad = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            androidx.compose.material3.OutlinedButton(onClick = { onView(img) }, Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = pad) {
                Text(if (onRemove != null) "Ver" else "Ver grande", maxLines = 1)
            }
            androidx.compose.material3.OutlinedButton(onClick = onChange, Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = pad) {
                Text(if (onRemove != null) "Cambiar" else "Cambiar foto", maxLines = 1)
            }
            if (onRemove != null) androidx.compose.material3.OutlinedButton(onClick = onRemove, Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = pad,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)) { Text("Quitar", color = MaterialTheme.colorScheme.error, maxLines = 1) }
        }
        if (canTakePhoto && onRemove == null) TextButton(onClick = onGallery) { Text("Elegir otra de la galería") }
    }
}


// ---------- Pago por transferencia (1.70): pasos, cuentas destacadas y la foto ----------

/** "1  Transfiere a una de estas cuentas" (el número en un círculo). */
@Composable
private fun StepTitle(n: Int, title: String, extra: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Text(n.toString(), color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(8.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (extra.isNotBlank()) Text("  $extra", fontSize = 13.sp, color = AppTheme.extra.muted)
    }
}

/** Una cuenta escrita en el panel ("Banreservas · Ahorros · 9605028886 · A nombre de …"), separada en partes. */
data class BankAccount(val bank: String, val number: String, val details: String) {
    companion object {
        fun parse(line: String): BankAccount {
            val parts = line.split('·', '|', '•').map { it.trim() }.filter { it.isNotBlank() }
            val num = parts.firstOrNull { p -> p.count(Char::isDigit) >= 6 && p.count(Char::isDigit) >= p.count(Char::isLetter) }
            val bank = parts.firstOrNull { it != num } ?: line
            val rest = parts.filter { it != num && it != bank }.joinToString(" · ") { it.removePrefix("A nombre de ").removePrefix("a nombre de ") }
            return BankAccount(bank, num.orEmpty(), rest)
        }
        /** "BR" de Banreservas, "BP" de Banco Popular. */
        fun initials(bank: String): String {
            val w = bank.split(' ').filter { it.isNotBlank() }
            return when {
                w.isEmpty() -> "?"
                w.size == 1 -> w[0].take(2).uppercase().let { if (w[0].lowercase().startsWith("banre")) "BR" else it }
                else -> (w[0].take(1) + w[1].take(1)).uppercase()
            }
        }
    }
}

@Composable
private fun BankAccountCard(a: BankAccount, onCopy: (String) -> Unit) {
    val palette = listOf(Color(0xFF1565C0), Color(0xFF0D47A1), Color(0xFF00695C), Color(0xFF6A1B9A), Color(0xFFC62828), Color(0xFFEF6C00))
    val color = palette[(a.bank.lowercase().hashCode() and 0x7fffffff) % palette.size]
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color), contentAlignment = Alignment.Center) {
                Text(BankAccount.initials(a.bank), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.bank, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (a.number.isNotBlank()) Text(a.number, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, letterSpacing = 0.5.sp)
                if (a.details.isNotBlank()) Text(a.details, fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.material3.OutlinedButton(onClick = { onCopy(a.number.ifBlank { a.bank }.filter { it.isLetterOrDigit() || it == '-' }) }, shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copiar", fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Borde punteado (se ve como un lugar donde "poner" algo). */
private fun Modifier.dashedBorder(color: Color, radius: androidx.compose.ui.unit.Dp) = this.drawBehind {
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(),
        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())))
    drawRoundRect(color = color, style = stroke, cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()))
}

/** "¿De dónde sacas la foto?": cámara o galería, en una hoja que sube desde abajo. */
@Composable
fun PhotoSourceSheet(onDismiss: () -> Unit, onCamera: () -> Unit, onGallery: () -> Unit, title: String = "Agregar el comprobante") {
    com.vitrinapos.ui.components.SheetDialog(onDismiss, wideWidth = 560.dp, tag = "hoja-foto") {
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text("¿De dónde sacas la foto?", fontSize = 13.sp, color = AppTheme.extra.muted)
        SourceOption(Icons.Rounded.CameraAlt, "Tomar foto con la cámara", "Para el recibo en papel del banco", onCamera)
        SourceOption(Icons.Rounded.PhotoLibrary, "Elegir de la galería", "Para la captura de la app del banco", onGallery)
        TextButton(onClick = onDismiss, Modifier.fillMaxWidth()) { Text("Cancelar", color = AppTheme.extra.muted, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun SourceOption(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, AppTheme.extra.line), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
                Text(sub, fontSize = 12.5.sp, color = AppTheme.extra.muted)
            }
        }
    }
}


/** El paso de la transferencia (1.70): monto, cuentas, foto y referencia. */
@Composable
internal fun TransferBody(
    opt: PayOption, accounts: String, photo: File?, canTakePhoto: Boolean, reference: String, onReference: (String) -> Unit, busy: Boolean,
    onAddPhoto: () -> Unit, onGallery: () -> Unit, onView: (androidx.compose.ui.graphics.ImageBitmap?) -> Unit, onRemove: () -> Unit, onSend: () -> Unit,
) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val clipboard = LocalClipboardManager.current
                fun copy(text: String) { clipboard.setText(AnnotatedString(text)); app.toastCopied("Copiado: $text") }
                // El monto, grande y con su botón de copiar.
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Monto a transferir", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f))
                        Text(rd(opt.amount), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onPrimary)
                    }
                    Surface(onClick = { copy(String.format(java.util.Locale.US, "%.2f", opt.amount / 100.0)) }, shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.16f), contentColor = MaterialTheme.colorScheme.onPrimary) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copiar", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
                StepTitle(1, "Transfiere a una de estas cuentas")
                accounts.lines().map { it.trim() }.filter { it.isNotBlank() }.forEach { line -> BankAccountCard(BankAccount.parse(line)) { copy(it) } }
                StepTitle(2, "Sube la foto del comprobante")
                val chosen = photo
                if (chosen != null) ReceiptPhotoBox(chosen, canTakePhoto, onView = onView, onChange = onAddPhoto, onGallery = onGallery, onRemove = onRemove)
                else Surface(
                    onClick = onAddPhoto,
                    shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().dashedBorder(MaterialTheme.colorScheme.primary, 18.dp),
                ) {
                    Column(Modifier.padding(vertical = 20.dp, horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(54.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CameraAlt, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(28.dp))
                        }
                        Text("Agregar foto del comprobante", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                        Text("Captura de la app del banco o foto del recibo", fontSize = 12.5.sp, color = ex.muted, textAlign = TextAlign.Center)
                        Box(Modifier.padding(top = 8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(horizontal = 18.dp, vertical = 8.dp)) {
                            Text("＋ Agregar foto", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
                StepTitle(3, "Número de referencia", "(opcional)")
                TextInput(reference, onReference, "Referencia", placeholder = "Ej. 123456789")
                Button(
                    onClick = onSend,
                    enabled = !busy && photo != null, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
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
