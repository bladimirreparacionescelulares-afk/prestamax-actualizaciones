package com.vitrinapos.data

import com.vitrinapos.db.AppUser

/**
 * Permisos de cada operación: las mismas reglas en la nube y en el equipo principal de la red del local.
 * El usuario que se revisa lo verifica quien recibe la operación (su sesión en la nube; en la red local, que exista y esté activo),
 * no el nombre que diga el equipo que la manda.
 */
object OpRules {
    /** Permiso que necesita el usuario para la operación (null = cualquiera que haya entrado). */
    fun permissionFor(op: Op): List<Permission>? = when (op) {
        // Los "+ Otro" que se recuerdan en Recibir equipo los guarda también quien trabaja en el taller.
        is Op.SaveSettings -> if (op.values.isNotEmpty() && op.values.keys.all { it in AppSettings.WORKSHOP_KEYS }) listOf(Permission.SETTINGS, Permission.WORKSHOP)
            // Cierre del año: lo que tenías al empezar, persona o empresa y los anticipos los anota quien lleva la contabilidad.
            else if (op.values.isNotEmpty() && op.values.keys.all { it in AppSettings.YEAR_END_KEYS }) listOf(Permission.SETTINGS, Permission.REPORTS)
            else listOf(Permission.SETTINGS)
        is Op.SaveInsurer -> listOf(Permission.SETTINGS)
        // Ajustar los módulos al tipo de negocio (TypeFit): la aplica solo quien guarda los datos; ningún equipo la manda.
        is Op.FitModulesToType -> listOf(Permission.SETTINGS)
        is Op.SaveLot -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        is Op.RemoveLot -> listOf(Permission.ADJUST_STOCK)
        is Op.SetInsuranceRx -> listOf(Permission.SELL, Permission.REPORTS)
        is Op.CreateInsuranceClaim, is Op.PayInsuranceClaim, is Op.VoidInsuranceClaim -> listOf(Permission.REPORTS)
        is Op.SaveCategory, is Op.SaveProduct, is Op.AddProductCode -> listOf(Permission.CATALOG_EDIT)
        is Op.DeleteCategory, is Op.DeleteProduct, is Op.DeleteClient, is Op.DeleteSupplier, is Op.DeleteQuote -> listOf(Permission.DELETE_RECORDS)
        // Archivar un cliente es como borrarlo (sale de las listas): "Borrar registros". Recuperarlo, de quien registra clientes.
        is Op.SetClientArchived -> if (op.archived) listOf(Permission.DELETE_RECORDS) else listOf(Permission.CLIENTS, Permission.DELETE_RECORDS)
        is Op.EnsureCodes -> listOf(Permission.LABELS, Permission.CATALOG_EDIT)
        is Op.MergeProducts, is Op.SetProductsTax, is Op.SetProductsDiscount, is Op.SetProductsWholesale, is Op.SetProductPrices, is Op.SetProductPhotos -> listOf(Permission.CATALOG_EDIT)
        // Promociones (74): como las ofertas y descuentos, quien crea y edita productos.
        is Op.PromoOp -> listOf(Permission.CATALOG_EDIT)
        // "No volver a pedir" (Reportes → No se mueven): de quien hace los pedidos o edita los productos.
        is Op.SetProductsNoReorder -> listOf(Permission.PURCHASES, Permission.CATALOG_EDIT)
        // Editar en hoja: cada parte con su permiso (los productos, las existencias y el costo; ver deny).
        is Op.EditProductsBatch -> listOf(Permission.CATALOG_EDIT, Permission.ADJUST_STOCK)
        is Op.ImportProducts, is Op.UndoImport -> listOf(Permission.CATALOG_EDIT)
        // Báscula de etiquetas: enviar es de quien imprime etiquetas o edita productos (como poner códigos); traer de la
        // báscula crea productos y cambia precios.
        is Op.MarkScaleSent -> listOf(Permission.LABELS, Permission.CATALOG_EDIT)
        is Op.ImportScaleItems -> listOf(Permission.CATALOG_EDIT)
        is Op.SetScaleCodes -> listOf(Permission.CATALOG_EDIT)
        is Op.SaveWashTicket, is Op.SetWashStatus, is Op.SetWashTip, is Op.SetWashPhotos, is Op.SetWashMemberPlates, is Op.WashMemberCard, is Op.MarkWashReminded -> listOf(Permission.SELL)
        is Op.CancelWashMember -> listOf(Permission.VOID_SALES)
        is Op.CreateBooking, is Op.SetBookingStatus, is Op.MoveBooking, is Op.ArriveBooking -> listOf(Permission.SELL)
        is Op.AdjustStock, is Op.RegisterEntry, is Op.StockLoss, is Op.ApplyCount, is Op.AddUnits -> listOf(Permission.ADJUST_STOCK)
        // Carnicería: despiezar es de quien maneja el inventario o registra las compras (cambiar un precio pide además editar productos).
        is Op.BreakDown -> listOf(Permission.ADJUST_STOCK, Permission.PURCHASES)
        is Op.SavePurchase, is Op.VoidPurchase -> listOf(Permission.PURCHASES)
        // Pedido por recibir (63): lo guarda y lo quita quien registra las compras.
        is Op.SavePurchaseOrder, is Op.DeletePurchaseOrder -> listOf(Permission.PURCHASES)
        // Recibir mercancía (74): como registrar una compra (cambiar precios pide además editar productos, ver deny).
        is Op.SaveReceiving, is Op.ReceiveGoods -> listOf(Permission.PURCHASES)
        // Entrar mercancía desde la factura: Compras (crear productos o cambiar precios pide además editar productos, ver deny).
        is Op.EnterEcfGoods, is Op.UndoEcfGoods -> listOf(Permission.PURCHASES)
        // "Es un gasto": quien entra las compras o quien lleva la contabilidad.
        is Op.MarkEcfExpense -> listOf(Permission.PURCHASES, Permission.REPORTS)
        is Op.SavePayable, is Op.PayPayable, is Op.IssuePurchaseEcf -> listOf(Permission.PURCHASES)
        is Op.IssueDebitNote -> listOf(Permission.SELL)
        is Op.VoidPayable, is Op.VoidPayablePayment -> listOf(Permission.PURCHASES, Permission.VOID_SALES)
        is Op.SaveClient -> listOf(Permission.CLIENTS, Permission.SELL, Permission.WORKSHOP)
        is Op.SaveSupplier -> listOf(Permission.SUPPLIERS)
        // Cobrar un pedido de la caja pide "Cobrar pedidos"; una venta normal, "Vender y cobrar".
        is Op.RecordSale -> if (op.orderId != null) listOf(Permission.ORDER_CHARGE) else listOf(Permission.SELL)
        is Op.CreateOrder -> if (op.source == Orders.SOURCE_QR) listOf(Permission.ORDER_CHARGE, Permission.ORDER_PREPARE) else listOf(Permission.ORDER_PREPARE)
        is Op.VoidOrder, is Op.CallOrder, is Op.ExpireOrders -> listOf(Permission.ORDER_CHARGE)
        is Op.DeliverOrder -> listOf(Permission.ORDER_DELIVER)
        // Anotarse en la lista de equipos: cualquier usuario activo (solo agrega el equipo; cambiar su papel pide Configuración).
        is Op.RegisterStation -> null
        is Op.ReceiveCreditPayment -> listOf(Permission.COLLECT)
        // Saldo a favor: darlo y devolverlo en efectivo es de quien tiene "Saldo a favor de clientes" (usarlo al cobrar, de quien vende).
        is Op.GiveClientCredit, is Op.CashOutClientCredit, is Op.RemoveClientCredit -> listOf(Permission.CLIENT_CREDIT)
        // Puntos para clientes (74): el ajuste a mano, quien maneja el saldo a favor (lo mismo que dar o quitar saldo).
        is Op.AdjustPoints -> listOf(Permission.CLIENT_CREDIT)
        is Op.UseSession, is Op.SaveAppointment, is Op.MarkReminded, is Op.SetAppointmentWa -> listOf(Permission.SELL)
        // Masajes (96): marcar la cita y anotar la nota de la sesión, quien da las citas o la terapeuta con "Solo mi agenda" (las suyas).
        is Op.SetAppointmentStatus, is Op.SaveSpaNote -> listOf(Permission.SELL, Permission.SPA_OWN)
        // Masajes (92): bloquear horas de un terapeuta y quitarlas, quien da las citas.
        is Op.SaveSpaBlock, is Op.RemoveSpaBlock -> listOf(Permission.SELL)
        // Masajes (94): perdonar las faltas de un cliente, quien registra clientes o da las citas.
        is Op.ForgiveNoShows -> listOf(Permission.CLIENTS, Permission.SELL)
        // Masajes (95): los extras de los servicios, quien edita los productos (suman precio).
        is Op.SaveSpaExtra -> listOf(Permission.CATALOG_EDIT)
        is Op.VoidSessionUse -> listOf(Permission.VOID_SALES)
        is Op.CreateGiftBatch, is Op.UpdateGiftBatch -> listOf(Permission.CATALOG_EDIT, Permission.SETTINGS)
        is Op.RedeemGiftCard, is Op.SetMembership -> listOf(Permission.SELL)
        is Op.VoidGiftCard -> listOf(Permission.VOID_SALES)
        is Op.VoidCreditPayment -> listOf(Permission.VOID_SALES)
        is Op.VoidSale -> listOf(Permission.VOID_SALES)
        is Op.ReturnSale -> listOf(Permission.RETURNS)
        // Cambiar por otro producto (84): devolver un vale en efectivo es una devolución; pasarlo al saldo del cliente, de quien vende.
        is Op.ChangeVoucherOut -> if (op.how == ChangeVouchers.LEFT_CASH) listOf(Permission.RETURNS) else listOf(Permission.SELL)
        is Op.SaveQuote, is Op.SetQuoteStatus -> listOf(Permission.QUOTES)
        is Op.OpenCash, is Op.CloseCash, is Op.CashMove, is Op.CashCount -> listOf(Permission.CASH)
        // Desde la caja se clasifican sus gastos; las cuentas por pagar, solo con Reportes.
        is Op.SetExpenseCategory -> if (op.source == "cash") listOf(Permission.REPORTS, Permission.CASH) else listOf(Permission.REPORTS)
        // Novedad al cliente: el mismo permiso que cambiar el estado de la orden.
        is Op.SaveRepair, is Op.SetRepairStatus, is Op.SendRepairNews -> listOf(Permission.WORKSHOP)
        // Un abono más a la orden y la nota de la orden: quien recibe equipos en el taller.
        is Op.AddRepairDeposit, is Op.SetRepairNote, is Op.SetRepairPhotos, is Op.SetRepairDiagnosis, is Op.SetRepairApproval -> listOf(Permission.WORKSHOP)
        // Piezas y servicios de la orden (65): quien trabaja en el taller (la pieza sale del inventario con la orden).
        is Op.AddRepairLine, is Op.RemoveRepairLine, is Op.SetRepairLabor -> listOf(Permission.WORKSHOP)
        is Op.DeliverRepair -> listOf(Permission.WORKSHOP_DELIVER)
        // Cobrar juntos varios equipos (85): el mismo permiso que entregar uno.
        is Op.DeliverRepairs -> listOf(Permission.WORKSHOP_DELIVER)
        is Op.ReserveFiscalBlock -> listOf(Permission.SELL, Permission.FISCAL)
        is Op.SaveFiscalRange, is Op.DeleteFiscalRange, is Op.AnswerReceivedEcf, is Op.RetryEcfVoid -> listOf(Permission.FISCAL)
        is Op.ReissueEcf -> listOf(Permission.FISCAL, Permission.VOID_SALES)
        // Un equipo solo libera sus propios números (se le pone su equipo al recibirla).
        is Op.ReleaseFiscalBlocks -> null
        is Op.SetUserPermissions, is Op.SaveUser, is Op.SetUserBranches -> listOf(Permission.USERS)
        // Desactivar, reactivar y eliminar usuarios: "Usuarios y permisos".
        is Op.SetUserActive, is Op.DeleteUser -> listOf(Permission.USERS)
        // Recursos Humanos (59): cada parte con su permiso; "Usuarios y permisos" sigue pudiéndolo todo (como antes).
        is Op.SetUserProfile, is Op.ClockFix -> listOf(Permission.HR_STAFF, Permission.USERS)
        is Op.SaveVacation -> listOf(Permission.HR_LEAVE, Permission.USERS)
        is Op.SetUserWork, is Op.MarkCommissionPaid, is Op.PayPayroll, is Op.SetPayrollAdjust, is Op.GiveAdvance, is Op.PaySeverance, is Op.SignSeverance ->
            listOf(Permission.HR_PAY, Permission.USERS)
        is Op.HrOp -> HrBook.permissionFor(op)
        // Deudas sin venta (69): lo personal, solo con su permiso (de entrada, solo los administradores).
        is Op.DebtOp -> Debts.permissionFor(op)
        // Envases retornables (74): cada cosa con su permiso (devolver el depósito en la caja, quien vende).
        is Op.EnvaseOp -> Envases.permissionFor(op)
        // Fiados de equipos (88): hacer, reprogramar y anular con su permiso; cobrar cuotas, quien cobra abonos.
        is Op.FiadoOp -> Fiados.permissionFor(op)
        // Recetas y producción (79): la receta, quien edita productos; producir, quien ajusta el inventario.
        is Op.RecipeOp -> Recipes.permissionFor(op)
        // Pedidos a domicilio (80): tomar y preparar, quien vende; salir, cobrar y devolver, el mensajero; recibir su efectivo, la caja.
        is Op.DeliveryOp -> Delivery.permissionFor(op)
        // Vitrina Pedidos (81): aceptar y rechazar, quien atiende los pedidos; bloquear, clientes; "en la app", el catálogo.
        is Op.ShopOp -> ShopOps.permissionFor(op)
        // Carnet de permisos (87): la configuración, de Configuración; el carnet de cada quien, de quien maneja los usuarios.
        is Op.StaffCardOp -> StaffCards.permissionFor(op)
        // Lo de la TSS y la DGII: quien lleva la contabilidad o la nómina.
        is Op.PayGovernment, is Op.VoidGovPayment -> listOf(Permission.REPORTS, Permission.USERS)
        // Ponchar: cada quien con su PIN en el equipo (también quien no usa la app).
        is Op.ClockPunch -> null
        // El ponchador: sin nadie que haya entrado; solo desde un equipo encendido como ponchador (lo revisa quien la aplica).
        is Op.KioskPunch -> null
        is Op.SaveBranch -> listOf(Permission.SETTINGS)
        // Áreas del negocio: crearlas y asignar productos, categorías y equipos es de Configuración; las áreas de un
        // empleado, también de quien maneja los usuarios. Anotarse en la lista de equipos: cualquier usuario activo.
        is Op.SaveArea, is Op.SetDeviceAreas -> listOf(Permission.SETTINGS)
        is Op.SetProductsArea, is Op.SetCategoryArea -> listOf(Permission.SETTINGS, Permission.CATALOG_EDIT)
        is Op.SetUserAreas -> listOf(Permission.SETTINGS, Permission.USERS)
        is Op.RegisterAreaDevice -> null
        is Op.SendTransfer, is Op.ReceiveTransfer, is Op.CancelTransfer, is Op.MoveStock -> listOf(Permission.ADJUST_STOCK)
        is Op.LogEvent -> null
        // Los anota solo la nube (deny los rechaza si vienen de un equipo).
        is Op.StartPayment, is Op.SetPaymentResult, is Op.ExpirePayments, is Op.CreatePayLink, is Op.PayLinkOpened -> listOf(Permission.SETTINGS)
        is Op.CancelPayLink -> listOf(Permission.COLLECT, Permission.SELL)
        // Membresías que se cobran solas: quien cobra (las demás las anota solo la nube).
        is Op.SetAutoPay -> listOf(Permission.COLLECT, Permission.SELL)
        is Op.AutoPayLink, is Op.AutoPayCard, is Op.AutoPayRemove, is Op.AutoPayCharge, is Op.AutoPayResult, is Op.AutoPayRenew, is Op.AutoPayState -> listOf(Permission.SETTINGS)
        is Op.RefundPayment -> listOf(Permission.VOID_SALES)
        // Caja y bancos: las cuentas, mover dinero y revisar transferencias, con su permiso; depositar el efectivo, también quien maneja la caja.
        is Op.SaveBankAccount, is Op.MoveMoney, is Op.CheckTransfer -> listOf(Permission.BANKS)
        is Op.DepositCash -> listOf(Permission.BANKS, Permission.CASH)
        // Fase 2: gastos del banco, sacar efectivo para la caja, el depósito de las tarjetas y el cuadre, con "Caja y bancos".
        is Op.BankEntry, is Op.CashFromBank, is Op.SettleCards, is Op.FinishRecon -> listOf(Permission.BANKS)
        // Cierre del año: quien lleva la contabilidad (Contabilidad pide "Reportes y ganancias"). Cerrar y reabrir, además,
        // solo el dueño (un administrador; ver deny). Un retiro de la caja, también quien maneja la caja.
        is Op.SaveAsset, is Op.DeleteAsset, is Op.SaveLoan, is Op.DeleteLoan, is Op.PayLoan, is Op.VoidLoanPayment, is Op.VoidOwnerDraw -> listOf(Permission.REPORTS)
        is Op.AddOwnerDraw -> if (op.source == YearEnd.CASH) listOf(Permission.REPORTS, Permission.CASH) else listOf(Permission.REPORTS)
        is Op.CloseYear, is Op.ReopenYear -> listOf(Permission.REPORTS)
    }

    /**
     * Caja y bancos (Fase 2): el banco de donde sale un pago. Pagar desde la caja sigue con sus permisos de siempre;
     * desde un banco, además hace falta "Caja y bancos".
     */
    fun bankOf(op: Op): PayFrom? = when (op) {
        is Op.PayPayable -> op.bank
        is Op.PayPayroll -> op.bank
        is Op.GiveAdvance -> op.bank
        is Op.MarkCommissionPaid -> op.bank
        is Op.PayGovernment -> op.bank
        is Op.PaySeverance -> op.bank
        is Op.RepayAdvance -> op.bank
        is Op.PayLoan -> op.bank
        is Op.AddOwnerDraw -> op.bank
        is Op.DebtOp -> Debts.bankOf(op)
        else -> null
    }

    /** Operaciones que solo hace la nube: un equipo no puede decir que un cobro con tarjeta se aprobó. */
    fun cloudOnly(op: Op) = op is Op.StartPayment || op is Op.SetPaymentResult || op is Op.ExpirePayments || op is Op.CreatePayLink || op is Op.PayLinkOpened ||
        op is Op.AutoPayLink || op is Op.AutoPayCard || op is Op.AutoPayRemove || op is Op.AutoPayCharge || op is Op.AutoPayResult || op is Op.AutoPayRenew ||
        op is Op.AutoPayState ||
        // Fiados de equipos (88): el comprobante de transferencia lo sube el cliente en su página (lo anota la nube).
        op is Op.SaveFiadoProof ||
        // Mejoras (90): los mensajes que mandan los clientes por WhatsApp los anota la nube al recibirlos.
        op is Op.SaveClientMsg ||
        // Masajes (93): lo que respondió el cliente al recordatorio por WhatsApp lo anota la nube (un equipo solo quita el aviso).
        (op is Op.SetAppointmentWa && op.kind != Op.SetAppointmentWa.CLEAR) ||
        // Ajustar los módulos al tipo de negocio lo hace solo quien guarda los datos (la nube o el principal; ver TypeFit).
        op is Op.FitModulesToType

    fun can(user: AppUser, p: Permission) = p in Permissions.effective(user.role, user.permissions)

    /**
     * Revisa la operación para [user] (null = el dueño o un negocio sin usuarios). Devuelve el motivo del rechazo o null.
     * Un usuario puede cambiar su propio PIN aunque no administre usuarios.
     */
    fun deny(op: Op, user: AppUser?): String? {
        if (cloudOnly(op)) return "Los cobros con tarjeta los anota la nube"
        if (user == null) return null
        if (user.active != 1L) return "Tu usuario está desactivado"
        // Recursos Humanos: un empleado sin entrada al programa no hace nada en el programa (no tiene PIN ni sesión).
        if (user.usesApp == 0L) return "Ese empleado no entra al programa"
        if (op is Op.SaveUser && op.id == user.id && op.role == user.role && op.active && op.name.trim() == user.name) return null
        // Cerrar y reabrir el año: solo el dueño (un administrador).
        if ((op is Op.CloseYear || op is Op.ReopenYear) && user.role != Roles.ADMIN)
            return if (op is Op.CloseYear) "Solo el dueño puede cerrar el año" else "Solo el dueño puede reabrir el año"
        // Ponchar: cada quien por sí mismo (con su PIN); por otro, solo quien maneja los usuarios o Recursos Humanos.
        if (op is Op.ClockPunch && op.userId != user.id && !can(user, Permission.USERS) && !can(user, Permission.HR_STAFF)) return "Cada quien poncha con su propio PIN"
        if (op is Op.HrOp) HrBook.deny(op, user)?.let { return it }
        if (op is Op.StaffCardOp) StaffCards.deny(op, user) { can(user, it) }?.let { return it }
        SpaMine.deny(op, user)?.let { return it }
        val need = permissionFor(op) ?: return null
        if (need.none { can(user, it) }) return "No tienes permiso para esto (${need.first().title})"
        if (op is Op.DebtOp) Debts.deny(op) { can(user, it) }?.let { return it }
        if (op is Op.FiadoOp) Fiados.deny(op) { can(user, it) }?.let { return it }
        if (op is Op.DeliveryOp) Delivery.deny(op, user.role) { can(user, it) }?.let { return it }
        if (op is Op.EditProductsBatch) SheetEdit.deny(op) { can(user, it) }?.let { return it }
        if (op is Op.EnterEcfGoods && EcfEntry.touchesCatalog(op) && !can(user, Permission.CATALOG_EDIT))
            return "No tienes permiso para crear productos ni cambiar precios (${Permission.CATALOG_EDIT.title})"
        if (op is Op.ReceiveGoods && op.prices.isNotEmpty() && !can(user, Permission.CATALOG_EDIT))
            return "No tienes permiso para cambiar precios (${Permission.CATALOG_EDIT.title})"
        if (op is Op.BreakDown && op.cuts.any { it.price > 0 } && !can(user, Permission.CATALOG_EDIT))
            return "No tienes permiso para cambiar precios (${Permission.CATALOG_EDIT.title})"
        if (bankOf(op) != null && !can(user, Permission.BANKS)) return "No tienes permiso para pagar desde un banco (${Permission.BANKS.title})"
        if (op is Op.RecordSale && op.allowNoStock && !can(user, Permission.SELL_NO_STOCK)) return "No tienes permiso para vender sin existencias"
        if (op is Op.CreateOrder && op.allowNoStock && !can(user, Permission.SELL_NO_STOCK)) return "No tienes permiso para vender sin existencias"
        // Venta al por mayor (85): el botón "Por mayor" pide su permiso (o el PIN de un encargado, o un cliente por mayor).
        if (op is Op.RecordSale && op.wholesale && op.wholesaleBy.isBlank() && !can(user, Permission.WHOLESALE))
            return "No tienes permiso para vender al por mayor (${Permission.WHOLESALE.title})"
        if (op is Op.SaveQuote && op.wholesale && op.wholesaleBy.isBlank() && !can(user, Permission.WHOLESALE))
            return "No tienes permiso para cotizar al por mayor (${Permission.WHOLESALE.title})"
        if (op is Op.RecordSale && (op.paymentMethod == PaymentMethods.CREDIT || op.pays.any { it.method == PaymentMethods.CREDIT }) && !can(user, Permission.SELL_CREDIT))
            return "No tienes permiso para vender a crédito"
        return null
    }

    /** Pone en la operación el usuario verificado por el servidor (no el que diga el equipo). */
    fun stamp(op: Op, user: AppUser?, deviceId: String): Op {
        val name = user?.name ?: "Dueño"
        val id = user?.id
        return when (op) {
            is Op.RecordSale -> op.copy(userId = id, userName = name, deviceId = deviceId)
            // El pedido es de quien lo preparó; si la caja lo creó desde el QR del papelito, del vendedor que dice el papelito.
            is Op.CreateOrder -> if (op.source == Orders.SOURCE_QR) op else op.copy(sellerId = id, sellerName = name, deviceId = deviceId)
            is Op.VoidOrder -> op.copy(user = name)
            is Op.DeliverOrder -> op.copy(user = name)
            is Op.CallOrder -> op.copy(user = name)
            is Op.SaveRepair -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.AddRepairDeposit -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.SetRepairNote -> op.copy(user = name)
            is Op.SetRepairPhotos -> op.copy(user = name)
            is Op.SetRepairDiagnosis -> op.copy(user = name)
            is Op.SetRepairApproval -> op.copy(user = name)
            is Op.SendRepairNews -> op.copy(user = name)
            is Op.DeliverRepair -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.DeliverRepairs -> op.copy(userId = id, userName = name, deviceId = deviceId)
            is Op.SaveProduct -> op.copy(user = name)
            is Op.AddProductCode -> op.copy(user = name)
            is Op.DeleteProduct -> op.copy(user = name)
            is Op.SetProductsTax -> op.copy(user = name)
            is Op.SetProductsDiscount -> op.copy(user = name)
            is Op.SetProductsWholesale -> op.copy(user = name)
            is Op.SavePromo -> op.copy(user = name)
            is Op.SetPromoPaused -> op.copy(user = name)
            is Op.DeletePromo -> op.copy(user = name)
            is Op.SetProductsNoReorder -> op.copy(user = name)
            is Op.EditProductsBatch -> op.copy(user = name)
            is Op.SetProductPrices -> op.copy(user = name)
            is Op.SetProductPhotos -> op.copy(user = name)
            is Op.SetProductsArea -> op.copy(user = name)
            is Op.SetCategoryArea -> op.copy(user = name)
            is Op.AdjustStock -> op.copy(user = name)
            is Op.RegisterEntry -> op.copy(user = name)
            is Op.CashMove -> op.copy(user = name, deviceId = deviceId)
            is Op.CashCount -> op.copy(user = name, deviceId = deviceId)
            is Op.GiveClientCredit -> op.copy(user = name, deviceId = deviceId)
            is Op.CashOutClientCredit -> op.copy(user = name, deviceId = deviceId)
            is Op.RemoveClientCredit -> op.copy(user = name, deviceId = deviceId)
            is Op.AdjustPoints -> op.copy(user = name, deviceId = deviceId)
            is Op.SetUserActive -> op.copy(by = name, byId = id)
            is Op.DeleteUser -> op.copy(byId = id)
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
            is Op.CreateBooking -> op.copy(user = name, source = BookingSource.COUNTER, withDeposit = false)
            is Op.RefundPayment -> op.copy(user = name)
            is Op.SaveBankAccount -> op.copy(user = name)
            is Op.DepositCash -> op.copy(user = name, deviceId = deviceId)
            is Op.MoveMoney -> op.copy(user = name)
            is Op.CheckTransfer -> op.copy(user = name, deviceId = deviceId)
            is Op.BankEntry -> op.copy(user = name)
            is Op.CashFromBank -> op.copy(user = name, deviceId = deviceId)
            is Op.SettleCards -> op.copy(user = name)
            is Op.FinishRecon -> op.copy(user = name, deviceId = deviceId)
            is Op.CancelPayLink -> op.copy(user = name)
            is Op.SetAutoPay -> op.copy(user = name)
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
            is Op.SaveSpaBlock -> op.copy(user = name)
            is Op.RemoveSpaBlock -> op.copy(user = name)
            is Op.ForgiveNoShows -> op.copy(user = name)
            is Op.SaveSpaExtra -> op.copy(user = name)
            is Op.SaveSpaNote -> op.copy(user = name)
            is Op.VoidSessionUse -> op.copy(user = name)
            is Op.VoidCreditPayment -> op.copy(user = name, deviceId = deviceId)
            is Op.SaveQuote -> op.copy(user = name)
            is Op.OpenCash -> op.copy(user = name, deviceId = deviceId)
            is Op.CloseCash -> op.copy(user = name)
            is Op.SetRepairStatus -> op.copy(user = name)
            // El costo de un servicio con precio al vender solo lo pone quien ve los costos (si no, el de la ficha).
            is Op.AddRepairLine -> op.copy(user = name, cost = op.cost.takeIf { user == null || can(user, Permission.REPORTS) || can(user, Permission.COST_EDIT) })
            is Op.RemoveRepairLine -> op.copy(user = name)
            is Op.SetRepairLabor -> op.copy(user = name)
            is Op.SavePurchase -> op.copy(user = name)
            is Op.SavePurchaseOrder -> op.copy(user = name)
            is Op.DeletePurchaseOrder -> op.copy(user = name)
            is Op.SaveReceiving -> op.copy(user = name)
            is Op.ReceiveGoods -> op.copy(user = name)
            is Op.VoidPurchase -> op.copy(user = name)
            is Op.EnterEcfGoods -> op.copy(user = name)
            is Op.UndoEcfGoods -> op.copy(user = name)
            is Op.MarkEcfExpense -> op.copy(user = name)
            is Op.MarkScaleSent -> op.copy(user = name)
            is Op.ImportScaleItems -> op.copy(user = name)
            is Op.SetScaleCodes -> op.copy(user = name)
            is Op.StockLoss -> op.copy(user = name)
            is Op.BreakDown -> op.copy(user = name)
            is Op.SaveAsset -> op.copy(user = name, deviceId = deviceId)
            is Op.DeleteAsset -> op.copy(user = name)
            is Op.SaveLoan -> op.copy(user = name)
            is Op.DeleteLoan -> op.copy(user = name)
            is Op.PayLoan -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidLoanPayment -> op.copy(user = name, deviceId = deviceId)
            is Op.AddOwnerDraw -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidOwnerDraw -> op.copy(user = name, deviceId = deviceId)
            is Op.CloseYear -> op.copy(user = name)
            is Op.SaveDebt -> op.copy(user = name, deviceId = deviceId)
            is Op.PayDebt -> op.copy(user = name, deviceId = deviceId)
            is Op.VoidDebtPayment -> op.copy(user = name, deviceId = deviceId)
            is Op.RescheduleDebt -> op.copy(user = name)
            is Op.ForgiveDebt -> op.copy(user = name)
            is Op.DeleteDebt -> op.copy(user = name, deviceId = deviceId)
            is Op.SignDebt -> op.copy(user = name)
            is Op.TakeOwnerCash -> op.copy(user = name, deviceId = deviceId)
            is Op.EnvaseOp -> Envases.stamp(op, name, deviceId)
            is Op.FiadoOp -> Fiados.stamp(op, name, deviceId)
            is Op.RecipeOp -> Recipes.stamp(op, name, deviceId)
            is Op.DeliveryOp -> Delivery.stamp(op, name, id, deviceId)
            is Op.ShopOp -> ShopOps.stamp(op, name)
            is Op.StaffCardOp -> StaffCards.stamp(op, name, deviceId)
            is Op.ReopenYear -> op.copy(user = name)
            is Op.ApplyCount -> op.copy(user = name)
            is Op.ReturnSale -> op.copy(user = name, deviceId = deviceId)
            is Op.ChangeVoucherOut -> op.copy(user = name, deviceId = deviceId)
            is Op.AddUnits -> op.copy(user = name)
            is Op.ReserveFiscalBlock -> op.copy(deviceId = deviceId)
            is Op.ReleaseFiscalBlocks -> op.copy(deviceId = deviceId)
            is Op.ReissueEcf -> op.copy(user = name, deviceId = deviceId)
            is Op.AnswerReceivedEcf -> op.copy(user = name)
            is Op.ClockFix -> op.copy(by = name)
            is Op.MarkCommissionPaid -> op.copy(by = name, deviceId = deviceId)
            is Op.PayPayroll -> op.copy(by = name, deviceId = deviceId)
            // La hora del ponchado la pone la nube (no el reloj del equipo).
            is Op.ClockPunch -> op.copy(at = Time.now(), device = deviceId)
            is Op.GiveAdvance -> op.copy(by = name, deviceId = deviceId)
            is Op.PayGovernment -> op.copy(by = name, deviceId = deviceId)
            is Op.VoidGovPayment -> op.copy(by = name, deviceId = deviceId)
            is Op.PaySeverance -> op.copy(by = name, deviceId = deviceId)
            is Op.SignSeverance -> op.copy(by = name)
            // Recursos Humanos: a nombre de quien lo hizo (y el pedido de permiso, de quien lo pide si no maneja permisos).
            is Op.SaveEmployee -> op.copy(by = name)
            is Op.SaveLeave -> op.copy(by = name, userId = if (op.request && user != null && !can(user, Permission.HR_LEAVE) && !can(user, Permission.USERS)) user.id else op.userId)
            is Op.DecideLeave -> op.copy(by = name)
            is Op.VoidLeave -> op.copy(by = name)
            is Op.GiveRaise -> op.copy(by = name)
            is Op.RepayAdvance -> op.copy(by = name, deviceId = deviceId)
            is Op.SaveOvertime -> op.copy(by = name)
            is Op.SaveHrDoc -> op.copy(by = name)
            is Op.MarkPayslipSent -> op.copy(by = name)
            // Modo ponchador (60): el equipo lo pone quien la recibe; la hora es la del ponchador (pudo estar sin internet).
            is Op.KioskPunch -> op.copy(device = deviceId)
            is Op.SetPonchador -> op.copy(deviceId = deviceId, by = name)
            is Op.SetPunchPin -> op.copy(by = name)
            is Op.PrintCarnet -> op.copy(by = name)
            is Op.VoidPunch -> op.copy(by = name)
            // El certificado de la nube y sus copias los anota solo la nube (un equipo solo puede vaciar la lista de copias).
            // La llave de los enlaces del taller también: si un equipo la cambiara, los recibos ya impresos dejarían de servir.
            is Op.SaveSettings -> op.copy(values = op.values.filter { (k, v) -> k != "fiscalCloudCert" && k != "payAccounts" && k != "punchKey" && k != "ponchadores" &&
                k != "staffCardKey" && k != "staffCardTag" &&
                // WhatsApp automático (89): lo público de la conexión lo escribe solo la nube (al conectar, probar o crear plantillas).
                k != WhatsAppAuto.SETTING &&
                k != "repairKey" && (k != "fiscalCertCopies" || v.isEmpty()) })
            else -> op
        }
    }
}
