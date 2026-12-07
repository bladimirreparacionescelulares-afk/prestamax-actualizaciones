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
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.withContext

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
    val users = app.repo.users.collectAsState().value.count { it.active == 1L }
    val branches = app.repo.branches.collectAsState().value.count { it.active == 1L }.coerceAtLeast(1)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Mi plan", subtitle = app.settings.businessName, onBack = { app.back() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (cloud == null || plan == null) {
                AppCard {
                    Text("Este equipo trabaja solo", fontWeight = FontWeight.Bold)
                    Text("Los planes son de la cuenta en la nube. Entra con la cuenta del negocio en Configuración → Equipos y nube.", fontSize = 13.sp, color = ex.muted)
                }
            } else MyPlanBody(plan, billing, devices, users, branches, cloud.baseUrl, app.graph.cloudEmail.orEmpty())
        }
    }
}

/** Lo de Mi plan, con los datos ya cargados (también para las capturas). */
@Composable
internal fun MyPlanBody(plan: com.vitrinapos.net.Entitlements, billing: BillingView?, devices: Int?, users: Int, branches: Int, baseUrl: String, email: String) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val left = daysLeft(plan.until)
        val trial = plan.state == "TRIAL"
        // La tarjeta grande: plan, estado, días y precio después.
        Column(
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
                    else -> planStateText(plan)
                }, color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp,
            )
            if (plan.state == "TRIAL" || plan.state == "ACTIVE") {
                val total = if (trial) 14f else 31f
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
        if (plan.state != "SUSPENDED" && app.allows(Screen.PayPlan)) Button(
            onClick = { app.open(Screen.PayPlan) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
        ) { Text("Pagar el plan", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        TextButton(onClick = { if (!app.platform.openUrl(baseUrl.trimEnd('/') + "/sitio#contacto")) app.toast("No se pudo abrir la página") }, Modifier.fillMaxWidth()) {
            Text("💬 Cambiar de plan o agregar módulos", fontWeight = FontWeight.Bold)
        }

        AppCard {
            Text("Lo que usas de tu plan", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            UsageRow("Equipos", devices, plan.maxDevices)
            UsageRow("Usuarios", users, plan.maxUsers)
            UsageRow("Sucursales", branches, plan.maxBranches)
        }
        AppCard {
            Text("Incluye", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 6.dp))
            plan.modules.map { moduleName(it) }.chunked(2).forEach { pair ->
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
