package com.vitrinapos

import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.DeliveryDining
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CardMembership
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.PlatformBackHandler
import com.vitrinapos.platform.rememberPrinterPermission
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.screens.*
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.VitrinaTheme
import com.vitrinapos.ui.components.touchVerticalScroll

private data class NavItem(val screen: Screen, val label: String, val icon: ImageVector)

/**
 * La barra de abajo del celular y la tableta: siempre 5, con "Vender" justo al centro (maqueta maq-cuenta, B). A la izquierda
 * Inicio y Catálogo; a la derecha el cuarto lugar y Más. El cuarto lugar, en orden: "Por cobrar" (el celular que cobra los
 * pedidos, que abajo se llama "En caja"), "Taller" (si el negocio lo tiene) y si no, "Ventas". Si a un usuario le falta permiso para alguno, entra el
 * siguiente que sí pueda ver (Clientes, Reportes…) para que Vender no se corra. Lo que no cabe sigue en Más.
 */
private fun bottomNav(charges: Boolean, taller: Boolean, allowed: (Screen) -> Boolean): List<NavItem> {
    // Íconos de línea (Outlined), de una sola familia y un mismo grosor (maqueta maq-inicio-reglas).
    val sell = NavItem(Screen.Pos, "Vender", Icons.Outlined.ShoppingCart)
    val more = NavItem(Screen.More, "Más", Icons.Outlined.MoreHoriz)
    val left = listOf(NavItem(Screen.Home, "Inicio", Icons.Outlined.Home), NavItem(Screen.Catalog, "Catálogo", Icons.Outlined.GridView))
    val fourth = listOfNotNull(
        NavItem(Screen.OrdersToCharge, "En caja", Icons.AutoMirrored.Outlined.ReceiptLong).takeIf { charges },
        NavItem(Screen.Taller, "Taller", Icons.Outlined.Build).takeIf { taller },
        NavItem(Screen.SalesHistory, "Ventas", Icons.AutoMirrored.Outlined.ReceiptLong),
    )
    // Los que entran si a un usuario le falta permiso para uno de arriba.
    val spare = listOf(NavItem(Screen.Clients, "Clientes", Icons.Outlined.People), NavItem(Screen.Reports, "Reportes", Icons.Outlined.BarChart))
    if (!allowed(sell.screen)) return (left + fourth + spare + more).filter { allowed(it.screen) }.distinctBy { it.screen }.take(5)
    val pool = (left + fourth + spare).filter { allowed(it.screen) }.distinctBy { it.screen }.toMutableList()
    fun take(prefer: List<NavItem>): NavItem? = (prefer.firstOrNull { it in pool } ?: pool.firstOrNull())?.also { pool.remove(it) }
    val l1 = take(left.take(1)); val l2 = take(left.drop(1))
    val r1 = take(fourth)
    val r2 = if (allowed(more.screen)) more else take(emptyList())
    return listOfNotNull(l1, l2, sell, r1, r2)
}

/** Lo que sale abajo (pantalla y nombre), para las pruebas. */
internal fun bottomNavLabels(charges: Boolean, taller: Boolean, allowed: (Screen) -> Boolean = { true }): List<String> =
    bottomNav(charges, taller, allowed).map { it.label }

private val sideItems = listOf(
    NavItem(Screen.Home, "Inicio", Icons.Rounded.Home),
    NavItem(Screen.Pos, "Vender", Icons.Rounded.ShoppingCart),
    // Vender y cobrar en caja: los pedidos que esperan en la caja y los pagados por entregar (solo con el modo encendido).
    NavItem(Screen.OrdersToCharge, "Pedidos en caja", Icons.Rounded.ReceiptLong),
    NavItem(Screen.OrdersToDeliver, "Por entregar", Icons.Rounded.Inventory2),
    // Pedidos a domicilio (77): solo con el módulo encendido.
    NavItem(Screen.Deliveries, "A domicilio", Icons.Rounded.DeliveryDining),
    NavItem(Screen.Catalog, "Catálogo", Icons.Rounded.GridView),
    NavItem(Screen.Taller, "Taller", Icons.Rounded.Build),
    // Fiados de equipos (88): con el módulo encendido (o si ya hay fiados).
    NavItem(Screen.Fiados, "Fiados de equipos", Icons.Rounded.PhoneAndroid),
    NavItem(Screen.Clients, "Clientes", Icons.Rounded.People),
    NavItem(Screen.Quotes, "Cotizaciones", Icons.Rounded.Description),
    NavItem(Screen.Suppliers, "Proveedores", Icons.Rounded.LocalShipping),
    NavItem(Screen.SalesHistory, "Ventas", Icons.AutoMirrored.Rounded.ReceiptLong),
    NavItem(Screen.WashHome, "Lavadero", Icons.Rounded.LocalCarWash),
    NavItem(Screen.SpaHome, "Masajes", Icons.Rounded.Spa),
    NavItem(Screen.Agenda, "Agenda", Icons.Rounded.CalendarMonth),
    NavItem(Screen.Spa, "Masajes", Icons.Rounded.Spa),
    NavItem(Screen.Memberships, "Membresías", Icons.Rounded.CardMembership),
    NavItem(Screen.Receivables, "Cuentas por cobrar", Icons.Rounded.AccountBalanceWallet),
    NavItem(Screen.Payables, "Por pagar", Icons.Rounded.ReceiptLong),
    NavItem(Screen.GiftCards, "Tarjetas de regalo", Icons.Rounded.CardGiftcard),
    NavItem(Screen.Reports, "Reportes", Icons.Rounded.BarChart),
    NavItem(Screen.Labels, "Etiquetas", Icons.Rounded.QrCode2),
    NavItem(Screen.Employees, "Recursos Humanos", Icons.Rounded.Badge),
    NavItem(Screen.Banks, "Caja y bancos", Icons.Rounded.AccountBalance),
    NavItem(Screen.PharmaTv, "Pantalla para clientes", Icons.Rounded.Tv),
    NavItem(Screen.Network, "Trabajo en red", Icons.Rounded.Lan),
    NavItem(Screen.Settings, "Configuración", Icons.Rounded.Settings),
    // Inventario, Actividad, Usuarios, Facturación, Respaldo y lo demás.
    NavItem(Screen.More, "Más", Icons.Rounded.MoreHoriz),
)

/** Pantallas que ocupan todo el alto (sin barra de pestañas). */

/** Lo que un negocio de un solo módulo no usa: no se muestra en su menú (queda en "Otras funciones" si es un módulo). */
private fun hiddenFor(type: String, s: Screen): Boolean =
    // Agenda, paquetes y membresías están dentro del módulo Masajes (en su propio menú).
    s == Screen.Agenda || s == Screen.Spa || s == Screen.Memberships || when (type) {
        com.vitrinapos.data.BusinessType.CARWASH.name -> s == Screen.Taller || s == Screen.Quotes || s == Screen.Labels || s == Screen.GiftCards
        com.vitrinapos.data.BusinessType.SPA.name -> s == Screen.Taller || s == Screen.Labels
        else -> false
    }

@Composable
fun App(graph: AppGraph, onReady: (AppState) -> Unit = {}) {
    // Lo que la app hace por su cuenta (avisos, revisiones) nunca la cierra: si falla, se anota y sigue.
    val scope = rememberCoroutineScope {
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> runCatching { com.vitrinapos.data.CrashLog.record(e) }; e.printStackTrace() }
    }
    val app = remember(graph) { AppState(graph, scope).also(onReady) }
    // El carrito queda guardado en el equipo: si Android cierra la app, la venta no se pierde.
    LaunchedEffect(app) { CartKeeper.keep(app) }
    // Venta al por mayor (85): el carrito pone y quita los precios por mayor solo.
    LaunchedEffect(app) { app.keepWholesale() }
    // Modo ponchador (60): las fotos de las marcas de más de 90 días se borran solas (al abrir y una vez al día).
    LaunchedEffect(app) {
        while (true) {
            runCatching { kotlinx.coroutines.withContext(graph.platform.io) { com.vitrinapos.data.Ponchador.purgePhotos(app.repo) } }
            kotlinx.coroutines.delay(24 * 3_600_000L)
        }
    }
    app.requestPrinterPermission = rememberPrinterPermission()
    // Tema (2.5): el que eligió este equipo, o el del sistema al día aunque la app esté abierta.
    val systemFlow = remember(graph) { graph.platform.systemDark() }
    val systemDark = systemFlow?.collectAsState()?.value ?: androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (app.settings.themeMode) {
        com.vitrinapos.ui.theme.ThemeModes.LIGHT -> false
        com.vitrinapos.ui.theme.ThemeModes.DARK -> true
        else -> systemDark
    }
    SideEffect { com.vitrinapos.ui.theme.ThemeState.dark = dark }
    // Pantalla táctil de la computadora: arrastrar con el dedo desliza las listas (Automático: si Windows dice que hay).
    val touchScreen = remember(graph) { graph.platform.hasTouchScreen() }
    val touchOn = com.vitrinapos.ui.components.TouchScroll.resolve(app.settings.touchMode, touchScreen)
    SideEffect { com.vitrinapos.ui.components.TouchScroll.enabled = touchOn }
    VitrinaTheme(dark) {
        CompositionLocalProvider(LocalAppState provides app) {
            val settings = app.settings
            val users by app.repo.users.collectAsState()
            val current = app.user
            var unlocked by remember { mutableStateOf(false) }
            var connecting by remember { mutableStateOf(false) }
            // Plan de la nube: al cambiar, se vuelven a revisar los módulos permitidos.
            graph.cloud?.plan?.collectAsState()
            // La sesión del usuario venció en la nube y no se pudo renovar: se pide el PIN otra vez.
            LaunchedEffect(graph.cloud) {
                graph.cloud?.needPin?.collect { app.lockNow(); app.toast("Vuelve a escribir tu PIN") }
            }
            // Los que entran con PIN (un empleado sin entrada al programa nunca sale aquí).
            val activeUsers = com.vitrinapos.data.Hr.loginUsers(users)
            // Si cambian los datos del usuario (rol, activo) se usan los nuevos; si lo desactivan, sale.
            LaunchedEffect(users) {
                val u = app.repo.currentUser.value ?: return@LaunchedEffect
                app.repo.currentUser.value = activeUsers.firstOrNull { it.id == u.id }
            }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                com.vitrinapos.ui.screens.CloseAccountDialog()
                com.vitrinapos.ui.screens.SwitchBusinessDialog()
                // "Escribe el código" de la verificación en dos pasos (encima de todo, la pida quien la pida).
                com.vitrinapos.ui.screens.SecondStepHost()
                when {
                    app.cloudEntry != null -> com.vitrinapos.ui.screens.CloudAccountScreen(app.cloudEntry!!, onClose = { app.cloudEntry = null })
                    connecting -> NetworkScreen(onClose = { connecting = false })
                    // Equipo nuevo o sesión de la cuenta cerrada: primero se inicia sesión con la cuenta del negocio.
                    !settings.onboarded -> com.vitrinapos.ui.screens.CloudAccountScreen(
                        com.vitrinapos.ui.screens.CloudMode.LOGIN, entry = true, onLan = { connecting = true }, onClose = {},
                    )
                    // Modo ponchador (60): sin nadie que haya entrado, solo la pantalla de marcar (se sale con el PIN del administrador).
                    app.kiosk -> com.vitrinapos.ui.screens.PonchadorKiosk()
                    activeUsers.isNotEmpty() && current == null -> LoginScreen(activeUsers)
                    activeUsers.isEmpty() && settings.pin.isNotBlank() && !unlocked -> LockScreen(settings.pin) { unlocked = true }
                    else -> {
                        // Bloqueo por inactividad (solo con usuarios): cualquier toque o tecla cuenta como uso.
                        LaunchedEffect(settings.lockMinutes, current?.id) {
                            app.lastActivity = com.vitrinapos.data.Time.now()
                            while (true) {
                                kotlinx.coroutines.delay(10_000)
                                val mins = app.settingsNow.lockMinutes
                                if (mins > 0 && app.repo.currentUser.value != null &&
                                    com.vitrinapos.data.Time.now() - app.lastActivity > mins * 60_000L) app.lockNow()
                            }
                        }
                        Box(
                            Modifier.fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                            app.lastActivity = com.vitrinapos.data.Time.now()
                                        }
                                    }
                                }
                                .onPreviewKeyEvent { app.lastActivity = com.vitrinapos.data.Time.now(); false },
                        ) {
                            // Pedidos a domicilio (77): el mensajero solo ve Mis entregas y Mi cuadre.
                            if (current?.role == com.vitrinapos.data.Roles.COURIER) com.vitrinapos.ui.screens.CourierShell(app)
                            // Masajes (96): con "Solo mi agenda", la terapeuta solo ve Mi agenda.
                            else if (com.vitrinapos.data.SpaMine.only(current)) com.vitrinapos.ui.screens.MiAgendaShell(app)
                            else MainShell(app)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainShell(app: AppState) {
    // "Atrás" del teléfono: un paso arriba dentro de una sección; en una pestaña principal, el primer toque avisa y el
    // segundo (antes de 2 segundos) lo deja al sistema, que sale de la app.
    PlatformBackHandler(enabled = !app.exitArmed || app.canGoBack) { app.backKey() }
    if (app.exitArmed) LaunchedEffect(Unit) { kotlinx.coroutines.delay(2_000); app.exitArmed = false }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(1_500); app.showUpdateOutcome() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(4_000); app.autoCheckUpdates() }
    // Versión mínima obligatoria: lo que pide la nube (llega con los cambios y queda guardado en el equipo) y si ya no
    // deja cobrar. Se revisa también cada minuto: la fecha puede llegar con la app abierta.
    val cloudNow = app.graph.cloud
    LaunchedEffect(cloudNow) {
        val c = cloudNow ?: return@LaunchedEffect
        launch { c.required.collect { app.minVersion = it; app.applyVersionGate() } }
        launch { c.mustUpdate.collect { app.cloudBlocked = it; app.applyVersionGate() } }
    }
    // Sin nube (datos solo en este equipo o en la red local): la misma versión mínima, preguntada a la página pública.
    val inCloudNow = app.graph.inCloud
    LaunchedEffect(inCloudNow, app.repo) { if (!inCloudNow) app.watchLocalMinVersion() }
    // Temporadas: el diseño de fechas especiales del carrito (se pone y se quita solo, también sin internet).
    LaunchedEffect(app.repo) { app.watchSeasons() }
    LaunchedEffect(Unit) {
        while (true) { app.versionClock = com.vitrinapos.data.Time.now(); app.applyVersionGate(); kotlinx.coroutines.delay(60_000) }
    }
    val gate = app.versionGate
    if (app.minVersionNotice && gate == com.vitrinapos.data.MinVersion.Gate.WARN) com.vitrinapos.ui.screens.MinVersionDialog(app)
    val mods = app.settings
    // El plan de la nube también decide qué se ve: si cambia (o llega después de abrir), se revisa la pantalla abierta.
    val planNow = app.graph.cloud?.plan?.collectAsState()?.value
    LaunchedEffect(mods.modTaller, mods.modQuotes, mods.modLabels, mods.modImei, mods.modCarwash, mods.modSpa, mods.modPharma, mods.modInsurance, planNow, app.usedNow, app.fiadosOnNow) {
        if (!app.moduleOn(app.tab)) app.selectTab(Screen.Home)
        if (app.stack.any { !app.moduleOn(it) }) app.selectTab(Screen.Home)
    }
    // Categorías repetidas sin productos (dos "20"): se quitan solas, una vez, cuando entra alguien que puede borrar registros.
    LaunchedEffect(app.user?.id) { kotlinx.coroutines.delay(3_000); app.cleanDuplicateCategories() }
    // Lo que quedó encendido de otro tipo de negocio se apaga una sola vez al abrir el negocio (ver AppGraph.fitTypeIfHolder).
    // Taller en la nube: la llave de los enlaces de las órdenes (WhatsApp y QR del recibo) se pide una vez si falta.
    LaunchedEffect(app.graph.cloud, mods.modTaller, mods.repairOnline) { app.ensureRepairKey() }
    // Fiados de equipos: la página del cliente usa la misma llave de los enlaces.
    val fiadoConf by app.repo.fiadoConf.collectAsState()
    LaunchedEffect(app.graph.cloud, fiadoConf.on) { app.ensureFiadoKey() }
    if (app.workspace == com.vitrinapos.ui.Workspace.CARWASH) {
        LaunchedEffect(Unit) { app.watchWashOpen() }
        LaunchedEffect(app.graph.cloud) { app.loadBookingBase() }
        // En el lavadero, el lector de códigos abre el turno del ticket sin tocar "Escanear".
        val scanScope = rememberCoroutineScope()
        androidx.compose.runtime.DisposableEffect(Unit) {
            com.vitrinapos.ui.moduleScan = { app.washScanOpen = true }
            val stop = com.vitrinapos.ui.ScanWedge.listen { code ->
                if (!com.vitrinapos.data.Washes.looksLikeCode(code) && !com.vitrinapos.data.Bookings.looksLikeCode(code) && com.vitrinapos.data.WashMembers.codeIn(code) == null) false
                else { scanScope.launch { if (app.openWashByCode(code)) app.washScanOpen = false }; true }
            }
            onDispose { stop(); com.vitrinapos.ui.moduleScan = null }
        }
    }
    if (app.washScanOpen) com.vitrinapos.ui.screens.WashScanDialog(app)
    if (app.workspace == com.vitrinapos.ui.Workspace.PHARMACY) LaunchedEffect(Unit) { app.watchExpiringLots() }
    // Pantalla para clientes: la compra que se está cobrando sale en la TV (solo si está encendida).
    LaunchedEffect(Unit) { app.tvLive.run() }
    // Vender y cobrar en caja: este equipo entra a la lista de equipos y, si es el principal de la red (o trabaja solo),
    // vence los pedidos que pasaron su hora (en la nube lo hace la nube).
    val oldPrincipal by app.repo.oldPrincipal.collectAsState()
    LaunchedEffect(mods.ordersOn, app.user?.id, oldPrincipal) { if (mods.ordersOn) app.registerOrderStation() }
    // Áreas del negocio: este equipo entra a la lista de "¿Qué área usa cada equipo?" (con todas las áreas).
    LaunchedEffect(mods.areasOn, app.user?.id, oldPrincipal) { if (mods.areasOn) app.registerAreaDevice() }
    LaunchedEffect(mods.ordersOn) {
        while (mods.ordersOn) {
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.repo.expireOrdersDue() } }
            kotlinx.coroutines.delay(60_000)
        }
    }
    // Báscula que escribe como teclado: lo que escribe (rápido y con Enter) es el peso, no va al buscador.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val mine: (String) -> Boolean = { text ->
            if (app.scaleLiveOn() && app.liveScale.typed(text, app.settingsNow)) { app.scaleTyped = text to com.vitrinapos.data.Time.now(); true } else false
        }
        com.vitrinapos.ui.ScanWedge.weight = mine
        // Solo se quita si sigue siendo el de esta pantalla (al volver a armar la app, el nuevo ya está puesto).
        onDispose { if (com.vitrinapos.ui.ScanWedge.weight === mine) com.vitrinapos.ui.ScanWedge.weight = null }
    }
    if (app.typingWeight) com.vitrinapos.ui.screens.TypeWeightDialog()
    // Masajes: el código de una reserva ("R-7K3P") pasado por el lector abre la reserva.
    if (app.workspace == com.vitrinapos.ui.Workspace.SPA) {
        val spaScope = rememberCoroutineScope()
        androidx.compose.runtime.DisposableEffect(Unit) {
            val stop = com.vitrinapos.ui.ScanWedge.listen { code ->
                if (!com.vitrinapos.data.Bookings.looksLikeCode(code)) false else { spaScope.launch { app.openWashByCode(code) }; true }
            }
            onDispose { stop() }
        }
    }
    // Reservas en línea: el número en el menú y el aviso con sonido cuando llega una.
    if (com.vitrinapos.data.BookingKind.all.any { com.vitrinapos.data.Bookings.moduleOn(mods, it) && com.vitrinapos.data.Bookings.conf(mods, it).on })
        LaunchedEffect(app.user?.id) { app.watchBookings() }
    app.bookingShown?.let { com.vitrinapos.ui.screens.BookingDialog(app, it) }
    // Pedidos a domicilio: el aviso con sonido cuando llega un pedido nuevo de otro equipo.
    if (mods.modDelivery) LaunchedEffect(app.user?.id) { com.vitrinapos.ui.screens.watchDeliveries(app) }
    // Un lavadero (o un centro de masajes) abre directo en su módulo.
    // Farmacia, lavadero y masajes: siempre en su módulo (también si cambia el plan o se enciende el módulo).
    val closedWs = app.closedWorkspace(mods)
    // El módulo de antes: si el negocio deja de ser farmacia, lavadero o masajes (p. ej. el tipo cambió desde el panel), sale de él.
    val lastClosed = remember { arrayOfNulls<com.vitrinapos.ui.Workspace>(1) }
    LaunchedEffect(closedWs, planNow) {
        if (closedWs != null && app.workspace != closedWs) app.enterClosedWorkspace()
        // Dejó de ser un negocio de un solo módulo (cambió el plan, el tipo o se apagó): vuelve al programa completo.
        else if (closedWs == null) app.leftClosedWorkspace(lastClosed[0])
        lastClosed[0] = closedWs
    }
    LaunchedEffect(app.user?.id) {
        // Negocio de un solo módulo: al cambiar de usuario, si no puede ver la pestaña abierta, va a su inicio.
        if (closedWs != null) { if (app.stack.isEmpty() && !app.allows(app.tab)) app.selectTab(Screen.Home); return@LaunchedEffect }
        if (app.tab != Screen.Home || app.stack.isNotEmpty()) return@LaunchedEffect
        when {
            mods.businessType == com.vitrinapos.data.BusinessType.CARWASH.name && mods.modCarwash && app.allows(Screen.WashHome) -> app.selectTab(Screen.WashHome)
            mods.businessType == com.vitrinapos.data.BusinessType.SPA.name && mods.modSpa && app.allows(Screen.SpaHome) -> app.selectTab(Screen.SpaHome)
            mods.businessType == com.vitrinapos.data.BusinessType.PHARMACY.name && app.pharmaOn(mods) && app.allows(Screen.PharmaHome) -> app.selectTab(Screen.PharmaHome)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        SideEffect { app.narrow = !wide }
        // En el celular la barra de abajo se ve en toda pantalla que se abre desde ella o desde el menú (Ventas, Reportes,
        // Clientes…): así siempre se puede ir a otra parte. Las que se abren encima de otra (una venta, un formulario) no.
        val showBar = !wide && app.stack.isEmpty()
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                val ws = app.workspace
                if (showBar) { if (ws != null) com.vitrinapos.ui.ModuleBottomBar(app, ws) else BottomBar(app) }
            },
        ) { pad ->
            // En el celular, la barra de pestañas ya deja espacio para la barra del sistema.
            val sides = if (showBar) WindowInsetsSides.Top + WindowInsetsSides.Horizontal
            else WindowInsetsSides.Top + WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
            Row(Modifier.fillMaxSize().padding(pad).windowInsetsPadding(WindowInsets.safeDrawing.only(sides))) {
                app.labelPrompt?.let { LabelPromptDialog(it) }
                com.vitrinapos.ui.screens.ScaleSendAskHost()
                com.vitrinapos.ui.screens.DeliverTogetherAskHost()
                if (app.showUpdate) UpdateDialog(app)
                if (app.confirmLeave) {
                    // A dónde se iba (una pestaña del menú) o null (volver atrás); se lee antes de que "Cancelar" lo borre.
                    val target = app.leaveTo
                    com.vitrinapos.ui.components.ConfirmDialog(
                        "Salir sin guardar", "Tienes cambios sin guardar en esta pantalla. Si sales, se pierden.", "Salir sin guardar",
                        onConfirm = { app.confirmLeave = true; if (target != null) app.selectTab(target) else app.back() },
                        onDismiss = { app.confirmLeave = false; app.leaveTo = null }, destructive = true,
                    )
                }
                app.unitPicker?.let { com.vitrinapos.ui.screens.UnitPickerDialog(it) }
                app.askPricePicker?.let { pid -> com.vitrinapos.ui.screens.AskPriceCartSheet(pid) }
                app.variantPicker?.let { com.vitrinapos.ui.screens.VariantPickerDialog(it) }
                com.vitrinapos.ui.screens.ScaleDialogs()
                app.packPicker?.let { com.vitrinapos.ui.screens.PackPickerDialog(it, app.packPickerQty) { app.packPicker = null; app.packPickerQty = null } }
                app.unknownCode?.let { com.vitrinapos.ui.screens.UnknownCodeDialog(it) }
                val ws = app.workspace
                // La pantalla de turnos para la TV ocupa todo (sin menús).
                val kiosk = app.current == Screen.WashTv
                // En un módulo: su menú siempre a la vista y el del programa escondido (sale por el borde o con "Menú").
                // Farmacia, lavadero y masajes: solo el menú de su módulo (sin el del programa).
                val closed = app.closedWorkspace(app.settings)
                if (!kiosk && wide && closed == null && (ws == null || app.menuPinned)) SideBar(app)
                if (!kiosk && wide && closed == null && ws != null && !app.menuPinned) com.vitrinapos.ui.EdgeReveal(app)
                if (!kiosk && wide && ws != null) com.vitrinapos.ui.ModuleSideBar(app, ws)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // "Solo ver": esta versión ya no cobra (versión mínima obligatoria).
                    if (gate == com.vitrinapos.data.MinVersion.Gate.BLOCKED && app.viewOnly) com.vitrinapos.ui.screens.ViewOnlyStrip(app)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        // Cada pestaña y cada pantalla abierta guarda lo suyo (dónde iba la lista, la búsqueda, el filtro):
                        // al volver se queda donde estaba. Las pestañas lo guardan mientras la app esté abierta; una pantalla
                        // que se cerró lo olvida (si se abre otra vez, empieza nueva).
                        val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                        val stackKeys = app.stack.mapIndexed { i, s -> placeKey(i, s) }
                        val known = remember { mutableSetOf<String>() }
                        LaunchedEffect(stackKeys) {
                            (known - stackKeys.toSet()).forEach { places.removeState(it) }
                            known.clear(); known.addAll(stackKeys)
                        }
                        AnimatedContent(
                            targetState = Shown(stackKeys.lastOrNull() ?: placeKey(-1, app.tab), app.current),
                            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                            contentKey = { it.key },
                            label = "screen",
                        ) { shown -> places.SaveableStateProvider(shown.key) { ScreenContent(shown.screen, wide) } }
                    }
                }
            }
            // El menú del programa por encima (en la computadora desde el borde; en el celular desde "Menú").
            if (app.workspace != null && (!(wide && app.menuPinned) || app.closedWorkspace(app.settings) != null) && app.current != Screen.WashTv) Box(Modifier.fillMaxSize().padding(pad)) {
                val ws = app.workspace
                if (!wide && ws != null) com.vitrinapos.ui.ModuleMenuOverlay(app, ws)
                if (app.closedWorkspace(app.settings) == null) com.vitrinapos.ui.MainMenuOverlay(app) { SideBar(app) }
            }
        }
        // Los avisos ("Guardado", "No se pudo…"): una pastilla arriba al centro, debajo de la barra de estado y de la barra de
        // arriba de la pantalla. Abajo no: ahí están "Cobrar" y la barra de pestañas.
        // "Guardando…" va ahí mismo, debajo del aviso (si hay uno): nunca se tapan entre ellos ni tapan "Cobrar".
        Column(
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            com.vitrinapos.ui.components.ToastHost(app.snackbar)
            com.vitrinapos.ui.components.SavingPill(app.repo.working)
        }
        // Ya pasó la fecha de la versión mínima: la pantalla de actualizar tapa la app (salvo en "Solo ver").
        if (gate == com.vitrinapos.data.MinVersion.Gate.BLOCKED && !app.viewOnly) com.vitrinapos.ui.screens.UpdateRequiredScreen(app)
    }
}

/** Lo que se ve en el centro: la pantalla y la llave con que guarda su lugar ([placeKey]). */
private data class Shown(val key: String, val screen: Screen)

/** La llave del lugar de una pantalla: la pestaña ([index] -1) o la pantalla abierta en esa posición. */
internal fun placeKey(index: Int, s: Screen): String = if (index < 0) "tab:$s" else "open:$index:$s"

@Composable
fun ScreenContent(screen: Screen, wide: Boolean) {
    val app = LocalAppState.current
    // 1.87: lo que el plan no trae sale con el candado ("Disponible en el plan …"), no escondido.
    app.planLock(screen)?.let { PlanLockedScreen(it); return }
    if (!app.allows(screen)) { NoAccessScreen(); return }
    when (screen) {
        Screen.Home -> when (LocalAppState.current.let { it.closedWorkspace(it.settings) }) {
            com.vitrinapos.ui.Workspace.PHARMACY -> com.vitrinapos.ui.screens.PharmaHomeScreen()
            com.vitrinapos.ui.Workspace.CARWASH -> com.vitrinapos.ui.screens.WashHomeScreen()
            com.vitrinapos.ui.Workspace.SPA -> com.vitrinapos.ui.screens.SpaHomeScreen()
            null -> HomeScreen()
        }
        Screen.Catalog -> CatalogScreen()
        Screen.Pos -> PosScreen(wide)
        Screen.Clients -> ClientsScreen()
        Screen.More -> MoreScreen()
        Screen.Taller -> TallerScreen()
        is Screen.RepairReceive -> RepairReceiveScreen(screen.id, screen.reentryOf, screen.returnKind)
        is Screen.RepairDeliver -> RepairDeliverScreen(screen.id)
        is Screen.RepairDeliverMany -> com.vitrinapos.ui.screens.RepairDeliverManyScreen(screen.ids)
        Screen.RepairStatuses -> RepairStatusesScreen()
        Screen.Fiscal -> FiscalScreen()
        Screen.FiscalEmitter -> FiscalEmitterScreen()
        Screen.FiscalCert -> FiscalCertScreen()
        Screen.FiscalDgii -> FiscalWizardScreen()
        is Screen.FiscalDgiiStep -> FiscalWizardScreen(screen.n)
        Screen.PurchaseEcf -> PurchaseEcfScreen()
        Screen.DgiiReports -> DgiiReportsScreen()
        Screen.PayOnline -> PayOnlineScreen()
        Screen.ScaleLabels -> ScaleLabelsScreen()
        Screen.ScaleDevice -> ScaleDeviceScreen()
        Screen.ScaleSend -> com.vitrinapos.ui.screens.ScaleSendScreen()
        Screen.Employees -> EmployeesScreen()
        Screen.Accounting -> AccountingScreen()
        is Screen.YearClose -> com.vitrinapos.ui.screens.YearCloseScreen(screen.year, screen.part)
        Screen.EmployeeAdvances -> AdvancesScreen()
        Screen.EmployeeVacations -> VacationsScreen()
        is Screen.EmployeeAttendance -> EmployeeAttendanceScreen(screen.id)
        is Screen.EmployeeForm -> com.vitrinapos.ui.screens.EmployeeFormScreen(screen.id)
        is Screen.EmployeeFile -> com.vitrinapos.ui.screens.EmployeeFileScreen(screen.id, screen.tab)
        Screen.PonchadorSettings -> com.vitrinapos.ui.screens.PonchadorSettingsScreen()
        Screen.PunchPhotos -> com.vitrinapos.ui.screens.PunchPhotosScreen()
        Screen.MyLeave -> com.vitrinapos.ui.screens.MyLeaveScreen()
        is Screen.Severance -> SeveranceScreen(screen.id)
        Screen.PaymentsReceived -> PaymentsReceivedScreen()
        is Screen.Dgii606 -> Dgii606Screen(screen.year, screen.month)
        Screen.FiscalSequences -> FiscalSequencesScreen()
        Screen.FiscalDocs -> FiscalDocsScreen()
        Screen.FiscalServices -> FiscalServicesScreen()
        Screen.FiscalReceived -> FiscalReceivedScreen()
        is Screen.FiscalReceivedDetail -> FiscalReceivedDetailScreen(screen.id)
        is Screen.EcfGoods -> com.vitrinapos.ui.screens.EcfGoodsScreen(screen.id)
        is Screen.UserDetail -> UserDetailScreen(screen.id)
        is Screen.RepairDetail -> RepairDetailScreen(screen.id)
        Screen.WorkshopReport -> com.vitrinapos.ui.screens.WorkshopReportScreen()
        is Screen.ProductForm -> ProductFormScreen(screen.id, screen.presetCode, screen.copyOf, screen.weighed)
        Screen.Checkout -> CheckoutScreen()
        Screen.OrderNew -> OrderNewScreen()
        is Screen.OrderSent -> OrderSentScreen(screen.uid)
        Screen.OrdersToCharge -> OrdersToChargeScreen(wide)
        is Screen.OrderDetail -> OrderDetailScreen(screen.id)
        Screen.OrdersToDeliver -> OrdersToDeliverScreen()
        Screen.OrderSettings -> OrderSettingsScreen()
        Screen.AreaSettings -> com.vitrinapos.ui.screens.AreaSettingsScreen()
        Screen.LoyaltySettings -> com.vitrinapos.ui.screens.LoyaltySettingsScreen()
        Screen.WholesaleSettings -> com.vitrinapos.ui.screens.WholesaleSettingsScreen()
        Screen.StaffCardSettings -> com.vitrinapos.ui.screens.StaffCardSettingsScreen()
        Screen.MiCarnet -> com.vitrinapos.ui.screens.MiCarnetScreen()
        Screen.Authorizations -> com.vitrinapos.ui.screens.AuthorizationsScreen()
        is Screen.SaleDetail -> SaleDetailScreen(screen.id)
        is Screen.PdfViewer -> com.vitrinapos.ui.screens.PdfViewerScreen(screen.path, screen.title)
        Screen.SalesHistory -> SalesHistoryScreen()
        is Screen.ClientForm -> ClientFormScreen(screen.id)
        is Screen.ClientDetail -> ClientDetailScreen(screen.id)
        Screen.Suppliers -> SuppliersScreen()
        Screen.Envases -> com.vitrinapos.ui.screens.EnvasesScreen()
        Screen.Deliveries -> com.vitrinapos.ui.screens.DeliveriesScreen(wide)
        is Screen.DeliveryForm -> com.vitrinapos.ui.screens.DeliveryFormScreen(screen.id)
        is Screen.DeliveryDetail -> com.vitrinapos.ui.screens.DeliveryDetailScreen(screen.id)
        Screen.ShopSettings -> com.vitrinapos.ui.screens.ShopSettingsScreen(wide)
        Screen.CatalogSettings -> com.vitrinapos.ui.screens.CatalogOnlineScreen(wide)
        Screen.Spa -> SpaScreen()
        Screen.Agenda -> AgendaScreen()
        is Screen.AppointmentForm -> AppointmentFormScreen(screen.id, screen.clientId, screen.packageId, screen.day, screen.copyOf)
        is Screen.AppointmentDetail -> AppointmentDetailScreen(screen.id)
        Screen.AgendaReminders -> AgendaRemindersScreen()
        is Screen.GiftCard -> GiftCardScreen(screen.packageId)
        Screen.SpaSetup -> com.vitrinapos.ui.screens.SpaSetupScreen()
        Screen.GiftCards -> com.vitrinapos.ui.screens.GiftCardsScreen()
        is Screen.GiftBatchForm -> com.vitrinapos.ui.screens.GiftBatchFormScreen(screen.id, screen.from)
        is Screen.GiftBatchDetail -> com.vitrinapos.ui.screens.GiftBatchDetailScreen(screen.id)
        is Screen.GiftRedeem -> com.vitrinapos.ui.screens.GiftRedeemScreen(screen.code)
        Screen.Payables -> com.vitrinapos.ui.screens.PayablesScreen()
        Screen.Memberships -> com.vitrinapos.ui.screens.MembershipsScreen()
        is Screen.Warehouses -> com.vitrinapos.ui.screens.WarehousesScreen(screen.tab)
        is Screen.MoveStock -> com.vitrinapos.ui.screens.MoveStockScreen(screen.from, screen.to, screen.productId, screen.qty)
        is Screen.PayableDetail -> com.vitrinapos.ui.screens.PayableDetailScreen(screen.id)
        is Screen.PayableForm -> com.vitrinapos.ui.screens.PayableFormScreen(screen.id)
        is Screen.SessionTicket -> SessionTicketScreen(screen.id)
        Screen.Receivables -> ReceivablesScreen()
        is Screen.DebtForm -> com.vitrinapos.ui.screens.DebtFormScreen(screen.kind, screen.clientId)
        is Screen.DebtDetail -> com.vitrinapos.ui.screens.DebtDetailScreen(screen.id)
        Screen.Fiados -> com.vitrinapos.ui.screens.FiadosScreen()
        is Screen.FiadoNew -> com.vitrinapos.ui.screens.FiadoNewScreen(screen.productId)
        is Screen.FiadoDetail -> com.vitrinapos.ui.screens.FiadoDetailScreen(screen.id)
        Screen.FiadoReports -> com.vitrinapos.ui.screens.FiadoReportsScreen()
        Screen.FiadoSettings -> com.vitrinapos.ui.screens.FiadoSettingsScreen()
        Screen.FiadoRoute -> com.vitrinapos.ui.screens.FiadoRouteScreen()
        Screen.WhatsAppSettings -> com.vitrinapos.ui.screens.WhatsAppSettingsScreen()
        Screen.PayPlan -> com.vitrinapos.ui.screens.PayPlanScreen()
        Screen.MyPlan -> com.vitrinapos.ui.screens.MyPlanScreen()
        Screen.ChangePlan -> com.vitrinapos.ui.screens.ChangePlanScreen()
        Screen.Insurance -> com.vitrinapos.ui.screens.InsuranceScreen()
        Screen.Expiry -> com.vitrinapos.ui.screens.ExpiryScreen()
        Screen.ControlledBook -> com.vitrinapos.ui.screens.ControlledBookScreen()
        Screen.Reorder -> com.vitrinapos.ui.screens.ReorderScreen()
        is Screen.Production -> com.vitrinapos.ui.screens.ProductionScreen(screen.produce)
        is Screen.InsurerClaims -> com.vitrinapos.ui.screens.InsurerClaimsScreen(screen.insurerId)
        is Screen.InsuranceClaimDetail -> com.vitrinapos.ui.screens.InsuranceClaimDetailScreen(screen.claimId)
        is Screen.SettingsSection -> SettingsScreen(screen.key)
        Screen.SpaHome -> com.vitrinapos.ui.screens.SpaHomeScreen()
        Screen.PharmaHome -> com.vitrinapos.ui.screens.PharmaHomeScreen()
        Screen.PharmaTv -> com.vitrinapos.ui.screens.PharmaTvScreen()
        Screen.WashHome -> com.vitrinapos.ui.screens.WashHomeScreen()
        Screen.WashBoard -> com.vitrinapos.ui.screens.WashBoardScreen()
        is Screen.WashTicketForm -> com.vitrinapos.ui.screens.WashTicketFormScreen(screen.id, screen.plate)
        is Screen.WashTicketDetail -> com.vitrinapos.ui.screens.WashTicketDetailScreen(screen.id)
        Screen.WashServices -> com.vitrinapos.ui.screens.WashServicesScreen()
        Screen.WashSetup -> com.vitrinapos.ui.screens.WashSetupScreen()
        is Screen.Bookings -> com.vitrinapos.ui.screens.BookingsScreen(screen.kind)
        Screen.WashTv -> com.vitrinapos.ui.screens.WashTvScreen()
        Screen.WashWashers -> com.vitrinapos.ui.screens.WashersScreen()
        Screen.WashVehicles -> com.vitrinapos.ui.screens.WashVehiclesScreen()
        is Screen.WashVehicle -> com.vitrinapos.ui.screens.WashVehicleScreen(screen.plate)
        Screen.WashReports -> com.vitrinapos.ui.screens.WashReportsScreen()
        Screen.WashMembers -> com.vitrinapos.ui.screens.WashMembersScreen()
        Screen.WashPlans -> com.vitrinapos.ui.screens.WashPlansScreen()
        Screen.WashMembersReport -> com.vitrinapos.ui.screens.WashMembersReportScreen()
        is Screen.BookingForm -> com.vitrinapos.ui.screens.BookingFormScreen(screen.kind)
        is Screen.CreditReceipt -> CreditReceiptScreen(screen.number)
        is Screen.SupplierForm -> SupplierFormScreen(screen.id)
        Screen.Quotes -> QuotesScreen()
        is Screen.QuoteEditor -> QuoteEditorScreen(screen.id, screen.clientId)
        Screen.Settings -> SettingsScreen()
        Screen.Reports -> ReportsScreen()
        Screen.Categories -> CategoriesScreen()
        Screen.Promotions -> com.vitrinapos.ui.screens.PromotionsScreen()
        Screen.PromoReport -> com.vitrinapos.ui.screens.PromoReportScreen()
        is Screen.StockEntry -> com.vitrinapos.ui.screens.PurchaseFormScreen(screen.supplierId, screen)
        is Screen.ReceiveGoods -> com.vitrinapos.ui.screens.ReceiveGoodsScreen(screen.orderId, screen.supplierId)
        Screen.MeatIntake -> com.vitrinapos.ui.screens.MeatIntakeScreen()
        Screen.MeatPieces -> com.vitrinapos.ui.screens.MeatPiecesScreen()
        is Screen.MeatBreakdown -> com.vitrinapos.ui.screens.MeatBreakdownScreen(screen.pieceId)
        Screen.Inventory -> com.vitrinapos.ui.screens.InventoryScreen()
        Screen.Activity -> com.vitrinapos.ui.screens.ActivityScreen()
        is Screen.MergeProducts -> com.vitrinapos.ui.screens.MergeProductsScreen(screen.productId)
        Screen.ImportProducts -> com.vitrinapos.ui.screens.ImportProductsScreen()
        Screen.ScanCreate -> com.vitrinapos.ui.screens.ScanCreateScreen()
        is Screen.LoadTemplate -> com.vitrinapos.ui.screens.LoadTemplateScreen(screen.preset)
        Screen.SetPrices -> com.vitrinapos.ui.screens.SetPricesScreen()
        Screen.ProductSheet -> com.vitrinapos.ui.screens.ProductSheetScreen()
        Screen.ExportProducts -> com.vitrinapos.ui.screens.ExportProductsScreen()
        Screen.Purchases -> com.vitrinapos.ui.screens.PurchasesScreen()
        is Screen.PurchaseDetail -> com.vitrinapos.ui.screens.PurchaseDetailScreen(screen.id)
        Screen.StockCount -> com.vitrinapos.ui.screens.StockCountScreen()
        is Screen.StockCountDetail -> com.vitrinapos.ui.screens.StockCountDetailScreen(screen.id)
        is Screen.Kardex -> com.vitrinapos.ui.screens.KardexScreen(screen.productId)
        Screen.ImeiSearch -> com.vitrinapos.ui.screens.ImeiSearchScreen()
        is Screen.ProductUnits -> com.vitrinapos.ui.screens.ProductUnitsScreen(screen.productId)
        is Screen.SaleReturn -> com.vitrinapos.ui.screens.SaleReturnScreen(screen.saleId)
        Screen.ChangeVouchers -> com.vitrinapos.ui.screens.ChangeVouchersScreen()
        is Screen.ChangeVoucherDetail -> com.vitrinapos.ui.screens.ChangeVoucherDetailScreen(screen.code)
        Screen.Cash -> CashScreen()
        Screen.Banks -> BanksScreen(wide)
        is Screen.BankAccount -> BankAccountScreen(screen.id)
        is Screen.CardDeposit -> com.vitrinapos.ui.screens.CardDepositScreen(screen.id, wide)
        is Screen.BankRecon -> com.vitrinapos.ui.screens.BankReconScreen(screen.id, wide)
        Screen.MoneyFlow -> com.vitrinapos.ui.screens.MoneyFlowScreen(wide)
        Screen.StockMoves -> StockMovesScreen()
        Screen.Network -> NetworkScreen()
        Screen.Branches -> com.vitrinapos.ui.screens.BranchesScreen()
        Screen.Transfers -> com.vitrinapos.ui.screens.TransfersScreen()
        Screen.NewTransfer -> com.vitrinapos.ui.screens.NewTransferScreen()
        is Screen.BranchDetail -> com.vitrinapos.ui.screens.BranchDetailScreen(screen.id)
        Screen.Users -> UsersScreen()
        Screen.Labels -> LabelsScreen()
        Screen.LabelDesigner -> LabelDesignerScreen()
        Screen.LabelPrinter -> LabelPrinterScreen()
        is Screen.Scanner -> ScannerScreen(screen.mode)
    }
}

@Composable
private fun BottomBar(app: AppState) {
    val ex = AppTheme.extra
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(70.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mods = app.settings // se vuelve a dibujar al cambiar los módulos
            bottomNav(app.chargesOrders(mods), app.sees(com.vitrinapos.data.Feature.TALLER, mods), app::allows).forEach { item ->
                val selected = app.tab == item.screen && app.stack.isEmpty()
                val isSell = item.screen == Screen.Pos
                Column(
                    Modifier.weight(1f).fillMaxHeight().then(if (isSell) Modifier else Modifier.clip(RoundedCornerShape(14.dp))).clickable { app.selectTab(item.screen) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (isSell) {
                        // En Inicio, con la caja cerrada, lo principal es "Abrir caja": Vender queda en gris con borde.
                        val quiet = com.vitrinapos.ui.screens.HomeFocus.cashFirst && app.tab == Screen.Home && app.stack.isEmpty()
                        val bg = if (quiet) MaterialTheme.colorScheme.surfaceVariant else if (selected) ex.cta else MaterialTheme.colorScheme.primary
                        // El contador va fuera del botón para que no lo corte su borde redondeado.
                        Box(Modifier.size(52.dp, 46.dp)) {
                            Box(
                                Modifier.align(Alignment.BottomCenter).size(44.dp)
                                    .then(if (quiet) Modifier.border(1.dp, ex.line, RoundedCornerShape(16.dp)) else Modifier.shadow(8.dp, RoundedCornerShape(16.dp), ambientColor = bg, spotColor = bg))
                                    .clip(RoundedCornerShape(16.dp)).background(bg),
                                contentAlignment = Alignment.Center,
                            ) { Icon(item.icon, item.label, tint = if (quiet) ex.ink else Color.White, modifier = Modifier.size(24.dp)) }
                            val count = app.cart.size
                            if (count > 0) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).size(18.dp).clip(RoundedCornerShape(9.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.primary else ex.cta),
                                    contentAlignment = Alignment.Center,
                                ) { Text(count.toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(item.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (selected) ex.cta else ex.muted)
                    } else {
                        val color = if (selected) MaterialTheme.colorScheme.primary else ex.muted
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        ) { Icon(item.icon, item.label, tint = color, modifier = Modifier.size(24.dp)) }
                        Spacer(Modifier.height(2.dp))
                        Text(item.label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = color)
                    }
                }
            }
        }
    }
}

@Composable
private fun SideBar(app: AppState) {
    val ex = AppTheme.extra
    val s = app.settings
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.width(220.dp).fillMaxHeight()) {
        Column(Modifier.fillMaxHeight()) {
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).then(Modifier.testTag("menu-lateral")).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.padding(8.dp, 8.dp, 8.dp, 18.dp), verticalAlignment = Alignment.CenterVertically) {
                // Con logo (maqueta maq-cuenta, A1): el logo en su cuadro blanco y el nombre del negocio como lo principal.
                val logo = com.vitrinapos.ui.components.rememberBusinessLogo()
                if (logo != null) com.vitrinapos.ui.components.BusinessLogoTile(logo, 46.dp, outlined = true) else Avatar(s.businessName, 38.dp, square = true)
                Spacer(Modifier.width(10.dp))
                Column {
                    if (logo != null) Text(s.businessName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    else {
                        Text("Vitrina POS", style = MaterialTheme.typography.titleMedium)
                        Text(s.businessName, style = MaterialTheme.typography.bodySmall, color = ex.muted, maxLines = 1)
                    }
                    app.graph.cloud?.let { c ->
                        val st by c.status.collectAsState()
                        val online = st.state == com.vitrinapos.net.LinkState.ONLINE
                        Text(if (online) "● Nube · en línea" else "● Nube · sin conexión", fontSize = 11.sp, color = if (online) ex.ok else ex.warn, maxLines = 1)
                    }
                    if (app.graph.cloud == null && app.graph.inCloud) Text("● Nube · desconectada", fontSize = 11.sp, color = ex.danger, maxLines = 1)
                }
            }
            // Sucursal de este equipo (si el negocio tiene más de una).
            val branchList = app.repo.branches.collectAsState().value
            if (branchList.count { it.active == 1L } > 1) app.repo.thisBranch?.let { b ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { if (app.allows(Screen.Branches)) app.open(Screen.Branches) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Store, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(b.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                }
                Spacer(Modifier.height(6.dp))
            }
            app.repo.fiadoConf.collectAsState().value // el menú se vuelve a dibujar al encender o apagar Fiados de equipos
            sideItems.filter { (app.sees(com.vitrinapos.data.Feature.TALLER, s) || it.screen != Screen.Taller) && (app.sees(com.vitrinapos.data.Feature.QUOTES, s) || it.screen != Screen.Quotes) && (app.sees(com.vitrinapos.data.Feature.LABELS, s) || it.screen != Screen.Labels) &&
                (it.screen != Screen.OrdersToCharge || app.chargesOrders(s)) && (it.screen != Screen.OrdersToDeliver || app.deliversOrders(s)) &&
                (it.screen != Screen.Deliveries || app.sees(com.vitrinapos.data.Feature.DELIVERY, s)) && !hiddenFor(s.businessType, it.screen) && app.allows(it.screen) }
                .forEach { item ->
                val selected = app.tab == item.screen
                val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else ex.muted
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { app.selectTab(item.screen) }.padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.vitrinapos.ui.theme.AppIcon(item.icon, null, 21.dp, fallback = fg)
                    Spacer(Modifier.width(12.dp))
                    Text(item.label, color = fg, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f))
                    if (item.screen == Screen.Pos && app.cart.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(app.cart.size.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ex.cta).padding(horizontal = 7.dp, vertical = 2.dp))
                    }
                    if (item.screen == Screen.OrdersToCharge) {
                        val open by app.repo.openOrders.collectAsState()
                        val n = open.count { it.branchId == app.repo.branchId }
                        if (n > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(n.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ex.cta).padding(horizontal = 7.dp, vertical = 2.dp))
                        }
                    }
                    // Pedidos a domicilio: los nuevos que nadie ha empezado a preparar.
                    if (item.screen == Screen.Deliveries) com.vitrinapos.ui.screens.DeliveryNavBadge()
                    // Recursos Humanos: los pedidos de permisos y vacaciones por aprobar.
                    if (item.screen == Screen.Employees) {
                        val n = com.vitrinapos.ui.screens.pendingLeaves(app)
                        if (n > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text(n.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ex.cta).padding(horizontal = 7.dp, vertical = 2.dp))
                        }
                    }
                    // Caja y bancos: las transferencias que esperan que alguien confirme que llegaron.
                    if (item.screen == Screen.Banks) {
                        val pending by app.repo.pendingTransfers.collectAsState()
                        if (pending > 0 && app.can(com.vitrinapos.data.Permission.BANKS)) {
                            Spacer(Modifier.width(6.dp))
                            Text(pending.toString(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ex.cta).padding(horizontal = 7.dp, vertical = 2.dp))
                        }
                    }
                }
            }
            // Lo que el plan no incluye: con candado, para que sepan que existe y cómo activarlo.
            val locked = com.vitrinapos.ui.lockedFeatures(app)
            if (locked.isNotEmpty()) {
                var ask by remember { mutableStateOf<com.vitrinapos.ui.LockedFeature?>(null) }
                Text("OTRAS FUNCIONES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ex.muted.copy(alpha = 0.7f),
                    modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp))
                locked.forEach { f -> com.vitrinapos.ui.LockedRow(f) { ask = f } }
                ask?.takeIf { it.module in com.vitrinapos.data.PlanModules.NEW_187 }?.let { f -> PlanLockDialog(f.module) { ask = null } }
                ask?.takeIf { it.module !in com.vitrinapos.data.PlanModules.NEW_187 }?.let { f ->
                    com.vitrinapos.ui.components.AppAlertDialog(
                        onDismissRequest = { ask = null },
                        icon = { Icon(Icons.Rounded.Lock, null) },
                        title = { Text(f.label) },
                        text = { Text("Esta función no está incluida en tu plan. Puedes ver cuánto cuesta y activarla cuando quieras.") },
                        confirmButton = {
                            com.vitrinapos.ui.components.EnterButton(onClick = { ask = null; app.mainMenuOpen = false; app.open(Screen.ChangePlan) }) { Text("Ver precio y activar") }
                        },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { ask = null }) { Text("Ahora no") } },
                    )
                }
            }
        }
            // Tema de este equipo (2.5): Sistema · Claro · Oscuro, siempre a la vista.
            com.vitrinapos.ui.components.ThemeSelector(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp))
            // Quién está usando la app, siempre visible al pie. Al tocarlo: Cambiar de usuario / Cerrar sesión de la cuenta.
            val me = app.user
            if (me != null) Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp)) {
                var menu by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { menu = true }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.vitrinapos.ui.components.UserAvatar(me.name, app.repo.users.collectAsState().value.firstOrNull { it.id == me.id }?.photo ?: me.photo, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(me.name, fontWeight = FontWeight.SemiBold, maxLines = 1, fontSize = 14.sp)
                        Text(com.vitrinapos.data.Roles.label(me.role), fontSize = 11.sp, color = ex.muted, maxLines = 1)
                    }
                    Icon(if (menu) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess, "Opciones de la sesión", tint = ex.muted)
                }
                androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    app.graph.cloudEmail?.takeIf { app.graph.inCloud }?.let {
                        Text(it, fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Cambiar de usuario", fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Rounded.SwitchAccount, null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = { menu = false; app.logout() },
                    )
                    if (app.graph.inCloud && app.graph.memberUserId == null) androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Cambiar de negocio", fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary) },
                        onClick = { menu = false; app.askSwitchBusiness = true },
                    )
                    if (app.graph.inCloud) androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Cerrar sesión de la cuenta", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; app.askCloseAccount = true },
                    )
                }
            }
        }
    }
}

/** Pantalla para cuando el usuario no tiene permiso. */
@Composable
private fun NoAccessScreen() {
    val app = LocalAppState.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Rounded.Lock, null, tint = AppTheme.extra.muted, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text("No tienes acceso a esta sección", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text("Pídele al administrador que te dé el permiso en Configuración → Usuarios y PIN.", color = AppTheme.extra.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        androidx.compose.material3.OutlinedButton(onClick = { if (app.stack.isNotEmpty()) app.back() else app.selectTab(Screen.Home) }) { Text("Volver") }
    }
}

/** Aviso de versión nueva: Actualizar (descarga e instala) o Cerrar. */
@Composable
fun UpdateDialog(app: AppState) {
    val u = app.update ?: return
    val handoff = app.updateHandoff
    val busy = app.updateProgress != null || (handoff != null && !handoff.needsConfirm)
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) app.dismissUpdate() },
        title = { Text(if (u.important) "Actualización importante" else "Actualización disponible") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Vitrina POS ${u.version} ya está lista. Tienes la ${AppInfo.VERSION}.")
                if (u.notes.isNotBlank()) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Text(u.notes, Modifier.heightIn(max = 220.dp).touchVerticalScroll(rememberScrollState()).padding(12.dp), fontSize = 13.sp)
                }
                if (handoff == null && u.size > 0) Text("Descarga de ${"%.1f".format(u.size / 1_048_576.0)} MB. Tus datos no se tocan.", fontSize = 12.sp, color = AppTheme.extra.muted)
                app.updateProgress?.let { p ->
                    androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text("Descargando… ${(p * 100).toInt()} %", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                // Actualizar sin pasos: qué pasa al terminar de bajar, y luego "Instalando…" (maqueta maq-actualizar).
                val note = handoff?.note ?: app.platform.updateAutoNote?.takeIf { app.updateMessage == null }
                if (handoff != null) androidx.compose.material3.LinearProgressIndicator(progress = { 1f }, modifier = Modifier.fillMaxWidth())
                if (note != null) Surface(shape = RoundedCornerShape(10.dp), color = AppTheme.extra.ok.copy(alpha = 0.12f), modifier = Modifier.testTag("aviso-actualizar-solo")) {
                    Text(note, Modifier.padding(horizontal = 12.dp, vertical = 9.dp), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                app.updateMessage?.let { Text(it, color = AppTheme.extra.warn, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (handoff?.needsConfirm == true) androidx.compose.material3.Button(onClick = { app.continueUpdateHandoff() }, modifier = Modifier.testTag("actualizar-seguir")) { Text("Seguir") }
            else androidx.compose.material3.Button(onClick = { app.installUpdate() }, enabled = !busy) { Text(if (app.updateMessage != null) "Intentar de nuevo" else "Actualizar") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { app.updateHandoff = null; app.dismissUpdate() }, enabled = !busy) { Text("Cerrar") } },
    )
}
