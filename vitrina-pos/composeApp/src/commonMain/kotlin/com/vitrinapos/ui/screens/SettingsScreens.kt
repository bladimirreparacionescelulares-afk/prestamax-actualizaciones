package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.BakeryDining
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.CardMembership
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.LocalCarWash
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.LocalDrink
import androidx.compose.material.icons.rounded.DeliveryDining
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Receipt
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.offers
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.ImageCache
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.TouchLazyVerticalGrid
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag

// ================= Más =================

private data class MoreItem(val icon: ImageVector, val title: String, val sub: String, val screen: Screen)

@Composable
fun MoreScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val quotes by app.repo.quotes.collectAsState()
    val suppliers by app.repo.suppliers.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val cash by app.repo.openCash.collectAsState()
    val admin = app.can(com.vitrinapos.data.Permission.SETTINGS)
    val role by app.repo.meta.collectAsState()
    val netText = when (role["role"]) {
        com.vitrinapos.data.NetRole.SERVER -> "Equipo principal"
        com.vitrinapos.data.NetRole.CLIENT -> "Conectado"
        com.vitrinapos.data.NetRole.CLOUD -> "En la nube"
        else -> "Este equipo trabaja solo"
    }
    val clients by app.repo.clients.collectAsState()
    val users by app.repo.users.collectAsState()
    val hasBatch = rememberHasBatchRecipes()
    val envOn = app.extraShown(com.vitrinapos.data.ExtraModule.ENVASES)
    // Todo lo que se lee "en vivo" va aquí arriba, siempre en el mismo orden: dentro de la lista, una lectura que solo pasa a
    // veces (con "Cobrar en caja", con Fiados…) corría las demás y Compose devolvía una por otra. Así se caía "Más" en
    // Windows (ClassCastException: Fiados$Conf no es una lista).
    val openOrders by app.repo.openOrders.collectAsState()
    app.repo.fiadoConf.collectAsState().value // la lista se vuelve a armar al encender o apagar Fiados de equipos
    val branches by app.repo.branches.collectAsState()
    val me by app.repo.currentUser.collectAsState()
    val imeiOn = app.sees(com.vitrinapos.data.Feature.IMEI, s)
    val items = buildList {
        add(MoreItem(Icons.Rounded.Description, "Cotizaciones", "${quotes.count { it.status != QuoteStatus.SOLD }} pendientes", Screen.Quotes))
        add(MoreItem(Icons.Rounded.People, "Clientes", "${clients.count { it.archived == 0L }} registrados", Screen.Clients))
        add(MoreItem(Icons.Rounded.LocalShipping, "Proveedores", "${suppliers.size} registrados", Screen.Suppliers))
        // Envases retornables: con el módulo encendido o si ya hay envases creados.
        if (envOn) add(MoreItem(Icons.Rounded.LocalDrink, "Envases", "Cascos y botellas con depósito", Screen.Envases))
        // Recetas y producción (77): con productos que se producen por tandas.
        if (hasBatch) add(MoreItem(Icons.Rounded.BakeryDining, "Producción", "Lo producido hoy y producir por tandas", Screen.Production()))
        add(MoreItem(Icons.AutoMirrored.Rounded.ReceiptLong, "Ventas", "Historial y anulaciones", Screen.SalesHistory))
        if (s.modDelivery) add(MoreItem(Icons.Rounded.DeliveryDining, "Pedidos a domicilio", "WhatsApp, mensajeros y su cuadre", Screen.Deliveries))
        // Vitrina Pedidos (81): el enlace para que los clientes pidan desde su celular.
        if (s.modDelivery) add(MoreItem(Icons.Rounded.DeliveryDining, "Vender en la app", "Tu enlace y tu QR: los clientes piden desde su celular", Screen.ShopSettings))
        // Catálogo en línea: la página con los productos para compartir (solo para ver; preguntan por WhatsApp).
        add(MoreItem(Icons.Rounded.Storefront, "Catálogo en línea", if (com.vitrinapos.data.OnlineCatalog.config(s).on) "Encendido · tu página con tus productos" else "Una página bonita con tus productos, para compartir", Screen.CatalogSettings))
        if (s.modCarwash) add(MoreItem(Icons.Rounded.LocalCarWash, "Lavadero", "Turnos, tickets, bahías y lavadores", Screen.WashHome))
        if (app.pharmaOn(s)) add(MoreItem(Icons.Rounded.EventBusy, "Vencimientos", "Lotes por vencer y vencidos", Screen.Expiry))
        if (app.pharmaOn(s)) add(MoreItem(Icons.Rounded.MenuBook, "Libro de controlados", "Recetas de psicotrópicos y estupefacientes", Screen.ControlledBook))
        if (app.pharmaOn(s)) add(MoreItem(Icons.Rounded.PlaylistAdd, "Pedido sugerido", "Lo que hace falta pedir al proveedor", Screen.Reorder))
        if (app.insuranceOn(s)) add(MoreItem(Icons.Rounded.HealthAndSafety, "Seguros por cobrar", "Lo que te deben las ARS, reclamaciones y glosas", Screen.Insurance))
        if (s.modSpa) add(MoreItem(Icons.Rounded.Spa, "Masajes", "Agenda, paquetes, membresías y terapeutas", Screen.SpaHome))
        // El celular que cobra los pedidos lleva "En caja" en la barra de abajo en lugar de "Taller": el taller queda aquí. En
        // farmacia, lavadero y masajes (su menú no lo trae), aquí entra el taller comprado como extra o con órdenes viejas.
        if ((app.chargesOrders(s) || app.closedWorkspace(s) != null) && app.allows(Screen.Taller)) add(MoreItem(Icons.Rounded.Build, "Taller", "Órdenes de reparación", Screen.Taller))
        if (app.chargesOrders(s)) add(MoreItem(Icons.Rounded.ReceiptLong, "Pedidos en caja", "${openOrders.count { it.branchId == app.repo.branchId }} pedidos esperando en la caja", Screen.OrdersToCharge))
        if (app.deliversOrders(s)) add(MoreItem(Icons.Rounded.Inventory2, "Por entregar", "Pedidos pagados para despachar", Screen.OrdersToDeliver))
        // Fiados de equipos (88): con el módulo encendido o si ya hay fiados (su configuración se lee arriba).
        if (app.fiadosShown()) add(MoreItem(Icons.Rounded.PhoneAndroid, "Fiados de equipos", "Celulares en cuotas: cobrar, recordar y contratos", Screen.Fiados))
        add(MoreItem(Icons.Rounded.AccountBalanceWallet, "Cuentas por cobrar", "Ventas a crédito, deudas y préstamos", Screen.Receivables))
        add(MoreItem(Icons.Rounded.ReceiptLong, "Cuentas por pagar", "Compras a crédito, facturas de suplidores y gastos fijos", Screen.Payables))
        add(MoreItem(Icons.Rounded.CardGiftcard, "Tarjetas de regalo", "Lotes para vender o regalar, imprimir y canjear", Screen.GiftCards))
        add(MoreItem(Icons.Rounded.BarChart, "Reportes", "Ventas y ganancias", Screen.Reports))
        add(MoreItem(Icons.Rounded.AccountBalance, "Contabilidad", "Ganancia del mes, gastos y lo del contador", Screen.Accounting))
        add(MoreItem(Icons.Rounded.PointOfSale, "Caja y bancos", (if (cash != null) "Caja abierta" else "Caja cerrada") +
            if (app.planHas(com.vitrinapos.data.PlanModules.BANKS)) " · bancos, depósitos y transferencias" else "", Screen.Banks))
        add(MoreItem(Icons.Rounded.QrCode2, "Etiquetas", "QR y precio para tus productos", Screen.Labels))
        add(MoreItem(Icons.Rounded.Tv, "Pantalla para clientes", "Ofertas, precios y tu compra en la TV", Screen.PharmaTv))
        add(MoreItem(Icons.Rounded.Category, "Categorías", "${categories.size} categorías", Screen.Categories))
        add(MoreItem(Icons.Rounded.Inventory2, "Inventario", if (imeiOn) "Compras, conteo, mermas, IMEI y kardex" else "Compras, conteo, mermas y kardex", Screen.Inventory))
        add(MoreItem(Icons.Rounded.History, "Actividad", "Quién hizo qué y cuándo", Screen.Activity))
        val fiscalScreen = if (app.allows(Screen.Fiscal)) Screen.Fiscal else Screen.FiscalDocs
        if (fiscalScreen == Screen.Fiscal || s.fiscalEnabled) add(MoreItem(Icons.Rounded.Receipt, "Facturación electrónica", if (s.fiscalEnabled) "Activa · ${com.vitrinapos.fiscal.DgiiEnv.of(s.fiscalEnv).title}" else "e-CF de la DGII", fiscalScreen))
        if (app.graph.cloud != null && (app.sees(com.vitrinapos.data.Feature.CARWASH, s) || app.sees(com.vitrinapos.data.Feature.SPA, s) || com.vitrinapos.data.Shop.config(s).on)) add(MoreItem(Icons.Rounded.CreditCard, "Cobros en línea",
            com.vitrinapos.data.Payments.parseAccounts(s.payAccounts).joinToString(" · ") { com.vitrinapos.data.Payments.providerName(it.provider) }
                .ifBlank { if (s.payPractice) "Práctica encendida" else "Depósitos con tarjeta" }, if (app.allows(Screen.PayOnline)) Screen.PayOnline else Screen.PaymentsReceived))
        val branchList = branches.filter { it.active == 1L }
        add(MoreItem(Icons.Rounded.Store, "Sucursales", if (branchList.size > 1) "${branchList.size} sucursales · aquí: ${app.repo.thisBranch?.name ?: "Principal"}" else "Locales del negocio", Screen.Branches))
        add(MoreItem(Icons.Rounded.Groups, "Recursos Humanos", if (app.planHas(com.vitrinapos.data.PlanModules.HR)) "Empleados, asistencia, permisos, nómina y préstamos" else "Empleados y asistencia", Screen.Employees))
        if (me != null && app.planHas(com.vitrinapos.data.PlanModules.HR)) add(MoreItem(Icons.Rounded.BeachAccess, "Mis vacaciones y permisos", "Pide días libres y mira los que te quedan", Screen.MyLeave))
        // Carnet de permisos (87): Mi carnet, para quien autoriza con carnet.
        me?.let { m -> users.firstOrNull { it.id == m.id } }
            ?.takeIf { s.staffCardOn && com.vitrinapos.data.StaffCards.allowed(it) }
            ?.let { add(MoreItem(Icons.Rounded.Badge, "Mi carnet", "Para autorizar en la caja: muéstralo al lector o a la cámara", Screen.MiCarnet)) }
        if (s.staffCardOn) add(MoreItem(Icons.Rounded.Badge, "Autorizaciones", "Quién autorizó qué, a quién y cómo", Screen.Authorizations))
    }.filter { app.allows(it.screen) }.let { all ->
        // Farmacia, lavadero y masajes: aquí solo lo que no está ya en el menú de su módulo.
        val ws = app.closedWorkspace(s) ?: return@let all
        val inMenu = com.vitrinapos.ui.moduleItems(ws).mapNotNull { it.screen }.toSet() + setOf(Screen.WashHome, Screen.SpaHome, Screen.PharmaHome, Screen.WashReports)
        all.filter { it.screen !in inMenu }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Más")
        TouchLazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val me = app.repo.currentUser.value
            if (me != null) item(span = { GridItemSpan(maxLineSpan) }) {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.vitrinapos.ui.components.UserAvatar(me.name, app.repo.users.collectAsState().value.firstOrNull { it.id == me.id }?.photo ?: me.photo, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(me.name, fontWeight = FontWeight.SemiBold)
                            Text(com.vitrinapos.data.Roles.label(me.role), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.OutlinedButton(onClick = { app.logout() }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.SwitchAccount, null); Spacer(Modifier.width(8.dp)); Text("Cambiar de usuario")
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                AppCard(onClick = { if (admin) app.open(Screen.SettingsSection("negocio")) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s.logoPath != null) ProductImage(s.logoPath, s.businessName, Modifier.size(48.dp), RoundedCornerShape(14.dp))
                        else Avatar(s.businessName, 48.dp, square = true)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.businessName, style = MaterialTheme.typography.titleMedium)
                            Text(listOf(s.phone, s.address).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Toca para completar los datos del negocio" },
                                fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (admin) Text("Editar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            items(items) { item ->
                AppCard(Modifier.height(128.dp), onClick = { if (item.screen == Screen.WashHome || item.screen == Screen.SpaHome) app.selectTab(item.screen) else app.open(item.screen) }, padding = PaddingValues(14.dp)) {
                    com.vitrinapos.ui.theme.IconTile(item.icon)
                    Spacer(Modifier.height(10.dp))
                    Text(item.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // Configuración (1.70): una sola fila; los ajustes ya no se repiten en Más.
            item(span = { GridItemSpan(maxLineSpan) }) {
                AppCard(onClick = { app.open(Screen.Settings) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.vitrinapos.ui.theme.IconTile(Icons.Rounded.Settings)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Configuración", fontWeight = FontWeight.Bold)
                            Text(if (admin) "Impresora, impuestos, usuarios, plan…" else "Impresora de este equipo y actualizaciones", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = AppTheme.extra.muted)
                    }
                }
            }
            // Tema de este equipo (2.5), igual que en la barra lateral de la computadora.
            item(span = { GridItemSpan(maxLineSpan) }) { com.vitrinapos.ui.components.ThemeSelector() }
            // Pantalla táctil de la computadora (en el celular ya se desliza con el dedo).
            if (app.platform.isDesktop) item(span = { GridItemSpan(maxLineSpan) }) { com.vitrinapos.ui.components.TouchScreenSelector() }
            // Cuenta del negocio en la nube: correo, plan y "Cerrar sesión de la cuenta".
            val cloud = app.graph.cloud
            if (cloud != null) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Cuenta") }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val plan by cloud.plan.collectAsState()
                    AppCard(onClick = { if (app.allows(Screen.Network)) app.open(Screen.Network) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Cloud, null, tint = AppTheme.extra.ok)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.graph.cloudEmail.orEmpty(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(s.businessName, plan?.let { "Plan " + it.planName }).joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) { SwitchBusinessButton() }
                item(span = { GridItemSpan(maxLineSpan) }) { CloseAccountButton() }
            } else if (app.graph.inCloud) {
                // En la nube, pero sin poder conectarse: se puede cerrar la sesión de la cuenta y entrar de nuevo.
                item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Cuenta") }
                item(span = { GridItemSpan(maxLineSpan) }) { CloseAccountButton() }
            }
        }
    }
}

// ================= Configuración =================

@Composable
fun SettingsScreen(section: String? = null) {
    val app = LocalAppState.current
    val scope = com.vitrinapos.ui.components.rememberSafeScope()
    val saved = app.settings
    var d by remember { mutableStateOf(saved) }
    var taxText by remember { mutableStateOf(saved.taxRate.toString().removeSuffix(".0")) }
    var pinDialog by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var backupDialog by remember { mutableStateOf(false) }
    var restoreDialog by remember { mutableStateOf(false) }
    var confirmSamples by remember { mutableStateOf(false) }
    val files = rememberFileExchange()
    val logoPicker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val name = app.repo.importImage(temp, "logo")
            temp.delete()
            if (name != null) d = d.copy(logoPath = name)
        }
    }
    val admin = app.can(com.vitrinapos.data.Permission.SETTINGS)
    val dirty = d != saved || taxText != saved.taxRate.toString().removeSuffix(".0")

    fun save() {
        scope.launch {
            val rate = taxText.replace(',', '.').toDoubleOrNull() ?: 0.0
            if (saved.logoPath != null && saved.logoPath != d.logoPath) app.repo.deleteImage(saved.logoPath)
            val newSettings = d.copy(taxRate = rate)
            app.repo.saveSettings(newSettings)
            d = newSettings
            app.toast("Configuración guardada")
        }
    }

    // ---------- Configuración en lista (1.70): cada parte en su pantalla; en la computadora, menú a la izquierda ----------
    // Sin el módulo de cotizaciones, "Ventas y cotizaciones" es solo "Ventas" (y no muestra la validez ni las condiciones).
    val quotesOn = app.moduleOn(Screen.Quotes)
    // La parte del taller (en Módulos): con el taller encendido y si le corresponde al negocio (un spa con el interruptor
    // encendido de antes no la ve; uno que lo compró como extra o tiene órdenes viejas, sí, y lo puede apagar).
    val tallerShown = d.modTaller && app.offers(com.vitrinapos.data.Feature.TALLER, d)
    val entries = settingsEntries(quotesOn, app)

    /** Lo de cada parte (con el borrador [d] y "Guardar"). */
    @Composable
    fun Body(key: String) {
        when (key) {
            "negocio" -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).clickable { logoPicker.pickFromGallery() }) {
                        if (d.logoPath != null) ProductImage(d.logoPath, d.businessName, Modifier.fillMaxSize(), RoundedCornerShape(18.dp))
                        else Avatar(d.businessName, 72.dp, square = true)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Logo", fontWeight = FontWeight.SemiBold)
                        Text(if (quotesOn) "Sale arriba en el menú y en las cotizaciones en PDF" else "Sale arriba en el menú y en el ticket", fontSize = 12.sp, color = AppTheme.extra.muted)
                        Row {
                            TextButton(onClick = { logoPicker.pickFromGallery() }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                                Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Elegir imagen")
                            }
                            if (d.logoPath != null) TextButton(onClick = { d = d.copy(logoPath = null) }) { Text("Quitar") }
                        }
                    }
                }
                TextInput(d.businessName, { d = d.copy(businessName = it) }, "Nombre del negocio")
                TextInput(d.businessTagline, { d = d.copy(businessTagline = it) }, "Eslogan o actividad (opcional)")
                TextInput(d.address, { d = d.copy(address = it) }, "Dirección")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(d.phone, { d = d.copy(phone = it) }, "Teléfono", Modifier.weight(1f), keyboard = KeyboardType.Phone)
                    TextInput(d.taxId, { d = d.copy(taxId = it) }, "RNC", Modifier.weight(1f))
                }
                TextInput(d.sellerName, { d = d.copy(sellerName = it) }, "Nombre del vendedor (sale en el ticket)")
                // El código de país lo usan "Recordar", las citas y los fiados: sin el taller (donde estaba), va aquí.
                if (!tallerShown) TextInput(d.whatsappCountry, { d = d.copy(whatsappCountry = it.filter(Char::isDigit).take(4)) }, "Código de país para WhatsApp (1 = Rep. Dominicana)", keyboard = KeyboardType.Number)
            }
            "impuestos" -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextInput(d.currencySymbol, { d = d.copy(currencySymbol = it.take(4)) }, "Moneda", Modifier.weight(1f))
                    TextInput(d.taxName, { d = d.copy(taxName = it.take(12)) }, "Impuesto", Modifier.weight(1f))
                    TextInput(taxText, { taxText = it.filter { c -> c.isDigit() || c == '.' || c == ',' } }, "%", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
                }
                SwitchRow("Los precios ya incluyen el impuesto", if (d.pricesIncludeTax) "El impuesto se muestra como incluido" else "El impuesto se suma al cobrar", d.pricesIncludeTax) {
                    d = d.copy(pricesIncludeTax = it)
                }
            }
            "impresora" -> {
                AppCard {
                    Text("Ancho del papel", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(58, 80).forEachIndexed { i, w ->
                            SegmentedButton(selected = d.paperWidthMm == w, onClick = { d = d.copy(paperWidthMm = w) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) {
                                Text("$w mm")
                            }
                        }
                    }
                }
                // Cómo está conectada (USB o de la computadora, red o Bluetooth), buscarla y la prueba.
                PrinterPicker(
                    d.printerId, d.printerName, d.printerLink,
                    onLink = { d = d.copy(printerLink = it) },
                    onPick = { id, name, link -> d = d.copy(printerId = id, printerName = name, printerLink = link) },
                    onTest = { app.printTest(d.copy(taxRate = taxText.toDoubleOrNull() ?: d.taxRate)) },
                )
                // ---- Diseño del ticket: el elegido y "Cambiar diseño" (la galería con los 15) ----
                TicketDesignRow(d) { d = d.copy(ticketDesign = it) }
                AppCard {
                    Text("Así sale tu ticket", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    // Muestra con el diseño, el papel, el logo y el mensaje elegidos (sin guardar todavía).
                    val sample = Ticket.test(d.copy(taxRate = taxText.toDoubleOrNull() ?: d.taxRate))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.line).padding(vertical = 12.dp),
                        contentAlignment = Alignment.TopCenter) {
                        Surface(shape = RoundedCornerShape(4.dp), color = androidx.compose.ui.graphics.Color.White, shadowElevation = 2.dp) {
                            TicketPreview(sample, Modifier.padding(horizontal = 8.dp, vertical = 12.dp), rememberTicketLogo(d))
                        }
                    }
                    OutlinedButton(onClick = { app.print(sample, d) }, enabled = d.printerId.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(12.dp)) { Text("Imprimir esta muestra") }
                }
                SwitchRow("Logo en el ticket", if (d.logoPath == null) "Sube el logo en Datos del negocio" else "Se imprime en blanco y negro, con sombreado", d.ticketLogo) { d = d.copy(ticketLogo = it) }
                SwitchRow("Código de barras de la venta", "Al final del ticket: escanéalo en Ventas para encontrar la venta al devolver", d.ticketBarcode) { d = d.copy(ticketBarcode = it) }
                SwitchRow("Imprimir al cobrar", "Imprime el ticket automáticamente en cada venta", d.autoPrint) { d = d.copy(autoPrint = it) }
                SwitchRow("Abrir gaveta de dinero", "Si tienes gaveta conectada a la impresora", d.openDrawer) { d = d.copy(openDrawer = it) }
                SwitchRow("Imprimir sin acentos", "Actívalo si tu impresora muestra símbolos raros en á, é, ñ", d.ticketAscii) { d = d.copy(ticketAscii = it) }
                TextInput(d.ticketFooter, { d = d.copy(ticketFooter = it) }, "Texto del pie (mensaje al final del ticket)", singleLine = false)
                // Diseño 10 "Con redes y QR": el QR al pie lleva a este enlace (un número de WhatsApp, @usuario o la dirección).
                TextInput(d.ticketQrLink, { d = d.copy(ticketQrLink = it.take(200)) }, "Enlace del QR (WhatsApp o redes)",
                    placeholder = "809-555-0100, @mitienda o un enlace")
                Text(
                    if (Ticket.Design.of(d.ticketDesign) == Ticket.Design.SOCIAL) "El QR sale al final del ticket. Vacío: sin QR."
                    else "Sale solo con el diseño 10. Con redes y QR. Vacío: sin QR.",
                    fontSize = 12.sp, color = AppTheme.extra.muted,
                )
            }
            "ventas" -> {
                if (quotesOn) {
                    SectionTitle("Cotizaciones")
                    TextInput(d.quoteValidDays.toString(), { d = d.copy(quoteValidDays = it.filter(Char::isDigit).toIntOrNull() ?: 0) }, "Días de validez", keyboard = KeyboardType.Number)
                    TextInput(d.quoteTerms, { d = d.copy(quoteTerms = it) }, "Condiciones", singleLine = false, minLines = 3)
                }
                SectionTitle("Reglas de venta")
                SwitchRow("Exigir caja abierta para cobrar", "Las ventas, abonos y entregas solo se cobran con la caja del equipo abierta", d.requireCash) { d = d.copy(requireCash = it) }
                TextInput(d.maxDiscountPct.toString(), { d = d.copy(maxDiscountPct = it.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(0, 100) ?: 0) },
                    "Descuento máximo sin autorización (%)", keyboard = KeyboardType.Number)
                SwitchRow("El administrador puede vender sin existencias", "Apagado: nadie vende más de lo que hay en stock. A otros usuarios se les da el permiso en Configuración → Usuarios y PIN", d.adminNoStock) { d = d.copy(adminNoStock = it) }
                Text("Vender sin stock o cambiar precios se permite por usuario en Configuración → Usuarios y PIN.", fontSize = 12.sp, color = AppTheme.extra.muted)
                // Temporadas: el carrito de Vender se viste en fechas especiales (lo programa Vitrina POS y se quita solo).
                SectionTitle("Diseños de temporada")
                SwitchRow("Diseños de temporada en la caja", "Los programa Vitrina en fechas especiales (Navidad, Día de las Madres…) y se quitan solos",
                    d.seasonDesigns) { d = d.copy(seasonDesigns = it) }
            }
            "catalogo" -> {
                SwitchRow("Compartir mis productos nuevos con el catálogo Vitrina (solo código, nombre y foto; nunca precios)",
                    "Al crear un producto con código de barras, otros negocios lo encuentran con nombre y foto al escanearlo. Tú también encuentras los suyos.",
                    d.shareCatalog) { d = d.copy(shareCatalog = it) }
                Text("En Catálogo → Importar o exportar → Escanear y crear: pasa el lector o la cámara por tus productos y salen solos.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            "seguridad" -> {
                TextInput(d.lockMinutes.toString(), { d = d.copy(lockMinutes = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0) },
                    "Bloquear tras minutos sin uso (0 = nunca)", keyboard = KeyboardType.Number)
                SwitchRow("Cierre de caja a ciegas", "Quien no es administrador cuenta el efectivo antes de ver lo que debía haber", d.blindClose) { d = d.copy(blindClose = it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.vitrinapos.ui.components.MoneyInput(d.cashDiffLimit, { d = d.copy(cashDiffLimit = it ?: 0) }, "Diferencia de caja que pide administrador", Modifier.weight(1f))
                    com.vitrinapos.ui.components.MoneyInput(d.approvalAmount, { d = d.copy(approvalAmount = it ?: 0) }, "Devolución o merma que pide administrador", Modifier.weight(1f))
                }
                TextInput(d.returnMaxDays.toString(), { d = d.copy(returnMaxDays = it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) },
                    "Días para devolver sin autorización", keyboard = KeyboardType.Number)
                // Cambiar por otro producto (84): hasta cuándo vale el vale de cambio.
                TextInput(d.changeVoucherDays.toString(), { d = d.copy(changeVoucherDays = it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) },
                    "El vale de cambio vence a los N días (0 = no vence)", keyboard = KeyboardType.Number)
                if (com.vitrinapos.data.Hr.loginUsers(app.repo.users.collectAsState().value).isEmpty()) AppCard(onClick = { pinDialog = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("PIN para abrir la app", fontWeight = FontWeight.SemiBold)
                            Text(if (saved.pin.isNotBlank()) "Activado" else "Desactivado", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Text(if (saved.pin.isNotBlank()) "Cambiar" else "Activar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            "modulos" -> {
                Text("Apagar un módulo solo lo esconde: sus datos se conservan y vuelven al encenderlo. Aplica a todos los equipos.", fontSize = 12.sp, color = AppTheme.extra.muted)
                // Farmacia, lavadero y masajes: el tipo de negocio va con el plan (se cambia cambiando de plan) y solo se ve lo suyo.
                val bt = com.vitrinapos.data.BusinessType.of(d.businessType)
                val closedType = bt == com.vitrinapos.data.BusinessType.PHARMACY || bt == com.vitrinapos.data.BusinessType.CARWASH || bt == com.vitrinapos.data.BusinessType.SPA
                if (closedType && bt != null) com.vitrinapos.ui.components.AppCard(onClick = { if (app.graph.cloud != null) app.open(Screen.PayPlan) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(bt.title, fontWeight = FontWeight.SemiBold)
                            Text("El tipo de negocio va con tu plan", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        if (app.graph.cloud != null) Text("Cambiar plan ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                } else com.vitrinapos.ui.components.DropdownField("Tipo de negocio", com.vitrinapos.data.BusinessType.of(d.businessType), com.vitrinapos.data.BusinessType.entries.filter { (it != com.vitrinapos.data.BusinessType.SPA || com.vitrinapos.Features.SPA) && (it != com.vitrinapos.data.BusinessType.CARWASH || com.vitrinapos.Features.CARWASH) }, { it.title },
                    { t -> d = if (t != null) t.apply(d) else d.copy(businessType = "") }, noneLabel = "Sin elegir")
                // Solo lo de este negocio (la regla única, la tabla aprobada): sale lo que su tipo trae o puede encender, lo que el panel
                // activó como módulo extra y lo que ya tiene datos (para poder apagarlo, también en farmacia, lavadero y masajes). Un
                // interruptor que quedó encendido de otro tipo no saca la fila. Con tipo Otro o sin elegir, todo.
                val extras = app.graph.cloud?.plan?.collectAsState()?.value?.extras
                fun show(m: com.vitrinapos.data.ModuleRow) = app.offers(m.feature, d)
                val openRepairs = app.repo.repairs.collectAsState().value.count { !com.vitrinapos.data.RepairStatus.isClosed(it.status) }
                if (show(com.vitrinapos.data.ModuleRow.TALLER)) SwitchRow("Taller de reparación", if (!d.modTaller && openRepairs > 0) "Hay $openRepairs órdenes abiertas: se esconden, no se borran" else "Recibir equipos, órdenes, entregas y garantía", d.modTaller) { d = d.copy(modTaller = it) }
                if ((com.vitrinapos.Features.SPA || d.modSpa) && !closedType && show(com.vitrinapos.data.ModuleRow.SPA)) SwitchRow("Centro de masajes", "Paquetes de sesiones, uso con ticket y notas de salud", d.modSpa) { d = d.copy(modSpa = it) }
                if (d.modSpa) com.vitrinapos.ui.components.TextInput(d.spaRooms, { d = d.copy(spaRooms = it) }, "Cabinas o salas (separadas por coma)")
                // Lavadero: en la nube, además, lo tiene que incluir el plan (o venderse como módulo extra desde el panel).
                val planModules = app.graph.cloud?.plan?.collectAsState()?.value?.modules
                if ((com.vitrinapos.Features.CARWASH || d.modCarwash) && !closedType && show(com.vitrinapos.data.ModuleRow.CARWASH)) SwitchRow("Lavadero de vehículos",
                    if (planModules != null && "carwash" !in planModules) "Tu plan no lo incluye: pide que lo activen para verlo en el menú"
                    else "Turnos con ticket, bahías, lavadores, reservas y pantalla de turnos", d.modCarwash) { d = d.copy(modCarwash = it) }
                // Farmacia y seguros: en la nube los trae el plan Farmacia (o un extra); sin él, con candado.
                var pharmaAsk by remember { mutableStateOf(false) }
                // En una farmacia el módulo de medicamentos es la farmacia misma: no se apaga desde aquí.
                if (closedType || !show(com.vitrinapos.data.ModuleRow.PHARMA)) Unit
                else if (planModules != null && "farmacia" !in planModules) LockedSwitchRow("Medicamentos y vencimientos", "Lotes, equivalentes, controlados y pedido sugerido", "Plan Farmacia") { pharmaAsk = true }
                else SwitchRow("Medicamentos y vencimientos", "Farmacia: principio activo, equivalentes, lotes y avisos de vencimiento", d.modPharma) { d = d.copy(modPharma = it) }
                if (closedType && bt != com.vitrinapos.data.BusinessType.PHARMACY) Unit
                else if (!show(com.vitrinapos.data.ModuleRow.INSURANCE)) Unit
                else if (planModules != null && "seguros" !in planModules) LockedSwitchRow("Seguros (ARS)", "Cobrar con seguro, reclamaciones y glosas", "Plan Farmacia") { pharmaAsk = true }
                else SwitchRow("Seguros (ARS)", "Farmacia: cobrar con seguro, reclamaciones a las ARS, pagos y glosas", d.modInsurance) { d = d.copy(modInsurance = it) }
                if (pharmaAsk) PharmaPlanDialog { pharmaAsk = false }
                if (show(com.vitrinapos.data.ModuleRow.IMEI)) SwitchRow("IMEI y número de serie", "Celulares y equipos que se venden por unidad", d.modImei) { d = d.copy(modImei = it) }
                if (show(com.vitrinapos.data.ModuleRow.VARIANTS)) SwitchRow("Variantes", "Color, capacidad o talla del mismo producto", d.modVariants) { d = d.copy(modVariants = it) }
                if (show(com.vitrinapos.data.ModuleRow.QUOTES)) SwitchRow("Cotizaciones", "Presupuestos en PDF para clientes", d.modQuotes) { d = d.copy(modQuotes = it) }
                if (show(com.vitrinapos.data.ModuleRow.LABELS)) SwitchRow("Etiquetas", "QR y precio para los productos", d.modLabels) { d = d.copy(modLabels = it) }
                // Fiados de equipos (88): en las tiendas de celulares y los talleres (se guarda al tocarlo); en los demás, si ya hay
                // fiados o se compró como extra (así se puede apagar también en un spa).
                FiadoModuleRow(d.businessType, extras, planModules)
                // Pedidos a domicilio, envases, promociones, puntos y recetas: según el tipo de negocio (ver ExtraModules).
                ExtraModuleRows(d, saved, closedType) { d = it }
                if (bt != null && bt != com.vitrinapos.data.BusinessType.OTHER && !closedType) Text(
                    "Solo salen los módulos de tu tipo de negocio. ¿Necesitas otro? Pide que te lo activen o cambia el tipo a Otro.",
                    fontSize = 12.sp, color = AppTheme.extra.muted,
                )
                if (tallerShown) {
                SectionTitle("Taller de reparación")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.vitrinapos.ui.components.MoneyInput(d.repairDiagnosisFee, { d = d.copy(repairDiagnosisFee = it ?: 0) }, "Costo de diagnóstico", Modifier.weight(1f))
                    TextInput(d.repairWarrantyDays.toString(), { d = d.copy(repairWarrantyDays = it.filter(Char::isDigit).take(3).toIntOrNull() ?: 0) }, "Días de garantía", Modifier.weight(1f), keyboard = KeyboardType.Number)
                }
                TextInput(d.repairAbandonDays.toString(), { d = d.copy(repairAbandonDays = it.filter(Char::isDigit).take(4).toIntOrNull() ?: 0) }, "Días para considerar un equipo abandonado", keyboard = KeyboardType.Number)
                TextInput(d.repairTerms, { d = d.copy(repairTerms = it) }, "Condiciones del comprobante de recepción", singleLine = false, minLines = 3)
                TextInput(d.whatsappCountry, { d = d.copy(whatsappCountry = it.filter(Char::isDigit).take(4)) }, "Código de país para WhatsApp (1 = Rep. Dominicana)", keyboard = KeyboardType.Number)
                SwitchRow(
                    "Consulta en línea del estado",
                    if (app.graph.inCloud) "Tus clientes ven cómo va su equipo con el enlace del WhatsApp o el QR del recibo (sin sus datos ni precios)"
                    else "Necesita la nube: sin nube, el recibo lleva solo el código de la orden",
                    d.repairOnline,
                ) { d = d.copy(repairOnline = it) }
                RememberedExtras(d.repairCustomChecks, d.repairCustomAccessories, { d = d.copy(repairCustomChecks = it) }, { d = d.copy(repairCustomAccessories = it) })
                // Novedad al cliente: cuándo recordar enviarla y los mensajes rápidos.
                RepairNewsRemindRow(d.repairNewsDays) { d = d.copy(repairNewsDays = it) }
                RepairNewsQuickEditor(d.repairNewsQuick) { d = d.copy(repairNewsQuick = it) }
                AppCard(onClick = { app.open(Screen.RepairStatuses) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Estados del taller", fontWeight = FontWeight.SemiBold)
                            Text(com.vitrinapos.data.RepairStatus.defs.joinToString(" · ") { it.label }, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2)
                        }
                        Text("Editar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                }
            }
            "actualizaciones" -> {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Vitrina POS ${com.vitrinapos.AppInfo.VERSION}", fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    !app.canSelfUpdate -> "Este sistema se actualiza instalando la versión nueva a mano"
                                    app.update != null -> "Hay una versión nueva: ${app.update?.version}"
                                    else -> "Busca versiones nuevas sola cada vez que abres la app"
                                },
                                fontSize = 12.sp, color = if (app.update != null) MaterialTheme.colorScheme.primary else AppTheme.extra.muted,
                            )
                        }
                    }
                    if (app.canSelfUpdate) {
                        Spacer(Modifier.height(10.dp))
                        if (app.update != null) Button(onClick = { app.updateMessage = null; app.showUpdate = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                            Text("Actualizar a la ${app.update?.version}")
                        } else OutlinedButton(onClick = { app.checkForUpdates(manual = true) }, enabled = !app.checkingUpdate, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                            Text(if (app.checkingUpdate) "Buscando…" else "Buscar actualizaciones")
                        }
                    }
                }
                Text("Vitrina POS ${com.vitrinapos.AppInfo.VERSION} · equipo: ${app.graph.deviceName}", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            "seguros" -> InsurersSettings()
            "datos" -> DataAndBackup(
                saved = saved,
                onBackup = { backupDialog = true },
                onRestore = { confirmRestore = true },
                onSamples = { confirmSamples = true },
            )
        }
        if (dirty && key in SAVE_KEYS) {
            Button(onClick = ::save, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text("Guardar cambios", fontWeight = FontWeight.Bold) }
        }
    }

    fun go(e: SettingsEntry, wide: Boolean, pick: (String) -> Unit) {
        val target = e.target
        when {
            target != null -> app.open(target)
            wide -> pick(e.key)
            else -> app.open(Screen.SettingsSection(e.key))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val visible = entries.filter { it.visible(app, admin) }
        if (wide) {
            // Computadora: el menú a la izquierda y la parte elegida a la derecha.
            var selected by rememberSaveable { mutableStateOf(section ?: visible.firstOrNull { it.target == null }?.key ?: "impresora") }
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).touchVerticalScroll(rememberScrollState()).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (app.canGoBack) TextButton(onClick = { app.back() }, contentPadding = PaddingValues(0.dp)) { Text("←", fontSize = 20.sp) }
                        Text("Configuración", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp, top = 4.dp))
                    }
                    var q by rememberSaveable { mutableStateOf("") }
                    SettingsSearch(q) { q = it }
                    Spacer(Modifier.height(8.dp))
                    visible.filter { it.matches(q) }.forEach { e ->
                        SettingsMenuRow(e, e.subtitle(app), selected = e.key == selected && e.target == null, compact = true) { go(e, true) { selected = it } }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val e = visible.firstOrNull { it.key == selected }
                    ScreenHeader(e?.title ?: "Configuración", subtitle = e?.hint) {
                        if (dirty) TextButton(onClick = ::save) { Text("Guardar", fontWeight = FontWeight.Bold) }
                    }
                    Column(
                        Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).widthIn(max = 760.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { Body(selected) }
                }
            }
        } else if (section == null) {
            // Celular: la lista, con el buscador, el negocio y "Mi plan" arriba.
            var q by rememberSaveable { mutableStateOf("") }
            Column(Modifier.fillMaxSize()) {
                ScreenHeader("Configuración", onBack = if (app.canGoBack) ({ app.back() }) else null)
                Column(
                    Modifier.weight(1f).testTag("configuracion-lista").touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
                        .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsSearch(q) { q = it }
                    if (q.isBlank()) {
                        if (admin) SettingsBusinessCard { app.open(Screen.SettingsSection("negocio")) }
                        SettingsPlanCard()
                        SETTINGS_GROUPS_SHOWN.forEach { group ->
                            val rows = visible.filter { it.group == group && it.key != "negocio" && it.key != "plan" }
                            if (rows.isNotEmpty()) {
                                Text(group.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, letterSpacing = 0.6.sp,
                                    modifier = Modifier.padding(start = 6.dp, top = 8.dp))
                                SettingsList(rows) { go(it, false) {} }
                            }
                        }
                    } else {
                        val found = visible.filter { it.matches(q) }
                        if (found.isEmpty()) Text("No hay ningún ajuste con \"$q\".", color = AppTheme.extra.muted, modifier = Modifier.padding(8.dp))
                        else SettingsList(found) { go(it, false) {} }
                    }
                    Text("Vitrina POS ${com.vitrinapos.AppInfo.VERSION} · equipo: ${app.graph.deviceName}", fontSize = 12.sp, color = AppTheme.extra.muted,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        } else {
            // Celular: una parte.
            val e = entries.firstOrNull { it.key == section }
            Column(Modifier.fillMaxSize()) {
                ScreenHeader(e?.title ?: "Configuración", subtitle = e?.hint, onBack = { app.back() }) {
                    if (dirty) TextButton(onClick = ::save) { Text("Guardar", fontWeight = FontWeight.Bold) }
                }
                Column(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
                        .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { Body(section) }
            }
        }
    }

    if (pinDialog) {
        PinDialog(saved.pin.isNotBlank(), onDismiss = { pinDialog = false }) { pin ->
            pinDialog = false
            scope.launch { app.repo.updateSettings { it.copy(pin = pin) }; app.toast(if (pin.isBlank()) "PIN desactivado" else "PIN guardado") }
        }
    }
    if (confirmRestore) {
        ConfirmDialog(
            "Restaurar respaldo",
            "Se reemplazan TODOS los datos de este equipo (productos, ventas, clientes, fotos) por los del respaldo. Haz un respaldo antes si no estás seguro.",
            "Elegir archivo",
            onConfirm = {
                restoreDialog = true
            },
            onDismiss = { confirmRestore = false }, destructive = true,
        )
    }
    if (backupDialog) BackupPasswordDialog(
        "Contraseña del respaldo",
        "El respaldo va cifrado con esta contraseña (y lleva el certificado de facturación si lo tienes). Guárdala bien: sin ella no se puede abrir.",
        confirm = true, onDismiss = { backupDialog = false },
    ) { pw ->
        backupDialog = false
        val name = "vitrina-respaldo-${Time.date(Time.now()).replace('/', '-')}.zip"
        files.saveAs(name, "application/zip", { out -> app.graph.exportBackup(out, pw) }) { ok ->
            if (ok) scope.launch { app.repo.updateSettings { it.copy(lastBackupAt = Time.now()) }; app.repo.logEvent("Creó un respaldo", ""); app.toast("Respaldo guardado") }
        }
    }
    if (restoreDialog) BackupPasswordDialog(
        "Restaurar respaldo",
        "Escribe la contraseña con que se creó. Los respaldos de versiones anteriores no tienen: déjala vacía.",
        confirm = false, onDismiss = { restoreDialog = false },
    ) { pw ->
        restoreDialog = false
        var error: String? = null
        files.open(arrayOf("application/zip", "application/octet-stream"), { input ->
            runCatching { app.graph.importBackup(input, pw) }.onFailure { error = it.message }.getOrThrow()
        }) { ok ->
            ImageCache.clear()
            app.clearCart()
            app.toast(if (ok) "Respaldo restaurado" else "No se pudo restaurar: " + (error ?: "el archivo no es un respaldo válido"))
            if (ok) app.selectTab(Screen.Home)
        }
    }
    if (confirmSamples) {
        ConfirmDialog("Productos de ejemplo", "Se agregan 11 productos, 6 categorías, 2 proveedores y 3 clientes de ejemplo. Puedes borrarlos después.", "Agregar",
            onConfirm = {
                scope.launch {
                    app.toast("Cargando los datos de ejemplo…")
                    runCatching { SampleData.load(app.repo) }
                        .onSuccess { app.toast("Datos de ejemplo agregados") }.onFailure { app.toast(it.message ?: "No se pudieron cargar") }
                }
            }, onDismiss = { confirmSamples = false })
    }
}

/** Un módulo que el plan no trae: con candado y el plan que lo incluye; al tocarlo se explica. */
@Composable
fun LockedSwitchRow(title: String, sub: String, planName: String, onClick: () -> Unit) {
    AppCard(onClick = onClick, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Lock, null, tint = AppTheme.extra.muted, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(planName, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted)
            }
        }
    }
}

/** Lo que trae el plan Farmacia, para quien toca un módulo con candado. */
@Composable
fun PharmaPlanDialog(onDismiss: () -> Unit) {
    val app = LocalAppState.current
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.LocalPharmacy, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Plan Farmacia") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("No está incluido en tu plan actual.", color = AppTheme.extra.muted)
                listOf("Ventas con seguro y reclamaciones a las ARS", "Lotes, vencimientos y avisos", "Libro de controlados con receta",
                    "Equivalentes por principio activo", "Pedido sugerido al proveedor").forEach { Text("✓  $it") }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterButton(onClick = { onDismiss(); app.open(Screen.ChangePlan) }) { Text("Ver precio y cambiar de plan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Ahora no") } },
    )
}

@Composable
fun SwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    AppCard(onClick = { onChange(!checked) }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(checked, onChange)
        }
    }
}

@Composable
private fun PinDialog(hasPin: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val valid = pin.length in 4..8 && pin == confirm
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hasPin) "Cambiar PIN" else "Activar PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("De 4 a 8 números. Se pedirá cada vez que abras la app.", color = AppTheme.extra.muted)
                TextInput(pin, { pin = it.filter(Char::isDigit).take(8) }, "PIN nuevo", keyboard = KeyboardType.NumberPassword)
                TextInput(confirm, { confirm = it.filter(Char::isDigit).take(8) }, "Repite el PIN", keyboard = KeyboardType.NumberPassword,
                    error = if (confirm.isNotEmpty() && confirm != pin) "No coincide" else null)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { onSave(pin) }, enabled = valid) { Text("Guardar") } },
        dismissButton = {
            Row {
                if (hasPin) TextButton(onClick = { onSave("") }) { Text("Desactivar", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** Pide la contraseña de un respaldo (al crearlo, dos veces). */
@Composable
private fun BackupPasswordDialog(title: String, message: String, confirm: Boolean, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val ok = if (confirm) pw.length >= 6 && pw == pw2 else true
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message, fontSize = 14.sp)
                TextInput(pw, { pw = it.take(64) }, if (confirm) "Contraseña (mínimo 6)" else "Contraseña",
                    visual = androidx.compose.ui.text.input.PasswordVisualTransformation())
                if (confirm) TextInput(pw2, { pw2 = it.take(64) }, "Repite la contraseña", visual = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    error = if (pw2.isNotEmpty() && pw != pw2) "No coinciden" else null)
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = ok, onClick = { onOk(pw) }) { Text(if (confirm) "Crear respaldo" else "Elegir archivo") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
