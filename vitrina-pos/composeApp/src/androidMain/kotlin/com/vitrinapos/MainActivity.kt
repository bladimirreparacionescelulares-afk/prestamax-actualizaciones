package com.vitrinapos

import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.AndroidPlatform
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlin.concurrent.thread

class VitrinaApp : Application() {
    /**
     * Los datos de la app. Se arman en un hilo aparte: abrir la base, ponerla al día y leer clientes, usuarios
     * y reparaciones puede tardar varios segundos con mucha información, y en el hilo principal Android
     * mostraría "La app no responde". Vive en la Application: girar la pantalla o volver a abrir la
     * pantalla no lo vuelve a armar (una sola vez por proceso).
     */
    var graph by mutableStateOf<AppGraph?>(null)
        private set
    /** Los datos los abrió una versión más nueva (instalaron una vieja encima): no se abren y se muestra el aviso. */
    var newer by mutableStateOf<com.vitrinapos.data.NewerDataException?>(null)
        private set
    private var started = false
    val platform: AndroidPlatform by lazy { AndroidPlatform(this) }

    override fun onCreate() {
        super.onCreate()
        startGraph()
    }

    @Synchronized
    fun startGraph() {
        if (started) return
        started = true
        val main = Handler(Looper.getMainLooper())
        thread(name = "vitrina-arranque") {
            runCatching { AppGraph(platform) }
                .onSuccess { g -> main.post { graph = g } }
                // Igual que antes: si no se puede abrir, la app se cierra con el error (queda anotado). Si los abrió una
                // versión más nueva, no se abren y se muestra el aviso para instalarla.
                .onFailure { e -> main.post { if (e is com.vitrinapos.data.NewerDataException) newer = e else throw e } }
        }
    }
}

class MainActivity : ComponentActivity() {
    /** La tecla de función que se usó al bajarla (su "soltar" tampoco sigue). */
    private var fnUsed = 0

    /**
     * Lector de códigos USB o Bluetooth (escribe como un teclado): se reconoce sin tocar "Escanear". Tabletas con teclado:
     * F8 (escribir peso), F9 (tara), F10 (cero) y F12 (cobrar) en Vender, como en la computadora. Esas teclas no escriben
     * letras, así que no se mezclan con lo que lee el lector.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val fn = com.vitrinapos.ui.FunctionKeys.fromAndroid(event.keyCode)
        if (fn != 0) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                // Dejarla apretada no repite (no cobra dos veces).
                if (event.repeatCount > 0) { if (fnUsed == fn) return true }
                else if (com.vitrinapos.ui.FunctionKeys.press(fn)) { fnUsed = fn; return true }
            } else if (event.action == android.view.KeyEvent.ACTION_UP && fnUsed == fn) { fnUsed = 0; return true }
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            val enter = event.keyCode == android.view.KeyEvent.KEYCODE_ENTER || event.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
            if (enter) { if (com.vitrinapos.ui.ScanWedge.enter(event.eventTime)) return true }
            else event.unicodeChar.takeIf { it != 0 }?.let { com.vitrinapos.ui.ScanWedge.char(it.toChar(), event.eventTime) }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Se va a otra app o al inicio (la casita, las apps recientes): el ponchador lo avisa al volver (ver KioskWindowMode). */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        com.vitrinapos.platform.AndroidKiosk.leaves.value++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val vitrina = application as VitrinaApp
        vitrina.startGraph()
        setContent {
            // Mientras se abren los datos se ve el logo; después, la app de siempre.
            val graph = vitrina.graph
            val newer = vitrina.newer
            when {
                newer != null -> com.vitrinapos.ui.screens.NewerDataApp(vitrina.platform, newer, onExit = { finishAndRemoveTask() })
                graph == null -> Splash()
                else -> App(graph)
            }
            // La barra de estado (hora, batería) sigue el tema de la app, también si se eligió a mano (2.5).
            val dark = com.vitrinapos.ui.theme.ThemeState.dark
            androidx.compose.runtime.LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                    navigationBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                )
            }
        }
    }
}

/** Pantalla de inicio: el logo, el nombre y una rueda mientras se abren los datos. Mismo fondo que la ventana. */
@Composable
private fun Splash() {
    VitrinaTheme(isSystemInDarkTheme()) {
        Box(Modifier.fillMaxSize().background(colorResource(R.color.splash)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(96.dp).clip(RoundedCornerShape(24.dp)).background(colorResource(R.color.ic_bg)), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(120.dp))
                }
                Spacer(Modifier.height(20.dp))
                Text("Vitrina POS", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(28.dp))
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Spacer(Modifier.height(12.dp))
                Text("Abriendo tus datos…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
