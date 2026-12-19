package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Permission
import com.vitrinapos.ui.theme.AppTheme

private val Teal = Color(0xFF0B7F95)

/** Si este equipo muestra el control del turno: la TV del negocio tiene la tarjeta de turnos y el usuario puede vender. */
fun AppState.turnCallOn(s: AppSettings = settingsNow): Boolean =
    s.tvCode.isNotBlank() && CustomerTv.turnsOn(s) && planHas("pantalla") && can(Permission.SELL)

/**
 * "Turno 12 · Repetir · Llamar siguiente": se llama el próximo turno desde donde se trabaja (Vender y Por cobrar).
 * Ocupa poco: una píldora. Reiniciar queda en la configuración de la pantalla. No sale si la TV no tiene turnos.
 */
@Composable
fun TurnCallChip(modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    if (!app.turnCallOn(app.settings)) return
    val n = app.tvLive.turn
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Teal.copy(alpha = 0.08f)).border(1.dp, Teal.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(start = 14.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Turno", fontSize = 13.sp, color = AppTheme.extra.muted, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text(if (n > 0) "$n" else "—", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Teal)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = { app.tvLive.callTurn(n); app.toast("Turno $n otra vez en la TV") }, enabled = n > 0,
            contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(34.dp)) { Text("Repetir", fontSize = 13.sp) }
        Button(onClick = { app.tvLive.callTurn(n + 1) }, shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = Teal),
            contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(34.dp)) {
            Text("Llamar siguiente", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** En la tarjeta Turnos de la configuración: el turno de ahora, llamar el siguiente y reiniciar. */
@Composable
fun TurnSettings() {
    val app = LocalAppState.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sale fijo en la TV (\"Ahora atendemos: Turno ${app.tvLive.turn.coerceAtLeast(1)}\"). Se llama el siguiente desde Vender y Por cobrar.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { app.tvLive.callTurn(0) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reiniciar") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { app.tvLive.callTurn(app.tvLive.turn + 1) }, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text("Llamar el ${app.tvLive.turn + 1}")
            }
        }
    }
}
