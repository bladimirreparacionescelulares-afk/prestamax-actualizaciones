package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.AppInfo
import com.vitrinapos.AppState
import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.Time
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll

// Versión mínima obligatoria: el aviso antes de la fecha, la pantalla de después y la franja de "Solo ver".

/** Cuadrito de color con el ícono, arriba de los avisos. */
@Composable
private fun BadgeIcon(icon: ImageVector, tint: Color, bg: Color) {
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
    }
}

/** El mensaje del equipo de Vitrina POS (si hay). */
@Composable
private fun TeamMessage(message: String) {
    if (message.isBlank()) return
    val ex = AppTheme.extra
    Text(
        buildAnnotatedString {
            append("Mensaje del equipo de Vitrina POS: ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(message.trim()) }
        },
        color = ex.warn, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.warnSoft).padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

/** 1 · Antes de la fecha: el aviso que se puede posponer (sale al abrir y como mucho una vez al día). */
@Composable
fun MinVersionDialog(app: AppState) {
    val info = app.minVersion ?: return
    val deadline = info.deadline
    val ex = AppTheme.extra
    val later = { app.minVersionNotice = false }
    Dialog(onDismissRequest = later, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth(),
        ) {
            Column(Modifier.touchVerticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BadgeIcon(Icons.Rounded.SystemUpdate, ex.warn, ex.warnSoft)
                Text("Actualiza Vitrina POS", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(
                    buildAnnotatedString {
                        append("Esta versión (${AppInfo.VERSION}) deja de poder cobrar el ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                            append(deadline?.let { Time.dayInWords(it) } ?: "próximo día que avise Vitrina POS")
                        }
                        append(". Actualiza ahora: tarda unos minutos y tus datos no se tocan.")
                    },
                    fontSize = 14.sp, lineHeight = 20.sp, color = ex.muted,
                )
                TeamMessage(info.message)
                Spacer(Modifier.height(2.dp))
                Button(
                    onClick = { app.updateNow() }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                ) { Text("Actualizar ahora", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                val left = deadline?.let { MinVersion.daysLeft(it) }
                TextButton(onClick = later, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        when (left) {
                            null -> "Más tarde"
                            0 -> "Más tarde (hoy es el último día)"
                            1 -> "Más tarde (queda 1 día)"
                            else -> "Más tarde (quedan $left días)"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** 2 · Después de la fecha: tapa la app. Se puede actualizar o entrar a "Solo ver". */
@Composable
fun UpdateRequiredScreen(app: AppState) {
    val info = app.minVersion
    val ex = AppTheme.extra
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 440.dp).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BadgeIcon(Icons.Rounded.Block, ex.danger, ex.dangerSoft)
                Text("Hay que actualizar para seguir", fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 28.sp)
                Text(
                    "Esta versión (${AppInfo.VERSION}) ya no puede cobrar ni guardar cambios. Puedes ver tus ventas, clientes y reportes.",
                    fontSize = 14.sp, lineHeight = 20.sp, color = ex.muted, textAlign = TextAlign.Center,
                )
                // En la nube, lo que se vendió sin internet se envía igual; sin nube, los datos siguen en el equipo.
                val inCloud = app.graph.inCloud
                Text(
                    buildAnnotatedString {
                        append(if (inCloud) "Las ventas que hiciste sin internet " else "Tus ventas y tus datos ")
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) { append("no se pierden") }
                        append(if (inCloud) ": se envían igual." else ": siguen guardados en este equipo.")
                    },
                    fontSize = 14.sp, lineHeight = 20.sp, color = ex.muted, textAlign = TextAlign.Center,
                )
                info?.message?.let { TeamMessage(it) }
                Spacer(Modifier.height(4.dp))
                Button(onClick = { app.updateNow() }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Actualizar ahora" + (app.latestVersion?.let { " · $it" } ?: ""), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                OutlinedButton(
                    onClick = { app.viewOnly = true }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, ex.line),
                ) {
                    Icon(Icons.Rounded.Visibility, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text("Solo ver (sin cobrar)", fontWeight = FontWeight.SemiBold)
                }
                val support = info?.support.orEmpty()
                if (support.isNotBlank()) Text(
                    "¿Problemas para actualizar? WhatsApp de soporte", fontSize = 12.sp, color = ex.muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                        if (!app.platform.openUrl(support)) app.toast("No se pudo abrir WhatsApp")
                    }.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Franja arriba en "Solo ver": recuerda que no se cobra y lleva a actualizar. */
@Composable
fun ViewOnlyStrip(app: AppState) {
    val ex = AppTheme.extra
    Row(
        Modifier.fillMaxWidth().background(ex.dangerSoft).clickable { app.updateNow() }.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Visibility, null, tint = ex.danger, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Solo ver: actualiza para cobrar", color = ex.danger, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
        TextButton(onClick = { app.updateNow() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
            Text("Actualizar", color = ex.danger, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

/** 3 · Se intentó cobrar con la versión vieja: no se cobró y el carrito se queda. */
@Composable
fun NotChargedCard() {
    val ex = AppTheme.extra
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.dangerSoft).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("No se cobró: actualiza la app", color = ex.danger, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text("Esta versión ya no puede cobrar. Toca \"Actualizar ahora\" y vuelve a cobrar; el carrito se queda como está.", color = ex.danger, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** El botón naranja de "Actualizar ahora" (en lugar de Cobrar). */
@Composable
fun UpdateNowCta(app: AppState, modifier: Modifier = Modifier.fillMaxWidth().height(56.dp)) {
    Button(
        onClick = { app.updateNow() }, modifier = modifier, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.extra.cta, contentColor = AppTheme.extra.onCta),
    ) { Text("Actualizar ahora", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}
