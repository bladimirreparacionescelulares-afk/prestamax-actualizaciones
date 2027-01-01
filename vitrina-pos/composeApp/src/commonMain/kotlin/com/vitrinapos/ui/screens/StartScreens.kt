package com.vitrinapos.ui.screens

import com.vitrinapos.data.WorkSchedule

import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.SampleData
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/** Primera vez que se abre la app: datos básicos del negocio. */
@Composable
fun WelcomeScreen(onConnect: () -> Unit = {}, onCloud: (CloudMode) -> Unit = {}) = OnboardingScreen(onConnect, onCloud)

/** Pantalla de PIN cuando está activado. */
@Composable
fun LockScreen(pin: String, onUnlock: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val app = LocalAppState.current
    fun press(d: String) {
        if (entered.length >= 8) return
        entered += d
        error = false
        if (entered.length == pin.length) {
            if (entered == pin) onUnlock() else { error = true; entered = "" }
        }
    }
    EntryFrame { Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(app.settings.businessName, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(if (error) "PIN incorrecto, intenta de nuevo" else "Escribe tu PIN", color = if (error) MaterialTheme.colorScheme.error else AppTheme.extra.muted)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(pin.length) { i ->
                Box(Modifier.size(16.dp).clip(CircleShape).background(if (i < entered.length) MaterialTheme.colorScheme.primary else AppTheme.extra.line))
            }
        }
        Spacer(Modifier.height(28.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "<")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            keys.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { k ->
                        Box(
                            Modifier.size(76.dp).clip(CircleShape)
                                .background(if (k.isEmpty()) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer)
                                .clickable(enabled = k.isNotEmpty()) { if (k == "<") entered = entered.dropLast(1) else press(k) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (k == "<") Icon(Icons.AutoMirrored.Rounded.Backspace, "Borrar")
                            else Text(k, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
    }
}

/** Entrada con usuario y PIN cuando hay usuarios configurados. */
@Composable
fun LoginScreen(users: List<com.vitrinapos.db.AppUser>) {
    val app = LocalAppState.current
    // Al cerrar sesión siempre se elige quién entra; solo el bloqueo por inactividad vuelve directo al mismo usuario.
    var selected by remember { mutableStateOf(users.firstOrNull { it.id == app.lockedUserId }) }
    var lastPin by remember { mutableStateOf("") }
    // Ponchar (Empleados): quién y qué marca; el resultado se le muestra antes de volver a la lista.
    var punching by remember { mutableStateOf(EmployeesPreview.punch) }
    var punch by remember { mutableStateOf<Pair<com.vitrinapos.db.AppUser, String>?>(null) }
    var punchResult by remember { mutableStateOf<String?>(null) }
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val chosen = selected
    val punchNow = punch
    if (chosen == null && punchNow != null) {
        val (pu, kind) = punchNow
        PinPad(
            title = pu.name, photo = pu.photo, subtitle = com.vitrinapos.data.Attendance.label(kind) + " · escribe tu PIN",
            check = { pin, final -> app.repo.pinAttempt(pu, pin, final).also { if (it is com.vitrinapos.data.Repository.PinResult.Ok) lastPin = pin } },
            onSuccess = {
                punch = null
                val pin = lastPin
                lastPin = ""
                scope.launch { punchResult = runCatching { app.punch(pu, kind, pin) }.getOrElse { it.message ?: "No se pudo ponchar" } }
            },
            onBack = { punch = null },
        )
    } else if (chosen == null) EntryFrame {
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // En la nube: negocio y cuenta de este equipo.
            AccountBar()
            Spacer(Modifier.height(8.dp))
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Storefront, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            }
            Text("¿Quién va a usar la app?", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                (if (app.graph.cloud == null) app.settings.businessName + " · " else "") + "Cada persona entra con su PIN.",
                color = AppTheme.extra.muted, textAlign = TextAlign.Center,
            )
            if (showsPunch(users)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(false to "Entrar a la app", true to "⏱ Ponchar").forEach { (p, label) ->
                    val on = punching == p
                    Box(
                        Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.5.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(99.dp))
                            .clickable { punching = p }.padding(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text(label, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                }
            }
            if (punching && showsPunch(users)) Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val member = app.graph.memberUserId
                PunchList(users.filter { com.vitrinapos.data.Hr.canEnter(it) && WorkSchedule.parse(it.schedule).isSet && app.repo.worksAt(it) && (member == null || it.id == member) }) { u, k -> punch = u to k }
            } else Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Solo los usuarios de la sucursal de este equipo (los administradores, en todas).
                // En el celular propio de un empleado solo sale él.
                val member = app.graph.memberUserId
                users.filter { app.repo.worksAt(it) && (member == null || it.id == member) }.forEach { u ->
                    AppCard(Modifier.fillMaxWidth(), onClick = { selected = u }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.vitrinapos.ui.components.UserAvatar(u.name, u.photo, 46.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(u.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                Text(com.vitrinapos.data.Roles.label(u.role), color = AppTheme.extra.muted, fontSize = 13.sp)
                            }
                            Icon(Icons.Rounded.Lock, null, tint = AppTheme.extra.muted)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // Salir por completo de la cuenta del negocio (para entrar con otra o a otro negocio).
            SwitchBusinessButton(Modifier.widthIn(max = 460.dp).fillMaxWidth(), outlined = false)
            CloseAccountButton(Modifier.widthIn(max = 460.dp).fillMaxWidth(), outlined = false)
            // Equipo que trabaja solo (2.6): puede pasar a usar los datos de un negocio de la nube.
            if (!app.graph.inCloud && app.repo.role != com.vitrinapos.data.NetRole.CLIENT) {
                Column(Modifier.widthIn(max = 460.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.cloudEntry = CloudMode.LOGIN }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                        Icon(androidx.compose.material.icons.Icons.Rounded.Cloud, null); Spacer(Modifier.width(8.dp)); Text("Entrar con la cuenta de un negocio")
                    }
                    Text("Este equipo trabaja solo. Con la cuenta, usa los datos de un negocio en la nube.", fontSize = 12.sp,
                        color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                }
            }
        }
    } else {
        PinPad(
            title = chosen.name,
            photo = chosen.photo,
            subtitle = if (app.lockedUserId == chosen.id) "Se bloqueó por inactividad. Escribe tu PIN" else "Escribe tu PIN",
            check = { pin, final -> app.repo.pinAttempt(chosen, pin, final).also { if (it is com.vitrinapos.data.Repository.PinResult.Ok) lastPin = pin } },
            onSuccess = {
                // Si entra otra persona, no se queda con el carrito de la anterior.
                if (app.lockedUserId != null && app.lockedUserId != chosen.id) app.clearCart()
                app.lockedUserId = null
                app.lastActivity = com.vitrinapos.data.Time.now()
                app.repo.currentUser.value = chosen
                // En la nube, el mismo PIN abre la sesión del usuario en el servidor.
                app.graph.cloud?.userEntered(chosen.id, lastPin)
                // Conectado a un principal, abre su sesión allí (lo privado de Recursos Humanos llega según ella).
                app.graph.client?.userEntered(chosen.id, lastPin)
                // Ponchar obligatorio: al entrar con su PIN se le poncha la entrada (si no la tiene).
                if (chosen.clockRequired == 1L && com.vitrinapos.data.Attendance.IN in com.vitrinapos.data.Attendance.nextKinds(app.repo.lastClock(chosen.id), com.vitrinapos.data.Time.now()))
                    lastPin.let { pin -> scope.launch { runCatching { app.toast(app.punch(chosen, com.vitrinapos.data.Attendance.IN, pin)) } } }
            },
            onBack = { selected = null; app.lockedUserId = null },
        )
    }
    punchResult?.let { msg ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { punchResult = null },
            title = { Text("Ponchado") },
            text = { Text(msg, fontSize = 16.sp) },
            confirmButton = { com.vitrinapos.ui.components.EnterButton(onClick = { punchResult = null }, shape = RoundedCornerShape(12.dp)) { Text("Listo") } },
        )
        // Se cierra solo para el siguiente empleado.
        androidx.compose.runtime.LaunchedEffect(msg) { kotlinx.coroutines.delay(6_000); punchResult = null }
    }
}

/** Teclado de PIN: comprueba a partir de 4 números y entra en cuanto coincide (hasta 8). */
@Composable
fun PinPad(
    title: String, subtitle: String, check: (String, Boolean) -> com.vitrinapos.data.Repository.PinResult,
    onSuccess: () -> Unit, onBack: (() -> Unit)? = null, photo: String? = null,
) {
    // Mientras se escribe el PIN, la pantalla no sale en capturas ni grabaciones (seguridad, fase 2).
    com.vitrinapos.platform.SecureWindow()
    var entered by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var lockedUntil by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(com.vitrinapos.data.Time.now()) }
    androidx.compose.runtime.LaunchedEffect(lockedUntil) {
        while (lockedUntil > com.vitrinapos.data.Time.now()) { now = com.vitrinapos.data.Time.now(); kotlinx.coroutines.delay(1000) }
        now = com.vitrinapos.data.Time.now()
    }
    val locked = lockedUntil > now
    fun handle(r: com.vitrinapos.data.Repository.PinResult, final: Boolean) {
        when (r) {
            is com.vitrinapos.data.Repository.PinResult.Ok -> onSuccess()
            is com.vitrinapos.data.Repository.PinResult.Locked -> { lockedUntil = r.until; entered = ""; error = null }
            is com.vitrinapos.data.Repository.PinResult.Wrong -> if (final) {
                entered = ""
                error = "PIN incorrecto. " + (if (r.attemptsLeft == 1) "Queda 1 intento" else "Quedan ${r.attemptsLeft} intentos") + " antes de bloquearse."
            }
        }
    }
    // Se prueba desde el 4.º número (sin contar como fallo); al llegar a 8 o al tocar ✓ cuenta como intento.
    fun press(d: String) {
        if (entered.length >= 8 || locked) return
        entered += d
        error = null
        if (entered.length >= 4) {
            val r = check(entered, entered.length == 8)
            if (r !is com.vitrinapos.data.Repository.PinResult.Wrong || entered.length == 8) handle(r, entered.length == 8)
        }
    }
    fun submit() { if (entered.length >= 4 && !locked) handle(check(entered, true), true) }
    // También con el teclado de la computadora: números (arriba o del teclado numérico), Borrar y Enter.
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    EntryFrame { Column(
        Modifier.fillMaxSize().focusRequester(focus).focusable().onKeyEvent { e ->
            if (e.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onKeyEvent false
            val c = e.utf16CodePoint.toChar()
            when {
                c in '0'..'9' -> { press(c.toString()); true }
                e.key == androidx.compose.ui.input.key.Key.Backspace || e.key == androidx.compose.ui.input.key.Key.Delete -> { entered = entered.dropLast(1); true }
                e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter -> { submit(); true }
                else -> false
            }
        }.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        com.vitrinapos.ui.components.UserAvatar(title, photo, 72.dp, solid = true)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                locked -> "Bloqueado por seguridad. Intenta en " + ((lockedUntil - now + 999) / 1000).let { if (it >= 60) "${(it + 59) / 60} min" else "$it s" }
                error != null -> error!!
                else -> subtitle
            },
            color = if (locked || error != null) MaterialTheme.colorScheme.error else AppTheme.extra.muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(maxOf(4, entered.length)) { i ->
                Box(Modifier.size(14.dp).clip(CircleShape).background(if (i < entered.length) MaterialTheme.colorScheme.primary else AppTheme.extra.line))
            }
        }
        Spacer(Modifier.height(26.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "ok", "0", "<")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            keys.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { k ->
                        Box(
                            Modifier.size(74.dp).clip(CircleShape)
                                .background(if (k == "ok") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                                .clickable(enabled = !locked) { when (k) { "<" -> entered = entered.dropLast(1); "ok" -> submit(); else -> press(k) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (k == "<") Icon(Icons.AutoMirrored.Rounded.Backspace, "Borrar")
                            else if (k == "ok") Icon(Icons.Rounded.Check, "Entrar", tint = Color.White)
                            else Text(k, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        if (onBack != null) {
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onBack) { Text("Cambiar de usuario") }
        }
    } }
}
