package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.AppUpdate
import com.vitrinapos.data.NewerDataException
import com.vitrinapos.data.Updater
import com.vitrinapos.platform.Platform
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

// "Esta computadora ya usaba una versión más nueva": alguien instaló un instalador viejo encima de la app. Los datos no
// se abren (ni se ponen al día ni se escribe nada) y se lleva a bajar la versión más nueva de la página.

/** Lo que hace la pantalla: buscar la versión nueva con el actualizador de la app, descargarla e instalarla. */
class NewerDataState(val platform: Platform, val problem: NewerDataException, private val scope: CoroutineScope) {
    /** Versión nueva encontrada para instalar desde aquí (null = no hay actualizador o no se encontró). */
    var update by mutableStateOf<AppUpdate?>(null)
    /** Progreso de la descarga (0..1); null cuando no se descarga. */
    var progress by mutableStateOf<Float?>(null)
    var message by mutableStateOf<String?>(null)
    /** Abre un enlace en el navegador (las pruebas ponen el suyo). */
    var opener: (String) -> Boolean = { platform.openUrl(it) }
    /** Computadora o celular (cambia el título). */
    var desktop: Boolean = platform.isDesktop

    /** Busca la versión más nueva con el actualizador (Windows, Mac y Android); sin internet no pasa nada. */
    fun look() {
        if (platform.updateExtension.isBlank() || System.getProperty("vitrina.noUpdates") != null) return
        scope.launch {
            update = runCatching { withContext(platform.io) { Updater.check(platform.updateExtension) } }.getOrNull()
        }
    }

    /** "Bajar la última versión": la página de descarga para este sistema. */
    fun download() {
        val url = Updater.downloadPage(platform.updateExtension)
        message = if (opener(url)) null else "No se pudo abrir el navegador. Entra a $url"
    }

    /** "Actualizar ahora": descarga e instala la versión nueva (como el actualizador de siempre). */
    fun install() {
        val u = update ?: return
        if (progress != null) return
        message = null
        progress = 0f
        scope.launch {
            val r = runCatching {
                val file = withContext(platform.io) { Updater.download(u, platform.updateDir) { p -> scope.launch { progress = p } } }
                platform.installUpdate(file)
            }
            progress = null
            r.onSuccess { message = it }.onFailure { message = it.message ?: "No se pudo descargar la actualización. Usa \"Bajar la última versión\"." }
        }
    }
}

/** La pantalla completa, con su tema (se muestra en lugar de la app: no hay datos abiertos). */
@Composable
fun NewerDataApp(platform: Platform, problem: NewerDataException, onExit: () -> Unit, state: NewerDataState? = null) {
    val systemFlow = remember(platform) { platform.systemDark() }
    val dark = systemFlow?.collectAsState()?.value ?: isSystemInDarkTheme()
    val scope = rememberCoroutineScope()
    val s = state ?: remember(problem) { NewerDataState(platform, problem, scope) }
    LaunchedEffect(s) { if (state == null) s.look() }
    VitrinaTheme(dark) { NewerDataScreen(s, onExit) }
}

@Composable
fun NewerDataScreen(s: NewerDataState, onExit: () -> Unit) {
    val ex = AppTheme.extra
    val p = s.problem
    val strong = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(ex.warnSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.History, null, tint = ex.warn, modifier = Modifier.size(30.dp))
                }
                Text(
                    if (s.desktop) "Esta computadora ya usaba una versión más nueva" else "Este celular ya usaba una versión más nueva",
                    fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, lineHeight = 28.sp,
                )
                Text(
                    buildAnnotatedString {
                        append("Los datos de este negocio los abrió ")
                        withStyle(strong) { append(p.newer?.let { "Vitrina POS $it" } ?: "una versión más nueva de Vitrina POS") }
                        append(". Esta es la ")
                        withStyle(strong) { append(p.running) }
                        append(", más vieja: para no dañar tus datos no se abren. Instala la versión más nueva.")
                    },
                    fontSize = 15.sp, lineHeight = 21.sp, color = ex.muted, textAlign = TextAlign.Center,
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.okSoft).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Shield, null, tint = ex.ok, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Tus datos están a salvo: no se borró ni se cambió nada. Con la versión más nueva todo aparece como estaba.",
                        color = ex.ok, fontSize = 13.sp, lineHeight = 18.sp,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Button(onClick = { s.download() }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text("Bajar la última versión", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                val u = s.update
                if (u != null) {
                    val prog = s.progress
                    OutlinedButton(
                        onClick = { s.install() }, enabled = prog == null, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, ex.line),
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                        Text(if (prog == null) "Actualizar ahora · ${u.version}" else "Descargando… ${(prog * 100).toInt()} %", fontWeight = FontWeight.SemiBold)
                    }
                    s.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                }
                s.message?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = ex.warn, textAlign = TextAlign.Center) }
                TextButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) { Text("Salir", fontWeight = FontWeight.SemiBold) }
                Text(
                    "Baja la app siempre de la página de Vitrina POS, no de un instalador guardado: así tienes la más nueva.",
                    fontSize = 12.sp, lineHeight = 16.sp, color = ex.muted, textAlign = TextAlign.Center,
                )
            }
        }
    }
}
