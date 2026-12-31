package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.automirrored.rounded.Logout
import com.vitrinapos.net.NewBusinessRequest
import com.vitrinapos.net.BusinessChoice
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Business
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Time
import com.vitrinapos.net.ChangePasswordRequest
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.Device
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.LinkState
import com.vitrinapos.net.ResetRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

/** Qué se hace en la pantalla de cuenta de la nube. */
enum class CloudMode { LOGIN, SIGNUP, MIGRATE, FORGOT, CHOOSE, NEW_BUSINESS, BRANCH, INVITE }

/** Mensaje claro para errores de la nube. */
fun cloudError(e: Throwable): String = when (e) {
    is HttpStatusException -> e.message ?: "La nube no aceptó el pedido"
    is java.io.IOException -> "No hay conexión con la nube. Revisa el internet e intenta de nuevo."
    else -> e.message ?: "Algo salió mal"
}

private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/** Problema de la contraseña nueva (las mismas reglas que pide la nube). */
fun passwordProblem(p: String): String? = when {
    p.length < 10 -> "La contraseña lleva al menos 10 caracteres"
    !p.any(Char::isLetter) || !p.any(Char::isDigit) -> "Usa letras y números"
    else -> null
}

/** Campo de contraseña con botón para verla. */
@Composable
private fun PasswordInput(value: String, onChange: (String) -> Unit, label: String, error: String? = null) {
    var show by remember { mutableStateOf(false) }
    TextInput(
        value, { onChange(it.take(64)) }, label, keyboard = KeyboardType.Password, error = error,
        visual = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Ocultar" else "Ver") } },
    )
}

/** La marca a la izquierda de las pantallas de entrada y del PIN: el logo, qué hace la app y en qué equipos. */
@Composable
private fun BrandPanel(modifier: Modifier) {
    val white = Color.White
    Box(modifier.clipToBounds().background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF0D6B58), Color(0xFF094A3E))))
        .drawBehind {
            // Un poco de luz arriba a la derecha y un aro suave abajo (sin imágenes).
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(com.vitrinapos.ui.components.BrandGreenLight.copy(alpha = 0.9f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.85f, size.height * 0.1f), radius = size.width * 0.5f),
                radius = size.width * 0.5f, center = androidx.compose.ui.geometry.Offset(size.width * 0.85f, size.height * 0.1f))
            drawCircle(white.copy(alpha = 0.05f), radius = size.minDimension * 0.42f, center = androidx.compose.ui.geometry.Offset(size.width * 0.95f, size.height * 0.98f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.09f))
        }.padding(horizontal = 56.dp, vertical = 52.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.TopStart)) {
            com.vitrinapos.ui.components.VitrinaLogo(76.dp)
            Spacer(Modifier.width(16.dp))
            Text("Vitrina POS", color = white, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.align(Alignment.CenterStart).widthIn(max = 560.dp)) {
            Text("Tu negocio, ordenado en cualquier equipo.", color = white, fontSize = 42.sp, lineHeight = 48.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(14.dp))
            Text("Vende, controla tu inventario y tus sucursales, y factura con la DGII.", color = white.copy(alpha = 0.85f), fontSize = 18.sp, lineHeight = 26.sp)
            Spacer(Modifier.height(30.dp))
            listOf(
                Icons.Rounded.ShoppingCart to "Ventas y caja al instante",
                Icons.Rounded.Inventory2 to "Inventario y sucursales en la nube",
                Icons.Rounded.Receipt to "Facturación electrónica (e-CF)",
            ).forEach { (icon, text) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(white.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = white, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(text, color = white, fontSize = 16.sp)
                }
            }
        }
        Row(Modifier.align(Alignment.BottomStart), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Icons.Rounded.PhoneAndroid to "Celular", Icons.Rounded.DesktopWindows to "Windows", Icons.Rounded.LaptopMac to "Mac").forEach { (icon, text) ->
                Row(Modifier.clip(RoundedCornerShape(50)).background(white.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = white, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, color = white, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Marco de las pantallas de entrada: en la computadora, la marca a la izquierda y el formulario a la derecha. */
@Composable
fun EntryFrame(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        if (maxWidth >= 840.dp) Row(Modifier.fillMaxSize()) {
            BrandPanel(Modifier.weight(1f).fillMaxHeight())
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 460.dp).fillMaxHeight()) { content() } }
        } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 560.dp).fillMaxHeight()) { content() } }
    }
}

/**
 * Iniciar sesión con la cuenta del negocio, crear la cuenta, elegir el negocio, crear otro negocio,
 * pasar los datos de este equipo a la nube o recuperar la contraseña. Al terminar, este equipo trabaja con la nube.
 * [entry]: es la primera pantalla de la app (equipo nuevo o sesión cerrada).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudAccountScreen(initial: CloudMode, entry: Boolean = false, onLan: (() -> Unit)? = null, initialType: BusinessType? = null, initialBusiness: String = "", initialStep: Int = 0, onClose: () -> Unit) {
    val app = LocalAppState.current
    val graph = app.graph
    val scope = rememberSafeScope()
    var mode by remember { mutableStateOf(initial) }
    val s = app.settingsNow
    var email by remember { mutableStateOf(graph.lastAccountEmail) }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(if (initial == CloudMode.MIGRATE) app.repo.users.value.firstOrNull { it.role == com.vitrinapos.data.Roles.ADMIN }?.name.orEmpty() else "") }
    var business by remember { mutableStateOf(if (initial == CloudMode.MIGRATE) s.businessName else initialBusiness) }
    var type by remember { mutableStateOf(if (initial == CloudMode.MIGRATE) BusinessType.of(s.businessType) else initialType) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmReplace by remember { mutableStateOf(false) }
    // Ya dijo "Reemplazar": no se vuelve a preguntar (el aviso se cierra antes de seguir).
    var replaceAccepted by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf<List<BusinessChoice>>(emptyList()) }
    // Sucursal de este equipo (si el negocio tiene varias).
    var chosenBusiness by remember { mutableStateOf<Long?>(null) }
    var branchChoices by remember { mutableStateOf<List<com.vitrinapos.net.BranchInfo>>(emptyList()) }
    var chosenBranch by remember { mutableStateOf<Long?>(null) }
    var deviceName by remember { mutableStateOf(graph.deviceName) }
    // Recuperar contraseña
    var codeSent by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var newPass by remember { mutableStateOf("") }
    // La cuenta tiene una contraseña temporal (la puso el panel de Vitrina POS): se cambia al entrar.
    var mustChange by remember { mutableStateOf<String?>(null) }
    // Llegó al límite de equipos (frame C, QuitarEquipo.kt): el negocio donde pasó y "¿Cuál equipo quitas?".
    var limitHit by remember { mutableStateOf(false) }
    var limitBiz by remember { mutableStateOf<Long?>(null) }
    var removeOpen by remember { mutableStateOf(false) }
    var removeList by remember { mutableStateOf<List<com.vitrinapos.net.LoginDevice>?>(null) }
    var removeBusy by remember { mutableStateOf<String?>(null) }
    var removeError by remember { mutableStateOf<String?>(null) }

    // Planes para elegir al crear la cuenta o un negocio (un servidor anterior no los tiene: no se muestra la elección).
    var offer by remember { mutableStateOf<com.vitrinapos.net.PublicPlans?>(null) }
    var planId by remember { mutableStateOf<String?>(null) }
    var planTouched by remember { mutableStateOf(false) }
    // Asistente de 3 pasos (negocio, plan, cuenta) para crear la cuenta, pasar los datos u otro negocio.
    var wStep by remember { mutableStateOf(initialStep) }
    var annual by remember { mutableStateOf(false) }
    var offerFailed by remember { mutableStateOf(false) }
    var showCompare by remember { mutableStateOf(false) }

    val hasLocalData = !entry && (app.repo.products.value.isNotEmpty() || app.repo.db.saleQueries.selectRecent(1).executeAsList().isNotEmpty())
    val needsBusinessForm = mode == CloudMode.SIGNUP || mode == CloudMode.MIGRATE || mode == CloudMode.NEW_BUSINESS

    fun go(to: CloudMode) { mode = to; tried = false; error = null; wStep = 0; limitHit = false }

    LaunchedEffect(needsBusinessForm) {
        if (needsBusinessForm && offer == null) runCatching { withContext(app.platform.io) { CloudClient.plans(graph.cloudUrl) } }
            .onSuccess { offer = it.takeIf { o -> o.plans.isNotEmpty() }; offerFailed = offer == null }
            .onFailure { offerFailed = true }
    }
    // Sin haber tocado el plan, se sugiere el que trae lo que usa ese tipo de negocio.
    LaunchedEffect(type, offer) {
        val o = offer ?: return@LaunchedEffect
        val mine = plansFor(type, o.plans)
        if (!planTouched || mine.none { it.id == planId }) { planId = recommendedPlan(type, mine)?.id; planTouched = false }
    }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null; limitHit = false
        scope.launch {
            runCatching { withContext(app.platform.io) { block() } }
                // "‹ Volver" en "Escribe el código": queda en la pantalla de entrar, sin error.
                .onFailure { if (it !is SecondStepCancelled) { error = cloudError(it); limitHit = (it as? HttpStatusException)?.errorCode == com.vitrinapos.net.ErrorCodes.DEVICE_LIMIT } }
            busy = false; step = null
        }
    }

    suspend fun done(message: String) = withContext(kotlinx.coroutines.Dispatchers.Main) { app.toast(message); onClose() }

    /** Autoriza este equipo en el negocio elegido y recibe sus datos. Si el negocio tiene varias sucursales, primero se elige. */
    suspend fun enter(businessId: Long?, branch: Long? = null) {
        limitBiz = businessId
        if (businessId != null && branch == null) {
            val list = try { CloudClient.branches(graph.cloudUrl, email, password, businessId) }
                catch (e: HttpStatusException) { if (e.code == 404) emptyList() else throw e }
            if (list.size > 1) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    chosenBusiness = businessId; branchChoices = list; chosenBranch = list.first().id; go(CloudMode.BRANCH)
                }
                return
            }
        }
        step = "Recibiendo los datos de la nube…"
        if (deviceName.isNotBlank()) graph.setDeviceName(deviceName)
        // Con la verificación en dos pasos, aquí se pide el código (maqueta S6).
        val creds = SecondStepGate.run(choices.firstOrNull { it.id == businessId }?.name) { c, b -> graph.cloudLogin(email, password, businessId, branchId = branch, code = c, backup = b) }
        if (creds.mustChangePassword) mustChange = password else done("Listo: entraste a ${creds.businessName}")
    }

    val emailError = if (tried && !EMAIL.matches(email.trim())) "Escribe un correo válido" else null
    val passError = if (tried && (mode == CloudMode.SIGNUP || mode == CloudMode.MIGRATE)) passwordProblem(password) else if (tried && password.isBlank()) "Escribe la contraseña" else null
    val pinError = when {
        !tried -> null
        pin.length < 4 -> "El PIN lleva de 4 a 6 números"
        pin != pin2 -> "Los dos PIN no coinciden"
        else -> null
    }
    val nameError = if (tried) com.vitrinapos.data.userNameProblem(name)?.let { if (name.isBlank()) "Escribe tu nombre" else it } else null

    fun signupRequest() = SignupRequest(email.trim(), password, name.trim(), business.trim(), type?.name ?: "", pin, graph.deviceName, app.platform.platformName, planId.orEmpty(), if (annual) "anual" else "mensual")
    val planError = if (tried && offer != null && planId == null) "Elige un plan" else null

    fun submit() {
        tried = true
        when (mode) {
            CloudMode.LOGIN -> {
                if (emailError != null || password.isBlank()) return
                if (hasLocalData && !replaceAccepted) { confirmReplace = true; return }
                run {
                    step = "Entrando…"
                    // Un servidor anterior a la 1.14 no tiene la lista de negocios: se entra al único que hay.
                    val list = try { CloudClient.businesses(graph.cloudUrl, email, password) }
                        catch (e: HttpStatusException) { if (e.code == 404) listOf(BusinessChoice(0, "", "", "", 0)) else throw e }
                    if (list.size == 1 && list.first().id == 0L) { enter(null); return@run }
                    when {
                        list.isEmpty() -> throw IllegalStateException("Esta cuenta todavía no tiene negocios")
                        list.size == 1 -> { choices = list; enter(list.first().id) }
                        else -> { choices = list; withContext(kotlinx.coroutines.Dispatchers.Main) { go(CloudMode.CHOOSE) } }
                    }
                }
            }
            CloudMode.CHOOSE -> {}
            CloudMode.INVITE -> {
                if (emailError != null || code.length != 6 || password.isBlank()) return
                run {
                    step = "Activando tu acceso…"
                    SecondStepGate.run { c, b -> graph.acceptInvite(email, code, password, stepCode = c, stepBackup = b) }
                    done("Listo: ya tienes acceso con tu correo")
                }
            }
            CloudMode.BRANCH -> run { enter(chosenBusiness, chosenBranch ?: com.vitrinapos.data.MAIN_BRANCH) }
            CloudMode.SIGNUP, CloudMode.MIGRATE, CloudMode.NEW_BUSINESS -> {
                val pwdOk = if (mode == CloudMode.NEW_BUSINESS) password.isNotBlank() else passwordProblem(password) == null
                if (emailError != null || !pwdOk || nameError != null || business.isBlank() || type == null || pinError != null || planError != null) return
                if (mode == CloudMode.SIGNUP && hasLocalData && !replaceAccepted) { confirmReplace = true; return }
                run {
                    when (mode) {
                        CloudMode.MIGRATE -> { graph.migrateToCloud(signupRequest()) { step = it }; done("Tus datos ya están en la nube") }
                        CloudMode.NEW_BUSINESS -> {
                            step = "Creando el negocio…"
                            val r = NewBusinessRequest(email.trim(), password, business.trim(), type?.name ?: "", name.trim(), pin, plan = planId.orEmpty(), period = if (annual) "anual" else "mensual")
                            SecondStepGate.run(business.trim()) { c, b -> graph.cloudNewBusiness(r.copy(code = c, backup = b)) }
                            done("Negocio creado: este equipo trabaja en ${business.trim()}")
                        }
                        else -> { step = "Creando la cuenta…"; graph.cloudSignup(signupRequest()); done("Cuenta creada: este equipo trabaja con la nube") }
                    }
                }
            }
            CloudMode.FORGOT -> {
                if (emailError != null) return
                if (!codeSent) run {
                    step = "Enviando el código…"
                    CloudClient.forgotPassword(graph.cloudUrl, email.trim())
                    codeSent = true; tried = false
                } else {
                    if (code.length != 6 || passwordProblem(newPass) != null) return
                    run {
                        step = "Cambiando la contraseña…"
                        CloudClient.resetPassword(graph.cloudUrl, ResetRequest(email.trim(), code, newPass))
                        password = ""; codeSent = false; code = ""; newPass = ""; tried = false
                        mode = CloudMode.LOGIN
                        withContext(kotlinx.coroutines.Dispatchers.Main) { app.toast("Contraseña cambiada. Entra con la nueva.") }
                    }
                }
            }
        }
    }

    fun back() {
        when {
            mode == CloudMode.BRANCH -> go(if (choices.size > 1) CloudMode.CHOOSE else CloudMode.LOGIN)
            mode == CloudMode.NEW_BUSINESS -> go(CloudMode.CHOOSE)
            mode == CloudMode.FORGOT || mode == CloudMode.CHOOSE || mode == CloudMode.INVITE -> go(CloudMode.LOGIN)
            entry && mode == CloudMode.SIGNUP -> go(CloudMode.LOGIN)
            else -> onClose()
        }
    }

    if (needsBusinessForm) {
        val stepIds = if (offerFailed) listOf("negocio", "cuenta") else listOf("negocio", "plan", "cuenta")
        val cur = wStep.coerceIn(0, stepIds.lastIndex)
        val id = stepIds[cur]
        val o = offer
        val plan = o?.plans?.firstOrNull { it.id == planId }
        val mine = o?.let { plansFor(type, it.plans) }.orEmpty()
        val rec = o?.let { recommendedPlan(type, mine) }
        val steps = stepIds.map { sid ->
            when (sid) {
                "negocio" -> WizardStep("Tu negocio", type?.let { t -> listOf(business.trim(), t.title).filter { it.isNotBlank() }.joinToString(" · ") } ?: "Nombre y tipo de negocio")
                "plan" -> WizardStep("Tu plan", plan?.let { "${it.name} · ${o.trialDays} días gratis" } ?: "${o?.trialDays ?: 14} días gratis en cualquiera")
                else -> if (mode == CloudMode.NEW_BUSINESS) WizardStep("Tu acceso", "Tu nombre y PIN") else WizardStep("Tu cuenta", "Correo, contraseña y PIN")
            }
        }
        fun next() {
            tried = true
            when (id) {
                "negocio" -> if (business.isNotBlank() && type != null) { wStep = cur + 1; tried = false }
                "plan" -> if (o != null && planId != null) { wStep = cur + 1; tried = false }
                else -> submit()
            }
        }
        WizardFrame(steps, cur, onBack = if (busy) null else ({ if (cur > 0) { wStep = cur - 1; error = null; tried = false } else back() }),
            // En el celular, el botón del plan queda fijo abajo (la lista de planes se desliza).
            phoneBottom = if (id == "plan") ({
                Button(onClick = { next() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                    Text(plan?.let { "Continuar con ${planShortName(it.name)}" } ?: "Continuar", fontSize = 16.sp)
                }
                if (o != null) TextButton(onClick = { showCompare = true }, Modifier.fillMaxWidth()) { Text("Compara los planes", fontWeight = FontWeight.Bold) }
            }) else null,
            // En la computadora, "Compara los planes" y el botón quedan abajo a la vista (los planes se deslizan).
            wideBottom = if (id == "plan") ({
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, AppTheme.extra.line),
                    shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (o != null) TextButton(onClick = { showCompare = true }) { Text("Compara los planes ›", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { next() }, enabled = !busy, modifier = Modifier.height(52.dp).widthIn(min = 280.dp), shape = RoundedCornerShape(14.dp)) {
                            Text(plan?.let { "Continuar con ${planShortName(it.name)} →" } ?: "Continuar", fontSize = 16.sp)
                        }
                    }
                }
            }) else null,
        ) { wide ->
            when (id) {
                "negocio" -> {
                    WizardTitle(
                        when (mode) { CloudMode.MIGRATE -> "Pasar mis datos a la nube"; CloudMode.NEW_BUSINESS -> "Otro negocio con tu cuenta"; else -> "Cuéntanos de tu negocio" },
                        when (mode) {
                            CloudMode.MIGRATE -> "Se crea la cuenta y se suben los productos, ventas, clientes, usuarios y fotos de este equipo. Revisa tu negocio:"
                            CloudMode.NEW_BUSINESS -> "Se crea con tu misma cuenta (${email.trim()}), con su propia prueba gratis."
                            else -> "Así lo dejamos listo con lo que vas a usar."
                        }, wide,
                    )
                    Column(Modifier.widthIn(max = 760.dp)) {
                        TextInput(business, { business = it.take(60) }, "Nombre del negocio *", error = if (tried && business.isBlank()) "Escribe el nombre del negocio" else null)
                        Text("¿Qué tipo de negocio es? *", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp),
                            color = if (tried && type == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        BusinessTypeGrid(type, if (wide) 3 else 2) { type = it }
                    }
                }
                "plan" -> {
                    WizardTitle("Elige tu plan", if (rec != null && type != null) "Para ${business.trim().ifBlank { "tu negocio" }} te recomendamos el plan ${planShortName(rec.name)}." +
                        (if (wide) " Lo puedes cambiar cuando quieras." else "") else "Toca un plan para elegirlo.", wide)
                    type?.let { t -> BusinessTypeChip(t, business.trim(), Modifier.padding(bottom = 12.dp)) { wStep = 0 } }
                    if (o == null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 20.dp)) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text("Cargando los planes…", color = AppTheme.extra.muted)
                    } else {
                        // Mensual / Anual solo si hay precio anual (con los meses gratis que salen de los precios).
                        val free = planFreeMonths(mine)
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (free > 0) PeriodSwitch(annual, free) { annual = it }
                            TrialBanner(o.trialDays, short = true, modifier = Modifier.align(Alignment.CenterVertically))
                        }
                        Box(Modifier.widthIn(max = 1100.dp).padding(top = 12.dp)) {
                            PlanPicker(mine, type, if (type != null) rec else null, planId, annual && free > 0, o.trialDays, wide) { planId = it; planTouched = true }
                        }
                        planError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                    }
                }
                else -> {
                    WizardTitle(
                        when (mode) { CloudMode.MIGRATE -> "Crea la cuenta y sube tus datos"; CloudMode.NEW_BUSINESS -> "Tu acceso como administrador"; else -> "Crea tu cuenta" },
                        when (mode) {
                            CloudMode.MIGRATE -> "Los usuarios entran con el mismo PIN de siempre."
                            CloudMode.NEW_BUSINESS -> "Serás el administrador del negocio nuevo."
                            else -> "Con este correo entras desde cualquier equipo. Tus datos quedan en la nube."
                        }, wide,
                    )
                    Column(Modifier.widthIn(max = 540.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SignupSummary(type, business, plan?.name, o?.trialDays) { wStep = if (stepIds.size > 2) 1 else 0 }
                        TextInput(name, { name = it.take(40) }, if (mode == CloudMode.NEW_BUSINESS) "Tu nombre como administrador *" else "Tu nombre *", error = nameError)
                        if (mode != CloudMode.NEW_BUSINESS) {
                            TextInput(email, { email = it.trim().take(80) }, "Correo *", keyboard = KeyboardType.Email, error = emailError)
                            PasswordInput(password, { password = it }, "Contraseña (10 o más, letras y números) *", passError)
                        }
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(if (mode == CloudMode.MIGRATE) "PIN del administrador" else "PIN para entrar a la app") }
                            withStyle(SpanStyle(color = AppTheme.extra.muted, fontSize = 13.sp)) { append(" · 4 a 6 números") }
                        }, modifier = Modifier.padding(top = 4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextInput(pin, { pin = it.filter(Char::isDigit).take(6) }, "PIN *", Modifier.weight(1f),
                                keyboard = KeyboardType.NumberPassword, visual = PasswordVisualTransformation(), error = pinError)
                            TextInput(pin2, { pin2 = it.filter(Char::isDigit).take(6) }, "Repite el PIN *", Modifier.weight(1f),
                                keyboard = KeyboardType.NumberPassword, visual = PasswordVisualTransformation())
                        }
                        if (mode == CloudMode.MIGRATE) Text("Si la subida no se completa, entrarás a la cuenta con este PIN. Cuando termina, cada usuario sigue con el suyo.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp).widthIn(max = 760.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.dangerSoft).padding(12.dp))
            }
            val label = when (id) {
                "negocio" -> "Continuar"
                "plan" -> plan?.let { "Continuar con ${planShortName(it.name)}" } ?: "Continuar"
                else -> when (mode) { CloudMode.MIGRATE -> "Crear cuenta y subir mis datos"; CloudMode.NEW_BUSINESS -> "Crear negocio"; else -> "Crear cuenta y empezar" }
            }
            val button: @Composable (Modifier) -> Unit = { m ->
                Button(onClick = { next() }, enabled = !busy, modifier = m.height(54.dp), shape = RoundedCornerShape(16.dp)) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(10.dp)); Text(step ?: "Un momento…")
                    } else Text(label, fontSize = 16.sp)
                }
            }
            Spacer(Modifier.height(20.dp))
            if (wide && id == "plan") { /* El botón va abajo, siempre a la vista (wideBottom). */ }
            else if (wide) Row(Modifier.widthIn(max = if (id == "plan") 1100.dp else 760.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (cur > 0) TextButton(onClick = { wStep = cur - 1; error = null; tried = false }, enabled = !busy) { Text("← Volver", color = AppTheme.extra.muted) }
                else if (mode == CloudMode.SIGNUP) TextButton(onClick = { go(CloudMode.LOGIN) }, enabled = !busy) { Text("Ya tengo cuenta: entrar") }
                Spacer(Modifier.weight(1f))
                button(Modifier.width(300.dp))
            } else if (id != "plan") {
                button(Modifier.fillMaxWidth())
                if (id == "negocio" && mode == CloudMode.SIGNUP) TextButton(onClick = { go(CloudMode.LOGIN) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Ya tengo cuenta: entrar") }
            }
            if (id == "cuenta") Text(
                "Empiezas con ${o?.trialDays ?: 14} días gratis. Si se va el internet, sigues vendiendo.",
                fontSize = 12.sp, color = AppTheme.extra.muted, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp).widthIn(max = if (wide) 760.dp else 560.dp).fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
        }
        if (showCompare && o != null) ComparePlansDialog(plansFor(type, o.plans), type, if (type != null) rec?.id else null) { showCompare = false }
    } else EntryFrame {
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!(entry && mode == CloudMode.LOGIN)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back() }, enabled = !busy) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
                }
            } else Spacer(Modifier.height(20.dp))
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(
                    when (mode) { CloudMode.CHOOSE, CloudMode.NEW_BUSINESS -> Icons.Rounded.Business; CloudMode.BRANCH -> Icons.Rounded.Place; CloudMode.LOGIN -> if (entry) Icons.Rounded.Storefront else Icons.Rounded.Cloud; else -> Icons.Rounded.Cloud },
                    null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp),
                )
            }
            Text(
                when (mode) {
                    CloudMode.LOGIN -> if (entry) "Iniciar sesión" else "Entrar con la cuenta del negocio"
                    CloudMode.SIGNUP -> "Crear la cuenta de tu negocio"
                    CloudMode.MIGRATE -> "Pasar mis datos a la nube"
                    CloudMode.FORGOT -> "Recuperar la contraseña"
                    CloudMode.CHOOSE -> "¿Con qué negocio vas a trabajar?"
                    CloudMode.NEW_BUSINESS -> "Otro negocio con tu cuenta"
                    CloudMode.BRANCH -> "¿En qué sucursal está este equipo?"
                    CloudMode.INVITE -> "Activa tu acceso"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                when (mode) {
                    CloudMode.LOGIN -> when {
                        entry && graph.signedOut -> "Cerraste la sesión de la cuenta en este equipo. Tus datos siguen guardados en la nube."
                        entry -> "Entra con el correo y la contraseña de tu negocio."
                        else -> "Con el correo y la contraseña del dueño. Este equipo queda autorizado y recibe los datos del negocio."
                    }
                    CloudMode.SIGNUP -> "Tus datos se guardan en la nube y cada equipo entra con la cuenta del negocio. Si se va el internet, sigues vendiendo."
                    CloudMode.MIGRATE -> "Se crea la cuenta y se suben los productos, ventas, clientes, usuarios y fotos de este equipo. Los usuarios entran con el mismo PIN."
                    CloudMode.FORGOT -> if (codeSent) "Te enviamos un código de 6 números a ${email.trim()}. Vence en 30 minutos." else "Te enviaremos un código al correo de la cuenta."
                    CloudMode.CHOOSE -> "Tu correo administra varios negocios. Elige uno; para cambiar después, cierra la sesión de la cuenta."
                    CloudMode.NEW_BUSINESS -> "Se crea con la misma cuenta (${email.trim()}), con su propia prueba gratis. Tú serás su administrador."
                    CloudMode.BRANCH -> "Las ventas y el inventario de este equipo serán de esa sucursal. Después se puede cambiar en Más → Sucursales."
                    CloudMode.INVITE -> "Escribe el correo donde te llegó la invitación, el código de 6 números y una contraseña. " +
                        "Si ya tienes cuenta de Vitrina POS, usa tu contraseña de siempre."
                },
                color = AppTheme.extra.muted,
            )
            if (entry && mode == CloudMode.LOGIN && graph.signedOut) Text(
                "✓ Sesión cerrada. Para volver, entra de nuevo: los datos se descargan solos.",
                color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.okSoft).padding(12.dp),
            )

            if (mode == CloudMode.CHOOSE) {
                choices.forEach { b ->
                    AppCard(onClick = { if (!busy) run { enter(b.id) } }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Storefront, null, tint = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(
                                    (if (b.role == "Empleado") "Trabajas aquí" else "Plan ${b.planName} · ${b.devices} ${if (b.devices == 1) "equipo" else "equipos"}"),
                                    fontSize = 13.sp, color = AppTheme.extra.muted,
                                )
                            }
                            Icon(Icons.Rounded.ChevronRight, null, tint = AppTheme.extra.muted)
                        }
                    }
                }
            }

            if (mode == CloudMode.BRANCH) {
                branchChoices.forEach { b ->
                    val sel = chosenBranch == b.id
                    AppCard(onClick = { chosenBranch = b.id }, color = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Store, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b.name, fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold, fontSize = 16.sp)
                                if (b.address.isNotBlank()) Text(b.address, fontSize = 13.sp, color = AppTheme.extra.muted)
                            }
                            if (sel) Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                TextInput(deviceName, { deviceName = it.take(40) }, "Nombre de este equipo", placeholder = "Caja 2")
            }

            if ((mode == CloudMode.LOGIN || mode == CloudMode.SIGNUP || mode == CloudMode.MIGRATE || mode == CloudMode.FORGOT || mode == CloudMode.INVITE) && !(mode == CloudMode.FORGOT && codeSent)) {
                TextInput(email, { email = it.trim().take(80) }, "Correo *", keyboard = KeyboardType.Email, error = emailError)
            }
            if (mode == CloudMode.INVITE) {
                TextInput(code, { code = it.filter(Char::isDigit).take(6) }, "Código de 6 números *", keyboard = KeyboardType.Number,
                    error = if (tried && code.length != 6) "El código tiene 6 números" else null)
                PasswordInput(password, { password = it }, "Tu contraseña (8+, letras y números) *", if (tried && password.isBlank()) "Escribe la contraseña" else null)
            }
            if (mode == CloudMode.LOGIN || mode == CloudMode.SIGNUP || mode == CloudMode.MIGRATE) {
                PasswordInput(password, { password = it }, if (mode == CloudMode.LOGIN) "Contraseña *" else "Contraseña (8+, letras y números) *", passError)
            }
            if (mode == CloudMode.FORGOT && codeSent) {
                TextInput(code, { code = it.filter(Char::isDigit).take(6) }, "Código de 6 números *", keyboard = KeyboardType.Number,
                    error = if (tried && code.length != 6) "El código tiene 6 números" else null)
                PasswordInput(newPass, { newPass = it }, "Contraseña nueva *", if (tried) passwordProblem(newPass) else null)
            }

            val limitErr = error?.takeIf { limitHit && mode in setOf(CloudMode.LOGIN, CloudMode.CHOOSE, CloudMode.BRANCH) }
            if (limitErr != null) DeviceLimitError(limitErr, !busy,
                onChangePlan = { if (!app.platform.openUrl(changePlanUrl(graph.cloudUrl, email))) app.toast("No se pudo abrir el navegador") },
                onRemove = {
                    removeOpen = true; removeList = null; removeError = null
                    scope.launch {
                        runCatching { withContext(app.platform.io) { SecondStepGate.run { c, b -> CloudClient.loginDevices(graph.cloudUrl, com.vitrinapos.net.LoginDevicesRequest(email.trim(), password, limitBiz, code = c, backup = b)) } } }
                            .onSuccess { removeList = it }.onFailure { if (it is SecondStepCancelled) removeOpen = false else removeError = cloudError(it) }
                    }
                })
            else error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.dangerSoft).padding(12.dp))
            }
            if (mode == CloudMode.CHOOSE && busy) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(step ?: "Un momento…")
            }
            if (mode != CloudMode.CHOOSE) Button(onClick = { submit() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text(step ?: "Un momento…")
                } else Text(
                    when (mode) {
                        CloudMode.LOGIN -> "Entrar"
                        CloudMode.SIGNUP -> "Crear cuenta"
                        CloudMode.MIGRATE -> "Crear cuenta y subir mis datos"
                        CloudMode.NEW_BUSINESS -> "Crear negocio"
                        CloudMode.FORGOT -> if (codeSent) "Cambiar contraseña" else "Enviar código"
                        CloudMode.CHOOSE -> ""
                        CloudMode.BRANCH -> "Continuar"
                        CloudMode.INVITE -> "Activar y entrar"
                    },
                    fontSize = 16.sp,
                )
            }
            when (mode) {
                CloudMode.LOGIN -> {
                    TextButton(onClick = { go(CloudMode.FORGOT) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Olvidé mi contraseña") }
                    if (entry) {
                        HorizontalDivider(color = AppTheme.extra.line)
                        OutlinedButton(onClick = { go(CloudMode.SIGNUP) }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp), enabled = !busy) {
                            Text("¿Negocio nuevo? Crear cuenta gratis")
                        }
                        TextButton(onClick = { go(CloudMode.INVITE) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("¿Te invitaron? Activa tu acceso") }
                        Text("Prueba gratis. Funciona en celular, Windows y Mac.", fontSize = 12.sp, color = AppTheme.extra.muted)
                        if (onLan != null) TextButton(onClick = onLan, Modifier.fillMaxWidth(), enabled = !busy) {
                            Text("Conectar a un equipo principal de la red local", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                    } else if (initial != CloudMode.MIGRATE) TextButton(onClick = { go(CloudMode.SIGNUP) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("¿No tienes cuenta? Crear una") }
                }
                CloudMode.SIGNUP -> TextButton(onClick = { go(CloudMode.LOGIN) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Ya tengo cuenta: entrar") }
                CloudMode.CHOOSE -> TextButton(onClick = { go(CloudMode.NEW_BUSINESS) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Crear otro negocio con esta cuenta") }
                CloudMode.FORGOT -> if (codeSent) TextButton(onClick = { codeSent = false; code = "" }, Modifier.fillMaxWidth(), enabled = !busy) { Text("No me llegó: enviar otro") }
                else -> {}
            }
        }
    }

    if (confirmReplace) ConfirmDialog(
        "Reemplazar los datos de este equipo",
        "Este equipo ya tiene productos o ventas. Al " + (if (mode == CloudMode.LOGIN) "entrar" else "crear la cuenta") +
            " se reemplazan por los de la nube. Si quieres conservarlos, usa \"Pasar mis datos a la nube\" en Más → Trabajo en red.",
        "Reemplazar",
        onConfirm = { replaceAccepted = true; submit() },
        onDismiss = { confirmReplace = false },
        destructive = true,
    )

    if (removeOpen) RemoveDeviceDialog(removeList, removeBusy, removeError, onDismiss = { removeOpen = false }, onRemove = { d ->
        removeBusy = d.id; removeError = null
        scope.launch {
            runCatching { withContext(app.platform.io) { SecondStepGate.run { c, b -> CloudClient.removeLoginDevice(graph.cloudUrl, com.vitrinapos.net.RemoveLoginDeviceRequest(email.trim(), password, limitBiz, d.id, deviceName.ifBlank { graph.deviceName }, code = c, backup = b)) } } }
                .onSuccess {
                    removeOpen = false; app.toast("Listo: ${d.name} ya no entra")
                    // Vuelve a entrar sola, en el mismo negocio (y la sucursal que ya eligió).
                    val again = limitBiz
                    run { enter(again, if (mode == CloudMode.BRANCH) chosenBranch else null) }
                }
                .onFailure { if (it !is SecondStepCancelled) removeError = cloudError(it) }
            removeBusy = null
        }
    })

    mustChange?.let { temp ->
        ChangePasswordDialog(email.trim(), temp, title = "Pon tu contraseña", text = "Entraste con una contraseña temporal. Escribe una nueva para tu cuenta.",
            onDone = { mustChange = null; app.toast("Listo: este equipo trabaja con la nube"); onClose() })
    }
}

/** Módulos que usa cada tipo de negocio (para sugerir el plan). */
private fun modulesFor(t: BusinessType?): List<String> = if (t == null) emptyList() else listOfNotNull(
    "taller".takeIf { t.taller }, "imei".takeIf { t.imei }, "spa".takeIf { t.spa }, "carwash".takeIf { t.carwash }, "farmacia".takeIf { t.pharma }, "seguros".takeIf { t.insurance }, "variantes".takeIf { t.variants }, "cotizaciones".takeIf { t.quotes },
)

/** El primer plan (en el orden del panel) que trae todo lo que usa ese tipo de negocio; si ninguno, el más completo. */
fun recommendedPlan(t: BusinessType?, plans: List<com.vitrinapos.net.PublicPlan>): com.vitrinapos.net.PublicPlan? {
    plans.firstOrNull { it.recommended && it.kind != "GENERAL" }?.let { return it }
    val need = modulesFor(t)
    return plans.firstOrNull { p -> need.all { it in p.modules } } ?: plans.maxByOrNull { it.modules.size }
}

/** Cambiar la contraseña de la cuenta (con la actual o la temporal). */
@Composable
fun ChangePasswordDialog(email: String, current: String?, title: String = "Cambiar la contraseña", text: String = "", onDone: () -> Unit, onDismiss: (() -> Unit)? = null) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var old by remember { mutableStateOf(current.orEmpty()) }
    var new1 by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val problem = passwordProblem(new1) ?: if (new1 != new2) "Las dos contraseñas no coinciden" else null
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { onDismiss?.invoke() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (text.isNotBlank()) Text(text, color = AppTheme.extra.muted)
                if (current == null) PasswordInput(old, { old = it }, "Contraseña actual")
                PasswordInput(new1, { new1 = it }, "Contraseña nueva", if (tried) problem else null)
                PasswordInput(new2, { new2 = it }, "Repite la contraseña nueva")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = !busy, onClick = {
                tried = true
                if (problem != null || old.isBlank()) return@EnterTextButton
                if (busy) return@EnterTextButton
                busy = true
                scope.launch {
                    runCatching {
                        withContext(app.platform.io) {
                            SecondStepGate.run(confirm = true) { c, b -> CloudClient.changePassword(app.graph.cloudUrl, ChangePasswordRequest(email, old, new1, app.graph.deviceName, code = c, backup = b)) }
                        }
                    }
                        .onSuccess { app.toast("Contraseña cambiada"); onDone() }
                        .onFailure { if (it !is SecondStepCancelled) error = cloudError(it) }
                    busy = false
                }
            }) { Text("Guardar") }
        },
        dismissButton = { if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Cómo va el plan, en palabras. */
fun planStateText(p: Entitlements): String {
    val until = p.until?.let { Time.shortDate(it) }
    return when (p.state) {
        "TRIAL" -> "Prueba gratis" + (until?.let { " hasta el $it" } ?: "")
        "ACTIVE" -> "Al día" + (until?.let { " · pagado hasta el $it" } ?: "")
        // [until] es el día que venció (sin los días de gracia): se dice así para no dar una fecha equivocada.
        "GRACE" -> "Pago pendiente" + (until?.let { " · venció el $it, quedan unos días de gracia" } ?: "")
        "READ_ONLY" -> "Vencido: solo consulta"
        "SUSPENDED" -> "Suspendido"
        else -> p.state
    }
}

/** Nombre de un módulo del plan para mostrarlo. */
internal fun moduleName(m: String) = com.vitrinapos.data.PlanModules.label(m)

/** Panel de la nube (en Trabajo en red): estado, plan, equipos y salir. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudPanel() {
    val app = LocalAppState.current
    val graph = app.graph
    val cloud = graph.cloud
    val scope = rememberSafeScope()
    val meta by app.repo.meta.collectAsState()
    var confirmLeave by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<Device>?>(null) }
    var devicesError by remember { mutableStateOf<String?>(null) }
    var revoke by remember { mutableStateOf<Device?>(null) }
    var changePass by remember { mutableStateOf(false) }

    fun loadDevices() {
        val c = cloud ?: return
        scope.launch {
            runCatching { c.devices() }.onSuccess { devices = it; devicesError = null }.onFailure { devicesError = cloudError(it) }
        }
    }
    LaunchedEffect(cloud) { loadDevices() }

    if (cloud == null) {
        AppCard(color = AppTheme.extra.dangerSoft) {
            Text("No se pudo abrir la conexión con la nube en este equipo.", fontWeight = FontWeight.SemiBold)
            graph.cloudProblem?.let { Text(it, fontSize = 13.sp) }
            Text("Cierra la sesión de la cuenta y entra de nuevo con el correo del negocio: tus datos siguen guardados en la nube.",
                color = AppTheme.extra.muted, fontSize = 13.sp)
        }
        CloseAccountButton()
        return
    }
    val st by cloud.status.collectAsState()
    val plan by cloud.plan.collectAsState()
    val ex = AppTheme.extra
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (st.state == LinkState.ONLINE) Icons.Rounded.Cloud else Icons.Rounded.CloudOff, null,
                tint = if (st.state == LinkState.ONLINE) ex.ok else ex.warn, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(meta["cloud.businessName"] ?: app.settingsNow.businessName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(graph.cloudEmail.orEmpty(), fontSize = 13.sp, color = ex.muted)
            }
            when (st.state) {
                LinkState.ONLINE -> Pill("En línea", ex.ok, ex.okSoft)
                LinkState.CONNECTING -> Pill("Conectando…", ex.muted, MaterialTheme.colorScheme.surfaceContainer)
                LinkState.OFFLINE -> Pill("Sin red", ex.warn, ex.warnSoft)
                LinkState.REVOKED -> Pill("Sin acceso", ex.danger, ex.dangerSoft)
            }
        }
        if (st.lastSync > 0) Text("Última sincronización: ${Time.dateTime(st.lastSync)}", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        if (st.state == LinkState.OFFLINE && st.message.isNotBlank()) Text(st.message, fontSize = 12.sp, color = ex.warn, modifier = Modifier.padding(top = 4.dp))
    }

    plan?.let { p ->
        // El plan ahora tiene su pantalla (Configuración → Mi plan).
        AppCard(onClick = { app.open(com.vitrinapos.Screen.MyPlan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mi plan · ${p.planName}", fontWeight = FontWeight.Bold)
                    Text(planStateText(p), fontSize = 13.sp, color = when (p.state) { "GRACE" -> ex.warn; "READ_ONLY", "SUSPENDED" -> ex.danger; else -> ex.muted })
                }
                Text("Ver ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        }
    }

    SectionTitle("Equipos del negocio", action = "Actualizar", onAction = { loadDevices() })
    when {
        devicesError != null -> Text(devicesError!!, color = ex.muted, fontSize = 13.sp)
        devices == null -> Text("Cargando…", color = ex.muted, fontSize = 13.sp)
        else -> devices!!.filter { !it.revoked }.forEach { d ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Devices, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.name, fontWeight = FontWeight.SemiBold)
                        val branchList = app.repo.branches.collectAsState().value
                        Text(listOfNotNull(
                            branchList.takeIf { l -> l.count { it.active == 1L } > 1 }?.firstOrNull { it.id == d.branchId }?.name,
                            d.platform.takeIf { it.isNotBlank() }, d.lastUse?.let { "Usado ${Time.dateTime(it)}" } ?: "Sin usar todavía",
                        ).joinToString(" · "), fontSize = 12.sp, color = ex.muted)
                    }
                    if (d.id == cloud.deviceId) Pill("Este equipo", ex.ok, ex.okSoft)
                    else TextButton(onClick = { revoke = d }) { Text("Quitar", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    Text("Para agregar otro equipo, instala Vitrina POS allí y toca \"Entrar con mi cuenta\" con el correo del negocio.", fontSize = 13.sp, color = ex.muted)

    SectionTitle("Cuenta")
    OutlinedButton(onClick = { changePass = true }, Modifier.fillMaxWidth()) { Text("Cambiar la contraseña de la cuenta") }
    // Para entrar con otra cuenta u otro negocio: cerrar la sesión de la cuenta (vuelve a "Iniciar sesión").
    CloseAccountButton()
    Text("Cierra la sesión para entrar con otra cuenta u otro negocio; los datos siguen en la nube.", fontSize = 12.sp, color = AppTheme.extra.muted)
    TextButton(onClick = { confirmLeave = true }, Modifier.fillMaxWidth()) { Text("Salir de la nube y trabajar solo en este equipo", color = MaterialTheme.colorScheme.error) }

    revoke?.let { d ->
        ConfirmDialog(
            "Quitar \"${d.name}\"",
            "Ese equipo deja de tener acceso a los datos del negocio. Para volver a usarlo, hay que entrar otra vez con la cuenta.",
            "Quitar",
            onConfirm = {
                scope.launch {
                    runCatching { cloud.revokeDevice(d.id) }.onSuccess { app.toast("Equipo quitado"); loadDevices() }.onFailure { app.toast(cloudError(it)) }
                }
            },
            onDismiss = { revoke = null },
            destructive = true,
        )
    }
    if (confirmLeave) ConfirmDialog(
        "Salir de la nube",
        "Este equipo deja de recibir los cambios y se queda trabajando solo con una copia de los datos de este momento. " +
            (if (app.repo.pendingSales.value > 0) "Tiene cambios sin enviar: conéctalo a internet antes de salir. " else "") +
            // Nómina y cédulas en un equipo compartido: sin alguien de Recursos Humanos en el equipo, la copia no las trae.
            (if (com.vitrinapos.net.HrSync.missing(app.repo, com.vitrinapos.data.HrPrivacy.FULL))
                "La copia no trae los salarios, las cédulas ni la nómina de los empleados (solo llegan con alguien de Recursos Humanos en el equipo). " else "") +
            "Para volver, entra otra vez con la cuenta.",
        "Salir",
        onConfirm = { graph.leaveCloud(); app.toast("Este equipo ahora trabaja solo") },
        onDismiss = { confirmLeave = false },
        destructive = true,
    )
    if (changePass) ChangePasswordDialog(graph.cloudEmail.orEmpty(), null, onDone = { changePass = false }, onDismiss = { changePass = false })
}

/** Aviso en Inicio cuando el plan de la nube está por vencer o vencido. */
@Composable
fun PlanBanner() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud ?: return
    val p = cloud.plan.collectAsState().value ?: return
    val ex = AppTheme.extra
    // Se acaba de aprobar el pago con la app abierta: en vez del aviso rojo, uno verde que se quita solo (o al tocarlo).
    val paid = cloud.paidNotice.collectAsState().value
    if (paid != null && p.state == "ACTIVE") {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ex.okSoft)
                .then(Modifier.border(1.dp, ex.ok.copy(alpha = 0.35f), RoundedCornerShape(14.dp)))
                .clickable { cloud.dismissPaidNotice() }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).testTag("aviso-pago-recibido"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("✅ ¡Pago recibido! " + (if (cloud.paidReactivated) "Tu negocio se reactivó y está pagado" else "Tu plan está al día") + (if (paid > 0) " hasta el ${planDate(paid)}." else "."),
                color = ex.ok, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
            Icon(androidx.compose.material.icons.Icons.Rounded.Close, "Quitar el aviso", tint = ex.ok.copy(alpha = 0.7f), modifier = Modifier.padding(6.dp).size(18.dp))
        }
        return
    }
    // Aviso 7 días antes de que termine la prueba o lo pagado, con el botón para pagar (2.8).
    val left = p.until?.let { kotlin.math.ceil((it - Time.now()) / 86_400_000.0).toInt() } ?: 99
    val what = if (p.state == "TRIAL") "Tu prueba gratis" else "Tu plan"
    val (text, fg, bg) = when (p.state) {
        "GRACE" -> Triple("El plan venció. ${planStateText(p)}.", ex.warn, ex.warnSoft)
        "READ_ONLY" -> Triple("El plan venció: puedes consultar, pero no registrar ventas. Paga para seguir vendiendo.", ex.danger, ex.dangerSoft)
        // Suspendido: la tarjeta roja de arriba de todo en Inicio ([SuspendedHomeCard]).
        "SUSPENDED" -> return
        "TRIAL", "ACTIVE" -> {
            if (left > 7) return
            Triple(if (left <= 0) "$what termina hoy." else "$what termina en $left ${if (left == 1) "día" else "días"}.", ex.warn, ex.warnSoft)
        }
        else -> return
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(vertical = 4.dp))
        if (p.state != "SUSPENDED" && app.can(com.vitrinapos.data.Permission.SETTINGS)) Button(
            onClick = { app.open(com.vitrinapos.Screen.PayPlan) }, shape = RoundedCornerShape(12.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ex.cta, contentColor = ex.onCta),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) { Text("Pagar", fontWeight = FontWeight.Bold) }
    }
}

/** Negocio, sucursal y cuenta de este equipo (arriba de "¿Quién va a usar la app?"). */
@Composable
fun AccountBar() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud ?: return
    val st by cloud.status.collectAsState()
    val meta by app.repo.meta.collectAsState()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (st.state == LinkState.OFFLINE) Icons.Rounded.CloudOff else Icons.Rounded.Cloud, null,
            tint = if (st.state == LinkState.OFFLINE) AppTheme.extra.warn else AppTheme.extra.ok, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        val branchName = app.repo.branches.collectAsState().value.let { l -> if (l.count { it.active == 1L } > 1) l.firstOrNull { it.id == app.repo.branchId }?.name else null }
        Text(listOfNotNull(meta["cloud.businessName"] ?: app.settings.businessName, branchName).joinToString(" · "), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
        Text(app.graph.cloudEmail.orEmpty(), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
    }
}

/** Botón rojo "Cerrar sesión de la cuenta" (solo en equipos que trabajan con la nube). */
@Composable
fun CloseAccountButton(modifier: Modifier = Modifier.fillMaxWidth(), outlined: Boolean = true) {
    val app = LocalAppState.current
    if (!app.graph.inCloud) return
    if (outlined) OutlinedButton(
        onClick = { app.askCloseAccount = true }, modifier = modifier.height(50.dp), shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
    ) {
        Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(8.dp))
        Text("Cerrar sesión de la cuenta", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
    } else TextButton(onClick = { app.askCloseAccount = true }, modifier = modifier) {
        Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(8.dp))
        Text("Cerrar sesión de la cuenta", color = MaterialTheme.colorScheme.error)
    }
}

/**
 * "Cerrar sesión de la cuenta": explica que los datos siguen en la nube y, si hay ventas sin enviar,
 * no deja cerrar hasta enviarlas.
 */
@Composable
fun CloseAccountDialog() {
    val app = LocalAppState.current
    if (!app.askCloseAccount) return
    val scope = rememberSafeScope()
    var pending by remember { mutableStateOf(app.graph.unsentSales()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun close() { app.askCloseAccount = false }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (pending > 0) "Primero hay que enviar $pending ${if (pending == 1L) "cambio" else "cambios"}" else "¿Cerrar la sesión de la cuenta?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pending > 0) Text(
                    "Este equipo tiene $pending ${if (pending == 1L) "cambio hecho" else "cambios hechos"} sin internet que todavía no llegan a la nube. " +
                        "Conéctate a internet para enviarlos; si cierras ahora se perderían.",
                    color = AppTheme.extra.warn, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(12.dp),
                ) else {
                    Text("• Tus datos NO se borran: siguen guardados en la nube.")
                    Text("• Se quita la copia de este equipo, para que nadie más los vea aquí.")
                    Text("• Al volver a entrar con tu correo, todo se descarga de nuevo solo.")
                    Text("• Así también puedes entrar a otro negocio en este equipo.")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (pending > 0) TextButton(enabled = !busy, onClick = {
                if (busy) return@TextButton
                busy = true; error = null
                scope.launch {
                    pending = withContext(app.platform.io) { app.graph.sendPendingNow() }
                    busy = false
                    if (pending > 0) error = "Todavía no hay conexión con la nube. Revisa el internet e intenta otra vez."
                }
            }) { Text("Enviar ahora") }
            else TextButton(enabled = !busy, onClick = {
                if (busy) return@TextButton
                busy = true; error = null
                scope.launch {
                    runCatching { withContext(app.platform.io) { app.graph.signOutAccount() } }
                        .onSuccess { app.signedOutReset(); close() }
                        .onFailure { error = cloudError(it); pending = app.graph.unsentSales() }
                    busy = false
                }
            }) { Text("Cerrar sesión", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { close() }) { Text("Cancelar") } },
    )
}
