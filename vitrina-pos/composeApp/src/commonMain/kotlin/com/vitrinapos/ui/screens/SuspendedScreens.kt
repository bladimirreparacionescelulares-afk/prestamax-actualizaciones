package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.ui.theme.AppTheme

// Negocio suspendido (maqueta aprobada, frames A, B y C): tarjeta roja en Mi plan, en Pagar el plan y arriba en Inicio.
// Por falta de pago, el dueño (o quien tiene permiso de Configuración) toca "Pagar y reactivar" y paga como siempre: al
// aprobarse el pago, la nube le quita la suspensión sola. Por otra razón, solo "Escribir a Vitrina POS".
// Sin internet se usa el último plan guardado en el equipo (como el resto de Mi plan).

/** La razón que manda la nube cuando la suspensión es por falta de pago. */
private const val PAY = "pago"

/** Los colores de la tarjeta roja (los mismos de "VENCIDO" en Pagar el plan). */
private val SUSPENDED_RED = listOf(Color(0xFF6E1A12), Color(0xFFB8321F), Color(0xFFDD6340))

/** El botón grande "Pagar y reactivar" (amarillo, como la maqueta aprobada). */
private val PAY_YELLOW = Color(0xFFFFC83D)
private val ON_PAY_YELLOW = Color(0xFF2B1D00)

/** ¿Este pago aprobado reactivó el negocio? (la nube lo anota en la nota del pago). */
internal fun reactivatedBy(p: PaymentInfo): Boolean = "Reactivó el negocio" in p.note

/** "Escribir a Vitrina POS": el WhatsApp de soporte si la nube lo dio; si no, la página de contacto (como "Cambiar de plan"). */
internal fun writeToVitrina(app: com.vitrinapos.AppState, baseUrl: String) {
    val url = app.minVersion?.support.orEmpty().ifBlank { baseUrl.trimEnd('/') + "/sitio#contacto" }
    if (!app.platform.openUrl(url)) app.toast("No se pudo abrir WhatsApp")
}

/**
 * La tarjeta roja SUSPENDIDO de Mi plan y de Pagar el plan. Por falta de pago: desde cuándo, el último pago, el precio (en la
 * computadora) y "Paga y se reactiva". Por otra razón: solo el texto para escribirnos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuspendedPlanCard(planName: String, reason: String, since: Long?, billing: BillingView?) {
    val pay = reason == PAY
    val white = Color.White
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 520.dp
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(SUSPENDED_RED))
                .padding(horizontal = 20.dp, vertical = 18.dp).testTag(if (pay) "plan-suspendido-pago" else "plan-suspendido-otra"),
        ) {
            Text("SUSPENDIDO", color = SUSPENDED_RED[1], fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp,
                modifier = Modifier.clip(CircleShape).background(white).padding(horizontal = 10.dp, vertical = 3.dp))
            val big = if (wide) 24.sp else 22.sp
            Text("Plan $planName", color = white, fontSize = big, fontWeight = FontWeight.ExtraBold, lineHeight = big * 1.2f, modifier = Modifier.padding(top = 8.dp))
            Text(
                if (pay) "Suspendido por falta de pago" + (since?.let { " desde el ${Time.shortDate(it)}" } ?: "") + " · no se puede vender ni registrar nada"
                else "Este negocio fue suspendido por Vitrina POS. Escríbenos para saber cómo reactivarlo.",
                color = white.copy(alpha = 0.92f), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp),
            )
            if (pay) FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                billing?.payments?.let { lastApproved(it) }?.let { SuspendedFact("Último pago", "${monthsText(it.months)} · ${Time.shortDate(it.resolvedAt ?: it.at)}") }
                if (wide && billing != null) {
                    val year = billing.options.firstOrNull { it.months == 12 }
                    SuspendedFact("Precio", "${Money.whole(billing.monthly, "RD$")} al mes" + (year?.let { " o ${Money.whole(it.amount, "RD$")} al año" } ?: ""))
                }
                SuspendedFact("Para seguir", "Paga y se reactiva")
            }
        }
    }
}

@Composable
private fun SuspendedFact(label: String, value: String) = Column {
    Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
}

/**
 * Debajo de la tarjeta roja de Mi plan. Por falta de pago (quien puede pagar): "Pagar y reactivar" y cómo se reactiva según
 * la forma de pago. Por otra razón: "💬 Escribir a Vitrina POS".
 */
@Composable
internal fun SuspendedPlanActions(plan: Entitlements, owner: Boolean, baseUrl: String) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    if (plan.suspendedReason == PAY) {
        if (!owner) return
        Button(
            onClick = { app.open(Screen.PayPlan) }, Modifier.fillMaxWidth().height(52.dp).testTag("pagar-y-reactivar"), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PAY_YELLOW, contentColor = ON_PAY_YELLOW),
        ) { Text("Pagar y reactivar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Text("Con tarjeta o PayPal se reactiva al momento. Por transferencia, cuando aprobemos el comprobante.", fontSize = 12.5.sp, color = ex.muted,
                textAlign = if (maxWidth >= 520.dp) TextAlign.Center else TextAlign.Start, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp))
        }
    } else OutlinedButton(
        onClick = { writeToVitrina(app, baseUrl) }, Modifier.fillMaxWidth().height(50.dp).testTag("escribir-a-vitrina"), shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
    ) { Text("💬 Escribir a Vitrina POS", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary) }
}

/**
 * Inicio: la tarjeta roja arriba de todo cuando el negocio está suspendido (en vez del aviso de antes). Quien tiene permiso
 * de Configuración y la suspensión es por falta de pago ve "Pagar y reactivar" (al lado en la computadora, abajo en el
 * celular); un empleado, "Avísale al dueño del negocio"; por otra razón, "Escríbele a Vitrina POS".
 */
@Composable
fun SuspendedHomeCard() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud ?: return
    val p = cloud.plan.collectAsState().value ?: return
    if (p.state != "SUSPENDED") return
    val ex = AppTheme.extra
    val pay = p.suspendedReason == PAY
    // Quien entró (se lee aquí para que cambie al entrar otro usuario con su PIN).
    app.repo.currentUser.collectAsState().value
    val boss = app.can(com.vitrinapos.data.Permission.SETTINGS)
    val title = if (boss) "Tu negocio está suspendido" else "El negocio está suspendido"
    val text = when {
        !boss -> "No se puede vender ni registrar nada. Avísale al dueño del negocio."
        pay -> "Por falta de pago" + (p.suspendedSince?.let { " desde el ${Time.shortDate(it)}" } ?: "") + ". Puedes consultar, pero no vender ni registrar nada."
        else -> "Escríbele a Vitrina POS para reactivarlo."
    }
    val canPay = pay && boss
    val goPay = { app.open(Screen.PayPlan) }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("inicio-suspendido")) {
        val wide = maxWidth >= 600.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.dangerSoft)
                    .border(1.dp, ex.danger.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(ex.danger), contentAlignment = Alignment.Center) {
                    Text("!", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = ex.danger, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
                }
                if (canPay && wide) {
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = goPay, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("inicio-pagar-y-reactivar"),
                        colors = ButtonDefaults.buttonColors(containerColor = ex.danger, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text("Pagar y reactivar", fontWeight = FontWeight.Bold) }
                }
            }
            if (canPay && !wide) Button(
                onClick = goPay, Modifier.fillMaxWidth().height(52.dp).testTag("inicio-pagar-y-reactivar"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PAY_YELLOW, contentColor = ON_PAY_YELLOW),
            ) { Text("Pagar y reactivar", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        }
    }
}
