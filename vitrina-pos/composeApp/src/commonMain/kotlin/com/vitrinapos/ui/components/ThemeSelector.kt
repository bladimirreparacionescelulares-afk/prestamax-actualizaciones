package com.vitrinapos.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.ThemeModes
import kotlinx.coroutines.launch

/** Tema de este equipo (2.5): Sistema · Claro · Oscuro, a un toque. Va al pie de la barra lateral y en Más. */
@Composable
fun ThemeSelector(modifier: Modifier = Modifier.fillMaxWidth()) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val mode = app.settings.themeMode
    Column(modifier) {
        Text("Tema", fontSize = 11.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
            listOf(
                Triple(ThemeModes.SYSTEM, if (app.platform.isDesktop) Icons.Rounded.DesktopWindows else Icons.Rounded.Smartphone, "Sistema"),
                Triple(ThemeModes.LIGHT, Icons.Rounded.LightMode, "Claro"),
                Triple(ThemeModes.DARK, Icons.Rounded.DarkMode, "Oscuro"),
            ).forEach { (key, icon, label) ->
                val on = mode == key
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable(role = Role.Tab, onClickLabel = "Tema $label") { scope.launch { app.repo.updateSettings { it.copy(themeMode = key) } } }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, label, modifier = Modifier.size(18.dp), tint = if (on) MaterialTheme.colorScheme.primary else AppTheme.extra.muted)
                    Text(label, fontSize = 11.sp, maxLines = 1, color = if (on) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * Pantalla táctil de esta computadora: Automático (si Windows dice que tiene) · Sí · No. Encendido, arrastrar con el dedo
 * desliza las listas y los menús ([TouchScroll]). Solo en la computadora: en el celular y la tableta ya se desliza.
 */
@Composable
fun TouchScreenSelector(modifier: Modifier = Modifier.fillMaxWidth()) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val mode = app.settings.touchMode
    val detected = remember { app.platform.hasTouchScreen() }
    Column(modifier) {
        Text("Pantalla táctil (deslizar con el dedo)", fontSize = 11.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
            listOf(TouchScroll.MODE_AUTO to "Automático", TouchScroll.MODE_ON to "Sí", TouchScroll.MODE_OFF to "No").forEach { (key, label) ->
                val on = mode == key
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                        .clickable(role = Role.Tab, onClickLabel = "Pantalla táctil $label") { scope.launch { app.repo.updateSettings { it.copy(touchMode = key) } } }
                        .padding(vertical = 8.dp).testTag("tactil-$key"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = 12.sp, maxLines = 1, color = if (on) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        val now = TouchScroll.resolve(mode, detected)
        Text(
            when {
                mode == TouchScroll.MODE_AUTO && detected -> "Esta computadora tiene pantalla táctil: las listas se deslizan con el dedo."
                mode == TouchScroll.MODE_AUTO -> "No se ve pantalla táctil. Si la tiene, elige Sí."
                now -> "Arrastra con el dedo (o con el mouse) para deslizar las listas."
                else -> "Las listas se deslizan con la rueda del mouse."
            },
            fontSize = 11.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(start = 4.dp, top = 4.dp),
        )
    }
}
