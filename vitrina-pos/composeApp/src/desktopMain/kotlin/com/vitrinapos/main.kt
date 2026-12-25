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

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun main() {
    // En Mac, la barra de título sigue la apariencia (se ajusta con el tema de la app).
    System.setProperty("apple.awt.application.appearance", "system")
    val platform = DesktopPlatform()
    // Una sola copia abierta: si ya hay una, esa se pone delante y esta se cierra.
    if (!SingleInstance.acquire(platform.dataDir) { SingleInstance.bringToFront(platform.mainWindow) }) kotlin.system.exitProcess(0)
    // Si alguien instaló una versión más vieja encima, los datos no se abren: solo la pantalla para bajar la más nueva.
    val graph = try { AppGraph(platform) } catch (e: com.vitrinapos.data.NewerDataException) { newerDataWindow(platform, e); return }
    // Antes de cerrar para instalar una versión nueva, la base se cierra en orden.
    platform.beforeUpdateExit = { graph.repo.close() }
    application {
        val state = rememberWindowState(width = 1280.dp, height = 820.dp)
        // Pantalla completa (2.6): F11 entra y sale, y al entrar se avisa cómo salir.
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        var notice by remember { mutableStateOf(0) }
        // Se recuerda aquí si está en pantalla completa: en Windows la ventana a veces dice "maximizada" estando completa,
        // y entonces el segundo F11 no salía.
        var full by remember { mutableStateOf(false) }
        var awtWindow: java.awt.Window? = null
        // La app nunca se cierra sola: si algo falla dentro de la ventana, el error se anota (va al panel) y la ventana
        // se vuelve a abrir limpia, en la pantalla del PIN. Solo se cierra cuando la persona la cierra.
        var restarts by remember { mutableStateOf(0) }
        var lastRestart by remember { mutableStateOf(0L) }
        val survive = remember {
            androidx.compose.ui.window.WindowExceptionHandlerFactory { _ ->
                androidx.compose.ui.window.WindowExceptionHandler { e ->
                    runCatching { com.vitrinapos.data.CrashLog.record(e) }
                    e.printStackTrace()
                    val now = System.currentTimeMillis()
                    // Si fallara una y otra vez sin parar, se espera un momento entre intentos.
                    val wait = if (now - lastRestart < 5_000) 2_000L else 0L
                    lastRestart = now
                    javax.swing.Timer(wait.toInt().coerceAtLeast(1)) { restarts++ }.apply { isRepeats = false; start() }
                }
            }
        }
        CompositionLocalProvider(androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides survive) {
        key(restarts) {
        // En Windows la pantalla completa es la propia (sin título ni bordes, del tamaño del monitor); en Mac y Linux, la de Java.
        var native by remember { mutableStateOf(false) }
        fun leaveFull() {
            full = false
            if (native) { awtWindow?.let { com.vitrinapos.platform.SystemTheme.leaveFullscreen(it) }; native = false; return }
            awtWindow?.let { com.vitrinapos.platform.SystemTheme.fullscreenLook(it, false) }
            state.placement = WindowPlacement.Floating
            if (before == WindowPlacement.Maximized) state.placement = WindowPlacement.Maximized
        }
        fun enterFull(tell: Boolean = true) {
            before = state.placement.takeIf { it != WindowPlacement.Fullscreen } ?: WindowPlacement.Floating
            native = awtWindow?.let { com.vitrinapos.platform.SystemTheme.enterFullscreen(it) } == true
            full = true; if (tell) notice++
            if (!native) state.placement = WindowPlacement.Fullscreen
        }
        // Modo ponchador (60): mientras está a la vista, pantalla completa (al salir con el PIN, vuelve como estaba).
        val kioskFull by com.vitrinapos.platform.DesktopKiosk.full.collectAsState()
        var kioskEntered by remember { mutableStateOf(false) }
        LaunchedEffect(kioskFull) {
            if (kioskFull && !full) { delay(300); enterFull(tell = false); kioskEntered = true }
            else if (!kioskFull && kioskEntered) { kioskEntered = false; if (full) leaveFull() }
        }
        // Con el ponchador a la vista y "Pedir el PIN para cerrar", Alt+F4 y la ✕ no cierran: el ponchador pide el PIN de un
        // administrador ("Este equipo es el ponchador") y, con el PIN bueno, cierra por aquí. Apagar la computadora o cerrar
        // la sesión de Windows no pasa por onCloseRequest: la app se cierra igual. (En la Mac, Cmd+Q sale por el menú de la
        // app sin pasar por aquí: no se toca, porque también es lo que usa macOS al apagar o cerrar la sesión.)
        com.vitrinapos.platform.KioskExit.close = { graph.repo.close(); exitApplication() }
        Window(
            onCloseRequest = { com.vitrinapos.platform.DesktopKiosk.closeRequest(graph.repo.settings.value) { graph.repo.close(); exitApplication() } },
            title = "Vitrina POS",
            icon = remember { BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream("icono.png")!!.use { it.readAllBytes() }.decodeToImageBitmap()) },
            state = state,
            onPreviewKeyEvent = { e ->
                // Lector de códigos USB (escribe como un teclado): se reconoce en cualquier pantalla.
                if (com.vitrinapos.platform.DesktopWedge.key(e)) true
                // F7, F9, F10 (báscula), F8 (en espera) y F12 (cobrar) en Vender.
                else if (e.type == KeyEventType.KeyDown && fnKey(e.key) != 0 && com.vitrinapos.ui.FunctionKeys.press(fnKey(e.key))) true
                else if (e.type == KeyEventType.KeyDown && e.key == Key.F11) {
                    // En el ponchador no se sale de la pantalla completa con F11 (se sale con el PIN del administrador).
                    if (!kioskFull) { if (full) leaveFull() else enterFull() }
                    true
                } else false
            },
        ) {
            window.minimumSize = java.awt.Dimension(420, 640)
            awtWindow = window
            platform.mainWindow = window
            // Que la ventana nunca pase por debajo de la barra de tareas (tapaba el "+" del Catálogo y otros botones).
            LaunchedEffect(Unit) { com.vitrinapos.platform.WorkArea.keepInside(window) { full } }
            // En pantalla completa la ventana ocupa toda la pantalla donde está (con la barra de tareas y los bordes).
            LaunchedEffect(full) {
                if (!full || native) return@LaunchedEffect
                com.vitrinapos.platform.SystemTheme.fullscreenLook(window, true)
                delay(350)
                val screen = window.graphicsConfiguration?.bounds
                if (screen != null && window.bounds != screen) window.bounds = screen
                com.vitrinapos.platform.SystemTheme.fullscreenLook(window, true)
            }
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
    }
}

/** "Esta computadora ya usaba una versión más nueva": una ventana sola con la pantalla para bajar la versión nueva. */
private fun newerDataWindow(platform: DesktopPlatform, problem: com.vitrinapos.data.NewerDataException) = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Vitrina POS",
        icon = remember { BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream("icono.png")!!.use { it.readAllBytes() }.decodeToImageBitmap()) },
        state = rememberWindowState(width = 900.dp, height = 720.dp),
    ) {
        platform.mainWindow = window
        com.vitrinapos.ui.screens.NewerDataApp(platform, problem, onExit = ::exitApplication)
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

/** F7 → 7, F8 → 8, F9 → 9, F10 → 10, F12 → 12; cualquier otra tecla → 0. */
private fun fnKey(k: Key): Int = when (k) { Key.F7 -> 7; Key.F8 -> 8; Key.F9 -> 9; Key.F10 -> 10; Key.F12 -> 12; else -> 0 }
