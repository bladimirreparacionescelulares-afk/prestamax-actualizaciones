package com.vitrinapos.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Botón "Ayuda" (?): abre en el navegador la parte de la Guía de uso (/guia#2.1) que explica la pantalla.
 * El mapa pantalla → sección está solo aquí; ScreenHeader pone el botón en las pantallas que salen en el mapa.
 */
object HelpLinks {
    /** La sección de la guía de cada pantalla (null = sin botón de ayuda). */
    fun sectionFor(s: Screen): String? = when (s) {
        Screen.Users, is Screen.UserDetail -> "1.3"
        Screen.Branches, is Screen.BranchDetail -> "1.5"
        Screen.AreaSettings -> "1.8"
        Screen.Network -> "1.2"
        Screen.Settings -> "1.6"
        is Screen.SettingsSection -> when (s.key) {
            "impresora" -> "1.7"
            "usuarios" -> "1.3"
            "seguridad" -> "1.4"
            "modulos" -> "1.1"
            "datos" -> "10.3"
            "actualizaciones" -> "10.4"
            "seguros" -> "9.1"
            "catalogo" -> "4.9"
            else -> "1.6"
        }
        Screen.Checkout -> "2.2"
        Screen.GiftCards, is Screen.GiftRedeem -> "2.4"
        Screen.Quotes, is Screen.QuoteEditor -> "2.6"
        Screen.SalesHistory, is Screen.SaleReturn, Screen.ChangeVouchers, is Screen.ChangeVoucherDetail -> "2.7"
        is Screen.SaleDetail -> "2.8"
        Screen.PharmaTv -> "2.9"
        Screen.OrderNew, is Screen.OrderSent, Screen.OrdersToCharge, is Screen.OrderDetail, Screen.OrdersToDeliver, Screen.OrderSettings -> "2.10"
        Screen.Deliveries, is Screen.DeliveryForm, is Screen.DeliveryDetail -> "2.11"
        Screen.ShopSettings -> "2.13"
        Screen.CatalogSettings -> "2.16"
        Screen.Cash -> "3.1"
        Screen.Banks -> "3.4"
        is Screen.BankAccount -> "3.5"
        Screen.Payables -> "3.6"
        is Screen.CardDeposit -> "3.7"
        is Screen.BankRecon -> "3.9"
        Screen.MoneyFlow -> "3.10"
        Screen.Reports -> "3.11"
        is Screen.ProductForm, Screen.Categories -> "4.1"
        Screen.Promotions, Screen.PromoReport -> "4.17"
        Screen.ImportProducts, Screen.ExportProducts -> "4.4"
        Screen.ScanCreate -> "4.9"
        is Screen.LoadTemplate -> "4.10"
        Screen.SetPrices -> "4.11"
        Screen.ProductSheet -> "4.13"
        is Screen.StockEntry, Screen.Purchases, is Screen.PurchaseDetail -> "4.5"
        Screen.MeatIntake, Screen.MeatPieces, is Screen.MeatBreakdown -> "5.8"
        Screen.Inventory, Screen.StockCount, is Screen.StockCountDetail, is Screen.Kardex, Screen.StockMoves -> "4.6"
        is Screen.Warehouses, is Screen.MoveStock, Screen.Transfers, Screen.NewTransfer -> "4.7"
        Screen.Suppliers, is Screen.SupplierForm -> "4.8"
        Screen.Envases -> "4.15"
        Screen.Clients, is Screen.ClientForm -> "7.1"
        is Screen.ClientDetail -> "7.2"
        is Screen.CreditReceipt -> "7.3"
        Screen.Receivables -> "7.4"
        is Screen.DebtForm, is Screen.DebtDetail -> "7.6"
        Screen.Fiados, is Screen.FiadoNew, is Screen.FiadoDetail, Screen.FiadoReports, Screen.FiadoSettings, Screen.FiadoRoute -> "9.11"
        Screen.LoyaltySettings -> "7.7"
        Screen.WholesaleSettings -> "2.17"
        Screen.WhatsAppSettings -> "9.12"
        Screen.StaffCardSettings, Screen.MiCarnet, Screen.Authorizations -> "1.10"
        Screen.PayPlan, Screen.MyPlan, Screen.ChangePlan -> "1.11"
        Screen.ScaleLabels -> "5.2"
        Screen.ScaleDevice -> "5.3"
        Screen.ScaleSend -> "5.7"
        Screen.Employees, is Screen.EmployeeForm, is Screen.EmployeeFile, Screen.EmployeeAdvances -> "8.1"
        Screen.MyLeave, Screen.EmployeeVacations -> "8.2"
        Screen.PonchadorSettings, Screen.PunchPhotos -> "8.4"
        Screen.Fiscal, Screen.FiscalEmitter, Screen.FiscalCert, Screen.FiscalDgii, is Screen.FiscalDgiiStep, Screen.FiscalSequences -> "6.1"
        Screen.PurchaseEcf -> "6.2"
        Screen.FiscalDocs -> "6.4"
        Screen.FiscalReceived, is Screen.FiscalReceivedDetail, Screen.FiscalServices -> "6.5"
        is Screen.EcfGoods -> "4.12"
        Screen.DgiiReports, is Screen.Dgii606 -> "6.6"
        is Screen.YearClose -> "6.7"
        // 9 · Farmacia, taller, lavadero y masajes.
        Screen.Insurance, is Screen.InsurerClaims, is Screen.InsuranceClaimDetail -> "9.2"
        Screen.Expiry -> "9.3"
        Screen.ControlledBook -> "9.4"
        Screen.Reorder -> "4.14"
        is Screen.Production -> "4.18"
        is Screen.ReceiveGoods -> "4.16"
        Screen.Taller, is Screen.RepairReceive, is Screen.RepairDetail, is Screen.RepairDeliver, is Screen.RepairDeliverMany, Screen.RepairStatuses, Screen.WorkshopReport -> "9.5"
        Screen.WashBoard, is Screen.WashTicketForm, is Screen.WashTicketDetail, Screen.WashWashers, Screen.WashSetup, Screen.WashServices -> "9.6"
        Screen.WashMembers, Screen.WashPlans -> "9.7"
        Screen.Agenda, is Screen.AppointmentForm, is Screen.AppointmentDetail, Screen.AgendaReminders -> "9.8"
        Screen.Spa, Screen.Memberships, is Screen.SessionTicket -> "9.9"
        is Screen.Bookings, is Screen.BookingForm -> "9.10"
        else -> null
    }

    /** La dirección de la guía: la misma del servidor que la app usa para la página (/sitio). */
    fun url(app: AppState, section: String): String = app.graph.cloudUrl.trimEnd('/') + "/guia#" + section

    /** ¿Hay internet para abrir la guía? (una prueba rápida al servidor; sin red avisa en pocos segundos). */
    private fun reachable(base: String): Boolean = runCatching {
        val c = java.net.URI(base.trimEnd('/') + "/salud").toURL().openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000; c.requestMethod = "GET"
        try { c.responseCode in 200..499 } finally { c.disconnect() }
    }.getOrDefault(false)

    /** Abre la sección en el navegador o avisa que hace falta internet. */
    fun open(app: AppState, section: String) {
        val url = url(app, section)
        app.scope.launch {
            val online = withContext(Dispatchers.IO) { reachable(app.graph.cloudUrl) }
            when {
                !online -> app.toast("Necesitas internet para ver la guía")
                !app.platform.openUrl(url) -> app.toast("Abre $url en el navegador")
            }
        }
    }
}

/** El botón (?) de ayuda de la pantalla actual; no sale si la pantalla no tiene sección en la guía. */
@Composable
fun HelpButton(section: String? = HelpLinks.sectionFor(LocalAppState.current.current)) {
    val app = LocalAppState.current
    if (section == null) return
    // Pequeño, para no quitarle espacio al título en el celular.
    IconButton(onClick = { HelpLinks.open(app, section) }, modifier = Modifier.size(36.dp)) {
        Icon(Icons.AutoMirrored.Rounded.HelpOutline, "Ayuda: ver la guía", Modifier.size(21.dp), tint = AppTheme.extra.muted)
    }
}
