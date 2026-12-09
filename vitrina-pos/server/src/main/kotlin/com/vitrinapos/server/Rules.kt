package com.vitrinapos.server

import com.vitrinapos.net.*
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.OpRules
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
        is Op.SetMembership, is Op.SetAutoPay -> Modules.MEMBERSHIPS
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

    // Los permisos de cada operación están en core (OpRules): los usa también el equipo principal de la red del local.
    fun permissionFor(op: Op): List<Permission>? = OpRules.permissionFor(op)
    fun cloudOnly(op: Op) = OpRules.cloudOnly(op)
    fun can(user: AppUser, p: Permission) = OpRules.can(user, p)
    fun deny(op: Op, user: AppUser?): String? = OpRules.deny(op, user)
    fun stamp(op: Op, user: AppUser?, deviceId: String): Op = OpRules.stamp(op, user, deviceId)
}
