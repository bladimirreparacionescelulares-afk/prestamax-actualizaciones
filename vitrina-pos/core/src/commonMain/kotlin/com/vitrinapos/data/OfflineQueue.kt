package com.vitrinapos.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Trabajar sin internet (1.71): lo de todos los días se guarda en el equipo y se envía solo al volver la red.
 *
 * Lo que el equipo crea sin conexión lleva un número provisional muy por encima de los de la nube (no chocan nunca);
 * cuando la nube lo recibe, los cambios que siguen en la cola y lo nombraban pasan a usar el número de la nube.
 * Lo que depende de la nube para estar bien (tarjetas de regalo, cobros en línea, usuarios, sucursales, nómina, crear un
 * fiado…) sigue pidiendo internet. El saldo a favor y los puntos se usan sin internet hasta lo que el equipo sabe que tiene
 * el cliente; si al llegar tenía menos (otra caja lo gastó), la venta queda y lo de más queda "por revisar".
 * El cambio que se deja como saldo a favor también se guarda sin internet (entra al saldo y a la caja aquí, y se confirma al llegar).
 */
object OfflineQueue {
    /** Primer número provisional (por debajo de 2^53: cabe en cualquier JSON). Ninguna fecha ni monto llega aquí. */
    const val PROVISIONAL = 4_000_000_000_000_000L

    fun isProvisional(n: Long) = n >= PROVISIONAL

    /** Una fila con número provisional (también la existencia "producto:sucursal" de un producto provisional). */
    fun isProvisionalKey(key: String) = key.split(':').any { p -> p.toLongOrNull()?.let(::isProvisional) == true }

    /** ¿Se puede guardar en el equipo sin conexión y enviarse después? */
    fun allowed(op: Op): Boolean = when (op) {
        is Op.SaveSettings, is Op.SaveCategory, is Op.DeleteCategory, is Op.SaveProduct, is Op.EnsureCodes, is Op.AddProductCode, is Op.DeleteProduct, is Op.SetProductsTax, is Op.SetProductsDiscount, is Op.SetProductsWholesale, is Op.PromoOp, is Op.SetProductsNoReorder, is Op.SetProductPrices, is Op.SetProductPhotos, is Op.EditProductsBatch,
        is Op.AdjustStock, is Op.RegisterEntry, is Op.AddUnits, is Op.StockLoss, is Op.ApplyCount,
        is Op.SaveClient, is Op.DeleteClient, is Op.SetClientArchived, is Op.SaveSupplier, is Op.DeleteSupplier,
        is Op.OpenCash, is Op.CloseCash, is Op.CashMove, is Op.CashCount, is Op.SetExpenseCategory, is Op.ReceiveCreditPayment,
        is Op.SaveQuote, is Op.SetQuoteStatus, is Op.DeleteQuote,
        is Op.SavePurchase, is Op.SavePayable, is Op.PayPayable,
        // Recibir mercancía (74): guardar lo recibido y terminar esperan en la cola como la compra.
        is Op.SaveReceiving, is Op.ReceiveGoods,
        // Carnicería: despiezar espera en la cola como la compra con que entró la pieza (van en orden).
        is Op.BreakDown,
        // Entrar mercancía desde la factura: la factura ya está en el equipo, se entra sin internet y se envía después.
        is Op.EnterEcfGoods, is Op.UndoEcfGoods, is Op.MarkEcfExpense,
        // Enviar a la báscula: lo enviado se anota sin internet (el archivo ya salió); traer de la báscula crea productos y pide internet.
        is Op.MarkScaleSent,
        is Op.SaveAppointment, is Op.SetAppointmentStatus, is Op.MarkReminded, is Op.UseSession,
        // Quitar el aviso de "quiere cambiarla" (93) espera en la cola como el cambio de estado de la cita.
        is Op.SetAppointmentWa,
        // Los extras de los servicios de masajes (95) esperan en la cola como la cita.
        is Op.SaveSpaExtra,
        // Masajes (92): bloquear horas y quitarlas esperan en la cola como las citas.
        is Op.SaveSpaBlock, is Op.RemoveSpaBlock,
        // Masajes (94): perdonar las faltas de un cliente espera en la cola como las citas.
        is Op.ForgiveNoShows,
        // Masajes (96): la nota de la sesión espera en la cola como el cambio de estado de la cita.
        is Op.SaveSpaNote,
        // Taller: la nota de la orden espera en la cola como el cambio de estado; un abono más pide internet (es una venta).
        is Op.SetRepairNote,
        // Fotos, diagnóstico del técnico y presupuesto aprobado (73): esperan en la cola como la nota (la foto se sube aparte).
        is Op.SetRepairPhotos, is Op.SetRepairDiagnosis, is Op.SetRepairApproval,
        // Novedad al cliente: espera en la cola como el cambio de estado (el cliente la ve cuando llega a la nube).
        is Op.SendRepairNews,
        is Op.SetRepairStatus, is Op.SetWashStatus, is Op.SetWashTip, is Op.SetWashPhotos, is Op.MarkWashReminded,
        is Op.ClockPunch, is Op.KioskPunch, is Op.ClockFix, is Op.SetUserProfile, is Op.LogEvent, is Op.SaveInsurer, is Op.SetInsuranceRx, is Op.SaveLot, is Op.RemoveLot,
        // Caja y bancos: depositar, mover y revisar transferencias esperan en la cola; crear una cuenta pide internet.
        is Op.DepositCash, is Op.MoveMoney, is Op.CheckTransfer,
        // Fase 2: un gasto del banco, sacar efectivo para la caja y el depósito de las tarjetas también esperan en la cola.
        // Terminar el cuadre pide internet: confirma muchas transferencias a la vez y debe ver lo último de los otros equipos.
        is Op.BankEntry, is Op.CashFromBank, is Op.SettleCards,
        // Vender y cobrar en caja: el pedido se arma sin internet con su número provisional ("P-K7-03") y el QR del papelito;
        // anularlo y entregarlo también esperan en la cola.
        is Op.CreateOrder, is Op.VoidOrder, is Op.DeliverOrder, is Op.RegisterStation,
        // Áreas del negocio: poner productos o una categoría en un área y el área de un equipo esperan en la cola;
        // crear un área y las áreas de un empleado piden internet (como las sucursales y los usuarios).
        is Op.SetProductsArea, is Op.SetCategoryArea, is Op.SetDeviceAreas, is Op.RegisterAreaDevice,
        // Cierre del año: anotar equipos, préstamos, cuotas y retiros espera en la cola (como un gasto o un pago); cerrar y
        // reabrir el año piden internet (deben ver lo último de todos los equipos).
        is Op.SaveAsset, is Op.DeleteAsset, is Op.SaveLoan, is Op.PayLoan, is Op.AddOwnerDraw,
        // Envases retornables (74): como la venta, devolver el depósito en la caja, el camión, el conteo y los tipos esperan en la cola.
        is Op.EnvaseOp,
        // Recetas y producción (77): la receta, producir y anular esperan en la cola (como un ajuste de inventario).
        is Op.RecipeOp,
        // Puntos para clientes: el ajuste a mano espera en la cola (usar puntos al cobrar va con la venta sin internet, hasta lo
        // que el equipo sabe que tiene el cliente: ver Repository.recordSaleOffline).
        is Op.AdjustPoints,
        // Carnet de permisos (87): cada autorización queda anotada aunque no haya internet (se revisó en el equipo).
        is Op.LogAuthorization,
        -> true
        // Un equipo o un turno nuevo lleva un código impreso para el cliente: lo da la nube, para que el papel y el sistema digan lo mismo.
        // Cambiar uno que ya existe sí se puede sin internet.
        is Op.SaveRepair -> op.draft.id != null
        is Op.SaveWashTicket -> op.id != null
        // Pedidos a domicilio (77): el mensajero sin internet sale, cobra y devuelve (la venta se registra al llegar); la tienda
        // prepara, pesa y cambia un pedido que ya existe. Tomar uno nuevo lleva su número (#58): pide internet, como recibir el
        // efectivo del mensajero (debe ver lo último que cobró) y su ficha. La ubicación de cada minuto no espera en la cola.
        is Op.MoveDelivery, is Op.WeighDelivery, is Op.ChargeDelivery, is Op.ReturnDelivery -> true
        is Op.SaveDelivery -> op.id != null
        // Fiados de equipos (88): cobrar cuotas (también con recargo: su venta lleva el e-CF firmado en el equipo) y anotar un
        // mensaje esperan en la cola como un abono; hacer el fiado pide internet (número, enlace del cliente y revisión del cliente).
        is Op.FiadoOp -> Fiados.offline(op)
        // Vitrina Pedidos (81): aceptar, rechazar y la marca "en la app" esperan en la cola como "Empezar a preparar".
        is Op.AcceptShopOrder, is Op.RejectShopOrder, is Op.SetShopItems -> true
        // Taller: entregar (uno o varios equipos juntos, 85) espera en la cola como una venta: en el equipo queda con número
        // provisional ("Venta pendiente P3") y su e-CF firmado aquí; si al llegar la orden ya se entregó en otro equipo, la venta
        // queda (el dinero entró), no se mueve el inventario otra vez y queda "para revisar" (ver Repository.deliverRepairLocal).
        is Op.DeliverRepair, is Op.DeliverRepairs -> true
        else -> false
    }

    /**
     * Ya se cobró sin internet (el dinero entró): la nube lo acepta aunque el plan haya vencido o la versión sea vieja,
     * como una venta hecha sin internet.
     */
    fun alreadyCharged(op: Op): Boolean = when (op) {
        is Op.RecordSale -> op.offline
        is Op.DeliverRepair -> op.offline
        is Op.DeliverRepairs -> op.offline
        is Op.CollectFiado -> op.offline
        is Op.ReceiveCreditPayment -> op.offline
        else -> false
    }

    /** El e-CF que un equipo firmó sin internet y viaja con la operación (null = la nube o el principal firman). */
    fun ecfOf(op: Op): com.vitrinapos.fiscal.EcfIssued? = when (op) {
        is Op.RecordSale -> op.ecf
        is Op.DeliverRepair -> op.ecf
        is Op.DeliverRepairs -> op.ecf
        is Op.CollectFiado -> op.feeEcf
        else -> null
    }

    /**
     * Lo que tiene que entender el principal de la red ([com.vitrinapos.net.NET_LEVEL_OFFLINE_MORE]): uno de antes rechazaría
     * el saldo o los puntos que el cliente ya no tenía (y la venta quedaría aparte) o firmaría otro e-CF para la entrega del
     * taller o el recargo del fiado. Espera en la cola hasta que lo actualicen.
     */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.RecordSale -> op.offline && (op.creditPay > 0 || op.pointsUsed > 0)
        is Op.DeliverRepair -> op.offline
        is Op.DeliverRepairs -> op.offline
        is Op.CollectFiado -> op.offline && op.fee > 0
        else -> false
    }

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para enviar lo que se cobró sin internet (saldo a favor, puntos, entregas del taller y recargos de fiados)"

    /**
     * El cambio que se dejó como saldo a favor sin internet ([com.vitrinapos.net.NET_LEVEL_CHANGE_OFFLINE]): uno de antes
     * rechazaría la venta si el cliente ya no existe (y quedaría aparte). Espera en la cola hasta que lo actualicen.
     */
    fun needsChangePrincipal(op: Op): Boolean = op is Op.RecordSale && op.offline && op.keepChange

    fun oldChangePrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para enviar las ventas donde el cambio quedó como saldo a favor sin internet"

    /** La notita de Cobrar cuando se usa saldo a favor o puntos sin internet (o se deja el cambio como saldo). */
    const val CONFIRM_TEXT = "Sin internet: se confirma al conectarse"

    /** ¿Nombra algo creado sin conexión que todavía no llegó a la nube? */
    fun mentionsProvisional(e: JsonElement): Boolean = when (e) {
        is JsonPrimitive -> !e.isString && e.longOrNull?.let(::isProvisional) == true
        is JsonObject -> e.values.any(::mentionsProvisional)
        is JsonArray -> e.any(::mentionsProvisional)
        else -> false
    }

    /** Cambia el número provisional [from] por el de la nube [to] en un cambio que sigue en la cola. */
    fun remap(e: JsonElement, from: Long, to: Long): JsonElement = when (e) {
        is JsonPrimitive -> if (!e.isString && e.longOrNull == from) JsonPrimitive(to) else e
        is JsonObject -> JsonObject(e.mapValues { remap(it.value, from, to) })
        is JsonArray -> JsonArray(e.map { remap(it, from, to) })
        else -> e
    }
}
