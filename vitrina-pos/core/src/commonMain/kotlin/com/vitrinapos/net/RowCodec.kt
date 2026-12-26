package com.vitrinapos.net

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Lee y escribe filas completas de las tablas compartidas como JSON,
 * para copiarlas del equipo principal a los demás.
 */
object RowCodec {
    enum class T { L, D, S }

    class Table(val name: String, val key: String, val cols: List<Pair<String, T>>) {
        val keyIsText get() = cols.first { it.first == key }.second == T.S
    }

    private fun t(name: String, vararg cols: Pair<String, T>, key: String = "id") = Table(name, key, cols.toList())
    private val L = T.L
    private val D = T.D
    private val S = T.S

    val tables: Map<String, Table> = listOf(
        t("setting", "key" to S, "content" to S, key = "key"),
        t("category", "id" to L, "name" to S, "color" to L, "areaId" to L),
        t(
            "product", "id" to L, "name" to S, "code" to S, "categoryId" to L, "supplierId" to L, "cost" to L, "price" to L,
            "stock" to D, "minStock" to D, "unit" to S, "taxable" to L, "trackStock" to L, "imagePath" to S, "description" to S,
            "active" to L, "createdAt" to L, "updatedAt" to L, "isService" to L, "serialized" to L, "variantGroup" to S, "variantName" to S, "altCodes" to S,
            "sessions" to L, "sessionDays" to L, "membership" to L, "rollover" to L, "packs" to S, "washPrices" to S, "washPlan" to S, "scaleCode" to S, "shelfDays" to L,
            "activeIngredient" to S, "strength" to S, "dosageForm" to S, "lab" to S, "rxRequired" to L, "controlled" to S, "taxRate" to D,
            "weighTare" to D, "weighMin" to D, "weighQuick" to L, "areaId" to L,
            // Ofertas (64).
            "offerPrice" to L, "offerUntil" to S,
            // Servicios con precio y costo al vender (65).
            "askPrice" to L, "askDetail" to S,
            // Carnicería (66).
            "buyUnit" to S, "carcass" to L,
            // Descuento del producto (72).
            "discountPct" to L, "discountUntil" to S,
            // "No volver a pedir" (77).
            "noReorder" to L,
            // Venta al por mayor (85).
            "wholesaleMode" to L, "wholesalePrice" to L, "wholesaleMin" to D,
            // Se reserva en la página de masajes (91).
            "bookSpa" to L,
        ),
        t("client", "id" to L, "name" to S, "phone" to S, "email" to S, "docId" to S, "address" to S, "notes" to S, "createdAt" to L, "creditLimit" to L, "healthNotes" to S,
            "birthday" to S, "consentAt" to L, "consentNotes" to S, "archived" to L, "wholesale" to L,
            // WhatsApp automático (89): el permiso del cliente.
            "waOptIn" to L, "waOptAt" to L),
        t("supplier", "id" to L, "name" to S, "contact" to S, "phone" to S, "email" to S, "docId" to S, "address" to S, "notes" to S, "createdAt" to L),
        t(
            "sale", "id" to L, "number" to L, "clientId" to L, "clientName" to S, "gross" to L, "discount" to L, "tax" to L, "total" to L,
            "costTotal" to L, "taxIncluded" to L, "paymentMethod" to S, "received" to L, "changeDue" to L, "status" to S, "quoteId" to L,
            "createdAt" to L, "deviceId" to S, "userId" to L, "userName" to S, "branchId" to L, "balance" to L, "dueAt" to L, "giftPaid" to L, "insured" to L,
            "sellerId" to L, "sellerName" to S, "orderId" to L, "areaId" to L, "creditPaid" to L, "wholesale" to L,
        ),
        // Vender y cobrar en caja: los pedidos que arma el vendedor y cobra la caja (se ven en vivo en las cajas).
        t(
            "saleOrder", "id" to L, "uid" to S, "number" to S, "day" to S, "seq" to L, "clientId" to L, "clientName" to S, "clientDoc" to S,
            "note" to S, "ecfType" to L, "items" to S, "total" to L, "discount" to L, "status" to S, "reserve" to L, "expiresAt" to L, "sellerId" to L,
            "sellerName" to S, "deviceId" to S, "quoteId" to L, "saleId" to L, "saleNumber" to L, "cashierName" to S, "paidAt" to L,
            "deliveredAt" to L, "deliveredBy" to S, "voidReason" to S, "calledAt" to L, "calledBy" to S, "source" to S, "branchId" to L,
            "createdAt" to L, "updatedAt" to L, "callName" to S, "voidedAt" to L, "voidedBy" to S, "areaId" to L,
        ),
        // Tarjetas de regalo: lotes, cada tarjeta y lo que se pagó con ellas.
        t(
            "giftBatch", "id" to L, "name" to S, "kind" to S, "amount" to L, "productId" to L, "productName" to S, "price" to L, "sold" to L,
            "qty" to L, "expiresAt" to L, "template" to S, "title" to S, "message" to S, "background" to S, "status" to S, "userName" to S,
            "branchId" to L, "createdAt" to L, "items" to S,
            // Cambiar por otro producto (84): el vale de cambio, de qué venta y devolución salió.
            "originSaleId" to L, "returnId" to L,
        ),
        t(
            "giftCard", "id" to L, "code" to S, "batchId" to L, "status" to S, "balance" to L, "saleId" to L, "soldAt" to L, "clientId" to L,
            "packageId" to L, "toName" to S, "fromName" to S, "usedAt" to L, "updatedAt" to L, "createdAt" to L,
        ),
        // Lavadero: turnos con su ticket.
        t(
            "washTicket", "id" to L, "day" to S, "number" to L, "code" to S, "plate" to S, "vehicleType" to S, "color" to S, "model" to S,
            "clientId" to L, "clientName" to S, "phone" to S, "items" to S, "total" to L, "minutes" to L, "status" to S, "bay" to L, "washer" to S,
            "note" to S, "reservation" to S, "saleId" to L, "userName" to S, "branchId" to L, "createdAt" to L, "startedAt" to L, "readyAt" to L,
            "deliveredAt" to L, "updatedAt" to L, "tip" to L, "washerPct" to L,
            "reward" to L, "suppliesUsed" to L, "photos" to S, "memberId" to L,
        ),
        // Lavadero: socios con membresía o paquete de lavados.
        t(
            "washMember", "id" to L, "clientId" to L, "clientName" to S, "phone" to S, "productId" to L, "planName" to S, "monthly" to L,
            "plates" to S, "washes" to L, "used" to L, "paidUntil" to L, "status" to S, "saleId" to L, "prevPaidUntil" to L, "prevUsed" to L,
            "prevWashes" to L, "prevSaleId" to L, "branchId" to L, "createdAt" to L, "updatedAt" to L,
            "code" to S, "secret" to S, "remindedAt" to L,
        ),
        // Reservas en línea (lavadero y masajes).
        t(
            "booking", "id" to L, "code" to S, "secret" to S, "kind" to S, "startAt" to L, "minutes" to L, "clientName" to S, "phone" to S,
            "plate" to S, "vehicleType" to S, "items" to S, "total" to L, "therapist" to S, "note" to S, "status" to S, "source" to S,
            "appointmentId" to L, "washTicketId" to L, "cancelledBy" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L,
            "deposit" to L, "paid" to L,
        ),
        // Cobros en línea con tarjeta.
        t(
            "payment", "id" to L, "kind" to S, "provider" to S, "env" to S, "orderNumber" to S, "bookingId" to L, "memberId" to L,
            "clientName" to S, "phone" to S, "concept" to S, "amount" to L, "status" to S, "authCode" to S, "card" to S, "ref" to S, "message" to S,
            "saleId" to L, "refundedAt" to L, "branchId" to L, "createdAt" to L, "updatedAt" to L, "linkId" to L, "creditNumber" to L, "usd" to L,
            "autoPayId" to L,
        ),
        // Membresías que se cobran solas: solo lo que se puede mostrar (marca, últimos 4, vencimiento y cómo va el cobro).
        // La clave de la tarjeta queda cifrada en la nube (fuera de las tablas compartidas) y los intentos (autoCharge) tampoco viajan.
        t(
            "autoPay", "id" to L, "kind" to S, "memberId" to L, "clientId" to L, "clientName" to S, "provider" to S, "brand" to S, "last4" to S,
            "expires" to S, "active" to L, "state" to S, "reason" to S, "attempts" to L, "dueAt" to L, "nextTryAt" to L, "lastChargeAt" to L,
            "consentAt" to L, "linkCode" to S, "linkExpiresAt" to L, "branchId" to L, "createdAt" to L, "updatedAt" to L,
        ),
        t(
            "payLink", "id" to L, "code" to S, "target" to S, "clientId" to L, "quoteId" to L, "clientName" to S, "phone" to S, "concept" to S,
            "detail" to S, "amount" to L, "provider" to S, "expiresAt" to L, "status" to S, "paymentId" to L, "opens" to L, "lastOpenAt" to L,
            "user" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L, "fiadoId" to L,
        ),
        // Importaciones de productos (para deshacerlas).
        t("importLog", "id" to L, "batch" to S, "fileName" to S, "created" to L, "updated" to L, "undo" to S, "status" to S, "userName" to S, "createdAt" to L),
        // Membresías: el cliente, su plan y hasta cuándo tiene pagado.
        t(
            "membership", "id" to L, "clientId" to L, "productId" to L, "status" to S, "startedAt" to L, "paidUntil" to L, "pausedAt" to L,
            "note" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L,
        ),
        // Cuentas por pagar y sus pagos.
        t(
            "payable", "id" to L, "kind" to S, "supplierId" to L, "supplierName" to S, "concept" to S, "docNumber" to S, "purchaseId" to L,
            "receivedId" to L, "amount" to L, "balance" to L, "dueAt" to L, "status" to S, "recurring" to S, "note" to S, "userName" to S,
            "branchId" to L, "createdAt" to L, "updatedAt" to L, "category" to S, "areaId" to L,
        ),
        t(
            "payablePayment", "id" to L, "payableId" to L, "amount" to L, "method" to S, "note" to S, "status" to S, "userName" to S,
            "deviceId" to S, "branchId" to L, "createdAt" to L,
        ),
        t("giftUse", "id" to L, "cardId" to L, "saleId" to L, "amount" to L, "status" to S, "userName" to S, "createdAt" to L, "kind" to S),
        // Centro de masajes: paquetes de los clientes y sesiones usadas.
        t(
            "clientPackage", "id" to L, "clientId" to L, "productId" to L, "saleId" to L, "name" to S, "sessions" to L, "used" to L,
            "expiresAt" to L, "status" to S, "branchId" to L, "createdAt" to L, "giftFrom" to S, "membership" to L,
        ),
        t(
            "sessionUse", "id" to L, "packageId" to L, "clientId" to L, "number" to L, "therapist" to S, "room" to S, "note" to S,
            "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "tip" to L,
        ),
        // Citas del centro de masajes.
        t(
            "appointment", "id" to L, "clientId" to L, "clientName" to S, "phone" to S, "productId" to L, "service" to S, "packageId" to L,
            "therapist" to S, "room" to S, "startAt" to L, "minutes" to L, "status" to S, "note" to S, "useId" to L, "price" to L,
            "userName" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L, "remindedAt" to L, "tip" to L,
            "waConfirmedAt" to L, "waChangeAt" to L, "extras" to S,
        ),
        // Masajes (92): horas bloqueadas de un terapeuta en la agenda.
        t("spaBlock", "id" to L, "therapist" to S, "startAt" to L, "endAt" to L, "reason" to S, "userName" to S, "voided" to L, "branchId" to L,
            "createdAt" to L, "updatedAt" to L),
        // Masajes (94): las faltas perdonadas ("No vino" que ya no cuenta para la regla de Reservas en línea).
        t("noShowPardon", "id" to L, "appointmentId" to L, "userName" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        // Masajes (96): la nota de cada sesión (una por cita).
        t("spaNote", "id" to L, "appointmentId" to L, "clientId" to L, "clientName" to S, "therapist" to S, "service" to S, "sessionAt" to L,
            "zones" to S, "pressure" to S, "oil" to S, "note" to S, "userName" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        // Abonos a ventas a crédito.
        t(
            "creditPayment", "id" to L, "number" to L, "clientId" to L, "saleId" to L, "amount" to L, "method" to S, "note" to S,
            "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L,
        ),
        // Caja y bancos (Fase 1): formas de pago de cada venta, cuentas del negocio y sus movimientos.
        t("salePay", "id" to L, "saleId" to L, "method" to S, "amount" to L, "received" to L, "accountId" to L, "ref" to S, "status" to S,
            "checkedBy" to S, "checkedAt" to L, "branchId" to L, "createdAt" to L),
        t("bankAccount", "id" to L, "kind" to S, "name" to S, "accountType" to S, "last4" to S, "opening" to L, "active" to L, "isDefault" to L,
            "note" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L, "feePct" to D, "processor" to S),
        t("bankMove", "id" to L, "accountId" to L, "amount" to L, "kind" to S, "status" to S, "saleId" to L, "payId" to L, "creditNumber" to L,
            "doc" to S, "note" to S, "deviceId" to S, "userName" to S, "checkedBy" to S, "checkedAt" to L, "branchId" to L, "createdAt" to L,
            "method" to S, "link" to S, "category" to S, "settleId" to L, "reconId" to L),
        // Caja y bancos (Fase 2): depósitos de las tarjetas y cuadres con el estado de cuenta.
        t("cardSettle", "id" to L, "cardsId" to L, "bankId" to L, "processor" to S, "gross" to L, "feePct" to D, "fee" to L, "feeTax" to L,
            "retention" to L, "net" to L, "count" to L, "fromAt" to L, "toAt" to L, "doc" to S, "category" to S, "status" to S, "userName" to S,
            "branchId" to L, "createdAt" to L),
        t("bankRecon", "id" to L, "accountId" to L, "fromAt" to L, "toAt" to L, "bankBalance" to L, "appBalance" to L, "matched" to L,
            "onlyBank" to L, "onlyApp" to L, "rows" to S, "fileName" to S, "userName" to S, "branchId" to L, "createdAt" to L),
        t("saleItem", "id" to L, "saleId" to L, "productId" to L, "name" to S, "code" to S, "qty" to D, "price" to L, "cost" to L, "taxable" to L, "serials" to S, "packQty" to D, "taxRate" to D,
            "areaId" to L, "listPrice" to L, "detail" to S, "listPct" to L, "promo" to S, "wholesale" to L, "retailPrice" to L),
        t(
            "quote", "id" to L, "number" to L, "clientId" to L, "clientName" to S, "gross" to L, "discount" to L, "tax" to L, "total" to L,
            "taxIncluded" to L, "validDays" to L, "notes" to S, "status" to S, "saleId" to L, "createdAt" to L, "updatedAt" to L, "userName" to S,
            "wholesale" to L, "wholesaleBy" to S,
        ),
        t("quoteItem", "id" to L, "quoteId" to L, "productId" to L, "name" to S, "code" to S, "qty" to D, "price" to L, "taxable" to L, "imagePath" to S, "taxRate" to D,
            "wholesale" to L, "retailPrice" to L),
        t("stockMove", "id" to L, "productId" to L, "type" to S, "qty" to D, "note" to S, "createdAt" to L, "userName" to S, "unitCost" to L, "balance" to D, "branchId" to L),
        t(
            "purchase", "id" to L, "number" to L, "supplierId" to L, "supplierName" to S, "supplierRnc" to S, "ncf" to S, "docDate" to L,
            "subtotal" to L, "tax" to L, "total" to L, "paymentMethod" to S, "status" to S, "note" to S, "userName" to S, "createdAt" to L, "branchId" to L,
        ),
        t("purchaseItem", "id" to L, "purchaseId" to L, "productId" to L, "name" to S, "qty" to D, "unitCost" to L, "serials" to S,
            "buyQty" to D, "buyUnit" to S, "buyCost" to L),
        // Carnicería (66): cada despiece de una pieza en sus cortes.
        t("breakdown", "id" to L, "pieceId" to L, "pieceName" to S, "weight" to D, "unit" to S, "cost" to L, "cuts" to S, "lossQty" to D,
            "saleValue" to L, "userName" to S, "branchId" to L, "createdAt" to L),
        // Cierre del año (68): equipos, préstamos y sus cuotas, retiros del dueño y el cierre de cada año.
        t("asset", "id" to L, "name" to S, "category" to L, "kind" to S, "boughtOn" to S, "cost" to L, "disposedOn" to S, "note" to S,
            "userName" to S, "deleted" to L, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("loan", "id" to L, "lender" to S, "principal" to L, "rate" to D, "installment" to L, "dueDay" to L, "startOn" to S, "note" to S,
            "userName" to S, "deleted" to L, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("loanPayment", "id" to L, "loanId" to L, "paidAt" to L, "interest" to L, "capital" to L, "source" to S, "accountId" to L, "note" to S,
            "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("ownerDraw", "id" to L, "drawnAt" to L, "amount" to L, "source" to S, "accountId" to L, "cashMoveId" to L, "bankMoveId" to L, "note" to S,
            "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        // Deudas sin venta (69): las de antes, los préstamos del negocio y las personales, con sus abonos.
        t("debt", "id" to L, "kind" to S, "clientId" to L, "clientName" to S, "clientPhone" to S, "reason" to S, "principal" to L, "rate" to D, "rateMode" to S,
            "interest" to L, "total" to L, "balance" to L, "plan" to S, "freq" to S, "cuotas" to S, "planFrom" to L, "sinceOn" to S, "guarantee" to S,
            "guaranteePhoto" to S, "note" to S, "source" to S, "accountId" to L, "signature" to S, "signedAt" to L, "status" to S, "forgiven" to L, "events" to S,
            "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("debtPayment", "id" to L, "debtId" to L, "number" to L, "personal" to L, "amount" to L, "interest" to L, "capital" to L, "method" to S, "accountId" to L,
            "note" to S, "status" to S, "takenAt" to L, "takenBy" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        // Envases retornables (74): los tipos con su depósito, qué envase lleva cada producto y el libro de los envases.
        t("envaseType", "id" to L, "name" to S, "emoji" to S, "deposit" to L, "supplierId" to L, "perCase" to L, "active" to L, "createdAt" to L, "updatedAt" to L),
        t("envaseLink", "id" to L, "productId" to L, "pack" to S, "envaseId" to L, "qty" to D, "createdAt" to L, "updatedAt" to L),
        t("envaseMove", "id" to L, "envaseId" to L, "kind" to S, "qty" to L, "empty" to L, "street" to L, "deposit" to L, "amount" to L, "saleId" to L,
            "clientId" to L, "clientName" to S, "supplierId" to L, "payableId" to L, "credit" to L, "reason" to S, "note" to S, "status" to S, "userName" to S,
            "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        // Promociones (77): las promociones (para todas las sucursales) y cada vez que una venta usó una.
        t("promo", "id" to L, "name" to S, "kind" to S, "productIds" to S, "items" to S, "categoryId" to L, "buy" to L, "pay" to L, "pct" to L, "amount" to L,
            "code" to S, "oncePerClient" to L, "maxUses" to L, "maxPerClient" to L, "maxPerSale" to L, "startOn" to S, "endOn" to S, "days" to L,
            "fromMin" to L, "toMin" to L, "paused" to L, "status" to S, "userName" to S, "createdAt" to L, "updatedAt" to L),
        t("promoUse", "id" to L, "promoId" to L, "saleId" to L, "clientId" to L, "amount" to L, "branchId" to L, "createdAt" to L),
        // Recetas y producción (79): la receta (id = el producto), lo que lleva, lo producido y lo que se rebajó.
        t("recipe", "id" to L, "mode" to S, "yieldQty" to D, "yieldUnit" to S, "minutes" to L, "extraName" to S, "extraCost" to L, "createdAt" to L, "updatedAt" to L),
        t("recipeLine", "id" to L, "productId" to L, "ingredientId" to L, "qty" to D, "unit" to S, "pos" to L, "createdAt" to L, "updatedAt" to L),
        t("production", "id" to L, "productId" to L, "kind" to S, "batches" to D, "qty" to D, "cost" to L, "saleId" to L, "saleItemId" to L, "back" to D,
            "madeBy" to S, "note" to S, "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("productionUse", "id" to L, "productionId" to L, "ingredientId" to L, "qty" to D, "cost" to L, "createdAt" to L, "updatedAt" to L),
        // Pedidos a domicilio (80): el pedido con su mensajero y su última ubicación, el efectivo entregado en la caja y la ficha del mensajero.
        t("delivery", "id" to L, "uid" to S, "number" to L, "status" to S, "origin" to S, "clientId" to L, "clientName" to S, "phone" to S, "address" to S,
            "reference" to S, "mapLink" to S, "zone" to S, "items" to S, "weigh" to S, "fee" to L, "total" to L, "pay" to S, "changeFor" to L, "accountId" to L,
            "payRef" to S, "note" to S, "courierId" to L, "courierName" to S, "preparedBy" to S, "preparedAt" to L, "outAt" to L, "deliveredAt" to L, "method" to S,
            "paid" to L, "received" to L, "cardAuth" to S, "cardLast4" to S, "photo" to S, "saleId" to L, "saleNumber" to L, "returnReason" to S, "returnedAt" to L,
            "handoverId" to L, "lat" to D, "lng" to D, "locAt" to L, "userId" to L, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L,
            "wholesale" to L),
        t("deliveryHandover", "id" to L, "courierId" to L, "courierName" to S, "amount" to L, "count" to L, "sessionId" to L, "note" to S, "userName" to S,
            "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("courier", "id" to L, "userId" to L, "fee" to L, "byZone" to L, "canCard" to L, "canCredit" to L, "shareLocation" to L, "createdAt" to L, "updatedAt" to L),
        // Vitrina Pedidos (81): lo del pedido que hizo el cliente por el enlace, "en la app" de cada producto y los teléfonos bloqueados.
        t("shopOrder", "id" to L, "deliveryId" to L, "code" to S, "customerId" to L, "phoneKey" to S, "payMethod" to S, "payPhoto" to S, "ifMissing" to S,
            "rnc" to S, "rncName" to S, "eta" to S, "acceptedAt" to L, "acceptedBy" to S, "rejectReason" to S, "savings" to L, "createdAt" to L, "updatedAt" to L,
            "verified" to L, "paymentId" to L, "points" to L, "pointsMoney" to L, "clientId" to L),
        t("shopItem", "id" to L, "shown" to L, "createdAt" to L, "updatedAt" to L),
        t("shopBlock", "id" to L, "phoneKey" to S, "name" to S, "reason" to S, "active" to L, "userName" to S, "createdAt" to L, "updatedAt" to L,
            "customerId" to L),
        // Vitrina Pedidos, fase 3 (83): la cuenta de la app vinculada a un cliente del negocio.
        t("shopLink", "id" to L, "customerId" to L, "clientId" to L, "name" to S, "phone" to S, "email" to S, "verified" to L, "auto" to L, "active" to L,
            "userName" to S, "createdAt" to L, "updatedAt" to L),
        // Fiados de equipos (88): el fiado (cliente, equipo, plan, contrato y lo del bloqueo de la Fase 2), sus cobros y los
        // comprobantes de transferencia del cliente.
        t("fiado", "id" to L, "number" to L, "saleId" to L, "clientId" to L, "clientName" to S, "clientPhone" to S, "clientEmail" to S, "clientDoc" to S,
            "refName" to S, "refPhone" to S, "photoFront" to S, "photoBack" to S, "photoFace" to S, "productId" to L, "device" to S, "brand" to S, "imei" to S,
            "price" to L, "down" to L, "downMethod" to S, "rate" to D, "interest" to L, "total" to L, "freq" to S, "freqDay" to L, "cuotas" to S, "planFrom" to L,
            "planAt" to L, "lateFee" to L, "graceDays" to L, "feesCarried" to L, "feesPaid" to L, "feesWaived" to L, "contract" to S, "signClient" to S,
            "signSeller" to S, "signedAt" to L, "status" to S, "closedAt" to L, "closeReason" to S, "lockProvider" to S, "lockDeviceId" to S, "lockState" to S,
            "lockLog" to S, "events" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L,
            // Mejoras (90): vendedor y comisión, cobrador, productos de más y el equipo recuperado.
            "sellerId" to L, "sellerName" to S, "commissionPct" to D, "commission" to L, "collectorId" to L, "collectorName" to S, "extras" to S,
            "recoverValue" to L, "recoverCond" to S),
        t("fiadoPay", "id" to L, "fiadoId" to L, "amount" to L, "fee" to L, "cuota" to L, "method" to S, "accountId" to L, "creditNumber" to L, "feeSaleId" to L,
            "note" to S, "status" to S, "userName" to S, "deviceId" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L,
            "paymentId" to L, "overpay" to L, "overpayBackAt" to L, "overpayBack" to S),
        // Mensajes de clientes por WhatsApp (90).
        t("clientMsg", "id" to L, "clientId" to L, "fiadoId" to L, "phone" to S, "text" to S, "status" to S, "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("fiadoProof", "id" to L, "fiadoId" to L, "amount" to L, "photo" to S, "note" to S, "status" to S, "payId" to L, "decidedBy" to S, "reason" to S,
            "branchId" to L, "createdAt" to L, "updatedAt" to L),
        t("yearClose", "id" to L, "year" to L, "closedAt" to L, "closedBy" to S, "reopenedAt" to L, "reopenedBy" to S, "note" to S, "createdAt" to L, "updatedAt" to L),
        t(
            "productUnit", "id" to L, "productId" to L, "serial" to S, "status" to S, "cost" to L, "purchaseId" to L, "saleId" to L,
            "note" to S, "createdAt" to L, "updatedAt" to L, "branchId" to L,
        ),
        t(
            "saleReturn", "id" to L, "saleId" to L, "total" to L, "tax" to L, "cost" to L, "method" to S, "reason" to S, "deviceId" to S,
            "userName" to S, "createdAt" to L, "branchId" to L, "owedOff" to L,
        ),
        t(
            "saleReturnItem", "id" to L, "returnId" to L, "saleItemId" to L, "productId" to L, "name" to S, "qty" to D, "amount" to L,
            "restock" to L, "serials" to S,
        ),
        t("stockCount", "id" to L, "number" to L, "note" to S, "products" to L, "diffQty" to D, "diffValue" to L, "userName" to S, "createdAt" to L, "branchId" to L),
        t("auditLog", "id" to L, "action" to S, "detail" to S, "userName" to S, "device" to S, "createdAt" to L),
        t("stockCountItem", "id" to L, "countId" to L, "productId" to L, "name" to S, "expected" to D, "counted" to D, "cost" to L),
        t(
            "cashSession", "id" to L, "openedAt" to L, "openingAmount" to L, "closedAt" to L, "expectedAmount" to L, "countedAmount" to L,
            "notes" to S, "deviceId" to S, "userName" to S, "branchId" to L, "areaId" to L,
        ),
        t("cashMove", "id" to L, "sessionId" to L, "type" to S, "amount" to L, "note" to S, "userName" to S, "createdAt" to L, "category" to S, "ref" to S),
        // Conteos de prueba de la caja (71): solo informan, no mueven dinero.
        t("cashCount", "id" to L, "sessionId" to L, "counted" to L, "expected" to L, "note" to S, "userName" to S, "deviceId" to S, "createdAt" to L),
        t("appUser", "id" to L, "name" to S, "pinHash" to S, "role" to S, "active" to L, "createdAt" to L, "permissions" to S, "branches" to S,
            "photo" to S, "phone" to S, "cedula" to S, "jobTitle" to S, "hiredAt" to L, "address" to S, "emergencyName" to S, "emergencyPhone" to S, "notes" to S,
            "schedule" to S, "clockRequired" to L, "salesPct" to D, "salary" to L, "payFreq" to S, "areas" to S,
            // Recursos Humanos (59).
            "usesApp" to L, "birthday" to S, "email" to S, "workArea" to L, "contract" to S, "payMethod" to S, "bankName" to S, "bankAccount" to S,
            "nss" to S, "afp" to S, "ars" to S,
            // Modo ponchador (60).
            "punchPin" to S, "carnetVersion" to L,
            // Carnet de permisos (87).
            "staffCard" to L, "staffCardNo" to L, "staffCardPrintedAt" to L, "staffCardSeed" to S),
        // Carnet de permisos (87): cada autorización de un encargado (PIN, carnet o Mi carnet).
        t("authLog", "id" to L, "uid" to S, "action" to S, "detail" to S, "cashier" to S, "byId" to L, "byName" to S, "method" to S, "withPin" to L,
            "cardNo" to L, "deviceId" to S, "createdAt" to L),
        t("timeClock", "id" to L, "userId" to L, "userName" to S, "kind" to S, "at" to L, "day" to S, "note" to S, "byUser" to S, "device" to S, "voided" to L, "createdAt" to L,
            // Modo ponchador (60): la foto, el ponchador, cómo ponchó y si la anularon desde Revisar fotos.
            "photo" to S, "station" to S, "method" to S, "allowedBy" to S, "voidReason" to S, "voidedBy" to S, "voidedAt" to L),
        t("payroll", "id" to L, "fromAt" to L, "toAt" to L, "gross" to L, "net" to L, "employer" to L, "lines" to S, "fromCash" to L, "byUser" to S, "paidAt" to L),
        t("payrollAdjust", "id" to L, "userId" to L, "fromAt" to L, "kind" to S, "amount" to L, "note" to S),
        t("advance", "id" to L, "userId" to L, "userName" to S, "amount" to L, "installments" to L, "paidBack" to L, "note" to S, "byUser" to S, "createdAt" to L,
            "kind" to S),
        t("vacation", "id" to L, "userId" to L, "fromDay" to S, "toDay" to S, "days" to L, "note" to S, "voided" to L, "createdAt" to L,
            "kind" to S, "status" to S, "halfDay" to L, "byUser" to S, "decidedBy" to S, "decidedAt" to L),
        // Recursos Humanos (59): historial, documentos y horas extras de cada empleado.
        t("hrEvent", "id" to L, "userId" to L, "kind" to S, "title" to S, "detail" to S, "amount" to L, "day" to S, "byUser" to S, "createdAt" to L),
        t("hrDoc", "id" to L, "userId" to L, "kind" to S, "name" to S, "file" to S, "voided" to L, "byUser" to S, "createdAt" to L),
        t("hrOvertime", "id" to L, "userId" to L, "day" to S, "minutes" to L, "note" to S, "voided" to L, "byUser" to S, "createdAt" to L),
        t("commissionPay", "id" to L, "userId" to L, "name" to S, "fromAt" to L, "toAt" to L, "amount" to L, "note" to S, "byUser" to S, "paidAt" to L),
        t("govPayment", "id" to L, "period" to S, "kind" to S, "amount" to L, "surcharge" to L, "source" to S, "ref" to S, "byUser" to S, "voided" to L, "paidAt" to L, "createdAt" to L),
        t("severance", "id" to L, "userId" to L, "userName" to S, "reason" to S, "lastDay" to S, "gross" to L, "net" to L, "employer" to L, "detail" to S, "source" to S, "byUser" to S, "paidAt" to L,
            "empSign" to S, "empSignAt" to L, "bizSign" to S, "bizSignAt" to L, "bizSigner" to S),
        t(
            "repairOrder", "id" to L, "number" to L, "clientId" to L, "clientName" to S, "clientPhone" to S, "clientEmail" to S,
            "deviceType" to S, "brand" to S, "model" to S, "serial" to S, "color" to S, "unlockType" to S, "unlockCode" to S,
            "problem" to S, "conditionText" to S, "accessories" to S, "photos" to S, "estimate" to L, "deposit" to L, "diagnosisFee" to L,
            "estimatedAt" to L, "technician" to S, "status" to S, "notes" to S, "receivedBy" to S, "total" to L, "warrantyDays" to L,
            "deliveredAt" to L, "saleId" to L, "createdAt" to L, "updatedAt" to L, "branchId" to L, "labor" to L,
            // Reingreso (70): la orden de la que volvió y por qué.
            "prevId" to L, "returnKind" to S,
            // Diagnóstico del técnico y presupuesto aprobado (73).
            "diagnosis" to S, "approvedAt" to L, "approvedVia" to S,
        ),
        // Piezas y servicios de cada orden del taller (65).
        t("repairLine", "id" to L, "repairId" to L, "productId" to L, "kind" to S, "name" to S, "code" to S, "qty" to D, "price" to L, "cost" to L,
            "free" to L, "detail" to S, "taxable" to L, "taxRate" to D, "branchId" to L, "userName" to S, "createdAt" to L),
        t("repairEvent", "id" to L, "repairId" to L, "status" to S, "note" to S, "userName" to S, "createdAt" to L),
        t("fiscalSequence", "id" to L, "type" to L, "fromNo" to L, "toNo" to L, "expiresAt" to L, "deviceId" to S, "parentId" to L, "createdAt" to L, "env" to S),
        t(
            "ecfDoc", "id" to L, "saleId" to L, "type" to L, "encf" to S, "status" to S, "xml" to S, "summaryXml" to S, "securityCode" to S, "signedAt" to L,
            "total" to L, "buyerRnc" to S, "buyerName" to S, "refEncf" to S, "trackId" to S, "message" to S, "attempts" to L, "sentAt" to L,
            "deviceId" to S, "env" to S, "createdAt" to L, "updatedAt" to L, "buyerApproval" to S, "buyerApprovalNote" to S, "buyerApprovalAt" to L,
            "deliveryState" to S, "deliveryNote" to S, "deliveryAt" to L, "deliveryAck" to S, "deliveryAttempts" to L, "replacedBy" to S,
        ),
        // Números e-NCF anulados ante la DGII (2.7c).
        t(
            "ecfVoid", "id" to L, "type" to L, "fromNo" to L, "toNo" to L, "reason" to S, "status" to S, "message" to S, "attempts" to L,
            "env" to S, "createdAt" to L, "updatedAt" to L,
        ),
        // Facturas recibidas de los suplidores (2.4b).
        t(
            "ecfReceived", "id" to L, "issuerRnc" to S, "issuerName" to S, "encf" to S, "type" to L, "issuedOn" to S, "subtotal" to L, "tax" to L,
            "total" to L, "xml" to S, "receivedAt" to L, "status" to S, "reason" to S, "answeredAt" to L, "answeredBy" to S, "answerXml" to S,
            "answerState" to S, "answerNote" to S, "answerAttempts" to L, "dgiiCheck" to S, "dgiiCheckNote" to S, "dgiiCheckAt" to L,
            "dgiiCheckAttempts" to L,
            // Entrar mercancía desde la factura (61): con qué compra entró, o que es un gasto.
            "purchaseId" to L, "inventory" to S, "expenseCategory" to S, "enteredAt" to L, "enteredBy" to S,
        ),
        // Lo que Vitrina recuerda de los artículos de cada suplidor (61): producto y unidades por empaque.
        t("supplierItem", "key" to S, "supplierRnc" to S, "itemKey" to S, "label" to S, "productId" to L, "packQty" to D, "packName" to S,
            "uses" to L, "byUser" to S, "updatedAt" to L, key = "key"),
        // Pedido por recibir (63): lo que se le pidió al proveedor desde el pedido sugerido, hasta que llega; con lo que se lleva
        // recibido con el escáner (74), para seguir en otro equipo.
        t("purchaseOrder", "id" to L, "supplierId" to L, "supplierName" to S, "lines" to S, "note" to S, "branchId" to L, "byUser" to S,
            "createdAt" to L, "updatedAt" to L, "receiving" to S),
        // Saldo a favor de los clientes (64): cada entrada y salida con el saldo que quedó.
        t("clientCredit", "id" to L, "clientId" to L, "amount" to L, "kind" to S, "saleId" to L, "saleNumber" to L, "note" to S, "balance" to L,
            "userName" to S, "deviceId" to S, "createdAt" to L),
        // Puntos para clientes (74): cada movimiento con los puntos que quedaron.
        t("pointMove", "id" to L, "clientId" to L, "points" to L, "kind" to S, "amount" to L, "saleId" to L, "saleNumber" to L, "note" to S,
            "balance" to L, "userName" to S, "deviceId" to S, "createdAt" to L),
        // Enviar productos a la báscula de etiquetas (62): lo último que se mandó de cada producto.
        t("scaleSent", "productId" to L, "code" to S, "name" to S, "price" to L, "shelfDays" to L, "sentAt" to L, "byUser" to S, key = "productId"),
        // Áreas del negocio (58): colmado y ferretería en el mismo local, con un solo RNC.
        t("area", "id" to L, "name" to S, "color" to L, "icon" to S, "sort" to L, "active" to L, "createdAt" to L),
        // Sucursales (2.2) y existencia de cada producto en cada sucursal.
        t("branch", "id" to L, "name" to S, "address" to S, "phone" to S, "active" to L, "createdAt" to L, "warehouse" to L),
        t("branchStock", "key" to S, "productId" to L, "branchId" to L, "qty" to D, key = "key"),
        // Transferencias entre sucursales (2.2b).
        t(
            "transfer", "id" to L, "number" to L, "fromBranch" to L, "toBranch" to L, "status" to S, "note" to S, "userName" to S,
            "createdAt" to L, "receivedAt" to L, "receivedBy" to S, "receiveNote" to S,
        ),
        t("transferItem", "id" to L, "transferId" to L, "productId" to L, "name" to S, "qty" to D, "received" to D, "serials" to S, "cost" to L),
        // Farmacia: lotes con vencimiento y de qué lote salió cada venta (1.73).
        t("productLot", "id" to L, "productId" to L, "branchId" to L, "lot" to S, "expiresAt" to L, "qty" to D, "supplierName" to S, "createdAt" to L, "updatedAt" to L),
        t("saleLot", "id" to L, "saleId" to L, "lotId" to L, "productId" to L, "qty" to D),
        t("controlledRx", "id" to L, "saleId" to L, "patient" to S, "cedula" to S, "doctor" to S, "exequatur" to S, "rxNumber" to S, "rxDate" to L,
            "kept" to L, "branchId" to L, "createdAt" to L),
        // Farmacia: ARS, ventas con seguro y reclamaciones (1.72).
        t("insurer", "id" to L, "name" to S, "rnc" to S, "coveragePct" to L, "payDays" to L, "pharmacyCode" to S, "portalUrl" to S,
            "requireRx" to L, "active" to L, "createdAt" to L, "updatedAt" to L),
        t("insuranceAuth", "id" to L, "saleId" to L, "insurerId" to L, "insurerName" to S, "affiliate" to S, "patient" to S, "authCode" to S,
            "covered" to L, "saleTotal" to L, "copay" to L, "rx" to L, "doctor" to S, "claimId" to L, "status" to S, "gloss" to L,
            "glossReason" to S, "branchId" to L, "userName" to S, "createdAt" to L, "updatedAt" to L),
        t("insuranceClaim", "id" to L, "number" to L, "insurerId" to L, "insurerName" to S, "fromAt" to L, "toAt" to L, "total" to L,
            "count" to L, "status" to S, "paid" to L, "gloss" to L, "paidAt" to L, "paidMethod" to S, "userName" to S, "branchId" to L,
            "createdAt" to L, "updatedAt" to L),
    ).associateBy { it.name }

    fun read(driver: SqlDriver, table: String, key: String): JsonObject? {
        val t = tables[table] ?: return null
        val sql = "SELECT ${t.cols.joinToString { it.first }} FROM ${t.name} WHERE ${t.key} = ?"
        return driver.executeQuery(null, sql, { c ->
            if (!c.next().value) return@executeQuery QueryResult.Value(null)
            val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
            t.cols.forEachIndexed { i, (name, type) ->
                map[name] = when (type) {
                    T.L -> c.getLong(i)?.let { JsonPrimitive(it) } ?: JsonNull
                    T.D -> c.getDouble(i)?.let { JsonPrimitive(it) } ?: JsonNull
                    T.S -> c.getString(i)?.let { JsonPrimitive(it) } ?: JsonNull
                }
            }
            QueryResult.Value(JsonObject(map))
        }, 1) {
            if (t.keyIsText) bindString(0, key) else bindLong(0, key.toLong())
        }.value
    }

    fun upsert(driver: SqlDriver, table: String, row: JsonObject) {
        val t = tables[table] ?: return
        // Columnas que no vienen (equipo con una versión anterior): las que admiten NULL o tienen un valor por defecto en la
        // tabla no se escriben, así quedan vacías (NULL) o con su valor por defecto, como si la fila se hubiera creado aquí.
        // Antes se ponía 0 o "", y una fecha que falta (vence, pausada, reclamación…) quedaba como "1 de enero de 1970".
        val info = columnsOf(driver, t.name)
        val cols = t.cols.filter { (name, _) ->
            row[name] != null || name == "branchId" || name == "owedOff" || info[name]?.let { it.notNull && !it.hasDefault } ?: true
        }
        val sql = "INSERT OR REPLACE INTO ${t.name}(${cols.joinToString { it.first }}) VALUES (${cols.joinToString { "?" }})"
        driver.execute(null, sql, cols.size) {
            cols.forEachIndexed { i, (name, type) ->
                val v = row[name]
                if (v == null) {
                    // Sin sucursal (equipo anterior a la 2.2): es de la sucursal Principal.
                    if (name == "branchId") { bindLong(i, 1); return@forEachIndexed }
                    // Devolución de un equipo anterior: no se sabe cuánto rebajó de lo que debía.
                    if (name == "owedOff") { bindLong(i, -1); return@forEachIndexed }
                    // Obligatoria y sin valor por defecto en la tabla: cero o vacío.
                    when (type) { T.L -> bindLong(i, 0); T.D -> bindDouble(i, 0.0); T.S -> bindString(i, "") }
                    return@forEachIndexed
                }
                val p = if (v is JsonNull) null else v.jsonPrimitive
                when (type) {
                    T.L -> bindLong(i, p?.longOrNull ?: p?.doubleOrNull?.toLong())
                    T.D -> bindDouble(i, p?.doubleOrNull)
                    T.S -> bindString(i, p?.content)
                }
            }
        }
    }

    /** Cómo es cada columna en la base: si es obligatoria (NOT NULL) y si tiene valor por defecto. */
    class ColumnInfo(val notNull: Boolean, val hasDefault: Boolean)

    private val schemaCache = java.util.WeakHashMap<SqlDriver, HashMap<String, Map<String, ColumnInfo>>>()

    /** Se lee una vez por base y tabla (PRAGMA table_info). */
    fun columnsOf(driver: SqlDriver, table: String): Map<String, ColumnInfo> {
        synchronized(schemaCache) { schemaCache[driver]?.get(table)?.let { return it } }
        val read = driver.executeQuery(null, "PRAGMA table_info($table)", { c ->
            val m = HashMap<String, ColumnInfo>()
            // cid, name, type, notnull, dflt_value, pk
            while (c.next().value) {
                val name = c.getString(1) ?: continue
                m[name] = ColumnInfo(notNull = (c.getLong(3) ?: 0L) != 0L || (c.getLong(5) ?: 0L) != 0L, hasDefault = c.getString(4) != null)
            }
            QueryResult.Value(m as Map<String, ColumnInfo>)
        }, 0).value
        synchronized(schemaCache) { schemaCache.getOrPut(driver) { HashMap() }[table] = read }
        return read
    }

    fun delete(driver: SqlDriver, table: String, key: String) {
        val t = tables[table] ?: return
        driver.execute(null, "DELETE FROM ${t.name} WHERE ${t.key} = ?", 1) {
            if (t.keyIsText) bindString(0, key) else bindLong(0, key.toLong())
        }
    }

    /** Crea los disparadores que anotan cada cambio de las tablas compartidas en changeLog. */
    fun installTriggers(driver: SqlDriver) {
        for (t in tables.values) {
            for ((suffix, event, ref) in listOf(Triple("ai", "INSERT", "NEW"), Triple("au", "UPDATE", "NEW"), Triple("ad", "DELETE", "OLD"))) {
                driver.execute(
                    null,
                    "CREATE TRIGGER IF NOT EXISTS ${t.name}_$suffix AFTER $event ON ${t.name} BEGIN " +
                        "INSERT INTO changeLog(tbl, rowKey) VALUES ('${t.name}', $ref.${t.key}); END",
                    0,
                )
            }
        }
    }

    fun clearAll(driver: SqlDriver) {
        tables.keys.forEach { driver.execute(null, "DELETE FROM $it", 0) }
    }

    /** Las claves de todas las filas de una tabla. */
    fun keys(driver: SqlDriver, table: String): List<String> {
        val t = tables[table] ?: return emptyList()
        return driver.executeQuery(null, "SELECT ${t.key} FROM ${t.name}", { c ->
            val out = ArrayList<String>()
            while (c.next().value) (if (t.keyIsText) c.getString(0) else c.getLong(0)?.toString())?.let { out += it }
            QueryResult.Value(out)
        }, 0).value
    }
}
