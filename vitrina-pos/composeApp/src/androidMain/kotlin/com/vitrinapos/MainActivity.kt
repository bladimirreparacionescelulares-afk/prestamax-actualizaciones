package com.vitrinapos

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.AndroidPlatform

class VitrinaApp : Application() {
    val graph: AppGraph by lazy { AppGraph(AndroidPlatform(this)) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = (application as VitrinaApp).graph
        setContent {
            App(graph)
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
