package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.PlanModules
import com.vitrinapos.net.CloudClient
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

/*
 * 1.87 · candado de los módulos que separan los planes (escanear, bancos, áreas, cobrar en caja, báscula, ponchador y
 * Recursos Humanos). Se ve como el de la pantalla para clientes: el candado, "Disponible en el plan …", lo que trae y
 * "Ver precio y activar". Los datos que ya existan no se tocan: al cambiar de plan vuelve todo como estaba.
 */

/** Tipo de plan del negocio (cada farmacia, lavadero o centro de masajes tiene sus propios planes). */
internal fun planKindOf(businessType: String): String = when (businessType) {
    BusinessType.PHARMACY.name, BusinessType.CARWASH.name, BusinessType.SPA.name -> businessType
    else -> "GENERAL"
}

/** En qué planes viene un módulo nuevo, cuando no se pudo preguntar a la nube (sin internet). */
internal fun planFallback(module: String, kind: String): String {
    val (basic, mid, top) = when (kind) {
        "PHARMACY" -> Triple("Farmacia Básica", "Farmacia", "Farmacia Pro")
        "SPA" -> Triple("Masajes Básico", "Masajes", "Masajes Pro")
        "CARWASH" -> Triple("Lavadero Básico", "Lavadero", "Lavadero Pro")
        else -> Triple("Esencial", "Negocio", "Pro")
    }
    return when (module) {
        PlanModules.SCAN -> "$basic, $mid o $top"
        PlanModules.HR -> top
        PlanModules.BANKS, PlanModules.AREAS, PlanModules.ORDERS, PlanModules.SCALE, PlanModules.PONCHADOR -> "$mid o $top"
        else -> top
    }
}

/** "Disponible en el plan Negocio o Pro". */
@Composable
internal fun planAvailText(module: String): String {
    val app = LocalAppState.current
    LoadOfferedPlans()
    return "Disponible en el plan " + app.plansWith(module)
}

/** Pide una vez los planes que se ofrecen (para decir en cuál viene el módulo). Sin internet se usa el texto de siempre. */
@Composable
private fun LoadOfferedPlans() {
    val app = LocalAppState.current
    LaunchedEffect(Unit) {
        if (app.offeredPlans != null || app.graph.cloud == null) return@LaunchedEffect
        runCatching { withContext(app.platform.io) { CloudClient.plans(app.graph.cloudUrl) } }.onSuccess { app.offeredPlans = it.plans }
    }
}

/** Pantalla con el candado (en lugar de la función que el plan no trae). */
@Composable
fun PlanLockedScreen(module: String) {
    val app = LocalAppState.current
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(PlanModules.label(module), onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null)
        Box(Modifier.weight(1f).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.TopCenter) {
            PlanLockedCard(module, Modifier.widthIn(max = 560.dp).fillMaxWidth())
        }
    }
}

/** Tarjeta del candado: para poner dentro de una pantalla (una pestaña, una parte de Caja y bancos…). */
@Composable
fun PlanLockedCard(module: String, modifier: Modifier = Modifier.fillMaxWidth(), title: String = PlanModules.label(module)) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    AppCard(modifier, padding = androidx.compose.foundation.layout.PaddingValues(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Lock, null, tint = ex.muted, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(planAvailText(module), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
            Text("No viene en tu plan actual. Puedes ver cuánto cuesta y activarlo cuando quieras.", fontSize = 14.sp)
            PlanModules.includes[module]?.let { list ->
                Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.forEach { line ->
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Rounded.Check, null, tint = ex.ok, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(line, fontSize = 13.sp)
                        }
                    }
                }
            }
            Text("Lo que ya tengas anotado no se borra: al cambiar de plan vuelve todo como estaba.", fontSize = 12.sp, color = ex.muted)
            Spacer(Modifier.height(2.dp))
            if (app.allows(Screen.PayPlan)) Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { app.open(Screen.ChangePlan) }, shape = RoundedCornerShape(12.dp)) { Text("Ver precio y activar") }
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = { app.open(Screen.MyPlan) }) { Text("Mi plan") }
            } else Text("Pídele al dueño del negocio que lo active en Configuración → Mi plan.", fontSize = 13.sp, color = ex.muted)
        }
    }
}

/** Ventana del candado (al tocar una opción con candado en un menú). */
@Composable
fun PlanLockDialog(module: String, onDismiss: () -> Unit) {
    val app = LocalAppState.current
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Lock, null) },
        title = { Text(PlanModules.label(module), textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(planAvailText(module), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text("No viene en tu plan actual. Puedes ver cuánto cuesta y activarlo cuando quieras.")
                PlanModules.includes[module]?.forEach { Text("✓  $it", fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (app.allows(Screen.PayPlan)) com.vitrinapos.ui.components.EnterButton(onClick = { onDismiss(); app.mainMenuOpen = false; app.open(Screen.ChangePlan) }) { Text("Ver precio y activar") }
            else TextButton(onClick = onDismiss) { Text("Entendido") }
        },
        dismissButton = { if (app.allows(Screen.PayPlan)) TextButton(onClick = onDismiss) { Text("Ahora no") } },
    )
}

/** Un candado chico al final de una opción de menú. */
@Composable
fun PlanLockIcon() = Icon(Icons.Rounded.Lock, "No viene en tu plan", tint = AppTheme.extra.muted, modifier = Modifier.size(16.dp))
