package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Time
import com.vitrinapos.net.BillingView
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

/** Días que faltan hasta [until] (0 si ya pasó). */
internal fun daysLeft(until: Long?): Int = until?.let { kotlin.math.ceil((it - Time.now()) / 86_400_000.0).toInt().coerceAtLeast(0) } ?: 0

/**
 * Mi plan (1.70): qué plan tiene el negocio, cuánto le queda, cuánto cuesta después, lo que usa de lo que permite,
 * lo que incluye y sus pagos. Antes estaba escondido en "Trabajo en red".
 */
@Composable
fun MyPlanScreen() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud
    val ex = AppTheme.extra
    val plan = cloud?.plan?.collectAsState()?.value
    var billing by remember { mutableStateOf<BillingView?>(null) }
    var devices by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(cloud) {
        if (cloud == null) return@LaunchedEffect
        billing = runCatching { withContext(app.platform.io) { cloud.billing() } }.getOrNull()
        devices = runCatching { withContext(app.platform.io) { cloud.devices() } }.getOrNull()?.count { !it.revoked }
    }
    val users = com.vitrinapos.data.Hr.loginUsers(app.repo.users.collectAsState().value).size
    val branches = app.repo.branches.collectAsState().value.count { it.active == 1L }.coerceAtLeast(1)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Mi plan", subtitle = app.settings.businessName, onBack = { app.back() })
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cloud == null || plan == null) {
                AppCard {
                    Text("Este equipo trabaja solo", fontWeight = FontWeight.Bold)
                    Text("Los planes son de la cuenta en la nube. Entra con la cuenta del negocio en Configuración → Equipos y nube.", fontSize = 13.sp, color = ex.muted)
                }
            } else MyPlanBody(plan, billing, devices, users, branches, cloud.baseUrl, app.graph.cloudEmail.orEmpty(), onBilling = { billing = it })
        }
    }
}

/** Lo de Mi plan, con los datos ya cargados (también para las capturas). */
@Composable
internal fun MyPlanBody(
    plan: com.vitrinapos.net.Entitlements, billing: BillingView?, devices: Int?, users: Int, branches: Int, baseUrl: String, email: String,
    onBilling: (BillingView) -> Unit = {},
) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val owner = app.allows(Screen.PayPlan)
    val auto = billing?.autoRenew?.takeIf { owner }
    val actions = rememberAutoRenewActions(billing, onBilling)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // El último cobro automático no pasó: la alerta va arriba, con "Pagar ahora" y "Cambiar tarjeta".
        val suspended = plan.state == "SUSPENDED"
        if (auto != null && auto.failed.isNotBlank() && !suspended) AutoRenewFailed(auto, onPay = { app.open(Screen.PayPlan) }, onChangeCard = actions.changeCard)
        val left = daysLeft(plan.until)
        val trial = plan.state == "TRIAL"
        // Suspendido (maqueta aprobada): la tarjeta roja con "Pagar y reactivar" (falta de pago) o "Escribir a Vitrina POS".
        if (suspended) {
            SuspendedPlanCard(plan.planName, plan.suspendedReason, plan.suspendedSince, billing)
            SuspendedPlanActions(plan, owner, baseUrl)
        }
        // La tarjeta grande: plan, estado, días y precio después.
        else Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, Color(0xFF14806A)))).padding(18.dp),
        ) {
            val tag = when (plan.state) { "TRIAL" -> "Prueba gratis"; "ACTIVE" -> "Activo"; "GRACE" -> "Venció · días de gracia"; "READ_ONLY" -> "Vencido"; "SUSPENDED" -> "Suspendido"; else -> plan.state }
            Text(tag, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp))
            Text("Plan ${plan.planName}", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 8.dp))
            val until = plan.until?.let { Time.shortDate(it) }
            Text(
                when (plan.state) {
                    "TRIAL", "ACTIVE" -> (if (left == 1) "Queda 1 día" else "Quedan $left días") + (until?.let { " · ${if (trial) "termina" else "pagado hasta"} el $it" } ?: "")
                    // En gracia se puede vender los días de gracia después de vencer (antes decía la fecha en que venció).
                    "GRACE" -> billing?.let { b -> plan.until?.let { "Pago pendiente · puedes vender hasta el ${Time.shortDate(it + b.graceDays * 86_400_000L)}" } } ?: planStateText(plan)
                    else -> planStateText(plan)
                }, color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp,
            )
            if (plan.state == "TRIAL" || plan.state == "ACTIVE") {
                // Lo pagado la última vez (1 mes, 3 meses o 1 año): con un año pagado la barra no sale llena todo el año.
                val total = if (trial) 14f else billing?.payments?.let { lastApproved(it) }?.let { it.months * 30.44f } ?: 31f
                Box(Modifier.padding(top = 12.dp, bottom = 6.dp).fillMaxWidth().height(9.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxWidth((left / total).coerceIn(0.03f, 1f)).height(9.dp).clip(CircleShape).background(Color(0xFFFFD166)))
                }
            }
            billing?.let { b ->
                val year = b.options.firstOrNull { it.months == 12 }
                Text(
                    (if (trial) "Después: " else "Precio: ") + "${rd(b.monthly)} al mes" + (year?.let { " o ${rd(it.amount)} al año" + if (it.saving > 0) " (2 meses gratis)" else "" } ?: ""),
                    color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp,
                )
            }
        }
        if (plan.state != "SUSPENDED" && owner && auto?.failed.isNullOrBlank()) Button(
            onClick = { app.open(Screen.PayPlan) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
        ) { Text("Pagar el plan", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        // Cambiar de plan (frame D): la bajada programada con "Cancelar" y el botón que abre la pantalla (el dueño o un administrador).
        if (!suspended) MyPlanScheduledChange(plan, owner)
        if (!suspended && owner) TextButton(onClick = { app.open(Screen.ChangePlan) }, Modifier.fillMaxWidth().testTag("abrir-cambiar-plan")) {
            Text("Cambiar de plan", fontWeight = FontWeight.Bold)
        }
        else if (!suspended) TextButton(onClick = { if (!app.platform.openUrl(baseUrl.trimEnd('/') + "/sitio#contacto")) app.toast("No se pudo abrir la página") }, Modifier.fillMaxWidth()) {
            Text("💬 Cambiar de plan o agregar módulos", fontWeight = FontWeight.Bold)
        }

        if (auto != null) AutoRenewCard(auto, actions)
        else if (owner && billing?.autoAvailable == true) AppCard(color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)) {
            Text("Renovación automática", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Al pagar con tarjeta, deja marcada «Guardar la tarjeta y renovar sola» y tu plan se renueva sin que tengas que acordarte. Te avisamos por correo 3 días antes.",
                fontSize = 13.sp, color = ex.muted)
        }
        AppCard {
            Text("Lo que usas de tu plan", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            UsageRow("Equipos", devices, plan.maxDevices)
            UsageRow("Usuarios", users, plan.maxUsers)
            UsageRow("Sucursales", branches, plan.maxBranches)
        }
        AppCard {
            Text("Incluye", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
            // Solo lo que le corresponde a su tipo de negocio (y lo que compró como extra): a un spa no se le nombra el taller.
            com.vitrinapos.data.BusinessFeatures.planIncludes(com.vitrinapos.data.BusinessType.of(app.settings.businessType), plan.modules, plan.extras)
                .map { moduleName(it) }.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    pair.forEach { name ->
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp)); Text(name, fontSize = 13.5.sp)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            billing?.extras?.takeIf { it.isNotEmpty() }?.let { extras ->
                Text("Extras: " + extras.joinToString(" · ") { "${it.first} (${rd(it.second)}/mes)" }, fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        billing?.payments?.takeIf { it.isNotEmpty() }?.let { PaymentHistory(it.take(6)) }
        Text(
            "Cuenta: ${email} · Equipos y nube ›", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().clickable { app.open(Screen.Network) }.padding(vertical = 6.dp),
        )
    }
}

/** "Equipos  2 de 5" con su barra (sin límite: solo el número). */
@Composable
private fun UsageRow(label: String, used: Int?, max: Int) {
    Column(Modifier.padding(top = 10.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
            Text(
                when {
                    used == null -> "…"
                    max <= 0 || max >= 99 -> "$used · sin límite"
                    else -> "$used de $max"
                }, fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            )
        }
        if (max in 1..98 && used != null) {
            val full = used >= max
            Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(AppTheme.extra.line)) {
                Box(Modifier.fillMaxWidth((used.toFloat() / max).coerceIn(0.02f, 1f)).height(8.dp).clip(CircleShape)
                    .background(if (full) AppTheme.extra.warn else MaterialTheme.colorScheme.primary))
            }
        }
    }
}


// ---------- Renovación automática (Cobros 2) ----------

/** Lo que se puede hacer con la tarjeta guardada desde Mi plan. */
internal class AutoRenewActions(val busy: Boolean, val toggle: (Boolean) -> Unit, val changeCard: () -> Unit, val remove: () -> Unit)

/** "5 de enero" */
private fun dayMonth(ms: Long) = Time.longDate(ms).substringBeforeLast(" de ")

@Composable
internal fun rememberAutoRenewActions(billing: BillingView?, onBilling: (BillingView) -> Unit): AutoRenewActions {
    val app = LocalAppState.current
    val cloud = app.graph.cloud
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    var busy by remember { mutableStateOf(false) }
    var askRemove by remember { mutableStateOf(false) }
    var explainChange by remember { mutableStateOf(false) }
    // Después de abrir "Cambiar tarjeta" en el navegador: se revisa cada pocos segundos hasta ver la tarjeta nueva.
    var watching by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(watching) {
        val before = watching ?: return@LaunchedEffect
        repeat(90) {
            kotlinx.coroutines.delay(4_000)
            val v = runCatching { withContext(app.platform.io) { cloud!!.billing() } }.getOrNull() ?: return@repeat
            val now = v.autoRenew?.let { it.brand + it.last4 + it.expires }.orEmpty()
            if (now != before) { onBilling(v); watching = null; app.toast("Tarjeta guardada: tu plan se renueva con ella"); return@LaunchedEffect }
        }
        watching = null
    }
    fun run(block: suspend () -> BillingView?, done: String) {
        if (busy || cloud == null) return
        busy = true
        scope.launch {
            runCatching { withContext(app.platform.io) { block() } }
                .onSuccess { v -> v?.let(onBilling); if (done.isNotBlank()) app.toast(done) }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }
    if (askRemove) com.vitrinapos.ui.components.ConfirmDialog(
        "¿Quitar la tarjeta?", "Se borra de Vitrina POS y del banco. Tu plan ya no se renueva solo: te avisamos por correo antes de que venza para que pagues.",
        "Quitar tarjeta", onConfirm = { run({ cloud!!.removeSavedCard() }, "Tarjeta quitada") }, onDismiss = { askRemove = false }, destructive = true,
    )
    if (explainChange) com.vitrinapos.ui.components.ConfirmDialog(
        "Cambiar tarjeta", "Tu tarjeta nueva se guarda en tu próximo pago: toca Pagar, elige tarjeta o PayPal y deja marcada la casilla «Guardar la tarjeta». No se cobra de más.",
        "Pagar ahora", onConfirm = { app.open(Screen.PayPlan) }, onDismiss = { explainChange = false },
    )
    return AutoRenewActions(
        busy,
        toggle = { on -> run({ cloud!!.setAutoRenew(on) }, if (on) "Renovación automática encendida" else "Renovación automática apagada") },
        changeCard = {
            if (billing?.cardChange != "sin-cobro") explainChange = true
            else if (!busy && cloud != null) {
                busy = true
                scope.launch {
                    runCatching { withContext(app.platform.io) { cloud.changeSavedCard() } }
                        .onSuccess { r ->
                            watching = billing.autoRenew?.let { it.brand + it.last4 + it.expires }.orEmpty()
                            if (!app.platform.openUrl(r.url)) app.toast("Abre este enlace en el navegador: ${r.url}")
                        }.onFailure { app.toast(cloudError(it)) }
                    busy = false
                }
            }
        },
        remove = { askRemove = true },
    )
}

/** Alerta roja de Mi plan cuando el último cobro automático no pasó (maqueta 4). */
@Composable
internal fun AutoRenewFailed(a: com.vitrinapos.net.AutoRenewInfo, onPay: () -> Unit, onChangeCard: () -> Unit) {
    val ex = AppTheme.extra
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ex.dangerSoft).padding(14.dp)) {
        Text("No se pudo cobrar tu plan", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, color = ex.danger)
        val card = cardLabel(a)
        Text(
            buildString {
                append("$card: ${a.failed.replaceFirstChar { it.lowercase() }}.")
                a.retryAt?.let { append(" Lo intentamos otra vez el ${dayMonth(it)}.") } ?: if (!a.on) append(" Apagamos la renovación automática: cambia la tarjeta o paga con otra forma.") else Unit
                a.graceUntil?.let { append(" Tu plan sigue funcionando hasta el ${dayMonth(it)}.") }
            }, fontSize = 13.5.sp, modifier = Modifier.padding(top = 4.dp),
        )
    }
    Button(onClick = onPay, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) { Text("Pagar ahora", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    androidx.compose.material3.OutlinedButton(onClick = onChangeCard, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
        Text("Cambiar tarjeta", fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
    AppCard(Modifier.fillMaxWidth()) { Text("Otras formas: PayPal o transferencia (con foto del comprobante).", fontSize = 13.sp, color = AppTheme.extra.muted) }
}

private fun cardLabel(a: com.vitrinapos.net.AutoRenewInfo) = if (a.brand == "PayPal") "PayPal" else "${a.brand} ••${a.last4}"

/** La tarjeta "Renovación automática" de Mi plan (maqueta 1). */
@Composable
internal fun AutoRenewCard(a: com.vitrinapos.net.AutoRenewInfo, actions: AutoRenewActions) {
    val ex = AppTheme.extra
    val every = if (a.months == 12) "cada año" else "cada mes"
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Renovación automática", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(if (a.brand == "PayPal") "Se cobra solo a tu PayPal $every" else "Se cobra sola a tu tarjeta $every", fontSize = 12.5.sp, color = ex.muted)
            }
            androidx.compose.material3.Switch(checked = a.on, enabled = !actions.busy && !(a.expired && !a.on), onCheckedChange = { actions.toggle(it) })
        }
        // La tarjeta dibujada: marca, vencimiento y últimos 4 (nunca el número).
        Column(
            Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(if (a.brand == "PayPal") listOf(Color(0xFF003087), Color(0xFF0070E0)) else listOf(Color(0xFF233A8F), Color(0xFF3558D0))))
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (a.brand == "PayPal") "PayPal" else a.brand.uppercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                if (a.expires.isNotBlank()) Text((if (a.expired) "venció " else "vence ") + a.expires, color = if (a.expired) Color(0xFFFFC4B8) else Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            }
            Text(
                if (a.brand == "PayPal") a.last4.ifBlank { "Cuenta guardada" } else "••••  ••••  ••••  ${a.last4}",
                color = Color.White, fontSize = 19.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 10.dp), maxLines = 1,
            )
        }
        if (a.practice) Text("Modo práctica: no se cobra nada de verdad.", fontSize = 12.sp, color = ex.warn, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        when {
            a.expired -> Text("Tu tarjeta está vencida: cámbiala para que tu plan se renueve solo.", fontSize = 13.sp, color = ex.danger, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp))
            a.on && a.nextAt != null -> {
                val retry = a.retryAt?.takeIf { a.failed.isNotBlank() }
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (retry != null) "Próximo intento" else "Próximo cobro", fontSize = 13.sp, color = ex.muted, modifier = Modifier.weight(1f))
                    Text("${dayMonth(retry ?: a.nextAt!!)} · ${rd(a.nextAmount)}", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                }
                Text("Te avisamos por correo 3 días antes.", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 2.dp))
            }
            else -> Text(a.offNote.ifBlank { "Apagada: tu plan no se cobra solo. Te avisamos por correo antes de que venza." }, fontSize = 13.sp, color = ex.muted,
                modifier = Modifier.padding(top = 10.dp))
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.OutlinedButton(onClick = actions.changeCard, enabled = !actions.busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 10.dp)) {
                Text("Cambiar tarjeta", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            androidx.compose.material3.OutlinedButton(onClick = actions.remove, enabled = !actions.busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))) {
                Text("Quitar tarjeta", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error, maxLines = 1)
            }
        }
    }
}
