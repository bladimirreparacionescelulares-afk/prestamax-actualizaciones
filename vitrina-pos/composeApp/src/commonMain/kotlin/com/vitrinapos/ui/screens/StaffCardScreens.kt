package com.vitrinapos.ui.screens

import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AuthAction
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.StaffCards
import com.vitrinapos.data.Time
import com.vitrinapos.data.authLogsFlow
import com.vitrinapos.data.checkStaffCard
import com.vitrinapos.data.ensureStaffCardSeed
import com.vitrinapos.data.lastCardUse
import com.vitrinapos.data.logAuthorization
import com.vitrinapos.data.newStaffCards
import com.vitrinapos.data.rotateStaffCardKey
import com.vitrinapos.data.setStaffCard
import com.vitrinapos.data.setStaffCards
import com.vitrinapos.data.voidStaffCard
import com.vitrinapos.db.AppUser
import com.vitrinapos.platform.rememberBarcodeScanner
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.BarcodeImage
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ================= Carnet de permisos (87) =================
// La ventana que pide permiso (carnet, Mi carnet o PIN), Configuración → Carnet de permisos, la parte del carnet en la ficha
// del usuario, Mi carnet, Reportes → Autorizaciones y el PDF del carnet. Las reglas están en core (StaffCards).

/** Para las capturas y las pruebas. */
object StaffCardPreview {
    /** La hora de Mi carnet (para que la captura no cambie). */
    var now: Long? = null
    /** Abre la ventana ya en el paso "carnet y PIN" con este usuario. */
    var pinStepUser: Long? = null
    /** Abre "Anular una venta de otro día" al entrar a la venta. */
    var voidAsk = false
}

/** El verde del carnet (la banda de la maqueta). */
private val CARD_GREEN = Color(0xFF0E7C66)
private val CARD_GREEN_DARK = Color(0xFF0B5E4E)

@Composable
private fun blueChip(): Pair<Color, Color> = if (AppTheme.extra.isDark) Color(0xFF8DB8F2) to Color(0xFF1B2A3D) else Color(0xFF1E4FA8) to Color(0xFFE6EEFB)

/** Un borde punteado redondeado (la zona "Pasa el carnet por el lector"). */
private fun Modifier.dashed(color: Color, radius: Float = 14f) = drawBehind {
    val r = radius * density
    drawRoundRect(color, cornerRadius = CornerRadius(r, r), style = Stroke(width = 1.6f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f * density, 5f * density))))
}

// ---------------- La ventana que pide permiso ----------------

/**
 * La ventana "Tú no tienes este permiso": el encargado pasa su carnet por el lector (o lo muestra a la cámara del celular, o
 * muestra Mi carnet), o escribe su PIN como siempre. Las acciones delicadas piden después el PIN del dueño del carnet. Cada
 * autorización queda anotada (Reportes → Autorizaciones). Lo que lee el lector mientras está abierta es solo de aquí: nunca
 * llega al buscador ni entra al programa.
 *
 * [detail]: lo que se autoriza ("Venta #0128"), para lo anotado. [onAuthorized] recibe el nombre de quien autorizó.
 * [tag]: las etiquetas de la ventana, del campo ("-campo") y del botón ("-aceptar") para las pruebas.
 */
@Composable
fun PermissionAuthSheet(
    app: AppState, title: String, message: String, action: AuthAction, detail: String, onDismiss: () -> Unit, onAuthorized: (String) -> Unit,
    tag: String = "auth-pin", plainMessage: String = message,
) {
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val cards = StaffCards.canCheckHere(s)
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var cardError by remember { mutableStateOf<String?>(null) }
    var step by remember {
        mutableStateOf(StaffCardPreview.pinStepUser?.let { id -> app.repo.users.value.firstOrNull { it.id == id } }?.let { StaffCards.Check.Ok(it, StaffCards.CARD, it.staffCardNo) })
    }
    var busy by remember { mutableStateOf(false) }
    val admin = action.perm == null
    fun finish(user: AppUser?, name: String, method: String, withPin: Boolean, cardNo: Long) {
        val who = name.ifBlank { if (admin) "Administrador" else "Encargado" }
        app.toast("Autorizado por $who" + if (method != StaffCards.PIN) " (${StaffCards.methodLabel(method).lowercase()})" else "")
        app.scope.launch { runCatching { app.repo.logAuthorization(action, detail, user, who, method, withPin, cardNo) } }
        onAuthorized(who)
    }
    fun onCard(code: String) {
        pin = ""; error = null
        when (val c = app.repo.checkStaffCard(code, action)) {
            is StaffCards.Check.Bad -> { cardError = c.message; app.platform.scanFeedback(false) }
            is StaffCards.Check.Ok -> {
                app.platform.scanFeedback(true); cardError = null
                if (StaffCards.needsPin(app.settingsNow, action)) step = c else finish(c.user, c.user.name, c.method, false, c.cardNo)
            }
        }
    }
    val handle by rememberUpdatedState(::onCard)
    // El lector de códigos: lo que tiene forma de carnet es de esta ventana (aunque el cursor esté en el PIN).
    if (cards) DisposableEffect(Unit) {
        val stop = com.vitrinapos.ui.ScanWedge.listen { code -> if (StaffCards.looksLike(code)) { handle(code); true } else false }
        onDispose { stop() }
    }
    val camera = rememberBarcodeScanner { code -> if (StaffCards.looksLike(code)) handle(code) else { cardError = "Eso no es un carnet de permisos"; app.platform.scanFeedback(false) } }
    MayorSheet(onDismiss, tag) { _ ->
        val st = step
        if (st != null) {
            // Acción delicada: el carnet ya se leyó; falta el PIN de su dueño.
            val first = Ponchador.firstName(st.user.name)
            Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 25.sp)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = ex.ok, fontWeight = FontWeight.Bold)) { append("✓ ") }
                append(if (st.method == StaffCards.PHONE) "Mi carnet de " else "Carnet de ")
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(st.user.name) }
                append(" leído.")
            }, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.testTag("auth-carnet-leido"))
            Text("Esta acción pide también el PIN de $first.", fontSize = 14.sp, color = ex.muted, lineHeight = 19.sp)
            TextInput(pin, { pin = it.filter(Char::isDigit).take(8); error = null }, "PIN de $first", Modifier.fillMaxWidth().testTag("$tag-campo"),
                keyboard = KeyboardType.NumberPassword, visual = PasswordVisualTransformation(), error = error)
            AuthButtons(onDismiss, "Autorizar", pin.length >= 4 && !busy, "$tag-aceptar") {
                busy = true
                when (val r = app.repo.pinAttempt(st.user, pin, final = true)) {
                    is Repository.PinResult.Ok -> finish(st.user, st.user.name, st.method, true, st.cardNo)
                    is Repository.PinResult.Locked -> { error = "Demasiados intentos. Espera unos minutos."; pin = "" }
                    is Repository.PinResult.Wrong -> { error = "PIN incorrecto. Quedan ${r.attemptsLeft} intentos."; pin = "" }
                }
                busy = false
            }
            return@MayorSheet
        }
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 25.sp)
        Text(if (cards) message else plainMessage, fontSize = 14.sp, color = ex.muted, lineHeight = 19.sp)
        if (cards) {
            val primary = MaterialTheme.colorScheme.primary
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(primary.copy(alpha = if (ex.isDark) 0.12f else 0.05f)).dashed(primary)
                .then(if (camera != null) Modifier.clickable { camera() } else Modifier).padding(horizontal = 16.dp, vertical = 14.dp).testTag("auth-carnet-zona"),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("🪪", fontSize = 26.sp)
                Text("Pasa el carnet por el lector", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = primary, textAlign = TextAlign.Center)
                Text("o muéstralo a la cámara · también sirve \"Mi carnet\" del celular", fontSize = 13.sp, color = ex.muted, textAlign = TextAlign.Center, lineHeight = 17.sp)
                if (camera != null) OutlinedButton(onClick = { camera() }, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 6.dp).testTag("auth-camara")) {
                    Text("📷 Mostrarlo a la cámara", fontWeight = FontWeight.Bold)
                }
            }
            cardError?.let { Text(it, color = ex.danger, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().testTag("auth-carnet-error")) }
            Text("— o escribe el PIN del ${if (admin) "administrador" else "encargado"} —", fontSize = 12.5.sp, color = ex.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        TextInput(pin, { pin = it.filter(Char::isDigit).take(8); error = null }, if (admin) "PIN del administrador" else "PIN del encargado", Modifier.fillMaxWidth().testTag("$tag-campo"),
            keyboard = KeyboardType.NumberPassword, visual = PasswordVisualTransformation(), error = error)
        AuthButtons(onDismiss, "Aceptar", pin.length >= 4 && !busy, "$tag-aceptar") {
            busy = true
            scope.launch {
                val (r, name) = if (admin) app.repo.authorizeAdminAnywhere(pin) else app.repo.authorizeFor(pin, action.perm!!)
                when (r) {
                    is Repository.PinResult.Ok -> finish(app.repo.users.value.firstOrNull { it.name == name }, name ?: "", StaffCards.PIN, false, 0)
                    is Repository.PinResult.Locked -> { error = "Demasiados intentos. Espera unos minutos."; pin = "" }
                    is Repository.PinResult.Wrong -> { error = "PIN incorrecto. Quedan ${r.attemptsLeft} intentos."; pin = "" }
                }
                busy = false
            }
        }
    }
}

@Composable
private fun AuthButtons(onDismiss: () -> Unit, ok: String, enabled: Boolean, tag: String, onOk: () -> Unit) {
    com.vitrinapos.ui.components.RegisterEnter(enabled, onOk)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
        OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) }
        Button(onClick = onOk, enabled = enabled, modifier = Modifier.weight(1f).height(48.dp).testTag(tag), shape = RoundedCornerShape(12.dp)) {
            Text(ok, fontWeight = FontWeight.Bold)
        }
    }
}

// ---------------- Configuración → Carnet de permisos ----------------

@Composable
fun StaffCardSettingsScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val start = remember { app.settingsNow }
    var on by remember { mutableStateOf(start.staffCardOn) }
    var checked by remember { mutableStateOf(StaffCards.pinActions(start)) }
    var busy by remember { mutableStateOf(false) }
    var printAll by remember { mutableStateOf(false) }
    var rotate by remember { mutableStateOf(false) }
    val users by app.repo.users.collectAsState()
    // Se compara con lo guardado ahora (no con cómo estaba al abrir): después de Guardar ya no pregunta "Salir sin guardar".
    val saved = app.settings
    val dirty = on != saved.staffCardOn || checked != StaffCards.pinActions(saved)
    com.vitrinapos.ui.components.TrackUnsaved(dirty)
    fun save(after: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.setStaffCards(on, checked) }
                .onSuccess { if (after == null) app.toast(if (on) "Carnets de permisos guardados" else "Carnets de permisos apagados"); after?.invoke() }
                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
            busy = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Carnet de permisos", subtitle = "Configuración · Seguridad", onBack = { app.back() }) {
            Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.padding(end = 8.dp).testTag("carnets-guardar"),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                com.vitrinapos.ui.components.SavingLabel("Guardar", busy)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 1000.dp
            val settings: @Composable (Modifier) -> Unit = { mod ->
                AppCard(mod.testTag("carnets-tarjeta"), padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) {
                    Text("Carnet de permisos", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                    CardRow("Usar carnets para autorizar", "Dueño y administradores ya lo traen; se lo das a quien quieras en su ficha", onClick = { on = !on }) {
                        Switch(on, { on = it }, Modifier.testTag("carnets-encender"))
                    }
                    HorizontalDivider(color = ex.line)
                    if (!on) {
                        Text("Apagado, todo sigue igual: el encargado autoriza con su PIN. Enciéndelo para que también pueda pasar su carnet por el lector o mostrar Mi carnet en su celular.",
                            fontSize = 13.sp, color = ex.muted, lineHeight = 18.sp, modifier = Modifier.padding(vertical = 12.dp))
                        return@AppCard
                    }
                    Text("ESTAS ACCIONES PIDEN CARNET Y PIN", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = ex.muted, letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                    AuthAction.entries.forEach { a ->
                        val c = a in checked
                        Row(Modifier.fillMaxWidth().clickable { checked = if (c) checked - a else checked + a }.padding(vertical = 2.dp).testTag("carnets-pin-${a.name}"),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(c, { checked = if (it) checked + a else checked - a })
                            Text(a.title, fontSize = 15.sp)
                        }
                        HorizontalDivider(color = ex.line)
                    }
                    Text("Las demás piden solo el carnet (o el PIN, como siempre).", fontSize = 12.5.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
                    val active = StaffCards.active(users)
                    CardRow("Carnets activos", active.joinToString(" · ") { it.name }.ifBlank { "Nadie tiene carnet impreso todavía" }, tag = "carnets-activos") {
                        if (app.can(Permission.USERS) && StaffCards.holders(users).isNotEmpty())
                            Text("Imprimir todos ›", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (dirty) save { printAll = true } else printAll = true }.padding(4.dp).testTag("carnets-imprimir-todos"))
                    }
                    HorizontalDivider(color = ex.line)
                    CardRow("Cambiar la llave de los carnets", "Si se perdieron varios: todos los carnets impresos dejan de servir (Mi carnet sigue)") {
                        Text("Cambiar", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ex.danger, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { rotate = true }.padding(4.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(0.82f).touchVerticalScroll(rememberScrollState())) { settings(Modifier.fillMaxWidth()) }
                Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState())) { AuthorizationsCard(Time.startOfDay(), Time.addDays(Time.startOfDay(), 1), "Autorizaciones · hoy", true) }
            } else Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                settings(Modifier.widthIn(max = 720.dp).fillMaxWidth())
                if (on && app.allows(Screen.Authorizations)) AppCard(Modifier.widthIn(max = 720.dp).fillMaxWidth(), onClick = { app.open(Screen.Authorizations) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Autorizaciones", fontWeight = FontWeight.Bold)
                            Text("Quién autorizó qué, a quién y cómo", fontSize = 12.5.sp, color = ex.muted)
                        }
                        Text("Ver ›", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    if (printAll) {
        val holders = StaffCards.holders(users)
        val reprint = holders.count { it.staffCardPrintedAt > 0 }
        AppAlertDialog(
            onDismissRequest = { printAll = false },
            title = { Text("Imprimir todos los carnets") },
            text = {
                Text("Se imprime un carnet nuevo para ${holders.size} ${if (holders.size == 1) "persona" else "personas"}: ${holders.joinToString(", ") { it.name }}." +
                    if (reprint > 0) " Los carnets impresos antes dejan de servir." else "", lineHeight = 20.sp)
            },
            confirmButton = {
                TextButton(onClick = { printAll = false; scope.launch { printCards(app, holders) } }, modifier = Modifier.testTag("carnets-imprimir-todos-si")) { Text("Imprimir") }
            },
            dismissButton = { TextButton(onClick = { printAll = false }) { Text("Cancelar") } },
        )
    }
    if (rotate) AppAlertDialog(
        onDismissRequest = { rotate = false },
        title = { Text("Cambiar la llave") },
        text = { Text("Todos los carnets impresos dejan de servir en todos los equipos. Tendrás que imprimirlos otra vez. Mi carnet del celular sigue sirviendo.", lineHeight = 20.sp) },
        confirmButton = {
            TextButton(onClick = {
                rotate = false
                scope.launch { runCatching { app.repo.rotateStaffCardKey() }.onSuccess { app.toast("Llave cambiada: imprime los carnets otra vez") }.onFailure { app.toast(it.message ?: "No se pudo") } }
            }) { Text("Cambiar la llave", color = AppTheme.extra.danger) }
        },
        dismissButton = { TextButton(onClick = { rotate = false }) { Text("Cancelar") } },
    )
}

/** Una fila de las tarjetas: título, nota gris y lo de la derecha. */
@Composable
private fun CardRow(title: String, note: String?, tag: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 10.dp)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 19.sp)
            if (note != null) Text(note, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

/** Imprime carnets nuevos (cada uno con su número nuevo) y abre el PDF: uno solo, del tamaño de una tarjeta; varios, en hoja carta. */
internal suspend fun printCards(app: AppState, list: List<AppUser>) {
    if (list.isEmpty()) return
    val tokens = runCatching { app.repo.newStaffCards(list.map { it.id }) }.getOrElse { app.toast(it.message ?: "No se pudo hacer el carnet"); return }
    val fresh = app.repo.db.appUserQueries.selectAll().executeAsList().associateBy { it.id }
    val cards = list.mapNotNull { u -> tokens[u.id]?.let { t -> (fresh[u.id] ?: u) to t } }
    val f = runCatching { staffCardPdf(app, cards, sheet = cards.size > 1) }.getOrNull()
    if (f == null) app.toast("No se pudo hacer el carnet")
    else app.openPdf(f, if (cards.size == 1) "Carnet de ${cards.single().first.name}" else "Carnets de permisos")
}

// ---------------- La ficha del usuario ----------------

/** "🪪 Carnet de permisos" en la ficha: el interruptor, el carnet de ahora, Imprimir carnet y Anular (se perdió). */
@Composable
fun StaffCardSection(u: AppUser, wide: Boolean = true) {
    val app = LocalAppState.current
    if (!Hr.canEnter(u) || !app.can(Permission.USERS)) return
    val ex = AppTheme.extra
    val s = app.settings
    val scope = rememberSafeScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    val first = Ponchador.firstName(u.name)
    val allowed = StaffCards.allowed(u)
    val lastUse by produceState<Long?>(null, u.id, u.staffCardNo) { value = withContext(app.platform.io) { app.repo.lastCardUse(u.id) } }
    AppCard(Modifier.fillMaxWidth().testTag("ficha-carnet"), padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        Text("🪪 Carnet de permisos", fontWeight = FontWeight.ExtraBold, fontSize = 15.5.sp, modifier = Modifier.padding(top = 6.dp))
        CardRow("Puede autorizar con carnet", "Da los permisos que tiene $first, nada más", onClick = null) {
            Switch(allowed, { want ->
                scope.launch {
                    runCatching { app.repo.setStaffCard(u.id, if (want) (if (u.role == Roles.ADMIN) 0 else 1) else 2) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
                }
            }, Modifier.testTag("ficha-carnet-switch"))
        }
        if (!s.staffCardOn) {
            HorizontalDivider(color = ex.line)
            Text(buildAnnotatedString {
                append("Los carnets están apagados. ")
                if (app.allows(Screen.StaffCardSettings)) withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)) { append("Enciéndelos en Configuración ›") }
            }, fontSize = 13.sp, color = ex.muted, modifier = Modifier.fillMaxWidth().clickable(enabled = app.allows(Screen.StaffCardSettings)) { app.open(Screen.StaffCardSettings) }
                .padding(vertical = 10.dp))
            return@AppCard
        }
        if (!allowed) return@AppCard
        HorizontalDivider(color = ex.line)
        Column(Modifier.padding(vertical = 10.dp)) {
            Text(StaffCards.title(u), fontSize = 15.sp, modifier = Modifier.testTag("ficha-carnet-numero"))
            Text(StaffCards.detail(u, lastUse, Time.now()), fontSize = 12.5.sp, color = ex.muted)
        }
        HorizontalDivider(color = ex.line)
        Spacer(Modifier.height(10.dp))
        val printBtn: @Composable (Modifier) -> Unit = { mod ->
            OutlinedButton(onClick = { if (u.staffCardPrintedAt > 0) dialog = "otro" else scope.launch { printCards(app, listOf(u)) } }, modifier = mod.height(46.dp).testTag("ficha-carnet-imprimir"),
                shape = RoundedCornerShape(12.dp)) { Text("🖨️ Imprimir carnet", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
        }
        val voidBtn: @Composable (Modifier) -> Unit = { mod ->
            OutlinedButton(onClick = { dialog = "anular" }, enabled = u.staffCardPrintedAt > 0, modifier = mod.height(46.dp).testTag("ficha-carnet-anular"),
                shape = RoundedCornerShape(12.dp)) { Text("🚫 Anular (se perdió)", fontWeight = FontWeight.Bold, color = if (u.staffCardPrintedAt > 0) ex.danger else ex.muted) }
        }
        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { printBtn(Modifier.weight(1f)); voidBtn(Modifier.weight(1f)) }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { printBtn(Modifier.fillMaxWidth()); voidBtn(Modifier.fillMaxWidth()) }
        Text(buildAnnotatedString {
            append("También puede usar "); withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Mi carnet") }
            append(" en su celular: el código cambia cada 30 segundos y no sirve si le toman foto.")
        }, fontSize = 13.sp, lineHeight = 17.sp, color = ex.ok, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(ex.okSoft).padding(horizontal = 12.dp, vertical = 9.dp))
    }
    when (dialog) {
        "otro" -> AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Imprimir otro carnet") },
            text = { Text("El carnet #${u.staffCardNo} de $first deja de servir en todos los equipos y se imprime el #${u.staffCardNo + 1}. ¿Seguimos?", lineHeight = 20.sp) },
            confirmButton = { TextButton(onClick = { dialog = null; scope.launch { printCards(app, listOf(u)) } }, modifier = Modifier.testTag("ficha-carnet-otro-si")) { Text("Imprimir carnet nuevo") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } },
        )
        "anular" -> AppAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Anular el carnet #${u.staffCardNo}") },
            text = { Text("El carnet de $first deja de servir en todos los equipos, aunque alguien lo encuentre. Después puedes imprimirle uno nuevo.", lineHeight = 20.sp) },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    scope.launch { runCatching { app.repo.voidStaffCard(u.id) }.onSuccess { app.toast("Carnet anulado: ya no sirve") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                }, modifier = Modifier.testTag("ficha-carnet-anular-si")) { Text("Anular", color = AppTheme.extra.danger) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } },
        )
    }
}

// ---------------- Mi carnet ----------------

/** Mi carnet: el código que cambia cada 30 segundos, para mostrarlo al lector o a la cámara de la caja. */
@Composable
fun MiCarnetScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val users by app.repo.users.collectAsState()
    val me = app.repo.currentUser.collectAsState().value?.let { c -> users.firstOrNull { it.id == c.id } ?: c }
    var problem by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(StaffCardPreview.now ?: Time.now()) }
    LaunchedEffect(Unit) { while (StaffCardPreview.now == null) { now = Time.now(); delay(1_000L - now % 1_000L) } }
    LaunchedEffect(me?.id, me?.staffCardSeed?.isBlank(), s.staffCardTag) {
        if (me != null && StaffCards.allowed(me) && s.staffCardOn && (me.staffCardSeed.isBlank() || s.staffCardTag.length != 4))
            runCatching { app.repo.ensureStaffCardSeed(me.id) }.onFailure { problem = "Conéctate a internet una vez para preparar Mi carnet" }
    }
    com.vitrinapos.platform.BrightScreenMode()
    // La banda verde arriba y la tarjeta encima de ella (como la maqueta).
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().height(150.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(CARD_GREEN_DARK, CARD_GREEN))))
        Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.IconButton(onClick = { app.back() }) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White) }
                    Column {
                        Text("Mi carnet", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                        Text(s.businessName.ifBlank { "Mi negocio" }, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).touchVerticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            AppCard(Modifier.widthIn(max = 460.dp).fillMaxWidth().testTag("mi-carnet"), padding = PaddingValues(18.dp)) {
                if (me == null) { Text("Entra con tu usuario para ver tu carnet."); return@AppCard }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(me.name, me.photo, 54.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(me.name, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(me.jobTitle.ifBlank { Roles.label(me.role) }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(14.dp))
                val why = when {
                    !s.staffCardOn -> "Los carnets de permisos están apagados en Configuración."
                    !StaffCards.allowed(me) -> "Tú no autorizas con carnet. Si hace falta, el dueño lo enciende en tu ficha."
                    me.staffCardSeed.isBlank() || s.staffCardTag.length != 4 -> problem ?: "Preparando tu carnet…"
                    else -> null
                }
                if (why != null) {
                    Text(why, fontSize = 15.sp, color = ex.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp).testTag("mi-carnet-aviso"))
                    return@AppCard
                }
                val token = StaffCards.phoneToken(me.staffCardSeed, s.staffCardTag, me.id, me.staffCardNo, now)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Color.White)
                        .border(1.dp, ex.line, RoundedCornerShape(14.dp)).padding(10.dp).testTag("mi-carnet-qr")) {
                        QrCodeImage(token, Modifier.fillMaxSize())
                    }
                }
                Spacer(Modifier.height(10.dp))
                // El código de barras (para los lectores que no leen QR): cabe en casi todos los celulares.
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val modules = remember(token) { com.vitrinapos.ui.components.code128Modules(token).size } + 20
                    val module = (maxWidth / modules).coerceAtMost(2.2.dp)
                    if (module >= 1.2.dp) Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        BarcodeImage(token, module, Modifier.height(54.dp).testTag("mi-carnet-barras"))
                    }
                }
                Spacer(Modifier.height(12.dp))
                val left = StaffCards.secondsLeft(now)
                Row(Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(50)).background(ex.okSoft).padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(progress = { left / 30f }, modifier = Modifier.size(16.dp), strokeWidth = 3.dp, color = ex.ok, trackColor = ex.ok.copy(alpha = 0.2f))
                    Spacer(Modifier.width(8.dp))
                    Text("Cambia en $left s", fontWeight = FontWeight.ExtraBold, color = ex.ok, fontSize = 15.sp, modifier = Modifier.testTag("mi-carnet-cuenta"))
                }
                Text("Muéstralo al lector o a la cámara de la caja. Sube el brillo si no lo lee.", fontSize = 13.5.sp, color = ex.muted, textAlign = TextAlign.Center,
                    lineHeight = 18.sp, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            }
            Text("La pantalla no se apaga mientras está abierto · no funciona con captura de pantalla", fontSize = 12.sp, color = ex.muted, textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 460.dp).padding(top = 14.dp, bottom = 20.dp))
        }
        }
    }
}

// ---------------- Reportes → Autorizaciones ----------------

/** Reportes → Autorizaciones: quién autorizó qué, a quién y cómo, por día o por periodo. */
@Composable
fun AuthorizationsScreen() {
    val app = LocalAppState.current
    var range by remember { mutableStateOf(0) }
    val ranges = listOf("Hoy", "Ayer", "7 días", "30 días", "Este mes")
    val today = Time.startOfDay()
    val (from, to) = when (range) {
        0 -> today to Time.addDays(today, 1)
        1 -> Time.addDays(today, -1) to today
        2 -> Time.addDays(today, -6) to Time.addDays(today, 1)
        3 -> Time.addDays(today, -29) to Time.addDays(today, 1)
        else -> Time.startOfMonth() to Time.addDays(today, 1)
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Autorizaciones", subtitle = "Reportes · quién autorizó qué", onBack = { app.back() })
        com.vitrinapos.ui.components.TouchLazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ranges.size) { i -> CategoryChip(ranges[i], range == i) { range = i } }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 800.dp
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AuthorizationsCard(from, to, "Autorizaciones · ${ranges[range].lowercase()}", wide, Modifier.widthIn(max = 1100.dp))
            }
        }
    }
}

/** La tabla (computadora) o la lista (celular) de las autorizaciones de [from] a [to]. */
@Composable
fun AuthorizationsCard(from: Long, to: Long, title: String, wide: Boolean, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val list by remember(from, to) { app.repo.authLogsFlow(from, to) }.collectAsState(emptyList())
    val oneDay = to - from <= 86_400_000L + 3_600_000L
    fun whenText(at: Long) = if (oneDay) Time.time(at) else "${StaffCards.dayText(at).substringBeforeLast(' ')} · ${Time.time(at)}"
    AppCard(modifier.fillMaxWidth().testTag("autorizaciones"), padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
        if (list.isEmpty()) {
            Text("No hubo autorizaciones. Aquí sale cada vez que un encargado autoriza con su carnet, Mi carnet o su PIN.", fontSize = 13.sp, color = ex.muted,
                lineHeight = 18.sp, modifier = Modifier.padding(vertical = 10.dp))
            return@AppCard
        }
        if (wide) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                listOf("Hora" to 1.05f, "Qué" to 1.9f, "Cajero" to 0.8f, "Autorizó" to 1.3f, "Cómo" to 1.65f).forEach { (h, w) ->
                    Text(h, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ex.muted, modifier = Modifier.weight(w))
                }
            }
            HorizontalDivider(color = ex.line)
            list.forEach { a ->
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("autorizacion-${a.id}"), verticalAlignment = Alignment.CenterVertically) {
                    Text(whenText(a.createdAt), fontSize = 14.sp, maxLines = 1, softWrap = false, modifier = Modifier.weight(1.05f))
                    Column(Modifier.weight(1.9f)) {
                        Text(AuthAction.of(a.action)?.title ?: a.action, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (a.detail.isNotBlank() && a.detail != AuthAction.of(a.action)?.title) Text(a.detail, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(Ponchador.firstName(a.cashier).ifBlank { "—" }, fontSize = 14.sp, modifier = Modifier.weight(0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.byName, fontSize = 14.sp, modifier = Modifier.weight(1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.weight(1.65f), verticalAlignment = Alignment.CenterVertically) { HowChips(a.method, a.withPin == 1L) }
                }
                HorizontalDivider(color = ex.line)
            }
        } else list.forEachIndexed { i, a ->
            if (i > 0) HorizontalDivider(color = ex.line)
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("autorizacion-${a.id}"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(AuthAction.of(a.action)?.title ?: a.action, a.detail.ifBlank { null }).distinct().joinToString(" · "), fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${whenText(a.createdAt)} · ${a.byName}" + (a.cashier.takeIf { it.isNotBlank() }?.let { " a ${Ponchador.firstName(it)}" } ?: ""), fontSize = 12.5.sp, color = ex.muted)
                }
                Spacer(Modifier.width(8.dp))
                HowChips(a.method, a.withPin == 1L)
            }
        }
    }
}

@Composable
private fun HowChips(method: String, withPin: Boolean) {
    val (blue, blueSoft) = blueChip()
    val ex = AppTheme.extra
    @Composable
    fun chip(text: String, fg: Color, bg: Color) = Text(text, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, color = fg, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp))
    if (method == StaffCards.PIN) chip("PIN", ex.warn, ex.warnSoft)
    else {
        chip(StaffCards.methodLabel(method), blue, blueSoft)
        if (withPin) { Text(" + ", fontSize = 13.sp, color = ex.muted); chip("PIN", ex.warn, ex.warnSoft) }
    }
}

// ---------------- El carnet en PDF ----------------

/** El PDF del carnet: uno solo (frente y reverso, del tamaño de una tarjeta) o varios en hoja carta con líneas para cortar. */
internal suspend fun staffCardPdf(app: AppState, cards: List<Pair<AppUser, String>>, sheet: Boolean): java.io.File {
    val s = app.settingsNow
    val list = cards.map { (u, token) ->
        com.vitrinapos.pdf.StaffCardPdf.Card(u.name, u.jobTitle.ifBlank { Roles.label(u.role) }, app.repo.imageFile(u.photo.ifBlank { null }), token, u.staffCardNo,
            StaffCards.dayText(if (u.staffCardPrintedAt > 0) u.staffCardPrintedAt else Time.now()))
    }
    val logo = app.repo.imageFile(s.logoPath)
    return withContext(app.platform.io) {
        val name = if (list.size == 1) "Carnet de permisos ${list.single().name}" else "Carnets de permisos ${s.businessName}"
        val f = java.io.File(app.repo.docsDir, com.vitrinapos.ui.components.safeFileName(name) + ".pdf")
        if (sheet) app.platform.writePdf(f, 612f, 792f) { c -> com.vitrinapos.pdf.StaffCardPdf.sheet(c, s.businessName, logo, list) }
        else app.platform.writePdf(f, com.vitrinapos.pdf.StaffCardPdf.W, com.vitrinapos.pdf.StaffCardPdf.H) { c -> com.vitrinapos.pdf.StaffCardPdf.single(c, s.businessName, logo, list.single()) }
        f
    }
}
