package com.vitrinapos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maqueta (solo imagen) de la propuesta 2.5: dónde va el cambio rápido de tema en la computadora.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta25 -Dscreenshots=/carpeta
 */
class Propuesta25 {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, dark: Boolean, content: @Composable () -> Unit) {
        ImageComposeScene(1280 * 2, 760 * 2, Density(2f)) {
            VitrinaTheme(dark = dark) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } }
        }.use { sc ->
            var t = 0L
            repeat(10) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun maqueta() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        dir.mkdirs()
        shot(dir, "pc-tema-oscuro", dark = true) { Desk("Inicio", themeBar = { ThemeBar(2) }) { HomeMock() } }
        shot(dir, "pc-tema-claro", dark = false) { Desk("Inicio", themeBar = { ThemeBar(1) }) { HomeMock() } }
    }
}

/** Selector de tema al pie de la barra lateral: Sistema · Claro · Oscuro. */
@Composable
private fun ThemeBar(selected: Int) {
    val ex = AppTheme.extra
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)
        .border(BorderStroke(2.dp, Color(0xFFF59E0B)), RoundedCornerShape(14.dp)).padding(6.dp)) {
        Text("Tema", fontSize = 11.sp, color = ex.muted, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(3.dp)) {
            listOf<Pair<ImageVector, String>>(
                Icons.Rounded.DesktopWindows to "Sistema", Icons.Rounded.LightMode to "Claro", Icons.Rounded.DarkMode to "Oscuro",
            ).forEachIndexed { i, (icon, label) ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, label, modifier = Modifier.size(18.dp), tint = if (on) MaterialTheme.colorScheme.primary else ex.muted)
                    Text(label, fontSize = 11.sp, maxLines = 1, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) MaterialTheme.colorScheme.onSurface else ex.muted)
                }
            }
        }
    }
}
