package com.vitrinapos.server

import com.vitrinapos.net.*
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PlanModules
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
    /**
     * "Varios equipos": ya no se usa. Cuántos equipos puede usar un negocio lo decide el límite "Equipos" del plan
     * (se revisa al entrar un equipo); este módulo no cambiaba nada y confundía. No sale en el panel ni en los planes.
     */
    const val MULTI = "multiequipo"
    /** Módulos viejos que ya no se muestran (los planes que los tengan guardados siguen igual). */
    val retired: Set<String> = setOf(MULTI)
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
    /** Escanear y crear, catálogo Vitrina, "Catálogo listo" y "Poner precios" (1.87). */
    const val SCAN = PlanModules.SCAN
    /** Bancos, depósitos, transferencias por confirmar, tarjetas, cuadre y flujo de dinero; la caja sigue en ventas (1.87). */
    const val BANKS = PlanModules.BANKS
    /** Áreas del negocio (1.87). */
    const val AREAS = PlanModules.AREAS
    /** Vender y cobrar en caja: pedidos (1.87). */
    const val ORDERS = PlanModules.ORDERS
    /** Báscula conectada a la caja; las etiquetas de báscula siguen en etiquetas (1.87). */
    const val SCALE = PlanModules.SCALE
    /** Ponchador en la entrada (1.87). */
    const val PONCHADOR = PlanModules.PONCHADOR
    /** Recursos Humanos y nómina; la lista de empleados, su ficha y la asistencia siguen en todos (1.87). */
    const val HR = PlanModules.HR
    /** Fiados de equipos (88): celulares en cuotas con contrato, recordatorios y la página del cliente. */
    const val FIADOS = PlanModules.FIADOS
    val all = listOf(SALES, INVENTORY, WORKSHOP, IMEI, VARIANTS, QUOTES, LABELS, FISCAL, AUDIT, MULTI, SPA, CARWASH, PHARMA, INSURANCE,
        REORDER, BOOKING, MEMBERSHIPS, TV, COMMISSIONS, SCAN, BANKS, AREAS, ORDERS, SCALE, PONCHADOR, HR, FIADOS)
    /**
     * Nombre de cada módulo como lo ve el dueño en el panel (planes y extras), el mismo que en la app ([PlanModules]).
     * Un módulo nuevo se agrega a [all] y a PlanModules: el panel lo muestra solo.
     */
    val labels: Map<String, String> = all.associateWith { PlanModules.label(it) }
    /** Los que van en todos los planes. */
    val always: Set<String> = PlanModules.always
    /** Lo que hace cada módulo, en una línea (el panel lo muestra debajo del nombre). */
    val descriptions: Map<String, String> = mapOf(
        INVENTORY to "Compras, conteos, mermas y transferencias", WORKSHOP to "Órdenes de reparación y garantía", IMEI to "Control por número de serie",
        VARIANTS to "Tallas, colores y modelos", QUOTES to "Cotizaciones que se vuelven venta", LABELS to "Etiquetas con código de barras",
        FISCAL to "e-CF ante la DGII desde la nube", AUDIT to "Quién hizo qué y cuándo", MULTI to "Varias cajas y celulares a la vez",
        SPA to "Paquetes, agenda y terapeutas", CARWASH to "Turnos con ticket, bahías, lavadores, reservas y pantalla de turnos",
        PHARMA to "Lotes y vencimientos, equivalentes y libro de controlados", REORDER to "Lo que hace falta pedir al proveedor",
        BOOKING to "El cliente reserva desde su celular", MEMBERSHIPS to "Planes mensuales para clientes", TV to "TV para clientes: ofertas, precios y turnos",
        COMMISSIONS to "Comisiones de terapeutas", INSURANCE to "Ventas con seguro, reclamaciones a las ARS, pagos y glosas",
        SCAN to "Escanear y crear productos, catálogo Vitrina y plantillas", BANKS to "Cuentas de banco, depósitos y cuadre",
        AREAS to "Cocina, bar y otras áreas del negocio", ORDERS to "Un equipo toma el pedido y otro cobra",
        SCALE to "Báscula conectada a la caja", PONCHADOR to "Tableta en la entrada para marcar con foto",
        HR to "Nómina, préstamos, vacaciones, TSS y prestaciones",
        FIADOS to "Celulares en cuotas: contrato, recordatorios y la página del cliente",
    )
    /** Módulos de un tipo de negocio (PHARMACY, CARWASH, SPA); los demás valen para todos. */
    val kinds: Map<String, List<String>> = mapOf(
        PHARMA to listOf("PHARMACY"), INSURANCE to listOf("PHARMACY"), REORDER to listOf("PHARMACY"), CARWASH to listOf("CARWASH"), SPA to listOf("SPA"),
        COMMISSIONS to listOf("SPA"), BOOKING to listOf("CARWASH", "SPA"), MEMBERSHIPS to listOf("CARWASH", "SPA"),
    )
    fun label(key: String) = labels[key] ?: key
}

/** Un módulo para el panel: clave, nombre, si va siempre (Ventas), qué hace y de qué tipos de negocio es (vacío = todos). */
@Serializable data class ModuleInfo(val key: String, val nombre: String, val siempre: Boolean = false, val descripcion: String = "", val tipos: List<String> = emptyList())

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
        is Op.SavePurchase, is Op.VoidPurchase, is Op.SavePurchaseOrder, is Op.DeletePurchaseOrder, is Op.SaveReceiving, is Op.ReceiveGoods, is Op.StockLoss, is Op.ApplyCount, is Op.ReturnSale, is Op.MergeProducts -> Modules.INVENTORY
        is Op.SaveRepair, is Op.SetRepairStatus, is Op.DeliverRepair, is Op.DeliverRepairs, is Op.AddRepairLine, is Op.RemoveRepairLine, is Op.SetRepairLabor,
        is Op.AddRepairDeposit, is Op.SetRepairNote, is Op.SetRepairPhotos, is Op.SetRepairDiagnosis, is Op.SetRepairApproval, is Op.SendRepairNews -> Modules.WORKSHOP
        is Op.SetMembership, is Op.SetAutoPay -> Modules.MEMBERSHIPS
        is Op.UseSession, is Op.VoidSessionUse, is Op.SaveAppointment, is Op.SetAppointmentStatus, is Op.MarkReminded, is Op.SetAppointmentWa,
        is Op.SaveSpaBlock, is Op.RemoveSpaBlock, is Op.ForgiveNoShows, is Op.SaveSpaExtra, is Op.SaveSpaNote -> Modules.SPA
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
        // Conteo de prueba de la caja (71): como la caja, en todos los planes.
        is Op.CashCount -> null
        is Op.RecordSale -> if (op.fiscal != null || op.ecf != null) Modules.FISCAL else null
        // 1.87: partes que ahora separan los planes. Lo automático (anotar el equipo en su área o como estación de la caja,
        // vencer pedidos) no se frena: así un equipo nunca se queda con su cola trabada.
        is Op.SaveBankAccount, is Op.DepositCash, is Op.MoveMoney, is Op.CheckTransfer, is Op.BankEntry, is Op.CashFromBank,
        is Op.SettleCards, is Op.FinishRecon -> Modules.BANKS
        is Op.SaveArea, is Op.SetProductsArea, is Op.SetCategoryArea, is Op.SetDeviceAreas, is Op.SetUserAreas -> Modules.AREAS
        is Op.CreateOrder, is Op.VoidOrder, is Op.DeliverOrder, is Op.CallOrder -> Modules.ORDERS
        is Op.KioskPunch, is Op.SetPonchador, is Op.SetPunchPin, is Op.PrintCarnet, is Op.VoidPunch -> Modules.PONCHADOR
        // Enviar productos a la báscula de etiquetas y traerlos de ella (62).
        is Op.MarkScaleSent, is Op.ImportScaleItems -> Modules.SCALE
        is Op.PayPayroll, is Op.SetPayrollAdjust, is Op.GiveAdvance, is Op.RepayAdvance, is Op.SaveVacation, is Op.SaveLeave, is Op.DecideLeave,
        is Op.VoidLeave, is Op.GiveRaise, is Op.SaveOvertime, is Op.MarkCommissionPaid, is Op.MarkPayslipSent, is Op.PayGovernment,
        is Op.VoidGovPayment, is Op.SignSeverance, is Op.PaySeverance -> Modules.HR
        // Deudas sin venta (69): con Por cobrar (las ventas a crédito), en todos los planes; un préstamo que sale de un banco,
        // con Caja y bancos.
        is Op.DebtOp -> if (com.vitrinapos.data.Debts.bankOf(op) != null) Modules.BANKS else null
        // Envases retornables (74): cobrar y devolver el depósito en la caja y los tipos, en todos los planes (como vender);
        // el camión del proveedor y el conteo de los vacíos son del inventario.
        is Op.EnvaseTruck, is Op.AdjustEnvases -> Modules.INVENTORY
        is Op.EnvaseOp -> null
        // Fiados de equipos (88): hacer un fiado nuevo, con el módulo. Lo demás (cobrar, reprogramar, anular, los mensajes y
        // los comprobantes) sigue aunque el plan ya no lo traiga: lo que ya se fió se cobra siempre.
        is Op.SaveFiado -> Modules.FIADOS
        is Op.FiadoOp -> null
        // "No volver a pedir" (77, Reportes → No se mueven): saca productos del pedido sugerido, que es del inventario.
        is Op.SetProductsNoReorder -> Modules.INVENTORY
        // Recetas y producción (79): la receta es del catálogo (todos los planes); producir y anular mueven el inventario.
        is Op.Produce, is Op.VoidProduction -> Modules.INVENTORY
        is Op.RecipeOp -> null
        // Pedidos a domicilio (80): son ventas (se cobran como en Vender), en todos los planes.
        is Op.DeliveryOp -> null
        // Vitrina Pedidos (81): pedidos a domicilio que llegan por el enlace del negocio (en todos los planes, como el domicilio).
        is Op.ShopOp -> null
        // Carnet de permisos (87): en todos los planes (es parte de los usuarios y permisos).
        is Op.StaffCardOp -> null
        // Puntos para clientes (75): como el saldo a favor, en todos los planes (se ganan y se usan al vender).
        is Op.AdjustPoints -> null
        // Cambiar por otro producto (84): el vale de cambio es parte de las devoluciones y va en todos los planes.
        is Op.ChangeVoucherOut -> null
        // Promociones de supermercado (77): con las ventas (en todos los planes), como las ofertas y descuentos.
        is Op.PromoOp -> Modules.SALES
        // Venta al por mayor (85): poner precio por mayor a varios va con los productos, en todos los planes (como el descuento).
        is Op.SetProductsWholesale -> null
        // Editar en hoja: cambiar existencias o mínimos es del inventario; precios, costos, códigos y categorías, de todos.
        is Op.EditProductsBatch -> if (op.items.any { it.stock != null || it.minStock != null }) Modules.INVENTORY else null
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
