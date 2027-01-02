package com.vitrinapos.ui.screens

import com.vitrinapos.data.daysLate
import androidx.compose.material.icons.rounded.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PointOfSale
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.PointOfSale
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.sees
import com.vitrinapos.Screen
import com.vitrinapos.data.Money
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.label
import com.vitrinapos.db.Sale
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.components.StockPill
import com.vitrinapos.ui.theme.AppTheme
import androidx.compose.foundation.border
import kotlin.math.roundToInt
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll

data class DayStats(val total: Long, val count: Int, val profit: Long)

fun statsOf(sales: List<Sale>): DayStats {
    val ok = sales.filter { it.status == SaleStatus.OK }
    return DayStats(ok.sumOf { it.total - it.giftPaid }, ok.size, ok.sumOf { it.total - it.tax - it.costTotal })
}

@Composable
fun HomeScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val products by app.repo.products.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val cash by app.repo.openCash.collectAsState()
    val today = Time.startOfDay()
    val yesterday = Time.addDays(today, -1)
    val both by produceState(emptyList<Sale>() to emptyList<Sale>(), recent) {
        val list = app.repo.salesBetween(yesterday, Long.MAX_VALUE)
        value = list.filter { it.createdAt >= today } to list.filter { it.createdAt < today }
    }
    val todayStats = statsOf(both.first)
    val yStats = statsOf(both.second)
    val low = products.filter { it.trackStock == 1L && it.stock <= it.minStock }.sortedBy { it.stock }

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    // Accesos según los permisos del usuario.
    val spaHome = app.sees(com.vitrinapos.data.Feature.SPA, s) && s.businessType == com.vitrinapos.data.BusinessType.SPA.name
    val quick = if (spaHome) listOf(
        Triple(Icons.Outlined.CalendarMonth, "Nueva cita", Screen.AppointmentForm(day = today)),
        Triple(Icons.Outlined.Spa, "Paquetes", Screen.Spa),
        Triple(Icons.Outlined.People, "Clientes", Screen.Clients),
        Triple(Icons.Outlined.PointOfSale, "Caja", Screen.Cash),
    ).filter { app.allows(it.third) } else listOf(
        Triple(Icons.Outlined.AddBox, "Nuevo producto", Screen.ProductForm()),
        Triple(Icons.Outlined.Description, "Cotización", Screen.QuoteEditor()),
        Triple(Icons.Outlined.Build, "Recibir equipo", Screen.RepairReceive()),
        Triple(Icons.Outlined.BarChart, "Reportes", Screen.Reports),
        Triple(Icons.Outlined.PointOfSale, "Caja", Screen.Cash),
    ).filter { app.allows(it.third) }.take(4)
    // En la computadora ancha, Vender y los accesos van en la cabecera (sin Reportes ni Caja: tienen su tarjeta).
    val headerButtons = maxWidth >= 1100.dp
    val headerItems = quick.filter { it.third != Screen.Reports && it.third != Screen.Cash }.take(3)
    Column(Modifier.fillMaxSize()) {
        val me = app.user
        val hello = Time.greeting() + (me?.let { ", ${it.name.substringBefore(' ')}" } ?: "")
        val onNet = { app.open(if (app.can(com.vitrinapos.data.Permission.NETWORK)) Screen.Network else Screen.More) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 600.dp) ScreenHeader(s.businessName, subtitle = if (headerButtons) "$hello · ${Time.dayInWords(Time.now())}" else hello) {
                if (headerButtons) { HeaderActions(headerItems, app.allows(Screen.Pos)); Spacer(Modifier.width(8.dp)) }
                BranchPill()
                Spacer(Modifier.width(8.dp))
                NetworkPill(onClick = onNet)
                SquareIconButton(Icons.Rounded.Settings, "Configuración") { app.open(Screen.Settings) }
            } else Column {
                // En el celular el saludo y el nombre van solos arriba; los avisos (equipo principal, internet) debajo,
                // así no se parte el saludo letra por letra.
                ScreenHeader(s.businessName, subtitle = hello) {
                    SquareIconButton(Icons.Rounded.Settings, "Configuración") { app.open(Screen.Settings) }
                }
                Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BranchPill()
                    NetworkPill(onClick = onNet)
                }
            }
        }
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SuspendedHomeCard()
            OfflineBanner()
            OfflineNoticesCard()
            ExpiryHomeCard()
            PlanBanner()
            BonusReminderCard()
            FiscalAlertCards { app.open(Screen.Fiscal) }
            ScaleAlertCard()
            OverdueCreditCard()
            // Fiados de equipos (90): lo que vence hoy con lo atrasado (abre el tablero filtrado).
            FiadoHomeCard()
            // Deudas sin venta: las cuotas que vencen mañana (o ya vencidas).
            DebtDueCard()
            OverduePayablesCard()
            TodayAppointmentsCard()
            IncomingTransfersBanner()
            // El Inicio rediseñado (maqueta maq-inicio): tarjetas, gráfico en vivo, pagos y caja, taller, más vendido,
            // por reponer, últimas ventas y "Para hoy". Lo que no aplica no sale.
            val seeMoney = app.can(com.vitrinapos.data.Permission.SALES_HISTORY) || app.can(com.vitrinapos.data.Permission.REPORTS)
            val seeSales = app.can(com.vitrinapos.data.Permission.SALES_HISTORY)
            val canCash = app.can(com.vitrinapos.data.Permission.CASH)
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 840.dp
                val mid = maxWidth >= 600.dp
                androidx.compose.runtime.CompositionLocalProvider(LocalHomePhone provides !mid) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // Maqueta maq-inicio-reglas: en el celular la caja va dentro de "Ventas de hoy" (el protagonista).
                    val areas = app.areasOn(s) && seeMoney
                    val cashInHero = !mid && seeMoney && !areas && canCash
                    // Áreas del negocio: lo de hoy por área (todo el negocio, colmado, ferretería…) con su tabla.
                    if (areas) AreasTodayPanel(today, Time.addDays(today, 1), reload = recent)
                    else if (seeMoney) HomeKpis(both.first, both.first + both.second, wide, mid, recent, cashInHero)

                    TodayShiftCard()

                    // Sin usuarios, cualquiera que tome el equipo lo puede todo.
                    val users by app.repo.users.collectAsState()
                    if (com.vitrinapos.data.Hr.loginUsers(users).isEmpty()) {
                        AppCard(onClick = { app.open(Screen.Users) }, color = AppTheme.extra.warnSoft) {
                            Text("Protege tu negocio", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                            Text("Sin usuarios, cualquiera que tome este equipo puede anular ventas o cambiar precios. Crea el administrador con su PIN.", fontSize = 13.sp)
                        }
                    }

                    // Accesos rápidos: en la computadora van arriba, junto a Vender; aquí, en cuadritos.
                    if (!headerButtons && quick.isNotEmpty()) QuickTiles(quick)

                    // Cómo va el día + cómo te pagaron y la caja.
                    if (seeMoney && wide) Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        SalesChartCard(Modifier.weight(2f).fillMaxHeight(), recent)
                        PaymentsCard(Modifier.weight(1f).fillMaxHeight(), both.first, true, recent, cash = canCash)
                    } else {
                        if (seeMoney) SalesChartCard(Modifier.fillMaxWidth(), recent)
                        val cashHere = canCash && !cashInHero
                        if (seeMoney || cashHere) PaymentsCard(Modifier.fillMaxWidth(), both.first, seeMoney, recent, cash = cashHere)
                    }

                    if (products.isEmpty()) {
                        InicioCard(null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                LineIcon(Icons.Outlined.Inventory2, 40.dp)
                                Text("Agrega tu primer producto", style = MaterialTheme.typography.titleMedium)
                                Text("Tómale una foto, ponle nombre y precio. En segundos ya lo puedes vender.", color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                                Button(onClick = { app.open(Screen.ProductForm()) }, shape = RoundedCornerShape(8.dp)) { Text("Nuevo producto") }
                                // Catálogo listo: la lista de su tipo de negocio (y la de sus módulos) ya elegida.
                                if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT) && app.planHas(com.vitrinapos.data.PlanModules.SCAN)) {
                                    val k = com.vitrinapos.data.ProductTemplates.forBusiness(app.settings.businessType)
                                    androidx.compose.material3.OutlinedButton(onClick = { app.open(Screen.LoadTemplate()) }, shape = RoundedCornerShape(8.dp)) {
                                        Text(if (k != null) "Catálogo listo · ${k.title}" else "Catálogo listo para tu negocio", textAlign = TextAlign.Center)
                                    }
                                }
                            }
                        }
                    }

                    // Taller · Lo más vendido hoy · Por reponer (de tres en fila en la computadora). Sin taller, "Para hoy"
                    // toma su lugar.
                    val todayItems = rememberTodayItems()
                    val row3 = ArrayList<@Composable (Modifier) -> Unit>()
                    if (app.allows(Screen.Taller)) row3 += { m -> TallerHomeCard(m) }
                    if (seeMoney) row3 += { m -> TopSoldCard(m, recent) }
                    if (low.isNotEmpty()) row3 += { m -> RestockCard(low, m, recent) }
                    val todayUp = wide && row3.size < 3 && todayItems.isNotEmpty()
                    if (todayUp) row3 += { m -> TodayCard(todayItems, m) }
                    if (wide && row3.size > 1) Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row3.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
                    } else row3.forEach { it(Modifier.fillMaxWidth()) }

                    // Últimas ventas · Para hoy.
                    val showToday = !todayUp && todayItems.isNotEmpty()
                    if (wide && seeSales && showToday) Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        RecentSalesCard(recent, true, Modifier.weight(2f).fillMaxHeight())
                        TodayCard(todayItems, Modifier.weight(1f).fillMaxHeight())
                    } else {
                        if (seeSales) RecentSalesCard(recent, mid, Modifier.fillMaxWidth())
                        if (showToday) TodayCard(todayItems, Modifier.fillMaxWidth())
                    }
                }
                }
            }
        }
    }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier) {
    val dark = AppTheme.extra.isDark
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(if (dark) Color(0xFF2C3130) else Color.White.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(label, color = if (dark) AppTheme.extra.muted else Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
        Text(value, color = if (dark) AppTheme.extra.ink else Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.extra.line),
            modifier = Modifier.size(54.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { com.vitrinapos.ui.theme.AppIcon(icon, null, 25.dp) }
        }
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, lineHeight = 14.sp, modifier = Modifier.widthIn(max = 90.dp))
    }
}

@Composable
fun SaleRow(sale: Sale, onClick: () -> Unit) {
    val app = LocalAppState.current
    val voided = sale.status == SaleStatus.VOID
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${sale.label} · ${sale.paymentMethod}", fontWeight = FontWeight.SemiBold)
            Text("${Time.relativeDay(sale.createdAt)} ${Time.time(sale.createdAt)} · ${sale.clientName}" + (if (sale.userName.isNotBlank()) " · ${sale.userName}" else ""), style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted, maxLines = 1)
        }
        if (voided) {
            Pill("Anulada", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
            Spacer(Modifier.width(8.dp))
        }
        // Una transferencia que no llegó: la venta se ve en rojo.
        val missing by app.repo.missingTransferSales.collectAsState()
        if (!voided && sale.id in missing) {
            Pill("Transferencia no llegó", AppTheme.extra.danger, AppTheme.extra.dangerSoft)
            Spacer(Modifier.width(8.dp))
        } else if (!voided && sale.balance > 0) {
            Pill("Debe ${Money.format(sale.balance, app.settings.currencySymbol)}", AppTheme.extra.warn, AppTheme.extra.warnSoft)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            Money.format(sale.total, app.settings.currencySymbol),
            fontWeight = FontWeight.Bold,
            color = if (voided) AppTheme.extra.muted else if (sale.id in missing) AppTheme.extra.danger else MaterialTheme.colorScheme.onSurface,
        )
    }
    Spacer(Modifier.height(0.dp))
}

/** Ventas a crédito vencidas: aviso en Inicio para quien cobra. */
@Composable
private fun OverdueCreditCard() {
    val app = LocalAppState.current
    if (!app.can(com.vitrinapos.data.Permission.COLLECT)) return
    val payments by app.repo.recentCreditPayments.collectAsState()
    val recent by app.repo.recentSales.collectAsState()
    val late by produceState(emptyList<Sale>(), payments, recent) { value = app.repo.receivables().filter { overdueDays(it) > 0 } }
    if (late.isEmpty()) return
    val clients = late.map { it.clientId to it.clientName }.distinct().size
    AppCard(onClick = { app.open(Screen.Receivables) }, color = AppTheme.extra.dangerSoft) {
        Text("Cuentas por cobrar vencidas", fontWeight = FontWeight.Bold, color = AppTheme.extra.danger)
        Text("${if (clients == 1) "1 cliente debe" else "$clients clientes deben"} ${Money.format(late.sumOf { it.balance }, app.settings.currencySymbol)} ya vencido. Toca para cobrar.", fontSize = 13.sp)
    }
}

/** Centro de masajes: la agenda de hoy primero (las próximas citas), y "Prepara tu centro" mientras no esté listo. */
@Composable
private fun TodayAppointmentsCard() {
    val app = LocalAppState.current
    val st = app.settings
    if (!app.sees(com.vitrinapos.data.Feature.SPA, st) || !app.allows(Screen.Agenda)) return
    val products by app.repo.products.collectAsState()
    // Recién creada la cuenta como centro de masajes (sin servicios todavía): el asistente sale solo una vez.
    val canSetup = !st.spaSetupDone && app.can(com.vitrinapos.data.Permission.SETTINGS)
    LaunchedEffect(canSetup) {
        if (canSetup && !app.spaSetupLater && st.businessType == com.vitrinapos.data.BusinessType.SPA.name && products.none { it.isService == 1L }) {
            app.spaSetupLater = true
            app.open(Screen.SpaSetup)
        }
    }
    if (canSetup) AppCard(onClick = { app.open(Screen.SpaSetup) }, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Prepara tu centro", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("4 pasos: servicios y precios, cabinas, terapeutas con su comisión y el horario.", fontSize = 13.sp)
            }
            Pill("Empezar", MaterialTheme.colorScheme.onPrimary, MaterialTheme.colorScheme.primary)
        }
    }
    val version by app.repo.agendaVersion.collectAsState()
    val gone = setOf(com.vitrinapos.data.AppointmentStatus.CANCELLED, com.vitrinapos.data.AppointmentStatus.NO_SHOW)
    val today = version.filter { it.startAt >= Time.startOfDay() && it.startAt < Time.addDays(Time.startOfDay(), 1) && it.status !in gone }.sortedBy { it.startAt }
    val coming = today.filter { it.status != com.vitrinapos.data.AppointmentStatus.DONE && it.startAt + it.minutes * 60_000L > Time.now() }
    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { app.open(Screen.Agenda) }) {
            LineIcon(Icons.Outlined.CalendarMonth, 24.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(if (today.isEmpty()) "Sin citas hoy" else "${today.size} ${if (today.size == 1) "cita" else "citas"} hoy", fontWeight = FontWeight.Bold)
                Text(coming.firstOrNull()?.let { "Próxima a las ${Time.time(it.startAt)}" } ?: "Toca para ver la agenda", style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
            }
            androidx.compose.material3.TextButton(onClick = { app.open(Screen.AppointmentForm(day = Time.startOfDay())) }) { Text("+ Cita") }
        }
        coming.take(4).forEach { a ->
            Divider()
            val (fg, bg) = apptColors(a.status)
            Row(Modifier.fillMaxWidth().clickable { app.open(Screen.AppointmentDetail(a.id)) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Time.time(a.startAt).replace(". m.", "m"), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(80.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.clientName, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(listOf(a.service, a.therapist, a.room).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1)
                }
                Pill(com.vitrinapos.data.AppointmentStatus.label(a.status), fg, bg)
            }
        }
        if (coming.size > 4) Text("y ${coming.size - 4} más · ver la agenda", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { app.open(Screen.Agenda) }.padding(vertical = 8.dp))
        else Spacer(Modifier.height(8.dp))
    }
}
