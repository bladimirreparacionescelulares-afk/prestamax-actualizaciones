@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NoPhotography
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.*
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.TimeClock
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.TouchLazyVerticalGrid

// ================= Modo ponchador (60): Configuración, la ficha, el carnet y "Revisar fotos" =================

object PonchadorScreensPreview {
    /** Para las capturas: el día de "Revisar fotos" y abrir el diálogo de anular. */
    var day: LocalDate? = null
    var voidDialog: Long? = null
    /** Para las capturas del celular: "Que no se pueda salir" como en Android (null = el equipo de verdad). */
    var android: Boolean? = null
}

private val PG = Color(0xFF11796A)
private val PB = Color(0xFF1E63C6)
private val PW = Color(0xFFB86E00)
private val PR = Color(0xFFC0392B)

@Composable
private fun Chip(text: String, fg: Color, bgc: Color, modifier: Modifier = Modifier) {
    Text(text, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(RoundedCornerShape(99.dp)).background(bgc).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun soft(c: Color, light: Long) = if (AppTheme.extra.isDark) c.copy(alpha = 0.22f) else Color(light)

@Composable
private fun toneFg(c: Color) = if (!AppTheme.extra.isDark) c else when (c) {
    PG -> Color(0xFF6FD8B9); PB -> Color(0xFF8DB6F5); PW -> Color(0xFFF2B649); PR -> Color(0xFFFF8D7A); else -> c
}

@Composable
private fun PunchSwitch(title: String, sub: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.5.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked, onChange, enabled = enabled)
    }
}

// ================= Configuración → Ponchador =================

@Composable
fun PonchadorSettingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val mine = Ponchador.stationName(s, app.repo.deviceId)
    var use by remember { mutableStateOf(true) }
    var pinOn by remember { mutableStateOf(s.punchPinOn) }
    var qrOn by remember { mutableStateOf(s.punchQrOn) }
    // Foto obligatoria: encendida de entrada al encender el ponchador.
    var photo by remember { mutableStateOf(if (mine == null) true else s.punchPhoto) }
    var name by remember { mutableStateOf(mine ?: "Entrada principal") }
    var showWorking by remember { mutableStateOf(s.kioskShowWorking) }
    var lockTask by remember { mutableStateOf(s.kioskLockTask) }
    var closePin by remember { mutableStateOf(s.kioskClosePin) }
    var ask by remember { mutableStateOf(false) }
    val authorizers = remember(app.repo.users.collectAsState().value) { app.repo.kioskAuthorizers() }
    val others = Ponchador.stations(s.ponchadores).filterKeys { it != app.repo.deviceId }.values.toList()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Ponchador", onBack = { app.back() })
        @Composable fun Basics() {
            AppCard {
                PunchSwitch("Usar este equipo como ponchador", "Solo sirve para marcar entrada y salida", use) { use = it }
            }
            AppCard {
                Text("Cómo ponchan", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 4.dp))
                PunchSwitch("PIN de ponchar (4 números)", checked = pinOn) { pinOn = it }
                PunchSwitch("Carnet con QR (por la cámara)", checked = qrOn) { qrOn = it }
                PunchSwitch("Foto obligatoria al ponchar", "Para ver quién ponchó de verdad: sin foto no se anota", photo) { photo = it }
                if (!pinOn && !qrOn) Text("Elige al menos una forma de ponchar.", color = AppTheme.extra.danger, fontSize = 12.5.sp)
            }
        }
        @Composable fun NameCard() {
            AppCard {
                Text("Nombre de este ponchador", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                TextInput(name, { name = it.take(40) }, "Nombre", Modifier.fillMaxWidth().padding(top = 6.dp), placeholder = "Entrada principal")
                PunchSwitch("Mostrar quién está trabajando", checked = showWorking) { showWorking = it }
            }
        }
        @Composable fun Footer() {
            if (others.isNotEmpty()) Text("Otros ponchadores del negocio: ${others.joinToString(", ")}", fontSize = 12.5.sp, color = AppTheme.extra.muted)
            Text("Para salir del modo ponchador hay que poner el PIN de alguien con permiso de Recursos Humanos. Sin internet sigue ponchando y lo envía después. " +
                "Las fotos se guardan ${Ponchador.PHOTO_DAYS} días y solo las ve Recursos Humanos.", fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 18.sp)
            if (authorizers.isEmpty()) Text("Para encender el ponchador hace falta un administrador (o alguien de Recursos Humanos) que entre con su PIN. Créalo en Usuarios.",
                fontSize = 13.sp, color = AppTheme.extra.danger)
            Button(
                onClick = { ask = true }, enabled = authorizers.isNotEmpty() && (pinOn || qrOn || !use) && (use || mine != null),
                modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
            ) { Text(if (use) "Encender el ponchador" else "Apagar el ponchador en este equipo", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            // En la computadora, a dos columnas (como la maqueta): lo de siempre a la izquierda y "Que no se pueda salir" a la derecha.
            if (maxWidth >= 1000.dp) Row(
                Modifier.widthIn(max = 1160.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { Basics(); NameCard() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    KioskLockCard(app, lockTask, closePin, { lockTask = it }, { closePin = it })
                    Footer()
                }
            }
            else Column(Modifier.widthIn(max = 560.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Basics()
                KioskLockCard(app, lockTask, closePin, { lockTask = it }, { closePin = it })
                NameCard()
                Footer()
            }
        }
    }
    if (ask) KioskPinDialog(
        if (use) "Encender el ponchador" else "Apagar el ponchador",
        "Pon el PIN de un administrador o de alguien con permiso de Recursos Humanos.",
        onDismiss = { ask = false },
    ) { who, pin ->
        ask = false
        scope.launch {
            runCatching {
                app.repo.setPonchador(use, name, pinOn, qrOn, photo, who, pin)
                app.repo.updateSettings { it.copy(kioskShowWorking = showWorking, kioskLockTask = lockTask, kioskClosePin = closePin) }
            }.onFailure { app.toast(it.message ?: "No se pudo"); return@launch }
            if (use) app.enterKiosk() else { app.toast("Este equipo ya no es ponchador"); app.back() }
        }
    }
}

/**
 * "Que no se pueda salir" (Configuración → Ponchador): fijar la app en Android y pedir el PIN para cerrar la ventana en la
 * computadora, con los consejos para que sea a prueba de todo (el PIN de bloqueo de la tableta y una cuenta de Windows
 * solo para el ponchador). Los dos vienen encendidos y son de este equipo (como el ponchador).
 */
@Composable
private fun KioskLockCard(app: AppState, lockTask: Boolean, closePin: Boolean, onLockTask: (Boolean) -> Unit, onClosePin: (Boolean) -> Unit) {
    val dark = AppTheme.extra.isDark
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Text("Que no se pueda salir", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Spacer(Modifier.width(8.dp))
            Chip("Nuevo", toneFg(PG), soft(PG, 0xFFE2F3EE))
        }
        PunchSwitch("Fijar la app en la pantalla", "Android: no deja ir a otras apps ni a la pantalla de inicio", lockTask, onChange = onLockTask)
        HorizontalDivider(color = AppTheme.extra.line, modifier = Modifier.padding(vertical = 4.dp))
        PunchSwitch("Pedir el PIN para cerrar", "Windows y Mac: Alt+F4 y la ✕ piden el PIN del administrador", closePin, onChange = onClosePin)
        val link = SpanStyle(color = toneFg(PG), fontWeight = FontWeight.ExtraBold)
        @Composable fun Tip(icon: String, bgc: Color, fg: Color, text: androidx.compose.ui.text.AnnotatedString, onLink: (() -> Unit)?, tag: String) {
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bgc)
                .then(if (onLink != null) Modifier.clickable(onClick = onLink) else Modifier).testTag(tag).padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(icon, fontSize = 15.sp, modifier = Modifier.padding(end = 10.dp))
                Text(text, color = fg, fontSize = 13.5.sp, lineHeight = 19.sp)
            }
        }
        val android = PonchadorScreensPreview.android ?: !app.platform.isDesktop
        val blue = @Composable {
            Tip("💡", if (dark) PB.copy(alpha = 0.16f) else Color(0xFFEEF5FF), if (dark) Color(0xFFD6E4FA) else Color(0xFF1F3550), androidx.compose.ui.text.buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("En Android, para que sea a prueba de todo: ") }
                append("ponle un PIN de bloqueo a la tableta y en sus Ajustes enciende ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("\"Pedir PIN para no fijar\"") }
                append(".")
                // El enlace solo en Android (en la computadora no hay ajustes de la tableta que abrir).
                if (android) { append(" "); withStyle(link) { append("Abrir los ajustes de la tableta ›") } }
            }, if (android) ({ if (!app.platform.openSecuritySettings()) app.toast("Ábrelos en Ajustes → Seguridad → Fijar apps") }) else null, "ponchador-consejo-android")
        }
        val amber = @Composable {
            Tip("⚠️", if (dark) PW.copy(alpha = 0.16f) else Color(0xFFFFF7E6), if (dark) Color(0xFFF5DDB0) else Color(0xFF5A3B00), androidx.compose.ui.text.buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("En Windows") }
                append(" el sistema no deja bloquear Ctrl+Alt+Supr ni la tecla de Windows. Lo más seguro: una ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("cuenta de Windows solo para el ponchador") }
                append(", sin permiso de administrador. ")
                withStyle(link) { append("Ver cómo en la guía ›") }
            }, { com.vitrinapos.ui.HelpLinks.open(app, "8.4") }, "ponchador-consejo-windows")
        }
        // Los dos consejos, primero el del equipo donde se está.
        if (android) { blue(); amber() } else { amber(); blue() }
    }
}

/** El PIN de quien maneja Recursos Humanos (o un administrador): devuelve quién es y el PIN (para que la nube lo revise). */
@Composable
internal fun KioskPinDialog(title: String, message: String, onDismiss: () -> Unit, onOk: (AppUser, String) -> Unit) {
    val app = LocalAppState.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val lock = remember { app.repo.kioskAdminLockout() }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message)
                TextInput(pin, { pin = it.filter(Char::isDigit).take(8); error = null }, "PIN", keyboard = KeyboardType.NumberPassword,
                    visual = androidx.compose.ui.text.input.PasswordVisualTransformation(), error = error)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = pin.length >= 4, onClick = {
                val t = Time.now()
                if (lock.pausedUntil(t) > 0) { error = "Demasiados intentos. Espera un minuto."; pin = ""; return@EnterTextButton }
                val u = app.repo.kioskAuthorizer(pin)
                if (u != null) { lock.ok(); onOk(u, pin) }
                else { val (until, left) = lock.fail(t); error = if (until > 0) "Demasiados intentos. Espera un minuto." else "PIN incorrecto. Quedan $left intentos."; pin = "" }
            }) { Text("Aceptar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= En la ficha: PIN de ponchar y carnet =================

/** La pestaña "Ponchado" de la ficha del empleado (funciona aunque no use el programa). */
@Composable
fun PunchSection(u: AppUser) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    val key = app.settings.punchKey
    val token = if (u.carnetVersion > 0 && key.isNotBlank()) Ponchador.qrToken(key, u.id, u.carnetVersion) else null
    AppCard {
        Text("Ponchado", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp)
        Text("Funciona aunque no use el programa", fontSize = 12.5.sp, color = AppTheme.extra.muted)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("PIN de ponchar", fontSize = 14.5.sp, modifier = Modifier.weight(1f))
            if (u.punchPin.isNotBlank()) Text("••••", fontWeight = FontWeight.Black, fontSize = 16.sp, letterSpacing = 4.sp)
            else Chip("Sin PIN", toneFg(PW), soft(PW, 0xFFFFF4DC))
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineAction(if (u.punchPin.isBlank()) "Ponerle PIN" else "Cambiar PIN", Modifier.weight(1f)) { dialog = "pin" }
            OutlineAction("Imprimir carnet", Modifier.weight(1f)) { if (u.carnetVersion > 0) dialog = "carnet" else scope.launch { printCarnet(app, u) } }
        }
    }
    Text("Su carnet", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, modifier = Modifier.padding(top = 2.dp))
    CarnetView(app, u, token, Modifier.widthIn(max = 340.dp).fillMaxWidth())
    WeekCard(app, u)
    Text("Si pierde el carnet, toca \"Imprimir carnet\" y el viejo deja de servir.", fontSize = 12.5.sp, color = AppTheme.extra.muted)
    when (dialog) {
        "pin" -> PunchPinDialog(u) { dialog = null }
        "carnet" -> com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Imprimir otro carnet") },
            text = { Text("El carnet que tiene ${Ponchador.firstName(u.name)} deja de servir en todos los ponchadores. ¿Seguimos?") },
            confirmButton = { TextButton(onClick = { dialog = null; scope.launch { printCarnet(app, u) } }) { Text("Imprimir carnet nuevo") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun OutlineAction(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(40.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .clickable(onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, softWrap = false)
    }
}

private suspend fun printCarnet(app: AppState, u: AppUser) {
    val token = runCatching { app.repo.printCarnet(u.id) }.getOrElse { app.toast(it.message ?: "No se pudo"); return }
    val f = runCatching { app.carnetPdf(u, token) }.getOrNull()
    if (f == null) app.toast("No se pudo hacer el carnet") else app.openPdf(f, "Carnet de ${u.name}")
}

@Composable
private fun PunchPinDialog(u: AppUser, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("PIN de ponchar de ${Ponchador.firstName(u.name)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("4 números, distinto del de cada compañero y del PIN para entrar al programa. Díselo a ${Ponchador.firstName(u.name)}: después solo se ve como ••••.",
                    fontSize = 13.5.sp)
                TextInput(pin, { pin = it.filter(Char::isDigit).take(4); error = null }, "PIN de ponchar", keyboard = KeyboardType.NumberPassword, error = error)
                TextButton(onClick = { pin = Ponchador.freePin(app.repo.users.value, u.id); error = null }) { Text("Que lo invente el programa") }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = pin.length == 4, onClick = {
                scope.launch {
                    runCatching { app.repo.setPunchPin(u.id, pin) }
                        .onSuccess { app.toast("Listo: el PIN de ponchar de ${Ponchador.firstName(u.name)} es $pin"); onDone() }
                        .onFailure { error = it.message ?: "No se pudo" }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}

/** El carnet (como sale en el PDF): verde, con el nombre, el cargo y el QR. */
@Composable
fun CarnetView(app: AppState, u: AppUser, token: String?, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(1.61f).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFF0E7C66), Color(0xFF0A4F43)))).padding(16.dp)) {
        Column(Modifier.fillMaxSize()) {
            Text(app.settings.businessName.ifBlank { "Mi negocio" }.uppercase(), color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp,
                letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val (fg, bgc) = carnetAvatar(u.id)
                if (u.photo.isNotBlank()) UserAvatar(u.name, u.photo, 58.dp)
                else Box(Modifier.size(58.dp).clip(CircleShape).background(bgc), contentAlignment = Alignment.Center) {
                    Text(Hr.initials(u.name), color = fg, fontWeight = FontWeight.Black, fontSize = 21.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.name, color = Color.White, fontWeight = FontWeight.Black, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (u.jobTitle.isNotBlank()) Text(u.jobTitle, color = Color.White.copy(alpha = 0.85f), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (token != null) "Muestra este carnet\nal ponchador" else "Toca \"Imprimir carnet\"\npara hacerle uno", color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.5.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
                Box(Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(6.dp), contentAlignment = Alignment.Center) {
                    if (token != null) QrCodeImage(token, Modifier.fillMaxSize())
                    else Text("Sin\ncarnet", color = Color(0xFF5F6B68), fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

private fun carnetAvatar(id: Long): Pair<Color, Color> = when ((id % 5).toInt()) {
    0 -> PB to Color(0xFFE6EFFC); 1 -> PR to Color(0xFFFDE8E6); 2 -> PG to Color(0xFFE2F3EE); 3 -> Color(0xFF7B1FA2) to Color(0xFFF3E5F5); else -> PW to Color(0xFFFFF4DC)
}

/** PDF del carnet, del tamaño de una tarjeta (85.6 × 54 mm), con el QR. */
suspend fun AppState.carnetPdf(u: AppUser, token: String): java.io.File {
    val s = settingsNow
    val w = 243f
    val h = 153f
    return withContext(platform.io) {
        val f = java.io.File(repo.docsDir, com.vitrinapos.ui.components.safeFileName("Carnet ${u.name}") + ".pdf")
        platform.writePdf(f, w, h) { c ->
            c.rect(0f, 0f, w, h, 0xFF0E7C66)
            c.text(12f, 20f, s.businessName.uppercase().take(34), 7.5f, bold = true, color = 0xFFDDEEE8)
            val ini = Hr.initials(u.name)
            c.rect(12f, 32f, 38f, 38f, 0xFFFFF4DC, 19f)
            c.text(31f, 56f, ini, 13f, bold = true, color = 0xFFB86E00, align = PdfCanvas.TextAlign.Center)
            c.text(58f, 48f, u.name.take(24), 12.5f, bold = true, color = 0xFFFFFFFF)
            if (u.jobTitle.isNotBlank()) c.text(58f, 61f, u.jobTitle.take(30), 8f, color = 0xFFDDEEE8)
            c.text(12f, 128f, "Muestra este carnet", 7f, color = 0xFFDDEEE8)
            c.text(12f, 138f, "al ponchador", 7f, color = 0xFFDDEEE8)
            val q = 64f
            val qx = w - 12f - q
            val qy = h - 12f - q
            c.rect(qx, qy, q, q, 0xFFFFFFFF, 5f)
            val mx = com.vitrinapos.ui.components.QrCodes.matrix(token)
            val cell = (q - 8f) / mx.width
            for (yy in 0 until mx.height) for (xx in 0 until mx.width) if (mx[xx, yy]) c.rect(qx + 4f + xx * cell, qy + 4f + yy * cell, cell + 0.15f, cell + 0.15f, 0xFF111111)
        }
        f
    }
}

/** Esta semana: cada día con la entrada, la salida y las horas (o la tardanza). */
@Composable
private fun WeekCard(app: AppState, u: AppUser) {
    val today = Time.local(Time.now()).date
    val monday = today.plus(DatePeriod(days = -(today.dayOfWeek.ordinal)))
    val entries by remember(u.id, monday) { app.repo.clockFlow(Time.startOfDay(monday), Time.startOfDay(today.plus(DatePeriod(days = 1)))) }.collectAsState(emptyList())
    val days = Attendance.days(entries.filter { it.userId == u.id }, WorkSchedule.parse(u.schedule), monday, today, Time.now()).filter { it.first != null }
    val wd = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
    fun hm(ms: Long) = Time.time(ms).substringBefore(' ')
    AppCard {
        Text("Esta semana", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
        if (days.isEmpty()) Text("Todavía no ha ponchado esta semana.", fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 6.dp))
        days.forEach { d ->
            Row(Modifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${wd[d.date.dayOfWeek.ordinal]} ${d.first?.let(::hm)} – ${d.last?.let(::hm) ?: "…"}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (d.last == null && d.date == today) Text("trabajando", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = toneFg(PG))
                else if (d.late > 0) Text("${Ponchador.hoursText(d.late)} tarde", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = toneFg(PW))
                else Text(Attendance.hours(d.worked), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

// ================= Recursos Humanos → Asistencia → Revisar fotos =================

/** La foto de una marca (o de un documento): si no está en este equipo, se pide a la nube o al principal. */
@Composable
private fun rememberHrImage(name: String, maxSide: Int = 480): ImageBitmap? {
    val app = LocalAppState.current
    return produceState<ImageBitmap?>(null, name) {
        if (name.isBlank()) return@produceState
        value = runCatching {
            val f = app.repo.hrFile(name) ?: return@runCatching null
            withContext(app.platform.io) { app.platform.decodeImage(f, maxSide) }
        }.getOrNull()
    }.value
}

@Composable
fun PunchPhotosScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val users by app.repo.users.collectAsState()
    var day by remember { mutableStateOf(PonchadorScreensPreview.day ?: Time.local(Time.now()).date) }
    var who by remember { mutableStateOf<Long?>(null) }
    var voiding by remember { mutableStateOf<TimeClock?>(null) }
    val from = Time.startOfDay(day)
    val to = Time.startOfDay(day.plus(DatePeriod(days = 1)))
    val all by remember(from) { app.repo.reviewPunchesFlow(from, to) }.collectAsState(emptyList())
    val list = all.filter { who == null || it.userId == who }
    LaunchedEffect(all) { PonchadorScreensPreview.voidDialog?.let { id -> all.firstOrNull { it.id == id }?.let { voiding = it; PonchadorScreensPreview.voidDialog = null } } }
    val today = Time.local(Time.now()).date
    val dayLabel = when (day) { today -> "Hoy"; today.plus(DatePeriod(days = -1)) -> "Ayer"; else -> Time.weekday(from).replaceFirstChar { it.uppercase() } + " " + Time.shortDate(from) }
    val people = users.filter { u -> all.any { it.userId == u.id } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(if (day == today) "Revisar fotos de hoy" else "Revisar fotos", subtitle = "Asistencia · ${Time.longDate(from)}", onBack = { app.back() })
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DayPill("‹") { day = day.plus(DatePeriod(days = -1)) }
                DayPill(dayLabel, selected = true) {}
                DayPill("›", enabled = day < today) { if (day < today) day = day.plus(DatePeriod(days = 1)) }
                if (day != today) DayPill("Hoy") { day = today }
                Spacer(Modifier.width(6.dp))
                var open by remember { mutableStateOf(false) }
                Box {
                    DayPill((users.firstOrNull { it.id == who }?.name ?: "Todos los empleados") + "  ▾") { open = true }
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem(text = { Text("Todos los empleados") }, onClick = { who = null; open = false })
                        people.forEach { u -> DropdownMenuItem(text = { Text(u.name) }, onClick = { who = u.id; open = false }) }
                    }
                }
            }
            val noPhoto = list.count { it.photo.isBlank() && it.voided == 0L }
            val voided = list.count { it.voided == 1L }
            Text(listOfNotNull("${list.size} marca${if (list.size == 1) "" else "s"}", "$noPhoto sin foto".takeIf { noPhoto > 0 }, "$voided anulada${if (voided == 1) "" else "s"}".takeIf { voided > 0 })
                .joinToString(" · "), fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
            if (list.isEmpty()) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Text("No hay marcas ${if (day == today) "hoy" else "ese día"}${if (who != null) " de esa persona" else ""}.", color = AppTheme.extra.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
            } else TouchLazyVerticalGrid(
                GridCells.Adaptive(if (wide) 214.dp else 168.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it.id }) { t ->
                    PunchCard(app, t, users.firstOrNull { it.id == t.userId }, onVoid = { voiding = t }, onUndo = {
                        scope.launch { runCatching { app.repo.undoVoidPunch(t.id) }.onSuccess { app.toast("La marca vuelve a contar") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("Compara la foto de cada marca con la de su ficha. Si no es la persona, anúlala: no cuenta para las horas ni la nómina (se puede deshacer). " +
                        "Las fotos se borran solas a los ${Ponchador.PHOTO_DAYS} días.", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
    voiding?.let { t -> VoidPunchDialog(t) { voiding = null } }
}

@Composable
private fun DayPill(text: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(99.dp)).background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .border(1.5.dp, if (selected) MaterialTheme.colorScheme.primary else AppTheme.extra.line, RoundedCornerShape(99.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp).alpha(if (enabled) 1f else 0.4f),
    ) { Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun PunchCard(app: AppState, t: TimeClock, u: AppUser?, onVoid: () -> Unit, onUndo: () -> Unit) {
    val voided = t.voided == 1L
    val entry = Ponchador.isEntry(t.kind)
    val photo = rememberHrImage(t.photo)
    val expired = t.photo.isBlank() && t.method.isNotBlank() && t.method != Ponchador.ADMIN && Time.now() - t.at > Ponchador.PHOTO_DAYS * 86_400_000L
    AppCard(padding = PaddingValues(0.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(if (AppTheme.extra.isDark) Color(0xFF1B2422) else Color(0xFFEEF1F0)).alpha(if (voided) 0.45f else 1f)) {
            if (photo != null) Image(photo, "Foto de la marca", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Column(Modifier.align(Alignment.TopCenter).padding(top = 34.dp, start = 12.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.NoPhotography, null, tint = AppTheme.extra.muted, modifier = Modifier.size(36.dp))
                Text(when {
                    t.photo.isNotBlank() -> "Cargando la foto…"
                    t.method == Ponchador.ADMIN -> "Sin foto"
                    t.method.isBlank() -> "Marcó en el programa"
                    expired -> "Foto borrada (más de ${Ponchador.PHOTO_DAYS} días)"
                    else -> "Sin foto (no se pedía)"
                }, fontSize = 12.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            }
            // La foto de su ficha, para comparar.
            Column(Modifier.align(Alignment.BottomStart).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.clip(CircleShape).border(2.5.dp, Color.White, CircleShape)) { UserAvatar(u?.name ?: t.userName, u?.photo, 44.dp) }
                Text("Ficha", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(99.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 1.dp))
            }
            Chip(if (entry) "Entrada" else "Salida", Color.White, if (entry) PG else PB, Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(u?.name ?: t.userName, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Time.time(t.at), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(t.station.ifBlank { if (t.method.isBlank()) "En el programa" else "Ponchador" }, fontSize = 12.sp, color = AppTheme.extra.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    voided -> Chip("Anulada", toneFg(PR), soft(PR, 0xFFFDE8E6))
                    t.method == Ponchador.ADMIN -> Chip("⚠ Sin foto", toneFg(PW), soft(PW, 0xFFFFF4DC))
                    t.method == Ponchador.QR -> Chip("Carnet", toneFg(PB), soft(PB, 0xFFE6EFFC))
                    t.method == Ponchador.PIN -> Chip("PIN", AppTheme.extra.muted, if (AppTheme.extra.isDark) Color(0xFF2C3130) else Color(0xFFEEF1F0))
                    expired -> {}
                    else -> Chip("⚠ Sin foto", toneFg(PW), soft(PW, 0xFFFFF4DC))
                }
            }
            if (voided && t.voidReason.isNotBlank()) Text("${t.voidReason} (${Ponchador.firstName(t.voidedBy)})", fontSize = 12.sp, color = toneFg(PR), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            if (!voided && t.method == Ponchador.ADMIN) Text("Lo permitió ${t.allowedBy}", fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            if (app.hrStaff()) {
                if (voided) { if (t.voidReason.isNotBlank()) Text("Deshacer", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onUndo).padding(vertical = 4.dp)) }
                else Text("Anular esta marca", color = toneFg(PR), fontWeight = FontWeight.ExtraBold, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onVoid).padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun VoidPunchDialog(t: TimeClock, onDone: () -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Anular esta marca") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${t.userName} · ${if (Ponchador.isEntry(t.kind)) "entrada" else "salida"} de las ${Time.time(t.at)}\nNo contará para las horas ni la nómina. Queda anotado quién la anuló y se puede deshacer.",
                    fontSize = 13.5.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("La foto es de otra persona", "No se ve la cara", "Marcó por error").forEach { r -> DayPill(r, selected = reason == r) { reason = r; error = null } }
                }
                TextInput(reason, { reason = it.take(160); error = null }, "Motivo", error = error)
            }
        },
        confirmButton = {
            TextButton(enabled = reason.trim().length >= 3, onClick = {
                scope.launch {
                    runCatching { app.repo.voidPunch(t.id, reason) }
                        .onSuccess { app.toast("Marca anulada (puedes deshacerlo)"); onDone() }
                        .onFailure { error = it.message ?: "No se pudo" }
                }
            }) { Text("Anular", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancelar") } },
    )
}
