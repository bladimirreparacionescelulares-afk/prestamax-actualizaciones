package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.vitrinapos.ui.components.touchVerticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.net.LoginDevice
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.theme.AppTheme

/*
 * Llegó al límite de equipos al entrar en uno nuevo (maqueta aprobada, frame C): el mensaje de la nube sigue igual, pero
 * "cambia de plan" es un enlace a Mi cuenta en la página de Vitrina (con el correo puesto) y debajo sale "Quitar un
 * equipo": con el correo y la contraseña ya escritos se ve la lista de equipos de ese negocio y, al quitar uno, este
 * vuelve a entrar solo. La app reconoce el error por su código (ErrorCodes.DEVICE_LIMIT), no por el texto.
 */

/** Mi cuenta en la página de Vitrina, con el correo ya puesto. */
internal fun changePlanUrl(cloudUrl: String, email: String): String =
    cloudUrl.trimEnd('/') + "/cuenta?correo=" + java.net.URLEncoder.encode(email.trim().lowercase(), "UTF-8")

/** "usado hace 3 días" (cuándo se usó por última vez un equipo). */
internal fun usedAgo(at: Long?, now: Long = System.currentTimeMillis()): String {
    if (at == null || at <= 0) return "sin usar todavía"
    val min = ((now - at) / 60_000).coerceAtLeast(0)
    return when {
        min < 2 -> "usado ahora mismo"
        min < 60 -> "usado hace $min minutos"
        min < 24 * 60 -> (min / 60).let { "usado hace $it ${if (it == 1L) "hora" else "horas"}" }
        min < 48 * 60 -> "usado ayer"
        else -> "usado hace ${min / (24 * 60)} días"
    }
}

/** El error del límite: el texto de la nube con "cambia de plan" como enlace, y el botón "Quitar un equipo". */
@Composable
internal fun DeviceLimitError(message: String, enabled: Boolean, onChangePlan: () -> Unit, onRemove: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    val link = "cambia de plan"
    val at = message.indexOf(link)
    val text = buildAnnotatedString {
        if (at < 0) append(message) else {
            append(message.substring(0, at))
            withLink(LinkAnnotation.Clickable("cambiar-plan", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold))) { onChangePlan() }) { append(link) }
            append(message.substring(at + link.length))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, color = red, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(AppTheme.extra.dangerSoft).padding(12.dp).testTag("limite-equipos"))
        OutlinedButton(onClick = onRemove, enabled = enabled, modifier = Modifier.fillMaxWidth().height(50.dp).testTag("quitar-un-equipo"),
            shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, AppTheme.extra.warn)) {
            Text("Quitar un equipo", color = AppTheme.extra.warn, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * "¿Cuál equipo quitas?": los equipos del negocio ([devices] null = cargando). [busyId]: el que se está quitando.
 * Al quitar uno, la pantalla vuelve a intentar entrar sola.
 */
@Composable
internal fun RemoveDeviceDialog(devices: List<LoginDevice>?, busyId: String?, error: String?, onRemove: (LoginDevice) -> Unit, onDismiss: () -> Unit) {
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (busyId == null) onDismiss() },
        title = { Text("¿Cuál equipo quitas?") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("El que quites deja de entrar (sus ventas ya están en la nube). Después, este equipo entra solo.", color = AppTheme.extra.muted, fontSize = 14.sp)
                when {
                    devices == null && error == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Buscando los equipos…")
                    }
                    devices != null && devices.isEmpty() -> Text("Ya hay un lugar libre: toca Entrar otra vez.", fontWeight = FontWeight.SemiBold)
                }
                devices.orEmpty().forEach { d ->
                    AppCard(Modifier.testTag("equipo-${d.id}")) {
                        Text(d.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(listOf(d.platform, d.version, usedAgo(d.lastUse)).filter { it.isNotBlank() }.joinToString(" · "), color = AppTheme.extra.muted, fontSize = 13.sp)
                        OutlinedButton(onClick = { onRemove(d) }, enabled = busyId == null, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("quitar-${d.id}"),
                            shape = RoundedCornerShape(12.dp), border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)) {
                            if (busyId == d.id) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Quitando…") }
                            else Text("Quitar y entrar aquí", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = busyId == null) { Text("Cancelar") } },
    )
}
