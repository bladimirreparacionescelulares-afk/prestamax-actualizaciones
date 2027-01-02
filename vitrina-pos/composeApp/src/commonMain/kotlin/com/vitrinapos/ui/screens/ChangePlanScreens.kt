package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Time
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PayOption
import com.vitrinapos.net.PlanChangeRequest
import com.vitrinapos.net.PlanChangeView
import com.vitrinapos.net.PlanOffer
import com.vitrinapos.net.PlanQuote
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Cambiar de plan (maqueta aprobada, frame D): los 3 planes de su tipo de negocio con "El tuyo" y "Recomendado", por cuánto
 * tiempo, el detalle (precio, lo que le quedaba del plan de antes y lo que paga hoy) y "Pagar y cambiar" con la tarjeta,
 * PayPal o la transferencia de la pantalla de pagar. Bajar: "Programar el cambio" (empieza cuando termina lo pagado).
 * En la prueba gratis cambia ya. Las cuentas las hace la nube (PlanChanges): aquí solo se muestran.
 */

private enum class ChangeStep { CHOOSE, PAY, TRANSFER }

/** "1 equipo · 2 usuarios", "Sin límite de equipos · sucursales · e-CF". */
internal fun planFeatures(p: PlanOffer): String = listOfNotNull(
    if (p.maxDevices >= 99) "Sin límite de equipos" else "${p.maxDevices} ${if (p.maxDevices == 1) "equipo" else "equipos"}",
    p.maxUsers.takeIf { it > 0 }?.let { "$it ${if (it == 1) "usuario" else "usuarios"}" },
    "sucursales".takeIf { p.maxBranches == 0 || p.maxBranches > 1 },
    "reservas en línea".takeIf { "reservas" in p.modules && "facturacion" !in p.modules },
    "e-CF".takeIf { "facturacion" in p.modules },
).joinToString(" · ")

/** "Básico" de "Masajes Básico" cuando el otro plan es de la misma familia ("Masajes"); si no, el nombre completo. */
internal fun shortPlanName(name: String, other: String): String {
    val first = name.substringBefore(' ')
    val rest = name.substringAfter(' ', "")
    return if (rest.isNotBlank() && other.substringBefore(' ') == first) rest else name
}

/** El plan que sale marcado al abrir: el recomendado si es más que el suyo, si no el siguiente más caro, si no el suyo (ya tiene el más completo). */
internal fun defaultPlanChoice(v: PlanChangeView): String? {
    val cur = v.plans.firstOrNull { it.current }
    val above = v.plans.filter { !it.current && it.monthly > (cur?.monthly ?: 0) }
    return above.firstOrNull { it.recommended }?.id ?: above.minByOrNull { it.monthly }?.id ?: cur?.id ?: v.plans.firstOrNull()?.id
}

@Composable
fun ChangePlanScreen() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var view by remember { mutableStateOf<PlanChangeView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var months by remember { mutableIntStateOf(1) }
    var step by remember { mutableStateOf(ChangeStep.CHOOSE) }
    // La cotización de este momento (se pide otra vez al tocar "Pagar y cambiar") y la forma de pago.
    var payQuote by remember { mutableStateOf<PlanQuote?>(null) }
    var method by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Pago en línea abierto en el navegador: se revisa cada pocos segundos hasta que quede aprobado (como en Pagar el plan).
    var waitingId by remember { mutableStateOf<Long?>(null) }
    var paidUntil by remember { mutableStateOf<Long?>(null) }
    var reference by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<File?>(null) }
    var askSource by remember { mutableStateOf(false) }
    val ex = AppTheme.extra

    LaunchedEffect(reload) {
        if (cloud == null) { error = "Este equipo no está conectado a la nube."; return@LaunchedEffect }
        runCatching { withContext(app.platform.io) { cloud.planChanges() } }
            .onSuccess { v -> view = v; error = null; if (selected == null || v.plans.none { it.id == selected }) selected = defaultPlanChoice(v) }
            .onFailure { error = cloudError(it) }
    }
    LaunchedEffect(waitingId) {
        val id = waitingId ?: return@LaunchedEffect
        repeat(200) {
            kotlinx.coroutines.delay(4_000)
            val b = runCatching { withContext(app.platform.io) { cloud!!.billing() } }.getOrNull() ?: return@repeat
            b.payments.firstOrNull { it.id == id && it.state == "aprobado" }?.let { paidUntil = it.until ?: 0L; waitingId = null; return@LaunchedEffect }
        }
        waitingId = null
    }
    val picker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            photo?.delete()
            val dest = File(app.platform.updateDir.parentFile ?: app.platform.updateDir, "comprobante-${System.currentTimeMillis()}.jpg")
            val ok = withContext(app.platform.io) { app.platform.saveCompressedJpeg(temp, dest, 1600, 80) }
            temp.delete()
            if (ok) photo = dest else app.toast("No se pudo leer la foto")
        }
    }

    /** Manda el cambio a la nube. Ya cambió o quedó programado: vuelve a Mi plan con el mensaje. */
    fun send(m: String, image: String = "") {
        val plan = selected ?: return
        if (busy) return
        busy = true
        scope.launch {
            runCatching { withContext(app.platform.io) { cloud!!.changePlan(PlanChangeRequest(plan, months, m, reference.trim(), image)) } }
                .onSuccess { r ->
                    when {
                        r.done -> { app.toast(r.message); app.back() }
                        r.payment != null -> { photo?.delete(); photo = null; app.toast(r.message.ifBlank { "Comprobante enviado: te avisamos al aprobarlo" }); app.back() }
                        r.url.isNotBlank() -> { waitingId = r.paymentId; paidUntil = null; if (!app.platform.openUrl(r.url)) app.toast("Abre este enlace en el navegador: ${r.url}") }
                    }
                }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }

    if (askSource) PhotoSourceSheet(onDismiss = { askSource = false }, onCamera = { askSource = false; picker.takePhoto() }, onGallery = { askSource = false; picker.pickFromGallery() })
    val v = view
    val q = payQuote
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            if (step == ChangeStep.TRANSFER) "Transferencia o depósito" else "Cambiar de plan",
            subtitle = if (step == ChangeStep.CHOOSE || q == null) app.settings.businessName else "Plan ${q.planName} · ${monthsText(q.months)}",
            onBack = { when (step) { ChangeStep.TRANSFER -> step = ChangeStep.PAY; ChangeStep.PAY -> step = ChangeStep.CHOOSE; else -> app.back() } },
        )
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                error != null -> AppCard(color = ex.dangerSoft) {
                    Text(error!!, fontWeight = FontWeight.SemiBold)
                    Text("Para cambiar de plan hace falta internet.", fontSize = 13.sp, color = ex.muted)
                    TextButton(onClick = { reload++ }) { Text("Intentar otra vez") }
                }
                v == null -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Cargando…") }
                step == ChangeStep.CHOOSE -> ChangePlanBody(
                    v, selected, months, busy, onSelect = { selected = it }, onMonths = { months = it },
                    onPaySame = { app.open(Screen.PayPlan) },
                    onCancelScheduled = {
                        scope.launch {
                            runCatching { withContext(app.platform.io) { cloud!!.cancelPlanChange() } }
                                .onSuccess { app.toast("Cancelaste el cambio de plan"); reload++ }.onFailure { app.toast(cloudError(it)) }
                        }
                    },
                    onGo = { quote ->
                        // Subir pagando: la cotización de este momento y la forma de pago. Lo demás (prueba, bajar, alcanza lo que le quedaba) va directo.
                        if (quote.kind == "subir" && quote.toPay > 0) {
                            if (busy) return@ChangePlanBody
                            busy = true
                            scope.launch {
                                runCatching { withContext(app.platform.io) { cloud!!.quotePlan(quote.plan, quote.months) } }
                                    .onSuccess { fresh -> payQuote = fresh; if (method == null || method !in v.methods) method = v.methods.firstOrNull(); step = ChangeStep.PAY }
                                    .onFailure { app.toast(cloudError(it)) }
                                busy = false
                            }
                        } else send("")
                    },
                )
                q == null -> Unit
                step == ChangeStep.PAY -> {
                    PaySummary(q, method == "paypal", v.rate)
                    paidUntil?.let { until ->
                        AppCard(color = ex.okSoft) {
                            Text("¡Listo!", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = ex.ok)
                            Text("Ya tienes el plan ${q.planName}" + (if (until > 0) ", pagado hasta el ${planDate(until)}" else "") + ". Te llegó el recibo por correo.", fontSize = 14.sp)
                            TextButton(onClick = { app.back() }) { Text("Volver a Mi plan") }
                        }
                    }
                    Text("¿Cómo vas a pagar?", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
                    if (v.methods.isEmpty()) AppCard(color = ex.warnSoft) { Text("Todavía no hay formas de pago en línea. Escríbenos para cambiar tu plan.", fontSize = 14.sp) }
                    v.methods.forEach { m -> MethodOption(m, method == m, if (m == "paypal") q.usd else 0, v.cardBy) { method = m } }
                    if (method == "tarjeta" || method == "paypal") {
                        if (waitingId != null) AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                                Text("Termina el pago en el navegador. Cuando el ${if (method == "paypal") "PayPal" else "banco"} lo apruebe, tu plan cambia aquí solo.", fontSize = 13.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        Button(onClick = { send(method!!) }, enabled = !busy && paidUntil == null, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
                            colors = if (method == "paypal") ButtonDefaults.buttonColors(containerColor = Color(0xFFFFC439), contentColor = Color(0xFF111111)) else ButtonDefaults.buttonColors()) {
                            Text(if (method == "paypal") "Pagar ${usdText(q.usd)} con PayPal" else "Pagar ${rd(q.toPay)}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Rounded.Lock, null, tint = ex.muted, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                            Text(if (method == "paypal") "Entras a tu cuenta de PayPal (o pagas con tarjeta ahí). PayPal cobra en dólares; tu banco puede aplicar su propia tasa."
                                else "Escribes tu tarjeta en la página segura del banco (${v.cardBy}). Vitrina POS nunca ve tus datos.", fontSize = 12.sp, color = ex.muted)
                        }
                    }
                    if (method == "transferencia") Button(onClick = { step = ChangeStep.TRANSFER }, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                        Text("Pagar por transferencia", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
                else -> TransferBody(
                    opt = PayOption(q.months, q.toPay, q.until ?: 0L, usd = q.usd), accounts = v.accounts, photo = photo, canTakePhoto = picker.canTakePhoto,
                    reference = reference, onReference = { reference = it.take(40) }, busy = busy,
                    onAddPhoto = { if (picker.canTakePhoto) askSource = true else picker.pickFromGallery() },
                    onGallery = { picker.pickFromGallery() }, onView = {}, onRemove = { photo?.delete(); photo = null },
                    onSend = {
                        val f = photo ?: return@TransferBody app.toast("Falta la foto del comprobante")
                        send("transferencia", java.util.Base64.getEncoder().encodeToString(f.readBytes()))
                    },
                )
            }
        }
    }
}

/** El paso de pagar: el plan, lo que le quedaba y lo que paga (con los dólares si es PayPal). */
@Composable
private fun PaySummary(q: PlanQuote, paypal: Boolean, rate: Long) {
    val ex = AppTheme.extra
    AppCard(modifier = Modifier.fillMaxWidth().testTag("resumen-cambio")) {
        DetailRow("${q.planName} · ${monthsText(q.months)}", rd(q.price))
        if (q.credit > 0) DetailRow("Lo que te quedaba del ${shortPlanName(q.fromPlanName, q.planName)} (${q.creditDays} ${if (q.creditDays == 1) "día" else "días"})", "−" + rd(q.credit), ex.ok)
        HorizontalDivider(color = ex.line)
        DetailRow("A pagar", rd(q.toPay), bold = true)
        if (paypal && q.usd > 0) DetailRow("En dólares (tasa RD$${"%.2f".format(rate / 100.0)})", usdText(q.usd))
        q.until?.let { Text("Cambias hoy y quedará pagado hasta el ${planDate(it)}.", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun DetailRow(label: String, value: String, color: Color = Color.Unspecified, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        Spacer(Modifier.width(10.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

/** Lo de la pantalla con los datos ya cargados (también para las capturas): planes, período, detalle y el botón. */
@Composable
internal fun ChangePlanBody(
    v: PlanChangeView, selected: String?, months: Int, busy: Boolean,
    onSelect: (String) -> Unit, onMonths: (Int) -> Unit, onGo: (PlanQuote) -> Unit, onPaySame: () -> Unit, onCancelScheduled: () -> Unit,
) {
    val ex = AppTheme.extra
    val bold = SpanStyle(fontWeight = FontWeight.Bold)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(buildAnnotatedString {
            append("Tienes "); withStyle(bold) { append(v.planName) }
            when (v.state) {
                "TRIAL" -> append(" en prueba gratis" + (v.until?.let { " hasta el ${Time.shortDate(it)}" } ?: "") + ".")
                "ACTIVE" -> append(" pagado hasta el " + (v.until?.let { Time.shortDate(it) } ?: "") + ".")
                else -> append(v.until?.let { ", venció el ${Time.shortDate(it)}." } ?: ".")
            }
        }, fontSize = 14.sp, color = ex.muted)
        if (v.scheduledPlan.isNotBlank()) ScheduledChangeRow(v.scheduledPlanName, v.scheduledFrom, onCancelScheduled)
        if (v.blocked.isNotBlank()) AppCard(color = ex.dangerSoft) { Text(v.blocked, fontSize = 14.sp) }

        v.plans.forEach { p -> PlanChoiceCard(p, p.id == selected) { onSelect(p.id) } }

        val quote = v.quotes.firstOrNull { it.plan == selected && it.months == months } ?: v.quotes.firstOrNull { it.plan == selected }
        val plan = v.plans.firstOrNull { it.id == selected }
        if (quote == null || plan == null) return@Column
        // El período: al subir o pagar el mismo plan (al bajar o en la prueba no se paga nada hoy).
        if (quote.kind == "subir" || quote.kind == "mismo") AppCard(Modifier.fillMaxWidth()) {
            Text("Por cuánto tiempo", fontSize = 13.sp, color = ex.muted)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 3, 12).filter { m -> v.quotes.any { it.plan == plan.id && it.months == m } }.forEach { m ->
                    val gift = m == 12 && plan.yearly in 1 until plan.monthly * 12
                    PeriodChip(if (m == 12) "1 año" + (if (gift) " · 2 gratis" else "") else monthsText(m), m == quote.months) { onMonths(m) }
                }
            }
        }
        AppCard(modifier = Modifier.fillMaxWidth().testTag("detalle-cambio")) {
            when (quote.kind) {
                "bajar" -> {
                    DetailRow("${plan.name} · al mes", rd(plan.monthly))
                    Text("Empieza el ${quote.from.let { Time.shortDate(it) }}, sin pagar nada hoy. Hasta ese día sigues con tu plan de ahora.", fontSize = 13.sp, color = ex.muted)
                    HorizontalDivider(color = ex.line, modifier = Modifier.padding(top = 6.dp))
                    DetailRow("A pagar hoy", rd(0), bold = true)
                }
                "prueba" -> {
                    DetailRow("${plan.name} · al mes", rd(plan.monthly))
                    Text("Cambia hoy, sin pagar" + (quote.until?.let { ": tu prueba sigue hasta el ${Time.shortDate(it)}" } ?: "") + ".", fontSize = 13.sp, color = ex.muted)
                }
                "mismo" -> {
                    DetailRow("${plan.name} · ${monthsText(quote.months)}", rd(quote.price))
                    Text("Es tu plan de ahora: se paga como siempre y se suma al final de lo pagado.", fontSize = 13.sp, color = ex.muted)
                }
                else -> {
                    DetailRow("${plan.name} · ${monthsText(quote.months)}", rd(quote.price))
                    if (quote.credit > 0) DetailRow("Lo que te quedaba del ${shortPlanName(quote.fromPlanName, plan.name)} (${quote.creditDays} ${if (quote.creditDays == 1) "día" else "días"})", "−" + rd(quote.credit), ex.ok)
                    HorizontalDivider(color = ex.line)
                    DetailRow("A pagar", rd(quote.toPay), bold = true)
                    quote.until?.let {
                        Text((if (quote.extraDays > 0) "Lo que sobra son ${quote.extraDays} días más: quedará" else "Quedará") + " pagado hasta el ${planDate(it)}.", fontSize = 12.5.sp, color = ex.muted)
                    }
                }
            }
        }
        if (quote.warnings.isNotEmpty()) AppCard(color = ex.warnSoft) {
            Text("Antes de cambiar", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            quote.warnings.forEach { Text("• $it", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
            Text("No se quita nada solo: lo que ya tengas anotado no se borra.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
        }
        if (v.blocked.isBlank()) {
            val (label, note) = when {
                quote.kind == "mismo" -> "Pagar el plan" to ""
                quote.kind == "bajar" -> "Programar el cambio" to "Puedes cancelarlo en Mi plan antes de esa fecha."
                quote.kind == "prueba" || quote.toPay <= 0 -> "Cambiar ahora" to (if (quote.kind == "subir") "Lo que te quedaba alcanza: no pagas nada hoy." else "")
                else -> "Pagar y cambiar" to "Tarjeta o PayPal: cambia al momento. Transferencia: cuando aprobemos el comprobante."
            }
            Button(
                onClick = { if (quote.kind == "mismo") onPaySame() else onGo(quote) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("cambiar-plan"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
            ) {
                if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ex.onCta); Spacer(Modifier.width(8.dp)) }
                Text(label, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            if (note.isNotBlank()) Text(note, fontSize = 12.5.sp, color = ex.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** Un plan para elegir: nombre, "El tuyo" o "Recomendado", lo que permite y el precio al mes. */
@Composable
private fun PlanChoiceCard(p: PlanOffer, selected: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().testTag("plan-${p.id}"),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) primary else ex.line),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (p.current) Pill("El tuyo", ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh, Modifier.padding(top = 4.dp))
                else if (p.recommended) Pill("Recomendado", Color.White, primary, Modifier.padding(top = 4.dp))
                Text(planFeatures(p), fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text("${com.vitrinapos.data.Money.whole(p.monthly, "RD$")}/mes", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun PeriodChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, shape = CircleShape, color = if (selected) primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("periodo-cambio")) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

/** "Cambia a Masajes Básico el 15 ene · Cancelar" (en Mi plan y arriba de Cambiar de plan). */
@Composable
internal fun ScheduledChangeRow(planName: String, from: Long?, onCancel: (() -> Unit)?) {
    val ex = AppTheme.extra
    AppCard(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = Modifier.fillMaxWidth().testTag("cambio-programado")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cambia a $planName" + (from?.let { " el ${Time.shortDate(it)}" } ?: ""), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancelar", fontWeight = FontWeight.Bold, color = ex.danger) }
        }
    }
}

/** La línea del cambio programado en Mi plan (con "Cancelar" para el dueño o un administrador). */
@Composable
internal fun MyPlanScheduledChange(plan: Entitlements, owner: Boolean) {
    if (plan.scheduledPlan.isBlank()) return
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    ScheduledChangeRow(plan.scheduledPlanName.ifBlank { plan.scheduledPlan }, plan.scheduledFrom, if (!owner) null else ({
        scope.launch {
            runCatching { withContext(app.platform.io) { app.graph.cloud!!.cancelPlanChange() } }
                .onSuccess { app.toast("Cancelaste el cambio de plan") }.onFailure { app.toast(cloudError(it)) }
        }
    }))
}
