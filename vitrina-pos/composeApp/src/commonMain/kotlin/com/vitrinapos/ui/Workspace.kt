package com.vitrinapos.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.Medication
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CardMembership
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.ViewKanban
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.offers
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.ui.components.touchVerticalScroll

/**
 * Espacio de trabajo de un módulo (Lavadero, Masajes): el módulo tiene su propio menú siempre a la vista y el menú
 * del programa queda escondido; sale al llevar el mouse al borde izquierdo o al tocar "Menú del programa".
 */
enum class Workspace(val title: String, val icon: ImageVector, val dark: Color, val accent: Color, val home: Screen) {
    CARWASH("Lavadero", Icons.Rounded.LocalCarWash, Color(0xFF0D2A40), Color(0xFF36C2F0), Screen.WashHome),
    SPA("Masajes", Icons.Rounded.Spa, Color(0xFF3D2438), Color(0xFFE79BB8), Screen.SpaHome),
    PHARMACY("Farmacia", Icons.Rounded.LocalPharmacy, Color(0xFF0F2A3F), Color(0xFF3FD1B0), Screen.PharmaHome),
}

/** Una opción del menú del módulo: una pantalla o una acción (escanear, nuevo turno). */
class ModuleItem(
    val label: String, val icon: ImageVector, val screen: Screen? = null, val count: (AppState) -> Int = { 0 }, val action: ((AppState) -> Unit)? = null,
    /** Título del grupo que empieza con esta opción (menú de la computadora). */
    val section: String? = null,
    /** En la barra de abajo: el botón grande del centro. */
    val raised: Boolean = false,
    /** Si se muestra (además de los permisos de la pantalla). */
    val visible: (AppState) -> Boolean = { true },
)

/**
 * Lo que farmacia, lavadero y masajes necesitan del programa, al final de su menú: así no hace falta el menú del programa.
 * "Más herramientas" lleva a lo demás (inventario, contabilidad, actividad, sucursales, usuarios…).
 */
private fun adminItems(withReports: Boolean): List<ModuleItem> = listOfNotNull(
    ModuleItem("Caja y bancos", Icons.Rounded.AccountBalance, Screen.Banks, section = "ADMINISTRACIÓN",
        count = { if (it.can(com.vitrinapos.data.Permission.BANKS)) it.repo.pendingTransfers.value.toInt() else 0 }),
    ModuleItem("Reportes", Icons.Rounded.BarChart, Screen.Reports).takeIf { withReports },
    ModuleItem("Cuentas por pagar", Icons.Rounded.LocalShipping, Screen.Payables),
    ModuleItem("Recursos Humanos", Icons.Rounded.Badge, Screen.Employees, count = { com.vitrinapos.ui.screens.pendingLeavesNow(it) }),
    ModuleItem("Usuarios y permisos", Icons.Rounded.SwitchAccount, Screen.Users),
    ModuleItem("Facturación electrónica", Icons.Rounded.Receipt, Screen.Fiscal, visible = { it.planHas("facturacion") }),
    ModuleItem("Configuración", Icons.Rounded.Settings, Screen.Settings),
    ModuleItem("Mi plan", Icons.Rounded.WorkspacePremium, Screen.MyPlan, visible = { it.graph.cloud != null }),
    ModuleItem("Más herramientas", Icons.Rounded.Apps, Screen.More),
)

/** Acción de escanear del módulo (la cámara del celular o de la computadora); la pone la pantalla del módulo. */
var moduleScan: (() -> Unit)? = null

fun moduleItems(ws: Workspace): List<ModuleItem> = when (ws) {
    Workspace.CARWASH -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.WashHome),
        ModuleItem("Turnos", Icons.Rounded.ViewKanban, Screen.WashBoard, count = { it.washOpen }),
        ModuleItem("Nuevo turno", Icons.Rounded.Add, action = { it.open(Screen.WashTicketForm()) }),
        ModuleItem("Escanear ticket", Icons.Rounded.QrCodeScanner, action = { moduleScan?.invoke() ?: it.toast("Pasa el ticket por el lector o usa la cámara del celular") }),
        ModuleItem("Reservas en línea", Icons.Rounded.EventAvailable, Screen.Bookings(com.vitrinapos.data.BookingKind.WASH), count = { it.bookingsNewWash }),
        ModuleItem("Pantalla de turnos", Icons.Rounded.Tv, action = { it.open(Screen.WashTv) }, visible = { it.planHas("pantalla") }),
        ModuleItem("Cobrar", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }),
        ModuleItem("Vehículos", Icons.Rounded.DirectionsCar, Screen.WashVehicles),
        ModuleItem("Membresías", Icons.Rounded.CardMembership, Screen.WashMembers),
        ModuleItem("Clientes", Icons.Rounded.People, Screen.Clients),
        ModuleItem("Servicios y precios", Icons.Rounded.Sell, Screen.WashServices),
        ModuleItem("Lavadores y pagos", Icons.Rounded.Payments, Screen.WashWashers),
        ModuleItem("Bahías", Icons.Rounded.Groups, Screen.WashSetup),
        ModuleItem("Ventas", Icons.Rounded.ReceiptLong, Screen.SalesHistory),
        ModuleItem("Reportes", Icons.Rounded.BarChart, Screen.WashReports),
    ) + adminItems(withReports = false)
    Workspace.SPA -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.SpaHome),
        ModuleItem("Agenda", Icons.Rounded.CalendarMonth, Screen.Agenda),
        ModuleItem("Nueva cita", Icons.Rounded.Add, action = { it.open(Screen.AppointmentForm()) }),
        ModuleItem("Reservas en línea", Icons.Rounded.EventAvailable, Screen.Bookings(com.vitrinapos.data.BookingKind.SPA), count = { it.bookingsNewSpa }),
        ModuleItem("Paquetes", Icons.Rounded.Spa, Screen.Spa),
        ModuleItem("Membresías", Icons.Rounded.CardMembership, Screen.Memberships),
        ModuleItem("Tarjetas de regalo", Icons.Rounded.CardGiftcard, Screen.GiftCards),
        ModuleItem("Cobrar", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }),
        ModuleItem("Clientes", Icons.Rounded.People, Screen.Clients),
        ModuleItem("Ventas", Icons.Rounded.ReceiptLong, Screen.SalesHistory),
        ModuleItem("Reportes", Icons.Rounded.BarChart, Screen.Reports),
    ) + adminItems(withReports = false)
    Workspace.PHARMACY -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.PharmaHome),
        ModuleItem("Vender", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }),
        // Vender y cobrar en caja: la farmacia también puede separar quien despacha de quien cobra.
        ModuleItem("Pedidos en caja", Icons.Rounded.ReceiptLong, Screen.OrdersToCharge, visible = { it.chargesOrders() },
            count = { a -> a.repo.openOrders.value.count { it.branchId == a.repo.branchId } }),
        ModuleItem("Por entregar", Icons.Rounded.MoveToInbox, Screen.OrdersToDeliver, visible = { it.deliversOrders() }),
        ModuleItem("Ventas", Icons.Rounded.ReceiptLong, Screen.SalesHistory),
        ModuleItem("Medicamentos", Icons.Rounded.Medication, Screen.Catalog, section = "MEDICAMENTOS"),
        ModuleItem("Recibir mercancía", Icons.Rounded.MoveToInbox, action = { it.open(Screen.StockEntry()) }, visible = { it.allows(Screen.StockEntry()) }),
        ModuleItem("Vencimientos", Icons.Rounded.EventBusy, Screen.Expiry, count = { it.expiringLots }),
        ModuleItem("Pedido sugerido", Icons.Rounded.PlaylistAdd, Screen.Reorder),
        ModuleItem("Controlados", Icons.Rounded.MenuBook, Screen.ControlledBook),
        ModuleItem("Seguros por cobrar", Icons.Rounded.HealthAndSafety, Screen.Insurance, section = "SEGUROS"),
        ModuleItem("Clientes", Icons.Rounded.People, Screen.Clients, section = "CLIENTES"),
        ModuleItem("Cuentas por cobrar", Icons.Rounded.AccountBalanceWallet, Screen.Receivables),
        ModuleItem("Pantalla para clientes", Icons.Rounded.Tv, Screen.PharmaTv, section = "EN LA TIENDA"),
    ) + adminItems(withReports = true)
}

/** Barra de abajo del módulo en el celular (4 opciones y "Menú"). */
private fun bottomItems(ws: Workspace): List<ModuleItem> = when (ws) {
    Workspace.CARWASH -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.WashHome),
        ModuleItem("Turnos", Icons.Rounded.ViewKanban, Screen.WashBoard, count = { it.washOpen }),
        ModuleItem("Nuevo", Icons.Rounded.Add, action = { it.open(Screen.WashTicketForm()) }),
        ModuleItem("Cobrar", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }),
    )
    Workspace.SPA -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.SpaHome),
        ModuleItem("Agenda", Icons.Rounded.CalendarMonth, Screen.Agenda),
        ModuleItem("Nueva", Icons.Rounded.Add, action = { it.open(Screen.AppointmentForm()) }),
        ModuleItem("Cobrar", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }),
    )
    Workspace.PHARMACY -> listOf(
        ModuleItem("Inicio", Icons.Rounded.Home, Screen.PharmaHome),
        ModuleItem("Medicinas", Icons.Rounded.Medication, Screen.Catalog),
        ModuleItem("Vender", Icons.Rounded.ShoppingCart, Screen.Pos, count = { it.cart.size }, raised = true),
        ModuleItem("Seguros", Icons.Rounded.HealthAndSafety, Screen.Insurance),
        ModuleItem("Vencimientos", Icons.Rounded.EventBusy, Screen.Expiry, count = { it.expiringLots }),
    )
}

/** El módulo al que pertenece una pantalla (al elegirla en un menú): sigue en el módulo si es una de sus opciones. */
fun workspaceOf(screen: Screen, current: Workspace?): Workspace? = when {
    screen == Screen.WashHome || screen == Screen.WashBoard || screen == Screen.WashServices || screen == Screen.WashSetup -> Workspace.CARWASH
    screen == Screen.SpaHome || screen == Screen.Spa || screen == Screen.Agenda || screen == Screen.Memberships -> Workspace.SPA
    screen == Screen.PharmaHome -> Workspace.PHARMACY
    current != null && moduleItems(current).any { it.screen == screen } -> current
    else -> null
}

private fun ModuleItem.selected(app: AppState) = screen != null && app.tab == screen

private fun ModuleItem.go(app: AppState) {
    action?.invoke(app) ?: screen?.let { s -> app.selectTab(s); app.workspace = app.workspace ?: workspaceOf(s, null) }
}

/** Menú del módulo (computadora): siempre a la vista, con el color del módulo. */
@Composable
fun ModuleSideBar(app: AppState, ws: Workspace, phone: Boolean = false) {
    val s = app.settings
    // Farmacia, lavadero y masajes: el módulo es toda la app (con su Administración y el usuario al pie).
    val closed = app.closedWorkspace(s) == ws
    Column(Modifier.width(232.dp).fillMaxHeight().background(ws.dark).padding(horizontal = 12.dp, vertical = 14.dp)) {
        Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            // Con logo (maqueta maq-cuenta, A1): el logo en su cuadro blanco, el nombre del negocio arriba y el módulo debajo.
            val logo = com.vitrinapos.ui.components.rememberBusinessLogo()
            if (logo != null) com.vitrinapos.ui.components.BusinessLogoTile(logo, 46.dp)
            else Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(ws.accent.copy(alpha = 0.85f), ws.accent))),
                contentAlignment = Alignment.Center) { Icon(ws.icon, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(if (logo != null) s.businessName else ws.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = if (logo != null) 2 else 1, overflow = TextOverflow.Ellipsis)
                Text(if (logo != null) ws.title else s.businessName, color = Color.White.copy(alpha = 0.65f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Las transferencias por confirmar (número de "Caja y bancos"): al cambiar, se vuelve a dibujar el menú.
            app.repo.pendingTransfers.collectAsState().value
            moduleItems(ws).filter { (it.screen == null || app.allows(it.screen)) && it.visible(app) && (closed || it.section != "ADMINISTRACIÓN" && it.screen !in ADMIN_SCREENS) }.forEach { item ->
                item.section?.let { Text(it, color = Color.White.copy(alpha = 0.5f), fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp)) }
                val on = item.selected(app)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { app.moduleMenuOpen = false; item.go(app) }.padding(horizontal = 12.dp, vertical = if (closed) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (on) Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(ws.accent))
                    if (on) Spacer(Modifier.width(8.dp))
                    Icon(item.icon, null, tint = if (on) Color.White else Color.White.copy(alpha = 0.72f), modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(item.label, color = if (on) Color.White else Color.White.copy(alpha = 0.82f), fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val n = item.count(app)
                    if (n > 0) Text("$n", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(com.vitrinapos.ui.theme.AppTheme.extra.cta).padding(horizontal = 7.dp, vertical = 1.dp))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
        if (closed) ModuleUserRow(app) else Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f))
                .clickable { app.moduleMenuOpen = false; if (app.menuPinned) app.pinMenu(false) else app.mainMenuOpen = true }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Menu, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Menú del programa", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                if (!phone) Text(if (app.menuPinned) "Toca para esconderlo" else "O lleva el mouse al borde", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
            }
        }
    }
}

/** Franja del borde izquierdo: al pasar el mouse (o tocarla) sale el menú del programa. */
@Composable
fun EdgeReveal(app: AppState) {
    Box(
        Modifier.width(10.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Enter || e.type == PointerEventType.Press) app.mainMenuOpen = true
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(4.dp).height(56.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outlineVariant)) }
}

/** El menú del programa encima del módulo: se va al salir con el mouse, al tocar afuera o al elegir algo. */
@Composable
fun MainMenuOverlay(app: AppState, sideBar: @Composable () -> Unit) {
    AnimatedVisibility(app.mainMenuOpen, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x33000000)).clickable(interactionSource = null, indication = null) { app.mainMenuOpen = false })
    }
    AnimatedVisibility(app.mainMenuOpen, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
        Surface(shadowElevation = 16.dp, modifier = Modifier.fillMaxHeight().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) { if (awaitPointerEvent().type == PointerEventType.Exit) app.mainMenuOpen = false }
            }
        }) {
            Column(Modifier.fillMaxHeight()) {
                Box(Modifier.weight(1f)) { sideBar() }
                Row(
                    Modifier.width(220.dp).clickable { app.pinMenu(true) }.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PushPin, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Dejar el menú fijo", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Pantallas de Administración: en un lavadero o centro de masajes que no es su tipo de negocio, van en el menú del programa. */
private val ADMIN_SCREENS = setOf<Screen>(Screen.Cash, Screen.Banks, Screen.Payables, Screen.Employees, Screen.Users, Screen.Fiscal, Screen.Settings, Screen.MyPlan, Screen.More)

/** Quién usa la app, al pie del menú del módulo: cambiar de usuario o de negocio. */
@Composable
private fun ModuleUserRow(app: AppState) {
    val me = app.user ?: return
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)).clickable { menu = true }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.vitrinapos.ui.components.UserAvatar(me.name, me.photo, 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(me.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(com.vitrinapos.data.Roles.label(me.role), color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp, maxLines = 1)
            }
            Icon(if (menu) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess, "Opciones de la sesión", tint = Color.White.copy(alpha = 0.7f))
        }
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Cambiar de usuario", fontWeight = FontWeight.SemiBold) },
                leadingIcon = { Icon(Icons.Rounded.SwitchAccount, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { menu = false; app.moduleMenuOpen = false; app.logout() },
            )
            if (app.graph.inCloud && app.graph.memberUserId == null) androidx.compose.material3.DropdownMenuItem(
                text = { Text("Cambiar de negocio", fontWeight = FontWeight.SemiBold) },
                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { menu = false; app.moduleMenuOpen = false; app.askSwitchBusiness = true },
            )
            if (app.graph.inCloud) androidx.compose.material3.DropdownMenuItem(
                text = { Text("Cerrar sesión de la cuenta", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; app.moduleMenuOpen = false; app.askCloseAccount = true },
            )
        }
    }
}

/** En el celular: el menú del módulo (todas sus opciones) sale desde "Menú"; al pie, "Menú del programa". */
@Composable
fun ModuleMenuOverlay(app: AppState, ws: Workspace) {
    AnimatedVisibility(app.moduleMenuOpen, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable(interactionSource = null, indication = null) { app.moduleMenuOpen = false })
    }
    AnimatedVisibility(app.moduleMenuOpen, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
        Surface(shadowElevation = 16.dp, modifier = Modifier.fillMaxHeight()) { ModuleSideBar(app, ws, phone = true) }
    }
}

/** Barra de abajo del módulo (celular): Inicio, Turnos, Nuevo, Cobrar y Menú (el del programa). */
@Composable
fun ModuleBottomBar(app: AppState, ws: Workspace) {
    val ex = com.vitrinapos.ui.theme.AppTheme.extra
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(70.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            bottomItems(ws).filter { it.screen == null || app.allows(it.screen) }.take(4).forEach { item ->
                val on = item.selected(app) && app.stack.isEmpty()
                val center = item.raised || (item.action != null && item.icon == Icons.Rounded.Add)
                Column(Modifier.weight(1f).fillMaxHeight().clickable { item.go(app) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (center) {
                        Box(Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                            Icon(item.icon, item.label, tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                    } else Box {
                        Icon(item.icon, item.label, tint = if (on) MaterialTheme.colorScheme.primary else ex.muted, modifier = Modifier.size(24.dp))
                        val n = item.count(app)
                        if (n > 0) Text("$n", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.TopEnd).padding(start = 14.dp).clip(RoundedCornerShape(8.dp)).background(ex.cta).padding(horizontal = 5.dp))
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(item.label, fontSize = 11.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) MaterialTheme.colorScheme.primary else ex.muted)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().clickable { app.moduleMenuOpen = true }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.Menu, "Menú del programa", tint = ex.muted, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(2.dp))
                Text("Menú", fontSize = 11.sp, color = ex.muted)
            }
        }
    }
}

/** Funciones que el negocio no tiene (su plan no las incluye): se ven con candado en "Otras funciones". */
data class LockedFeature(val label: String, val icon: ImageVector, val module: String)

@Composable
fun lockedFeatures(app: AppState): List<LockedFeature> {
    val s = app.settings
    val type = s.businessType
    // Los módulos que no usa un negocio de un módulo (lavadero, masajes): a los demás se les ve el menú de siempre.
    val single = type == com.vitrinapos.data.BusinessType.CARWASH.name || type == com.vitrinapos.data.BusinessType.SPA.name
    // La regla única: con candado solo lo que su tipo trae o puede encender (o se compró como extra) y todavía no ve. A un spa
    // o un lavadero nunca se le ofrece el taller ni las cotizaciones, ni los masajes a un lavadero.
    fun locked(f: com.vitrinapos.data.Feature) = app.offers(f, s) && !app.sees(f, s)
    return buildList {
        if (single) {
            if (locked(com.vitrinapos.data.Feature.CARWASH)) add(LockedFeature("Lavadero", Icons.Rounded.DirectionsCar, "carwash"))
            if (locked(com.vitrinapos.data.Feature.SPA)) add(LockedFeature("Masajes", Icons.Rounded.Spa, "spa"))
            if (locked(com.vitrinapos.data.Feature.TALLER)) add(LockedFeature("Taller", Icons.Rounded.Build, "taller"))
            if (locked(com.vitrinapos.data.Feature.QUOTES)) add(LockedFeature("Cotizaciones", Icons.Rounded.Description, "cotizaciones"))
        }
        // 1.87: lo que separa los planes y tiene su lugar en el menú (lo demás sale con candado en Configuración y en su pantalla).
        if (!app.planHas(com.vitrinapos.data.PlanModules.ORDERS) && app.offers(com.vitrinapos.data.Feature.ORDERS, s)) add(LockedFeature("Vender y cobrar en caja", Icons.Rounded.ReceiptLong, com.vitrinapos.data.PlanModules.ORDERS))
        if (!app.planHas(com.vitrinapos.data.PlanModules.HR)) add(LockedFeature("Nómina y préstamos", Icons.Rounded.Payments, com.vitrinapos.data.PlanModules.HR))
    }
}

/** Una fila con candado: al tocarla se explica y se ofrece activarla. */
@Composable
fun LockedRow(f: LockedFeature, onClick: () -> Unit) {
    val ex = com.vitrinapos.ui.theme.AppTheme.extra
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(f.icon, null, tint = ex.muted.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(f.label, color = ex.muted.copy(alpha = 0.75f), modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.Lock, "No incluido en tu plan", tint = ex.muted.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
    }
}
