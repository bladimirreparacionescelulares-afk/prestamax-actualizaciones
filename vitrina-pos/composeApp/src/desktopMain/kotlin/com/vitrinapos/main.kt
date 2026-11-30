package com.vitrinapos

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.WindowPlacement
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.DesktopPlatform

fun main() {
    // En Mac, la barra de título sigue la apariencia (se ajusta con el tema de la app).
    System.setProperty("apple.awt.application.appearance", "system")
    val graph = AppGraph(DesktopPlatform())
    application {
        val state = rememberWindowState(width = 1280.dp, height = 820.dp)
        // Pantalla completa (2.6): F11 entra y sale, y al entrar se avisa cómo salir.
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        var notice by remember { mutableStateOf(0) }
        // Se recuerda aquí si está en pantalla completa: en Windows la ventana a veces dice "maximizada" estando completa,
        // y entonces el segundo F11 no salía.
        var full by remember { mutableStateOf(false) }
        fun leaveFull() {
            full = false
            state.placement = WindowPlacement.Floating
            if (before == WindowPlacement.Maximized) state.placement = WindowPlacement.Maximized
        }
        Window(
            onCloseRequest = { graph.repo.close(); exitApplication() },
            title = "Vitrina POS",
            icon = remember { BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream("icono.png")!!.use { it.readAllBytes() }.decodeToImageBitmap()) },
            state = state,
            onPreviewKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.F11) {
                    if (full) leaveFull()
                    else {
                        before = state.placement.takeIf { it != WindowPlacement.Fullscreen } ?: WindowPlacement.Floating
                        full = true; state.placement = WindowPlacement.Fullscreen; notice++
                    }
                    true
                } else false
            },
        ) {
            window.minimumSize = java.awt.Dimension(420, 640)
            // Barra de título oscura en modo oscuro (2.5).
            androidx.compose.runtime.LaunchedEffect(com.vitrinapos.ui.theme.ThemeState.dark) {
                com.vitrinapos.platform.SystemTheme.applyToWindow(window, com.vitrinapos.ui.theme.ThemeState.dark)
            }
            Box(Modifier.fillMaxSize()) {
                App(graph)
                FullScreenNotice(notice, full)
            }
        }
    }
}

/** Aviso arriba al entrar en pantalla completa: "F11 para salir". Se va solo a los 3 segundos. */
@Composable
private fun BoxScope.FullScreenNotice(times: Int, fullscreen: Boolean) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(times) { if (times > 0) { show = true; delay(3_000); show = false } }
    AnimatedVisibility(show && fullscreen, Modifier.align(Alignment.TopCenter).padding(top = 16.dp), enter = fadeIn(), exit = fadeOut()) {
        Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xE6202423)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Fullscreen, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("Pantalla completa · F11 para salir", color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun ByteArray.decodeToImageBitmap() = org.jetbrains.skia.Image.makeFromEncoded(this).toComposeImageBitmap()
