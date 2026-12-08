package com.vitrinapos.server

import com.vitrinapos.net.*
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.db.AppUser
import kotlinx.serialization.Serializable

/** Claves de los módulos que se venden por plan (ver docs/plan-2.0.md). */
object Modules {
    const val SALES = "ventas"
    const val INVENTORY = "inventario"
    const val WORKSHOP = "taller"
    const val IMEI = "imei"
    const val VARIANTS = "variantes"
    const val QUOTES = "cotizaciones"
    const val LABELS = "etiquetas"
    const val FISCAL = "facturacion"
    const val AUDIT = "actividad"
    const val MULTI = "multiequipo"
    /** Centro de masajes: paquetes de sesiones. */
    const val SPA = "spa"
    /** Lavadero de vehículos: turnos con ticket. */
    const val CARWASH = "carwash"
    /** Farmacia: lotes y vencimientos, controlados, equivalentes y pedido sugerido. */
    const val PHARMA = "farmacia"
    /** Ventas con seguro (ARS): reclamaciones, pagos y glosas. */
    const val INSURANCE = "seguros"
    /** Pedido sugerido al proveedor (farmacia). */
    const val REORDER = "pedido"
    /** Reservas en línea (lavadero y masajes). */
    const val BOOKING = "reservas"
    /** Membresías (lavadero y masajes). */
    const val MEMBERSHIPS = "membresias"
    /** Pantalla de turnos en la TV (lavadero). */
    const val TV = "pantalla"
    /** Comisiones de terapeutas (masajes). */
    const val COMMISSIONS = "comisiones"
    val all = listOf(SALES, INVENTORY, WORKSHOP, IMEI, VARIANTS, QUOTES, LABELS, FISCAL, AUDIT, MULTI, SPA, CARWASH, PHARMA, INSURANCE,
        REORDER, BOOKING, MEMBERSHIPS, TV, COMMISSIONS)
}

/** Estado del pago de un negocio. */
enum class PlanState { TRIAL, ACTIVE, GRACE, READ_ONLY, SUSPENDED }


object Rules {
    /** Días para seguir vendiendo después de vencer (se cambia en el panel → Cobros). */
    const val GRACE_DAYS = 5
    private const val DAY = 86_400_000L

    fun state(sub: Subscription?, suspended: Boolean, now: Long = System.currentTimeMillis(), graceDays: Int = GRACE_DAYS): PlanState {
        if (suspended) return PlanState.SUSPENDED
        if (sub == null) return PlanState.READ_ONLY
        val paid = sub.paidUntil ?: 0
        val trial = sub.trialUntil ?: 0
        return when {
            paid >= now -> PlanState.ACTIVE
            trial >= now -> PlanState.TRIAL
            maxOf(paid, trial) + graceDays * DAY >= now -> PlanState.GRACE
            else -> PlanState.READ_ONLY
        }
    }

    /** Las operaciones que se permiten en solo lectura: ninguna que cambie datos del negocio, salvo anotar en la actividad. */
    fun allowedReadOnly(op: Op) = op is Op.LogEvent

    /** Módulo que hace falta para la operación (null = incluida en todos los planes). */
    fun moduleFor(op: Op): String? = when (op) {
        is Op.SavePurchase, is Op.VoidPurchase, is Op.StockLoss, is Op.ApplyCount, is Op.ReturnSale, is Op.MergeProducts -> Modules.INVENTORY
        is Op.SaveRepair, is Op.SetRepairStatus, is Op.DeliverRepair -> Modules.WORKSHOP
        is Op.SetMembership -> Modules.MEMBERSHIPS
        is Op.UseSession, is Op.VoidSessionUse, is Op.SaveAppointment, is Op.SetAppointmentStatus, is Op.MarkReminded -> Modules.SPA
        is Op.AddUnits -> Modules.IMEI
        is Op.CancelWashMember, is Op.SetWashMemberPlates, is Op.WashMemberCard -> Modules.MEMBERSHIPS
        is Op.SaveWashTicket, is Op.SetWashStatus, is Op.SetWashTip, is Op.SetWashPhotos, is Op.MarkWashReminded -> Modules.CARWASH
        is Op.SaveLot, is Op.RemoveLot -> Modules.PHARMA
        is Op.SaveInsurer, is Op.SetInsuranceRx, is Op.CreateInsuranceClaim, is Op.PayInsuranceClaim, is Op.VoidInsuranceClaim -> Modules.INSURANCE
        is Op.SetBookingStatus, is Op.MoveBooking, is Op.ArriveBooking -> Modules.BOOKING
        is Op.CreateBooking -> if (op.kind == com.vitrinapos.data.BookingKind.SPA) Modules.SPA else Modules.CARWASH
        is Op.SendTransfer, is Op.ReceiveTransfer, is Op.CancelTransfer, is Op.MoveStock -> Modules.INVENTORY
        is Op.SaveQuote, is Op.SetQuoteStatus, is Op.DeleteQuote -> Modules.QUOTES
        is Op.ReserveFiscalBlock, is Op.SaveFiscalRange, is Op.DeleteFiscalRange, is Op.AnswerReceivedEcf,
        is Op.ReissueEcf, is Op.ReleaseFiscalBlocks, is Op.RetryEcfVoid, is Op.IssuePurchaseEcf, is Op.IssueDebitNote -> Modules.FISCAL
        is Op.CashMove -> if (op.ecf43) Modules.FISCAL else null
        is Op.RecordSale -> if (op.fiscal != null || op.ecf != null) Modules.FISCAL else null
        is Op.SaveProduct -> when {
            op.draft.serialized -> Modules.IMEI
            op.draft.variantGroup.isNotBlank() -> Modules.VARIANTS
            else -> null
        }
        else -> null
    }

    /** Permiso que necesita el usuario para la operación (null = cualquiera que haya entrado). */
    fun permissionFor(op: Op): List<Permission>? = when (op) {
        is Op.SaveSettings -> listOf(Permission.SETTINGS)
        is Op.SaveInsurer -> listOf(Permission.SETTINGS)
        is Op.SaveLot -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        is Op.RemoveLot -> listOf(Permission.ADJUST_STOCK)
        is Op.SetInsuranceRx -> listOf(Permission.SELL, Permission.REPORTS)
        is Op.CreateInsuranceClaim, is Op.PayInsuranceClaim, is Op.VoidInsuranceClaim -> listOf(Permission.REPORTS)
        is Op.SaveCategory, is Op.SaveProduct -> listOf(Permission.CATALOG_EDIT)
        is Op.DeleteCategory, is Op.DeleteProduct, is Op.DeleteClient, is Op.DeleteSupplier, is Op.DeleteQuote -> listOf(Permission.DELETE_RECORDS)
        is Op.EnsureCodes -> listOf(Permission.LABELS, Permission.CATALOG_EDIT)
        is Op.MergeProducts, is Op.SetProductsTax -> listOf(Permission.CATALOG_EDIT)
        is Op.ImportProducts, is Op.UndoImport -> listOf(Permission.CATALOG_EDIT)
        is Op.SaveWashTicket, is Op.SetWashStatus, is Op.SetWashTip, is Op.SetWashPhotos, is Op.SetWashMemberPlates, is Op.WashMemberCard, is Op.MarkWashReminded -> listOf(Permission.SELL)
        is Op.CancelWashMember -> listOf(Permission.VOID_SALES)
        is Op.CreateBooking, is Op.SetBookingStatus, is Op.MoveBooking, is Op.ArriveBooking -> listOf(Permission.SELL)
        is Op.AdjustStock, is Op.RegisterEntry, is Op.StockLoss, is Op.ApplyCount, is Op.AddUnits -> listOf(Permission.ADJUST_STOCK)
        is Op.SavePurchase, is Op.VoidPurchase -> listOf(Permission.PURCHASES)
        is Op.SavePayable, is Op.PayPayable, is Op.IssuePurchaseEcf -> listOf(Permission.PURCHASES)
        is Op.IssueDebitNote -> listOf(Permission.SELL)
        is Op.VoidPayable, is Op.VoidPayablePayment -> listOf(Permission.PURCHASES, Permission.VOID_SALES)
        is Op.SaveClient -> listOf(Permission.CLIENTS, Permission.SELL, Permission.WORKSHOP)
        is Op.SaveSupplier -> listOf(Permission.SUPPLIERS)
        is Op.RecordSale -> listOf(Permission.SELL)
        is Op.ReceiveCreditPayment -> listOf(Permission.COLLECT)
        is Op.UseSession, is Op.SaveAppointment, is Op.SetAppointmentStatus, is Op.MarkReminded -> listOf(Permission.SELL)
        is Op.VoidSessionUse -> listOf(Permission.VOID_SALES)
        is Op.CreateGiftBatch, is Op.UpdateGiftBatch -> listOf(Permission.CATALOG_EDIT, Permission.SETTINGS)
        is Op.RedeemGiftCard, is Op.SetMembership -> listOf(Permission.SELL)
        is Op.VoidGiftCard -> listOf(Permission.VOID_SALES)
        is Op.VoidCreditPayment -> listOf(Permission.VOID_SALES)
        is Op.VoidSale -> listOf(Permission.VOID_SALES)
        is Op.ReturnSale -> listOf(Permission.RETURNS)
        is Op.SaveQuote, is Op.SetQuoteStatus -> listOf(Permission.QUOTES)
        is Op.OpenCash, is Op.CloseCash, is Op.CashMove -> listOf(Permission.CASH)
        // Desde la caja se clasifican sus gastos; las cuentas por pagar, solo con Reportes.
        is Op.SetExpenseCategory -> if (op.source == "cash") listOf(Permission.REPORTS, Permission.CASH) else listOf(Permission.REPORTS)
        is Op.SaveRepair, is Op.SetRepairStatus -> listOf(Permission.WORKSHOP)
        is Op.DeliverRepair -> listOf(Permission.WORKSHOP_DELIVER)
        is Op.ReserveFiscalBlock -> listOf(Permission.SELL, Permission.FISCAL)
        is Op.SaveFiscalRange, is Op.DeleteFiscalRange, is Op.AnswerReceivedEcf, is Op.RetryEcfVoid -> listOf(Permission.FISCAL)
        is Op.ReissueEcf -> listOf(Permission.FISCAL, Permission.VOID_SALES)
        // Un equipo solo libera sus propios números (se le pone su equipo al recibirla).
        is Op.ReleaseFiscalBlocks -> null
        is Op.SetUserPermissions, is Op.SaveUser, is Op.SetUserBranches, is Op.SetUserProfile, is Op.SetUserWork, is Op.ClockFix, is Op.MarkCommissionPaid,
        is Op.PayPayroll, is Op.SetPayrollAdjust, is Op.GiveAdvance, is Op.SaveVacation, is Op.PaySeverance, is Op.SignSeverance -> listOf(Permission.USERS)
        // Lo de la TSS y la DGII: quien lleva la contabilidad o la nómina.
        is Op.PayGovernment, is Op.VoidGovPayment -> listOf(Permission.REPORTS, Permission.USERS)
        // Ponchar: cada quien con su PIN en el equipo (también quien no usa la app).
        is Op.ClockPunch -> null
        is Op.SaveBranch -> listOf(Permission.SETTINGS)
        is Op.SendTransfer, is Op.ReceiveTransfer, is Op.CancelTransfer, is Op.MoveStock -> listOf(Permission.ADJUST_STOCK)
        is Op.LogEvent -> null
        // Los anota solo la nube (deny los rechaza si vienen de un equipo).
        is Op.StartPayment, is Op.SetPaymentResult, is Op.ExpirePayments, is Op.CreatePayLink, is Op.PayLinkOpened -> listOf(Permission.SETTINGS)
        is Op.CancelPayLink -> listOf(Permission.COLLECT, Permission.SELL)
        is Op.RefundPayment -> listOf(Permission.VOID_SALES)
    }

    /** Operaciones que solo hace la nube: un equipo no puede decir que un cobro con tarjeta se aprobó. */
    fun cloudOnly(op: Op) = op is Op.StartPayment || op is Op.SetPaymentResult || op is Op.ExpirePayments || op is Op.CreatePayLink || op is Op.PayLinkOpened

    fun can(user: AppUser, p: Permission) = p in Permissions.effective(user.role, user.permissions)

    /**
     * Revisa la operación para [user] (null = el dueño o un negocio sin usuarios). Devuelve el motivo del rechazo o null.
     * Un usuario puede cambiar su propio PIN aunque no administre usuarios.
     */
    fun deny(op: Op, user: AppUser?): String? {
        if (cloudOnly(op)) return "Los cobros con tarjeta los anota la nube"
        if (user == null) return null
        if (user.active != 1L) return "Tu usuario está desactivado"
        if (op is Op.SaveUser && op.id == user.id && op.role == user.role && op.active && op.name.trim() == user.name) return null
        // Ponchar: cada quien por sí mismo (con su PIN); por otro, solo quien maneja los usuarios.
        if (op is Op.ClockPunch && op.userId != user.id && !can(user, Permission.USERS)) return "Cada quien poncha con su propio PIN"
        val need = permissionFor(op) ?: return null
        if (need.none { can(user, it) }) return "No tienes permiso para esto (${need.first().title})"
        if (op is Op.RecordSale && op.allowNoStock && !can(user, Permission.SELL_NO_STOCK)) return "No tienes permiso para vender sin existencias"
        if (op is Op.RecordSale && op.paymentMethod == com.vitrinapos.data.PaymentMethods.CREDIT && !can(user, Permission.SELL_CREDIT)) return "No tienes permiso para vender a crédito"
        return null
    }

    /** Pone en la operación el usuario verificado por el servidor (no el que diga el equipo). */
    fun stamp(op: Op, user: AppUser?, deviceId: String): Op {
        val name = user?.name ?: "Dueño"
        val id = user?.id
        return when (op) {
            is Op.RecordSale -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.SaveRepair -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.DeliverRepair -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.SaveProduct -> op.copy(user = name)
            is Op.SetProductsTax -> op.copy(user = name)
            is Op.AdjustStock -> op.copy(user = name)
            is Op.RegisterEntry -> op.copy(user = name)
            is Op.CashMove -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidSale -> op.copy(user = name, deviceId = deviceId)
            is Op.ReceiveCreditPayment -> op.copy(user = name, deviceId = deviceId)
            is Op.UseSession -> op.copy(user = name, deviceId = deviceId)
            is Op.CreateGiftBatch -> op.copy(user = name)
            is Op.SavePayable -> op.copy(user = name)
            is Op.CreateInsuranceClaim -> op.copy(user = name)
            is Op.RemoveLot -> op.copy(user = name)
            is Op.PayInsuranceClaim -> op.copy(user = name)
            is Op.MoveStock -> op.copy(user = name)
            is Op.ImportProducts -> op.copy(user = name)
            is Op.SaveWashTicket -> op.copy(user = name)
            is Op.SetWashStatus -> op.copy(user = name)
            is Op.SetWashTip -> op.copy(user = name)
            is Op.SetWashPhotos -> op.copy(user = name)
            is Op.CancelWashMember -> op.copy(user = name)
            is Op.SetWashMemberPlates -> op.copy(user = name)
            is Op.WashMemberCard -> op.copy(user = name)
            is Op.MarkWashReminded -> op.copy(user = name)
            // Desde un equipo del negocio: es del mostrador (las de la página pública entran por otra puerta).
            is Op.CreateBooking -> op.copy(user = name, source = com.vitrinapos.data.BookingSource.COUNTER, withDeposit = false)
            is Op.RefundPayment -> op.copy(user = name)
            is Op.CancelPayLink -> op.copy(user = name)
            is Op.SetBookingStatus -> op.copy(user = name, by = name)
            is Op.MoveBooking -> op.copy(user = name, byClient = false)
            is Op.ArriveBooking -> op.copy(user = name)
            is Op.UndoImport -> op.copy(user = name)
            is Op.SetMembership -> op.copy(user = name)
            is Op.PayPayable -> op.copy(user = name, deviceId = deviceId)
            is Op.IssuePurchaseEcf -> op.copy(user = name, deviceId = deviceId)
            is Op.IssueDebitNote -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidPayablePayment -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidPayable -> op.copy(user = name)
            is Op.RedeemGiftCard -> op.copy(user = name)
            is Op.VoidGiftCard -> op.copy(user = name)
            is Op.SaveAppointment -> op.copy(user = name)
            is Op.SetAppointmentStatus -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidSessionUse -> op.copy(user = name)
            is Op.VoidCreditPayment -> op.copy(user = name, deviceId = deviceId)
            is Op.SaveQuote -> op.copy(user = name)
            is Op.OpenCash -> op.copy(user = name, deviceId = deviceId)
            is Op.CloseCash -> op.copy(user = name)
            is Op.SetRepairStatus -> op.copy(user = name)
            is Op.SavePurchase -> op.copy(user = name)
            is Op.VoidPurchase -> op.copy(user = name)
            is Op.StockLoss -> op.copy(user = name)
            is Op.ApplyCount -> op.copy(user = name)
            is Op.ReturnSale -> op.copy(user = name, deviceId = deviceId)
            is Op.AddUnits -> op.copy(user = name)
            is Op.ReserveFiscalBlock -> op.copy(deviceId = deviceId)
            is Op.ReleaseFiscalBlocks -> op.copy(deviceId = deviceId)
            is Op.ReissueEcf -> op.copy(user = name, deviceId = deviceId)
            is Op.AnswerReceivedEcf -> op.copy(user = name)
            is Op.ClockFix -> op.copy(by = name)
            is Op.MarkCommissionPaid -> op.copy(by = name, deviceId = deviceId)
            is Op.PayPayroll -> op.copy(by = name, deviceId = deviceId)
            // La hora del ponchado la pone la nube (no el reloj del equipo).
            is Op.ClockPunch -> op.copy(at = com.vitrinapos.data.Time.now(), device = deviceId)
            is Op.GiveAdvance -> op.copy(by = name, deviceId = deviceId)
            is Op.PayGovernment -> op.copy(by = name, deviceId = deviceId)
            is Op.VoidGovPayment -> op.copy(by = name, deviceId = deviceId)
            is Op.PaySeverance -> op.copy(by = name, deviceId = deviceId)
            is Op.SignSeverance -> op.copy(by = name)
            // El certificado de la nube y sus copias los anota solo la nube (un equipo solo puede vaciar la lista de copias).
            is Op.SaveSettings -> op.copy(values = op.values.filter { (k, v) -> k != "fiscalCloudCert" && k != "payAccounts" && (k != "fiscalCertCopies" || v.isEmpty()) })
            else -> op
        }
    }
}
