package com.vitrinapos.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NoPhotography
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.*
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.TimeClock
import com.vitrinapos.platform.KioskCamera
import com.vitrinapos.platform.KioskWindowMode
import com.vitrinapos.platform.PlatformBackHandler
import com.vitrinapos.platform.rememberKioskCamera
import com.vitrinapos.ui.components.rememberImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Modo ponchador (60) =================
// La pantalla de la tableta en la pared: reloj, PIN de ponchar (o carnet con QR a la cámara), la cuenta 3-2-1 de la foto
// y el resultado en verde (entrada), azul (salida), ámbar (ya marcó hace poco) o rojo (PIN de nadie, pausa, sin cámara).

/** Lo que muestra el ponchador. */
sealed interface KioskState {
    data object Waiting : KioskState
    /** La cuenta 3-2-1 con la vista de la cámara. */
    data class Camera(val user: AppUser, val kind: String, val method: String, val qr: String, val count: Int = 3) : KioskState
    data class Saving(val user: AppUser) : KioskState
    data class Done(val user: AppUser, val result: Ponchador.Result, val photo: ImageBitmap? = null) : KioskState
    data class Recent(val user: AppUser, val last: TimeClock, val method: String, val qr: String) : KioskState
    /** PIN (o carnet) que no es de nadie: [left] intentos antes de la pausa. */
    data class Unknown(val left: Int, val carnet: Boolean = false) : KioskState
    data class Paused(val until: Long) : KioskState
    data class NoCamera(val user: AppUser, val kind: String, val method: String, val qr: String, val why: String) : KioskState
    /**
     * Un administrador (o de Recursos Humanos) puso su PIN de entrar en el teclado: elige "Salir del ponchador" o, si también
     * poncha ([canPunch]: tiene PIN de ponchar, carnet o marcas), "Ponchar".
     */
    data class Admin(val user: AppUser, val canPunch: Boolean) : KioskState
    data class Failed(val message: String) : KioskState
}

/** Para las capturas: la pantalla que se ve, la hora del reloj y los números ya escritos. */
object PonchadorPreview {
    var state: KioskState? = null
    var now: Long? = null
    var pin: String = ""
    /** Con la ventana "Este equipo es el ponchador" (cerrar Vitrina en la computadora) abierta. */
    var closeDialog: Boolean = false
    /** El aviso de abajo en Android: 1 = "quedó fijada", 2 = "no se puede ir a otras apps" (0 = ninguno). */
    var pinToast: Int = 0
}

// Colores de la maqueta.
private val Ink = Color(0xFF0B171B)
private val Mint = Color(0xFF7FD8C4)
private val Soft = Color(0xFF9FB6BD)
private val Green = Color(0xFF0E7C66)

/** Degradado redondo como el de la maqueta: el centro en ([x], [y]) del tamaño de la pantalla. */
private fun radial(c1: Color, c2: Color, x: Float = 0.5f, y: Float = 0.3f, r: Float = 0.85f): Brush = object : androidx.compose.ui.graphics.ShaderBrush() {
    override fun createShader(size: Size) = androidx.compose.ui.graphics.RadialGradientShader(
        Offset(size.width * x, size.height * y), maxOf(size.width, size.height) * r, listOf(c1, c2))
}

private fun bg(c1: Long, c2: Long) = radial(Color(c1), Color(c2))

/** El color de la tarjeta de cada empleado (como en Recursos Humanos). */
private fun avatarColors(id: Long): Pair<Color, Color> = when ((id % 5).toInt()) {
    0 -> Color(0xFF1E63C6) to Color(0xFFE6EFFC)
    1 -> Color(0xFFC0392B) to Color(0xFFFDE8E6)
    2 -> Color(0xFF11796A) to Color(0xFFE2F3EE)
    3 -> Color(0xFF7B1FA2) to Color(0xFFF3E5F5)
    else -> Color(0xFFB86E00) to Color(0xFFFFF4DC)
}

private fun weekdayCap(ms: Long) = Time.dayInWords(ms).replaceFirstChar { it.uppercase() }

/** "7:58" y "a. m.". */
private fun clockParts(ms: Long): Pair<String, String> = Time.time(ms).let { it.substringBefore(' ') to it.substringAfter(' ') }

@Composable
fun PonchadorKiosk() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberCoroutineScope()
    val users by app.repo.users.collectAsState()
    // El aviso de abajo (Android): "quedó fijada" o "no se puede ir a otras apps". No dice cómo salir: eso lo sabe el administrador.
    var pinToast by remember { mutableIntStateOf(PonchadorPreview.pinToast) }
    var pinToastAt by remember { mutableIntStateOf(0) }
    KioskWindowMode(s.kioskLockTask, onPinned = { pinToast = 1; pinToastAt++ }, onLeaveTry = { pinToast = 2; pinToastAt++ })
    LaunchedEffect(pinToastAt) { if (pinToastAt > 0) { delay(4_000); pinToast = 0 } }
    // Atrás no saca del ponchador (se sale con el PIN del administrador).
    PlatformBackHandler(enabled = true) {}
    // Cerrar la ventana (Alt+F4, la ✕) en la computadora: pide el PIN de un administrador.
    val closeAsked by com.vitrinapos.platform.KioskExit.asked.collectAsState()
    val closing = closeAsked || PonchadorPreview.closeDialog
    var state by remember { mutableStateOf(PonchadorPreview.state ?: KioskState.Waiting) }
    var pin by remember { mutableStateOf(PonchadorPreview.pin) }
    var now by remember { mutableLongStateOf(PonchadorPreview.now ?: Time.now()) }
    var adminFor by remember { mutableStateOf<String?>(null) }
    var allowUntil by remember { mutableLongStateOf(0L) }
    var allowBy by remember { mutableStateOf("") }
    var lastQr by remember { mutableStateOf("" to 0L) }
    val station = Ponchador.stationName(s, app.repo.deviceId) ?: "Ponchador"
    val lock = remember { app.repo.kioskLockout() }
    // La pausa del PIN del administrador: la misma de "Permitir sin foto" y de cerrar la ventana.
    val adminLock = remember { app.repo.kioskAdminLockout() }
    // Cambia con cada número escrito o borrado: la revisión del PIN que llega tarde (ya cambió) no hace nada.
    var typed by remember { mutableIntStateOf(0) }
    val fixedClock = PonchadorPreview.now != null
    LaunchedEffect(Unit) { while (!fixedClock) { delay(1_000); now = Time.now() } }

    fun back() { state = KioskState.Waiting; pin = "" }

    // Anota la marca (con su foto) y muestra el resultado.
    suspend fun record(u: AppUser, kind: String, method: String, qr: String, jpeg: ByteArray?, allowedBy: String = "") {
        state = KioskState.Saving(u)
        try {
            val at = Time.now()
            val day = Time.startOfDay(at)
            val before = app.repo.clockEntries(Time.addDays(day, -1), Time.addDays(day, 1)).filter { it.userId == u.id }
            val photo = jpeg?.let { app.repo.savePunchPhoto(it) } ?: ""
            app.repo.kioskPunch(Op.KioskPunch(u.id, kind, at, method, qr = qr, photo = photo, station = station, allowedBy = allowedBy))
            val bmp = photo.takeIf { it.isNotBlank() }?.let { withContext(app.platform.io) { app.repo.imageFile(it)?.let { f -> app.platform.decodeImage(f, 480) } } }
            state = KioskState.Done(u, Ponchador.result(u, kind, at, before), bmp)
        } catch (e: RepeatedTap) {
            throw e
        } catch (e: Exception) {
            state = KioskState.Failed(e.message ?: "No se pudo marcar")
        }
    }

    // Después del PIN o del carnet: la foto (si es obligatoria) y la marca.
    suspend fun go(u: AppUser, kind: String, method: String, qr: String, camera: KioskCamera?) {
        val st = app.settingsNow
        if (!st.punchPhoto) { record(u, kind, method, qr, null); return }
        val cam = camera
        if (cam != null && cam.status.value == KioskCamera.Status.STARTING) withTimeoutOrNull(4_000) { while (cam.status.value == KioskCamera.Status.STARTING) delay(100) }
        if (cam == null || cam.status.value != KioskCamera.Status.READY) {
            // Sin cámara: solo con el permiso de un administrador (por un rato).
            if (allowUntil > Time.now() && allowBy.isNotBlank()) { record(u, kind, Ponchador.ADMIN, "", null, allowBy); return }
            state = KioskState.NoCamera(u, kind, method, qr, cam?.problem?.value?.ifBlank { null } ?: "La cámara no está disponible")
            return
        }
        cam.preview = true
        try {
            for (n in 3 downTo 1) { state = KioskState.Camera(u, kind, method, qr, n); delay(1_000) }
            val jpeg = cam.capture()
            if (jpeg == null) { state = KioskState.NoCamera(u, kind, method, qr, "La cámara no tomó la foto"); return }
            record(u, kind, method, qr, jpeg)
        } finally { cam.preview = false }
    }

    var cameraRef: KioskCamera? by remember { mutableStateOf(null) }

    suspend fun found(u: AppUser, method: String, qr: String) {
        lock.ok()
        val last = withContext(app.platform.io) { app.repo.lastClock(u.id) }
        val t = Time.now()
        if (Ponchador.recentAt(last, t) != null && last != null) { state = KioskState.Recent(u, last, method, qr); return }
        go(u, Ponchador.nextKind(last, t), method, qr, cameraRef)
    }

    fun failed(carnet: Boolean) {
        val t = Time.now()
        val (until, left) = lock.fail(t)
        // Un PIN del teclado que no es de nadie también pudo ser un intento de adivinar el del administrador: cuenta en su
        // pausa (la que solo quita el PIN bueno de un administrador), para que adivinarlo aquí no sea más fácil que en su ventana.
        if (!carnet) adminLock.fail(t)
        state = if (until > 0) KioskState.Paused(until) else KioskState.Unknown(left, carnet)
    }

    // Un administrador puso su PIN en el teclado: nunca cuenta como intento malo.
    suspend fun admin(u: AppUser) {
        adminLock.ok(); lock.ok()
        val punches = u.active == 1L && (u.punchPin.isNotBlank() || u.carnetVersion > 0 || withContext(app.platform.io) { app.repo.lastClock(u.id) } != null)
        state = KioskState.Admin(u, punches)
    }

    /**
     * De quién es el PIN del teclado. Primero el PIN de ponchar de un empleado (4 números; si coincide con el PIN de entrar
     * de un administrador, gana el empleado: así nadie descubre el PIN del administrador con el suyo); después el PIN de
     * entrar de un administrador o de Recursos Humanos (4 a 8 números), salvo que esa pausa esté corriendo.
     */
    suspend fun identify(p: String): Pair<AppUser, Boolean>? = withContext(app.platform.io) {
        val adminOk = adminLock.pausedUntil(Time.now()) == 0L
        Ponchador.findByPin(app.repo.users.value, p)?.let { u ->
            // Su PIN de ponchar es también su PIN de entrar y es administrador: se le pregunta qué quiere hacer.
            return@withContext u to (adminOk && app.repo.kioskAuthorizers().any { it.id == u.id && app.repo.checkPin(it, p) })
        }
        if (!adminOk) return@withContext null
        app.repo.kioskAuthorizer(p)?.let { it to true }
    }

    /**
     * Revisa el PIN del teclado. Con [final] (tocó Listo, llegó a 8 números o dejó de escribir) uno que no es de nadie
     * cuenta como intento malo; sin [final] (acaba de poner el cuarto número) solo actúa si es de alguien, para que el
     * administrador con un PIN más largo pueda seguir escribiendo.
     */
    fun check(p: String, final: Boolean) {
        if (state != KioskState.Waiting || p.length < 4) return
        val paused = lock.pausedUntil(Time.now())
        if (paused > 0) { if (final) { state = KioskState.Paused(paused); pin = ""; typed++ }; return }
        val at = typed
        if (final) { pin = ""; typed++ }
        scope.launch {
            val who = identify(p)
            if (state != KioskState.Waiting || (!final && typed != at)) return@launch
            when {
                who == null -> if (final) failed(false)
                who.second -> { if (!final) { pin = ""; typed++ }; admin(who.first) }
                else -> { if (!final) { pin = ""; typed++ }; found(who.first, Ponchador.PIN, "") }
            }
        }
    }

    fun digit(d: Char) {
        if (state != KioskState.Waiting || pin.length >= Ponchador.MAX_ADMIN_PIN) return
        pin += d; typed++
        when (pin.length) { 4 -> check(pin, false); Ponchador.MAX_ADMIN_PIN -> check(pin, true) }
    }

    fun erase() { if (pin.isNotEmpty()) { pin = pin.dropLast(1); typed++ } }

    fun onQr(text: String) {
        if (!Ponchador.looksLikeCarnet(text) || !app.settingsNow.punchQrOn) return
        val t = Time.now()
        // El mismo carnet frente a la cámara cuenta una vez cada 6 segundos.
        if (lastQr.first == text && t - lastQr.second < 6_000) return
        lastQr = text to t
        scope.launch {
            if (state != KioskState.Waiting) return@launch
            lock.pausedUntil(t).takeIf { it > 0 }?.let { state = KioskState.Paused(it); return@launch }
            val u = Ponchador.checkQr(app.settingsNow.punchKey, text, app.repo.users.value)
            if (u == null) failed(true) else found(u, Ponchador.QR, text)
        }
    }

    val camOn = s.punchQrOn || s.punchPhoto
    val camera = if (camOn) rememberKioskCamera(s.punchQrOn) { onQr(it) } else null
    SideEffect { cameraRef = camera }
    // El lector de códigos USB (escribe como teclado) también lee el carnet.
    DisposableEffect(Unit) {
        val stop = com.vitrinapos.ui.ScanWedge.listen { code -> if (Ponchador.looksLikeCarnet(code)) { onQr(code); true } else false }
        onDispose { stop() }
    }
    // Con 4 números o más que no son de nadie, al dejar de escribir se revisa como si hubiera tocado Listo.
    LaunchedEffect(typed) {
        if (PonchadorPreview.state != null || PonchadorPreview.now != null) return@LaunchedEffect
        if (state == KioskState.Waiting && pin.length >= 4) { delay(Ponchador.PIN_IDLE_MS); check(pin, true) }
    }
    // El resultado vuelve solo a esperar.
    LaunchedEffect(state) {
        if (PonchadorPreview.state != null) return@LaunchedEffect
        when (val st = state) {
            is KioskState.Done, is KioskState.Unknown, is KioskState.Failed -> { delay(Ponchador.RETURN_MS); back() }
            is KioskState.Recent -> { delay(12_000); back() }
            is KioskState.NoCamera -> { delay(20_000); if (adminFor == null) back() }
            is KioskState.Admin -> { delay(15_000); back() }
            is KioskState.Paused -> { while (Time.now() < st.until) delay(500); back() }
            else -> {}
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(state) { if (state == KioskState.Waiting) runCatching { focus.requestFocus() } }

    Box(
        Modifier.fillMaxSize().background(Ink).focusRequester(focus).focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || state != KioskState.Waiting || !s.punchPinOn || adminFor != null || closing) return@onPreviewKeyEvent false
                val d = when (e.key) {
                    Key.Zero, Key.NumPad0 -> '0'; Key.One, Key.NumPad1 -> '1'; Key.Two, Key.NumPad2 -> '2'; Key.Three, Key.NumPad3 -> '3'
                    Key.Four, Key.NumPad4 -> '4'; Key.Five, Key.NumPad5 -> '5'; Key.Six, Key.NumPad6 -> '6'; Key.Seven, Key.NumPad7 -> '7'
                    Key.Eight, Key.NumPad8 -> '8'; Key.Nine, Key.NumPad9 -> '9'; else -> null
                }
                when {
                    d != null -> { digit(d); true }
                    e.key == Key.Backspace -> { erase(); true }
                    e.key == Key.Enter || e.key == Key.NumPadEnter -> { check(pin, true); true }
                    else -> false
                }
            },
    ) {
        when (val st = state) {
            KioskState.Waiting -> WaitingScreen(app, users, station, now, pin, camera, allowUntil, allowBy,
                onDigit = { d -> digit(d) }, onDelete = { erase() }, onDone = { check(pin, true) })
            is KioskState.Camera -> CameraScreen(st, camera)
            is KioskState.Saving -> BigScreen(bg(0xFF16353C, 0xFF0B171B)) { f ->
                Avatar(st.user, null, 150.dp * f, f)
                CircularProgressIndicator(Modifier.padding(top = 28.dp * f).size(44.dp * f), color = Color.White)
                Text("Guardando…", color = Color.White.copy(alpha = 0.85f), fontSize = 22.sp * f, modifier = Modifier.padding(top = 14.dp * f))
            }
            is KioskState.Done -> DoneScreen(st)
            is KioskState.Recent -> {
                val r = Ponchador.recent(st.user, st.last, now)
                BigScreen(bg(0xFFB8782B, 0xFF4A2A08)) { f ->
                    Avatar(st.user, null, 180.dp * f, f)
                    BigTitle(r.title, f, 52)
                    Text(r.line, color = Color.White, fontSize = 30.sp * f, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp * f))
                    @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 26.dp * f), horizontalArrangement = Arrangement.spacedBy(16.dp * f, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        KioskButton("No, gracias", Color.White.copy(alpha = 0.16f), Color.White, f) { back() }
                        KioskButton(r.button, Color.White, Color(0xFF4A2A08), f) {
                            scope.launch { go(st.user, Ponchador.nextKind(st.last, Time.now()), st.method, st.qr, camera) }
                        }
                    }
                }
            }
            is KioskState.Unknown -> BigScreen(bg(0xFF8A2B2B, 0xFF3A0D0D)) { f ->
                Icon(if (st.carnet) Icons.Rounded.Badge else Icons.Rounded.PersonSearch, null, tint = Color.White, modifier = Modifier.size(110.dp * f))
                BigTitle(if (st.carnet) "Ese carnet no sirve" else "Ese PIN no es de nadie", f, 56)
                Text(if (st.carnet) "Pide uno nuevo en Recursos Humanos" else "Inténtalo de nuevo o avisa al encargado", color = Color.White, fontSize = 30.sp * f,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp * f))
                Text(if (st.left in 1..2) "${if (st.left == 1) "Te queda 1 intento" else "Te quedan ${st.left} intentos"}; después se pausa 1 minuto" else "Después de 5 intentos se pausa 1 minuto",
                    color = Color.White.copy(alpha = 0.75f), fontSize = 19.sp * f, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 22.dp * f))
            }
            is KioskState.Paused -> BigScreen(bg(0xFF8A2B2B, 0xFF3A0D0D)) { f ->
                Icon(Icons.Rounded.HourglassTop, null, tint = Color.White, modifier = Modifier.size(110.dp * f))
                BigTitle("Espera un minuto", f, 56)
                Text("Se pusieron 5 PIN equivocados seguidos", color = Color.White, fontSize = 30.sp * f, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp * f))
                val left = ((st.until - now) / 1000).coerceAtLeast(0)
                Text("Vuelve a intentar en 0:${left.toString().padStart(2, '0')}", color = Color.White.copy(alpha = 0.75f), fontSize = 19.sp * f, modifier = Modifier.padding(top = 22.dp * f))
            }
            is KioskState.NoCamera -> BigScreen(bg(0xFF8A2B2B, 0xFF3A0D0D)) { f ->
                Icon(Icons.Rounded.NoPhotography, null, tint = Color.White, modifier = Modifier.size(104.dp * f))
                BigTitle("La cámara no está disponible: avisa al encargado", f, 46)
                Text("${Ponchador.firstName(st.user.name)}, tu marca no se anotó: hace falta la foto.", color = Color.White, fontSize = 26.sp * f, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp * f, start = 24.dp, end = 24.dp))
                Text(st.why, color = Color.White.copy(alpha = 0.7f), fontSize = 17.sp * f, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp * f))
                @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 24.dp * f), horizontalArrangement = Arrangement.spacedBy(16.dp * f, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    KioskButton("Volver", Color.White.copy(alpha = 0.16f), Color.White, f) { back() }
                    KioskButton("Permitir sin foto", Color.White, Color(0xFF5A1414), f) { adminFor = "sin-foto" }
                }
                Text("Solo con el PIN de un administrador o de Recursos Humanos. Queda anotado.", color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp * f,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp * f))
            }
            is KioskState.Admin -> BigScreen(bg(0xFF16353C, 0xFF0B171B)) { f ->
                Avatar(st.user, null, 150.dp * f, f)
                BigTitle("Hola, ${Ponchador.firstName(st.user.name)}", f, 52)
                Text("¿Qué quieres hacer?", color = Color.White.copy(alpha = 0.85f), fontSize = 28.sp * f, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp * f))
                @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 28.dp * f), horizontalArrangement = Arrangement.spacedBy(16.dp * f, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    KioskButton("Salir del ponchador", Color.White, Ink, f, Modifier.testTag("ponchador-admin-salir")) { back(); app.leaveKiosk() }
                    if (st.canPunch) KioskButton("Ponchar", Green, Color.White, f, Modifier.testTag("ponchador-admin-ponchar")) {
                        scope.launch { found(st.user, Ponchador.PIN, "") }
                    }
                    KioskButton("Cancelar", Color.White.copy(alpha = 0.16f), Color.White, f, Modifier.testTag("ponchador-admin-cancelar")) { back() }
                }
                Text(if (st.canPunch) "Con \"Ponchar\" se marca tu entrada o tu salida como siempre." else "Vuelve sola en 15 segundos.",
                    color = Color.White.copy(alpha = 0.7f), fontSize = 17.sp * f, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp * f))
            }
            is KioskState.Failed -> BigScreen(bg(0xFF8A2B2B, 0xFF3A0D0D)) { f ->
                Icon(Icons.Rounded.ErrorOutline, null, tint = Color.White, modifier = Modifier.size(104.dp * f))
                BigTitle("No se pudo marcar", f, 56)
                Text(st.message, color = Color.White, fontSize = 26.sp * f, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp * f, start = 24.dp, end = 24.dp))
                Text("Inténtalo de nuevo o avisa al encargado", color = Color.White.copy(alpha = 0.75f), fontSize = 19.sp * f, modifier = Modifier.padding(top = 18.dp * f))
            }
        }
        adminFor?.let {
            KioskAdminDialog(
                title = "Permitir ponchar sin foto",
                message = "Por una hora se podrá ponchar solo con el PIN, sin foto. Cada marca queda anotada con tu nombre.",
                onDismiss = { adminFor = null },
            ) { who ->
                adminFor = null
                allowUntil = Time.now() + Ponchador.ALLOW_NO_PHOTO_MS; allowBy = who.name
                (state as? KioskState.NoCamera)?.let { nc -> scope.launch { record(nc.user, nc.kind, Ponchador.ADMIN, "", null, who.name) } }
            }
        }
        if (pinToast != 0) PinToast(pinToast, Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp, start = 16.dp, end = 16.dp))
        if (closing) KioskCloseDialog(onDismiss = { com.vitrinapos.platform.KioskExit.asked.value = false }) { who, adminPin ->
            scope.launch {
                app.repo.logKioskClose(who, adminPin)
                com.vitrinapos.platform.KioskExit.asked.value = false
                com.vitrinapos.platform.KioskExit.close()
            }
        }
    }
}

// ---------- Esperando ----------

@Composable
private fun WaitingScreen(
    app: AppState, users: List<AppUser>, station: String, now: Long, pin: String, camera: KioskCamera?, allowUntil: Long, allowBy: String,
    onDigit: (Char) -> Unit, onDelete: () -> Unit, onDone: () -> Unit,
) {
    val s = app.settings
    val day = Time.startOfDay(now)
    val today by remember(day) { app.repo.clockFlow(Time.addDays(day, -1), Time.addDays(day, 1)) }.collectAsState(emptyList())
    // Quien está dentro ahora (su última marca es una entrada) y a qué hora entró.
    val working = remember(today, users) {
        today.groupBy { it.userId }.mapNotNull { (id, l) ->
            val last = l.maxByOrNull { it.at } ?: return@mapNotNull null
            if (!Ponchador.isEntry(last.kind) || now - last.at > 20 * 3_600_000L) return@mapNotNull null
            val u = users.firstOrNull { it.id == id } ?: return@mapNotNull null
            u to (l.filter { it.kind == Attendance.IN && it.day == last.day }.minOfOrNull { it.at } ?: last.at)
        }.sortedBy { it.second }
    }
    val pending by app.repo.pendingSales.collectAsState()
    BoxWithConstraints(Modifier.fillMaxSize().background(radial(Color(0xFF16353C), Ink, 0.2f, 0f, 0.9f))) {
        val wide = maxWidth >= 840.dp && maxWidth > maxHeight
        val (time, ampm) = clockParts(now)
        @Composable fun Top(compact: Boolean) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Logo(app, if (compact) 46.dp else 60.dp)
                Spacer(Modifier.width(if (compact) 12.dp else 16.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.businessName.ifBlank { "Mi negocio" }, color = Color.White, fontWeight = FontWeight.Black, fontSize = if (compact) 21.sp else 28.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Ponchador · $station", color = Soft, fontSize = if (compact) 14.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // Sin botón ni aviso de cómo salir (lo pidió el dueño): a los empleados no se les dice. El administrador sale
                // poniendo su PIN de entrar en el mismo teclado ("Hola, …" → "Salir del ponchador").
            }
        }
        @Composable fun Notices() {
            if (allowUntil > now) Notice("Sin foto hasta las ${Time.time(allowUntil)} (lo permitió $allowBy)", Color(0xFFF2B649))
            else if (s.punchPhoto && camera?.status?.collectAsState()?.value == KioskCamera.Status.UNAVAILABLE) Notice("La cámara no está disponible: avisa al encargado", Color(0xFFFF8D7A))
            if (pending > 0) Notice("Sin internet: $pending ${if (pending == 1L) "marca se envía" else "marcas se envían"} sola${if (pending == 1L) "" else "s"} al volver", Soft)
        }
        val rowsFit = ((maxHeight - 470.dp) / 54.dp).toInt().coerceIn(1, 6)
        val colW = minOf(560.dp, (maxWidth - 80.dp) * 0.46f)
        if (wide) {
            val keyH = ((maxHeight - 430.dp) / 4).coerceIn(52.dp, 74.dp)
            Box(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 30.dp)) {
                Top(false)
                Column(Modifier.padding(top = 100.dp).fillMaxWidth(0.46f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(time, color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Black, letterSpacing = (-2).sp, lineHeight = 120.sp, maxLines = 1)
                        Text(" $ampm", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 18.dp), maxLines = 1)
                    }
                    Text(weekdayCap(now), color = Soft, fontSize = 26.sp, modifier = Modifier.padding(top = 6.dp))
                    Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Notices() }
                }
                if (s.kioskShowWorking) WorkingCard(working, Modifier.align(Alignment.BottomStart).width(colW), maxRows = rowsFit)
                PadCard(s, pin, keyH, onDigit, onDelete, onDone, Modifier.align(Alignment.TopEnd).padding(top = 90.dp).width(colW))
            }
        } else {
            val keyH = ((maxHeight - 520.dp) / 4).coerceIn(50.dp, 68.dp)
            Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Top(true)
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.Bottom) {
                    Text(time, color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp, lineHeight = 74.sp, maxLines = 1)
                    Text(" $ampm", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(bottom = 10.dp), maxLines = 1)
                }
                Text(weekdayCap(now), color = Soft, fontSize = 18.sp)
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { Notices() }
                PadCard(s, pin, keyH, onDigit, onDelete, onDone, Modifier.padding(top = 16.dp).widthIn(max = 480.dp).fillMaxWidth(), compact = true)
                if (s.kioskShowWorking && working.isNotEmpty()) WorkingCard(working, Modifier.padding(top = 14.dp).widthIn(max = 480.dp).fillMaxWidth(), maxRows = 8, compact = true)
            }
        }
    }
}

@Composable
private fun Notice(text: String, color: Color) {
    Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.07f)).padding(horizontal = 12.dp, vertical = 7.dp))
}

@Composable
private fun Logo(app: AppState, size: Dp) {
    val logo = rememberImage(app.repo.imageFile(app.settings.logoPath), 240)
    if (logo != null) Image(logo, null, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.27f)))
    else Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(Brush.linearGradient(listOf(Green, Color(0xFF3EE08F)))), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.ShoppingCart, null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
private fun WorkingCard(working: List<Pair<AppUser, Long>>, modifier: Modifier, maxRows: Int, compact: Boolean = false) {
    Column(modifier.clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.05f)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(22.dp))
        .padding(horizontal = 22.dp, vertical = 18.dp)) {
        Text("●  HOY EN EL TRABAJO · ${working.size}", color = Mint, fontWeight = FontWeight.Black, fontSize = if (compact) 13.sp else 15.sp, letterSpacing = 2.sp, maxLines = 1)
        if (working.isEmpty()) Text("Todavía no ha entrado nadie", color = Soft, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
        working.take(maxRows).forEach { (u, at) ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(u, null, if (compact) 38.dp else 44.dp, 1f, small = true)
                Spacer(Modifier.width(12.dp))
                Text(u.name, color = Color.White, fontSize = if (compact) 17.sp else 19.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("entró ${Time.time(at)}", color = Soft, fontSize = if (compact) 14.sp else 16.sp, maxLines = 1, softWrap = false)
            }
        }
        if (working.size > maxRows) Text("y ${working.size - maxRows} más", color = Soft, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun PadCard(s: AppSettings, pin: String, keyH: Dp, onDigit: (Char) -> Unit, onDelete: () -> Unit, onDone: () -> Unit, modifier: Modifier, compact: Boolean = false) {
    Column(modifier.clip(RoundedCornerShape(28.dp)).background(Color.White.copy(alpha = 0.05f)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(28.dp))
        .padding(horizontal = if (compact) 18.dp else 30.dp, vertical = if (compact) 20.dp else 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (s.punchPinOn) {
            Text("Pon tu PIN de ponchar", color = Color.White, fontSize = if (compact) 22.sp else 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
            Text("La entrada o la salida se marca sola", color = Soft, fontSize = if (compact) 15.sp else 17.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(vertical = if (compact) 16.dp else 22.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                // 4 puntos; el PIN del administrador puede ser más largo (hasta 8) y entonces salen más.
                repeat(maxOf(4, pin.length)) { i ->
                    Box(Modifier.size(22.dp).clip(CircleShape).then(if (i < pin.length) Modifier.background(Mint) else Modifier.border(3.dp, Mint, CircleShape)))
                }
            }
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("Borrar", "0", "Listo"))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEach { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        r.forEach { k ->
                            val special = k.length > 1
                            Box(
                                Modifier.weight(1f).height(keyH).testTag("ponchador-tecla-$k").clip(RoundedCornerShape(18.dp))
                                    .background(if (k == "Listo") Green else Color.White.copy(alpha = 0.08f))
                                    .clickable { when (k) { "Borrar" -> onDelete(); "Listo" -> onDone(); else -> onDigit(k[0]) } },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(k, color = if (k == "Borrar") Color(0xFFFFB4B4) else Color.White, fontSize = if (special) 22.sp else 34.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        } else {
            Icon(Icons.Rounded.Badge, null, tint = Mint, modifier = Modifier.size(84.dp))
            Text("Muestra tu carnet a la cámara", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            Text("La entrada o la salida se marca sola", color = Soft, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
        if (s.punchQrOn && s.punchPinOn) Row(
            Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.04f)).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Badge, null, tint = Color(0xFFCFE3DE), modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(14.dp))
            Text(buildAnnotatedString {
                append("¿Tienes carnet? ")
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White)) { append("Muéstralo a la cámara") }
                append(" y listo.")
            }, color = Color(0xFFCFE3DE), fontSize = if (compact) 15.sp else 17.sp)
        }
    }
}

// ---------- Avatar y pantallas grandes ----------

@Composable
private fun Avatar(u: AppUser, photo: ImageBitmap?, size: Dp, f: Float, small: Boolean = false) {
    val (fg, bgc) = avatarColors(u.id)
    val ring = if (small) Modifier else Modifier.border((6 * f).coerceAtLeast(3f).dp, Color.White.copy(alpha = 0.33f), CircleShape)
    if (photo != null) Image(photo, u.name, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(CircleShape).then(ring))
    else Box(Modifier.size(size).clip(CircleShape).background(bgc).then(ring), contentAlignment = Alignment.Center) {
        Text(Hr.initials(u.name), color = fg, fontWeight = FontWeight.Black, fontSize = (size.value * 0.38f).sp)
    }
}

/** Pantalla de un solo color con lo suyo en el centro; [content] recibe el tamaño (1 = tableta de 1280 × 800). */
@Composable
private fun BigScreen(brush: Brush, content: @Composable ColumnScope.(Float) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(brush), contentAlignment = Alignment.Center) {
        val f = minOf(maxWidth.value / (if (maxWidth < maxHeight) 560f else 900f), maxHeight.value / 620f).coerceIn(0.5f, 1.2f)
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { content(f) }
    }
}

@Composable
private fun BigTitle(text: String, f: Float, size: Int) {
    Text(text, color = Color.White, fontSize = size.sp * f, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, lineHeight = (size * 1.12f).sp * f,
        maxLines = 3, modifier = Modifier.padding(top = 24.dp * f).widthIn(max = 980.dp))
}

@Composable
private fun KioskButton(text: String, bgc: Color, fg: Color, f: Float, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(bgc).clickable(onClick = onClick).padding(horizontal = 30.dp * f, vertical = 16.dp * f), contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontSize = 26.sp * f, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun DoneScreen(st: KioskState.Done) {
    val r = st.result
    BigScreen(if (r.entry) bg(0xFF178A62, 0xFF0A3B2E) else bg(0xFF2B5FB8, 0xFF0D2350)) { f ->
        Avatar(st.user, st.photo, 180.dp * f, f)
        BigTitle(r.title, f, 60)
        Text(r.line, color = Color.White, fontSize = 36.sp * f, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp * f))
        Text(r.badge, color = Color.White, fontSize = 26.sp * f, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(top = 20.dp * f).clip(RoundedCornerShape(99.dp)).background(if (r.ok) Color.White.copy(alpha = 0.16f) else Color(0xFFF2B649).copy(alpha = 0.32f))
                .padding(horizontal = 26.dp * f, vertical = 10.dp * f))
        Text("Vuelve sola en ${Ponchador.RETURN_MS / 1000} segundos", color = Color.White.copy(alpha = 0.7f), fontSize = 17.sp * f, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 26.dp * f))
    }
}

// ---------- La cuenta 3-2-1 con la cámara ----------

@Composable
private fun CameraScreen(st: KioskState.Camera, camera: KioskCamera?) {
    val frame = camera?.frame?.collectAsState()?.value
    BoxWithConstraints(Modifier.fillMaxSize().background(radial(Color(0xFF16353C), Ink, 0.5f, 0.2f, 0.9f)), contentAlignment = Alignment.Center) {
        val wide = maxWidth > maxHeight
        val side = if (wide) minOf(maxHeight * 0.66f, 520.dp) else minOf(maxWidth - 48.dp, maxHeight * 0.5f, 460.dp)
        val f = minOf(maxWidth.value / 900f, maxHeight.value / 620f).coerceIn(0.6f, 1.2f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Mira a la cámara", color = Color.White, fontSize = 44.sp * f, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            Text("${st.user.name} · ${if (Ponchador.isEntry(st.kind)) "Entrada" else "Salida"}", color = Soft, fontSize = 22.sp * f, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, bottom = 20.dp * f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.size(side * 0.86f, side).clip(RoundedCornerShape(32.dp)).background(Color.Black)) {
                if (frame != null) Image(frame, "Cámara", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Text("Abriendo la cámara…", color = Soft, fontSize = 17.sp, modifier = Modifier.padding(top = 12.dp))
                }
                FaceGuide(Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(92.dp * f).clip(CircleShape).background(Green.copy(alpha = 0.92f))
                    .border(4.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${st.count}", color = Color.White, fontSize = 50.sp * f, fontWeight = FontWeight.Black)
                }
            }
            Text("Pon la cara dentro del óvalo", color = Color.White.copy(alpha = 0.8f), fontSize = 19.sp * f, modifier = Modifier.padding(top = 16.dp * f))
        }
    }
}

/** El óvalo con forma de cara: afuera más oscuro y la orilla punteada. */
@Composable
private fun FaceGuide(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width * 0.58f
        val h = size.height * 0.62f
        val left = (size.width - w) / 2
        val top = size.height * 0.12f
        val oval = Path().apply { addOval(androidx.compose.ui.geometry.Rect(left, top, left + w, top + h)) }
        clipPath(oval, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.38f)) }
        drawOval(Color.White.copy(alpha = 0.9f), Offset(left, top), Size(w, h), style = Stroke(width = 5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(26f, 16f))))
        // Los hombros.
        drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(size.width * 0.12f, top + h + size.height * 0.06f), Size(size.width * 0.76f, size.height), CornerRadius(size.width * 0.3f),
            style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 16f))))
    }
}

// ---------- PIN del administrador ----------

@Composable
private fun KioskAdminDialog(title: String, message: String, onDismiss: () -> Unit, onOk: (AppUser) -> Unit) {
    val app = LocalAppState.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val lock = remember { app.repo.kioskAdminLockout() }
    // El cursor ya en el PIN: se escribe y Enter (o Aceptar).
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { field.requestFocus() } }
    fun check() {
        val t = Time.now()
        if (lock.pausedUntil(t) > 0) { error = "Demasiados intentos. Espera un minuto."; pin = ""; return }
        val u = app.repo.kioskAuthorizer(pin)
        if (u != null) { lock.ok(); onOk(u) }
        else { val (until, left) = lock.fail(t); error = if (until > 0) "Demasiados intentos. Espera un minuto." else "PIN incorrecto. Quedan $left intentos."; pin = "" }
    }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message)
                com.vitrinapos.ui.components.TextInput(pin, { pin = it.filter(Char::isDigit).take(Ponchador.MAX_ADMIN_PIN); error = null }, "PIN",
                    Modifier.fillMaxWidth().testTag("ponchador-admin-pin").focusRequester(field).onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && pin.length >= 4) { check(); true } else false
                    },
                    keyboard = androidx.compose.ui.text.input.KeyboardType.NumberPassword, visual = androidx.compose.ui.text.input.PasswordVisualTransformation(), error = error)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = pin.length >= 4, onClick = { check() }, modifier = Modifier.testTag("ponchador-admin-aceptar")) { Text("Aceptar") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- Que no se pueda salir ----------

/** El aviso de abajo en Android: 1 = la app quedó fijada; 2 = alguien quiso ir a otra app. No dice cómo salir. */
@Composable
private fun PinToast(kind: Int, modifier: Modifier) {
    val warn = kind == 2
    Row(
        modifier.testTag("ponchador-aviso-fijada").widthIn(max = 720.dp).clip(RoundedCornerShape(16.dp))
            .background(if (warn) Color(0xFFFFF4DC) else Color.White).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (warn) "🔒" else "📌", fontSize = 18.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                if (warn) {
                    append("Esta tableta es el ")
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("ponchador") }
                    append(": no se puede ir a otras apps.")
                } else withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Vitrina quedó fijada en esta tableta.") }
            },
            color = Ink, fontSize = 16.sp,
        )
    }
}

/**
 * "Este equipo es el ponchador" (computadora, "Pedir el PIN para cerrar"): Alt+F4 o la ✕ con el ponchador abierto. Cierra
 * solo con el PIN de entrar de quien autoriza (los mismos que encienden y apagan el ponchador) y con la misma pausa de 1
 * minuto tras 5 PIN malos. [onOk] recibe quién y su PIN (para anotarlo en la actividad).
 */
@Composable
private fun KioskCloseDialog(onDismiss: () -> Unit, onOk: (AppUser, String) -> Unit) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val authorizers = remember(users) { app.repo.kioskAuthorizers().sortedBy { if (it.role == Roles.ADMIN) 0 else 1 } }
    var who by remember(authorizers) { mutableStateOf(authorizers.firstOrNull()) }
    var open by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val lock = remember { app.repo.kioskAdminLockout() }
    // Si ya no queda nadie que autorice (no debería pasar: sin ellos no se enciende), no se deja la computadora trancada.
    LaunchedEffect(authorizers) { if (authorizers.isEmpty() && !PonchadorPreview.closeDialog) com.vitrinapos.platform.KioskExit.close() }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { field.requestFocus() } }
    fun check() {
        val u = who ?: return
        if (busy || pin.length < 4) return
        val t = Time.now()
        if (lock.pausedUntil(t) > 0) { error = "Demasiados intentos. Espera un minuto."; pin = ""; return }
        if (app.repo.checkPin(u, pin)) { lock.ok(); busy = true; onOk(u, pin) }
        else { val (until, left) = lock.fail(t); error = if (until > 0) "Demasiados intentos. Espera un minuto." else "PIN incorrecto. Quedan $left intentos."; pin = "" }
    }
    val red = Color(0xFFC94432)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ponchador-cerrar").widthIn(max = 480.dp),
        icon = {
            Box(Modifier.size(64.dp).clip(CircleShape).background(Color(0xFFFFF1CF)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Lock, null, tint = Color(0xFFB86E00), modifier = Modifier.size(32.dp))
            }
        },
        title = { Text("Este equipo es el ponchador", fontWeight = FontWeight.Black, textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    buildAnnotatedString {
                        append("Para cerrar Vitrina hace falta el PIN de un administrador.\nSi solo quieres marcar, toca ")
                        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Cancelar") }
                        append(".")
                    },
                    textAlign = TextAlign.Center, fontSize = 15.sp, lineHeight = 21.sp,
                )
                Box(Modifier.fillMaxWidth()) {
                    com.vitrinapos.ui.components.SelectField("Quién autoriza", who?.let { "${it.name} (${if (it.role == Roles.ADMIN) Roles.label(it.role) else "Recursos Humanos"})" } ?: "Nadie") {
                        if (authorizers.size > 1) open = true
                    }
                    androidx.compose.material3.DropdownMenu(open, { open = false }) {
                        authorizers.forEach { u ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(u.name) }, onClick = { open = false; who = u; pin = ""; error = null })
                        }
                    }
                }
                com.vitrinapos.ui.components.TextInput(pin, { pin = it.filter(Char::isDigit).take(Ponchador.MAX_ADMIN_PIN); error = null }, "PIN",
                    Modifier.fillMaxWidth().testTag("ponchador-cerrar-pin").focusRequester(field).onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { check(); true } else false
                    },
                    keyboard = androidx.compose.ui.text.input.KeyboardType.NumberPassword, visual = androidx.compose.ui.text.input.PasswordVisualTransformation(), error = error)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Button(onClick = onDismiss, modifier = Modifier.weight(1f).height(48.dp).testTag("ponchador-cerrar-cancelar"),
                        shape = RoundedCornerShape(14.dp), colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = com.vitrinapos.ui.theme.AppTheme.extra.line, contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)) {
                        Text("Cancelar", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                    androidx.compose.material3.Button(onClick = { check() }, enabled = who != null && pin.length >= 4 && !busy,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("ponchador-cerrar-ok"), shape = RoundedCornerShape(14.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = red, contentColor = Color.White)) {
                        Text("Cerrar Vitrina", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                }
                Text("Queda anotado en la actividad: quién cerró el ponchador y a qué hora.", fontSize = 12.5.sp, textAlign = TextAlign.Center,
                    color = com.vitrinapos.ui.theme.AppTheme.extra.muted)
            }
        },
        confirmButton = {},
    )
}
