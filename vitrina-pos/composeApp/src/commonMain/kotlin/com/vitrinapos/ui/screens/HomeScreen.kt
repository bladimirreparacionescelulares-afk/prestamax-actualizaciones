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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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

    Column(Modifier.fillMaxSize()) {
        val me = app.user
        val hello = Time.greeting() + (me?.let { ", ${it.name.substringBefore(' ')}" } ?: "")
        val onNet = { app.open(if (app.can(com.vitrinapos.data.Permission.NETWORK)) Screen.Network else Screen.More) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 600.dp) ScreenHeader(s.businessName, subtitle = hello) {
                BranchPill()
                Spacer(Modifier.width(6.dp))
                NetworkPill(onClick = onNet)
                SquareIconButton(Icons.Rounded.Settings, "Configuración") { app.open(Screen.Settings) }
            } else Column {
                // En el celular el saludo y el nombre van solos arriba; los avisos (equipo principal, internet) debajo,
                // así no se parte el saludo letra por letra.
                ScreenHeader(s.businessName, subtitle = hello) {
                    SquareIconButton(Icons.Rounded.Settings, "Configuración") { app.open(Screen.Settings) }
                }
                Row(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BranchPill()
                    NetworkPill(onClick = onNet)
                }
            }
        }
        Column(
            Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SuspendedHomeCard()
            OfflineBanner()
            OfflineNoticesCard()
            ExpiryHomeCard()
            PlanBanner()
            TodayShiftCard()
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
            // Resumen del día (solo para quien puede ver ventas o reportes)
            val darkCard = AppTheme.extra.isDark
            // Áreas del negocio: lo de hoy por área (todo el negocio, colmado, ferretería…) con su tabla.
            if (app.areasOn(s) && (app.can(com.vitrinapos.data.Permission.SALES_HISTORY) || app.can(com.vitrinapos.data.Permission.REPORTS)))
                AreasTodayPanel(today, Time.addDays(today, 1), reload = recent)
            else if (app.can(com.vitrinapos.data.Permission.SALES_HISTORY) || app.can(com.vitrinapos.data.Permission.REPORTS)) Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .then(
                        if (darkCard) Modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A2F2D), Color(0xFF202423))))
                            .border(1.dp, Color(0xFF3A403E), RoundedCornerShape(22.dp))
                        else Modifier.background(Brush.linearGradient(listOf(Color(0xFF0E7C66), Color(0xFF0A5E4E)))),
                    )
                    .clickable(enabled = app.can(com.vitrinapos.data.Permission.REPORTS)) { app.open(Screen.Reports) }
                    .padding(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (darkCard) { Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary)); Spacer(Modifier.width(8.dp)) }
                        Text("Ventas de hoy", color = if (darkCard) AppTheme.extra.muted else Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
                        if (yStats.total > 0) {
                            val pct = ((todayStats.total - yStats.total) * 100.0 / yStats.total).roundToInt()
                            Text(
                                (if (pct >= 0) "+" else "") + "$pct % vs ayer",
                                color = if (darkCard) Color(0xFF7FE0C4) else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (darkCard) Color(0xFF1F3A32) else Color.White.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(Money.format(todayStats.total, s.currencySymbol), color = if (darkCard) AppTheme.extra.ink else Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HeroStat("Ventas", todayStats.count.toString(), Modifier.weight(1f))
                        if (app.can(com.vitrinapos.data.Permission.REPORTS)) HeroStat("Ganancia", Money.format(todayStats.profit, s.currencySymbol), Modifier.weight(1f))
                        else HeroStat("Ticket promedio", Money.format(if (todayStats.count == 0) 0 else todayStats.total / todayStats.count, s.currencySymbol), Modifier.weight(1f))
                    }
                }
            }

            // Sin usuarios, cualquiera que tome el equipo lo puede todo.
            val users by app.repo.users.collectAsState()
            if (com.vitrinapos.data.Hr.loginUsers(users).isEmpty()) {
                AppCard(onClick = { app.open(Screen.Users) }, color = AppTheme.extra.warnSoft) {
                    Text("Protege tu negocio", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                    Text("Sin usuarios, cualquiera que tome este equipo puede anular ventas o cambiar precios. Crea el administrador con su PIN.", fontSize = 13.sp)
                }
            }

            // Accesos rápidos
            // Accesos según los permisos del usuario.
            val spaHome = app.sees(com.vitrinapos.data.Feature.SPA, s) && s.businessType == com.vitrinapos.data.BusinessType.SPA.name
            val quick = if (spaHome) listOf(
                Triple(Icons.Rounded.CalendarMonth, "Nueva cita", Screen.AppointmentForm(day = today)),
                Triple(Icons.Rounded.Spa, "Paquetes", Screen.Spa),
                Triple(Icons.Rounded.People, "Clientes", Screen.Clients),
                Triple(Icons.Rounded.PointOfSale, "Caja", Screen.Cash),
            ).filter { app.allows(it.third) } else listOf(
                Triple(Icons.Rounded.AddBox, "Nuevo producto", Screen.ProductForm()),
                Triple(Icons.Rounded.Description, "Cotización", Screen.QuoteEditor()),
                Triple(Icons.Rounded.Build, "Recibir equipo", Screen.RepairReceive()),
                Triple(Icons.Rounded.BarChart, "Reportes", Screen.Reports),
                Triple(Icons.Rounded.PointOfSale, "Caja", Screen.Cash),
            ).filter { app.allows(it.third) }.take(4)
            if (quick.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                quick.forEach { (icon, label, screen) -> QuickAction(icon, label, Modifier.weight(1f)) { app.open(screen) } }
                repeat(4 - quick.size) { Spacer(Modifier.weight(1f)) }
            }

            // Caja
            if (app.can(com.vitrinapos.data.Permission.CASH)) AppCard(onClick = { app.open(Screen.Cash) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.vitrinapos.ui.theme.AppIcon(Icons.Rounded.PointOfSale, null, 24.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (cash != null) "Caja abierta" else "Caja cerrada", fontWeight = FontWeight.SemiBold)
                        Text(
                            cash?.let { "Desde ${Time.relativeDay(it.openedAt).lowercase()} a las ${Time.time(it.openedAt)} · inicial ${Money.format(it.openingAmount, s.currencySymbol)}" }
                                ?: "Ábrela al empezar el día para cuadrar el efectivo",
                            style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted,
                        )
                    }
                    Pill(if (cash != null) "Abierta" else "Abrir", if (cash != null) AppTheme.extra.ok else AppTheme.extra.cta,
                        if (cash != null) AppTheme.extra.okSoft else AppTheme.extra.cta.copy(alpha = 0.12f))
                }
            }

            // Taller
            val repairs by app.repo.repairs.collectAsState()
            val pendingRepairs = repairs.filter { com.vitrinapos.data.RepairStatus.isPending(it.status) }
            val readyRepairs = repairs.filter { com.vitrinapos.data.RepairStatus.isReady(it.status) }
            if ((pendingRepairs.isNotEmpty() || readyRepairs.isNotEmpty()) && app.allows(Screen.Taller)) {
                val lateRepairs = pendingRepairs.count { it.daysLate() > 0 }
                AppCard(onClick = { app.selectTab(Screen.Taller) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.vitrinapos.ui.theme.AppIcon(Icons.Rounded.Build, null, 24.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Taller", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${pendingRepairs.size} en proceso" + (if (lateRepairs > 0) " · $lateRepairs ${if (lateRepairs == 1) "atrasado" else "atrasados"}" else ""),
                                style = MaterialTheme.typography.bodySmall, color = if (lateRepairs > 0) AppTheme.extra.danger else AppTheme.extra.muted,
                            )
                        }
                        if (readyRepairs.isNotEmpty()) Pill(if (readyRepairs.size == 1) "1 listo" else "${readyRepairs.size} listos", AppTheme.extra.ok, AppTheme.extra.okSoft)
                    }
                }
            }

            if (products.isEmpty()) {
                AppCard {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.vitrinapos.ui.theme.AppIcon(Icons.Rounded.Inventory2, null, 36.dp)
                        Text("Agrega tu primer producto", style = MaterialTheme.typography.titleMedium)
                        Text("Tómale una foto, ponle nombre y precio. En segundos ya lo puedes vender.", color = AppTheme.extra.muted, textAlign = TextAlign.Center)
                        Button(onClick = { app.open(Screen.ProductForm()) }, shape = RoundedCornerShape(14.dp)) { Text("Nuevo producto") }
                        // Catálogo listo: la lista de su tipo de negocio (y la de sus módulos) ya elegida.
                        if (app.can(com.vitrinapos.data.Permission.CATALOG_EDIT) && app.planHas(com.vitrinapos.data.PlanModules.SCAN)) {
                            val k = com.vitrinapos.data.ProductTemplates.forBusiness(app.settings.businessType)
                            androidx.compose.material3.OutlinedButton(onClick = { app.open(Screen.LoadTemplate()) }, shape = RoundedCornerShape(14.dp)) {
                                Text(if (k != null) "Catálogo listo · ${k.title}" else "Catálogo listo para tu negocio", textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }

            if (low.isNotEmpty()) {
                SectionTitle("Stock bajo · ${low.size}", action = "Ver todo") { app.catalogPreset = "low"; app.selectTab(Screen.Catalog) }
                AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    low.take(4).forEachIndexed { i, p ->
                        if (i > 0) Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable { app.open(Screen.ProductForm(p.id)) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProductImage(p.imagePath, p.name, Modifier.size(44.dp), textSize = 14)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(p.code.ifBlank { "Sin código" }, style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
                            }
                            StockPill(p)
                        }
                    }
                }
            }

            val seeSales = app.can(com.vitrinapos.data.Permission.SALES_HISTORY)
            if (seeSales) SectionTitle("Últimas ventas", action = "Historial") { app.open(Screen.SalesHistory) }
            if (!seeSales) {
            } else if (recent.isEmpty()) {
                Text("Todavía no hay ventas. Toca Vender para hacer la primera.", color = AppTheme.extra.muted, style = MaterialTheme.typography.bodyMedium)
            } else {
                AppCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    recent.take(5).forEachIndexed { i, sale ->
                        if (i > 0) Divider()
                        SaleRow(sale) { app.open(Screen.SaleDetail(sale.id)) }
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
    AppCard(padding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { app.open(Screen.Agenda) }) {
            com.vitrinapos.ui.theme.AppIcon(Icons.Rounded.CalendarMonth, null, 24.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (today.isEmpty()) "Sin citas hoy" else "${today.size} ${if (today.size == 1) "cita" else "citas"} hoy", fontWeight = FontWeight.Bold)
                Text(coming.firstOrNull()?.let { "Próxima a las ${Time.time(it.startAt)}" } ?: "Toca para ver la agenda", style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
            }
            androidx.compose.material3.TextButton(onClick = { app.open(Screen.AppointmentForm(day = Time.startOfDay())) }) { Text("+ Cita") }
        }
        coming.take(4).forEach { a ->
            Divider()
            val (fg, bg) = apptColors(a.status)
            Row(Modifier.fillMaxWidth().clickable { app.open(Screen.AppointmentDetail(a.id)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Time.time(a.startAt).replace(". m.", "m"), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(76.dp))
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
